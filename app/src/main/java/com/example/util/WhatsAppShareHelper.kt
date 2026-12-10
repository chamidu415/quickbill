package com.example.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.data.model.BillRecord
import com.example.data.model.RecordStatus
import com.example.data.model.RecordType
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

object WhatsAppShareHelper {

    fun formatCurrency(currency: String, amount: Double): String =
        "$currency${String.format(Locale.US, "%.2f", amount)}"

    fun formatQuantity(qty: Double): String =
        if (qty % 1.0 == 0.0) qty.toInt().toString() else String.format(Locale.US, "%.2f", qty)

    fun formatDefaultWhatsappMessage(
        record: BillRecord,
        businessName: String,
        paymentNote: String
    ): String {
        val headerTitle = if (record.parsedType == RecordType.BILL) {
            "INVOICE / BILL"
        } else {
            "EXPENSE RECEIPT"
        }
        val sb = StringBuilder()
        sb.appendLine("*$businessName* — $headerTitle")
        sb.appendLine("Ref: *${record.invoiceNumber}* | Date: ${record.issueDateText}")
        sb.appendLine("${if (record.parsedType == RecordType.BILL) "Customer" else "Merchant"}: *${record.partyName}*")
        sb.appendLine("Status: ${record.parsedStatus.label}")
        sb.appendLine("──────────────────")
        if (record.lineItems.isNotEmpty()) {
            record.lineItems.forEach { item ->
                val lineTot = formatCurrency(record.currency, item.lineTotal)
                sb.appendLine("• ${formatQuantity(item.qty)}x ${item.name} — $lineTot")
            }
            sb.appendLine("──────────────────")
        }
        sb.appendLine("Subtotal: ${formatCurrency(record.currency, record.subtotal)}")
        if (record.taxAmount > 0.0) {
            sb.appendLine("Tax (${formatQuantity(record.taxPercent)}%): ${formatCurrency(record.currency, record.taxAmount)}")
        }
        if (record.discountAmount > 0.0) {
            sb.appendLine("Discount: -${formatCurrency(record.currency, record.discountAmount)}")
        }
        sb.appendLine("*Total: ${formatCurrency(record.currency, record.totalAmount)}*")
        if (record.notes.isNotBlank()) {
            sb.appendLine()
            sb.appendLine("Note: ${record.notes}")
        }
        if (record.parsedType == RecordType.BILL && paymentNote.isNotBlank()) {
            sb.appendLine()
            sb.append(paymentNote)
        }
        return sb.toString().trim()
    }

