package com.lifesync.ui

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Where an optional meal photo lives while it's still useful.
 *
 * Cache, not files: the photo is transient input (architecture.md §5). Its whole
 * contribution ends up in the extracted macros, which are what get exported —
 * so losing the image to a cache eviction costs nothing.
 */
object MealPhoto {
    private const val DIRECTORY = "meal_photos"

    fun newCaptureUri(context: Context): Uri {
        val dir = File(context.cacheDir, DIRECTORY).apply { mkdirs() }
        val file = File.createTempFile("meal_", ".jpg", dir)
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    /** Bytes for the Gemini request, or null if the image is already gone. */
    fun read(context: Context, uri: Uri): ByteArray? = try {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    } catch (e: Exception) {
        // A cache eviction, a revoked gallery grant, or a since-deleted file.
        // Extraction falls back to text alone rather than failing the entry.
        null
    }
}
