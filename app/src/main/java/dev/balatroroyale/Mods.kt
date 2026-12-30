// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Mods, loaded by Lovely (MIT, linked into the arm64 LuaJIT; see
 * love/src/jni/lovely). They live in save/Balatro/Mods, the same place as
 * %AppData%/Balatro/Mods on a PC, so mod folders copy over as they are.
 * Lovely only starts when the game process sets LOVELY_MOD_DIR, which
 * [BalatroActivity] does when [Settings.mods] is on. Nothing here is
 * bundled: the player adds Steamodded and other mods from their own files.
 */
object Mods {
    /** Lovely's own logs and patched-source dumps, inside the mods folder. */
    private const val LOVELY_DIR = "lovely"

    /** The patched LuaJIT is built for arm64 only. */
    val supported: Boolean get() = android.os.Process.is64Bit()

    fun dir(ctx: Context) = File(Game.saveDir(ctx), "Mods")

    // --- Steam Cloud while mods are on -----------------------------------------

    /** Sync everything as usual, modded or not. */
    const val CLOUD_SYNC = 0
    /** No pulls or pushes while mods are on. */
    const val CLOUD_PAUSE = 1
    /** Profiles 1 and 2 sync; profile 3 stays on the device. */
    const val CLOUD_SKIP_3 = 2

    private fun active(ctx: Context): Boolean = supported && Settings(ctx).mods

    private fun cloudMode(ctx: Context): Int = Settings(ctx).modsCloud.let { if (it < 0) CLOUD_PAUSE else it }

    /** Profile slots Steam Cloud may touch right now. */
    fun syncedSlots(ctx: Context): Set<Int> = when {
        !active(ctx) -> setOf(1, 2, 3)
        else -> when (cloudMode(ctx)) {
            CLOUD_SYNC -> setOf(1, 2, 3)
            CLOUD_SKIP_3 -> setOf(1, 2)
            else -> emptySet()
        }
    }

    /** A short note for the launcher and the panel when mods limit syncing, else null. */
    fun cloudNote(ctx: Context): String? = when {
        !active(ctx) -> null
        else -> when (cloudMode(ctx)) {
            CLOUD_SYNC -> null
            CLOUD_SKIP_3 -> t("Profile 3 isn't synced while mods are on")
            else -> t("Steam Cloud is paused while mods are on")
        }
    }

    // --- saves from before mods ------------------------------------------------

    private fun snapshotDir(ctx: Context) = File(ctx.filesDir, "before_mods")

    /** When the saves from before mods were kept, or null if there's no copy. */
    fun snapshotTime(ctx: Context): Long? =
        snapshotDir(ctx).takeIf { File(it, ".done").isFile }?.let { File(it, ".done").lastModified() }

    /** Keeps a copy of profiles 1-3 as they are, for going back when mods are turned off. */
    fun takeSnapshot(ctx: Context) {
        val dir = snapshotDir(ctx).apply { deleteRecursively(); mkdirs() }
        val saves = Game.saveDir(ctx)
        for (p in 1..3) File(saves, "$p").listFiles { f -> f.name.endsWith(".jkr") }.orEmpty().forEach {
            it.copyTo(File(dir, "$p/${it.name}"), overwrite = true)
        }
        File(dir, ".done").writeText("")
    }

    /**
     * Puts profiles 1-3 back as they were in the snapshot. The current saves
     * are zipped into the app's backups first.
     */
    fun restoreSnapshot(ctx: Context) {
        val dir = snapshotDir(ctx)
        check(File(dir, ".done").isFile) { t("There's no copy of your saves from before mods.") }
        SaveTools.keepSafetyCopy(ctx, "before-going-back-from-mods")
        val saves = Game.saveDir(ctx)
        for (p in 1..3) {
            val slot = File(saves, "$p")
            slot.listFiles { f -> f.name.endsWith(".jkr") }.orEmpty().forEach { it.delete() }
            File(dir, "$p").listFiles().orEmpty().forEach { it.copyTo(File(slot, it.name), overwrite = true) }
        }
        dropSnapshot(ctx)
    }

    fun dropSnapshot(ctx: Context) { snapshotDir(ctx).deleteRecursively() }

    /** Installed mod folders (and loose zip mods), by name. */
    fun installed(ctx: Context): List<String> =
        dir(ctx).listFiles().orEmpty()
            .filter { it.name != LOVELY_DIR && !it.name.startsWith(".") && (it.isDirectory || it.name.endsWith(".zip")) }
            .map { it.name }
            .sortedBy { it.lowercase() }

    fun remove(ctx: Context, name: String) {
        val f = File(dir(ctx), name)
        require(f.canonicalFile.parentFile == dir(ctx).canonicalFile) { t("Not a mod: %s", name) }
        f.deleteRecursively()
    }

    /**
     * Unpacks a mod's zip into the mods folder and returns its folder name.
     * A zip with everything under one folder (a GitHub release, for example)
     * keeps that folder; otherwise the zip's own name is used.
     */
    fun installZip(ctx: Context, uri: Uri): String {
        val zipName = displayName(ctx, uri)?.removeSuffix(".zip")?.takeIf { it.isNotBlank() } ?: "mod"
        val names = mutableListOf<String>()
        ctx.contentResolver.openInputStream(uri)!!.use { input ->
            ZipInputStream(input).use { zip ->
                generateSequence { zip.nextEntry }.forEach { names += it.name }
            }
        }
        require(names.isNotEmpty()) { t("That zip is empty.") }
        val tops = names.map { it.trimStart('/').substringBefore('/') }.toSet()
        val single = tops.size == 1 && names.all { it.trimStart('/').contains('/') }
        val folder = if (single) tops.first() else zipName
        val strip = if (single) "$folder/" else ""
        require(folder != LOVELY_DIR && folder.isNotBlank() && !folder.startsWith(".")) { t("That zip can't be used as a mod.") }

        val mods = dir(ctx).apply { mkdirs() }
        val target = File(mods, folder)
        val tmp = File(mods, ".installing-$folder").apply { deleteRecursively(); mkdirs() }
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { input ->
                ZipInputStream(input).use { zip ->
                    while (true) {
                        val e = zip.nextEntry ?: break
                        val rel = e.name.trimStart('/').removePrefix(strip)
                        if (rel.isEmpty()) continue
                        val out = File(tmp, rel)
                        // No entries outside the mod's folder.
                        require(out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) { t("That zip has unsafe paths.") }
                        if (e.isDirectory) out.mkdirs()
                        else {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { zip.copyTo(it) }
                        }
                    }
                }
            }
            target.deleteRecursively()
            check(tmp.renameTo(target)) { t("Couldn't move the mod into place.") }
        } finally {
            tmp.deleteRecursively()
        }
        return folder
    }

    private fun displayName(ctx: Context, uri: Uri): String? =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
}
