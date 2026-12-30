// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale.steam

import android.content.Context
import dev.balatroroyale.Game
import dev.balatroroyale.GameInstaller
import `in`.dragonbra.javasteam.depotdownloader.DepotDownloader
import `in`.dragonbra.javasteam.depotdownloader.IDownloadListener
import `in`.dragonbra.javasteam.depotdownloader.data.AppItem
import `in`.dragonbra.javasteam.depotdownloader.data.DownloadItem
import `in`.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest
import `in`.dragonbra.javasteam.steam.handlers.steamapps.SteamApps
import `in`.dragonbra.javasteam.types.KeyValue
import android.util.Log
import dev.balatroroyale.t
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Downloads Balatro from Steam's CDN with JavaSteam's DepotDownloader, which
 * handles depot keys, manifest decryption and chunk decompression natively.
 * Ownership is Steam's call: without a licence the depot key is refused and
 * this throws.
 *
 * Takes the Windows depot: Balatro.exe carries the complete game, and
 * GameInstaller already knows how to cut the .love out of it.
 *
 * Only Balatro's own depots are requested. Left to itself DepotDownloader also
 * takes every shared depot the app lists (228989, Steamworks Common
 * Redistributables: DirectX/VC++ installers, far bigger than the game), the
 * same depots the FF7/FF8 Android ports skip: no manifest of their own.
 */
object SteamDownload {

    // JavaSteam does blocking network I/O on the calling thread.
    suspend fun downloadAndInstall(ctx: Context, onProgress: (Float, String) -> Unit): Unit =
        withContext(Dispatchers.IO) { download(ctx, onProgress) }

    private suspend fun download(ctx: Context, onProgress: (Float, String) -> Unit) {
        SteamSession.ensureLoggedOn(ctx)
        val client = SteamSession.requireClient()
        val licenses = SteamSession.awaitLicenses()

        onProgress(-1f, t("Finding the game on Steam…"))
        val depots = gameDepots(client.getHandler(SteamApps::class.java)!!)
        Log.i(TAG, "downloading depots $depots")

        val dir = File(ctx.noBackupFilesDir, "depot").apply { deleteRecursively(); mkdirs() }
        var failure: Throwable? = null

        val listener = object : IDownloadListener {
            override fun onStatusUpdate(message: String) = onProgress(-1f, message)
            override fun onChunkCompleted(depotId: Int, depotPercentComplete: Float, compressedBytes: Long, uncompressedBytes: Long) =
                onProgress(depotPercentComplete, t("Downloading"))
            override fun onDownloadFailed(item: DownloadItem, error: Throwable) {
                failure = error
            }
        }

        try {
            withContext(Dispatchers.IO) {
                DepotDownloader(
                    steamClient = client,
                    licenses = licenses,
                    androidEmulation = true,
                ).use { dd ->
                    dd.addListener(listener)
                    dd.add(AppItem(
                        appId = Game.STEAM_APP_ID,
                        installDirectory = dir.absolutePath,
                        os = "windows",
                        depot = depots,
                    ))
                    dd.finishAdding()
                    dd.getCompletion().await()
                    dd.removeListener(listener)
                }
            }
            failure?.let { throw it }

            val found = dir.walkTopDown().firstOrNull { it.isFile && it.name.equals("Balatro.exe", true) }
                ?: dir.walkTopDown().firstOrNull { it.isFile && it.name.equals("Balatro.love", true) }
                ?: throw SteamException(t("The download finished but contained no Balatro.exe"))
            onProgress(1f, t("Installing"))
            GameInstaller.installFromFile(ctx, found)
        } catch (e: CancellationException) {
            throw e // the player pressed Cancel; not a Steam refusal
        } catch (e: SteamException) {
            throw e
        } catch (e: GameInstaller.NotBalatroException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "depot download failed", e)
            val msg = e.message.orEmpty()
            throw SteamException(
                if ("not available from this account" in msg || "decryption key" in msg.lowercase())
                    t("Steam refused the download. Does this account own Balatro?")
                else t("The download failed: %s", msg.ifBlank { e.javaClass.simpleName }),
                cause = e,
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    private const val TAG = "BalatroSteam"

    /**
     * Balatro's own Windows depots from the app's product info: those with a
     * public manifest of their own, for Windows (or every OS), in English (or
     * every language). Shared redistributable depots have no manifest here.
     */
    private suspend fun gameDepots(apps: SteamApps): List<Int> {
        val appId = Game.STEAM_APP_ID
        val tokens = apps.picsGetAccessTokens(appId).await()
        val request = PICSRequest(appId).apply { tokens.appTokens[appId]?.let { accessToken = it } }
        val info = apps.picsGetProductInfo(request).await()
            .results.firstNotNullOfOrNull { it.apps[appId] }
            ?: throw SteamException(t("Steam sent no information about Balatro"))
        val depots = info.keyValues["depots"]
        val ids = depots.children.mapNotNull { d ->
            val id = d.name?.toIntOrNull() ?: return@mapNotNull null
            if (d["depotfromapp"] != KeyValue.INVALID) return@mapNotNull null
            if (d["manifests"]["public"]["gid"].value.isNullOrBlank()) return@mapNotNull null
            val os = d["config"]["oslist"].value.orEmpty()
            if (os.isNotBlank() && "windows" !in os.split(",")) return@mapNotNull null
            val lang = d["config"]["language"].value.orEmpty()
            if (lang.isNotBlank() && lang != "english") return@mapNotNull null
            id
        }
        if (ids.isEmpty()) throw SteamException(t("Steam lists no Windows download for Balatro"))
        return ids
    }
}
