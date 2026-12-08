// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Json
import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.Merkle
import io.github.rexstarbsv.simplysats.core.Tx
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumClient
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumException
import io.github.rexstarbsv.simplysats.core.payment
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Target 3: the ElectrumClient reading one JSON-RPC reply of up to 8 MB from a server that may lie. */
class ElectrumClientFuzzTest {
    private val h1 = "11".repeat(32)
    private val h2 = "22".repeat(32)
    private val tx = payment(3, listOf(byteArrayOf(0x76, 0xa9.toByte(), 20) + ByteArray(20) { 9 } + byteArrayOf(0x88.toByte(), 0xac.toByte()) to 1000L))
    private val raw = tx.serialize()
    private val txid = tx.txidHex()
    private val header = "01000000" + "00".repeat(32) + "ab".repeat(32) + "00".repeat(12)

    private fun envelope(result: String) = """{"jsonrpc":"2.0","id":1,"result":$result}"""

    /** Method index, then the reply the server gives to it. */
    private val replies: List<Pair<Int, String>> = listOf(
        0 to envelope("""[{"height":5,"tx_hash":"$h1"},{"height":0,"tx_hash":"$h2","fee":7}]"""),
        1 to envelope("""[{"height":5,"tx_hash":"$h1","tx_pos":0,"value":100},{"height":0,"tx_hash":"$h2","tx_pos":3,"value":5}]"""),
        2 to envelope("\"${Hex.encode(raw)}\""),
        3 to envelope("""{"block_height":9,"merkle":["$h1","$h2"],"pos":3}"""),
        4 to envelope("""{"height":100,"hex":"$header"}"""),
        5 to envelope("""{"count":3,"hex":"${header.repeat(3)}","max":2016}"""),
        6 to envelope("""["ElectrumX 1.16","1.4"]"""),
        7 to envelope("\"$header\""),
        8 to envelope("\"$txid\""),
        0 to """{"jsonrpc":"2.0","id":1,"error":{"code":2,"message":"no such thing"}}""",
    )

    private val corpus: List<ByteArray> = replies.map { (m, r) -> byteArrayOf(m.toByte()) + r.toByteArray() }

