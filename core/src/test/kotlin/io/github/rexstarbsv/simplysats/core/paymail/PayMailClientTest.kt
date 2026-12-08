// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import io.github.rexstarbsv.simplysats.core.electrum.NetRecorder
import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The PayMail client over the real transport, against a fake host behind the test TLS certificate and a fake of the Tor
 * proxy: discovery, the P2P destination, the host's lies, redirects, caps, a host that turns Tor away, and the hand-over of
 * the signed transaction.
 */
class PayMailClientTest {
    private val name = PayMailName.parse("alice@$HOST")!!
    private val txid = "ab".repeat(32)

    private fun problem(block: () -> Unit): PayMailProblem = assertFailsWith<PayMailFailure> { block() }.problem

    private fun offerProblem(rig: PayMailRig, sats: Long = 3_000, client: PayMailClient = rig.client()): PayMailProblem =
        problem { client.offer(name, sats, direct = false) }

    @Test
    fun `discovery and the destination go over Tor on one credential of their own, to the host named`() = NetRecorder.during { rec ->
        PayMailRig(handler = usualHost { destinationBody(P2PKH_SCRIPT to 1_000, P2PKH_SCRIPT to it - 1_000) }).use { rig ->
            val offer = rig.client().offer(name, 3_000, direct = false)
            assertEquals(listOf(1_000L, 2_000L), offer.outputs.map { it.sats })
            assertTrue(offer.outputs.all { it.isAddress })
            assertEquals("ref1", offer.reference)
            assertNotNull(offer.receiveTx)
            assertNotNull(offer.receiveBeef)
            assertEquals(HostUrl(HOST, "/api/beef/alice@$HOST"), offer.receiveBeef)

            assertEquals(listOf("GET /.well-known/bsvalias", "POST /api/dest/alice@$HOST"), rig.seen.map { "${it.method} ${it.path}" })
            assertEquals(3_000L, rig.seen[1].json["satoshis"])
            assertEquals(setOf("satoshis"), rig.seen[1].json.keys)
            // one circuit for the payment, a credential of the PayMail kind and no other
            assertEquals(2, rig.credentials.size)
            assertEquals(1, rig.credentials.toSet().size)
            assertTrue(rig.credentials.first().matches(Regex("paymail:[0-9a-f]{16}")), rig.credentials.toString())
            assertEquals(listOf(Triple(3, HOST, 443), Triple(3, HOST, 443)), rig.socks.targets.toList())
            // only the proxy is connected to, and no name is looked up here
            // (the test's own relay from the proxy to the fake host is the one other connection)
            assertEquals(setOf("127.0.0.1:${rig.socks.server.port}"), rec.connects.toSet() - "127.0.0.1:${rig.host.port}")
            assertTrue(rec.lookups.isEmpty(), "names looked up here: ${rec.lookups}")
        }
    }

    @Test
    fun `two payments never share a credential`() {
        PayMailRig(handler = usualHost()).use { rig ->
            val client = rig.client()
            val a = client.offer(name, 3_000, false)
            val b = client.offer(name, 3_000, false)
            assertTrue(a.circuit != b.circuit)
            assertEquals(4, rig.credentials.size)
            assertEquals(2, rig.credentials.toSet().size)
        }
    }

