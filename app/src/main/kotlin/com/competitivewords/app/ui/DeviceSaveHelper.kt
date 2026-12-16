package com.competitivewords.app.ui

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream

/**
 * Zero-permission Scoped Storage helper for saving match exports directly to the device:
 * - PNG cards, Word Search/Crossword sheets, and Animated Replay GIFs -> `Pictures/CompetitiveWords`
 * - Interactive HTML replays/puzzles, Text reports, CSV turn logs, JSON archives -> `Downloads/CompetitiveWords`
 *
 * Uses MediaStore on Android 10+ (API 29+) and app-scoped external storage on API 26–28,
 * requiring zero storage permissions in compliance with Google Play policies.
 */
object DeviceSaveHelper {

    private const val SUBFOLDER = "CompetitiveWords"

    data class SaveResult(
        val success: Boolean,
        val locationLabel: String
    )

    private fun sanitizeFileName(raw: String, fallbackExt: String): String {
        val cleaned = raw
            .replace("..", "_")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .take(72)
        val base = cleaned.ifBlank { "export_${System.currentTimeMillis()}" }
        return if (base.contains('.')) base else "$base.$fallbackExt"
    }

    /**
     * Writes to a sibling temporary file and moves it over [target] only after the write and close
     * succeed, so a failed export never destroys an earlier one.
     */
    private fun writeReplacingAtomically(target: File, write: (java.io.OutputStream) -> Unit) {
        val temp = File(target.parentFile, ".${target.name}.tmp")
        try {
            FileOutputStream(temp).use { out ->
                write(out)
                out.fd.sync()
            }
            if (!temp.renameTo(target)) {
                // renameTo may refuse to replace on some filesystems; retry after removing the old file.
                if ((target.exists() && !target.delete()) || !temp.renameTo(target)) throw java.io.IOException("Could not replace ${target.name}")
            }
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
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
                val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
                val dir = File(baseDir, SUBFOLDER).apply { mkdirs() }
                val outFile = File(dir, fileName)
                writeReplacingAtomically(outFile) { fos ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                        throw IllegalStateException("PNG compression failed")
                    }
                }
                SaveResult(true, "$SUBFOLDER/$fileName")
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
                val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
                val dir = File(baseDir, SUBFOLDER).apply { mkdirs() }
                val outFile = File(dir, fileName)
                writeReplacingAtomically(outFile) { it.write(bytes) }
                SaveResult(true, "$SUBFOLDER/$fileName")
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
                val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
                val dir = File(baseDir, SUBFOLDER).apply { mkdirs() }
                val outFile = File(dir, fileName)
                writeReplacingAtomically(outFile) { it.write(bytes) }
                SaveResult(true, "$SUBFOLDER/$fileName")
            }
        }.getOrElse { SaveResult(false, "") }
    }
}
