package com.niimbot.printagent.util

import com.niimbot.printagent.label.LabelGenerator
import com.niimbot.printagent.pos.PosProduct
import com.niimbot.printagent.pos.PosProductCreateInput
import com.niimbot.printagent.pos.PosProductEditInput
import com.niimbot.printagent.pos.PosProductRules
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

data class ProductExcelRow(
    val sku: String = "",
    val nama: String = "",
    val merek: String = "",
    val hargaModal: Long = 0L,
    val hargaBeliKode: String = "",
    val hargaJual: Long = 0L,
    val stok: Int = 0,
    val stokMinimum: Int = 5,
    val satuan: String = "pcs",
    val supplierId: Long? = null,
    val supplierNama: String = "",
    val deskripsi: String = ""
) {
    fun toCreateInput(autoSkuFallback: String): PosProductCreateInput {
        val finalSku = sku.trim().ifEmpty { autoSkuFallback }
        val finalSatuan = satuan.trim().ifEmpty { "pcs" }
        val finalKodeModal = hargaBeliKode.trim().ifEmpty {
            LabelGenerator.encodePurchasePrice(hargaModal)
        }
        return PosProductCreateInput(
            sku = finalSku,
            nama = nama.trim(),
            merek = merek.trim().takeIf { it.isNotEmpty() },
            supplierId = supplierId,
            hargaBeli = hargaModal.coerceAtLeast(0L),
            hargaBeliKode = finalKodeModal,
            hargaJual = hargaJual.coerceAtLeast(0L),
            stokMinimum = stokMinimum.coerceAtLeast(0),
            stokAwal = stok.coerceAtLeast(0),
            satuan = finalSatuan,
            deskripsi = deskripsi.trim().takeIf { it.isNotEmpty() }
        )
    }

    fun toEditInput(existing: PosProduct): PosProductEditInput {
        val finalNama = nama.trim().ifEmpty { existing.nama }
        val finalMerek = merek.trim().takeIf { it.isNotEmpty() } ?: existing.merek
        val finalSupplierId = supplierId ?: existing.supplier?.id ?: existing.primarySupplierId
        val finalModal = if (hargaModal > 0L) hargaModal else existing.hargaBeli
        val finalKode = if (hargaBeliKode.isNotBlank()) hargaBeliKode.trim()
            else LabelGenerator.encodePurchasePrice(finalModal)
        val finalJual = if (hargaJual > 0L) hargaJual else existing.hargaJual
        val finalStokMin = if (stokMinimum > 0) stokMinimum else existing.stokMinimum
        val finalSatuan = satuan.trim().ifEmpty { existing.satuan }
        val finalDesc = deskripsi.trim().takeIf { it.isNotEmpty() } ?: existing.deskripsi

        return PosProductEditInput(
            sku = existing.sku,
            nama = finalNama,
            merek = finalMerek,
            supplierId = finalSupplierId,
            hargaBeli = finalModal,
            hargaBeliKode = finalKode,
            hargaJual = finalJual,
            stokMinimum = finalStokMin,
            satuan = finalSatuan,
            deskripsi = finalDesc
        )
    }
}

enum class ProductExcelColumn {
    SKU,
    NAMA,
    MEREK,
    HARGA_MODAL,
    KODE_MODAL,
    HARGA_JUAL,
    STOK,
    STOK_MINIMUM,
    SATUAN,
    SUPPLIER_ID,
    NAMA_SUPPLIER,
    STATUS_STOK,
    DESKRIPSI,
    UNKNOWN
}

object ProductExcelHelper {

    val TEMPLATE_HEADERS = listOf(
        "SKU",
        "Nama Barang",
        "Merek",
        "Harga Modal",
        "Harga Jual",
        "Stok Awal",
        "Stok Minimum",
        "Satuan",
        "Supplier ID",
        "Deskripsi"
    )

    val EXPORT_HEADERS = listOf(
        "SKU",
        "Nama Barang",
        "Merek",
        "Harga Modal",
        "Kode Modal",
        "Harga Jual",
        "Stok Saat Ini",
        "Stok Minimum",
        "Satuan",
        "Supplier ID",
        "Nama Supplier",
        "Status Stok",
        "Deskripsi"
    )

