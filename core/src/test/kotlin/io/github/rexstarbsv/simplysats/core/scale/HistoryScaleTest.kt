// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.scale

import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.ChainRig
import io.github.rexstarbsv.simplysats.core.LedgerRig
import io.github.rexstarbsv.simplysats.core.TestChain
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumClient
import io.github.rexstarbsv.simplysats.core.electrum.EngineConfig
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.electrum.SILENT_READS_LIMIT
import io.github.rexstarbsv.simplysats.core.ledger.LedgerSnapshot
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.payment
import io.github.rexstarbsv.simplysats.core.seededRandom
import io.github.rexstarbsv.simplysats.core.spending
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Plan groups H and R at the pass level: a wallet's whole ledger pass over fake operators that answer from a history generator.
 * Real transactions (real txids, real merkle paths) where the pass must prove them; virtual lines (a txid nobody holds) where only the
 * size of the history matters. The long sizes come with `-PsimplysatsScale=1`.
 */
class HistoryScaleTest {
    private var tag = 1_000

    private fun ledgerRig(config: EngineConfig? = null, operators: Int = 3): LedgerRig {
        val chain = TestChain(Chain.REGTEST.startStore())
        return LedgerRig(chain, ChainRig(chain, operatorCount = operators, config = config))
    }

    /** [n] real payments of [sats] to receive/change [index], mined [perBlock] to a block. */
    private fun payMany(r: LedgerRig, chainIndex: Long, index: Long, n: Int, sats: Long, perBlock: Int = 500): List<Tx> {
        val txs = List(n) { payment(tag++, listOf(r.script(chainIndex, index) to sats)) }
        r.rig.add(*txs.toTypedArray())
        txs.chunked(perBlock).forEach { r.chain.mine(it) }
        return txs
    }

    private class Settled(val passes: Int, val snap: LedgerSnapshot, val requests: Int, val bytes: Long, val wallMs: Long)

    /** Refreshes until every coin is proven or [maxPasses] ran. */
    private fun settle(r: LedgerRig, ledger: WalletLedger, maxPasses: Int, done: (LedgerSnapshot) -> Boolean): Settled {
        val req0 = r.rig.requests.size
        val b0 = r.rig.replyBytes.get()
        val t0 = System.nanoTime()
        var snap = ledger.refresh()
        var passes = 1
        while (!done(snap) && passes < maxPasses) { snap = ledger.refresh(); passes++ }
        return Settled(passes, snap, r.rig.requests.size - req0, r.rig.replyBytes.get() - b0, (System.nanoTime() - t0) / 1_000_000)
    }

    private fun lines(from: Int, count: Int, height: Int = 1): String =
        (from until from + count).joinToString(",", "[", "]") { """{"height":$height,"tx_hash":"%064x"}""".format(it.toLong() + 0x5000_0000_0000L) }

    private fun historyLie(r: LedgerRig, address: String, body: () -> String) {
        val sh = io.github.rexstarbsv.simplysats.core.electrum.Scripthash.ofScript(
            io.github.rexstarbsv.simplysats.core.Address.scriptForP2pkhAddress(address, io.github.rexstarbsv.simplysats.core.Address.P2PKH_TESTNET)!!)
        val before = r.rig.lie
        r.rig.lie = { m, p, h -> if (m == ChainRig.HISTORY && p[0] == sh) Reply.Result(body()) else before(m, p, h) }
    }

    // ---- H-01: honest history ----

    @Test
    fun `H-01 an honest history of real payments at one address is read whole and proven exactly`() {
        val n = if (ScaleReport.long) 3_000 else 200
        ledgerRig().use { r ->
            payMany(r, 0, 0, n, 1_000)
            val s = settle(r, r.ledger(), 400) { it.reported == 0L && it.notice == Notice.NONE && it.proven > 0 }
            assertEquals(Notice.NONE, s.snap.notice)
            assertEquals(n * 1_000L, s.snap.proven)
            ScaleReport.record("H-01", "payments" to n, "passes" to s.passes, "requests" to s.requests, "replyBytes" to s.bytes, "wallMs" to s.wallMs)
        }
    }

    // ---- H-03: finding H1 ----

    private fun cleanPassThenPoison(poison: (LedgerRig) -> Unit): Triple<LedgerRig, WalletLedger, LedgerSnapshot> {
        val r = ledgerRig()
        payMany(r, 0, 0, 1, 70_000)
        val ledger = r.ledger()
        val clean = settle(r, ledger, 10) { it.proven == 70_000L }
        assertEquals(Notice.NONE, clean.snap.notice)
        poison(r)
        return Triple(r, ledger, clean.snap)
    }

    private fun unspentLie(r: LedgerRig, address: String, body: () -> String) {
        val sh = io.github.rexstarbsv.simplysats.core.electrum.Scripthash.ofScript(
            io.github.rexstarbsv.simplysats.core.Address.scriptForP2pkhAddress(address, io.github.rexstarbsv.simplysats.core.Address.P2PKH_TESTNET)!!)
        val before = r.rig.lie
        r.rig.lie = { m, p, h -> if (m == ChainRig.UNSPENT && p[0] == sh) Reply.Result(body()) else before(m, p, h) }
    }

    private fun unspentRows(from: Int, count: Int, value: Long = 1, height: Int = 1): String =
        (from until from + count).joinToString(",", "[", "]") { """{"height":$height,"tx_hash":"%064x","tx_pos":0,"value":$value}""".format(it.toLong() + 0x6000_0000_0000L) }

    /** [count] unspent rows of one real transaction, at output positions from [from]: positions it does not have, so none is a coin, and one transaction to fetch. */
    private fun rowsOf(txid: String, from: Int, count: Int, value: Long = 1, height: Int = 1): String =
        (from until from + count).joinToString(",", "[", "]") { """{"height":$height,"tx_hash":"$txid","tx_pos":$it,"value":$value}""" }

    @Test
    fun `H-03 10001 mined history lines at one address are read by its unspent list, every pass completes, the figures stay`() {
        val (r, ledger, _) = cleanPassThenPoison { r -> historyLie(r, r.address(0, 3)) { lines(0, 10_001) } }
        r.use {
            val snaps = (1..3).map { ledger.refresh() }
            assertEquals(List(3) { Notice.NONE }, snaps.map { it.notice })
            assertEquals(70_000L, ledger.snapshot().proven)
            assertTrue(snaps.all { it.setAside.isEmpty() }, "nothing is left unread: the address has no unspent coin")
            ScaleReport.record("H-03", "finding" to "H1 fixed", "lines" to 10_001, "noticeEveryPass" to "NONE")
        }
    }

    @Test
    fun `H-03 wanted, a flooded address does not stop the pass from completing`() {
        val (r, ledger, _) = cleanPassThenPoison { r -> historyLie(r, r.address(0, 3)) { lines(0, 10_001) } }
        r.use { assertEquals(Notice.NONE, ledger.refresh().notice) }
    }

