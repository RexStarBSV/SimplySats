// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.Quote
import io.github.rexstarbsv.simplysats.core.send.PaperSignResult
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Level 2 at the spender: the plan is made online like level 1, the words are typed with the radios off, one
 * transaction is signed and held in memory, everything secret is wiped, and only then is it broadcast.
 */
class PaperSpendTest {
    private val pass25 = "correct horse"

    private fun paper(phrase: String = PHRASE_12, pass: String = "", block: (SendFlowRig) -> Unit) =
        SendFlowRig(account = Keygen.account(phrase, pass), level = ColdLevel.TWO).use(block)

    private fun SendFlowRig.sign(quote: Quote, phrase: String = PHRASE_12, pass: String = ""): Triple<PaperSignResult, CharArray, CharArray> {
        val w = phrase.toCharArray()
        val p = pass.toCharArray()
        return Triple(spender.sign("w1", quote, w, p), w, p)
    }

    private fun CharArray.wiped() = all { it == '\u0000' }

    @Test
    fun `plan online, sign with the words, wipe, then broadcast once the radios are back`() = paper { r ->
        r.fund(0, 1_000_000)
        r.fund(1, 500_000)
        val quote = r.ready(200_000)
        assertEquals(listOf("check"), r.events, "the second operator is asked while the network is up")
        val (res, w, p) = r.sign(quote)
        val signed = assertIs<PaperSignResult.Signed>(res)
        assertTrue(w.wiped() && p.wiped(), "the word array is wiped before sign returns")
        assertTrue(r.spender.hasSigned("w1"))
        assertTrue(r.sentTxs.isEmpty(), "nothing goes out while the radios are off")
        assertEquals(listOf("check"), r.events, "no unlock and no broadcast yet")

        // still quiet: the network is not back, so nothing is sent and the signed transaction stays
        assertIs<SendResult.NotSent>(r.spender.broadcast("w1"))
        assertTrue(r.sentTxs.isEmpty())
        assertTrue(r.spender.hasSigned("w1"))

        r.radios.set(wifi = true)
        val sent = assertIs<SendResult.Sent>(r.spender.broadcast("w1"))
        assertEquals(signed.txid, sent.txid)
        assertEquals(listOf("check", "broadcast"), r.events)
        val tx = r.sentTxs.single()
        assertEquals(listOf(200_000L, quote.change!!.sats), tx.outputs.map { it.value })
        assertContentEquals(Address.scriptForP2pkhAddress(r.outside, Address.P2PKH_TESTNET), tx.outputs[0].script)
        assertContentEquals(r.lr.script(1, 0), tx.outputs[1].script)
        assertFalse(r.spender.hasSigned("w1"))
        assertTrue(r.ledger.pending().isNotEmpty(), "the coins count as spent until a pass reports the payment")
    }

    @Test
    fun `wrong words are refused with one plain answer, nothing is signed, and the plan is still there`() = paper { r ->
        r.fund(0, 1_000_000)
        val quote = r.ready(100_000)
        val before = r.spender.maxSendable("w1")
        val wrong = listOf(
            PHRASE_24,
            PHRASE_12_B,
            // a valid phrase with the last word swapped for one that breaks the checksum
            PHRASE_12.substringBeforeLast(' ') + " abandon",
            // one word short
            PHRASE_12.substringBeforeLast(' '),
            "",
            // not words of the list
            "abandon ".repeat(11) + "abandoned",
        )
        for (phrase in wrong) {
            val (res, w, p) = r.sign(quote, phrase)
            assertEquals(PaperSignResult.NotThisWallet, res, phrase)
            assertTrue(w.wiped() && p.wiped())
            assertFalse(r.spender.hasSigned("w1"))
            assertTrue(r.ledger.pending().isEmpty())
            assertEquals(before, r.spender.maxSendable("w1"))
        }
        assertTrue(r.sentTxs.isEmpty())
        // typed case and spacing are forgiven, as at the gate
        val (ok, _, _) = r.sign(quote, "  " + PHRASE_12.uppercase().replace(" ", "   ") + "\n")
        assertIs<PaperSignResult.Signed>(ok)
    }

    @Test
    fun `a wrong or missing 25th word is refused the same way, and an extra one too`() {
        paper(PHRASE_12, pass25) { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            for (p in listOf("", "correct hors", "Correct horse", "correct horse ", "x")) {
                val (res, w, pw) = r.sign(quote, PHRASE_12, p)
                assertEquals(PaperSignResult.NotThisWallet, res, "25th word '$p'")
                assertTrue(w.wiped() && pw.wiped())
                assertTrue(r.ledger.pending().isEmpty())
            }
            assertIs<PaperSignResult.Signed>(r.sign(quote, PHRASE_12, pass25).first)
        }
        paper(PHRASE_12, "") { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            assertEquals(PaperSignResult.NotThisWallet, r.sign(quote, PHRASE_12, "anything").first)
            assertIs<PaperSignResult.Signed>(r.sign(quote, PHRASE_12, "").first)
        }
    }