    fun createTemplateWorkbook(output: OutputStream) {
        val sampleRows = listOf(
            listOf(
                "LTA-001",
                "Kemeja Flanel Merah M",
                "Lithia",
                "50000",
                "85000",
                "20",
                "5",
                "pcs",
                "1",
                "Bahan katun flanel halus"
            ),
            listOf(
                "",
                "Celana Chino Hitam 32",
                "Lithia",
                "70000",
                "120000",
                "15",
                "5",
                "pcs",
                "",
                "SKU kosong akan dibuat otomatis saat Tambah Baru"
            ),
            listOf(
                "LTA-002",
                "Kaos Polos Hitam XL",
                "Lithia",
                "35000",
                "60000",
                "30",
                "10",
                "pcs",
                "",
                "Untuk Perbarui Data, SKU wajib diisi sebagai acuan"
            )
        )
        writeXlsx(output, sheetName = "Template Barang", headers = TEMPLATE_HEADERS, data = sampleRows)
    }

    fun exportProductsWorkbook(output: OutputStream, products: List<PosProduct>) {
        val dataRows = products.map { p ->
            listOf(
                p.sku,
                p.nama,
                p.merek.orEmpty(),
                p.hargaBeli.toString(),
                p.hargaBeliKode ?: LabelGenerator.encodePurchasePrice(p.hargaBeli),
                p.hargaJual.toString(),
                p.stok.toString(),
                p.stokMinimum.toString(),
                p.satuan,
                (p.supplier?.id ?: p.primarySupplierId)?.toString().orEmpty(),
                (p.supplier?.displayName ?: p.primarySupplier?.displayName).orEmpty(),
                p.stokStatus.orEmpty(),
                p.deskripsi.orEmpty()
            )
        }
        writeXlsx(output, sheetName = "Data Barang", headers = EXPORT_HEADERS, data = dataRows)
    }

    fun writeXlsx(
        outputStream: OutputStream,
        sheetName: String,
        headers: List<String>,
        data: List<List<String>>
    ) {
        val zos = ZipOutputStream(outputStream)

        // 1. [Content_Types].xml
        zos.putNextEntry(ZipEntry("[Content_Types].xml"))
        zos.write(
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>""".toByteArray(StandardCharsets.UTF_8)
        )
        zos.closeEntry()

        // 2. _rels/.rels
        zos.putNextEntry(ZipEntry("_rels/.rels"))
        zos.write(
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>""".toByteArray(StandardCharsets.UTF_8)
        )
        zos.closeEntry()

        // 3. xl/_rels/workbook.xml.rels
        zos.putNextEntry(ZipEntry("xl/_rels/workbook.xml.rels"))
        zos.write(
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>""".toByteArray(StandardCharsets.UTF_8)
        )
        zos.closeEntry()

        // 4. xl/workbook.xml
        val safeSheetName = escapeXml(sheetName.ifBlank { "Sheet1" })
        zos.putNextEntry(ZipEntry("xl/workbook.xml"))
        zos.write(
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="$safeSheetName" sheetId="1" r:id="rId1"/>
  </sheets>
</workbook>""".toByteArray(StandardCharsets.UTF_8)
        )
        zos.closeEntry()

        // 5. xl/styles.xml
        zos.putNextEntry(ZipEntry("xl/styles.xml"))
        zos.write(
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="2">
    <font><name val="Calibri"/><sz val="11"/></font>
    <font><b/><name val="Calibri"/><sz val="11"/></font>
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
</styleSheet>""".toByteArray(StandardCharsets.UTF_8)
        )
        zos.closeEntry()

        // 6. xl/worksheets/sheet1.xml
        zos.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
        val sheetBuilder = StringBuilder(1024 + data.size * 256)
        sheetBuilder.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData>
""")

        // Row 1: Headers (style s="1" for bold)
        sheetBuilder.append("    <row r=\"1\">\n")
        headers.forEachIndexed { colIndex, header ->
            val colRef = getColumnLetter(colIndex + 1) + "1"
            val escaped = escapeXml(header)
            sheetBuilder.append("      <c r=\"$colRef\" t=\"inlineStr\" s=\"1\"><is><t>$escaped</t></is></c>\n")
        }
        sheetBuilder.append("    </row>\n")

        // Data rows
        data.forEachIndexed { rowIndex, row ->
            val rowNum = rowIndex + 2
            sheetBuilder.append("    <row r=\"$rowNum\">\n")
            row.forEachIndexed { colIndex, cellValue ->
                val colRef = getColumnLetter(colIndex + 1) + rowNum
                val trimmed = cellValue.trim()
                val isNum = trimmed.isNotEmpty() && trimmed.all { it.isDigit() } && trimmed.length <= 15
                if (isNum) {
                    sheetBuilder.append("      <c r=\"$colRef\"><v>$trimmed</v></c>\n")
                } else {
                    val escaped = escapeXml(trimmed)
                    sheetBuilder.append("      <c r=\"$colRef\" t=\"inlineStr\"><is><t>$escaped</t></is></c>\n")
                }
            }
            sheetBuilder.append("    </row>\n")
        }

        sheetBuilder.append("""  </sheetData>
</worksheet>""")
        zos.write(sheetBuilder.toString().toByteArray(StandardCharsets.UTF_8))
        zos.closeEntry()

        zos.finish()
        zos.flush()
    }

