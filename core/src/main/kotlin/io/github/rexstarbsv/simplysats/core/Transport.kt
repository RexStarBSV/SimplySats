// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager

/** The bundled Tor's loopback SOCKS proxy while it runs: its port and this start's credential. */
class TorProxy(val port: Int, val secret: String) {
    override fun toString(): String = "TorProxy(port=$port)"            // never the credential
}

/**
 * Where a request goes: the endpoint, whether it is the user's own service (an onion of their node
 * is TOR_OWN_ONION, a public one is not), and the backend's role, for the log line.
 */
data class Route(val endpoint: Endpoint, val own: Boolean, val role: String)

/**
 * Every request the wallet sends goes out here. A caller
 * names what it sends ([EgressPolicy.TrafficKind]) and where ([Route]); [EgressPolicy] decides the
 * tier, and the transport takes that tier's route and no other:
 *  - a Tor tier connects only to the bundled Tor's loopback SOCKS port, presents its credential and
 *    names the target to Tor ([Socks5], by name: this device never looks it up); with Tor not
 *    running it is refused, never sent another way;
 *  - the direct tier never reaches an onion (the policy never gives it one);
 *  - TLS is always verified, the certificate and the host name both, TLS 1.2 or 1.3 only, and every
 *    connection has a TLS context of its own, so no session is resumed across connections: a
 *    resumed session would tie together requests Tor kept on separate circuits;
 *  - one deadline bounds the whole exchange, connecting, Tor's handshake, TLS, writing, reading and
 *    the closing: when it passes, the TCP socket under everything is reset (never closed through the
 *    TLS layer, whose close waits for a stalled writer's lock: on the JVM one stalled upload held
 *    every deadline in the process). The direct tier's name lookup, before it connects,
 *    is bounded by the system's resolver, not by the deadline;
 *  - a failure says only what failed, in fixed words ([Unreachable], [ExchangeFailed]): never the
 *    host, never the platform's message, which can name it. The log line names the
 *    method, the backend's role and the tier: never the host, the path or the body.
 */
