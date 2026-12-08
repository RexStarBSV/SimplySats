// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.WatchOnlyScan.Complete
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan.Incomplete
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan.State
import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.electrum.Purpose
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.electrum.SpreadConfig
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.HeaderStart
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.send.CheckCoin
import io.github.rexstarbsv.simplysats.core.send.SecondOperatorCheck
import io.github.rexstarbsv.simplysats.core.send.SpendCheckResult
import io.github.rexstarbsv.simplysats.core.sweep.LedgerSweepNetwork
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The scan fixes: the proven depth and the change index never past what a restore from the words reaches, coins
 * pinned to the header their proof folded to, a wallet of any size completing a pass, a transaction given at several
 * heights, the restore check of a kept wallet, the receive cursor, the header store under two threads.
 */
class ScanFixesTest {

    private fun scriptsOf(r: LedgerRig, chain: Long, range: IntRange) =
        range.associate { ChainRig.scripthashOf(r.script(chain, it.toLong())) to r.script(chain, it.toLong()) }

    /** The servers list an invented unmined payment at each of [scripts] (and serve it) while this lie is set. */
    internal fun invent(r: LedgerRig, scripts: Map<String, ByteArray>, tagBase: Int) {
        val made = ConcurrentHashMap<String, Tx>()
        val byTxid = ConcurrentHashMap<String, Tx>()
        r.rig.lie = { m, p, _ ->
            val first = p.firstOrNull() as? String
            when {
                m == ChainRig.HISTORY && first != null && first in scripts -> {
                    val fake = made.getOrPut(first) { payment(tagBase + made.size, listOf(scripts.getValue(first) to 1L)).also { byTxid[it.txidHex()] = it } }
                    Reply.Result("""[{"height":0,"tx_hash":"${fake.txidHex()}"}]""")
                }
                m == ChainRig.TX && first != null && byTxid.containsKey(first) -> Reply.Result("\"${byTxid.getValue(first).toHex()}\"")
                else -> null
            }
        }
    }

    private fun stored(r: LedgerRig) = (r.service.start() as HeaderStart.Ready).store

