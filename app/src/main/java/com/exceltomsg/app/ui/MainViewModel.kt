package com.exceltomsg.app.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.exceltomsg.app.data.CsvParser
import com.exceltomsg.app.data.GoogleSheetFetcher
import com.exceltomsg.app.data.XlsxParser
import com.exceltomsg.app.model.ColumnDetector
import com.exceltomsg.app.model.ContactMessageRow
import com.exceltomsg.app.model.RowSendStatus
import com.exceltomsg.app.model.SendMode
import com.exceltomsg.app.model.SheetTab
import com.exceltomsg.app.model.WorkbookData
import com.exceltomsg.app.sms.DirectSmsDispatcher
import com.exceltomsg.app.sms.SmsResult
import com.exceltomsg.app.sms.launchSmsComposer
import com.exceltomsg.app.sms.launchWhatsAppChat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

data class MainUiState(
    val isLoadingSheet: Boolean = false,
    val googleSheetUrl: String = "",
    val workbookData: WorkbookData? = null,
    val selectedSheetIndex: Int = 0,
    val hasHeader: Boolean = true,
    val phoneColIndex: Int = 0,
    val messageColIndex: Int = 1,
    val columnHeaders: List<String> = emptyList(),
    val rows: List<ContactMessageRow> = emptyList(),
    val selectCountInput: String = "",
    val rangeStartInput: String = "1",
    val rangeEndInput: String = "",
    val sendMode: SendMode = SendMode.DIRECT_SMS,
    val delaySeconds: Float = 1.5f,
    val isSending: Boolean = false,
    val sentCount: Int = 0,
    val failedCount: Int = 0,
    val totalToSend: Int = 0,
    val statusBanner: String? = null,
    val errorMessage: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val smsDispatcher = DirectSmsDispatcher(application.applicationContext)
    private var sendJob: Job? = null

    fun updateGoogleSheetUrl(url: String) {
        _uiState.update { it.copy(googleSheetUrl = url, errorMessage = null) }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun loadFromFileUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSheet = true, errorMessage = null, statusBanner = null) }
            try {
                val context = getApplication<Application>()
                val displayName = queryFileName(uri) ?: "Selected File"
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Unable to open selected file.")
                }

                val isZipXlsx = bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
                val lowerName = displayName.lowercase()

                val sheets = withContext(Dispatchers.Default) {
                    when {
                        lowerName.endsWith(".xls") && !isZipXlsx -> {
                            throw IllegalArgumentException(
                                "Legacy .xls binary format is not supported directly. Please save as .xlsx or .csv and re-import."
                            )
                        }
                        lowerName.endsWith(".xlsx") || isZipXlsx -> {
                            XlsxParser.parseWorkbook(ByteArrayInputStream(bytes))
                        }
                        else -> {
                            val csvRows = CsvParser.parse(ByteArrayInputStream(bytes))
                            listOf(SheetTab(name = displayName, rows = csvRows))
                        }
                    }
                }

                val firstNonEmptyIdx = sheets.indexOfFirst { it.rows.isNotEmpty() }.coerceAtLeast(0)
                applyLoadedWorkbook(
                    workbookData = WorkbookData(sourceLabel = displayName, sheets = sheets),
                    initialSheetIndex = firstNonEmptyIdx
                )
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingSheet = false,
                        errorMessage = e.localizedMessage ?: "Failed to read file."
                    )
                }
            }
        }
    }

    fun loadFromGoogleSheet() {
        val url = _uiState.value.googleSheetUrl.trim()
        if (url.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Paste a Google Sheets link first.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSheet = true, errorMessage = null, statusBanner = null) }
            try {
                val result = GoogleSheetFetcher.fetchWorkbook(url)
                applyLoadedWorkbook(
                    workbookData = WorkbookData(sourceLabel = "Google Sheet", sheets = result.sheets),
                    initialSheetIndex = result.initialSheetIndex
                )
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingSheet = false,
                        errorMessage = e.localizedMessage ?: "Failed to fetch Google Sheet."
                    )
                }
            }
        }
    }

    private fun applyLoadedWorkbook(workbookData: WorkbookData, initialSheetIndex: Int) {
        if (workbookData.sheets.isEmpty() || workbookData.sheets.all { it.rows.isEmpty() }) {
            _uiState.update {
                it.copy(
                    isLoadingSheet = false,
                    errorMessage = "No non-empty rows found in ${workbookData.sourceLabel}."
                )
            }
            return
        }

        val safeIndex = initialSheetIndex.coerceIn(0, workbookData.sheets.lastIndex)
        activateSheet(workbookData = workbookData, sheetIndex = safeIndex)
    }

    fun selectSheet(sheetIndex: Int) {
        if (_uiState.value.isSending) return
        val workbook = _uiState.value.workbookData ?: return
        if (sheetIndex !in workbook.sheets.indices) return
        activateSheet(workbookData = workbook, sheetIndex = sheetIndex)
    }

    private fun activateSheet(workbookData: WorkbookData, sheetIndex: Int) {
        val activeSheet = workbookData.sheets[sheetIndex]
        if (activeSheet.rows.isEmpty()) {
            _uiState.update {
                it.copy(
                    isLoadingSheet = false,
                    workbookData = workbookData,
                    selectedSheetIndex = sheetIndex,
                    hasHeader = false,
                    phoneColIndex = 0,
                    messageColIndex = 0,
                    columnHeaders = emptyList(),
                    rows = emptyList(),
                    selectCountInput = "0",
                    rangeStartInput = "",
                    rangeEndInput = "",
                    sentCount = 0,
                    failedCount = 0,
                    totalToSend = 0,
                    statusBanner = "Sheet '${activeSheet.name}' has no rows. Pick another sheet."
                )
            }
            return
        }

        val hasHeader = ColumnDetector.looksLikeHeader(activeSheet.rows.first())
        val (phoneCol, msgCol) = ColumnDetector.detectPhoneAndMessageColumns(activeSheet.rows, hasHeader)
        rebuildRows(
            workbookData = workbookData,
            sheetIndex = sheetIndex,
            hasHeader = hasHeader,
            phoneCol = phoneCol,
            messageCol = msgCol,
            selectAllByDefault = true
        )
    }

    fun toggleHasHeader(hasHeader: Boolean) {
        val state = _uiState.value
        val workbook = state.workbookData ?: return
        val activeSheet = workbook.sheets.getOrNull(state.selectedSheetIndex) ?: return
        val (phoneCol, msgCol) = ColumnDetector.detectPhoneAndMessageColumns(activeSheet.rows, hasHeader)
        rebuildRows(
            workbookData = workbook,
            sheetIndex = state.selectedSheetIndex,
            hasHeader = hasHeader,
            phoneCol = phoneCol,
            messageCol = msgCol,
            selectAllByDefault = true
        )
    }

    fun swapColumns() {
        val state = _uiState.value
        val workbook = state.workbookData ?: return
        rebuildRows(
            workbookData = workbook,
            sheetIndex = state.selectedSheetIndex,
            hasHeader = state.hasHeader,
            phoneCol = state.messageColIndex,
            messageCol = state.phoneColIndex,
            selectAllByDefault = false
        )
    }

    fun setColumns(phoneCol: Int, messageCol: Int) {
        val state = _uiState.value
        val workbook = state.workbookData ?: return
        rebuildRows(
            workbookData = workbook,
            sheetIndex = state.selectedSheetIndex,
            hasHeader = state.hasHeader,
            phoneCol = phoneCol,
            messageCol = messageCol,
            selectAllByDefault = false
        )
    }

    private fun rebuildRows(
        workbookData: WorkbookData,
        sheetIndex: Int,
        hasHeader: Boolean,
        phoneCol: Int,
        messageCol: Int,
        selectAllByDefault: Boolean
    ) {
        val activeSheet = workbookData.sheets[sheetIndex]
        val rawRows = activeSheet.rows
        val maxCols = rawRows.maxOfOrNull { it.size } ?: 0
        val maxColIndex = (maxCols - 1).coerceAtLeast(0)
        val safePhoneCol = phoneCol.coerceIn(0, maxColIndex)
        val safeMsgCol = messageCol.coerceIn(0, maxColIndex)

        val headers = if (hasHeader && rawRows.isNotEmpty()) {
            (0 until maxCols).map { col ->
                rawRows.first().getOrNull(col)?.takeIf { it.isNotBlank() }
                    ?: "Column ${col + 1}"
            }
        } else {
            (0 until maxCols).map { col -> "Column ${col + 1}" }
        }

        val dataRows = if (hasHeader) rawRows.drop(1) else rawRows
        val previousSelection = if (!selectAllByDefault && sheetIndex == _uiState.value.selectedSheetIndex) {
            _uiState.value.rows.associate { it.id to it.selected }
        } else {
            emptyMap()
        }

        val mapped = dataRows.mapIndexedNotNull { index, row ->
            val phone = row.getOrNull(safePhoneCol).orEmpty().trim()
            val msg = row.getOrNull(safeMsgCol).orEmpty().trim()
            if (phone.isEmpty() && msg.isEmpty()) {
                null
            } else {
                val id = index + 1
                ContactMessageRow(
                    id = id,
                    rowNumber = id,
                    phoneNumber = phone,
                    message = msg,
                    selected = if (selectAllByDefault) true else (previousSelection[id] ?: true)
                )
            }
        }

        val defaultCount = mapped.size.toString()
        val sheetLabel = if (workbookData.sheets.size > 1) {
            "${workbookData.sourceLabel} • ${activeSheet.name}"
        } else {
            workbookData.sourceLabel
        }

        _uiState.update {
            it.copy(
                isLoadingSheet = false,
                workbookData = workbookData,
                selectedSheetIndex = sheetIndex,
                hasHeader = hasHeader,
                phoneColIndex = safePhoneCol,
                messageColIndex = safeMsgCol,
                columnHeaders = headers,
                rows = mapped,
                selectCountInput = defaultCount,
                rangeStartInput = if (mapped.isNotEmpty()) "1" else "",
                rangeEndInput = defaultCount,
                sentCount = 0,
                failedCount = 0,
                totalToSend = 0,
                statusBanner = "Loaded ${mapped.size} rows from $sheetLabel"
            )
        }
    }

    fun updateSelectCountInput(value: String) {
        val filtered = value.filter { it.isDigit() }
        _uiState.update { it.copy(selectCountInput = filtered) }
    }

    fun updateRangeStartInput(value: String) {
        val filtered = value.filter { it.isDigit() }
        _uiState.update { it.copy(rangeStartInput = filtered) }
    }

    fun updateRangeEndInput(value: String) {
        val filtered = value.filter { it.isDigit() }
        _uiState.update { it.copy(rangeEndInput = filtered) }
    }

    fun applySelectFirstN() {
        val count = _uiState.value.selectCountInput.toIntOrNull() ?: 0
        _uiState.update { state ->
            val clamped = count.coerceIn(0, state.rows.size)
            val updated = state.rows.mapIndexed { idx, row ->
                row.copy(selected = idx < clamped)
            }
            state.copy(
                rows = updated,
                selectCountInput = clamped.toString(),
                statusBanner = "Selected first $clamped row(s)."
            )
        }
    }

    fun applySelectRange() {
        val state = _uiState.value
        if (state.rows.isEmpty()) return
        val start = (state.rangeStartInput.toIntOrNull() ?: 1).coerceIn(1, state.rows.size)
        val end = (state.rangeEndInput.toIntOrNull() ?: state.rows.size).coerceIn(start, state.rows.size)
        _uiState.update { curr ->
            val updated = curr.rows.mapIndexed { idx, row ->
                val rowPos = idx + 1
                row.copy(selected = rowPos in start..end)
            }
            curr.copy(
                rows = updated,
                rangeStartInput = start.toString(),
                rangeEndInput = end.toString(),
                statusBanner = "Selected rows $start to $end (${end - start + 1} rows)."
            )
        }
    }

    fun selectAllRows() {
        _uiState.update { state ->
            state.copy(rows = state.rows.map { it.copy(selected = true) })
        }
    }

    fun clearRowSelection() {
        _uiState.update { state ->
            state.copy(rows = state.rows.map { it.copy(selected = false) })
        }
    }

    fun toggleRowSelected(rowId: Int) {
        if (_uiState.value.isSending) return
        _uiState.update { state ->
            state.copy(
                rows = state.rows.map { row ->
                    if (row.id == rowId) row.copy(selected = !row.selected) else row
                }
            )
        }
    }

    fun setSendMode(mode: SendMode) {
        if (_uiState.value.isSending) return
        _uiState.update { it.copy(sendMode = mode) }
    }

    fun setDelaySeconds(seconds: Float) {
        _uiState.update { it.copy(delaySeconds = seconds.coerceIn(0.5f, 10f)) }
    }

    fun resetAllStatuses() {
        if (_uiState.value.isSending) return
        _uiState.update { state ->
            state.copy(
                rows = state.rows.map {
                    it.copy(status = RowSendStatus.PENDING, statusDetail = "")
                },
                sentCount = 0,
                failedCount = 0,
                totalToSend = 0,
                statusBanner = null
            )
        }
    }

    fun startDirectSmsBatch() {
        val state = _uiState.value
        if (state.isSending) return
        val targets = state.rows.filter { it.selected }
        if (targets.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Select at least 1 row to send.") }
            return
        }

        sendJob = viewModelScope.launch {
            _uiState.update { curr ->
                val targetIds = targets.map { it.id }.toSet()
                curr.copy(
                    isSending = true,
                    sentCount = 0,
                    failedCount = 0,
                    totalToSend = targets.size,
                    errorMessage = null,
                    statusBanner = "Sending 0 / ${targets.size} messages...",
                    rows = curr.rows.map { row ->
                        if (row.id in targetIds) {
                            row.copy(status = RowSendStatus.PENDING, statusDetail = "")
                        } else {
                            row
                        }
                    }
                )
            }

            smsDispatcher.startSession()
            try {
                var sent = 0
                var failed = 0
                val delayMs = (_uiState.value.delaySeconds * 1000).toLong()

                for ((index, target) in targets.withIndex()) {
                    if (!isActive) break

                    updateRowStatus(target.id, RowSendStatus.SENDING, "Sending...")

                    val result = smsDispatcher.sendSms(target.phoneNumber, target.message)
                    when (result) {
                        is SmsResult.Success -> {
                            sent++
                            updateRowStatus(target.id, RowSendStatus.SENT, "Sent")
                        }
                        is SmsResult.Failure -> {
                            failed++
                            updateRowStatus(target.id, RowSendStatus.FAILED, result.reason)
                        }
                    }

                    _uiState.update {
                        it.copy(
                            sentCount = sent,
                            failedCount = failed,
                            statusBanner = "Progress: ${index + 1} / ${targets.size} (Sent: $sent, Failed: $failed)"
                        )
                    }

                    if (index < targets.lastIndex && isActive) {
                        delay(delayMs)
                    }
                }

                _uiState.update {
                    it.copy(
                        isSending = false,
                        statusBanner = "Finished: $sent sent, $failed failed out of ${targets.size} selected."
                    )
                }
            } finally {
                smsDispatcher.endSession()
                _uiState.update { it.copy(isSending = false) }
            }
        }
    }

    fun stopSending() {
        sendJob?.cancel()
        sendJob = null
        smsDispatcher.endSession()
        _uiState.update {
            it.copy(
                isSending = false,
                statusBanner = "Sending stopped by user."
            )
        }
    }

    fun openNextExternalRow() {
        val state = _uiState.value
        val next = state.rows.firstOrNull { it.selected && it.status == RowSendStatus.PENDING }
        if (next == null) {
            _uiState.update {
                it.copy(statusBanner = "All selected rows have already been opened.")
            }
            return
        }
        openExternalForRow(next)
    }

    fun openExternalForRow(row: ContactMessageRow) {
        val context = getApplication<Application>()
        val result = when (_uiState.value.sendMode) {
            SendMode.SMS_APP -> launchSmsComposer(context, row.phoneNumber, row.message)
            SendMode.WHATSAPP -> launchWhatsAppChat(context, row.phoneNumber, row.message)
            SendMode.DIRECT_SMS -> return
        }

        result.onSuccess {
            updateRowStatus(row.id, RowSendStatus.SENT, "Opened in ${_uiState.value.sendMode.label}")
        }.onFailure { err ->
            updateRowStatus(row.id, RowSendStatus.FAILED, err.localizedMessage ?: "Cannot open app")
            _uiState.update {
                it.copy(errorMessage = err.localizedMessage ?: "Failed to open external app.")
            }
        }
    }

    private fun updateRowStatus(rowId: Int, status: RowSendStatus, detail: String) {
        _uiState.update { state ->
            state.copy(
                rows = state.rows.map { row ->
                    if (row.id == rowId) row.copy(status = status, statusDetail = detail) else row
                }
            )
        }
    }

    private fun queryFileName(uri: Uri): String? {
        val resolver = getApplication<Application>().contentResolver
        return resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else {
                null
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        smsDispatcher.endSession()
    }
}
