// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import java.io.File
import java.lang.management.ManagementFactory
import java.util.Random
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * A seeded mutation fuzzer for the parsers that read untrusted bytes. Every iteration draws its input from its own
 * generator (seed mixed with the iteration number), so one failing input replays alone: set FUZZ_SEED and FUZZ_ONLY_ITER.
 *
 * Environment: FUZZ_ITERATIONS (default 3000), FUZZ_SEED (default [DEFAULT_SEED]), FUZZ_INPUT_MS (a hang bound for one
 * input, default 2000), FUZZ_MAX_SECONDS (a wall budget for one campaign, default none), FUZZ_ONLY_ITER.
 */
object FuzzKit {
    const val DEFAULT_SEED = 20261204L
    const val DEFAULT_ITERATIONS = 3000

    fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }
    val iterations: Int get() = env("FUZZ_ITERATIONS")?.toInt() ?: DEFAULT_ITERATIONS
    val seed: Long get() = env("FUZZ_SEED")?.toLong() ?: DEFAULT_SEED
    val inputMs: Long get() = env("FUZZ_INPUT_MS")?.toLong() ?: 2_000L
    val maxSeconds: Long? get() = env("FUZZ_MAX_SECONDS")?.toLong()
    val onlyIter: Int? get() = env("FUZZ_ONLY_ITER")?.toInt()

    fun hex(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (x in b) sb.append("0123456789abcdef"[(x.toInt() shr 4) and 15]).append("0123456789abcdef"[x.toInt() and 15])
        return sb.toString()
    }

    fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun mix(seed: Long, iteration: Int): Long {
        var z = seed + iteration * -7046029254386353131L
        z = (z xor (z ushr 30)) * -4658895280553007687L
        z = (z xor (z ushr 27)) * -7723592293110705685L
        return z xor (z ushr 31)
    }

    /** What a campaign did. */
    class Stats(val name: String, val seed: Long) {
        var done = 0
        var accepted = 0
        var refused = 0
        val known = LinkedHashMap<String, Int>()
        var maxAlloc = 0L
        /** Counts a known finding by id (its reproducer is an ignored test) so that the campaign stays green and the count shows. */
        fun knowing(id: String) { known[id] = (known[id] ?: 0) + 1 }

        override fun toString() = "$name seed=$seed iterations=$done accepted=$accepted refused=$refused known=$known maxAllocBytes=$maxAlloc"
    }

    /** A property broke on one input. The message carries everything a replay needs. */
    class Failure(val target: String, val seed: Long, val iteration: Int, val input: ByteArray, val why: String, cause: Throwable?) :
        AssertionError(describe(target, seed, iteration, input, why), cause)

    private fun describe(target: String, seed: Long, iteration: Int, input: ByteArray, why: String): String {
        val dir = File("build/fuzz-failures").also { it.mkdirs() }
        val file = File(dir, "$target-$seed-$iteration.hex")
        try { file.writeText(hex(input) + "\n") } catch (e: java.io.IOException) { /* only the copy on disk is lost */ }
        val shown = if (input.size <= 4096) hex(input) else hex(input.copyOf(4096)) + "...(${input.size} bytes, all of them in ${file.path})"
        return "$target: $why; FUZZ_SEED=$seed FUZZ_ONLY_ITER=$iteration input(${input.size} bytes)=$shown"
    }

    private val threads = com.sun.management.ThreadMXBean::class.java.cast(ManagementFactory.getThreadMXBean())

    /**
     * Runs [check] on [iterations] mutants of [corpus]. [check] returns normally for an input that was handled as declared
     * (accepted or refused with the module's own refusal type) and throws for anything else, including an [AssertionError]
     * for a property it tests itself. An exception that is not a [Failure] is wrapped with the input. A call that does not
     * finish in [inputMs] ends the campaign as a hang ([weight] divides the iteration count for a target whose every input costs a key derivation), and one that allocates more than [maxAllocBytes] as a memory finding.
     */
    fun campaign(
        name: String, corpus: List<ByteArray>, maxLen: Int = 256 * 1024, maxAllocBytes: Long = 192L shl 20, weight: Int = 1,
        mutate: (Random, List<ByteArray>, Int) -> ByteArray = { r, c, n -> Mutator(r).mutate(c, n) },
        check: (ByteArray, Stats) -> Unit,
    ): Stats {
        require(corpus.isNotEmpty())
        val seed = seed
        val stats = Stats(name, seed)
        val pool = Executors.newSingleThreadExecutor { r -> Thread(null, r, "fuzz-$name").also { it.isDaemon = true } }
        val started = System.nanoTime()
        try {
            val range = onlyIter?.let { it..it } ?: 0 until maxOf(1, iterations / weight)
            for (i in range) {
                val budget = maxSeconds
                if (budget != null && (System.nanoTime() - started) / 1_000_000_000 >= budget) break
                val input = if (i < corpus.size && onlyIter == null) corpus[i] else mutate(Random(mix(seed, i)), corpus, maxLen)
                val task = pool.submit(Callable {
                    val id = Thread.currentThread().id
                    val before = threads.getThreadAllocatedBytes(id)
                    check(input.copyOf(), stats)
                    threads.getThreadAllocatedBytes(id) - before
                })
                val alloc = try {
                    task.get(inputMs, TimeUnit.MILLISECONDS)
                } catch (e: TimeoutException) {
                    task.cancel(true)
                    throw Failure(name, seed, i, input, "no answer within $inputMs ms (a hang)", null)
                } catch (e: ExecutionException) {
                    val c = e.cause ?: e
                    if (c is Failure) throw c
                    throw Failure(name, seed, i, input, "undeclared ${c.javaClass.name}: ${c.message?.take(200)}", c)
                }
                if (alloc > stats.maxAlloc) stats.maxAlloc = alloc
                if (alloc > maxAllocBytes) throw Failure(name, seed, i, input, "allocated $alloc bytes for one input (bound $maxAllocBytes)", null)
                stats.done++
            }
        } finally {
            pool.shutdownNow()
            record(stats)
        }
        return stats
    }

    /** Bytes the calling thread allocates while [block] runs. */
    fun allocatedBy(block: () -> Unit): Long {
        val id = Thread.currentThread().id
        val before = threads.getThreadAllocatedBytes(id)
        block()
        return threads.getThreadAllocatedBytes(id) - before
    }

    private fun record(s: Stats) {
        try {
            val f = File("build/fuzz/stats.txt")
            f.parentFile.mkdirs()
            f.appendText(s.toString() + "\n")
        } catch (e: java.io.IOException) { /* the statistics are a report, not a result */ }
    }

}

