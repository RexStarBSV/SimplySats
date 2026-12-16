// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.MessageDigest

/**
 * BRC-221 deterministic, order-independent coin selection. The selection is a pure function of the candidate
 * set, the wallet secret and the target: candidates and groups are put in the canonical order of their outpoint
 * serialisations, the seed and the random stream come from that order and the secret, and ties are broken with
 * the seed key. A key's coins (one group) are spent all or nothing. A coin of 1 satoshi is never selected.
 */
object CoinSelection {

    class NotEnoughFunds(message: String) : Exception(message)

    /** [outpoint] is the 36-byte canonical serialisation (txid in internal order, then the index little-endian). */
    class Candidate<T>(val outpoint: ByteArray, val value: Long, val group: String, val inputBytes: Int, val item: T) {
        init { require(outpoint.size == 36) { "an outpoint is 36 bytes" } }
    }

    private val DST_SEED = "bsv/coin-selection/v1/seed".toByteArray(Charsets.US_ASCII)
    private val DST_STREAM = "bsv/coin-selection/v1/stream".toByteArray(Charsets.US_ASCII)
    private val DST_TIEBREAK = "bsv/coin-selection/v1/tiebreak".toByteArray(Charsets.US_ASCII)

    private const val MAX_ATTEMPTS = 100

    /**
     * The coins to spend for [targets] (their sum) plus the fee, which is [feeOf] of [baseSize] plus the input
     * bytes of the selected coins. Returned in canonical outpoint order. Throws [NotEnoughFunds] when no set of
     * groups is sufficient, and [IllegalArgumentException] when an outpoint is listed twice.
     */
    fun <T> select(
        candidates: List<Candidate<T>>,
        targets: List<Long>,
        baseSize: Int,
        feeOf: (Int) -> Long,
        secret: ByteArray,
    ): List<Candidate<T>> {
        val target = targets.sum()
        val sorted = candidates.filter { it.value != 1L }.sortedWith { a, b -> compareBytes(a.outpoint, b.outpoint) }
        for (i in 1 until sorted.size) {
            require(compareBytes(sorted[i - 1].outpoint, sorted[i].outpoint) != 0) { "an outpoint is listed twice" }
        }
        // The candidates are in canonical order, so a group's first member holds its least outpoint and the
        // groups, taken in order of first appearance, are in ascending group sort key.
        val byKey = LinkedHashMap<String, MutableList<Candidate<T>>>()
        for (c in sorted) byKey.getOrPut(c.group) { ArrayList() }.add(c)
        val groups = byKey.values.toList()
        val m = groups.size
        val values = LongArray(m) { i -> groups[i].sumOf { it.value } }
        val sizes = IntArray(m) { i -> groups[i].sumOf { it.inputBytes } }

        /**
         * How many bytes the input COUNT takes beyond the one the caller's [baseSize] assumed.
         *
         * [baseSize] is measured with no inputs, so its serialised input count is one byte. A
         * selection of 253 or more inputs writes that count as three bytes, and 65,536 or more as
         * five. Without this, `sufficient` judged a large selection against a fee two bytes short
         * of the one the builder would charge, and the builder's own recheck could then throw
         * InsufficientFunds with coins still unselected (review finding 4, 2026-12-15).
         */
        fun countOverhead(n: Int): Int = when {
            n < 0xfd -> 0
            n <= 0xffff -> 2
            else -> 4
        }

        fun sufficient(ix: Collection<Int>): Boolean {
            val inputs = ix.sumOf { groups[it].size }
            return ix.sumOf { values[it] } >=
                target + feeOf(baseSize + countOverhead(inputs) + ix.sumOf { sizes[it] })
        }

        val b = ByteArray(36 * sorted.size)
        sorted.forEachIndexed { i, c -> System.arraycopy(c.outpoint, 0, b, 36 * i, 36) }
        val k = hmac(secret, DST_SEED + b)
        val stream = Stream(k)

        val recorded = ArrayList<List<Int>>()
        for (i in 0 until m) if (sufficient(listOf(i))) recorded.add(listOf(i))
        val attempts = maxOf(0, minOf(MAX_ATTEMPTS, (m - 1) * 10 + 1))
        val p = MutableList(m) { it }
        for (attempt in 0 until attempts) {
            stream.shuffle(p)
            val prefix = ArrayList<Int>()
            var reached = false
            for (g in p) {
                prefix.add(g)
                if (sufficient(prefix)) { reached = true; break }
            }
            if (!reached) throw NotEnoughFunds("the coins do not cover the amount and fee")
            recorded.add(prefix.toList())
        }
        if (recorded.isEmpty()) throw NotEnoughFunds("no coins to select from")

        val reduced = recorded.map { stripUnneeded(it, values, ::sufficient).sorted() }
            .distinct().sortedWith { x, y -> compareLists(x, y) }
        val best = reduced.minWith(compareBy<List<Int>>({ it.size }, { s -> s.sumOf { values[it] } }))
        val bestKey = best.size to best.sumOf { values[it] }
        val tied = reduced.filter { it.size to it.sumOf { g -> values[g] } == bestKey }
        val winner = if (tied.size == 1) tied[0] else tied.minWith { x, y ->
            compareBytes(tiebreak(k, x, groups), tiebreak(k, y, groups))
        }
        return winner.flatMap { groups[it] }.sortedWith { x, y -> compareBytes(x.outpoint, y.outpoint) }
    }

