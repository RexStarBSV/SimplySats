// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.security.Permission
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import kotlin.test.assertNull

/**
 * Loopback servers for the network tests: each accepts on 127.0.0.1 only, on a port the
 * system picks, and counts the connections it saw, so a test can prove nothing was sent at all.
 * [assertServed] fails the test if the server's own handler raised (a fake server's error is not
 * swallowed).
 */
open class LoopbackServer(private val serverSocket: ServerSocket, private val handler: (Socket) -> Unit) : AutoCloseable {
    val port: Int get() = serverSocket.localPort
    val connections = AtomicInteger(0)
    val failure = AtomicReference<Throwable?>(null)
    private val done = CountDownLatch(1)
    private val thread = Thread {
        try {
            while (!serverSocket.isClosed) {
                val socket = try { serverSocket.accept() } catch (e: java.net.SocketException) { break }
                connections.incrementAndGet()
                Thread {
                    socket.use { s ->
                        s.soTimeout = 10_000
                        try { handler(s) } catch (e: Throwable) { failure.compareAndSet(null, e) }
                    }
                }.apply { isDaemon = true; start() }
            }
        } finally {
            done.countDown()
        }
    }.apply { isDaemon = true; start() }

    fun assertServed() = assertNull(failure.get(), "the fake server failed: ${failure.get()}")

    override fun close() {
        serverSocket.close()
        done.await(5, TimeUnit.SECONDS)
    }

    companion object {
        fun plain(handler: (Socket) -> Unit): LoopbackServer =
            LoopbackServer(ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")), handler)

        /** A TLS server with the test certificate (CN tls.test.invalid, SAN that name and 127.0.0.1). */
        fun tls(handler: (Socket) -> Unit): LoopbackServer {
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(keyManagers(), null, null)
            val ss = ctx.serverSocketFactory.createServerSocket(0, 8, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
            return LoopbackServer(ss, handler)
        }

        private fun testStore(): KeyStore {
            val ks = KeyStore.getInstance("PKCS12")
            LoopbackServer::class.java.getResourceAsStream("/tls/test-server.p12")!!.use { ks.load(it, "testpass".toCharArray()) }
            return ks
        }

        private fun keyManagers() = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(testStore(), "testpass".toCharArray())
        }.keyManagers

        /** Trust anchors holding the test certificate only. */
        fun trustingTestCert(): Array<TrustManager> =
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(testStore()) }.trustManagers
    }
}

/** When a server-side TLS session was first made, per connection: a resumed one repeats an earlier one's. */
fun sessionCreated(s: Socket): Long = (s as SSLSocket).session.creationTime

/** Read one HTTP request's head (to the empty line) and its Content-Length body. */
fun readRequest(inp: InputStream): Pair<String, ByteArray> {
    val head = ByteArrayOutputStream()
    var last4 = 0
    while (true) {
        val b = inp.read()
        if (b < 0) break
        head.write(b)
        last4 = (last4 shl 8) or b
        if (last4 == 0x0d0a0d0a) break
    }
    val text = head.toString(Charsets.US_ASCII)
    val length = Regex("(?im)^content-length: *([0-9]+)").find(text)?.groupValues?.get(1)?.toInt() ?: 0
    val body = ByteArray(length)
    var got = 0
    while (got < length) { val r = inp.read(body, got, length - got); if (r < 0) break; got += r }
    return text to body
}

/**
 * A fake of the shim's SOCKS5 listener: it serves only a client that presents [secret] (RFC 1929),
 * records the CONNECT target, answers [reply] after [connectDelayMs] (Tor's wait for a circuit), then
 * hands the stream to [then], or relays it to the loopback port [relayTo] (so TLS can run through it
 * end to end). [authVersion] is the version byte of its answer to the credential (RFC 1929's is 1).
 */
