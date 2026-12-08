// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.electrum.NetRecorder
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * A PayMail host named only by a DNS SRV record, end to end: the real client and transport, a fake of Tor's proxy, and a
 * fake DNS-over-HTTPS resolver and PayMail host on the one TLS rig. Tor's proxy cannot find `test.invalid` (socks 0x04, as for a
 * domain with no address), so the apex is "not found"; `tls.test.invalid` is the host the resolver names, and it is under it.
 */
class PayMailDnsTest {
    private val sub = "test.invalid"
    private val subName = PayMailName.parse("alice@$sub")!!
    private val selfName = PayMailName.parse("alice@$HOST")!!
    private val noName: (String) -> Int = { if (it == sub) 0x04 else 0x00 }
    private val dns = "application/dns-message"

    private fun reply(req: HostReq, vararg records: SrvRecord, rcode: Int = 0) =
        HostResp(raw = DnsTestWire.answer(req.raw, records.toList(), rcode), type = dns)

    /** The host: the SRV answer [srv] to a DNS query, the usual PayMail host for the rest. */
    private fun host(srv: (HostReq) -> HostResp = { reply(it, DnsTestWire.srv(HOST)) }, rest: (HostReq) -> HostResp = usualHost()): (HostReq) -> HostResp =
        { req -> if (req.path == "/dns-query") srv(req) else rest(req) }

    private fun problem(rig: PayMailRig, name: PayMailName = subName, client: PayMailClient = rig.client()): PayMailProblem =
        assertFailsWith<PayMailFailure> { client.offer(name, 3_000, direct = false) }.problem

    private fun paths(rig: PayMailRig) = rig.seen.map { "${it.method} ${it.path}" }

    @Test
    fun `a domain that publishes its host only in an SRV record is paid through that host`() = NetRecorder.during { rec ->
        PayMailRig(socksReplyForHost = noName, handler = host()).use { rig ->
            val client = rig.client()
            val offer = client.offer(subName, 3_000, direct = false)
            assertEquals(HOST, offer.viaDns)
            assertEquals(listOf(3_000L), offer.outputs.map { it.sats })
            assertEquals(HostUrl(HOST, "/api/tx/alice@$sub"), offer.receiveTx)
            assertEquals(listOf("POST /dns-query", "GET /.well-known/bsvalias", "POST /api/dest/alice@$sub"), paths(rig))
            // the resolver is asked RFC 8484 style: a POST of one SRV question for the service name, recursion desired
            val q = rig.seen[0]
            assertEquals("_bsvalias._tcp.$sub", DnsTestWire.nameOf(q.raw))
            assertEquals(listOf(0x01, 0x00), listOf(q.raw[2].toInt(), q.raw[3].toInt()))
            assertTrue(q.head.contains("Content-Type: application/dns-message"), q.head)
            assertTrue(q.head.contains("Accept: application/dns-message"), q.head)
            // the name, the resolver, then the host and its destination: the lookup on a credential of its own
            assertEquals(listOf(sub, HOST, HOST, HOST), rig.socks.targets.map { it.second })
            assertNotEquals(rig.credentials[0], rig.credentials[1])
            assertEquals(setOf(rig.credentials[0]), setOf(rig.credentials[0], rig.credentials[2], rig.credentials[3]))
            assertTrue(rec.lookups.isEmpty(), "names looked up here: ${rec.lookups}")
            // the signed transaction goes to the host DNS named
            assertIs<HostAnswer.Accepted>(client.submit(offer, "ab".repeat(32), "00", "beef"))
            assertEquals("POST /api/beef/alice@$sub", paths(rig).last())
        }
    }