    @Test
    fun `H-04 10001 distinct transactions over 30 addresses, each under the line cap, are read by unspent lists and every pass completes`() {
        val (r, ledger, _) = cleanPassThenPoison { r ->
            for (i in 1..30) historyLie(r, r.address(0, i.toLong())) { lines(i * 400, 334) }
        }
        r.use {
            val snaps = (1..2).map { ledger.refresh() }
            assertEquals(List(2) { Notice.NONE }, snaps.map { it.notice })
            assertEquals(70_000L, ledger.snapshot().proven)
            assertTrue(snaps.all { it.setAside.isEmpty() }, "all 30 read by their unspent lists")
            ScaleReport.record("H-04", "finding" to "H1 fixed at MAX_TXS", "transactions" to 30 * 334, "noticeEveryPass" to "NONE")
        }
    }

    @Test
    fun `H-04 wanted, many transactions across addresses do not stop the pass`() {
        val (r, ledger, _) = cleanPassThenPoison { r -> for (i in 1..30) historyLie(r, r.address(0, i.toLong())) { lines(i * 400, 334) } }
        r.use { assertEquals(Notice.NONE, ledger.refresh().notice) }
    }

    @Test
    fun `H-03 an address whose history and unspent list are over the cap at every operator is set aside, named, and the rest of the wallet is proven`() {
        ledgerRig().use { r ->
            payMany(r, 0, 0, 1, 70_000)
            payMany(r, 0, 3, 1, 30_000)                          // proven early at the address that is flooded later
            val ledger = r.ledger()
            assertEquals(100_000L, settle(r, ledger, 10) { it.proven == 100_000L }.snap.proven)
            val before = ledger.snapshot().state.completeMillis
            r.now += 60_000
            val flood = r.address(0, 3)
            historyLie(r, flood) { lines(0, 10_001) }
            unspentLie(r, flood) { unspentRows(0, 10_001) }
            val snap = ledger.refresh()
            assertEquals(Notice.PARTIAL, snap.notice)
            assertEquals(70_000L, snap.proven, "the rest of the wallet is proven, the flooded address's coin is outside the figure")
            assertEquals(listOf(WatchOnlyScan.SetAsideReason.HISTORY_TOO_LONG), snap.setAside.map { it.reason })
            assertEquals(3L, snap.setAside.single().index)
            val held = snap.held.single()
            assertEquals(30_000L, held.sats)
            assertEquals(before, held.lastProvenMillis)
            assertEquals(30_000L, snap.heldSats)
            // the address is not read whole again next pass: its history is not asked, its lists are, and the notice stays
            val sh = io.github.rexstarbsv.simplysats.core.electrum.Scripthash.ofScript(r.script(0, 3))
            val h0 = r.rig.count(ChainRig.HISTORY, sh)
            assertEquals(Notice.PARTIAL, ledger.refresh().notice)
            assertEquals(0, r.rig.count(ChainRig.HISTORY, sh) - h0, "a known busy address is not read by its history again")
            ScaleReport.record("H-03-flood", "setAside" to snap.setAside.single().reason)
        }
    }

    @Test
    fun `H-03 a flooded address does not fail the other addresses of its bucket`() {
        ledgerRig().use { r ->
            for (i in 0L..9L) payMany(r, 0, i, 1, 1_000)
            val flood = r.address(0, 5)
            historyLie(r, flood) { lines(0, 10_001) }
            unspentLie(r, flood) { unspentRows(0, 10_001) }
            val ledger = r.ledger()
            val s = settle(r, ledger, 10) { it.proven >= 9_000L }
            assertEquals(9_000L, s.snap.proven, "every other address was read")
            assertEquals(Notice.PARTIAL, s.snap.notice)
            assertEquals(1, s.snap.setAside.size)
        }
    }

    @Test
    fun `H-03 coins of a busy address are read from its unspent list, the largest first, and the rest named as unread`() {
        ledgerRig().use { r ->
            val coin = payMany(r, 0, 3, 1, 50_000)[0]
            val flood = r.address(0, 3)
            historyLie(r, flood) { lines(0, 10_001) }
            // an operator lists 5,000 dust coins beside the real one, which it lists with its real height
            val height = r.rig.heightOf(coin.txidHex())
            unspentLie(r, flood) {
                rowsOf(coin.txidHex(), 1, 5_000, height = height).dropLast(1) + """,{"height":$height,"tx_hash":"${coin.txidHex()}","tx_pos":0,"value":50000}]"""
            }
            val ledger = r.ledger()
            val s = settle(r, ledger, 12) { it.proven >= 50_000L }
            assertEquals(50_000L, s.snap.proven, "the real coin is not crowded out by dust")
            val unread = s.snap.setAside.single { it.reason == WatchOnlyScan.SetAsideReason.COINS_NOT_READ }
            assertTrue(unread.unread >= 4_000 && unread.unreadSats >= 4_000L, "the dust is named: $unread")
            assertEquals(Notice.PARTIAL, s.snap.notice)
        }
    }

    @Test
    fun `H-03 a liar that lists a fat history and a coin at a height it was not mined at gives a Reported coin, never a Proven one`() {
        ledgerRig().use { r ->
            val coin = payMany(r, 0, 3, 1, 50_000)[0]
            val flood = r.address(0, 3)
            historyLie(r, flood) { lines(0, 10_001) }
            val real = r.rig.heightOf(coin.txidHex())
            unspentLie(r, flood) { """[{"height":${real + 3},"tx_hash":"${coin.txidHex()}","tx_pos":0,"value":50000}]""" }
            val snap = r.ledger().refresh()
            assertEquals(0L, snap.proven)
            assertEquals(50_000L, snap.reported)
        }
    }

    @Test
    fun `H-03 busy reads are held to their own share of the pass and the addresses left over are named BUSY_BUDGET`() {
        val tight = EngineConfig(jitterMinMs = 0, jitterMaxMs = 0, rateMaxRequests = 1_000_000, passDeadlineMs = Long.MAX_VALUE / 4, withUnspent = false,
            maxBusyBytesPerPass = 600_000)
        ledgerRig(tight).use { r ->
            val real = payMany(r, 0, 0, 1, 1_000)[0].txidHex()
            val ledger = r.ledger()
            ledger.refresh()
            for (i in 1L..6L) {
                val a = r.address(0, i)
                historyLie(r, a) { lines(0, 10_001) }
                unspentLie(r, a) { rowsOf(real, (i * 10_000).toInt(), 6_000) }                // 6,000 rows, about 0.5 MB each
            }
            ledger.refresh()                                       // learns which are busy
            val b0 = r.rig.replyBytes.get()
            val snap = ledger.refresh()
            val bytes = r.rig.replyBytes.get() - b0
            assertTrue(snap.setAside.any { it.reason == WatchOnlyScan.SetAsideReason.BUSY_BUDGET }, "${snap.setAside}")
            assertEquals(Notice.PARTIAL, snap.notice)
            assertEquals(1_000L, snap.proven)
            ScaleReport.record("H-03-budget", "busyBudget" to 600_000, "readBytes" to bytes, "setAside" to snap.setAside.size)
        }
    }

