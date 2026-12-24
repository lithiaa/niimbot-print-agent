package com.niimbot.printagent.label

import com.niimbot.printagent.pos.PosProductPhoto

/**
 * Pure layout rules for the "Pasang Bingkai" product photo frame.
 *
 * Measurements come from the 1254 × 1254 px frame artwork
 * (res/drawable-nodpi/frame_lithia_autoparts.png) and are stored as fractions of the frame
 * size, so they still hold if the artwork is re-exported at another resolution.
 */
object ProductFrameRules {
    const val FOOTER_TEXT_MAX_LENGTH = 60

    private const val SOURCE_SIZE = 1254f

    /** Top edge of the grey footer band. */
    private const val FOOTER_TOP = 1110f / SOURCE_SIZE

    /** The footer's top corners are rounded; the photo extends under them so no gap shows. */
    private const val PHOTO_BOTTOM = 1150f / SOURCE_SIZE

    private const val TEXT_PADDING_HORIZONTAL = 56f / SOURCE_SIZE
    private const val TEXT_PADDING_VERTICAL = 18f / SOURCE_SIZE
    private const val MAX_TEXT_SIZE = 58f / SOURCE_SIZE
    private const val MIN_TEXT_SIZE = 28f / SOURCE_SIZE
    const val LINE_HEIGHT_MULTIPLIER = 1.18f

    private const val ELLIPSIS = "…"

    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
    }

    data class CropRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

    data class FittedText(val lines: List<String>, val textSize: Float) {
        val lineHeight: Float get() = textSize * LINE_HEIGHT_MULTIPLIER
    }

    /** Area of the canvas the uploaded photo is drawn into (everything above the footer). */
    fun photoBox(width: Int, height: Int): Box =
        Box(0f, 0f, width.toFloat(), height * PHOTO_BOTTOM)

    /** Area of the grey footer that footer text may occupy. */
    fun footerTextBox(width: Int, height: Int): Box = Box(
        left = width * TEXT_PADDING_HORIZONTAL,
        top = height * (FOOTER_TOP + TEXT_PADDING_VERTICAL),
        right = width * (1f - TEXT_PADDING_HORIZONTAL),
        bottom = height * (1f - TEXT_PADDING_VERTICAL)
    )

    fun maxTextSize(height: Int): Float = height * MAX_TEXT_SIZE

    fun minTextSize(height: Int): Float = height * MIN_TEXT_SIZE

    /**
     * Source rectangle that center-crops a [sourceWidth] × [sourceHeight] image to the aspect
     * ratio of the [targetWidth] × [targetHeight] destination (like ImageView's centerCrop).
     */
    fun centerCrop(sourceWidth: Int, sourceHeight: Int, targetWidth: Int, targetHeight: Int): CropRect? {
        if (sourceWidth <= 0 || sourceHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) return null
        val sourceRatio = sourceWidth.toDouble() / sourceHeight
        val targetRatio = targetWidth.toDouble() / targetHeight
        return if (sourceRatio > targetRatio) {
            val cropWidth = (sourceHeight * targetRatio).toInt().coerceIn(1, sourceWidth)
            val left = (sourceWidth - cropWidth) / 2
            CropRect(left, 0, left + cropWidth, sourceHeight)
        } else {
            val cropHeight = (sourceWidth / targetRatio).toInt().coerceIn(1, sourceHeight)
            val top = (sourceHeight - cropHeight) / 2
            CropRect(0, top, sourceWidth, top + cropHeight)
        }
    }

    /** Collapses whitespace (including newlines) and enforces [FOOTER_TEXT_MAX_LENGTH]. */
    fun normalizeFooterText(raw: String): String =
        raw.replace(Regex("\\s+"), " ").trim().take(FOOTER_TEXT_MAX_LENGTH).trim()

    /**
     * Chooses the largest text size (from [maxSize] down to [minSize]) at which [text] fits
     * [boxWidth] × [boxHeight] in at most two lines. If nothing fits even at [minSize], each
     * line is shortened with an ellipsis. Returns null for blank text.
     *
     * [measure] returns the rendered width of a string at a given text size.
     */
    fun fitFooterText(
        text: String,
        boxWidth: Float,
        boxHeight: Float,
        maxSize: Float,
        minSize: Float,
        measure: (String, Float) -> Float
    ): FittedText? {
        val normalized = normalizeFooterText(text)
        if (normalized.isEmpty() || boxWidth <= 0f || boxHeight <= 0f) return null
        val step = ((maxSize - minSize) / 30f).coerceAtLeast(0.5f)
        var size = maxSize
        while (size >= minSize) {
            val lines = wrap(normalized, boxWidth, size, measure)
            val fitsHeight = lines.size * size * LINE_HEIGHT_MULTIPLIER <= boxHeight
            if (fitsHeight && lines.all { measure(it, size) <= boxWidth }) return FittedText(lines, size)
            size -= step
        }
        val lines = wrap(normalized, boxWidth, minSize, measure)
            .take(maxLinesFor(boxHeight, minSize))
            .map { ellipsize(it, boxWidth, minSize, measure) }
        return FittedText(lines, minSize)
    }

    /**
     * Id of the photo that appeared on the product after an upload: the highest id in [after]
     * that was not present in [beforeIds]. Null when no new photo with an id can be found.
     */
    fun newPhotoId(beforeIds: Set<Long>, after: List<PosProductPhoto>): Long? =
        after.mapNotNull { it.id }.filterNot { it in beforeIds }.maxOrNull()

    private fun wrap(text: String, boxWidth: Float, size: Float, measure: (String, Float) -> Float): List<String> =
        wrapTextAtMostTwoLines(text, boxWidth) { measure(it, size) }

    private fun maxLinesFor(boxHeight: Float, size: Float): Int =
        (boxHeight / (size * LINE_HEIGHT_MULTIPLIER)).toInt().coerceIn(1, 2)

    private fun ellipsize(line: String, boxWidth: Float, size: Float, measure: (String, Float) -> Float): String {
        if (measure(line, size) <= boxWidth) return line
        var end = line.length
        while (end > 0 && measure(line.substring(0, end).trimEnd() + ELLIPSIS, size) > boxWidth) end--
        return line.substring(0, end).trimEnd() + ELLIPSIS
    }
}