open class Transport(
    /** The bundled Tor's proxy while it is up, else null ([TorService] in the app). */
    private val tor: () -> TorProxy?,
    /** The user's clearnet allowances (Settings); torReady is read from [tor]. */
    private val allowances: () -> Allowances = { Allowances() },
    /** The trust anchors for TLS; null is the platform's. Tests pass their own. */
    private val trustManagers: Array<TrustManager>? = null,
    private val connectTimeoutMs: Int = 30_000,
    private val readTimeoutMs: Int = 60_000,
    /** The whole exchange; generous, since a first rendezvous with an onion service on a phone is slow. */
    private val deadlineMs: Long = 180_000,
    private val log: (String) -> Unit = {},
    /** Asked first of all: offline throws [io.github.rexstarbsv.simplysats.core.net.Offline] before a socket or a Tor start. */
    private val gate: NetworkGate = NetworkGate.CLOSED,
) {

    data class Allowances(val clearnetHeaders: Boolean = false, val clearnetLinking: Boolean = false)

    /** Refused before anything was sent: the policy allows no route. */
    open class EgressBlocked(reason: String) : IOException(reason)

    /** Nothing reached the service: the connection, Tor's stream or TLS failed before the request. */
    open class Unreachable(val role: String, reason: String, val socksCode: Int = -1) : IOException("could not reach $role: $reason")

    /** The server presented a certificate whose key is not one of the endpoint's pins: a hard refusal, and a bad source. */
    class PinMismatch(role: String) : Unreachable(role, "its certificate does not match the pinned key")

    /** The request was sent and the exchange then failed: the service may have it. */
    class ExchangeFailed(val role: String, reason: String) : IOException("$role: $reason")

    /** The SOCKS isolation credential of [kind] traffic (see [TorGroups]). */
    fun isolationFor(kind: EgressPolicy.TrafficKind, identity: String = ""): String = TorGroups.forKind(kind, identity)

    /** The tier [kind] traffic to [route] would take now, or the policy's refusal. */
    fun decide(kind: EgressPolicy.TrafficKind, route: Route, directOnce: Boolean = false): EgressPolicy.Decision {
        val a = allowances()
        val cfg = EgressPolicy.Config(torReady = tor() != null, allowClearnetHeaders = a.clearnetHeaders,
            allowClearnetLinking = a.clearnetLinking, directOnce = directOnce)
        return EgressPolicy.tierFor(kind, route.endpoint, route.own, cfg)
    }

    /** One request; the whole reply, of any status. */
    open fun send(
        kind: EgressPolicy.TrafficKind,
        route: Route,
        method: String,
        path: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        limits: Http.Limits = Http.Limits(),
        /** The isolation identity tag ([TorGroups.tag]) where one wallet's traffic must not share circuits with another's; else empty. */
        identity: String = "",
        /** PayMail only: this request goes direct, as the user agreed for one payment ([EgressPolicy.Config.directOnce]). */
        directOnce: Boolean = false,
        /** A tighter bound on this exchange than the transport's own; never a looser one. */
        exchangeDeadlineMs: Long = deadlineMs,
        /** The request goes through Tor or not at all: the tier chosen here, at send time, must be a Tor tier. */
        torOnly: Boolean = false,
    ): Http.Response {
        gate.check()
        val tier = when (val d = decide(kind, route, directOnce)) {
            is EgressPolicy.Decision.Blocked -> throw EgressBlocked(d.reason)
            is EgressPolicy.Decision.Use -> d.tier
        }
        if (torOnly && !EgressPolicy.isTor(tier)) throw EgressBlocked("Tor is not running, and this request is sent only through it")
        val request = Http.request(method, route.endpoint.hostHeader, route.endpoint.pathFor(path), headers, body)
        val fired = AtomicBoolean(false)
        val holder = arrayOfNulls<Socket>(2)                    // [0] the TCP socket, [1] TLS over it
        val watchdog = WATCHDOG.schedule({
            fired.set(true)
            abort(holder[0])                                    // the TCP socket: never blocks
        }, minOf(exchangeDeadlineMs, deadlineMs), TimeUnit.MILLISECONDS)
        val unwatch = gate.watch { abort(holder[0]) }
        try {
            if (!EgressPolicy.isTor(tier)) gate.checkDirect(directOnce)
            val socket = open(tier, route, holder, fired, isolationFor(kind, identity))
            if (!EgressPolicy.isTor(tier)) gate.checkDirect(directOnce)       // a change while connecting: the watch above has cut nothing yet
            log("$method ${route.role} via $tier")
            try {
                val reply = Http.exchange(socket, request, limits, method == "HEAD")
                if (limits.closeDelimited && fired.get()) throw ExchangeFailed(route.role, "it took too long")
                return reply
            } catch (e: Http.HttpError) {
                throw ExchangeFailed(route.role, if (fired.get()) "it took too long" else e.message ?: "a malformed reply")
            } catch (e: IOException) {
                throw ExchangeFailed(route.role, if (fired.get()) "it took too long" else "the connection failed after the request was sent")
            }
        } finally {
            unwatch()
            closeQuietly(holder[1])                             // TLS's own close, still under the deadline
            watchdog.cancel(false)
            closeQuietly(holder[0])
        }
    }

    /** One open line-oriented connection: write a line, read a line (see [converse]). */
    interface LineChannel {
        fun write(line: String)
        /** The next line, at most [maxLineBytes] long; throws IOException when the connection closes first or the line is longer. */
        fun readLine(maxLineBytes: Int): String
    }

    /**
     * A line-oriented exchange (an ElectrumX server's JSON-RPC, one JSON value per line): connect as [send]
     * does (same policy, same Tor route, verified TLS with a fresh context), write every line of
     * [requests] at once, and read exactly [replies] lines back, each at most [maxLineBytes] long.
     * Fails with the same fixed-word errors as [send].
     */
    fun exchangeLines(
        kind: EgressPolicy.TrafficKind,
        route: Route,
        requests: List<String>,
        replies: Int,
        maxLineBytes: Int,
        identity: String = "",
    ): List<String> = converse(kind, route, identity) { ch ->
        ch.write(requests.joinToString("") { it + "\n" }.removeSuffix("\n"))
        val lines = ArrayList<String>()
        repeat(replies) { lines.add(ch.readLine(maxLineBytes)) }
        lines
    }

    /**
     * An interactive line conversation on ONE connection (the absence check binds an answer between two tip
     * reads, so every call of one question rides one connection): connect as [send] does, hand [body] a
     * [LineChannel], close at the end. The whole conversation is under the one deadline. Fails with the same
     * fixed-word errors as [send]; an IOException from [body] is an [ExchangeFailed].
     */
    fun <T> converse(
        kind: EgressPolicy.TrafficKind,
        route: Route,
        identity: String = "",
        body: (LineChannel) -> T,
    ): T {
        gate.check()
        val tier = when (val d = decide(kind, route)) {
            is EgressPolicy.Decision.Blocked -> throw EgressBlocked(d.reason)
            is EgressPolicy.Decision.Use -> d.tier
        }
        val direct = !EgressPolicy.isTor(tier)
        val fired = AtomicBoolean(false)
        val holder = arrayOfNulls<Socket>(2)
        val watchdog = WATCHDOG.schedule({
            fired.set(true)
            abort(holder[0])
        }, deadlineMs, TimeUnit.MILLISECONDS)
        val unwatch = gate.watch { abort(holder[0]) }
        try {
            if (direct) gate.checkDirect()
            val socket = open(tier, route, holder, fired, isolationFor(kind, identity))
            if (direct) gate.checkDirect()
            log("LINES ${route.role} via $tier")
            try {
                val out = socket.getOutputStream()
                val inp = java.io.BufferedInputStream(socket.getInputStream())
                val channel = object : LineChannel {
                    override fun write(line: String) {
                        if (direct) gate.checkDirect() else gate.check()
                        out.write((line + "\n").toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                    override fun readLine(maxLineBytes: Int): String {
                        val buf = java.io.ByteArrayOutputStream()
                        while (true) {
                            val b = inp.read()
                            if (b < 0) throw IOException("the connection closed before the reply was whole")
                            if (b == '\n'.code) break
                            if (buf.size() >= maxLineBytes) throw IOException("a reply line is longer than allowed")
                            buf.write(b)
                        }
                        return buf.toString(Charsets.UTF_8.name())
                    }
                }
                return body(channel)
            } catch (e: IOException) {
                throw ExchangeFailed(route.role, if (fired.get()) "it took too long" else "the connection failed or the reply was not whole")
            }
        } finally {
            unwatch()
            closeQuietly(holder[1])
            watchdog.cancel(false)
            closeQuietly(holder[0])
        }
    }

    /**
     * A connected socket for [route] over [tier], in verified TLS when it is https. [holder] gets
     * each socket as it is made, so the deadline can close it; [fired] says the deadline passed.
     */
    private fun open(tier: EgressPolicy.Tier, route: Route, holder: Array<Socket?>, fired: AtomicBoolean, isolation: String): Socket {
        val endpoint = route.endpoint
        var stage = "the connection failed"
        try {
            val raw = Socket()
            holder[0] = raw
            if (EgressPolicy.isTor(tier)) {
                val proxy = tor() ?: throw EgressBlocked("Tor is not running, so nothing is sent")
                raw.connect(InetSocketAddress(Endpoint.LOOPBACK, proxy.port), connectTimeoutMs)
                // Tor's answer can take as long as the deadline allows (a first rendezvous is slow);
                // the deadline, not this, bounds it.
                raw.soTimeout = deadlineMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                stage = "Tor could not open the stream"
                if (TorGroups.inBackoff(isolation)) throw Socks5.SocksError(Socks5.reason(TorGroups.REPLY_POOL_FULL), TorGroups.REPLY_POOL_FULL)
                try {
                    Socks5.connect(raw, endpoint.host, endpoint.port, proxy.secret, isolation)
                } catch (e: Socks5.SocksError) {
                    if (e.code == TorGroups.REPLY_POOL_FULL) TorGroups.noteRefused(isolation)
                    throw e
                }
                raw.soTimeout = readTimeoutMs
            } else {
                if (endpoint.isOnion) throw EgressBlocked("an onion address is reached only through Tor")
                raw.connect(InetSocketAddress(endpoint.host, endpoint.port), connectTimeoutMs)
                raw.soTimeout = readTimeoutMs
            }
            if (!endpoint.tls) return raw
            stage = "the secure connection could not be set up"
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, trustManagers, null)                    // a fresh context: no resumption
            val tls = ctx.socketFactory.createSocket(raw, endpoint.host, endpoint.port, true) as SSLSocket
            holder[1] = tls
            tls.enabledProtocols = tls.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
            val params = tls.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"           // the host name is checked too
            params.serverNames = listOf(SNIHostName(endpoint.host))       // a DNS name or an onion, never an address
            tls.sslParameters = params
            tls.soTimeout = readTimeoutMs
            tls.startHandshake()
            return tls
        } catch (e: EgressBlocked) {
            throw e
        } catch (e: Socks5.SocksError) {
            throw Unreachable(route.role, if (fired.get()) "it took too long" else e.message ?: stage, e.code)
        } catch (e: SSLException) {
            throw Unreachable(route.role, when {
                fired.get() -> "it took too long"
                causedByCertificate(e) -> "its certificate could not be verified"
                else -> "the secure connection could not be set up"
            })
        } catch (e: IOException) {
            throw Unreachable(route.role, if (fired.get()) "it took too long" else stage)
        } catch (e: RuntimeException) {
            throw Unreachable(route.role, stage)
        }
    }

    /** Whether a TLS failure was the certificate's (not trusted, or not this host's). */
    private fun causedByCertificate(e: Throwable): Boolean {
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth++ < 8) {
            if (c is java.security.cert.CertificateException || c is java.security.cert.CertPathValidatorException) return true
            c = c.cause
        }
        return false
    }

    private fun closeQuietly(socket: Socket?) {
        if (socket == null) return
        try { socket.close() } catch (e: IOException) { log("closing a connection failed") }
    }

    /** Reset [socket] at once: what it still holds to send is dropped, and nothing waits. */
    private fun abort(socket: Socket?) {
        if (socket == null) return
        try { socket.setSoLinger(true, 0) } catch (e: IOException) { /* already closed */ }
        closeQuietly(socket)
    }

    companion object {
        /** One daemon thread that closes a socket when its exchange's deadline passes. */
        private val WATCHDOG = ScheduledThreadPoolExecutor(1) { r ->
            Thread(r, "transport-deadline").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}
