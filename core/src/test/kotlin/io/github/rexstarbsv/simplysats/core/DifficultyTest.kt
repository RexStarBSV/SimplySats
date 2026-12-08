// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The difficulty rule and the checkpoints, pinned to REAL mainnet headers: blocks
 * 943,800 to 944,256. Every one of them carries the bits [Difficulty.mainnet] computes, and a
 * header made at an easier difficulty on top of them is refused though it meets its own proof-of-work.
 */
class DifficultyTest {

    private val base = 943_800
    private val real: List<BlockHeader> = run {
        val bytes = this::class.java.getResourceAsStream("/headers/mainnet-943800-944256.bin")!!.readBytes()
        (0 until bytes.size / 80).map { BlockHeader(bytes.copyOfRange(80 * it, 80 * it + 80)) }
    }

    private fun at(height: Int): BlockHeader? = real.getOrNull(height - base)

    /** The real headers as a chain view, with their cumulative work as a store keeps it. */
    private val chain = object : HeaderStore.ChainView {
        private val cumulative = real.runningFold(BigInteger.ZERO) { acc, h -> acc + h.work() }.drop(1)
        override fun header(height: Int): BlockHeader? = at(height)
        override fun workThrough(height: Int): BigInteger? = if (height < base) null else cumulative.getOrNull(height - base)
    }

    @Test
    fun `the rule gives every real mainnet header its bits`() {
        for (h in (base + Difficulty.WINDOW)..(base + real.size - 1)) {
            assertEquals(at(h)!!.bits, Difficulty.mainnetBits(h, chain), "height $h")
            assertNull(Difficulty.mainnet.check(h, at(h)!!, chain), "height $h")
        }
        // Without the window before it, the rule cannot be applied, and says so rather than passing.
        assertNull(Difficulty.mainnetBits(base + 10, chain))
        assertTrue(Difficulty.mainnet.check(base + 10, at(base + 10)!!, chain)!!.contains("are not held"))
    }

    @Test
    fun `the compact form is the node's`() {
        assertEquals(0x1d00ffffL, Difficulty.compact(BigInteger("ffff", 16).shiftLeft(208)))
        assertEquals(0x207fffffL, Difficulty.compact(BigInteger("7fffff", 16).shiftLeft(232)))
        for (h in real) assertEquals(h.bits, Difficulty.compact(h.target()))
        assertEquals(0x02008000L, Difficulty.compact(BigInteger.valueOf(0x80)))        // sign bit moved
        assertEquals(0L, Difficulty.compact(BigInteger.ZERO))
    }

    @Test
    fun `a store from a real pack takes the real chain and refuses an easier one`() {
        val store = HeaderStore(base, real.take(Difficulty.WINDOW + 1), Difficulty.mainnet)
        val rest = real.drop(Difficulty.WINDOW + 1)
        val outcome = store.offer(store.tipHeight + 1, rest)
        assertEquals(HeaderStore.Change.EXTENDED, outcome.change)
        assertEquals(944_256, store.tipHeight)

        // A header at regtest's difficulty on the real tip: it meets its OWN proof-of-work, and only
        // the rule tells it apart. Without the rule the store would take it.
        val easy = mineOn(store.tip)
        assertTrue(easy.meetsProofOfWork())
        val e = assertFailsWith<HeaderStore.HeaderStoreError> { store.offer(944_257, listOf(easy)) }
        assertTrue(e.message!!.contains("the network's rule gives"))
        assertEquals(944_256, store.tipHeight)
        val unruled = HeaderStore(base, real)
        assertEquals(HeaderStore.Change.EXTENDED, unruled.offer(944_257, listOf(easy)).change)
    }

    @Test
    fun `restore re-applies the difficulty rule, refusing an easier header`() {
        // Legit saved headers (all real, obeying the DAA) restore in full...
        val store = HeaderStore(base, real.take(Difficulty.WINDOW + 1), Difficulty.mainnet)
        assertEquals(real.size - (Difficulty.WINDOW + 1), store.restore(real.drop(Difficulty.WINDOW + 1)))
        assertEquals(944_256, store.tipHeight)
        // ...but a tampered headers file whose header sits at regtest difficulty on the real tip is
        // REFUSED on reload, exactly as offer refuses it. A restore that checked only
        // PoW + linkage would have taken this cheap-but-self-valid header and advanced the tip.
        val tampered = HeaderStore(base, real, Difficulty.mainnet)
        val easy = mineOn(tampered.tip)
        assertTrue(easy.meetsProofOfWork())
        assertEquals(0, tampered.restore(listOf(easy)))
        assertEquals(tampered.checkpointHeight, tampered.tipHeight)
    }

    @Test
    fun `each network starts from its pinned checkpoint`() {
        val main = Chain.MAINNET.startStore()
        assertEquals(975_853, main.baseHeight)
        assertEquals(976_000, main.checkpointHeight)
        assertEquals("00000000000000000410f3a9b647da18f6421063b9a9a0c34889037d7fddee8f", main.tip.hashHex())
        assertEquals("0000000000000000000000000000000000000000016f6ca884a21083c6b94218", "%064x".format(shippedTotalWork()))
        val segment = this::class.java.getResourceAsStream("/headers/mainnet-975001-976000.bin")!!.readBytes()
        for (h in 975_853..976_000) assertEquals(segment.copyOfRange(80 * (h - 975_001), 80 * (h - 975_001) + 80).toList(), main.header(h)!!.raw.toList())
        // The difficulty of the first header after the pack can be checked from the pack alone.
        assertTrue(Difficulty.mainnetBits(976_001, object : HeaderStore.ChainView {
            override fun header(height: Int) = main.header(height)
            override fun workThrough(height: Int) = main.workThrough(height)
        }) != null)
        val test = Chain.TESTNET.startStore()
        assertEquals("000000000000006b07c5f2623f9a07f0f2bccd562401a8a35f8316c6d0d49dbf", test.tip.hashHex())
        assertEquals(1_530_084, test.checkpointHeight)
        val reg = Chain.REGTEST.startStore()
        assertEquals("0f9188f13cb7b2c71f2a335e3a4fc328bf5beb436012afca590b1a11466e2206", reg.tip.hashHex())
        assertEquals(0, reg.checkpointHeight)
        // Regtest never retargets: a header at another difficulty is refused.
        val other = mineOn(reg.tip, bits = 0x2100ffffL)
        assertFailsWith<HeaderStore.HeaderStoreError> { reg.offer(1, listOf(other)) }
        assertEquals(HeaderStore.Change.EXTENDED, reg.offer(1, listOf(mineOn(reg.tip))).change)
    }

    /** The total work from the genesis block through the checkpoint, as the shipped manifest states it. */
    private fun shippedTotalWork(): BigInteger = BigInteger(
        this::class.java.getResourceAsStream("/checkpoints/mainnet-checkpoint.txt")!!.readBytes().decodeToString().lines()
            .first { it.startsWith("chainwork ") }.substringAfter(' '), 16)

    private fun mineOn(prev: BlockHeader, bits: Long = 0x207fffffL): BlockHeader {
        var nonce = 0L
        while (true) {
            val raw = ByteArrayOutputStream().apply {
                le(0x20000000); write(prev.hash()); write(ByteArray(32) { 7 }); le(prev.time + 600); le(bits); le(nonce)
            }.toByteArray()
            val h = BlockHeader(raw)
            if (h.meetsProofOfWork()) return h
            nonce++
        }
    }

    private fun ByteArrayOutputStream.le(v: Long) { for (i in 0 until 4) write(((v ushr (8 * i)) and 0xff).toInt()) }
}