    @Test
    fun `the host's outputs are held to the rules`() {
        fun lie(body: (Long) -> String) = PayMailRig(handler = usualHost(body)).use { offerProblem(it) }
        assertEquals(PayMailProblem.WRONG_SUM, lie { destinationBody(P2PKH_SCRIPT to it + 1) })
        assertEquals(PayMailProblem.WRONG_SUM, lie { destinationBody(P2PKH_SCRIPT to it - 1) })
        assertEquals(PayMailProblem.WRONG_SUM, lie { destinationBody(P2PKH_SCRIPT to 1_000, P2PKH_SCRIPT to 1_000) })
        assertEquals(PayMailProblem.DUST_OUTPUT, lie { destinationBody(P2PKH_SCRIPT to 545, P2PKH_SCRIPT to it - 545) })
        assertEquals(PayMailProblem.TOO_MANY_OUTPUTS, lie { destinationBody(*(1..11).map { _ -> P2PKH_SCRIPT to it / 11 }.toTypedArray()) })
        assertEquals(PayMailProblem.BAD_ANSWER, lie { destinationBody(P2PKH_SCRIPT to it, reference = "") })
        assertEquals(PayMailProblem.BAD_ANSWER, lie { """{"outputs":[],"reference":"r"}""" })
        assertEquals(PayMailProblem.NOT_PAYMAIL, lie { "not json" })
        assertEquals(PayMailProblem.NOT_PAYMAIL, lie { "[1,2]" })
        // ten outputs of a fair size are fine
        PayMailRig(handler = usualHost { destinationBody(*(1..10).map { _ -> P2PKH_SCRIPT to it / 10 }.toTypedArray()) }).use {
            assertEquals(10, it.client().offer(name, 10_000, false).outputs.size)
        }
    }

    @Test
    fun `an output that is not a plain address lock is passed on, marked, for its own confirm`() {
        PayMailRig(handler = usualHost { destinationBody("6a0b68656c6c6f20776f726c64" to it) }).use { rig ->
            val offer = rig.client().offer(name, 3_000, false)
            assertFalse(offer.outputs.single().isAddress)
        }
    }

    @Test
    fun `a host that lists no destination at all is refused, however else it answers`() {
        val older = linkedMapOf("759684b1a19a" to "https://$HOST/pki/{alias}@{domain.tld}",
            PayMailCaps.P2P_RECEIVE_TX to "https://$HOST/api/tx/{alias}@{domain.tld}")
        PayMailRig { HostResp(body = wellKnown(older)) }.use { rig ->
            assertEquals(PayMailProblem.NO_P2P_DESTINATION, offerProblem(rig))
            assertEquals(1, rig.seen.size, "nothing was asked beyond the capability list")
        }
        PayMailRig { HostResp(body = wellKnown(emptyMap())) }.use { assertEquals(PayMailProblem.NO_P2P_DESTINATION, offerProblem(it)) }
        PayMailRig { HostResp(body = wellKnown(mapOf(PayMailCaps.P2P_DESTINATION to "https://$HOST/d/{alias}"))) }.use {
            assertEquals(PayMailProblem.NO_RECEIVE_ROUTE, offerProblem(it))
        }
        PayMailRig { HostResp(body = """{"bsvalias":"1.0"}""") }.use { assertEquals(PayMailProblem.NOT_PAYMAIL, offerProblem(it)) }
        PayMailRig { HostResp(body = """{"capabilities":{"${PayMailCaps.P2P_DESTINATION}":true}}""") }
            .use { assertEquals(PayMailProblem.BAD_TEMPLATE, offerProblem(it)) }
    }

    @Test
    fun `a template that leaves the host or the https scheme is refused before any request to it`() {
        for ((label, dest) in listOf(
            "another host" to "https://evil.test.invalid/api/dest/{alias}@{domain.tld}",
            "plain http" to "http://$HOST/api/dest/{alias}@{domain.tld}",
            "a look-alike suffix" to "https://x$HOST/api/dest/{alias}",
            "another port" to "https://$HOST:8443/api/dest/{alias}",
            "a user name" to "https://u:p@$HOST/api/dest/{alias}",
            "a left-over placeholder" to "https://$HOST/api/dest/{alias}/{x}",
        )) {
            PayMailRig { HostResp(body = wellKnown(standardCaps() + (PayMailCaps.P2P_DESTINATION to dest))) }.use { rig ->
                assertEquals(PayMailProblem.BAD_TEMPLATE, offerProblem(rig), label)
                assertEquals(1, rig.seen.size, label)
                assertEquals(1, rig.socks.targets.size, "$label: nothing else was connected to")
            }
        }
        // the same for a receive route: it is checked before the destination is even asked for
        PayMailRig { HostResp(body = wellKnown(standardCaps() + (PayMailCaps.P2P_RECEIVE_BEEF to "https://evil.test.invalid/b"))) }.use { rig ->
            assertEquals(PayMailProblem.BAD_TEMPLATE, offerProblem(rig))
            assertEquals(1, rig.seen.size)
        }
        PayMailRig { HostResp(body = wellKnown(standardCaps() + (PayMailCaps.P2P_RECEIVE_TX to "http://$HOST/t"))) }.use { rig ->
            assertEquals(PayMailProblem.BAD_TEMPLATE, offerProblem(rig))
        }
    }

