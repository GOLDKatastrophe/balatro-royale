// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.content.Context
import android.util.Log
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Messages from the app to the running game, over UDP on the loopback
 * interface. The game patch binds a socket at boot and writes its port to
 * save/Balatro/royale_port; LÖVE ships LuaSocket, so nothing native is needed.
 * Messages are "kind|text" lines; the game ignores kinds it doesn't know.
 *
 * Fire-and-forget: if the game isn't running the packet is simply dropped.
 */
object Bridge {
    private const val TAG = "BalatroSteam"

    fun portFile(ctx: Context) = File(Game.saveDir(ctx), "royale_port")

    /** Blocking (one datagram); call off the main thread. */
    fun sendToGame(ctx: Context, kind: String, text: String) = sendTo(portFile(ctx), kind, text)

    private fun sendTo(file: File, kind: String, text: String) {
        val port = runCatching { file.readText().trim().toInt() }.getOrNull() ?: return
        runCatching {
            DatagramSocket().use { s ->
                val b = "$kind|$text".toByteArray()
                s.send(DatagramPacket(b, b.size, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port))
            }
        }.onFailure { Log.d(TAG, "bridge: game not listening ($it)") }
    }

    /** A note in game (if enabled) and on the second-screen panel. */
    fun toast(ctx: Context, text: String) {
        if (Settings(ctx).syncToasts) sendToGame(ctx, "toast", text)
        status(ctx, text)
    }

    /** Only the second-screen panel's status line. */
    fun status(ctx: Context, text: String) = sendTo(CompanionPanel.portFile(ctx), "status", text)
}