/** Byte-level mutations of a corpus entry. Every choice comes from the one [Random], so the result replays. */
class Mutator(private val r: Random) {
    companion object {
        val BOUNDARY = longArrayOf(0, 1, 0x7f, 0x80, 0xff, 0x100, 0xfc, 0xfd, 0xfe, 0xffff, 0x10000, Int.MAX_VALUE.toLong(), 1L shl 31,
            0xffffffffL, 1L shl 32, (1L shl 32) + 5, Long.MAX_VALUE, 1L shl 63, -1, -2)

        /** Strings and byte runs a text reader tends to get wrong. */
        val UTF8_ODD: List<ByteArray> = listOf(
            byteArrayOf(0xc0.toByte(), 0x80.toByte()), byteArrayOf(0xc1.toByte(), 0xbf.toByte()),
            byteArrayOf(0xe0.toByte(), 0x80.toByte(), 0x80.toByte()), byteArrayOf(0xf0.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte()),
            byteArrayOf(0), byteArrayOf(0xed.toByte(), 0xa0.toByte(), 0x80.toByte()), byteArrayOf(0xed.toByte(), 0xb0.toByte(), 0x80.toByte()),
            byteArrayOf(0xf4.toByte(), 0x90.toByte(), 0x80.toByte(), 0x80.toByte()), byteArrayOf(0xff.toByte(), 0xfe.toByte()),
            byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()),
            "‮".toByteArray(), "‏".toByteArray(), "é́́́́́".toByteArray(), "😀".toByteArray(),
            "\\ud800".toByteArray(), "\\udc00\\ud800".toByteArray(), "\\u0000".toByteArray(), "\\ud83d\\ude00".toByteArray(), "é".toByteArray(),
            "ẞ".toByteArray(), "Å".toByteArray(),
        )
    }

    fun mutate(corpus: List<ByteArray>, maxLen: Int): ByteArray {
        var b = corpus[r.nextInt(corpus.size)]
        repeat(1 + r.nextInt(3)) { b = once(b, corpus, maxLen) }
        return if (b.size > maxLen) b.copyOf(maxLen) else b
    }

    private fun once(b: ByteArray, corpus: List<ByteArray>, maxLen: Int): ByteArray = when (r.nextInt(12)) {
        0, 1 -> flip(b)
        2 -> replace(b)
        3 -> truncate(b)
        4 -> extend(b, maxLen)
        5 -> duplicate(b, maxLen)
        6 -> splice(b, corpus[r.nextInt(corpus.size)])
        7, 8 -> boundary(b)
        9 -> utf8(b)
        10 -> delete(b)
        else -> digits(b)
    }

    private fun flip(b: ByteArray): ByteArray {
        if (b.isEmpty()) return b
        val o = b.copyOf()
        repeat(1 + r.nextInt(3)) { val i = r.nextInt(o.size); o[i] = (o[i].toInt() xor (1 shl r.nextInt(8))).toByte() }
        return o
    }

    private fun replace(b: ByteArray): ByteArray {
        if (b.isEmpty()) return b
        val o = b.copyOf()
        o[r.nextInt(o.size)] = r.nextInt(256).toByte()
        return o
    }

    private fun truncate(b: ByteArray): ByteArray = if (b.isEmpty()) b else b.copyOf(r.nextInt(b.size))

    private fun extend(b: ByteArray, maxLen: Int): ByteArray {
        val n = minOf(maxLen - b.size, 1 + r.nextInt(if (r.nextInt(8) == 0) 4096 else 64)).coerceAtLeast(0)
        val extra = ByteArray(n).also { r.nextBytes(it) }
        return b + extra
    }

    private fun duplicate(b: ByteArray, maxLen: Int): ByteArray {
        if (b.isEmpty()) return b
        val from = r.nextInt(b.size)
        val len = 1 + r.nextInt(minOf(b.size - from, 256))
        val times = if (r.nextInt(6) == 0) 1 + r.nextInt(200) else 1
        val slice = b.copyOfRange(from, from + len)
        val at = r.nextInt(b.size + 1)
        val out = java.io.ByteArrayOutputStream()
        out.write(b, 0, at)
        repeat(times) { if (out.size() + slice.size <= maxLen) out.write(slice) }
        out.write(b, at, b.size - at)
        return out.toByteArray()
    }

    private fun splice(a: ByteArray, c: ByteArray): ByteArray {
        val cut = if (a.isEmpty()) 0 else r.nextInt(a.size + 1)
        val from = if (c.isEmpty()) 0 else r.nextInt(c.size + 1)
        return a.copyOf(cut) + c.copyOfRange(from, c.size)
    }

    private fun delete(b: ByteArray): ByteArray {
        if (b.isEmpty()) return b
        val at = r.nextInt(b.size)
        val len = minOf(b.size - at, 1 + r.nextInt(16))
        return b.copyOf(at) + b.copyOfRange(at + len, b.size)
    }

    /** A boundary integer at a random place, as a fixed-width little or big endian number, a Bitcoin varint, or decimal text. */
    private fun boundary(b: ByteArray): ByteArray {
        val v = BOUNDARY[r.nextInt(BOUNDARY.size)]
        val bytes: ByteArray = when (r.nextInt(5)) {
            0 -> le(v, 1 shl r.nextInt(4))
            1 -> le(v, 1 shl r.nextInt(4)).reversedArray()
            2 -> varint(v)
            3 -> java.lang.Long.toUnsignedString(v).toByteArray()
            else -> v.toString().toByteArray()
        }
        val at = r.nextInt(b.size + 1)
        return if (r.nextBoolean() && at + bytes.size <= b.size) {
            val o = b.copyOf()
            bytes.copyInto(o, at)
            o
        } else {
            b.copyOf(at) + bytes + b.copyOfRange(at, b.size)
        }
    }

    private fun le(v: Long, width: Int) = ByteArray(width) { ((v ushr (8 * it)) and 0xff).toByte() }

    private fun varint(v: Long): ByteArray = when {
        v in 0..0xfc -> byteArrayOf(v.toByte())
        v in 0..0xffff -> byteArrayOf(0xfd.toByte()) + le(v, 2)
        v in 0..0xffffffffL -> byteArrayOf(0xfe.toByte()) + le(v, 4)
        else -> byteArrayOf(0xff.toByte()) + le(v, 8)
    }

    private fun utf8(b: ByteArray): ByteArray {
        val odd = UTF8_ODD[r.nextInt(UTF8_ODD.size)]
        val times = if (r.nextInt(5) == 0) 1 + r.nextInt(500) else 1
        var run = ByteArray(0)
        repeat(times) { run += odd }
        val at = r.nextInt(b.size + 1)
        return b.copyOf(at) + run + b.copyOfRange(at, b.size)
    }

    /** Replaces a run of ASCII digits (a length, a count, a number in JSON) with another number. */
    private fun digits(b: ByteArray): ByteArray {
        val starts = ArrayList<Int>()
        for (i in b.indices) if (b[i] in '0'.code.toByte()..'9'.code.toByte() && (i == 0 || b[i - 1] !in '0'.code.toByte()..'9'.code.toByte())) starts.add(i)
        if (starts.isEmpty()) return flip(b)
        val s = starts[r.nextInt(starts.size)]
        var e = s
        while (e < b.size && b[e] in '0'.code.toByte()..'9'.code.toByte()) e++
        val v = BOUNDARY[r.nextInt(BOUNDARY.size)]
        val text = if (r.nextBoolean()) java.lang.Long.toUnsignedString(v) else (v + r.nextInt(5) - 2).toString()
        return b.copyOf(s) + text.toByteArray() + b.copyOfRange(e, b.size)
    }
}

