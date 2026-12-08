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

        var detectedPhone = -1
        var detectedMessage = -1

        if (hasHeader) {
            val header = rawRows.first()
            detectedPhone = header.indexOfFirst { cell ->
                val lower = cell.trim().lowercase()
                phoneKeywords.any { lower.contains(it) }
            }
            detectedMessage = header.indexOfFirst { cell ->
                val lower = cell.trim().lowercase()
                messageKeywords.any { lower.contains(it) }
            }
            if (detectedPhone >= 0 && detectedMessage >= 0 && detectedPhone != detectedMessage) {
                return detectedPhone to detectedMessage
            }
        }

        val dataRows = if (hasHeader) rawRows.drop(1) else rawRows
        val sample = dataRows.take(15)

        if (detectedPhone < 0 && sample.isNotEmpty()) {
            val phoneScores = (0 until maxCols).map { col ->
                sample.count { row -> isPhoneLike(row.getOrNull(col).orEmpty()) }
            }
            val bestPhoneCol = phoneScores.indices.maxByOrNull { phoneScores[it] } ?: 0
            if (phoneScores[bestPhoneCol] > 0) {
                detectedPhone = bestPhoneCol
            }
        }

        if (detectedMessage < 0 && sample.isNotEmpty()) {
            // Pick the non-phone column with the longest average non-empty text
            val candidates = (0 until maxCols).filter { it != detectedPhone }
            if (candidates.isNotEmpty()) {
                val bestMsgCol = candidates.maxByOrNull { col ->
                    val texts = sample.map { it.getOrNull(col).orEmpty().trim() }.filter { it.isNotEmpty() }
                    if (texts.isEmpty()) 0.0 else texts.sumOf { it.length }.toDouble() / texts.size
                }
                if (bestMsgCol != null) {
                    detectedMessage = bestMsgCol
                }
            }
        }

        val finalPhone = if (detectedPhone >= 0) detectedPhone else 0
        val finalMessage = when {
            detectedMessage >= 0 && detectedMessage != finalPhone -> detectedMessage
            else -> (0 until maxCols).firstOrNull { it != finalPhone } ?: 0
        }
        return finalPhone to finalMessage
    }

    private fun isPhoneLike(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return false
        val digitsOnly = trimmed.filter { it.isDigit() }
        if (digitsOnly.length !in 7..15) return false
        return trimmed.all { it.isDigit() || it in "+-() ." }
    }
}
