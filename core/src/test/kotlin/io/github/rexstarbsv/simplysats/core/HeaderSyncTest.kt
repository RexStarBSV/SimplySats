// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import io.github.rexstarbsv.simplysats.core.ledger.ClockState
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.SyncOutcome
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Header sync against a JungleBus-shaped source on loopback: batches rebuilt and
 * checked, a reorganization near the tip and one deeper, a branch that needs more than one page to
 * outweigh the chain held, and every way a source can lie refused, always as an IOException. The
 * chains are mined at regtest's difficulty on the regtest genesis, so the store's own rule applies,
 * except where a test needs blocks of two difficulties and builds a store without the rule.
 */
class HeaderSyncTest {

    private val genesis = BlockHeader.fromHex(Checkpoints.REGTEST_GENESIS)

    private fun mine(prev: BlockHeader, tag: Int, bits: Long = 0x207fffffL, time: Long = prev.time + 1): BlockHeader {
        var nonce = 0L
        while (true) {
            val raw = ByteArrayOutputStream().apply {
                le(0x20000000); write(prev.hash()); write(ByteArray(32) { (tag + it).toByte() }); le(time); le(bits); le(nonce)
            }.toByteArray()
            val h = BlockHeader(raw)
            if (h.meetsProofOfWork()) return h
            nonce++
        }
    }

    private fun ByteArrayOutputStream.le(v: Long) { for (i in 0 until 4) write(((v ushr (8 * i)) and 0xff).toInt()) }

    private fun chain(from: BlockHeader, n: Int, tag: Int, bits: Long = 0x207fffffL): List<BlockHeader> {
        val out = ArrayList<BlockHeader>(n)
        var prev = from
        repeat(n) { i -> prev = mine(prev, tag + i, bits); out.add(prev) }
        return out
    }

    /**
     * A JungleBus-shaped source serving [served]() (height 1 first) on loopback, with tamper hooks;
     * [pageCap] is the most it answers at once, whatever was asked (a source may send fewer).
     */
    private inner class FakeJungleBus(var served: () -> List<BlockHeader>) : AutoCloseable {
        var tipOverride: Int? = null
        var pageCap = Int.MAX_VALUE
        var tamper: (MutableMap<String, Any?>) -> Unit = {}
        var status = 200
        val paths = java.util.Collections.synchronizedList(ArrayList<String>())

        val server = LoopbackServer.plain { s ->
            val (head, _) = readRequest(s.getInputStream())
            val path = head.substringAfter("GET ").substringBefore(" HTTP/1.1")
            paths.add(path)
            val chain = served()
            val body = when {
                path == "/v1/block_header/tip" -> "{\"height\":${tipOverride ?: chain.size},\"hash\":\"x\"}"
                path.startsWith("/v1/block_header/list/") -> {
                    val start = path.substringAfter("/list/").substringBefore("?").toInt()
                    val limit = minOf(path.substringAfter("limit=").toInt(), pageCap)
                    val rows = (start..minOf(chain.size, start + limit - 1)).map { h -> entry(h, chain[h - 1]) }
                    rows.joinToString(",", "[", "]") { row -> row.entries.joinToString(",", "{", "}") { (k, v) ->
                        "\"$k\":" + (if (v is String) "\"$v\"" else v.toString())
                    } }
                }
                else -> "{}"
            }
            val out = s.getOutputStream()
            out.write("HTTP/1.1 $status X\r\nContent-Length: ${body.toByteArray().size}\r\n\r\n$body".toByteArray())
            out.flush()
        }

        private fun entry(height: Int, h: BlockHeader): Map<String, Any?> {
            val m = linkedMapOf<String, Any?>(
                "hash" to h.hashHex(), "height" to height, "version" to h.version,
                "merkleroot" to Hex.encode(h.merkleRoot.reversedArray()), "time" to h.time,
                "bits" to "%08x".format(h.bits), "nonce" to h.nonce)
            tamper(m)
            return m
        }

        override fun close() = server.close()
    }

    private fun source(fake: FakeJungleBus) = HeaderSource(Transport(tor = { null }, gate = NetworkGate.OPEN)) {
        Route(Endpoint.parse("http://127.0.0.1:${fake.server.port}", allowLoopback = true), own = false, role = "headers")
    }

