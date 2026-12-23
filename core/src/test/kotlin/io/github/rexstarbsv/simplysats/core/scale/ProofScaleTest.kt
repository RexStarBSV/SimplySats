// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.scale

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.HeaderStore
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Merkle
import io.github.rexstarbsv.simplysats.core.Tsc
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumClient
import io.github.rexstarbsv.simplysats.core.electrum.LimitExceeded
import io.github.rexstarbsv.simplysats.core.electrum.MerkleClaim
import io.github.rexstarbsv.simplysats.core.electrum.ProofOutcome
import io.github.rexstarbsv.simplysats.core.electrum.ProtocolViolation
import io.github.rexstarbsv.simplysats.core.electrum.StoreProofChecker
import io.github.rexstarbsv.simplysats.core.electrum.toTsc
import java.util.SplittableRandom
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.Ignore

/**
 * The proof side of the 1M tx/s program (plan group P): a client checks one path from its transaction to the merkle root of
 * a header it holds, so a block of 600 million transactions costs it 30 levels. The block is a [SparseMerkle] (real hashes on
 * the placed paths, stand-ins elsewhere), the header is mined for real, and the app's own ElectrumClient, StoreProofChecker and Tsc run
 * unmodified over [ScaleOperator]. Long figures (many repeats, the 2^32 block) come with `-PsimplysatsScale=1`.
 */
class ProofScaleTest {
    private val seed = 20261206L

    /** A real transaction of [size] bytes (random content) and its txid in display order. */
    private class Placed(val raw: ByteArray) {
        val txid: String = Hex.encode(Merkle.sha256d(raw).reversedArray())
        val leaf: ByteArray = Merkle.sha256d(raw)
    }

    private fun tx(rng: SplittableRandom, size: Int = 226) = Placed(ByteArray(size).also { b -> for (i in b.indices) b[i] = rng.nextInt().toByte() })

    private class Setup(val chain: VirtualChain, val operator: ScaleOperator, val store: HeaderStore, val height: Int)

    private fun setup(leafCount: Long, placed: Map<Long, Placed>, extraTag: Long = 0): Setup {
        val chain = VirtualChain(seed + extraTag)
        val tree = SparseMerkle(leafCount, placed.mapValues { it.value.leaf }, SparseMerkle.prf(seed, leafCount))
        val header = chain.append(tree)
        val op = ScaleOperator(chain)
        placed.forEach { (pos, p) -> op.where[p.txid] = 1 to pos }
        val store = Chain.REGTEST.startStore()
        store.offer(1, listOf(header), header.time + 60)
        return Setup(chain, op, store, 1)
    }

    private fun positionsFor(n: Long): List<Long> =
        listOf(0L, 1L, 1L shl 29, n / 2, n - 2, n - 1).filter { it in 0 until n }.distinct()

    @Test
    fun `P-01 sparse tree equals the app's merkle on fully built trees, every position`() {
        val rng = SplittableRandom(seed)
        val sizes = (1..300) + listOf(511, 512, 513, 1023, 1024, 1025, 2047, 2048, 2049, 4095, 4096, 4097)
        for (n in sizes) {
            val leaves = List(n) { ByteArray(32).also { b -> for (i in b.indices) b[i] = rng.nextInt().toByte() } }
            val tree = SparseMerkle(n.toLong(), leaves.withIndex().associate { it.index.toLong() to it.value }, SparseMerkle.prf(seed, 0))
            val root = Merkle.root(leaves)!!
            assertContentEquals(root, tree.root(), "root of $n leaves")
            val positions = if (n <= 130) (0 until n) else (listOf(0, 1, n / 2, n - 2, n - 1) + List(10) { rng.nextInt(n) }).distinct()
            for (pos in positions) {
                val branch = tree.branch(pos.toLong())
                assertContentEquals(root, Merkle.fold(leaves[pos], pos.toLong(), branch), "fold of $pos in $n")
            }
        }
        ScaleReport.record("P-01", "sizes" to sizes.size)
    }

