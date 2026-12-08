package com.exceltomsg.app.data

import android.util.Xml
import com.exceltomsg.app.model.SheetTab
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.math.BigDecimal
import java.util.zip.ZipInputStream

/**
 * Lightweight, zero-dependency .xlsx parser using ZipInputStream + XmlPullParser.
 * Reads all worksheets in workbook tab order and resolves sharedStrings, inlineStr, and numeric values cleanly.
 */
object XlsxParser {

    private const val MAX_ENTRY_BYTES = 20 * 1024 * 1024 // 20 MB per XML entry

    private data class WorkbookSheetRef(
        val name: String,
        val relId: String
    )

    fun parse(inputStream: InputStream): List<List<String>> {
        return parseWorkbook(inputStream).firstOrNull()?.rows ?: emptyList()
    }

    fun parseWorkbook(inputStream: InputStream): List<SheetTab> {
        val entries = readZipEntries(inputStream)
        if (entries.isEmpty()) {
            throw IllegalArgumentException("File is empty or not a valid .xlsx workbook.")
        }

        val sharedStrings = entries["xl/sharedStrings.xml"]
            ?.let { parseSharedStrings(it) }
            ?: emptyList()

        val sheetTargets = resolveAllWorksheetPaths(entries)
        if (sheetTargets.isEmpty()) {
            throw IllegalArgumentException("No worksheets found in .xlsx file.")
        }

        return sheetTargets.map { (sheetName, path) ->
            val sheetBytes = entries[path]
            val rows = if (sheetBytes != null) {
                parseWorksheet(sheetBytes, sharedStrings)
            } else {
                emptyList()
            }
            SheetTab(name = sheetName, rows = rows)
        }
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

    private fun resolveAllWorksheetPaths(entries: Map<String, ByteArray>): List<Pair<String, String>> {
        val workbookBytes = entries["xl/workbook.xml"]
        val relsBytes = entries["xl/_rels/workbook.xml.rels"]

        if (workbookBytes != null && relsBytes != null) {
            val refs = parseWorkbookSheetRefs(workbookBytes)
            val rels = parseAllRelTargets(relsBytes)
            val resolved = refs.mapNotNull { ref ->
                val target = rels[ref.relId] ?: return@mapNotNull null
                val normalized = normalizeWorksheetTarget(target)
                if (entries.containsKey(normalized)) {
                    ref.name to normalized
                } else {
                    null
                }
            }
            if (resolved.isNotEmpty()) {
                return resolved
            }
        }

        return entries.keys
            .filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml") }
            .sorted()
            .mapIndexed { index, path -> "Sheet ${index + 1}" to path }
    }

    private fun normalizeWorksheetTarget(target: String): String {
        return when {
            target.startsWith("/") -> target.trimStart('/')
            target.startsWith("xl/") -> target
            else -> "xl/${target.trimStart('/', '.')}"
        }
    }

    private fun parseWorkbookSheetRefs(workbookBytes: ByteArray): List<WorkbookSheetRef> {
        val refs = mutableListOf<WorkbookSheetRef>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(ByteArrayInputStream(workbookBytes), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "sheet") {
                val name = parser.getAttributeValue(null, "name")?.takeIf { it.isNotBlank() }
                    ?: "Sheet ${refs.size + 1}"
                var relId: String? = null
                for (i in 0 until parser.attributeCount) {
                    if (parser.getAttributeName(i) == "id") {
                        relId = parser.getAttributeValue(i)
                        break
                    }
                }
                if (relId != null) {
                    refs.add(WorkbookSheetRef(name = name, relId = relId))
                }
            }
            event = parser.next()
        }
        return refs
    }

    private fun parseAllRelTargets(relsBytes: ByteArray): Map<String, String> {
        val rels = mutableMapOf<String, String>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(relsBytes), "UTF-8")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "Relationship") {
                val id = parser.getAttributeValue(null, "Id")
                val target = parser.getAttributeValue(null, "Target")
                if (id != null && target != null) {
                    rels[id] = target
                }
            }
            event = parser.next()
        }
        return rels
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