    private val now = 1_296_688_602L + 3_000_000L

    @Test
    fun `a store catches up over several batches, each header rebuilt and checked`() {
        val served = chain(genesis, 2_300, 1)
        FakeJungleBus { served }.use { fake ->
            val store = Chain.REGTEST.startStore()
            val r = HeaderSync.catchUp(store, source(fake), now)
            assertEquals(HeaderSync.Result(1, 2_300, changed = true, reorganized = false), r)
            assertContentEquals(served.last().raw, store.tip.raw)
            assertEquals(listOf("/v1/block_header/tip", "/v1/block_header/list/1?limit=2000",
                                "/v1/block_header/list/2001?limit=300"), fake.paths.toList())
            // Up to date: one look below the tip, nothing new.
            fake.paths.clear()
            assertFalse(HeaderSync.catchUp(store, source(fake), now).changed)
            assertEquals(listOf("/v1/block_header/tip", "/v1/block_header/list/2295?limit=6"), fake.paths.toList())
        }
    }

    @Test
    fun `a catch-up called off stops between batches, keeping what it took`() {
        val served = chain(genesis, 2_300, 1)
        FakeJungleBus { served }.use { fake ->
            val store = Chain.REGTEST.startStore()
            HeaderSync.catchUp(store, source(fake), now, stop = { true })
            assertEquals(0, store.tipHeight)
            var asked = 0
            HeaderSync.catchUp(store, source(fake), now, stop = { asked++ >= 1 })
            assertEquals(2_000, store.tipHeight)
        }
    }

    @Test
    fun `a change of chain near the tip, or deeper, is followed to the chain with more work`() {
        val a = chain(genesis, 40, 1)
        var served = a
        FakeJungleBus { served }.use { fake ->
            val store = Chain.REGTEST.startStore()
            HeaderSync.catchUp(store, source(fake), now)
            // Within the overlap: blocks 38.. replaced by a longer branch.
            served = a.take(37) + chain(a[36], 5, 500)
            val near = HeaderSync.catchUp(store, source(fake), now)
            assertTrue(near.reorganized); assertEquals(38, near.fromHeight); assertEquals(42, store.tipHeight)
            // Deeper than the overlap: from block 11, so the sync has to step back to find the fork.
            served = a.take(10) + chain(a[9], 40, 900)
            val deep = HeaderSync.catchUp(store, source(fake), now)
            assertTrue(deep.reorganized); assertEquals(11, deep.fromHeight); assertEquals(50, store.tipHeight)
            assertContentEquals(served.last().raw, store.tip.raw)
        }
    }

    @Test
    fun `a branch with less work is read on and left, and one that outweighs the chain is taken`() {
        // Blocks of two difficulties, so a branch can be longer and still lighter: the chain held is
        // mined at about 32 hashes' work a block, the branches at about 2 (a store without the rule).
        val a = chain(genesis, 40, 1, bits = 0x2007ffffL)
        var served = a
        FakeJungleBus { served }.use { fake ->
            val store = HeaderStore(0, listOf(genesis))
            HeaderSync.catchUp(store, source(fake), now)
            assertEquals(40, store.tipHeight)
            fake.pageCap = 50                                // short pages: no one batch decides it
            // From block 31, 100 light blocks (about 200 work) against the 10 held (about 320).
            served = a.take(30) + chain(a[29], 100, 300)
            val lighter = HeaderSync.catchUp(store, source(fake), now)
            assertEquals(HeaderSync.Result(40, 40, changed = false, reorganized = false, lighter = true), lighter)
            assertContentEquals(a.last().raw, store.tip.raw)
            // 200 light blocks (about 400): taken, though only the fourth page tips it.
            served = a.take(30) + chain(a[29], 200, 600)
            val heavier = HeaderSync.catchUp(store, source(fake), now)
            assertEquals(HeaderSync.Result(31, 230, changed = true, reorganized = true), heavier)
            assertContentEquals(served.last().raw, store.tip.raw)
        }
    }

