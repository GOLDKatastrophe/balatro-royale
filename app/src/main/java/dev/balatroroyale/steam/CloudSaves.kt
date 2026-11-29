// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale.steam

import android.content.Context
import android.os.Build
import android.util.Log
import dev.balatroroyale.Game
import dev.balatroroyale.Mods
import `in`.dragonbra.javasteam.enums.EResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Headers.Companion.toHeaders
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.random.Random

/**
 * Two-way sync of Balatro's save files with Steam Cloud.
 *
 * Remote names are LEARNED from Steam's file list, never hardcoded: Auto-Cloud
 * stores a root token and folder prefix in front of each name (for example
 * "%WinAppDataRoaming%Balatro/" + "1/profile.jkr"), and Steam's change list
 * hands those back as pathPrefixes + filename. Locally Balatro always uses
 * "<profile>/<kind>.jkr" under its save directory.
 *
 * Merge rule, per file, against the copy recorded at the last successful
 * sync (the "base": its SHA-1 in the state file, and the file itself in
 * files/cloud_base/). Balatro rewrites a save with its keys in a new order
 * even when nothing changed, so "same" means same contents ([SaveContent]),
 * not same bytes:
 *   cloud same as local            in sync
 *   local same as base, or none    only the cloud changed  -> download
 *   cloud same as base             only this device changed -> push later
 *   otherwise                      both changed: the newer timestamp wins and
 *                                  the other copy goes to files/cloud_backup/
 *
 * settings.jkr is deliberately NOT synced: it holds display and control
 * settings that belong to each device.
 */
object CloudSaves {
    private const val TAG = "BalatroSteam"

    private val TRACKED = (1..3).flatMap { p -> listOf("meta", "profile", "save").map { "$p/$it.jkr" } }
    private val REMOTE_RE = Regex("""(?:^|[/\\%])([123])([/\\])(meta|profile|save)\.jkr$""")

    /**
     * Used only for a save slot Steam has never held AND when no other Balatro
     * file is in the cloud to copy the prefix from. Matches how the Windows
     * build's Auto-Cloud names its files; verify against a real listing.
     */
    private const val DEFAULT_PREFIX = "%WinAppDataRoaming%Balatro/"

    private val mutex = Mutex()

    data class Report(val downloaded: Int = 0, val uploaded: Int = 0, val conflicts: Int = 0)

    private data class RemoteFile(val name: String, val sha: String, val timestampMs: Long)

    // JavaSteam does blocking network I/O on the calling thread.
    suspend fun pull(ctx: Context): Report = withContext(Dispatchers.IO) { logged(ctx, "pull") { pullLocked(ctx) } }

    suspend fun push(ctx: Context): Report = withContext(Dispatchers.IO) { logged(ctx, "push") { pushLocked(ctx) } }

