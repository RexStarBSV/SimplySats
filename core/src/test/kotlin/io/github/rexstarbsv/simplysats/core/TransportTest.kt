// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.EgressPolicy.TrafficKind
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLSocket
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The connection layer every backend request uses: what an address may
 * be, how a reply is read and bounded, how Tor is asked for a stream, which route the policy gives
 * each kind of traffic, and what a failure may say. Everything runs on loopback; nothing here reaches
 * the network, and the names a test sends through the fake Tor are `.invalid` or onions, which no
 * resolver could answer.
 */
class TransportTest {

    private val onionHost = Endpoint.onionFor(ByteArray(32) { (it * 3 + 1).toByte() })
    private val onion = "http://$onionHost"

    // ── Endpoint ──────────────────────────────────────────────────────────────────────────────

    @Test
    fun `an endpoint is https to a host name, http to a v3 onion, and loopback only in development`() {
        val clear = Endpoint.parse("https://Node.Example:8443/api/")
        assertEquals(listOf(true, "node.example", 8443, "/api"), listOf(clear.tls, clear.host, clear.port, clear.basePath))
        assertEquals("node.example:8443", clear.hostHeader)
        assertEquals("/api/v1/x", clear.pathFor("/v1/x"))
        val hidden = Endpoint.parse(onion.uppercase().replace("HTTP://", "http://"))
        assertTrue(hidden.isOnion && !hidden.tls && hidden.port == 80 && hidden.host == onionHost)
        assertTrue(Endpoint.parse("https://$onionHost").tls)
        assertEquals(Endpoint.LOOPBACK, Endpoint.parse("http://127.0.0.1:18332", allowLoopback = true).host)
        for (bad in listOf("http://node.example/", "ftp://node.example", "https://user:pw@node.example",
                           "https://node.example/?x=1", "https://node.example/#f", "http://" + "a".repeat(16) + ".onion",
                           "http://" + "a".repeat(56) + ".onion",                         // the shape, not the checksum
                           "https://nodé.example", "https://node example", "node.example", "", "https://",
                           "http://127.0.0.1:18332", "https://node.example:99999", "https://[::1]/",
                           "https://localhost", "https://a.localhost", "https://127.0.0.2", "https://0", "https://2130706433",
                           "https://0x7f000001", "https://10.0.0.1", "https://192.168.1.10", "https://169.254.169.254",
                           "https://node.example./", "https://node.example/a/../b", "https://under_score.example",
                           "https://ip6-localhost", "https://ip6-loopback", "https://localhost.localdomain", "https://router",
                           "https://printer.local", "https://nas.home.arpa", "https://db.internal", "https://box.lan")) {
            assertFailsWith<Endpoint.EndpointError>(bad) { Endpoint.parse(bad) }
        }
        assertTrue(Endpoint.parse("https://0xproject.example").host == "0xproject.example")    // a name, not an address
    }

    @Test
    fun `a v3 onion is checked whole, and an endpoint never prints its host`() {
        assertTrue(Endpoint.isV3Onion(onionHost))
        val flipped = onionHost.replaceRange(10, 11, if (onionHost[10] == 'a') "b" else "a")
        assertFalse(Endpoint.isV3Onion(flipped))
        assertFalse(Endpoint.isV3Onion("a".repeat(56) + ".onion"))
        val e = Endpoint.parse("https://node.example/addr/1abc")
        assertEquals("Endpoint(clearnet)", e.toString())
        assertEquals("Endpoint(onion)", Endpoint.parse(onion).toString())
        assertEquals("https://node.example/addr/1abc", e.display())
    }

    // ── Http ──────────────────────────────────────────────────────────────────────────────────

    private fun serve(reply: String, seen: MutableList<String> = ArrayList()) = LoopbackServer.plain { s ->
        val (head, body) = readRequest(s.getInputStream())
        seen.add(head + body.toString(Charsets.UTF_8))
        s.getOutputStream().write(reply.toByteArray(Charsets.ISO_8859_1)); s.getOutputStream().flush()
    }

    private fun exchange(server: LoopbackServer, limits: Http.Limits = Http.Limits(),
                         headers: Map<String, String> = emptyMap(), body: ByteArray? = null): Http.Response =
        Socket("127.0.0.1", server.port).use { Http.exchange(it, "POST", "node.example", "/x", headers, body, limits) }