    fun parseProductRows(inputStream: InputStream): List<ProductExcelRow> {
        val rawGrid = readRawTable(inputStream)
        if (rawGrid.isEmpty()) return emptyList()

        val headerRow = rawGrid.first()
        val columnMap = mutableMapOf<Int, ProductExcelColumn>()
        headerRow.forEachIndexed { index, title ->
            columnMap[index] = matchColumn(title)
        }

        val results = mutableListOf<ProductExcelRow>()
        for (i in 1 until rawGrid.size) {
            val row = rawGrid[i]
            if (row.all { it.isBlank() }) continue

            var sku = ""
            var nama = ""
            var merek = ""
            var hargaModal = 0L
            var hargaBeliKode = ""
            var hargaJual = 0L
            var stok = 0
            var stokMinimum = 5
            var satuan = "pcs"
            var supplierId: Long? = null
            var supplierNama = ""
            var deskripsi = ""

            row.forEachIndexed { colIndex, value ->
                val colType = columnMap[colIndex] ?: ProductExcelColumn.UNKNOWN
                val v = value.trim()
                when (colType) {
                    ProductExcelColumn.SKU -> sku = PosProductRules.normalizeSku(v)
                    ProductExcelColumn.NAMA -> nama = v
                    ProductExcelColumn.MEREK -> merek = v
                    ProductExcelColumn.HARGA_MODAL -> hargaModal = parseLongSafe(v)
                    ProductExcelColumn.KODE_MODAL -> hargaBeliKode = v
                    ProductExcelColumn.HARGA_JUAL -> hargaJual = parseLongSafe(v)
                    ProductExcelColumn.STOK -> stok = parseIntSafe(v, 0)
                    ProductExcelColumn.STOK_MINIMUM -> stokMinimum = parseIntSafe(v, 5)
                    ProductExcelColumn.SATUAN -> if (v.isNotEmpty()) satuan = v
                    ProductExcelColumn.SUPPLIER_ID -> supplierId = v.toLongOrNull()
                    ProductExcelColumn.NAMA_SUPPLIER -> supplierNama = v
                    ProductExcelColumn.DESKRIPSI -> deskripsi = v
                    ProductExcelColumn.STATUS_STOK, ProductExcelColumn.UNKNOWN -> Unit
                }
            }

            if (nama.isNotBlank() || sku.isNotBlank()) {
                results.add(
                    ProductExcelRow(
                        sku = sku,
                        nama = nama,
                        merek = merek,
                        hargaModal = hargaModal,
                        hargaBeliKode = hargaBeliKode,
                        hargaJual = hargaJual,
                        stok = stok,
                        stokMinimum = stokMinimum,
                        satuan = satuan,
                        supplierId = supplierId,
                        supplierNama = supplierNama,
                        deskripsi = deskripsi
                    )
                )
            }
        }
        return results
    }

    fun readRawTable(inputStream: InputStream): List<List<String>> {
        val bytes = inputStream.readBytes()
        if (isZipFile(bytes)) {
            return readXlsxGrid(ByteArrayInputStream(bytes))
        }
        return readCsvGrid(ByteArrayInputStream(bytes))
    }

    private fun isZipFile(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
                bytes[0] == 0x50.toByte() &&
                bytes[1] == 0x4B.toByte() &&
                bytes[2] == 0x03.toByte() &&
                bytes[3] == 0x04.toByte()
    }

