// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words the owner decided the relay bridge screens must say. */
class BridgeStringsTest {
    private val strings = File("src/main/res/values/strings.xml").readText()

    private fun text(name: String): String {
        val m = Regex("<string name=\"$name\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL).find(strings)
        assertTrue("no string $name", m != null)
        return m!!.groupValues[1]
    }

    @Test
    fun aBridgeThatChargesIsSaidOnceInTheOwnersWords() {
        assertEquals("This bridge charges for broadcasts; SimplySats does not pay bridges", text("bridge_sent_charges"))
    }

    @Test
    fun theRouteTextSaysWhatTheCodeDoes() {
        val note = text("bridge_note")
        assertTrue(note.startsWith("An onion bridge is always reached through Tor. A bridge on a public host is reached through Tor unless Connect without Tor is on."))
        assertTrue(!note.contains("only through Tor"))
        assertTrue(!text("bridge_problem_not_public").contains("through Tor"))
        assertTrue(text("bridge_why_no_route").contains("Connect without Tor for a bridge on a public host"))
    }

    @Test
    fun theBridgeIsCalledARelayBridgeAndNothingElse() {
        val all = Regex("<string name=\"bridge_[a-z_]+\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(strings).map { it.groupValues[1] }.toList()
        assertTrue(all.size > 20)
        assertTrue(text("bridge_title").contains("relay bridge"))
        assertTrue(all.none { it.contains("—") || it.contains("–") })
    }
}
