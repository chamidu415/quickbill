package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.BillRecord
import com.example.data.model.RecordStatus
import com.example.data.model.RecordType
import com.example.data.model.UiState
import com.example.data.model.UserBusinessProfile
import com.example.ui.components.BillRecordCard
import com.example.ui.components.LedgerSummaryHeroCard

private enum class LedgerFilter(val label: String) {
    ALL("All"),
    BILLS("Bills"),
    RECEIPTS("Receipts"),
    PENDING("Pending"),
    PAID("Paid")
}

@Composable
fun LedgerHomeScreen(
    recordsState: UiState<List<BillRecord>>,
    profile: UserBusinessProfile,
    onOpenRecord: (String) -> Unit,
    onCreateBill: () -> Unit,
    onOpenScanner: () -> Unit,
    onQuickWhatsApp: (BillRecord) -> Unit,
    onMarkPaid: (BillRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(LedgerFilter.ALL) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        when (recordsState) {
            is UiState.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.testTag("ledger_loading"))
                }
            }

            is UiState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Text(
                            text = recordsState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            }

            is UiState.Success -> {
                val allRecords = recordsState.data
                val filteredRecords = remember(allRecords, searchQuery, activeFilter) {
                    allRecords.filter { record ->
                        val matchesFilter = when (activeFilter) {
                            LedgerFilter.ALL -> true
                            LedgerFilter.BILLS -> record.parsedType == RecordType.BILL
                            LedgerFilter.RECEIPTS -> record.parsedType == RecordType.RECEIPT
                            LedgerFilter.PENDING -> record.parsedStatus == RecordStatus.PENDING ||
                                record.parsedStatus == RecordStatus.SENT
                            LedgerFilter.PAID -> record.parsedStatus == RecordStatus.PAID
                        }
                        val q = searchQuery.trim()
                        val matchesQuery = q.isEmpty() ||
                            record.partyName.contains(q, ignoreCase = true) ||
                            record.invoiceNumber.contains(q, ignoreCase = true) ||
                            record.category.contains(q, ignoreCase = true) ||
                            record.partyPhone.contains(q, ignoreCase = true)
                        matchesFilter && matchesQuery
                    }
                }

                val billsOnly = remember(allRecords) {
                    allRecords.filter { it.parsedType == RecordType.BILL }
                }
                val totalBilled = billsOnly.sumOf { it.totalAmount }
                val totalCollected = billsOnly
                    .filter { it.parsedStatus == RecordStatus.PAID }
                    .sumOf { it.totalAmount }
                val totalPending = billsOnly
                    .filter { it.parsedStatus == RecordStatus.PENDING || it.parsedStatus == RecordStatus.SENT }
                    .sumOf { it.totalAmount }
                val receiptCount = allRecords.count { it.parsedType == RecordType.RECEIPT }

                LazyColumn(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxSize()
                        .testTag("ledger_list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        LedgerSummaryHeroCard(
                            businessName = profile.businessName,
                            currency = profile.defaultCurrency,
                            totalBilled = totalBilled,
                            totalCollected = totalCollected,
                            totalPending = totalPending,
                            receiptCount = receiptCount
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search customer, merchant, or invoice #") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Search, contentDescription = null)
                            },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Rounded.Clear, contentDescription = "Clear search")
                                    }
                                }
                            },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ledger_search_input")
                        )
                    }

                    item {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(LedgerFilter.entries) { filter ->
                                FilterChip(
                                    selected = activeFilter == filter,
                                    onClick = { activeFilter = filter },
                                    label = { Text(filter.label) },
                                    modifier = Modifier.testTag("filter_chip_${filter.name.lowercase()}")
                                )
                            }
                        }
                    }

                    if (filteredRecords.isEmpty()) {
                        item {
                            EmptyLedgerCard(
                                hasAnyRecords = allRecords.isNotEmpty(),
                                onCreateBill = onCreateBill,
                                onOpenScanner = onOpenScanner
                            )
                        }
                    } else {
                        items(
                            items = filteredRecords,
                            key = { it.id }
                        ) { record ->
                            BillRecordCard(
                                record = record,
                                onClick = { onOpenRecord(record.id) },
                                onQuickWhatsApp = { onQuickWhatsApp(record) },
                                onMarkPaid = { onMarkPaid(record) }
                            )
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(72.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLedgerCard(
    hasAnyRecords: Boolean,
    onCreateBill: () -> Unit,
    onOpenScanner: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_receipts),
                contentDescription = stringResource(R.string.cd_empty_ledger),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .clip(MaterialTheme.shapes.medium)
            )
            Text(
                text = if (hasAnyRecords) "No matching bills or receipts" else "Your Smart Ledger is ready",
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center
            )
            Text(
                text = if (hasAnyRecords) {
                    "Try clearing your search or switching filter chips."
                } else {
                    "Create a customer bill to share on WhatsApp, or scan a paper receipt using Gemini AI."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (!hasAnyRecords) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenScanner,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("empty_scan_button")
                    ) {
                        Icon(
                            Icons.Rounded.DocumentScanner,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("AI Scan")
                    }
                    Button(
                        onClick = onCreateBill,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("empty_create_button")
                    ) {
                        Icon(
                            Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("New Bill")
                    }
                }
            }
        }
    }
}
