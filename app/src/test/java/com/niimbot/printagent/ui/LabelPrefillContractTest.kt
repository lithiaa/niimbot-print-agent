package com.niimbot.printagent.ui

import com.niimbot.printagent.pos.PosProduct
import com.niimbot.printagent.pos.PosSupplier
import org.junit.Assert.assertEquals
import org.junit.Test

class LabelPrefillContractTest {

    @Test
    fun `product data is mapped into the label form`() {
        val product = PosProduct(
            sku = " sku-1 ",
            nama = "Kopi Susu",
            hargaBeli = 12_000,
            hargaJual = 18_000,
            hargaBeliKode = "KB12",
            supplier = PosSupplier(
                id = 7,
                namaSupplier = "Supplier Utama",
                kodeSupplier = "SUP-7"
            ),
            createdAt = "2026-09-04T08:30:00Z"
        )

        val result = LabelPrefillContract.fromProduct(product)

        assertEquals("SKU-1", result.sku)
        assertEquals("Kopi Susu", result.name)
        assertEquals(12_000, result.purchasePrice)
        assertEquals(18_000, result.salePrice)
        assertEquals("KB12", result.purchasePriceCode)
        assertEquals(7L, result.supplierId)
        assertEquals("SUP-7", result.supplierCode)
        assertEquals("Supplier Utama - SUP-7", result.supplierDisplay)
    }

    @Test
    fun `supplier linked only through the suppliers list fills the form`() {
        val product = PosProduct(
            sku = "SKU-2",
            nama = "Teh",
            hargaBeli = 5_000,
            hargaJual = 8_000,
            suppliers = listOf(
                PosSupplier(id = 3, namaSupplier = "Supplier Lain", kodeSupplier = "SUP-3"),
                PosSupplier(id = 9, namaSupplier = "Supplier Utama", kodeSupplier = "SUP-9", isPrimary = true)
            )
        )

        val result = LabelPrefillContract.fromProduct(product)

        assertEquals(9L, result.supplierId)
        assertEquals("SUP-9", result.supplierCode)
        assertEquals("Supplier Utama - SUP-9", result.supplierDisplay)
    }

    @Test
    fun `primary supplier field is used when the legacy supplier is missing`() {
        val product = PosProduct(
            sku = "SKU-3",
            nama = "Gula",
            hargaBeli = 10_000,
            hargaJual = 13_000,
            primarySupplierId = 4,
            primarySupplier = PosSupplier(id = 4, namaSupplier = "Toko Gula", kodeSupplier = "TG")
        )

        val result = LabelPrefillContract.fromProduct(product)

        assertEquals(4L, result.supplierId)
        assertEquals("Toko Gula - TG", result.supplierDisplay)
    }

    @Test
    fun `product without any supplier leaves the field empty`() {
        val result = LabelPrefillContract.fromProduct(
            PosProduct(sku = "SKU-4", nama = "Garam", hargaBeli = 1_000, hargaJual = 2_000)
        )

        assertEquals(null, result.supplierId)
        assertEquals("", result.supplierCode)
        assertEquals("", result.supplierDisplay)
    }
}