/**
 * Structure-aware mutation of a JSON document: parse it into a tree that keeps duplicate keys and number text, change one
 * or two nodes (a type swap, a boundary number, a missing or doubled member, a huge string, deep nesting), write it back.
 * Falls back to the byte mutator when the text does not parse.
 */
object JsonMutator {
    sealed interface J
    class JObj(val members: MutableList<Pair<String, J>>) : J
    class JArr(val items: MutableList<J>) : J
    class JStr(val s: String) : J
    class JRaw(val text: String) : J

    fun mutate(r: Random, corpus: List<ByteArray>, maxLen: Int): ByteArray {
        val base = corpus[r.nextInt(corpus.size)]
        val tree = try { Reader(String(base, Charsets.UTF_8)).parseTop() } catch (e: RuntimeException) { null }
        if (tree == null || r.nextInt(8) == 0) return Mutator(r).mutate(corpus, maxLen)
        var root: J = tree
        repeat(1 + r.nextInt(2)) { root = change(r, root, 0) }
        val out = StringBuilder().also { write(it, root) }.toString().toByteArray(Charsets.UTF_8)
        return if (r.nextInt(6) == 0) Mutator(r).mutate(listOf(out), maxLen) else if (out.size > maxLen) out.copyOf(maxLen) else out
    }

