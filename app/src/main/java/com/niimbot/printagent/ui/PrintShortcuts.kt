package com.niimbot.printagent.ui

import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import com.niimbot.printagent.R
import com.niimbot.printagent.label.BuyerNoticeLabelGenerator
import com.niimbot.printagent.label.PaperSize
import com.niimbot.printagent.label.ShippingLabelPdf
import com.niimbot.printagent.label.ShippingLabelPdfDocument
import com.niimbot.printagent.service.PrintForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The buyer-notice label and PDF receipt printing shortcuts. Each opens a preview first, so they
 * work while the printer is disconnected; only the final print button needs a printer.
 *
 * Create it while the fragment is being constructed, because it registers the PDF picker.
 */
class PrintShortcuts(
    private val fragment: Fragment,
    private val isPrinterConnected: () -> Boolean
) {
    private var readingPdf = false

    private val openPdf = fragment.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(::preparePdfPreview)
    }

    private fun preferences() =
        fragment.requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** The paper size used last time; the receipt standard 100 × 150 mm until one is picked. */
    private var savedPaper: PaperSize
        get() = ShippingLabelPdf.parsePaperSize(preferences().getString(KEY_PAPER, null))
        set(value) = preferences().edit().putString(KEY_PAPER, value.id).apply()

    fun pickPdf() {
        if (!readingPdf) openPdf.launch(arrayOf("application/pdf"))
    }

    fun showBuyerNoticePreview() {
        val context = fragment.requireContext()
        val preview = BuyerNoticeLabelGenerator.generate(
            BitmapFactory.decodeResource(fragment.resources, R.drawable.lithia_project_logo)
        )
        val confirmationView = fragment.layoutInflater.inflate(R.layout.dialog_print_confirmation, null)
        confirmationView.findViewById<ImageView>(R.id.iv_confirm_print_preview).apply {
            setImageBitmap(preview)
            contentDescription = context.getString(R.string.buyer_notice_preview_description)
        }
        confirmationView.findViewById<TextView>(R.id.tv_confirm_print_details).text =
            context.getString(R.string.buyer_notice_print_details)

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.buyer_notice_preview_title)
            .setView(confirmationView)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.confirm_and_print) { _, _ -> enqueueBuyerNotice() }
            .showWithBoxedButtons()
    }

    private fun enqueueBuyerNotice() {
        val context = fragment.requireContext()
        val intent = Intent(context, PrintForegroundService::class.java).apply {
            action = PrintForegroundService.ACTION_PRINT_BUYER_NOTICE
        }
        ContextCompat.startForegroundService(context, intent)
    }

    private fun preparePdfPreview(uri: Uri) {
        val context = fragment.requireContext()
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        readingPdf = true
        Toast.makeText(context, R.string.pdf_receipt_reading, Toast.LENGTH_SHORT).show()
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            val resolver = context.contentResolver
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val name = pdfDisplayName(uri)
                    val paper = savedPaper
                    ShippingLabelPdfDocument.open(resolver, uri).use { document ->
                        PdfPreview(
                            uri = uri,
                            displayName = name,
                            pageCount = document.pageCount,
                            paper = paper,
                            firstPage = document.renderPage(0, ShippingLabelPdf.PREVIEW_DPI, paper)
                        )
                    }
                }
            }
            readingPdf = false
            result.onSuccess(::showPdfPreview).onFailure { error ->
                val detail = error.message ?: context.getString(R.string.unknown_error)
                Toast.makeText(
                    context,
                    context.getString(R.string.pdf_receipt_invalid, detail),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun pdfDisplayName(uri: Uri): String {
        val resolver = fragment.requireContext().contentResolver
        return resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: uri.lastPathSegment ?: "resi.pdf"
    }

    private fun showPdfPreview(initial: PdfPreview) {
        var pdf = initial
        val context = fragment.requireContext()
        val inflater = fragment.layoutInflater
        val confirmationView = inflater.inflate(R.layout.dialog_print_confirmation, null)
        val contentView = confirmationView.findViewById<ViewGroup>(R.id.layout_confirm_print_content)
        // A shorter preview on small screens keeps the number of copies visible without scrolling.
        val previewFrame = confirmationView.findViewById<View>(R.id.frame_confirm_print_preview)
        val fullPreviewHeight = previewFrame.layoutParams.height
        fun fitPreview() {
            val screenHeight = fragment.resources.displayMetrics.heightPixels
            previewFrame.layoutParams = previewFrame.layoutParams.apply {
                height = minOf(fullPreviewHeight, (screenHeight * PDF_PREVIEW_SCREEN_SHARE).toInt())
            }
        }
        fitPreview()
        // The dialog stays open when the device is rotated, so the preview must be fitted again.
        val activity = fragment.requireActivity()
        val onRotated = Consumer<Configuration> { fitPreview() }
        activity.addOnConfigurationChangedListener(onRotated)
        val previewImage = confirmationView.findViewById<ImageView>(R.id.iv_confirm_print_preview).apply {
            setImageBitmap(pdf.firstPage)
            contentDescription = context.getString(R.string.pdf_receipt_preview_description)
        }
        val details = confirmationView.findViewById<TextView>(R.id.tv_confirm_print_details)
        fun renderDetails() {
            details.text = context.getString(R.string.pdf_receipt_details, pdf.displayName, pdf.pageCount, pdf.paper.label)
        }
        renderDetails()

        var dismissed = false
        var renderJob: kotlinx.coroutines.Job? = null
        /** Redraws the first page for [paper] and remembers the choice for next time. */
        fun usePaper(paper: PaperSize) {
            if (paper == pdf.paper) return
            savedPaper = paper
            renderJob?.cancel()
            renderJob = fragment.viewLifecycleOwner.lifecycleScope.launch {
                val page = runCatching {
                    withContext(Dispatchers.IO) {
                        ShippingLabelPdfDocument.open(context.contentResolver, pdf.uri).use {
                            it.renderPage(0, ShippingLabelPdf.PREVIEW_DPI, paper)
                        }
                    }
                }.getOrElse { error ->
                    Toast.makeText(
                        context,
                        context.getString(R.string.pdf_receipt_invalid, error.message ?: context.getString(R.string.unknown_error)),
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                if (dismissed) {
                    page.recycle()
                    return@launch
                }
                val old = pdf.firstPage
                pdf = pdf.copy(paper = paper, firstPage = page)
                previewImage.setImageBitmap(page)
                old.recycle()
                renderDetails()
            }
        }

        val copiesView = inflater.inflate(R.layout.view_pdf_print_copies, contentView, false)
        // Right below the preview, above the file details, so it is the first thing to adjust.
        contentView.addView(copiesView, contentView.indexOfChild(details))
        val paperView = inflater.inflate(R.layout.view_pdf_paper_size, contentView, false)
        contentView.addView(paperView)
        bindPaperChips(paperView.findViewById(R.id.chips_pdf_paper_size), pdf.paper, ::usePaper)

        val copiesInput = copiesView.findViewById<EditText>(R.id.et_pdf_copies)
        val copiesMinus = copiesView.findViewById<View>(R.id.btn_pdf_copies_minus)
        val copiesPlus = copiesView.findViewById<View>(R.id.btn_pdf_copies_plus)
        val copiesTotal = copiesView.findViewById<TextView>(R.id.tv_pdf_copies_total)
        fun selectedCopies() = ShippingLabelPdf.clampCopies(copiesInput.text.toString().toIntOrNull())
        fun setCopies(copies: Int) {
            val text = ShippingLabelPdf.clampCopies(copies).toString()
            copiesInput.setText(text)
            copiesInput.setSelection(text.length)
        }

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.pdf_receipt_preview_title)
            .setView(confirmationView)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(context.getString(R.string.pdf_receipt_print, pdf.pageCount), null)
            .create()

        fun renderCopies() {
            val copies = selectedCopies()
            val total = ShippingLabelPdf.totalLabels(pdf.pageCount, copies)
            copiesTotal.text = context.getString(R.string.pdf_receipt_copies_total, pdf.pageCount, copies, total)
            copiesMinus.isEnabled = copies > 1
            copiesPlus.isEnabled = copies < ShippingLabelPdf.MAX_COPIES
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.text =
                context.getString(R.string.pdf_receipt_print, total)
        }
        copiesMinus.setOnClickListener { setCopies(selectedCopies() - 1) }
        copiesPlus.setOnClickListener { setCopies(selectedCopies() + 1) }
        copiesInput.doAfterTextChanged { text ->
            // Typing over the limit snaps back to the maximum; a blank field counts as one copy.
            val typed = text?.toString()?.toIntOrNull()
            if (typed != null && typed > ShippingLabelPdf.MAX_COPIES) {
                setCopies(ShippingLabelPdf.MAX_COPIES)
                return@doAfterTextChanged
            }
            renderCopies()
        }
        renderCopies()

        dialog.setOnShowListener {
            renderCopies()
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                if (!isPrinterConnected()) {
                    Toast.makeText(context, R.string.pdf_receipt_printer_required, Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                printPdf(pdf, selectedCopies())
                dialog.dismiss()
            }
        }
        dialog.setOnDismissListener {
            dismissed = true
            activity.removeOnConfigurationChangedListener(onRotated)
            renderJob?.cancel()
            pdf.firstPage.recycle()
        }
        dialog.showWithBoxedButtons()
    }

    private fun printPdf(pdf: PdfPreview, copies: Int) {
        val context = fragment.requireContext()
        val intent = Intent(context, PrintForegroundService::class.java).apply {
            action = PrintForegroundService.ACTION_PRINT_PDF
            data = pdf.uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(PrintForegroundService.EXTRA_PDF_NAME, pdf.displayName)
            putExtra(PrintForegroundService.EXTRA_PDF_COPIES, copies)
            putExtra(PrintForegroundService.EXTRA_PDF_PAGES, pdf.pageCount)
            putExtra(PrintForegroundService.EXTRA_PDF_PAPER, pdf.paper.id)
        }
        ContextCompat.startForegroundService(context, intent)
        Toast.makeText(
            context,
            context.getString(R.string.pdf_receipt_started, ShippingLabelPdf.totalLabels(pdf.pageCount, copies)),
            Toast.LENGTH_LONG
        ).show()
    }

    /**
     * One chip per common size plus "Lainnya…", which asks for a width and height. A saved custom
     * size shows on that chip so it can be picked again with one tap.
     */
    private fun bindPaperChips(group: ChipGroup, selected: PaperSize, onPick: (PaperSize) -> Unit) {
        val context = fragment.requireContext()
        var custom: PaperSize? = selected.takeIf { it !in ShippingLabelPdf.PRESET_SIZES }
        fun chip(label: String) = Chip(context, null, com.google.android.material.R.attr.chipStyle).apply {
            id = View.generateViewId()
            text = label
            isCheckable = true
            isCheckedIconVisible = false
            chipBackgroundColor = ContextCompat.getColorStateList(context, R.color.price_list_chip_background)
            setTextColor(ContextCompat.getColorStateList(context, R.color.price_list_chip_text))
            chipStrokeWidth = fragment.resources.displayMetrics.density
            chipStrokeColor = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.list_border))
        }
        ShippingLabelPdf.PRESET_SIZES.forEach { size ->
            group.addView(chip(size.label).apply {
                isChecked = size == selected
                setOnClickListener { onPick(size) }
            })
        }
        val customChip = chip("").apply { isChecked = custom != null }
        fun renderCustomChip() {
            customChip.text = custom?.let {
                context.getString(R.string.pdf_receipt_paper_custom_value, it.widthMm, it.heightMm)
            } ?: context.getString(R.string.pdf_receipt_paper_custom)
        }
        renderCustomChip()
        var lastPicked = selected
        customChip.setOnClickListener {
            showCustomPaperDialog(custom ?: lastPicked) { size ->
                custom = size.takeIf { it !in ShippingLabelPdf.PRESET_SIZES }
                renderCustomChip()
                // A typed preset size simply selects that preset's chip.
                val presetIndex = ShippingLabelPdf.PRESET_SIZES.indexOf(size)
                group.check(if (presetIndex >= 0) group.getChildAt(presetIndex).id else customChip.id)
                lastPicked = size
                onPick(size)
            }
            // Until a size is confirmed, keep the previous chip selected.
            val previous = ShippingLabelPdf.PRESET_SIZES.indexOf(lastPicked)
            group.check(if (previous >= 0) group.getChildAt(previous).id else customChip.id)
        }
        group.addView(customChip)
        group.setOnCheckedStateChangeListener { chipGroup, checkedIds ->
            val index = checkedIds.firstOrNull()?.let { chipGroup.indexOfChild(chipGroup.findViewById(it)) } ?: return@setOnCheckedStateChangeListener
            ShippingLabelPdf.PRESET_SIZES.getOrNull(index)?.let { lastPicked = it }
        }
    }

    private fun showCustomPaperDialog(current: PaperSize, onApply: (PaperSize) -> Unit) {
        val context = fragment.requireContext()
        val content = fragment.layoutInflater.inflate(R.layout.dialog_pdf_paper_custom, null)
        val widthLayout = content.findViewById<TextInputLayout>(R.id.til_pdf_paper_width)
        val heightLayout = content.findViewById<TextInputLayout>(R.id.til_pdf_paper_height)
        val widthInput = content.findViewById<EditText>(R.id.et_pdf_paper_width)
        val heightInput = content.findViewById<EditText>(R.id.et_pdf_paper_height)
        widthLayout.helperText = context.getString(
            R.string.pdf_receipt_paper_width_helper, ShippingLabelPdf.MIN_SIDE_MM, ShippingLabelPdf.MAX_WIDTH_MM
        )
        heightLayout.helperText = context.getString(
            R.string.pdf_receipt_paper_height_helper, ShippingLabelPdf.MIN_SIDE_MM, ShippingLabelPdf.MAX_HEIGHT_MM
        )
        widthInput.setText(current.widthMm.toString())
        heightInput.setText(current.heightMm.toString())
        fun typed() = ShippingLabelPdf.paperSizeOrNull(
            widthInput.text.toString().toIntOrNull(),
            heightInput.text.toString().toIntOrNull()
        )

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.pdf_receipt_paper_custom_title)
            .setView(content)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.pdf_receipt_paper_apply, null)
            .create()
        fun validate() {
            val size = typed()
            val message = if (size == null) {
                context.getString(
                    R.string.pdf_receipt_paper_invalid,
                    ShippingLabelPdf.MIN_SIDE_MM, ShippingLabelPdf.MAX_WIDTH_MM,
                    ShippingLabelPdf.MIN_SIDE_MM, ShippingLabelPdf.MAX_HEIGHT_MM
                )
            } else {
                null
            }
            heightLayout.error = message
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.isEnabled = size != null
        }
        widthInput.doAfterTextChanged { validate() }
        heightInput.doAfterTextChanged { validate() }
        dialog.setOnShowListener {
            validate()
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                typed()?.let { size ->
                    onApply(size)
                    dialog.dismiss()
                }
            }
        }
        dialog.showWithBoxedButtons()
    }

    private data class PdfPreview(
        val uri: Uri,
        val displayName: String,
        val pageCount: Int,
        val paper: PaperSize,
        val firstPage: Bitmap
    )

    private companion object {
        const val PREFS_NAME = "print_shortcuts"
        const val KEY_PAPER = "pdf_paper_size"
        const val PDF_PREVIEW_SCREEN_SHARE = 0.25f
    }
}
