// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.net.NetworkSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What the relay bridge help text says: onion bridges always through Tor; a public host through Tor unless Connect without Tor is on. */
class BridgeRouteTest {
    private val onion = Endpoint.parse("http://" + Endpoint.onionFor(ByteArray(32) { (it * 3 + 1).toByte() }))
    private val publicHost = Endpoint.parse("https://bridge.example.org")

    private fun tier(e: Endpoint, cfg: EgressPolicy.Config) = EgressPolicy.tierFor(EgressPolicy.TrafficKind.BRIDGE, e, own = true, cfg = cfg)

    @Test
    fun `an onion bridge is reached only through Tor, whatever the switch says`() {
        assertEquals(EgressPolicy.Decision.Use(EgressPolicy.Tier.TOR_OWN_ONION), tier(onion, EgressPolicy.Config(torReady = true)))
        assertIs<EgressPolicy.Decision.Blocked>(tier(onion, EgressPolicy.Config(torReady = false, allowClearnetLinking = true, allowClearnetHeaders = true)))
    }

    @Test
    fun `a public host bridge goes through Tor, or directly when Connect without Tor is on`() {
        assertEquals(EgressPolicy.Decision.Use(EgressPolicy.Tier.TOR_CLEARNET), tier(publicHost, EgressPolicy.Config(torReady = true)))
        assertEquals(
            EgressPolicy.Decision.Use(EgressPolicy.Tier.DIRECT_CLEARNET),
            tier(publicHost, EgressPolicy.Config(torReady = false, allowClearnetLinking = true)),
        )
        assertIs<EgressPolicy.Decision.Blocked>(tier(publicHost, EgressPolicy.Config(torReady = false)))
    }

    @Test
    fun `the session's switch is what allows the direct route`() {
        val s = NetworkSession(startOnline = true)
        assertTrue(!s.allowances().clearnetLinking)
        s.setWithoutTor(true)
        assertTrue(s.allowances().clearnetLinking)
        assertEquals(
            EgressPolicy.Decision.Use(EgressPolicy.Tier.DIRECT_CLEARNET),
            tier(publicHost, EgressPolicy.Config(torReady = s.torProxy { null } != null, allowClearnetLinking = s.allowances().clearnetLinking)),
        )
    }
}