    // ── M1 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `M1 proven use at 3, invented mempool use at 23 and real dust at 43 keep the address within the restore window`() = LedgerRig().use { r ->
        r.pay(0, 3, 50_000, mine = true)
        val dust = r.pay(0, 43, 1, mine = true)
        invent(r, scriptsOf(r, 0, 23..23), 80_000)
        val ledger = r.ledger()
        repeat(2) {
            val snap = ledger.refresh()
            assertEquals(Notice.NONE, snap.notice)
            assertEquals(3L, snap.state.knownReceive)
            assertTrue(snap.receive.index <= 3 + 20 + 1, "shown ${snap.receive.index}")
        }
        val snap = ledger.snapshot()
        // the dust is a proven coin, listed as found beyond the restore window
        val coin = snap.state.coins.single { it.txid == dust.txidHex() }
        assertEquals(CoinState.PROVEN, coin.state)
        assertEquals(listOf(dust.txidHex()), snap.beyondWindow.map { it.txid })
        // a fresh restore with honest sources reaches every address the app ever showed
        r.rig.lie = { _, _, _ -> null }
        val restored = r.ledger("w2").restore()
        assertEquals(3L, restored.state.knownReceive)
        assertTrue(snap.receive.index <= restored.state.knownReceive + 20)
    }

    @Test
    fun `M1 a chain of proven use no more than 20 apart is walked upward as a restore walks it`() = LedgerRig().use { r ->
        for (i in listOf(0L, 19L, 38L, 57L)) r.pay(0, i, 1_000, mine = true)
        val snap = r.ledger().refresh()
        assertEquals(57L, snap.state.knownReceive)
        assertEquals(58L, snap.receive.index)
        assertTrue(snap.beyondWindow.isEmpty())
    }

    // ── M2 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `M2 invented history on change 0 to 59 never sends change past 19 with nothing proven`() = LedgerRig().use { r ->
        invent(r, scriptsOf(r, 1, 0..59), 90_000)
        val ledger = r.ledger()
        val snap = ledger.refresh()
        assertEquals(Notice.NONE, snap.notice)
        assertEquals(-1L, snap.state.knownChange)
        assertNull(ledger.changeIndex())                                    // every index a restore reaches shows use: refused
    }

    @Test
    fun `M2 the change index stops at the proven change depth plus 20`() = LedgerRig().use { r ->
        r.pay(1, 5, 1_000, mine = true)
        invent(r, scriptsOf(r, 1, 0..24).filterKeys { it != ChainRig.scripthashOf(r.script(1, 5)) }, 91_000)
        val ledger = r.ledger()
        ledger.refresh()
        assertEquals(5L, ledger.snapshot().state.knownChange)
        assertEquals(25L, ledger.changeIndex())                              // 5 + 20: the last a restore reaches
        invent(r, scriptsOf(r, 1, 0..25).filterKeys { it != ChainRig.scripthashOf(r.script(1, 5)) }, 92_000)
        ledger.refresh()
        assertNull(ledger.changeIndex())
        assertNull(ledger.reserve(emptyList(), 26L, 100L, -100L, 1))            // a reservation past it is refused too
    }

    @Test
    fun `M2 a spend is refused with a plain answer when no change index is safe, and goes to a reachable one otherwise`() {
        SendFlowRig().use { r ->
            r.fund(0, 100_000)
            invent(r.lr, scriptsOf(r.lr, 1, 0..59), 93_000)
            r.ledger.refresh()
            assertEquals(Prepared.ChangeBlocked, r.prepare(10_000))
        }
        SendFlowRig().use { r ->
            r.fund(0, 100_000)
            invent(r.lr, scriptsOf(r.lr, 1, 0..10), 94_000)
            r.ledger.refresh()
            val quote = r.ready(10_000)
            assertEquals(r.lr.address(1, 11), quote.change?.address)
        }
    }

    // ── S1 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `S1 a coin is pinned to the header its proof folded to`() = LedgerRig().use { r ->
        val tx = r.pay(0, 0, 30_000, mine = true)
        val height = r.chain.placed.getValue(tx.txidHex()).height
        val snap = r.ledger().refresh()
        assertEquals(stored(r).header(height)!!.hashHex(), snap.state.coins.single().pin)
        assertEquals(stored(r).header(height)!!.hashHex(), snap.state.txs.single().pin)
        assertEquals(30_000L, snap.proven)
    }

    @Test
    fun `S1 a reorganisation seen by wallet A's sync takes wallet B's coin back to reported, and a reported coin is not spendable`() {
        val a = TestChain(Chain.REGTEST.startStore())
        LedgerRig(chain = a, ownStore = true).use { r ->
            val tx = r.pay(0, 0, 50_000, mine = true)
            val height = a.placed.getValue(tx.txidHex()).height
            a.mine(emptyList())
            val wa = r.ledger("a")
            val wb = r.ledger("b")
            assertEquals(50_000L, wa.refresh().proven)
            assertEquals(50_000L, wb.refresh().proven)
            assertEquals(1, SpendSource.spendableCoins(wb.snapshot().state.coins, r.xpub).size)
            a.fork(height, listOf(emptyList(), emptyList(), emptyList()))
            r.rig.lie = { _, _, _ -> Reply.Error(503) }                      // A's pass cannot read anything: it ends incomplete
            assertEquals(Notice.INCOMPLETE, wa.refresh().notice)
            val b = wb.snapshot()                                            // B never ran: the shared header store tells it
            assertEquals(0L, b.proven)
            assertEquals(50_000L, b.reported)
            assertEquals(CoinState.REPORTED, b.state.coins.single().state)
            assertEquals(CoinState.REPORTED, b.state.txs.single().state)
            assertTrue(SpendSource.spendableCoins(b.state.coins, r.xpub).isEmpty())
            assertNull(wb.reserve(listOf(tx.txidHex() to 0), null, 0L, -1L, 1))
        }
    }

    @Test
    fun `S1 a reorganisation seen by a sweep's header sync takes every wallet's coin back to reported`() {
        val a = TestChain(Chain.REGTEST.startStore())
        LedgerRig(chain = a, ownStore = true).use { r ->
            val tx = r.pay(0, 0, 50_000, mine = true)
            val height = a.placed.getValue(tx.txidHex()).height
            a.mine(emptyList())
            val wb = r.ledger("b")
            assertEquals(50_000L, wb.refresh().proven)
            a.fork(height, listOf(emptyList(), emptyList(), emptyList()))
            assertEquals(50_000L, wb.snapshot().proven, "nothing has synced yet")
            LedgerSweepNetwork(Chain.REGTEST, r.service, r.engine(), { r.now }).open().close()
            val b = wb.snapshot()
            assertEquals(0L, b.proven)
            assertEquals(50_000L, b.reported)
            assertTrue(SpendSource.spendableCoins(b.state.coins, r.xpub).isEmpty())
            // and a pass that proves it again on the new chain puts it back
            a.fork(height, listOf(emptyList(), listOf(tx), emptyList(), emptyList()))
            assertEquals(50_000L, wb.refresh().proven)
        }
    }

    @Test
    fun `S1 the second operator also compares the height with the pinned header's height`() = LedgerRig().use { r ->
        val tx = r.pay(0, 0, 40_000, mine = true)
        val height = r.chain.placed.getValue(tx.txidHex()).height
        fun coin(h: Int?) = CheckCoin(tx.txidHex(), 0, 40_000, r.address(0, 0), h, setOf(r.rig.spreader.primary(r.address(0, 0)).id))
        assertEquals(SpendCheckResult.Clear, SecondOperatorCheck.check(r.rig.engine, listOf(coin(height)), r.held()))
        assertIs<SpendCheckResult.Refused>(SecondOperatorCheck.check(r.rig.engine, listOf(coin(height + 1)), r.held()))
        assertIs<SpendCheckResult.Refused>(SecondOperatorCheck.check(r.rig.engine, listOf(coin(0)), r.held()))   // back in the mempool
        assertEquals(SpendCheckResult.Clear, SecondOperatorCheck.check(r.rig.engine, listOf(coin(null)), r.held()))
    }

    // ── S2 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `S2 a wallet of 50 used addresses completes passes with the per-operator cap at 10`() {
        val chain = TestChain(Chain.REGTEST.startStore())
        val rig = ChainRig(chain, spreadConfig = SpreadConfig(maxAddressesPerOperatorPerPass = 10))
        LedgerRig(chain = chain, rig = rig).use { r ->
            repeat(50) { r.pay(0, it.toLong(), 1_000, mine = true) }
            val ledger = r.ledger()
            repeat(3) {
                val snap = ledger.refresh()
                assertEquals(Notice.NONE, snap.notice, "pass $it")
                assertEquals(50_000L, snap.proven)
            }
        }
    }

    @Test
    fun `S2 a source asked about more addresses than the cap reads them all`() {
        val chain = TestChain(Chain.REGTEST.startStore())
        ChainRig(chain, spreadConfig = SpreadConfig(maxAddressesPerOperatorPerPass = 10)).use { rig ->
            val source = rig.source()
            val addresses = (0 until 100).map { Address.p2pkh(Secp256k1.pubKey(java.math.BigInteger.valueOf(it + 2L)), Address.P2PKH_TESTNET) }
            source.beginPass()
            val answers = source.histories(addresses)
            source.endPass()
            assertEquals(100, answers.size)
            assertTrue(answers.values.all { it != null })
        }
    }

    // ── N1 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `N1 a kept wallet runs the two-operator check at its next pass, shows the result, and then goes routine`() = LedgerRig().use { r ->
        r.pay(0, 0, 10_000, mine = true)
        val sh0 = ChainRig.scripthashOf(r.script(0, 0))
        val ledger = r.ledger()
        ledger.deferRestore()
        assertTrue(ledger.snapshot().restorePending)
        assertTrue(r.ledger().snapshot().restorePending, "it survives a restart")
        val snap = ledger.refresh()
        assertEquals(Notice.RESTORE_CHECKED, snap.notice)
        assertFalse(snap.restorePending)
        assertEquals(10_000L, snap.proven)
        assertEquals(2, r.rig.requests.filter { it.method == ChainRig.HISTORY && it.first == sh0 }.map { it.host }.toSet().size)
        r.rig.requests.clear()
        assertEquals(Notice.NONE, ledger.refresh().notice)
        assertEquals(1, r.rig.requests.filter { it.method == ChainRig.HISTORY && it.first == sh0 }.map { it.host }.toSet().size)
    }

    @Test
    fun `N1 the check stays pending until one completes`() = LedgerRig().use { r ->
        r.pay(0, 0, 10_000, mine = true)
        val ledger = r.ledger()
        ledger.deferRestore()
        r.rig.lie = { m, _, _ -> if (m == ChainRig.HISTORY) Reply.Disconnect else null }
        assertEquals(Notice.INCOMPLETE, ledger.refresh().notice)
        assertTrue(r.ledger().snapshot().restorePending)
        r.rig.lie = { _, _, _ -> null }
        assertEquals(Notice.RESTORE_CHECKED, r.ledger().refresh().notice)
        assertFalse(r.ledger().snapshot().restorePending)
    }

    @Test
    fun `N1 a pass that never reached the sources does not use up the session's check`() = LedgerRig().use { r ->
        r.pay(0, 0, 10_000, mine = true)
        val ledger = r.ledger()
        ledger.deferRestore()
        r.rig.lie = { m, _, _ -> if (m != ChainRig.HISTORY) Reply.Disconnect else null }
        assertTrue(ledger.refresh().notice != Notice.RESTORE_CHECKED)
        assertEquals(0, r.rig.count(ChainRig.HISTORY), "the sources were reached")
        r.rig.lie = { _, _, _ -> null }
        assertEquals(Notice.RESTORE_CHECKED, ledger.refresh().notice)
    }

    // ── N2 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `N2 one operator giving a wrong height cannot keep a real coin reported`() {
        for ((name, wrong) in listOf<Pair<String, (Int) -> Int>>("above the tip" to { it + 5_000 }, "a block that does not hold it" to { it + 1 })) {
            val chain = TestChain(Chain.REGTEST.startStore())
            LedgerRig(chain = chain, rig = ChainRig(chain, operatorCount = 2)).use { r ->
                val tx = r.pay(0, 0, 70_000, mine = true)
                r.chain.mine(emptyList())
                val real = chain.placed.getValue(tx.txidHex()).height
                val sh0 = ChainRig.scripthashOf(r.script(0, 0))
                r.rig.lie = { m, p, host ->
                    if (m == ChainRig.HISTORY && host == "op0.invalid" && p[0] == sh0) Reply.Result("""[{"height":${wrong(real)},"tx_hash":"${tx.txidHex()}"}]""") else null
                }
                val snap = r.ledger().restore()
                assertEquals(Notice.NONE, snap.notice, name)
                assertEquals(70_000L, snap.proven, name)
                assertEquals(real, snap.state.coins.single().height, name)
            }
        }
    }

    // ── N3 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `N3 an invented payment moves the screen live and never the stored cursor`() = LedgerRig().use { r ->
        r.pay(0, 0, 10_000, mine = true)
        invent(r, scriptsOf(r, 0, 19..19), 95_000)
        val ledger = r.ledger()
        val during = ledger.refresh()
        assertEquals(20L, during.receive.index)                              // 0 + 20: as far as the guard lets it
        assertTrue(during.state.cursor <= 1L, "stored ${during.state.cursor}")
        r.rig.lie = { _, _, _ -> null }
        val after = ledger.refresh()
        assertEquals(1L, after.receive.index)
        assertEquals(1L, after.state.cursor)
        assertFalse(after.receive.mayHaveBeenUsed)
    }

    // ── N5 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `N5 the header store is read and written by two threads without an error`() {
        val src = TestChain(Chain.REGTEST.startStore())
        repeat(300) { src.mine(emptyList()) }
        val base = src.store.checkpointHeight + 1
        val headers = src.store.headersFrom(base)
        val store = Chain.REGTEST.startStore()
        val errors = java.util.Collections.synchronizedList(ArrayList<Throwable>())
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val readers = List(3) {
            Thread {
                try {
                    while (!done.get()) {
                        val tip = store.tipHeight
                        assertNotNull(store.header(tip))
                        assertNotNull(store.workThrough(tip))
                        store.headersFrom(base)
                        store.tip
                    }
                } catch (e: Throwable) { errors += e }
            }
        }
        readers.forEach { it.start() }
        for ((i, h) in headers.withIndex()) store.offer(base + i, listOf(h), 4_000_000_000L)
        done.set(true)
        readers.forEach { it.join() }
        assertTrue(errors.isEmpty(), errors.joinToString { it.toString() })
        assertEquals(base + headers.size - 1, store.tipHeight)
    }

    @Test
    fun `N5 a sweep's header sync during a wallet pass neither throws nor leaves the ledger running`() {
        val a = TestChain(Chain.REGTEST.startStore())
        LedgerRig(chain = a, ownStore = true).use { r ->
            repeat(5) { r.pay(0, it.toLong(), 1_000, mine = true) }
            val ledger = r.ledger()
            val errors = java.util.Collections.synchronizedList(ArrayList<Throwable>())
            val done = java.util.concurrent.atomic.AtomicBoolean(false)
            val syncer = Thread {
                try {
                    while (!done.get()) r.service.sync(r.now / 1000)
                } catch (e: Throwable) { errors += e }
            }
            syncer.start()
            repeat(5) { assertFalse(ledger.refresh().running) }
            done.set(true)
            syncer.join()
            assertTrue(errors.isEmpty(), errors.joinToString { it.toString() })
            assertFalse(ledger.snapshot().running)
        }
    }

    @Test
    fun `N5 an unplanned failure ends the pass incomplete and never leaves it running`() = LedgerRig().use { r ->
        r.pay(0, 0, 10_000, mine = true)
        val boom = object : HeaderFeed {
            override val bytesRead = 0L
            override fun tipHeight(): Int = throw IndexOutOfBoundsException("a header store changed under the pass")
            override fun batchOn(start: Int, parentHash: ByteArray, limit: Int, kind: EgressPolicy.TrafficKind): List<BlockHeader> = throw IndexOutOfBoundsException("x")
        }
        val service = HeaderService(Chain.REGTEST, r.files, { listOf(boom) }, { r.chain.store }, { null })
        val ledger = r.ledger(service = service)
        val snap = ledger.refresh()
        assertEquals(Notice.INCOMPLETE, snap.notice)
        assertFalse(snap.running)
        assertFalse(ledger.snapshot().running)
    }

    // ── N7 ──────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `N7 a scan that stops at the round limit hands back its depth and the proven coins at addresses it read, and the next try goes on from there`() {
        val account = Bip32.fromSeed(ByteArray(32) { (it * 13 + 1).toByte() }).derivePath(listOf(44 + Bip32.HARDENED, Bip32.HARDENED, Bip32.HARDENED))
        val chain = TestChain(Chain.REGTEST.startStore())
        ChainRig(chain).use { rig ->
            val txs = (0L..24L).map { payment(1_000 + it.toInt(), listOf(TxBuilder.p2pkhScript(account.child(0).child(it).pubKey) to 1_000L)) }
            rig.add(*txs.toTypedArray())
            chain.mine(txs)
            fun scan(known: Pair<Long, Long>) = WatchOnlyScan(rig.source(Purpose.SWEEP_IMPORT), chain.store, account.xpub(), Address.P2PKH_TESTNET, gap = 5,
                random = java.util.Random(3), maxRounds = 3, knownUsed = known)
            val first = assertIs<Incomplete>(scan(-1L to -1L).pass())
            assertEquals(14L, first.knownReceive)
            assertEquals((0L..14L).toList(), first.provenCoins.map { it.index }.sorted())
            assertTrue(first.provenCoins.all { it.state == State.CONFIRMED })
            // the same limit again from nothing is stuck at the same place; from the depth carried it finishes
            assertIs<Incomplete>(scan(-1L to -1L).pass())
            val next = assertIs<Complete>(scan(first.knownReceive to first.knownChange).pass())
            assertEquals(25, next.coins.size)
            assertEquals(24L, next.knownReceive)
        }
    }

    @Test
    fun `N7 coins an incomplete scan did not read the address of are not offered`() {
        val account = Bip32.fromSeed(ByteArray(32) { (it * 13 + 1).toByte() }).derivePath(listOf(44 + Bip32.HARDENED, Bip32.HARDENED, Bip32.HARDENED))
        val chain = TestChain(Chain.REGTEST.startStore())
        ChainRig(chain).use { rig ->
            val tx = payment(2_000, listOf(TxBuilder.p2pkhScript(account.child(0).child(0).pubKey) to 1_000L))
            rig.add(tx)
            chain.mine(listOf(tx))
            val sh0 = ChainRig.scripthashOf(TxBuilder.p2pkhScript(account.child(0).child(0).pubKey))
            rig.lie = { m, p, _ -> if (m == ChainRig.HISTORY && p[0] == sh0) Reply.Disconnect else null }
            val result = WatchOnlyScan(rig.source(Purpose.SWEEP_IMPORT), chain.store, account.xpub(), Address.P2PKH_TESTNET, random = java.util.Random(3)).pass()
            assertTrue(assertIs<Incomplete>(result).provenCoins.isEmpty())
        }
    }
}
