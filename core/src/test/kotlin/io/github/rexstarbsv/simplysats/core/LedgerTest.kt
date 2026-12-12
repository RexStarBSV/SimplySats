// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.electrum.MerkleClaim
import io.github.rexstarbsv.simplysats.core.electrum.ProofOutcome
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.electrum.StoreProofChecker
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.HeaderStart
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.ledger.SyncOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The ledger: what a wallet shows from its scan. Proven, Reported and Immature told apart and added up; the last complete figures kept
 * when a pass cannot read everything, when no header source answers and when the phone's clock is far off; state kept in files that are
 * rebuilt, never trusted, when damaged; a start on a network whose checkpoint is not shipped; the production proof checker.
 */
class LedgerTest {

    private fun rig(block: (LedgerRig) -> Unit) = LedgerRig().use(block)

    @Test
    fun `proven is the big figure, reported and immature are told apart beneath it`() = rig { r ->
        r.pay(0, 0, 100_000, mine = true)
        r.pay(0, 1, 7_000, mine = false)                                   // mempool: reported
        val reward = Tx(1, listOf(Tx.Input(ByteArray(32), 0xffffffffL, byteArrayOf(0x51, 0x51), 0xffffffffL)),
            listOf(Tx.Output(5_000L, r.script(0, 2))), 0)
        r.rig.add(reward); r.chain.mine(listOf(reward))
        val snap = r.ledger().refresh()
        assertEquals(Notice.NONE, snap.notice)
        assertEquals(100_000L, snap.proven)
        assertEquals(7_000L, snap.reported)
        assertEquals(5_000L, snap.immature)
        assertEquals(setOf(CoinState.PROVEN, CoinState.REPORTED, CoinState.IMMATURE), snap.state.coins.map { it.state }.toSet())
        // The history tells them apart too, and the mempool row has no height.
        val rows = snap.state.txs
        assertEquals(setOf(CoinState.PROVEN, CoinState.REPORTED, CoinState.IMMATURE), rows.map { it.state }.toSet())
        assertEquals(0, rows.single { it.state == CoinState.REPORTED }.height)
    }

    @Test
    fun `a mined payment that leaves no coin in the wallet is proven in History, not Reported for good`() = rig { r ->
        val deposit = r.pay(0, 0, 100_000, mine = true)
        val sent = spending(listOf(deposit.txidHex() to 0), listOf(ByteArray(25) { 0x51 } to 99_000L))
        r.rig.add(sent); r.chain.mine(listOf(sent))
        val snap = r.ledger().refresh()
        assertEquals(0L, snap.proven)
        val rows = snap.state.txs.associateBy { it.txid }
        assertEquals(CoinState.PROVEN, rows.getValue(sent.txidHex()).state)
        assertEquals(CoinState.PROVEN, rows.getValue(deposit.txidHex()).state)
    }

    @Test
    fun `the figures and the depth survive a restart, and a mempool payment is reported until it is proven`() = rig { r ->
        val first = r.pay(0, 0, 40_000, mine = false)
        val ledger = r.ledger()
        assertEquals(40_000L, ledger.refresh().reported)
        assertEquals(0L, ledger.snapshot().proven)
        r.chain.mine(listOf(first))
        assertEquals(40_000L, ledger.refresh().proven)
        val again = r.ledger()                                              // a restart: a ledger over the same files
        val snap = again.snapshot()
        assertEquals(40_000L, snap.proven)
        assertEquals(0L, snap.state.knownReceive)
        assertEquals(1L, snap.receive.index)                               // the address that was paid is not handed out again
        assertNotEquals(ledger.snapshot().state.secret.length, 0)
        assertEquals(ledger.snapshot().state.secret, snap.state.secret)
    }

