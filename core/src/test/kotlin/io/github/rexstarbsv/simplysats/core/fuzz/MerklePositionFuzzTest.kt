// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Bump
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.LE
import io.github.rexstarbsv.simplysats.core.Merkle
import io.github.rexstarbsv.simplysats.core.Tsc
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.WireReader
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumClient
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumException
import io.github.rexstarbsv.simplysats.core.electrum.ProofOutcome
import io.github.rexstarbsv.simplysats.core.electrum.StoreProofChecker
import io.github.rexstarbsv.simplysats.core.payment
import java.math.BigDecimal
import java.math.BigInteger
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Target 17: merkle positions that are 64-bit numbers, in Tsc.root and Tsc.verify, in a BUMP read from bytes and folded, and in
 * the ElectrumX reply read by the client and checked by the store checker. Positions and counts come from around 2^31, 2^32,
 * 2^63 and 2^64; depths run to and past 64. Every outcome is a typed refusal or the same root as the reference fold written
 * here (BigInteger positions, no shifts of a signed number), and a changed position never verifies against the real root.
 */
class MerklePositionFuzzTest {
    private val sha: (ByteArray) -> ByteArray = { Merkle.sha256d(it) }

    private fun unsigned(v: Long): BigInteger = BigInteger(java.lang.Long.toUnsignedString(v))

    /** The reference fold: BigInteger positions; a duplicate only on a left child; the position spent exactly at the top. */
    private fun refFold(leaf: ByteArray, pos: BigInteger, nodes: List<ByteArray?>): ByteArray? {
        if (nodes.size > 64) return null
        var h = leaf
        var idx = pos
        for (n in nodes) {
            val right = idx.testBit(0)
            val sib = n ?: if (right) return null else h
            val pair = if (right) sib + h else h + sib
            if (Tx.readsAsWhole(pair)) return null
            h = sha(pair)
            idx = idx.shiftRight(1)
        }
        return if (idx.signum() == 0) h else null
    }

    /** The reference of [Bump.computeRoot]: the same rules on BigInteger offsets. */
    private fun refBump(p: Bump.Path): ByteArray? {
        if (p.treeHeight !in 1..64 || p.levels.size != p.treeHeight) return null
        if (p.treeHeight == 1) {
            val only = p.levels[0].singleOrNull()
            if (only != null && only.offset == 0L && only.hash != null) return only.hash
        }
        var working = HashMap<BigInteger, ByteArray>()
        for (level in p.levels) {
            for (n in level) n.hash?.let { working.putIfAbsent(unsigned(n.offset), it) }
            for (n in level) if (n.hash == null && n.flags and 1 != 0) {
                val o = unsigned(n.offset)
                working[o.flipBit(0)]?.let { working[o] = it }
            }
            val next = HashMap<BigInteger, ByteArray>()
            for ((o, h) in working) {
                val sib = working[o.flipBit(0)] ?: continue
                val pair = if (!o.testBit(0)) h + sib else sib + h
                if (Tx.readsAsWhole(pair)) return null
                next[o.shiftRight(1)] = sha(pair)
            }
            working = next
        }
        return if (working.size == 1) working[BigInteger.ZERO] else null
    }

    private val edge = longArrayOf(
        0, 1, 2, 3, 0x7fffffffL, 0x80000000L, 0x80000001L, 0xffffffffL, 1L shl 32, (1L shl 32) + 1, (1L shl 32) - 2,
        Long.MAX_VALUE, Long.MAX_VALUE - 1, Long.MIN_VALUE, Long.MIN_VALUE + 1, -1L, -2L, (1L shl 62), (1L shl 62) - 1, (1L shl 40) + 3,
    )

    private fun position(r: Random): Long = when (r.nextInt(4)) {
        0, 1 -> edge[r.nextInt(edge.size)]
        2 -> r.nextLong() ushr r.nextInt(64)
        else -> edge[r.nextInt(edge.size)] + r.nextInt(5) - 2
    }

    private fun seedOf(b: ByteArray): Long { var h = 11L; for (x in b) h = h * 1_000_003 + x; return h }
    private val seeds: List<ByteArray> = List(40) { ByteArray(8).also { b -> Random(it.toLong()).nextBytes(b) } }
    private val newSeed: (Random, List<ByteArray>, Int) -> ByteArray = { r, _, _ -> ByteArray(8).also { r.nextBytes(it) } }

