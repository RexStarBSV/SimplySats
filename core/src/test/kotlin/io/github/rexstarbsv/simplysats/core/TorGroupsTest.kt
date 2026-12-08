// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.EgressPolicy.TrafficKind
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The Tor isolation group a stream asks for: purpose[:identity], the identity only ever as a tag. */
class TorGroupsTest {
    private val xpubA = "xpub6CUGRUonZSQ4TWtTMmzXdrXDtypWKiKrhko4egpiMZbpiaQL2jkwSB1icqYh2cfDfVxdx4df189oLKnC5fSwqPfgyP3hooxujYzAu3fDVmz"
    private val xpubB = "xpub6BosfCnifzxcFwrSzQiqu2DBVTshkCXacvNsWGYJVVhhawA7d4R5WSWGFNbi8Aw6ZRc1brxMyWMzG3DSSSSoekkudhUd9yLb6qx39T9nMdj"

    @Test
    fun `the tag is 16 hex, never the key, and differs per wallet`() {
        val a = TorGroups.tag(xpubA); val b = TorGroups.tag(xpubB)
        assertTrue(Regex("[0-9a-f]{16}").matches(a))
        assertNotEquals(a, b)
        assertEquals(a, TorGroups.tag(xpubA))
        assertFalse(a.contains(xpubA.substring(4, 12)))
        for (k in listOf(TorGroups.key(TorGroups.LOOKUP, a), TorGroups.key(TorGroups.BROADCAST, a))) {
            assertFalse(k.contains(xpubA), "the key text never appears raw")
            assertTrue(k.length <= 255)
        }
    }

    @Test
    fun `two identities give two keys, one identity gives one key per purpose`() {
        val a = TorGroups.tag(xpubA); val b = TorGroups.tag(xpubB)
        assertNotEquals(TorGroups.key(TorGroups.LOOKUP, a), TorGroups.key(TorGroups.LOOKUP, b))
        assertEquals("lookup", TorGroups.key(TorGroups.LOOKUP))
        assertEquals("lookup:$a", TorGroups.key(TorGroups.LOOKUP, a))
        // a purpose never carries a colon, so the shim's split at the first ':' always finds the identity
        assertTrue(TorGroups.PURPOSES.none { ':' in it })
    }

    @Test
    fun `purposes are bounded and unusable inputs are refused`() {
        assertEquals(5, TorGroups.PURPOSES.size)
        assertFailsWith<IllegalArgumentException> { TorGroups.key("x") }
        assertFailsWith<IllegalArgumentException> { TorGroups.key("lookup:abc") }
        assertFailsWith<IllegalArgumentException> { TorGroups.key(TorGroups.LOOKUP, xpubA) }
        assertFailsWith<IllegalArgumentException> { TorGroups.key(TorGroups.LOOKUP, "0123456789ABCDEF") }
        assertFailsWith<IllegalArgumentException> { TorGroups.tag("") }
    }

    private val clearRoute = Route(Endpoint.parse("https://headers.test.invalid"), own = false, role = "headers")

    @Test
    fun `a full pool is the proxy's own coded reply, not the far end refusing`() {
        TorGroups.clearBackoff()
        FakeSocks(reply = TorGroups.REPLY_POOL_FULL).server.use { server ->
            val transport = Transport(tor = { TorProxy(server.port, FakeSocks.SECRET) }, gate = NetworkGate.OPEN)
            val e = assertFailsWith<Transport.Unreachable> { transport.send(TrafficKind.NON_LINKING, clearRoute, "GET", "/") }
            assertEquals(TorGroups.REPLY_POOL_FULL, e.socksCode)
            assertEquals("could not reach headers: " + Socks5.reason(TorGroups.REPLY_POOL_FULL), e.message)
            assertFalse(Socks5.isRefusal(e.socksCode))
            assertFalse(e.message!!.contains("headers.test.invalid"))
        }
        TorGroups.clearBackoff()
    }

    @Test
    fun `a refused group is not asked for again for 30 seconds, and only that group waits`() {
        TorGroups.clearBackoff()
        var now = 1_000_000L
        val clock = TorGroups.nowMs
        TorGroups.nowMs = { now }
        try {
            val refusing = FakeSocks(reply = TorGroups.REPLY_POOL_FULL)
            refusing.server.use { server ->
                // the credentials a handshake presented: what the proxy was actually asked
                val handshakes = { refusing.credentials.size }
                val transport = Transport(tor = { TorProxy(server.port, FakeSocks.SECRET) }, gate = NetworkGate.OPEN)
                assertFailsWith<Transport.Unreachable> { transport.send(TrafficKind.NON_LINKING, clearRoute, "GET", "/") }
                assertEquals(1, handshakes())
                assertTrue(TorGroups.inBackoff("headers"))
                // inside the window the group fails at once and the proxy is not asked for a stream
                now += TorGroups.POOL_FULL_BACKOFF_MS - 1
                val again = assertFailsWith<Transport.Unreachable> { transport.send(TrafficKind.NON_LINKING, clearRoute, "GET", "/") }
                assertEquals(TorGroups.REPLY_POOL_FULL, again.socksCode)
                assertEquals(1, handshakes(), "the proxy was asked inside the backoff")
                // another group is not held back by it
                assertFalse(TorGroups.inBackoff("broadcast"))
                assertFailsWith<Transport.Unreachable> { transport.send(TrafficKind.BROADCAST, clearRoute, "GET", "/") }
                assertEquals(2, handshakes())
                // after 30 seconds the group is asked again
                now += 1
                assertFalse(TorGroups.inBackoff("headers"))
                assertFailsWith<Transport.Unreachable> { transport.send(TrafficKind.NON_LINKING, clearRoute, "GET", "/") }
                assertEquals(3, handshakes())
                assertEquals(30_000L, TorGroups.POOL_FULL_BACKOFF_MS)
            }
        } finally {
            TorGroups.nowMs = clock
            TorGroups.clearBackoff()
        }
    }

    @Test
    fun `every traffic kind maps to a group`() {
        val id = TorGroups.tag(xpubA)
        assertEquals("headers", TorGroups.forKind(TrafficKind.NON_LINKING))
        assertEquals("headers", TorGroups.forKind(TrafficKind.PROOF_HEADERS))
        assertEquals("broadcast", TorGroups.forKind(TrafficKind.BROADCAST))
        assertEquals("lookup:$id", TorGroups.forKind(TrafficKind.ADDRESS_LINKING, id))
        for (k in TrafficKind.values()) assertTrue(TorGroups.forKind(k, id).substringBefore(':') in TorGroups.PURPOSES)
    }
}
