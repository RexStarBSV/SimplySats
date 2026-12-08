// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.EgressPolicy.Config
import io.github.rexstarbsv.simplysats.core.EgressPolicy.Decision
import io.github.rexstarbsv.simplysats.core.EgressPolicy.Tier
import io.github.rexstarbsv.simplysats.core.EgressPolicy.TrafficKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The egress ladder's decisions, for a concrete endpoint. The one that must never regress:
 * address-linking traffic is never routed over clearnet unless the guarded opt-in is explicitly set;
 * otherwise it is BLOCKED, never silently downgraded. Also: headers go over Tor first, and a broadcast
 * reaches a public service over Tor.
 */
class EgressPolicyTest {

    private val onion = Endpoint.parse("http://" + Endpoint.onionFor(ByteArray(32) { 9 }))
    private val clear = Endpoint.parse("https://service.example")
    private val loopback = Endpoint.parse("http://127.0.0.1:18332", allowLoopback = true)

    private fun d(kind: TrafficKind, e: Endpoint, cfg: Config, own: Boolean = true) = EgressPolicy.tierFor(kind, e, own, cfg)

    @Test
    fun `an onion is reached over Tor, your own or a public one, and with Tor down not at all`() {
        for (kind in TrafficKind.values()) {
            assertEquals(Decision.Use(Tier.TOR_OWN_ONION), d(kind, onion, Config(torReady = true)))
            assertEquals(Decision.Use(Tier.TOR_MANIFEST_ONION), d(kind, onion, Config(torReady = true), own = false))
            assertTrue(d(kind, onion, Config(torReady = false, allowClearnetHeaders = true, allowClearnetLinking = true)) is Decision.Blocked)
        }
    }

    @Test
    fun `lookups to a clearnet server go over Tor by default, and without Tor only behind the explicit opt-in`() {
        assertEquals(Decision.Use(Tier.TOR_CLEARNET), d(TrafficKind.ADDRESS_LINKING, clear, Config(torReady = true)))
        assertEquals(Decision.Use(Tier.TOR_CLEARNET), d(TrafficKind.ADDRESS_LINKING, clear, Config(torReady = true, allowClearnetLinking = true)))
        assertTrue(d(TrafficKind.ADDRESS_LINKING, clear, Config(torReady = false)) is Decision.Blocked)
        assertTrue(d(TrafficKind.ADDRESS_LINKING, clear, Config(torReady = false, allowClearnetHeaders = true)) is Decision.Blocked)
        assertEquals(Decision.Use(Tier.DIRECT_CLEARNET), d(TrafficKind.ADDRESS_LINKING, clear, Config(torReady = false, allowClearnetLinking = true)))
    }

    @Test
    fun `no configuration without the opt-in ever sends linking traffic directly`() {
        for (tor in listOf(true, false)) for (headers in listOf(true, false)) for (e in listOf(onion, clear)) for (own in listOf(true, false)) {
            val decision = d(TrafficKind.ADDRESS_LINKING, e, Config(torReady = tor, allowClearnetHeaders = headers), own)
            if (decision is Decision.Use) {
                assertTrue(EgressPolicy.isTor(decision.tier), "direct linking traffic (tor=$tor headers=$headers own=$own)")
            }
        }
    }

    @Test
    fun `headers go over Tor first, directly only with Tor down and clearnet allowed`() {
        assertEquals(Decision.Use(Tier.TOR_CLEARNET), d(TrafficKind.NON_LINKING, clear, Config(torReady = true, allowClearnetHeaders = true)))
        assertEquals(Decision.Use(Tier.DIRECT_CLEARNET), d(TrafficKind.NON_LINKING, clear, Config(torReady = false, allowClearnetHeaders = true)))
        assertTrue(d(TrafficKind.NON_LINKING, clear, Config(torReady = false, allowClearnetHeaders = false)) is Decision.Blocked)
    }

    @Test
    fun `by default headers fail closed when Tor is down - clearnet is opt-in`() {
        // The clearnet-header fallback is OPT-IN, so a Config built with its defaults does
        // NOT leak headers in the clear when Tor is down; it waits for Tor.
        assertTrue(d(TrafficKind.NON_LINKING, clear, Config(torReady = false)) is Decision.Blocked)
        // Tor up still routes headers over Tor on the default config (unchanged).
        assertEquals(Decision.Use(Tier.TOR_CLEARNET), d(TrafficKind.NON_LINKING, clear, Config(torReady = true)))
        // and the transport allowances mirror the default (off).
        assertEquals(false, Transport.Allowances().clearnetHeaders)
    }

    @Test
    fun `a broadcast reaches a public service over Tor, directly only behind the opt-in`() {
        assertEquals(Decision.Use(Tier.TOR_CLEARNET), d(TrafficKind.BROADCAST, clear, Config(torReady = true)))
        assertTrue(d(TrafficKind.BROADCAST, clear, Config(torReady = false, allowClearnetHeaders = true)) is Decision.Blocked)
        assertEquals(Decision.Use(Tier.DIRECT_CLEARNET), d(TrafficKind.BROADCAST, clear, Config(torReady = false, allowClearnetLinking = true)))
    }

    @Test
    fun `headers for a proof go over Tor, directly only behind the opt-in, never on the headers allowance`() {
        assertEquals(Decision.Use(Tier.TOR_CLEARNET), d(TrafficKind.PROOF_HEADERS, clear, Config(torReady = true)))
        assertTrue(d(TrafficKind.PROOF_HEADERS, clear, Config(torReady = false, allowClearnetHeaders = true)) is Decision.Blocked)
        assertEquals(Decision.Use(Tier.DIRECT_CLEARNET), d(TrafficKind.PROOF_HEADERS, clear, Config(torReady = false, allowClearnetLinking = true)))
    }

    @Test
    fun `this machine is reached directly, as it never leaves the device`() {
        for (kind in TrafficKind.values()) assertEquals(Decision.Use(Tier.DIRECT_CLEARNET), d(kind, loopback, Config(torReady = false)))
    }

    @Test
    fun `tier classification is correct`() {
        assertTrue(EgressPolicy.isTor(Tier.TOR_OWN_ONION))
        assertTrue(EgressPolicy.isTor(Tier.TOR_MANIFEST_ONION))
        assertTrue(EgressPolicy.isTor(Tier.TOR_CLEARNET))
        assertTrue(EgressPolicy.isDirectClearnet(Tier.DIRECT_CLEARNET))
        assertTrue(!EgressPolicy.isTor(Tier.DIRECT_CLEARNET))
    }
}