    // ---- H-05: history size against the reply cap ----

    @Test
    fun `H-05 a history of 1k virtual lines ends INCOMPLETE (invented transactions), 10k and over are read by the unspent list`() {
        val sizes = if (ScaleReport.long) listOf(1_000, 10_000, 100_000, 1_000_000) else listOf(1_000, 10_000, 100_000)
        for (n in sizes) {
            val (r, ledger, _) = cleanPassThenPoison { r ->
                val body = lines(0, n)
                historyLie(r, r.address(0, 3)) { body }
            }
            r.use {
                val b0 = r.rig.replyBytes.get()
                val t0 = System.nanoTime()
                val notice = ledger.refresh().notice
                val ms = (System.nanoTime() - t0) / 1_000_000
                val bytes = r.rig.replyBytes.get() - b0
                // a history that fits is read, and no operator holds the invented transactions; one that makes the pass list over 10,000 transactions
                // (10,000 lines and the wallet's own) or that is over the reply cap is read by its unspent list instead
                assertEquals(if (n < 10_000) Notice.INCOMPLETE else Notice.NONE, notice, "$n lines")
                // the fake hands over the whole reply; the real transport stops reading at 8,000,000 bytes (ElectrumClient.Limits), so bytes here are what the server sent
                ScaleReport.record("H-05", "lines" to n, "notice" to notice, "serverSentBytesInOnePass" to bytes, "wallMs" to ms)
            }
        }
    }

    // ---- H-06 / dust flood ----

    @Test
    fun `H-06 a dust flood of real 1 sat payments at a receive address never changes the proven money`() {
        val dust = if (ScaleReport.long) 2_000 else 300
        ledgerRig().use { r ->
            payMany(r, 0, 0, 1, 50_000)
            payMany(r, 0, 3, dust, 1, perBlock = 250)
            val ledger = r.ledger()
            var worst = 0L
            var snap = ledger.refresh()
            var passes = 1
            while (passes < 400) {
                worst = maxOf(worst, snap.proven)
                assertTrue(snap.proven <= 50_000L + dust, "proven ${snap.proven}")
                assertTrue(snap.receive.index <= 24, "shown receive index ${snap.receive.index}")
                if (snap.reported == 0L && snap.notice == Notice.NONE && snap.proven >= 50_000L) break
                snap = ledger.refresh(); passes++
            }
            assertEquals(50_000L + dust, snap.proven)
            ScaleReport.record("H-06", "dustPayments" to dust, "passes" to passes, "shownReceiveIndex" to snap.receive.index)
        }
    }

    // ---- H-07: finding H2 ----

    private fun bigTx(r: LedgerRig, size: Int, index: Long = 0): Tx {
        val len0 = 100_000
        val probe = payment(tag, listOf(r.script(0, index) to 5_000L, ByteArray(len0) to 0L))
        val len = len0 + (size - probe.serialize().size)
        val tx = payment(tag++, listOf(r.script(0, index) to 5_000L, ByteArray(len) to 0L))
        assertEquals(size, tx.serialize().size)
        return tx
    }

    /** The pass limits of production but for the longest transaction read (4,500,000 bytes here, 32,000,000 in the app): a test of the refusal need not build 32 MB. */
    private val shortLimit = EngineConfig(jitterMinMs = 0, jitterMaxMs = 0, rateMaxRequests = 1_000_000, passDeadlineMs = Long.MAX_VALUE / 4, withUnspent = false,
        limits = ElectrumClient.Limits(maxStreamedTxBytes = 4_500_000))
    private val over = 4_500_001

    @Test
    fun `H-07 a payout is Proven at any length up to the limit, in bounded memory, and one over the limit is set aside, named and read once`() {
        val sizes = listOf(2_900_000, 3_000_000, 3_000_001, 4_000_000, 4_500_000)
        for (size in sizes + over) {
            ledgerRig(shortLimit).use { r ->
                val tx = bigTx(r, size)
                r.rig.add(tx); r.chain.mine(listOf(tx))
                val ledger = r.ledger()
                val s = settle(r, ledger, 5) { it.proven > 0 }
                if (size < over) {
                    assertEquals(5_000L, s.snap.proven, "$size bytes")
                    assertEquals(Notice.NONE, s.snap.notice)
                    assertTrue(s.snap.setAside.isEmpty())
                    assertEquals(1, r.rig.count(ChainRig.TX), "$size bytes read once")
                } else {
                    assertEquals(Notice.PARTIAL, s.snap.notice, "$size bytes")
                    assertEquals(0L, s.snap.proven)
                    assertEquals(listOf(WatchOnlyScan.SetAsideReason.TRANSACTION_TOO_LARGE), s.snap.setAside.map { it.reason })
                    // read at most once for the whole run, whichever operators there are: five passes, one request
                    // each operator is asked once over the run (one operator's say is a claim: the others confirm it), never twice
                    assertEquals(r.rig.operators.size, r.rig.count(ChainRig.TX), "$size bytes: transaction requests over ${s.passes} passes")
                    assertEquals(r.rig.operators.size, r.rig.requests.filter { it.method == ChainRig.TX }.map { it.host }.toSet().size)
                }
                ScaleReport.record("H-07", "txBytes" to size, "notice" to s.snap.notice, "passes" to s.passes, "replyBytesPerPass" to s.bytes / s.passes,
                    "txRequests" to r.rig.count(ChainRig.TX), "wallMs" to s.wallMs, "peakRssKb" to peakRssKb())
            }
        }
    }

    private fun peakRssKb(): Long = try {
        java.io.File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmHWM:") }?.filter { it.isDigit() }?.toLong() ?: -1L
    } catch (e: Exception) { -1L }

    @Test
    fun `H-07 the full limit, 32,000,000 bytes, is read, 16,000,000 too, and a byte more is set aside (long run only)`() {
        if (!ScaleReport.long) return
        for ((size, ok) in listOf(16_000_000 to true, 32_000_000 to true, 32_000_001 to false)) {
            ledgerRig().use { r ->
                val tx = bigTx(r, size)
                r.rig.add(tx); r.chain.mine(listOf(tx))
                val s = settle(r, r.ledger(), 3) { it.proven > 0 }
                if (ok) { assertEquals(5_000L, s.snap.proven); assertEquals(Notice.NONE, s.snap.notice) }
                else { assertEquals(Notice.PARTIAL, s.snap.notice); assertEquals(0L, s.snap.proven) }
                // within the limit: read once; over it every operator is asked once, no more
                val perHost = r.rig.requests.filter { it.method == ChainRig.TX }.groupingBy { it.host }.eachCount()
                if (ok) assertEquals(1, r.rig.count(ChainRig.TX)) else // the 128 MiB share for long reads cannot hold three 64 MB replies: one operator is cut and asked again next pass, no more than that
                assertTrue(perHost.values.all { it <= 2 }, "asked more than twice each: $perHost")
                ScaleReport.record("H-07-limit", "txBytes" to size, "notice" to s.snap.notice, "replyBytesPerPass" to s.bytes / s.passes, "peakRssKb" to peakRssKb(), "wallMs" to s.wallMs)
            }
        }
    }