    @Test
    fun `a radio that comes on at any point of signing aborts it and leaves nothing behind`() {
        // reads: 0 before the words are used, 1 after the account is made, 2 after the last use of a key
        for (k in 0..2) {
            paper { r ->
                r.fund(0, 1_000_000)
                val quote = r.ready(100_000)
                val before = r.spender.maxSendable("w1")
                r.radios.onRead = { n -> if (n == k) r.radios.set(wifi = true) }
                val (res, w, p) = r.sign(quote)
                assertEquals(PaperSignResult.Aborted, res, "radio on at read $k")
                assertTrue(w.wiped() && p.wiped(), "words wiped after an abort at read $k")
                assertFalse(r.spender.hasSigned("w1"))
                assertTrue(r.ledger.pending().isEmpty(), "coins given back")
                assertEquals(0L, r.ledger.changeIndex())
                assertEquals(before, r.spender.maxSendable("w1"))
                assertTrue(r.sentTxs.isEmpty() && "broadcast" !in r.events)
                // with the radio off again the same plan signs
                r.radios.onRead = {}
                r.radios.set(wifi = false)
                assertIs<PaperSignResult.Signed>(r.sign(quote).first)
            }
        }
    }

    @Test
    fun `every radio on at the start refuses to sign`() {
        val ons = listOf<(io.github.rexstarbsv.simplysats.core.radio.FakeRadios) -> Unit>(
            { it.set(flightMode = false) }, { it.set(wifi = true) }, { it.set(bluetooth = true) }, { it.set(nfcPresent = true, nfc = true) },
        )
        for (on in ons) paper { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            on(r.radios)
            val (res, w, _) = r.sign(quote)
            assertEquals(PaperSignResult.Aborted, res)
            assertTrue(w.wiped())
            assertFalse(r.spender.hasSigned("w1"))
        }
    }