    @Test
    fun `each way the apex fails to give a PayMail document asks DNS, and nothing else does`() {
        val cap = 2_048
        val apex = listOf(
            "404" to HostResp(status = 404, body = "<html>no</html>", type = "text/html"),
            "410" to HostResp(status = 410),
            "an html page" to HostResp(body = "<html>our site</html>", type = "text/html; charset=utf-8"),
            "not json" to HostResp(body = "hello", type = "text/plain"),
            "over the size cap" to HostResp(body = "x".repeat(cap + 1)),
        )
        for ((label, first) in apex) {
            var asked = false
            PayMailRig(handler = host(rest = { req ->
                if (req.path == "/.well-known/bsvalias" && !asked) { asked = true; first } else usualHost()(req)
            })).use { rig ->
                val offer = rig.client(maxBody = cap).offer(selfName, 3_000, false)
                assertEquals(HOST, offer.viaDns, label)
                assertEquals(listOf("GET /.well-known/bsvalias", "POST /dns-query", "GET /.well-known/bsvalias", "POST /api/dest/alice@$HOST"), paths(rig), label)
            }
        }
        // a document that is JSON but not PayMail, a server error, a host that turns Tor away, an untrusted certificate: no lookup
        for ((label, rig) in listOf(
            "json without capabilities" to PayMailRig(handler = host(rest = { HostResp(body = """{"bsvalias":"1.0"}""") })),
            "500" to PayMailRig(handler = host(rest = { HostResp(status = 500) })),
            "a good document" to PayMailRig(handler = host()),
            "no trust" to PayMailRig(trust = false, handler = host()),
        )) rig.use {
            runCatching { it.client().offer(selfName, 3_000, false) }
            assertFalse(it.seen.any { r -> r.path == "/dns-query" }, label)
        }
        PayMailRig(handler = host(rest = { HostResp(status = 403, body = "<html>x</html>", type = "text/html") })).use { rig ->
            assertFailsWith<PayMailTorRefused> { rig.client().offer(selfName, 3_000, false) }
            assertFalse(rig.seen.any { it.path == "/dns-query" })
        }
    }

    @Test
    fun `a target outside the domain, on another port, or no service is refused before it is connected to`() {
        fun refused(label: String, vararg records: SrvRecord) = PayMailRig(socksReplyForHost = noName, handler = host({ reply(it, *records) })).use { rig ->
            assertEquals(PayMailProblem.DNS_TARGET_REFUSED, problem(rig), label)
            assertEquals(listOf("POST /dns-query"), paths(rig), label)
            assertEquals(listOf(sub, HOST), rig.socks.targets.map { it.second }, "$label: only the name and the resolver were connected to")
        }
        refused("another site", DnsTestWire.srv("cdn.evil.example"))
        refused("the same suffix without a dot", DnsTestWire.srv("nottest.invalid"))
        refused("the domain as a label of another", DnsTestWire.srv("test.invalid.evil.example"))
        refused("a parent of the domain", DnsTestWire.srv("invalid"))
        refused("another port", DnsTestWire.srv(HOST, port = 8443))
        refused("port 80", DnsTestWire.srv(HOST, port = 80))
        refused("no service", DnsTestWire.srv(""))
        refused("an address", DnsTestWire.srv("10.0.0.1"))
        refused("every record is bad", DnsTestWire.srv("cdn.evil.example", priority = 5), DnsTestWire.srv(HOST, port = 8443, priority = 20))
    }

    @Test
    fun `a record outside the domain at a better priority is passed over for the valid one, every time`() {
        PayMailRig(socksReplyForHost = noName, handler = host({ reply(it, DnsTestWire.srv("cdn.evil.example", priority = 5), DnsTestWire.srv(HOST, priority = 20)) })).use { rig ->
            repeat(3) { assertEquals(HOST, rig.client().offer(subName, 3_000, false).viaDns) }
            assertFalse(rig.socks.targets.any { it.second == "cdn.evil.example" })
        }
    }

    @Test
    fun `a resolver that lies is held to the domain, and what the host then lists is held to the host`() {
        // under the domain but not the host that holds the certificate: the secure connection fails, nothing is sent to it
        PayMailRig(socksReplyForHost = noName, handler = host({ reply(it, DnsTestWire.srv("attacker.$sub")) })).use { rig ->
            assertEquals(PayMailProblem.UNREACHABLE, problem(rig))
            assertEquals(listOf(sub, HOST, "attacker.$sub"), rig.socks.targets.map { it.second })
            assertEquals(listOf("POST /dns-query"), paths(rig))
        }
        // the host's templates stay on the host named, not on the whole domain
        for (target in listOf("https://other.$sub/api/dest/{alias}", "https://$sub/api/dest/{alias}", "https://evil.example/api/dest/{alias}")) {
            val caps = standardCaps() + (PayMailCaps.P2P_DESTINATION to target)
            PayMailRig(socksReplyForHost = noName, handler = host(rest = { HostResp(body = wellKnown(caps)) })).use { rig ->
                assertEquals(PayMailProblem.BAD_TEMPLATE, problem(rig), target)
                assertFalse(rig.seen.any { it.path.startsWith("/api/") })
            }
        }
        // a resolver of another kind that hands the client a target outside the domain: held to the domain again by the client
        for (target in listOf("evil.example", "tls.other.invalid", "10.1.2.3")) PayMailRig(socksReplyForHost = noName, handler = usualHost()).use { rig ->
            val client = PayMailClient(rig.transport, Random(1), srv = { _, _, _ -> target })
            assertEquals(PayMailProblem.DNS_TARGET_REFUSED, problem(rig, client = client), target)
            assertEquals(listOf(sub), rig.socks.targets.map { it.second })
        }
    }

