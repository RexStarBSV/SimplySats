// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.Checkpoints
import io.github.rexstarbsv.simplysats.core.Difficulty
import io.github.rexstarbsv.simplysats.core.HeaderSource
import io.github.rexstarbsv.simplysats.core.HeaderStore
import io.github.rexstarbsv.simplysats.core.RawHeaders
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Target 6: HeaderStore.offer and restore, and the raw header batches ElectrumX, Anvil and the relay bridge hand over. */
class HeaderStoreFuzzTest {
    private val genesis = BlockHeader.fromHex(Checkpoints.REGTEST_GENESIS)
    private val now = 1_296_688_602L + 3_000_000L

    private fun ByteArrayOutputStream.le(v: Long) { for (i in 0 until 4) write(((v ushr (8 * i)) and 0xff).toInt()) }

    private fun chain(from: BlockHeader, n: Int, tag: Int): List<BlockHeader> {
        val out = ArrayList<BlockHeader>()
        var prev = from
        repeat(n) { i ->
            var nonce = 0L
            while (true) {
                val raw = ByteArrayOutputStream().apply {
                    le(0x20000000); write(prev.hash()); write(ByteArray(32) { (tag + i + it).toByte() }); le(prev.time + 1); le(0x207fffffL); le(nonce)
                }.toByteArray()
                val h = BlockHeader(raw)
                if (h.meetsProofOfWork()) { prev = h; break }
                nonce++
            }
            out.add(prev)
        }
        return out
    }

    private val a = chain(genesis, 60, 1)
    private val b = chain(a[7], 50, 100)

    private fun held(): HeaderStore = Chain.REGTEST.startStore().also { it.offer(1, a.take(10), now) }

    /** start height as four bytes, then the headers end to end. */
    private fun pack(start: Int, hs: List<BlockHeader>) = ByteArrayOutputStream().apply {
        le(start.toLong()); hs.forEach { write(it.raw) }
    }.toByteArray()

    private val corpus = listOf(pack(11, a.drop(10)), pack(5, a.drop(4)), pack(1, a), pack(9, b), pack(11, a.drop(10).take(1)), pack(10, a.drop(9).take(3)))

    private fun unpack(input: ByteArray): Pair<Int, List<BlockHeader>> {
        val start = if (input.size < 4) 0 else (input[0].toInt() and 0xff) or ((input[1].toInt() and 0xff) shl 8) or ((input[2].toInt() and 0xff) shl 16) or (input[3].toInt() shl 24)
        val n = maxOf(0, input.size - 4) / 80
        return start to List(n) { BlockHeader(input.copyOfRange(4 + it * 80, 84 + it * 80)) }
    }

    private fun median(hs: List<BlockHeader>, i: Int): Long? {
        val times = (maxOf(0, i - HeaderStore.MEDIAN_SPAN) until i).map { hs[it].time }.sorted()
        return if (times.isEmpty()) null else times[times.size / 2]
    }

    /** What every store promises, whatever was offered to it. */
    private fun invariants(store: HeaderStore, base: Int, bitsRule: Boolean) {
        val hs = store.headersFrom(base)
        assertEquals(base + hs.size - 1, store.tipHeight, "tip height")
        assertContentEquals(hs.last().raw, store.tip.raw)
        var total = BigInteger.ZERO
        for ((i, h) in hs.withIndex()) {
            total += h.work()
            assertEquals(total, store.workThrough(base + i), "cumulative work at ${base + i}")
            if (i > 0) {
                assertContentEquals(hs[i - 1].hash(), h.prevHash, "link at ${base + i}")
                assertTrue(h.meetsProofOfWork(), "proof of work at ${base + i}")
                val m = median(hs, i)
                if (m != null && i > store.checkpointHeight - base) assertTrue(h.time > m, "median time at ${base + i}")
                if (bitsRule && i > store.checkpointHeight - base) assertEquals(0x207fffffL, h.bits)
            }
        }
        assertEquals(total, store.work)
        assertEquals(null, store.header(store.tipHeight + 1))
    }

    private class Snapshot(val tip: Int, val work: BigInteger, val raw: List<List<Byte>>)

    private fun snap(s: HeaderStore) = Snapshot(s.tipHeight, s.work, s.headersFrom(0).map { it.raw.toList() })