    @Test
    fun `a damaged state file is rebuilt by a fresh pass, never trusted`() {
        for ((what, damage) in listOf<Pair<String, (ByteArray) -> ByteArray>>(
            "a flipped byte in the figures" to { b -> b.copyOf().also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() } },
            "a cut file" to { b -> b.copyOf(b.size / 2) },
            "nothing" to { _ -> ByteArray(0) },
            "text that is not JSON with the right checksum" to { _ -> (LedgerStore.HEADER + "\n" + Hex.encode(java.security.MessageDigest.getInstance("SHA-256").digest("nope".toByteArray())) + "\nnope").toByteArray() },
        )) {
            rig { r ->
                r.pay(0, 0, 25_000, mine = true)
                r.ledger().refresh()
                val path = "scan/w1/state"
                r.files.write(path, damage(r.files.read(path)!!))
                assertIs<LedgerStore.Loaded.Damaged>(r.store.load("w1"), what)
                val rebuilt = r.ledger()
                assertTrue(rebuilt.rebuilt, what)
                assertEquals(0L, rebuilt.snapshot().proven, what)           // nothing is believed from the damaged file
                assertEquals(-1L, rebuilt.snapshot().state.knownReceive, what)
                assertEquals(25_000L, rebuilt.refresh().proven, what)       // and a fresh pass proves it again
                assertIs<LedgerStore.Loaded.Ok>(r.store.load("w1"), what)
            }
        }
    }

    @Test
    fun `a state file holds no secret key material and the state of an erased wallet is removed`() = rig { r ->
        r.pay(0, 0, 25_000, mine = true)
        r.ledger().refresh()
        val text = String(r.files.read("scan/w1/state")!!)
        assertFalse(text.contains(r.xpub))
        assertFalse(text.contains("xprv"))
        r.ledger("w2").refresh()
        r.store.prune(setOf("w2"))
        assertNull(r.files.read("scan/w1/state"))
        assertTrue(r.files.read("scan/w2/state") != null)
    }

    @Test
    fun `no header source leaves the last proven figure with its age, and nothing new is marked proven`() = rig { r ->
        r.pay(0, 0, 60_000, mine = true)
        val ledger = r.ledger()
        assertEquals(60_000L, ledger.refresh().proven)
        val mined = r.pay(0, 1, 5_000, mine = true)
        // A header source that fails every call: the service reports no source.
        val dead = HeaderService(Chain.REGTEST, r.files, { listOf(object : HeaderFeed {
            override val bytesRead = 0L
            override fun tipHeight(): Int = throw java.io.IOException("down")
            override fun batchOn(start: Int, parentHash: ByteArray, limit: Int, kind: EgressPolicy.TrafficKind): List<BlockHeader> = throw java.io.IOException("down")
        }) }, { r.chain.store }, { null })
        val offline = r.ledger(service = dead)
        r.now += 3 * 3_600_000L
        val snap = offline.refresh()
        assertEquals(Notice.NO_HEADERS, snap.notice)
        assertEquals(60_000L, snap.proven)                                  // the last proven figure, not the new coin
        assertEquals(0L, snap.reported)
        assertEquals(3 * 3_600_000L, snap.ageMillis)                        // "cannot verify now", and how old it is
        assertTrue(snap.state.coins.none { it.txid == mined.txidHex() })
        // The header source back: the new coin is read and proven.
        val back = r.ledger().refresh()
        assertEquals(Notice.NONE, back.notice)
        assertEquals(65_000L, back.proven)
    }

    @Test
    fun `a pass that cannot read everything shows no partial balance, the last complete result stays with a note`() = rig { r ->
        r.pay(0, 0, 60_000, mine = true)
        val ledger = r.ledger()
        assertEquals(60_000L, ledger.refresh().proven)
        r.pay(0, 1, 5_000, mine = true)
        r.rig.lie = { m, p, _ -> if (m == ChainRig.HISTORY && p[0] == ChainRig.scripthashOf(r.script(0, 7))) Reply.Error(503) else null }
        r.now += 600_000
        val snap = ledger.refresh()
        assertEquals(Notice.INCOMPLETE, snap.notice)
        assertEquals(60_000L, snap.proven)
        assertEquals(600_000L, snap.ageMillis)
        r.rig.lie = { _, _, _ -> null }
        assertEquals(65_000L, ledger.refresh().proven)
        assertEquals(Notice.NONE, ledger.snapshot().notice)
        assertNull(r.ledger("w9").snapshot().ageMillis)                      // a wallet never read has no figure and no age
    }

    @Test
    fun `a source that sends a proof that does not fold is marked and another is asked, the coin ends proven`() = rig { r ->
        val tx = r.pay(0, 0, 60_000, mine = true)
        val bent = r.rig.merkleJson(tx.txidHex()) { it[0] = "11".repeat(32) }
        var liar: String? = null                                           // whichever operator the wallet's own spreader asks first
        r.rig.lie = { m, p, host ->
            if (m == ChainRig.MERKLE && p[0] == tx.txidHex()) {
                if (liar == null) liar = host
                if (host == liar) Reply.Result(bent) else null
            } else null
        }
        val snap = r.ledger().refresh()
        assertEquals(60_000L, snap.proven)
        assertEquals(1, snap.sources.badProof.size)
        assertTrue(r.rig.requests.filter { it.method == ChainRig.MERKLE }.map { it.host }.toSet().size >= 2)
    }

    @Test
    fun `the phone's clock far off is told, and coins are still proven`() {
        // Behind: the chain's headers are dated more than two hours past this clock. The clock is flagged, never a gate, so the coin is still proven.
        LedgerRig(ownStore = true).use { r ->
            r.pay(0, 0, 60_000, mine = true)
            r.now = 1_000_000_000_000L                                      // 2001, the regtest chain is dated 2011
            val snap = r.ledger().refresh()
            assertEquals(Notice.CLOCK_BEHIND, snap.notice)
            assertEquals(60_000L, snap.proven)
        }
        // Ahead: a chain whose tip is more than a day old under this clock (a network whose tip is current, here a testnet-shaped service).
        LedgerRig(ownStore = true).use { r ->
            r.pay(0, 0, 60_000, mine = true)
            val ahead = HeaderService(Chain.TESTNET, r.files, { listOf(r.feed.headers) }, { Chain.REGTEST.startStore() }, { null })
            r.now = 1_900_000_000_000L                                      // far past the chain's date
            val snap = r.ledger(service = ahead).refresh()
            assertEquals(Notice.CLOCK_AHEAD, snap.notice)
            assertEquals(60_000L, snap.proven)
        }
    }

    @Test
    fun `a network whose checkpoint is not shipped says so instead of crashing`() = rig { r ->
        val missing = HeaderService(Chain.REGTEST, r.files, { emptyList() }, { throw IllegalStateException("checkpoint pack is missing from the build") }, { null })
        assertIs<HeaderStart.CheckpointMissing>(missing.start())
        val snap = r.ledger(service = missing).refresh()
        assertEquals(Notice.CHECKPOINT_MISSING, snap.notice)
        assertEquals(0L, snap.proven)
        assertEquals(Notice.CHECKPOINT_MISSING, r.ledger(service = missing).snapshot().notice)   // before any pass, too
        assertEquals(SyncOutcome.NoSource, missing.sync(0))
        // The real mainnet start: until the pack is in the build the start is "missing", never invented data.
        val shipped = Checkpoints::class.java.getResource("/checkpoints/mainnet-975853.bin") != null
        val mainnet = HeaderService(Chain.MAINNET, MemoryFiles(), { emptyList() }).start()
        if (shipped) assertIs<HeaderStart.Ready>(mainnet) else assertIs<HeaderStart.CheckpointMissing>(mainnet)
    }

    @Test
    fun `synced headers are kept in a file and put back at the next start`() {
        LedgerRig(ownStore = true).use { r ->
            repeat(5) { r.chain.mine(emptyList()) }
            r.pay(0, 0, 60_000, mine = true)
            assertEquals(60_000L, r.ledger().refresh().proven)
            assertTrue(r.files.read("headers/regtest")!!.size >= 6 * 80)
            val second = HeaderService(Chain.REGTEST, r.files, { emptyList() }, { Chain.REGTEST.startStore() }, { null })
            val start = assertIs<HeaderStart.Ready>(second.start())
            assertEquals(r.chain.store.tipHeight, start.store.tipHeight)    // no source asked: the tip came from the file
            assertEquals(r.chain.store.tip.hashHex(), start.store.tip.hashHex())
        }
    }

    @Test
    fun `the production checker folds a branch to the header held, and refuses what cannot be proven`() = rig { r ->
        val tx = r.pay(0, 0, 10_000, mine = true)
        val raw = tx.serialize()
        val height = r.chain.placed.getValue(tx.txidHex()).height
        val checker = StoreProofChecker { r.chain.store.header(it) }
        val txid = Hex.decode(tx.txidHex()).reversedArray()
        fun claim(h: Int, tweak: (MutableList<String>) -> Unit = {}): MerkleClaim {
            val o = Json.parse(r.rig.merkleJson(tx.txidHex(), tweak).toByteArray()) as Map<*, *>
            val branch = (o["merkle"] as List<*>).map { Hex.decode(it as String).reversedArray() }
            return MerkleClaim(txid, h, o["pos"] as Long, branch)
        }
        assertEquals(ProofOutcome.Proven, checker.check(raw, claim(height)))
        assertEquals(ProofOutcome.NoHeader, checker.check(raw, claim(height + 500)))
        assertEquals(ProofOutcome.Invalid, checker.check(raw, claim(height) { it[0] = "22".repeat(32) }))
        assertEquals(ProofOutcome.Invalid, checker.check(raw + byteArrayOf(0), claim(height)))             // bytes that do not hash to the txid
        // Exactly 64 bytes: never proven by a path, whatever it hashes to.
        val sixtyFour = ByteArray(64) { it.toByte() }
        val c64 = MerkleClaim(Merkle.sha256d(sixtyFour), height, 0, emptyList())
        assertEquals(ProofOutcome.Invalid, checker.check(sixtyFour, c64))
    }

    @Test
    fun `a coin whose block is replaced goes back to reported, then proven when a proof folds on the new chain`() = rig { r ->
        val tx = r.pay(0, 0, 80_000, mine = true)
        val before = r.chain.placed.getValue(tx.txidHex()).height
        val ledger = r.ledger()
        assertEquals(80_000L, ledger.refresh().proven)
        // A heavier branch from that height without the transaction: it is back in the mempool.
        r.chain.fork(before, listOf(emptyList(), emptyList(), emptyList()))
        val reorged = ledger.refresh()
        assertEquals(Notice.NONE, reorged.notice)
        assertEquals(0L, reorged.proven)
        assertEquals(80_000L, reorged.reported)
        assertEquals(CoinState.REPORTED, reorged.state.coins.single().state)
        // The same transaction mined on the new chain, at another height: proven again.
        r.chain.fork(before, listOf(emptyList(), listOf(tx), emptyList(), emptyList()))
        val again = ledger.refresh()
        assertEquals(80_000L, again.proven)
        assertEquals(before + 1, again.state.coins.single().height)
    }

    @Test
    fun `a change of chain seen by the header sync takes what was proven above it back at once, even if the pass cannot finish`() {
        // The service syncs its own store from a feed; the feed then serves a heavier branch.
        val a = TestChain(Chain.REGTEST.startStore())
        LedgerRig(chain = a, ownStore = true).use { r ->
            val tx = r.pay(0, 0, 50_000, mine = true)
            val height = a.placed.getValue(tx.txidHex()).height
            r.chain.mine(emptyList())
            val ledger = r.ledger()
            assertEquals(50_000L, ledger.refresh().proven)
            // Another chain from the genesis block on: one block more than the first, without the payment.
            val b = TestChain(Chain.REGTEST.startStore())
            repeat(height + 3) { b.mine(emptyList()) }
            r.feed.close()
            val feedB = HeaderFeedFake { b.store.header(it) }
            val service = HeaderService(Chain.REGTEST, r.files, { listOf(feedB.headers) }, { Chain.REGTEST.startStore() }, { null })
            // Their headers carry no work beyond the first chain's equal-length part, so this feed wins only by being longer.
            assertTrue(b.store.tipHeight > a.store.tipHeight)
            // The ledger over the service that holds A's headers (restored from the file) and syncs from B.
            val saved = r.files.read("headers/regtest")!!
            assertTrue(saved.isNotEmpty())
            r.rig.lie = { _, _, _ -> Reply.Error(503) }                      // the pass itself cannot read anything
            val taken = r.ledger(service = service).refresh()
            assertEquals(Notice.INCOMPLETE, taken.notice)
            assertEquals(0L, taken.proven)
            assertEquals(50_000L, taken.reported)
            feedB.close()
        }
    }
}