class FakeSocks(
    private val secret: String = SECRET,
    private val reply: Int = 0x00,
    private val relayTo: Int? = null,
    private val connectDelayMs: Long = 0,
    /** The reply by target port, when it differs from [reply]. */
    private val replyForPort: ((Int) -> Int)? = null,
    /** The reply by target host name, when it differs from the port's or [reply]. */
    private val replyForHost: ((String) -> Int)? = null,
    private val authVersion: Int = 1,
    private val then: (Socket) -> Unit = {},
) {
    /** The (user name, password) of each credential presented, whether or not it was accepted. */
    val credentials = java.util.Collections.synchronizedList(ArrayList<Pair<String, String>>())
    val targets = java.util.Collections.synchronizedList(ArrayList<Triple<Int, String, Int>>())   // atyp, host, port
    val proxy: TorProxy get() = TorProxy(server.port, secret)

    val server = LoopbackServer.plain { s ->
        val inp = s.getInputStream()
        val out = s.getOutputStream()
        val greet = inp.readN(2)
        require(greet[0].toInt() == 5)
        val methods = inp.readN(greet[1].toInt())
        if (0x02 !in methods.map { it.toInt() }) { out.write(byteArrayOf(5, 0xFF.toByte())); out.flush(); return@plain }
        out.write(byteArrayOf(5, 2)); out.flush()
        val ver = inp.read(); val user = String(inp.readN(inp.read()), Charsets.US_ASCII); val pass = String(inp.readN(inp.read()), Charsets.US_ASCII)
        credentials.add(user to pass)
        val ok = ver == 1 && user == secret
        out.write(byteArrayOf(authVersion.toByte(), if (ok) 0 else 1)); out.flush()
        if (!ok) return@plain
        val head = inp.readN(4)
        val atyp = head[3].toInt()
        val host = when (atyp) {
            3 -> String(inp.readN(inp.read()), Charsets.US_ASCII)
            1 -> inp.readN(4).joinToString(".") { (it.toInt() and 0xff).toString() }
            else -> "?"
        }
        val port = (inp.read() shl 8) or inp.read()
        targets.add(Triple(atyp, host, port))
        if (connectDelayMs > 0) Thread.sleep(connectDelayMs)
        val answer = replyForHost?.invoke(host) ?: replyForPort?.invoke(port) ?: reply
        out.write(byteArrayOf(5, answer.toByte(), 0, 1, 0, 0, 0, 0, 0, 0)); out.flush()
        if (answer != 0) return@plain
        if (relayTo != null) relay(s, Socket("127.0.0.1", relayTo)) else then(s)
    }

    private fun relay(a: Socket, b: Socket) {
        b.use {
            val up = Thread { try { a.getInputStream().copyTo(b.getOutputStream()) } catch (e: Exception) { } finally { try { b.shutdownOutput() } catch (e: Exception) { } } }
            up.isDaemon = true; up.start()
            try { b.getInputStream().copyTo(a.getOutputStream()) } catch (e: Exception) { }
            up.join(2000)
        }
    }

    companion object {
        const val SECRET = "0123456789abcdef0123456789abcdef"
    }
}

/**
 * Records every name the JVM is asked to look up (InetAddress asks the security manager before any
 * lookup; an address literal is never asked about), so a test can prove a name was never resolved on
 * the device, and refuses the lookup, so a regression fails the test without a real query leaving
 * this machine. Everything else is allowed.
 */
class LookupRecorder : SecurityManager() {
    val lookups = java.util.Collections.synchronizedList(ArrayList<String>())
    override fun checkConnect(host: String, port: Int) {
        if (port != -1) return
        lookups.add(host)
        throw SecurityException("a test may not look up a name")
    }
    override fun checkPermission(perm: Permission) {}
    override fun checkPermission(perm: Permission, context: Any?) {}

    companion object {
        @Suppress("DEPRECATION", "removal")
        fun <T> during(block: (LookupRecorder) -> T): T {
            val recorder = LookupRecorder()
            val before = System.getSecurityManager()
            System.setSecurityManager(recorder)
            try { return block(recorder) } finally { System.setSecurityManager(before) }
        }
    }
}

fun InputStream.readN(n: Int): ByteArray {
    val buf = ByteArray(n)
    var got = 0
    while (got < n) {
        val r = read(buf, got, n - got)
        require(r >= 0) { "closed after $got of $n bytes" }
        got += r
    }
    return buf
}
