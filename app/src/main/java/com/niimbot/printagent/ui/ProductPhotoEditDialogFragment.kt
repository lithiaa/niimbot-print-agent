package com.niimbot.printagent.ui

import android.app.Dialog
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.niimbot.printagent.R
import com.niimbot.printagent.pos.IntegrationConfigStore
import com.niimbot.printagent.pos.PosApiClient
import com.niimbot.printagent.pos.PosApiResult
import com.niimbot.printagent.pos.PosPhotoUpload
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen photo editor: rotate, mirror, straighten, crop, brightness, contrast and color.
 *
 * Opened with [forPosPhoto] it saves straight to the POS, replacing the photo or adding a new one,
 * and reports [SAVED_RESULT_KEY]. Opened with [forForm] it only hands the edited file back through
 * [EDITED_RESULT_KEY]; the product form uploads it together with its other changes.
 */
@AndroidEntryPoint
class ProductPhotoEditDialogFragment : DialogFragment() {
    @Inject lateinit var configStore: IntegrationConfigStore
    @Inject lateinit var posApiClient: PosApiClient

    private enum class Adjustment(val label: Int, val limit: Int) {
        STRAIGHTEN(R.string.photo_edit_straighten, PhotoEditState.MAX_STRAIGHTEN.toInt()),
        BRIGHTNESS(R.string.photo_edit_brightness, PhotoEditState.MAX_TONE),
        CONTRAST(R.string.photo_edit_contrast, PhotoEditState.MAX_TONE),
        SATURATION(R.string.photo_edit_saturation, PhotoEditState.MAX_TONE)
    }

    private lateinit var photoView: PhotoEditView
    private lateinit var hint: View
    private lateinit var slider: Slider
    private lateinit var valueText: TextView
    private lateinit var resetButton: MaterialButton
    private lateinit var saveButton: MaterialButton
    private lateinit var busy: View
    private lateinit var busyText: TextView
    private lateinit var error: View
    private lateinit var controls: List<View>

