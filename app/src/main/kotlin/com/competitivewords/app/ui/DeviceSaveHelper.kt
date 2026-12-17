package com.competitivewords.app.ui

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * Zero-permission Scoped Storage helper for saving match exports directly to the device:
 * - PNG cards, Word Search/Crossword sheets, and Animated Replay GIFs -> `Pictures/CompetitiveWords`
 * - Interactive HTML replays/puzzles, Text reports, CSV turn logs, JSON archives -> `Downloads/CompetitiveWords`
 *
 * Uses MediaStore on Android 10+ (API 29+). On API 26–28 it opens the system document picker
 * ([legacyDocumentSaver], registered by the activity) so the user chooses a folder they can reach,
 * without broad storage permission.
 */
object DeviceSaveHelper {

    private const val SUBFOLDER = "CompetitiveWords"

    data class SaveResult(
        val success: Boolean,
        val locationLabel: String,
        /** The system document picker is open; it reports the outcome itself. */
        val awaitingPicker: Boolean = false
    )

    /**
     * Opens the system "create document" picker for [fileName] and writes [bytes] to the chosen
     * location, reporting the outcome. Returns false when no picker could be opened.
     * Registered by the activity; used on Android 8 and 9, where MediaStore can't place files in
     * shared Pictures or Downloads without storage permission.
     */
    @Volatile
    var legacyDocumentSaver: ((fileName: String, mimeType: String, bytes: ByteArray) -> Boolean)? = null

    /**
     * Run once the document picker has written the file the last [SaveResult.awaitingPicker] save
     * handed it; dropped when the user cancels or the write fails. Set it right after that save returns.
     */
    @Volatile
    var pendingPickerCompletion: (() -> Unit)? = null

    /** Called by the activity when the picker's file was written ([saved]) or abandoned. */
    fun finishPickerSave(saved: Boolean) {
        val completion = pendingPickerCompletion
        pendingPickerCompletion = null
        if (saved) completion?.invoke()
    }

    private fun saveWithLegacyPicker(fileName: String, mimeType: String, bytes: () -> ByteArray): SaveResult {
        val saver = legacyDocumentSaver ?: return SaveResult(false, "")
        return if (saver(fileName, mimeType, bytes())) SaveResult(true, "", awaitingPicker = true) else SaveResult(false, "")
    }

    private fun sanitizeFileName(raw: String, fallbackExt: String): String {
        val cleaned = raw
            .replace("..", "_")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .take(72)
        val base = cleaned.ifBlank { "export_${System.currentTimeMillis()}" }
        return if (base.contains('.')) base else "$base.$fallbackExt"
    }

    fun savePngToGallery(
        context: Context,
        bitmap: Bitmap,
        rawFileName: String
    ): SaveResult {
        val fileName = sanitizeFileName(rawFileName, "png")
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$SUBFOLDER")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return SaveResult(false, "")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                            throw IllegalStateException("PNG compression failed")
                        }
                    } ?: throw IllegalStateException("Unable to open MediaStore output stream")
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    // Only a published item (exactly one row updated) counts as saved.
                    val published = resolver.update(uri, values, null, null)
                    if (published != 1) throw IllegalStateException("MediaStore publish updated $published rows")
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
                SaveResult(true, "Pictures/$SUBFOLDER/$fileName")
            } else {
                saveWithLegacyPicker(fileName, "image/png") {
                    java.io.ByteArrayOutputStream().also { out ->
                        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                            throw IllegalStateException("PNG compression failed")
                        }
                    }.toByteArray()
                }
            }
        }.getOrElse { SaveResult(false, "") }
    }

    fun saveGifToGallery(
        context: Context,
        sourceGifFile: File,
        rawFileName: String
    ): SaveResult {
        val fileName = sanitizeFileName(rawFileName, "gif")
        return runCatching {
            val bytes = sourceGifFile.readBytes()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/gif")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$SUBFOLDER")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return SaveResult(false, "")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        out.write(bytes)
                    } ?: throw IllegalStateException("Unable to open MediaStore output stream")
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    // Only a published item (exactly one row updated) counts as saved.
                    val published = resolver.update(uri, values, null, null)
                    if (published != 1) throw IllegalStateException("MediaStore publish updated $published rows")
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
                SaveResult(true, "Pictures/$SUBFOLDER/$fileName")
            } else {
                saveWithLegacyPicker(fileName, "image/gif") { bytes }
            }
        }.getOrElse { SaveResult(false, "") }
    }

    fun saveTextDocumentToDownloads(
        context: Context,
        content: String,
        rawFileName: String,
        mimeType: String
    ): SaveResult {
        val fallbackExt = when {
            mimeType.contains("html") -> "html"
            mimeType.contains("csv") -> "csv"
            mimeType.contains("json") -> "json"
            else -> "txt"
        }
        val fileName = sanitizeFileName(rawFileName, fallbackExt)
        val bytes = content.toByteArray(Charsets.UTF_8)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return SaveResult(false, "")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        out.write(bytes)
                    } ?: throw IllegalStateException("Unable to open MediaStore Downloads stream")
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    // Only a published item (exactly one row updated) counts as saved.
                    val published = resolver.update(uri, values, null, null)
                    if (published != 1) throw IllegalStateException("MediaStore publish updated $published rows")
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
                SaveResult(true, "Downloads/$SUBFOLDER/$fileName")
            } else {
                saveWithLegacyPicker(fileName, mimeType) { bytes }
            }
        }.getOrElse { SaveResult(false, "") }
    }
}
