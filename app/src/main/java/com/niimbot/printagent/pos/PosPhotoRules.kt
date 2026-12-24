package com.niimbot.printagent.pos

object PosPhotoRules {
    const val MAX_BYTES: Int = 10 * 1024 * 1024

    /**
     * Largest original file read. Photos are shrunk to [OUTPUT_SIDE_PX] before upload, so a big
     * camera JPEG (HDR or high-megapixel) is fine as long as the converted file fits [MAX_BYTES].
     */
    const val MAX_INPUT_BYTES: Int = 40 * 1024 * 1024
    /** Side of the square photo that is uploaded: sharp enough to zoom into part numbers. */
    const val OUTPUT_SIDE_PX: Int = 2048

    /** Side of the in-memory thumbnail shown for a photo that is not uploaded yet. */
    const val PREVIEW_SIDE_PX: Int = 768

    data class SquareCrop(val left: Int, val top: Int, val size: Int)

    fun centeredSquareCrop(width: Int, height: Int): SquareCrop? {
        if (width <= 0 || height <= 0) return null
        val size = minOf(width, height)
        return SquareCrop(
            left = (width - size) / 2,
            top = (height - size) / 2,
            size = size
        )
    }

    fun detectMediaType(bytes: ByteArray): String? = when {
        bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() ->
            "image/jpeg"
        bytes.size >= 8 && bytes.sliceArray(0..7).contentEquals(
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        ) -> "image/png"
        bytes.size >= 12 &&
            bytes.copyOfRange(0, 4).decodeToString() == "RIFF" &&
            bytes.copyOfRange(8, 12).decodeToString() == "WEBP" -> "image/webp"
        else -> null
    }

    /**
     * Ids of the photos that appeared on a product after uploading, in upload order. Photo ids
     * increase with every upload, so the lowest new id belongs to the first uploaded photo.
     */
    fun uploadedPhotoIds(beforeIds: Set<Long>, after: List<PosProductPhoto>): List<Long> =
        after.mapNotNull { it.id }.filterNot { it in beforeIds }.distinct().sorted()

    /**
     * Id of the photo that should become primary: the id of an existing photo, or for the
     * [pendingIndex]-th new upload the matching id from [uploadedIds]. Null when the upload
     * cannot be matched reliably (the number of new ids differs from [pendingCount]).
     */
    fun primaryTargetId(
        existingId: Long?,
        pendingIndex: Int,
        pendingCount: Int,
        uploadedIds: List<Long>
    ): Long? = when {
        existingId != null -> existingId
        pendingIndex < 0 || uploadedIds.size != pendingCount -> null
        else -> uploadedIds.getOrNull(pendingIndex)
    }

    fun isWithinSizeLimit(bytes: ByteArray): Boolean = bytes.isNotEmpty() && bytes.size <= MAX_BYTES

    fun normalizedFileName(originalName: String?, mediaType: String): String {
        val extension = when (mediaType) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            else -> "webp"
        }
        val original = originalName.orEmpty()
        val base = original
            .substringBeforeLast('.', original)
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_', '.')
            .take(80)
            .ifEmpty { "foto-barang" }
        return "$base.$extension"
    }
}