    @Test
    fun `P-02 a real transaction at the edges of blocks of 1e6 to 6e8 is Proven, with bytes and time`() {
        val reps = if (ScaleReport.long) 100_000 else 3_000
        val sizes = listOf(1_000_000L, 10_000_000L, 100_000_000L, 600_000_000L)
        for (n in sizes) {
            val rng = SplittableRandom(seed + n)
            val placed = positionsFor(n).associateWith { tx(rng) }
            val s = setup(n, placed, n)
            val client = ElectrumClient(s.operator)
            val checker = StoreProofChecker { s.store.header(it) }
            var replyMax = 0
            var claim: MerkleClaim? = null
            var raw = ByteArray(0)
            for ((pos, p) in placed) {
                val c = client.merkle(p.txid, s.height)
                replyMax = maxOf(replyMax, s.operator.lastReplyBytes)
                assertEquals(pos, c.position)
                assertEquals(ProofOutcome.Proven, checker.check(p.raw, c), "position $pos of $n")
                claim = c; raw = p.raw
            }
            val depth = claim!!.branch.size
            assertEquals(s.operator.where.size, placed.size)
            for (i in 0 until reps / 10) checker.check(raw, claim)
            val a0 = ScaleReport.allocated()
            // the best of five batches: a stall of the machine slows some batches, a slow verify slows all of them
            var ns = Long.MAX_VALUE
            for (batch in 0 until 5) {
                val t0 = System.nanoTime()
                for (i in 0 until reps) checker.check(raw, claim)
                ns = minOf(ns, (System.nanoTime() - t0) / reps)
            }
            val alloc = (ScaleReport.allocated() - a0) / (5L * reps)
            val h0 = ScaleReport.heapUsed()
            ScaleReport.record("P-02", "transactions" to n, "depth" to depth, "replyBytes" to replyMax, "nsPerVerify" to ns,
                "allocBytesPerVerify" to alloc, "heapUsedBytes" to h0, "reps" to reps, "positions" to placed.size)
            assertTrue(replyMax in 1_000..2_300, "reply of $replyMax bytes at $n transactions")
            assertTrue(ns < 1_000_000, "a verify takes $ns ns")
        }
    }

