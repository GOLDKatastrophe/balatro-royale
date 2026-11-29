// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Updates from the project's GitHub releases: a check at most once a day
 * (when [isAuto] is on), then download and install through Android's
 * package installer, which asks the player to confirm. Android only accepts
 * an update signed with the same key, so a tampered APK can't replace the app.
 */
object Updater {
    private const val TAG = "Updater"
    const val REPO = "GOLDKatastrophe/balatro-royale"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val DAY = 20L * 60 * 60 * 1000

    data class Release(val version: String, val notes: String, val apkUrl: String, val apkSize: Long, val page: String)

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)

    fun isAuto(ctx: Context) = prefs(ctx).getBoolean("auto", true)

    fun setAuto(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("auto", on).apply() }

    fun lastCheck(ctx: Context): Long = prefs(ctx).getLong("last_check", 0)

    fun currentVersion(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0"

    /** The newest release found by the last check, if it's newer than this app. */
    fun available(ctx: Context): Release? {
        val p = prefs(ctx)
        val v = p.getString("version", null) ?: return null
        if (!isNewer(v, currentVersion(ctx))) return null
        return Release(v, p.getString("notes", "")!!, p.getString("apk", "")!!, p.getLong("size", 0), p.getString("page", "")!!)
    }

    fun due(ctx: Context) = isAuto(ctx) && System.currentTimeMillis() - lastCheck(ctx) > DAY

    /** Asks GitHub for the latest release. Returns it if it's newer than this app. */
    suspend fun check(ctx: Context): Release? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(apiUrl(ctx))
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "BalatroRoyale/${currentVersion(ctx)}")
            .build()
        val json = http.newCall(req).execute().use { r ->
            check(r.isSuccessful) { if (r.code == 404) "No releases yet." else "GitHub answered ${r.code}." }
            JSONObject(r.body.string())
        }
        val version = json.getString("tag_name").removePrefix("v")
        val assets = json.optJSONArray("assets")
        val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
            .firstOrNull { it.getString("name").endsWith(".apk") }
        prefs(ctx).edit().apply {
            putLong("last_check", System.currentTimeMillis())
            if (apk != null) {
                putString("version", version)
                putString("notes", json.optString("body", ""))
                putString("apk", apk.getString("browser_download_url"))
                putLong("size", apk.optLong("size", 0))
                putString("page", json.optString("html_url", "https://github.com/$REPO/releases"))
            }
        }.commit()
        available(ctx)
    }

    /** Downloads the release's APK into the cache and checks it's an update of this app. */
    suspend fun download(ctx: Context, r: Release, progress: (Long, Long) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
        val apk = File(dir, "balatro-royale-${r.version}.apk")
        val req = Request.Builder().url(r.apkUrl).header("User-Agent", "BalatroRoyale/${currentVersion(ctx)}").build()
        http.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "Download failed (${resp.code})." }
            val body = resp.body
            val total = body.contentLength().takeIf { it > 0 } ?: r.apkSize
            body.byteStream().use { input ->
                apk.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    var done = 0L
                    var shown = -1L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        // About one update per percent, not one per buffer.
                        val step = if (total > 0) done * 100 / total else done shr 20
                        if (step != shown) { shown = step; progress(done, total) }
                    }
                }
            }
        }
        @Suppress("DEPRECATION")
        val info = ctx.packageManager.getPackageArchiveInfo(apk.path, 0)
        check(info != null && info.packageName == ctx.packageName) { "That download isn't a Balatro Royale update." }
        apk
    }

    /** Whether Android lets this app install updates (Settings > Install unknown apps). */
    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    /** Hands [apk] to Android's installer; it asks the player to confirm, then replaces the app. */
    fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            setSize(apk.length())
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallReceiver::class.java), flags)
            session.commit(pi.intentSender)
        }
    }

    /** The last install's failure message, shown once by the launcher. */
    fun takeError(ctx: Context): String? = prefs(ctx).getString("error", null)?.also {
        prefs(ctx).edit().remove("error").apply()
    }

    internal fun setError(ctx: Context, msg: String) { prefs(ctx).edit().putString("error", msg).apply() }

    /** "0.10.0" > "0.9.2"; a missing part counts as 0. */
    fun isNewer(a: String, b: String): Boolean {
        fun parts(v: String) = v.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    /** Debug builds can point at a test server: files/update_api_url.txt. */
    private fun apiUrl(ctx: Context): String {
        if (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            File(ctx.filesDir, "update_api_url.txt").takeIf { it.isFile }?.readText()?.trim()?.let { return it }
        }
        return API
    }

    class InstallReceiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                    ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                PackageInstaller.STATUS_SUCCESS -> Unit
                else -> {
                    val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    Log.w(TAG, "install failed: $status $msg")
                    if (status != PackageInstaller.STATUS_FAILURE_ABORTED) setError(ctx, when (status) {
                        PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                            "Android refused the update because it isn't signed with the same key as this app. " +
                                "Download it from GitHub instead."
                        PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough free space for the update."
                        else -> msg ?: "The update didn't install."
                    })
                }
            }
        }
    }
}
