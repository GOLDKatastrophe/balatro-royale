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
    /** Balatro language code forced at every start; empty = keep the game's own. */
    var language: String
        get() = prefs.getString("language", "") ?: ""
        set(v) { prefs.edit().putString("language", v).apply() }
    var bPausesGame by bool("b_pause", true)
    var syncToasts by bool("sync_toasts", true)
    var cap60 by bool("cap_60", false)
    /** Draws the final image without Balatro's CRT shader (black oval on some GPUs). */
    var simpleShader by bool("simple_shader", false)

    /**
     * Balatro's own Graphics settings (Options > Settings > Graphics). The game
     * keeps them in its settings file and reports them in royale_gfx.json; the
     * launcher only sends what was changed here, applied at the next start.
     */
    class Graphics(val shadows: Boolean, val smoothing: Boolean, val crt: Int, val bloom: Boolean,
                   val contrast: Boolean, val motion: Boolean, val shake: Int)

    /** What the game last reported, with changes made here on top. */
    fun graphics(ctx: Context): Graphics {
        val f = File(Game.saveDir(ctx), "royale_gfx.json")
        val j = runCatching { org.json.JSONObject(f.readText()) }.getOrNull()
        return Graphics(
            if (prefs.contains("gfx_shadows")) prefs.getBoolean("gfx_shadows", true) else j?.optBoolean("shadows", true) ?: true,
            if (prefs.contains("gfx_smoothing")) prefs.getBoolean("gfx_smoothing", true) else j?.optBoolean("smoothing", true) ?: true,
            if (prefs.contains("gfx_crt")) prefs.getInt("gfx_crt", 70) else j?.optInt("crt", 70) ?: 70,
            if (prefs.contains("gfx_bloom")) prefs.getBoolean("gfx_bloom", false) else j?.optBoolean("bloom", false) ?: false,
            if (prefs.contains("gfx_contrast")) prefs.getBoolean("gfx_contrast", false) else j?.optBoolean("contrast", false) ?: false,
            if (prefs.contains("gfx_motion")) prefs.getBoolean("gfx_motion", false) else j?.optBoolean("motion", false) ?: false,
            if (prefs.contains("gfx_shake")) prefs.getInt("gfx_shake", 50) else j?.optInt("shake", 50) ?: 50,
        )
    }

    fun setGraphics(shadows: Boolean? = null, smoothing: Boolean? = null, crt: Int? = null, bloom: Boolean? = null,
                    contrast: Boolean? = null, motion: Boolean? = null, shake: Int? = null) {
        prefs.edit().apply {
            shadows?.let { putBoolean("gfx_shadows", it) }
            smoothing?.let { putBoolean("gfx_smoothing", it) }
            crt?.let { putInt("gfx_crt", it.coerceIn(0, 100)) }
            bloom?.let { putBoolean("gfx_bloom", it) }
            contrast?.let { putBoolean("gfx_contrast", it) }
            motion?.let { putBoolean("gfx_motion", it) }
            shake?.let { putInt("gfx_shake", it.coerceIn(0, 100)) }
        }.apply()
    }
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
            appendLine("  language = ${q(language)},")
            appendLine("  b_pause = $bPausesGame,")
            appendLine("  sync_toasts = $syncToasts,")
            appendLine("  cap_60 = $cap60,")
            appendLine("  simple_shader = $simpleShader,")
            val gfx = buildList {
                if (prefs.contains("gfx_shadows")) add("shadows = " + q(if (prefs.getBoolean("gfx_shadows", true)) "On" else "Off"))
                if (prefs.contains("gfx_smoothing")) add("smoothing = " + (if (prefs.getBoolean("gfx_smoothing", true)) 2 else 1))
                if (prefs.contains("gfx_crt")) add("crt = " + prefs.getInt("gfx_crt", 70))
                if (prefs.contains("gfx_bloom")) add("bloom = " + (if (prefs.getBoolean("gfx_bloom", false)) 2 else 1))
                if (prefs.contains("gfx_contrast")) add("contrast = " + prefs.getBoolean("gfx_contrast", false))
                if (prefs.contains("gfx_motion")) add("motion = " + prefs.getBoolean("gfx_motion", false))
                if (prefs.contains("gfx_shake")) add("shake = " + prefs.getInt("gfx_shake", 50))
            }
            if (gfx.isNotEmpty()) appendLine("  gfx = { ${gfx.joinToString(", ")} },")
            appendLine("  startup_message = ${if (message != null && syncToasts) q(message) else "nil"},")
            appendLine("}")
        }
        File(dir, "royale_config.lua").writeText(lua)
        // Sent once: from here on the game's own settings are the truth again
        // (it reports them back in royale_gfx.json).
        prefs.edit().apply { for (k in GFX_KEYS) remove(k) }.apply()
    }

    companion object {
        private val GFX_KEYS = listOf("gfx_shadows", "gfx_smoothing", "gfx_crt", "gfx_bloom", "gfx_contrast", "gfx_motion", "gfx_shake")
        val PANEL_HANDS = listOf("Full", "Compact", "Off")
        /** Game language codes from Balatro's own language list; "" = in-game choice. */
        val LANGUAGES = listOf(
            "" to "In-game",
            "en-us" to "English",
            "zh_CN" to "简体中文",
            "zh_TW" to "繁體中文",
            "ja" to "日本語",
            "ko" to "한국어",
            "de" to "Deutsch",
            "es_ES" to "Español (España)",
            "es_419" to "Español (México)",
            "fr" to "Français",
            "id" to "Bahasa Indonesia",
            "it" to "Italiano",
            "nl" to "Nederlands",
            "pl" to "Polski",
            "pt_BR" to "Português (Brasil)",
            "ru" to "Русский",
        )
        const val HANDS_FULL = 0
        const val HANDS_COMPACT = 1
        const val HANDS_OFF = 2
        /** Accessibility: second-screen text size. From Large the draw pile is hidden. */
        val LARGER_TEXT = listOf("Off" to 1f, "Large" to 1.2f, "Extra large" to 1.4f)
        const val LARGER_LARGE = 1
        const val LARGER_EXTRA = 2
    }
}
