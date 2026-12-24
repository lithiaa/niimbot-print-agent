package com.niimbot.printagent.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.Paint
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.niimbot.printagent.R
import com.niimbot.printagent.pos.IntegrationConfigStore
import com.niimbot.printagent.pos.PosApiClient
import com.niimbot.printagent.pos.PosApiResult
import com.niimbot.printagent.pos.PosPriceListItem
import com.niimbot.printagent.pos.PosPriceListRules
import com.niimbot.printagent.pos.PosPriceListSource
import dagger.hilt.android.AndroidEntryPoint
import java.text.NumberFormat
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Searchable supplier price lists (part number, name, price and change since the previous list). */
@AndroidEntryPoint
class PriceListFragment : Fragment() {
    @Inject lateinit var configStore: IntegrationConfigStore
    @Inject lateinit var posApiClient: PosApiClient

    private lateinit var searchInput: EditText
    private lateinit var sourceChips: ChipGroup
    private lateinit var recyclerView: RecyclerView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var progress: ProgressBar
    private lateinit var emptyView: TextView
    private lateinit var summaryView: TextView
    private lateinit var errorPanel: View
    private lateinit var errorView: TextView
    private lateinit var adapter: PriceListAdapter
    private lateinit var discountButton: MaterialButton
    private lateinit var costHintView: TextView

    private val numberFormat = NumberFormat.getIntegerInstance(Locale("id", "ID"))
    private var sources: List<PosPriceListSource> = emptyList()
    private var selectedSource: String? = null
    private var items: List<PosPriceListItem> = emptyList()
    private var total = 0
    private var nextPage = 1
    private var hasMore = false
    private var searchJob: Job? = null
    private var pageJob: Job? = null

    /** Price lists show suggested retail prices; this discount turns them into an estimated cost. */
    private var costDiscountPercent = PosPriceListRules.DEFAULT_COST_DISCOUNT_PERCENT

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_price_list, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        searchInput = view.findViewById(R.id.et_price_list_search)
        sourceChips = view.findViewById(R.id.chips_price_list_source)
        recyclerView = view.findViewById(R.id.rv_price_list)
        swipeRefresh = view.findViewById(R.id.swipe_price_list)
        progress = view.findViewById(R.id.progress_price_list)
        emptyView = view.findViewById(R.id.tv_price_list_empty)
        summaryView = view.findViewById(R.id.tv_price_list_summary)
        errorPanel = view.findViewById(R.id.panel_price_list_error)
        errorView = view.findViewById(R.id.tv_price_list_error)
        discountButton = view.findViewById(R.id.btn_price_list_discount)
        costHintView = view.findViewById(R.id.tv_price_list_cost_hint)
        selectedSource = savedInstanceState?.getString(STATE_SOURCE)
        costDiscountPercent = loadCostDiscount()

