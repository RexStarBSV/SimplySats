// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.paymail.HostAnswer
import io.github.rexstarbsv.simplysats.core.paymail.HostOutput
import io.github.rexstarbsv.simplysats.core.send.PaperSignResult
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Level 2 and PayMail together: a paper spend leaves by the one out path of every send (the phone's own check of the
 * signed bytes, then the host hand-over, then the wallet's own broadcast), only after the radios are back.
 */
class PaperPayMailTest {
    private val handle = "alice@host.example"
    private val addr1 = Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 9 }).pubKey, Address.P2PKH_TESTNET)
    private val s1 = Address.scriptForP2pkhAddress(addr1, Address.P2PKH_TESTNET)!!
    private val s2 = Address.scriptForP2pkhAddress(Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 10 }).pubKey, Address.P2PKH_TESTNET), Address.P2PKH_TESTNET)!!

    private fun rig(block: (SendFlowRig, FakeHost) -> Unit) =
        SendFlowRig(account = Keygen.account(PHRASE_12, ""), level = ColdLevel.TWO).use { r ->
            val host = FakeHost(r.events)
            r.payMail = host
            host.outputs = { sats -> listOf(HostOutput(s1, sats / 2), HostOutput(s2, sats - sats / 2)) }
            r.fund(0, 1_000_000)
            r.fund(1, 500_000)
            block(r, host)
        }

    private fun SendFlowRig.signed(sats: Long = 100_000): io.github.rexstarbsv.simplysats.core.model.Quote {
        val quote = assertIs<Prepared.Ready>(spender.preparePayMail("w1", handle, sats, false)).quote
        assertEquals(handle, quote.payMail)
        assertIs<PaperSignResult.Signed>(spender.sign("w1", quote, PHRASE_12.toCharArray(), CharArray(0)))
        return quote
    }

    @Test
    fun `the host sees nothing while the radios are off, then gets it before the wallet's own broadcast`() = rig { r, host ->
        val quote = r.signed()
        assertEquals(listOf("offer", "check"), r.events, "the host was asked for outputs while online, and has not seen the transaction")
        assertTrue(host.got.isEmpty() && r.sentTxs.isEmpty())

        // radios still off: the gate stays in front of the out path
        assertIs<SendResult.NotSent>(r.spender.broadcast("w1"))
        assertTrue(host.got.isEmpty() && r.sentTxs.isEmpty())
        assertTrue(r.spender.hasSigned("w1"))

        r.radios.set(wifi = true)
        val sent = assertIs<SendResult.Sent>(r.spender.broadcast("w1"))
        assertTrue(sent.hostConfirmed)
        assertEquals(listOf("offer", "check", "host", "broadcast"), r.events)
        val tx = r.sentTxs.single()
        assertEquals(listOf(50_000L, 50_000L, quote.change!!.sats), tx.outputs.map { it.value })
        assertContentEquals(s1, tx.outputs[0].script)
        assertContentEquals(s2, tx.outputs[1].script)
        assertEquals(tx.txidHex(), host.got.single().txid)
        assertEquals(tx.toHex(), host.got.single().rawHex)
        assertFalse(r.spender.hasSigned("w1"))
    }

    @Test
    fun `a host that refuses stops the paper spend, so nothing is broadcast, but the coins stay held because it saw the bytes`() = rig { r, host ->
        host.answer = { HostAnswer.Rejected("no such reference") }
        val before = r.spender.maxSendable("w1")
        r.signed()
        r.radios.set(wifi = true)
        val result = assertIs<SendResult.HostRejected>(r.spender.broadcast("w1"))
        assertEquals("no such reference", result.reason)
        assertTrue(r.sentTxs.isEmpty() && "broadcast" !in r.events)
        assertTrue(r.ledger.pending().single().mayHaveGoneOut)
        assertFalse(r.spender.hasSigned("w1"))
        assertTrue(r.spender.maxSendable("w1") < before, "held coins are not spendable")
    }

    @Test
    fun `at level 2 a host that named our txid with operators that only knew it is Sent, and one that named another id is held`() {
        for ((names, sent) in listOf(FakeHost.Names.OURS to true, FakeHost.Names.OTHER to false)) {
            rig { r, host ->
                host.names = names
                r.signed()
                r.radios.set(wifi = true)
                r.rig.lie = { m, _, _ -> if (m == ChainRig.BROADCAST) io.github.rexstarbsv.simplysats.core.electrum.Reply.Error(1, "txn-already-known") else null }
                val result = r.spender.broadcast("w1")
                if (sent) assertIs<SendResult.Sent>(result) else assertIs<SendResult.MayHaveGoneOut>(result)
                assertEquals(!sent, r.ledger.pending().single().mayHaveGoneOut)
            }
        }
    }

    @Test
    fun `a lost host answer does not stop the wallet's own broadcast, and the payment says so`() {
        for (lost in listOf(HostAnswer.Lost(true), HostAnswer.Lost(false))) {
            rig { r, host ->
                host.answer = { lost }
                r.signed()
                r.radios.set(wifi = true)
                val sent = assertIs<SendResult.Sent>(r.spender.broadcast("w1"))
                assertFalse(sent.hostConfirmed)
                assertEquals(listOf("offer", "check", "host", "broadcast"), r.events)
            }
        }
    }

    @Test
    fun `when the network is down a host that may hold the transaction makes it may-have-gone-out, one that never had it keeps the signed transaction`() {
        rig { r, host ->
            host.answer = { r.rig.net.down = true; HostAnswer.Accepted() }
            r.signed()
            r.radios.set(wifi = true)
            assertIs<SendResult.MayHaveGoneOut>(r.spender.broadcast("w1"))
            assertEquals(1, r.ledger.pending().size)
            assertFalse(r.spender.hasSigned("w1"))
        }
        rig { r, host ->
            host.answer = { r.rig.net.down = true; HostAnswer.Lost(false) }
            r.signed()
            r.radios.set(wifi = true)
            assertIs<SendResult.NotSent>(r.spender.broadcast("w1"))
            assertTrue(r.spender.hasSigned("w1"), "nothing may be out: the same button tries again")
        }
    }

    @Test
    fun `a transaction the phone's own check refuses never reaches the host`() = rig { r, host ->
        val quote = assertIs<Prepared.Ready>(r.spender.preparePayMail("w1", handle, 100_000, false)).quote
        r.builder = { a, f ->
            val good = WalletSpender.signFrozen(a, f)
            val wrong = Bip32.fromSeed(ByteArray(32) { 6 })
            val unsigned = TxBuilder.buildUnsigned(f.coins.map { it.utxo }, good.signedTx.outputs.map { TxBuilder.Output(it.script, it.value) })
            val signed = TxBuilder.signP2pkh(unsigned, f.coins.map { it.utxo }, f.coins.map { wrong })
            SpendBuilder.Plan(signed, good.coins, good.feeSats, good.changeSats, good.inputCount)
        }
        assertEquals(PaperSignResult.Refused, r.spender.sign("w1", quote, PHRASE_12.toCharArray(), CharArray(0)))
        assertTrue(host.got.isEmpty() && "host" !in r.events && r.sentTxs.isEmpty())
        assertTrue(r.ledger.pending().isEmpty())
    }

    @Test
    fun `a transaction that differs from the reviewed host outputs is refused at signing`() = rig { r, host ->
        val quote = assertIs<Prepared.Ready>(r.spender.preparePayMail("w1", handle, 100_000, false)).quote
        r.builder = { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, f.payments.take(1), f.changeIndex, dustThresholdSats = 545) }
        assertEquals(PaperSignResult.Refused, r.spender.sign("w1", quote, PHRASE_12.toCharArray(), CharArray(0)))
        assertTrue(host.got.isEmpty() && r.sentTxs.isEmpty() && r.ledger.pending().isEmpty())
    }
}
