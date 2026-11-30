// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.content.Context
import java.io.File

/**
 * The app's own options (the launcher's Settings section). Stored in
 * SharedPreferences; the game reads them through [writeGameConfig], a small
 * Lua table the game patch loads at boot.
 */
class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var startDirectly by bool("start_directly", false)
    var skipIntro by bool("skip_intro", true)
    var bPausesGame by bool("b_pause", true)
    var syncToasts by bool("sync_toasts", true)
    var cap60 by bool("cap_60", false)
    var companion by bool("companion", true)
    var stickLights by bool("stick_lights", false)
    /** Load mods from save/Balatro/Mods through Lovely (64-bit devices only). */
    var mods by bool("mods", false)
    /** What Steam Cloud does while mods are on: one of the Mods.CLOUD_* values (-1: not chosen, treated as paused). */
    var modsCloud by int("mods_cloud", -1)
    /** Index into [Themes.ALL]. Someone who had "OLED black" on starts on that theme. */
    var theme: Int
        get() = prefs.getInt("theme", if (prefs.getBoolean("oled_black", false)) Themes.OLED else 0)
        set(v) { prefs.edit().putInt("theme", v).apply() }
    var movingBackground by bool("moving_background", true)

    // Second-screen panel look.
    /**
     * Index into [LARGER_TEXT]. Stored in the old "panel_size" key
     * (0 Small, 1 Normal, 2 Large, 3 Extra large); Small became Normal.
     */
    var panelLarger: Int
        get() = (prefs.getInt("panel_size", 1) - 1).coerceIn(0, LARGER_TEXT.size - 1)
        set(v) { prefs.edit().putInt("panel_size", v + 1).apply() }
    /** Poker hands as the panel shows them: Extra large text always uses Compact. */
    val panelHandsShown get() = if (panelLarger >= LARGER_EXTRA && panelHands == HANDS_FULL) HANDS_COMPACT else panelHands
    var panelHands by int("panel_hands_mode", 1)   // index into PANEL_HANDS
    var panelDescriptions by bool("panel_descriptions", true)
    var panelDim by bool("panel_dim", false)
    var panelCrt by bool("panel_crt", false)

    private fun bool(key: String, default: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getBoolean(key, default)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) {
            prefs.edit().putBoolean(key, value).apply()
        }
    }

    private fun int(key: String, default: Int) = object : kotlin.properties.ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getInt(key, default)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Int) {
            prefs.edit().putInt(key, value).apply()
        }
    }

    /**
     * Writes save/Balatro/royale_config.lua for the game patch. [message] is
     * shown in game once, at startup (e.g. the cloud pull's result).
     */
    fun writeGameConfig(ctx: Context, message: String?) {
        val dir = Game.saveDir(ctx).apply { mkdirs() }
        fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""
        val lua = buildString {
            appendLine("-- Written by the Balatro Royale launcher. Changes here are overwritten.")
            appendLine("return {")
            appendLine("  skip_intro = $skipIntro,")
            appendLine("  b_pause = $bPausesGame,")
            appendLine("  sync_toasts = $syncToasts,")
            appendLine("  cap_60 = $cap60,")
            appendLine("  startup_message = ${if (message != null && syncToasts) q(message) else "nil"},")
            appendLine("}")
        }
        File(dir, "royale_config.lua").writeText(lua)
    }

    companion object {
        val PANEL_HANDS = listOf("Full", "Compact", "Off")
        const val HANDS_FULL = 0
        const val HANDS_COMPACT = 1
        const val HANDS_OFF = 2
        /** Accessibility: second-screen text size. From Large the draw pile is hidden. */
        val LARGER_TEXT = listOf("Off" to 1f, "Large" to 1.2f, "Extra large" to 1.4f)
        const val LARGER_LARGE = 1
        const val LARGER_EXTRA = 2
    }
}
