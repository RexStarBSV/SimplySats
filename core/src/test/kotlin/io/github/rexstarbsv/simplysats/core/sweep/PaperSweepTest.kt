// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.sweep

import io.github.rexstarbsv.simplysats.core.ChainRig
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.PreBroadcast
import io.github.rexstarbsv.simplysats.core.ExtendedFormat
import io.github.rexstarbsv.simplysats.core.TestChain
import io.github.rexstarbsv.simplysats.core.LedgerRig
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.electrum.Traffic
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.vm.LeftWhy
import io.github.rexstarbsv.simplysats.core.vm.SweepError
import io.github.rexstarbsv.simplysats.core.vm.SweepPhase
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Sweeping a paper key through the view model, over the regtest chain and the fake operators. */
class PaperSweepTest {
    private fun rig(block: (SweepRig) -> Unit) = SweepRig().use(block)

    private val broadcast = "blockchain.transaction.broadcast"

    @Test
    fun `proven coins are swept in one transaction to the current receive address, listed ones are not, and a restore finds the coin`() = rig { s ->
        val key = s.key(1)
        val pub = s.pubs(key, true)[0]
        val sc = s.script(pub)
        s.payAll(sc to 30_000L, sc to 12_000L, sc to 1L)
        val mempool = s.pay(sc, 5_000, mine = false)
        val index0 = s.wallet.snapshot().receive.index
        val receiveScript = s.script(io.github.rexstarbsv.simplysats.core.WatchOnly.publicKeyAt(s.r.xpub, 0, index0))

        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true))
        vm.lookup()
        val review = vm.state
        assertEquals(SweepPhase.REVIEW, review.phase)
        assertEquals(42_000L, review.provenSats)
        assertEquals(3, review.sourcesAsked); assertEquals(3, review.sourcesAnswered)
        assertEquals(2, review.inputCount)
        assertEquals(170L, review.feeSats)                                  // 340 bytes at 0.5 satoshi a byte
        assertEquals(41_830L, review.outputSats)
        assertEquals(s.wallet.address(0, index0), review.receiveAddress)
        assertNotNull(review.receiveSeal)
        assertEquals(setOf(LeftWhy.UNCONFIRMED, LeftWhy.ONE_SAT), review.left.map { it.why }.toSet())
        assertEquals(listOf(r(s, pub)), review.paperAddresses)

        val held = vm.keyBytes!!
        assertTrue(held.any { it != 0.toByte() })
        vm.confirm()
        assertEquals(SweepPhase.DONE, vm.state.phase)
        assertEquals("", vm.state.key)
        assertNull(vm.keyBytes)
        assertTrue(held.all { it == 0.toByte() }, "the key bytes are wiped")

        val tx = s.sent()!!
        assertEquals(vm.state.txid, tx.txidHex())
        assertEquals(2, tx.inputs.size)
        assertFalse(tx.inputs.any { Hex.encode(it.prevHash.reversedArray()) == mempool.txidHex() }, "a reported coin is not swept")
        assertEquals(1, tx.outputs.size)
        assertEquals(41_830L, tx.outputs[0].value)
        assertEquals(Hex.encode(receiveScript), Hex.encode(tx.outputs[0].script))
        assertEquals(index0 + 1, s.wallet.snapshot().receive.index, "Keep apart claims the one address it paid, so another round pays a different one")
        // the whole signed transaction passes the phone's own check, read back from its bytes
        val parsed = io.github.rexstarbsv.simplysats.core.Tx.parseExact(tx.serialize())
        val parents = s.r.rig.knownTxs().associateBy { it.txidHex() }
        val coins = parsed.inputs.map { i -> parents.getValue(Hex.encode(i.prevHash.reversedArray())).outputs[i.prevIndex.toInt()].let { ExtendedFormat.Coin(it.value, it.script) } }
        PreBroadcast.check(parsed, coins)

        // the sweep asked on circuits of its own kind, every operator, only scripthashes
        val asked = s.r.rig.requests.toList()
        assertTrue(asked.isNotEmpty() && asked.all { it.circuit.traffic == Traffic.SWEEP })
        val all = asked.joinToString(" ") { it.method + it.params }
        assertFalse(all.contains(s.wif(key, true)) || all.contains(Hex.encode(s.be32(key))) || all.contains(review.paperAddresses[0]))
        assertEquals(setOf("op0.invalid", "op1.invalid", "op2.invalid"), asked.filter { it.method == ChainRig.HISTORY }.map { it.host }.toSet())

        // mine it; a wallet restored from nothing finds the coin at the address on screen
        s.r.chain.mine(listOf(tx))
        val restored = s.r.ledger("w2").restore()
        assertEquals(Notice.NONE, restored.notice)
        assertEquals(41_830L, restored.proven)
        val coin = restored.state.coins.single { it.state == io.github.rexstarbsv.simplysats.core.ledger.CoinState.PROVEN }
        assertEquals(0L, coin.chain); assertEquals(index0, coin.index)
        val restoreTokens = s.r.rig.requests.filter { it.circuit.traffic == Traffic.RESTORE }.map { it.circuit.token }.toSet()
        assertTrue(restoreTokens.isNotEmpty() && restoreTokens.intersect(asked.map { it.circuit.token }.toSet()).isEmpty(), "the wallet's circuits are not the sweep's")
    }

    private fun r(s: SweepRig, pub: ByteArray) = io.github.rexstarbsv.simplysats.core.Address.p2pkh(pub, io.github.rexstarbsv.simplysats.core.Address.P2PKH_TESTNET)

    @Test
    fun `a key with no compression flag is looked up at both addresses`() = rig { s ->
        val key = s.key(2)
        val (uncompressed, compressed) = s.pubs(key, false)
        s.payAll(s.script(uncompressed) to 20_000L, s.script(compressed) to 10_000L)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, false)); vm.lookup()
        assertEquals(2, vm.state.paperAddresses.size)
        assertEquals(30_000L, vm.state.provenSats)
        assertEquals(2, vm.state.inputCount)
        vm.setMode(SweepBuilder.Mode.ONE_PAYMENT)
        assertEquals(30_000L, vm.state.provenSats)
        vm.confirm()
        assertEquals(SweepPhase.DONE, vm.state.phase)
        val tx = s.sent()!!
        val keyLengths = tx.inputs.map { input -> input.script[(input.script[0].toInt() and 0xff) + 1].toInt() and 0xff }.sorted()
        assertEquals(listOf(33, 65), keyLengths, "each input is signed with the key its coin pays")
        assertEquals(30_000L - vm.state.feeSats, tx.outputs.single().value)
        // the fee follows the larger input: 4 + 1 + 2 * 148 + 32 + 1 + 34 + 4 bytes at 0.5 satoshi a byte, rounded up
        assertEquals((io.github.rexstarbsv.simplysats.core.TxBuilder.estimateSizeBytes(2, 1, 32) * 500L + 999) / 1000, vm.state.feeSats)
    }

    @Test
    fun `a compressed key looks only at its own address, and a coin at the other address stays`() = rig { s ->
        val key = s.key(3)
        s.pay(s.script(s.pubs(key, false)[0]), 50_000)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        assertEquals(SweepError.NOTHING_FOUND, vm.state.error)
        assertEquals(1, vm.state.paperAddresses.size)
    }

    @Test
    fun `a BIP 38 key asks for its passphrase, and a wrong passphrase is not a damaged key`() = rig { s ->
        val key = s.key(4)
        val enc = Bip38Maker.plain(key, true, "secret", io.github.rexstarbsv.simplysats.core.Address.P2PKH_TESTNET)
        s.pay(s.script(s.pubs(key, true)[0]), 25_000)
        val vm = s.sweepVm()
        vm.setKey(enc); vm.lookup()
        assertEquals(SweepPhase.PASSPHRASE, vm.state.phase)
        vm.setPassphrase("nope"); vm.lookup()
        assertEquals(SweepError.WRONG_PASSPHRASE, vm.state.error)
        assertEquals(SweepPhase.PASSPHRASE, vm.state.phase)
        assertEquals("", vm.state.passphrase)
        assertTrue(s.r.rig.requests.isEmpty(), "nothing is looked up before the key opens")
        vm.setPassphrase("secret"); vm.lookup()
        assertEquals(SweepPhase.REVIEW, vm.state.phase)
        assertEquals(25_000L, vm.state.provenSats)
        // a damaged key is told apart
        val damaged = enc.dropLast(1) + (if (enc.last() == 'A') 'B' else 'A')
        val vm2 = s.sweepVm()
        vm2.setKey(damaged); vm2.setPassphrase("secret"); vm2.lookup()
        assertEquals(SweepError.DAMAGED, vm2.state.error)
        // an EC-multiplied key opens the same way
        val ec = Bip38Maker.ecMultiplied("ec pass", ByteArray(8) { 9 }, ByteArray(24) { (it + 1).toByte() }, true, false, io.github.rexstarbsv.simplysats.core.Address.P2PKH_TESTNET)
        val vm3 = s.sweepVm()
        vm3.setKey(ec); vm3.setPassphrase("ec pass"); vm3.lookup()
        assertEquals(SweepError.NOTHING_FOUND, vm3.state.error)
    }

    @Test
    fun `a key for another network is refused with the reason, before any lookup`() = rig { s ->
        val vm = s.sweepVm()
        vm.setKey("KwDiBf89QgGbjEhKnhXJuH7LrciVrZi3qYjgd9M7rFU73sVHnoWn"); vm.lookup()
        assertEquals(SweepError.OTHER_NETWORK, vm.state.error)
        vm.setKey("not a key"); vm.lookup()
        assertEquals(SweepError.KEY_INVALID, vm.state.error)
        assertTrue(s.r.rig.requests.isEmpty())
    }

    @Test
    fun `no coins found says by how many of how many sources, and one source's empty answer does not decide`() = rig { s ->
        val key = s.key(5)
        val sc = s.script(s.pubs(key, true)[0])
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        assertEquals(SweepError.NOTHING_FOUND, vm.state.error)
        assertEquals(3, vm.state.sourcesAsked); assertEquals(3, vm.state.sourcesAnswered)
        // one operator is down: two of three read it
        s.r.rig.lie = { m, _, host -> if (m == ChainRig.HISTORY && host == "op1.invalid") Reply.Disconnect else null }
        val vm2 = s.sweepVm()
        vm2.setKey(s.wif(key, true)); vm2.lookup()
        assertEquals(SweepError.NOTHING_FOUND, vm2.state.error)
        assertEquals(3, vm2.state.sourcesAsked); assertEquals(2, vm2.state.sourcesAnswered)
        // a source that says "empty" about a funded key is outvoted by the others
        s.pay(sc, 40_000)
        s.r.rig.lie = { m, _, host -> if (m == ChainRig.HISTORY && host == "op0.invalid") Reply.Result("[]") else null }
        val vm3 = s.sweepVm()
        vm3.setKey(s.wif(key, true)); vm3.lookup()
        assertEquals(SweepPhase.REVIEW, vm3.state.phase)
        assertEquals(40_000L, vm3.state.provenSats)
        // every source silent: nothing is claimed
        s.r.rig.lie = { m, _, _ -> if (m == ChainRig.HISTORY) Reply.Disconnect else null }
        val vm4 = s.sweepVm()
        vm4.setKey(s.wif(key, true)); vm4.lookup()
        assertEquals(SweepError.INCOMPLETE, vm4.state.error)
    }

    @Test
    fun `a coin that is reported and not proven is listed, never swept`() = rig { s ->
        val key = s.key(6)
        val sc = s.script(s.pubs(key, true)[0])
        s.pay(sc, 9_000, mine = false)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        assertEquals(SweepError.ONLY_REPORTED, vm.state.error)
        assertEquals(listOf(LeftWhy.UNCONFIRMED), vm.state.left.map { it.why })
        assertNull(vm.keyBytes)
        // mined, but every source's branch is forged: the coin stays reported
        val tx = s.pay(sc, 11_000)
        s.r.rig.lie = { m, p, _ -> if (m == ChainRig.MERKLE && p[0] == tx.txidHex()) Reply.Result(s.r.rig.merkleJson(tx.txidHex()) { it[0] = "00".repeat(32) }) else null }
        val vm2 = s.sweepVm()
        vm2.setKey(s.wif(key, true)); vm2.lookup()
        assertEquals(setOf(LeftWhy.UNPROVEN, LeftWhy.UNCONFIRMED), vm2.state.left.map { it.why }.toSet())
        assertEquals(SweepError.ONLY_REPORTED, vm2.state.error)
    }

    @Test
    fun `the fee edge, with the numbers`() = rig { s ->
        val key = s.key(7)
        val sc = s.script(s.pubs(key, true)[0])
        // one input, one output: 192 bytes, a fee of 96
        s.pay(sc, 97)
        val tooSmall = s.sweepVm()
        tooSmall.setKey(s.wif(key, true)); tooSmall.lookup()
        assertEquals(SweepError.TOO_SMALL, tooSmall.state.error)
        assertEquals(97L, tooSmall.state.provenSats); assertEquals(96L, tooSmall.state.feeSats)
        assertNull(tooSmall.keyBytes)
        s.pay(sc, 2_000)
        val key2 = s.key(8)
        val sc2 = s.script(s.pubs(key2, true)[0])
        s.pay(sc2, 98)
        val edge = s.sweepVm()
        edge.setKey(s.wif(key2, true)); edge.lookup()
        assertEquals(SweepPhase.REVIEW, edge.state.phase)
        assertEquals(2L, edge.state.outputSats)
        edge.confirm()
        assertEquals(SweepPhase.DONE, edge.state.phase)
        assertEquals(2L, s.sent()!!.outputs.single().value)
        // a coin of 1 satoshi alone is never swept
        val key3 = s.key(9)
        s.pay(s.script(s.pubs(key3, true)[0]), 1)
        val one = s.sweepVm()
        one.setKey(s.wif(key3, true)); one.lookup()
        assertEquals(SweepError.ONLY_REPORTED, one.state.error)
        assertEquals(listOf(LeftWhy.ONE_SAT), one.state.left.map { it.why })
    }

    @Test
    fun `a lost answer is sent but not yet seen, the key stays until the screen is left, and a retry settles it`() = rig { s ->
        val key = s.key(10)
        val sc = s.script(s.pubs(key, true)[0])
        s.pay(sc, 60_000)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        assertEquals(SweepPhase.REVIEW, vm.state.phase)
        val held = vm.keyBytes!!

        // the servers took it, the answer never came back
        s.r.rig.actBeforeLie = true
        s.r.rig.lie = { m, _, _ -> if (m == broadcast) Reply.Delay(1) else null }
        vm.confirm()
        s.r.rig.actBeforeLie = false
        assertEquals(SweepPhase.UNSEEN, vm.state.phase)
        assertNotNull(vm.state.txid)
        assertTrue(held.any { it != 0.toByte() }, "the key stays in memory for a retry")
        val sentBefore = s.r.rig.count(broadcast)
        s.r.rig.lie = { _, _, _ -> null }
        vm.retry()
        assertEquals(SweepPhase.DONE, vm.state.phase)
        assertEquals(sentBefore, s.r.rig.count(broadcast), "a transaction a source already has is not sent again")
        assertTrue(held.all { it == 0.toByte() })

        // the answer was lost and the transaction was NOT taken: the retry sends the same bytes
        val key2 = s.key(11)
        s.pay(s.script(s.pubs(key2, true)[0]), 70_000)
        val vm2 = s.sweepVm()
        vm2.setKey(s.wif(key2, true)); vm2.lookup()
        s.r.rig.swallowBroadcast = true
        s.r.rig.lie = { m, _, _ -> if (m == broadcast) Reply.Disconnect else null }
        vm2.confirm()
        assertEquals(SweepPhase.UNSEEN, vm2.state.phase)
        val txid = vm2.state.txid
        assertTrue(s.r.rig.knownTxs().none { it.txidHex() == txid })
        s.r.rig.swallowBroadcast = false
        s.r.rig.lie = { _, _, _ -> null }
        val count = s.r.rig.count(broadcast)
        vm2.retry()
        assertEquals(SweepPhase.DONE, vm2.state.phase)
        assertEquals(txid, vm2.state.txid)
        assertTrue(s.r.rig.count(broadcast) > count)
        assertTrue(s.r.rig.knownTxs().any { it.txidHex() == txid })

        // leaving the screen forgets the key
        val key3 = s.key(12)
        s.pay(s.script(s.pubs(key3, true)[0]), 80_000)
        val vm3 = s.sweepVm()
        vm3.setKey(s.wif(key3, true)); vm3.lookup()
        val held3 = vm3.keyBytes!!
        s.r.rig.lie = { m, _, _ -> if (m == broadcast) Reply.Disconnect else null }
        vm3.confirm()
        assertEquals(SweepPhase.UNSEEN, vm3.state.phase)
        vm3.wipe()
        assertTrue(held3.all { it == 0.toByte() })
        assertEquals("", vm3.state.key)
        vm3.retry()
        assertEquals(SweepPhase.INPUT, vm3.state.phase)
    }

    @Test
    fun `a refusal is not a lost answer, and nothing is moved`() = rig { s ->
        val key = s.key(13)
        s.pay(s.script(s.pubs(key, true)[0]), 60_000)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        s.r.rig.swallowBroadcast = true
        s.r.rig.lie = { m, _, _ -> if (m == broadcast) Reply.Error(1) else null }
        vm.confirm()
        assertEquals(SweepPhase.REVIEW, vm.state.phase)
        assertEquals(SweepError.REJECTED, vm.state.error)
        assertNull(s.sent())
    }

    @Test
    fun `one operator taking the sweep is not enough to call it sent`() = rig { s ->
        val key = s.key(15)
        s.pay(s.script(s.pubs(key, true)[0]), 60_000)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        s.r.rig.swallowBroadcast = true
        var first = true
        s.r.rig.lie = { m, _, _ -> if (m == broadcast) { if (first) { first = false; null } else Reply.Disconnect } else null }
        val before = s.r.rig.count(broadcast)
        vm.confirm()
        assertEquals(SweepPhase.UNSEEN, vm.state.phase)
        assertEquals(3, s.r.rig.count(broadcast) - before, "every operator is asked until two have taken it")
    }

    @Test
    fun `a retry does not end on one operator serving the bytes back`() = rig { s ->
        val key = s.key(17)
        s.pay(s.script(s.pubs(key, true)[0]), 60_000)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        s.r.rig.swallowBroadcast = true
        var raw: String? = null
        var first = true
        s.r.rig.lie = { m, p, h -> when {
            m == broadcast -> { raw = p[0] as String; if (first) { first = false; null } else Reply.Disconnect }
            m == "blockchain.transaction.get" && raw != null && h == "op0.invalid" -> Reply.Result("\"$raw\"")
            m == "blockchain.transaction.get" -> Reply.Disconnect
            else -> null } }
        vm.confirm()
        assertEquals(SweepPhase.UNSEEN, vm.state.phase)
        vm.retry()
        assertTrue(vm.state.phase != SweepPhase.DONE, "one operator's echo ended the sweep")
        assertNotNull(vm.keyBytes)
    }

    @Test
    fun `an operator that refused and then serves the bytes back does not make the sweep sent`() = rig { s ->
        val key = s.key(16)
        s.pay(s.script(s.pubs(key, true)[0]), 60_000)
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        s.r.rig.swallowBroadcast = true
        var raw: String? = null
        s.r.rig.lie = { m, p, h -> when {
            m == broadcast -> { raw = p[0] as String; Reply.Error(1, "bad-txns-inputs-missingorspent") }
            m == "blockchain.transaction.get" && raw != null && h == "op0.invalid" -> Reply.Result("\"$raw\"")
            else -> null } }
        vm.confirm()
        assertEquals(SweepPhase.REVIEW, vm.state.phase)
        assertEquals(SweepError.REJECTED, vm.state.error)
    }

    @Test
    fun `with no route, or no source answering, the key is not kept and nothing is claimed`() = rig { s ->
        val key = s.key(14)
        s.services.sweepNet = object : SweepNetwork {
            override val chain = s.chain
            override fun open(): SweepSession = throw SweepUnavailable(Notice.NO_ROUTE)
        }
        val none = s.sweepVm()
        none.setKey(s.wif(key, true)); none.lookup()
        assertEquals(SweepError.NO_ROUTE, none.state.error)
        assertNull(none.keyBytes)
        s.services.sweepNet = s.net
        s.r.rig.lie = { _, _, _ -> Reply.Disconnect }
        val vm = s.sweepVm()
        vm.setKey(s.wif(key, true)); vm.lookup()
        assertEquals(SweepError.INCOMPLETE, vm.state.error)
        assertNull(vm.keyBytes)
    }

    @Test
    fun `the sweep never advances the receive index, also at the gap limit, and a restore finds the coin there`() {
        LedgerRig().use { lr ->
            SweepRig(lr).use { s ->
                lr.pay(0, 0, 9_000, mine = true)
                s.wallet.refresh()
                while (s.wallet.newAddress()) { /* every address the guard allows */ }
                val before = s.wallet.snapshot().receive
                assertTrue(before.stopped, "at the gap limit")
                assertEquals(0L, before.provenUsed)
                assertEquals(20L, before.index)
                val key = s.key(15)
                s.pay(s.script(s.pubs(key, true)[0]), 55_000)
                val vm = s.sweepVm()
                vm.setKey(s.wif(key, true)); vm.lookup()
                assertEquals(s.wallet.address(0, 20), vm.state.receiveAddress)
                vm.confirm()
                assertEquals(SweepPhase.DONE, vm.state.phase)
                assertEquals(before.provenUsed, s.wallet.snapshot().receive.provenUsed, "the proven depth did not move")
                assertTrue(s.wallet.snapshot().receive.waiting, "the destination is on its way: no address is shown until it confirms")
                assertFalse(s.wallet.newAddress())
                lr.chain.mine(listOf(s.sent()!!))
                val restored = lr.ledger("w9").restore()
                assertEquals(9_000L + vm.state.outputSats, restored.proven)
            }
        }
    }

    /** What a wallet could hold before a sweep, whatever the sweep does: it is found again by a restore from nothing. */
    @Test
    fun `property - a sweep into a wallet that was paid anywhere the app allowed is found again by a restore`() {
        for (seed in 1L..8L) {
            val random = Random(seed)
            val chain = TestChain(io.github.rexstarbsv.simplysats.core.Chain.REGTEST.startStore())
            LedgerRig(chain = chain, rig = ChainRig(chain, 3, seed = seed)).use { lr ->
                SweepRig(lr).use { s ->
                    var expected = 0L
                    repeat(random.nextInt(4)) {
                        val view = s.wallet.snapshot().receive
                        val index = if (random.nextBoolean()) view.index else random.nextInt(view.index.toInt() + 1).toLong()
                        val sats = 1_000L + random.nextInt(40_000)
                        lr.pay(0, index, sats, mine = true)
                        expected += sats
                        s.wallet.refresh()
                        repeat(random.nextInt(6)) { s.wallet.newAddress() }
                    }
                    val compressed = random.nextBoolean()
                    val key = s.key(100 + seed)
                    val pubs = s.pubs(key, compressed)
                    val coins = 1 + random.nextInt(4)
                    var funded = 0L
                    repeat(coins) {
                        val sats = 300L + random.nextInt(50_000)
                        s.pay(s.script(pubs[random.nextInt(pubs.size)]), sats, mine = random.nextInt(5) != 0)
                    }
                    val vm = s.sweepVm()
                    vm.setKey(s.wif(key, compressed)); vm.lookup()
                    if (vm.state.phase != SweepPhase.REVIEW) return@use       // nothing proven: nothing to sweep
                    funded = vm.state.outputSats
                    val indexBefore = s.wallet.snapshot().receive.index
                    val parts = vm.state.review!!.lines.size
                    vm.confirm()
                    assertEquals(SweepPhase.DONE, vm.state.phase, "seed $seed")
                    assertEquals(indexBefore + parts, s.wallet.snapshot().receive.index, "seed $seed")
                    lr.chain.mine(s.sentAll())
                    val restored = lr.ledger("restored").restore()
                    assertEquals(expected + funded, restored.proven, "seed $seed")
                }
            }
        }
    }
}