    @Test
    fun `a reply is read by length or by chunks, and the request carries what it should`() {
        val seen = ArrayList<String>()
        serve("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nX-A: 1\r\n\r\nhello", seen).use { server ->
            val r = exchange(server, headers = mapOf("Content-Type" to "application/json"), body = "{}".toByteArray())
            assertTrue(r.ok); assertEquals("hello", r.text()); assertEquals("1", r.header("x-a"))
            server.assertServed()
        }
        val req = seen.single()
        assertTrue(req.startsWith("POST /x HTTP/1.1\r\nHost: node.example\r\nConnection: close\r\nAccept-Encoding: identity\r\n"))
        assertTrue("Content-Length: 2\r\n" in req && req.endsWith("\r\n\r\n{}") && "User-Agent" !in req)
        serve("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3;x=y\r\nabc\r\n2\r\nde\r\n0\r\nT: 1\r\n\r\n").use {
            assertEquals("abcde", exchange(it).text())
        }
        serve("HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 201 Created\r\nContent-Length: 0\r\n\r\n").use {
            assertEquals(201, exchange(it).status)
        }
    }

    @Test
    fun `a redirect is returned, never followed`() {
        serve("HTTP/1.1 302 Found\r\nLocation: http://elsewhere.example/\r\nContent-Length: 0\r\n\r\n").use { server ->
            val r = exchange(server)
            assertEquals(302, r.status); assertFalse(r.ok)
            assertEquals(1, server.connections.get())
        }
    }

    @Test
    fun `a close-delimited reply is read to the close only when the caller allows it, within the cap, and never when cut short`() {
        val open = Http.Limits(maxBodyBytes = 10, closeDelimited = true)
        val bare = "HTTP/1.1 200 OK\r\nContent-Type: x\r\n\r\n"
        serve(bare + "to the end").use { assertEquals("to the end", exchange(it, open).text()) }              // exactly the cap
        serve(bare + "").use { assertEquals("", exchange(it, open).text()) }
        serve(bare + "to the end!").use { server -> assertFailsWith<Http.HttpError> { exchange(server, open) } }   // over the cap
        serve(bare + "to the end").use { server -> assertFailsWith<Http.HttpError> { exchange(server, Http.Limits(maxBodyBytes = 10)) } }
        // cut off mid-body: the sender stalls (a read timeout), or resets the connection
        LoopbackServer.plain { s ->
            readRequest(s.getInputStream())
            s.getOutputStream().write((bare + "part").toByteArray()); s.getOutputStream().flush()
            Thread.sleep(1_500)
        }.use { server ->
            Socket("127.0.0.1", server.port).use { sock ->
                sock.soTimeout = 300
                assertFailsWith<java.io.IOException> { Http.exchange(sock, "GET", "h.example", "/", limits = open) }
            }
        }
        LoopbackServer.plain { s ->
            readRequest(s.getInputStream())
            s.getOutputStream().write((bare + "part").toByteArray()); s.getOutputStream().flush()
            s.setSoLinger(true, 0)
        }.use { server ->
            assertFailsWith<java.io.IOException> { exchange(server, open) }
        }
        // a declared length or chunks are read as ever, and a short one is still refused
        serve("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello").use { assertEquals("hello", exchange(it, open).text()) }
        serve("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n0\r\n\r\n").use { assertEquals("abc", exchange(it, open).text()) }
        serve("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nab").use { server -> assertFailsWith<Http.HttpError> { exchange(server, open) } }
        serve("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n").use { server -> assertFailsWith<Http.HttpError> { exchange(server, open) } }
    }

    @Test
    fun `a reply is bounded as a whole, and malformed or unframed replies are refused`() {
        val small = Http.Limits(maxHeaderBytes = 200, maxBodyBytes = 10)
        val chunkLines = (1..30).joinToString("") { "1;" + "e".repeat(20) + "\r\nx\r\n" }    // framing, not body
        for (reply in listOf(
            "HTTP/1.1 200 OK\r\nContent-Length: 11\r\n\r\nhello world",          // longer than the body limit
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n6\r\nabcdef\r\n6\r\nghijkl\r\n0\r\n\r\n",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n${chunkLines}0\r\n\r\n",   // chunk lines share one budget
            "HTTP/1.1 200 OK\r\n\r\nto the end",                                   // no stated length
            "HTTP/1.1 200 OK\r\nX: " + "y".repeat(300) + "\r\n\r\n",               // headers too long
            "HTTP/1.1 100 Continue\r\n\r\n".repeat(Http.MAX_INTERIM + 1) + "HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n",
            "SSH-2.0-not-http\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nContent-Length: 3\r\n\r\nab",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: gzip\r\nContent-Length: 2\r\n\r\nab",
            "HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nab",                      // closed early
            "HTTP/1.1 101 Switching Protocols\r\n\r\n",
            "HTTP/1.1 200 OK\r\nBad Header\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Length : 2\r\n\r\nab",                     // space before the colon
            "HTTP/1.1 200 OK\r\nX: a\r\n folded\r\nContent-Length: 0\r\n\r\n",
            "HTTP/1.1 000 Zero\r\nContent-Length: 0\r\n\r\n",
        )) {
            serve(reply).use { server -> assertFailsWith<Http.HttpError>(reply.take(50)) { exchange(server, small) } }
        }
        serve("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nÿþ").use { server ->
            assertFailsWith<Http.HttpError> { exchange(server).text() }          // not UTF-8: refused, not replaced
        }
    }