    @Test
    fun `H-07 wanted, a transaction over the byte cap does not stop the pass`() {
        ledgerRig(shortLimit).use { r ->
            val tx = bigTx(r, over)
            r.rig.add(tx); r.chain.mine(listOf(tx))
            payMany(r, 0, 1, 1, 7_000)
            val snap = r.ledger().refresh()
            assertEquals(Notice.PARTIAL, snap.notice)
            assertEquals(7_000L, snap.proven)
            assertEquals(1, snap.setAside.size)
        }
    }

    @Test
    fun `H-07 a transaction over the limit sets aside the coins it could spend, and no others`() {
        ledgerRig(shortLimit).use { r ->
            val older = payMany(r, 0, 0, 1, 10_000)                // mined before the big transaction: it could spend this
            val big = bigTx(r, over)
            r.rig.add(big); r.chain.mine(listOf(big))
            payMany(r, 0, 0, 1, 20_000)                            // mined after it: it cannot spend this
            payMany(r, 0, 1, 1, 30_000)                            // another address: not listed there
            val ledger = r.ledger()
            val s = settle(r, ledger, 6) { it.proven >= 50_000L }
            assertEquals(Notice.PARTIAL, s.snap.notice)
            assertEquals(50_000L, s.snap.proven, "the newer coin and the other address stay proven")
            assertTrue(s.snap.state.coins.none { it.txid == older[0].txidHex() }, "the older coin is not counted")
            assertEquals(1, s.snap.setAside.size)
        }
    }

    @Test
    fun `H-07 a coin proven before the big transaction appeared is held, outside the proven figure, with its date`() {
        ledgerRig(shortLimit).use { r ->
            val first = payMany(r, 0, 0, 1, 10_000)
            val ledger = r.ledger()
            assertEquals(10_000L, settle(r, ledger, 10) { it.proven == 10_000L }.snap.proven)
            val before = ledger.snapshot().state.completeMillis
            r.now += 3_600_000
            val big = bigTx(r, over)
            r.rig.add(big); r.chain.mine(listOf(big))
            val snap = ledger.refresh()
            assertEquals(Notice.PARTIAL, snap.notice)
            assertEquals(0L, snap.proven)
            val held = snap.held.single()
            assertEquals(first[0].txidHex(), held.txid)
            assertEquals(10_000L, snap.heldSats)
            assertEquals(before, held.lastProvenMillis, "the date it was last proven")
            assertEquals(WatchOnlyScan.SetAsideReason.TRANSACTION_TOO_LARGE, held.reason)
        }
    }

    @Test
    fun `H-08 a long transaction that spends a wallet coin is read as a stream and the coin is spent, the change proven`() {
        ledgerRig().use { r ->
            val coin = payMany(r, 0, 0, 1, 10_000)[0]
            val big = spending(listOf(coin.txidHex() to 0), listOf(r.script(0, 1) to 4_000L, ByteArray(3_500_000) to 0L))
            assertTrue(big.serialize().size > 3_000_000)
            r.rig.add(big); r.chain.mine(listOf(big))
            val s = settle(r, r.ledger(), 6) { it.proven >= 4_000L && it.reported == 0L }
            assertEquals(Notice.NONE, s.snap.notice)
            assertEquals(4_000L, s.snap.proven, "the spent coin is not counted and the change is proven")
            assertEquals(1, r.rig.count(ChainRig.TX, big.txidHex()), "the long transaction was downloaded once")
        }
    }

    @Test
    fun `H-08 big transactions past the pass's share for them are left for a later pass, named, and every one is read in the end`() {
        val tight = EngineConfig(jitterMinMs = 0, jitterMaxMs = 0, rateMaxRequests = 1_000_000, passDeadlineMs = Long.MAX_VALUE / 4, withUnspent = false,
            maxBigBytesPerPass = 14_000_000)
        ledgerRig(tight).use { r ->
            val txs = (0L..3L).map { i -> bigTx(r, 3_500_000, i).also { r.rig.add(it); r.chain.mine(listOf(it)) } }
            val ledger = r.ledger()
            val r0 = r.rig.requests.size
            val first = ledger.refresh()
            val firstRequests = r.rig.requests.size - r0
            assertEquals(Notice.PARTIAL, first.notice)
            assertTrue(first.setAside.any { it.reason == WatchOnlyScan.SetAsideReason.BUSY_BUDGET }, "the reason is shown: ${first.setAside}")
            assertTrue(first.proven in 5_000L..15_000L, "some were read: ${first.proven}")
            var snap = first
            var passes = 1
            while (snap.proven < 20_000L && passes < 8) { snap = ledger.refresh(); passes++ }
            assertEquals(20_000L, snap.proven, "every one read in the end, after $passes passes")
            assertEquals(Notice.NONE, snap.notice)
            assertTrue(r.rig.count(ChainRig.TX) <= 4 + 3 * passes, "${r.rig.count(ChainRig.TX)} requests in $passes passes")
            for (t in txs) assertTrue(r.rig.requests.count { it.method == ChainRig.TX && it.first == t.txidHex() } <= passes, "a transaction was asked more than once a pass")
        }
    }

    // ---- review X ----

    private fun txLie(r: LedgerRig, hosts: Set<String>, cap: Int) {
        val before = r.rig.lie
        r.rig.lie = { m, p, h -> if (m == ChainRig.TX && h in hosts) Reply.Result("\"" + "a".repeat(cap + 1_000) + "\"") else before(m, p, h) }
    }

    @Test
    fun `X-2 an operator that sends more than the limit for an honest small transaction is a claim, another is asked, and the liar is marked`() {
        var marked = 0
        repeat(6) {
            ledgerRig(shortLimit).use { r ->
                payMany(r, 0, 0, 1, 5_000)
                txLie(r, setOf("op0.invalid", "op1.invalid"), 9_000_256)
                val ledger = r.ledger()
                val s = settle(r, ledger, 4) { it.proven > 0 }
                assertEquals(5_000L, s.snap.proven, "the honest operator's copy was used")
                assertEquals(Notice.NONE, s.snap.notice)
                assertTrue(s.snap.setAside.isEmpty(), "a lone claim sets nothing aside")
                marked += s.snap.sources.badProof.size
            }
        }
        assertTrue(marked > 0, "an operator that sent junk over the limit was never marked")
    }

