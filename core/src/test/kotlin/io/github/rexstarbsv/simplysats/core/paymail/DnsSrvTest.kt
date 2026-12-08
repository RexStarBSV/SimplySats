// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import java.io.ByteArrayOutputStream
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The DNS wire code, on messages built byte by byte here: the query, every refusal of an answer, the choice among records, and a seeded fuzz. */
class DnsSrvTest {
    private val domain = "handcash.io"
    private val qname = "_bsvalias._tcp.$domain"
    private val id = 0xBEEF

    private fun u16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    private fun u32(v: Long) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
    private fun bytes(vararg parts: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> parts.forEach { o.write(it) } }.toByteArray()
    private fun name(text: String): ByteArray =
        bytes(*(if (text.isEmpty()) emptyList() else text.split('.')).map { bytes(byteArrayOf(it.length.toByte()), it.toByteArray()) }.toTypedArray(), byteArrayOf(0))
    private fun ptr(to: Int) = u16(0xC000 or to)

    private fun header(flags: Int = 0x8180, qd: Int = 1, an: Int = 1, id: Int = this.id) = bytes(u16(id), u16(flags), u16(qd), u16(an), u16(0), u16(0))
    private fun question(text: String = qname, type: Int = 33, cls: Int = 1) = bytes(name(text), u16(type), u16(cls))

    /** The wire of an SRV record: [owner], type, class, ttl, rdlength (or [rdlength]) and the data. */
    private fun srv(
        prio: Int = 10, weight: Int = 100, port: Int = 443, target: ByteArray = name("cloud.handcash.io"),
        owner: ByteArray = ptr(12), type: Int = 33, cls: Int = 1, rdlength: Int? = null,
    ): ByteArray {
        val data = bytes(u16(prio), u16(weight), u16(port), target)
        return bytes(owner, u16(type), u16(cls), u32(300), u16(rdlength ?: data.size), data)
    }

    private fun message(vararg answers: ByteArray, flags: Int = 0x8180, id: Int = this.id, q: ByteArray = question(), qd: Int = 1) =
        bytes(header(flags, qd, answers.size, id), q, *answers)

    private val good = message(srv())

    private fun records(msg: ByteArray): List<SrvRecord> = (DnsSrv.parse(msg, qname, id) as SrvAnswer.Records).records

    private fun refused(msg: ByteArray, why: String = "") =
        assertFailsWith<DnsFormatException>(why) { DnsSrv.parse(msg, qname, id) }

    @Test
    fun `the query is one SRV question for the service name with recursion desired`() {
        val q = DnsSrv.buildQuery(qname, id)
        assertContentEquals(bytes(u16(id), u16(0x0100), u16(1), u16(0), u16(0), u16(0), name(qname), u16(33), u16(1)), q)
        assertFailsWith<IllegalArgumentException> { DnsSrv.buildQuery("$qname.", id) }
        assertFailsWith<IllegalArgumentException> { DnsSrv.buildQuery("a..b", id) }
        assertFailsWith<IllegalArgumentException> { DnsSrv.buildQuery("a".repeat(64) + ".io", id) }
        assertFailsWith<IllegalArgumentException> { DnsSrv.buildQuery(List(60) { "abcd" }.joinToString("."), id) }
        assertFailsWith<IllegalArgumentException> { DnsSrv.buildQuery("a b.io", id) }
        assertFailsWith<IllegalArgumentException> { DnsSrv.buildQuery(qname, 0x10000) }
    }

    @Test
    fun `the shape handcash gives is read`() {
        val r = records(good).single()
        assertEquals(listOf(10, 100, 443, "cloud.handcash.io"), listOf(r.priority, r.weight, r.port, r.target))
    }

