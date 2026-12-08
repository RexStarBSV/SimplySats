// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source and resource checks for the minimum of independent sources and the user's own servers (there is no device). */
class NetworkSettingsAppTest {
    private val main = File("src/main/kotlin/io/github/rexstarbsv/simplysats")
    private val strings = File("src/main/res/values/strings.xml").readText()

    private fun text(name: String): String {
        val m = Regex("<string name=\"$name\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL).find(strings)
        assertTrue("no string $name", m != null)
        return m!!.groupValues[1].replace("\\'", "'")
    }

    @Test
    fun theWarningAndTheBadgeSayWhatTheOwnerDecided() {
        assertEquals(
            "With one source, a server could hide a coin or a spend from you, and a restore could miss coins. Use this only if you run your own server.",
            text("min_sources_warn"),
        )
        assertEquals("Single source", text("single_source_badge"))
        assertEquals("Checked by one source only", text("send_one_source"))
        assertEquals("Minimum independent sources", text("min_sources_title"))
        assertEquals("Your own servers", text("servers_title"))
        assertEquals("Use only my servers", text("servers_only_mine"))
    }

    @Test
    fun noNewTextIsLiteralAndNoEmDashIsUsed() {
        val ui = File(main, "ui/ServersScreens.kt").readText()
        assertFalse(Regex("Text\\(\"").containsMatchIn(ui))
        assertFalse(Regex("(AppButton|QuietButton)\\(\"").containsMatchIn(ui))
        for (name in listOf("min_sources_warn", "min_sources_body", "servers_body", "servers_only_warn", "send_one_source_body", "servers_note")) {
            assertFalse(name, text(name).contains(Char(0x2014)))
        }
    }

    @Test
    fun theTickIsNotKeptAnywhere() {
        // the tick lives in the send state only, which is cleared with the quote: no preference, file or saved state holds it
        for (f in main.walkTopDown().filter { it.extension == "kt" }) {
            for ((i, line) in f.readLines().withIndex()) {
                if (line.contains("oneSourceTick") && Regex("SharedPreferences|rememberSaveable|putBoolean|\\.write\\(").containsMatchIn(line)) {
                    throw AssertionError("${f.name}:${i + 1} keeps the tick: $line")
                }
            }
        }
        assertFalse(File(main, "ui/ServersScreens.kt").readText().contains("rememberSaveable"))
    }
}
