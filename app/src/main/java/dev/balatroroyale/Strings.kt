// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.content.Context
import java.util.Locale

/**
 * The launcher's own language (English or Simplified Chinese). Built in code
 * like the rest of the UI: [t] takes the English text as the key and looks it
 * up in [ZH] when Chinese is active. The game's own language is separate
 * (Settings.language / the game's Options menu).
 */
object Strings {
    const val EN = "en"
    const val ZH_CN = "zh_CN"

    @Volatile
    private var lang: String = EN

    /** Reads the launcher language setting; "" means follow the device. */
    fun init(ctx: Context) {
        lang = resolve(Settings(ctx).launcherLanguage)
    }

    /** For tests and for switching without a Context. */
    internal fun select(language: String) {
        lang = when (language) {
            EN, ZH_CN -> language
            else -> resolve("")
        }
    }

    internal fun current(): String = lang

    private fun resolve(pref: String): String = when (pref) {
        EN -> EN
        ZH_CN -> ZH_CN
        else -> if (Locale.getDefault().language.equals("zh", ignoreCase = true)) ZH_CN else EN
    }

    fun t(key: String): String = if (lang == ZH_CN) ZH[key] ?: key else key

    fun t(key: String, vararg args: Any?): String {
        var s = t(key)
        for (a in args) s = s.replaceFirst("%s", a?.toString() ?: "")
        return s
    }

    /** "5 min ago" style relative time in the launcher's language (not the system's). */
    fun ago(then: Long): String {
        val minutes = ((System.currentTimeMillis() - then) / 60_000).coerceAtLeast(0)
        return when {
            minutes < 1 -> t("just now")
            minutes < 60 -> t("%s min ago", minutes)
            minutes < 24 * 60 -> t("%s h ago", minutes / 60)
            else -> t("%s d ago", minutes / (24 * 60))
        }
    }
}

/** Shorthand for the translation table; English text is its own key. */
fun t(key: String, vararg args: Any?): String = Strings.t(key, *args)