    @Test
    fun `names are lower-cased, and a compressed target is followed`() {
        val mixed = message(srv(owner = name("_BsvAlias._TCP.HandCash.IO"), target = name("Cloud.HandCash.IO")), q = question("_BSVALIAS._tcp.handcash.IO"))
        assertEquals("cloud.handcash.io", records(mixed).single().target)
        // "cloud" followed by a pointer to "handcash.io" inside the question (offset 12 + 10 + 5 = 27)
        val compressed = message(srv(target = bytes(byteArrayOf(5), "cloud".toByteArray(), ptr(12 + 10 + 5))))
        assertEquals("cloud.handcash.io", records(compressed).single().target)
    }

    @Test
    fun `no record and a failing resolver are told apart from a record`() {
        assertEquals(SrvAnswer.NoRecord, DnsSrv.parse(bytes(header(0x8183, 1, 0), question()), qname, id))
        assertEquals(SrvAnswer.NoRecord, DnsSrv.parse(bytes(header(0x8180, 1, 0), question()), qname, id))
        assertEquals(2, (DnsSrv.parse(bytes(header(0x8182, 1, 0), question()), qname, id) as SrvAnswer.ServerFailure).rcode)
        assertEquals(5, (DnsSrv.parse(bytes(header(0x8185, 1, 0), question()), qname, id) as SrvAnswer.ServerFailure).rcode)
    }

    @Test
    fun `the header and the question must match what was asked`() {
        refused(message(srv(), id = id xor 1), "another id")
        refused(message(srv(), flags = 0x0180), "a query, not a response")
        refused(message(srv(), flags = 0x8380), "truncated")
        refused(message(srv(), flags = 0x8980), "another opcode")
        refused(message(srv(), qd = 0), "no question")
        refused(bytes(header(an = 1, qd = 2), question(), question(), srv()), "two questions")
        refused(message(srv(), q = question("_bsvalias._tcp.other.io")), "another name")
        refused(message(srv(), q = question(type = 1)), "another type")
        refused(message(srv(), q = question(cls = 3)), "another class")
        refused(message(srv(), q = bytes(ptr(0), u16(33), u16(1))), "a pointer in the question")
        refused(ByteArray(0)); refused(ByteArray(11)); refused(header())
    }

    @Test
    fun `every answer must be an IN SRV record of the exact name`() {
        refused(message(srv(type = 1)), "an A record")
        refused(message(srv(type = 5)), "a CNAME")
        refused(message(srv(cls = 3)), "another class")
        refused(message(srv(owner = name("_bsvalias._tcp.evil.io"))), "another owner")
        refused(message(srv(owner = name("tcp.handcash.io"))), "another owner")
        refused(message(srv(), srv(type = 1)), "a second answer of another type")
        // eight answers are read, nine are refused
        assertEquals(8, records(message(*Array(8) { srv(prio = it) })).size)
        refused(message(*Array(9) { srv(prio = it) }), "extra answers")
    }

    @Test
    fun `lengths are checked`() {
        refused(message(srv(rdlength = 0xFFFF)), "a huge rdlength")
        refused(message(srv(rdlength = 2000)), "past the message")
        refused(message(srv(rdlength = 6)), "no room for a name")
        refused(message(srv(rdlength = 5)), "no room for the numbers")
        val full = srv()
        refused(message(srv(rdlength = full.size - 12 - 1)), "a name that runs past its rdata")
        refused(message(srv(rdlength = full.size - 12 + 3)), "rdata longer than its name")
        refused(bytes(good, byteArrayOf(0)).also { it[7] = 2 }, "a second answer that is missing")
        // a message cut anywhere before its end is never accepted
        for (n in 0 until good.size) refused(good.copyOf(n), "cut at $n")
    }

