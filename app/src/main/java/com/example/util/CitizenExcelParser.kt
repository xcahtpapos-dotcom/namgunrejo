package com.example.util

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ParsedCitizenRow(
    val rowNumber: Int,
    val name: String,
    val nik: String,
    val noKk: String,
    val address: String,
    val rt: String,
    val rw: String,
    val familyRatio: String,
    val gender: String,
    val birthInfo: String,
    val occupation: String,
    val religion: String,
    val bansosStatus: String
)

data class CitizenSheetParseResult(
    val fileName: String,
    val rows: List<ParsedCitizenRow>,
    val skippedMessages: List<String>,
    val usedHeaderRow: Boolean
)

private enum class CitizenColumnField {
    NAME,
    NIK,
    NO_KK,
    ADDRESS,
    RT,
    RW,
    FAMILY_RATIO,
    GENDER,
    BIRTH_PLACE,
    BIRTH_DATE,
    BIRTH_INFO,
    OCCUPATION,
    RELIGION,
    BANSOS
}

object CitizenExcelParser {

    suspend fun parseUri(contentResolver: ContentResolver, uri: Uri): Result<CitizenSheetParseResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val fileName = queryDisplayName(contentResolver, uri) ?: "sheet_warga"
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Tidak dapat membuka file yang dipilih.")

                require(bytes.isNotEmpty()) { "File kosong dan tidak memiliki data." }

                val rawTable = when {
                    isZipMagic(bytes) || fileName.endsWith(".xlsx", ignoreCase = true) -> {
                        if (!isZipMagic(bytes)) {
                            throw IllegalArgumentException(
                                "File .xlsx tidak valid atau rusak. Pastikan file disimpan dalam format Excel (.xlsx) atau CSV."
                            )
                        }
                        parseXlsxBytes(bytes)
                    }
                    isOle2Magic(bytes) || fileName.endsWith(".xls", ignoreCase = true) -> {
                        throw IllegalArgumentException(
                            "Format .xls versi lama tidak didukung. Simpan ulang sheet sebagai .xlsx atau .csv di Excel/Google Sheets."
                        )
                    }
                    else -> {
                        parseCsvBytes(bytes)
                    }
                }

