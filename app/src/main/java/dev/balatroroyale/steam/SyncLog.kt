// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale.steam

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A plain-text record of every cloud pull and push, file by file:
 * what this device had, what it last synced (base), what the cloud had,
 * and what was done. Lives in files/cloud_log.txt; the launcher shows the
 * latest entries under Steam Cloud > Sync history. Hashes are the first 8
 * hex digits of each file's SHA-1, enough to tell versions apart.
 */
object SyncLog {
    private const val KEEP_LINES = 400

    fun file(ctx: Context) = File(ctx.filesDir, "cloud_log.txt")

    @Synchronized
    fun add(ctx: Context, vararg lines: String) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val f = file(ctx)
        f.appendText(lines.joinToString("") { "$stamp  $it\n" })
        if (f.length() > KEEP_LINES * 160L) {
            val kept = f.readLines().takeLast(KEEP_LINES)
            f.writeText(kept.joinToString("\n", postfix = "\n"))
        }
    }

    /** The newest [n] entries, newest first. */
    fun latest(ctx: Context, n: Int): List<String> =
        file(ctx).takeIf { it.isFile }?.readLines()?.takeLast(n)?.reversed().orEmpty()

    fun short(sha: String?) = sha?.take(8) ?: "none"
}