    private val NASTY_NUMBERS = listOf("0", "-0", "1", "-1", "127", "128", "255", "256", "2147483647", "2147483648", "4294967296", "4294967301",
        "9223372036854775807", "9223372036854775808", "-9223372036854775809", "1e999", "-1e999", "1.5", "0.1", "1E+2", "00", "01", "1.", ".5", "+1",
        "99999999999999999999999999")

    private fun nasty(r: Random): J = when (r.nextInt(12)) {
        0 -> JRaw("null")
        1 -> JRaw("true")
        2 -> JRaw("false")
        3, 4, 5 -> JRaw(NASTY_NUMBERS[r.nextInt(NASTY_NUMBERS.size)])
        6 -> JStr("")
        7 -> JStr("a".repeat(1 + r.nextInt(if (r.nextInt(4) == 0) 100_000 else 300)))
        8 -> JStr(if (r.nextBoolean()) "\u0000x" else "\ud800")
        9 -> JArr(MutableList(r.nextInt(4)) { JRaw("1") })
        10 -> JObj(mutableListOf())
        else -> { var d: J = JRaw("1"); repeat(1 + r.nextInt(70)) { d = JArr(mutableListOf(d)) }; d }
    }

    private fun change(r: Random, node: J, depth: Int): J {
        val descend = depth < 6 && r.nextInt(3) != 0
        when (node) {
            is JObj -> if (node.members.isNotEmpty()) {
                val i = r.nextInt(node.members.size)
                if (descend) { node.members[i] = node.members[i].first to change(r, node.members[i].second, depth + 1); return node }
                when (r.nextInt(5)) {
                    0 -> node.members.removeAt(i)
                    1 -> node.members.add(i, node.members[i].first to nasty(r))
                    2 -> node.members[i] = node.members[i].first to nasty(r)
                    3 -> node.members[i] = (node.members[i].first + "x") to node.members[i].second
                    else -> node.members.add(node.members[r.nextInt(node.members.size)].first to nasty(r))
                }
                return node
            }
            is JArr -> if (node.items.isNotEmpty()) {
                val i = r.nextInt(node.items.size)
                if (descend) { node.items[i] = change(r, node.items[i], depth + 1); return node }
                when (r.nextInt(4)) {
                    0 -> node.items.removeAt(i)
                    1 -> node.items.add(i, node.items[i])
                    2 -> node.items[i] = nasty(r)
                    else -> { val j = r.nextInt(node.items.size); val t = node.items[i]; node.items[i] = node.items[j]; node.items[j] = t }
                }
                return node
            }
            else -> {}
        }
        return nasty(r)
    }