    @Test
    fun `a domain with no PayMail document asks the resolver, never the system, and a resolver with nothing to say fails plainly`() = NetRecorder.during { rec ->
        // the proxy cannot resolve any name: the domain is not found, and neither is the resolver
        PayMailRig(socksReply = 0x04, handler = usualHost()).use { rig ->
            assertEquals(PayMailProblem.DNS_LOOKUP_FAILED, offerProblem(rig))
            assertTrue(rig.seen.isEmpty())
            assertEquals(listOf(Triple(3, HOST, 443), Triple(3, HOST, 443)), rig.socks.targets.toList(), "the name, then the resolver")
        }
        // the name answers but has no well-known file, and the resolver answers nothing useful
        PayMailRig { HostResp(status = 404, body = "<html>no</html>", type = "text/html") }.use { rig ->
            assertEquals(PayMailProblem.DNS_LOOKUP_FAILED, offerProblem(rig))
            assertEquals(listOf("GET /.well-known/bsvalias", "POST /dns-query"), rig.seen.map { "${it.method} ${it.path}" })
        }
        assertTrue(rec.lookups.isEmpty(), "names looked up here: ${rec.lookups}")
    }

    @Test
    fun `redirects go to the same host over https, at most three, never as another kind of request`() {
        val wk = "/.well-known/bsvalias"
        // a loop: the first answer and three followed, then it stops
        PayMailRig { HostResp(status = 302, location = wk) }.use { rig ->
            assertEquals(PayMailProblem.TOO_MANY_REDIRECTS, offerProblem(rig))
            assertEquals(4, rig.seen.size)
        }
        // three redirects are fine
        var n = 0
        PayMailRig { req ->
            if (req.path.startsWith("/api/dest/")) usualHost()(req)
            else if (++n <= 3) HostResp(status = 301, location = if (n == 1) "/hop1" else "https://$HOST/hop$n")
            else HostResp(body = wellKnown(standardCaps()))
        }.use { rig ->
            assertEquals(1, rig.client().offer(name, 3_000, false).outputs.size)
            assertEquals(listOf("/.well-known/bsvalias", "/hop1", "/hop2", "/hop3"), rig.seen.take(4).map { it.path })
        }
        for ((label, location) in listOf(
            "another host" to "https://evil.test.invalid/x",
            "plain http" to "http://$HOST/x",
            "no scheme, another host" to "//evil.test.invalid/x",
            "a user name" to "https://u@$HOST/x",
            "another port" to "https://$HOST:8443/x",
            "a sibling subdomain" to "https://www.$HOST/x",
        )) {
            PayMailRig { HostResp(status = 302, location = location) }.use { rig ->
                assertEquals(PayMailProblem.BAD_REDIRECT, offerProblem(rig), label)
                assertEquals(1, rig.seen.size, label)
                assertEquals(1, rig.socks.targets.size, "$label: no connection was made to another host")
            }
        }
        // a redirect with no Location at all
        PayMailRig { HostResp(status = 302) }.use { assertEquals(PayMailProblem.BAD_REDIRECT, offerProblem(it)) }
    }

