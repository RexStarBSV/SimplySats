// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.FakeSocks
import io.github.rexstarbsv.simplysats.core.LoopbackServer
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import io.github.rexstarbsv.simplysats.core.readRequest
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A PayMail host on a v3 onion that serves plain http behind its hidden service: the name and template rules, the scheme
 * chosen per host kind, Tor as the only way, no redirect, and the problems for an onion that does not answer.
 */
class PayMailOnionTest {
    private val onion = "kz7bfttwycoognd2y3gc6teekupb3cmivu2knezvcbuhugz4wa6sjgqd.onion"
    private val other = "3nrlrcvl4bijwa3g7omvw5x3vk27nslyg7o5b27lvx2loe6g22vlkwad.onion"
    private val name = PayMailName.parse("alice@$onion")!!

    @Test
    fun `onion syntax table`() {
        assertTrue(name.isOnion)
        val refused = listOf(
            "alice@expyuzz4wqqyqhjn.onion",                       // a v2 address, 16 characters
            "alice@$onion:80",                                    // a port
            "alice@bob@$onion",                                   // user information
            "alice@a.$onion",                                     // a subdomain of an onion
            "alice@${onion.dropLast(7)}.onion",                   // 55 characters
            "alice@${onion.replaceFirst('k', 'l')}",              // the checksum fails
            "alice@${onion.replace("kz7b", "kz78")}",             // 8 is not base32
        )
        for (h in refused) assertNull(PayMailName.parse(h), h)
        assertFalse(Endpoint.isV3Onion(onion.uppercase()), "an upper case host is not a v3 onion")
        for (h in listOf("alice@$onion.example.com", "alice@x.onion.example.com", "alice@onion.example.com", "alice@example.com")) {
            assertFalse(assertNotNull(PayMailName.parse(h), h).isOnion, h)
        }
    }

    @Test
    fun `template table, http only for an onion and only to that onion`() {
        val ok = PayMailTemplate.checked("http://$onion/api/dest/alice", onion)
        assertEquals(HostUrl(onion, "/api/dest/alice", tls = false), ok)
        assertEquals(HostUrl(onion, "/x", tls = false), PayMailTemplate.checked("http://$onion:80/x", onion))
        assertEquals(HostUrl(onion, "/x", tls = true), PayMailTemplate.checked("https://$onion/x", onion))
        val bad = listOf(
            "http://$onion:8080/x" to onion,                      // another port
            "http://$onion:443/x" to onion,
            "https://$onion:80/x" to onion,
            "http://$other/x" to onion,                           // another onion
            "http://a.$onion/x" to onion,                         // a subdomain of the onion
            "http://user@$onion/x" to onion,                      // user information
            "http://$onion/x#f" to onion,                         // a fragment
            "http://evil.example/x" to onion,                     // a clearnet host for an onion name
            "http://host.example/x" to "host.example",            // http on a clearnet host
            "http://$onion.example.com/x" to "$onion.example.com",
            "http://x.onion.example.com/x" to "x.onion.example.com",
            "http://127.0.0.1/x" to "host.example",
            "ftp://$onion/x" to onion,
        )
        for ((url, domain) in bad) {
            val e = assertFailsWith<PayMailFailure>(url) { PayMailTemplate.checked(url, domain) }
            assertEquals(PayMailProblem.BAD_TEMPLATE, e.problem, url)
        }
        assertEquals(PayMailProblem.BAD_TEMPLATE, assertFailsWith<PayMailFailure> {
            PayMailTemplate.expand("http://host.example/d/{alias}", PayMailName.parse("alice@host.example")!!)
        }.problem)
    }

    private fun onionCaps(host: String = onion, scheme: String = "http") = linkedMapOf(
        PayMailCaps.P2P_DESTINATION to "$scheme://$host/api/dest/{alias}@{domain.tld}",
        PayMailCaps.P2P_RECEIVE_TX to "$scheme://$host/api/tx/{alias}@{domain.tld}",
        PayMailCaps.P2P_RECEIVE_BEEF to "$scheme://$host/api/beef/{alias}@{domain.tld}",
    )

    private fun onionHost(caps: Map<String, String> = onionCaps()): (HostReq) -> HostResp = { req ->
        when {
            req.path == "/.well-known/bsvalias" -> HostResp(body = wellKnown(caps))
            req.path.startsWith("/api/dest/") -> HostResp(body = destinationBody(P2PKH_SCRIPT to (req.json["satoshis"] as Long)))
            else -> HostResp(body = "{}")
        }
    }

