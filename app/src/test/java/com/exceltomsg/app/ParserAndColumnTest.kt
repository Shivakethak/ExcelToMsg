package com.exceltomsg.app

import com.exceltomsg.app.data.CsvParser
import com.exceltomsg.app.data.GoogleSheetFetcher
import com.exceltomsg.app.model.ColumnDetector
import com.exceltomsg.app.sms.sanitizePhoneNumber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserAndColumnTest {

    @Test
    fun csvParser_handlesQuotedCommasAndEscapedQuotes() {
        val csv = listOf(
            "Message,Mobile Number",
            "\"Hello, \"\"Rahul\"\"\",+919876543210",
            "Welcome to our store,9876501234"
        ).joinToString("\n")

        val rows = CsvParser.parse(csv)
        assertEquals(3, rows.size)
        assertEquals(listOf("Message", "Mobile Number"), rows[0])
        assertEquals("Hello, \"Rahul\"", rows[1][0])
        assertEquals("+919876543210", rows[1][1])
    }

    @Test
    fun columnDetector_detectsSwappedColumns() {
        val rows = listOf(
            listOf("Message", "Mobile Number"),
            listOf("Hi there", "+919876543210")
        )
        val hasHeader = ColumnDetector.looksLikeHeader(rows.first())
        assertTrue(hasHeader)
        val (phoneCol, msgCol) = ColumnDetector.detectPhoneAndMessageColumns(rows, hasHeader)
        assertEquals(1, phoneCol)
        assertEquals(0, msgCol)
    }

    @Test
    fun googleSheetUrl_convertsToCsvExportUrl() {
        val url = "https://docs.google.com/spreadsheets/d/1AbCdEfGhIjKlMnOpQrStUvWxYz/edit#gid=12345"
        val exportUrl = GoogleSheetFetcher.buildCsvExportUrl(url)
        assertEquals(
            "https://docs.google.com/spreadsheets/d/1AbCdEfGhIjKlMnOpQrStUvWxYz/export?format=csv&gid=12345",
            exportUrl
        )
    }

    @Test
    fun sanitizePhoneNumber_preservesPlusAndDigits() {
        assertEquals("+919876543210", sanitizePhoneNumber("+91 98765-43210"))
        assertEquals("9876543210", sanitizePhoneNumber("98765 43210"))
        assertEquals("", sanitizePhoneNumber("123"))
    }
}
