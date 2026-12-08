// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.net

import io.github.rexstarbsv.simplysats.core.electrum.BuiltInOperators
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** One party is one operator: by host, not by host and port, and a host of a built-in operator's domains is that operator. */
class OperatorIdentityTest {

    private fun ids(s: NetworkSettings) = s.operators().map { it.id }

    @Test
    fun `one host on two ports is one operator, so it cannot make two independent sources`() {
        val s = NetworkSettings()
        s.addUserServer("electrum.example.com:50002")
        s.addUserServer("electrum.example.com:50003")
        assertEquals(1, s.userOperatorCount)
        assertFalse(s.setOnlyMine(true), "only my servers needs two operators at a minimum of 2")
        assertEquals(1, ids(s).count { it.startsWith("own-") })
        val mine = s.operators().single { it.id.startsWith("own-") }
        assertEquals(listOf(50002, 50003), mine.endpoints.map { it.port })
        s.setMinSources(1)
        assertTrue(s.setOnlyMine(true))
        assertEquals(1, s.operators().size)
    }

    @Test
    fun `a host is the same operator whatever its letters or a trailing dot`() {
        val s = NetworkSettings()
        s.addUserServer("Electrum.Example.com")
        s.addUserServer("electrum.example.com:60002")
        assertEquals(1, s.userOperatorCount)
    }

    @Test
    fun `a server of a built-in operator's domains counts as that operator`() {
        for (host in listOf("sv.satoshi.io", "other.satoshi.io", "electrum.server.sv", "electrumx.stn.sv", "x.electrumr.sv", "api.sv", "node.api.sv")) {
            val s = NetworkSettings()
            s.addUserServer(host)
            assertEquals(listOf("gorillapool", "satoshi-io"), ids(s).sorted(), host)
            assertTrue(s.operators().single { it.id == "satoshi-io" }.endpoints.any { it.host == host }, host)
        }
        val g = NetworkSettings()
        g.addUserServer("my.gorillapool.io:50002")
        assertEquals(listOf("gorillapool", "satoshi-io"), ids(g).sorted())
    }

    @Test
    fun `two servers of one built-in operator are not two sources for only my servers`() {
        val s = NetworkSettings()
        s.addUserServer("a.satoshi.io")
        s.addUserServer("b.electrumr.sv")
        assertEquals(1, s.userOperatorCount)
        assertFalse(s.setOnlyMine(true))
        s.addUserServer("own.example.org")
        assertEquals(2, s.userOperatorCount)
        assertTrue(s.setOnlyMine(true))
        assertEquals(listOf("own-", "satoshi-io"), ids(s).map { if (it.startsWith("own-")) "own-" else it }.sorted())
    }

    @Test
    fun `a name that only ends like a domain is not that operator`() {
        val s = NetworkSettings()
        s.addUserServer("notsatoshi.io")
        s.addUserServer("satoshi.io.example.org")
        assertEquals(2, s.userOperatorCount)
        assertEquals(setOf("gorillapool", "satoshi-io"), ids(s).filter { !it.startsWith("own-") }.toSet())
    }

    @Test
    fun `the domains list covers every endpoint of the built-in operators`() {
        for (o in BuiltInOperators.mainnet) for (e in o.endpoints) {
            assertTrue(BuiltInOperators.domains.getValue(o.id).any { e.host == it || e.host.endsWith(".$it") }, e.host)
        }
    }
}