    private fun readXlsxGrid(inputStream: InputStream): List<List<String>> {
        val entries = mutableMapOf<String, ByteArray>()
        val zis = ZipInputStream(inputStream)
        var entry: ZipEntry? = zis.nextEntry
        while (entry != null) {
            val name = entry.name
            val baos = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var count: Int
            while (zis.read(buf).also { count = it } != -1) {
                baos.write(buf, 0, count)
            }
            entries[name] = baos.toByteArray()
            entry = zis.nextEntry
        }

        // Shared strings
        val sharedStrings = mutableListOf<String>()
        entries["xl/sharedStrings.xml"]?.let { ssBytes ->
            parseSharedStrings(ssBytes, sharedStrings)
        }

        // Sheet 1
        val sheetBytes = entries["xl/worksheets/sheet1.xml"]
            ?: entries.entries.firstOrNull { it.key.startsWith("xl/worksheets/sheet") }?.value
            ?: return emptyList()

        return parseSheetXml(sheetBytes, sharedStrings)
    }

    private fun parseSharedStrings(xmlBytes: ByteArray, result: MutableList<String>) {
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = false
        val parser = factory.newSAXParser()

        parser.parse(
            InputSource(ByteArrayInputStream(xmlBytes)),
            object : DefaultHandler() {
                private var inSi = false
                private var inT = false
                private val textBuffer = StringBuilder()

                override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes?) {
                    if (qName.equals("si", ignoreCase = true)) {
                        inSi = true
                        textBuffer.setLength(0)
                    } else if (inSi && qName.equals("t", ignoreCase = true)) {
                        inT = true
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inT) {
                        textBuffer.append(ch, start, length)
                    }
                }

                override fun endElement(uri: String?, localName: String?, qName: String) {
                    if (inSi && qName.equals("t", ignoreCase = true)) {
                        inT = false
                    } else if (qName.equals("si", ignoreCase = true)) {
                        inSi = false
                        result.add(textBuffer.toString())
                    }
                }
            }
        )
    }

    private fun parseSheetXml(xmlBytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = false
        val parser = factory.newSAXParser()

        parser.parse(
            InputSource(ByteArrayInputStream(xmlBytes)),
            object : DefaultHandler() {
                private var inRow = false
                private var inCell = false
                private var currentCellCol = 0
                private var currentCellType = ""
                private val cellTextBuffer = StringBuilder()
                private val rowCells = mutableMapOf<Int, String>()

                override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes?) {
                    if (qName.equals("row", ignoreCase = true)) {
                        inRow = true
                        rowCells.clear()
                    } else if (inRow && qName.equals("c", ignoreCase = true)) {
                        inCell = true
                        cellTextBuffer.setLength(0)
                        val r = attributes?.getValue("r").orEmpty()
                        currentCellCol = columnLettersToIndex(r)
                        currentCellType = attributes?.getValue("t").orEmpty()
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inCell) {
                        cellTextBuffer.append(ch, start, length)
                    }
                }

                override fun endElement(uri: String?, localName: String?, qName: String) {
                    if (inRow && qName.equals("c", ignoreCase = true)) {
                        inCell = false
                        val rawValue = cellTextBuffer.toString().trim()
                        val finalValue = if (currentCellType.equals("s", ignoreCase = true)) {
                            val idx = rawValue.toIntOrNull()
                            if (idx != null && idx in sharedStrings.indices) {
                                sharedStrings[idx]
                            } else {
                                rawValue
                            }
                        } else {
                            rawValue
                        }
                        rowCells[currentCellCol] = finalValue
                    } else if (qName.equals("row", ignoreCase = true)) {
                        inRow = false
                        if (rowCells.isNotEmpty()) {
                            val maxCol = rowCells.keys.maxOrNull() ?: 0
                            val rowList = MutableList(maxCol + 1) { "" }
                            for ((col, text) in rowCells) {
                                if (col in rowList.indices) {
                                    rowList[col] = text
                                }
                            }
                            rows.add(rowList)
                        }
                    }
                }
            }
        )
        return rows
    }

    private fun readCsvGrid(inputStream: InputStream): List<List<String>> {
        val reader = BufferedReader(InputStreamReader(inputStream, StandardCharsets.UTF_8))
        val rows = mutableListOf<List<String>>()
        var line: String? = reader.readLine()
        var delimiter = ','
        var determined = false

        while (line != null) {
            val trimmed = line.trim()
            if (trimmed.isNotEmpty()) {
                if (!determined) {
                    delimiter = when {
                        trimmed.count { it == ';' } > trimmed.count { it == ',' } -> ';'
                        trimmed.count { it == '\t' } > trimmed.count { it == ',' } -> '\t'
                        else -> ','
                    }
                    determined = true
                }
                rows.add(parseCsvLine(trimmed, delimiter))
            }
            line = reader.readLine()
        }
        return rows
    }

    private fun parseCsvLine(line: String, delimiter: Char): List<String> {
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c == '\"') {
                if (inQuotes && i + 1 < line.length && line[i + 1] == '\"') {
                    cur.append('\"')
                    i++
                } else {
                    inQuotes = !inQuotes
                }
            } else if (c == delimiter && !inQuotes) {
                result.add(cur.toString().trim())
                cur.setLength(0)
            } else {
                cur.append(c)
            }
            i++
        }
        result.add(cur.toString().trim())
        return result
    }

    fun matchColumn(rawHeader: String): ProductExcelColumn {
        val h = rawHeader.trim().lowercase().replace("_", " ").replace("-", " ")
        return when {
            h.contains("supplier id") || h.contains("id supplier") -> ProductExcelColumn.SUPPLIER_ID
            h.contains("supplier") -> ProductExcelColumn.NAMA_SUPPLIER
            h == "sku" || h.contains("kode barang") || h == "barcode" -> ProductExcelColumn.SKU
            h.contains("kode modal") || h.contains("kode harga") -> ProductExcelColumn.KODE_MODAL
            h.contains("harga modal") || h.contains("harga beli") || h == "modal" || h == "cost" -> ProductExcelColumn.HARGA_MODAL
            h.contains("harga jual") || h == "jual" || h.contains("price") -> ProductExcelColumn.HARGA_JUAL
            h.contains("minimum") || h.contains("min") -> ProductExcelColumn.STOK_MINIMUM
            h.contains("status") -> ProductExcelColumn.STATUS_STOK
            h.contains("stok") || h.contains("stock") || h == "qty" || h == "jumlah" -> ProductExcelColumn.STOK
            h == "satuan" || h == "unit" || h == "uom" -> ProductExcelColumn.SATUAN
            h.contains("nama") || h == "name" || h == "produk" || h == "barang" -> ProductExcelColumn.NAMA
            h.contains("merek") || h == "brand" -> ProductExcelColumn.MEREK
            h.contains("status") -> ProductExcelColumn.STATUS_STOK
            h.contains("deskripsi") || h.contains("keterangan") || h.contains("desc") -> ProductExcelColumn.DESKRIPSI
            else -> ProductExcelColumn.UNKNOWN
        }
    }

    fun parseLongSafe(raw: String): Long {
        val s = raw.trim().replace("Rp", "", ignoreCase = true).trim()
        if (s.isEmpty()) return 0L
        val normalized = if (s.contains(".") && !s.contains(",")) {
            val parts = s.split(".")
            if (parts.size > 2) {
                s.replace(".", "")
            } else if (parts.size == 2 && parts[1].length == 3) {
                s.replace(".", "")
            } else {
                parts[0]
            }
        } else if (s.contains(",") && !s.contains(".")) {
            val parts = s.split(",")
            if (parts.size > 2 || (parts.size == 2 && parts[1].length == 3)) {
                s.replace(",", "")
            } else {
                parts[0]
            }
        } else if (s.contains(".") && s.contains(",")) {
            if (s.indexOf(".") < s.indexOf(",")) {
                s.substringBefore(",").replace(".", "")
            } else {
                s.substringBefore(".").replace(",", "")
            }
        } else {
            s
        }
        val digitsOnly = normalized.filter { it.isDigit() || it == '-' }
        return digitsOnly.toLongOrNull() ?: 0L
    }

    fun parseIntSafe(raw: String, defaultVal: Int = 0): Int {
        val s = raw.trim()
        if (s.isEmpty()) return defaultVal
        val longVal = parseLongSafe(s)
        return if (longVal != 0L) longVal.toInt() else defaultVal
    }

    fun getColumnLetter(colIndex: Int): String {
        var num = colIndex
        var colName = ""
        while (num > 0) {
            val rem = (num - 1) % 26
            colName = ('A' + rem) + colName
            num = (num - 1) / 26
        }
        return colName
    }

    fun columnLettersToIndex(cellRef: String): Int {
        val letters = cellRef.takeWhile { it.isLetter() }.uppercase()
        if (letters.isEmpty()) return 0
        var result = 0
        for (c in letters) {
            result = result * 26 + (c - 'A' + 1)
        }
        return (result - 1).coerceAtLeast(0)
    }

    fun escapeXml(text: String): String {
        return text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}