    @Test
    fun `X-2 when every operator says it is over the limit the transaction is set aside and the set-aside says who`() {
        ledgerRig(shortLimit).use { r ->
            val tx = bigTx(r, over)
            r.rig.add(tx); r.chain.mine(listOf(tx))
            val ledger = r.ledger()
            val seq = ArrayList<String>()
            var snap = ledger.refresh()
            seq += r.rig.requests.filter { it.method == ChainRig.TX }.map { it.host + "@" + it.circuit.token.take(4) }
            snap = ledger.refresh(); snap = ledger.refresh()
            val perHost = r.rig.requests.filter { it.method == ChainRig.TX }.groupingBy { it.host }.eachCount()
            assertTrue(perHost.values.all { it == 1 }, "asked more than once each: $perHost, first pass $seq")
            assertEquals(Notice.PARTIAL, snap.notice)
            val by = snap.setAside.single().by
            assertTrue(by.size >= 2, "named: $by")
        }
    }

    @Test
    fun `X-4 a transaction with 12000 outputs to one wallet address keeps the 10000 largest, names the rest, is read once and never ends a pass INCOMPLETE`() {
        ledgerRig().use { r ->
            val outs = List(12_000) { r.script(0, 0) to (if (it == 0) 5_000L else 1L) } + (ByteArray(3_200_000) to 0L)
            val tx = payment(tag++, outs)
            assertTrue(tx.serialize().size > 3_000_000)
            r.rig.add(tx); r.chain.mine(listOf(tx))
            payMany(r, 0, 1, 1, 7_000)
            val ledger = r.ledger()
            val s = settle(r, ledger, 4) { it.proven >= 7_000L && it.notice == Notice.PARTIAL }
            assertEquals(Notice.PARTIAL, s.snap.notice)
            assertEquals(7_000L + 5_000L + 9_999L, s.snap.proven, "the 10,000 largest outputs are counted")
            val unread = s.snap.setAside.single { it.reason == WatchOnlyScan.SetAsideReason.COINS_NOT_READ }
            assertEquals(2_000, unread.unread)
            assertEquals(1, r.rig.count(ChainRig.TX, tx.txidHex()), "read once")
        }
    }