    @Test
    fun `a POST is repeated only for a redirect that keeps the method`() {
        for (status in listOf(301, 302, 303)) {
            PayMailRig { req -> if (req.method == "GET") HostResp(body = wellKnown(standardCaps())) else HostResp(status = status, location = "/elsewhere") }.use { rig ->
                assertEquals(PayMailProblem.BAD_REDIRECT, offerProblem(rig), "$status")
                assertEquals(listOf("GET", "POST"), rig.seen.map { it.method }, "$status: the payment request was not sent again")
            }
        }
        PayMailRig { req ->
            when {
                req.method == "GET" -> HostResp(body = wellKnown(standardCaps()))
                req.path.startsWith("/api/dest/") -> HostResp(status = 307, location = "/moved/dest")
                else -> HostResp(body = destinationBody(P2PKH_SCRIPT to 3_000))
            }
        }.use { rig ->
            rig.client().offer(name, 3_000, false)
            val posts = rig.seen.filter { it.method == "POST" }
            assertEquals(listOf("/api/dest/alice@$HOST", "/moved/dest"), posts.map { it.path })
            assertEquals(posts[0].body, posts[1].body)
        }
    }

    @Test
    fun `an answer over the byte cap is dropped, whether it is the body or the headers`() {
        // a document over the cap at the domain's own address is a case for the DNS lookup, which fails here (its answer is over the cap too)
        PayMailRig(handler = { HostResp(body = "x".repeat(5_000)) }).use { rig ->
            assertEquals(PayMailProblem.DNS_LOOKUP_FAILED, offerProblem(rig, client = rig.client(maxBody = 2_048)))
        }
        PayMailRig(handler = { HostResp(body = wellKnown(standardCaps()), extraHeader = "X-Pad: " + "a".repeat(20_000)) }).use { rig ->
            assertEquals(PayMailProblem.DNS_LOOKUP_FAILED, offerProblem(rig))
        }
        PayMailRig(handler = usualHost { destinationBody(P2PKH_SCRIPT to it, reference = "r") + " ".repeat(9_000) }).use { rig ->
            assertEquals(PayMailProblem.TOO_BIG, offerProblem(rig, client = rig.client(maxBody = 8_000)))
        }
    }

    @Test
    fun `a slow answer is cut at the time cap, and so is a conversation that adds up to too much`() {
        PayMailRig(handler = { HostResp(delayMs = 2_000, body = wellKnown(standardCaps())) }).use { rig ->
            val started = System.nanoTime()
            assertEquals(PayMailProblem.TOO_SLOW, offerProblem(rig, client = rig.client(requestMs = 300)))
            assertTrue((System.nanoTime() - started) / 1_000_000 < 1_900, "the exchange was cut, not waited out")
        }
        // the whole conversation has a budget too: the clock jumps after discovery
        PayMailRig(handler = usualHost()).use { rig ->
            val client = rig.client(totalMs = 1_000, nanoTime = { 2_000_000_000L * rig.seen.size })
            assertEquals(PayMailProblem.TOO_SLOW, offerProblem(rig, client = client))
            assertEquals(1, rig.seen.size, "the destination was never asked for")
        }
    }

    @Test
    fun `a host that does not answer, or answers with an error, is not paid`() {
        PayMailRig { HostResp(hangUp = true) }.use { assertEquals(PayMailProblem.BAD_ANSWER, offerProblem(it)) }
        PayMailRig { HostResp(status = 500) }.use { assertEquals(PayMailProblem.NOT_PAYMAIL, offerProblem(it)) }
        PayMailRig { req -> if (req.method == "GET") HostResp(body = wellKnown(standardCaps())) else HostResp(status = 422, body = "no") }.use {
            assertEquals(PayMailProblem.HOST_DECLINED, offerProblem(it))
        }
        PayMailRig { req -> if (req.method == "GET") HostResp(body = wellKnown(standardCaps())) else HostResp(status = 503) }.use {
            assertEquals(PayMailProblem.UNREACHABLE, offerProblem(it))
        }
    }

    @Test
    fun `TLS is verified against the trust anchors, so a certificate the platform does not trust is refused`() {
        PayMailRig(trust = false, handler = usualHost()).use { rig ->
            assertEquals(PayMailProblem.UNREACHABLE, offerProblem(rig))
            assertTrue(rig.seen.isEmpty(), "no request was sent over a connection that was not verified")
        }
    }

