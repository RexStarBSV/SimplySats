// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.EgressPolicy
import io.github.rexstarbsv.simplysats.core.Http
import io.github.rexstarbsv.simplysats.core.Route
import io.github.rexstarbsv.simplysats.core.TorProxy
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import io.github.rexstarbsv.simplysats.core.paymail.DnsSrv
import io.github.rexstarbsv.simplysats.core.paymail.DnsTestWire
import io.github.rexstarbsv.simplysats.core.paymail.DohResolver
import io.github.rexstarbsv.simplysats.core.paymail.DohSrvResolver
import io.github.rexstarbsv.simplysats.core.paymail.SrvFailure
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Target 15: the DNS-over-HTTPS answer. [Http.read] with a body that states no length (read to the close, within the cap), fed by a
 * stream that comes in random pieces, one byte at a time, is cut by a reset or a stall, or is longer than the cap; and
 * [DohSrvResolver] given random wire bytes as the answer. The scenario of an input is drawn from a generator seeded by the input
 * itself, so one failing input replays alone.
 */
class DohBodyFuzzTest {
    private fun seedOf(input: ByteArray): Long {
        var h = 1125899906842597L
        for (b in input) h = 31 * h + b
        return h xor (input.size.toLong() shl 40)
    }

    /** The bytes of [data] in pieces of 1 to [maxPiece], and after [failAfter] bytes (when not negative) a stall or a reset instead of the end. */
    private class PiecesStream(private val data: ByteArray, private val r: Random, private val maxPiece: Int, private val failAfter: Int, private val stall: Boolean) : InputStream() {
        var pos = 0
        var reads = 0

        private fun fail(): Nothing = if (stall) throw SocketTimeoutException("Read timed out") else throw IOException("Connection reset")

        override fun read(): Int {
            reads++
            if (failAfter in 0..pos) fail()
            return if (pos < data.size) data[pos++].toInt() and 0xff else -1
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            reads++
            if (len == 0) return 0
            if (failAfter in 0..pos) fail()
            if (pos >= data.size) return -1
            var n = minOf(len, data.size - pos, 1 + r.nextInt(maxPiece))
            if (failAfter >= 0) n = minOf(n, failAfter - pos)
            System.arraycopy(data, pos, b, off, n)
            pos += n
            return n
        }
    }

    private val dnsHead = "HTTP/1.1 200 OK\r\nContent-Type: application/dns-message\r\n"

