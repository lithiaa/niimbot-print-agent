package com.niimbot.printagent.pos

/** Limits and checks for product videos, mirrored by the POS backend. */
object PosVideoRules {
    const val MAX_BYTES: Long = 50L * 1024 * 1024
    const val MAX_DURATION_MS: Long = 30_000
    /** Recorders often stop a few frames past the limit; the backend allows the same slack. */
    const val DURATION_TOLERANCE_MS: Long = 500
    const val MAX_VIDEOS_PER_PRODUCT: Int = 3
    /** Videos are shrunk so their shorter side is at most this many pixels. */
    const val TARGET_SHORT_SIDE_PX: Int = 720
    const val TARGET_VIDEO_BITRATE: Int = 2_500_000

    enum class Check { OK, TOO_LONG, TOO_LARGE, EMPTY }

    fun checkDuration(durationMs: Long): Check = when {
        durationMs <= 0 -> Check.EMPTY
        durationMs > MAX_DURATION_MS + DURATION_TOLERANCE_MS -> Check.TOO_LONG
        else -> Check.OK
    }

    fun checkSize(bytes: Long): Check = when {
        bytes <= 0 -> Check.EMPTY
        bytes > MAX_BYTES -> Check.TOO_LARGE
        else -> Check.OK
    }

    /** How many more videos a product with [current] videos can take. */
    fun remainingSlots(current: Int): Int = (MAX_VIDEOS_PER_PRODUCT - current).coerceAtLeast(0)

    /**
     * Container type from the first bytes of a file: MP4/3GP/QuickTime share the ISO "ftyp" box,
     * WebM/Matroska start with the EBML magic. Null for anything else.
     */
    fun detectMediaType(header: ByteArray): String? {
        if (header.size >= 12 && header.copyOfRange(4, 8).decodeToString() == "ftyp") {
            val brand = header.copyOfRange(8, 12).decodeToString()
            return when {
                brand.startsWith("3g") -> "video/3gpp"
                brand == "qt  " -> "video/quicktime"
                else -> "video/mp4"
            }
        }
        if (header.size >= 4 &&
            header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
            header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()
        ) {
            return "video/webm"
        }
        return null
    }

    fun extensionFor(mediaType: String): String = when (mediaType) {
        "video/3gpp" -> "3gp"
        "video/quicktime" -> "mov"
        "video/webm" -> "webm"
        else -> "mp4"
    }

    /**
     * True when a video can be uploaded as it is: an H.264 MP4 no larger than 720p that already
     * fits the size limit. Anything else is re-encoded so it plays everywhere and stays small.
     */
    fun canUploadAsIs(mediaType: String?, videoCodec: String?, width: Int, height: Int, bytes: Long): Boolean =
        mediaType == "video/mp4" &&
            videoCodec == "video/avc" &&
            width > 0 && height > 0 &&
            minOf(width, height) <= TARGET_SHORT_SIDE_PX &&
            checkSize(bytes) == Check.OK

    /**
     * Output size for a [width] x [height] video whose shorter side becomes at most
     * [TARGET_SHORT_SIDE_PX], keeping the aspect ratio. Both sides are even, as encoders require.
     */
    fun scaledSize(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return width to height
        val shortSide = minOf(width, height)
        if (shortSide <= TARGET_SHORT_SIDE_PX) return even(width) to even(height)
        val scale = TARGET_SHORT_SIDE_PX.toDouble() / shortSide
        return even((width * scale).toInt()) to even((height * scale).toInt())
    }

    fun formatDuration(durationMs: Long): String {
        val totalSeconds = ((durationMs + 500) / 1000).coerceAtLeast(0)
        return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
    }

    private fun even(value: Int): Int = (value - value % 2).coerceAtLeast(2)
}