    /** A plain http server behind a fake Tor proxy: what a hidden service with `HiddenServicePort 80` looks like from here. */
    private class OnionRig(
        socksReply: Int = 0x00,
        connectDelayMs: Long = 0,
        replyForPort: ((Int) -> Int)? = null,
        private val torUp: Boolean = true,
        handler: (HostReq) -> HostResp,
    ) : AutoCloseable {
        val seen = java.util.Collections.synchronizedList(ArrayList<HostReq>())
        val host = LoopbackServer.plain { s ->
            val (head, body) = readRequest(s.getInputStream())
            val line = head.lineSequence().first().split(" ")
            val req = HostReq(line[0], line[1], body.toString(Charsets.UTF_8))
            seen.add(req)
            val r = handler(req)
            val payload = r.body.toByteArray(Charsets.UTF_8)
            val out = StringBuilder("HTTP/1.1 ${r.status} X\r\nContent-Type: ${r.type}\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n")
            r.location?.let { out.append("Location: $it\r\n") }
            out.append("\r\n")
            s.getOutputStream().write(out.toString().toByteArray(Charsets.ISO_8859_1) + payload)
            s.getOutputStream().flush()
        }
        val socks = FakeSocks(reply = socksReply, relayTo = host.port, connectDelayMs = connectDelayMs, replyForPort = replyForPort)
        val transport = Transport(
            tor = { if (torUp) socks.proxy else null }, connectTimeoutMs = 3_000, readTimeoutMs = 5_000, deadlineMs = 10_000,
            gate = NetworkGate.OPEN,
        )

        fun client(requestMs: Long = 5_000, totalMs: Long = 20_000, maxBody: Int = 64 * 1024) =
            PayMailClient(transport, Random(7), System::nanoTime, requestMs, totalMs, maxBody)

        override fun close() { host.close(); socks.server.close() }
    }

    private fun problem(block: () -> Unit): PayMailProblem = assertFailsWith<PayMailFailure> { block() }.problem

    @Test
    fun `an onion is asked over plain http on port 80, and its templates are used as given`() {
        OnionRig(handler = onionHost()).use { rig ->
            val offer = rig.client().offer(name, 3_000, direct = false)
            assertEquals(listOf("GET /.well-known/bsvalias", "POST /api/dest/alice@$onion"), rig.seen.map { "${it.method} ${it.path}" })
            assertEquals(listOf(Triple(3, onion, 80), Triple(3, onion, 80)), rig.socks.targets.toList(), "plain http on port 80, never https first")
            assertEquals(HostUrl(onion, "/api/beef/alice@$onion", tls = false), offer.receiveBeef)
            assertEquals(HostUrl(onion, "/api/tx/alice@$onion", tls = false), offer.receiveTx)
            assertTrue(offer.name.isOnion)
            val answer = rig.client().submit(offer, "ab".repeat(32), "00", "01")
            assertEquals(HostAnswer.Accepted(), answer)
            assertEquals(Triple(3, onion, 80), rig.socks.targets.last())
        }
    }

    @Test
    fun `a clearnet host stays https only`() {
        PayMailRig(handler = usualHost()).use { rig ->
            rig.client().offer(PayMailName.parse("alice@$HOST")!!, 3_000, direct = false)
            assertTrue(rig.socks.targets.all { it == Triple(3, HOST, 443) })
        }
        val http = standardCaps().mapValues { it.value.replace("https://", "http://") }
        PayMailRig { req -> if (req.path == "/.well-known/bsvalias") HostResp(body = wellKnown(http)) else HostResp(status = 500) }.use { rig ->
            assertEquals(PayMailProblem.BAD_TEMPLATE, problem { rig.client().offer(PayMailName.parse("alice@$HOST")!!, 3_000, direct = false) })
        }
    }

    @Test
    fun `an onion is never reached without Tor, and nothing is connected to`() {
        OnionRig(handler = onionHost()).use { rig ->
            assertEquals(PayMailProblem.ONION_NEEDS_TOR, problem { rig.client().offer(name, 3_000, direct = true) })
            assertEquals(0, rig.socks.server.connections.get())
            assertEquals(0, rig.host.connections.get())
        }
        OnionRig(torUp = false, handler = onionHost()).use { rig ->
            assertEquals(PayMailProblem.ONION_NEEDS_TOR, problem { rig.client().offer(name, 3_000, direct = false) })
            assertEquals(0, rig.socks.server.connections.get())
            assertEquals(0, rig.host.connections.get())
        }
    }

