// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale.steam

import android.content.Context
import android.os.Build
import android.util.Log
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.authentication.AuthSessionDetails
import `in`.dragonbra.javasteam.steam.authentication.IChallengeUrlChanged
import `in`.dragonbra.javasteam.steam.authentication.SteamAuthentication
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import `in`.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback
import `in`.dragonbra.javasteam.steam.handlers.steamcloud.SteamCloud
import `in`.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails
import `in`.dragonbra.javasteam.steam.handlers.steamuser.SteamUser
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback
import `in`.dragonbra.javasteam.steam.steamclient.SteamClient
import `in`.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback
import `in`.dragonbra.javasteam.util.log.LogListener
import `in`.dragonbra.javasteam.util.log.LogManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.future.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

class SteamException(message: String, val result: EResult? = null, cause: Throwable? = null) :
    Exception(message, cause)

class NotLinkedException : Exception("No Steam account linked")

/**
 * One process-wide connection to a Steam CM server -- the protocol the desktop
 * client speaks. QR sign-in over CM yields a SteamClient-platform refresh token,
 * which is what CM logon accepts, and CM logon is what unlocks both depot keys
 * (game download) and the Cloud service (saves). One sign-in covers both.
 *
 * API usage follows JavaSteam 1.8.0's own samples (_001, _023, _024).
 */
object SteamSession {
    private const val TAG = "BalatroSteam"

    /**
     * Distinct per-app login ID. Steam allows several simultaneous sessions per
     * account as long as their login IDs differ, so signing in here does not
     * kick the player's desktop client.
     */
    private const val LOGIN_ID = 0x0BA1A7

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    @Volatile private var client: SteamClient? = null
    private var pump: Job? = null

    private val connected = MutableStateFlow(false)
    private val logonResult = MutableStateFlow<EResult?>(null)
    private val licenses = MutableStateFlow<List<License>?>(null)

    val isLoggedOn: Boolean get() = connected.value && logonResult.value == EResult.OK

    init {
        // JavaSteam decrypts depot manifests and chunks with the provider named
        // "BC". On Android that name belongs to the platform's cut-down
        // BouncyCastle, which has no AES since Android 9, so the depot
        // download stalls after the manifest arrives. Give the name to the
        // full bcprov (as the FF7/FF8 Android ports do) before JavaSteam's
        // CryptoHelper looks it up.
        runCatching {
            java.security.Security.removeProvider("BC")
            java.security.Security.insertProviderAt(org.bouncycastle.jce.provider.BouncyCastleProvider(), 1)
        }.onFailure { Log.w(TAG, "could not install BouncyCastle", it) }

        // JavaSteam reports connection failures only through its own logger.
        LogManager.addListener(object : LogListener {
            override fun onLog(clazz: Class<*>, message: String?, throwable: Throwable?) {
                Log.d(TAG, "[${clazz.simpleName}] $message", throwable)
            }
            override fun onError(clazz: Class<*>, message: String?, throwable: Throwable?) {
                Log.e(TAG, "[${clazz.simpleName}] $message", throwable)
            }
        })
    }

    // Every entry point hops to IO: JavaSteam does blocking network I/O
    // (server directory, socket writes) on whatever thread calls it, and
    // Android forbids that on the main thread.
    suspend fun connect(timeoutMs: Long = 10_000): SteamClient =
        withContext(Dispatchers.IO) { connectLocked(timeoutMs) }

    private suspend fun connectLocked(timeoutMs: Long): SteamClient = lock.withLock {
        client?.let { if (connected.value) return it }

        val c = SteamClient()
        val mgr = CallbackManager(c)
        mgr.subscribe(ConnectedCallback::class.java) { connected.value = true }
        mgr.subscribe(DisconnectedCallback::class.java) {
            connected.value = false
            logonResult.value = null
        }
        mgr.subscribe(LoggedOnCallback::class.java) { logonResult.value = it.result }
        mgr.subscribe(LicenseListCallback::class.java) {
            if (it.result == EResult.OK) licenses.value = it.licenseList
        }

        pump?.cancel()
        pump = scope.launch { while (isActive) mgr.runWaitCallbacks(500L) }
        client = c
        c.connect()

        try {
            withTimeout(timeoutMs) { connected.first { it } }
        } catch (e: Exception) {
            disconnectLocked()
            throw SteamException("Could not reach Steam", cause = e)
        }
        c
    }