        adapter = PriceListAdapter(onClick = ::showDetail)
        adapter.costDiscountPercent = costDiscountPercent
        renderDiscount()
        discountButton.setOnClickListener { showDiscountDialog() }
        val layoutManager = LinearLayoutManager(requireContext())
        recyclerView.layoutManager = layoutManager
        recyclerView.adapter = adapter
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && layoutManager.findLastVisibleItemPosition() >= adapter.itemCount - LOAD_MORE_THRESHOLD) {
                    loadNextPage()
                }
            }
        })

        view.findViewById<View>(R.id.btn_price_list_back).setOnClickListener { parentFragmentManager.popBackStack() }
        val scanButton = view.findViewById<MaterialButton>(R.id.btn_price_list_scan)
        TooltipCompat.setTooltipText(scanButton, getString(R.string.price_list_scan))
        scanButton.setOnClickListener { scanPartNumber() }
        view.findViewById<View>(R.id.btn_retry_price_list).setOnClickListener { reload(showSpinner = true) }
        swipeRefresh.setColorSchemeResources(R.color.primary)
        swipeRefresh.setOnRefreshListener { reload(showSpinner = false) }
        searchInput.doAfterTextChanged { scheduleSearch() }
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                search(showSpinner = true)
                true
            } else {
                false
            }
        }

        reload(showSpinner = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_SOURCE, selectedSource)
    }

    /** Loads the list of sources (for the filter chips) and the first page of items. */
    private fun reload(showSpinner: Boolean) {
        val token = configStore.getAccessToken()
        if (token.isNullOrBlank()) {
            swipeRefresh.isRefreshing = false
            showError(getString(R.string.pos_login_required), canRetry = false)
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            when (val result = posApiClient.listPriceListSources(configStore.getBaseUrl(), token)) {
                is PosApiResult.Success -> {
                    sources = result.value
                    if (sources.none { it.code == selectedSource }) selectedSource = null
                    renderSourceChips()
                }
                PosApiResult.NotFound -> {
                    swipeRefresh.isRefreshing = false
                    showError(getString(R.string.price_list_not_supported), canRetry = true)
                    return@launch
                }
                PosApiResult.SessionExpired -> {
                    handleExpiredSession()
                    return@launch
                }
                // The chips are optional; the item search below still reports a real outage.
                is PosApiResult.Failure -> Unit
            }
            search(showSpinner)
        }
    }

    private fun renderSourceChips() {
        sourceChips.setOnCheckedStateChangeListener(null)
        sourceChips.removeAllViews()
        sourceChips.visibility = if (sources.size > 1) View.VISIBLE else View.GONE
        addSourceChip(null, getString(R.string.price_list_all_sources))
        // The brand is shorter than the list name; fall back to the name when two lists share a brand.
        val brands = sources.mapNotNull { it.brand?.takeIf(String::isNotBlank) }
        sources.forEach { source ->
            val brand = source.brand?.takeIf { it.isNotBlank() && brands.count { b -> b == it } == 1 }
            addSourceChip(
                source.code,
                getString(R.string.price_list_source_chip, brand ?: source.name, numberFormat.format(source.itemCount))
            )
        }
        sourceChips.setOnCheckedStateChangeListener { group, checkedIds ->
            val chip = checkedIds.firstOrNull()?.let { group.findViewById<Chip>(it) } ?: return@setOnCheckedStateChangeListener
            val code = chip.tag as? String
            if (code != selectedSource) {
                selectedSource = code
                search(showSpinner = true)
            }
        }
    }

    private fun addSourceChip(code: String?, label: String) {
        val chip = Chip(requireContext(), null, com.google.android.material.R.attr.chipStyle).apply {
            id = View.generateViewId()
            text = label
            tag = code
            isCheckable = true
            isCheckedIconVisible = false
            isChecked = code == selectedSource
            chipBackgroundColor = ContextCompat.getColorStateList(requireContext(), R.color.price_list_chip_background)
            setTextColor(ContextCompat.getColorStateList(requireContext(), R.color.price_list_chip_text))
            chipStrokeWidth = resources.displayMetrics.density
            chipStrokeColor = ColorStateList.valueOf(ContextCompat.getColor(requireContext(), R.color.list_border))
        }
        sourceChips.addView(chip)
    }

    private fun preferences() = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun loadCostDiscount(): Double {
        val prefs = preferences()
        if (!prefs.contains(KEY_COST_DISCOUNT)) return PosPriceListRules.DEFAULT_COST_DISCOUNT_PERCENT
        return PosPriceListRules.clampDiscount(prefs.getFloat(KEY_COST_DISCOUNT, 0f).toDouble())
    }

    private fun setCostDiscount(percent: Double) {
        costDiscountPercent = PosPriceListRules.clampDiscount(percent)
        preferences().edit().putFloat(KEY_COST_DISCOUNT, costDiscountPercent.toFloat()).apply()
        adapter.costDiscountPercent = costDiscountPercent
        renderDiscount()
    }

    private fun renderDiscount() {
        val label = PosPriceListRules.formatDiscount(costDiscountPercent)
        if (costDiscountPercent > 0) {
            discountButton.text = getString(R.string.price_list_discount_button, label)
            costHintView.text = getString(R.string.price_list_cost_hint)
        } else {
            discountButton.text = getString(R.string.price_list_discount_button_off)
            costHintView.text = getString(R.string.price_list_cost_hint_off)
        }
        discountButton.contentDescription = getString(R.string.price_list_discount_description, label)
        TooltipCompat.setTooltipText(discountButton, discountButton.contentDescription)
    }

    /** Lets the user type any discount or pick a common one; the value is remembered. */
    private fun showDiscountDialog() {
        val context = requireContext()
        val content = layoutInflater.inflate(R.layout.dialog_price_list_discount, null)
        val inputLayout = content.findViewById<TextInputLayout>(R.id.til_price_list_discount)
        val input = content.findViewById<EditText>(R.id.et_price_list_discount)
        val presets = content.findViewById<ChipGroup>(R.id.chips_price_list_discount)
        val example = content.findViewById<TextView>(R.id.tv_price_list_discount_example)

        fun typedDiscount(): Double? = PosPriceListRules.parseDiscount(input.text.toString())
            ?.takeIf { it in 0.0..PosPriceListRules.MAX_COST_DISCOUNT_PERCENT }
        fun setInput(percent: Double) {
            val text = PosPriceListRules.formatDiscount(percent).removeSuffix("%")
            input.setText(text)
            input.setSelection(text.length)
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.price_list_discount_title)
            .setView(content)
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.price_list_discount_hide) { _, _ -> setCostDiscount(0.0) }
            .setPositiveButton(R.string.price_list_discount_apply) { _, _ ->
                typedDiscount()?.let(::setCostDiscount)
            }
            .create()
        fun renderPreview() {
            val percent = typedDiscount()
            inputLayout.error = if (percent == null && input.text.isNotBlank()) {
                getString(R.string.price_list_discount_invalid)
            } else {
                null
            }
            example.text = getString(
                R.string.price_list_discount_example,
                PosPriceListRules.formatRupiah(EXAMPLE_PRICE),
                PosPriceListRules.formatRupiah(PosPriceListRules.estimatedCost(EXAMPLE_PRICE, percent ?: 0.0))
            )
            example.visibility = if (percent != null && percent > 0) View.VISIBLE else View.INVISIBLE
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.isEnabled = percent != null
            for (index in 0 until presets.childCount) {
                val chip = presets.getChildAt(index) as Chip
                chip.isChecked = percent != null && chip.tag == PosPriceListRules.clampDiscount(percent)
            }
        }

        PosPriceListRules.COST_DISCOUNT_PRESETS.forEach { preset ->
            presets.addView(Chip(context, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId()
                text = getString(R.string.price_list_discount_button, PosPriceListRules.formatDiscount(preset))
                tag = preset
                isCheckable = true
                isCheckedIconVisible = false
                chipBackgroundColor = ContextCompat.getColorStateList(context, R.color.price_list_chip_background)
                setTextColor(ContextCompat.getColorStateList(context, R.color.price_list_chip_text))
                chipStrokeWidth = resources.displayMetrics.density
                chipStrokeColor = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.list_border))
                setOnClickListener { setInput(preset) }
            })
        }
        setInput(if (costDiscountPercent > 0) costDiscountPercent else PosPriceListRules.DEFAULT_COST_DISCOUNT_PERCENT)
        input.doAfterTextChanged { renderPreview() }

        dialog.setOnShowListener { renderPreview() }
        input.setOnEditorActionListener { _, actionId, _ ->
            val percent = typedDiscount()
            if (actionId == EditorInfo.IME_ACTION_DONE && percent != null) {
                setCostDiscount(percent)
                dialog.dismiss()
                true
            } else {
                false
            }
        }
        renderPreview()
        dialog.showWithBoxedButtons()
    }

    private fun scheduleSearch() {
        searchJob?.cancel()
        searchJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            search(showSpinner = false)
        }
    }

    /** Starts a new search from page one with the current text and source. */
    private fun search(showSpinner: Boolean) {
        val token = configStore.getAccessToken()
        if (token.isNullOrBlank()) {
            showError(getString(R.string.pos_login_required), canRetry = false)
            return
        }
        searchJob?.cancel()
        pageJob?.cancel()
        val query = searchInput.text.toString()
        val source = selectedSource
        if (showSpinner && items.isEmpty()) progress.visibility = View.VISIBLE
        pageJob = viewLifecycleOwner.lifecycleScope.launch {
            val result = posApiClient.searchPriceList(configStore.getBaseUrl(), token, query, source, page = 1)
            progress.visibility = View.GONE
            swipeRefresh.isRefreshing = false
            when (result) {
                is PosApiResult.Success -> {
                    items = result.value.data
                    total = result.value.total
                    nextPage = 2
                    hasMore = PosPriceListRules.hasMore(total, items.size, result.value.data.size)
                    adapter.submitList(items) { recyclerView.scrollToPosition(0) }
                    renderState()
                }
                PosApiResult.NotFound -> showError(getString(R.string.price_list_not_supported), canRetry = true)
                PosApiResult.SessionExpired -> handleExpiredSession()
                is PosApiResult.Failure -> showError(result.message, canRetry = true)
            }
        }
    }

    private fun loadNextPage() {
        if (!hasMore || pageJob?.isActive == true) return
        val token = configStore.getAccessToken() ?: return
        val query = searchInput.text.toString()
        val source = selectedSource
        val page = nextPage
        pageJob = viewLifecycleOwner.lifecycleScope.launch {
            when (val result = posApiClient.searchPriceList(configStore.getBaseUrl(), token, query, source, page)) {
                is PosApiResult.Success -> {
                    val known = items.mapTo(HashSet()) { it.id }
                    items = items + result.value.data.filter { it.id !in known }
                    total = result.value.total
                    nextPage = page + 1
                    hasMore = PosPriceListRules.hasMore(total, items.size, result.value.data.size)
                    adapter.submitList(items)
                    renderState()
                }
                PosApiResult.SessionExpired -> handleExpiredSession()
                PosApiResult.NotFound -> hasMore = false
                is PosApiResult.Failure -> {
                    hasMore = false
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.price_list_load_more_failed, result.message),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun renderState() {
        errorPanel.visibility = View.GONE
        val query = PosPriceListRules.normalizeQuery(searchInput.text.toString())
        val filtered = query.isNotEmpty() || selectedSource != null
        summaryView.text = if (filtered) {
            getString(R.string.price_list_result_count, numberFormat.format(total))
        } else {
            getString(R.string.price_list_summary, numberFormat.format(total), sources.size)
        }
        emptyView.text = if (query.isEmpty()) {
            getString(R.string.price_list_empty)
        } else {
            getString(R.string.price_list_search_empty, query)
        }
        emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showError(message: String, canRetry: Boolean) {
        progress.visibility = View.GONE
        items = emptyList()
        adapter.submitList(emptyList())
        emptyView.visibility = View.GONE
        errorView.text = message
        errorPanel.findViewById<View>(R.id.btn_retry_price_list).visibility = if (canRetry) View.VISIBLE else View.GONE
        errorPanel.visibility = View.VISIBLE
        summaryView.text = getString(R.string.price_list_title)
    }

    private fun handleExpiredSession() {
        configStore.clearSession()
        swipeRefresh.isRefreshing = false
        showError(getString(R.string.pos_session_expired), canRetry = false)
    }

    private fun scanPartNumber() {
        GmsBarcodeScanning.getClient(requireContext())
            .startScan()
            .addOnSuccessListener { barcode ->
                val value = barcode.rawValue?.trim().orEmpty()
                if (value.isNotEmpty() && view != null) {
                    searchInput.setText(value)
                    searchInput.setSelection(value.length)
                    search(showSpinner = true)
                }
            }
    }

    private fun showDetail(item: PosPriceListItem) {
        val context = requireContext()
        val details = SpannableStringBuilder()
        fun line(label: String, value: String?) {
            if (value.isNullOrBlank()) return
            if (details.isNotEmpty()) details.append('\n')
            val start = details.length
            details.append(label).append(": ")
            details.setSpan(StyleSpan(android.graphics.Typeface.BOLD), start, details.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            details.append(value)
        }
        fun line(label: Int, value: String?) = line(getString(label), value)
        line(R.string.price_list_detail_name, item.partName)
        line(R.string.price_list_detail_model, item.model)
        line(R.string.price_list_detail_alt_part, item.altPartNo)
        line(
            R.string.price_list_detail_source,
            listOfNotNull(
                item.sourceName ?: sources.firstOrNull { it.code == item.sourceCode }?.name ?: item.sourceCode,
                PosPriceListRules.formatDate(item.effectiveDate)?.let { getString(R.string.price_list_effective, it) }
            ).joinToString(" · ")
        )
        line(R.string.price_list_detail_price, PosPriceListRules.formatRupiah(item.price))
        line(R.string.price_list_detail_previous, item.previousPrice?.let(PosPriceListRules::formatRupiah))
        line(R.string.price_list_detail_change, PosPriceListRules.changePercent(item)?.let(PosPriceListRules::formatChange))
        val product = item.barang
        line(
            R.string.price_list_detail_pos,
            if (product == null) {
                getString(R.string.price_list_detail_pos_none)
            } else {
                getString(
                    R.string.price_list_detail_pos_value,
                    product.nama,
                    product.stok,
                    product.hargaJual?.let(PosPriceListRules::formatRupiah) ?: "—"
                )
            }
        )

        if (costDiscountPercent > 0) {
            val cost = PosPriceListRules.estimatedCost(item.price, costDiscountPercent)
            line(
                getString(R.string.price_list_detail_cost, PosPriceListRules.formatDiscount(costDiscountPercent)),
                PosPriceListRules.formatRupiah(cost)
            )
            val sellingPrice = product?.hargaJual
            PosPriceListRules.marginPercent(cost, sellingPrice)?.let { margin ->
                line(
                    getString(R.string.price_list_detail_margin),
                    getString(
                        R.string.price_list_detail_margin_value,
                        PosPriceListRules.formatRupiah(sellingPrice!! - cost),
                        PosPriceListRules.formatChange(margin).removePrefix("+")
                    )
                )
            }
        }

        val builder = MaterialAlertDialogBuilder(context)
            .setTitle(item.partNo)
            .setMessage(details)
            .setNegativeButton(R.string.close, null)
            .setPositiveButton(R.string.price_list_copy_part) { _, _ -> copyPartNumber(item.partNo) }
        if (product != null) {
            builder.setNeutralButton(R.string.price_list_open_product) { _, _ -> openProduct(product.id) }
        }
        builder.showWithBoxedButtons()
    }

    private fun copyPartNumber(partNo: String) {
        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.price_list_title), partNo))
        Toast.makeText(requireContext(), getString(R.string.price_list_part_copied, partNo), Toast.LENGTH_SHORT).show()
    }

    private fun openProduct(productId: Long) {
        parentFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.fragment_container, ProductDetailFragment.newInstance(productId))
            .addToBackStack("price_list_product")
            .commit()
    }

    private companion object {
        const val STATE_SOURCE = "price_list_source"
        const val SEARCH_DEBOUNCE_MS = 350L
        const val LOAD_MORE_THRESHOLD = 6
        const val PREFS_NAME = "price_list_prefs"
        const val KEY_COST_DISCOUNT = "cost_discount_percent"
        const val EXAMPLE_PRICE = 1_000_000L
    }
}

