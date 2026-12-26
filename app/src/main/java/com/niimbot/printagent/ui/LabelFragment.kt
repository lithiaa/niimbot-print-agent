package com.niimbot.printagent.ui

import android.content.Intent
import android.app.DatePickerDialog
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.core.widget.NestedScrollView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.card.MaterialCardView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputLayout
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.niimbot.printagent.R
import com.niimbot.printagent.data.AppDatabase
import com.niimbot.printagent.data.LogAction
import com.niimbot.printagent.data.PrintJob
import com.niimbot.printagent.data.PrintLog
import com.niimbot.printagent.label.LabelData
import com.niimbot.printagent.label.LabelBarcodeRules
import com.niimbot.printagent.label.LabelDate
import com.niimbot.printagent.label.LabelDesign
import com.niimbot.printagent.label.LabelField
import com.niimbot.printagent.label.LabelFormInput
import com.niimbot.printagent.label.LabelFormRules
import com.niimbot.printagent.label.LabelGenerator
import com.niimbot.printagent.label.LabelSkuGenerator
import com.niimbot.printagent.label.LabelSize
import com.niimbot.printagent.pos.IntegrationConfigStore
import com.niimbot.printagent.pos.PosApiClient
import com.niimbot.printagent.pos.PosApiResult
import com.niimbot.printagent.pos.PosConflictChoice
import com.niimbot.printagent.pos.PosSubmissionOutcome
import com.niimbot.printagent.pos.PosSubmissionWorkflow
import com.niimbot.printagent.pos.PosProductRules
import com.niimbot.printagent.pos.PosProduct
import com.niimbot.printagent.pos.PosProductPhoto
import com.niimbot.printagent.pos.PosSupplier
import com.niimbot.printagent.service.PrintForegroundService
import dagger.hilt.android.AndroidEntryPoint
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

@AndroidEntryPoint
class LabelFragment : Fragment() {
    @Inject lateinit var database: AppDatabase
    @Inject lateinit var configStore: IntegrationConfigStore
    @Inject lateinit var posApiClient: PosApiClient

    private lateinit var tilSku: TextInputLayout
    private lateinit var tilNama: TextInputLayout
    private lateinit var tilHargaBeli: TextInputLayout
    private lateinit var tilHargaJual: TextInputLayout
    private lateinit var tilQty: TextInputLayout
    private lateinit var tilItemQty: TextInputLayout
    private lateinit var tilSupplier: TextInputLayout
    private lateinit var tilTanggalMasuk: TextInputLayout
    private lateinit var tilJumlahBarangMasuk: TextInputLayout
    private lateinit var etSku: AutoCompleteTextView
    private lateinit var etNama: AutoCompleteTextView
    private lateinit var etKodeHargaBeli: EditText
    private lateinit var etHargaBeli: EditText
    private lateinit var etHargaJual: EditText
    private lateinit var etQty: EditText
    private lateinit var etItemQty: EditText
    private lateinit var etTanggalMasuk: EditText
    private lateinit var dropdownSupplier: AutoCompleteTextView
    private lateinit var etJumlahBarangMasuk: EditText
    private lateinit var ivPreview: ImageView
    private lateinit var previewContainer: FrameLayout
    private lateinit var labelScrollView: NestedScrollView
    private lateinit var switchPos: SwitchMaterial
    private lateinit var dropdownLabelSize: AutoCompleteTextView
    private lateinit var dropdownLabelDesign: AutoCompleteTextView
    private lateinit var btnPrint: View
    private lateinit var btnScanSku: View
    private lateinit var btnResetForm: View
    private lateinit var contentContainer: LinearLayout
    private lateinit var formCard: MaterialCardView
    private lateinit var previewCard: MaterialCardView
    private lateinit var labelOptionsRow: LinearLayout
    private lateinit var qtySupplierRow: LinearLayout
    private lateinit var productPhotoCard: MaterialCardView
    private lateinit var productPhotoList: RecyclerView
    private lateinit var productPhotoEmpty: View
    private lateinit var productPhotoStatus: android.widget.TextView
    private lateinit var photoCameraButton: View
    private lateinit var photoGalleryButton: View
    private lateinit var productPhotoAdapter: EditableProductPhotoAdapter
    private var skuSearchJob: Job? = null
    private lateinit var existingProductCard: View
    private lateinit var existingProductName: android.widget.TextView
    private lateinit var existingProductPhotoList: RecyclerView
    private lateinit var existingProductPhotoHint: android.widget.TextView
    private lateinit var existingProductPhotoAdapter: ProductDetailPhotoAdapter
    private var existingProductJob: Job? = null
    private var existingProduct: PosProduct? = null
    private var productSearchJob: Job? = null
    private var supplierSuggestions: List<PosSupplier> = emptyList()
    private var selectedSupplierCode: String? = null
    private var selectedSupplierId: Long? = null
    private var applyingProductSuggestion = false
    private val availableLabelSizes = LabelSize.entries.toMutableList()
    private var isTabletLayout = false
    private var entryDatePicker: DatePickerDialog? = null
    private var brandLogo: Bitmap? = null
    private val selectedProductPhotos = mutableListOf<EditableProductPhoto.Pending>()
    private var nextLocalPhotoId = 0L
    private var pendingCameraUri: Uri? = null