    @Test
    fun `the resolvers are asked in order, each on its own limits, and a failing one hands over to the next`() {
        val three = listOf(DohResolver("https://$HOST", "/r1"), DohResolver("https://$HOST", "/r2"), DohResolver("https://$HOST", "/r3"))
        val good = { req: HostReq -> reply(req, DnsTestWire.srv(HOST)) }
        fun rig(r1: (HostReq) -> HostResp, r2: (HostReq) -> HostResp, r3: (HostReq) -> HostResp = good) =
            PayMailRig(socksReplyForHost = noName, handler = { req ->
                when (req.path) { "/r1" -> r1(req); "/r2" -> r2(req); "/r3" -> r3(req); else -> usualHost()(req) }
            })
        val rest = listOf("GET /.well-known/bsvalias", "POST /api/dest/alice@$sub")

        // an error status, then the wrong media type, then the answer
        rig({ HostResp(status = 500) }, { HostResp(raw = good(it).raw, type = "application/json") }).use { rig ->
            assertEquals(HOST, rig.client(resolvers = three).offer(subName, 3_000, false).viaDns)
            assertEquals(listOf("POST /r1", "POST /r2", "POST /r3") + rest, paths(rig))
        }
        // a wrong id, then a truncated answer, then SERVFAIL, then nothing left
        rig({ req -> HostResp(raw = good(req).raw!!.also { it[1] = (it[1].toInt() xor 1).toByte() }, type = dns) },
            { req -> HostResp(raw = good(req).raw!!.copyOf(20), type = dns) },
            { req -> reply(req, rcode = 2) }).use { rig ->
            assertEquals(PayMailProblem.DNS_LOOKUP_FAILED, problem(rig, client = rig.client(resolvers = three)))
            assertEquals(listOf("POST /r1", "POST /r2", "POST /r3"), paths(rig))
        }
        // a resolver that says there is no record ends the lookup: the others are not told the name
        for (code in listOf(3, 0)) rig({ req -> reply(req, rcode = code) }, good).use { rig ->
            assertEquals(PayMailProblem.NOT_PAYMAIL, problem(rig, client = rig.client(resolvers = three)))
            assertEquals(listOf("POST /r1"), paths(rig))
        }
        // too slow, then over its size cap, then the answer
        rig({ HostResp(raw = good(it).raw, type = dns, delayMs = 1_500) }, { HostResp(raw = ByteArray(6_000), type = dns) }).use { rig ->
            val started = System.nanoTime()
            assertEquals(HOST, rig.client(requestMs = 700, resolvers = three).offer(subName, 3_000, false).viaDns)
            assertTrue((System.nanoTime() - started) / 1_000_000 < 8_000)
            assertEquals(listOf("POST /r1", "POST /r2", "POST /r3") + rest, paths(rig))
        }
        // a record from the second resolver for another name than asked is refused as a format error: the third decides
        rig({ req -> reply(req, DnsTestWire.srv(HOST)).let { r -> HostResp(raw = r.raw!!.also { it[12 + 1] = 'X'.code.toByte() }, type = dns) } }, good).use { rig ->
            assertEquals(HOST, rig.client(resolvers = three).offer(subName, 3_000, false).viaDns)
            assertEquals(listOf("POST /r1", "POST /r2"), paths(rig).take(2))
        }
    }

    @Test
    fun `Cloudflare failing hands over to a Quad9 reply that states no length`() {
        val two = listOf(DohResolver("https://$HOST", "/cloudflare"), DohResolver("https://$HOST", "/quad9"))
        fun rig(second: (HostReq) -> HostResp) = PayMailRig(socksReplyForHost = noName, handler = { req ->
            when (req.path) {
                "/cloudflare" -> reply(req, rcode = 2)
                "/quad9" -> second(req)
                else -> usualHost()(req)
            }
        })
        rig { req -> HostResp(raw = reply(req, DnsTestWire.srv(HOST)).raw, type = dns, noLength = true) }.use { rig ->
            assertEquals(HOST, rig.client(resolvers = two).offer(subName, 3_000, false).viaDns)
            assertEquals(listOf("POST /cloudflare", "POST /quad9"), paths(rig).take(2))
        }
        // over the answer cap, or cut short (the DNS message is checked whole): refused, so the lookup fails
        rig { req -> HostResp(raw = ByteArray(6_000), type = dns, noLength = true) }.use { rig ->
            assertEquals(PayMailProblem.DNS_LOOKUP_FAILED, problem(rig, client = rig.client(resolvers = two)))
        }
        rig { req -> HostResp(raw = reply(req, DnsTestWire.srv(HOST)).raw!!.copyOf(40), type = dns, noLength = true) }.use { rig ->
            assertEquals(PayMailProblem.DNS_LOOKUP_FAILED, problem(rig, client = rig.client(resolvers = two)))
        }
    }

