package com.niimbot.printagent.pos

import java.text.NumberFormat
import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One supplier price list loaded into the POS, such as "MMKSI Price List Mei 2026". */
@Serializable
data class PosPriceListSource(
    val id: Long? = null,
    val code: String,
    val name: String,
    val brand: String? = null,
    @SerialName("effective_date") val effectiveDate: String? = null,
    @SerialName("item_count") val itemCount: Int = 0,
    @SerialName("imported_at") val importedAt: String? = null
)

/** The POS product whose SKU equals the price list part number. */
@Serializable
data class PosPriceListLinkedProduct(
    val id: Long,
    val sku: String,
    val nama: String,
    val stok: Int = 0,
    @SerialName("harga_jual") val hargaJual: Long? = null
)

@Serializable
data class PosPriceListItem(
    val id: Long,
    @SerialName("source_code") val sourceCode: String,
    @SerialName("source_name") val sourceName: String? = null,
    val brand: String? = null,
    @SerialName("part_no") val partNo: String,
    @SerialName("part_name") val partName: String,
    val model: String? = null,
    @SerialName("alt_part_no") val altPartNo: String? = null,
    val price: Long,
    @SerialName("previous_price") val previousPrice: Long? = null,
    @SerialName("effective_date") val effectiveDate: String? = null,
    val barang: PosPriceListLinkedProduct? = null
)

@Serializable
data class PosPriceListPage(
    val data: List<PosPriceListItem>,
    val total: Int,
    val page: Int,
    val limit: Int
)

object PosPriceListRules {
    const val PAGE_SIZE = 30

    enum class Trend { UP, DOWN, SAME, UNKNOWN }

    private val indonesian = Locale("id", "ID")
    private val months = listOf(
        "Januari", "Februari", "Maret", "April", "Mei", "Juni",
        "Juli", "Agustus", "September", "Oktober", "November", "Desember"
    )

    /** Spaces are collapsed so "ME 515796" and "ME515796" search the same way on the server. */
    fun normalizeQuery(raw: String): String = raw.trim().replace(Regex("\\s+"), " ")

    fun changePercent(item: PosPriceListItem): Double? {
        val previous = item.previousPrice?.takeIf { it > 0 } ?: return null
        return (item.price - previous) * 100.0 / previous
    }

    fun trend(item: PosPriceListItem): Trend {
        val previous = item.previousPrice?.takeIf { it > 0 } ?: return Trend.UNKNOWN
        return when {
            item.price > previous -> Trend.UP
            item.price < previous -> Trend.DOWN
            else -> Trend.SAME
        }
    }

    /** "+5,1%", "-2,0%" or "0%". */
    fun formatChange(percent: Double): String =
        if (kotlin.math.abs(percent) < 0.05) "0%" else String.format(indonesian, "%+.1f%%", percent)

    fun formatRupiah(amount: Long): String = "Rp ${NumberFormat.getNumberInstance(indonesian).format(amount)}"

    /** "2026-05-01" becomes "1 Mei 2026"; anything else is shown as it is. */
    fun formatDate(isoDate: String?): String? {
        val value = isoDate?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val match = Regex("^(\\d{4})-(\\d{2})-(\\d{2})").find(value) ?: return value
        val (year, month, day) = match.destructured
        val monthName = months.getOrNull(month.toInt() - 1) ?: return value
        return "${day.toInt()} $monthName $year"
    }

    fun hasMore(total: Int, loaded: Int, lastPageSize: Int): Boolean = lastPageSize > 0 && loaded < total

    /** Price lists show the suggested retail price; the dealer discount gives the purchase cost. */
    const val DEFAULT_COST_DISCOUNT_PERCENT = 19.0
    const val MAX_COST_DISCOUNT_PERCENT = 90.0
    val COST_DISCOUNT_PRESETS = listOf(10.0, 15.0, 19.0, 20.0, 25.0, 30.0)

    /** Keeps the discount between 0 and 90 percent, rounded to one decimal; invalid input falls back to 0. */
    fun clampDiscount(percent: Double?): Double {
        val value = percent?.takeIf { it.isFinite() } ?: return 0.0
        return (Math.round(value.coerceIn(0.0, MAX_COST_DISCOUNT_PERCENT) * 10) / 10.0)
    }

    /** Parses "19", "19,5" or "19.5"; returns null when the text is not a number. */
    fun parseDiscount(text: String): Double? =
        text.trim().removeSuffix("%").trim().replace(',', '.').takeIf { it.isNotEmpty() }?.toDoubleOrNull()

    /** Estimated cost: the price minus [discountPercent], rounded to whole rupiah. */
    fun estimatedCost(price: Long, discountPercent: Double): Long =
        Math.round(price * (100.0 - clampDiscount(discountPercent)) / 100.0)

    /** "19%" or "19,5%". */
    fun formatDiscount(percent: Double): String {
        val value = clampDiscount(percent)
        return if (value % 1.0 == 0.0) "${value.toLong()}%" else String.format(indonesian, "%.1f%%", value)
    }

    /** Margin of selling at [sellingPrice] when the item costs [cost]; null without a selling price. */
    fun marginPercent(cost: Long, sellingPrice: Long?): Double? {
        val selling = sellingPrice?.takeIf { it > 0 } ?: return null
        return (selling - cost) * 100.0 / selling
    }
}
