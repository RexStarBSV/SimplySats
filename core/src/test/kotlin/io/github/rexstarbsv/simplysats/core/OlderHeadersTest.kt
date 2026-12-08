// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Headers below the pack, fetched by segment and anchored at both ends by the shipped ladder: on a
 * chain this test mines (segments, the top segment, every way a source can send the wrong one, a
 * restore), and on REAL mainnet headers with the ladder the app ships.
 */
class OlderHeadersTest {

    companion object {
        /** A regtest-difficulty chain of [n] headers after a genesis of its own, [tag] telling chains apart. */
        fun mined(n: Int, tag: Int = 0, from: BlockHeader? = null): List<BlockHeader> {
            val out = ArrayList<BlockHeader>()
            var prev = from ?: run {
                val g = ByteArrayOutputStream().apply { le(1); write(ByteArray(32)); write(ByteArray(32)); le(1_700_000_000L); le(0x207fffffL); le(0) }.toByteArray()
                var nonce = 0L
                var h = BlockHeader(g)
                while (!h.meetsProofOfWork()) { nonce++; h = BlockHeader(g.copyOf().also { b -> for (i in 0 until 4) b[76 + i] = ((nonce ushr (8 * i)) and 0xff).toByte() }) }
                out.add(h); h
            }
            repeat(n) { i ->
                var nonce = 0L
                while (true) {
                    val raw = ByteArrayOutputStream().apply {
                        le(1); write(prev.hash()); write(ByteArray(32) { (tag + i + it).toByte() }); le(prev.time + 1); le(0x207fffffL); le(nonce)
                    }.toByteArray()
                    val h = BlockHeader(raw)
                    if (h.meetsProofOfWork()) { out.add(h); prev = h; break }
                    nonce++
                }
            }
            return out
        }

        private fun ByteArrayOutputStream.le(v: Long) { for (i in 0 until 4) write(((v ushr (8 * i)) and 0xff).toInt()) }
    }

    // A chain of 2,100 after its genesis: rungs at 0, 1000 and 2000; a pack from 2,051.
    private val chain = mined(2_100)
    private val ladder = listOf(0, 1000, 2000).map { chain[it].hash() }
    private fun store(base: Int) = HeaderStore(base, chain.subList(base, chain.size))

    @Test
    fun `a segment is fetched whole when a height in it is asked for, and anchored at both ends`() {
        HeaderFeedFake { chain.getOrNull(it) }.use { src ->
            val older = OlderHeaders(ladder, store(2_051))
            assertContentEquals(chain[1_500].raw, older.fetch(1_500, src.headers)!!.raw)
            assertContentEquals(chain[1_001].raw, older.fetch(1_001, src.headers)!!.raw)
            assertContentEquals(chain[2_000].raw, older.fetch(2_000, src.headers)!!.raw)        // the rung itself
            assertEquals(listOf("/v1/block_header/list/1001?limit=1000"), src.paths.toList())
            assertContentEquals(chain[2_030].raw, older.fetch(2_030, src.headers)!!.raw)        // the top segment, to the pack
            assertContentEquals(chain[7].raw, older.fetch(7, src.headers)!!.raw)
            assertEquals(listOf("/v1/block_header/list/1001?limit=1000", "/v1/block_header/list/2001?limit=50",
                                "/v1/block_header/list/1?limit=1000"), src.paths.toList())
            assertContentEquals(chain[2_060].raw, older.header(2_060)!!.raw)                    // the store's own
            assertNull(older.fetch(0, src.headers))
            assertEquals(listOf(1, 1_001, 2_001), older.saved().map { it.start })
        }
    }

    @Test
    fun `a segment the ladder does not anchor is refused, and nothing of it is kept`() {
        val other = mined(1_100, tag = 77, from = chain[1_000])        // the same up to 1,000, another chain after
        for ((what, rows, tamper) in listOf<Triple<String, (Int) -> BlockHeader?, (MutableList<ByteArray>) -> Unit>>(
            Triple("another chain after the rung below", { h -> if (h > 1_000) other.getOrNull(h - 1_001) else chain.getOrNull(h) }, {}),
            Triple("part of a segment", { h -> chain.getOrNull(h) }, { rows -> while (rows.size > 500) rows.removeAt(rows.size - 1) }),
            Triple("a header that does not rebuild", { h -> chain.getOrNull(h) }, { rows -> rows[10] = rows[10].copyOf().also { it[76] = (it[76] + 1).toByte() } }),
            Triple("another chain from its first header", { h -> other.getOrNull(h) }, {}),
        )) {
            HeaderFeedFake(rows).use { src ->
                src.tamper = tamper
                val older = OlderHeaders(ladder, store(2_051))
                assertFailsWith<java.io.IOException>(what) { older.fetch(1_500, src.headers) }
                assertNull(older.header(1_500), what)
                assertTrue(older.saved().isEmpty(), what)
            }
        }
    }

