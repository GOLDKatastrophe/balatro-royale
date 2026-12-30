// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.balatroroyale.steam.CloudSaves
import dev.balatroroyale.steam.NotLinkedException
import dev.balatroroyale.steam.SteamSession
import dev.balatroroyale.steam.TokenStore
import kotlinx.coroutines.withTimeout
import java.util.concurrent.TimeUnit

/**
 * Uploads changed saves. WorkManager rather than a thread in the game: the
 * game process ends when the game quits (see BalatroActivity), and a job
 * WorkManager holds survives that, waits for a network, and retries, so a
 * save made offline still reaches Steam the next time the device is online.
 */
class CloudPushWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        Strings.init(applicationContext)
        if (!TokenStore(applicationContext).isLinked()) return Result.success()
        // Automatic pushes (after every save Balatro writes) stay quiet in the
        // game; only the second-screen panel shows them. A push the player
        // asked for (Sync now) is announced.
        val announce = inputData.getBoolean(KEY_ANNOUNCE, false)
        fun report(text: String) {
            if (announce) Bridge.toast(applicationContext, text) else Bridge.status(applicationContext, text)
        }
        return try {
            val r = withTimeout(90_000) { CloudSaves.push(applicationContext) }
            when {
                r.uploaded > 0 -> report(t("Saved to Steam Cloud"))
                announce -> report(t("Steam Cloud is up to date"))
            }
            Result.success()
        } catch (e: NotLinkedException) {
            Result.success()
        } catch (e: Exception) {
            Log.w("BalatroSteam", "cloud push failed (attempt $runAttemptCount)", e)
            // Say so once, not on every retry.
            if (runAttemptCount == 0) report(t("Steam Cloud unreachable; will retry"))
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        } finally {
            SteamSession.disconnect()
        }
    }

    companion object {
        private const val UNIQUE = "cloud-push"
        private const val KEY_ANNOUNCE = "announce"

        /**
         * Cheap and safe on the main thread: it only schedules. Main process
         * only; the game process goes through [SyncReceiver.requestPush].
         */
        @JvmStatic
        @JvmOverloads
        fun enqueue(ctx: Context, delaySeconds: Long = 3, announce: Boolean = false) {
            val req = OneTimeWorkRequestBuilder<CloudPushWorker>()
                .setInputData(androidx.work.workDataOf(KEY_ANNOUNCE to announce))
                // Balatro writes saves on its own thread; give it a moment to finish.
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            // REPLACE debounces a burst of pause/resume into a single upload.
            WorkManager.getInstance(ctx.applicationContext)
                .enqueueUniqueWork(UNIQUE, ExistingWorkPolicy.REPLACE, req)
        }
    }
}