    @Test
    fun `a request that could not be sent exactly as given is refused before anything is sent`() {
        for (attempt in listOf<() -> Unit>(
            { Http.request("GET", "node.example", "/x\r\nX: y") },
            { Http.request("GET", "node.example\r\nX: y", "/x") },
            { Http.request("GET", "node.example", "/x", mapOf("X" to "a\r\nY: b")) },
            { Http.request("GET", "node.example", "/x", mapOf("X" to "café")) },
            { Http.request("GET", "node.example", "/x", mapOf("X" to "a\u007fb")) },
            { Http.request("GET", "node.example", "/x", mapOf("Host" to "other")) },
            { Http.request("get", "node.example", "/x") },
            { Http.request("GET", "node.example", "x") },
        )) { assertFailsWith<Http.HttpError> { attempt() } }
    }

    // ── Tor, the policy's routes, and what a failure says ─────────────────────────────────────

    private val okReply = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"
    private fun answering(s: Socket) { readRequest(s.getInputStream()); s.getOutputStream().write(okReply.toByteArray()); s.getOutputStream().flush() }

    @Test
    fun `an onion is reached through Tor by name with the proxy's credential, and never looked up here`() {
        val tor = FakeSocks(then = ::answering)
        tor.server.use {
            val logged = ArrayList<String>()
            val transport = Transport(tor = { tor.proxy }, log = { logged.add(it) }, gate = NetworkGate.OPEN)
            val r = LookupRecorder.during { rec ->
                transport.send(TrafficKind.ADDRESS_LINKING, Route(Endpoint.parse("$onion/api"), own = true, role = "own node"), "GET", "/addr/1abc")
                    .also { assertFalse(rec.lookups.any { it.endsWith(".onion") }, "looked up: ${rec.lookups}") }
            }
            assertEquals("ok", r.text())
            assertEquals(listOf(Triple(3, onionHost, 80)), tor.targets.toList())
            assertEquals(listOf("GET own node via TOR_OWN_ONION"), logged)     // no host, no path
            tor.server.assertServed()
        }
        // The wrong credential is refused by the proxy, and said as Tor's refusal.
        FakeSocks(secret = "another start's").server.use { server ->
            val e = assertFailsWith<Transport.Unreachable> {
                Transport(tor = { TorProxy(server.port, FakeSocks.SECRET) }, gate = NetworkGate.OPEN)
                    .send(TrafficKind.ADDRESS_LINKING, Route(Endpoint.parse(onion), true, "own node"), "GET", "/")
            }
            assertEquals("could not reach own node: the proxy refused the wallet's credentials", e.message)
        }
    }

    @Test
    fun `TLS through Tor is verified, the certificate and the name, and no session is resumed`() {
        val created = java.util.Collections.synchronizedList(ArrayList<Long>())
        LoopbackServer.tls { s -> created.add(sessionCreated(s)); answering(s) }.use { tls ->
            val tor = FakeSocks(relayTo = tls.port)
            tor.server.use {
                val trusted = Transport(tor = { tor.proxy }, trustManagers = LoopbackServer.trustingTestCert(), gate = NetworkGate.OPEN)
                val route = Route(Endpoint.parse("https://tls.test.invalid"), own = false, role = "headers")
                LookupRecorder.during { rec ->
                    assertEquals("ok", trusted.send(TrafficKind.NON_LINKING, route, "GET", "/").text())
                    assertEquals("ok", trusted.send(TrafficKind.NON_LINKING, route, "GET", "/").text())
                    assertFalse("tls.test.invalid" in rec.lookups)
                }
                assertEquals(2, created.size)
                assertNotEquals(created[0], created[1], "the second connection resumed the first's TLS session")
                // The platform's trust store does not know the test certificate; the name must match too.
                val untrusted = assertFailsWith<Transport.Unreachable> {
                    Transport(tor = { tor.proxy }, gate = NetworkGate.OPEN).send(TrafficKind.NON_LINKING, route, "GET", "/")
                }
                assertEquals("could not reach headers: its certificate could not be verified", untrusted.message)
                val wrong = assertFailsWith<Transport.Unreachable> {
                    trusted.send(TrafficKind.NON_LINKING, Route(Endpoint.parse("https://other.test.invalid"), false, "headers"), "GET", "/")
                }
                assertEquals("could not reach headers: its certificate could not be verified", wrong.message)
            }
        }
    }

