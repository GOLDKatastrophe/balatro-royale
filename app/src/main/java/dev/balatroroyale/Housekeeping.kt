// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Keeps the app's own leftovers small; runs each time the launcher opens.
 * Saves themselves are never touched here.
 *
 * - cache/update: the downloaded update. Once the app is running, it has
 *   either been installed or been abandoned.
 * - files/cloud_backup: the copies kept when a sync conflict, a restore, a
 *   delete or going back from mods replaces saves. Each is a few KB; entries
 *   from the last 30 days stay, and always the newest 10.
 * - Mods/lovely/log: Lovely writes a new log every launch; the newest 10 stay.
 */
object Housekeeping {
    private const val DAY = 24L * 60 * 60 * 1000
    private const val BACKUP_DAYS = 30
    private const val KEEP_NEWEST = 10

    fun run(ctx: Context) = runCatching {
        File(ctx.cacheDir, "update").deleteRecursively()
        prune(File(ctx.filesDir, "cloud_backup"), maxAgeMs = BACKUP_DAYS * DAY)
        prune(File(Mods.dir(ctx), "lovely/log"), maxAgeMs = null)
    }.onFailure { Log.w("Housekeeping", "cleanup failed", it) }

    /** Keeps the newest [KEEP_NEWEST] entries, plus any younger than [maxAgeMs]. */
    private fun prune(dir: File, maxAgeMs: Long?) {
        val entries = dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }
        val now = System.currentTimeMillis()
        entries.drop(KEEP_NEWEST)
            .filter { maxAgeMs == null || now - it.lastModified() > maxAgeMs }
            .forEach { it.deleteRecursively() }
    }
}