    @Test
    fun `a host that turns Tor away is told apart, and asked without Tor only when the caller says so`() = NetRecorder.during { rec ->
        val blocks = listOf<Pair<String, PayMailRig>>(
            "connection refused" to PayMailRig(socksReply = 0x05, handler = usualHost()),
            "not allowed by the exit" to PayMailRig(socksReply = 0x02, handler = usualHost()),
            "a block page, 403" to PayMailRig { HostResp(status = 403, body = "<html>blocked</html>", type = "text/html") },
            "a block page, 451" to PayMailRig { HostResp(status = 451, body = "<html>blocked</html>", type = "text/html") },
            "a refused destination request" to PayMailRig { req -> if (req.method == "GET") HostResp(body = wellKnown(standardCaps())) else HostResp(status = 403, type = "text/html") },
        )
        for ((label, rig) in blocks) rig.use {
            assertFailsWith<PayMailTorRefused>(label) { it.client().offer(name, 3_000, direct = false) }
            assertTrue(it.credentials.isNotEmpty(), "$label: it was asked over the proxy, with a credential")
        }
        assertTrue(rec.lookups.isEmpty(), "no direct attempt, no name looked up: ${rec.lookups}")
        assertEquals(setOf(true), rec.connects.map { it.startsWith("127.0.0.1:") }.toSet())
    }

    @Test
    fun `a site that is not a PayMail host is not reported as turning Tor away`() {
        fun noSrv(req: HostReq) = HostResp(raw = DnsTestWire.answer(req.raw, emptyList(), rcode = 3), type = "application/dns-message")
        for ((label, page) in listOf("html 200" to HostResp(body = "<html>app shell</html>", type = "text/html; charset=utf-8"),
            "plain text 200" to HostResp(body = "hello", type = "text/plain"))) {
            PayMailRig { req -> if (req.method == "POST" && req.path == "/dns-query") noSrv(req) else page }.use {
                assertEquals(PayMailProblem.NOT_PAYMAIL, offerProblem(it), label)
                assertTrue(it.seen.any { r -> r.path == "/dns-query" }, "$label: the SRV lookup was made")
            }
        }
        PayMailRig { HostResp(status = 503, body = "<html>wait</html>", type = "text/html") }.use {
            assertEquals(PayMailProblem.UNREACHABLE, offerProblem(it), "503")
        }
        PayMailRig { req -> if (req.method == "GET") HostResp(body = wellKnown(standardCaps()), type = "text/html") else HostResp(body = destinationBody(P2PKH_SCRIPT to 3_000)) }.use {
            assertEquals(3_000L, it.client().offer(name, 3_000, false).outputs.single().sats, "a real document served as html is read")
        }
    }

    @Test
    fun `the direct route is taken for one payment and only when asked, and it never uses the proxy`() {
        PayMailRig(handler = usualHost()).use { rig ->
            NetRecorder.during { rec ->
                // direct: the proxy is not used, the phone looks the name up itself (refused by the recorder here)
                assertEquals(PayMailProblem.UNREACHABLE, problem { rig.client().offer(name, 3_000, direct = true) })
                assertEquals(setOf(HOST), rec.lookups.toSet())
                assertTrue(rig.socks.credentials.isEmpty() && rig.socks.targets.isEmpty())
                assertTrue(rig.seen.isEmpty())
            }
            // the next payment is over Tor again
            rig.client().offer(name, 3_000, direct = false)
            assertEquals(2, rig.credentials.size)
        }
    }

