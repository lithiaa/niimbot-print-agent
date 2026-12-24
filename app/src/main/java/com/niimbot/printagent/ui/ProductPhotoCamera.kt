package com.niimbot.printagent.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.content.FileProvider
import java.io.File

internal object ProductPhotoCamera {
    /** Opens [ProductPhotoCaptureActivity], which writes a JPEG into the given Uri; true when a photo was taken. */
    class Capture : ActivityResultContract<Uri, Boolean>() {
        override fun createIntent(context: Context, input: Uri): Intent =
            Intent(context, ProductPhotoCaptureActivity::class.java)
                .setData(input)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)

        override fun parseResult(resultCode: Int, intent: Intent?): Boolean = resultCode == Activity.RESULT_OK
    }

    fun createOutputUri(context: Context): Uri {
        val directory = File(context.cacheDir, "product-photo-capture").apply { mkdirs() }
        val output = File.createTempFile("product-photo-", ".jpg", directory)
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            output
        )
    }

    fun deleteOutput(context: Context, uri: Uri?) {
        if (uri == null) return
        val deleted = runCatching {
            context.contentResolver.delete(uri, null, null) > 0
        }.getOrDefault(false)
        if (deleted) return
        runCatching {
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: return@runCatching
            File(File(context.cacheDir, "product-photo-capture"), name).delete()
        }
    }
}
