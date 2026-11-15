package com.niimbot.printagent.util

import com.niimbot.printagent.pos.PosProduct
import com.niimbot.printagent.pos.PosSupplier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ProductExcelHelperTest {

    @Test
    fun `column letter conversion is accurate`() {
        assertEquals("A", ProductExcelHelper.getColumnLetter(1))
        assertEquals("Z", ProductExcelHelper.getColumnLetter(26))
        assertEquals("AA", ProductExcelHelper.getColumnLetter(27))
        assertEquals("AB", ProductExcelHelper.getColumnLetter(28))

        assertEquals(0, ProductExcelHelper.columnLettersToIndex("A1"))
        assertEquals(25, ProductExcelHelper.columnLettersToIndex("Z10"))
        assertEquals(26, ProductExcelHelper.columnLettersToIndex("AA5"))
        assertEquals(27, ProductExcelHelper.columnLettersToIndex("AB2"))
    }

    @Test
    fun `number parser handles various formats`() {
        assertEquals(50000L, ProductExcelHelper.parseLongSafe("50000"))
        assertEquals(50000L, ProductExcelHelper.parseLongSafe("50000.0"))
        assertEquals(50000L, ProductExcelHelper.parseLongSafe("Rp 50.000"))
        assertEquals(50000L, ProductExcelHelper.parseLongSafe("50,000"))
        assertEquals(0L, ProductExcelHelper.parseLongSafe(""))

        assertEquals(15, ProductExcelHelper.parseIntSafe("15"))
        assertEquals(15, ProductExcelHelper.parseIntSafe("15.0"))
        assertEquals(5, ProductExcelHelper.parseIntSafe("", 5))
    }

    @Test
    fun `template workbook roundtrip generation and parsing`() {
        val baos = ByteArrayOutputStream()
        ProductExcelHelper.createTemplateWorkbook(baos)
        val bytes = baos.toByteArray()
        assertTrue(bytes.isNotEmpty())

        val parsedRows = ProductExcelHelper.parseProductRows(ByteArrayInputStream(bytes))
        assertTrue(parsedRows.isNotEmpty())
        assertEquals("LTA-001", parsedRows[0].sku)
        assertEquals("Kemeja Flanel Merah M", parsedRows[0].nama)
        assertEquals("Lithia", parsedRows[0].merek)
        assertEquals(50000L, parsedRows[0].hargaModal)
        assertEquals(85000L, parsedRows[0].hargaJual)
        assertEquals(20, parsedRows[0].stok)
        assertEquals(5, parsedRows[0].stokMinimum)
        assertEquals("pcs", parsedRows[0].satuan)
        assertEquals(1L, parsedRows[0].supplierId)
    }

    @Test
    fun `export products workbook roundtrip`() {
        val products = listOf(
            PosProduct(
                id = 101L,
                sku = "SKU-EXPORT-1",
                nama = "Baju Kaos Lithia",
                hargaBeli = 40000L,
                hargaJual = 75000L,
                stok = 12,
                satuan = "pcs",
                merek = "Lithia",
                stokMinimum = 3,
                stokStatus = "Aman",
                deskripsi = "Kaos katun",
                supplier = PosSupplier(id = 5L, nama = "Supplier Kaos")
            )
        )

        val baos = ByteArrayOutputStream()
        ProductExcelHelper.exportProductsWorkbook(baos, products)
        val bytes = baos.toByteArray()
        assertTrue(bytes.isNotEmpty())

        val parsedRows = ProductExcelHelper.parseProductRows(ByteArrayInputStream(bytes))
        assertEquals(1, parsedRows.size)
        val row = parsedRows[0]
        assertEquals("SKU-EXPORT-1", row.sku)
        assertEquals("Baju Kaos Lithia", row.nama)
        assertEquals(40000L, row.hargaModal)
        assertEquals(75000L, row.hargaJual)
        assertEquals(12, row.stok)
        assertEquals(3, row.stokMinimum)
        assertEquals(5L, row.supplierId)
    }

    @Test
    fun `csv fallback parser reads csv content correctly`() {
        val csv = """
            SKU,Nama Barang,Harga Modal,Harga Jual,Stok,Satuan
            LTA-CSV-1,"Barang, Spesial",25000,45000,10,pcs
            LTA-CSV-2,Barang Biasa,30000,50000,5,pcs
        """.trimIndent()

        val parsedRows = ProductExcelHelper.parseProductRows(ByteArrayInputStream(csv.toByteArray()))
        assertEquals(2, parsedRows.size)
        assertEquals("LTA-CSV-1", parsedRows[0].sku)
        assertEquals("Barang, Spesial", parsedRows[0].nama)
        assertEquals(25000L, parsedRows[0].hargaModal)
        assertEquals(45000L, parsedRows[0].hargaJual)
        assertEquals(10, parsedRows[0].stok)

        assertEquals("LTA-CSV-2", parsedRows[1].sku)
        assertEquals("Barang Biasa", parsedRows[1].nama)
    }

    @Test
    fun `toCreateInput and toEditInput map correctly`() {
        val row = ProductExcelRow(
            sku = "",
            nama = "Produk Baru",
            hargaModal = 20000L,
            hargaJual = 35000L,
            stok = 10,
            stokMinimum = 2
        )
        val createInput = row.toCreateInput(autoSkuFallback = "AUTO-001")
        assertEquals("AUTO-001", createInput.sku)
        assertEquals("Produk Baru", createInput.nama)
        assertEquals(20000L, createInput.hargaBeli)
        assertEquals(35000L, createInput.hargaJual)
        assertEquals(10, createInput.stokAwal)

        val existing = PosProduct(
            id = 200L,
            sku = "LTA-EXIST",
            nama = "Nama Lama",
            hargaBeli = 15000L,
            hargaJual = 30000L,
            stok = 5,
            satuan = "pcs"
        )
        val updateRow = ProductExcelRow(
            sku = "LTA-EXIST",
            nama = "Nama Baru",
            hargaModal = 18000L,
            hargaJual = 32000L
        )
        val editInput = updateRow.toEditInput(existing)
        assertEquals("LTA-EXIST", editInput.sku)
        assertEquals("Nama Baru", editInput.nama)
        assertEquals(18000L, editInput.hargaBeli)
        assertEquals(32000L, editInput.hargaJual)
        assertEquals("pcs", editInput.satuan)
    }
}

