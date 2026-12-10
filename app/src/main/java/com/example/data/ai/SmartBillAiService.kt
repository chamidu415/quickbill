package com.example.data.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.model.BillRecord
import com.example.data.model.LineItem
import com.example.data.model.MessageTone
import com.example.data.model.ParsedBillDraft
import com.example.data.model.RecordType
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "SmartBillAiService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class SmartBillAiService {

    private val parsedDraftSchema = Schema.obj(
        properties = mapOf(
            "recordType" to Schema.enumeration(
                values = listOf("BILL", "RECEIPT"),
                description = "RECEIPT for expense/purchase receipts, BILL for customer invoices or quotes."
            ),
            "invoiceNumber" to Schema.string(
                description = "Short receipt or invoice number if visible, or a concise code like RCP-1042."
            ),
            "partyName" to Schema.string(
                description = "Merchant/store name on a receipt, or customer name on a bill."
            ),
            "partyPhone" to Schema.string(
                description = "Customer or merchant phone number with country code if present, else empty string."
            ),
            "category" to Schema.string(
                description = "Short category such as Sales, Food & Dining, Supplies, Utilities, Transport, Services, or General."
            ),
            "currency" to Schema.string(
                description = "Currency symbol like $, €, £, ₹, or Rs."
            ),
            "issueDateText" to Schema.string(
                description = "Date on the document in YYYY-MM-DD format if visible, else today's date."
            ),
            "lineItems" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "name" to Schema.string(description = "Item or service description"),
                        "qty" to Schema.double(description = "Quantity (must be > 0)"),
                        "unitPrice" to Schema.double(description = "Unit price per item")
                    )
                ),
                description = "Extracted line items (up to 30)."
            ),
            "subtotal" to Schema.double(description = "Subtotal before tax and discount"),
            "taxPercent" to Schema.double(description = "Tax percentage if mentioned, else 0"),
            "taxAmount" to Schema.double(description = "Tax amount in currency, else 0"),
            "discountAmount" to Schema.double(description = "Discount amount in currency, else 0"),
            "totalAmount" to Schema.double(description = "Final grand total"),
            "notes" to Schema.string(description = "Payment method, address, or short note if present"),
            "aiSummary" to Schema.string(description = "Concise one-sentence summary of this bill or receipt.")
        )
    )

    private fun structuredConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = parsedDraftSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun textConfig(level: ThinkingLevel) = generationConfig {
        maxOutputTokens = 2048
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryStructuredModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = structuredConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackStructuredModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = structuredConfig(ThinkingLevel.MINIMAL)
        )
    }

    private val primaryTextModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = textConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackTextModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = textConfig(ThinkingLevel.MINIMAL)
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun scanReceiptImage(
        bitmap: Bitmap,
        defaultCurrency: String
    ): Result<ParsedBillDraft> {
        return try {
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val prompt = content {
                image(bitmap)
                text(
                    """
                    Analyze this receipt or invoice image and extract all structured billing fields accurately.
                    If a receipt or store purchase is shown, set recordType to "RECEIPT".
                    If a customer invoice or quote is shown, set recordType to "BILL".
                    If currency is unclear, use "$defaultCurrency".
                    If date is unclear, use "$today".
                    Ensure lineItems contains each item with qty > 0 and unitPrice >= 0.
                    If totals are shown without itemized lines, include one summary line item matching the subtotal.
                    """.trimIndent()
                )
            }

            val jsonString = runWithFallback(primaryStructuredModel, fallbackStructuredModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }

            if (jsonString.isBlank()) {
                return Result.failure(IllegalStateException("AI returned an empty response while scanning."))
            }

            Result.success(parseDraftJson(jsonString, defaultCurrency, today))
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Receipt scan timed out", e)
            Result.failure(IllegalStateException("Receipt scan timed out. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Receipt scan failed", e)
            Result.failure(e)
        }
    }

    suspend fun parseNaturalOrderText(
        rawText: String,
        defaultCurrency: String,
        defaultTaxPercent: Double
    ): Result<ParsedBillDraft> {
        return try {
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val prompt = """
                Convert the following order or expense text into a structured bill or receipt JSON.
                Default currency: "$defaultCurrency"
                Default tax percent if not specified: $defaultTaxPercent
                Today's date: "$today"
                Text:
                $rawText
            """.trimIndent()

            val jsonString = runWithFallback(primaryStructuredModel, fallbackStructuredModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }

            if (jsonString.isBlank()) {
                return Result.failure(IllegalStateException("AI returned an empty response."))
            }

            Result.success(parseDraftJson(jsonString, defaultCurrency, today))
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Smart text parse timed out", e)
            Result.failure(IllegalStateException("Smart parse timed out. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Smart text parse failed", e)
            Result.failure(e)
        }
    }

    suspend fun composeWhatsappMessage(
        record: BillRecord,
        businessName: String,
        paymentNote: String,
        tone: MessageTone,
        onPartialUpdate: (String) -> Unit = {}
    ): Result<String> {
        return try {
            val itemsSummary = if (record.lineItems.isEmpty()) {
                "Total charge: ${record.currency}${formatNum(record.totalAmount)}"
            } else {
                record.lineItems.joinToString("\n") { item ->
                    "- ${formatQty(item.qty)} x ${item.name} = ${record.currency}${formatNum(item.lineTotal)}"
                }
            }

            val toneInstruction = when (tone) {
                MessageTone.PROFESSIONAL -> "Clear, polite, business-professional tone."
                MessageTone.FRIENDLY -> "Warm, upbeat, customer-friendly tone."
                MessageTone.REMINDER -> "Courteous, clear payment reminder tone."
                MessageTone.THANK_YOU -> "Grateful receipt confirmation tone thanking them for paying."
            }

            val prompt = """
                Write a concise, well-formatted WhatsApp message for this ${record.parsedType.label}.
                Use WhatsApp markdown (*bold* for headings/total, clean bullet points, no markdown tables).
                Tone: $toneInstruction
                Do NOT invent numbers or items. Keep it ready to send immediately with no preamble.

                Business: $businessName
                Reference #: ${record.invoiceNumber}
                Date: ${record.issueDateText}
                Customer/Merchant: ${record.partyName}
                Status: ${record.parsedStatus.label}
                Items:
                $itemsSummary
                Subtotal: ${record.currency}${formatNum(record.subtotal)}
                Tax (${formatNum(record.taxPercent)}%): ${record.currency}${formatNum(record.taxAmount)}
                Discount: ${record.currency}${formatNum(record.discountAmount)}
                Grand Total: ${record.currency}${formatNum(record.totalAmount)}
                Notes: ${record.notes.ifBlank { "None" }}
                Payment Instructions: ${paymentNote.ifBlank { "None" }}
            """.trimIndent()

            val fullText = runWithFallback(primaryTextModel, fallbackTextModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                        onPartialUpdate(buffer.toString())
                    }
                }
                buffer.toString().trim()
            }

            if (fullText.isBlank()) {
                return Result.failure(IllegalStateException("AI returned an empty WhatsApp message."))
            }
            Result.success(fullText)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "WhatsApp message generation timed out", e)
            Result.failure(IllegalStateException("Message composer timed out. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "WhatsApp message generation failed", e)
            Result.failure(e)
        }
    }

    private fun parseDraftJson(
        jsonString: String,
        fallbackCurrency: String,
        fallbackDate: String
    ): ParsedBillDraft {
        val json = JSONObject(jsonString)
        val recordType = RecordType.fromRaw(json.optString("recordType", "RECEIPT"))
        val invoiceNumber = json.optString("invoiceNumber", "")
            .ifBlank { if (recordType == RecordType.RECEIPT) "RCP-101" else "INV-101" }
            .take(30)
        val partyName = json.optString("partyName", "Unknown Party").ifBlank { "Unknown Party" }.take(100)
        val partyPhone = json.optString("partyPhone", "").take(30)
        val category = json.optString("category", "General").ifBlank { "General" }.take(40)
        val currency = json.optString("currency", fallbackCurrency).ifBlank { fallbackCurrency }.take(8)
        val issueDateText = json.optString("issueDateText", fallbackDate).ifBlank { fallbackDate }.take(40)
        val notes = json.optString("notes", "").take(500)
        val aiSummary = json.optString("aiSummary", "").take(400)

        val itemsArray = json.optJSONArray("lineItems")
        val lineItems = mutableListOf<LineItem>()
        if (itemsArray != null) {
            val count = minOf(itemsArray.length(), 30)
            for (i in 0 until count) {
                val obj = itemsArray.optJSONObject(i) ?: continue
                val name = obj.optString("name", "").trim().take(120)
                val qty = obj.optDouble("qty", 1.0).let { if (it.isNaN() || it <= 0.0) 1.0 else it }
                val unitPrice = obj.optDouble("unitPrice", 0.0).let { if (it.isNaN() || it < 0.0) 0.0 else it }
                if (name.isNotEmpty()) {
                    lineItems.add(LineItem(name = name, qty = qty, unitPrice = unitPrice))
                }
            }
        }

        val computedSubtotal = lineItems.sumOf { it.lineTotal }
        val subtotal = json.optDouble("subtotal", computedSubtotal)
            .let { if (it.isNaN() || it <= 0.0) computedSubtotal else it }
        val taxPercent = json.optDouble("taxPercent", 0.0).let { if (it.isNaN() || it < 0.0) 0.0 else it }
        val taxAmount = json.optDouble("taxAmount", subtotal * (taxPercent / 100.0))
            .let { if (it.isNaN() || it < 0.0) 0.0 else it }
        val discountAmount = json.optDouble("discountAmount", 0.0)
            .let { if (it.isNaN() || it < 0.0) 0.0 else it }
        val computedTotal = (subtotal + taxAmount - discountAmount).coerceAtLeast(0.0)
        val totalAmount = json.optDouble("totalAmount", computedTotal)
            .let { if (it.isNaN() || it <= 0.0) computedTotal else it }

        return ParsedBillDraft(
            recordType = recordType,
            invoiceNumber = invoiceNumber,
            partyName = partyName,
            partyPhone = partyPhone,
            category = category,
            currency = currency,
            lineItems = lineItems,
            subtotal = subtotal,
            taxPercent = taxPercent,
            taxAmount = taxAmount,
            discountAmount = discountAmount,
            totalAmount = totalAmount,
            issueDateText = issueDateText,
            notes = notes,
            aiSummary = aiSummary
        )
    }

    private fun formatNum(value: Double): String = String.format(Locale.US, "%.2f", value)
    private fun formatQty(value: Double): String =
        if (value % 1.0 == 0.0) value.toInt().toString() else String.format(Locale.US, "%.2f", value)
}
