package com.niimbot.printagent.label

import com.niimbot.printagent.util.AppLanguage
import com.niimbot.printagent.pos.PosProductRules

data class LabelFormInput(
    val sku: String,
    val nama: String,
    val hargaBeli: String,
    val hargaJual: String,
    val qty: String,
    val jumlahBarangMasuk: String,
    val addToPos: Boolean,
    val labelSize: LabelSize = LabelSize.MM_50_X_30,
    val kodeHargaBeli: String = "",
    val itemQty: String = "1",
    val supplierCode: String = "",
    val tanggalMasuk: String = LabelDate.todayIso(),
    val supplierId: Long? = null
)

data class LabelData(
    val sku: String,
    val nama: String,
    val hargaBeli: Long,
    val hargaJual: Long,
    val qty: Int,
    val jumlahBarangMasuk: Int,
    val labelSize: LabelSize = LabelSize.MM_50_X_30,
    val kodeHargaBeli: String? = null,
    val itemQty: Int = 1,
    val supplierCode: String? = null,
    val tanggalMasuk: String = LabelDate.todayIso(),
    val supplierId: Long? = null
)

enum class LabelField {
    SKU, NAMA, HARGA_BELI, HARGA_JUAL, QTY, ITEM_QTY, SUPPLIER_CODE,
    JUMLAH_BARANG_MASUK, TANGGAL_MASUK
}

data class LabelValidationResult(
    val data: LabelData?,
    val errors: Map<LabelField, String>
)

object LabelFormRules {
    fun validate(input: LabelFormInput): LabelValidationResult {
        val errors = linkedMapOf<LabelField, String>()
        val sku = PosProductRules.normalizeSku(input.sku)
        val nama = input.nama.trim()
        val hargaBeli = input.hargaBeli.trim().toLongOrNull()
        val hargaJual = input.hargaJual.trim().toLongOrNull()
        val qty = input.qty.trim().toIntOrNull()
        val itemQty = input.itemQty.trim().toIntOrNull()
        val supplierCode = input.supplierCode.trim()
        val jumlahBarangMasuk = if (input.addToPos) {
            input.jumlahBarangMasuk.trim().toIntOrNull()
        } else {
            0
        }

        if (sku.isEmpty()) errors[LabelField.SKU] = AppLanguage.text("SKU wajib diisi", "SKU is required")
        if (nama.isEmpty()) errors[LabelField.NAMA] = AppLanguage.text("Nama wajib diisi", "Name is required")
        if (hargaBeli == null || hargaBeli < 0) {
            errors[LabelField.HARGA_BELI] = AppLanguage.text("Harga beli harus berupa angka nol atau lebih", "Cost must be a number of zero or more")
        }
        if (hargaJual == null || hargaJual < 0) {
            errors[LabelField.HARGA_JUAL] = AppLanguage.text("Harga jual harus berupa angka nol atau lebih", "Selling price must be a number of zero or more")
        }
        if (qty == null || qty <= 0) {
            errors[LabelField.QTY] = AppLanguage.text("Jumlah label minimal 1", "Label count must be at least 1")
        }
        if (itemQty == null || itemQty <= 0) {
            errors[LabelField.ITEM_QTY] = AppLanguage.text("Kuantitas barang pada label minimal 1", "Item quantity on the label must be at least 1")
        }
        if (supplierCode.isEmpty()) {
            errors[LabelField.SUPPLIER_CODE] = AppLanguage.text("Kode supplier wajib diisi", "Supplier code is required")
        } else if (input.addToPos && (input.supplierId == null || input.supplierId <= 0)) {
            errors[LabelField.SUPPLIER_CODE] = AppLanguage.text("Pilih supplier yang valid dari Sistem", "Choose a valid supplier from the System")
        }
        if (input.addToPos && (jumlahBarangMasuk == null || jumlahBarangMasuk < 0)) {
            errors[LabelField.JUMLAH_BARANG_MASUK] =
                AppLanguage.text(
                    "Jumlah barang masuk untuk stok Sistem harus berupa bilangan bulat nol atau lebih",
                    "Incoming quantity for System stock must be a whole number of zero or more"
                )
        }
        if (!LabelDate.isValid(input.tanggalMasuk.trim())) {
            errors[LabelField.TANGGAL_MASUK] = AppLanguage.text("Tanggal masuk tidak valid", "Entry date is not valid")
        }

        val data = if (errors.isEmpty()) {
            LabelData(
                sku = sku,
                nama = nama,
                hargaBeli = hargaBeli!!,
                hargaJual = hargaJual!!,
                qty = qty!!,
                jumlahBarangMasuk = jumlahBarangMasuk!!,
                labelSize = input.labelSize,
                kodeHargaBeli = input.kodeHargaBeli.trim().ifEmpty { null },
                itemQty = itemQty!!,
                supplierCode = supplierCode,
                tanggalMasuk = input.tanggalMasuk.trim(),
                supplierId = input.supplierId
            )
        } else {
            null
        }
        return LabelValidationResult(data, errors)
    }
}
