// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.paymail.HostOutput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The review of a payment to a PayMail name on an onion says so; the address and seal rows are those of any PayMail payment. */
class PayMailOnionSendTest {
    private val onion = "kz7bfttwycoognd2y3gc6teekupb3cmivu2knezvcbuhugz4wa6sjgqd.onion"
    private val addr = Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey, Address.P2PKH_TESTNET)
    private val script = Address.scriptForP2pkhAddress(addr, Address.P2PKH_TESTNET)!!

    private fun quote(handle: String) = SendFlowRig().use { r ->
        val host = FakeHost(r.events)
        r.payMail = host
        r.fund(0, 1_000_000)
        host.outputs = { sats -> listOf(HostOutput(script, sats)) }
        val q = assertIs<Prepared.Ready>(r.spender.preparePayMail("w1", handle, 100_000, false)).quote
        q to r.seals.address(addr)
    }

    @Test
    fun `the review of an onion host is labelled, with the address and its seal as for any PayMail payment`() {
        val (q, seal) = quote("alice@$onion")
        assertTrue(q.hostOnion)
        assertEquals("alice@$onion", q.payMail)
        assertEquals(listOf(addr), q.outputs.map { it.address })
        assertEquals(listOf(seal), q.outputs.map { it.seal })
    }

    @Test
    fun `the review of a clearnet host carries no onion label`() {
        assertFalse(quote("alice@host.example").first.hostOnion)
    }
}
