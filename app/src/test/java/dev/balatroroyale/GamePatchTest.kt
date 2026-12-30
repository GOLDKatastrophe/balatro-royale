// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class GamePatchTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val colourShaders = listOf(
        "background", "booster", "debuff", "dissolve", "flame", "flash", "foil", "holo",
        "hologram", "negative", "negative_shine", "played", "polychrome", "splash", "voucher",
    )
    private val shaderNames = colourShaders + listOf("CRT", "gold_seal", "skew", "vortex")

    private val colourEffect =
        "vec4 effect( vec4 colour, Image texture, vec2 texture_coords, vec2 screen_coords )"
    private val mediumpColourEffect =
        "mediump vec4 effect( mediump vec4 colour, Image texture, mediump vec2 texture_coords, mediump vec2 screen_coords )"
    private val glesPrecision =
        "\n#ifdef GL_ES\n\tprecision MY_HIGHP_OR_MEDIUMP float;\n#endif"

    private val header = listOf(
        "#if defined(VERTEX) || __VERSION__ > 100 || defined(GL_FRAGMENT_PRECISION_HIGH)",
        "\t#define MY_HIGHP_OR_MEDIUMP highp",
        "#else",
        "\t#define MY_HIGHP_OR_MEDIUMP mediump",
        "#endif",
    ).joinToString("\r\n", postfix = "\r\n")

    private fun shaderSource(name: String): String = when (name) {
        "CRT" ->
            header + "extern MY_HIGHP_OR_MEDIUMP float time;\r\n\r\n" +
                "vec4 effect(vec4 color, Image tex, vec2 tc, vec2 pc)\r\n{\r\n    return Texel(tex, tc);\r\n}\r\n"
        "gold_seal" ->
            "extern vec4 gold_seal;\r\n\r\n" +
                "vec4 effect( vec4 color, Image texture, vec2 texture_coords, vec2 screen_coords )\r\n" +
                "{\r\n    return Texel(texture, texture_coords);\r\n}"
        "skew", "vortex" ->
            "extern float hovering;\r\n\r\n#ifdef VERTEX\r\n" +
                "vec4 position( mat4 transform_projection, vec4 vertex_position )\r\n" +
                "{\r\n    return transform_projection * vertex_position;\r\n}\r\n#endif\r\n"
        else ->
            header + "\r\nextern MY_HIGHP_OR_MEDIUMP float time;\r\n\r\n" +
                colourEffect + "\r\n{\r\n    return vec4(1.0);\r\n}\r\n"
    }

    private fun gameZip(): File {
        val f = tmp.newFile("game.love")
        ZipOutputStream(f.outputStream()).use { out ->
            fun entry(name: String, text: String) {
                out.putNextEntry(ZipEntry(name))
                out.write(text.toByteArray(Charsets.UTF_8))
                out.closeEntry()
            }
            entry("main.lua", "print('main')\n")
            entry("data.txt", "unchanged")
            for (name in shaderNames) entry("resources/shaders/$name.fs", shaderSource(name))
        }
        return f
    }

    private fun entriesOf(zip: File): Map<String, String> = ZipFile(zip).use { z ->
        z.entries().asSequence().filter { !it.isDirectory }.associate { e ->
            e.name to z.getInputStream(e).use { it.readBytes() }.toString(Charsets.UTF_8)
        }
    }

    @Test
    fun patchesEveryShaderAndKeepsOtherEntries() {
        val out = tmp.newFile("patched.love")
        GamePatch.writePatched(gameZip(), out)

        assertTrue(GamePatch.isPatched(out))
        val entries = entriesOf(out)
        assertEquals("unchanged", entries["data.txt"])
        val main = entries.getValue("main.lua")
        assertTrue(main.startsWith("require \"balatro_royale_patch\"\n"))
        assertTrue(main.endsWith("\nif balatro_royale_after_main then balatro_royale_after_main() end\n"))
        assertTrue(entries.containsKey("balatro_royale_patch.lua"))

        for (name in colourShaders) {
            val text = entries.getValue("resources/shaders/$name.fs")
            assertTrue("$name highp precision", text.contains("#define MY_HIGHP_OR_MEDIUMP highp$glesPrecision"))
            assertTrue("$name mediump precision", text.contains("#define MY_HIGHP_OR_MEDIUMP mediump$glesPrecision"))
            assertTrue("$name effect signature", text.contains(mediumpColourEffect))
            assertFalse("$name old signature", text.contains(colourEffect))
        }

        val crt = entries.getValue("resources/shaders/CRT.fs")
        assertTrue(crt.contains("#define MY_HIGHP_OR_MEDIUMP highp$glesPrecision"))
        assertTrue(crt.contains("#define MY_HIGHP_OR_MEDIUMP mediump$glesPrecision"))
        assertTrue(crt.contains("mediump vec4 effect(mediump vec4 color, Image tex, mediump vec2 tc, mediump vec2 pc)"))
        assertFalse(crt.contains("vec4 effect(vec4 color, Image tex, vec2 tc, vec2 pc)"))

        val gold = entries.getValue("resources/shaders/gold_seal.fs")
        assertTrue(gold.contains(
            "#ifdef GL_ES\n" +
                "\t#if defined(VERTEX) || __VERSION__ > 100 || defined(GL_FRAGMENT_PRECISION_HIGH)\n" +
                "\t\tprecision highp float;\n" +
                "\t#endif\n" +
                "#endif\n" +
                "mediump vec4 effect( mediump vec4 color, Image texture, mediump vec2 texture_coords, mediump vec2 screen_coords )",
        ))

        for (name in listOf("skew", "vortex")) {
            val text = entries.getValue("resources/shaders/$name.fs")
            assertTrue("$name vertex precision", text.contains(
                "#ifdef GL_ES\n\tprecision highp float;\n#endif\n" +
                    "vec4 position( mat4 transform_projection, vec4 vertex_position )",
            ))
        }
    }

    @Test
    fun repatchingIsIdempotent() {
        val once = tmp.newFile("once.love")
        val twice = tmp.newFile("twice.love")
        GamePatch.writePatched(gameZip(), once)
        GamePatch.writePatched(once, twice)

        assertTrue(GamePatch.isPatched(twice))
        assertEquals(entriesOf(once), entriesOf(twice))
    }
}
