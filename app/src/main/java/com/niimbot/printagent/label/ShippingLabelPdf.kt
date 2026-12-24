package com.niimbot.printagent.label

import com.niimbot.printagent.util.AppLanguage
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.Closeable
import kotlin.math.min
import kotlin.math.roundToInt

object ShippingLabelPdf {
    /** `labelLayout` of a queued PDF receipt job. */
    const val JOB_LAYOUT = "PDF_RECEIPT"

    const val PREVIEW_DPI = 135

    /** Label sizes the paper can be set to. The XP-420B head prints at most 108 mm wide. */
    const val MIN_SIDE_MM = 20
    const val MAX_WIDTH_MM = 108
    const val MAX_HEIGHT_MM = 300

    /**
     * Common thermal shipping-label rolls: 100 × 150 mm (A6, 4 × 6 in) is the usual marketplace
     * receipt; 100 × 100 and 100 × 75 mm are the common smaller rolls. Any other size can be typed.
     */
    val PRESET_SIZES: List<PaperSize> = listOf(PaperSize(100, 150), PaperSize(100, 100), PaperSize(100, 75))
    val DEFAULT_SIZE: PaperSize = PRESET_SIZES.first()

    /** A size within the printer's limits, or null. */
    fun paperSizeOrNull(widthMm: Int?, heightMm: Int?): PaperSize? {
        if (widthMm == null || heightMm == null) return null
        if (widthMm !in MIN_SIDE_MM..MAX_WIDTH_MM || heightMm !in MIN_SIDE_MM..MAX_HEIGHT_MM) return null
        return PaperSize(widthMm, heightMm)
    }

    /** Reads a stored [PaperSize.id] such as "100x150"; anything else falls back to [DEFAULT_SIZE]. */
    fun parsePaperSize(id: String?): PaperSize {
        val match = Regex("^(\\d{1,3})x(\\d{1,3})$").find(id?.trim().orEmpty()) ?: return DEFAULT_SIZE
        return paperSizeOrNull(match.groupValues[1].toInt(), match.groupValues[2].toInt()) ?: DEFAULT_SIZE
    }

    /** A landscape page goes on a portrait label sideways, and the other way round. */
    fun shouldRotate(pageWidth: Int, pageHeight: Int, size: PaperSize): Boolean =
        pageWidth != pageHeight && size.widthMm != size.heightMm &&
            (pageWidth > pageHeight) != (size.widthMm > size.heightMm)
    const val MAX_PAGE_COUNT = 100
    const val MAX_COPIES = 20

    /** Copies printed of every page; a blank or invalid entry means one copy. */
    fun clampCopies(value: Int?): Int = (value ?: 1).coerceIn(1, MAX_COPIES)

    fun totalLabels(pageCount: Int, copies: Int): Int = pageCount * clampCopies(copies)

    fun targetPixels(dpi: Int, size: PaperSize = DEFAULT_SIZE): PixelSize {
        require(dpi > 0) { AppLanguage.text("DPI harus lebih dari nol", "DPI must be greater than zero") }
        return PixelSize(
            width = (size.widthMm * dpi / 25.4f).roundToInt().coerceAtLeast(1),
            height = (size.heightMm * dpi / 25.4f).roundToInt().coerceAtLeast(1)
        )
    }

    fun fittedPixels(sourceWidth: Int, sourceHeight: Int, targetWidth: Int, targetHeight: Int): PixelSize {
        require(sourceWidth > 0 && sourceHeight > 0) { AppLanguage.text("Ukuran halaman PDF tidak valid", "Invalid PDF page size") }
        require(targetWidth > 0 && targetHeight > 0) { AppLanguage.text("Ukuran target tidak valid", "Invalid target size") }
        val scale = min(targetWidth.toFloat() / sourceWidth, targetHeight.toFloat() / sourceHeight)
        return PixelSize(
            width = (sourceWidth * scale).roundToInt().coerceAtLeast(1),
            height = (sourceHeight * scale).roundToInt().coerceAtLeast(1)
        )
    }

    fun validatePageCount(pageCount: Int) {
        require(pageCount in 1..MAX_PAGE_COUNT) {
            AppLanguage.text("PDF harus berisi 1 sampai $MAX_PAGE_COUNT halaman", "The PDF must have 1 to $MAX_PAGE_COUNT pages")
        }
    }
}

data class PixelSize(val width: Int, val height: Int)

/** Label paper in millimetres, width across the print head first. */
data class PaperSize(val widthMm: Int, val heightMm: Int) {
    /** Stored form, for example "100x150". */
    val id: String get() = "${widthMm}x$heightMm"

    /** Shown to the user, for example "100 × 150 mm". */
    val label: String get() = "$widthMm × $heightMm mm"

    /** Short form for narrow rows, for example "100×150 mm". */
    val compactLabel: String get() = "${widthMm}×$heightMm mm"
}

/** Opens and rasterizes a shipping-label PDF without retaining a copy of the source document. */
class ShippingLabelPdfDocument private constructor(
    private val descriptor: ParcelFileDescriptor,
    private val renderer: PdfRenderer
) : Closeable {
    val pageCount: Int = renderer.pageCount.also(ShippingLabelPdf::validatePageCount)

    /** Draws the page as large as it fits on [size] paper, centred, turned to match its orientation. */
    fun renderPage(pageIndex: Int, dpi: Int, size: PaperSize = ShippingLabelPdf.DEFAULT_SIZE): Bitmap {
        require(pageIndex in 0 until pageCount) { AppLanguage.text("Halaman PDF tidak tersedia", "PDF page not available") }
        val target = ShippingLabelPdf.targetPixels(dpi, size)

        return renderer.openPage(pageIndex).use { page ->
            val rotate = ShippingLabelPdf.shouldRotate(page.width, page.height, size)
            val orientedWidth = if (rotate) page.height else page.width
            val orientedHeight = if (rotate) page.width else page.height
            val fitted = ShippingLabelPdf.fittedPixels(
                sourceWidth = orientedWidth,
                sourceHeight = orientedHeight,
                targetWidth = target.width,
                targetHeight = target.height
            )
            val renderedWidth = if (rotate) fitted.height else fitted.width
            val renderedHeight = if (rotate) fitted.width else fitted.height
            val rendered = Bitmap.createBitmap(renderedWidth, renderedHeight, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.WHITE)
            }
            page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

            val oriented = if (rotate) {
                Bitmap.createBitmap(
                    rendered,
                    0,
                    0,
                    rendered.width,
                    rendered.height,
                    Matrix().apply { postRotate(90f) },
                    true
                ).also { rotated ->
                    if (rotated !== rendered) rendered.recycle()
                }
            } else {
                rendered
            }

            Bitmap.createBitmap(target.width, target.height, Bitmap.Config.ARGB_8888).also { output ->
                val canvas = Canvas(output)
                canvas.drawColor(Color.WHITE)
                val left = (target.width - oriented.width) / 2f
                val top = (target.height - oriented.height) / 2f
                canvas.drawBitmap(oriented, left, top, null)
                oriented.recycle()
            }
        }
    }

    override fun close() {
        renderer.close()
        descriptor.close()
    }

    companion object {
        fun open(contentResolver: ContentResolver, uri: Uri): ShippingLabelPdfDocument {
            val descriptor = contentResolver.openFileDescriptor(uri, "r")
                ?: error(AppLanguage.text("File PDF tidak dapat dibuka", "The PDF file cannot be opened"))
            return try {
                ShippingLabelPdfDocument(descriptor, PdfRenderer(descriptor))
            } catch (error: Throwable) {
                descriptor.close()
                throw error
            }
        }
    }
}
