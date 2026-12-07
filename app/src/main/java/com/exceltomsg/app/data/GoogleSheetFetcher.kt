package com.exceltomsg.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

object GoogleSheetFetcher {

    private val publishedRegex = Regex("""/spreadsheets/d/e/([a-zA-Z0-9_-]+)""")
    private val standardRegex = Regex("""/spreadsheets/d/([a-zA-Z0-9_-]+)""")
    private val gidRegex = Regex("""[?&#]gid=(\d+)""")

    fun buildCsvExportUrl(inputUrl: String): String {
        val trimmed = inputUrl.trim()
        require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            "Please enter a valid http/https Google Sheets URL."
        }

        val gid = gidRegex.find(trimmed)?.groupValues?.getOrNull(1)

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

        // If user already passed a direct CSV link, allow it as-is
        return trimmed
    }

    suspend fun fetchRows(sheetUrl: String): List<List<String>> = withContext(Dispatchers.IO) {
        val exportUrl = buildCsvExportUrl(sheetUrl)
        val connection = (URL(exportUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "ExcelToMsg-Android/1.0")
        }

        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (status !in 200..299) {
                throw IllegalStateException(
                    "Google Sheet returned HTTP $status. Make sure sharing is set to 'Anyone with the link can view'."
                )
            }

            val lower = body.trimStart().lowercase()
            if (lower.startsWith("<!doctype html") || lower.startsWith("<html")) {
                throw IllegalStateException(
                    "Google Sheet appears to be private. Change sharing to 'Anyone with the link can view' or export it as .xlsx / .csv."
                )
            }

            CsvParser.parse(body)
        } finally {
            connection.disconnect()
        }
    }
}