    @Test
    fun `a template off the onion is refused before anything else is asked`() {
        for ((label, caps) in listOf(
            "another onion" to onionCaps(other),
            "a clearnet host" to onionCaps("host.example", "https"),
            "a subdomain" to onionCaps("a.$onion"),
            "a port" to onionCaps("$onion:8080"),
        )) {
            OnionRig(handler = onionHost(caps)).use { rig ->
                assertEquals(PayMailProblem.BAD_TEMPLATE, problem { rig.client().offer(name, 3_000, direct = false) }, label)
                assertEquals(listOf("GET /.well-known/bsvalias"), rig.seen.map { "${it.method} ${it.path}" }, label)
            }
        }
    }

    @Test
    fun `a redirect from an onion is never followed`() {
        for (status in listOf(301, 302, 307, 308)) {
            OnionRig { HostResp(status = status, location = "http://$onion/elsewhere") }.use { rig ->
                assertEquals(PayMailProblem.BAD_REDIRECT, problem { rig.client().offer(name, 3_000, direct = false) }, "$status on discovery")
                assertEquals(1, rig.seen.size, "$status")
            }
        }
        OnionRig { req ->
            if (req.path == "/.well-known/bsvalias") HostResp(body = wellKnown(onionCaps())) else HostResp(status = 307, location = "http://$onion/x")
        }.use { rig ->
            assertEquals(PayMailProblem.BAD_REDIRECT, problem { rig.client().offer(name, 3_000, direct = false) })
            assertEquals(2, rig.seen.size)
        }
    }

    @Test
    fun `an onion that does not answer is ONION_NOT_ANSWERING, whatever Tor said`() {
        for (code in listOf(0x05, 0x04, 0xF0, 0xF1, 0xF2, 0xF3, 0xF7, 0x06)) {
            OnionRig(socksReply = code, handler = onionHost()).use { rig ->
                val client = rig.client()
                val e = assertFailsWith<PayMailFailure>("0x${code.toString(16)}") { client.offer(name, 3_000, direct = false) }
                assertEquals(PayMailProblem.ONION_NOT_ANSWERING, e.problem, "0x${code.toString(16)}")
            }
        }
    }

    @Test
    fun `a timeout on an onion is ONION_NOT_ANSWERING`() {
        OnionRig(connectDelayMs = 2_500, handler = onionHost()).use { rig ->
            assertEquals(PayMailProblem.ONION_NOT_ANSWERING, problem { rig.client(requestMs = 400).offer(name, 3_000, direct = false) })
        }
    }

    @Test
    fun `a refused Tor stream on an onion is never Tor-refused, and a clearnet host keeps that answer`() {
        OnionRig(socksReply = 0x05, handler = onionHost()).use { rig ->
            assertFailsWith<PayMailFailure> { rig.client().offer(name, 3_000, direct = false) }
        }
        PayMailRig(socksReply = 0x05, handler = usualHost()).use { rig ->
            assertFailsWith<PayMailTorRefused> { rig.client().offer(PayMailName.parse("alice@$HOST")!!, 3_000, direct = false) }
        }
    }

    @Test
    fun `https is tried on an onion only after port 80 was refused, never first`() {
        OnionRig(replyForPort = { if (it == 80) 0x05 else 0x04 }, handler = onionHost()).use { rig ->
            assertEquals(PayMailProblem.ONION_NOT_ANSWERING, problem { rig.client().offer(name, 3_000, direct = false) })
            assertEquals(listOf(Triple(3, onion, 80), Triple(3, onion, 443)), rig.socks.targets.toList())
        }
        OnionRig(socksReply = 0xF7, handler = onionHost()).use { rig ->
            assertEquals(PayMailProblem.ONION_NOT_ANSWERING, problem { rig.client().offer(name, 3_000, direct = false) })
            assertEquals(listOf(Triple(3, onion, 80)), rig.socks.targets.toList(), "no second try when the onion did not answer at all")
        }
    }

    @Test
    fun `the size and capability rules are those of any host`() {
        OnionRig(handler = { HostResp(body = "x".repeat(2_000)) }).use { rig ->
            assertEquals(PayMailProblem.TOO_BIG, problem { rig.client(maxBody = 500).offer(name, 3_000, direct = false) })
        }
        OnionRig(handler = { HostResp(body = wellKnown(mapOf(PayMailCaps.P2P_DESTINATION to "http://$onion/d/{alias}"))) }).use { rig ->
            assertEquals(PayMailProblem.NO_RECEIVE_ROUTE, problem { rig.client().offer(name, 3_000, direct = false) })
        }
        OnionRig(handler = { HostResp(status = 404) }).use { rig ->
            assertEquals(PayMailProblem.NOT_PAYMAIL, problem { rig.client().offer(name, 3_000, direct = false) })
        }
    }
}
