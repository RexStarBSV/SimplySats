// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.EgressPolicy
import io.github.rexstarbsv.simplysats.core.Socks5
import io.github.rexstarbsv.simplysats.core.TorGroups
import io.github.rexstarbsv.simplysats.core.TorProxy
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import io.github.rexstarbsv.simplysats.core.Endpoint as WalletEndpoint

/**
 * [ElectrumTransport] over the bundled Tor's SOCKS5 proxy.
 *
 *  - One circuit per [Circuit]: the SOCKS user name is the proxy's secret and the password the isolation group
 *    [TorGroups.circuitKey], a function of the traffic kind and the token. A new token is a new group, so a new
 *    circuit; the same token never shares one with another token or kind.
 *  - The host name goes to the proxy as a name ([Socks5], address type 3). This device never looks it up.
 *    Only host names are accepted (the rules of [WalletEndpoint.parse]): no address literal, no local name.
 *  - TLS when the endpoint says so: certificate and host name verified (an endpoint with pins is the exception: only
 *    its certificate's key is checked, against the pins, and a mismatch is [Transport.PinMismatch]), TLS 1.2 or 1.3, a fresh context for every
 *    connection so no session is resumed across circuits.
 *  - Policy: the route comes from [EgressPolicy] as address-linking traffic. Tor when it runs. Without Tor, a direct
 *    connection only when [allowances] says the user switched that on; else [Transport.EgressBlocked].
 *  - Circuits: at most [maxLiveCircuits] connections are open at once, kept below the shim's per-identity groups
 *    (11), and a caller that would pass the limit waits for one to close, never gets a refused or shared group.
 *    Idle groups the shim drops by itself. A pool-full reply (a group still held while its stream is torn down) is
 *    retried after a pause with the same token.
 *  - [ElectrumConnection.exchange] writes one line and reads one line within [exchange]'s timeout as a whole (a
 *    server that drips bytes is cut at the deadline), at most the byte cap; a longer line is [LimitExceeded].
 * Failures say what failed in fixed words, never the host. Nothing here logs.
 */