    private inline fun logged(ctx: Context, what: String, block: () -> Report): Report =
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            SyncLog.add(ctx, "$what  stopped before finishing")
            throw e
        } catch (e: Exception) {
            SyncLog.add(ctx, "$what  failed: ${e.message ?: e.javaClass.simpleName}")
            throw e
        }

    /** The slot a tracked path belongs to ("2/meta.jkr" -> 2). */
    private fun slotOf(rel: String) = rel.substringBefore('/').toIntOrNull()

    private suspend fun pullLocked(ctx: Context): Report = mutex.withLock {
        val slots = Mods.syncedSlots(ctx)
        if (slots.isEmpty()) return@withLock Report().also {
            Log.i(TAG, "cloud pull: paused while mods are on")
            SyncLog.add(ctx, "pull  skipped: paused while mods are on")
        }
        SteamSession.ensureLoggedOn(ctx)
        val log = mutableListOf<String>()
        val dir = Game.saveDir(ctx)
        val state = State.load(ctx)
        var down = 0
        var conflicts = 0

        for (rf in listRemote()) {
            val rel = toLocal(rf.name) ?: continue
            state.remote[rel] = rf.name
            val local = File(dir, rel)
            val localSha = local.sha1OrNull()
            val base = state.base[rel]
            fun note(action: String) {
                log += "pull  $rel  $action  device=${SyncLog.short(localSha)} base=${SyncLog.short(base)} " +
                    "cloud=${SyncLog.short(rf.sha)} (cloud saved ${stamp(rf.timestampMs)})"
            }
            if (slotOf(rel) !in slots) { note("skipped: not synced while mods are on"); continue }

            val localBytes = if (localSha != null) local.readBytes() else null
            val baseBytes = baseCopy(ctx, rel, base)
            // The device copy only differs from the last sync by how it was written.
            val deviceRewritten = localBytes != null && localSha != base && baseBytes != null && SaveContent.same(localBytes, baseBytes)
            when {
                rf.sha == localSha -> { setBase(ctx, state, rel, rf.sha, localBytes); note("same") }
                localBytes == null || localSha == base || deviceRewritten -> {
                    val cloudBytes = download(rf.name)
                    if (localBytes != null && SaveContent.same(localBytes, cloudBytes)) {
                        // Same save, written differently: take the cloud's bytes so both sides match exactly.
                        writeAtomic(local, cloudBytes)
                        setBase(ctx, state, rel, rf.sha, cloudBytes)
                        note("same contents")
                    } else {
                        writeAtomic(local, cloudBytes)
                        setBase(ctx, state, rel, rf.sha, cloudBytes)
                        down++
                        note(if (deviceRewritten) "downloaded (device copy was only rewritten, not changed)" else "downloaded")
                    }
                }
                base == rf.sha -> note("kept device copy (changed here only; next push uploads it)")
                else -> {
                    val cloudBytes = download(rf.name)
                    if (SaveContent.same(localBytes, cloudBytes)) {
                        // Same save, written differently: take the cloud's bytes so both sides match exactly.
                        writeAtomic(local, cloudBytes)
                        setBase(ctx, state, rel, rf.sha, cloudBytes)
                        note("same contents")
                        continue
                    }
                    if (baseBytes != null && SaveContent.same(cloudBytes, baseBytes)) {
                        // Only rewritten in the cloud; the change is this device's.
                        setBase(ctx, state, rel, rf.sha, cloudBytes)
                        note("kept device copy (cloud copy was only rewritten; next push uploads this one)")
                        continue
                    }
                    conflicts++
                    if (rf.timestampMs > local.lastModified()) {
                        backup(ctx, rel, localBytes, "device")
                        writeAtomic(local, cloudBytes)
                        down++
                        note("conflict: cloud newer, downloaded (device copy in cloud_backup)")
                    } else {
                        backup(ctx, rel, cloudBytes, "cloud")
                        note("conflict: device newer, kept (cloud copy in cloud_backup)")
                    }
                    // Either way the cloud copy has now been seen; if the local
                    // copy won, the next push uploads it.
                    setBase(ctx, state, rel, rf.sha, cloudBytes)
                }
            }
        }
        state.save(ctx)
        SyncLog.add(ctx, *log.toTypedArray(), "pull  done: $down downloaded, $conflicts conflicts")
        Report(downloaded = down, conflicts = conflicts).also {
            Log.i(TAG, "cloud pull: $it")
            SyncStatus.recordOk(ctx, it)
        }
    }

    private suspend fun pushLocked(ctx: Context): Report = mutex.withLock {
        val dir = Game.saveDir(ctx)
        val state = State.load(ctx)

        val slots = Mods.syncedSlots(ctx)
        if (slots.isEmpty()) return@withLock Report().also {
            Log.i(TAG, "cloud push: paused while mods are on")
            SyncLog.add(ctx, "push  skipped: paused while mods are on")
        }
        // Changed files that the mods choice keeps off the cloud, for the record.
        val held = TRACKED.filter { slotOf(it) !in slots }.filter { rel ->
            File(dir, rel).sha1OrNull().let { it != null && it != state.base[rel] }
        }
        if (held.isNotEmpty()) SyncLog.add(ctx, *held.map { "push  $it  held back: not synced while mods are on" }.toTypedArray())
        val rewritten = mutableListOf<String>()
        val changed = TRACKED.filter { slotOf(it) in slots }.mapNotNull { rel ->
            val f = File(dir, rel)
            val bytes = if (f.isFile) f.readBytes() else return@mapNotNull null
            val sha = sha1Hex(bytes)
            if (sha == state.base[rel]) return@mapNotNull null
            // Rewritten by the game without any change: nothing to upload.
            val baseBytes = baseCopy(ctx, rel, state.base[rel])
            if (baseBytes != null && SaveContent.same(bytes, baseBytes)) { rewritten += rel; return@mapNotNull null }
            Triple(rel, bytes, sha)
        }
        if (rewritten.isNotEmpty()) SyncLog.add(ctx, *rewritten.map { "push  $it  not uploaded: rewritten by the game, contents unchanged" }.toTypedArray())
        if (changed.isEmpty()) return@withLock Report().also { SyncStatus.recordOk(ctx, it) }

        SteamSession.ensureLoggedOn(ctx)

        // Another device may have written since our pull. Keep its copy.
        val remote = listRemote().associateBy { toLocal(it.name) }
        remote.forEach { (rel, rf) -> if (rel != null) state.remote[rel] = rf.name }
        var conflicts = 0
        for ((rel, _, sha) in changed) {
            val rf = remote[rel] ?: continue
            if (rf.sha != state.base[rel] && rf.sha != sha) {
                val cloudBytes = runCatching { download(rf.name) }.getOrNull()
                val baseBytes = baseCopy(ctx, rel, state.base[rel])
                val real = cloudBytes == null || (!SaveContent.same(cloudBytes, bytesOf(changed, rel)) &&
                    (baseBytes == null || !SaveContent.same(cloudBytes, baseBytes)))
                if (real) {
                    conflicts++
                    cloudBytes?.let { backup(ctx, rel, it, "cloud") }
                }
            }
        }

        upload(changed.associate { (rel, bytes, _) -> remoteNameFor(rel, state) to bytes })
        SyncLog.add(ctx, *changed.map { (rel, _, sha) ->
            "push  $rel  uploaded  device=${SyncLog.short(sha)} base=${SyncLog.short(state.base[rel])} " +
                "cloud before=${SyncLog.short(remote[rel]?.sha)}"
        }.toTypedArray(), "push  done: ${changed.size} uploaded, $conflicts conflicts")
        changed.forEach { (rel, bytes, sha) -> setBase(ctx, state, rel, sha, bytes) }
        state.save(ctx)
        Report(uploaded = changed.size, conflicts = conflicts).also {
            Log.i(TAG, "cloud push: $it")
            SyncStatus.recordOk(ctx, it)
        }
    }

    // --- Steam Cloud ------------------------------------------------------------

    private suspend fun listRemote(): List<RemoteFile> {
        val list = SteamSession.cloud().getAppFileListChange(Game.STEAM_APP_ID).await()
        val prefixes = list.pathPrefixes
        return list.files.map { f ->
            val prefix = if (f.pathPrefixIndex < prefixes.size) prefixes[f.pathPrefixIndex] else ""
            RemoteFile(prefix + f.filename, hex(f.shaFile), f.timestamp.time)
        }
    }

    private suspend fun download(name: String): ByteArray {
        val info = SteamSession.cloud().clientFileDownload(Game.STEAM_APP_ID, name).await()
        if (info.encrypted) throw SteamException("$name is stored encrypted")
        if (info.urlHost.isEmpty()) throw SteamException("Steam returned no download URL for $name")

        val url = (if (info.useHttps) "https://" else "http://") + info.urlHost + info.urlPath
        val req = Request.Builder().url(url)
            .headers(info.requestHeaders.associate { it.name to it.value }.toHeaders())
            .build()
        val wire = withContext(Dispatchers.IO) {
            http().newCall(req).execute().use { res ->
                if (!res.isSuccessful) throw SteamException("Cloud download of $name: HTTP ${res.code}")
                res.body!!.bytes()
            }
        }
        // Steam stores larger files zipped: file_size (stored) differs from raw_file_size.
        val raw = if (info.fileSize != info.rawFileSize) {
            ZipInputStream(wire.inputStream()).use { z ->
                z.nextEntry ?: throw SteamException("Compressed cloud file $name is empty")
                z.readBytes()
            }
        } else wire
        if (raw.size != info.rawFileSize) throw SteamException("Size mismatch downloading $name")
        return raw
    }

    private suspend fun upload(files: Map<String, ByteArray>) {
        val cloud = SteamSession.cloud()
        val appId = Game.STEAM_APP_ID
        val buildId = runCatching { cloud.getAppFileListChange(appId).await().appBuildIDHwm }.getOrDefault(0L)

        val batch = cloud.beginAppUploadBatch(
            appId = appId,
            machineName = "${Build.MANUFACTURER} ${Build.MODEL}",
            filesToUpload = files.keys.toList(),
            filesToDelete = emptyList(),
            clientId = Random.nextLong(),
            appBuildId = buildId,
        ).await()

        var ok = false
        try {
            for ((name, bytes) in files) uploadOne(name, bytes, batch.batchID)
            ok = true
        } finally {
            runCatching {
                cloud.completeAppUploadBatch(appId, batch.batchID, if (ok) EResult.OK else EResult.Fail).await()
            }
        }
    }

    private suspend fun uploadOne(name: String, bytes: ByteArray, batchId: Long) {
        val cloud = SteamSession.cloud()
        val appId = Game.STEAM_APP_ID
        val sha = sha1(bytes)
        val info = cloud.beginFileUpload(
            appId = appId,
            fileSize = bytes.size,
            rawFileSize = bytes.size,
            fileSha = sha,
            timestamp = Date(),
            filename = name,
            canEncrypt = false,
            uploadBatchId = batchId,
        ).await()

        var transferred = false
        try {
            withContext(Dispatchers.IO) {
                for (block in info.blockRequests) {
                    val body = if (block.explicitBodyData.isNotEmpty()) block.explicitBodyData
                    else bytes.copyOfRange(block.blockOffset.toInt(), block.blockOffset.toInt() + block.blockLength)
                    val url = (if (block.useHttps) "https://" else "http://") + block.urlHost + block.urlPath
                    // EHTTPMethod: 3 = POST, 4 = PUT.
                    val method = if (block.httpMethod == 3) "POST" else "PUT"
                    val req = Request.Builder().url(url)
                        .headers(block.requestHeaders.associate { it.name to it.value }.toHeaders())
                        .method(method, body.toRequestBody(null))
                        .build()
                    http().newCall(req).execute().use { res ->
                        if (!res.isSuccessful) throw SteamException("Cloud upload of $name: HTTP ${res.code}")
                    }
                }
            }
            transferred = true
        } finally {
            val committed = runCatching { cloud.commitFileUpload(transferred, appId, sha, name).await() }
                .getOrDefault(false)
            if (transferred && !committed) throw SteamException("Steam did not commit $name")
        }
    }

    private fun http() = SteamSession.requireClient().configuration.httpClient

    // --- naming -------------------------------------------------------------------

    private fun toLocal(remote: String): String? =
        REMOTE_RE.find(remote)?.let { "${it.groupValues[1]}/${it.groupValues[3]}.jkr" }

    /** Reuse the exact name Steam has, else copy the prefix style of a file it has. */
    private fun remoteNameFor(rel: String, state: State): String {
        state.remote[rel]?.let { return it }
        val profile = rel.substringBefore('/')
        val kind = rel.substringAfter('/')
        val template = state.remote.values.firstNotNullOfOrNull { n -> REMOTE_RE.find(n)?.let { n to it } }
        return template?.let { (name, m) ->
            name.substring(0, m.groups[1]!!.range.first) + profile + m.groupValues[2] + kind
        } ?: (DEFAULT_PREFIX + rel)
    }

    // --- files --------------------------------------------------------------------

    private suspend fun writeAtomic(dest: File, bytes: ByteArray) = withContext(Dispatchers.IO) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, dest.name + ".sync")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(dest)) {
            dest.writeBytes(bytes)
            tmp.delete()
        }
    }

    private fun bytesOf(changed: List<Triple<String, ByteArray, String>>, rel: String) = changed.first { it.first == rel }.second

    private fun baseDir(ctx: Context) = File(ctx.filesDir, "cloud_base")

    /** The file as it was at the last sync, if we kept it and it still matches [sha]. */
    private fun baseCopy(ctx: Context, rel: String, sha: String?): ByteArray? {
        if (sha == null) return null
        val f = File(baseDir(ctx), rel)
        return f.takeIf { it.isFile }?.readBytes()?.takeIf { sha1Hex(it) == sha }
    }

    /** Records [sha] as synced, keeping [bytes] as the base copy when we have them. */
    private fun setBase(ctx: Context, state: State, rel: String, sha: String, bytes: ByteArray?) {
        state.base[rel] = sha
        val f = File(baseDir(ctx), rel)
        if (bytes != null && sha1Hex(bytes) == sha) {
            f.parentFile?.mkdirs()
            f.writeBytes(bytes)
        } else f.delete()
    }

    private fun backup(ctx: Context, rel: String, bytes: ByteArray, tag: String) {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        File(ctx.filesDir, "cloud_backup/$stamp-$tag/$rel").apply { parentFile!!.mkdirs() }.writeBytes(bytes)
    }

    private fun stamp(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))

    private fun File.sha1OrNull(): String? = if (isFile) sha1Hex(readBytes()) else null
    private fun sha1(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(b)
    private fun sha1Hex(b: ByteArray): String = hex(sha1(b))
    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

    private class State(val base: MutableMap<String, String>, val remote: MutableMap<String, String>) {
        fun save(ctx: Context) {
            val j = JSONObject()
                .put("base", JSONObject(base as Map<*, *>))
                .put("remote", JSONObject(remote as Map<*, *>))
            file(ctx).writeText(j.toString())
        }

        companion object {
            fun file(ctx: Context) = File(ctx.filesDir, "cloud_sync_state.json")

            fun load(ctx: Context): State = runCatching {
                val j = JSONObject(file(ctx).readText())
                State(j.optJSONObject("base").toMap(), j.optJSONObject("remote").toMap())
            }.getOrElse { State(mutableMapOf(), mutableMapOf()) }

            private fun JSONObject?.toMap(): MutableMap<String, String> =
                mutableMapOf<String, String>().also { m -> this?.keys()?.forEach { k -> m[k] = getString(k) } }
        }
    }
}