    @Test
    fun `the plan cannot change between the online review and the offline signing`() {
        val other = Address.scriptForP2pkhAddress(Address.p2pkh(Bip32.fromSeed(ByteArray(32) { 4 }).pubKey, Address.P2PKH_TESTNET), Address.P2PKH_TESTNET)!!
        val tampers = mapOf<String, (SendFlowRig) -> (Bip32, io.github.rexstarbsv.simplysats.core.send.Frozen) -> SpendBuilder.Plan>(
            "another address" to { _ -> { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, listOf(TxBuilder.Output(other, f.amountSats)), f.changeIndex, dustThresholdSats = 545) } },
            "another amount" to { _ -> { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, listOf(TxBuilder.Output(f.destScript, f.amountSats + 1)), f.changeIndex, dustThresholdSats = 545) } },
            "the change to another key" to { _ -> { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, listOf(TxBuilder.Output(f.destScript, f.amountSats)), f.changeIndex + 1, dustThresholdSats = 545) } },
            "another fee" to { _ -> { a, f -> SpendBuilder.buildSignedFromPayments(a, f.coins, listOf(TxBuilder.Output(f.destScript, f.amountSats)), f.changeIndex, feePerKb = 1_000, dustThresholdSats = 545) } },
            "other coins" to { r -> { a, f ->
                val all = SpendSource.spendableCoins(r.ledger.snapshot().state.coins, r.lr.xpub)
                SpendBuilder.buildSignedFromPayments(a, all, listOf(TxBuilder.Output(f.destScript, f.amountSats)), f.changeIndex, dustThresholdSats = 545)
            } },
        )
        for ((name, tamper) in tampers) paper { r ->
            r.fund(0, 1_000_000); r.fund(1, 1_000_000); r.fund(2, 1_000_000)
            val quote = r.ready(100_000)
            r.builder = tamper(r)
            val (res, w, _) = r.sign(quote)
            assertEquals(PaperSignResult.Refused, res, name)
            assertTrue(w.wiped())
            assertFalse(r.spender.hasSigned("w1"), name)
            assertTrue(r.ledger.pending().isEmpty(), "$name: the coins are given back")
            assertEquals(0, r.rig.count(ChainRig.BROADCAST), name)
        }

        paper { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            // a second review replaces the first: the first quote signs nothing
            val second = r.ready(150_000)
            assertNotEquals(quote, second)
            assertEquals(PaperSignResult.Stale, r.sign(quote).first)
            // a stale attempt drops the plan: a new review is needed, never a guess at which one was meant
            assertEquals(PaperSignResult.Stale, r.sign(second).first)
        }
        paper { r ->
            // too old: the second operator's answer is stale, so a new plan is needed
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            r.lr.now += WalletSpender.PAPER_MAX_REVIEW_MS + 1
            assertEquals(PaperSignResult.Stale, r.sign(quote).first)
        }
        paper { r ->
            // a coin the check no longer vouches for is not signed
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            val coin = r.ledger.snapshot().state.coins.single()
            r.ledger.markForRecheck(setOf(coin.txid to coin.vout))
            assertEquals(PaperSignResult.Stale, r.sign(quote).first)
        }
    }

    @Test
    fun `the phone's own check runs on the signed bytes before the keys are let go`() = paper { r ->
        r.fund(0, 1_000_000)
        val quote = r.ready(100_000)
        r.builder = { a, f ->
            val good = WalletSpender.signFrozen(a, f)
            val wrong = Bip32.fromSeed(ByteArray(32) { 6 })
            val unsigned = TxBuilder.buildUnsigned(f.coins.map { it.utxo }, good.signedTx.outputs.map { TxBuilder.Output(it.script, it.value) })
            val signed = TxBuilder.signP2pkh(unsigned, f.coins.map { it.utxo }, f.coins.map { wrong })
            SpendBuilder.Plan(signed, good.coins, good.feeSats, good.changeSats, good.inputCount)
        }
        assertEquals(PaperSignResult.Refused, r.sign(quote).first)
        assertFalse(r.spender.hasSigned("w1"))
        assertTrue(r.ledger.pending().isEmpty())
    }

    @Test
    fun `leaving before the broadcast discards the transaction and gives the coins back`() = paper { r ->
        r.fund(0, 1_000_000)
        val quote = r.ready(100_000)
        val before = r.spender.maxSendable("w1")
        assertIs<PaperSignResult.Signed>(r.sign(quote).first)
        assertNotEquals(before, r.spender.maxSendable("w1"), "the signed coins are set aside")
        r.spender.discard("w1")
        assertFalse(r.spender.hasSigned("w1"))
        assertEquals(before, r.spender.maxSendable("w1"))
        r.radios.set(wifi = true)
        assertEquals(SendResult.Stale, r.spender.broadcast("w1"), "nothing is left to send")
        assertTrue(r.sentTxs.isEmpty())
    }

    @Test
    fun `a failed broadcast with nothing out keeps the signed transaction for a second try`() = paper { r ->
        r.fund(0, 1_000_000)
        val quote = r.ready(100_000)
        assertIs<PaperSignResult.Signed>(r.sign(quote).first)
        r.radios.set(wifi = true)
        r.rig.net.down = true
        assertIs<SendResult.NotSent>(r.spender.broadcast("w1"))
        assertTrue(r.spender.hasSigned("w1"))
        r.rig.net.down = false
        assertIs<SendResult.Sent>(r.spender.broadcast("w1"))
    }

    @Test
    fun `back-to-back level 2 spends use different coins and different change keys`() = paper { r ->
        r.fund(0, 1_000_000); r.fund(1, 1_000_000); r.fund(2, 1_000_000)
        val q1 = r.ready(100_000)
        assertIs<PaperSignResult.Signed>(r.sign(q1).first)
        r.radios.set(wifi = true)
        assertIs<SendResult.Sent>(r.spender.broadcast("w1"))
        r.radios.set(wifi = false)
        // the second plan is made at once, before the first is mined: it cannot reuse a coin or the change key
        val q2 = r.ready(100_000)
        assertNotEquals(q1.change!!.address, q2.change!!.address)
        assertEquals(r.ledger.address(1, 1), q2.change!!.address)
        assertIs<PaperSignResult.Signed>(r.sign(q2).first)
        r.radios.set(wifi = true)
        assertIs<SendResult.Sent>(r.spender.broadcast("w1"))
        val (a, b) = r.sentTxs
        val ins = { t: Tx -> t.inputs.map { it.prevHash.toList() to it.prevIndex }.toSet() }
        assertTrue(ins(a).intersect(ins(b)).isEmpty())
        assertEquals(r.ledger.address(1, 0), Address.addressOfP2pkhScript(a.outputs[1].script, Address.P2PKH_TESTNET))
        assertEquals(r.ledger.address(1, 1), Address.addressOfP2pkhScript(b.outputs[1].script, Address.P2PKH_TESTNET))
    }

    @Test
    fun `a level 1 spend is not possible from a level 2 wallet and a level 2 wallet cannot be unlocked with a PIN`() = paper { r ->
        r.fund(0, 1_000_000)
        val quote = r.ready(100_000)
        assertEquals(SendResult.Stale, r.spender.send("w1", quote, PIN, ""))
        assertTrue("unlock" !in r.events)
    }
}
