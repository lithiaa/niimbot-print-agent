package com.niimbot.printagent.ui

import android.content.Context
import android.widget.ArrayAdapter
import android.widget.Filter
import com.niimbot.printagent.R
import com.niimbot.printagent.pos.PosProduct

/**
 * Dropdown adapter for product suggestions that the POS search already filtered.
 *
 * ArrayAdapter's own filter only keeps labels whose words start with the typed text, which hides
 * server matches in the middle of a SKU or name. This adapter always shows every product it was
 * given, and [completion] decides the text put into the field when one is picked.
 */
class ProductSuggestionAdapter(
    context: Context,
    val products: List<PosProduct>,
    label: (PosProduct) -> String,
    private val completion: (PosProduct) -> String
) : ArrayAdapter<String>(context, R.layout.item_label_dropdown, products.map(label)) {

    private val passThroughFilter = object : Filter() {
        override fun performFiltering(constraint: CharSequence?): FilterResults =
            FilterResults().apply {
                values = products
                count = products.size
            }

        override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
            if (products.isEmpty()) notifyDataSetInvalidated() else notifyDataSetChanged()
        }

        override fun convertResultToString(resultValue: Any?): CharSequence =
            (resultValue as? String)
                ?.let { selected -> products.getOrNull(labelsIndexOf(selected)) }
                ?.let(completion)
                ?: resultValue?.toString().orEmpty()
    }

    private fun labelsIndexOf(label: String): Int =
        (0 until count).firstOrNull { getItem(it) == label } ?: -1

    override fun getFilter(): Filter = passThroughFilter
}
