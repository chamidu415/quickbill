package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.BillRecord
import com.example.data.model.LineItem
import com.example.data.model.ParsedBillDraft
import com.example.data.model.RecordStatus
import com.example.data.model.RecordType
import com.example.data.model.SourceMethod
import com.example.data.model.UserBusinessProfile
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.viewmodel.AiTaskState
import com.example.util.WhatsAppShareHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class EditableLineItem(
    val id: Int,
    val name: String = "",
    val qtyText: String = "1",
    val priceText: String = ""
)

private val CATEGORY_OPTIONS = listOf(
    "Sales",
    "Services",
    "Food & Dining",
    "Supplies",
    "Utilities",
    "Transport",
    "General"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BillEditorScreen(
    existingRecord: BillRecord?,
    initialDraft: ParsedBillDraft?,
    profile: UserBusinessProfile,
    textParseState: AiTaskState<ParsedBillDraft>,
    isSaving: Boolean,
    onParseOrderText: (String) -> Unit,
    onResetTextParse: () -> Unit,
    onSave: (BillRecord) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val today = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
    val defaultInv = remember { "INV-${(1000..9999).random()}" }

    var smartTextInput by remember { mutableStateOf("") }
    var recordType by remember(existingRecord, initialDraft) {
        mutableStateOf(
            existingRecord?.parsedType ?: initialDraft?.recordType ?: RecordType.BILL
        )
    }
    var invoiceNumber by remember(existingRecord, initialDraft) {
        mutableStateOf(
            existingRecord?.invoiceNumber ?: initialDraft?.invoiceNumber ?: defaultInv
        )
    }
    var partyName by remember(existingRecord, initialDraft) {
        mutableStateOf(
            existingRecord?.partyName ?: initialDraft?.partyName ?: ""
        )
    }
    var partyPhone by remember(existingRecord, initialDraft) {
        mutableStateOf(
            existingRecord?.partyPhone ?: initialDraft?.partyPhone ?: ""
        )
    }
    var category by remember(existingRecord, initialDraft) {
        mutableStateOf(
            existingRecord?.category ?: initialDraft?.category ?: "Sales"
        )
    }
    var currency by remember(existingRecord, initialDraft) {
        mutableStateOf(
            existingRecord?.currency ?: initialDraft?.currency ?: profile.defaultCurrency
        )
    }
    var issueDateText by remember(existingRecord, initialDraft) {
        mutableStateOf(
            existingRecord?.issueDateText ?: initialDraft?.issueDateText ?: today
        )
    }
    var taxPercentText by remember(existingRecord, initialDraft) {
        mutableStateOf(
            (existingRecord?.taxPercent ?: initialDraft?.taxPercent ?: profile.defaultTaxPercent)
                .let { if (it == 0.0) "" else WhatsAppShareHelper.formatQuantity(it) }
        )
    }
    var discountText by remember(existingRecord, initialDraft) {
        mutableStateOf(
            (existingRecord?.discountAmount ?: initialDraft?.discountAmount ?: 0.0)
                .let { if (it == 0.0) "" else String.format(Locale.US, "%.2f", it) }
        )
    }
    var notes by remember(existingRecord, initialDraft) {
        mutableStateOf(existingRecord?.notes ?: initialDraft?.notes ?: "")
    }
    var aiSummary by remember(existingRecord, initialDraft) {
        mutableStateOf(existingRecord?.aiSummary ?: initialDraft?.aiSummary ?: "")
    }
    var sourceMethod by remember(existingRecord, initialDraft) {
        mutableStateOf(
            existingRecord?.parsedSource
                ?: if (initialDraft != null) SourceMethod.AI_SCAN else SourceMethod.MANUAL
        )
    }

    var nextItemKey by remember { mutableStateOf(100) }
    val items = remember(existingRecord, initialDraft) {
        val seed = existingRecord?.lineItems ?: initialDraft?.lineItems ?: emptyList()
        mutableStateListOf<EditableLineItem>().apply {
            if (seed.isEmpty()) {
                add(EditableLineItem(id = 1))
            } else {
                seed.forEachIndexed { index, item ->
                    add(
                        EditableLineItem(
                            id = index + 1,
                            name = item.name,
                            qtyText = WhatsAppShareHelper.formatQuantity(item.qty),
                            priceText = String.format(Locale.US, "%.2f", item.unitPrice)
                        )
                    )
                }
            }
        }
    }

    LaunchedEffect(textParseState) {
        if (textParseState is AiTaskState.Success) {
            val draft = textParseState.data
            recordType = draft.recordType
            invoiceNumber = draft.invoiceNumber
            partyName = draft.partyName
            partyPhone = draft.partyPhone
            category = draft.category
            currency = draft.currency
            issueDateText = draft.issueDateText
            taxPercentText = if (draft.taxPercent == 0.0) "" else WhatsAppShareHelper.formatQuantity(draft.taxPercent)
            discountText = if (draft.discountAmount == 0.0) "" else String.format(Locale.US, "%.2f", draft.discountAmount)
            notes = draft.notes
            aiSummary = draft.aiSummary
            sourceMethod = SourceMethod.AI_TEXT
            items.clear()
            if (draft.lineItems.isEmpty()) {
                items.add(EditableLineItem(id = nextItemKey++))
            } else {
                draft.lineItems.forEach { li ->
                    items.add(
                        EditableLineItem(
                            id = nextItemKey++,
                            name = li.name,
                            qtyText = WhatsAppShareHelper.formatQuantity(li.qty),
                            priceText = String.format(Locale.US, "%.2f", li.unitPrice)
                        )
                    )
                }
            }
            onResetTextParse()
        }
    }

    var validationError by remember { mutableStateOf<String?>(null) }

    val parsedLineItems = items.mapNotNull { row ->
        val cleanName = row.name.trim()
        val qty = row.qtyText.toDoubleOrNull() ?: 0.0
        val price = row.priceText.toDoubleOrNull() ?: 0.0
        if (cleanName.isNotEmpty() && qty > 0.0 && price >= 0.0) {
            LineItem(name = cleanName.take(120), qty = qty, unitPrice = price)
        } else {
            null
        }
    }
    val subtotal = parsedLineItems.sumOf { it.lineTotal }
    val taxPct = (taxPercentText.toDoubleOrNull() ?: 0.0).coerceIn(0.0, 100.0)
    val taxAmount = subtotal * (taxPct / 100.0)
    val discountAmount = (discountText.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
    val totalAmount = (subtotal + taxAmount - discountAmount).coerceAtLeast(0.0)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(if (existingRecord == null) "Create Smart Bill" else "Edit ${existingRecord.invoiceNumber}")
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("editor_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                }
            )
        },
        modifier = modifier
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (existingRecord == null) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer
                        ),
                        shape = MaterialTheme.shapes.large
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Text(
                                    text = "AI Smart Fill from Text",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                            OutlinedTextField(
                                value = smartTextInput,
                                onValueChange = { smartTextInput = it },
                                placeholder = {
                                    Text("e.g. 2x Espresso $4.50, 1 Croissant $3.25 for Maya +15551234567")
                                },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ai_smart_fill_input")
                            )
                            if (textParseState is AiTaskState.Error) {
                                Text(
                                    text = textParseState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            Button(
                                onClick = { onParseOrderText(smartTextInput) },
                                enabled = textParseState !is AiTaskState.Loading && smartTextInput.isNotBlank(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("ai_smart_fill_button")
                            ) {
                                if (textParseState is AiTaskState.Loading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Parsing with Gemini...")
                                } else {
                                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Auto-Fill Bill with AI")
                                }
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RecordType.entries.forEach { type ->
                        FilterChip(
                            selected = recordType == type,
                            onClick = { recordType = type },
                            label = { Text(type.label) },
                            modifier = Modifier.testTag("type_chip_${type.name.lowercase()}")
                        )
                    }
                }

                OutlinedTextField(
                    value = partyName,
                    onValueChange = {
                        partyName = it
                        validationError = null
                    },
                    label = {
                        Text(if (recordType == RecordType.BILL) "Customer Name *" else "Merchant / Store Name *")
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("party_name_input")
                )

                OutlinedTextField(
                    value = partyPhone,
                    onValueChange = { partyPhone = it },
                    label = { Text("WhatsApp Phone (with country code)") },
                    placeholder = { Text("+15551234567") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("party_phone_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = invoiceNumber,
                        onValueChange = { invoiceNumber = it },
                        label = { Text("Reference #") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("invoice_number_input")
                    )
                    OutlinedTextField(
                        value = issueDateText,
                        onValueChange = { issueDateText = it },
                        label = { Text("Date") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("issue_date_input")
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Category",
                        style = MaterialTheme.typography.labelLarge
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(CATEGORY_OPTIONS) { cat ->
                            FilterChip(
                                selected = category == cat,
                                onClick = { category = cat },
                                label = { Text(cat) }
                            )
                        }
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Line Items",
                        style = MaterialTheme.typography.titleMedium
                    )
                    OutlinedButton(
                        onClick = { items.add(EditableLineItem(id = nextItemKey++)) },
                        enabled = items.size < 30,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("add_line_item_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add Item")
                    }
                }

                items.forEachIndexed { index, item ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = item.name,
                                    onValueChange = { newName ->
                                        items[index] = item.copy(name = newName)
                                    },
                                    label = { Text("Item ${index + 1} description") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("line_item_name_$index")
                                )
                                if (items.size > 1) {
                                    IconButton(
                                        onClick = { items.removeAt(index) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Remove item",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = item.qtyText,
                                    onValueChange = { newQty ->
                                        items[index] = item.copy(qtyText = newQty)
                                    },
                                    label = { Text("Qty") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("line_item_qty_$index")
                                )
                                OutlinedTextField(
                                    value = item.priceText,
                                    onValueChange = { newPrice ->
                                        items[index] = item.copy(priceText = newPrice)
                                    },
                                    label = { Text("Unit Price ($currency)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1.4f)
                                        .testTag("line_item_price_$index")
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = taxPercentText,
                        onValueChange = { taxPercentText = it },
                        label = { Text("Tax %") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tax_percent_input")
                    )
                    OutlinedTextField(
                        value = discountText,
                        onValueChange = { discountText = it },
                        label = { Text("Discount ($currency)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("discount_input")
                    )
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes / Due Date") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("notes_input")
                )

                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TotalRow("Subtotal", WhatsAppShareHelper.formatCurrency(currency, subtotal))
                        if (taxAmount > 0.0) {
                            TotalRow("Tax", WhatsAppShareHelper.formatCurrency(currency, taxAmount))
                        }
                        if (discountAmount > 0.0) {
                            TotalRow("Discount", "-${WhatsAppShareHelper.formatCurrency(currency, discountAmount)}")
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.2f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Grand Total",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = WhatsAppShareHelper.formatCurrency(currency, totalAmount),
                                style = MaterialTheme.typography.titleLarge,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                if (validationError != null) {
                    Text(
                        text = validationError ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Button(
                    onClick = {
                        if (partyName.isBlank()) {
                            validationError = "Please enter a customer or merchant name."
                            return@Button
                        }
                        if (parsedLineItems.isEmpty()) {
                            validationError = "Add at least one item with a name and price."
                            return@Button
                        }
                        val status = existingRecord?.parsedStatus ?: if (recordType == RecordType.RECEIPT) {
                            RecordStatus.LOGGED
                        } else {
                            RecordStatus.PENDING
                        }
                        val baseRecord = BillRecord(
                            id = existingRecord?.id ?: "",
                            userId = existingRecord?.userId ?: "",
                            recordType = recordType.name,
                            invoiceNumber = invoiceNumber.trim().ifEmpty { defaultInv },
                            partyName = partyName.trim(),
                            partyPhone = partyPhone.trim(),
                            category = category,
                            currency = currency,
                            status = status.name,
                            lineItems = parsedLineItems,
                            subtotal = subtotal,
                            taxPercent = taxPct,
                            taxAmount = taxAmount,
                            discountAmount = discountAmount,
                            totalAmount = totalAmount,
                            notes = notes.trim(),
                            whatsappMessage = existingRecord?.whatsappMessage ?: "",
                            aiSummary = aiSummary,
                            issueDateText = issueDateText.trim().ifEmpty { today },
                            sourceMethod = sourceMethod.name,
                            createdAt = existingRecord?.createdAt
                        )
                        val refreshedMsg = WhatsAppShareHelper.formatDefaultWhatsappMessage(
                            record = baseRecord,
                            businessName = profile.businessName,
                            paymentNote = profile.paymentNote
                        )
                        onSave(baseRecord.copy(whatsappMessage = refreshedMsg))
                    },
                    enabled = !isSaving,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("save_bill_button")
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Rounded.Check, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (existingRecord == null) "Save & Preview WhatsApp Bill" else "Save Changes")
                    }
                }

                Spacer(modifier = Modifier.height(32.dp))
            }
        }
    }
}

@Composable
private fun TotalRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = JetBrainsMonoFamily,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
}