    @Test
    fun `the top segment must end at the pack's first header`() {
        // Headers of its own on the last rung: linked, at regtest's difficulty, ending elsewhere.
        val forged = mined(50, tag = 99, from = chain[2_000])
        val swapped = chain.subList(2_001, 2_051).toMutableList().also { it[it.size - 1] = mined(1, tag = 55, from = chain[2_049])[0] }
        for ((what, rows) in listOf<Pair<String, (Int) -> BlockHeader?>>(
            "headers of its own" to { h -> if (h > 2_000) forged.getOrNull(h - 2_001) else chain.getOrNull(h) },
            "the real ones with the last swapped" to { h -> if (h > 2_000) swapped.getOrNull(h - 2_001) else chain.getOrNull(h) },
        )) {
            HeaderFeedFake(rows).use { src ->
                val older = OlderHeaders(ladder, store(2_051))
                assertFailsWith<java.io.IOException>(what) { older.fetch(2_030, src.headers) }
                assertNull(older.header(2_030), what)
            }
        }
    }

    @Test
    fun `at most so many segments are held, the least recently used let go first`() {
        HeaderFeedFake { chain.getOrNull(it) }.use { src ->
            val older = OlderHeaders(ladder, store(2_051), maxSegments = 2)
            older.fetch(5, src.headers); older.fetch(1_005, src.headers)
            older.header(5)                                                  // used again: 1,001 is now the oldest
            older.fetch(2_005, src.headers)
            assertEquals(listOf(1, 2_001), older.saved().map { it.start })
            assertNull(older.header(1_005))
        }
    }

    @Test
    fun `saved segments are put back, and one the ladder does not anchor is left out`() {
        HeaderFeedFake { chain.getOrNull(it) }.use { src ->
            val first = OlderHeaders(ladder, store(2_051))
            first.fetch(10, src.headers); first.fetch(1_010, src.headers)
            val saved = first.saved()
            val damaged = OlderHeaders.Segment(1_001, saved[1].headers.toMutableList().also { it[3] = chain[2_003] })
            val again = OlderHeaders(ladder, store(2_051))
            assertEquals(1, again.restore(listOf(saved[0], damaged, OlderHeaders.Segment(5, saved[0].headers), saved[0])))
            assertContentEquals(chain[10].raw, again.header(10)!!.raw)
            assertNull(again.header(1_010))
            // What goes out and what comes in are copies: changing them changes nothing held.
            again.saved()[0].headers[9].raw[0] = (again.saved()[0].headers[9].raw[0] + 1).toByte()
            saved[0].headers[9].raw[0] = (saved[0].headers[9].raw[0] + 1).toByte()
            assertContentEquals(chain[10].raw, again.header(10)!!.raw)
        }
    }

    // ── the ladder the app ships, on real mainnet headers ─────────────────────────────────────

    private fun real(resource: String, first: Int): Map<Int, BlockHeader> {
        val bytes = this::class.java.getResourceAsStream(resource)!!.readBytes()
        return (0 until bytes.size / 80).associate { first + it to BlockHeader(bytes.copyOfRange(80 * it, 80 * it + 80)) }
    }

    @Test
    fun `the shipped ladder anchors real mainnet segments, the top one to the pack`() {
        val ladder = Chain.MAINNET.ladder()!!
        assertEquals(976, ladder.size)
        assertEquals("000000000019d6689c085ae165831e934ff763ae46a2a6c172b3f1b60a8ce26f", Hex.encode(ladder[0].reversedArray()))
        val headers = real("/headers/mainnet-974001-975000.bin", 974_001) + real("/headers/mainnet-975001-976000.bin", 975_001)
        assertContentEquals(headers.getValue(975_000).hash(), ladder[975])
        HeaderFeedFake { headers[it] }.use { src ->
            val older = OlderHeaders(ladder, Chain.MAINNET.startStore())
            assertContentEquals(headers.getValue(974_500).raw, older.fetch(974_500, src.headers)!!.raw)
            assertContentEquals(headers.getValue(975_852).raw, older.fetch(975_852, src.headers)!!.raw)
            assertEquals(listOf("/v1/block_header/list/974001?limit=1000", "/v1/block_header/list/975001?limit=852"), src.paths.toList())
        }
        assertNull(Chain.TESTNET.ladder()); assertNull(Chain.REGTEST.ladder())
    }
}