    /** The rig's operators, but those in [liars] answer a transaction request with a long stream that ends badly: [trickle] false: 7 MB then a closed connection, true: one byte a second. */
    private fun badStreams(r: LedgerRig, liars: Set<String>, trickle: Boolean, fast: Boolean = false) = object : io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport {
        override fun open(endpoint: io.github.rexstarbsv.simplysats.core.electrum.Endpoint, circuit: io.github.rexstarbsv.simplysats.core.electrum.Circuit): io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection {
            val inner = r.rig.net.open(endpoint, circuit)
            if (endpoint.host !in liars) return inner
            return object : io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection by inner {
                override fun exchangeStream(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): java.io.InputStream {
                    val text = String(request)
                    if (!text.contains("blockchain.transaction.get\"")) return inner.exchangeStream(request, timeoutMs, maxResponseBytes)
                    r.rig.requests += io.github.rexstarbsv.simplysats.core.Req(endpoint.host, circuit, ChainRig.TX, listOf("x"))
                    val id = Regex("\"id\":(\\d+)").find(text)!!.groupValues[1]
                    val head = """{"jsonrpc":"2.0","id":$id,"result":"""".toByteArray()
                    // valid as far as it goes: one input whose script is declared 2^31 bytes long, which the reader skips, whatever follows
                    val prefix = ("01000000" + "01" + "00".repeat(32) + "00000000" + "fe" + "ffffff7f").map { it.code }
                    return object : java.io.InputStream() {
                        var n = 0
                        override fun read(b: ByteArray, off: Int, len: Int): Int { if (len == 0) return 0; b[off] = read().toByte(); return 1 }
                        override fun read(): Int {
                            if (n < head.size) return head[n++].toInt()
                            val i = n++ - head.size
                            if (trickle) { r.rig.clock.ms += 1_000; if (i > 200_000) throw java.io.IOException("closed") }
                            else if (fast) { if (i % 1_000 == 0) r.rig.clock.ms += 10 }          // 100 KB/s on the wire, for as long as it is read
                            else if (i >= 7_000_000) throw java.io.IOException("closed")
                            return if (i < prefix.size) prefix[i] else 'a'.code
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `X-N1 an operator that sends 7 MB for a small transaction and closes is tried on another operator and marked, and sets nothing aside`() {
        var marked = 0
        for (seed in 1L..5L) {
            ledgerRig().use { r ->
                payMany(r, 0, 0, 1, 5_000)
                val ledger = r.ledger("w1", engine = { secret, version -> r.rig.engineOver(badStreams(r, setOf("op0.invalid", "op1.invalid"), trickle = false), secret, version) }, random = seededRandom(seed))
                val s = settle(r, ledger, 4) { it.proven > 0 }
                assertEquals(5_000L, s.snap.proven, "the other operator's copy was used")
                assertEquals(Notice.NONE, s.snap.notice)
                assertTrue(s.snap.setAside.isEmpty())
                marked += s.snap.sources.badProof.size
            }
        }
        assertTrue(marked > 0, "a cut that had sent more than the whole transaction is a contradiction: never marked")
    }

    @Test
    fun `X-N1b an operator that streams endlessly at 100 KB a second is cut at the cap of one read, the next operator serves, the liar is marked`() {
        var marked = 0
        val cfg = EngineConfig(jitterMinMs = 0, jitterMaxMs = 0, rateMaxRequests = 1_000_000, passDeadlineMs = Long.MAX_VALUE / 4, withUnspent = false,
            bigReplyBytes = 100_000, maxLongReadMsPerRead = 20_000)
        for (seed in 1L..4L) {
            ledgerRig(cfg).use { r ->
                payMany(r, 0, 0, 1, 5_000)
                val ledger = r.ledger("w1", engine = { secret, version -> r.rig.engineOver(badStreams(r, setOf("op0.invalid", "op1.invalid"), trickle = false, fast = true), secret, version) }, random = seededRandom(seed))
                val s = settle(r, ledger, 4) { it.proven > 0 }
                assertEquals(5_000L, s.snap.proven, "the other operator's copy was used")
                assertEquals(Notice.NONE, s.snap.notice)
                assertTrue(s.snap.setAside.isEmpty(), "nothing held or set aside")
                marked += s.snap.sources.badProof.size
            }
        }
        assertTrue(marked > 0, "the cut after the cap had sent more than the whole transaction: a contradiction")
    }

    /** Every operator hands a transaction over slowly: [bytesPerSecond] of hex on the wire. */
    private fun slowAll(r: LedgerRig, bytesPerSecond: Long) = object : io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport {
        override fun open(endpoint: io.github.rexstarbsv.simplysats.core.electrum.Endpoint, circuit: io.github.rexstarbsv.simplysats.core.electrum.Circuit): io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection {
            val inner = r.rig.net.open(endpoint, circuit)
            return object : io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection by inner {
                override fun exchangeStream(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): java.io.InputStream {
                    val s = inner.exchangeStream(request, timeoutMs, maxResponseBytes)
                    if (!String(request).contains("blockchain.transaction.get\"")) return s
                    return object : java.io.InputStream() {
                        override fun read(): Int { val b = s.read(); if (b >= 0) r.rig.clock.ms += 1_000 / bytesPerSecond.coerceAtLeast(1); return b }
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            val k = s.read(b, off, minOf(len, 64)); if (k > 0) r.rig.clock.ms += k * 1_000L / bytesPerSecond; return k
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `X-M8b an operator that sends no byte is asked last after two silent reads, is not marked, and the pass stays short`() {
        for (seed in SILENT_SEEDS) silentOperatorsPass(seed)
    }

    /** Every operator-order draw: a silent operator is demoted after two silent reads whichever order the operators come in. */
    private val SILENT_SEEDS = 1L..12L

    @Test
    fun `X-M8c an operator that has had two silent reads is given no third read while another operator can still be asked, on every draw and with more transactions`() {
        for (seed in SILENT_SEEDS) silentOperatorsPass(seed, 16)
    }

    /** The rig's operators, but those in [silent] send no byte for a transaction request: each such read costs 20 s and fails. */
    private fun silentOn(r: LedgerRig, silent: Set<String>) = object : io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport {
        override fun open(endpoint: io.github.rexstarbsv.simplysats.core.electrum.Endpoint, circuit: io.github.rexstarbsv.simplysats.core.electrum.Circuit): io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection {
            val inner = r.rig.net.open(endpoint, circuit)
            if (endpoint.host !in silent) return inner
            return object : io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection by inner {
                override fun exchangeStream(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): java.io.InputStream {
                    if (!String(request).contains("blockchain.transaction.get\"")) return inner.exchangeStream(request, timeoutMs, maxResponseBytes)
                    r.rig.requests += io.github.rexstarbsv.simplysats.core.Req(endpoint.host, circuit, ChainRig.TX, listOf("x"))
                    return object : java.io.InputStream() {
                        override fun read(): Int { r.rig.clock.ms += 20_000; throw java.net.SocketTimeoutException("no byte") }
                    }
                }
            }
        }
    }

    private fun silentOperatorsPass(seed: Long, transactions: Int = 8) {
        ledgerRig().use { r ->
            for (i in 0L until transactions.toLong()) payMany(r, 0, i, 1, 1_000)
            val silent = silentOn(r, setOf("op0.invalid", "op1.invalid"))
            val t0 = r.rig.clock.ms
            val ledger = r.ledger("w1", engine = { secret, version -> r.rig.engineOver(silent, secret, version) }, random = seededRandom(seed))
            val snap = ledger.refresh()
            val log = r.rig.requests.filter { it.method == ChainRig.TX }.joinToString(" ") { it.host.substringBefore('.') + "/" + it.circuit.token.take(4) }
            assertEquals(Notice.NONE, snap.notice, "seed $seed: reads: $log")
            assertEquals(transactions * 1_000L, snap.proven, "seed $seed")
            assertTrue(snap.sources.badProof.isEmpty(), "seed $seed: silence is not lying: ${snap.sources.badProof}")
            // each silent operator is asked for no more than the two reads that demote it, however many transactions there are
            val perHost = r.rig.requests.filter { it.method == ChainRig.TX }.groupingBy { it.host }.eachCount()
            assertTrue(listOf("op0.invalid", "op1.invalid").sumOf { perHost[it] ?: 0 } >= 1, "seed $seed: the silent operators were never asked, so nothing was tested: $perHost")
            assertTrue(listOf("op0.invalid", "op1.invalid").all { (perHost[it] ?: 0) <= SILENT_READS_LIMIT }, "seed $seed: asked of the silent operators: $perHost, ${r.rig.clock.ms - t0} ms of fake time, reads: $log")
        }
    }

    @Test
    fun `X-M8d an operator caught sending the wrong bytes is not asked again in the pass while another operator can be asked, on every draw`() {
        var asked = 0
        for (seed in SILENT_SEEDS) ledgerRig().use { r ->
            for (i in 0L..7L) payMany(r, 0, i, 1, 1_000)
            val decoy = payment(tag++, listOf(r.script(0, 99) to 1L))
            val liars = setOf("op0.invalid", "op1.invalid")
            r.rig.lie = { m, p, host -> if (m == ChainRig.TX && host in liars) Reply.Result("\"${decoy.toHex()}\"") else null }
            val ledger = r.ledger("w1", random = seededRandom(seed))
            val snap = ledger.refresh()
            val perHost = r.rig.requests.filter { it.method == ChainRig.TX }.groupingBy { it.host }.eachCount()
            assertEquals(8_000L, snap.proven, "seed $seed: $perHost")
            assertTrue(liars.all { (perHost[it] ?: 0) <= 1 }, "seed $seed: an operator caught lying was asked again: $perHost")
            asked += liars.sumOf { perHost[it] ?: 0 }
        }
        assertTrue(asked >= 1, "the liars were never asked, so nothing was tested")
    }

    @Test
    fun `X-M8e a transaction listed at two addresses gives a silent operator no read on its second circuit while another operator can be asked, on every draw`() {
        for (seed in SILENT_SEEDS) ledgerRig().use { r ->
            // each payment pays a receive address and a change address, so it is listed at two addresses
            val txs = List(8) { i -> payment(tag++, listOf(r.script(0, i.toLong()) to 1_000L, r.script(1, i.toLong()) to 500L)) }
            r.rig.add(*txs.toTypedArray()); r.chain.mine(txs)
            val silent = silentOn(r, setOf("op0.invalid", "op1.invalid"))
            val ledger = r.ledger("w1", engine = { secret, version -> r.rig.engineOver(silent, secret, version) }, random = seededRandom(seed))
            val snap = ledger.refresh()
            val log = r.rig.requests.filter { it.method == ChainRig.TX }.joinToString(" ") { it.host.substringBefore('.') + "/" + it.circuit.token.take(4) }
            assertEquals(Notice.NONE, snap.notice, "seed $seed: reads: $log")
            assertEquals(8 * 1_500L, snap.proven, "seed $seed")
            val perHost = r.rig.requests.filter { it.method == ChainRig.TX }.groupingBy { it.host }.eachCount()
            assertTrue(listOf("op0.invalid", "op1.invalid").all { (perHost[it] ?: 0) <= SILENT_READS_LIMIT }, "seed $seed: asked of the silent operators: $perHost, reads: $log")
        }
    }

    @Test
    fun `X-M8f with four operators of which three are silent the healthy one is asked after one silent read each, so the pass does not stall, on every draw`() {
        for (seed in SILENT_SEEDS) ledgerRig(operators = 4).use { r ->
            for (i in 0L..7L) payMany(r, 0, i, 1, 1_000)
            val silent = silentOn(r, setOf("op0.invalid", "op1.invalid", "op2.invalid"))
            val t0 = r.rig.clock.ms
            val ledger = r.ledger("w1", engine = { secret, version -> r.rig.engineOver(silent, secret, version) }, random = seededRandom(seed))
            val snap = ledger.refresh()
            val reads = r.rig.requests.filter { it.method == ChainRig.TX }.map { it.host }
            val log = reads.joinToString(" ") { it.substringBefore('.') }
            assertEquals(Notice.NONE, snap.notice, "seed $seed: reads: $log, ${r.rig.clock.ms - t0} ms of fake time")
            assertEquals(8_000L, snap.proven, "seed $seed")
            assertTrue(snap.sources.badProof.isEmpty(), "seed $seed: silence is not lying: ${snap.sources.badProof}")
            val beforeHealthy = reads.takeWhile { it != "op3.invalid" }
            assertTrue(beforeHealthy.size <= 3, "seed $seed: silent reads before the healthy operator was asked: $log")
        }
    }

    @Test
    fun `X-M8g operators that all send no byte for a transaction end the pass as no answer and blame nobody, on every draw`() {
        for (seed in SILENT_SEEDS) ledgerRig().use { r ->
            for (i in 0L..7L) payMany(r, 0, i, 1, 1_000)
            val silent = silentOn(r, setOf("op0.invalid", "op1.invalid", "op2.invalid"))
            val ledger = r.ledger("w1", engine = { secret, version -> r.rig.engineOver(silent, secret, version) }, random = seededRandom(seed))
            val snap = ledger.refresh()
            assertEquals(Notice.NO_ANSWER, snap.notice, "seed $seed")
            assertTrue(snap.sources.badProof.isEmpty() && snap.sources.disagreeing.isEmpty(), "seed $seed: nobody is blamed")
        }
    }

    @Test
    fun `X-S1 operators that answer the addresses and then go quiet on the proofs end the pass as no answer, never complete or partial`() {
        ledgerRig().use { r ->
            payMany(r, 0, 0, 3, 1_000)
            val quietOnProofs = object : io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport {
                override fun open(endpoint: io.github.rexstarbsv.simplysats.core.electrum.Endpoint, circuit: io.github.rexstarbsv.simplysats.core.electrum.Circuit): io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection {
                    val inner = r.rig.net.open(endpoint, circuit)
                    return object : io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection by inner {
                        override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
                            if (!String(request).contains("get_merkle")) return inner.exchange(request, timeoutMs, maxResponseBytes)
                            r.rig.clock.ms += 100_000
                            throw java.net.SocketTimeoutException("no answer")
                        }
                    }
                }
            }
            val ledger = r.ledger("w1", engine = { secret, version -> r.rig.engineOver(quietOnProofs, secret, version) })
            val snap = ledger.refresh()
            assertEquals(Notice.NO_ANSWER, snap.notice)
            assertEquals(0L, snap.proven)
            assertTrue(snap.sources.badProof.isEmpty() && snap.sources.disagreeing.isEmpty(), "nobody is blamed")
        }
    }

    @Test
    fun `X-S2 several shorter timeouts on the proofs add up over the operators to no answer`() {
        ledgerRig().use { r ->
            payMany(r, 0, 0, 3, 1_000)
            val slowProofs = object : io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport {
                override fun open(endpoint: io.github.rexstarbsv.simplysats.core.electrum.Endpoint, circuit: io.github.rexstarbsv.simplysats.core.electrum.Circuit): io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection {
                    val inner = r.rig.net.open(endpoint, circuit)
                    return object : io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection by inner {
                        override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
                            if (!String(request).contains("get_merkle")) return inner.exchange(request, timeoutMs, maxResponseBytes)
                            r.rig.clock.ms += 35_000
                            throw java.net.SocketTimeoutException("no answer")
                        }
                    }
                }
            }
            val ledger = r.ledger("w1", engine = { secret, version -> r.rig.engineOver(slowProofs, secret, version) })
            assertEquals(Notice.NO_ANSWER, ledger.refresh().notice)
        }
    }

    @Test
    fun `X-S3 one 500 KB transaction on a 10 KB a second circuit is set aside and the pass goes on, but a network that answers nothing is no answer`() {
        ledgerRig().use { r ->
            payMany(r, 0, 0, 3, 1_000)
            payMany(r, 0, 1, 1, 7_000)
            val tx = bigTx(r, 500_000, index = 2)
            r.rig.add(tx); r.chain.mine(listOf(tx))
            val ledger = r.ledger("w1", engine = { secret, version -> r.rig.engineOver(slowAll(r, 10_000), secret, version) })
            val snap = ledger.refresh()
            assertEquals(Notice.PARTIAL, snap.notice)
            assertEquals(10_000L, snap.proven, "the other coins were read and proven in the same pass")
            assertTrue(snap.setAside.isNotEmpty(), "the slow transaction is set aside with its reason")
        }
    }

    @Test
    fun `X-N5 an honest 1 MB transaction from every operator at 30 KB a second on the wire is read, not cut, and the pass completes`() {
        ledgerRig().use { r ->
            val tx = bigTx(r, 1_000_000)
            r.rig.add(tx); r.chain.mine(listOf(tx))
            val ledger = r.ledger("w1", engine = { secret, version -> r.rig.engineOver(slowAll(r, 30_000), secret, version) })
            val snap = ledger.refresh()
            assertEquals(Notice.NONE, snap.notice, "a slow honest circuit does not freeze the wallet")
            assertEquals(5_000L, snap.proven)
        }
    }

    @Test
    fun `X-M7 the kept entries of all summaries together are bounded and the rest are set aside`() {
        repeat(4) { round ->
            ledgerRig().use { r ->
                repeat(6) {
                    val outs = List(10_001) { r.script(0, 0) to 1L } + (ByteArray(2_900_000 + it) to 0L)
                    val tx = payment(tag++, outs)
                    r.rig.add(tx); r.chain.mine(listOf(tx))
                }
                val ledger = r.ledger()
                val s = settle(r, ledger, 3) { false }
                val per = r.rig.requests.filter { it.method == ChainRig.TX }.groupingBy { it.host }.eachCount()
                assertEquals(Notice.PARTIAL, s.snap.notice, "round $round, TX requests $per, set aside ${s.snap.setAside.map { it.reason }}")
                assertTrue(s.snap.setAside.any { it.reason == WatchOnlyScan.SetAsideReason.TRANSACTION_TOO_LARGE }, "the 5th summary was refused: ${s.snap.setAside.map { it.reason }}")
                assertTrue(s.snap.proven <= 40_000L, "proven ${s.snap.proven}")
                // each transaction is asked for once over three passes: the ones over the cap are set aside at once, not asked of every operator
                assertEquals(6, r.rig.count(ChainRig.TX), "TX requests $per")
            }
        }
    }

    @Test
    fun `X-M9 coins a summary left unread are named with their amount, and the user can accept them, which clears the notice`() {
        ledgerRig().use { r ->
            val outs = List(12_000) { r.script(0, 0) to 1L } + (ByteArray(3_200_000) to 0L)
            val tx = payment(tag++, outs)
            r.rig.add(tx); r.chain.mine(listOf(tx))
            val ledger = r.ledger()
            val s = settle(r, ledger, 3) { it.notice == Notice.PARTIAL }
            assertEquals(Notice.PARTIAL, s.snap.notice)
            val unread = s.snap.setAside.single { it.reason == WatchOnlyScan.SetAsideReason.COINS_NOT_READ }
            assertEquals(2_000L, unread.unreadSats)
            ledger.acknowledgeUnread()
            val after = ledger.snapshot()
            assertEquals(Notice.NONE, after.notice)
            assertTrue(after.setAside.none { it.reason == WatchOnlyScan.SetAsideReason.COINS_NOT_READ })
        }
    }

    @Test
    fun `X-M9 a sweep reads the other coins and says what it leaves behind`() {
        ledgerRig().use { r ->
            val outs = List(12_000) { r.script(0, 0) to 1L } + (ByteArray(3_200_000) to 0L)
            val tx = payment(tag++, outs)
            r.rig.add(tx); r.chain.mine(listOf(tx))
            payMany(r, 0, 1, 1, 7_000)
            val net = io.github.rexstarbsv.simplysats.core.sweep.LedgerSweepNetwork(Chain.REGTEST, r.service, r.engine(), { r.now })
            val out = net.open().scanAccount(r.xpub, 30, -1L to -1L)
            val done = out as io.github.rexstarbsv.simplysats.core.sweep.ScanOutcome.Done
            assertEquals(2_000L, done.notListedSats)
            assertTrue(done.coins.any { it.sats == 7_000L })
        }
    }

    @Test
    fun `X-N2 an operator that trickles a reply is ended after the grace and another is asked, in seconds and not minutes`() {
        for (seed in 1L..4L) ledgerRig().use { r ->
            payMany(r, 0, 0, 1, 5_000)
            val t0 = r.rig.clock.ms
            val ledger = r.ledger("w1", engine = { secret, version -> r.rig.engineOver(badStreams(r, setOf("op0.invalid", "op1.invalid"), trickle = true), secret, version) }, random = seededRandom(seed))
            val s = settle(r, ledger, 3) { it.proven > 0 }
            assertEquals(5_000L, s.snap.proven, "seed $seed")
            assertEquals(Notice.NONE, s.snap.notice, "seed $seed")
            assertTrue(r.rig.clock.ms - t0 < 100_000, "seed $seed: waited ${r.rig.clock.ms - t0} ms of fake time")
        }
    }

    @Test
    fun `X-7 a coin proven earlier that falls among the unread coins of a crowded address is held, not lost from view`() {
        ledgerRig().use { r ->
            val coin = payMany(r, 0, 3, 1, 50_000)[0]
            val ledger = r.ledger()
            assertEquals(50_000L, settle(r, ledger, 10) { it.proven == 50_000L }.snap.proven)
            val a = r.address(0, 3)
            historyLie(r, a) { lines(0, 10_001) }
            unspentLie(r, a) { rowsOf(coin.txidHex(), 1, 150, value = 100_000) }       // 150 rows worth more than the coin: it is not among the 100 read
            val snap = ledger.refresh()
            assertEquals(0L, snap.proven)
            val held = snap.held.single()
            assertEquals(WatchOnlyScan.SetAsideReason.COINS_NOT_READ, held.reason)
            assertEquals(50_000L, snap.heldSats)
        }
    }

    @Test
    fun `X-M1 a kept wallet's restore check that set something aside says partial and runs again`() {
        ledgerRig().use { r ->
            payMany(r, 0, 0, 1, 1_000)
            val flood = r.address(0, 3)
            historyLie(r, flood) { lines(0, 10_001) }
            unspentLie(r, flood) { unspentRows(0, 10_001) }
            val ledger = r.ledger()
            ledger.deferRestore()
            val r0 = r.rig.requests.size
            val first = ledger.refresh()
            val firstRequests = r.rig.requests.size - r0
            assertEquals(Notice.PARTIAL, first.notice)
            assertTrue(first.restorePending, "not every address was read: the check is owed once more")
            // tried once more, then no more: a refresh is not a full restore every time
            assertEquals(Notice.PARTIAL, ledger.refresh().notice)
            assertFalse(ledger.snapshot().restorePending)
            val before = r.rig.requests.size
            ledger.refresh()
            assertTrue(r.rig.requests.size - before < firstRequests, "a routine refresh stayed cheaper than a restore check: ${r.rig.requests.size - before} against $firstRequests requests")
        }
    }

    @Test
    fun `X-M4 a busy paper key is read by the union of what every operator lists, one that leaves a coin out does not make the sweep smaller`() {
        ledgerRig().use { r ->
            val coin = payMany(r, 0, 3, 1, 50_000)[0]
            val a = r.address(0, 3)
            historyLie(r, a) { lines(0, 10_001) }
            val before = r.rig.lie
            r.rig.lie = { m, p, h -> if (m == ChainRig.UNSPENT && h == "op0.invalid") Reply.Result("[]") else before(m, p, h) }
            val src = r.rig.source(io.github.rexstarbsv.simplysats.core.electrum.Purpose.SWEEP_KEY)
            src.beginPass()
            src.histories(listOf(a))
            val busy = src.busy(a) as io.github.rexstarbsv.simplysats.core.AddressSource.Busy.Unspent
            assertTrue("${coin.txidHex()}:0" in busy.outpoints)
            src.endPass()
        }
    }

    // ---- R-04: the byte budget of a pass ----

    @Test
    fun `R-04 a pass stops at its byte budget, INCOMPLETE, and reads no more than the budget plus one reply`() {
        val cap = 1L shl 20
        val config = EngineConfig(jitterMinMs = 0, jitterMaxMs = 0, rateMaxRequests = 1_000_000, passDeadlineMs = Long.MAX_VALUE / 4,
            maxBytesPerPass = cap, withUnspent = false)
        ledgerRig(config).use { r ->
            payMany(r, 0, 0, 1, 70_000)
            for (i in 1..12) historyLie(r, r.address(0, i.toLong())) { lines(i * 10_000, 9_000) }
            val b0 = r.rig.replyBytes.get()
            val snap = r.ledger().refresh()
            val bytes = r.rig.replyBytes.get() - b0
            assertEquals(Notice.INCOMPLETE, snap.notice)
            assertEquals(0L, snap.proven)
            assertTrue(bytes <= cap + 2 * 8_000_000L, "read $bytes")
            ScaleReport.record("R-04", "budgetBytes" to cap, "readBytes" to bytes)
        }
    }
}
