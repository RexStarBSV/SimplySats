// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** On the Network page only the part that has something to say opens, and it comes first; the explanations move under it. */
class NetworkAttentionSourceTest {
    private val ui = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui")
    private val more = File(ui, "MoreScreens.kt").readText().substringAfter("fun NetworkScreen(").substringBefore("fun SignerScreen")
    private val root = File(ui, "AppRoot.kt").readText()

    @Test
    fun theBusyPartGoesFirstAndOnlyItOpens() {
        assertTrue(more.contains("if (bridgeFirst) { bridge(); servers() } else { servers(); bridge() }"))
        assertTrue("decided once on entering the page, never while it is open", root.contains("val (bridgeFirst, attention) = remember {"))
        assertTrue(root.contains("bridgeFirst = bridgeFirst,"))
        assertFalse("no live read of the busy state in the call", root.contains("bridgeFirst = bridgeBusy("))
        val servers = File(ui, "ServersScreens.kt").readText()
        val bridge = File(ui, "BridgeScreens.kt").readText()
        assertTrue("the servers row opens only for its own state", servers.contains("startOpen = busy ||"))
        assertTrue(bridge.contains("startOpen = bridgeBusy(st)"))
        // a minimum-sources question does not open the servers row
        assertEquals(1, Regex("fun serversBusy").findAll(servers).count())
        assertTrue(!servers.substringAfter("fun serversBusy").substringBefore("\n\n").contains("minLocked"))
    }

    @Test
    fun theExplanationsMoveUnderASectionThatNeedsAttention() {
        assertTrue(more.contains("if (attention) emptyList() else listOf(R.string.network_body, R.string.network_sources)"))
        assertTrue(more.contains("if (attention) {\n        Body(stringResource(R.string.network_body))"))
        assertTrue(root.contains("(b && !sv) to (b || sv)"))
        // the mode card, its Tor problem and the buttons stay above the sections whatever the state
        assertTrue(more.indexOf("NetworkModeSection(") < more.indexOf("if (bridgeFirst)"))
    }
}
