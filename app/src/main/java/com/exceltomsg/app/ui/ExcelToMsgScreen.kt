package com.exceltomsg.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.exceltomsg.app.model.ContactMessageRow
import com.exceltomsg.app.model.RowSendStatus
import com.exceltomsg.app.model.SendMode
import com.exceltomsg.app.model.SheetTab
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExcelToMsgScreen(
    state: MainUiState,
    onPickFile: () -> Unit,
    onGoogleUrlChange: (String) -> Unit,
    onLoadGoogleSheet: () -> Unit,
    onSelectPhoneSheet: (Int) -> Unit,
    onSelectMessageSheet: (Int) -> Unit,
    onTogglePhoneHeader: (Boolean) -> Unit,
    onToggleMessageHeader: (Boolean) -> Unit,
    onSelectPhoneColumn: (Int) -> Unit,
    onSelectMessageColumn: (Int) -> Unit,
    onSwapSources: () -> Unit,
    onToggleRepeatSingleMessage: (Boolean) -> Unit,
    onCountInputChange: (String) -> Unit,
    onApplyFirstN: () -> Unit,
    onRangeStartChange: (String) -> Unit,
    onRangeEndChange: (String) -> Unit,
    onApplyRange: () -> Unit,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit,
    onToggleRow: (Int) -> Unit,
    onSendModeChange: (SendMode) -> Unit,
    onDelayChange: (Float) -> Unit,
    onStartDirectSms: () -> Unit,
    onStopSending: () -> Unit,
    onOpenNextExternal: () -> Unit,
    onOpenRowExternal: (ContactMessageRow) -> Unit,
    onResetStatuses: () -> Unit,
    onDismissError: () -> Unit
) {
    val selectedCount = state.rows.count { it.selected }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("ExcelToMsg", fontWeight = FontWeight.Bold)
                        Text(
                            text = "Bulk SMS from Excel & Google Sheets",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                ),
                actions = {
                    if (state.rows.isNotEmpty() && !state.isSending) {
                        IconButton(onClick = onResetStatuses) {
                            Icon(Icons.Default.Refresh, contentDescription = "Reset statuses")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Error Banner
            if (state.errorMessage != null) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.Error,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = state.errorMessage,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onDismissError) {
                                Text("OK")
                            }
                        }
                    }
                }
            }

            // Status Banner
            if (state.statusBanner != null) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = state.statusBanner,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
            }

            // 1. Source Picker Card
            item {
                SourceCard(
                    googleUrl = state.googleSheetUrl,
                    isLoading = state.isLoadingSheet,
                    isSending = state.isSending,
                    onPickFile = onPickFile,
                    onGoogleUrlChange = onGoogleUrlChange,
                    onLoadGoogleSheet = onLoadGoogleSheet
                )
            }

            // 2. Sheet, Column Mapping & Row Selection Card
            if (state.workbookData != null) {
                item {
                    SelectionAndMappingCard(
                        state = state,
                        selectedCount = selectedCount,
                        onSelectPhoneSheet = onSelectPhoneSheet,
                        onSelectMessageSheet = onSelectMessageSheet,
                        onTogglePhoneHeader = onTogglePhoneHeader,
                        onToggleMessageHeader = onToggleMessageHeader,
                        onSelectPhoneColumn = onSelectPhoneColumn,
                        onSelectMessageColumn = onSelectMessageColumn,
                        onSwapSources = onSwapSources,
                        onToggleRepeatSingleMessage = onToggleRepeatSingleMessage,
                        onCountInputChange = onCountInputChange,
                        onApplyFirstN = onApplyFirstN,
                        onRangeStartChange = onRangeStartChange,
                        onRangeEndChange = onRangeEndChange,
                        onApplyRange = onApplyRange,
                        onSelectAll = onSelectAll,
                        onClearAll = onClearAll
                    )
                }
            }

            if (state.rows.isNotEmpty()) {
                // 3. Send Controls Card
                item {
                    SendControlsCard(
                        state = state,
                        selectedCount = selectedCount,
                        onSendModeChange = onSendModeChange,
                        onDelayChange = onDelayChange,
                        onStartDirectSms = onStartDirectSms,
                        onStopSending = onStopSending,
                        onOpenNextExternal = onOpenNextExternal
                    )
                }

                // 4. Rows Header
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Rows (${state.rows.size}) • Selected: $selectedCount",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Tap row to toggle",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // 5. Row Items
                items(state.rows, key = { it.id }) { row ->
                    ContactRowCard(
                        row = row,
                        sendMode = state.sendMode,
                        isSending = state.isSending,
                        onToggle = { onToggleRow(row.id) },
                        onOpenExternal = { onOpenRowExternal(row) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceCard(
    googleUrl: String,
    isLoading: Boolean,
    isSending: Boolean,
    onPickFile: () -> Unit,
    onGoogleUrlChange: (String) -> Unit,
    onLoadGoogleSheet: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "1. Load Excel or Google Sheet",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )

            Button(
                onClick = onPickFile,
                enabled = !isLoading && !isSending,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.UploadFile, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Pick Excel (.xlsx) or CSV File")
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = googleUrl,
                    onValueChange = onGoogleUrlChange,
                    label = { Text("Google Sheet URL (Anyone with link)") },
                    placeholder = { Text("https://docs.google.com/spreadsheets/d/...") },
                    singleLine = true,
                    enabled = !isLoading && !isSending,
                    leadingIcon = { Icon(Icons.Default.Link, contentDescription = null) },
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = onLoadGoogleSheet,
                    enabled = !isLoading && !isSending && googleUrl.isNotBlank()
                ) {
                    Text("Load")
                }
            }

            if (isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun SelectionAndMappingCard(
    state: MainUiState,
    selectedCount: Int,
    onSelectPhoneSheet: (Int) -> Unit,
    onSelectMessageSheet: (Int) -> Unit,
    onTogglePhoneHeader: (Boolean) -> Unit,
    onToggleMessageHeader: (Boolean) -> Unit,
    onSelectPhoneColumn: (Int) -> Unit,
    onSelectMessageColumn: (Int) -> Unit,
    onSwapSources: () -> Unit,
    onToggleRepeatSingleMessage: (Boolean) -> Unit,
    onCountInputChange: (String) -> Unit,
    onApplyFirstN: () -> Unit,
    onRangeStartChange: (String) -> Unit,
    onRangeEndChange: (String) -> Unit,
    onApplyRange: () -> Unit,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit
) {
    val sheets = state.workbookData?.sheets.orEmpty()
    val sameSheet = state.phoneSheetIndex == state.messageSheetIndex

    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "2. Sheet, Columns & Row Selection",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                TextButton(
                    onClick = onSwapSources,
                    enabled = !state.isSending,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Icon(
                        Icons.Default.SwapHoriz,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Swap")
                }
            }

            if (sheets.isNotEmpty()) {
                FieldSourceSection(
                    title = "Mobile Number Source",
                    sheets = sheets,
                    selectedSheetIndex = state.phoneSheetIndex,
                    headers = state.phoneColumnHeaders,
                    selectedColumnIndex = state.phoneColIndex,
                    hasHeader = state.phoneHasHeader,
                    showHeaderSwitch = true,
                    headerSwitchLabel = if (sameSheet) "First row is header (both)" else "First row is header",
                    enabled = !state.isSending,
                    onSelectSheet = onSelectPhoneSheet,
                    onSelectColumn = onSelectPhoneColumn,
                    onToggleHeader = onTogglePhoneHeader
                )

                FieldSourceSection(
                    title = "Message Source",
                    sheets = sheets,
                    selectedSheetIndex = state.messageSheetIndex,
                    headers = state.messageColumnHeaders,
                    selectedColumnIndex = state.messageColIndex,
                    hasHeader = state.messageHasHeader,
                    showHeaderSwitch = !sameSheet,
                    headerSwitchLabel = "First row is header",
                    enabled = !state.isSending,
                    onSelectSheet = onSelectMessageSheet,
                    onSelectColumn = onSelectMessageColumn,
                    onToggleHeader = onToggleMessageHeader
                )
            }

            if (sameSheet && state.phoneColumnHeaders.size > 1 && state.phoneColIndex == state.messageColIndex) {
                Text(
                    text = "Note: Mobile Number and Message currently point to the same column.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (state.canRepeatSingleMessage) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Use this single message for all numbers",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = state.repeatSingleMessage,
                        onCheckedChange = onToggleRepeatSingleMessage,
                        enabled = !state.isSending
                    )
                }
            }

            if (state.rows.isNotEmpty()) {
                HorizontalDivider()

                // Select First N rows
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = state.selectCountInput,
                        onValueChange = onCountInputChange,
                        label = { Text("Number of rows (first N)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        enabled = !state.isSending,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = onApplyFirstN,
                        enabled = !state.isSending
                    ) {
                        Text("Select N")
                    }
                }

                // Select Range
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = state.rangeStartInput,
                        onValueChange = onRangeStartChange,
                        label = { Text("From row") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        enabled = !state.isSending,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = state.rangeEndInput,
                        onValueChange = onRangeEndChange,
                        label = { Text("To row") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        enabled = !state.isSending,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = onApplyRange,
                        enabled = !state.isSending
                    ) {
                        Text("Range")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onSelectAll,
                        enabled = !state.isSending,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.SelectAll, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("All (${state.rows.size})")
                    }
                    OutlinedButton(
                        onClick = onClearAll,
                        enabled = !state.isSending,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ClearAll, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear ($selectedCount)")
                    }
                }
            } else {
                Text(
                    text = "No data rows found for the selected sheet/column combination.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun FieldSourceSection(
    title: String,
    sheets: List<SheetTab>,
    selectedSheetIndex: Int,
    headers: List<String>,
    selectedColumnIndex: Int,
    hasHeader: Boolean,
    showHeaderSwitch: Boolean,
    headerSwitchLabel: String,
    enabled: Boolean,
    onSelectSheet: (Int) -> Unit,
    onSelectColumn: (Int) -> Unit,
    onToggleHeader: (Boolean) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                if (showHeaderSwitch && headers.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = headerSwitchLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(6.dp))
                        Switch(
                            checked = hasHeader,
                            onCheckedChange = onToggleHeader,
                            enabled = enabled
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SheetDropdown(
                    sheets = sheets,
                    selectedIndex = selectedSheetIndex,
                    enabled = enabled,
                    onSelected = onSelectSheet,
                    modifier = Modifier.weight(1f)
                )

                if (headers.isNotEmpty()) {
                    ColumnDropdown(
                        label = "Column (${headers.size})",
                        headers = headers,
                        selectedIndex = selectedColumnIndex,
                        enabled = enabled,
                        onSelected = onSelectColumn,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetDropdown(
    sheets: List<SheetTab>,
    selectedIndex: Int,
    enabled: Boolean,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val activeSheet = sheets.getOrNull(selectedIndex)
    val labelText = if (sheets.size > 1) {
        "Sheet (${selectedIndex + 1}/${sheets.size})"
    } else {
        "Sheet"
    }

    Box(modifier = modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = labelText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = activeSheet?.name ?: "Sheet 1",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                }
                Icon(
                    Icons.Default.ArrowDropDown,
                    contentDescription = "Choose sheet",
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            sheets.forEachIndexed { idx, sheet ->
                DropdownMenuItem(
                    text = { Text("${idx + 1}. ${sheet.name} (${sheet.rows.size} rows)") },
                    onClick = {
                        expanded = false
                        onSelected(idx)
                    }
                )
            }
        }
    }
}

@Composable
private fun ColumnDropdown(
    label: String,
    headers: List<String>,
    selectedIndex: Int,
    enabled: Boolean,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val currentTitle = headers.getOrNull(selectedIndex) ?: "Column ${selectedIndex + 1}"

    Box(modifier = modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${selectedIndex + 1}. $currentTitle",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                }
                Icon(
                    Icons.Default.ArrowDropDown,
                    contentDescription = "Select column",
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            headers.forEachIndexed { idx, title ->
                DropdownMenuItem(
                    text = { Text("Col ${idx + 1}: $title") },
                    onClick = {
                        expanded = false
                        onSelected(idx)
                    }
                )
            }
        }
    }
}

@Composable
private fun SendControlsCard(
    state: MainUiState,
    selectedCount: Int,
    onSendModeChange: (SendMode) -> Unit,
    onDelayChange: (Float) -> Unit,
    onStartDirectSms: () -> Unit,
    onStopSending: () -> Unit,
    onOpenNextExternal: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "3. Send Messages",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                SendMode.entries.forEach { mode ->
                    FilterChip(
                        selected = state.sendMode == mode,
                        onClick = { onSendModeChange(mode) },
                        enabled = !state.isSending,
                        label = { Text(mode.label) }
                    )
                }
            }

            if (state.sendMode == SendMode.DIRECT_SMS) {
                Column {
                    Text(
                        text = "Delay between SMS: ${String.format(Locale.US, "%.1f", state.delaySeconds)}s",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = state.delaySeconds,
                        onValueChange = onDelayChange,
                        valueRange = 0.5f..5.0f,
                        steps = 8,
                        enabled = !state.isSending
                    )
                }

                if (state.isSending) {
                    val progress = if (state.totalToSend > 0) {
                        (state.sentCount + state.failedCount).toFloat() / state.totalToSend.toFloat()
                    } else 0f
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = onStopSending,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Stop Sending")
                    }
                } else {
                    Button(
                        onClick = onStartDirectSms,
                        enabled = selectedCount > 0,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Send SMS to $selectedCount Selected Row(s)")
                    }
                }
            } else {
                Text(
                    text = "Opens each selected row in ${state.sendMode.label} with the message pre-filled.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onOpenNextExternal,
                    enabled = selectedCount > 0,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Open Next Selected in ${state.sendMode.label}")
                }
            }
        }
    }
}

@Composable
private fun ContactRowCard(
    row: ContactMessageRow,
    sendMode: SendMode,
    isSending: Boolean,
    onToggle: () -> Unit,
    onOpenExternal: () -> Unit
) {
    val (statusColor, statusText) = when (row.status) {
        RowSendStatus.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant to "Pending"
        RowSendStatus.SENDING -> MaterialTheme.colorScheme.primary to "Sending..."
        RowSendStatus.SENT -> Color(0xFF1B873F) to (row.statusDetail.ifEmpty { "Sent" })
        RowSendStatus.FAILED -> MaterialTheme.colorScheme.error to (row.statusDetail.ifEmpty { "Failed" })
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !isSending, onClick = onToggle),
        colors = CardDefaults.cardColors(
            containerColor = if (row.selected) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = row.selected,
                onCheckedChange = { if (!isSending) onToggle() },
                enabled = !isSending
            )

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "#${row.rowNumber}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = row.phoneNumber.ifEmpty { "(Missing number)" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (row.phoneNumber.isEmpty()) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                }

                Spacer(Modifier.height(2.dp))

                Text(
                    text = row.message.ifEmpty { "(Empty message)" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(Modifier.height(4.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    val icon = when (row.status) {
                        RowSendStatus.SENT -> Icons.Default.CheckCircle
                        RowSendStatus.FAILED -> Icons.Default.Error
                        else -> Icons.Default.Schedule
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor
                    )
                }
            }

            if (sendMode != SendMode.DIRECT_SMS) {
                IconButton(onClick = onOpenExternal) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Open in ${sendMode.label}",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}
