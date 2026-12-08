// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.tools.HeaderPackTool
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The shipped checkpoint pack, ladder and manifest agree with each other, with the code's constants and with real headers. */
class ShippedPackTest {

    private fun resource(name: String) = this::class.java.getResourceAsStream("/checkpoints/$name")!!.readBytes()

    private val manifest: Map<String, String> = resource("mainnet-checkpoint.txt").decodeToString().lines().drop(1)
        .filter { it.isNotEmpty() }.associate { it.substringBefore(' ') to it.substringAfter(' ') }

    @Test
    fun `the ladder's entries are consistent with the checkpoint`() {
        val height = manifest.getValue("height").toInt()
        val base = manifest.getValue("pack-base").toInt()
        assertEquals(0, height % 1000)
        assertEquals(Checkpoints.MAINNET_BASE_HEIGHT, base)
        assertEquals(height - Difficulty.WINDOW, base)
        val ladder = Chain.MAINNET.ladder()!!
        assertEquals((base - 1) / 1000 + 1, ladder.size)                    // one per 1,000 headers, from height 0 to the last rung below the pack
        assertEquals(manifest.getValue("ladder-entries").toInt(), ladder.size)
        assertEquals(HeaderPackTool.GENESIS_HASH, Hex.encode(ladder[0].reversedArray()))
        // The last rung is the header at (ladder.size - 1) * 1000, and the pack's first header is built on the header just below the pack.
        val lastRung = (ladder.size - 1) * 1000
        assertTrue(lastRung < base && base - lastRung <= 1000)
        val seg = this::class.java.getResourceAsStream("/headers/mainnet-974001-975000.bin")!!.readBytes()
        assertEquals(974_001 + seg.size / 80 - 1, lastRung)
        assertContentEquals(BlockHeader(seg.copyOfRange(seg.size - 80, seg.size)).hash(), ladder.last())
        assertTrue(ladder.map { Hex.encode(it) }.toSet().size == ladder.size)
    }

    @Test
    fun `the pack is the checkpoint it names`() {
        val store = Chain.MAINNET.startStore()
        val height = manifest.getValue("height").toInt()
        assertEquals(height, store.checkpointHeight)
        assertEquals(manifest.getValue("pack-headers").toInt(), store.checkpointHeight - store.baseHeight + 1)
        assertEquals(manifest.getValue("hash"), store.tip.hashHex())
        assertEquals(manifest.getValue("header"), Hex.encode(store.tip.raw))
        assertEquals(sha(resource("mainnet-${store.baseHeight}.bin")), manifest.getValue("pack-sha256"))
        assertEquals(sha(resource("mainnet-ladder.bin")), manifest.getValue("ladder-sha256"))
        assertEquals(BigInteger(manifest.getValue("chainwork"), 16).bitLength() in 60..120, true)
    }

    @Test
    fun `the generator refuses a chain that breaks a rule`() {
        val seg = this::class.java.getResourceAsStream("/headers/mainnet-975001-976000.bin")!!.readBytes()
        // Not from the genesis block: refused at the first check, whatever else holds.
        val e = assertFailsWith<HeaderPackTool.Refused> { HeaderPackTool.build(seg, 900) }
        assertTrue(e.message!!.contains("genesis") || e.message!!.contains("outside") || e.message!!.contains("height"))
        assertFailsWith<HeaderPackTool.Refused> { HeaderPackTool.build(ByteArray(79)) }
        assertFailsWith<HeaderPackTool.Refused> { HeaderPackTool.build(ByteArrayOutputStream().toByteArray()) }
    }

    private fun sha(b: ByteArray) = Hex.encode(java.security.MessageDigest.getInstance("SHA-256").digest(b))
}
