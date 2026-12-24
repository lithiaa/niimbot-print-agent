package com.niimbot.printagent.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.util.Size
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.View
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.niimbot.printagent.R
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/**
 * In-app camera for product photos. Compared with the phone's camera app it shoots at the best
 * quality setting, offers the phone's HDR / Night / Auto processing where the maker provides it
 * (CameraX Extensions), focuses where the user taps, zooms by pinching, and shows the square
 * that is kept when the photo is cropped for the POS.
 *
 * Start it with [ProductPhotoCamera.Capture]; the JPEG is written to the Uri in the intent data.
 */
class ProductPhotoCaptureActivity : AppCompatActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var guideView: PhotoSquareGuideView
    private lateinit var focusRing: View
    private lateinit var flashButton: MaterialButton
    private lateinit var shutter: ImageButton
    private lateinit var progress: ProgressBar
    private lateinit var modeChips: ChipGroup
    private lateinit var hintView: TextView
    private lateinit var errorView: TextView

    private var outputUri: Uri? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var availableModes: List<Int> = listOf(ExtensionMode.NONE)
    private var mode = ExtensionMode.NONE
    private var flashMode = ImageCapture.FLASH_MODE_AUTO
    private var capturing = false

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startCamera()
        } else {
            Toast.makeText(this, R.string.photo_capture_permission_denied, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    /** Fallback to the phone's camera app, writing into the same Uri. */
    private val systemCamera = registerForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        if (taken) {
            setResult(RESULT_OK)
            finish()
        } else {
            bindCamera()
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppAppearance.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_product_photo_capture)
        outputUri = intent.data
        if (outputUri == null) {
            finish()
            return
        }
        previewView = findViewById(R.id.preview_photo_capture)
        guideView = findViewById(R.id.guide_photo_capture)
        focusRing = findViewById(R.id.focus_ring_photo_capture)
        flashButton = findViewById(R.id.btn_photo_capture_flash)
        shutter = findViewById(R.id.btn_photo_capture_shutter)
        progress = findViewById(R.id.progress_photo_capture)
        modeChips = findViewById(R.id.chips_photo_capture_mode)
        hintView = findViewById(R.id.tv_photo_capture_hint)
        errorView = findViewById(R.id.tv_photo_capture_error)

        val prefs = preferences()
        flashMode = prefs.getInt(KEY_FLASH, ImageCapture.FLASH_MODE_AUTO)
        renderFlash()
        findViewById<View>(R.id.btn_photo_capture_close).setOnClickListener { finish() }
        findViewById<View>(R.id.btn_photo_capture_system).setOnClickListener { openSystemCamera() }
        flashButton.setOnClickListener { cycleFlash() }
        shutter.setOnClickListener { takePhoto() }
        guideView.addOnLayoutChangeListener { view, left, top, right, bottom, _, _, _, _ ->
            // Upright phones see the 4:3 frame as 3:4.
            guideView.frameAspect = if (bottom - top >= right - left) 3f / 4f else 4f / 3f
            view.invalidate()
        }
        setupGestures()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun preferences() = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = runCatching { providerFuture.get() }.getOrElse {
                showError()
                return@addListener
            }
            cameraProvider = provider
            val managerFuture = ExtensionsManager.getInstanceAsync(this, provider)
            managerFuture.addListener({
                extensionsManager = runCatching { managerFuture.get() }.getOrNull()
                availableModes = listOf(ExtensionMode.NONE) + EXTENSION_MODES.filter { extension ->
                    runCatching {
                        extensionsManager?.isExtensionAvailable(CameraSelector.DEFAULT_BACK_CAMERA, extension) == true
                    }.getOrDefault(false)
                }
                val saved = preferences().getInt(KEY_MODE, Int.MIN_VALUE)
                mode = when {
                    saved in availableModes -> saved
                    ExtensionMode.AUTO in availableModes -> ExtensionMode.AUTO
                    ExtensionMode.HDR in availableModes -> ExtensionMode.HDR
                    else -> ExtensionMode.NONE
                }
                renderModes()
                bindCamera()
            }, ContextCompat.getMainExecutor(this))
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindCamera() {
        val provider = cameraProvider ?: return
        // About 12 MP: enough for the 2048 px square product photo, and on high-megapixel sensors the
        // binned 12 MP image is usually sharper and less noisy than the full resolution.
        val photoResolution = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(Size(4000, 3000), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
            )
            .build()
        val previewResolution = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .build()
        val rotation = previewView.display?.rotation ?: Surface.ROTATION_0
        val preview = Preview.Builder().setResolutionSelector(previewResolution).build()
        preview.setSurfaceProvider(previewView.surfaceProvider)
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setJpegQuality(JPEG_QUALITY)
            .setFlashMode(flashMode)
            .setResolutionSelector(photoResolution)
            .setTargetRotation(rotation)
            .build()

        val selector = extensionsManager
            ?.takeIf { mode != ExtensionMode.NONE }
            ?.let { manager ->
                runCatching { manager.getExtensionEnabledCameraSelector(CameraSelector.DEFAULT_BACK_CAMERA, mode) }.getOrNull()
            }
            ?: CameraSelector.DEFAULT_BACK_CAMERA
        provider.unbindAll()
        val bound = runCatching { provider.bindToLifecycle(this, selector, preview, capture) }
        bound.onSuccess { boundCamera ->
            camera = boundCamera
            imageCapture = capture
            errorView.visibility = View.GONE
            shutter.isEnabled = true
            flashButton.visibility = if (boundCamera.cameraInfo.hasFlashUnit()) View.VISIBLE else View.GONE
        }.onFailure { error ->
            Log.w(TAG, "Camera bind failed in mode $mode", error)
            if (mode != ExtensionMode.NONE) {
                // Some makers list an extension that then fails to start; fall back to normal.
                mode = ExtensionMode.NONE
                availableModes = listOf(ExtensionMode.NONE)
                renderModes()
                bindCamera()
            } else {
                showError()
            }
        }
    }

    private fun renderModes() {
        modeChips.setOnCheckedStateChangeListener(null)
        modeChips.removeAllViews()
        modeChips.visibility = if (availableModes.size > 1) View.VISIBLE else View.GONE
        for (extension in availableModes) {
            modeChips.addView(Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId()
                tag = extension
                text = getString(modeLabel(extension))
                isCheckable = true
                isCheckedIconVisible = false
                isChecked = extension == mode
                chipBackgroundColor = ContextCompat.getColorStateList(context, R.color.price_list_chip_background)
                setTextColor(ContextCompat.getColorStateList(context, R.color.price_list_chip_text))
            })
        }
        modeChips.setOnCheckedStateChangeListener { group, checkedIds ->
            val selected = checkedIds.firstOrNull()?.let { group.findViewById<Chip>(it)?.tag as? Int } ?: return@setOnCheckedStateChangeListener
            if (selected != mode && !capturing) {
                mode = selected
                preferences().edit().putInt(KEY_MODE, mode).apply()
                renderHint()
                bindCamera()
            }
        }
        renderHint()
    }

    private fun renderHint() {
        hintView.text = getString(
            when (mode) {
                ExtensionMode.AUTO -> R.string.photo_capture_hint_auto
                ExtensionMode.HDR -> R.string.photo_capture_hint_hdr
                ExtensionMode.NIGHT -> R.string.photo_capture_hint_night
                else -> R.string.photo_capture_hint_normal
            }
        )
    }

    private fun modeLabel(extension: Int): Int = when (extension) {
        ExtensionMode.AUTO -> R.string.photo_capture_mode_auto
        ExtensionMode.HDR -> R.string.photo_capture_mode_hdr
        ExtensionMode.NIGHT -> R.string.photo_capture_mode_night
        else -> R.string.photo_capture_mode_normal
    }

    private fun cycleFlash() {
        flashMode = when (flashMode) {
            ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
            ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_OFF
            else -> ImageCapture.FLASH_MODE_AUTO
        }
        preferences().edit().putInt(KEY_FLASH, flashMode).apply()
        imageCapture?.flashMode = flashMode
        renderFlash()
    }

    private fun renderFlash() {
        flashButton.text = getString(
            when (flashMode) {
                ImageCapture.FLASH_MODE_ON -> R.string.photo_capture_flash_on
                ImageCapture.FLASH_MODE_OFF -> R.string.photo_capture_flash_off
                else -> R.string.photo_capture_flash_auto
            }
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val activeCamera = camera ?: return false
                val zoom = activeCamera.cameraInfo.zoomState.value ?: return false
                val ratio = (zoom.zoomRatio * detector.scaleFactor).coerceIn(zoom.minZoomRatio, zoom.maxZoomRatio)
                activeCamera.cameraControl.setZoomRatio(ratio)
                return true
            }
        })
        val tapDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(event: MotionEvent): Boolean {
                focusAt(event.x, event.y)
                return true
            }
        })
        previewView.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            if (!scaleDetector.isInProgress) tapDetector.onTouchEvent(event)
            true
        }
    }

    private fun focusAt(x: Float, y: Float) {
        val activeCamera = camera ?: return
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(4, TimeUnit.SECONDS)
            .build()
        runCatching { activeCamera.cameraControl.startFocusAndMetering(action) }
        focusRing.animate().cancel()
        focusRing.x = x - focusRing.width / 2f
        focusRing.y = y - focusRing.height / 2f
        focusRing.alpha = 1f
        focusRing.scaleX = 1.3f
        focusRing.scaleY = 1.3f
        focusRing.animate().scaleX(1f).scaleY(1f).setDuration(200).withEndAction {
            focusRing.animate().alpha(0f).setStartDelay(700).setDuration(300)
        }
    }

    private fun takePhoto() {
        val capture = imageCapture ?: return
        val uri = outputUri ?: return
        if (capturing) return
        val stream: OutputStream = runCatching { contentResolver.openOutputStream(uri, "w") }.getOrNull() ?: run {
            Toast.makeText(this, R.string.photo_capture_failed, Toast.LENGTH_LONG).show()
            return
        }
        setCapturing(true)
        capture.targetRotation = previewView.display?.rotation ?: capture.targetRotation
        val options = ImageCapture.OutputFileOptions.Builder(stream).build()
        capture.takePicture(options, ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                runCatching { stream.close() }
                setResult(RESULT_OK)
                finish()
            }

            override fun onError(exception: ImageCaptureException) {
                runCatching { stream.close() }
                Log.w(TAG, "Capture failed", exception)
                setCapturing(false)
                Toast.makeText(this@ProductPhotoCaptureActivity, R.string.photo_capture_failed, Toast.LENGTH_LONG).show()
            }
        })
    }

    private fun setCapturing(active: Boolean) {
        capturing = active
        shutter.isEnabled = !active
        progress.visibility = if (active) View.VISIBLE else View.GONE
        for (index in 0 until modeChips.childCount) modeChips.getChildAt(index).isEnabled = !active
        flashButton.isEnabled = !active
    }

    private fun showError() {
        shutter.isEnabled = false
        errorView.setText(R.string.photo_capture_unavailable)
        errorView.visibility = View.VISIBLE
    }

    private fun openSystemCamera() {
        val uri = outputUri ?: return
        if (capturing) return
        cameraProvider?.unbindAll()
        runCatching { systemCamera.launch(uri) }.onFailure {
            Toast.makeText(this, R.string.product_photo_camera_unavailable, Toast.LENGTH_LONG).show()
            bindCamera()
        }
    }

    private companion object {
        const val TAG = "ProductPhotoCapture"
        const val PREFS_NAME = "product_photo_camera"
        const val KEY_MODE = "extension_mode"
        const val KEY_FLASH = "flash_mode"
        const val JPEG_QUALITY = 95
        /** Offered in this order when the phone supports them. */
        val EXTENSION_MODES = listOf(ExtensionMode.AUTO, ExtensionMode.HDR, ExtensionMode.NIGHT)
    }
}