    fun write(out: StringBuilder, j: J) {
        when (j) {
            is JRaw -> out.append(j.text)
            is JStr -> str(out, j.s)
            is JArr -> { out.append('['); j.items.forEachIndexed { i, x -> if (i > 0) out.append(','); write(out, x) }; out.append(']') }
            is JObj -> {
                out.append('{')
                j.members.forEachIndexed { i, (k, v) -> if (i > 0) out.append(','); str(out, k); out.append(':'); write(out, v) }
                out.append('}')
            }
        }
    }

    private fun str(out: StringBuilder, s: String) {
        out.append('"')
        for (c in s) when {
            c == '"' -> out.append("\\\"")
            c == '\\' -> out.append("\\\\")
            c < ' ' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> out.append(c)
        }
        out.append('"')
    }

    /** A permissive reader into [J]: keeps duplicate keys and the text of every number. */
    private class Reader(val s: String) {
        var p = 0
        fun parseTop(): J { val v = value(0); ws(); require(p == s.length); return v }
        fun ws() { while (p < s.length && s[p] in " \n\r\t") p++ }
        fun value(depth: Int): J {
            require(depth < 40); ws(); require(p < s.length)
            return when (s[p]) {
                '{' -> {
                    p++; val m = ArrayList<Pair<String, J>>(); ws()
                    if (s[p] == '}') { p++; return JObj(m) }
                    while (true) {
                        ws(); val k = (value(depth + 1) as? JStr)?.s ?: throw IllegalArgumentException(); ws(); require(s[p++] == ':')
                        m.add(k to value(depth + 1)); ws()
                        val c = s[p++]; if (c == '}') break; require(c == ',')
                    }
                    JObj(m)
                }
                '[' -> {
                    p++; val l = ArrayList<J>(); ws()
                    if (s[p] == ']') { p++; return JArr(l) }
                    while (true) { l.add(value(depth + 1)); ws(); val c = s[p++]; if (c == ']') break; require(c == ',') }
                    JArr(l)
                }
                '"' -> {
                    p++; val sb = StringBuilder()
                    while (true) {
                        val c = s[p++]
                        if (c == '"') break
                        if (c == '\\') {
                            when (val e = s[p++]) {
                                'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t'); 'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                                'u' -> { sb.append(s.substring(p, p + 4).toInt(16).toChar()); p += 4 }
                                else -> sb.append(e)
                            }
                        } else sb.append(c)
                    }
                    JStr(sb.toString())
                }
                else -> {
                    val st = p
                    while (p < s.length && s[p] !in ",]} \n\r\t") p++
                    require(p > st)
                    JRaw(s.substring(st, p))
                }
            }
        }
    }
}
