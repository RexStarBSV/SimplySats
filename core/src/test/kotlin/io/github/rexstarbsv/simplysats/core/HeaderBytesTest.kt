// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** The saved header file is the headers' bytes end to end, built linearly and identical to the old fold. */
class HeaderBytesTest {
    private fun oldFold(headers: List<BlockHeader>) = headers.fold(ByteArray(0)) { a, h -> a + h.raw }

    private fun random(n: Int, seed: Long): List<BlockHeader> {
        val r = Random(seed)
        return List(n) { BlockHeader(ByteArray(80).also { b -> r.nextBytes(b) }) }
    }

    @Test
    fun `joined bytes equal the old fold for every size`() {
        for (n in listOf(0, 1, 2, 3, 1000, 20_000)) {
            val headers = random(n, n.toLong())
            val joined = BlockHeader.joined(headers)
            assertEquals(80 * n, joined.size)
            assertContentEquals(oldFold(headers), joined)
        }
    }

    @Test
    fun `a sync writes the file the old fold would have written`() {
        LedgerRig(ownStore = true).use { r ->
            repeat(7) { r.chain.mine(emptyList()) }
            r.pay(0, 0, 60_000, mine = true)
            r.ledger().refresh()
            val store = r.chain.store
            val expected = oldFold(store.headersFrom(store.checkpointHeight + 1))
            assertContentEquals(expected, r.files.read("headers/regtest")!!)
        }
    }

    @Test
    fun `joining 20000 headers is not quadratic`() {
        val headers = random(20_000, 7)
        val t0 = System.nanoTime()
        BlockHeader.joined(headers)
        val ms = (System.nanoTime() - t0) / 1_000_000
        val t1 = System.nanoTime()
        oldFold(headers)
        val oldMs = (System.nanoTime() - t1) / 1_000_000
        assertEquals(true, ms < oldMs)
    }
}
