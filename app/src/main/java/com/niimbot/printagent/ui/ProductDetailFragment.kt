package com.niimbot.printagent.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.TooltipCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import com.niimbot.printagent.R
import com.niimbot.printagent.label.LabelDate
import com.niimbot.printagent.pos.IntegrationConfigStore
import com.niimbot.printagent.pos.PosApiClient
import com.niimbot.printagent.pos.PosApiResult
import com.niimbot.printagent.pos.PosProduct
import com.niimbot.printagent.pos.PosProductPhoto
import com.niimbot.printagent.pos.PosStockHistoryEntry
import com.niimbot.printagent.pos.PosSupplier
import dagger.hilt.android.AndroidEntryPoint
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class ProductDetailFragment : Fragment() {
    @Inject lateinit var configStore: IntegrationConfigStore
    @Inject lateinit var posApiClient: PosApiClient

    private lateinit var progress: ProgressBar
    private lateinit var content: View
    private lateinit var error: TextView
    private lateinit var title: TextView
    private lateinit var sku: TextView
    private lateinit var stock: TextView
    private lateinit var status: TextView
    private lateinit var brand: TextView
    private lateinit var supplierList: LinearLayout
    private lateinit var supplierEmpty: TextView
    private lateinit var addSupplierButton: View
    private lateinit var priceHistoryButton: View
    private lateinit var prices: TextView
    private lateinit var costVisibilityButton: MaterialButton
    private lateinit var minimumStock: TextView
    private lateinit var unit: TextView
    private lateinit var description: TextView
    private lateinit var createdAt: TextView
    private lateinit var updatedAt: TextView
    private lateinit var editButton: View
    private lateinit var printButton: View
    private lateinit var addStockButton: View
    private lateinit var subtractStockButton: View
    private lateinit var deleteButton: View
    private lateinit var photoList: RecyclerView
    private lateinit var photoEmpty: View
    private lateinit var photoCount: TextView
    private lateinit var photoAdapter: ProductDetailPhotoAdapter
    private lateinit var videoSection: View
    private lateinit var videoCount: TextView
    private lateinit var videoAdapter: ProductVideoAdapter

    private val productId: Long by lazy { requireArguments().getLong(ARG_PRODUCT_ID) }
    private var product: PosProduct? = null
    private var isCostVisible = false
    /** All suppliers of the store, loaded on demand for "Tambah supplier" and the stock-in dialog. */
    private var storeSuppliers: List<PosSupplier>? = null
    private val currency = NumberFormat.getNumberInstance(Locale("id", "ID"))

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_product_detail, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bindViews(view)
        parentFragmentManager.setFragmentResultListener(
            ProductEditFragment.RESULT_KEY,
            viewLifecycleOwner
        ) { _, _ -> loadProduct() }
        parentFragmentManager.setFragmentResultListener(
            ProductPhotoFullscreenDialogFragment.PHOTOS_CHANGED_RESULT_KEY,
            viewLifecycleOwner
        ) { _, _ -> refreshProductQuietly() }
        view.findViewById<View>(R.id.btn_product_detail_back).setOnClickListener {
            parentFragmentManager.popBackStack()
        }
        editButton.setOnClickListener { openEditPage() }
        printButton.setOnClickListener { product?.let(::openLabel) }
        addStockButton.setOnClickListener { product?.let(::showAddStockDialog) }
        subtractStockButton.setOnClickListener { product?.let(::showSubtractStockDialog) }
        deleteButton.setOnClickListener { product?.let(::showDeleteDialog) }
        addSupplierButton.setOnClickListener { product?.let(::showAddSupplierDialog) }
        priceHistoryButton.setOnClickListener { showPriceHistory(null) }
        costVisibilityButton.setOnClickListener {
            product?.let { item ->
                isCostVisible = !isCostVisible
                renderPrices(item)
                renderSuppliers(item)
            }
        }
        loadProduct()
    }

    override fun onPause() {
        if (isCostVisible) {
            isCostVisible = false
            product?.let {
                renderPrices(it)
                renderSuppliers(it)
            }
        }
        super.onPause()
    }

    private fun bindViews(view: View) {
        progress = view.findViewById(R.id.progress_product_detail)
        content = view.findViewById(R.id.product_detail_content)
        error = view.findViewById(R.id.tv_product_detail_error)
        title = view.findViewById(R.id.tv_product_detail_name)
        sku = view.findViewById(R.id.tv_product_detail_sku)
        stock = view.findViewById(R.id.tv_product_detail_stock)
        status = view.findViewById(R.id.tv_product_detail_status)
        brand = view.findViewById(R.id.tv_product_detail_brand)
        supplierList = view.findViewById(R.id.layout_product_detail_suppliers)
        supplierEmpty = view.findViewById(R.id.tv_product_detail_supplier_empty)
        addSupplierButton = view.findViewById(R.id.btn_product_detail_add_supplier)
        priceHistoryButton = view.findViewById(R.id.btn_product_detail_price_history)
        prices = view.findViewById(R.id.tv_product_detail_prices)
        costVisibilityButton = view.findViewById(R.id.btn_product_detail_toggle_cost)
        minimumStock = view.findViewById(R.id.tv_product_detail_min_stock)
        unit = view.findViewById(R.id.tv_product_detail_unit)
        description = view.findViewById(R.id.tv_product_detail_description)
        createdAt = view.findViewById(R.id.tv_product_detail_created)
        updatedAt = view.findViewById(R.id.tv_product_detail_updated)
        editButton = view.findViewById(R.id.btn_product_detail_edit)
        printButton = view.findViewById(R.id.btn_product_detail_print)
        addStockButton = view.findViewById(R.id.btn_product_detail_add_stock)
        subtractStockButton = view.findViewById(R.id.btn_product_detail_subtract_stock)
        deleteButton = view.findViewById(R.id.btn_product_detail_delete)
        TooltipCompat.setTooltipText(editButton, getString(R.string.product_edit))
        TooltipCompat.setTooltipText(printButton, getString(R.string.product_print_label))
        TooltipCompat.setTooltipText(addStockButton, getString(R.string.product_add_stock))
        TooltipCompat.setTooltipText(subtractStockButton, getString(R.string.product_subtract_stock))
        TooltipCompat.setTooltipText(deleteButton, getString(R.string.product_delete))
        photoList = view.findViewById(R.id.rv_product_detail_photos)
        photoEmpty = view.findViewById(R.id.product_detail_photo_empty)
        photoCount = view.findViewById(R.id.tv_product_detail_photo_count)
        photoList.layoutManager = LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false)
        val appContext = requireContext().applicationContext
        photoAdapter = ProductDetailPhotoAdapter(
            scope = viewLifecycleOwner.lifecycleScope,
            loadPhoto = { photoUrl ->
                ProductPhotoCache.loadFromPos(
                    appContext,
                    posApiClient,
                    configStore.getBaseUrl(),
                    photoUrl,
                    PRODUCT_DETAIL_PHOTO_SIZE_PX
                )
            },
            onPhotoClick = ::openPhotoFullscreen
        )
        photoList.adapter = photoAdapter

        videoSection = view.findViewById(R.id.product_detail_video_section)
        videoCount = view.findViewById(R.id.tv_product_detail_video_count)
        val videoList = view.findViewById<RecyclerView>(R.id.rv_product_detail_videos)
        videoList.layoutManager = LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false)
        videoAdapter = ProductVideoAdapter(
            scope = viewLifecycleOwner.lifecycleScope,
            loadThumbnail = { thumbnailUrl ->
                ProductPhotoCache.loadFromPos(
                    appContext,
                    posApiClient,
                    configStore.getBaseUrl(),
                    thumbnailUrl,
                    PRODUCT_DETAIL_PHOTO_SIZE_PX
                )
            },
            onPlay = ::playVideo
        )
        videoList.adapter = videoAdapter
    }

    private fun loadProduct() {
        val accessToken = configStore.getAccessToken()
        if (accessToken.isNullOrBlank()) {
            showError(getString(R.string.pos_login_required))
            return
        }
        progress.visibility = View.VISIBLE
        content.visibility = View.GONE
        error.visibility = View.GONE
        isCostVisible = false
        viewLifecycleOwner.lifecycleScope.launch {
            when (val result = posApiClient.getProductById(configStore.getBaseUrl(), accessToken, productId)) {
                is PosApiResult.Success -> {
                    product = result.value
                    render(result.value)
                    progress.visibility = View.GONE
                    content.visibility = View.VISIBLE
                }
                PosApiResult.NotFound -> showError(getString(R.string.product_not_found))
                PosApiResult.SessionExpired -> expireSession()
                is PosApiResult.Failure -> showError(result.message)
            }
        }
    }

    private fun render(item: PosProduct) {
        renderProductPhotos(item)
        renderProductVideos(item)
        title.text = item.nama
        sku.text = getString(R.string.product_sku_value, item.sku)
        stock.text = getString(R.string.product_stock_value, item.stok, item.satuan)
        status.text = when (item.stokStatus?.trim()?.lowercase()) {
            null, "" -> getString(R.string.product_status_unknown)
            "aman" -> getString(R.string.stock_status_safe)
            "menipis" -> getString(R.string.stock_status_low)
            "habis" -> getString(R.string.stock_status_out)
            else -> item.stokStatus.replaceFirstChar { it.titlecase(Locale("id", "ID")) }
        }
        brand.text = item.merek.orDash()
        renderSuppliers(item)
        renderPrices(item)
        minimumStock.text = item.stokMinimum.toString()
        unit.text = item.satuan
        description.text = item.deskripsi.orDash()
        createdAt.text = formatTimestamp(item.createdAt)
        updatedAt.text = formatTimestamp(item.updatedAt)
    }

    private fun renderPrices(item: PosProduct) {
        prices.text = if (isCostVisible) {
            getString(
                R.string.product_detail_price_value,
                currency.format(item.hargaBeli),
                currency.format(item.hargaJual),
                item.hargaBeliKode.orDash()
            )
        } else {
            getString(
                R.string.product_detail_price_masked,
                currency.format(item.hargaJual)
            )
        }
        val description = getString(
            if (isCostVisible) R.string.product_cost_hide else R.string.product_cost_show
        )
        costVisibilityButton.contentDescription = description
        costVisibilityButton.setIconResource(
            if (isCostVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility
        )
        TooltipCompat.setTooltipText(costVisibilityButton, description)
    }

    /**
     * One row per supplier with its last purchase price. That price is a cost, so it follows the
     * same eye toggle as "Modal" and stays masked until the user reveals it.
     */
    private fun renderSuppliers(item: PosProduct) {
        supplierList.removeAllViews()
        val suppliers = item.displaySuppliers
        supplierEmpty.visibility = if (suppliers.isEmpty()) View.VISIBLE else View.GONE
        suppliers.forEach { supplierItem ->
            val row = layoutInflater.inflate(R.layout.item_product_supplier, supplierList, false)
            val label = supplierLabel(supplierItem)
            row.findViewById<TextView>(R.id.tv_product_supplier_name).text = label
            row.findViewById<View>(R.id.tv_product_supplier_primary).visibility =
                if (supplierItem.isPrimary) View.VISIBLE else View.GONE
            row.findViewById<TextView>(R.id.tv_product_supplier_last_price).text =
                supplierMeta(supplierItem, item.satuan)
            row.contentDescription = getString(R.string.product_supplier_open_history, label)
            row.setOnClickListener { showPriceHistory(supplierItem) }
            row.findViewById<MaterialButton>(R.id.btn_product_supplier_remove).apply {
                val removeDescription = getString(R.string.product_supplier_remove_description, label)
                contentDescription = removeDescription
                TooltipCompat.setTooltipText(this, removeDescription)
                setOnClickListener { confirmRemoveSupplier(item, supplierItem) }
            }
            supplierList.addView(row)
        }
    }

    private fun supplierMeta(supplierItem: PosSupplier, unit: String): String {
        val lastPrice = supplierItem.hargaTerakhir
        val pricePart = when {
            lastPrice == null -> getString(R.string.product_supplier_no_price)
            isCostVisible -> getString(R.string.product_supplier_last_price, currency.format(lastPrice))
            else -> getString(R.string.product_supplier_last_price_masked)
        }
        val datePart = lastPrice?.let { LabelDate.display(LabelDate.fromTimestamp(supplierItem.tanggalMasukTerakhir)) }
        val totalPart = supplierItem.jumlahMasukKumulatif.takeIf { it > 0 }
            ?.let { getString(R.string.product_supplier_total_in, it, unit) }
        return listOfNotNull(pricePart, datePart, totalPart).joinToString(" · ")
    }

    private fun supplierLabel(supplierItem: PosSupplier): String =
        if (supplierItem.codeForLabel == supplierItem.displayName) {
            supplierItem.displayName
        } else {
            "${supplierItem.codeForLabel} · ${supplierItem.displayName}"
        }

    /** Loads every supplier of the store once; later calls reuse the cached list. */
    private suspend fun loadStoreSuppliers(accessToken: String): PosApiResult<List<PosSupplier>> {
        storeSuppliers?.let { return PosApiResult.Success(it) }
        val result = posApiClient.listSuppliers(configStore.getBaseUrl(), accessToken)
        if (result is PosApiResult.Success) {
            storeSuppliers = result.value.sortedBy { it.displayName.lowercase(Locale("id", "ID")) }
            return PosApiResult.Success(storeSuppliers.orEmpty())
        }
        return result
    }

    private fun showAddSupplierDialog(item: PosProduct) {
        val accessToken = configStore.getAccessToken()
        val itemId = item.id
        if (accessToken.isNullOrBlank() || itemId == null) {
            Toast.makeText(requireContext(), R.string.pos_login_required, Toast.LENGTH_LONG).show()
            return
        }
        addSupplierButton.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            val result = loadStoreSuppliers(accessToken)
            addSupplierButton.isEnabled = true
            when (result) {
                is PosApiResult.Success -> {
                    val linkedIds = item.displaySuppliers.map { it.id }.toSet()
                    val candidates = result.value.filter { it.id !in linkedIds }
                    if (candidates.isEmpty()) {
                        Toast.makeText(requireContext(), R.string.product_supplier_add_none, Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.product_supplier_add_title)
                        .setItems(candidates.map(::supplierLabel).toTypedArray()) { _, which ->
                            mutateSuppliers(R.string.product_supplier_added) {
                                posApiClient.linkProductSupplier(
                                    configStore.getBaseUrl(), accessToken, itemId, candidates[which].id
                                )
                            }
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                }
                PosApiResult.SessionExpired -> expireSession()
                PosApiResult.NotFound -> Unit
                is PosApiResult.Failure ->
                    Toast.makeText(requireContext(), result.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmRemoveSupplier(item: PosProduct, supplierItem: PosSupplier) {
        val accessToken = configStore.getAccessToken()
        val itemId = item.id
        if (accessToken.isNullOrBlank() || itemId == null) {
            Toast.makeText(requireContext(), R.string.pos_login_required, Toast.LENGTH_LONG).show()
            return
        }
        val message = buildString {
            append(getString(R.string.product_supplier_remove_message, supplierLabel(supplierItem)))
            if (supplierItem.isPrimary) {
                append("\n\n")
                append(getString(R.string.product_supplier_remove_primary_note))
            }
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.product_supplier_remove_title)
            .setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.product_supplier_remove_confirm) { _, _ ->
                mutateSuppliers(R.string.product_supplier_removed) {
                    posApiClient.unlinkProductSupplier(
                        configStore.getBaseUrl(), accessToken, itemId, supplierItem.id
                    )
                }
            }
            .showWithBoxedButtons(destructive = true)
    }

    /** Runs a supplier link change; the API reloads the product so the list shows the new primary. */
    private fun mutateSuppliers(successMessage: Int, request: suspend () -> PosApiResult<PosProduct>) {
        addSupplierButton.isEnabled = false
        supplierList.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            val result = request()
            addSupplierButton.isEnabled = true
            supplierList.isEnabled = true
            when (result) {
                is PosApiResult.Success -> {
                    product = result.value
                    render(result.value)
                    Toast.makeText(requireContext(), successMessage, Toast.LENGTH_SHORT).show()
                }
                PosApiResult.SessionExpired -> expireSession()
                PosApiResult.NotFound -> {
                    Toast.makeText(requireContext(), R.string.product_supplier_not_linked, Toast.LENGTH_LONG).show()
                    refreshProductQuietly()
                }
                is PosApiResult.Failure ->
                    Toast.makeText(requireContext(), result.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Re-reads the product without hiding the page, e.g. to pick up new last prices after stock-in. */
    private fun refreshProductQuietly() {
        val accessToken = configStore.getAccessToken() ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val result = posApiClient.getProductById(configStore.getBaseUrl(), accessToken, productId)
            if (result is PosApiResult.Success) {
                product = result.value
                render(result.value)
            }
        }
    }

    /** Stock-in purchase prices of this product, for one supplier or (when null) all of them. */
    private fun showPriceHistory(supplierItem: PosSupplier?) {
        val accessToken = configStore.getAccessToken()
        if (accessToken.isNullOrBlank()) {
            Toast.makeText(requireContext(), R.string.pos_login_required, Toast.LENGTH_LONG).show()
            return
        }
        val unit = product?.satuan.orEmpty()
        val dialogView = layoutInflater.inflate(R.layout.dialog_product_price_history, null)
        val loading = dialogView.findViewById<ProgressBar>(R.id.progress_price_history)
        val message = dialogView.findViewById<TextView>(R.id.tv_price_history_message)
        val content = dialogView.findViewById<View>(R.id.layout_price_history_content)
        val list = dialogView.findViewById<RecyclerView>(R.id.rv_price_history)
        val footer = dialogView.findViewById<TextView>(R.id.tv_price_history_footer)
        list.layoutManager = LinearLayoutManager(requireContext())
        val title = supplierItem?.let {
            getString(R.string.product_price_history_title_supplier, supplierLabel(it))
        } ?: getString(R.string.product_price_history_title)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setView(dialogView)
            .setPositiveButton(R.string.close, null)
            .show()

        viewLifecycleOwner.lifecycleScope.launch {
            val result = posApiClient.listProductStockInHistory(
                configStore.getBaseUrl(), accessToken, productId, supplierItem?.id
            )
            if (!dialog.isShowing) return@launch
            loading.visibility = View.GONE
            when (result) {
                is PosApiResult.Success -> {
                    val rows = result.value.data
                    if (rows.isEmpty()) {
                        message.text = getString(R.string.product_price_history_empty)
                        message.visibility = View.VISIBLE
                    } else {
                        list.adapter = PriceHistoryAdapter(rows, unit)
                        content.visibility = View.VISIBLE
                        if (result.value.total > rows.size) {
                            footer.text = getString(
                                R.string.product_price_history_footer, rows.size, result.value.total
                            )
                            footer.visibility = View.VISIBLE
                        }
                    }
                }
                PosApiResult.SessionExpired -> {
                    dialog.dismiss()
                    expireSession()
                }
                PosApiResult.NotFound -> {
                    message.text = getString(R.string.product_price_history_empty)
                    message.visibility = View.VISIBLE
                }
                is PosApiResult.Failure -> {
                    message.text = result.message
                    message.visibility = View.VISIBLE
                }
            }
        }
    }

    private inner class PriceHistoryAdapter(
        private val rows: List<PosStockHistoryEntry>,
        private val unit: String
    ) : RecyclerView.Adapter<PriceHistoryAdapter.Holder>() {
        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val supplierName: TextView = view.findViewById(R.id.tv_price_history_supplier)
            val meta: TextView = view.findViewById(R.id.tv_price_history_meta)
            val price: TextView = view.findViewById(R.id.tv_price_history_price)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
            LayoutInflater.from(parent.context).inflate(R.layout.item_product_price_history, parent, false)
        )

        override fun getItemCount() = rows.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val entry = rows[position]
            holder.supplierName.text = entry.recordedSupplierName
                ?: getString(R.string.product_price_history_no_supplier)
            holder.meta.text = getString(
                R.string.product_price_history_row_meta,
                formatTimestamp(entry.tanggal ?: entry.createdAt),
                entry.jumlah,
                unit
            )
            holder.price.text = entry.hargaSatuan?.let { "Rp ${currency.format(it)}" } ?: "—"
        }
    }

    private fun openEditPage() {
        parentFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, ProductEditFragment.newInstance(productId))
            .addToBackStack("product_edit_$productId")
            .commit()
    }

    private fun openLabel(item: PosProduct) {
        parentFragmentManager.setFragmentResult(
            LabelPrefillContract.REQUEST_KEY,
            LabelPrefillContract.toBundle(item)
        )
        (activity as? MainActivity)?.selectLabelTab()
    }

    private fun openPhotoFullscreen(photo: PosProductPhoto) {
        val reference = photo.downloadReference ?: return
        val position = product?.displayPhotos?.indexOf(photo)?.takeIf { it >= 0 } ?: 0
        ProductPhotoFullscreenDialogFragment.newInstance(
            reference = reference,
            position = position + 1,
            productId = productId,
            photoId = photo.id,
            isPrimary = photo.isPrimary
        ).show(parentFragmentManager, ProductPhotoFullscreenDialogFragment.TAG)
    }

    private fun renderProductPhotos(item: PosProduct) {
        val photos = item.displayPhotos
        photoAdapter.submitList(photos)
        photoList.visibility = if (photos.isEmpty()) View.GONE else View.VISIBLE
        photoEmpty.visibility = if (photos.isEmpty()) View.VISIBLE else View.GONE
        photoCount.text = resources.getQuantityString(R.plurals.product_photo_count, photos.size, photos.size)
        photoCount.visibility = if (photos.isEmpty()) View.GONE else View.VISIBLE
    }

    /** The video block stays hidden for products without videos so the page is unchanged for them. */
    private fun renderProductVideos(item: PosProduct) {
        val videos = item.videos.filter { it.playReference != null }.map { ProductVideoItem.Existing(it) }
        videoAdapter.submitList(videos)
        videoSection.visibility = if (videos.isEmpty()) View.GONE else View.VISIBLE
        videoCount.text = resources.getQuantityString(R.plurals.product_video_count, videos.size, videos.size)
    }

    private fun playVideo(selected: ProductVideoItem) {
        val reference = (selected as? ProductVideoItem.Existing)?.video?.playReference ?: return
        ProductVideoPlayerDialogFragment.forPosVideo(reference)
            .show(parentFragmentManager, ProductVideoPlayerDialogFragment.TAG)
    }

    private fun showAddStockDialog(item: PosProduct) = showStockDialog(item, adding = true)

    private fun showSubtractStockDialog(item: PosProduct) = showStockDialog(item, adding = false)

    private fun showDeleteDialog(item: PosProduct) {
        val accessToken = configStore.getAccessToken()
        if (accessToken.isNullOrBlank()) {
            Toast.makeText(requireContext(), R.string.pos_login_required, Toast.LENGTH_LONG).show()
            return
        }
        val itemId = item.id
        if (itemId == null) {
            Toast.makeText(requireContext(), R.string.product_not_found, Toast.LENGTH_LONG).show()
            return
        }

        val dialogView = layoutInflater.inflate(R.layout.dialog_confirm_product_delete, null)
        val message = dialogView.findViewById<TextView>(R.id.tv_product_delete_message)
        val skuInput = dialogView.findViewById<EditText>(R.id.et_product_delete_sku)
        val skuLayout = dialogView.findViewById<TextInputLayout>(R.id.til_product_delete_sku)
        message.text = getString(R.string.product_delete_message, item.sku, item.nama)

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.product_delete_title)
            .setView(dialogView)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.product_delete, null)
            .create()
        dialog.setOnShowListener {
            val confirmButton = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
            confirmButton.setOnClickListener {
                skuLayout.error = null
                val confirmationSku = skuInput.text?.toString()?.trim().orEmpty()
                if (confirmationSku.isBlank()) {
                    skuLayout.error = getString(R.string.product_delete_sku_required)
                    skuInput.requestFocus()
                    return@setOnClickListener
                }
                if (confirmationSku != item.sku) {
                    skuLayout.error = getString(R.string.product_delete_sku_incorrect)
                    skuInput.requestFocus()
                    return@setOnClickListener
                }
                setDeleteDialogBusy(dialog, skuLayout, busy = true)
                deleteProduct(
                    itemId = itemId,
                    accessToken = accessToken,
                    skuInput = skuInput,
                    skuLayout = skuLayout,
                    dialog = dialog
                )
            }
            skuInput.requestFocus()
        }
        dialog.setOnDismissListener { skuInput.text?.clear() }
        dialog.showWithBoxedButtons(destructive = true)
    }

    private fun deleteProduct(
        itemId: Long,
        accessToken: String,
        skuInput: EditText,
        skuLayout: TextInputLayout,
        dialog: androidx.appcompat.app.AlertDialog
    ) {
        val baseUrl = configStore.getBaseUrl()
        viewLifecycleOwner.lifecycleScope.launch {
            skuInput.text?.clear()
            when (val deletion = posApiClient.deleteProductById(baseUrl, accessToken, itemId)) {
                is PosApiResult.Success -> finishProductDeletion(dialog, R.string.product_delete_success)
                PosApiResult.NotFound -> finishProductDeletion(dialog, R.string.product_not_found)
                PosApiResult.SessionExpired -> {
                    dialog.dismiss()
                    expireSession()
                }
                is PosApiResult.Failure -> {
                    setDeleteDialogBusy(dialog, skuLayout, busy = false)
                    Toast.makeText(requireContext(), deletion.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun setDeleteDialogBusy(
        dialog: androidx.appcompat.app.AlertDialog,
        skuLayout: TextInputLayout,
        busy: Boolean
    ) {
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).isEnabled = !busy
        dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).isEnabled = !busy
        skuLayout.isEnabled = !busy
        dialog.setCancelable(!busy)
        dialog.setCanceledOnTouchOutside(!busy)
    }

    private fun finishProductDeletion(
        dialog: androidx.appcompat.app.AlertDialog,
        messageRes: Int
    ) {
        dialog.dismiss()
        parentFragmentManager.setFragmentResult(DELETE_RESULT_KEY, Bundle())
        Toast.makeText(requireContext(), messageRes, Toast.LENGTH_SHORT).show()
        parentFragmentManager.popBackStack()
    }

    private fun showStockDialog(item: PosProduct, adding: Boolean) {
        val view = layoutInflater.inflate(R.layout.dialog_adjust_stock, null)
        val quantityInput = view.findViewById<EditText>(R.id.et_adjust_stock_quantity)
        val priceInput = view.findViewById<EditText>(R.id.et_adjust_stock_price)
        val quantityLayout = view.findViewById<TextInputLayout>(R.id.til_adjust_stock_quantity)
        val priceLayout = view.findViewById<TextInputLayout>(R.id.til_adjust_stock_price)
        quantityLayout.hint = getString(
            if (adding) R.string.product_stock_quantity else R.string.product_stock_out_quantity
        )
        val supplierPicker = if (adding) {
            StockSupplierPicker(view, item, priceInput)
        } else {
            priceInput.setText(item.hargaJual.toString())
            null
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (adding) R.string.product_add_stock else R.string.product_subtract_stock)
            .setView(view)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.product_stock_apply, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                quantityLayout.error = null
                priceLayout.error = null
                val quantity = quantityInput.text.toString().toIntOrNull()
                val price = priceInput.text.toString().toLongOrNull()
                if (quantity == null || quantity <= 0) {
                    quantityLayout.error = getString(R.string.product_stock_quantity_invalid)
                }
                if (price == null || price < 0) {
                    priceLayout.error = getString(R.string.product_price_invalid)
                }
                val supplierValid = supplierPicker?.validate() ?: true
                if (quantity == null || quantity <= 0 || price == null || price < 0 || !supplierValid) {
                    return@setOnClickListener
                }
                adjustStock(item, quantity, price, adding, supplierPicker?.selectedSupplierId, dialog)
            }
        }
        dialog.showWithBoxedButtons()
    }

    /**
     * Supplier dropdown of the stock-in dialog. Defaults to the product's primary supplier and
     * offers the product's suppliers first, then the rest of the store, then "Tanpa supplier".
     * Picking a supplier fills the unit price with that supplier's last price, unless the user
     * already typed a price.
     */
    private inner class StockSupplierPicker(
        dialogView: View,
        private val item: PosProduct,
        private val priceInput: EditText
    ) {
        private val layout = dialogView.findViewById<TextInputLayout>(R.id.til_adjust_stock_supplier)
        private val dropdown = dialogView.findViewById<AutoCompleteTextView>(R.id.dropdown_adjust_stock_supplier)
        private var options: List<Pair<String, PosSupplier?>> = emptyList()
        private var selected: Pair<String, PosSupplier?>? = null
        private var priceEditedByUser = false
        private var settingPrice = false

        val selectedSupplierId: Long? get() = selected?.second?.id

        init {
            layout.visibility = View.VISIBLE
            val primary = item.displaySuppliers.firstOrNull { it.isPrimary } ?: item.displaySuppliers.firstOrNull()
            setPrice(primary?.hargaTerakhir ?: item.hargaBeli)
            priceInput.doAfterTextChanged { if (!settingPrice) priceEditedByUser = true }
            dropdown.setOnItemClickListener { parent, _, position, _ ->
                val label = parent.getItemAtPosition(position) as String
                select(options.firstOrNull { it.first == label } ?: return@setOnItemClickListener)
                layout.error = null
            }
            setOptions(storeSuppliers.orEmpty())
            primary?.let { supplier -> options.firstOrNull { it.second?.id == supplier.id }?.let(::select) }
            if (storeSuppliers == null) loadRemainingSuppliers()
        }

        fun validate(): Boolean {
            if (selected != null) return true
            layout.error = getString(R.string.product_stock_supplier_required)
            return false
        }

        private fun loadRemainingSuppliers() {
            val accessToken = configStore.getAccessToken() ?: return
            viewLifecycleOwner.lifecycleScope.launch {
                val result = loadStoreSuppliers(accessToken)
                if (result is PosApiResult.Success) setOptions(result.value)
            }
        }

        private fun setOptions(store: List<PosSupplier>) {
            val linked = item.displaySuppliers
            val linkedIds = linked.map { it.id }.toSet()
            options = (linked + store.filter { it.id !in linkedIds }).map { supplierLabel(it) to it } +
                (getString(R.string.product_price_history_no_supplier) to null)
            dropdown.setAdapter(
                ArrayAdapter(requireContext(), R.layout.item_label_dropdown, options.map { it.first })
            )
            // Keep the current choice after the adapter changes.
            selected?.let { current -> dropdown.setText(current.first, false) }
        }

        private fun select(option: Pair<String, PosSupplier?>) {
            selected = option
            dropdown.setText(option.first, false)
            if (!priceEditedByUser) setPrice(option.second?.hargaTerakhir ?: item.hargaBeli)
        }

        private fun setPrice(value: Long) {
            settingPrice = true
            priceInput.setText(value.toString())
            settingPrice = false
        }
    }

    private fun adjustStock(
        item: PosProduct,
        quantity: Int,
        price: Long,
        adding: Boolean,
        supplierId: Long?,
        dialog: androidx.appcompat.app.AlertDialog
    ) {
        val accessToken = configStore.getAccessToken() ?: return
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            val operationId = UUID.randomUUID().toString()
            val result = if (adding) {
                posApiClient.addStock(
                    configStore.getBaseUrl(), accessToken, item, quantity, price, supplierId, operationId
                )
            } else {
                posApiClient.subtractStock(
                    configStore.getBaseUrl(), accessToken, item, quantity, price, operationId
                )
            }
            when (result) {
                is PosApiResult.Success -> {
                    product = result.value
                    render(result.value)
                    dialog.dismiss()
                    Toast.makeText(
                        requireContext(),
                        if (adding) R.string.product_stock_updated else R.string.product_stock_out_updated,
                        Toast.LENGTH_SHORT
                    ).show()
                    // The stock call only returns the new count; reload for supplier links and last prices.
                    if (adding) refreshProductQuietly()
                }
                PosApiResult.NotFound -> showToast(getString(R.string.product_not_found), dialog)
                PosApiResult.SessionExpired -> {
                    dialog.dismiss()
                    expireSession()
                }
                is PosApiResult.Failure -> showToast(result.message, dialog)
            }
        }
    }

    private fun expireSession() {
        configStore.clearSession()
        showError(getString(R.string.pos_session_expired))
    }

    private fun showToast(message: String, dialog: androidx.appcompat.app.AlertDialog) {
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).isEnabled = true
        Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
    }

    private fun showError(message: String) {
        progress.visibility = View.GONE
        content.visibility = View.GONE
        error.text = message
        error.visibility = View.VISIBLE
    }

    private fun formatTimestamp(value: String?): String {
        val date = LabelDate.fromTimestamp(value)?.let(LabelDate::display)
        // Accepts both ISO "2026-11-18T10:00:00" and backend "2026-11-18 10:00:00".
        val time = value?.trim()?.getOrNull(10)?.takeIf { it == 'T' || it == ' ' }
            ?.let { value.trim().substring(11).take(5) }?.takeIf { it.length == 5 && it[2] == ':' }
        return listOfNotNull(date, time).joinToString(" ").ifEmpty { "—" }
    }

    private fun String?.orDash(): String = this?.trim()?.takeIf { it.isNotEmpty() } ?: "—"

    companion object {
        private const val ARG_PRODUCT_ID = "product_id"
        private const val PRODUCT_DETAIL_PHOTO_SIZE_PX = 420
        const val DELETE_RESULT_KEY = "product_deleted"

        fun newInstance(productId: Long) = ProductDetailFragment().apply {
            arguments = Bundle().apply { putLong(ARG_PRODUCT_ID, productId) }
        }
    }
}
