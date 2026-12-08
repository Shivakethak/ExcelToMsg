package com.exceltomsg.app.data

import com.exceltomsg.app.model.SheetTab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

data class GoogleSheetLoadResult(
    val sheets: List<SheetTab>,
    val initialSheetIndex: Int = 0
)

object GoogleSheetFetcher {

    private val publishedRegex = Regex("""/spreadsheets/d/e/([a-zA-Z0-9_-]+)""")
    private val standardRegex = Regex("""/spreadsheets/d/([a-zA-Z0-9_-]+)""")
    private val gidRegex = Regex("""[?&#]gid=(\d+)""")

    fun extractGid(inputUrl: String): String? {
        return gidRegex.find(inputUrl.trim())?.groupValues?.getOrNull(1)
    }

    fun buildCsvExportUrl(inputUrl: String): String {
        val trimmed = inputUrl.trim()
        require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            "Please enter a valid http/https Google Sheets URL."
        }

        val gid = extractGid(trimmed)

        publishedRegex.find(trimmed)?.let { match ->
            val pubId = match.groupValues[1]
            val base = "https://docs.google.com/spreadsheets/d/e/$pubId/pub?output=csv"
            return if (gid != null) "$base&gid=$gid" else base
        }

        standardRegex.find(trimmed)?.let { match ->
            val sheetId = match.groupValues[1]
            val base = "https://docs.google.com/spreadsheets/d/$sheetId/export?format=csv"
            return if (gid != null) "$base&gid=$gid" else base
        }

        return trimmed
    }

    fun buildXlsxExportUrl(inputUrl: String): String? {
        val trimmed = inputUrl.trim()
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return null

        publishedRegex.find(trimmed)?.let { match ->
            val pubId = match.groupValues[1]
            return "https://docs.google.com/spreadsheets/d/e/$pubId/pub?output=xlsx"
        }

        standardRegex.find(trimmed)?.let { match ->
            val sheetId = match.groupValues[1]
            return "https://docs.google.com/spreadsheets/d/$sheetId/export?format=xlsx"
        }

        return null
    }

    suspend fun fetchWorkbook(sheetUrl: String): GoogleSheetLoadResult = withContext(Dispatchers.IO) {
        val trimmed = sheetUrl.trim()
        require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            "Please enter a valid http/https Google Sheets URL."
        }

        val explicitCsv = trimmed.contains("format=csv", ignoreCase = true) ||
            trimmed.contains("output=csv", ignoreCase = true)

        val xlsxUrl = if (!explicitCsv) buildXlsxExportUrl(trimmed) else null

        if (xlsxUrl != null) {
            val xlsxResponse = downloadBytes(xlsxUrl)
            if (xlsxResponse.status in 200..299 && isZipBytes(xlsxResponse.bytes)) {
                val sheets = XlsxParser.parseWorkbook(ByteArrayInputStream(xlsxResponse.bytes))
                if (sheets.isNotEmpty()) {
                    val gid = extractGid(trimmed)
                    val initialIndex = if (gid != null && sheets.size > 1) {
                        resolveInitialSheetIndexForGid(trimmed, gid, sheets)
                    } else {
                        0
                    }
                    return@withContext GoogleSheetLoadResult(
                        sheets = sheets,
                        initialSheetIndex = initialIndex
                    )
                }
            } else if (xlsxResponse.status in 200..299 && looksLikeHtml(xlsxResponse.bytes)) {
                throw IllegalStateException(
                    "Google Sheet appears to be private. Change sharing to 'Anyone with the link can view' or export it as .xlsx / .csv."
                )
            }
        }

        val csvRows = fetchCsvRows(trimmed)
        GoogleSheetLoadResult(
            sheets = listOf(SheetTab(name = "Sheet 1", rows = csvRows)),
            initialSheetIndex = 0
        )
    }

    suspend fun fetchRows(sheetUrl: String): List<List<String>> = withContext(Dispatchers.IO) {
        fetchCsvRows(sheetUrl)
    }

    private fun fetchCsvRows(sheetUrl: String): List<List<String>> {
        val exportUrl = buildCsvExportUrl(sheetUrl)
        val response = downloadBytes(exportUrl)
        val body = response.bytes.toString(Charsets.UTF_8)

        if (response.status !in 200..299) {
            throw IllegalStateException(
                "Google Sheet returned HTTP ${response.status}. Make sure sharing is set to 'Anyone with the link can view'."
            )
        }

        if (looksLikeHtml(response.bytes)) {
            throw IllegalStateException(
                "Google Sheet appears to be private. Change sharing to 'Anyone with the link can view' or export it as .xlsx / .csv."
            )
        }

        return CsvParser.parse(body)
    }

    private fun resolveInitialSheetIndexForGid(
        originalUrl: String,
        targetGid: String,
        sheets: List<SheetTab>
    ): Int {
        return try {
            val sheetId = standardRegex.find(originalUrl)?.groupValues?.getOrNull(1) ?: return 0
            val htmlResp = downloadBytes(
                "https://docs.google.com/spreadsheets/d/$sheetId/htmlview",
                timeoutMs = 4_000
            )
            if (htmlResp.status !in 200..299) return 0
            val html = htmlResp.bytes.toString(Charsets.UTF_8)
            // Look for tab anchor or JS metadata mapping gid -> sheet name
            val linkRegex = Regex("""gid=$targetGid[^"']*["'][^>]*>([^<]+)<""")
            val matchedName = linkRegex.find(html)?.groupValues?.getOrNull(1)?.trim()
            if (!matchedName.isNullOrEmpty()) {
                val idx = sheets.indexOfFirst { it.name.equals(matchedName, ignoreCase = true) }
                if (idx >= 0) return idx
            }
            val jsRegex = Regex("""name:\s*"([^"]+)"[^}]*gid:\s*"?$targetGid"?""")
            val jsName = jsRegex.find(html)?.groupValues?.getOrNull(1)?.trim()
            if (!jsName.isNullOrEmpty()) {
                val idx = sheets.indexOfFirst { it.name.equals(jsName, ignoreCase = true) }
                if (idx >= 0) return idx
            }
            0
        } catch (_: Exception) {
            0
        }
    }

    private data class HttpBytes(val status: Int, val bytes: ByteArray)

    private fun downloadBytes(urlString: String, timeoutMs: Int = 15_000): HttpBytes {
        val connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("User-Agent", "ExcelToMsg-Android/1.0")
        }
        return try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            HttpBytes(status = status, bytes = bytes)
        } finally {
            connection.disconnect()
        }
    }

    private fun isZipBytes(bytes: ByteArray): Boolean {
        return bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
    }

    private fun looksLikeHtml(bytes: ByteArray): Boolean {
        val prefix = bytes.take(256).toByteArray().toString(Charsets.UTF_8).trimStart().lowercase()
        return prefix.startsWith("<!doctype html") || prefix.startsWith("<html")
    }
}
