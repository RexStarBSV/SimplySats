// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The header store the sync layer keeps: heights from a checkpoint, an extension, an
 * overlapping answer, a branch taken only with more work, the two time rules, and nothing changed by
 * a bad offer. Headers
 * here are mined at regtest's difficulty (bits 0x207fffff: about one hash in two meets it), so each
 * one really meets its proof-of-work and links to its parent.
 */
class HeaderStoreTest {

    private fun mine(prev: BlockHeader, tag: Int, bits: Long = 0x207fffffL, time: Long = 1_700_000_000L + tag): BlockHeader {
        var nonce = 0L
        while (true) {
            val raw = ByteArrayOutputStream().apply {
                le(1); write(prev.hash()); write(ByteArray(32) { tag.toByte() }); le(time); le(bits); le(nonce)
            }.toByteArray()
            val h = BlockHeader(raw)
            if (h.meetsProofOfWork()) return h
            nonce++
        }
    }

    private fun ByteArrayOutputStream.le(v: Long) { for (i in 0 until 4) write(((v ushr (8 * i)) and 0xff).toInt()) }

    private val genesis: BlockHeader = run {
        // A checkpoint header of our own: links to nothing we hold, meets the easy target.
        var nonce = 0L
        while (true) {
            val raw = ByteArrayOutputStream().apply {
                le(1); write(ByteArray(32)); write(ByteArray(32)); le(1_700_000_000L); le(0x207fffffL); le(nonce)
            }.toByteArray()
            val h = BlockHeader(raw)
            if (h.meetsProofOfWork()) return@run h
            nonce++
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    private fun chain(from: BlockHeader, n: Int, tag: Int): List<BlockHeader> {
        val out = ArrayList<BlockHeader>()
        var prev = from
        repeat(n) { i -> prev = mine(prev, tag + i); out.add(prev) }
        return out
    }

    @Test
    fun `heights count from the checkpoint and the tip extends`() {
        val store = HeaderStore(100, listOf(genesis))
        assertEquals(100, store.tipHeight)
        val a = chain(genesis, 3, 1)
        assertEquals(HeaderStore.Outcome(HeaderStore.Change.EXTENDED, 101, 103), store.offer(101, a))
        assertContentEquals(a[0].raw, store.header(101)!!.raw)
        assertNull(store.header(99)); assertNull(store.header(104))
        assertEquals(a, store.headersFrom(101))
        assertEquals(genesis.work() + a.sumOf { it.work() }, store.work)
    }

    @Test
    fun `an answer that overlaps the chain held is not a fork`() {
        val store = HeaderStore(100, listOf(genesis))
        val a = chain(genesis, 4, 1)
        store.offer(101, a.take(2))
        assertEquals(HeaderStore.Outcome(HeaderStore.Change.NOTHING_NEW, 102, 102), store.offer(101, a.take(2)))
        assertEquals(HeaderStore.Outcome(HeaderStore.Change.EXTENDED, 103, 104), store.offer(101, a))
    }

    @Test
    fun `a branch is taken only when it carries more work`() {
        val store = HeaderStore(100, listOf(genesis))
        val a = chain(genesis, 3, 1)                      // 101..103
        store.offer(101, a)
        val equal = chain(a[0], 2, 50)                    // 102..103 again: the same work
        assertEquals(HeaderStore.Outcome(HeaderStore.Change.LIGHTER, 102, 103), store.offer(102, equal))
        assertContentEquals(a[1].raw, store.header(102)!!.raw)
        val longer = chain(a[0], 3, 80)                   // 102..104: more work
        assertEquals(HeaderStore.Outcome(HeaderStore.Change.REORGANIZED, 102, 104), store.offer(102, longer))
        assertContentEquals(longer[0].raw, store.header(102)!!.raw)
        assertContentEquals(a[0].raw, store.header(101)!!.raw)
        // A branch offered from below its fork point: its shared prefix is skipped.
        val fromBelow = listOf(a[0]) + chain(a[0], 4, 120)
        assertEquals(HeaderStore.Outcome(HeaderStore.Change.REORGANIZED, 102, 105), store.offer(101, fromBelow))
    }

    @Test
    fun `a header that links to the tip but does not meet its proof-of-work is refused`() {
        val store = HeaderStore(100, listOf(genesis))
        // real mainnet difficulty with nonce 0: links to the tip, and misses its target
        val raw = ByteArrayOutputStream().apply {
            le(1); write(genesis.hash()); write(ByteArray(32)); le(1_700_000_001L); le(0x1d00ffffL); le(0)
        }.toByteArray()
        val weak = BlockHeader(raw)
        assertFalse(weak.meetsProofOfWork())
        val e = assertFailsWith<HeaderStore.HeaderStoreError> { store.offer(101, listOf(weak)) }
        assertTrue("proof-of-work" in e.message!!, e.message)
        assertEquals(100, store.tipHeight)
    }

    @Test
    fun `a bad offer is refused and changes nothing`() {
        val store = HeaderStore(100, listOf(genesis))
        val a = chain(genesis, 2, 1)
        store.offer(101, a)
        val before = store.headersFrom(100)
        val stranger = chain(mine(genesis, 999), 2, 7)    // links to a header we do not hold
        assertFailsWith<HeaderStore.HeaderStoreError> { store.offer(102, stranger) }
        assertFailsWith<HeaderStore.HeaderStoreError> { store.offer(104, chain(a[1], 1, 9)) }    // above the tip
        assertFailsWith<HeaderStore.HeaderStoreError> { store.offer(100, listOf(genesis)) }        // the checkpoint
        val broken = chain(a[1], 3, 30).toMutableList()
        broken[1] = mine(genesis, 31)                     // the middle one links elsewhere
        assertFailsWith<HeaderStore.HeaderStoreError> { store.offer(103, broken) }
        val weak = chain(a[1], 1, 40)[0].raw.copyOf().also { it[76] = (it[76] + 1).toByte() }   // nonce bumped
        val weakHeader = BlockHeader(weak)
        if (!weakHeader.meetsProofOfWork()) {
            assertFailsWith<HeaderStore.HeaderStoreError> { store.offer(103, listOf(weakHeader)) }
        }
        assertEquals(before, store.headersFrom(100))
    }

    @Test
    fun `a header is dated after the median of the eleven before it, and far past this device's clock is taken but flagged`() {
        // From a genesis block, where fewer than eleven before it is the rule.
        val store = HeaderStore(0, listOf(genesis))
        store.offer(1, chain(genesis, 12, 1))             // dated genesis +1 .. +12
        // The median of the eleven before block 13 is block 7's time: no later is refused.
        val atMedian = mine(store.tip, 200, time = 1_700_000_000L + 7)
        assertTrue("median" in assertFailsWith<HeaderStore.HeaderStoreError> { store.offer(13, listOf(atMedian)) }.message!!)
        // Earlier than its parent but after the median: the network allows it, and so does the store.
        assertEquals(HeaderStore.Change.EXTENDED, store.offer(13, listOf(mine(store.tip, 201, time = 1_700_000_000L + 8))).change)
        // More than two hours past this device's clock is TAKEN now (flag, not refuse) and flagged aheadOfClock: the chain is the trusted clock.
        val now = 1_700_000_000L + 100
        val far = store.offer(14, listOf(mine(store.tip, 202, time = now + HeaderStore.MAX_FUTURE_SECONDS + 1)), now)
        assertEquals(HeaderStore.Change.EXTENDED, far.change)
        assertTrue(far.aheadOfClock)
        // Two hours exactly: taken, and not flagged.
        val ok = store.offer(15, listOf(mine(store.tip, 203, time = now + HeaderStore.MAX_FUTURE_SECONDS)), now)
        assertEquals(HeaderStore.Change.EXTENDED, ok.change)
        assertFalse(ok.aheadOfClock)
        assertEquals(15, store.tipHeight)
        // A store that holds fewer than eleven, and starts above the genesis block, cannot know the median.
        val short = HeaderStore(100, listOf(genesis))
        assertEquals(HeaderStore.Change.EXTENDED, short.offer(101, listOf(mine(genesis, 300, time = 1_600_000_000L))).change)
    }

    @Test
    fun `a saved chain is put back up to its first bad header, and can still be replaced`() {
        val a = chain(genesis, 6, 1)
        val store = HeaderStore(100, listOf(genesis))
        assertEquals(6, store.restore(a))
        assertEquals(106, store.tipHeight)
        assertFailsWith<HeaderStore.HeaderStoreError> { store.restore(a) }        // not a fresh store
        val damaged = a.toMutableList().also { it[3] = mine(genesis, 55) }
        val partial = HeaderStore(100, listOf(genesis))
        assertEquals(3, partial.restore(damaged))
        assertEquals(103, partial.tipHeight)
        // Restored headers are above the checkpoint: a branch with more work replaces them.
        assertEquals(HeaderStore.Change.REORGANIZED, store.offer(103, chain(a[1], 5, 70)).change)
        assertEquals(107, store.tipHeight)
    }

    @Test
    fun `a difficulty rule refuses a header whose bits the rule does not give`() {
        val rule = HeaderStore.BitsRule { _, h, _ -> if (h.bits == 0x207fffffL) null else "bits ${h.bits} are not the rule's" }
        val store = HeaderStore(100, listOf(genesis), rule)
        store.offer(101, chain(genesis, 1, 1))
        val easier = mine(store.tip, 5, bits = 0x2100ffffL)
        val e = assertFailsWith<HeaderStore.HeaderStoreError> { store.offer(102, listOf(easier)) }
        assertTrue("102" in e.message!!)
        assertEquals(101, store.tipHeight)
    }

    @Test
    fun `a merkle proof is checked against the header held at its height`() {
        // The shared vectors, read with the wallet's own JsonReader (a real file of some size).
        val raw = this::class.java.getResourceAsStream("/vectors.json")!!.readBytes().toString(Charsets.UTF_8)
        val vectors = JsonReader.parseObject(raw)
        @Suppress("UNCHECKED_CAST")
        val block170 = BlockHeader.fromHex(((vectors["merkle"] as Map<String, Any?>)["block170"] as Map<String, Any?>)["header_hex"] as String)
        @Suppress("UNCHECKED_CAST")
        val bumpHex = ((vectors["bump"] as Map<String, Any?>)["proofs"] as List<Map<String, Any?>>)
            .first { (it["name"] as String).startsWith("f4184fc5") }["bump_hex"] as String
        val txid = (vectors["bump"] as Map<*, *>)["hal_txid"] as String
        val bump = Bump.parse(Hex.decode(bumpHex))
        assertTrue(HeaderStore(170, listOf(block170)).proves(bump, txid))
        assertFalse(HeaderStore(169, listOf(block170)).proves(bump, txid))        // held at another height
        assertFalse(HeaderStore(170, listOf(block170)).proves(bump, "00".repeat(32)))
    }
}