    @Test
    fun `nothing is cached, and no name is logged`() {
        val log = java.util.Collections.synchronizedList(ArrayList<String>())
        PayMailRig(socksReplyForHost = noName, log = { log.add(it) }, handler = host()).use { rig ->
            val client = rig.client()
            repeat(2) { client.offer(subName, 3_000, false) }
            assertEquals(2, rig.seen.count { it.path == "/dns-query" })
            assertTrue(log.isNotEmpty())
            for (line in log) assertFalse(listOf(sub, HOST, "bsvalias", "alice", "dns-query").any { it in line }, line)
        }
    }

    @Test
    fun `the built-in resolvers are Cloudflare, then Quad9, over https, all asked through Tor`() = NetRecorder.during { rec ->
        assertEquals(listOf("https://cloudflare-dns.com", "https://dns.quad9.net"), DohSrvResolver.BUILT_IN.map { it.origin })
        assertTrue(DohSrvResolver.BUILT_IN.all { it.path == "/dns-query" })
        PayMailRig(socksReplyForHost = noName, handler = host()).use { rig ->
            val client = PayMailClient(rig.transport, Random(3), srv = DohSrvResolver(rig.transport, Random(4)))
            // the fake relays every name to its one TLS host: no name here can pass for these, so both fail, in order
            assertEquals(PayMailProblem.DNS_LOOKUP_FAILED, problem(rig, client = client))
            assertEquals(listOf(sub to 443, "cloudflare-dns.com" to 443, "dns.quad9.net" to 443), rig.socks.targets.map { it.second to it.third })
            assertTrue(rec.lookups.isEmpty(), "names looked up here: ${rec.lookups}")
        }
    }

