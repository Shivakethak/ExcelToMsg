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
import com.exceltomsg.app.model.SheetData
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
    val sheetData: SheetData? = null,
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

                val rawRows = withContext(Dispatchers.Default) {
                    when {
                        lowerName.endsWith(".xls") && !isZipXlsx -> {
                            throw IllegalArgumentException(
                                "Legacy .xls binary format is not supported directly. Please save as .xlsx or .csv and re-import."
                            )
                        }
                        lowerName.endsWith(".xlsx") || isZipXlsx -> {
                            XlsxParser.parse(ByteArrayInputStream(bytes))
                        }
                        else -> {
                            CsvParser.parse(ByteArrayInputStream(bytes))
                        }
                    }
                }

                applyLoadedSheet(SheetData(sourceLabel = displayName, rawRows = rawRows))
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
                val rawRows = GoogleSheetFetcher.fetchRows(url)
                applyLoadedSheet(SheetData(sourceLabel = "Google Sheet", rawRows = rawRows))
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

    private fun applyLoadedSheet(sheetData: SheetData) {
        if (sheetData.rawRows.isEmpty()) {
            _uiState.update {
                it.copy(
                    isLoadingSheet = false,
                    errorMessage = "The selected sheet has no non-empty rows."
                )
            }
            return
        }

        val hasHeader = ColumnDetector.looksLikeHeader(sheetData.rawRows.first())
        val (phoneCol, msgCol) = ColumnDetector.detectPhoneAndMessageColumns(sheetData.rawRows, hasHeader)
        rebuildRows(
            sheetData = sheetData,
            hasHeader = hasHeader,
            phoneCol = phoneCol,
            messageCol = msgCol,
            selectAllByDefault = true
        )
    }

    fun toggleHasHeader(hasHeader: Boolean) {
        val sheet = _uiState.value.sheetData ?: return
        val (phoneCol, msgCol) = ColumnDetector.detectPhoneAndMessageColumns(sheet.rawRows, hasHeader)
        rebuildRows(
            sheetData = sheet,
            hasHeader = hasHeader,
            phoneCol = phoneCol,
            messageCol = msgCol,
            selectAllByDefault = true
        )
    }

    fun swapColumns() {
        val state = _uiState.value
        val sheet = state.sheetData ?: return
        rebuildRows(
            sheetData = sheet,
            hasHeader = state.hasHeader,
            phoneCol = state.messageColIndex,
            messageCol = state.phoneColIndex,
            selectAllByDefault = false
        )
    }

    fun setColumns(phoneCol: Int, messageCol: Int) {
        val sheet = _uiState.value.sheetData ?: return
        rebuildRows(
            sheetData = sheet,
            hasHeader = _uiState.value.hasHeader,
            phoneCol = phoneCol,
            messageCol = messageCol,
            selectAllByDefault = false
        )
    }

    private fun rebuildRows(
        sheetData: SheetData,
        hasHeader: Boolean,
        phoneCol: Int,
        messageCol: Int,
        selectAllByDefault: Boolean
    ) {
        val maxCols = sheetData.rawRows.maxOfOrNull { it.size } ?: 0
        val headers = if (hasHeader && sheetData.rawRows.isNotEmpty()) {
            (0 until maxCols).map { col ->
                sheetData.rawRows.first().getOrNull(col)?.takeIf { it.isNotBlank() }
                    ?: "Column ${col + 1}"
            }
        } else {
            (0 until maxCols).map { col -> "Column ${col + 1}" }
        }

        val dataRows = if (hasHeader) sheetData.rawRows.drop(1) else sheetData.rawRows
        val previousSelection = _uiState.value.rows.associate { it.id to it.selected }

        val mapped = dataRows.mapIndexedNotNull { index, row ->
            val phone = row.getOrNull(phoneCol).orEmpty().trim()
            val msg = row.getOrNull(messageCol).orEmpty().trim()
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
        _uiState.update {
            it.copy(
                isLoadingSheet = false,
                sheetData = sheetData,
                hasHeader = hasHeader,
                phoneColIndex = phoneCol,
                messageColIndex = messageCol,
                columnHeaders = headers,
                rows = mapped,
                selectCountInput = defaultCount,
                rangeStartInput = if (mapped.isNotEmpty()) "1" else "",
                rangeEndInput = defaultCount,
                sentCount = 0,
                failedCount = 0,
                totalToSend = 0,
                statusBanner = "Loaded ${mapped.size} rows from ${sheetData.sourceLabel}"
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
