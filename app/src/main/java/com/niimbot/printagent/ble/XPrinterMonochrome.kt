package com.niimbot.printagent.ble

/**
 * Turns grayscale pixels into printer dots. A thermal printer has only black or white, so anything
 * lighter than half gray would vanish with a plain threshold. With [halftone] on, light flat areas
 * (such as the faint "COD" watermark on marketplace receipts) become a dot pattern whose density
 * follows their shade. Dots grow in small clusters from the centre of each 4x4 cell, because a
 * thermal head prints a clump of dots more solidly than scattered single dots, and the shade is
 * darkened a little (see [inkCoverage]) so a 20% watermark still reads clearly on paper.
 *
 * Black text, barcodes and their anti-aliased edges are kept exactly as the plain threshold prints
 * them: a light pixel within [EDGE_RADIUS] dots of a black one stays white. That also leaves a thin
 * white outline where text crosses a watermark, so the text stays readable.
 */
internal object XPrinterMonochrome {
    /** Darker than this prints solid black, as before halftoning existed. */
    const val BLACK_LEVEL = 128

    /** Lighter than this is paper, so faint scan noise and near-white tints never print. */
    const val PAPER_LEVEL = 235

    const val EDGE_RADIUS = 2

    /** Clustered-dot order: a dot grows from the centre of each 4x4 cell outward. */
    private val CLUSTER_4 = intArrayOf(
        12, 4, 8, 13,
        5, 0, 1, 9,
        11, 3, 2, 6,
        15, 10, 7, 14
    )

    /**
     * Share of dots (0..1) inked for a [shade]: `1 - (shade / 255)²`. Compared with the plain
     * `1 - shade / 255` it roughly doubles light tints (20% gray becomes 36%) while black and paper
     * stay as they are.
     */
    fun inkCoverage(shade: Int): Double {
        val light = shade.coerceIn(0, 255) / 255.0
        return 1.0 - light * light
    }

    /**
     * Luminance 0 (black) to 255 (white) of an ARGB pixel. With [overPaper] a transparent pixel is
     * blended over white paper; without it alpha is ignored, as the original threshold did.
     */
    fun luminance(argb: Int, overPaper: Boolean): Int {
        val red = argb shr 16 and 0xFF
        val green = argb shr 8 and 0xFF
        val blue = argb and 0xFF
        val gray = (299 * red + 587 * green + 114 * blue) / 1000
        if (!overPaper) return gray
        val alpha = argb ushr 24 and 0xFF
        return 255 - (255 - gray) * alpha / 255
    }

    /** True where the printer should heat a dot; indexed `y * width + x`. */
    fun inkMask(gray: IntArray, width: Int, height: Int, halftone: Boolean): BooleanArray {
        require(gray.size >= width * height)
        val solid = BooleanArray(width * height) { gray[it] < BLACK_LEVEL }
        if (!halftone) return solid

        val nearSolid = dilate(solid, width, height, EDGE_RADIUS)
        val ink = solid.copyOf()
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val index = row + x
                val shade = gray[index]
                if (solid[index] || nearSolid[index] || shade >= PAPER_LEVEL) continue
                // inkCoverage(shade) > (cell + 0.5) / 16, kept in integers.
                val cell = CLUSTER_4[(y and 3) * 4 + (x and 3)]
                ink[index] = (65_025 - shade * shade) * 32 > (cell * 2 + 1) * 65_025
            }
        }
        return ink
    }

    /** Marks every pixel within [radius] (square) of a marked pixel, in two separable passes. */
    private fun dilate(mask: BooleanArray, width: Int, height: Int, radius: Int): BooleanArray {
        val horizontal = BooleanArray(mask.size)
        for (y in 0 until height) {
            val row = y * width
            var lastMarked = Int.MIN_VALUE / 2
            // Left-to-right remembers the last mark; a second pass catches marks to the right.
            for (x in 0 until width) {
                if (mask[row + x]) lastMarked = x
                if (x - lastMarked <= radius) horizontal[row + x] = true
            }
            var nextMarked = Int.MAX_VALUE / 2
            for (x in width - 1 downTo 0) {
                if (mask[row + x]) nextMarked = x
                if (nextMarked - x <= radius) horizontal[row + x] = true
            }
        }
        val result = BooleanArray(mask.size)
        for (x in 0 until width) {
            var lastMarked = Int.MIN_VALUE / 2
            for (y in 0 until height) {
                if (horizontal[y * width + x]) lastMarked = y
                if (y - lastMarked <= radius) result[y * width + x] = true
            }
            var nextMarked = Int.MAX_VALUE / 2
            for (y in height - 1 downTo 0) {
                if (horizontal[y * width + x]) nextMarked = y
                if (nextMarked - y <= radius) result[y * width + x] = true
            }
        }
        return result
    }
}
