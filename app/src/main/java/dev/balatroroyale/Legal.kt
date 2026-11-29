// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

/** Turns NOTICE.md into plain text for the credits screen. */
object Legal {
    private val link = Regex("""\[([^\]]+)]\(([^)]+)\)""")
    private val bold = Regex("""\*\*([^*]+)\*\*""")
    private val code = Regex("""`([^`]+)`""")

    fun plain(md: String): String = unwrap(md).mapNotNull { raw ->
        var l = raw
        if (l.startsWith("# ")) return@mapNotNull null
        if (l.startsWith("| ---")) return@mapNotNull null
        if (l.startsWith("| Project |")) return@mapNotNull null
        l = l.replace(link) { m ->
            val (label, url) = m.destructured
            if (url.startsWith("http")) "$label ($url)" else label
        }
        l = l.replace(bold, "$1").replace(code, "$1")
        when {
            l.startsWith("|") -> {
                val cells = l.trim('|').split(" | ").map { it.trim() }
                "• " + cells[0] + (cells.getOrNull(2)?.let { ". $it" } ?: "") +
                    (cells.getOrNull(1)?.let { "\n   $it" } ?: "")
            }
            l.startsWith("#") -> "\n" + l.trimStart('#', ' ').uppercase()
            l.startsWith("- ") -> "• " + l.removePrefix("- ")
            else -> l
        }
    }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()

    /** Joins hard-wrapped paragraph and list lines. */
    private fun unwrap(md: String): List<String> {
        val out = mutableListOf<String>()
        for (l in md.lines()) {
            val prev = out.lastOrNull()
            val continues = l.isNotBlank() && !l.startsWith("#") && !l.startsWith("|") && !l.startsWith("- ") &&
                prev != null && prev.isNotBlank() && !prev.startsWith("#") && !prev.startsWith("|")
            if (continues) out[out.size - 1] = prev + " " + l.trim() else out += l
        }
        return out
    }

    /** "licenses/SDL2-zlib.txt" -> "SDL2 (zlib)". */
    fun title(file: String): String {
        val base = file.substringAfterLast('/').removeSuffix(".txt")
        val licence = Regex("""-(MIT|zlib|0BSD|BSD.*|Apache.*|LGPL.*|GPL.*|public-domain)$""").find(base)
        return if (licence == null) base.replace('-', ' ')
        else base.removeSuffix(licence.value).replace('-', ' ') + " (" + licence.groupValues[1].replace("public-domain", "public domain") + ")"
    }
}
