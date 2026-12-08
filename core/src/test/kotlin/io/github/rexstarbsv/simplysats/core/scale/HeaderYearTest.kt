// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.scale

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.HeaderSync
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plan P-06 and P-07: a year of blocks (52,560 headers, whatever the block size) through the app's HeaderSync into a fresh
 * store over the ElectrumX header calls, then the saved file read back with HeaderStore.restore. Ten years comes with
 * `-PsimplysatsScale=1`.
 */
class HeaderYearTest {

    private fun run(label: String, blocks: Int, seed: Long) {
        val t0 = System.nanoTime()
        val chain = VirtualChain(seed).years(blocks)
        val buildMs = (System.nanoTime() - t0) / 1_000_000
        val op = ScaleOperator(chain)
        val feed = ScaleHeaderFeed(op)
        val now = chain.header(chain.tipHeight).time + 600

        val store = Chain.REGTEST.startStore()
        val heapBefore = ScaleReport.heapUsed()
        val a0 = ScaleReport.allocated()
        val s0 = System.nanoTime()
        val result = HeaderSync.catchUp(store, feed, now)
        val syncMs = (System.nanoTime() - s0) / 1_000_000
        val alloc = ScaleReport.allocated() - a0
        val heapAfter = ScaleReport.heapUsed()

        assertEquals(chain.tipHeight, store.tipHeight)
        assertContentEquals(chain.header(chain.tipHeight).raw, store.tip.raw)
        assertTrue(result.changed)
        val batches = op.asked("blockchain.block.headers")
        assertTrue(batches <= blocks / 2000 + 2, "$batches batches for $blocks headers")

        val saved = ByteArray(80 * blocks).also { out ->
            store.headersFrom(1).forEachIndexed { i, h -> System.arraycopy(h.raw, 0, out, 80 * i, 80) }
        }
        val fresh = Chain.REGTEST.startStore()
        val r0 = System.nanoTime()
        val restored = fresh.restore((0 until saved.size / 80).map { BlockHeader(saved.copyOfRange(80 * it, 80 * it + 80)) })
        val restoreMs = (System.nanoTime() - r0) / 1_000_000
        assertEquals(blocks, restored)
        assertContentEquals(store.tip.raw, fresh.tip.raw)

        val txs = (1..blocks).sumOf { chain.txCount(it) ?: 0L }
        ScaleReport.record(label, "headers" to blocks, "transactionsInTheYear" to txs, "batches" to batches,
            "replyBytes" to op.replyBytes, "syncMs" to syncMs, "restoreMs" to restoreMs, "chainBuildMs" to buildMs,
            "heapBytesPerHeader" to (heapAfter - heapBefore) / blocks, "allocBytesDuringSync" to alloc, "fileBytes" to saved.size)
    }

    @Test
    fun `P-06 a year of headers syncs into a fresh store in 27 batches and restores from the saved file`() =
        run("P-06", VirtualChain.BLOCKS_A_YEAR, 20261206L)

    @Test
    fun `P-07 ten years of headers`() {
        if (!ScaleReport.long) return
        run("P-07", 10 * VirtualChain.BLOCKS_A_YEAR, 20261207L)
    }
}