    private var adjustment = Adjustment.STRAIGHTEN
    private var restoredState: PhotoEditState? = null
    private var saving = false
    private var shownOrientation = Configuration.ORIENTATION_UNDEFINED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_FRAME, R.style.Theme_LithiaLabelPrinter_Camera)
        savedInstanceState?.let { saved ->
            adjustment = Adjustment.entries[saved.getInt(STATE_ADJUSTMENT)]
            restoredState = saved.getFloatArray(STATE_EDIT)?.let(::stateFromArray)
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        object : Dialog(requireContext(), theme) {
            @Deprecated("Deprecated in Java")
            override fun onBackPressed() = requestClose()
        }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        // The frame stays while its content is swapped for the other orientation's layout.
        FrameLayout(requireContext()).also { inflater.inflate(R.layout.dialog_photo_edit, it) }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bindContent(view)
        setBusy(R.string.photo_edit_loading)
        loadPhoto()
    }

    /** Swaps to the layout for the new orientation; the photo, edits and running work are kept. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val root = view as? ViewGroup ?: return
        if (newConfig.orientation == shownOrientation) return
        val oldPhotoView = photoView
        val hintVisibility = hint.visibility
        val errorVisibility = error.visibility
        val busyVisibility = busy.visibility
        val busyMessage = busyText.text
        root.removeAllViews()
        layoutInflater.inflate(R.layout.dialog_photo_edit, root)
        bindContent(root)
        photoView.photo = oldPhotoView.photo
        photoView.state = oldPhotoView.state
        hint.visibility = hintVisibility
        error.visibility = errorVisibility
        busy.visibility = busyVisibility
        busyText.text = busyMessage
        renderControls()
    }

    private fun bindContent(view: View) {
        shownOrientation = resources.configuration.orientation
        photoView = view.findViewById(R.id.photo_edit_view)
        hint = view.findViewById(R.id.tv_photo_edit_hint)
        slider = view.findViewById(R.id.slider_photo_edit)
        valueText = view.findViewById(R.id.tv_photo_edit_value)
        resetButton = view.findViewById(R.id.btn_photo_edit_reset)
        saveButton = view.findViewById(R.id.btn_photo_edit_save)
        busy = view.findViewById(R.id.layout_photo_edit_busy)
        busyText = view.findViewById(R.id.tv_photo_edit_busy)
        error = view.findViewById(R.id.tv_photo_edit_error)
        val rotateLeft = view.findViewById<View>(R.id.btn_photo_edit_rotate_left)
        val rotateRight = view.findViewById<View>(R.id.btn_photo_edit_rotate_right)
        val mirror = view.findViewById<View>(R.id.btn_photo_edit_mirror)
        val chips = view.findViewById<ChipGroup>(R.id.chips_photo_edit_adjust)
        bindAdjustmentChips(chips)
        controls = listOf(rotateLeft, rotateRight, mirror, slider, photoView) +
            (0 until chips.childCount).map(chips::getChildAt)

        view.findViewById<View>(R.id.btn_photo_edit_close).setOnClickListener { requestClose() }
        rotateLeft.setOnClickListener { edit { it.rotatedLeft() } }
        rotateRight.setOnClickListener { edit { it.rotatedRight() } }
        mirror.setOnClickListener { edit { it.mirroredHorizontally() } }
        resetButton.setOnClickListener { edit { PhotoEditState() } }
        saveButton.setOnClickListener { save() }
        slider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) applySlider(value.roundToInt())
        }
        photoView.onGesture = {
            hint.visibility = View.GONE
            renderControls()
        }
    }

    private fun loadPhoto() {
        val args = requireArguments()
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val path = args.getString(ARG_FILE)
            val bytes = if (path != null) {
                withContext(Dispatchers.IO) { ProductPhotoEditing.readTemp(appContext, path) }
            } else {
                val result = posApiClient.downloadProductPhoto(configStore.getBaseUrl(), args.getString(ARG_REFERENCE))
                (result as? PosApiResult.Success)?.value
            }
            val bitmap = bytes?.let { withContext(Dispatchers.Default) { ProductPhotoEditing.decode(it) } }
            if (bitmap == null) {
                busy.visibility = View.GONE
                error.visibility = View.VISIBLE
                return@launch
            }
            photoView.photo = bitmap
            photoView.state = restoredState ?: PhotoEditState()
            hint.visibility = if (photoView.state.isChanged) View.GONE else View.VISIBLE
            setBusy(null)
        }
    }

    private fun bindAdjustmentChips(group: ChipGroup) {
        val context = requireContext()
        Adjustment.entries.forEach { item ->
            group.addView(Chip(context, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId()
                setText(item.label)
                isCheckable = true
                isCheckedIconVisible = false
                chipBackgroundColor = ContextCompat.getColorStateList(context, R.color.price_list_chip_background)
                setTextColor(ContextCompat.getColorStateList(context, R.color.price_list_chip_text))
                chipStrokeWidth = resources.displayMetrics.density
                chipStrokeColor = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.list_border))
                isChecked = item == adjustment
                setOnClickListener {
                    adjustment = item
                    renderControls()
                }
            })
        }
    }

    private fun edit(change: (PhotoEditState) -> PhotoEditState) {
        photoView.state = change(photoView.state)
        renderControls()
    }

    private fun applySlider(value: Int) = edit { state ->
        when (adjustment) {
            Adjustment.STRAIGHTEN -> state.copy(straighten = value.toFloat())
            Adjustment.BRIGHTNESS -> state.copy(brightness = value)
            Adjustment.CONTRAST -> state.copy(contrast = value)
            Adjustment.SATURATION -> state.copy(saturation = value)
        }
    }

    private fun renderControls() {
        val state = photoView.state
        val value = when (adjustment) {
            Adjustment.STRAIGHTEN -> state.straighten.roundToInt()
            Adjustment.BRIGHTNESS -> state.brightness
            Adjustment.CONTRAST -> state.contrast
            Adjustment.SATURATION -> state.saturation
        }
        // The slider refuses a value outside its range, so return to the shared 0 between ranges.
        val limit = adjustment.limit.toFloat()
        if (slider.valueTo != limit) {
            slider.value = 0f
            slider.valueFrom = -limit
            slider.valueTo = limit
        }
        if (slider.value.roundToInt() != value) slider.value = value.toFloat()
        slider.contentDescription = getString(adjustment.label)
        valueText.text = if (adjustment == Adjustment.STRAIGHTEN) {
            getString(R.string.photo_edit_degrees, value)
        } else {
            value.toString()
        }
        val ready = busy.visibility != View.VISIBLE && photoView.photo != null
        controls.forEach { it.isEnabled = ready }
        resetButton.isEnabled = ready && state.isChanged
        saveButton.isEnabled = ready && state.isChanged
    }

    /** Blocks the controls behind [message], or releases them when it is null. */
    private fun setBusy(message: Int?) {
        busy.visibility = if (message == null) View.GONE else View.VISIBLE
        message?.let(busyText::setText)
        renderControls()
    }

    private fun save() {
        if (requireArguments().getString(ARG_FORM_KEY) != null) {
            returnToForm()
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.photo_edit_save_title)
            .setMessage(R.string.photo_edit_save_message)
            .setPositiveButton(R.string.photo_edit_replace) { _, _ -> saveToPos(replace = true) }
            .setNegativeButton(R.string.photo_edit_save_as_new) { _, _ -> saveToPos(replace = false) }
            .setNeutralButton(R.string.cancel, null)
            .showWithBoxedButtons()
    }

    private suspend fun export(): PosPhotoUpload? {
        val bitmap = photoView.photo ?: return null
        val state = photoView.state
        return withContext(Dispatchers.Default) { ProductPhotoEditing.export(bitmap, state) }
    }

    private fun returnToForm() {
        val appContext = requireContext().applicationContext
        setBusy(R.string.photo_edit_processing)
        viewLifecycleOwner.lifecycleScope.launch {
            val file = export()?.let { upload ->
                withContext(Dispatchers.IO) { runCatching { ProductPhotoEditing.writeTemp(appContext, upload.bytes) }.getOrNull() }
            }
            if (file == null) {
                setBusy(null)
                toast(getString(R.string.photo_edit_export_failed))
                return@launch
            }
            parentFragmentManager.setFragmentResult(EDITED_RESULT_KEY, Bundle().apply {
                putString(RESULT_FORM_KEY, requireArguments().getString(ARG_FORM_KEY))
                putString(RESULT_FILE, file.path)
            })
            dismissAllowingStateLoss()
        }
    }

    private fun saveToPos(replace: Boolean) {
        val accessToken = configStore.getAccessToken()
        if (accessToken.isNullOrBlank()) {
            toast(getString(R.string.pos_login_required))
            return
        }
        val productId = requireArguments().getLong(ARG_PRODUCT_ID)
        val photoId = requireArguments().getLong(ARG_PHOTO_ID)
        val baseUrl = configStore.getBaseUrl()
        saving = true
        setBusy(R.string.photo_edit_processing)
        viewLifecycleOwner.lifecycleScope.launch {
            val upload = export()
            if (upload == null) {
                saveFailed(getString(R.string.photo_edit_export_failed))
                return@launch
            }
            busyText.setText(R.string.photo_edit_uploading)
            // Finish the upload-then-delete sequence even if the screen is rotated or closed.
            val result: PosApiResult<Int> = withContext(NonCancellable) {
                if (replace) {
                    posApiClient.replaceProductPhoto(baseUrl, accessToken, productId, photoId, upload).mapSuccess {
                        if (it.oldPhotoRemoved) R.string.photo_edit_replaced else R.string.photo_edit_old_kept
                    }
                } else {
                    posApiClient.uploadProductPhoto(baseUrl, accessToken, productId, upload)
                        .mapSuccess { R.string.photo_edit_added }
                }
            }
            if (!isAdded) return@launch
            when (result) {
                is PosApiResult.Success -> {
                    toast(getString(result.value))
                    parentFragmentManager.setFragmentResult(SAVED_RESULT_KEY, Bundle.EMPTY)
                    dismissAllowingStateLoss()
                }
                PosApiResult.NotFound ->
                    saveFailed(getString(R.string.photo_edit_save_failed, getString(R.string.product_not_found)))
                PosApiResult.SessionExpired -> {
                    configStore.clearSession()
                    saveFailed(getString(R.string.photo_edit_save_failed, getString(R.string.pos_session_expired)))
                }
                is PosApiResult.Failure -> saveFailed(getString(R.string.photo_edit_save_failed, result.message))
            }
        }
    }

    /** Keeps the editor open with the edits intact, so saving can be tried again. */
    private fun saveFailed(message: String) {
        saving = false
        setBusy(null)
        toast(message)
    }

    private fun <T> PosApiResult<T>.mapSuccess(transform: (T) -> Int): PosApiResult<Int> = when (this) {
        is PosApiResult.Success -> PosApiResult.Success(transform(value))
        PosApiResult.NotFound -> PosApiResult.NotFound
        PosApiResult.SessionExpired -> PosApiResult.SessionExpired
        is PosApiResult.Failure -> this
    }

    private fun requestClose() {
        if (saving) return
        if (!photoView.state.isChanged) {
            dismiss()
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.photo_edit_discard_title)
            .setMessage(R.string.photo_edit_discard_message)
            .setNegativeButton(R.string.photo_edit_keep_editing, null)
            .setPositiveButton(R.string.photo_edit_discard) { _, _ -> dismiss() }
            .showWithBoxedButtons(destructive = true)
    }

    private fun toast(message: String) =
        Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ADJUSTMENT, adjustment.ordinal)
        // While the photo is still loading, keep what an earlier instance had.
        val state = if (view != null && photoView.photo != null) photoView.state else restoredState
        state?.let { outState.putFloatArray(STATE_EDIT, stateToArray(it)) }
    }

    override fun onDestroy() {
        if (isRemoving || activity?.isFinishing == true) {
            ProductPhotoEditing.deleteTemp(requireContext(), arguments?.getString(ARG_FILE))
        }
        super.onDestroy()
    }

    private fun stateToArray(state: PhotoEditState) = floatArrayOf(
        state.quarterTurns.toFloat(), if (state.mirrored) 1f else 0f, state.straighten, state.zoom,
        state.offsetX, state.offsetY,
        state.brightness.toFloat(), state.contrast.toFloat(), state.saturation.toFloat()
    )

    private fun stateFromArray(values: FloatArray) = PhotoEditState(
        quarterTurns = values[0].toInt(),
        mirrored = values[1] == 1f,
        straighten = values[2],
        zoom = values[3],
        offsetX = values[4],
        offsetY = values[5],
        brightness = values[6].toInt(),
        contrast = values[7].toInt(),
        saturation = values[8].toInt()
    )

    companion object {
        const val TAG = "product_photo_edit"

        /** The POS photos changed; reload the product. */
        const val SAVED_RESULT_KEY = "product_photo_edit_saved"

        /** A form photo was edited: [RESULT_FORM_KEY] names it, [RESULT_FILE] is the new JPEG. */
        const val EDITED_RESULT_KEY = "product_photo_edit_result"
        const val RESULT_FORM_KEY = "form_key"
        const val RESULT_FILE = "file"

        private const val ARG_REFERENCE = "photo_reference"
        private const val ARG_FILE = "photo_file"
        private const val ARG_FORM_KEY = "form_key"
        private const val ARG_PRODUCT_ID = "product_id"
        private const val ARG_PHOTO_ID = "photo_id"
        private const val STATE_ADJUSTMENT = "adjustment"
        private const val STATE_EDIT = "edit"

        fun forPosPhoto(reference: String, productId: Long, photoId: Long) = create {
            putString(ARG_REFERENCE, reference)
            putLong(ARG_PRODUCT_ID, productId)
            putLong(ARG_PHOTO_ID, photoId)
        }

        /** Edits either a stored photo ([reference]) or one written by [ProductPhotoEditing.writeTemp]. */
        fun forForm(formKey: String, reference: String? = null, file: String? = null) = create {
            putString(ARG_FORM_KEY, formKey)
            putString(ARG_REFERENCE, reference)
            putString(ARG_FILE, file)
        }

        private fun create(fill: Bundle.() -> Unit) =
            ProductPhotoEditDialogFragment().apply { arguments = Bundle().apply(fill) }
    }
}
