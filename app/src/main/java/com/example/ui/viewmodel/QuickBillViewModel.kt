package com.example.ui.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.SmartBillAiService
import com.example.data.model.BillRecord
import com.example.data.model.MessageTone
import com.example.data.model.ParsedBillDraft
import com.example.data.model.RecordStatus
import com.example.data.model.UiState
import com.example.data.model.UserBusinessProfile
import com.example.data.repository.QuickBillRepository
import com.example.util.WhatsAppShareHelper
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface AiTaskState<out T> {
    data object Idle : AiTaskState<Nothing>
    data object Loading : AiTaskState<Nothing>
    data class Streaming(val partialText: String) : AiTaskState<Nothing>
    data class Success<T>(val data: T) : AiTaskState<T>
    data class Error(val message: String) : AiTaskState<Nothing>
}

class QuickBillViewModel(
    private val repository: QuickBillRepository,
    private val aiService: SmartBillAiService,
    val currentUserId: String
) : ViewModel() {

    val recordsState: StateFlow<UiState<List<BillRecord>>> = repository.observeRecords(currentUserId)
        .map<List<BillRecord>, UiState<List<BillRecord>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing records", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Failed to load bills and receipts."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val profileState: StateFlow<UserBusinessProfile> = repository.observeProfile(currentUserId)
        .map { it ?: UserBusinessProfile(userId = currentUserId) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing profile", firestoreError ?: error)
            emit(UserBusinessProfile(userId = currentUserId))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UserBusinessProfile(userId = currentUserId)
        )

    private val _scanState = MutableStateFlow<AiTaskState<ParsedBillDraft>>(AiTaskState.Idle)
    val scanState: StateFlow<AiTaskState<ParsedBillDraft>> = _scanState.asStateFlow()

    private val _textParseState = MutableStateFlow<AiTaskState<ParsedBillDraft>>(AiTaskState.Idle)
    val textParseState: StateFlow<AiTaskState<ParsedBillDraft>> = _textParseState.asStateFlow()

    private val _messageComposeState = MutableStateFlow<AiTaskState<String>>(AiTaskState.Idle)
    val messageComposeState: StateFlow<AiTaskState<String>> = _messageComposeState.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    fun clearFeedback() {
        _feedbackMessage.value = null
    }

    fun resetScanState() {
        _scanState.value = AiTaskState.Idle
    }

    fun resetTextParseState() {
        _textParseState.value = AiTaskState.Idle
    }

    fun resetMessageComposeState() {
        _messageComposeState.value = AiTaskState.Idle
    }

    fun scanReceiptBitmap(bitmap: Bitmap) {
        viewModelScope.launch {
            _scanState.value = AiTaskState.Loading
            val currency = profileState.value.defaultCurrency
            val result = aiService.scanReceiptImage(bitmap, currency)
            _scanState.value = result.fold(
                onSuccess = { AiTaskState.Success(it) },
                onFailure = { AiTaskState.Error(it.localizedMessage ?: "Failed to scan receipt.") }
            )
        }
    }

    fun parseOrderText(rawText: String) {
        if (rawText.isBlank()) {
            _textParseState.value = AiTaskState.Error("Enter order details first to parse with AI.")
            return
        }
        viewModelScope.launch {
            _textParseState.value = AiTaskState.Loading
            val profile = profileState.value
            val result = aiService.parseNaturalOrderText(
                rawText = rawText,
                defaultCurrency = profile.defaultCurrency,
                defaultTaxPercent = profile.defaultTaxPercent
            )
            _textParseState.value = result.fold(
                onSuccess = { AiTaskState.Success(it) },
                onFailure = { AiTaskState.Error(it.localizedMessage ?: "Unable to parse text.") }
            )
        }
    }

    fun composeAiWhatsappMessage(record: BillRecord, tone: MessageTone) {
        viewModelScope.launch {
            _messageComposeState.value = AiTaskState.Loading
            val profile = profileState.value
            val result = aiService.composeWhatsappMessage(
                record = record,
                businessName = profile.businessName,
                paymentNote = profile.paymentNote,
                tone = tone,
                onPartialUpdate = { partial ->
                    _messageComposeState.value = AiTaskState.Streaming(partial)
                }
            )
            _messageComposeState.value = result.fold(
                onSuccess = { message ->
                    if (record.id.isNotBlank()) {
                        repository.updateWhatsappMessage(record.id, message, record.parsedStatus)
                    }
                    AiTaskState.Success(message)
                },
                onFailure = { AiTaskState.Error(it.localizedMessage ?: "Failed to compose WhatsApp message.") }
            )
        }
    }

    fun saveRecord(record: BillRecord, onSaved: (String) -> Unit = {}) {
        viewModelScope.launch {
            _isSaving.value = true
            val profile = profileState.value
            val finalRecord = if (record.whatsappMessage.isBlank()) {
                record.copy(
                    whatsappMessage = WhatsAppShareHelper.formatDefaultWhatsappMessage(
                        record = record,
                        businessName = profile.businessName,
                        paymentNote = profile.paymentNote
                    )
                )
            } else {
                record
            }

            if (finalRecord.id.isBlank()) {
                repository.createRecord(finalRecord).fold(
                    onSuccess = { newId ->
                        _isSaving.value = false
                        _feedbackMessage.value = "Saved ${finalRecord.invoiceNumber}"
                        onSaved(newId)
                    },
                    onFailure = { e ->
                        _isSaving.value = false
                        _feedbackMessage.value = e.localizedMessage ?: "Could not save record."
                    }
                )
            } else {
                repository.updateRecord(finalRecord).fold(
                    onSuccess = {
                        _isSaving.value = false
                        _feedbackMessage.value = "Updated ${finalRecord.invoiceNumber}"
                        onSaved(finalRecord.id)
                    },
                    onFailure = { e ->
                        _isSaving.value = false
                        _feedbackMessage.value = e.localizedMessage ?: "Could not update record."
                    }
                )
            }
        }
    }

    fun updateStatus(recordId: String, status: RecordStatus) {
        viewModelScope.launch {
            repository.updateRecordStatus(recordId, status).fold(
                onSuccess = { _feedbackMessage.value = "Marked as ${status.label}" },
                onFailure = { e -> _feedbackMessage.value = e.localizedMessage ?: "Status update failed." }
            )
        }
    }

    fun saveWhatsappMessageAndMarkSent(recordId: String, message: String, markSent: Boolean) {
        viewModelScope.launch {
            val targetStatus = if (markSent) RecordStatus.SENT else RecordStatus.PENDING
            repository.updateWhatsappMessage(recordId, message, targetStatus).onFailure { e ->
                _feedbackMessage.value = e.localizedMessage ?: "Failed to save message."
            }
        }
    }

    fun deleteRecord(recordId: String, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            repository.deleteRecord(recordId).fold(
                onSuccess = {
                    _feedbackMessage.value = "Record deleted"
                    onDeleted()
                },
                onFailure = { e ->
                    _feedbackMessage.value = e.localizedMessage ?: "Could not delete record."
                }
            )
        }
    }

    fun saveBusinessProfile(
        businessName: String,
        defaultCurrency: String,
        paymentNote: String,
        defaultTaxPercent: Double
    ) {
        viewModelScope.launch {
            _isSaving.value = true
            repository.saveProfile(
                businessName = businessName,
                defaultCurrency = defaultCurrency,
                paymentNote = paymentNote,
                defaultTaxPercent = defaultTaxPercent
            ).fold(
                onSuccess = {
                    _isSaving.value = false
                    _feedbackMessage.value = "Business profile saved"
                },
                onFailure = { e ->
                    _isSaving.value = false
                    _feedbackMessage.value = e.localizedMessage ?: "Could not save profile."
                }
            )
        }
    }

    private companion object {
        const val TAG = "QuickBillVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
