// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StringsTest {

    @After
    fun reset() = Strings.select(Strings.EN)

    @Test
    fun tableIsComplete() {
        for ((key, value) in ZH) {
            assertTrue("empty translation for: $key", value.isNotBlank())
            assertEquals("placeholder count differs for: $key", key.count { it == '%' }, value.count { it == '%' })
        }
    }

    @Test
    fun chineseLookupAndFallback() {
        Strings.select(Strings.ZH_CN)
        assertEquals("设置", t("Settings"))
        assertEquals("更新到 1.2.3", t("Update to %s", "1.2.3"))
        assertEquals("No such key", t("No such key"))
    }

    @Test
    fun englishLeavesTextUntouched() {
        Strings.select(Strings.EN)
        assertEquals("Settings", t("Settings"))
        assertEquals("Update to 1.2.3", t("Update to %s", "1.2.3"))
    }
}
