// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ClientStrictnessTest {
    private val h1 = "11".repeat(32)
    private val h2 = "22".repeat(32)

    private fun scripted(vararg replies: ByteArray): ElectrumConnection {
        var i = 0
        return object : ElectrumConnection {
            override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int) = replies[i++]
            override fun close() {}
        }
    }

    private fun client(reply: String) = ElectrumClient(scripted(reply.toByteArray()))

    @Test
    fun json_reader_refuses_what_is_not_strict() {
        val bad = listOf(
            "", "{", "[1,]", "{\"a\":1,}", "{\"a\":1,\"a\":2}", "[01]", "[1.]", "[.5]", "[+1]", "[NaN]", "[1e999]", "['a']",
            "\"a\nb\"", "\"\\x\"", "\"\\u12\"", "[1] 2", "nul", "[99999999999999999999]", "{\"a\" 1}", "[1 2]",
            "[".repeat(40) + "]".repeat(40),
        )
        for (t in bad) assertFailsWith<Json.JsonException>(t) { Json.parse(t) }
        assertFailsWith<Json.JsonException> { Json.parse(byteArrayOf('"'.code.toByte(), 0xc3.toByte(), '"'.code.toByte())) }
        assertFailsWith<Json.JsonException> { Json.parse("\uFEFF[]") }
        assertEquals(listOf(1L, 2.5, "a\u00e9", null, true), Json.parse("[1, 2.5, \"a\\u00e9\", null, true]"))
        assertEquals(mapOf("k" to listOf<Any?>()), Json.parse(" {\"k\" : [ ] } "))
    }

    @Test
    fun a_good_history_parses() {
        val c = client("""{"jsonrpc":"2.0","id":1,"result":[{"height":5,"tx_hash":"$h1"},{"height":0,"tx_hash":"$h2","fee":7}]}""")
        val r = c.history(h1)
        assertEquals(listOf(5, 0), r.map { it.height })
        assertEquals(7L, r[1].fee)
    }

    @Test
    fun malformed_history_replies_all_fail_loud() {
        val bad = listOf(
            "not json",
            """{"jsonrpc":"2.0","id":1}""",
            """{"jsonrpc":"2.0","id":2,"result":[]}""",
            """{"jsonrpc":"2.0","id":"1","result":[]}""",
            """{"jsonrpc":"1.0","id":1,"result":[]}""",
            """{"id":1,"result":[],"extra":1}""",
            """{"id":1,"result":[],"error":null}""",
            """{"id":1,"result":{}}""",
            """{"id":1,"result":null}""",
            """{"id":1,"id":1,"result":[]}""",
            """{"id":1,"result":[]} x""",
            "\uFEFF" + """{"id":1,"result":[]}""",
            """{"id":1,"result":[null]}""",
            """{"id":1,"result":[5]}""",
            """{"id":1,"result":[{"height":"5","tx_hash":"$h1"}]}""",
            """{"id":1,"result":[{"height":5}]}""",
            """{"id":1,"result":[{"tx_hash":"$h1"}]}""",
            """{"id":1,"result":[{"height":5.0,"tx_hash":"$h1"}]}""",
            """{"id":1,"result":[{"height":-2,"tx_hash":"$h1"}]}""",
            """{"id":1,"result":[{"height":5,"tx_hash":"${h1.uppercase().replace("1", "A")}"}]}""",
            """{"id":1,"result":[{"height":5,"tx_hash":"${h1.dropLast(2)}"}]}""",
            """{"id":1,"result":[{"height":5,"tx_hash":"$h1","fee":3}]}""",
            """{"id":1,"result":[{"height":0,"tx_hash":"$h1","fee":-3}]}""",
            """{"id":1,"result":[{"height":5,"tx_hash":"$h1","note":"x"}]}""",
            """{"id":1,"result":[{"height":5,"tx_hash":"$h1"},{"height":6,"tx_hash":"$h1"}]}""",
        )
        for (t in bad) assertFailsWith<ProtocolViolation>(t) { client(t).history(h1) }
        assertFailsWith<ProtocolViolation> { ElectrumClient(scripted(byteArrayOf(0xff.toByte(), 0xfe.toByte()))).history(h1) }
        assertFailsWith<ProtocolViolation> { ElectrumClient(scripted(ByteArray(0))).history(h1) }
    }

    @Test
    fun malformed_unspent_replies_fail_loud() {
        val ok = """{"height":5,"tx_hash":"$h1","tx_pos":0,"value":100}"""
        assertEquals(100L, client("""{"id":1,"result":[$ok]}""").unspent(h1)[0].value)
        val bad = listOf(
            """{"id":1,"result":[{"height":5,"tx_hash":"$h1","tx_pos":0}]}""",
            """{"id":1,"result":[{"height":5,"tx_hash":"$h1","tx_pos":-1,"value":1}]}""",
            """{"id":1,"result":[{"height":5,"tx_hash":"$h1","tx_pos":0,"value":-1}]}""",
            """{"id":1,"result":[{"height":5,"tx_hash":"$h1","tx_pos":0,"value":21000000000000001}]}""",
            """{"id":1,"result":[{"height":5,"tx_hash":"$h1","tx_pos":0,"value":"1"}]}""",
            """{"id":1,"result":[$ok,$ok]}""",
        )
        for (t in bad) assertFailsWith<ProtocolViolation>(t) { client(t).unspent(h1) }
    }

    @Test
    fun a_json_rpc_error_is_a_refusal_not_a_lie() {
        val e = assertFailsWith<ServerRefused> { client("""{"id":1,"error":{"code":2,"message":"no such thing"}}""").history(h1) }
        assertEquals(2L, e.code)
        assertFailsWith<ProtocolViolation> { client("""{"id":1,"error":"text"}""").history(h1) }
        assertFailsWith<ProtocolViolation> { client("""{"id":1,"error":{"message":"x"}}""").history(h1) }
    }

    @Test
    fun server_version_must_speak_1_4() {
        client("""{"id":1,"result":["ElectrumX 1.16","1.4"]}""").serverVersion()
        client("""{"id":1,"result":["x","1.4.2"]}""").serverVersion()
        for (t in listOf("""["x","1.2"]""", """["x"]""", """["x","1.4","y"]""", """[1,"1.4"]""", """["x","1.45"]""", """"1.4"""", """["x","2.0"]""")) {
            assertFailsWith<ProtocolViolation>(t) { client("""{"id":1,"result":$t}""").serverVersion() }
        }
    }

    @Test
    fun transactions_must_hash_to_the_id_and_parse_whole() {
        val world = World()
        val a = Sample.receive(2)
        val t1 = world.pay(a[0], 1000, 5)
        val t2 = world.pay(a[1], 2000, 5)
        world.seal()
        fun reply(raw: ByteArray) = """{"id":1,"result":"${Hex.encode(raw)}"}"""
        assertEquals(t1, world.txidOf(client(reply(world.raw(t1)!!)).transaction(t1).also { }))
        assertFailsWith<ProtocolViolation> { client(reply(world.raw(t2)!!)).transaction(t1) }
        assertFailsWith<ProtocolViolation> { client(reply(world.raw(t1)!! + byteArrayOf(0))).transaction(t1) }
        assertFailsWith<ProtocolViolation> { client(reply(world.raw(t1)!!.copyOf(30))).transaction(t1) }
        assertFailsWith<ProtocolViolation> { client("""{"id":1,"result":"zz"}""").transaction(t1) }
        assertFailsWith<ProtocolViolation> { client("""{"id":1,"result":"abc"}""").transaction(t1) }
        assertFailsWith<ProtocolViolation> { client("""{"id":1,"result":""}""").transaction(t1) }
        assertFailsWith<ProtocolViolation> { client("""{"id":1,"result":{"hex":"00"}}""").transaction(t1) }
    }

    @Test
    fun merkle_replies_are_checked_for_shape_and_height() {
        val br = """["$h1","$h2"]"""
        val c = client("""{"id":1,"result":{"block_height":9,"merkle":$br,"pos":3}}""").merkle(h1, 9)
        assertEquals(3L, c.position)
        assertEquals(2, c.branch.size)
        assertEquals(h1, Hex.encode(c.branch[0].reversedArray()))
        val bad = listOf(
            """{"block_height":10,"merkle":$br,"pos":3}""",
            """{"block_height":9,"merkle":$br,"pos":4}""",
            """{"block_height":9,"merkle":$br,"pos":-1}""",
            """{"block_height":9,"merkle":["zz"],"pos":0}""",
            """{"block_height":9,"merkle":[1],"pos":0}""",
            """{"block_height":9,"merkle":[],"pos":1}""",
            """{"block_height":9,"pos":0}""",
            """{"block_height":9,"merkle":[],"pos":0,"x":1}""",
            """{"block_height":"9","merkle":[],"pos":0}""",
            """[9,[],0]""",
        )
        for (t in bad) assertFailsWith<ProtocolViolation>(t) { client("""{"id":1,"result":$t}""").merkle(h1, 9) }
        val deep = (0 until 41).joinToString(",", "[", "]") { "\"$h1\"" }
        assertFailsWith<LimitExceeded> { client("""{"id":1,"result":{"block_height":9,"merkle":$deep,"pos":0}}""").merkle(h1, 9) }
    }

    @Test
    fun caps_end_a_flood() {
        val rows = (0 until 11).joinToString(",", "[", "]") { """{"height":1,"tx_hash":"${"%064x".format(it)}"}""" }
        val small = ElectrumClient.Limits(maxHistory = 10)
        assertFailsWith<LimitExceeded> { ElectrumClient(scripted("""{"id":1,"result":$rows}""".toByteArray()), small).history(h1) }
        val tiny = ElectrumClient.Limits(maxResponseBytes = 20)
        assertFailsWith<LimitExceeded> { ElectrumClient(scripted(ByteArray(21) { 'x'.code.toByte() }), tiny).history(h1) }
    }

    @Test
    fun a_largest_honest_reply_still_parses() {
        val unspent = (0 until 10_000).joinToString(",", "[", "]") {
            """{"height":1,"tx_hash":"${"%064x".format(it)}","tx_pos":$it,"value":5}"""
        }
        assertEquals(10_000, client("""{"id":1,"result":$unspent}""").unspent(h1).size)
        val history = (0 until 10_000).joinToString(",", "[", "]") { """{"height":0,"tx_hash":"${"%064x".format(it)}","fee":0}""" }
        assertEquals(10_000, client("""{"id":1,"result":$history}""").history(h1).size)
    }

    @Test
    fun a_flood_of_values_is_refused_before_it_is_all_read() {
        val flood = "1,".repeat(3_900_000)
        val text = """{"id":1,"result":[$flood x]}"""
        val start = System.nanoTime()
        assertFailsWith<LimitExceeded> { client(text).history(h1) }
        assertTrue((System.nanoTime() - start) / 1_000_000 < 5_000)
        assertFailsWith<Json.TooManyValues> { Json.parse("[1,2,3,4]", maxValues = 4) }
        assertEquals(listOf(1L, 2L, 3L), Json.parse("[1,2,3]", maxValues = 4))
    }

    @Test
    fun request_arguments_are_checked_before_sending() {
        val c = ElectrumClient(object : ElectrumConnection {
            override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray = error("sent")
            override fun close() {}
        })
        for (bad in listOf("", "abc", h1.uppercase().replace("1", "A"), "\"$h1", h1 + "0")) {
            assertFailsWith<IllegalArgumentException> { c.history(bad) }
        }
        assertFailsWith<IllegalArgumentException> { c.merkle(h1, 0) }
    }

    @Test
    fun error_messages_never_carry_server_text_or_ids() {
        val secretText = "1LqBGSKuX5yYUonjxT5qGfpUsXKYYWeabA"
        val msgs = listOf(
            """{"id":1,"result":"$secretText"}""",
            """{"id":1,"error":{"code":1,"message":"$secretText"}}""",
            """{"id":1,"result":[{"height":5,"tx_hash":"$h1","x":"$secretText"}]}""",
            "$secretText not json",
        ).map { t -> assertFailsWith<java.io.IOException> { client(t).history(h1) }.message!! }
        for (m in msgs) {
            assertFalse(m.contains(secretText) || m.contains(h1), m)
        }
        assertTrue(msgs.all { it.length < 60 })
        assertNotNull(msgs)
    }
}
