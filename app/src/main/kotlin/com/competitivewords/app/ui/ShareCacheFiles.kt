package com.competitivewords.app.ui

import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Names for exported files handed to other apps. Each export gets its own file, so a recipient
 * who opens an earlier share never reads a later export that reused the same path.
 */
internal object ShareCacheFiles {

    private val STALE_AFTER_MS = TimeUnit.DAYS.toMillis(1)

    /** A short token that makes each export's file name unique. */
    fun uniqueToken(): String = UUID.randomUUID().toString().replace("-", "").take(12)

    /**
     * Deletes export files in [dir] older than a day, so per-export names don't grow the cache
     * without bound. Recent files stay, since a recipient may still be reading them.
     */
    fun pruneStale(dir: File, nowMs: Long = System.currentTimeMillis()) {
        dir.listFiles()?.forEach { f ->
            if (f.isFile && nowMs - f.lastModified() > STALE_AFTER_MS) f.delete()
        }
    }
}