    @Test
    fun `a source that lies is refused and the store keeps its chain`() {
        val served = chain(genesis, 30, 1)
        val hardAtFive = served.take(4) + chain(served[3], 26, 40, bits = 0x2007ffffL)          // not regtest's bits
        for ((what, setup) in listOf<Pair<String, (FakeJungleBus) -> Unit>>(
            "a wrong hash" to { f -> f.tamper = { m -> if (m["height"] == 5) m["nonce"] = (m["nonce"] as Long) + 1 } },
            "a gap" to { f -> f.tamper = { m -> if (m["height"] == 5) m["height"] = 6 } },
            "a tip past what time allows" to { f -> f.tipOverride = 10_000_000 },
            "an HTTP error" to { f -> f.status = 500 },
            "a missing hash" to { f -> f.tamper = { m -> m.remove("hash") } },
            "bad bits" to { f -> f.tamper = { m -> m["bits"] = "zz" } },
            "a header the difficulty rule refuses" to { f -> f.served = { hardAtFive } },
            "a reply that is not JSON" to { f -> f.tamper = { m -> m["hash"] = "\\u12" } },
        )) {
            FakeJungleBus { served }.use { fake ->
                setup(fake)
                val store = Chain.REGTEST.startStore()
                assertFailsWith<java.io.IOException>(what) { HeaderSync.catchUp(store, source(fake), now) }
                assertTrue(store.tipHeight < 5, what)
            }
        }
    }

    @Test
    fun `a clock far behind the chain takes nothing and flags it, not a bare source error`() {
        val served = chain(genesis, 30, 1)
        FakeJungleBus { served }.use { fake ->
            fake.tipOverride = 10_000_000                       // a height past the time-derived ceiling
            val store = Chain.REGTEST.startStore()
            val farBehind = store.tip.time - 1_000_000L         // this device's clock, well before the chain
            val r = HeaderSync.catchUp(store, source(fake), farBehind)
            assertTrue(r.clockFarBehind, "the far-behind clock is flagged")
            assertFalse(r.changed)
            assertEquals(0, store.tipHeight)                    // nothing fetched: the fetch guard still holds
            assertTrue(fake.paths.none { it.startsWith("/v1/block_header/list/") }, "no batch was asked")
        }
    }

    @Test
    fun `with a correct clock an over-claimed height is still refused outright`() {
        val served = chain(genesis, 30, 1)
        FakeJungleBus { served }.use { fake ->
            fake.tipOverride = 10_000_000
            val store = Chain.REGTEST.startStore()
            assertFailsWith<java.io.IOException> { HeaderSync.catchUp(store, source(fake), now) }
            assertEquals(0, store.tipHeight)
        }
    }

    @Test
    fun `a far-behind clock seen through several sources is flagged once by the merged pass`() {
        val served = chain(genesis, 30, 1)
        FakeJungleBus { served }.use { a -> FakeJungleBus { served }.use { b ->
            a.tipOverride = 10_000_000; b.tipOverride = 10_000_000
            val store = Chain.REGTEST.startStore()
            val farBehind = store.tip.time - 1_000_000L
            val any = HeaderSync.catchUpAny(store, anySources(a, b), farBehind)
            assertTrue(any.result.clockFarBehind)
            assertFalse(any.result.changed)
            assertEquals(0, store.tipHeight)
        } }
    }

    @Test
    fun `the header service reports FAR_BEHIND and keeps the tip when the clock is far behind`() {
        val store = Chain.REGTEST.startStore()
        HeaderFeedFake { store.header(it) }.use { feed ->
            feed.tip = 10_000_000
            val service = HeaderService(Chain.REGTEST, MemoryFiles(), { listOf(feed.headers) }, { store }, { null })
            val out = service.sync(store.tip.time - 1_000_000L)
            assertTrue(out is SyncOutcome.Synced)
            assertEquals(ClockState.FAR_BEHIND, (out as SyncOutcome.Synced).clock)
            assertEquals(0, out.tipHeight)
        }
    }

    /** A header on [prev] that does NOT meet its proof-of-work (the hash is still the true one of these bytes). */
    private fun unmined(prev: BlockHeader, tag: Int): BlockHeader {
        var nonce = 0L
        while (true) {
            val raw = ByteArrayOutputStream().apply {
                le(0x20000000); write(prev.hash()); write(ByteArray(32) { (tag + it).toByte() }); le(prev.time + 1); le(0x207fffffL); le(nonce)
            }.toByteArray()
            val h = BlockHeader(raw)
            if (!h.meetsProofOfWork()) return h
            nonce++
        }
    }

