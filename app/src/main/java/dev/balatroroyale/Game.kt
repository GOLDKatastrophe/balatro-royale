// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.content.Context
import java.io.File

/** Where the game and its saves live. One place, so nothing disagrees. */
object Game {
    const val STEAM_APP_ID = 2379780

    /**
     * Named Balatro.love on purpose: Balatro's conf.lua sets no identity, so
     * LÖVE derives it from the archive name, and the identity is the save
     * folder's name. Renaming this file would move every save.
     */
    const val GAME_FILE_NAME = "Balatro.love"
    private const val IDENTITY = "Balatro"

    fun gameFile(ctx: Context) = File(ctx.filesDir, "game/$GAME_FILE_NAME")

    fun isInstalled(ctx: Context) = gameFile(ctx).let { it.isFile && it.length() > 0 }

    /**
     * Balatro's conf.lua does not set t.externalstorage, so LÖVE saves to
     * internal storage: filesDir/save/<identity>. (Checked on a device:
     * settings.jkr and 1/{meta,profile,save}.jkr land there.)
     */
    fun saveDir(ctx: Context): File = File(ctx.filesDir, "save/$IDENTITY")
}