    @Test
    fun `with Tor down or only the clearnet allowance on, no lookup is made and no connection`() = NetRecorder.during { rec ->
        val clearnet = Transport.Allowances(clearnetHeaders = true, clearnetLinking = true)
        for (allowances in listOf(Transport.Allowances(), clearnet)) {
            val down = Transport(tor = { null }, allowances = { allowances }, trustManagers = null, gate = NetworkGate.OPEN)
            val kind = assertFailsWith<SrvFailure> { DohSrvResolver(down, Random(1)).lookup("handcash.io", "c") { 10_000 } }.kind
            assertEquals(SrvFailure.Kind.NEEDS_TOR, kind)
        }
        assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty(), "${rec.connects} ${rec.lookups}")
    }

    @Test
    fun `what a failed lookup says is plain, whatever the resolver said`() {
        fun say(kind: SrvFailure.Kind): Exception = PayMailRig(socksReplyForHost = noName, handler = usualHost()).use { rig ->
            val client = PayMailClient(rig.transport, Random(1), srv = { _, _, _ -> throw SrvFailure(kind) })
            assertFailsWith<Exception> { client.offer(subName, 3_000, false) }
        }
        assertEquals(PayMailProblem.DNS_NEEDS_TOR, (say(SrvFailure.Kind.NEEDS_TOR) as PayMailFailure).problem)
        assertEquals(PayMailProblem.DNS_LOOKUP_FAILED, (say(SrvFailure.Kind.FAILED) as PayMailFailure).problem)
        assertEquals(PayMailProblem.DNS_TARGET_REFUSED, (say(SrvFailure.Kind.REFUSED) as PayMailFailure).problem)
        assertEquals(PayMailProblem.NOT_PAYMAIL, (say(SrvFailure.Kind.NO_RECORD) as PayMailFailure).problem)
    }

    @Test
    fun `a domain too long for its service name, or any odd shape, never crashes the lookup`() {
        val long = "a".repeat(63) + "." + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(45) + ".io"
        assertEquals(240, long.length)
        PayMailRig(socksReply = 0x04, handler = usualHost()).use { rig ->
            val lengths = listOf(238, 239, 240, 253)
            for (n in lengths) {
                // labels of 63 characters, the last one trimmed to make [n] in all
                val labels = ArrayList<String>()
                var left = n
                while (left > 0) { val l = minOf(63, left); labels.add("a".repeat(l)); left -= l + 1 }
                val domain = labels.joinToString(".").take(n).trimEnd('.')
                val name = PayMailName.parse("a@$domain") ?: continue
                val p = assertFailsWith<PayMailFailure>("$n") { rig.client().offer(name, 3_000, false) }.problem
                assertEquals(PayMailProblem.DNS_LOOKUP_FAILED, p, "$n")
            }
            val name = PayMailName.parse("a@$long")!!
            assertEquals(PayMailProblem.DNS_LOOKUP_FAILED, assertFailsWith<PayMailFailure> { rig.client().offer(name, 3_000, false) }.problem)
            // whatever shape of domain a name carries, only a PayMailFailure comes out
            val rnd = Random(77)
            var tried = 0
            repeat(400) {
                val domain = (0..rnd.nextInt(8)).joinToString(".") { "x".repeat(1 + rnd.nextInt(70)).map { c -> if (rnd.nextInt(9) == 0) '-' else c }.joinToString("") }
                val n = PayMailName.parse("a@$domain") ?: return@repeat
                tried++
                try { rig.client().offer(n, 3_000, false) } catch (e: PayMailFailure) { /* the only way out */ }
            }
            assertTrue(tried > 50, "$tried")
        }
        // anything the lookup throws is a failed lookup, never a crash
        PayMailRig(socksReplyForHost = noName, handler = usualHost()).use { rig ->
            val client = PayMailClient(rig.transport, Random(1), srv = { _, _, _ -> throw IllegalArgumentException("boom") })
            assertEquals(PayMailProblem.DNS_LOOKUP_FAILED, problem(rig, client = client))
        }
    }

    @Test
    fun `Tor lost between the check and the send leaves nothing sent`() = NetRecorder.during { rec ->
        val calls = java.util.concurrent.atomic.AtomicInteger()
        // Tor is up when the resolver checks, and gone when the request is decided: the clearnet allowance is on, as in the mode that connects without Tor
        val flipping = Transport(
            tor = { if (calls.getAndIncrement() == 0) io.github.rexstarbsv.simplysats.core.TorProxy(1, "x") else null },
            allowances = { Transport.Allowances(clearnetHeaders = true, clearnetLinking = true) }, trustManagers = null, gate = NetworkGate.OPEN,
        )
        val resolver = DohSrvResolver(flipping, Random(1), listOf(DohResolver("https://cloudflare-dns.com")))
        assertEquals(SrvFailure.Kind.NEEDS_TOR, assertFailsWith<SrvFailure> { resolver.lookup("handcash.io", "c") { 10_000 } }.kind)
        assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty(), "${rec.connects} ${rec.lookups}")
    }

    @Test
    fun `a payment asked without Tor this once makes no lookup and never says to turn Tor on`() {
        for ((label, answer, expected) in listOf(
            Triple("an html page", io.github.rexstarbsv.simplysats.core.Http.Response(200, mapOf("content-type" to listOf("text/html")), "<html>home</html>".toByteArray()), PayMailProblem.NOT_PAYMAIL),
            Triple("a 404", io.github.rexstarbsv.simplysats.core.Http.Response(404, emptyMap(), ByteArray(0)), PayMailProblem.NOT_PAYMAIL),
            Triple("not json", io.github.rexstarbsv.simplysats.core.Http.Response(200, mapOf("content-type" to listOf("text/plain")), "hello".toByteArray()), PayMailProblem.NOT_PAYMAIL),
        )) {
            val sent = ArrayList<Pair<String, Boolean>>()
            val transport = object : Transport(tor = { io.github.rexstarbsv.simplysats.core.TorProxy(1, "x") }, gate = NetworkGate.OPEN) {
                override fun send(
                    kind: io.github.rexstarbsv.simplysats.core.EgressPolicy.TrafficKind, route: io.github.rexstarbsv.simplysats.core.Route,
                    method: String, path: String, headers: Map<String, String>, body: ByteArray?, limits: io.github.rexstarbsv.simplysats.core.Http.Limits,
                    identity: String, directOnce: Boolean, exchangeDeadlineMs: Long, torOnly: Boolean,
                ): io.github.rexstarbsv.simplysats.core.Http.Response {
                    sent.add(path to directOnce)
                    return answer
                }
            }
            val client = PayMailClient(transport, Random(1), srv = { _, _, _ -> throw AssertionError("no lookup for a direct payment") })
            assertEquals(expected, assertFailsWith<PayMailFailure>(label) { client.offer(selfName, 3_000, direct = true) }.problem, label)
            assertEquals(listOf("/.well-known/bsvalias" to true), sent, label)
        }
    }
}