class TorElectrumTransport(
    private val tor: () -> TorProxy?,
    private val allowances: () -> Transport.Allowances = { Transport.Allowances() },
    private val trustManagers: Array<TrustManager>? = null,
    private val connectTimeoutMs: Int = 30_000,
    /** Bounds Tor's answer, the TLS handshake and the rest of opening, as a whole (a dead network is felt after this, not after minutes). */
    private val openDeadlineMs: Long = 60_000,
    private val maxLiveCircuits: Int = MAX_LIVE_CIRCUITS,
    private val slotWaitMs: Long = 120_000,
    private val poolFullRetries: Int = 4,
    private val poolFullPauseMs: Long = 1_000,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    /** Asked before a connection is opened and before every exchange on one; a direct connection is cut when the mode changes. */
    private val gate: NetworkGate = NetworkGate.CLOSED,
) : ElectrumTransport {

    init {
        require(maxLiveCircuits in 1..MAX_LIVE_CIRCUITS) { "live circuits are 1 to $MAX_LIVE_CIRCUITS" }
    }

    private val slots = Semaphore(maxLiveCircuits, true)

    /** How many connections are open now (tests). */
    val liveCircuits: Int get() = maxLiveCircuits - slots.availablePermits()

    override fun open(endpoint: Endpoint, circuit: Circuit): ElectrumConnection {
        gate.check()
        val target = try {
            WalletEndpoint.parse((if (endpoint.tls) "https://" else "http://") + endpoint.host + ":" + endpoint.port)
        } catch (e: WalletEndpoint.EndpointError) {
            throw Transport.Unreachable(ROLE, "the server's address is not one this wallet connects to")
        }
        val broadcast = circuit.traffic == Traffic.BROADCAST
        val tier = when (val d = decide(target, broadcast)) {
            is EgressPolicy.Decision.Blocked -> throw Transport.EgressBlocked(d.reason)
            is EgressPolicy.Decision.Use -> d.tier
        }
        val viaTor = EgressPolicy.isTor(tier)
        val isolation = TorGroups.circuitKey(circuit.traffic.name, circuit.token, if (broadcast) TorGroups.BROADCAST else TorGroups.LOOKUP)
        if (viaTor && !slots.tryAcquire(slotWaitMs, TimeUnit.MILLISECONDS)) {
            throw Transport.Unreachable(ROLE, "every Tor circuit is in use")
        }
        val fired = AtomicBoolean(false)
        val holder = arrayOfNulls<Socket>(2)
        val watchdog = WATCHDOG.schedule({ fired.set(true); abort(holder[0]) }, openDeadlineMs, TimeUnit.MILLISECONDS)
        val unwatch = gate.watch { abort(holder[0]) }
        var done = false
        try {
            if (!viaTor) gate.checkDirect()
            val socket = connect(viaTor, target, endpoint, isolation, holder, fired)
            if (!viaTor) gate.checkDirect()      // a change while connecting: the watch had no socket to cut yet
            done = true
            return Connection(socket, holder[0]!!, if (viaTor) slots else null, gate, viaTor, unwatch)
        } finally {
            watchdog.cancel(false)
            if (!done) {
                unwatch()
                closeQuietly(holder[1])
                closeQuietly(holder[0])
                if (viaTor) slots.release()
            }
        }
    }

    private fun decide(target: WalletEndpoint, broadcast: Boolean): EgressPolicy.Decision {
        val a = allowances()
        val cfg = EgressPolicy.Config(torReady = tor() != null, allowClearnetHeaders = a.clearnetHeaders, allowClearnetLinking = a.clearnetLinking)
        val kind = if (broadcast) EgressPolicy.TrafficKind.BROADCAST else EgressPolicy.TrafficKind.ADDRESS_LINKING
        return EgressPolicy.tierFor(kind, target, own = false, cfg = cfg)
    }

    private fun connect(viaTor: Boolean, target: WalletEndpoint, endpoint: Endpoint, isolation: String,
                        holder: Array<Socket?>, fired: AtomicBoolean): Socket {
        var stage = "the connection failed"
        try {
            var attempt = 0
            var raw: Socket
            while (true) {
                raw = Socket()
                holder[0] = raw
                if (!viaTor) {
                    raw.connect(InetSocketAddress(target.host, target.port), connectTimeoutMs)
                    break
                }
                val proxy = tor() ?: throw Transport.EgressBlocked("Tor is not running, so nothing is sent")
                raw.connect(InetSocketAddress(WalletEndpoint.LOOPBACK, proxy.port), connectTimeoutMs)
                raw.soTimeout = openDeadlineMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                stage = "Tor could not open the stream"
                try {
                    Socks5.connect(raw, target.host, target.port, proxy.secret, isolation)
                    break
                } catch (e: Socks5.SocksError) {
                    if (e.code != TorGroups.REPLY_POOL_FULL || attempt++ >= poolFullRetries || fired.get()) throw e
                    closeQuietly(raw)
                    sleeper(poolFullPauseMs)
                }
            }
            if (!endpoint.tls) return raw
            stage = "the secure connection could not be set up"
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, if (endpoint.pins.isEmpty()) trustManagers else arrayOf(PinnedTrust(endpoint.pins)), null)
            val tls = ctx.socketFactory.createSocket(raw, target.host, target.port, true) as SSLSocket
            holder[1] = tls
            tls.enabledProtocols = tls.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
            val params = tls.sslParameters
            params.endpointIdentificationAlgorithm = if (endpoint.pins.isEmpty()) "HTTPS" else null
            params.serverNames = listOf(SNIHostName(target.host))
            tls.sslParameters = params
            tls.soTimeout = openDeadlineMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            tls.startHandshake()
            return tls
        } catch (e: Transport.EgressBlocked) {
            throw e
        } catch (e: Socks5.SocksError) {
            throw Transport.Unreachable(ROLE, if (fired.get()) "it took too long" else e.message ?: stage, e.code)
        } catch (e: SSLException) {
            if (!fired.get() && causedBy<PinMismatchException>(e)) throw Transport.PinMismatch(ROLE)
            throw Transport.Unreachable(ROLE, when {
                fired.get() -> "it took too long"
                causedByCertificate(e) -> "its certificate could not be verified"
                else -> "the secure connection could not be set up"
            })
        } catch (e: IOException) {
            throw Transport.Unreachable(ROLE, if (fired.get()) "it took too long" else stage)
        } catch (e: RuntimeException) {
            throw Transport.Unreachable(ROLE, stage)
        }
    }

    private class Connection(
        private val io: Socket, private val tcp: Socket, private val slots: Semaphore?, private val gate: NetworkGate,
        private val viaTor: Boolean, private val unwatch: () -> Unit,
    ) : ElectrumConnection {
        private val input = BufferedInputStream(io.getInputStream(), 8192)
        private val closed = AtomicBoolean(false)

        override fun exchange(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): ByteArray {
            if (closed.get()) throw IOException("the connection is closed")
            if (viaTor) gate.check() else gate.checkDirect()
            if (request.any { it == '\n'.code.toByte() || it == '\r'.code.toByte() }) throw IOException("a request is one line")
            require(timeoutMs > 0 && maxResponseBytes > 0) { "a timeout and a byte cap are needed" }
            val fired = AtomicBoolean(false)
            val deadline = System.nanoTime() + timeoutMs * 1_000_000
            val watchdog = WATCHDOG.schedule({ fired.set(true); abort(tcp) }, timeoutMs, TimeUnit.MILLISECONDS)
            try {
                val out = io.getOutputStream()
                out.write(request + byteArrayOf('\n'.code.toByte()))
                out.flush()
                val line = ByteArrayOutputStream()
                while (true) {
                    val left = (deadline - System.nanoTime()) / 1_000_000
                    if (left <= 0) throw SocketTimeoutException("timed out")
                    io.soTimeout = left.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    val b = input.read()
                    if (b < 0) throw IOException("the connection closed before the reply was whole")
                    if (b == '\n'.code) break
                    if (line.size() >= maxResponseBytes) throw ReplyTooLarge()
                    line.write(b)
                }
                val bytes = line.toByteArray()
                return if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.copyOf(bytes.size - 1) else bytes
            } catch (e: ElectrumException) {
                throw e
            } catch (e: IOException) {
                if (fired.get() || e is SocketTimeoutException) throw SocketTimeoutException("timed out")
                throw IOException("the connection failed")
            } finally {
                watchdog.cancel(false)
            }
        }

        /** The reply line as a stream: bytes as they arrive, the end at the line end, the cap and the time held on every read. */
        override fun exchangeStream(request: ByteArray, timeoutMs: Long, maxResponseBytes: Int): java.io.InputStream {
            if (closed.get()) throw IOException("the connection is closed")
            if (viaTor) gate.check() else gate.checkDirect()
            if (request.any { it == '\n'.code.toByte() || it == '\r'.code.toByte() }) throw IOException("a request is one line")
            require(timeoutMs > 0 && maxResponseBytes > 0) { "a timeout and a byte cap are needed" }
            // no byte for timeoutMs ends the read; the whole of it may take as long as a slow link needs for the largest reply allowed
            val total = maxOf(timeoutMs, maxResponseBytes.toLong() / MIN_STREAM_BYTES_PER_SECOND * 1000)
            val deadline = System.nanoTime() + total * 1_000_000
            try {
                val out = io.getOutputStream()
                out.write(request + byteArrayOf('\n'.code.toByte()))
                out.flush()
            } catch (e: IOException) {
                throw IOException("the connection failed")
            }
            return object : java.io.InputStream() {
                var count = 0L
                var pending = -1                       // one byte held back: a CR before the line end is not part of the line
                var ended = false
                val blk = ByteArray(16_384)             // read a block at a time: one timeout setting and one call a block, not a byte
                var bp = 0
                var bl = 0

                private fun next(): Int {
                    if (bp < bl) return blk[bp++].toInt() and 0xff
                    val left = (deadline - System.nanoTime()) / 1_000_000
                    if (left <= 0) throw SocketTimeoutException("timed out")
                    try {
                        io.soTimeout = minOf(left, timeoutMs).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        val k = input.read(blk, 0, blk.size)
                        if (k < 0) throw IOException("the connection closed before the reply was whole")
                        bl = k; bp = 0
                        return next()
                    } catch (e: SocketTimeoutException) {
                        throw e
                    } catch (e: IOException) {
                        if (System.nanoTime() >= deadline) throw SocketTimeoutException("timed out")
                        throw IOException("the connection failed")
                    }
                }

                override fun read(): Int {
                    if (ended) return -1
                    while (true) {
                        val b = next()
                        if (b == '\n'.code) {
                            ended = true
                            if (pending >= 0 && pending != '\r'.code) { val p = pending; pending = -1; return p }
                            pending = -1
                            return -1
                        }
                        if (count >= maxResponseBytes) throw ReplyTooLarge()
                        val give = pending
                        pending = b
                        if (give >= 0) { count++; return give }
                    }
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (len == 0) return 0
                    var n = 0
                    while (n < len) {
                        val c = read()
                        if (c < 0) return if (n == 0) -1 else n
                        b[off + n++] = c.toByte()
                        if (bp >= bl) break
                    }
                    return n
                }
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            unwatch()
            if (viaTor) abort(tcp) else closeQuietly(tcp)
            slots?.release()
        }
    }

    private inline fun <reified T : Throwable> causedBy(e: Throwable): Boolean {
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth++ < 8) {
            if (c is T) return true
            c = c.cause
        }
        return false
    }

    private fun causedByCertificate(e: Throwable): Boolean {
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth++ < 8) {
            if (c is java.security.cert.CertificateException || c is java.security.cert.CertPathValidatorException) return true
            c = c.cause
        }
        return false
    }

    companion object {
        /** Below the shim's 11 per-identity groups: a pass never holds more circuits than the shim will serve. */
        const val MAX_LIVE_CIRCUITS = 10
        private const val ROLE = "lookup"

        private val WATCHDOG = ScheduledThreadPoolExecutor(1) { r ->
            Thread(r, "electrum-deadline").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }

        private fun closeQuietly(socket: Socket?) {
            try { socket?.close() } catch (e: IOException) { /* nothing to say */ }
        }

        /** Reset [socket] at once: what it still holds to send is dropped, and nothing waits on it. */
        private fun abort(socket: Socket?) {
            if (socket == null) return
            try { socket.setSoLinger(true, 0) } catch (e: IOException) { /* already closed */ }
            closeQuietly(socket)
        }
    }
}