    fun openWhatsAppChat(context: Context, phone: String, message: String) {
        val digitsOnly = phone.filter { it.isDigit() }
        val whatsappPkg = findInstalledWhatsAppPackage(context)

        if (digitsOnly.length >= 7) {
            val uri = Uri.parse("https://wa.me/$digitsOnly?text=${Uri.encode(message)}")
            val viewIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                if (whatsappPkg != null) setPackage(whatsappPkg)
            }
            try {
                context.startActivity(viewIntent)
                return
            } catch (_: Exception) {
                // Fall back to generic browser / chooser if direct package launch fails
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                    return
                } catch (_: Exception) {
                }
            }
        }

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message)
            if (whatsappPkg != null) {
                setPackage(whatsappPkg)
            }
        }
        try {
            if (whatsappPkg != null) {
                context.startActivity(sendIntent)
            } else {
                context.startActivity(Intent.createChooser(sendIntent, "Send Bill via WhatsApp or Share"))
            }
        } catch (_: Exception) {
            val fallbackIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, message)
            }
            context.startActivity(Intent.createChooser(fallbackIntent, "Share Bill"))
        }
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    fun createCameraTempUri(context: Context): Uri {
        val dir = File(context.cacheDir, "receipts").apply { mkdirs() }
        val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun decodeAndScaleBitmap(context: Context, uri: Uri, maxDimension: Int = 1280): Bitmap? {
        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            val origW = boundsOpts.outWidth
            val origH = boundsOpts.outHeight
            if (origW <= 0 || origH <= 0) return null

            var sampleSize = 1
            while (origW / sampleSize > maxDimension * 2 || origH / sampleSize > maxDimension * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val maxCurrent = maxOf(decoded.width, decoded.height)
            if (maxCurrent <= maxDimension) {
                decoded
            } else {
                val scale = maxDimension.toFloat() / maxCurrent.toFloat()
                val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
                val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun shareReceiptCardImage(
        context: Context,
        record: BillRecord,
        businessName: String,
        captionText: String
    ) {
        try {
            val bitmap = renderReceiptCardBitmap(record, businessName)
            val dir = File(context.cacheDir, "receipts").apply { mkdirs() }
            val file = File(dir, "quickbill_${record.invoiceNumber.replace(Regex("[^A-Za-z0-9_-]"), "_")}.png")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }

            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val whatsappPkg = findInstalledWhatsAppPackage(context)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_TEXT, captionText)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (whatsappPkg != null) {
                    setPackage(whatsappPkg)
                }
            }
            if (whatsappPkg != null) {
                context.startActivity(intent)
            } else {
                context.startActivity(Intent.createChooser(intent, "Share Receipt Card"))
            }
        } catch (_: Exception) {
            Toast.makeText(context, "Unable to share receipt image.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun findInstalledWhatsAppPackage(context: Context): String? {
        val pm = context.packageManager
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            try {
                pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
                return pkg
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun renderReceiptCardBitmap(record: BillRecord, businessName: String): Bitmap {
        val width = 1080
        val rowCount = maxOf(record.lineItems.size, 1)
        val height = (680 + rowCount * 68 + if (record.notes.isNotBlank()) 90 else 0).coerceIn(760, 2600)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.parseColor("#F6F8F7"))

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val cardRect = RectF(56f, 56f, width - 56f, height - 56f)
        canvas.drawRoundRect(cardRect, 36f, 36f, cardPaint)

        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#096850") }
        val headerRect = RectF(56f, 56f, width - 56f, 250f)
        canvas.drawRoundRect(headerRect, 36f, 36f, headerPaint)
        canvas.drawRect(56f, 200f, width - 56f, 250f, headerPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 46f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(businessName.take(28), 104f, 138f, titlePaint)

        val subHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D2F3E4")
            textSize = 30f
        }
        canvas.drawText("${record.invoiceNumber}  •  ${record.issueDateText}", 104f, 198f, subHeaderPaint)

        // Status pill
        val badgeColor = when (record.parsedStatus) {
            RecordStatus.PAID -> Color.parseColor("#D1FAE5")
            RecordStatus.SENT -> Color.parseColor("#DBEAFE")
            RecordStatus.PENDING -> Color.parseColor("#FEF3C7")
            RecordStatus.LOGGED -> Color.parseColor("#E5E7EB")
        }
        val badgeTextColor = when (record.parsedStatus) {
            RecordStatus.PAID -> Color.parseColor("#065F46")
            RecordStatus.SENT -> Color.parseColor("#1E40AF")
            RecordStatus.PENDING -> Color.parseColor("#92400E")
            RecordStatus.LOGGED -> Color.parseColor("#374151")
        }
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = badgeColor }
        val badgeRect = RectF(width - 280f, 108f, width - 96f, 168f)
        canvas.drawRoundRect(badgeRect, 30f, 30f, badgePaint)
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = badgeTextColor
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(record.parsedStatus.label.uppercase(), badgeRect.centerX(), badgeRect.centerY() + 9f, badgeTextPaint)

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4B5E57")
            textSize = 28f
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111C18")
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val rightBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111C18")
            textSize = 32f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }

        var y = 315f
        val partyTitle = if (record.parsedType == RecordType.BILL) "BILLED TO" else "MERCHANT"
        canvas.drawText(partyTitle, 104f, y, labelPaint)
        y += 44f
        canvas.drawText(record.partyName.take(36), 104f, y, bodyPaint)
        y += 38f

        val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD7D2")
            strokeWidth = 3f
            pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
        }
        canvas.drawLine(104f, y, width - 104f, y, dashPaint)
        y += 52f

        val itemNamePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111C18")
            textSize = 30f
        }
        if (record.lineItems.isEmpty()) {
            canvas.drawText(record.category, 104f, y, itemNamePaint)
            canvas.drawText(formatCurrency(record.currency, record.totalAmount), width - 104f, y, rightBodyPaint)
            y += 64f
        } else {
            record.lineItems.forEach { item ->
                val prefix = "${formatQuantity(item.qty)}x ${item.name}".take(34)
                canvas.drawText(prefix, 104f, y, itemNamePaint)
                canvas.drawText(formatCurrency(record.currency, item.lineTotal), width - 104f, y, rightBodyPaint)
                y += 64f
            }
        }

        canvas.drawLine(104f, y, width - 104f, y, dashPaint)
        y += 56f

        canvas.drawText("Subtotal", 104f, y, labelPaint)
        canvas.drawText(formatCurrency(record.currency, record.subtotal), width - 104f, y, rightBodyPaint)
        y += 48f

        if (record.taxAmount > 0.0) {
            canvas.drawText("Tax (${formatQuantity(record.taxPercent)}%)", 104f, y, labelPaint)
            canvas.drawText(formatCurrency(record.currency, record.taxAmount), width - 104f, y, rightBodyPaint)
            y += 48f
        }
        if (record.discountAmount > 0.0) {
            canvas.drawText("Discount", 104f, y, labelPaint)
            canvas.drawText("-${formatCurrency(record.currency, record.discountAmount)}", width - 104f, y, rightBodyPaint)
            y += 48f
        }

        val totalLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#096850")
            textSize = 38f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val totalValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#096850")
            textSize = 44f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        y += 14f
        canvas.drawText("TOTAL", 104f, y, totalLabelPaint)
        canvas.drawText(formatCurrency(record.currency, record.totalAmount), width - 104f, y, totalValPaint)

        if (record.notes.isNotBlank()) {
            y += 58f
            canvas.drawText("Note: ${record.notes.take(56)}", 104f, y, labelPaint)
        }

        return bitmap
    }
}
