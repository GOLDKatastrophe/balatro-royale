// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale.steam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater

class SaveContentTest {
    private fun jkr(lua: String): ByteArray {
        val d = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        d.setInput(lua.toByteArray(Charsets.ISO_8859_1)); d.finish()
        val out = ByteArrayOutputStream(); val buf = ByteArray(4096)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    @Test fun keyOrderDoesNotMatter() {
        val a = jkr("""return {["career_stats"]={["c_wins"]=4,["c_losses"]=39,},["MEMORY"]={["deck"]="Black Deck",["stake"]=1,},}""")
        val b = jkr("""return {["MEMORY"]={["stake"]=1,["deck"]="Black Deck",},["career_stats"]={["c_losses"]=39,["c_wins"]=4,},}""")
        assertTrue(SaveContent.same(a, b))
    }

    @Test fun realChangeIsSeen() {
        val a = jkr("""return {["career_stats"]={["c_wins"]=4,},}""")
        val b = jkr("""return {["career_stats"]={["c_wins"]=5,},}""")
        assertFalse(SaveContent.same(a, b))
    }

    @Test fun numbersStringsAndNesting() {
        val a = jkr("""return {[1]={["x"]=1.0,["s"]="a\"b,}",},[2]=true,["f"]=0.25,}""")
        val b = jkr("""return {["f"]=0.25,[2]=true,[1]={["s"]="a\"b,}",["x"]=1,},}""")
        assertTrue(SaveContent.same(a, b))
    }

    @Test fun unreadableIsNeverSame() {
        assertFalse(SaveContent.same(byteArrayOf(1, 2, 3), byteArrayOf(1, 2, 4)))
    }

    /** Point SAVE_DIR at a folder of real .jkr files to check they all parse. */
    @Test fun realSavesParse() {
        val dir = System.getenv("SAVE_DIR")?.let(::File) ?: return
        val files = dir.walk().filter { it.name.endsWith(".jkr") }.toList()
        assertTrue(files.isNotEmpty())
        for (f in files) assertNotNull(f.path, SaveContent.canonical(f.readBytes()))
        println("parsed ${files.size} saves")
    }

    @Test fun canonicalIsStable() {
        assertEquals(SaveContent.canonical(jkr("return {[\"b\"]=1,[\"a\"]=2,}")), SaveContent.canonical(jkr("return {[\"a\"]=2,[\"b\"]=1,}")))
    }
}
