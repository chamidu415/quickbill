package com.example.data.repository

import com.example.core.OperationType
import com.example.core.handleFirestoreError
import com.example.data.model.BillRecord
import com.example.data.model.LineItem
import com.example.data.model.RecordStatus
import com.example.data.model.RecordType
import com.example.data.model.SourceMethod
import com.example.data.model.UserBusinessProfile
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class QuickBillRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        if (expectedUserId != null) {
            check(uid == expectedUserId) { "Signed-in user changed; refusing cross-user access." }
        }
        return uid
    }

    fun observeRecords(userId: String): Flow<List<BillRecord>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/records"
        emitAll(
            db.collection("users")
                .document(uid)
                .collection("records")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        BillRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeProfile(userId: String): Flow<UserBusinessProfile?> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid"
        emitAll(
            db.collection("users")
                .document(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserBusinessProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveProfile(
        businessName: String,
        defaultCurrency: String,
        paymentNote: String,
        defaultTaxPercent: Double
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val cleanName = businessName.trim().take(80)
            require(cleanName.isNotEmpty()) { "Business name cannot be empty." }
            val cleanCurrency = defaultCurrency.trim().ifEmpty { "$" }.take(8)
            val cleanNote = paymentNote.trim().take(300)
            val cleanTax = defaultTaxPercent.coerceIn(0.0, 50.0)

            val docRef = db.collection("users").document(uid)
            docPath = docRef.path
            val existingSnap = docRef.get().await()
            if (existingSnap.exists()) {
                docRef.update(
                    mapOf(
                        "businessName" to cleanName,
                        "defaultCurrency" to cleanCurrency,
                        "paymentNote" to cleanNote,
                        "defaultTaxPercent" to cleanTax,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "businessName" to cleanName,
                        "defaultCurrency" to cleanCurrency,
                        "paymentNote" to cleanNote,
                        "defaultTaxPercent" to cleanTax,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createRecord(record: BillRecord): Result<String> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/records"
        return try {
            val uid = requireUserId()
            val docRef = db.collection("users").document(uid).collection("records").document()
            docPath = docRef.path

            val sanitized = sanitizeRecordFields(record)
            val payload = mapOf(
                "userId" to uid,
                "recordType" to sanitized.recordType,
                "invoiceNumber" to sanitized.invoiceNumber,
                "partyName" to sanitized.partyName,
                "partyPhone" to sanitized.partyPhone,
                "category" to sanitized.category,
                "currency" to sanitized.currency,
                "status" to sanitized.status,
                "lineItems" to sanitized.lineItems.map { item ->
                    mapOf(
                        "name" to item.name,
                        "qty" to item.qty,
                        "unitPrice" to item.unitPrice
                    )
                },
                "subtotal" to sanitized.subtotal,
                "taxPercent" to sanitized.taxPercent,
                "taxAmount" to sanitized.taxAmount,
                "discountAmount" to sanitized.discountAmount,
                "totalAmount" to sanitized.totalAmount,
                "notes" to sanitized.notes,
                "whatsappMessage" to sanitized.whatsappMessage,
                "aiSummary" to sanitized.aiSummary,
                "issueDateText" to sanitized.issueDateText,
                "sourceMethod" to sanitized.sourceMethod,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateRecord(record: BillRecord): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/records/${record.id}"
        return try {
            val uid = requireUserId()
            require(record.id.isNotBlank()) { "Record ID must not be blank for update." }
            val docRef = db.collection("users").document(uid).collection("records").document(record.id)
            docPath = docRef.path

            val sanitized = sanitizeRecordFields(record)
            docRef.update(
                mapOf(
                    "recordType" to sanitized.recordType,
                    "invoiceNumber" to sanitized.invoiceNumber,
                    "partyName" to sanitized.partyName,
                    "partyPhone" to sanitized.partyPhone,
                    "category" to sanitized.category,
                    "currency" to sanitized.currency,
                    "status" to sanitized.status,
                    "lineItems" to sanitized.lineItems.map { item ->
                        mapOf(
                            "name" to item.name,
                            "qty" to item.qty,
                            "unitPrice" to item.unitPrice
                        )
                    },
                    "subtotal" to sanitized.subtotal,
                    "taxPercent" to sanitized.taxPercent,
                    "taxAmount" to sanitized.taxAmount,
                    "discountAmount" to sanitized.discountAmount,
                    "totalAmount" to sanitized.totalAmount,
                    "notes" to sanitized.notes,
                    "whatsappMessage" to sanitized.whatsappMessage,
                    "aiSummary" to sanitized.aiSummary,
                    "issueDateText" to sanitized.issueDateText,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateRecordStatus(recordId: String, status: RecordStatus): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/records/$recordId"
        return try {
            val uid = requireUserId()
            require(recordId.isNotBlank()) { "Record ID must not be blank." }
            val docRef = db.collection("users").document(uid).collection("records").document(recordId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "status" to status.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateWhatsappMessage(
        recordId: String,
        whatsappMessage: String,
        status: RecordStatus
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/records/$recordId"
        return try {
            val uid = requireUserId()
            require(recordId.isNotBlank()) { "Record ID must not be blank." }
            val docRef = db.collection("users").document(uid).collection("records").document(recordId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "whatsappMessage" to whatsappMessage.trim().take(2000),
                    "status" to status.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteRecord(recordId: String): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/records/$recordId"
        return try {
            val uid = requireUserId()
            require(recordId.isNotBlank()) { "Record ID must not be blank." }
            val docRef = db.collection("users").document(uid).collection("records").document(recordId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    private fun sanitizeRecordFields(record: BillRecord): BillRecord {
        val cleanParty = record.partyName.trim().take(100)
        require(cleanParty.isNotEmpty()) { "Customer or merchant name is required." }

        val cleanInvoice = record.invoiceNumber.trim().ifEmpty { "INV-1001" }.take(30)
        val cleanPhone = record.partyPhone.trim().take(30)
        val cleanCategory = record.category.trim().ifEmpty { "General" }.take(40)
        val cleanCurrency = record.currency.trim().ifEmpty { "$" }.take(8)
        val cleanDate = record.issueDateText.trim().ifEmpty { "Today" }.take(40)

        val validItems = record.lineItems
            .filter { it.name.isNotBlank() && it.qty > 0.0 && it.unitPrice >= 0.0 }
            .take(30)
            .map { item ->
                LineItem(
                    name = item.name.trim().take(120),
                    qty = item.qty.coerceIn(0.01, 100000.0),
                    unitPrice = item.unitPrice.coerceIn(0.0, 10000000.0)
                )
            }

        val safeSubtotal = if (validItems.isNotEmpty()) {
            validItems.sumOf { it.lineTotal }
        } else {
            record.subtotal.coerceIn(0.0, 100000000.0)
        }
        val safeTaxPercent = record.taxPercent.coerceIn(0.0, 100.0)
        val safeTaxAmount = record.taxAmount.coerceIn(0.0, 100000000.0)
        val safeDiscount = record.discountAmount.coerceIn(0.0, 100000000.0)
        val safeTotal = record.totalAmount.coerceIn(0.0, 100000000.0)

        return record.copy(
            recordType = RecordType.fromRaw(record.recordType).name,
            invoiceNumber = cleanInvoice,
            partyName = cleanParty,
            partyPhone = cleanPhone,
            category = cleanCategory,
            currency = cleanCurrency,
            status = RecordStatus.fromRaw(record.status).name,
            lineItems = validItems,
            subtotal = safeSubtotal,
            taxPercent = safeTaxPercent,
            taxAmount = safeTaxAmount,
            discountAmount = safeDiscount,
            totalAmount = safeTotal,
            notes = record.notes.trim().take(500),
            whatsappMessage = record.whatsappMessage.trim().take(2000),
            aiSummary = record.aiSummary.trim().take(400),
            issueDateText = cleanDate,
            sourceMethod = SourceMethod.fromRaw(record.sourceMethod).name
        )
    }
}
