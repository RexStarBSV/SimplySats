// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.paymail.HostOutput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** The review of a payment to a host found through DNS names that host, beside the address and its seal. */
class PayMailDnsSendTest {
    private val addr = Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey, Address.P2PKH_TESTNET)
    private val script = Address.scriptForP2pkhAddress(addr, Address.P2PKH_TESTNET)!!

    private fun quote(viaDns: String?) = SendFlowRig().use { r ->
        val host = FakeHost(r.events)
        host.viaDns = viaDns
        r.payMail = host
        r.fund(0, 1_000_000)
        host.outputs = { sats -> listOf(HostOutput(script, sats)) }
        val q = assertIs<Prepared.Ready>(r.spender.preparePayMail("w1", "alice@handcash.io", 100_000, false)).quote
        q to r.seals.address(addr)
    }

    @Test
    fun `the review names the host DNS gave, with the address and its seal as for any PayMail payment`() {
        val (q, seal) = quote("cloud.handcash.io")
        assertEquals("cloud.handcash.io", q.hostDns)
        assertEquals("alice@handcash.io", q.payMail)
        assertEquals(listOf(addr), q.outputs.map { it.address })
        assertEquals(listOf(seal), q.outputs.map { it.seal })
    }

    @Test
    fun `a host found at its own address carries no DNS line`() {
        assertNull(quote(null).first.hostDns)
    }
}