    @Test
    fun `names that loop, point forward, nest too deep or are malformed are refused`() {
        refused(message(srv(owner = ptr(0xFFF))), "a pointer past the message")
        refused(message(srv(owner = ptr(0))), "a pointer into the header")
        refused(message(srv(owner = ptr(5))), "a pointer into the header")
        val ownerAt = 12 + question().size
        refused(message(srv(owner = ptr(ownerAt))), "a pointer to itself")
        refused(message(srv(owner = ptr(ownerAt + 2))), "a pointer forward")
        refused(message(srv(target = ptr(0xFFF))), "a target pointer past the message")
        refused(message(srv(target = bytes(byteArrayOf(1), "a".toByteArray()))), "a name with no end")
        refused(message(srv(owner = bytes(byteArrayOf(0x40), ByteArray(0x40) { 'a'.code.toByte() }, byteArrayOf(0)))), "a label type 01")
        refused(message(srv(owner = bytes(byteArrayOf(0x80.toByte()), byteArrayOf(0)))), "a label type 10")
        refused(message(srv(target = bytes(byteArrayOf(2), ".a".toByteArray(), byteArrayOf(0)))), "a dot inside a label")
        refused(message(srv(target = bytes(byteArrayOf(2), byteArrayOf(0x7f, 0x41), byteArrayOf(0)))), "a control byte")
        refused(message(srv(target = bytes(byteArrayOf(2), byteArrayOf(0xC3.toByte(), 0xA9.toByte()), byteArrayOf(0)))), "a non ASCII label")
        refused(message(srv(target = bytes(*Array(5) { bytes(byteArrayOf(60), ByteArray(60) { 'a'.code.toByte() }) }, byteArrayOf(0)))), "a name over 255 bytes")
        // each target is a pointer to the one before (a chain): four hops are followed, five are not
        for ((hops, ok) in listOf(4 to true, 5 to false)) {
            val rrs = ArrayList<ByteArray>()
            var start = 12 + question().size
            rrs.add(srv(target = ptr(12)))
            var previousTarget = start + 18
            start += rrs[0].size
            repeat(hops - 1) {
                rrs.add(srv(target = ptr(previousTarget)))
                previousTarget = start + 18
                start += rrs.last().size
            }
            val m = message(*rrs.toTypedArray())
            if (ok) assertEquals(hops, records(m).size) else refused(m, "$hops hops")
        }
    }

    @Test
    fun `the record is chosen by priority, then by weight with the injected random`() {
        fun r(p: Int, w: Int, t: String, port: Int = 443) = SrvRecord(p, w, port, t)
        val a = r(20, 5, "a.example.io"); val b = r(10, 0, "b.example.io"); val c = r(10, 30, "c.example.io"); val d = r(10, 70, "d.example.io")
        val pick = { rnd: Int -> DnsSrv.choose(listOf(a, b, c, d), object : Random() { override fun nextInt(bound: Int) = rnd.coerceAtMost(bound - 1) }, "example.io") }
        assertEquals("b.example.io", pick(0))          // weight 0 comes first, and is chosen only at 0
        assertEquals("c.example.io", pick(1))
        assertEquals("c.example.io", pick(30))
        assertEquals("d.example.io", pick(31))
        assertEquals("d.example.io", pick(100))
        assertEquals("a.example.io", DnsSrv.choose(listOf(a), Random(1), "example.io"))
        // all weights 0: any of them, evenly by the random
        val z = listOf(r(1, 0, "x.example.io"), r(1, 0, "y.example.io"))
        assertEquals(setOf("x.example.io", "y.example.io"), (0..1).map { n -> DnsSrv.choose(z, object : Random() { override fun nextInt(bound: Int) = n }, "example.io") }.toSet())
        assertEquals(SrvFailure.Kind.NO_RECORD, assertFailsWith<SrvFailure> { DnsSrv.choose(emptyList(), Random(1), "example.io") }.kind)
    }

    @Test
    fun `records are checked before the choice, so an answer never sometimes pays and sometimes refuses`() {
        val good = SrvRecord(20, 10, 443, "cloud.example.io")
        val bad = listOf(SrvRecord(10, 50, 443, "pay.other.com"), SrvRecord(10, 50, 8443, "cloud.example.io"), SrvRecord(5, 1, 443, ""),
            SrvRecord(10, 50, 443, "example.io.evil.com"), SrvRecord(10, 50, 443, "xexample.io"))
        for (seed in 0L..200L) {
            assertEquals("cloud.example.io", DnsSrv.choose(bad + good, Random(seed), "example.io"), "$seed")
            assertEquals("cloud.example.io", DnsSrv.choose(listOf(SrvRecord(10, 50, 443, "cloud.example.io"), SrvRecord(10, 50, 443, "pay.other.com")), Random(seed), "example.io"))
        }
        assertEquals(SrvFailure.Kind.REFUSED, assertFailsWith<SrvFailure> { DnsSrv.choose(bad, Random(1), "example.io") }.kind)
    }