    private fun chunkedOf(body: ByteArray, r: Random): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var at = 0
        while (at < body.size) {
            val n = minOf(body.size - at, 1 + r.nextInt(if (r.nextInt(4) == 0) 300 else 20))
            out.write((Integer.toHexString(n) + (if (r.nextInt(5) == 0) ";x=y" else "") + "\r\n").toByteArray())
            out.write(body, at, n); out.write("\r\n".toByteArray())
            at += n
        }
        out.write("0\r\n\r\n".toByteArray())
        return out.toByteArray()
    }

    private val bodies: List<ByteArray> = listOf(
        ByteArray(0), byteArrayOf(0), ByteArray(12) { it.toByte() }, ByteArray(300) { (it * 7).toByte() }, ByteArray(4096) { (it * 13 + 1).toByte() },
        ByteArray(4097) { 5 }, ByteArray(9000) { (it % 251).toByte() },
        DnsTestWire.answer(DnsSrv.buildQuery(DnsSrv.serviceName("example.test"), 7), listOf(DnsTestWire.srv("example.test"))),
    )

    @Test
    fun `a body read to the close is the whole body or a refusal, in any pieces, within the cap and without holding more than it`() {
        val s = FuzzKit.campaign("doh-close-delimited", bodies, maxLen = 70_000, maxAllocBytes = 4L shl 20) { body, stats ->
            val r = Random(seedOf(body))
            val cap = when (r.nextInt(6)) { 0 -> 0; 1 -> body.size - 1; 2 -> body.size; 3 -> body.size + 1; 4 -> 4096; else -> 1 + r.nextInt(70_000) }.coerceAtLeast(0)
            val piece = if (r.nextInt(3) == 0) 1 else 1 + r.nextInt(if (r.nextBoolean()) 64 else 20_000)
            val mode = r.nextInt(5)
            val limits = Http.Limits(maxHeaderBytes = 16 * 1024, maxBodyBytes = cap, closeDelimited = mode != 4)
            var reply = (dnsHead + "\r\n").toByteArray() + body
            var expected: ByteArray? = if (body.size <= cap) body else null
            var failAfter = -1
            when (mode) {
                0 -> {}                                                                          // a clean close
                1 -> { failAfter = r.nextInt(reply.size + 1); expected = null }                    // a reset or a stall anywhere, the end included
                2 -> {                                                                           // a declared length that lies
                    val declared = when (r.nextInt(4)) { 0 -> body.size; 1 -> body.size + 1 + r.nextInt(5); 2 -> maxOf(0, body.size - 1 - r.nextInt(5)); else -> r.nextInt(body.size + 3) }
                    reply = (dnsHead + "Content-Length: $declared\r\n\r\n").toByteArray() + body
                    expected = if (declared > cap || declared > body.size) null else body.copyOf(declared)
                }
                3 -> { reply = (dnsHead + "Transfer-Encoding: chunked\r\n\r\n").toByteArray() + chunkedOf(body, r); if (r.nextInt(3) == 0) { reply = reply.copyOf(r.nextInt(reply.size)); expected = null } }
                else -> expected = null                                                          // no length and the caller did not allow a read to the close
            }
            val stream = PiecesStream(reply, r, piece, failAfter, r.nextBoolean())
            var got: Http.Response? = null
            var refused: IOException? = null
            val alloc = FuzzKit.allocatedBy { try { got = Http.read(stream, limits) } catch (e: IOException) { refused = e } }
            val response = got
            if (response != null) {
                stats.accepted++
                val want = expected ?: throw AssertionError("a reply that had to be refused was read as ${response.body.size} bytes (mode $mode, cap $cap)")
                assertContentEquals(want, response.body, "the body read is not the body sent (mode $mode)")
                assertTrue(response.body.size <= cap)
            } else {
                stats.refused++
                if (expected != null) throw AssertionError("a good reply was refused (mode $mode, cap $cap): ${refused?.message}")
            }
            // bounded memory: what was held is bounded by the cap and the reads, never by what the sender had more of; bounded time: reads follow the bytes
            assertTrue(alloc <= 8192L + 6L * cap + 2_000_000L, "allocated $alloc bytes with a cap of $cap")
            assertTrue(stream.reads <= reply.size + 64, "${stream.reads} reads for ${reply.size} bytes")
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }

    // ── the resolver ─────────────────────────────────────────────────────────────────────────────

    private val domain = "example.test"
    private val name = DnsSrv.serviceName(domain)
    private fun query() = DnsSrv.buildQuery(name, 0)

    private class Known(val wire: ByteArray, val host: String?, val kind: SrvFailure.Kind?)

    private val known: List<Known> = listOf(
        Known(DnsTestWire.answer(query(), listOf(DnsTestWire.srv("example.test"))), "example.test", null),
        Known(DnsTestWire.answer(query(), listOf(DnsTestWire.srv("pay.example.test"))), "pay.example.test", null),
        Known(DnsTestWire.answer(query(), listOf(DnsTestWire.srv("evil.test"))), null, SrvFailure.Kind.REFUSED),
        Known(DnsTestWire.answer(query(), listOf(DnsTestWire.srv("example.test", port = 80))), null, SrvFailure.Kind.REFUSED),
        Known(DnsTestWire.answer(query(), emptyList()), null, SrvFailure.Kind.NO_RECORD),
        Known(DnsTestWire.answer(query(), emptyList(), rcode = 3), null, SrvFailure.Kind.NO_RECORD),
        Known(DnsTestWire.answer(query(), emptyList(), rcode = 2), null, SrvFailure.Kind.FAILED),
        Known(DnsTestWire.answer(query(), listOf(DnsTestWire.srv("a.example.test", priority = 1), DnsTestWire.srv("b.example.test", priority = 2), DnsTestWire.srv("evil.test", priority = 0))), "a.example.test", null),
    )

    private fun withId(wire: ByteArray, id: Int): ByteArray = wire.copyOf().also { if (it.size >= 2) { it[0] = (id shr 8).toByte(); it[1] = id.toByte() } }

    @Test
    fun `random wire bytes as the answer of a resolver give a host of the domain or a typed failure, and a good answer gives its host`() {
        val corpus = known.map { it.wire }
        val s = FuzzKit.campaign("doh-resolver-wire", corpus, maxLen = 4096, maxAllocBytes = 4L shl 20) { wire, stats ->
            val r = Random(seedOf(wire))
            var queryId = -1
            val transport = object : Transport(tor = { TorProxy(1, "x") }, gate = NetworkGate.OPEN) {
                override fun send(
                    kind: EgressPolicy.TrafficKind, route: Route, method: String, path: String, headers: Map<String, String>, body: ByteArray?,
                    limits: Http.Limits, identity: String, directOnce: Boolean, exchangeDeadlineMs: Long, torOnly: Boolean,
                ): Http.Response {
                    assertTrue(torOnly && limits.closeDelimited && limits.maxBodyBytes == 4096, "the lookup is Tor only and read to the close within 4096 bytes")
                    queryId = DnsTestWire.idOf(body!!)
                    val answer = if (r.nextInt(8) == 0) wire else withId(wire, queryId)
                    val type = if (r.nextInt(10) == 0) "text/html" else "application/dns-message"
                    val reply = ("HTTP/1.1 ${if (r.nextInt(12) == 0) 503 else 200} X\r\nContent-Type: $type\r\n\r\n").toByteArray() + answer
                    val cut = if (r.nextInt(10) == 0) r.nextInt(reply.size + 1) else -1
                    try {
                        return Http.read(PiecesStream(reply, r, 1 + r.nextInt(300), cut, r.nextBoolean()), limits)
                    } catch (e: Http.HttpError) {
                        throw ExchangeFailed(route.role, "a malformed reply")
                    } catch (e: IOException) {
                        throw ExchangeFailed(route.role, "the connection failed after the request was sent")
                    }
                }
            }
            val resolver = DohSrvResolver(transport, Random(seedOf(wire) xor 5), listOf(DohResolver("https://doh.example.test")), maxAnswer = 4096)
            val host = try {
                resolver.lookup(domain, "c") { 10_000 }
            } catch (e: SrvFailure) {
                stats.refused++
                // a good answer is never refused for another reason than the one it carries
                known.firstOrNull { withId(it.wire, queryId).contentEquals(withId(wire, queryId)) }?.let { k ->
                    if (k.kind != null && e.kind != k.kind && e.kind != SrvFailure.Kind.FAILED) throw AssertionError("a known answer failed as ${e.kind}, not ${k.kind}")
                }
                return@campaign
            }
            stats.accepted++
            assertTrue(host == domain || host.endsWith(".$domain"), "left the domain: $host")
            assertTrue(DnsSrv.isPlainHostName(host), "not a plain host name: $host")
            known.firstOrNull { withId(it.wire, queryId).contentEquals(withId(wire, queryId)) }?.let { k ->
                assertEquals(k.host, host, "a known answer gave another host")
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0, s.toString())
    }
}