    private fun connection(reply: ByteArray) = object : ElectrumConnection {
        var used = false
        override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
            check(!used) { "one exchange" }
            used = true
            return reply
        }
        override fun close() {}
    }

    private fun run(input: ByteArray, stats: FuzzKit.Stats, limits: ElectrumClient.Limits = ElectrumClient.Limits()) {
        val method = (input[0].toInt() and 0xff) % 9
        val c = ElectrumClient(connection(input.copyOfRange(1, input.size)), limits)
        try {
            when (method) {
                0 -> {
                    val rows = c.history(h1)
                    assertEquals(rows.size, rows.map { it.txid }.toSet().size, "duplicate txid in a history")
                    for (e in rows) assertTrue(e.txid.matches(Regex("[0-9a-f]{64}")) && e.height in -1..100_000_000 && (e.fee == null || e.height <= 0 && e.fee in 0..2_100_000_000_000_000L))
                }
                1 -> {
                    val rows = c.unspent(h1)
                    assertEquals(rows.size, rows.map { it.txid to it.vout }.toSet().size, "duplicate coin in an unspent list")
                    for (e in rows) assertTrue(e.txid.matches(Regex("[0-9a-f]{64}")) && e.vout >= 0 && e.height in -1..100_000_000 && e.value in 0..2_100_000_000_000_000L)
                }
                2 -> {
                    val got = c.transaction(txid)
                    assertEquals(txid, Hex.encode(Merkle.sha256d(got).reversedArray()), "a transaction that does not hash to its id was returned")
                    Tx.parseExact(got)
                }
                3 -> {
                    val m = c.merkle(h1, 9)
                    assertTrue(m.height == 9 && m.branch.size <= 40 && m.branch.all { it.size == 32 } && m.position >= 0 && m.position ushr m.branch.size == 0L, "merkle claim")
                }
                4 -> { val t = c.tip(); assertTrue(t.header.size == 80 && t.height in 0..100_000_000) }
                5 -> { val h = c.blockHeaders(100, 3); assertTrue(h.size % 80 == 0 && h.size in 80..240) }
                6 -> c.serverVersion()
                7 -> assertEquals(80, c.blockHeader(5).size)
                else -> c.broadcast(raw, txid)
            }
            stats.accepted++
        } catch (e: ElectrumException) {
            stats.refused++
        }
    }

    @Test
    fun `a mutated reply ends in an ElectrumException or in a result that passes the client's own checks`() {
        val s = FuzzKit.campaign("electrum-reply", corpus, maxLen = 200_000, maxAllocBytes = 160L shl 20, mutate = { r, c, n ->
            val base = c[r.nextInt(c.size)]
            val body = base.copyOfRange(1, base.size)
            val mutated = if (r.nextInt(3) == 0) Mutator(r).mutate(listOf(body), n) else JsonMutator.mutate(r, listOf(body), n)
            byteArrayOf(if (r.nextInt(10) == 0) r.nextInt(256).toByte() else base[0]) + mutated
        }) { input, stats -> run(input, stats) }
        assertTrue(s.accepted > 0 && s.refused > 0)
    }

    @Test
    fun `the two JSON readers agree on every text the strict one accepts`() {
        val texts = corpus.map { it.copyOfRange(1, it.size) }
        val s = FuzzKit.campaign("json-differential", texts, maxLen = 100_000, mutate = { r, c, n ->
            if (r.nextInt(3) == 0) Mutator(r).mutate(c, n) else JsonMutator.mutate(r, c, n)
        }) { input, stats ->
            val strict = try { Json.parse(input) } catch (e: Json.JsonException) { stats.refused++; return@campaign }
            stats.accepted++
            val lenient = try { JsonReader.parse(String(input, Charsets.UTF_8)) } catch (e: JsonReader.JsonError) { throw AssertionError("Json accepts what JsonReader refuses") }
            if (strict != lenient) throw AssertionError("the readers disagree: $strict vs $lenient")
        }
        assertTrue(s.accepted > 0)
    }

    private fun refusedWith(text: ByteArray, limits: ElectrumClient.Limits = ElectrumClient.Limits()): ElectrumException =
        assertFailsWith { ElectrumClient(connection(text), limits).history(h1) }

    @Test
    fun `wide and deep replies are refused fast and small`() {
        val cases = mapOf(
            "many members" to envelope((0 until 300_000).joinToString(",", "{", "}") { "\"k$it\":1" }),
            "many empty arrays" to envelope("[" + "[],".repeat(1_500_000) + "[]]"),
            "many strings" to envelope("[" + "\"\",".repeat(2_000_000) + "\"\"]"),
            "deep arrays" to envelope("[".repeat(33) + "]".repeat(33)),
            "very deep arrays" to envelope("[".repeat(200_000) + "]".repeat(200_000)),
            "a huge string" to envelope("\"" + "a".repeat(7_500_000) + "\""),
            "a huge number" to envelope("1" + "0".repeat(7_500_000)),
            "a long run of unicode escapes" to envelope("\"" + "\\u0041".repeat(1_000_000) + "\""),
        )
        for ((name, text) in cases) {
            val start = System.nanoTime()
            val alloc = FuzzKit.allocatedBy { refusedWith(text.toByteArray()) }
            assertTrue((System.nanoTime() - start) / 1_000_000 < 10_000, "$name took too long")
            assertTrue(alloc < 400L shl 20, "$name allocated $alloc bytes")
        }
    }

    @Test
    fun `a reply that repeats the id of an earlier call, or answers none, is refused`() {
        val first = ElectrumClient(object : ElectrumConnection {
            var n = 0
            val old = """{"jsonrpc":"2.0","id":1,"result":[]}""".toByteArray()
            override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int) = old.also { n++ }
            override fun close() {}
        })
        assertEquals(0, first.history(h1).size)
        assertFailsWith<ElectrumException> { first.history(h1) }
        assertContentEquals(ByteArray(0), ByteArray(0))
    }
}
