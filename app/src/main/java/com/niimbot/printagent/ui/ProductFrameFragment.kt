package com.niimbot.printagent.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.BundleCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import com.niimbot.printagent.R
import com.niimbot.printagent.label.ProductFrameComposer
import com.niimbot.printagent.label.ProductFrameRules
import com.niimbot.printagent.pos.IntegrationConfigStore
import com.niimbot.printagent.pos.PosApiClient
import com.niimbot.printagent.pos.PosApiResult
import com.niimbot.printagent.pos.PosPhotoRules
import com.niimbot.printagent.pos.PosPhotoUpload
import com.niimbot.printagent.pos.PosProduct
import dagger.hilt.android.AndroidEntryPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Pasang Bingkai": pick a photo, the Lithia Autoparts frame is applied immediately, the user
 * types footer text with a live preview, then finishes and downloads the image or saves it to a
 * product in Lithia POS (optionally as the primary photo).
 */
@AndroidEntryPoint
class ProductFrameFragment : Fragment() {
    @Inject lateinit var configStore: IntegrationConfigStore
    @Inject lateinit var posApiClient: PosApiClient

    private lateinit var preview: ImageView
    private lateinit var emptyPanel: View
    private lateinit var progress: ProgressBar
    private lateinit var editPanel: View
    private lateinit var donePanel: View
    private lateinit var footerLayout: TextInputLayout
    private lateinit var footerInput: EditText
    private lateinit var backButton: MaterialButton
    private lateinit var pickButton: MaterialButton
    private lateinit var changeButton: MaterialButton
    private lateinit var finishButton: MaterialButton
    private lateinit var saveProductButton: MaterialButton
    private lateinit var downloadButton: MaterialButton
    private lateinit var editAgainButton: MaterialButton