    private val productPhotoPicker = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) loadSelectedProductPhotos(uris)
    }

    private val productPhotoCamera = registerForActivityResult(ProductPhotoCamera.Capture()) { captured ->
        val uri = pendingCameraUri
        if (captured && uri != null) {
            loadSelectedProductPhotos(listOf(uri), cameraUri = uri)
        } else {
            ProductPhotoCamera.deleteOutput(requireContext(), uri)
            pendingCameraUri = null
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_label, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        pendingCameraUri = savedInstanceState?.getString(STATE_CAMERA_URI)?.let(Uri::parse)
        bindViews(view)
        moveLabelOptionsToPreview()
        configureResponsiveLayout()
        setupLabelOptions()
        setupSupplierDropdown()
        restoreDraft()
        setupProductAutocomplete()
        observeProductPrefill()
        updateIncomingStockState()

        listOf(etSku, etNama, etKodeHargaBeli, etHargaBeli, etHargaJual, etQty, etItemQty, etTanggalMasuk).forEach { editText ->
            editText.doAfterTextChanged {
                saveDraft()
                updatePreview(showErrors = false)
            }
        }
        etNama.doAfterTextChanged { text ->
            if (!applyingProductSuggestion) scheduleProductSearch(text?.toString().orEmpty())
        }
        etSku.doAfterTextChanged { text ->
            if (!applyingProductSuggestion) scheduleSkuSearch(text?.toString().orEmpty())
            scheduleExistingProductPreview()
        }
        etJumlahBarangMasuk.doAfterTextChanged {
            tilJumlahBarangMasuk.error = null
            saveDraft()
        }
        dropdownLabelSize.setOnItemClickListener { _, _, _, _ ->
            saveDraft()
            updatePreview(showErrors = false)
        }
        dropdownLabelDesign.setOnItemClickListener { _, _, _, _ ->
            saveDraft()
            updatePreview(showErrors = false)
        }
        dropdownSupplier.setOnItemClickListener { parent, _, position, _ ->
            val selectedLabel = parent.getItemAtPosition(position)?.toString()
            val selectedSupplier = supplierSuggestions
                .firstOrNull { supplierSuggestionLabel(it) == selectedLabel }
            selectedSupplierCode = selectedSupplier?.codeForLabel
            selectedSupplierId = selectedSupplier?.id
            tilSupplier.error = null
            saveDraft()
            updatePreview(showErrors = false)
        }
        switchPos.setOnCheckedChangeListener { _, isChecked ->
            updateIncomingStockState(syncFromLabelQty = isChecked)
            saveDraft()
        }
        btnScanSku.setOnClickListener { scanSku() }
        etTanggalMasuk.setOnClickListener { showEntryDatePicker() }
        tilTanggalMasuk.setEndIconOnClickListener { showEntryDatePicker() }
        btnResetForm.setOnClickListener { confirmResetForm() }
        btnPrint.setOnClickListener { confirmPrint() }
        photoCameraButton.setOnClickListener { launchProductCamera() }
        photoGalleryButton.setOnClickListener { productPhotoPicker.launch("image/*") }
        renderSelectedProductPhotos()
        updatePreview(showErrors = false)
        scheduleExistingProductPreview()
    }

    private fun bindViews(view: View) {
        tilSku = view.findViewById(R.id.til_label_sku)
        tilNama = view.findViewById(R.id.til_label_nama)
        tilHargaBeli = view.findViewById(R.id.til_label_harga_beli)
        tilHargaJual = view.findViewById(R.id.til_label_harga_jual)
        tilQty = view.findViewById(R.id.til_label_qty)
        tilItemQty = view.findViewById(R.id.til_label_item_qty)
        tilSupplier = view.findViewById(R.id.til_label_supplier)
        tilTanggalMasuk = view.findViewById(R.id.til_label_tanggal_masuk)
        tilJumlahBarangMasuk = view.findViewById(R.id.til_jumlah_barang_masuk)
        etSku = view.findViewById(R.id.et_label_sku)
        etNama = view.findViewById(R.id.et_label_nama)
        etKodeHargaBeli = view.findViewById(R.id.et_label_kode_harga_beli)
        etHargaBeli = view.findViewById(R.id.et_label_harga_beli)
        etHargaJual = view.findViewById(R.id.et_label_harga_jual)
        etQty = view.findViewById(R.id.et_label_qty)
        etItemQty = view.findViewById(R.id.et_label_item_qty)
        etTanggalMasuk = view.findViewById(R.id.et_label_tanggal_masuk)
        dropdownSupplier = view.findViewById(R.id.dropdown_label_supplier)
        etJumlahBarangMasuk = view.findViewById(R.id.et_jumlah_barang_masuk)
        ivPreview = view.findViewById(R.id.iv_create_label_preview)
        previewContainer = view.findViewById(R.id.preview_label_container)
        labelScrollView = view.findViewById(R.id.label_scroll_view)
        switchPos = view.findViewById(R.id.switch_add_to_pos)
        dropdownLabelSize = view.findViewById(R.id.dropdown_label_size)
        dropdownLabelDesign = view.findViewById(R.id.dropdown_label_design)
        btnPrint = view.findViewById(R.id.btn_create_and_print)
        btnScanSku = view.findViewById(R.id.btn_scan_label_sku)
        btnResetForm = view.findViewById(R.id.btn_reset_label_form)
        contentContainer = view.findViewById(R.id.label_content_container)
        formCard = view.findViewById(R.id.card_label_form)
        previewCard = view.findViewById(R.id.card_label_preview)
        labelOptionsRow = view.findViewById(R.id.row_label_options)
        qtySupplierRow = view.findViewById(R.id.row_label_qty_supplier)
        productPhotoCard = view.findViewById(R.id.card_label_product_photo)
        productPhotoList = view.findViewById(R.id.rv_label_product_photos)
        productPhotoEmpty = view.findViewById(R.id.label_product_photo_empty)
        productPhotoStatus = view.findViewById(R.id.tv_label_product_photo_status)
        photoCameraButton = view.findViewById(R.id.btn_label_photo_camera)
        photoGalleryButton = view.findViewById(R.id.btn_label_photo_gallery)
        productPhotoList.layoutManager = LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false)
        productPhotoAdapter = EditableProductPhotoAdapter(
            scope = viewLifecycleOwner.lifecycleScope,
            loadPhoto = { null },
            onRemove = { selected ->
                if (selected is EditableProductPhoto.Pending) {
                    selectedProductPhotos.removeAll { it.localId == selected.localId }
                    renderSelectedProductPhotos()
                }
            }
        )
        productPhotoList.adapter = productPhotoAdapter

        existingProduct = null
        existingProductCard = view.findViewById(R.id.card_label_existing_product)
        existingProductName = view.findViewById(R.id.tv_label_existing_product_name)
        existingProductPhotoList = view.findViewById(R.id.rv_label_existing_product_photos)
        existingProductPhotoHint = view.findViewById(R.id.tv_label_existing_product_photo_hint)
        existingProductPhotoList.layoutManager =
            LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false)
        val appContext = requireContext().applicationContext
        existingProductPhotoAdapter = ProductDetailPhotoAdapter(
            scope = viewLifecycleOwner.lifecycleScope,
            loadPhoto = { reference ->
                ProductPhotoCache.loadFromPos(
                    appContext,
                    posApiClient,
                    configStore.getBaseUrl(),
                    reference,
                    EXISTING_PRODUCT_PHOTO_SIZE_PX
                )
            },
            onPhotoClick = ::openExistingProductPhoto
        )
        existingProductPhotoList.adapter = existingProductPhotoAdapter
        brandLogo = BitmapFactory.decodeResource(resources, R.drawable.lithia_project_logo)
    }

    private fun moveLabelOptionsToPreview() {
        if (resources.configuration.smallestScreenWidthDp < 600) return
        val currentParent = labelOptionsRow.parent as? ViewGroup ?: return
        val previewContent = previewCard.getChildAt(0) as? LinearLayout ?: return
        currentParent.removeView(labelOptionsRow)
        previewContent.addView(labelOptionsRow, 1)
        labelOptionsRow.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }
    }

    /**
     * The size/design dropdowns sit side by side in the preview column only when each one keeps
     * enough width for "50 × 30 mm" at the user's font scale; otherwise they stack.
     */
    private fun labelOptionsFitSideBySide(): Boolean {
        val config = resources.configuration
        val density = resources.displayMetrics.density
        val contentDp = minOf(
            config.screenWidthDp.toFloat(),
            resources.getDimension(R.dimen.content_max_width) / density
        )
        // Screen padding (2 × 16), gap between columns (16), preview share 36 %, card padding (2 × 16).
        val previewInnerDp = (contentDp - 48f) * 0.36f - 32f
        return (previewInnerDp - 16f) / 2f >= LABEL_OPTION_MIN_WIDTH_DP * config.fontScale
    }

    private fun confirmResetForm() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.reset_label_form_title)
            .setMessage(R.string.reset_label_form_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.reset_label_form) { _, _ -> resetForm() }
            .showWithBoxedButtons(destructive = true)
    }

    private fun resetForm() {
        val selectedSize = selectedLabelSize()
        val selectedDesign = selectedLabelDesign()
        requireContext().getSharedPreferences(DRAFT_PREFERENCES, 0).edit()
            .clear()
            .putString(DRAFT_LABEL_SIZE, selectedSize.name)
            .putString(DRAFT_LABEL_DESIGN, selectedDesign.name)
            .apply()
        etSku.text?.clear()
        etNama.setText("", false)
        etKodeHargaBeli.text?.clear()
        etHargaBeli.text?.clear()
        etHargaJual.text?.clear()
        etQty.setText("1")
        etItemQty.setText("1")
        etTanggalMasuk.setText(LabelDate.todayIso())
        dropdownSupplier.setText("", false)
        selectedSupplierCode = null
        selectedSupplierId = null
        clearSelectedProductPhotos()
        etJumlahBarangMasuk.setText("0")
        switchPos.isChecked = false
        dropdownLabelSize.setText(selectedSize.displayName, false)
        dropdownLabelDesign.setText(selectedDesign.displayName, false)
        showValidationErrors(emptyMap())
        saveDraft()
        updatePreview(showErrors = false)
        Toast.makeText(requireContext(), R.string.reset_label_form_done, Toast.LENGTH_SHORT).show()
    }

    private fun configureResponsiveLayout() {
        val isTablet = resources.configuration.smallestScreenWidthDp >= 600
        isTabletLayout = isTablet
        val gap = (16 * resources.displayMetrics.density).toInt()
        configureFormRow(labelOptionsRow, isTablet && labelOptionsFitSideBySide(), gap)
        configureFormRow(qtySupplierRow, isTablet, gap)
        contentContainer.orientation = if (isTablet) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL

        if (isTablet) {
            if (contentContainer.indexOfChild(formCard) > contentContainer.indexOfChild(previewCard)) {
                contentContainer.removeView(formCard)
                contentContainer.addView(formCard, 0)
            }
            formCard.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.64f).apply {
                marginEnd = gap / 2
            }
            previewCard.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.36f).apply {
                marginStart = gap / 2
            }
        } else {
            if (contentContainer.indexOfChild(previewCard) > contentContainer.indexOfChild(formCard)) {
                contentContainer.removeView(previewCard)
                contentContainer.addView(previewCard, 0)
            }
            previewCard.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            formCard.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            previewContainer.layoutParams = previewContainer.layoutParams.apply {
                height = dp(112)
            }
            previewCard.elevation = 0f
            labelScrollView.setOnScrollChangeListener(
                NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, _ ->
                    val stickyStart = contentContainer.top + previewCard.top
                    previewCard.translationY = (scrollY - stickyStart).coerceAtLeast(0).toFloat()
                }
            )
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (view == null) return
        // Phone or tablet does not change with rotation; only the room for the two dropdowns does.
        val gap = (16 * resources.displayMetrics.density).toInt()
        configureFormRow(labelOptionsRow, isTabletLayout && labelOptionsFitSideBySide(), gap)
        // The system date picker has its own landscape layout, so reopen it on the same date.
        entryDatePicker?.takeIf { it.isShowing }?.let { open ->
            val picker = open.datePicker
            val (year, month, day) = Triple(picker.year, picker.month, picker.dayOfMonth)
            open.dismiss()
            openEntryDatePicker(year, month, day)
        }
    }

    private fun configureFormRow(row: LinearLayout, horizontal: Boolean, gap: Int) {
        row.orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        for (index in 0 until row.childCount) {
            val child = row.getChildAt(index)
            child.layoutParams = LinearLayout.LayoutParams(
                if (horizontal) 0 else ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                if (horizontal) 1f else 0f
            ).apply {
                if (horizontal) {
                    marginStart = if (index == 0) 0 else gap / 2
                    marginEnd = if (index == row.childCount - 1) 0 else gap / 2
                } else if (index > 0) {
                    topMargin = gap / 2
                }
            }
        }
    }

    private fun showEntryDatePicker() {
        val calendar = Calendar.getInstance()
        val current = etTanggalMasuk.text.toString().trim()
        runCatching {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(current)
        }.getOrNull()?.let(calendar::setTime)
        openEntryDatePicker(
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        )
    }

    private fun openEntryDatePicker(year: Int, month: Int, day: Int) {
        entryDatePicker = DatePickerDialog(
            requireContext(),
            { _, pickedYear, pickedMonth, pickedDay ->
                etTanggalMasuk.setText(
                    String.format(Locale.US, "%04d-%02d-%02d", pickedYear, pickedMonth + 1, pickedDay)
                )
                tilTanggalMasuk.error = null
            },
            year,
            month,
            day
        ).also { it.show() }
    }

    private fun setupProductAutocomplete() {
        etNama.threshold = PRODUCT_SEARCH_MIN_CHARS
        etSku.threshold = PRODUCT_SEARCH_MIN_CHARS
        updateProductSearchHelper()
        listOf(etNama, etSku).forEach { field ->
            field.setOnItemClickListener { _, _, position, _ ->
                (field.adapter as? ProductSuggestionAdapter)?.products?.getOrNull(position)
                    ?.let(::applyProductSuggestion)
            }
        }
    }

    private fun setupSupplierDropdown() {
        dropdownSupplier.setAdapter(
            ArrayAdapter(requireContext(), R.layout.item_label_dropdown, emptyList<String>())
        )
        loadSuppliers()
    }

    private fun loadSuppliers() {
        val accessToken = configStore.getAccessToken()
        if (accessToken.isNullOrBlank()) {
            tilSupplier.helperText = null
            return
        }
        tilSupplier.helperText = null
        viewLifecycleOwner.lifecycleScope.launch {
            when (val result = posApiClient.listSuppliers(configStore.getBaseUrl(), accessToken)) {
                is PosApiResult.Success -> {
                    supplierSuggestions = result.value.sortedBy { it.displayName.lowercase(Locale("id", "ID")) }
                    dropdownSupplier.setAdapter(
                        ArrayAdapter(
                            requireContext(),
                            R.layout.item_label_dropdown,
                            supplierSuggestions.map(::supplierSuggestionLabel)
                        )
                    )
                    val selectedText = dropdownSupplier.text.toString()
                    supplierSuggestions.firstOrNull { supplierSuggestionLabel(it) == selectedText }
                        ?.let {
                            selectedSupplierCode = it.codeForLabel
                            selectedSupplierId = it.id
                        }
                }
                PosApiResult.NotFound -> {
                    supplierSuggestions = emptyList()
                }
                PosApiResult.SessionExpired -> {
                    configStore.clearSession()
                    supplierSuggestions = emptyList()
                    tilSupplier.helperText = getString(R.string.pos_session_expired)
                }
                is PosApiResult.Failure -> {
                    supplierSuggestions = emptyList()
                }
            }
        }
    }

    private fun supplierSuggestionLabel(supplier: PosSupplier): String =
        if (supplier.codeForLabel == supplier.displayName) {
            supplier.displayName
        } else {
            "${supplier.displayName} - ${supplier.codeForLabel}"
        }

    private fun scheduleProductSearch(query: String) {
        productSearchJob?.cancel()
        productSearchJob = searchProductSuggestions(query, etNama, tilNama) { product ->
            "${product.nama} - ${product.sku}"
        }
    }

    /** Typing in the SKU field lists matching products, like the product name field does. */
    private fun scheduleSkuSearch(rawSku: String) {
        skuSearchJob?.cancel()
        skuSearchJob = searchProductSuggestions(rawSku, etSku, tilSku) { product ->
            "${product.sku} - ${product.nama}"
        }
    }

    /**
     * Searches POS products for [query] after a short pause and lists them under [field].
     * Returns the search job, or null when the query is too short or there is no POS session.
     */
    private fun searchProductSuggestions(
        query: String,
        field: AutoCompleteTextView,
        layout: TextInputLayout,
        label: (PosProduct) -> String
    ): Job? {
        if (query.trim().length < PRODUCT_SEARCH_MIN_CHARS) {
            showProductSuggestions(field, emptyList(), label)
            return null
        }
        val key = configStore.getAccessToken()
        if (key.isNullOrBlank()) {
            Log.w(TAG, "Product search skipped: POS session is not available")
            updateProductSearchHelper()
            showProductSuggestions(field, emptyList(), label)
            return null
        }
        return viewLifecycleOwner.lifecycleScope.launch {
            delay(PRODUCT_SEARCH_DEBOUNCE_MS)
            when (val result = posApiClient.searchProducts(configStore.getBaseUrl(), key, query)) {
                is PosApiResult.Success -> {
                    Log.d(TAG, "Product search returned ${result.value.size} result(s)")
                    if (layout === tilNama) tilNama.helperText = getString(R.string.label_product_search_hint)
                    showProductSuggestions(field, result.value, label)
                }
                PosApiResult.NotFound -> showProductSuggestions(field, emptyList(), label)
                PosApiResult.SessionExpired -> {
                    configStore.clearSession()
                    layout.helperText = getString(R.string.pos_session_expired)
                    showProductSuggestions(field, emptyList(), label)
                }
                is PosApiResult.Failure -> {
                    Log.w(TAG, "Product search failed: ${result.message}")
                    layout.helperText = getString(R.string.label_product_search_failed)
                    showProductSuggestions(field, emptyList(), label)
                }
            }
        }
    }

    private fun showProductSuggestions(
        field: AutoCompleteTextView,
        products: List<PosProduct>,
        label: (PosProduct) -> String
    ) {
        val completion: (PosProduct) -> String =
            if (field === etSku) { product -> product.sku } else { product -> product.nama }
        field.setAdapter(ProductSuggestionAdapter(requireContext(), products, label, completion))
        if (products.isEmpty()) {
            field.dismissDropDown()
        } else if (field.hasFocus()) {
            field.showDropDown()
        }
    }

    private fun updateProductSearchHelper() {
        tilNama.helperText = getString(
            if (configStore.getAccessToken().isNullOrBlank()) {
                R.string.label_product_search_key_required
            } else {
                R.string.label_product_search_hint
            }
        )
    }

    private fun applyProductSuggestion(product: PosProduct) {
        // Showing the product first lets the SKU change below reuse it instead of looking it up again.
        showExistingProduct(product)
        applyProductPrefill(LabelPrefillContract.fromProduct(product), resetPrintOptions = false)
    }

    /**
     * When the SKU field holds the SKU of a product already in the POS, shows that product's name
     * and photos so the user can check it is the right item before printing.
     */
    private fun scheduleExistingProductPreview() {
        val sku = PosProductRules.normalizeSku(etSku.text.toString())
        val shown = existingProduct
        if (shown != null && PosProductRules.normalizeSku(shown.sku) == sku) return
        existingProductJob?.cancel()
        showExistingProduct(null)
        if (sku.length < PRODUCT_SEARCH_MIN_CHARS) return
        val accessToken = configStore.getAccessToken()
        if (accessToken.isNullOrBlank()) return
        existingProductJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(EXISTING_PRODUCT_LOOKUP_DEBOUNCE_MS)
            val result = posApiClient.lookup(configStore.getBaseUrl(), accessToken, sku)
            if (PosProductRules.normalizeSku(etSku.text.toString()) != sku) return@launch
            when (result) {
                is PosApiResult.Success -> showExistingProduct(result.value)
                is PosApiResult.Failure -> Log.w(TAG, "Existing product preview failed: ${result.message}")
                PosApiResult.NotFound, PosApiResult.SessionExpired -> Unit
            }
        }
    }

    private fun showExistingProduct(product: PosProduct?) {
        existingProduct = product
        if (product == null) {
            existingProductCard.visibility = View.GONE
            existingProductPhotoAdapter.submitList(emptyList())
            return
        }
        val photos = product.displayPhotos
        existingProductName.text = product.nama
        existingProductPhotoAdapter.submitList(photos)
        existingProductPhotoList.visibility = if (photos.isEmpty()) View.GONE else View.VISIBLE
        existingProductPhotoHint.setText(
            if (photos.isEmpty()) R.string.label_existing_product_no_photo
            else R.string.label_existing_product_photo_hint
        )
        existingProductCard.visibility = View.VISIBLE
    }

    private fun openExistingProductPhoto(photo: PosProductPhoto) {
        val reference = photo.downloadReference ?: return
        val position = existingProduct?.displayPhotos?.indexOf(photo)?.takeIf { it >= 0 } ?: 0
        // No product or photo id: the label page only previews photos, it never changes them.
        ProductPhotoFullscreenDialogFragment.newInstance(reference = reference, position = position + 1)
            .show(parentFragmentManager, ProductPhotoFullscreenDialogFragment.TAG)
    }

    private fun observeProductPrefill() {
        parentFragmentManager.setFragmentResultListener(
            LabelPrefillContract.REQUEST_KEY,
            viewLifecycleOwner
        ) { _, bundle ->
            applyProductPrefill(LabelPrefillContract.fromBundle(bundle), resetPrintOptions = true)
            parentFragmentManager.clearFragmentResult(LabelPrefillContract.REQUEST_KEY)
        }
    }

    private fun applyProductPrefill(prefill: LabelPrefill, resetPrintOptions: Boolean) {
        // Picking a suggestion first writes its text into the field, which schedules a new search.
        skuSearchJob?.cancel()
        productSearchJob?.cancel()
        etSku.dismissDropDown()
        etNama.dismissDropDown()
        applyingProductSuggestion = true
        etSku.setText(prefill.sku, false)
        etNama.setText(prefill.name, false)
        etHargaBeli.setText(prefill.purchasePrice.toString())
        etHargaJual.setText(prefill.salePrice.toString())
        etKodeHargaBeli.setText(prefill.purchasePriceCode)
        etTanggalMasuk.setText(LabelDate.todayIso())
        dropdownSupplier.setText(prefill.supplierDisplay, false)
        selectedSupplierCode = prefill.supplierCode.ifBlank { null }
        selectedSupplierId = prefill.supplierId
        if (resetPrintOptions) {
            etQty.setText("1")
            etItemQty.setText("1")
            switchPos.isChecked = false
            updateIncomingStockState()
        }
        applyingProductSuggestion = false
        showValidationErrors(emptyMap())
        saveDraft()
        updatePreview(showErrors = false)
        if (resetPrintOptions) {
            labelScrollView.post { labelScrollView.smoothScrollTo(0, 0) }
            Toast.makeText(requireContext(), R.string.label_product_ready_to_print, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onPause() {
        saveDraft()
        super.onPause()
    }

    private fun scanSku() {
        GmsBarcodeScanning.getClient(requireContext())
            .startScan()
            .addOnSuccessListener { barcode ->
                val scannedSku = barcode.rawValue?.let(PosProductRules::normalizeSku).orEmpty()
                if (scannedSku.isNotEmpty()) {
                    applyingProductSuggestion = true
                    etSku.setText(scannedSku, false)
                    applyingProductSuggestion = false
                    etSku.setSelection(scannedSku.length)
                    tilSku.error = null
                    lookupScannedSku(scannedSku)
                }
            }
            .addOnCanceledListener { /* The user intentionally closed the scanner. */ }
            .addOnFailureListener {
                showError(getString(R.string.label_scan_failed))
            }
    }

    private fun ensureSku(): String {
        val existing = PosProductRules.normalizeSku(etSku.text.toString())
        if (existing.isNotEmpty()) return existing
        val productName = etNama.text.toString().trim()
        if (productName.isEmpty()) return ""
        val generated = LabelSkuGenerator.generate(productName)
        etSku.setText(generated, false)
        Toast.makeText(
            requireContext(),
            getString(R.string.label_sku_generated, generated),
            Toast.LENGTH_SHORT
        ).show()
        return generated
    }

    private fun currentInput(addToPos: Boolean = switchPos.isChecked) = LabelFormInput(
        sku = etSku.text.toString(),
        nama = etNama.text.toString(),
        hargaBeli = etHargaBeli.text.toString(),
        hargaJual = etHargaJual.text.toString(),
        qty = etQty.text.toString(),
        jumlahBarangMasuk = etJumlahBarangMasuk.text.toString(),
        addToPos = addToPos,
        labelSize = selectedLabelSize(),
        kodeHargaBeli = etKodeHargaBeli.text.toString(),
        itemQty = etItemQty.text.toString(),
        supplierCode = selectedSupplierCode.orEmpty(),
        tanggalMasuk = etTanggalMasuk.text.toString(),
        supplierId = selectedSupplierId
    )

    private fun updatePreview(showErrors: Boolean): LabelData? {
        // Stock quantity must never affect label rendering or preview validation.
        val validation = LabelFormRules.validate(currentInput(addToPos = false))
        if (showErrors) {
            showValidationErrors(validation.errors)
        } else {
            clearResolvedValidationErrors(validation.errors)
        }
        val data = validation.data
        val previewNama = etNama.text.toString().trim().ifEmpty { getString(R.string.label_preview_name_placeholder) }
        val previewSku = PosProductRules.normalizeSku(etSku.text.toString()).ifEmpty {
            if (etNama.text.toString().isBlank()) "000000" else LabelSkuGenerator.generate(previewNama, "AUTO")
        }
        val previewHargaBeli = etHargaBeli.text.toString().trim().toLongOrNull()?.coerceAtLeast(0) ?: 0L
        val previewHargaJual = etHargaJual.text.toString().trim().toLongOrNull()?.coerceAtLeast(0) ?: 0L
        val bitmap = LabelGenerator.generateLabel(
                nama = previewNama,
                hargaJual = previewHargaJual,
                hargaBeli = previewHargaBeli,
                sku = previewSku,
                labelSize = selectedLabelSize(),
                kodeHargaBeli = etKodeHargaBeli.text.toString(),
                itemQty = etItemQty.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 1,
                supplierCode = selectedSupplierCode,
                tanggalMasuk = etTanggalMasuk.text.toString(),
                brandLogo = brandLogo,
                labelDesign = selectedLabelDesign()
            )
        ivPreview.setImageBitmap(bitmap)
        updatePreviewDimensions(selectedLabelSize())
        return data
    }

    private fun confirmPrint() {
        ensureSku()
        val validation = LabelFormRules.validate(currentInput())
        showValidationErrors(validation.errors)
        val form = validation.data
        if (form == null) {
            showFormValidationAlert(validation.errors)
            return
        }
        if (
            selectedLabelDesign() == LabelDesign.BARCODE &&
            !LabelBarcodeRules.isCode128Compatible(form.sku)
        ) {
            val message = getString(R.string.label_sku_code128_invalid)
            tilSku.error = message
            showFormValidationAlert(mapOf(LabelField.SKU to message))
            return
        }
        updatePreview(showErrors = false)
        val confirmationView = layoutInflater.inflate(R.layout.dialog_print_confirmation, null)
        confirmationView.findViewById<ImageView>(R.id.iv_confirm_print_preview).setImageBitmap(
            LabelGenerator.generateLabel(
                nama = form.nama,
                hargaJual = form.hargaJual,
                hargaBeli = form.hargaBeli,
                sku = form.sku,
                labelSize = form.labelSize,
                kodeHargaBeli = form.kodeHargaBeli,
                itemQty = form.itemQty,
                supplierCode = form.supplierCode,
                tanggalMasuk = form.tanggalMasuk,
                brandLogo = brandLogo,
                labelDesign = selectedLabelDesign()
            )
        )
        confirmationView.findViewById<android.widget.TextView>(R.id.tv_confirm_print_details).text = getString(
            R.string.confirm_print_details,
            form.labelSize.displayName,
            selectedLabelDesign().displayName,
            form.qty
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.confirm_print_title)
            .setView(confirmationView)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.confirm_and_print) { _, _ -> submitConfirmed(form) }
            .showWithBoxedButtons()
    }

    private fun showFormValidationAlert(errors: Map<LabelField, String>) {
        if (errors.isEmpty()) return
        val details = errors.values.distinct().joinToString("\n") { message -> "• $message" }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.label_validation_alert_title)
            .setMessage(getString(R.string.label_validation_alert_message, details))
            .setPositiveButton(R.string.label_validation_alert_action) { _, _ ->
                focusValidationField(errors.keys.first())
            }
            .showWithBoxedButtons()
    }

    private fun focusValidationField(field: LabelField) {
        val target = when (field) {
            LabelField.SKU -> etSku
            LabelField.NAMA -> etNama
            LabelField.HARGA_BELI -> etHargaBeli
            LabelField.HARGA_JUAL -> etHargaJual
            LabelField.QTY -> etQty
            LabelField.ITEM_QTY -> etItemQty
            LabelField.SUPPLIER_CODE -> dropdownSupplier
            LabelField.JUMLAH_BARANG_MASUK -> etJumlahBarangMasuk
            LabelField.TANGGAL_MASUK -> etTanggalMasuk
        }
        target.requestFocus()
    }

    private fun submitConfirmed(form: LabelData) {
        val operationId = UUID.randomUUID().toString()

        if (!switchPos.isChecked) {
            enqueue(form)
            return
        }

        val accessToken = configStore.getAccessToken()
        if (accessToken.isNullOrBlank()) {
            showError(getString(R.string.pos_login_required))
            return
        }
        setBusy(true)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = PosSubmissionWorkflow(posApiClient).submit(
                configStore.getBaseUrl(),
                accessToken,
                form,
                operationId
            )
            handlePosOutcome(result)
        }
    }

    private fun handlePosOutcome(result: PosSubmissionOutcome) {
        when (result) {
            is PosSubmissionOutcome.ReadyToQueue -> handleReadyToQueue(result)
            is PosSubmissionOutcome.Conflict -> {
                setBusy(false)
                showConflictDialog(result)
            }
            PosSubmissionOutcome.SessionExpired -> {
                configStore.clearSession()
                setBusy(false)
                showError(getString(R.string.pos_session_expired))
            }
            is PosSubmissionOutcome.Failure -> {
                setBusy(false)
                showError(result.message)
            }
            PosSubmissionOutcome.Cancelled -> setBusy(false)
        }
    }

    private fun handleReadyToQueue(result: PosSubmissionOutcome.ReadyToQueue) {
        val photos = selectedProductPhotos.map { it.upload }
        if (photos.isEmpty()) {
            enqueue(result.labelData, result.stockAdded, result.currentStock)
            return
        }
        val targetProductId = result.productId
        if (targetProductId == null) {
            clearSelectedProductPhotos()
            enqueue(
                result.labelData,
                result.stockAdded,
                result.currentStock,
                getString(R.string.label_photo_upload_failed, getString(R.string.product_not_found))
            )
            return
        }
        val accessToken = configStore.getAccessToken()
        if (accessToken.isNullOrBlank()) {
            clearSelectedProductPhotos()
            enqueue(
                result.labelData,
                result.stockAdded,
                result.currentStock,
                getString(R.string.label_photo_upload_failed, getString(R.string.pos_login_required))
            )
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val upload = posApiClient.uploadProductPhotos(
                configStore.getBaseUrl(),
                accessToken,
                targetProductId,
                photos
            )
            clearSelectedProductPhotos()
            val warning = when (upload) {
                is PosApiResult.Success -> null
                PosApiResult.NotFound -> getString(
                    R.string.label_photo_upload_failed,
                    getString(R.string.product_not_found)
                )
                PosApiResult.SessionExpired -> {
                    configStore.clearSession()
                    getString(R.string.label_photo_upload_failed, getString(R.string.pos_session_expired))
                }
                is PosApiResult.Failure -> getString(R.string.label_photo_upload_failed, upload.message)
            }
            enqueue(result.labelData, result.stockAdded, result.currentStock, warning)
        }
    }

    /** A scanned barcode is a complete SKU: fill the form straight away when the product exists. */
    private fun lookupScannedSku(sku: String) {
        skuSearchJob?.cancel()
        val accessToken = configStore.getAccessToken() ?: return
        skuSearchJob = viewLifecycleOwner.lifecycleScope.launch {
            when (val result = posApiClient.lookup(configStore.getBaseUrl(), accessToken, sku)) {
                is PosApiResult.Success -> {
                    val currentSku = PosProductRules.normalizeSku(etSku.text.toString())
                    if (currentSku == sku) applyProductSuggestion(result.value)
                }
                PosApiResult.NotFound -> Unit
                PosApiResult.SessionExpired -> {
                    configStore.clearSession()
                    tilSku.helperText = getString(R.string.pos_session_expired)
                    updateProductSearchHelper()
                }
                is PosApiResult.Failure -> Log.w(TAG, "SKU lookup failed: ${result.message}")
            }
        }
    }

    private fun resolveConflict(
        conflict: PosSubmissionOutcome.Conflict,
        choice: PosConflictChoice
    ) {
        setBusy(true)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = PosSubmissionWorkflow(posApiClient).resolveConflict(conflict, choice)
            handlePosOutcome(result)
        }
    }

    private fun showConflictDialog(conflict: PosSubmissionOutcome.Conflict) {
        val form = conflict.form
        val product = conflict.product
        val currency = NumberFormat.getNumberInstance(Locale("id", "ID"))
        val comparison = getString(
            R.string.pos_conflict_comparison,
            product.sku,
            product.nama,
            currency.format(product.hargaBeli),
            currency.format(product.hargaJual),
            form.sku,
            form.nama,
            currency.format(form.hargaBeli),
            currency.format(form.hargaJual)
        )
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.pos_conflict_title)
            .setMessage(comparison)
            .setNegativeButton(R.string.use_pos_and_print) { _, _ ->
                resolveConflict(conflict, PosConflictChoice.USE_POS)
            }
            .setPositiveButton(R.string.update_pos_and_print) { _, _ ->
                resolveConflict(conflict, PosConflictChoice.UPDATE_POS)
            }
            .setNeutralButton(R.string.cancel) { _, _ ->
                handlePosOutcome(PosSubmissionOutcome.Cancelled)
            }
            .showWithBoxedButtons()
    }

    private fun enqueue(
        data: LabelData,
        stockAdded: Int? = null,
        currentStock: Int? = null,
        photoWarning: String? = null
    ) {
        setBusy(true)
        viewLifecycleOwner.lifecycleScope.launch {
            val job = PrintJob(
                nama = data.nama,
                hargaJual = data.hargaJual,
                hargaBeli = data.hargaBeli,
                kodeHargaBeli = data.kodeHargaBeli,
                sku = data.sku,
                qty = data.qty,
                labelSize = data.labelSize.name,
                labelLayout = selectedLabelDesign().name,
                itemQty = data.itemQty,
                supplierCode = data.supplierCode,
                tanggalMasuk = data.tanggalMasuk,
                labelTemplateJson = null
            )
            val jobId = database.printJobDao().insert(job)
            if (jobId <= 0) {
                setBusy(false)
                showError(getString(R.string.queue_failed))
                return@launch
            }
            database.printLogDao().insert(PrintLog(printJobId = jobId, action = LogAction.QUEUED))
            val intent = Intent(requireContext(), PrintForegroundService::class.java).apply {
                action = PrintForegroundService.ACTION_ENQUEUE
                putExtra(PrintForegroundService.EXTRA_JOB_ID, jobId)
            }
            ContextCompat.startForegroundService(requireContext(), intent)
            setBusy(false)
            val message = if (stockAdded != null && currentStock != null) {
                getString(
                    R.string.label_queued_with_stock,
                    data.qty,
                    stockAdded,
                    currentStock
                )
            } else {
                getString(R.string.label_queued, data.qty)
            }
            Toast.makeText(
                requireContext(),
                photoWarning ?: message,
                if (photoWarning == null) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun showValidationErrors(errors: Map<LabelField, String>) {
        tilSku.error = errors[LabelField.SKU]
        tilNama.error = errors[LabelField.NAMA]
        tilHargaBeli.error = errors[LabelField.HARGA_BELI]
        tilHargaJual.error = errors[LabelField.HARGA_JUAL]
        tilQty.error = errors[LabelField.QTY]
        tilItemQty.error = errors[LabelField.ITEM_QTY]
        tilSupplier.error = errors[LabelField.SUPPLIER_CODE]
        tilJumlahBarangMasuk.error = errors[LabelField.JUMLAH_BARANG_MASUK]
        tilTanggalMasuk.error = errors[LabelField.TANGGAL_MASUK]
    }

    private fun clearResolvedValidationErrors(errors: Map<LabelField, String>) {
        if (LabelField.SKU !in errors) tilSku.error = null
        if (LabelField.NAMA !in errors) tilNama.error = null
        if (LabelField.HARGA_BELI !in errors) tilHargaBeli.error = null
        if (LabelField.HARGA_JUAL !in errors) tilHargaJual.error = null
        if (LabelField.QTY !in errors) tilQty.error = null
        if (LabelField.ITEM_QTY !in errors) tilItemQty.error = null
        if (LabelField.SUPPLIER_CODE !in errors) tilSupplier.error = null
        if (LabelField.JUMLAH_BARANG_MASUK !in errors) tilJumlahBarangMasuk.error = null
        if (LabelField.TANGGAL_MASUK !in errors) tilTanggalMasuk.error = null
    }

    private fun updateIncomingStockState(syncFromLabelQty: Boolean = false) {
        tilJumlahBarangMasuk.visibility = View.VISIBLE
        val enabled = switchPos.isChecked
        tilJumlahBarangMasuk.isEnabled = enabled
        etJumlahBarangMasuk.isEnabled = enabled
        val nextValue = when {
            !enabled -> "0"
            syncFromLabelQty -> etQty.text.toString().trim()
            else -> null
        }
        if (nextValue != null && etJumlahBarangMasuk.text.toString() != nextValue) {
            etJumlahBarangMasuk.setText(nextValue)
        }
        if (!enabled) tilJumlahBarangMasuk.error = null
        productPhotoCard.alpha = if (enabled) 1f else 0.55f
        photoCameraButton.isEnabled = enabled
        photoGalleryButton.isEnabled = enabled
    }

    private fun launchProductCamera() {
        val uri = runCatching { ProductPhotoCamera.createOutputUri(requireContext()) }
            .getOrElse {
                Toast.makeText(
                    requireContext(),
                    R.string.product_photo_camera_unavailable,
                    Toast.LENGTH_LONG
                ).show()
                return
        }
        pendingCameraUri = uri
        runCatching { productPhotoCamera.launch(uri) }
            .onFailure {
                ProductPhotoCamera.deleteOutput(requireContext(), uri)
                pendingCameraUri = null
                Toast.makeText(
                    requireContext(),
                    R.string.product_photo_camera_unavailable,
                    Toast.LENGTH_LONG
                ).show()
            }
    }

    private fun loadSelectedProductPhotos(uris: List<Uri>, cameraUri: Uri? = null) {
        productPhotoStatus.setText(R.string.product_photo_batch_loading)
        photoCameraButton.isEnabled = false
        photoGalleryButton.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            var added = 0
            var rejected = 0
            uris.forEach { uri ->
                when (val result = ProductPhotoFiles.read(requireContext(), uri)) {
                    is ProductPhotoReadResult.Success -> {
                        selectedProductPhotos += EditableProductPhoto.Pending(
                            localId = ++nextLocalPhotoId,
                            upload = result.upload,
                            preview = result.preview
                        )
                        added += 1
                    }
                    ProductPhotoReadResult.TooLarge,
                    ProductPhotoReadResult.Unsupported,
                    ProductPhotoReadResult.Unreadable -> rejected += 1
                }
            }
            if (cameraUri != null) {
                ProductPhotoCamera.deleteOutput(requireContext(), cameraUri)
                pendingCameraUri = null
            }
            renderSelectedProductPhotos()
            if (rejected > 0) {
                Toast.makeText(
                    requireContext(),
                    getString(R.string.product_photo_some_invalid, added, rejected),
                    Toast.LENGTH_LONG
                ).show()
            }
            updateIncomingStockState()
        }
    }

    private fun clearSelectedProductPhotos() {
        selectedProductPhotos.clear()
        if (!this::productPhotoList.isInitialized) return
        renderSelectedProductPhotos()
        if (this::switchPos.isInitialized) updateIncomingStockState()
    }

    private fun renderSelectedProductPhotos() {
        productPhotoAdapter.submitList(selectedProductPhotos)
        val hasPhotos = selectedProductPhotos.isNotEmpty()
        productPhotoList.visibility = if (hasPhotos) View.VISIBLE else View.GONE
        productPhotoEmpty.visibility = if (hasPhotos) View.GONE else View.VISIBLE
        productPhotoStatus.text = if (hasPhotos) {
            resources.getQuantityString(
                R.plurals.product_photo_selected_count,
                selectedProductPhotos.size,
                selectedProductPhotos.size
            )
        } else {
            getString(R.string.product_photo_batch_help)
        }
    }

    private fun setupLabelOptions() {
        updateLabelSizeAdapter()
        dropdownLabelSize.setText(LabelSize.MM_50_X_30.displayName, false)
        dropdownLabelDesign.setAdapter(
            ArrayAdapter(
                requireContext(),
                R.layout.item_label_dropdown,
                LabelDesign.entries.map { it.displayName }
            )
        )
        dropdownLabelDesign.setText(LabelDesign.BARCODE.displayName, false)
    }

    private fun updateLabelSizeAdapter() {
        dropdownLabelSize.setAdapter(
            ArrayAdapter(
                requireContext(),
                R.layout.item_label_dropdown,
                availableLabelSizes.map { it.displayName }
            )
        )
    }

    private fun restoreDraft() {
        val draft = requireContext().getSharedPreferences(DRAFT_PREFERENCES, 0)
        etSku.setText(draft.getString(DRAFT_SKU, "").orEmpty(), false)
        etNama.setText(draft.getString(DRAFT_NAMA, "").orEmpty(), false)
        etKodeHargaBeli.setText(draft.getString(DRAFT_KODE_HARGA_BELI, "").orEmpty())
        etHargaBeli.setText(draft.getString(DRAFT_HARGA_BELI, "").orEmpty())
        etHargaJual.setText(draft.getString(DRAFT_HARGA_JUAL, "").orEmpty())
        etQty.setText(draft.getString(DRAFT_QTY, "1").orEmpty().ifBlank { "1" })
        etItemQty.setText(draft.getString(DRAFT_ITEM_QTY, "1").orEmpty().ifBlank { "1" })
        etTanggalMasuk.setText(
            draft.getString(DRAFT_TANGGAL_MASUK, LabelDate.todayIso())
                .orEmpty()
                .takeIf(LabelDate::isValid)
                ?: LabelDate.todayIso()
        )
        dropdownSupplier.setText(draft.getString(DRAFT_SUPPLIER_DISPLAY, "").orEmpty(), false)
        selectedSupplierCode = draft.getString(DRAFT_SUPPLIER_CODE, null)
        selectedSupplierId = draft.getLong(DRAFT_SUPPLIER_ID, NO_SUPPLIER_ID)
            .takeUnless { it == NO_SUPPLIER_ID }
        etJumlahBarangMasuk.setText(
            draft.getString(DRAFT_JUMLAH_BARANG_MASUK, "0").orEmpty().ifBlank { "0" }
        )
        switchPos.isChecked = draft.getBoolean(DRAFT_ADD_TO_POS, false)
        val size = draft.getString(DRAFT_LABEL_SIZE, null)?.let(LabelSize::fromName)
            ?: LabelSize.MM_50_X_30
        if (size !in availableLabelSizes) {
            availableLabelSizes += size
            updateLabelSizeAdapter()
        }
        dropdownLabelSize.setText(size.displayName, false)
        val design = LabelDesign.fromName(draft.getString(DRAFT_LABEL_DESIGN, null))
        dropdownLabelDesign.setText(design.displayName, false)
    }

    private fun saveDraft() {
        if (!this::etSku.isInitialized) return
        requireContext().getSharedPreferences(DRAFT_PREFERENCES, 0).edit()
            .putString(DRAFT_SKU, etSku.text.toString())
            .putString(DRAFT_NAMA, etNama.text.toString())
            .putString(DRAFT_KODE_HARGA_BELI, etKodeHargaBeli.text.toString())
            .putString(DRAFT_HARGA_BELI, etHargaBeli.text.toString())
            .putString(DRAFT_HARGA_JUAL, etHargaJual.text.toString())
            .putString(DRAFT_QTY, etQty.text.toString())
            .putString(DRAFT_ITEM_QTY, etItemQty.text.toString())
            .putString(DRAFT_TANGGAL_MASUK, etTanggalMasuk.text.toString())
            .putString(DRAFT_SUPPLIER_DISPLAY, dropdownSupplier.text.toString())
            .putString(DRAFT_SUPPLIER_CODE, selectedSupplierCode)
            .putLong(DRAFT_SUPPLIER_ID, selectedSupplierId ?: NO_SUPPLIER_ID)
            .putString(DRAFT_JUMLAH_BARANG_MASUK, etJumlahBarangMasuk.text.toString())
            .putBoolean(DRAFT_ADD_TO_POS, switchPos.isChecked)
            .putString(DRAFT_LABEL_SIZE, selectedLabelSize().name)
            .putString(DRAFT_LABEL_DESIGN, selectedLabelDesign().name)
            .apply()
    }

    private fun selectedLabelSize(): LabelSize = availableLabelSizes.firstOrNull {
        it.displayName == dropdownLabelSize.text.toString()
    } ?: LabelSize.MM_50_X_30

    private fun selectedLabelDesign(): LabelDesign = LabelDesign.entries.firstOrNull {
        it.displayName == dropdownLabelDesign.text.toString()
    } ?: LabelDesign.BARCODE

    private fun updatePreviewDimensions(size: LabelSize) {
        previewContainer.post { applyPreviewDimensions(size) }
    }

    private fun applyPreviewDimensions(size: LabelSize) {
        val density = resources.displayMetrics.density
        val maxWidthDp = if (isTabletLayout) 520 else 240
        val maxHeightDp = if (isTabletLayout) 240 else 80
        val containerWidth = (previewContainer.width - previewContainer.paddingLeft -
            previewContainer.paddingRight).coerceAtLeast(1)
        val maxWidth = (maxWidthDp * density).toInt()
            .coerceAtMost(containerWidth)
        val maxHeight = (maxHeightDp * density).toInt()
        var width = maxWidth
        var height = (width * size.heightMm / size.widthMm.toFloat()).toInt()
        if (height > maxHeight) {
            height = maxHeight
            width = (height * size.widthMm / size.heightMm.toFloat()).toInt()
        }
        ivPreview.layoutParams = FrameLayout.LayoutParams(width, height, android.view.Gravity.CENTER)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun setBusy(busy: Boolean) {
        btnPrint.isEnabled = !busy
        btnScanSku.isEnabled = !busy
        btnResetForm.isEnabled = !busy
        switchPos.isEnabled = !busy
        tilItemQty.isEnabled = !busy
        tilSupplier.isEnabled = !busy
        dropdownSupplier.isEnabled = !busy
        dropdownLabelSize.isEnabled = !busy
        dropdownLabelDesign.isEnabled = !busy
        tilJumlahBarangMasuk.isEnabled = !busy && switchPos.isChecked
        etJumlahBarangMasuk.isEnabled = !busy && switchPos.isChecked
        photoCameraButton.isEnabled = !busy && switchPos.isChecked
        photoGalleryButton.isEnabled = !busy && switchPos.isChecked
    }

    private fun showError(message: String) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.cannot_print_title)
            .setMessage(message)
            .setPositiveButton(R.string.ok, null)
            .showWithBoxedButtons()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingCameraUri?.let { outState.putString(STATE_CAMERA_URI, it.toString()) }
        super.onSaveInstanceState(outState)
    }

    private companion object {
        const val TAG = "LabelFragment"
        const val DRAFT_PREFERENCES = "label_draft"
        const val DRAFT_SKU = "sku"
        const val DRAFT_NAMA = "nama"
        const val DRAFT_KODE_HARGA_BELI = "kode_harga_beli"
        const val DRAFT_HARGA_BELI = "harga_beli"
        const val DRAFT_HARGA_JUAL = "harga_jual"
        const val DRAFT_QTY = "qty"
        const val DRAFT_ITEM_QTY = "item_qty"
        const val DRAFT_TANGGAL_MASUK = "tanggal_masuk"
        const val DRAFT_SUPPLIER_DISPLAY = "supplier_display"
        const val DRAFT_SUPPLIER_CODE = "supplier_code"
        const val DRAFT_SUPPLIER_ID = "supplier_id"
        const val DRAFT_JUMLAH_BARANG_MASUK = "jumlah_barang_masuk"
        const val DRAFT_ADD_TO_POS = "add_to_pos"
        const val DRAFT_LABEL_SIZE = "label_size"
        const val DRAFT_LABEL_DESIGN = "label_design"
        const val STATE_CAMERA_URI = "product_photo_camera_uri"
        const val NO_SUPPLIER_ID = -1L
        const val LABEL_OPTION_MIN_WIDTH_DP = 150f
        const val PRODUCT_SEARCH_MIN_CHARS = 2
        const val PRODUCT_SEARCH_DEBOUNCE_MS = 300L
        const val EXISTING_PRODUCT_LOOKUP_DEBOUNCE_MS = 500L
        const val EXISTING_PRODUCT_PHOTO_SIZE_PX = 420
    }
}