    /**
     * QR sign-in. Emits the challenge URL (render it as a QR code; Steam rotates
     * it every ~30 s) and finally the account name and refresh token. Fails if
     * the player declines or the session expires; the caller offers a retry.
     */
    fun qrLogin(): Flow<QrEvent> = callbackFlow {
        val c = connect()
        val details = AuthSessionDetails().apply {
            deviceFriendlyName = "${Build.MANUFACTURER} ${Build.MODEL} (Balatro)"
            persistentSession = true
        }
        val session = SteamAuthentication(c).beginAuthSessionViaQR(details).await()
        session.challengeUrlChanged = IChallengeUrlChanged { s ->
            s?.challengeUrl?.let { trySend(QrEvent.Challenge(it)) }
        }
        send(QrEvent.Challenge(session.challengeUrl))

        val result = session.pollingWaitForResult().await()
        send(QrEvent.Authenticated(result.accountName, result.refreshToken))
        close()
        awaitClose { }
    }.flowOn(Dispatchers.IO)

    suspend fun logOn(accountName: String, refreshToken: String, timeoutMs: Long = 15_000): Unit =
        withContext(Dispatchers.IO) { logOnImpl(accountName, refreshToken, timeoutMs) }

    private suspend fun logOnImpl(accountName: String, refreshToken: String, timeoutMs: Long) {
        val c = connect()
        if (isLoggedOn) return
        logonResult.value = null
        c.getHandler(SteamUser::class.java)!!.logOn(LogOnDetails().apply {
            username = accountName
            accessToken = refreshToken // JavaSteam's name for the refresh token
            shouldRememberPassword = true
            loginID = LOGIN_ID
        })
        val r = withTimeoutOrNull(timeoutMs) { logonResult.filterNotNull().first() }
            ?: throw SteamException("Steam sign-in timed out")
        if (r != EResult.OK) throw SteamException("Steam sign-in failed: $r", r)
    }

    /** Sign in with the stored token. Forgets the token if Steam has revoked it. */
    suspend fun ensureLoggedOn(context: Context) {
        if (isLoggedOn) return
        val store = TokenStore(context)
        val creds = store.load() ?: throw NotLinkedException()
        try {
            logOn(creds.accountName, creds.refreshToken)
        } catch (e: SteamException) {
            when (e.result) {
                EResult.InvalidPassword, EResult.AccessDenied, EResult.Expired, EResult.Revoked -> {
                    Log.w(TAG, "refresh token rejected (${e.result}); unlinking")
                    store.clear()
                    throw NotLinkedException()
                }
                else -> throw e
            }
        }
    }

    suspend fun awaitLicenses(timeoutMs: Long = 15_000): List<License> =
        withTimeoutOrNull(timeoutMs) { licenses.filterNotNull().first() }
            ?: throw SteamException("Steam did not send this account's licences")

    fun requireClient(): SteamClient =
        client?.takeIf { isLoggedOn } ?: throw SteamException("Not signed in to Steam")

    fun cloud(): SteamCloud = requireClient().getHandler(SteamCloud::class.java)
        ?: throw SteamException("Steam Cloud handler unavailable")

    suspend fun disconnect() = withContext(Dispatchers.IO) { lock.withLock { disconnectLocked() } }

    private fun disconnectLocked() {
        runCatching { client?.disconnect() }
        pump?.cancel()
        pump = null
        client = null
        connected.value = false
        logonResult.value = null
        licenses.value = null
    }

    sealed interface QrEvent {
        data class Challenge(val url: String) : QrEvent
        data class Authenticated(val accountName: String, val refreshToken: String) : QrEvent
    }
}