    @Test
    fun `a chosen record that is not a plain host on port 443 is refused`() {
        // the domain is the target's parent, so only the plain-name and port rules are in question
        fun kind(t: String, port: Int = 443) = assertFailsWith<SrvFailure>("$t:$port") {
            DnsSrv.choose(listOf(SrvRecord(1, 1, port, t)), Random(1), if ('.' in t) t.substringAfter('.') else "handcash.io")
        }.kind
        assertEquals("cloud.handcash.io", DnsSrv.choose(listOf(SrvRecord(1, 1, 443, "cloud.handcash.io")), Random(1), "handcash.io"))
        val refused = SrvFailure.Kind.REFUSED
        assertEquals(refused, kind("", 443))                       // the root: the domain says "no service"
        assertEquals(refused, kind("cloud.handcash.io", 8443))
        assertEquals(refused, kind("cloud.handcash.io", 80))
        assertEquals(refused, kind("cloud.handcash.io", 0))
        for (t in listOf("1.2.3.4", "0x7f.1", "127.1", "localhost", "host", "a.local", "a.localhost", "x.lan", "_x.example.io", "a_b.example.io",
            "-a.example.io", "a-.example.io", "a..io", ".example.io", "example.io.", "a b.io", "a/b.io", "a@b.io", "a:b.io", "[::1]",
            "a".repeat(64) + ".io", List(64) { "abcd" }.joinToString("."), "exé.io", "Cloud.example.io")) {
            assertEquals(refused, kind(t), t)
        }
        assertTrue(DnsSrv.isPlainHostName("xn--bcher-kva.example"))
        assertFalse(DnsSrv.isPlainHostName("a".repeat(250) + ".io"))
    }

    @Test
    fun `a seeded fuzz never gets past the checks wrongly nor fails any other way`() {
        val seeds = listOf(good, message(srv(), srv(prio = 20, target = name("two.handcash.io"))),
            message(srv(target = bytes(byteArrayOf(5), "cloud".toByteArray(), ptr(12 + 10 + 5)))),
            bytes(header(0x8183, 1, 0), question()))
        val rnd = Random(20261205)
        var answered = 0
        repeat(60_000) {
            val m = seeds[rnd.nextInt(seeds.size)].copyOf()
            when (rnd.nextInt(4)) {
                0 -> repeat(1 + rnd.nextInt(4)) { m[rnd.nextInt(m.size)] = rnd.nextInt(256).toByte() }
                1 -> m[rnd.nextInt(m.size)] = (m[rnd.nextInt(m.size)].toInt() xor (1 shl rnd.nextInt(8))).toByte()
                2 -> rnd.nextBytes(m)
                else -> { val at = rnd.nextInt(m.size); for (i in at until minOf(m.size, at + 6)) m[i] = 0xC0.toByte() }
            }
            val cut = if (rnd.nextInt(3) == 0) m.copyOf(rnd.nextInt(m.size + 1)) else m
            try {
                val a = DnsSrv.parse(cut, qname, id)
                answered++
                if (a is SrvAnswer.Records) {
                    assertTrue(a.records.size in 1..8)
                    for (r in a.records) {
                        assertTrue(r.target.length <= 253 && r.target.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' || it == '.' }, r.target)
                        assertTrue(r.priority in 0..0xffff && r.weight in 0..0xffff && r.port in 0..0xffff)
                    }
                }
            } catch (e: DnsFormatException) {
                // a refusal is the expected end of a damaged message
            }
        }
        assertTrue(answered > 1000, "the fuzz must also reach the accepting paths ($answered)")
    }
}
