package com.exceltomsg.app.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.math.BigDecimal
import java.util.zip.ZipInputStream

/**
 * Lightweight, zero-dependency .xlsx parser using ZipInputStream + XmlPullParser.
 * Reads the first worksheet and resolves sharedStrings, inlineStr, and numeric values cleanly.
 */
object XlsxParser {

    private const val MAX_ENTRY_BYTES = 20 * 1024 * 1024 // 20 MB per XML entry

    fun parse(inputStream: InputStream): List<List<String>> {
        val entries = readZipEntries(inputStream)
        if (entries.isEmpty()) {
            throw IllegalArgumentException("File is empty or not a valid .xlsx workbook.")
        }

        val sharedStrings = entries["xl/sharedStrings.xml"]
            ?.let { parseSharedStrings(it) }
            ?: emptyList()

        val worksheetPath = resolveFirstWorksheetPath(entries)
            ?: throw IllegalArgumentException("No worksheet found in .xlsx file.")

        val sheetBytes = entries[worksheetPath]
            ?: throw IllegalArgumentException("Could not read worksheet: $worksheetPath")

        return parseWorksheet(sheetBytes, sharedStrings)
    }

    private fun readZipEntries(inputStream: InputStream): Map<String, ByteArray> {
        val result = linkedMapOf<String, ByteArray>()
        ZipInputStream(inputStream).use { zis ->
            val buffer = ByteArray(8192)
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory) {
                    val normalizedName = entry.name.trimStart('/')
                    if (normalizedName == "xl/sharedStrings.xml" ||
                        normalizedName == "xl/workbook.xml" ||
                        normalizedName == "xl/_rels/workbook.xml.rels" ||
                        normalizedName.startsWith("xl/worksheets/")
                    ) {
                        val out = ByteArrayOutputStream()
                        var total = 0
                        while (true) {
                            val read = zis.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > MAX_ENTRY_BYTES) {
                                throw IllegalArgumentException("Spreadsheet XML entry exceeds size limit.")
                            }
                            out.write(buffer, 0, read)
                        }
                        result[normalizedName] = out.toByteArray()
                    }
                }
                zis.closeEntry()
            }
        }
        return result
    }

    private fun resolveFirstWorksheetPath(entries: Map<String, ByteArray>): String? {
        val workbookBytes = entries["xl/workbook.xml"]
        val relsBytes = entries["xl/_rels/workbook.xml.rels"]

        if (workbookBytes != null && relsBytes != null) {
            val firstSheetRelId = parseFirstSheetRelId(workbookBytes)
            if (firstSheetRelId != null) {
                val target = parseRelTarget(relsBytes, firstSheetRelId)
                if (target != null) {
                    val normalized = if (target.startsWith("/")) {
                        target.trimStart('/')
                    } else if (target.startsWith("xl/")) {
                        target
                    } else {
                        "xl/${target.trimStart('/', '.')}"
                    }
                    if (entries.containsKey(normalized)) {
                        return normalized
                    }
                }
            }
        }

        if (entries.containsKey("xl/worksheets/sheet1.xml")) {
            return "xl/worksheets/sheet1.xml"
        }

        return entries.keys
            .filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }
            .sorted()
            .firstOrNull()
    }

    private fun parseFirstSheetRelId(workbookBytes: ByteArray): String? {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(ByteArrayInputStream(workbookBytes), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "sheet") {
                for (i in 0 until parser.attributeCount) {
                    if (parser.getAttributeName(i) == "id") {
                        return parser.getAttributeValue(i)
                    }
                }
            }
            event = parser.next()
        }
        return null
    }

    private fun parseRelTarget(relsBytes: ByteArray, relId: String): String? {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(relsBytes), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "Relationship") {
                val id = parser.getAttributeValue(null, "Id")
                if (id == relId) {
                    return parser.getAttributeValue(null, "Target")
                }
            }
            event = parser.next()
        }
        return null
    }

    private fun parseSharedStrings(bytes: ByteArray): List<String> {
        val strings = mutableListOf<String>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")

        var inSi = false
        var inText = false
        val sb = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "si" -> {
                        inSi = true
                        sb.clear()
                    }
                    "t" -> if (inSi) inText = true
                }
                XmlPullParser.TEXT -> if (inSi && inText) {
                    sb.append(parser.text)
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "t" -> inText = false
                    "si" -> {
                        strings.add(sb.toString())
                        inSi = false
                    }
                }
            }
            event = parser.next()
        }
        return strings
    }

    private fun parseWorksheet(bytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(bytes), "UTF-8")

        var currentRow: MutableList<String>? = null
        var currentColIndex = -1
        var currentCellType: String? = null
        var inValue = false
        var inInlineText = false
        val valueBuilder = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> currentRow = mutableListOf()
                    "c" -> {
                        val ref = parser.getAttributeValue(null, "r")
                        currentColIndex = ref?.let { columnLettersToIndex(it) }
                            ?: (currentRow?.size ?: 0)
                        currentCellType = parser.getAttributeValue(null, "t")
                        valueBuilder.clear()
                    }
                    "v" -> inValue = true
                    "t" -> if (currentCellType == "inlineStr") inInlineText = true
                }
                XmlPullParser.TEXT -> {
                    if (inValue || inInlineText) {
                        valueBuilder.append(parser.text)
                    }
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "v" -> inValue = false
                    "t" -> inInlineText = false
                    "c" -> {
                        val row = currentRow
                        if (row != null && currentColIndex >= 0) {
                            while (row.size <= currentColIndex) {
                                row.add("")
                            }
                            row[currentColIndex] = resolveCellValue(
                                raw = valueBuilder.toString(),
                                type = currentCellType,
                                sharedStrings = sharedStrings
                            )
                        }
                        currentCellType = null
                        valueBuilder.clear()
                    }
                    "row" -> {
                        val row = currentRow
                        if (row != null && row.any { it.isNotBlank() }) {
                            rows.add(row.toList())
                        }
                        currentRow = null
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    private fun resolveCellValue(
        raw: String,
        type: String?,
        sharedStrings: List<String>
    ): String {
        val trimmed = raw.trim()
        return when (type) {
            "s" -> {
                val idx = trimmed.toIntOrNull()
                if (idx != null && idx in sharedStrings.indices) {
                    sharedStrings[idx].trim()
                } else {
                    ""
                }
            }
            "inlineStr", "str", "e" -> trimmed
            "b" -> if (trimmed == "1") "TRUE" else "FALSE"
            else -> formatNumericCell(trimmed)
        }
    }

    private fun formatNumericCell(raw: String): String {
        if (raw.isEmpty()) return ""
        // Prevent scientific notation or ".0" on phone numbers stored as numeric cells
        return try {
            if (raw.contains('E', ignoreCase = true) || raw.endsWith(".0")) {
                BigDecimal(raw).stripTrailingZeros().toPlainString()
            } else {
                raw
            }
        } catch (_: NumberFormatException) {
            raw
        }
    }

    private fun columnLettersToIndex(cellRef: String): Int {
        var index = 0
        for (ch in cellRef) {
            if (ch.isLetter()) {
                index = index * 26 + (ch.uppercaseChar() - 'A' + 1)
            } else {
                break
            }
        }
        return if (index > 0) index - 1 else 0
    }
}