    private fun anySources(vararg f: FakeJungleBus) = f.map { source(it) }

    @Test
    fun `two honest sources, the first that extends the chain wins and the second is still asked`() {
        val served = chain(genesis, 30, 1)
        FakeJungleBus { served }.use { a -> FakeJungleBus { served }.use { b ->
            val store = Chain.REGTEST.startStore()
            val r = HeaderSync.catchUpAny(store, anySources(a, b), now)
            assertEquals(0, r.winner); assertTrue(r.result.changed); assertEquals(30, store.tipHeight)
            assertTrue(b.paths.isNotEmpty()); assertTrue(r.notes.isEmpty())
        } }
    }

    @Test
    fun `one source down, the other settles the pass and the failure is logged`() {
        val served = chain(genesis, 30, 1)
        FakeJungleBus { served }.use { a -> FakeJungleBus { served }.use { b ->
            a.status = 503
            val logged = ArrayList<String>()
            val store = Chain.REGTEST.startStore()
            val r = HeaderSync.catchUpAny(store, anySources(a, b), now, log = { logged.add(it) })
            assertEquals(1, r.winner); assertEquals(30, store.tipHeight)
            assertEquals(1, logged.size); assertTrue("source 1 failed" in logged[0], logged[0])
        } }
    }

    @Test
    fun `every source down is an IOException and the store is unchanged`() {
        val served = chain(genesis, 30, 1)
        FakeJungleBus { served }.use { a -> FakeJungleBus { served }.use { b ->
            a.status = 500; b.status = 500
            val store = Chain.REGTEST.startStore()
            assertFailsWith<java.io.IOException> { HeaderSync.catchUpAny(store, anySources(a, b), now) }
            assertEquals(0, store.tipHeight)
        } }
    }

    @Test
    fun `a valid but shorter chain never replaces the longer one, whichever source is asked first`() {
        val full = chain(genesis, 40, 1)
        val short = full.take(30)
        FakeJungleBus { short }.use { a -> FakeJungleBus { full }.use { b ->
            val store = Chain.REGTEST.startStore()
            // The shorter source is first, but the longer one is asked in the same pass.
            val first = HeaderSync.catchUpAny(store, anySources(a, b), now)
            assertEquals(0, first.winner); assertEquals(40, store.tipHeight)
            // Now the shorter source is behind: it changes nothing and the store keeps the longer chain.
            val third = HeaderSync.catchUpAny(store, anySources(a, b), now)
            assertFalse(third.result.changed); assertEquals(40, store.tipHeight)
            assertContentEquals(full.last().raw, store.tip.raw)
        } }
    }

    @Test
    fun `a lighter fork from the first source is logged and left, the second source's chain is taken`() {
        val a0 = chain(genesis, 40, 1, bits = 0x2007ffffL)
        val light = a0.take(30) + chain(a0[29], 20, 300)       // longer, but each block carries less work
        FakeJungleBus { a0 }.use { held -> FakeJungleBus { light }.use { lighter ->
            val store = HeaderStore(0, listOf(genesis))
            HeaderSync.catchUpAny(store, anySources(held), now)
            val logged = ArrayList<String>()
            val r = HeaderSync.catchUpAny(store, anySources(lighter, held), now, log = { logged.add(it) })
            assertContentEquals(a0.last().raw, store.tip.raw)
            assertFalse(r.result.changed)
            assertTrue(logged.any { "less work" in it }, logged.toString())
        } }
    }

    @Test
    fun `a source serving bad proof-of-work is refused, logged, and the honest one is used`() {
        val good = chain(genesis, 30, 1)
        val bad = good.take(9) + unmined(good[8], 99)
        FakeJungleBus { bad }.use { a -> FakeJungleBus { good }.use { b ->
            val logged = ArrayList<String>()
            val store = Chain.REGTEST.startStore()
            val r = HeaderSync.catchUpAny(store, anySources(a, b), now, log = { logged.add(it) })
            assertEquals(1, r.winner)
            assertEquals(30, store.tipHeight)
            assertContentEquals(good.last().raw, store.tip.raw)
            assertTrue(logged.any { "source 1 failed" in it }, logged.toString())
            // The bad source alone changes nothing past what it was refused at.
            val alone = Chain.REGTEST.startStore()
            assertFailsWith<java.io.IOException> { HeaderSync.catchUpAny(alone, anySources(a), now) }
            assertTrue(alone.tipHeight < 10)
        } }
    }

