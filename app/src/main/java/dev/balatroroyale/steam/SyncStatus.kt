// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale.steam

import android.content.Context

/** When saves last reached or came from Steam Cloud, for the launcher. */
object SyncStatus {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("sync_status", Context.MODE_PRIVATE)

    fun recordOk(ctx: Context, r: CloudSaves.Report) {
        prefs(ctx).edit()
            .putLong("last_ok", System.currentTimeMillis())
            .putInt("conflicts", prefs(ctx).getInt("conflicts", 0) + r.conflicts)
            .remove("last_error")
            .apply()
    }

    fun recordError(ctx: Context, message: String) {
        prefs(ctx).edit().putString("last_error", message).apply()
    }

    fun lastOk(ctx: Context): Long = prefs(ctx).getLong("last_ok", 0)
    fun lastError(ctx: Context): String? = prefs(ctx).getString("last_error", null)
    fun conflicts(ctx: Context): Int = prefs(ctx).getInt("conflicts", 0)
    fun clearConflicts(ctx: Context) = prefs(ctx).edit().remove("conflicts").apply()
}