    @Test
    fun `P-03 depths 32 to 40 are accepted, 41 is refused, and a bent sibling at any level never folds`() {
        val rng = SplittableRandom(seed)
        for (d in 32..40) {
            val n = 1L shl d
            val pos = Int.MAX_VALUE.toLong()
            val p = tx(rng)
            val s = setup(n, mapOf(pos to p), d.toLong())
            val client = ElectrumClient(s.operator)
            val c = client.merkle(p.txid, 1)
            assertEquals(d, c.branch.size)
            assertEquals(ProofOutcome.Proven, StoreProofChecker { s.store.header(it) }.check(p.raw, c), "depth $d")
            val t0 = System.nanoTime()
            repeat(500) { Tsc.verify(p.txid, c.toTsc(), s.store.header(1)!!) }
            ScaleReport.record("P-03", "depth" to d, "replyBytes" to s.operator.lastReplyBytes, "nsPerVerifyAndToTsc" to (System.nanoTime() - t0) / 500)
        }
        val n41 = 1L shl 41
        val p = tx(rng)
        val s = setup(n41, mapOf(5L to p), 41)
        assertFailsWith<LimitExceeded> { ElectrumClient(s.operator).merkle(p.txid, 1) }

        val n = 600_000_000L
        val q = tx(rng)
        val t = setup(n, mapOf(n - 1 to q), 7)
        for (level in 0 until 30) {
            t.operator.branchTamper = { b -> b[level] = b[level].copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() } }
            val c = ElectrumClient(t.operator).merkle(q.txid, 1)
            assertEquals(ProofOutcome.Invalid, StoreProofChecker { t.store.header(it) }.check(q.raw, c), "bent level $level")
        }
    }

    @Test
    fun `P-04 the duplicated last node at every odd level folds to the header's root`() {
        val rng = SplittableRandom(seed)
        val sizes = (0..25).map { 7L shl it } + listOf(1_000_003L, 600_000_001L, 3L, 5L, 9L, 1_000_001L)
        for (n in sizes) {
            val p = tx(rng)
            val s = setup(n, mapOf(n - 1 to p), n)
            val c = ElectrumClient(s.operator).merkle(p.txid, 1)
            assertContentEquals(s.store.header(1)!!.merkleRoot, Merkle.fold(p.leaf, n - 1, c.branch), "size $n")
            assertEquals(ProofOutcome.Proven, StoreProofChecker { s.store.header(it) }.check(p.raw, c), "size $n")
        }
        // the duplicate is carried as the node itself: at n = 3 the last leaf's first sibling is the leaf
        val p = tx(rng)
        val s = setup(3, mapOf(2L to p), 99)
        assertContentEquals(p.leaf, ElectrumClient(s.operator).merkle(p.txid, 1).branch[0])
    }

    @Test
    fun `P-10 a 64-byte transaction is never Proven, even with a branch that folds`() {
        val rng = SplittableRandom(seed)
        val p = tx(rng, 64)
        val s = setup(600_000_000L, mapOf(12_345L to p), 10)
        val c = ElectrumClient(s.operator).merkle(p.txid, 1)
        assertContentEquals(s.store.header(1)!!.merkleRoot, Merkle.fold(p.leaf, 12_345L, c.branch))
        assertEquals(ProofOutcome.Invalid, StoreProofChecker { s.store.header(it) }.check(p.raw, c))
    }

    // ---- P-05, finding P1: the position cap ----

    private val bigBlock = 3_000_000_000L

    @Test
    fun `P-05 positions 2^31-1, 2^31 and 2^32 in a big block are Proven`() {
        val rng = SplittableRandom(seed)
        val big = 1L shl 33
        val at = listOf(Int.MAX_VALUE.toLong(), 1L shl 31, 2_200_000_000L, 1L shl 32, big - 1).associateWith { tx(rng) }
        val s = setup(big, at, 5)
        val client = ElectrumClient(s.operator)
        val checker = StoreProofChecker { s.store.header(it) }
        for ((pos, p) in at) {
            val c = client.merkle(p.txid, 1)
            assertEquals(pos, c.position)
            assertEquals(ProofOutcome.Proven, checker.check(p.raw, c), "position $pos")
        }
        ScaleReport.record("P-05", "finding" to "P1 fixed: pos >= 2^31 proven", "blockTransactions" to big,
            "depth" to s.chain.tree(1)!!.depth, "replyBytes" to s.operator.lastReplyBytes)
    }

    @Test
    fun `P-05 a position a tree of that depth cannot hold, or past 2^63, is refused cleanly`() {
        val rng = SplittableRandom(seed)
        val p = tx(rng)
        val s = setup(1L shl 33, mapOf(5L to p), 8)
        fun reply(pos: String) { s.operator.custom = { m, _ -> if (m == "blockchain.transaction.get_merkle")
            """{"block_height":1,"merkle":[${(0 until 33).joinToString(",") { "\"" + "11".repeat(32) + "\"" }}],"pos":$pos}""" else null } }
        for (pos in listOf("8589934592", "9223372036854775807", "9223372036854775808", "18446744073709551615", "18446744073709551616", "-1")) {
            reply(pos)
            assertFailsWith<ProtocolViolation>(pos) { ElectrumClient(s.operator).merkle(p.txid, 1) }
        }
        reply("8589934591")
        assertEquals(8589934591L, ElectrumClient(s.operator).merkle(p.txid, 1).position)
    }

    @Test
    fun `P-05 share of transactions beyond the cap in a seeded year and in a million blocks`() {
        fun share(blocks: Int, tag: Long): Triple<Double, Double, Double> {
            val chain = VirtualChain(seed + tag)
            var total = 0.0; var beyond = 0.0; var longBlocks = 0
            repeat(blocks) {
                val n = maxOf(1.0, VirtualChain.TX_PER_SECOND * chain.draw()).toLong()
                total += n
                if (n > Int.MAX_VALUE) { beyond += n - (Int.MAX_VALUE.toLong() + 1); longBlocks++ }
            }
            return Triple(beyond / total, longBlocks.toDouble() / blocks, total)
        }
        val year = share(VirtualChain.BLOCKS_A_YEAR, 1)
        val many = share(1_000_000, 2)
        val expected = exp(-(Int.MAX_VALUE.toDouble() + 1) / (VirtualChain.TX_PER_SECOND * VirtualChain.MEAN_INTERVAL))
        ScaleReport.record("P-05-share", "yearShareBeyondCap" to year.first, "yearLongBlockShare" to year.second,
            "millionBlocksShareBeyondCap" to many.first, "millionBlocksLongBlockShare" to many.second, "analytic" to expected)
        assertTrue(Math.abs(many.first - expected) < 0.003, "simulated ${many.first} against $expected")
        assertTrue(year.first in 0.005..0.07, "a seeded year gives ${year.first}")
    }
}
