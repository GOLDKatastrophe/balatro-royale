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
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/**
 * Turns whatever the player supplies into <filesDir>/game/Balatro.love.
 *
 * Accepted:
 *   Balatro.exe          Windows build: LÖVE's exe with the game zip appended.
 *                        The zip's own offsets count from the zip's start, so
 *                        the exe prefix is located via the end-of-central-
 *                        directory record and cut off, leaving a clean .love.
 *   Balatro.app, zipped  macOS build: the game is the nested
 *                        Contents/Resources/Balatro.love.
 *   Balatro.love         used as-is.
 */
object GameInstaller {

    class NotBalatroException(message: String) : IOException(message)

    suspend fun installFromUri(ctx: Context, uri: Uri): Unit = withContext(Dispatchers.IO) {
        val tmp = File(ctx.cacheDir, "import.bin")
        try {
            (ctx.contentResolver.openInputStream(uri) ?: throw IOException(t("Could not open the selected file")))
                .use { input -> tmp.outputStream().use { input.copyTo(it, 1 shl 16) } }
            installFromFile(ctx, tmp)
        } finally {
            tmp.delete()
        }
    }

    suspend fun installFromFile(ctx: Context, src: File): Unit = withContext(Dispatchers.IO) {
        val dest = Game.gameFile(ctx).apply { parentFile!!.mkdirs() }
        val staging = File(dest.parentFile, "$GAME_STAGING")
        try {
            val prefix = zipPrefixLength(src)
                ?: throw NotBalatroException(t("That file is not Balatro (no game archive inside)."))
            src.inputStream().use { input ->
                input.skipFully(prefix)
                staging.outputStream().use { input.copyTo(it, 1 shl 16) }
            }

            ZipFile(staging).use { zip ->
                if (zip.getEntry("main.lua") == null) {
                    val nested = zip.entries().asSequence()
                        .firstOrNull { it.name.endsWith("Contents/Resources/Balatro.love") }
                        ?: throw NotBalatroException(t("No main.lua or Balatro.love inside that file."))
                    val inner = File(ctx.cacheDir, "nested.love")
                    zip.getInputStream(nested).use { i -> inner.outputStream().use { i.copyTo(it, 1 shl 16) } }
                    try {
                        return@withContext installFromFile(ctx, inner)
                    } finally {
                        inner.delete()
                    }
                }
                if (zip.getEntry("version.jkr") == null) {
                    throw NotBalatroException(t("That LÖVE game is not Balatro (no version.jkr)."))
                }
            }

            val patched = File(dest.parentFile, "$GAME_STAGING.patched")
            try {
                GamePatch.writePatched(staging, patched)
                if (!patched.renameTo(dest)) patched.copyTo(dest, overwrite = true)
            } finally {
                patched.delete()
            }
        } finally {
            staging.delete()
        }
    }

    /**
     * Re-applies GamePatch to an installed copy that predates the current
     * patch, or always when [force] (the launcher's "Re-apply Android fixes").
     */
    suspend fun ensurePatched(ctx: Context, force: Boolean = false): Unit = withContext(Dispatchers.IO) {
        val game = Game.gameFile(ctx)
        if (!game.isFile || (!force && GamePatch.isPatched(game))) return@withContext
        val patched = File(game.parentFile, "$GAME_STAGING.patched")
        try {
            GamePatch.writePatched(game, patched)
            if (!patched.renameTo(game)) patched.copyTo(game, overwrite = true)
        } finally {
            patched.delete()
        }
    }

    /** Removes the installed game; saves are untouched. */
    suspend fun uninstall(ctx: Context): Unit = withContext(Dispatchers.IO) {
        Game.gameFile(ctx).parentFile?.deleteRecursively()
    }

    /** The game's own version string (e.g. "1.0.1o-FULL"), or null. */
    fun installedVersion(ctx: Context): String? = runCatching {
        ZipFile(Game.gameFile(ctx)).use { zip ->
            val e = zip.getEntry("version.jkr") ?: return null
            zip.getInputStream(e).bufferedReader().use { it.readLine() }?.trim()?.takeIf { it.length in 1..40 }
        }
    }.getOrNull()

    private const val GAME_STAGING = "Balatro.love.part"

    /** Bytes before the zip: 0 for a .love, the PE size for a fused .exe, null if no zip. */
    private fun zipPrefixLength(f: File): Long? = RandomAccessFile(f, "r").use { raf ->
        val len = raf.length()
        if (len < 22) return null
        val tailLen = minOf(len, 22L + 65_535L).toInt()
        val tail = ByteArray(tailLen)
        raf.seek(len - tailLen)
        raf.readFully(tail)
        for (i in tailLen - 22 downTo 0) {
            if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4b.toByte() &&
                tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()
            ) {
                val cdSize = le32(tail, i + 12)
                val cdOffset = le32(tail, i + 16)
                val eocdPos = len - tailLen + i
                val prefix = eocdPos - cdSize - cdOffset
                return if (prefix >= 0) prefix else null
            }
        }
        null
    }

    private fun le32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xff) or ((b[o + 1].toLong() and 0xff) shl 8) or
            ((b[o + 2].toLong() and 0xff) shl 16) or ((b[o + 3].toLong() and 0xff) shl 24)

    private fun InputStream.skipFully(n: Long) {
        var left = n
        while (left > 0) {
            val s = skip(left)
            if (s > 0) left -= s
            else if (read() == -1) throw IOException(t("Unexpected end of file")) else left--
        }
    }
}
