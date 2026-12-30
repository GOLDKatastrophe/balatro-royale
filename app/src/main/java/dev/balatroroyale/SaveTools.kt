// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Local save management for the launcher: export, import and delete.
 * Anything that overwrites or deletes saves first keeps a zip of the old ones
 * in files/cloud_backup/, next to the copies cloud conflicts leave there.
 */
object SaveTools {
    /** What a backup holds: Balatro's own files, not the app's helpers. */
    private fun isSaveFile(rel: String) =
        rel == "settings.jkr" || Regex("""[123]/[a-z_]+\.jkr""").matches(rel)

    fun hasSaves(ctx: Context): Boolean = saveFiles(ctx).isNotEmpty()

    private fun saveFiles(ctx: Context): List<Pair<String, File>> {
        val root = Game.saveDir(ctx)
        return root.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(root).path.replace(File.separatorChar, '/') to it }
            .filter { isSaveFile(it.first) }
            .toList()
    }

    fun suggestedName(): String =
        "Balatro saves " + SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date()) + ".zip"

    suspend fun exportTo(ctx: Context, uri: Uri) = withContext(Dispatchers.IO) {
        val out = ctx.contentResolver.openOutputStream(uri) ?: throw IOException(t("Could not write there"))
        out.use { zipSaves(ctx, it) }
    }

    suspend fun importFrom(ctx: Context, uri: Uri): Int = withContext(Dispatchers.IO) {
        // Read the whole archive first: a bad file must not leave half a restore.
        val entries = (ctx.contentResolver.openInputStream(uri) ?: throw IOException(t("Could not open that file")))
            .use { readSaveZip(it) }
        if (entries.isEmpty()) throw IOException(t("That zip has no Balatro saves in it"))
        keepSafetyCopy(ctx, "before-restore")
        val root = Game.saveDir(ctx)
        for ((rel, bytes) in entries) {
            val f = File(root, rel).apply { parentFile!!.mkdirs() }
            val tmp = File(f.path + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
        entries.size
    }

    suspend fun deleteLocal(ctx: Context) = withContext(Dispatchers.IO) {
        keepSafetyCopy(ctx, "before-delete")
        saveFiles(ctx).forEach { it.second.delete() }
        // Forget what was synced, so the next pull treats Cloud as the source.
        File(ctx.filesDir, "cloud_sync_state.json").delete()
    }

    fun keepSafetyCopy(ctx: Context, tag: String) {
        if (!hasSaves(ctx)) return
        val dir = File(ctx.filesDir, "cloud_backup").apply { mkdirs() }
        File(dir, "$tag-${System.currentTimeMillis()}.zip").outputStream().use { zipSaves(ctx, it) }
    }

    private fun zipSaves(ctx: Context, out: OutputStream) {
        ZipOutputStream(out.buffered()).use { zip ->
            for ((rel, f) in saveFiles(ctx)) {
                zip.putNextEntry(ZipEntry(rel).apply { time = f.lastModified() })
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** Accepts our own exports and zips of a PC's %AppData%\Balatro (any folder depth). */
    private fun readSaveZip(input: InputStream): List<Pair<String, ByteArray>> {
        val found = mutableListOf<Pair<String, ByteArray>>()
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val parts = e.name.replace('\\', '/').split('/')
                val rel = when {
                    parts.size >= 2 && parts[parts.size - 2] in setOf("1", "2", "3") ->
                        parts[parts.size - 2] + "/" + parts.last()
                    else -> parts.last()
                }
                if (isSaveFile(rel)) found += rel to zip.readBytes()
            }
        }
        return found
    }
}