    @Test
    fun `a lagging primary handing out one block per pass cannot hold the store back`() {
        val full = chain(genesis, 40, 1)
        var n = 5
        FakeJungleBus { full.take(n) }.use { a -> FakeJungleBus { full }.use { b ->
            val store = Chain.REGTEST.startStore()
            repeat(3) {
                n++
                HeaderSync.catchUpAny(store, anySources(a, b), now)
                assertEquals(40, store.tipHeight)
            }
        } }
    }

    @Test
    fun `a lighter fork from the second source is logged and the store is unchanged`() {
        val a0 = chain(genesis, 40, 1, bits = 0x2007ffffL)
        val light = a0.take(30) + chain(a0[29], 20, 300)
        FakeJungleBus { a0 }.use { honest -> FakeJungleBus { light }.use { lighter ->
            val store = HeaderStore(0, listOf(genesis))
            val logged = ArrayList<String>()
            HeaderSync.catchUpAny(store, anySources(honest, lighter), now, log = { logged.add(it) })
            assertContentEquals(a0.last().raw, store.tip.raw)
            assertTrue(logged.any { "source 2" in it && "less work" in it }, logged.toString())
        } }
    }

    @Test
    fun `an unmined header from the second source is refused, logged, the store unchanged`() {
        val good = chain(genesis, 30, 1)
        val bad = good.take(28) + unmined(good[27], 99)
        FakeJungleBus { good }.use { a -> FakeJungleBus { bad }.use { b ->
            val store = Chain.REGTEST.startStore()
            val logged = ArrayList<String>()
            HeaderSync.catchUpAny(store, anySources(a, b), now, log = { logged.add(it) })
            assertContentEquals(good.last().raw, store.tip.raw)
            assertTrue(logged.any { "source 2 failed" in it }, logged.toString())
        } }
    }

    @Test
    fun `a source whose headers do not rebuild is told apart from one on another chain`() {
        val served = chain(genesis, 20, 1)
        FakeJungleBus { served }.use { fake ->
            // Every merkle root in the other byte order: no header rebuilds, the first included.
            fake.tamper = { m -> m["merkleroot"] = (m["merkleroot"] as String).chunked(2).reversed().joinToString("") }
            val store = Chain.REGTEST.startStore()
            val e = assertFailsWith<HeaderSource.HeaderSourceError> { HeaderSync.catchUp(store, source(fake), now) }
            assertTrue("do not rebuild" in e.message!!, e.message)
            assertEquals(0, store.tipHeight)
        }
    }

    @Test
    fun `a source on another chain, one that does not hold the checkpoint, is refused`() {
        val stranger = chain(mine(genesis, 77), 20, 2)          // its block 1 is not built on our genesis
        FakeJungleBus { stranger }.use { fake ->
            val store = Chain.REGTEST.startStore()
            val e = assertFailsWith<HeaderSource.HeaderSourceError> { HeaderSync.catchUp(store, source(fake), now) }
            assertTrue(e.message!!.contains("does not hold the checkpoint"))
            assertEquals(0, store.tipHeight)
        }
    }

    @Test
    fun `a reorganisation then a failure of the same source in one pass still reports the true fork height`() {
        val a0 = chain(genesis, 30, 1)
        val b0 = a0.take(21) + chain(a0[20], 14, 500)           // forks after height 21 (first new block is 22), heavier by 5
        FakeJungleBus { a0 }.use { held ->
            var calls = 0
            lateinit var forker: FakeJungleBus
            forker = FakeJungleBus { if (++calls == 4) forker.status = 500; b0 }   // tip, list 25 (mismatch), list 13 (reorg taken), list 33 fails
            forker.use {
                forker.pageCap = 20
                val store = Chain.REGTEST.startStore()
                HeaderSync.catchUpAny(store, anySources(held), now)
                assertEquals(30, store.tipHeight)
                val r = HeaderSync.catchUpAny(store, anySources(forker, held), now)
                assertTrue(r.result.reorganized)
                assertEquals(listOf(0), r.failed)
                assertTrue(store.tipHeight > 30)
                assertEquals(22, r.result.fromHeight, "the fork height, not the old tip")
            }
        }
    }
}