    private fun hash(r: Random) = ByteArray(32).also { r.nextBytes(it) }
    private fun display(h: ByteArray) = Hex.encode(h.reversedArray())
    private fun header(root: ByteArray): BlockHeader = BlockHeader(ByteArray(80).also { root.copyInto(it, 36) })

    /** A depth with its position inside it (the position of a real leaf of a tree of that many levels), or a position that is not. */
    private class Shape(val depth: Int, val pos: Long, val honest: Boolean)

    private fun shape(r: Random): Shape {
        val depth = when (r.nextInt(5)) { 0 -> r.nextInt(3); 1 -> 60 + r.nextInt(8); else -> 1 + r.nextInt(64) }
        var p = position(r)
        val honest = r.nextInt(3) != 0
        if (honest) p = if (depth >= 64) p else if (depth == 0) 0L else p and ((1L shl depth) - 1)
        return Shape(depth, p, honest && depth <= 64)
    }

    @Test
    fun `Tsc root and verify agree with the reference fold for positions around 2^31, 2^32, 2^63 and 2^64, and a moved position never verifies`() {
        val s = FuzzKit.campaign("merkle-tsc-pos", seeds, maxLen = 8, maxAllocBytes = 4L shl 20, mutate = newSeed) { input, stats ->
            val r = Random(seedOf(input))
            val sh = shape(r)
            val leaf = hash(r)
            val nodes = ArrayList<ByteArray?>()
            for (i in 0 until sh.depth) {
                val left = (sh.pos ushr i) and 1L == 0L && i < 64
                nodes.add(if (left && r.nextInt(6) == 0) null else hash(r))
            }
            val ref = refFold(leaf, unsigned(sh.pos), nodes)
            val proof = Tsc.Proof(sh.pos, nodes, "", Tsc.TargetType.MERKLE_ROOT)
            val got = Tsc.root(display(leaf), proof)
            if (ref == null) assertTrue(got == null, "folded a path the reference refuses (depth ${sh.depth}, position ${java.lang.Long.toUnsignedString(sh.pos)})")
            else assertContentEquals(ref, got, "depth ${sh.depth}, position ${java.lang.Long.toUnsignedString(sh.pos)}")
            if (ref != null) {
                stats.accepted++
                val p = Tsc.Proof(sh.pos, nodes, display(ref), Tsc.TargetType.MERKLE_ROOT)
                assertTrue(Tsc.verify(display(leaf), p, header(ref)), "the honest proof does not verify")
                assertFalse(Tsc.verify(display(hash(r)), p, header(ref)), "another leaf verified")
                assertFalse(Tsc.verify(display(leaf), p, header(hash(r))), "verified against another root")
                // a different position never reaches the same root with these nodes
                for (moved in listOf(sh.pos xor (1L shl r.nextInt(64)), sh.pos + 1, sh.pos - 1, position(r), sh.pos + (if (sh.depth in 1..63) 1L shl sh.depth else 1L))) {
                    if (moved == sh.pos) continue
                    val q = Tsc.Proof(moved, nodes, display(ref), Tsc.TargetType.MERKLE_ROOT)
                    assertFalse(Tsc.verify(display(leaf), q, header(ref)), "position ${java.lang.Long.toUnsignedString(moved)} verified for ${java.lang.Long.toUnsignedString(sh.pos)}")
                    val other = Tsc.root(display(leaf), q)
                    val refOther = refFold(leaf, unsigned(moved), nodes)
                    if (refOther == null) assertTrue(other == null) else assertContentEquals(refOther, other)
                }
            } else stats.refused++
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    @Test
    fun `a BUMP made from a TSC proof folds to the same root at any position, and survives its own bytes`() {
        val s = FuzzKit.campaign("merkle-bump-from-tsc", seeds, maxLen = 8, maxAllocBytes = 8L shl 20, mutate = newSeed) { input, stats ->
            val r = Random(seedOf(input))
            val depth = 1 + r.nextInt(64)
            val pos = if (depth >= 64) position(r) else position(r) and ((1L shl depth) - 1)
            val leaf = hash(r)
            val nodes = List<ByteArray?>(depth) { i -> if ((pos ushr i) and 1L == 0L && r.nextInt(6) == 0) null else hash(r) }
            val ref = refFold(leaf, unsigned(pos), nodes)
            val tsc = Tsc.Proof(pos, nodes, "", Tsc.TargetType.MERKLE_ROOT)
            val path = Bump.fromTsc(display(leaf), tsc, 1 + r.nextInt(2_000_000_000).toLong())
            val bytes = Bump.build(path)
            val back = Bump.parse(bytes)
            assertContentEquals(bytes, Bump.build(back), "a BUMP does not survive its own bytes")
            val root = Bump.computeRoot(back)
            if (ref == null) assertTrue(root == null, "folded a path the reference refuses")
            else {
                stats.accepted++
                assertContentEquals(ref, root, "the BUMP and the fold disagree at depth $depth, position ${java.lang.Long.toUnsignedString(pos)}")
                assertTrue(Bump.verifyInclusion(back, display(leaf), header(ref)))
                assertFalse(Bump.verifyInclusion(back, display(hash(r)), header(ref)), "a txid that is not in the block was included")
            }
            if (ref == null) stats.refused++
        }
        assertTrue(s.accepted > 0, s.toString())
    }

    private fun varintAt(v: Long, r: Random): ByteArray = when (r.nextInt(4)) {      // the number in the shortest form, or in a longer one
        0 -> LE.varint(v)
        1 -> if (v in 0..0xffffL) byteArrayOf(0xfd.toByte()) + LE.i64(v).copyOf(2) else LE.varint(v)
        2 -> if (v in 0..0xffffffffL) byteArrayOf(0xfe.toByte()) + LE.i64(v).copyOf(4) else LE.varint(v)
        else -> byteArrayOf(0xff.toByte()) + LE.i64(v)
    }

    private fun bumpBytes(r: Random): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(varintAt(if (r.nextInt(3) == 0) position(r) else r.nextInt(2_000_000).toLong(), r))
        val height = when (r.nextInt(6)) { 0 -> 65 + r.nextInt(190); 1 -> 0; else -> 1 + r.nextInt(8) }
        out.write(height)
        repeat(minOf(height, 12)) {
            val count = when (r.nextInt(10)) { 0 -> position(r); 1 -> 1_000_001L; 2 -> 0L; else -> 1L + r.nextInt(3) }
            out.write(varintAt(count, r))
            repeat(if (count in 0..6) count.toInt() else r.nextInt(3)) {
                out.write(varintAt(position(r), r))
                val flags = if (r.nextInt(4) == 0) 1 else if (r.nextInt(4) == 0) 2 else r.nextInt(4)
                out.write(flags)
                if (flags and 1 == 0) out.write(hash(r))
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `a BUMP of random varints is refused with a typed error or folds exactly as the reference does, and never lets a stranger in`() {
        val s = FuzzKit.campaign("merkle-bump-wire", seeds, maxLen = 8, maxAllocBytes = 48L shl 20, mutate = newSeed) { input, stats ->
            val r = Random(seedOf(input))
            val bytes = bumpBytes(r).let { if (r.nextInt(4) == 0) Mutator(r).mutate(listOf(it), 4096) else it }
            val path = try {
                Bump.parse(bytes)
            } catch (e: WireReader.WireError) { stats.refused++; return@campaign } catch (e: IllegalArgumentException) { stats.refused++; return@campaign }
            stats.accepted++
            assertTrue(path.levels.size == path.treeHeight && path.treeHeight in 0..64 && path.levels.all { it.size <= 1_000_000 })
            val root = Bump.computeRoot(path)
            val ref = refBump(path)
            if (ref == null) assertTrue(root == null, "folded where the reference does not") else assertContentEquals(ref, root, "the fold and the reference disagree")
            val stranger = hash(r)
            val h = header(root ?: hash(r))
            assertFalse(Bump.verifyInclusion(path, display(stranger), h), "a txid that is nowhere in the BUMP was included")
            if (root != null) for (leaf in path.levels[0].mapNotNull { it.hash }.take(3)) {
                if (Bump.verifyInclusion(path, display(leaf), h)) assertContentEquals(root, ref)
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    // ── the ElectrumX reply ──────────────────────────────────────────────────────────────────────

    private val tx = payment(5, listOf(byteArrayOf(0x51) to 1000L))
    private val raw = tx.serialize()
    private val txid = tx.txidHex()

    private fun connection(reply: ByteArray) = object : ElectrumConnection {
        var used = false
        override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
            check(!used) { "one exchange" }
            used = true
            return reply
        }
        override fun close() {}
    }

    private val posTexts = listOf(
        "0", "1", "3", "2147483647", "2147483648", "2147483649", "4294967295", "4294967296", "4294967297", "9223372036854775806", "9223372036854775807",
        "9223372036854775808", "18446744073709551615", "18446744073709551616", "-1", "-0", "1.5", "2.0", "1e3", "1E2", "\"5\"", "null", "true", "[]", "00", "+1",
        "340282366920938463463374607431768211456", "0.0", "1e999",
    )

    @Test
    fun `an ElectrumX merkle reply with positions and depths at the edges gives a claim that folds as the reference does, or a refusal`() {
        val s = FuzzKit.campaign("merkle-electrum-pos", seeds, maxLen = 8, maxAllocBytes = 16L shl 20, mutate = newSeed) { input, stats ->
            val r = Random(seedOf(input))
            val depth = when (r.nextInt(6)) { 0 -> 0; 1 -> 40 + r.nextInt(4); 2 -> 31 + r.nextInt(3); else -> 1 + r.nextInt(40) }
            val nodesText = List(depth) {
                when (r.nextInt(30)) { 0 -> "\"${"0".repeat(63)}\""; 1 -> "\"${"G".repeat(64)}\""; 2 -> "7"; 3 -> "null"; else -> "\"${Hex.encode(hash(r))}\"" }
            }
            val posText = if (r.nextInt(3) == 0) java.lang.Long.toUnsignedString(position(r)) else posTexts[r.nextInt(posTexts.size)]
            val heightText = if (r.nextInt(8) == 0) posTexts[r.nextInt(posTexts.size)] else "9"
            val text = """{"jsonrpc":"2.0","id":1,"result":{"block_height":$heightText,"merkle":[${nodesText.joinToString(",")}],"pos":$posText}}"""
            val claim = try {
                ElectrumClient(connection(text.toByteArray()), ElectrumClient.Limits()).merkle(txid, 9)
            } catch (e: ElectrumException) { stats.refused++; return@campaign }
            stats.accepted++
            assertTrue(claim.branch.size <= 40 && claim.branch.all { it.size == 32 } && claim.branch.size == depth, "branch")
            val exact = unsigned(claim.position)
            assertTrue(claim.position >= 0, "a negative position was accepted")
            assertTrue(exact.bitLength() <= claim.branch.size, "a position of ${exact} in a tree of ${claim.branch.size} levels was accepted")
            val num = try { BigDecimal(posText).toBigIntegerExact() } catch (e: RuntimeException) { null }
            if (num != null) assertEquals(num, exact, "the position is not the number sent")
            else if (posText != "null") assertTrue(posText.toBooleanStrictOrNull() == null && !posText.startsWith("[") && !posText.startsWith("\""), "read a position that is not a number: $posText")
            val leaf = claim.txid
            val ref = refFold(leaf, exact, claim.branch)
            val folded = Tsc.root(display(leaf), Tsc.Proof(claim.position, claim.branch, "", Tsc.TargetType.MERKLE_ROOT))
            if (ref == null) assertTrue(folded == null) else assertContentEquals(ref, folded)
            // the store checker: proven only with the very root; never with another
            val checker = StoreProofChecker { header(ref ?: hash(r)) }
            val outcome = checker.check(raw, claim)
            if (ref != null) assertEquals(ProofOutcome.Proven, outcome, "an honest claim was not proven") else assertFalse(outcome == ProofOutcome.Proven)
            assertFalse(StoreProofChecker { header(hash(r)) }.check(raw, claim) == ProofOutcome.Proven, "a claim was proven against another root")
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }
}
