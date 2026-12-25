package com.niimbot.printagent.update

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer

@Serializable
data class AppUpdateManifest(
    val versionCode: Long,
    val versionName: String,
    val minimumVersionCode: Long,
    val required: Boolean,
    val apkUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    @Serializable(with = ReleaseNotesSerializer::class)
    val releaseNotes: List<String> = emptyList()
)

/**
 * The update API sends `releaseNotes` as one text (one change per line); older manifests used an
 * array. Both become a list of lines without bullet markers, and `null` becomes an empty list.
 */
object ReleaseNotesSerializer : JsonTransformingSerializer<List<String>>(
    ListSerializer(String.serializer())
) {
    private val bullet = Regex("^[-*•]\\s+")

    override fun transformDeserialize(element: JsonElement): JsonElement = when (element) {
        is JsonNull -> JsonArray(emptyList())
        is JsonPrimitive -> JsonArray(
            element.content.lines()
                .map { line -> line.trim().replace(bullet, "").trim() }
                .filter { it.isNotEmpty() }
                .map(::JsonPrimitive)
        )
        else -> element
    }
}

enum class UpdateFailureReason {
    NETWORK,
    SERVER,
    INVALID_METADATA,
    DOWNLOAD,
    INTEGRITY,
    INVALID_PACKAGE,
    SIGNER_MISMATCH
}

sealed class UpdateCheckResult {
    data class Available(
        val manifest: AppUpdateManifest,
        val required: Boolean
    ) : UpdateCheckResult()

    data object UpToDate : UpdateCheckResult()
    data object NoPublishedRelease : UpdateCheckResult()
    data class Failure(val reason: UpdateFailureReason) : UpdateCheckResult()
}

sealed class ApkDownloadResult {
    data class Success(val file: File) : ApkDownloadResult()
    data class Failure(val reason: UpdateFailureReason) : ApkDownloadResult()
}
