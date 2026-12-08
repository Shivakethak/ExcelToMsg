package com.exceltomsg.app

import com.exceltomsg.app.data.CsvParser
import com.exceltomsg.app.data.GoogleSheetFetcher
import com.exceltomsg.app.model.ColumnDetector
import com.exceltomsg.app.model.RowPairer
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
    fun columnDetector_detectsPhoneAndMessageAmongManyColumns() {
        val rows = listOf(
            listOf("Customer Name", "City", "Message", "Mobile Number", "Notes"),
            listOf("Asha", "Bengaluru", "Your invoice #45 is ready", "+919876543210", "Paid")
        )
        val hasHeader = ColumnDetector.looksLikeHeader(rows.first())
        assertTrue(hasHeader)
        val (phoneCol, msgCol) = ColumnDetector.detectPhoneAndMessageColumns(rows, hasHeader)
        assertEquals(3, phoneCol)
        assertEquals(2, msgCol)
    }

    @Test
    fun rowPairer_pairsPhoneFromSheet1WithMessageFromSheet3() {
        val sheet1 = listOf(
            listOf("Name", "Mobile"),
            listOf("Ravi", "+919800000001"),
            listOf("Meera", "+919800000002")
        )
        val sheet3 = listOf(
            listOf("Campaign", "Message"),
            listOf("Promo", "Hi Ravi, 20% off today!"),
            listOf("Promo", "Hi Meera, 20% off today!")
        )

        val paired = RowPairer.pairRows(
            phoneRawRows = sheet1,
            phoneHasHeader = true,
            phoneColIndex = 1,
            messageRawRows = sheet3,
            messageHasHeader = true,
            messageColIndex = 1,
            repeatSingleMessage = false
        )

        assertEquals(2, paired.size)
        assertEquals("+919800000001", paired[0].phoneNumber)
        assertEquals("Hi Ravi, 20% off today!", paired[0].message)
        assertEquals("+919800000002", paired[1].phoneNumber)
        assertEquals("Hi Meera, 20% off today!", paired[1].message)
    }

    @Test
    fun rowPairer_repeatsSingleMessageAcrossMultiplePhoneNumbersWhenEnabled() {
        val sheet1 = listOf(
            listOf("Mobile"),
            listOf("+919800000001"),
            listOf("+919800000002")
        )
        val sheet3 = listOf(
            listOf("Template"),
            listOf("System maintenance tonight at 10 PM.")
        )

        val paired = RowPairer.pairRows(
            phoneRawRows = sheet1,
            phoneHasHeader = true,
            phoneColIndex = 0,
            messageRawRows = sheet3,
            messageHasHeader = true,
            messageColIndex = 0,
            repeatSingleMessage = true
        )

        assertEquals(2, paired.size)
        assertEquals("System maintenance tonight at 10 PM.", paired[0].message)
        assertEquals("System maintenance tonight at 10 PM.", paired[1].message)
    }

    @Test
    fun googleSheetUrl_convertsToCsvAndXlsxExportUrls() {
        val url = "https://docs.google.com/spreadsheets/d/1AbCdEfGhIjKlMnOpQrStUvWxYz/edit#gid=12345"
        assertEquals(
            "https://docs.google.com/spreadsheets/d/1AbCdEfGhIjKlMnOpQrStUvWxYz/export?format=csv&gid=12345",
            GoogleSheetFetcher.buildCsvExportUrl(url)
        )
        assertEquals(
            "https://docs.google.com/spreadsheets/d/1AbCdEfGhIjKlMnOpQrStUvWxYz/export?format=xlsx",
            GoogleSheetFetcher.buildXlsxExportUrl(url)
        )
        assertEquals("12345", GoogleSheetFetcher.extractGid(url))
    }

    @Test
    fun sanitizePhoneNumber_preservesPlusAndDigits() {
        assertEquals("+919876543210", sanitizePhoneNumber("+91 98765-43210"))
        assertEquals("9876543210", sanitizePhoneNumber("98765 43210"))
        assertEquals("", sanitizePhoneNumber("123"))
    }
}
