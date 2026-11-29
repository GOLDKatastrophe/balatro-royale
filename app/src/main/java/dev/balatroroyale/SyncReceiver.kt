// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Runs in the app's main process. The game lives in its own process (see
 * BalatroActivity) and asks for a cloud push through this receiver, so
 * WorkManager is only ever used from one process.
 */
class SyncReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACTION_PUSH) {
            CloudPushWorker.enqueue(ctx, intent.getLongExtra(EXTRA_DELAY, 3), intent.getBooleanExtra(EXTRA_ANNOUNCE, false))
        }
    }

    companion object {
        const val ACTION_PUSH = "dev.balatroroyale.action.CLOUD_PUSH"
        private const val EXTRA_DELAY = "delay"
        private const val EXTRA_ANNOUNCE = "announce"

        /** Safe from any process and any thread. */
        @JvmStatic
        @JvmOverloads
        fun requestPush(ctx: Context, delaySeconds: Long = 3, announce: Boolean = false) {
            ctx.sendBroadcast(
                Intent(ACTION_PUSH).setClass(ctx, SyncReceiver::class.java)
                    .putExtra(EXTRA_DELAY, delaySeconds).putExtra(EXTRA_ANNOUNCE, announce)
            )
        }
    }
}
