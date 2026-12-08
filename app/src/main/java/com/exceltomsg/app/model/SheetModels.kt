package com.exceltomsg.app.model

enum class RowSendStatus {
    PENDING,
    SENDING,
    SENT,
    FAILED
}

enum class SendMode(val label: String) {
    DIRECT_SMS("Direct SMS"),
    SMS_APP("SMS App"),
    WHATSAPP("WhatsApp")
}

data class SheetTab(
    val name: String,
    val rows: List<List<String>>
)

data class WorkbookData(
    val sourceLabel: String,
    val sheets: List<SheetTab>
)

data class ContactMessageRow(
    val id: Int,
    val rowNumber: Int,
    val phoneNumber: String,
    val message: String,
    val selected: Boolean = true,
    val status: RowSendStatus = RowSendStatus.PENDING,
    val statusDetail: String = ""
)

object ColumnDetector {
    private val phoneKeywords = listOf("phone", "mobile", "number", "contact", "tel", "cell", "whatsapp", "mob", "no")
    private val messageKeywords = listOf("message", "msg", "text", "body", "sms", "content", "template")

    fun looksLikeHeader(firstRow: List<String>): Boolean {
        if (firstRow.isEmpty()) return false
        val normalized = firstRow.map { it.trim().lowercase() }
        val hasKeyword = normalized.any { cell ->
            phoneKeywords.any { cell.contains(it) } || messageKeywords.any { cell.contains(it) }
        }
        if (hasKeyword) return true
        val anyPhoneLike = firstRow.any { isPhoneLike(it) }
        return !anyPhoneLike && firstRow.all { it.isNotBlank() && it.length <= 32 }
    }

    fun detectPhoneAndMessageColumns(rawRows: List<List<String>>, hasHeader: Boolean): Pair<Int, Int> {
        if (rawRows.isEmpty()) return 0 to 1
        val maxCols = rawRows.maxOfOrNull { it.size } ?: 0
        if (maxCols <= 1) return 0 to 0

        val detectedPhone = findPhoneColumn(rawRows, hasHeader)
        val detectedMessage = findMessageColumn(rawRows, hasHeader, excludeCol = detectedPhone)

        val finalPhone = if (detectedPhone >= 0) detectedPhone else 0
        val finalMessage = when {
            detectedMessage >= 0 && detectedMessage != finalPhone -> detectedMessage
            else -> (0 until maxCols).firstOrNull { it != finalPhone } ?: 0
        }
        return finalPhone to finalMessage
    }

    fun detectSinglePhoneColumn(rawRows: List<List<String>>, hasHeader: Boolean): Int {
        val found = findPhoneColumn(rawRows, hasHeader)
        return if (found >= 0) found else 0
    }

    fun detectSingleMessageColumn(rawRows: List<List<String>>, hasHeader: Boolean): Int {
        if (rawRows.isEmpty()) return 0
        val maxCols = rawRows.maxOfOrNull { it.size } ?: 0
        if (maxCols <= 1) return 0
        val phoneCol = findPhoneColumn(rawRows, hasHeader)
        val found = findMessageColumn(rawRows, hasHeader, excludeCol = phoneCol)
        if (found >= 0) return found
        return (0 until maxCols).firstOrNull { it != phoneCol } ?: 0
    }

    private fun findPhoneColumn(rawRows: List<List<String>>, hasHeader: Boolean): Int {
        if (rawRows.isEmpty()) return -1
        val maxCols = rawRows.maxOfOrNull { it.size } ?: 0
        if (maxCols == 0) return -1

        if (hasHeader) {
            val header = rawRows.first()
            val headerMatch = header.indexOfFirst { cell ->
                val lower = cell.trim().lowercase()
                phoneKeywords.any { lower.contains(it) }
            }
            if (headerMatch >= 0) return headerMatch
        }

        val dataRows = if (hasHeader) rawRows.drop(1) else rawRows
        val sample = dataRows.take(15)
        if (sample.isNotEmpty()) {
            val phoneScores = (0 until maxCols).map { col ->
                sample.count { row -> isPhoneLike(row.getOrNull(col).orEmpty()) }
            }
            val bestPhoneCol = phoneScores.indices.maxByOrNull { phoneScores[it] } ?: -1
            if (bestPhoneCol >= 0 && phoneScores[bestPhoneCol] > 0) {
                return bestPhoneCol
            }
        }
        return -1
    }