                mapTableToCitizens(fileName = fileName, table = rawTable)
            }
        }

    suspend fun writeTemplateXlsx(outputStream: OutputStream): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val headers = listOf(
                    "Nama Lengkap",
                    "NIK",
                    "No KK",
                    "Alamat / Dusun",
                    "RT",
                    "RW",
                    "Jumlah Keluarga",
                    "Jenis Kelamin",
                    "Tempat, Tgl Lahir",
                    "Pekerjaan",
                    "Agama",
                    "Status Bansos"
                )
                val sampleRow1 = listOf(
                    "Budi Santoso",
                    "3317011205850001",
                    "3317010802120004",
                    "Dusun Krajan",
                    "01",
                    "04",
                    "1 / 4",
                    "Laki-laki",
                    "Jepara, 12 Mei 1985",
                    "Petani",
                    "Islam",
                    "Non-Bansos"
                )
                val sampleRow2 = listOf(
                    "Siti Aminah",
                    "3317015508900002",
                    "3317010802120009",
                    "Dusun Tengah",
                    "02",
                    "04",
                    "1 / 3",
                    "Perempuan",
                    "Jepara, 15 Agustus 1990",
                    "Wiraswasta",
                    "Islam",
                    "PKH / BPNT"
                )

                val allRows = listOf(headers, sampleRow1, sampleRow2)
                ZipOutputStream(outputStream).use { zip ->
                    writeZipText(
                        zip = zip,
                        entryName = "[Content_Types].xml",
                        content = """
                            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                              <Default Extension="xml" ContentType="application/xml"/>
                              <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                              <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                              <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
                            </Types>
                        """.trimIndent()
                    )
                    writeZipText(
                        zip = zip,
                        entryName = "_rels/.rels",
                        content = """
                            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                            </Relationships>
                        """.trimIndent()
                    )
                    writeZipText(
                        zip = zip,
                        entryName = "xl/workbook.xml",
                        content = """
                            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                              <sheets>
                                <sheet name="Data Warga" sheetId="1" r:id="rId1"/>
                              </sheets>
                            </workbook>
                        """.trimIndent()
                    )
                    writeZipText(
                        zip = zip,
                        entryName = "xl/_rels/workbook.xml.rels",
                        content = """
                            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                              <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
                            </Relationships>
                        """.trimIndent()
                    )
                    writeZipText(
                        zip = zip,
                        entryName = "xl/styles.xml",
                        content = """
                            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                              <fonts count="2">
                                <font><sz val="11"/><name val="Calibri"/></font>
                                <font><b/><sz val="11"/><name val="Calibri"/></font>
                              </fonts>
                              <fills count="2">
                                <fill><patternFill patternType="none"/></fill>
                                <fill><patternFill patternType="gray125"/></fill>
                              </fills>
                              <borders count="1">
                                <border><left/><right/><top/><bottom/><diagonal/></border>
                              </borders>
                              <cellStyleXfs count="1">
                                <xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
                              </cellStyleXfs>
                              <cellXfs count="2">
                                <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
                                <xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>
                              </cellXfs>
                            </styleSheet>
                        """.trimIndent()
                    )
                    writeZipText(
                        zip = zip,
                        entryName = "xl/worksheets/sheet1.xml",
                        content = buildSheetXml(allRows)
                    )
                }
            }
        }

    private fun buildSheetXml(rows: List<List<String>>): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
        rows.forEachIndexed { rowIdx, cells ->
            val excelRow = rowIdx + 1
            sb.append("""<row r="$excelRow">""")
            cells.forEachIndexed { colIdx, value ->
                val ref = "${columnIndexToLetters(colIdx)}$excelRow"
                val styleAttr = if (rowIdx == 0) """ s="1"""" else ""
                sb.append("""<c r="$ref" t="inlineStr"$styleAttr><is><t>${escapeXml(value)}</t></is></c>""")
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    private fun writeZipText(zip: ZipOutputStream, entryName: String, content: String) {
        zip.putNextEntry(ZipEntry(entryName))
        zip.write(content.toByteArray(StandardCharsets.UTF_8))
        zip.closeEntry()
    }

    private fun escapeXml(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    private fun columnIndexToLetters(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.append(('A'.code + (n % 26)).toChar())
            n = (n / 26) - 1
        }
        return sb.reverse().toString()
    }

    private fun isZipMagic(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte() || bytes[2] == 0x07.toByte())

    private fun isOle2Magic(bytes: ByteArray): Boolean =
        bytes.size >= 8 &&
            bytes[0] == 0xD0.toByte() &&
            bytes[1] == 0xCF.toByte() &&
            bytes[2] == 0x11.toByte() &&
            bytes[3] == 0xE0.toByte()

    private fun queryDisplayName(contentResolver: ContentResolver, uri: Uri): String? {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    internal fun parseXlsxBytes(bytes: ByteArray): List<List<String>> {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(BufferedInputStream(ByteArrayInputStream(bytes))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val normalizedName = entry.name.trimStart('/')
                    if (normalizedName == "xl/sharedStrings.xml" ||
                        normalizedName == "xl/workbook.xml" ||
                        normalizedName == "xl/_rels/workbook.xml.rels" ||
                        normalizedName.startsWith("xl/worksheets/sheet")
                    ) {
                        entries[normalizedName] = zis.readBytes()
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val sharedStrings = entries["xl/sharedStrings.xml"]
            ?.let { parseSharedStrings(ByteArrayInputStream(it)) }
            ?: emptyList()

        val firstSheetPath = resolveFirstWorksheetPath(entries)
            ?: throw IllegalArgumentException("File Excel tidak memiliki worksheet yang dapat dibaca.")

        val sheetBytes = entries[firstSheetPath]
            ?: throw IllegalArgumentException("Worksheet utama tidak ditemukan di dalam file .xlsx.")

        return parseWorksheetXml(ByteArrayInputStream(sheetBytes), sharedStrings)
    }

    private fun resolveFirstWorksheetPath(entries: Map<String, ByteArray>): String? {
        val relsMap = entries["xl/_rels/workbook.xml.rels"]?.let { parseWorkbookRels(ByteArrayInputStream(it)) }
            ?: emptyMap()
        val firstRid = entries["xl/workbook.xml"]?.let { parseFirstSheetRid(ByteArrayInputStream(it)) }
        if (firstRid != null) {
            val target = relsMap[firstRid]
            if (target != null) {
                val normalized = if (target.startsWith("/")) target.trimStart('/') else "xl/$target"
                if (entries.containsKey(normalized)) return normalized
            }
        }
        if (entries.containsKey("xl/worksheets/sheet1.xml")) return "xl/worksheets/sheet1.xml"
        return entries.keys
            .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .sorted()
            .firstOrNull()
    }

    private fun parseWorkbookRels(stream: InputStream): Map<String, String> {
        val map = mutableMapOf<String, String>()
        val parser = Xml.newPullParser()
        parser.setInput(stream, "UTF-8")
        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG && parser.name == "Relationship") {
                val id = parser.getAttributeValue(null, "Id")
                val target = parser.getAttributeValue(null, "Target")
                if (!id.isNullOrBlank() && !target.isNullOrBlank()) {
                    map[id] = target
                }
            }
            eventType = parser.next()
        }
        return map
    }

    private fun parseFirstSheetRid(stream: InputStream): String? {
        val parser = Xml.newPullParser()
        parser.setInput(stream, "UTF-8")
        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG && parser.name == "sheet") {
                val rid = parser.getAttributeValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
                    ?: parser.getAttributeValue(null, "r:id")
                if (!rid.isNullOrBlank()) return rid
            }
            eventType = parser.next()
        }
        return null
    }

    private fun parseSharedStrings(stream: InputStream): List<String> {
        val list = mutableListOf<String>()
        val parser = Xml.newPullParser()
        parser.setInput(stream, "UTF-8")
        var inSi = false
        var inTextTag = false
        val currentText = StringBuilder()

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "si" -> {
                            inSi = true
                            currentText.setLength(0)
                        }
                        "t" -> if (inSi) inTextTag = true
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inSi && inTextTag) {
                        currentText.append(parser.text ?: "")
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "t" -> inTextTag = false
                        "si" -> {
                            list.add(currentText.toString())
                            inSi = false
                            inTextTag = false
                        }
                    }
                }
            }
            eventType = parser.next()
        }
        return list
    }

    private fun parseWorksheetXml(stream: InputStream, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val parser = Xml.newPullParser()
        parser.setInput(stream, "UTF-8")

        var currentRowCells = mutableMapOf<Int, String>()
        var inRow = false
        var inCell = false
        var currentColIdx = 0
        var nextAutoColIdx = 0
        var currentCellType: String? = null
        var inValueTag = false
        var inInlineTextTag = false
        val valueBuffer = StringBuilder()

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "row" -> {
                            inRow = true
                            currentRowCells = mutableMapOf()
                            nextAutoColIdx = 0
                        }
                        "c" -> if (inRow) {
                            inCell = true
                            val ref = parser.getAttributeValue(null, "r")
                            currentColIdx = ref?.let(::cellRefToColIndex) ?: nextAutoColIdx
                            nextAutoColIdx = currentColIdx + 1
                            currentCellType = parser.getAttributeValue(null, "t")
                            valueBuffer.setLength(0)
                            inValueTag = false
                            inInlineTextTag = false
                        }
                        "v" -> if (inCell) {
                            inValueTag = true
                            valueBuffer.setLength(0)
                        }
                        "t" -> if (inCell && currentCellType == "inlineStr") {
                            inInlineTextTag = true
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inCell && (inValueTag || inInlineTextTag)) {
                        valueBuffer.append(parser.text ?: "")
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "v" -> inValueTag = false
                        "t" -> inInlineTextTag = false
                        "c" -> if (inCell) {
                            val raw = valueBuffer.toString()
                            val resolved = when (currentCellType) {
                                "s" -> {
                                    val idx = raw.trim().toIntOrNull()
                                    if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else ""
                                }
                                "inlineStr", "str", "e" -> raw
                                "b" -> if (raw.trim() == "1") "Ya" else "Tidak"
                                else -> normalizeNumericCell(raw)
                            }
                            currentRowCells[currentColIdx] = resolved.trim()
                            inCell = false
                        }
                        "row" -> if (inRow) {
                            val maxCol = currentRowCells.keys.maxOrNull() ?: -1
                            if (maxCol >= 0) {
                                val rowList = MutableList(maxCol + 1) { idx -> currentRowCells[idx].orEmpty() }
                                if (rowList.any { it.isNotBlank() }) {
                                    rows.add(rowList)
                                }
                            }
                            inRow = false
                        }
                    }
                }
            }
            eventType = parser.next()
        }
        return rows
    }

    private fun cellRefToColIndex(ref: String): Int? {
        var col = 0
        var foundLetter = false
        for (ch in ref) {
            if (ch in 'A'..'Z' || ch in 'a'..'z') {
                foundLetter = true
                col = col * 26 + (ch.uppercaseChar().code - 'A'.code + 1)
            } else {
                break
            }
        }
        return if (foundLetter) col - 1 else null
    }

    internal fun parseCsvBytes(bytes: ByteArray): List<List<String>> {
        val text = BufferedReader(InputStreamReader(ByteArrayInputStream(bytes), StandardCharsets.UTF_8)).use {
            it.readText()
        }.removePrefix("\uFEFF")

        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.isEmpty()) return emptyList()

        val delimiter = detectDelimiter(lines.first())
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val cell = StringBuilder()
        var inQuotes = false
        var i = 0
        val normalizedText = text.replace("\r\n", "\n").replace('\r', '\n')

        while (i < normalizedText.length) {
            val ch = normalizedText[i]
            when {
                inQuotes -> {
                    if (ch == '"') {
                        if (i + 1 < normalizedText.length && normalizedText[i + 1] == '"') {
                            cell.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        cell.append(ch)
                    }
                }
                ch == '"' -> inQuotes = true
                ch == delimiter -> {
                    currentRow.add(cell.toString().trim())
                    cell.setLength(0)
                }
                ch == '\n' -> {
                    currentRow.add(cell.toString().trim())
                    cell.setLength(0)
                    if (currentRow.any { it.isNotBlank() }) {
                        rows.add(currentRow.toList())
                    }
                    currentRow.clear()
                }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(cell.toString().trim())
            if (currentRow.any { it.isNotBlank() }) {
                rows.add(currentRow.toList())
            }
        }
        return rows
    }

    private fun detectDelimiter(sampleLine: String): Char {
        val candidates = listOf(';', ',', '\t')
        var best = ','
        var bestCount = -1
        for (candidate in candidates) {
            var count = 0
            var inQuotes = false
            for (ch in sampleLine) {
                if (ch == '"') inQuotes = !inQuotes
                else if (!inQuotes && ch == candidate) count++
            }
            if (count > bestCount) {
                bestCount = count
                best = candidate
            }
        }
        return if (bestCount > 0) best else ','
    }

    internal fun mapTableToCitizens(fileName: String, table: List<List<String>>): CitizenSheetParseResult {
        if (table.isEmpty()) {
            return CitizenSheetParseResult(
                fileName = fileName,
                rows = emptyList(),
                skippedMessages = listOf("Sheet tidak berisi baris data."),
                usedHeaderRow = false
            )
        }

        // Scan up to first 8 rows to locate header row
        var headerRowIndex = -1
        var headerMapping: Map<Int, CitizenColumnField> = emptyMap()
        val scanLimit = minOf(8, table.size)
        for (idx in 0 until scanLimit) {
            val mapping = detectHeaderMapping(table[idx])
            if (mapping.containsValue(CitizenColumnField.NAME) && mapping.size >= 2) {
                headerRowIndex = idx
                headerMapping = mapping
                break
            }
        }

        val usedHeaderRow = headerRowIndex >= 0
        val startDataIdx = if (usedHeaderRow) headerRowIndex + 1 else 0
        val activeMapping = if (usedHeaderRow) {
            headerMapping
        } else {
            // Fallback to default positional template columns
            mapOf(
                0 to CitizenColumnField.NAME,
                1 to CitizenColumnField.NIK,
                2 to CitizenColumnField.NO_KK,
                3 to CitizenColumnField.ADDRESS,
                4 to CitizenColumnField.RT,
                5 to CitizenColumnField.RW,
                6 to CitizenColumnField.FAMILY_RATIO,
                7 to CitizenColumnField.GENDER,
                8 to CitizenColumnField.BIRTH_INFO,
                9 to CitizenColumnField.OCCUPATION,
                10 to CitizenColumnField.RELIGION,
                11 to CitizenColumnField.BANSOS
            )
        }

        val parsed = mutableListOf<ParsedCitizenRow>()
        val skipped = mutableListOf<String>()

        for (r in startDataIdx until table.size) {
            val row = table[r]
            if (row.all { it.isBlank() }) continue

            var name = ""
            var nik = ""
            var noKk = ""
            var address = ""
            var rt = ""
            var rw = ""
            var familyRatio = ""
            var gender = ""
            var birthInfo = ""
            var birthPlace = ""
            var birthDate = ""
            var occupation = ""
            var religion = ""
            var bansosStatus = ""

            activeMapping.forEach { (colIdx, field) ->
                val value = row.getOrNull(colIdx)?.trim().orEmpty()
                if (value.isNotEmpty()) {
                    when (field) {
                        CitizenColumnField.NAME -> if (name.isBlank()) name = value
                        CitizenColumnField.NIK -> if (nik.isBlank()) nik = normalizeIdNumber(value)
                        CitizenColumnField.NO_KK -> if (noKk.isBlank()) noKk = normalizeIdNumber(value)
                        CitizenColumnField.ADDRESS -> if (address.isBlank()) address = value
                        CitizenColumnField.RT -> if (rt.isBlank()) rt = value
                        CitizenColumnField.RW -> if (rw.isBlank()) rw = value
                        CitizenColumnField.FAMILY_RATIO -> if (familyRatio.isBlank()) familyRatio = value
                        CitizenColumnField.GENDER -> if (gender.isBlank()) gender = normalizeGender(value)
                        CitizenColumnField.BIRTH_INFO -> if (birthInfo.isBlank()) birthInfo = value
                        CitizenColumnField.BIRTH_PLACE -> if (birthPlace.isBlank()) birthPlace = value
                        CitizenColumnField.BIRTH_DATE -> if (birthDate.isBlank()) birthDate = value
                        CitizenColumnField.OCCUPATION -> if (occupation.isBlank()) occupation = value
                        CitizenColumnField.RELIGION -> if (religion.isBlank()) religion = value
                        CitizenColumnField.BANSOS -> if (bansosStatus.isBlank()) bansosStatus = value
                    }
                }
            }

            if (birthInfo.isBlank() && (birthPlace.isNotBlank() || birthDate.isNotBlank())) {
                birthInfo = listOf(birthPlace, birthDate).filter { it.isNotBlank() }.joinToString(", ")
            }

            val displayRowNumber = r + 1
            if (name.isBlank()) {
                skipped.add("Baris $displayRowNumber dilewati karena kolom Nama kosong.")
                continue
            }

            // Guard against accidental second header row inside data
            if (!usedHeaderRow && r == 0 && name.equals("nama", ignoreCase = true)) {
                continue
            }

            parsed.add(
                ParsedCitizenRow(
                    rowNumber = displayRowNumber,
                    name = name.take(120),
                    nik = nik.take(32),
                    noKk = noKk.take(32),
                    address = address.ifBlank { "Desa Bangunrejo" }.take(250),
                    rt = rt.ifBlank { "01" }.take(10),
                    rw = rw.ifBlank { "04" }.take(10),
                    familyRatio = familyRatio.ifBlank { "1 / 4" }.take(20),
                    gender = gender.ifBlank { "Laki-laki" }.take(30),
                    birthInfo = birthInfo.take(120),
                    occupation = occupation.take(100),
                    religion = religion.ifBlank { "Islam" }.take(50),
                    bansosStatus = bansosStatus.ifBlank { "Non-Bansos" }.take(100)
                )
            )
        }

        return CitizenSheetParseResult(
            fileName = fileName,
            rows = parsed,
            skippedMessages = skipped,
            usedHeaderRow = usedHeaderRow
        )
    }

    private fun detectHeaderMapping(row: List<String>): Map<Int, CitizenColumnField> {
        val mapping = mutableMapOf<Int, CitizenColumnField>()
        row.forEachIndexed { idx, raw ->
            val field = matchHeaderField(raw)
            if (field != null && !mapping.containsValue(field)) {
                mapping[idx] = field
            }
        }
        return mapping
    }

    private fun matchHeaderField(rawHeader: String): CitizenColumnField? {
        val norm = rawHeader.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
        if (norm.isBlank()) return null

        return when {
            norm in setOf("nama", "nama lengkap", "nama warga", "nama penduduk", "penduduk", "warga", "name", "full name") ->
                CitizenColumnField.NAME
            norm in setOf("nik", "no nik", "nomor nik") ->
                CitizenColumnField.NIK
            norm in setOf("kk", "no kk", "nomor kk", "kartu keluarga", "no kartu keluarga") ->
                CitizenColumnField.NO_KK
            norm in setOf("alamat", "alamat dusun", "dusun", "dukuh", "desa", "wilayah", "address") ->
                CitizenColumnField.ADDRESS
            norm in setOf("rt", "no rt", "nomor rt") ->
                CitizenColumnField.RT
            norm in setOf("rw", "no rw", "nomor rw") ->
                CitizenColumnField.RW
            norm in setOf("keluarga", "jumlah keluarga", "rasio", "rasio keluarga", "l p", "anggota keluarga", "family ratio") ->
                CitizenColumnField.FAMILY_RATIO
            norm in setOf("jenis kelamin", "kelamin", "jk", "j k", "gender", "sex") ->
                CitizenColumnField.GENDER
            norm in setOf("ttl", "tempat tgl lahir", "tempat tanggal lahir", "tempat dan tanggal lahir", "birth info", "kelahiran") ->
                CitizenColumnField.BIRTH_INFO
            norm in setOf("tempat lahir", "kota lahir", "birth place") ->
                CitizenColumnField.BIRTH_PLACE
            norm in setOf("tanggal lahir", "tgl lahir", "birth date", "dob") ->
                CitizenColumnField.BIRTH_DATE
            norm in setOf("pekerjaan", "kerja", "profesi", "occupation", "job") ->
                CitizenColumnField.OCCUPATION
            norm in setOf("agama", "kepercayaan", "religion") ->
                CitizenColumnField.RELIGION
            norm in setOf("bansos", "status bansos", "bantuan", "status bantuan", "jenis bansos") ->
                CitizenColumnField.BANSOS
            else -> null
        }
    }

    private fun normalizeGender(raw: String): String {
        val clean = raw.trim().lowercase(Locale.ROOT)
        return when {
            clean in setOf("l", "lk", "laki", "laki-laki", "laki laki", "pria", "male", "m") -> "Laki-laki"
            clean in setOf("p", "pr", "perempuan", "wanita", "female", "f") -> "Perempuan"
            else -> raw.trim()
        }
    }

    private fun normalizeIdNumber(raw: String): String {
        val cleaned = normalizeNumericCell(raw)
        return cleaned.removePrefix("'").trim()
    }

    private fun normalizeNumericCell(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        // Preserve strings without decimal/scientific formatting (e.g. "01", "004", "331701...")
        val hasDecimalOrExponent = trimmed.contains('.') || trimmed.contains('e', ignoreCase = true)
        if (!hasDecimalOrExponent) return trimmed
        val looksNumeric = Regex("^-?\\d+(?:\\.\\d+)?(?:[Ee][+-]?\\d+)?$").matches(trimmed)
        if (!looksNumeric) return trimmed
        return runCatching {
            val bd = BigDecimal(trimmed).stripTrailingZeros()
            bd.toPlainString()
        }.getOrDefault(trimmed)
    }
}