    @Test
    fun `with Tor down and no direct switch, nothing is sent and nothing is looked up`() = NetRecorder.during { rec ->
        PayMailRig(handler = usualHost()).use { rig ->
            val down = PayMailClient(Transport(tor = { null }, trustManagers = null, gate = NetworkGate.OPEN), java.util.Random(1))
            assertEquals(PayMailProblem.NO_ROUTE, problem { down.offer(name, 3_000, direct = false) })
            assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty(), "${rec.connects} ${rec.lookups}")
        }
    }

    // ── handing the signed transaction to the host ───────────────────────────────────────────

    private fun hostWith(onSubmit: (HostReq) -> HostResp) = PayMailRig { req ->
        when {
            req.path == "/.well-known/bsvalias" -> HostResp(body = wellKnown(standardCaps()))
            req.path.startsWith("/api/dest/") -> HostResp(body = destinationBody(P2PKH_SCRIPT to (req.json["satoshis"] as Long)))
            else -> onSubmit(req)
        }
    }

    private fun submitted(rig: PayMailRig, beef: String? = "beefhex") =
        rig.client().let { c -> c.submit(c.offer(name, 3_000, false), txid, "rawhex", beef) }

    @Test
    fun `the BEEF route is used when the host lists one and a BEEF was built, and carries no sender`() {
        hostWith { HostResp(body = """{"txid":"$txid"}""") }.use { rig ->
            assertEquals(HostAnswer.Accepted(txid), submitted(rig), "the txid the host named is kept")
            val posts = rig.seen.filter { it.path.startsWith("/api/beef/") }
            assertEquals(1, posts.size)
            assertEquals(0, rig.seen.count { it.path.startsWith("/api/tx/") })
            val body = posts.single().json
            assertEquals(linkedSetOf("beef", "metadata", "reference"), body.keys)
            assertEquals("beefhex", body["beef"])
            assertEquals("ref1", body["reference"])
            assertEquals(emptyMap<String, Any?>(), body["metadata"])
            // the same circuit as the destination request
            assertEquals(1, rig.credentials.toSet().size)
            assertEquals("/api/beef/alice@$HOST", posts.single().path)
        }
    }

    @Test
    fun `a BEEF the host refuses falls back to the raw route`() {
        hostWith { req -> if (req.path.startsWith("/api/beef/")) HostResp(status = 422, body = """{"message":"no beef here"}""") else HostResp() }.use { rig ->
            assertEquals(HostAnswer.Accepted(), submitted(rig))
            assertEquals(listOf("/api/beef/alice@$HOST", "/api/tx/alice@$HOST"), rig.seen.filter { it.method == "POST" && !it.path.startsWith("/api/dest") }.map { it.path })
            val raw = rig.seen.last().json
            assertEquals(linkedSetOf("hex", "metadata", "reference"), raw.keys)
            assertEquals("rawhex", raw["hex"])
        }
    }

    @Test
    fun `with no BEEF built, or no BEEF route, the raw route is used`() {
        hostWith { HostResp() }.use { rig ->
            assertEquals(HostAnswer.Accepted(), submitted(rig, beef = null))
            assertEquals(0, rig.seen.count { it.path.startsWith("/api/beef/") })
            assertEquals(1, rig.seen.count { it.path.startsWith("/api/tx/") })
        }
        val noBeef = standardCaps().filterKeys { it != PayMailCaps.P2P_RECEIVE_BEEF }
        PayMailRig { req ->
            when {
                req.path == "/.well-known/bsvalias" -> HostResp(body = wellKnown(noBeef))
                req.path.startsWith("/api/dest/") -> HostResp(body = destinationBody(P2PKH_SCRIPT to 3_000))
                else -> HostResp()
            }
        }.use { rig ->
            assertEquals(HostAnswer.Accepted(), submitted(rig))
            assertEquals(0, rig.seen.count { it.path.startsWith("/api/beef/") })
        }
        // only a BEEF route, and no BEEF: nothing can be handed over, and nothing is sent
        val onlyBeef = standardCaps().filterKeys { it != PayMailCaps.P2P_RECEIVE_TX }
        PayMailRig { req ->
            when {
                req.path == "/.well-known/bsvalias" -> HostResp(body = wellKnown(onlyBeef))
                req.path.startsWith("/api/dest/") -> HostResp(body = destinationBody(P2PKH_SCRIPT to 3_000))
                else -> HostResp()
            }
        }.use { rig ->
            assertEquals(HostAnswer.Lost(false), submitted(rig, beef = null))
            assertEquals(2, rig.seen.size)
        }
    }

    @Test
    fun `a clear rejection is its words on one line, and a lost answer is not a rejection`() {
        hostWith { HostResp(status = 400, body = """{"message":"bad\nreference\u0007 é"}""") }.use { rig ->
            val r = assertIs<HostAnswer.Rejected>(submitted(rig, beef = null))
            assertEquals("bad reference ?", r.said)
        }
        hostWith { HostResp(status = 409, body = "already paid") }.use { assertIs<HostAnswer.Rejected>(submitted(it, beef = null)) }
        hostWith { HostResp(status = 404) }.use { assertIs<HostAnswer.Rejected>(submitted(it, beef = null)) }
        // not judgements: a server fault, "not now", a redirect nobody may follow, a reply about another transaction, silence
        for (r in listOf(HostResp(status = 500), HostResp(status = 502), HostResp(status = 429), HostResp(status = 408), HostResp(status = 302),
            HostResp(body = """{"txid":"${"cd".repeat(32)}"}"""), HostResp(hangUp = true))) {
            hostWith { r }.use { rig ->
                assertEquals(HostAnswer.Lost(true), submitted(rig, beef = null), "${r.status} ${r.hangUp}")
            }
        }
        hostWith { HostResp(delayMs = 2_000) }.use { rig ->
            val c = rig.client(requestMs = 300)
            assertEquals(HostAnswer.Lost(true), c.submit(c.offer(name, 3_000, false), txid, "rawhex", null))
        }
        for ((ok, named) in listOf(HostResp(body = "{}") to null, HostResp(status = 201, body = "garbage") to null,
            HostResp(body = """{"txid":"${txid.uppercase()}"}""") to txid)) {
            hostWith { ok }.use { assertEquals(HostAnswer.Accepted(named), submitted(it, beef = null)) }
        }
    }

    @Test
    fun `a host that refused a request has the bytes, so a later request that never reaches it is a lost answer the host may hold`() {
        // BEEF refused, then the raw route cannot be reached
        var rigRef: PayMailRig? = null
        hostWith { req -> if (req.path.startsWith("/api/beef/")) { rigRef!!.socks.server.close(); HostResp(status = 400, body = """{"message":"no"}""") } else HostResp() }.use { rig ->
            rigRef = rig
            assertEquals(HostAnswer.Lost(true), submitted(rig))
        }
        // a note asked for, then the retry cannot be reached
        hostWith { req -> rigRef!!.socks.server.close(); HostResp(status = 400, body = """{"message":"A note is required"}""") }.use { rig ->
            rigRef = rig
            assertEquals(HostAnswer.Lost(true), submitted(rig, beef = null))
        }
    }

    @Test
    fun `a hand-over redirected to a second hop that cannot be reached is a lost answer the host may hold`() {
        var rigRef: PayMailRig? = null
        hostWith { req -> if (req.path.startsWith("/api/beef/")) { rigRef!!.socks.server.close(); HostResp(status = 307, location = "/api/again") } else HostResp() }.use { rig ->
            rigRef = rig
            assertEquals(HostAnswer.Lost(true), submitted(rig, beef = "beefhex"))
        }
        val refuse = java.util.concurrent.atomic.AtomicBoolean(false)
        for (code in listOf(0x05, 0x02)) {
            refuse.set(false)
            PayMailRig(socksReplyForHost = { if (refuse.get()) code else 0x00 }) { req ->
                when {
                    req.path == "/.well-known/bsvalias" -> HostResp(body = wellKnown(standardCaps()))
                    req.path.startsWith("/api/dest/") -> HostResp(body = destinationBody(P2PKH_SCRIPT to (req.json["satoshis"] as Long)))
                    else -> { refuse.set(true); HostResp(status = 307, location = "/api/again") }
                }
            }.use { rig ->
                assertEquals(HostAnswer.Lost(true), submitted(rig, beef = null), "socks reply $code")
                assertEquals(1, rig.seen.count { it.path.startsWith("/api/tx/") })
            }
        }
    }

    @Test
    fun `a malformed request on a later hop of a hand-over is a lost answer the host may hold`() {
        hostWith { req -> if (req.path.startsWith("/api/beef/")) HostResp(status = 307, location = "/api/again") else HostResp() }.use { rig ->
            val flaky = object : Transport(tor = { rig.socks.proxy }, trustManagers = io.github.rexstarbsv.simplysats.core.LoopbackServer.trustingTestCert(),
                connectTimeoutMs = 3_000, readTimeoutMs = 5_000, deadlineMs = 10_000, gate = NetworkGate.OPEN) {
                override fun send(kind: io.github.rexstarbsv.simplysats.core.EgressPolicy.TrafficKind, route: io.github.rexstarbsv.simplysats.core.Route, method: String,
                                  path: String, headers: Map<String, String>, body: ByteArray?, limits: io.github.rexstarbsv.simplysats.core.Http.Limits,
                                  identity: String, directOnce: Boolean, exchangeDeadlineMs: Long, torOnly: Boolean): io.github.rexstarbsv.simplysats.core.Http.Response {
                    if (path == "/api/again") throw io.github.rexstarbsv.simplysats.core.Http.HttpError("bad request line")
                    return super.send(kind, route, method, path, headers, body, limits, identity, directOnce, exchangeDeadlineMs, torOnly)
                }
            }
            val c = io.github.rexstarbsv.simplysats.core.paymail.PayMailClient(flaky, java.util.Random(7), srv = DohSrvResolver(flaky, java.util.Random(11), listOf(DohResolver("https://$HOST"))))
            assertEquals(HostAnswer.Lost(true), c.submit(c.offer(name, 3_000, false), txid, "rawhex", "beefhex"))
        }
    }

    @Test
    fun `a lost BEEF answer is not followed by a second try on the raw route`() {
        hostWith { req -> if (req.path.startsWith("/api/beef/")) HostResp(hangUp = true) else HostResp() }.use { rig ->
            assertEquals(HostAnswer.Lost(true), submitted(rig))
            assertEquals(0, rig.seen.count { it.path.startsWith("/api/tx/") })
        }
    }

    @Test
    fun `a host that insists on a note gets one neutral word, and only then`() {
        var asked = 0
        hostWith { req ->
            asked++
            if ("note" in req.json.getValue("metadata").toString()) HostResp() else HostResp(status = 400, body = """{"message":"A note is required"}""")
        }.use { rig ->
            assertEquals(HostAnswer.Accepted(), submitted(rig, beef = null))
            assertEquals(2, asked)
            val posts = rig.seen.filter { it.path.startsWith("/api/tx/") }
            assertEquals(emptyMap<String, Any?>(), posts[0].json["metadata"])
            assertEquals(mapOf("note" to PayMailClient.NEUTRAL_NOTE), posts[1].json["metadata"])
            assertEquals("Payment", PayMailClient.NEUTRAL_NOTE)
        }
        // another rejection is not retried
        hostWith { HostResp(status = 400, body = """{"message":"wrong amount"}""") }.use { rig ->
            assertIs<HostAnswer.Rejected>(submitted(rig, beef = null))
            assertEquals(1, rig.seen.count { it.path.startsWith("/api/tx/") })
        }
        // and a host that keeps asking for a note is asked once more at most
        hostWith { HostResp(status = 400, body = """{"message":"note"}""") }.use { rig ->
            assertIs<HostAnswer.Rejected>(submitted(rig, beef = null))
            assertEquals(2, rig.seen.count { it.path.startsWith("/api/tx/") })
        }
    }

    @Test
    fun `a payment asked for directly stays direct when it is handed over`() = NetRecorder.during { rec ->
        hostWith { HostResp() }.use { rig ->
            val offer = PayMailOffer(name, 3_000, listOf(HostOutput(io.github.rexstarbsv.simplysats.core.Hex.decode(P2PKH_SCRIPT), 3_000)), "ref1",
                HostUrl(HOST, "/api/tx/x"), null, "0123456789abcdef", direct = true)
            // direct: refused by the recorder's lookup, as above; the proxy is never used
            assertEquals(HostAnswer.Lost(false), rig.client().submit(offer, txid, "rawhex", null))
            assertEquals(setOf(HOST), rec.lookups.toSet())
            assertTrue(rig.socks.credentials.isEmpty())
        }
    }
}
