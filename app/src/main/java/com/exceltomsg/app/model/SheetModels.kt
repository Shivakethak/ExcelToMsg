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

data class SheetData(
    val sourceLabel: String,
    val rawRows: List<List<String>>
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
        // If neither cell looks like a phone number (e.g. "Col1", "Col2"), still avoid false positives on pure text
        val anyPhoneLike = firstRow.any { isPhoneLike(it) }
        return !anyPhoneLike && firstRow.all { it.isNotBlank() && it.length <= 32 }
    }

    fun detectPhoneAndMessageColumns(rawRows: List<List<String>>, hasHeader: Boolean): Pair<Int, Int> {
        if (rawRows.isEmpty()) return 0 to 1
        val maxCols = rawRows.maxOfOrNull { it.size } ?: 0
        if (maxCols <= 1) return 0 to 0

        if (hasHeader) {
            val header = rawRows.first()
            val phoneIdx = header.indexOfFirst { cell ->
                val lower = cell.trim().lowercase()
                phoneKeywords.any { lower.contains(it) }
            }
            val msgIdx = header.indexOfFirst { cell ->
                val lower = cell.trim().lowercase()
                messageKeywords.any { lower.contains(it) }
            }
            if (phoneIdx >= 0 && msgIdx >= 0 && phoneIdx != msgIdx) {
                return phoneIdx to msgIdx
            }
            if (phoneIdx >= 0) {
                val other = if (phoneIdx == 0) 1 else 0
                return phoneIdx to other
            }
            if (msgIdx >= 0) {
                val other = if (msgIdx == 0) 1 else 0
                return other to msgIdx
            }
        }

        val dataRows = if (hasHeader) rawRows.drop(1) else rawRows
        val sample = dataRows.take(10)
        if (sample.isNotEmpty()) {
            val scores = (0 until maxCols).map { col ->
                sample.count { row -> isPhoneLike(row.getOrNull(col).orEmpty()) }
            }
            val bestPhoneCol = scores.indices.maxByOrNull { scores[it] } ?: 0
            if (scores[bestPhoneCol] > 0) {
                val msgCol = if (bestPhoneCol == 0) 1 else 0
                return bestPhoneCol to msgCol
            }
        }
        return 0 to 1
    }

    private fun isPhoneLike(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return false
        val digitsOnly = trimmed.filter { it.isDigit() }
        if (digitsOnly.length !in 7..15) return false
        val allowedChars = trimmed.all { it.isDigit() || it in "+-() ." }
        return allowedChars
    }
}