    private fun findMessageColumn(
        rawRows: List<List<String>>,
        hasHeader: Boolean,
        excludeCol: Int
    ): Int {
        if (rawRows.isEmpty()) return -1
        val maxCols = rawRows.maxOfOrNull { it.size } ?: 0
        if (maxCols == 0) return -1

        if (hasHeader) {
            val header = rawRows.first()
            val headerMatch = header.indexOfFirst { cell ->
                val lower = cell.trim().lowercase()
                messageKeywords.any { lower.contains(it) }
            }
            if (headerMatch >= 0 && headerMatch != excludeCol) return headerMatch
        }

        val dataRows = if (hasHeader) rawRows.drop(1) else rawRows
        val sample = dataRows.take(15)
        if (sample.isNotEmpty()) {
            val candidates = (0 until maxCols).filter { it != excludeCol }
            if (candidates.isNotEmpty()) {
                return candidates.maxByOrNull { col ->
                    val texts = sample.map { it.getOrNull(col).orEmpty().trim() }.filter { it.isNotEmpty() }
                    if (texts.isEmpty()) 0.0 else texts.sumOf { it.length }.toDouble() / texts.size
                } ?: -1
            }
        }
        return -1
    }

    private fun isPhoneLike(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return false
        val digitsOnly = trimmed.filter { it.isDigit() }
        if (digitsOnly.length !in 7..15) return false
        return trimmed.all { it.isDigit() || it in "+-() ." }
    }
}

object RowPairer {

    fun extractHeaders(rawRows: List<List<String>>, hasHeader: Boolean): List<String> {
        val maxCols = rawRows.maxOfOrNull { it.size } ?: 0
        if (maxCols == 0) return emptyList()
        return if (hasHeader && rawRows.isNotEmpty()) {
            (0 until maxCols).map { col ->
                rawRows.first().getOrNull(col)?.takeIf { it.isNotBlank() }
                    ?: "Column ${col + 1}"
            }
        } else {
            (0 until maxCols).map { col -> "Column ${col + 1}" }
        }
    }

    fun pairRows(
        phoneRawRows: List<List<String>>,
        phoneHasHeader: Boolean,
        phoneColIndex: Int,
        messageRawRows: List<List<String>>,
        messageHasHeader: Boolean,
        messageColIndex: Int,
        repeatSingleMessage: Boolean,
        previousSelection: Map<Int, Boolean> = emptyMap(),
        selectAllByDefault: Boolean = true
    ): List<ContactMessageRow> {
        val phoneData = (if (phoneHasHeader) phoneRawRows.drop(1) else phoneRawRows)
            .map { it.getOrNull(phoneColIndex).orEmpty().trim() }
        val messageData = (if (messageHasHeader) messageRawRows.drop(1) else messageRawRows)
            .map { it.getOrNull(messageColIndex).orEmpty().trim() }

        val nonEmptyMessages = messageData.filter { it.isNotEmpty() }
        val useSingleBroadcast = repeatSingleMessage && nonEmptyMessages.size == 1 && phoneData.size > 1
        val singleMessage = nonEmptyMessages.firstOrNull().orEmpty()

        val rowCount = if (useSingleBroadcast) {
            phoneData.size
        } else {
            maxOf(phoneData.size, messageData.size)
        }

        val result = mutableListOf<ContactMessageRow>()
        var visibleIndex = 0
        for (i in 0 until rowCount) {
            val phone = phoneData.getOrNull(i).orEmpty()
            val msg = if (useSingleBroadcast) {
                if (phone.isNotEmpty()) singleMessage else ""
            } else {
                messageData.getOrNull(i).orEmpty()
            }

            if (phone.isEmpty() && msg.isEmpty()) continue

            visibleIndex++
            result.add(
                ContactMessageRow(
                    id = visibleIndex,
                    rowNumber = visibleIndex,
                    phoneNumber = phone,
                    message = msg,
                    selected = if (selectAllByDefault) true else (previousSelection[visibleIndex] ?: true)
                )
            )
        }
        return result
    }
}