    @Test
    fun `a mutated branch is refused with a HeaderStoreError and changes nothing, or is taken and leaves a chain every rule holds for`() {
        val s = FuzzKit.campaign("header-offer", corpus, maxLen = 80 * 120 + 4, maxAllocBytes = 32L shl 20) { input, stats ->
            val (start, branch) = unpack(input)
            val store = held()
            val before = snap(store)
            val outcome = try { store.offer(start, branch, now) } catch (e: HeaderStore.HeaderStoreError) {
                stats.refused++
                val after = snap(store)
                assertEquals(before.tip, after.tip, "the tip moved on a refused offer")
                assertEquals(before.work, after.work)
                assertEquals(before.raw, after.raw, "the chain changed on a refused offer")
                return@campaign
            }
            stats.accepted++
            if (outcome.change == HeaderStore.Change.NOTHING_NEW || outcome.change == HeaderStore.Change.LIGHTER) {
                val after = snap(store)
                assertEquals(before.raw, after.raw, "a ${outcome.change} offer changed the chain")
            } else {
                assertTrue(store.work > before.work, "a chain was replaced without more work")
            }
            invariants(store, 0, true)
        }
        assertTrue(s.accepted > 0 && s.refused > 0)
    }

    @Test
    fun `restore puts back a valid prefix of a damaged file and nothing past its first bad header`() {
        val saved = corpus.map { c -> c.copyOfRange(4, c.size) }
        val s = FuzzKit.campaign("header-restore", saved, maxLen = 80 * 120, maxAllocBytes = 32L shl 20) { input, stats ->
            val list = List(input.size / 80) { BlockHeader(input.copyOfRange(it * 80, it * 80 + 80)) }
            val store = Chain.REGTEST.startStore()
            val n = try { store.restore(list) } catch (e: HeaderStore.HeaderStoreError) { stats.refused++; return@campaign }
            stats.accepted++
            assertTrue(n in 0..list.size)
            for (i in 0 until n) assertContentEquals(list[i].raw, store.header(1 + i)!!.raw)
            invariants(store, 0, true)
        }
        assertTrue(s.accepted > 0)
    }

    @Test
    fun `a mutated window of real mainnet headers keeps the difficulty rule and the chain consistent`() {
        val bytes = this::class.java.getResourceAsStream("/headers/mainnet-943800-944256.bin")!!.readBytes()
        val real = List(bytes.size / 80) { BlockHeader(bytes.copyOfRange(it * 80, it * 80 + 80)) }
        val base = 943_800
        val cut = Difficulty.WINDOW + 1
        val nowReal = real.last().time + 10_000
        val seeds = listOf(0, 40, 120).map { off -> pack(base + cut + off, real.drop(cut + off).take(40)) }
        val s = FuzzKit.campaign("header-offer-mainnet", seeds, maxLen = 80 * 60 + 4, maxAllocBytes = 64L shl 20, weight = 6) { input, stats ->
            val (start, branch) = unpack(input)
            val store = HeaderStore(base, real.take(cut + 120), Difficulty.mainnet)
            val before = snap(store)
            try { store.offer(start, branch, nowReal) } catch (e: HeaderStore.HeaderStoreError) {
                stats.refused++
                assertEquals(before.raw, snap(store).raw, "the chain changed on a refused offer")
                return@campaign
            }
            stats.accepted++
            val hs = store.headersFrom(base)
            for (i in 1 until hs.size) assertContentEquals(hs[i - 1].hash(), hs[i].prevHash)
            // every header above the pack still has the bits the rule gives it
            for (h in (store.checkpointHeight + 1)..store.tipHeight) {
                val view = object : HeaderStore.ChainView {
                    override fun header(height: Int) = if (height < h) store.header(height) else null
                    override fun workThrough(height: Int) = if (height < h) store.workThrough(height) else null
                }
                assertEquals(null, Difficulty.mainnet.check(h, store.header(h)!!, view), "difficulty at $h")
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0)
    }

    @Test
    fun `a raw batch from a source links to the parent asked about or is refused as a HeaderSourceError`() {
        val raw = a.take(30).fold(ByteArray(0)) { acc, h -> acc + h.raw }
        val corpusRaw = listOf(raw, raw.copyOf(80 * 3), raw.copyOfRange(80 * 5, 80 * 9))
        val parents = listOf(genesis.hash(), a[4].hash(), ByteArray(32))
        val s = FuzzKit.campaign("header-link", corpusRaw, maxLen = 80 * 60) { input, stats ->
            for (parent in parents) {
                val got = try { RawHeaders.link(input, 1, parent, 40) } catch (e: HeaderSource.HeaderSourceError) { stats.refused++; continue } catch (e: HeaderSource.ParentMismatch) { stats.refused++; continue }
                stats.accepted++
                assertEquals(input.size / 80, got.size)
                var prev = parent
                for (h in got) { assertContentEquals(prev, h.prevHash); prev = h.hash() }
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0)
    }
}