    @Test
    fun `the policy chooses the route, and nothing is sent when it allows none`() {
        val tor = FakeSocks(then = ::answering)
        tor.server.use {
            val clear = Route(Endpoint.parse("https://indexer.example"), own = true, role = "indexer")
            val torDown = Transport(tor = { null }, gate = NetworkGate.OPEN)
            for ((kind, route) in listOf(TrafficKind.ADDRESS_LINKING to Route(Endpoint.parse(onion), true, "own node"),
                                         TrafficKind.ADDRESS_LINKING to clear,           // Tor down: only with the opt-in
                                         TrafficKind.BROADCAST to clear)) {             // Tor down: no clearnet broadcast either
                assertFailsWith<Transport.EgressBlocked>("$kind") { torDown.send(kind, route, "GET", "/") }
            }
            val torUp = Transport(tor = { tor.proxy }, gate = NetworkGate.OPEN)
            assertEquals(EgressPolicy.Decision.Use(EgressPolicy.Tier.TOR_CLEARNET), torUp.decide(TrafficKind.ADDRESS_LINKING, clear))
            assertEquals(0, tor.server.connections.get())
            assertTrue(torUp.decide(TrafficKind.BROADCAST, clear) == EgressPolicy.Decision.Use(EgressPolicy.Tier.TOR_CLEARNET))
            assertTrue(torUp.decide(TrafficKind.NON_LINKING, clear) == EgressPolicy.Decision.Use(EgressPolicy.Tier.TOR_CLEARNET))
            val optedIn = Transport(tor = { null }, allowances = { Transport.Allowances(clearnetLinking = true) }, gate = NetworkGate.OPEN)
            assertEquals(EgressPolicy.Decision.Use(EgressPolicy.Tier.DIRECT_CLEARNET), optedIn.decide(TrafficKind.ADDRESS_LINKING, clear))
        }
    }

    @Test
    fun `a failure says what failed in fixed words, never the host`() {
        FakeSocks(reply = 0xF0).server.use { server ->
            val e = assertFailsWith<Transport.Unreachable> {
                Transport(tor = { TorProxy(server.port, FakeSocks.SECRET) }, gate = NetworkGate.OPEN)
                    .send(TrafficKind.ADDRESS_LINKING, Route(Endpoint.parse(onion), true, "own node"), "GET", "/")
            }
            assertEquals("could not reach own node: the onion service could not be found", e.message)
        }
        val closed = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val e = assertFailsWith<Transport.Unreachable> {
            Transport(tor = { null }, connectTimeoutMs = 2000, gate = NetworkGate.OPEN).send(TrafficKind.NON_LINKING,
                Route(Endpoint.parse("http://127.0.0.1:$closed", allowLoopback = true), false, "regtest"), "GET", "/")
        }
        assertEquals("could not reach regtest: the connection failed", e.message)
    }

    @Test
    fun `one deadline bounds the whole exchange, however slowly a server drips`() {
        LoopbackServer.plain { s ->
            readRequest(s.getInputStream())
            val reply = "HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\n" + "x".repeat(100)
            try {
                for (b in reply.toByteArray()) { s.getOutputStream().write(b.toInt()); s.getOutputStream().flush(); Thread.sleep(200) }
            } catch (e: java.io.IOException) { /* the client gave up, as it should */ }
        }.use { server ->
            val transport = Transport(tor = { null }, readTimeoutMs = 1000, deadlineMs = 1500, gate = NetworkGate.OPEN)
            val started = System.nanoTime()
            val e = assertFailsWith<Transport.ExchangeFailed> {
                transport.send(TrafficKind.NON_LINKING, Route(Endpoint.parse("http://127.0.0.1:${server.port}", allowLoopback = true), false, "slow"), "GET", "/")
            }
            val seconds = (System.nanoTime() - started) / 1e9
            assertEquals("slow: it took too long", e.message)
            assertTrue(seconds < 4, "the exchange ran $seconds s")
        }
    }

