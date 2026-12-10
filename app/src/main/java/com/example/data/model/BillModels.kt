package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class RecordType(val label: String) {
    BILL("Bill / Invoice"),
    RECEIPT("Expense Receipt");

    companion object {
        fun fromRaw(raw: String?): RecordType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: BILL
    }
}

enum class RecordStatus(val label: String) {
    PENDING("Pending"),
    SENT("Sent"),
    PAID("Paid"),
    LOGGED("Logged");

    companion object {
        fun fromRaw(raw: String?): RecordStatus =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: PENDING
    }
}

enum class SourceMethod {
    MANUAL,
    AI_SCAN,
    AI_TEXT;

    companion object {
        fun fromRaw(raw: String?): SourceMethod =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: MANUAL
    }
}

enum class MessageTone(val label: String) {
    PROFESSIONAL("Professional"),
    FRIENDLY("Friendly"),
    REMINDER("Reminder"),
    THANK_YOU("Thank You")
}

@Keep
@IgnoreExtraProperties
data class LineItem(
    val name: String = "",
    val qty: Double = 1.0,
    val unitPrice: Double = 0.0
) {
    val lineTotal: Double
        get() = (qty * unitPrice).coerceAtLeast(0.0)
}

@Keep
@IgnoreExtraProperties
data class BillRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val recordType: String = RecordType.BILL.name,
    val invoiceNumber: String = "",
    val partyName: String = "",
    val partyPhone: String = "",
    val category: String = "Sales",
    val currency: String = "$",
    val status: String = RecordStatus.PENDING.name,
    val lineItems: List<LineItem> = emptyList(),
    val subtotal: Double = 0.0,
    val taxPercent: Double = 0.0,
    val taxAmount: Double = 0.0,
    val discountAmount: Double = 0.0,
    val totalAmount: Double = 0.0,
    val notes: String = "",
    val whatsappMessage: String = "",
    val aiSummary: String = "",
    val issueDateText: String = "",
    val sourceMethod: String = SourceMethod.MANUAL.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedType: RecordType get() = RecordType.fromRaw(recordType)
    val parsedStatus: RecordStatus get() = RecordStatus.fromRaw(status)
    val parsedSource: SourceMethod get() = SourceMethod.fromRaw(sourceMethod)
}

@Keep
@IgnoreExtraProperties
data class UserBusinessProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val businessName: String = "My Business",
    val defaultCurrency: String = "$",
    val paymentNote: String = "Thank you for your business! Please reply here if you have any questions.",
    val defaultTaxPercent: Double = 0.0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class ParsedBillDraft(
    val recordType: RecordType,
    val invoiceNumber: String,
    val partyName: String,
    val partyPhone: String,
    val category: String,
    val currency: String,
    val lineItems: List<LineItem>,
    val subtotal: Double,
    val taxPercent: Double,
    val taxAmount: Double,
    val discountAmount: Double,
    val totalAmount: Double,
    val issueDateText: String,
    val notes: String,
    val aiSummary: String
)
