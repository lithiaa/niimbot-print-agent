package com.niimbot.printagent.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.content.FileProvider
import com.niimbot.printagent.pos.PosVideoRules
import java.io.File

/** Records a product video with the phone's camera app into the app cache. */
internal object ProductVideoCamera {
    private const val DIRECTORY = "product-video-capture"

    fun createOutputUri(context: Context): Uri {
        val directory = File(context.cacheDir, DIRECTORY).apply { mkdirs() }
        val output = File.createTempFile("product-video-", ".mp4", directory)
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", output)
    }

    fun deleteOutput(context: Context, uri: Uri?) {
        if (uri == null) return
        val deleted = runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)
        if (deleted) return
        runCatching {
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: return@runCatching
            File(File(context.cacheDir, DIRECTORY), name).delete()
        }
    }

    /**
     * [recorded] is false when recording was cancelled. [returnedUri] is set when the camera app
     * saved the video somewhere other than the requested output.
     */
    data class Result(val recorded: Boolean, val returnedUri: Uri?)

    /** Asks the camera app to record into the given Uri and stop at 30 seconds and 50 MB. */
    class Record : ActivityResultContract<Uri, Result>() {
        override fun createIntent(context: Context, input: Uri): Intent =
            Intent(MediaStore.ACTION_VIDEO_CAPTURE)
                .putExtra(MediaStore.EXTRA_OUTPUT, input)
                .putExtra(MediaStore.EXTRA_DURATION_LIMIT, (PosVideoRules.MAX_DURATION_MS / 1000).toInt())
                .putExtra(MediaStore.EXTRA_SIZE_LIMIT, PosVideoRules.MAX_BYTES)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)

        override fun parseResult(resultCode: Int, intent: Intent?): Result =
            Result(resultCode == Activity.RESULT_OK, intent?.data)
    }
}