    private var photoUri: Uri? = null
    private var photo: Bitmap? = null
    private var frame: Bitmap? = null
    private var finalJpeg: ByteArray? = null
    private var finished = false
    private var loading = false
    private var busy = false
    private var shownOrientation = Configuration.ORIENTATION_UNDEFINED
    private var renderJob: Job? = null

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) loadPhoto(uri)
    }

    private val createDocument =
        registerForActivityResult(ActivityResultContracts.CreateDocument(JPEG_MIME)) { uri ->
            if (uri != null) writeDocument(uri)
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = FrameLayout(requireContext()).also {
        // The frame stays while its content is swapped for the other orientation's layout.
        inflater.inflate(R.layout.fragment_product_frame, it)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bindContent(view)

        finished = savedInstanceState?.getBoolean(STATE_FINISHED) ?: false
        val restoredUri = savedInstanceState?.let {
            BundleCompat.getParcelable(it, STATE_PHOTO_URI, Uri::class.java)
        }
        updateUi()
        when {
            restoredUri != null -> loadPhoto(restoredUri)
            // Opening the feature goes straight to choosing the photo.
            savedInstanceState == null -> launchPicker()
        }
    }

    /** Swaps to the layout for the new orientation; the photo, text and running work are kept. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val root = view as? ViewGroup ?: return
        if (newConfig.orientation == shownOrientation) return
        val image = preview.drawable
        val oldFooter = footerInput
        val footerFocused = oldFooter.hasFocus()
        root.removeAllViews()
        layoutInflater.inflate(R.layout.fragment_product_frame, root)
        bindContent(root, footerText = oldFooter.text)
        preview.setImageDrawable(image)
        updateUi()
        if (footerFocused && footerInput.requestFocus()) {
            footerInput.setSelection(oldFooter.selectionStart.coerceIn(0, footerInput.length()))
        }
    }

    private fun bindContent(view: View, footerText: CharSequence? = null) {
        shownOrientation = resources.configuration.orientation
        preview = view.findViewById(R.id.iv_product_frame_preview)
        emptyPanel = view.findViewById(R.id.panel_product_frame_empty)
        progress = view.findViewById(R.id.progress_product_frame)
        editPanel = view.findViewById(R.id.panel_product_frame_edit)
        donePanel = view.findViewById(R.id.panel_product_frame_done)
        footerLayout = view.findViewById(R.id.layout_product_frame_footer)
        footerInput = view.findViewById(R.id.et_product_frame_footer)
        backButton = view.findViewById(R.id.btn_product_frame_back)
        pickButton = view.findViewById(R.id.btn_product_frame_pick)
        changeButton = view.findViewById(R.id.btn_product_frame_change)
        finishButton = view.findViewById(R.id.btn_product_frame_finish)
        saveProductButton = view.findViewById(R.id.btn_product_frame_save_product)
        downloadButton = view.findViewById(R.id.btn_product_frame_download)
        editAgainButton = view.findViewById(R.id.btn_product_frame_edit_again)

        backButton.setOnClickListener { parentFragmentManager.popBackStack() }
        pickButton.setOnClickListener { launchPicker() }
        changeButton.setOnClickListener { launchPicker() }
        finishButton.setOnClickListener { finish() }
        editAgainButton.setOnClickListener { editAgain() }
        downloadButton.setOnClickListener { download() }
        saveProductButton.setOnClickListener { showProductPicker() }
        footerText?.let(footerInput::setText)
        footerInput.doAfterTextChanged { if (photo != null && !finished) scheduleRender(RENDER_DEBOUNCE_MS) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        photoUri?.let { outState.putParcelable(STATE_PHOTO_URI, it) }
        outState.putBoolean(STATE_FINISHED, finished && photoUri != null)
    }

    override fun onDestroyView() {
        renderJob?.cancel()
        super.onDestroyView()
    }

    private fun launchPicker() {
        if (busy || loading) return
        runCatching { pickPhoto.launch("image/*") }.onFailure {
            Toast.makeText(requireContext(), R.string.product_frame_read_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun loadPhoto(uri: Uri) {
        loading = true
        updateUi()
        viewLifecycleOwner.lifecycleScope.launch {
            val frameBitmap = frame ?: withContext(Dispatchers.Default) {
                runCatching { ProductFrameComposer.loadFrame(resources) }.getOrNull()
            }?.also { frame = it }
            val decoded = frameBitmap?.let {
                ProductFramePhotos.decode(requireContext(), uri, minSide = it.width)
            }
            loading = false
            if (frameBitmap == null || decoded == null) {
                finished = finished && photo != null
                updateUi()
                Toast.makeText(requireContext(), R.string.product_frame_read_failed, Toast.LENGTH_LONG).show()
                return@launch
            }
            photo = decoded
            photoUri = uri
            if (finished) {
                // Restored after a configuration change: rebuild the finished image.
                finish()
            } else {
                finalJpeg = null
                updateUi()
                scheduleRender(0L)
            }
        }
    }

    private fun scheduleRender(debounceMs: Long) {
        renderJob?.cancel()
        renderJob = viewLifecycleOwner.lifecycleScope.launch {
            if (debounceMs > 0) delay(debounceMs)
            renderComposite()?.let(preview::setImageBitmap)
        }
    }

    /** Builds the framed image for the current photo and footer text, or null on failure. */
    private suspend fun renderComposite(): Bitmap? {
        val currentPhoto = photo ?: return null
        val currentFrame = frame ?: return null
        val text = footerInput.text?.toString().orEmpty()
        return try {
            withContext(Dispatchers.Default) { ProductFrameComposer.compose(currentPhoto, currentFrame, text) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Toast.makeText(
                requireContext(),
                getString(R.string.product_frame_render_failed, error.message ?: getString(R.string.unknown_error)),
                Toast.LENGTH_LONG
            ).show()
            null
        }
    }

    private fun finish() {
        if (photo == null) return
        renderJob?.cancel()
        setBusy(true)
        viewLifecycleOwner.lifecycleScope.launch {
            val composite = renderComposite()
            val jpeg = composite?.let { bitmap ->
                withContext(Dispatchers.Default) { runCatching { ProductFrameComposer.encodeJpeg(bitmap) }.getOrNull() }
            }
            setBusy(false)
            if (composite == null || jpeg == null) {
                finished = false
                updateUi()
                return@launch
            }
            preview.setImageBitmap(composite)
            finalJpeg = jpeg
            finished = true
            footerInput.clearFocus()
            updateUi()
        }
    }

    private fun editAgain() {
        finished = false
        finalJpeg = null
        updateUi()
    }

    private fun download() {
        val jpeg = finalJpeg ?: return
        val name = outputFileName()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            setBusy(true)
            viewLifecycleOwner.lifecycleScope.launch {
                val saved = ProductFramePhotos.saveToGallery(requireContext(), jpeg, name)
                setBusy(false)
                Toast.makeText(
                    requireContext(),
                    if (saved != null) R.string.product_frame_saved_gallery else R.string.product_frame_save_failed,
                    Toast.LENGTH_LONG
                ).show()
            }
        } else {
            // Android 9 and older: let the user choose where to save (no storage permission needed).
            createDocument.launch(name)
        }
    }

    private fun writeDocument(uri: Uri) {
        val jpeg = finalJpeg ?: return
        setBusy(true)
        viewLifecycleOwner.lifecycleScope.launch {
            val saved = ProductFramePhotos.writeToDocument(requireContext(), uri, jpeg)
            setBusy(false)
            Toast.makeText(
                requireContext(),
                if (saved) R.string.product_frame_saved_file else R.string.product_frame_save_failed,
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // ─── Save to a product ────────────────────────────────────────────────

    private fun showProductPicker() {
        if (finalJpeg == null) return
        val token = configStore.getAccessToken()
        if (token.isNullOrBlank()) {
            Toast.makeText(requireContext(), R.string.pos_login_required, Toast.LENGTH_LONG).show()
            return
        }
        val content = layoutInflater.inflate(R.layout.dialog_product_frame_target, null)
        val searchInput = content.findViewById<EditText>(R.id.et_product_frame_search)
        val list = content.findViewById<RecyclerView>(R.id.rv_product_frame_targets)
        val searchProgress = content.findViewById<ProgressBar>(R.id.progress_product_frame_search)
        val message = content.findViewById<TextView>(R.id.tv_product_frame_search_message)

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.product_frame_pick_product)
            .setView(content)
            .setNegativeButton(R.string.cancel, null)
            .create()
        val adapter = ProductFrameTargetAdapter { product ->
            dialog.dismiss()
            confirmSave(product)
        }
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = adapter

        var searchJob: Job? = null
        fun search(query: String, debounceMs: Long) {
            searchJob?.cancel()
            searchJob = viewLifecycleOwner.lifecycleScope.launch {
                if (debounceMs > 0) delay(debounceMs)
                searchProgress.visibility = View.VISIBLE
                message.visibility = View.GONE
                val result = posApiClient.listProducts(
                    baseUrl = configStore.getBaseUrl(),
                    accessToken = token,
                    query = query.trim(),
                    page = 1,
                    limit = SEARCH_LIMIT
                )
                searchProgress.visibility = View.GONE
                when (result) {
                    is PosApiResult.Success -> {
                        val products = result.value.data.filter { it.id != null }
                        adapter.submit(products)
                        if (products.isEmpty()) showMessage(message, getString(R.string.product_frame_no_products))
                    }
                    PosApiResult.NotFound -> {
                        adapter.submit(emptyList())
                        showMessage(message, getString(R.string.product_frame_no_products))
                    }
                    PosApiResult.SessionExpired -> {
                        configStore.clearSession()
                        dialog.dismiss()
                        Toast.makeText(requireContext(), R.string.pos_session_expired, Toast.LENGTH_LONG).show()
                    }
                    is PosApiResult.Failure -> {
                        adapter.submit(emptyList())
                        showMessage(message, result.message)
                    }
                }
            }
        }
        searchInput.doAfterTextChanged { search(it?.toString().orEmpty(), SEARCH_DEBOUNCE_MS) }
        dialog.setOnDismissListener { searchJob?.cancel() }
        dialog.showWithBoxedButtons()
        search("", 0L)
    }

    private fun showMessage(view: TextView, text: String) {
        view.text = text
        view.visibility = View.VISIBLE
    }

    private fun confirmSave(product: PosProduct) {
        val content = layoutInflater.inflate(R.layout.dialog_product_frame_confirm, null)
        content.findViewById<TextView>(R.id.tv_product_frame_confirm_message).text =
            getString(R.string.product_frame_confirm_message, product.nama, product.sku)
        val primaryCheck = content.findViewById<MaterialCheckBox>(R.id.cb_product_frame_primary)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.product_frame_confirm_title)
            .setView(content)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.product_frame_save) { _, _ ->
                uploadToProduct(product, primaryCheck.isChecked)
            }
            .showWithBoxedButtons()
    }

    private fun uploadToProduct(product: PosProduct, makePrimary: Boolean) {
        val jpeg = finalJpeg ?: return
        val productId = product.id ?: return toast(getString(R.string.product_frame_product_without_id))
        val token = configStore.getAccessToken()
        if (token.isNullOrBlank()) return toast(getString(R.string.pos_login_required))
        val baseUrl = configStore.getBaseUrl()

        setBusy(true)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                // Remember the existing photo ids so the uploaded photo can be identified afterwards.
                val before = when (val current = posApiClient.getProductById(baseUrl, token, productId)) {
                    is PosApiResult.Success -> current.value
                    else -> return@launch handleUploadFailure(current)
                }
                val beforeIds = before.photos.mapNotNull { it.id }.toSet()
                val upload = PosPhotoUpload(
                    bytes = jpeg,
                    mediaType = JPEG_MIME,
                    fileName = PosPhotoRules.normalizedFileName("bingkai-${product.sku}", JPEG_MIME)
                )
                val after = when (val uploaded = posApiClient.uploadProductPhoto(baseUrl, token, productId, upload)) {
                    is PosApiResult.Success -> uploaded.value
                    else -> return@launch handleUploadFailure(uploaded)
                }
                if (!makePrimary) return@launch toast(getString(R.string.product_frame_uploaded, product.nama))

                val newPhotoId = ProductFrameRules.newPhotoId(beforeIds, after.photos)
                    ?: return@launch toast(
                        getString(
                            R.string.product_frame_primary_failed,
                            product.nama,
                            getString(R.string.product_frame_primary_not_found)
                        )
                    )
                when (val primary = posApiClient.setPrimaryProductPhoto(baseUrl, token, productId, newPhotoId)) {
                    is PosApiResult.Success -> toast(getString(R.string.product_frame_uploaded_primary, product.nama))
                    PosApiResult.SessionExpired -> {
                        configStore.clearSession()
                        toast(
                            getString(
                                R.string.product_frame_primary_failed,
                                product.nama,
                                getString(R.string.pos_session_expired)
                            )
                        )
                    }
                    PosApiResult.NotFound -> toast(
                        getString(
                            R.string.product_frame_primary_failed,
                            product.nama,
                            getString(R.string.product_not_found)
                        )
                    )
                    is PosApiResult.Failure -> toast(
                        getString(R.string.product_frame_primary_failed, product.nama, primary.message)
                    )
                }
            } finally {
                setBusy(false)
            }
        }
    }

    private fun handleUploadFailure(result: PosApiResult<*>) {
        when (result) {
            PosApiResult.SessionExpired -> {
                configStore.clearSession()
                toast(getString(R.string.pos_session_expired))
            }
            PosApiResult.NotFound -> toast(getString(R.string.product_not_found))
            is PosApiResult.Failure -> toast(result.message)
            is PosApiResult.Success -> Unit
        }
    }

    private fun toast(message: String) {
        if (!isAdded) return
        Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
    }

    // ─── UI state ─────────────────────────────────────────────────────────

    private fun setBusy(value: Boolean) {
        busy = value
        updateUi()
    }

    private fun updateUi() {
        if (view == null) return
        val hasPhoto = photo != null
        val working = busy || loading
        progress.visibility = if (working) View.VISIBLE else View.GONE
        emptyPanel.visibility = if (!hasPhoto && !loading) View.VISIBLE else View.GONE
        if (!hasPhoto) preview.setImageDrawable(null)
        editPanel.visibility = if (finished) View.GONE else View.VISIBLE
        donePanel.visibility = if (finished) View.VISIBLE else View.GONE
        footerLayout.isEnabled = hasPhoto && !finished && !working
        pickButton.isEnabled = !working
        changeButton.isEnabled = !working
        finishButton.isEnabled = hasPhoto && !working
        saveProductButton.isEnabled = finalJpeg != null && !working
        downloadButton.isEnabled = finalJpeg != null && !working
        editAgainButton.isEnabled = !working
        backButton.isEnabled = !busy
    }

    private fun outputFileName(): String =
        "bingkai-lithia-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.jpg"

    private companion object {
        const val JPEG_MIME = "image/jpeg"
        const val STATE_PHOTO_URI = "product_frame_photo_uri"
        const val STATE_FINISHED = "product_frame_finished"
        const val RENDER_DEBOUNCE_MS = 150L
        const val SEARCH_DEBOUNCE_MS = 300L
        const val SEARCH_LIMIT = 20
    }
}

private class ProductFrameTargetAdapter(
    private val onClick: (PosProduct) -> Unit
) : RecyclerView.Adapter<ProductFrameTargetAdapter.Holder>() {
    private var items: List<PosProduct> = emptyList()

    fun submit(products: List<PosProduct>) {
        items = products
        @Suppress("NotifyDataSetChanged")
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_product_frame_target, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])

    override fun getItemCount(): Int = items.size

    inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val name: TextView = view.findViewById(R.id.tv_product_frame_target_name)
        private val meta: TextView = view.findViewById(R.id.tv_product_frame_target_meta)

        fun bind(product: PosProduct) {
            name.text = product.nama
            meta.text = itemView.context.getString(
                R.string.product_frame_target_meta,
                product.sku,
                product.stok,
                product.satuan
            )
            itemView.setOnClickListener { onClick(product) }
        }
    }
}
