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
import com.exceltomsg.app.model.RowPairer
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
    val phoneSheetIndex: Int = 0,
    val phoneHasHeader: Boolean = true,
    val phoneColIndex: Int = 0,
    val phoneColumnHeaders: List<String> = emptyList(),
    val messageSheetIndex: Int = 0,
    val messageHasHeader: Boolean = true,
    val messageColIndex: Int = 1,
    val messageColumnHeaders: List<String> = emptyList(),
    val repeatSingleMessage: Boolean = false,
    val canRepeatSingleMessage: Boolean = false,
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
        val initialSheet = workbookData.sheets[safeIndex]
        val hasHeader = if (initialSheet.rows.isNotEmpty()) {
            ColumnDetector.looksLikeHeader(initialSheet.rows.first())
        } else {
            false
        }
        val (phoneCol, msgCol) = ColumnDetector.detectPhoneAndMessageColumns(initialSheet.rows, hasHeader)

        rebuildRows(
            workbookData = workbookData,
            phoneSheetIndex = safeIndex,
            phoneHasHeader = hasHeader,
            phoneCol = phoneCol,
            messageSheetIndex = safeIndex,
            messageHasHeader = hasHeader,
            messageCol = msgCol,
            repeatSingleMessage = false,
            selectAllByDefault = true
        )
    }

    fun selectPhoneSheet(sheetIndex: Int) {
        val state = _uiState.value
        if (state.isSending) return
        val workbook = state.workbookData ?: return
        if (sheetIndex !in workbook.sheets.indices) return

        val sheet = workbook.sheets[sheetIndex]
        val hasHeader = if (sheet.rows.isNotEmpty()) {
            ColumnDetector.looksLikeHeader(sheet.rows.first())
        } else {
            false
        }
        val phoneCol = ColumnDetector.detectSinglePhoneColumn(sheet.rows, hasHeader)

        val msgHasHeader = if (sheetIndex == state.messageSheetIndex) hasHeader else state.messageHasHeader
        rebuildRows(
            workbookData = workbook,
            phoneSheetIndex = sheetIndex,
            phoneHasHeader = hasHeader,
            phoneCol = phoneCol,
            messageSheetIndex = state.messageSheetIndex,
            messageHasHeader = msgHasHeader,
            messageCol = state.messageColIndex,
            repeatSingleMessage = state.repeatSingleMessage,
            selectAllByDefault = true
        )
    }

    fun selectMessageSheet(sheetIndex: Int) {
        val state = _uiState.value
        if (state.isSending) return
        val workbook = state.workbookData ?: return
        if (sheetIndex !in workbook.sheets.indices) return

        val sheet = workbook.sheets[sheetIndex]
        val hasHeader = if (sheet.rows.isNotEmpty()) {
            ColumnDetector.looksLikeHeader(sheet.rows.first())
        } else {
            false
        }
        val msgCol = ColumnDetector.detectSingleMessageColumn(sheet.rows, hasHeader)

        val phoneHasHeader = if (sheetIndex == state.phoneSheetIndex) hasHeader else state.phoneHasHeader
        rebuildRows(
            workbookData = workbook,
            phoneSheetIndex = state.phoneSheetIndex,
            phoneHasHeader = phoneHasHeader,
            phoneCol = state.phoneColIndex,
            messageSheetIndex = sheetIndex,
            messageHasHeader = hasHeader,
            messageCol = msgCol,
            repeatSingleMessage = state.repeatSingleMessage,
            selectAllByDefault = true
        )
    }

    fun togglePhoneHasHeader(hasHeader: Boolean) {
        val state = _uiState.value
        val workbook = state.workbookData ?: return
        val phoneSheet = workbook.sheets.getOrNull(state.phoneSheetIndex) ?: return
        val newPhoneCol = ColumnDetector.detectSinglePhoneColumn(phoneSheet.rows, hasHeader)

        val sameSheet = state.phoneSheetIndex == state.messageSheetIndex
        val newMsgHasHeader = if (sameSheet) hasHeader else state.messageHasHeader
        val newMsgCol = if (sameSheet) {
            ColumnDetector.detectSingleMessageColumn(phoneSheet.rows, hasHeader)
        } else {
            state.messageColIndex
        }

        rebuildRows(
            workbookData = workbook,
            phoneSheetIndex = state.phoneSheetIndex,
            phoneHasHeader = hasHeader,
            phoneCol = newPhoneCol,
            messageSheetIndex = state.messageSheetIndex,
            messageHasHeader = newMsgHasHeader,
            messageCol = newMsgCol,
            repeatSingleMessage = state.repeatSingleMessage,
            selectAllByDefault = true
        )
    }

    fun toggleMessageHasHeader(hasHeader: Boolean) {
        val state = _uiState.value
        val workbook = state.workbookData ?: return
        val msgSheet = workbook.sheets.getOrNull(state.messageSheetIndex) ?: return
        val newMsgCol = ColumnDetector.detectSingleMessageColumn(msgSheet.rows, hasHeader)

        val sameSheet = state.phoneSheetIndex == state.messageSheetIndex
        val newPhoneHasHeader = if (sameSheet) hasHeader else state.phoneHasHeader
        val newPhoneCol = if (sameSheet) {
            ColumnDetector.detectSinglePhoneColumn(msgSheet.rows, hasHeader)
        } else {
            state.phoneColIndex
        }

        rebuildRows(
            workbookData = workbook,
            phoneSheetIndex = state.phoneSheetIndex,
            phoneHasHeader = newPhoneHasHeader,
            phoneCol = newPhoneCol,
            messageSheetIndex = state.messageSheetIndex,
            messageHasHeader = hasHeader,
            messageCol = newMsgCol,
            repeatSingleMessage = state.repeatSingleMessage,
            selectAllByDefault = true
        )
    }

    fun setPhoneColumn(colIndex: Int) {
        val state = _uiState.value
        val workbook = state.workbookData ?: return
        rebuildRows(
            workbookData = workbook,
            phoneSheetIndex = state.phoneSheetIndex,
            phoneHasHeader = state.phoneHasHeader,
            phoneCol = colIndex,
            messageSheetIndex = state.messageSheetIndex,
            messageHasHeader = state.messageHasHeader,
            messageCol = state.messageColIndex,
            repeatSingleMessage = state.repeatSingleMessage,
            selectAllByDefault = false
        )
    }

    fun setMessageColumn(colIndex: Int) {
        val state = _uiState.value
        val workbook = state.workbookData ?: return
        rebuildRows(
            workbookData = workbook,
            phoneSheetIndex = state.phoneSheetIndex,
            phoneHasHeader = state.phoneHasHeader,
            phoneCol = state.phoneColIndex,
            messageSheetIndex = state.messageSheetIndex,
            messageHasHeader = state.messageHasHeader,
            messageCol = colIndex,
            repeatSingleMessage = state.repeatSingleMessage,
            selectAllByDefault = false
        )
    }

    fun swapPhoneAndMessageSources() {
        val state = _uiState.value
        val workbook = state.workbookData ?: return
        rebuildRows(
            workbookData = workbook,
            phoneSheetIndex = state.messageSheetIndex,
            phoneHasHeader = state.messageHasHeader,
            phoneCol = state.messageColIndex,
            messageSheetIndex = state.phoneSheetIndex,
            messageHasHeader = state.phoneHasHeader,
            messageCol = state.phoneColIndex,
            repeatSingleMessage = state.repeatSingleMessage,
            selectAllByDefault = false
        )
    }

    fun toggleRepeatSingleMessage(repeat: Boolean) {
        val state = _uiState.value
        val workbook = state.workbookData ?: return
        rebuildRows(
            workbookData = workbook,
            phoneSheetIndex = state.phoneSheetIndex,
            phoneHasHeader = state.phoneHasHeader,
            phoneCol = state.phoneColIndex,
            messageSheetIndex = state.messageSheetIndex,
            messageHasHeader = state.messageHasHeader,
            messageCol = state.messageColIndex,
            repeatSingleMessage = repeat,
            selectAllByDefault = false
        )
    }

    private fun rebuildRows(
        workbookData: WorkbookData,
        phoneSheetIndex: Int,
        phoneHasHeader: Boolean,
        phoneCol: Int,
        messageSheetIndex: Int,
        messageHasHeader: Boolean,
        messageCol: Int,
        repeatSingleMessage: Boolean,
        selectAllByDefault: Boolean
    ) {
        val phoneSheet = workbookData.sheets.getOrNull(phoneSheetIndex)
        val messageSheet = workbookData.sheets.getOrNull(messageSheetIndex)
        val phoneRawRows = phoneSheet?.rows.orEmpty()
        val messageRawRows = messageSheet?.rows.orEmpty()

        val phoneHeaders = RowPairer.extractHeaders(phoneRawRows, phoneHasHeader)
        val messageHeaders = RowPairer.extractHeaders(messageRawRows, messageHasHeader)

        val safePhoneCol = if (phoneHeaders.isEmpty()) 0 else phoneCol.coerceIn(0, phoneHeaders.lastIndex)
        val safeMsgCol = if (messageHeaders.isEmpty()) 0 else messageCol.coerceIn(0, messageHeaders.lastIndex)

        val phoneDataCount = (if (phoneHasHeader) phoneRawRows.drop(1) else phoneRawRows)
            .count { it.getOrNull(safePhoneCol).orEmpty().isNotBlank() }
        val messageNonEmptyCount = (if (messageHasHeader) messageRawRows.drop(1) else messageRawRows)
            .count { it.getOrNull(safeMsgCol).orEmpty().isNotBlank() }

        val canRepeat = phoneSheetIndex != messageSheetIndex && phoneDataCount > 1 && messageNonEmptyCount == 1
        val effectiveRepeat = canRepeat && repeatSingleMessage

        val previousSelection = if (!selectAllByDefault) {
            _uiState.value.rows.associate { it.id to it.selected }
        } else {
            emptyMap()
        }

        val mapped = RowPairer.pairRows(
            phoneRawRows = phoneRawRows,
            phoneHasHeader = phoneHasHeader,
            phoneColIndex = safePhoneCol,
            messageRawRows = messageRawRows,
            messageHasHeader = messageHasHeader,
            messageColIndex = safeMsgCol,
            repeatSingleMessage = effectiveRepeat,
            previousSelection = previousSelection,
            selectAllByDefault = selectAllByDefault
        )

        val defaultCount = mapped.size.toString()
        val sourceSummary = if (phoneSheetIndex == messageSheetIndex) {
            val name = phoneSheet?.name ?: workbookData.sourceLabel
            if (workbookData.sheets.size > 1) "${workbookData.sourceLabel} • $name" else workbookData.sourceLabel
        } else {
            "Mobile: ${phoneSheet?.name.orEmpty()} + Message: ${messageSheet?.name.orEmpty()}"
        }

        _uiState.update {
            it.copy(
                isLoadingSheet = false,
                workbookData = workbookData,
                phoneSheetIndex = phoneSheetIndex,
                phoneHasHeader = phoneHasHeader,
                phoneColIndex = safePhoneCol,
                phoneColumnHeaders = phoneHeaders,
                messageSheetIndex = messageSheetIndex,
                messageHasHeader = messageHasHeader,
                messageColIndex = safeMsgCol,
                messageColumnHeaders = messageHeaders,
                repeatSingleMessage = effectiveRepeat,
                canRepeatSingleMessage = canRepeat,
                rows = mapped,
                selectCountInput = defaultCount,
                rangeStartInput = if (mapped.isNotEmpty()) "1" else "",
                rangeEndInput = defaultCount,
                sentCount = 0,
                failedCount = 0,
                totalToSend = 0,
                statusBanner = "Loaded ${mapped.size} rows ($sourceSummary)"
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