private class PriceListAdapter(
    private val onClick: (PosPriceListItem) -> Unit
) : ListAdapter<PosPriceListItem, PriceListAdapter.ItemViewHolder>(DIFF_CALLBACK) {

    /** Discount used for the estimated cost under each price; 0 hides the cost. */
    var costDiscountPercent: Double = 0.0
        set(value) {
            if (field == value) return
            field = value
            notifyItemRangeChanged(0, itemCount)
        }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ItemViewHolder =
        ItemViewHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_price_list, parent, false))

    override fun onBindViewHolder(holder: ItemViewHolder, position: Int) = holder.bind(getItem(position))

    inner class ItemViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val partNo: TextView = view.findViewById(R.id.tv_price_list_part_no)
        private val price: TextView = view.findViewById(R.id.tv_price_list_price)
        private val cost: TextView = view.findViewById(R.id.tv_price_list_cost)
        private val name: TextView = view.findViewById(R.id.tv_price_list_name)
        private val source: TextView = view.findViewById(R.id.tv_price_list_source)
        private val model: TextView = view.findViewById(R.id.tv_price_list_model)
        private val previous: TextView = view.findViewById(R.id.tv_price_list_previous)
        private val change: TextView = view.findViewById(R.id.tv_price_list_change)
        private val inPos: TextView = view.findViewById(R.id.tv_price_list_in_pos)

        fun bind(item: PosPriceListItem) {
            val context = itemView.context
            partNo.text = item.partNo
            price.text = PosPriceListRules.formatRupiah(item.price)
            cost.visibility = if (costDiscountPercent > 0) View.VISIBLE else View.GONE
            if (costDiscountPercent > 0) {
                cost.text = context.getString(
                    R.string.price_list_cost_value,
                    PosPriceListRules.formatRupiah(PosPriceListRules.estimatedCost(item.price, costDiscountPercent))
                )
            }
            name.text = item.partName
            source.text = item.brand?.takeIf { it.isNotBlank() } ?: item.sourceName ?: item.sourceCode
            model.text = item.model.orEmpty()
            model.visibility = if (item.model.isNullOrBlank()) View.GONE else View.VISIBLE

            val percent = PosPriceListRules.changePercent(item)
            val trend = PosPriceListRules.trend(item)
            if (percent == null) {
                previous.visibility = View.GONE
                change.visibility = View.GONE
            } else {
                previous.visibility = if (trend == PosPriceListRules.Trend.SAME) View.GONE else View.VISIBLE
                previous.text = item.previousPrice?.let(PosPriceListRules::formatRupiah)
                previous.paintFlags = previous.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                change.visibility = View.VISIBLE
                change.text = PosPriceListRules.formatChange(percent)
                val color = when (trend) {
                    PosPriceListRules.Trend.UP -> R.color.error
                    PosPriceListRules.Trend.DOWN -> R.color.success
                    else -> R.color.text_muted
                }
                change.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, color))
            }

            val product = item.barang
            inPos.visibility = if (product == null) View.GONE else View.VISIBLE
            if (product != null) {
                inPos.text = context.getString(R.string.price_list_in_pos, product.stok)
                inPos.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.success))
            }
            itemView.setOnClickListener { onClick(item) }
        }
    }

    private companion object {
        val DIFF_CALLBACK = object : DiffUtil.ItemCallback<PosPriceListItem>() {
            override fun areItemsTheSame(oldItem: PosPriceListItem, newItem: PosPriceListItem) = oldItem.id == newItem.id
            override fun areContentsTheSame(oldItem: PosPriceListItem, newItem: PosPriceListItem) = oldItem == newItem
        }
    }
}
