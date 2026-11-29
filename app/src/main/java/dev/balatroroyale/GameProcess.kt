// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.app.ActivityManager
import android.content.Context

/** The engine runs in the ":game" process; the launcher asks whether it is alive. */
object GameProcess {
    fun isRunning(ctx: Context): Boolean {
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return false
        val name = ctx.packageName + ":game"
        return am.runningAppProcesses.orEmpty().any { it.processName == name }
    }
}
