// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale.steam

import java.util.zip.Inflater

/**
 * What a Balatro save file says, independent of how it was written. A .jkr
 * file is a raw-deflated Lua table ("return {[...]=...}"), and Balatro writes
 * its keys in whatever order Lua's hash table holds them, so the same save
 * can come out as different bytes every time the game rewrites it. Comparing
 * canonical contents tells a real change from a rewrite.
 */
object SaveContent {
    /** True when both files hold the same data. False if either can't be read. */
    fun same(a: ByteArray, b: ByteArray): Boolean {
        if (a.contentEquals(b)) return true
        val x = canonical(a) ?: return false
        val y = canonical(b) ?: return false
        return x == y
    }

    /** The table with every level's keys sorted, or null if [bytes] isn't a save. */
    fun canonical(bytes: ByteArray): String? = runCatching {
        val text = inflate(bytes) ?: String(bytes, Charsets.ISO_8859_1)
        Parser(text).document()
    }.getOrNull()

    private fun inflate(bytes: ByteArray): String? = runCatching {
        val inf = Inflater(true)
        try {
            inf.setInput(bytes)
            val out = java.io.ByteArrayOutputStream(bytes.size * 4)
            val buf = ByteArray(1 shl 14)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                out.write(buf, 0, n)
            }
            check(inf.finished())
            out.toString("ISO-8859-1")
        } finally {
            inf.end()
        }
    }.getOrNull()

    private class Parser(val s: String) {
        var i = 0

        fun document(): String {
            skip()
            require(s.startsWith("return", i)) { "not a save" }
            i += "return".length
            skip()
            val v = value()
            skip()
            require(i == s.length) { "trailing data" }
            return v
        }

        private fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }

        private fun value(): String {
            skip()
            return when (s[i]) {
                '{' -> table()
                '"' -> string()
                else -> atom()
            }
        }

        private fun table(): String {
            i++ // {
            val entries = sortedMapOf<String, String>()
            var n = 0
            while (true) {
                skip()
                if (s[i] == ',') { i++; continue }
                if (s[i] == '}') { i++; break }
                val key = if (s[i] == '[') {
                    i++
                    val k = value()
                    skip(); require(s[i] == ']'); i++
                    skip(); require(s[i] == '='); i++
                    k
                } else {
                    // A positional entry ({a, b}): its key is its position.
                    (++n).toString()
                }
                require(entries.put(key, value()) == null) { "duplicate key" }
            }
            return entries.entries.joinToString(",", "{", "}") { "[${it.key}]=${it.value}" }
        }

        private fun string(): String {
            val start = i
            i++
            while (s[i] != '"') i += if (s[i] == '\\') 2 else 1
            i++
            return s.substring(start, i)
        }

        private fun atom(): String {
            val start = i
            while (i < s.length && s[i] != ',' && s[i] != '}' && s[i] != ']' && !s[i].isWhitespace()) i++
            require(i > start) { "empty value" }
            val raw = s.substring(start, i)
            // 1 and 1.0 are the same number to Lua.
            return raw.toDoubleOrNull()?.let { d -> if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString() } ?: raw
        }
    }
}