    @Test
    fun `a stalled upload is cut at its deadline, and no other deadline waits on it`() {
        val release = CountDownLatch(1)
        // A TLS server that finishes the handshake and then never reads; a plain one that never answers.
        LoopbackServer.tls { s -> (s as SSLSocket).startHandshake(); release.await(20, TimeUnit.SECONDS) }.use { deaf ->
            LoopbackServer.plain { _ -> release.await(20, TimeUnit.SECONDS) }.use { silent ->
                try {
                    val other = AtomicReference<Pair<String?, Double>>()
                    val thread = Thread {
                        val began = System.nanoTime()
                        val e = runCatching {
                            Transport(tor = { null }, deadlineMs = 2000, gate = NetworkGate.OPEN).send(TrafficKind.NON_LINKING,
                                Route(Endpoint.parse("http://127.0.0.1:${silent.port}", allowLoopback = true), false, "silent"), "GET", "/")
                        }.exceptionOrNull()
                        other.set(e?.message to (System.nanoTime() - began) / 1e9)
                    }.apply { isDaemon = true; start() }
                    val began = System.nanoTime()
                    // Far more than the sockets between them hold: the write blocks part way.
                    val e = assertFailsWith<Transport.ExchangeFailed> {
                        Transport(tor = { null }, trustManagers = LoopbackServer.trustingTestCert(), deadlineMs = 1000, gate = NetworkGate.OPEN)
                            .send(TrafficKind.BROADCAST, Route(Endpoint.parse("https://127.0.0.1:${deaf.port}", allowLoopback = true), true, "deaf"),
                                "POST", "/tx", body = ByteArray(32 * 1024 * 1024))
                    }
                    val seconds = (System.nanoTime() - began) / 1e9
                    thread.join(10_000)
                    assertEquals("deaf: it took too long", e.message)
                    assertTrue(seconds < 3, "the stalled upload ran $seconds s")
                    val (said, otherSeconds) = other.get() ?: error("the other exchange never ended")
                    assertEquals("silent: it took too long", said)
                    assertTrue(otherSeconds < 4, "the other exchange ran $otherSeconds s: its deadline waited")
                } finally {
                    release.countDown()
                }
            }
        }
    }

    @Test
    fun `a TLS failure says whether the certificate failed or the connection did`() {
        // A server that reads the client's first message and hangs up: no certificate was ever seen.
        LoopbackServer.plain { s -> s.getInputStream().read(ByteArray(64)) }.use { rude ->
            val e = assertFailsWith<Transport.Unreachable> {
                Transport(tor = { null }, trustManagers = LoopbackServer.trustingTestCert(), gate = NetworkGate.OPEN).send(TrafficKind.NON_LINKING,
                    Route(Endpoint.parse("https://127.0.0.1:${rude.port}", allowLoopback = true), false, "headers"), "GET", "/")
            }
            assertEquals("could not reach headers: the secure connection could not be set up", e.message)
        }
        LoopbackServer.tls(::answering).use { tls ->
            val e = assertFailsWith<Transport.Unreachable> {
                Transport(tor = { null }, gate = NetworkGate.OPEN).send(TrafficKind.NON_LINKING,
                    Route(Endpoint.parse("https://127.0.0.1:${tls.port}", allowLoopback = true), false, "headers"), "GET", "/")
            }
            assertEquals("could not reach headers: its certificate could not be verified", e.message)
        }
    }

    @Test
    fun `Tor may take the whole deadline to open a stream, and an answer in another version is refused`() {
        // A first rendezvous with an onion service can take longer than one read may wait.
        val slow = FakeSocks(connectDelayMs = 1500, then = ::answering)
        slow.server.use {
            val r = Transport(tor = { slow.proxy }, readTimeoutMs = 500, deadlineMs = 5000, gate = NetworkGate.OPEN)
                .send(TrafficKind.ADDRESS_LINKING, Route(Endpoint.parse(onion), true, "own node"), "GET", "/")
            assertEquals("ok", r.text())
            slow.server.assertServed()
        }
        FakeSocks(authVersion = 5).server.use { server ->
            val e = assertFailsWith<Transport.Unreachable> {
                Transport(tor = { TorProxy(server.port, FakeSocks.SECRET) }, gate = NetworkGate.OPEN)
                    .send(TrafficKind.ADDRESS_LINKING, Route(Endpoint.parse(onion), true, "own node"), "GET", "/")
            }
            assertEquals("could not reach own node: the proxy refused the wallet's credentials", e.message)
        }
    }

    @Test
    fun `the development loopback route serves the regtest rig`() {
        serve(okReply).use { server ->
            val r = Transport(tor = { null }, gate = NetworkGate.OPEN).send(TrafficKind.ADDRESS_LINKING,
                Route(Endpoint.parse("http://127.0.0.1:${server.port}", allowLoopback = true), true, "regtest"), "GET", "/")
            assertContentEquals("ok".toByteArray(), r.body)
            server.assertServed()
        }
    }
}