    private fun stripUnneeded(subset: List<Int>, values: LongArray, sufficient: (Collection<Int>) -> Boolean): List<Int> {
        val byValue = subset.sortedBy { values[it] }   // stable
        var from = 0
        while (from < byValue.size - 1 && sufficient(byValue.subList(from + 1, byValue.size))) from++
        return byValue.subList(from, byValue.size)
    }

    private fun <T> tiebreak(k: ByteArray, subset: List<Int>, groups: List<List<Candidate<T>>>): ByteArray {
        val ser = ByteArray(36 * subset.size)
        subset.forEachIndexed { i, g -> System.arraycopy(groups[g][0].outpoint, 0, ser, 36 * i, 36) }
        return hmac(k, DST_TIEBREAK + ser)
    }

    private class Stream(private val key: ByteArray) {
        private var block = ByteArray(0)
        private var pos = 0
        private var counter = 0L

        private fun next(n: Int): ByteArray {
            val out = ByteArray(n)
            for (i in 0 until n) {
                if (pos == block.size) {
                    val le = ByteArray(8) { ((counter ushr (8 * it)) and 0xff).toByte() }
                    block = hmac(key, DST_STREAM + le)
                    counter++
                    pos = 0
                }
                out[i] = block[pos++]
            }
            return out
        }

        fun randint(a: Int, b: Int): Int {
            val span = (b - a).toLong()
            var width = 0
            var cap = 1L
            while (cap < span) { cap *= 256; width++ }
            var d = 0L
            for (x in next(width)) d = (d shl 8) or (x.toLong() and 0xff)
            return (a + d % span).toInt()
        }

        fun shuffle(x: MutableList<Int>) {
            for (i in x.size - 1 downTo 1) {
                val j = randint(0, i + 1)
                val t = x[i]; x[i] = x[j]; x[j] = t
            }
        }
    }

    /** HMAC-SHA256 (RFC 2104); written out so an empty key, the degraded unkeyed mode, is allowed. */
    private fun hmac(key: ByteArray, msg: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        val k = ByteArray(64)
        val kk = if (key.size > 64) md.digest(key) else key
        System.arraycopy(kk, 0, k, 0, kk.size)
        md.reset()
        md.update(ByteArray(64) { (k[it].toInt() xor 0x36).toByte() })
        md.update(msg)
        val inner = md.digest()
        md.update(ByteArray(64) { (k[it].toInt() xor 0x5c).toByte() })
        md.update(inner)
        return md.digest()
    }

    internal fun compareBytes(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val d = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
            if (d != 0) return d
        }
        return a.size - b.size
    }

    private fun compareLists(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until minOf(a.size, b.size)) if (a[i] != b[i]) return a[i].compareTo(b[i])
        return a.size - b.size
    }
}
