// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import io.github.rexstarbsv.simplysats.core.FakeSocks
import io.github.rexstarbsv.simplysats.core.JsonWriter
import io.github.rexstarbsv.simplysats.core.LoopbackServer
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import io.github.rexstarbsv.simplysats.core.readRequest
import java.util.Random

/** A request the fake host was sent. */
class HostReq(val method: String, val path: String, val body: String, val raw: ByteArray = body.toByteArray(Charsets.UTF_8), val head: String = "") {
    val json: Map<String, Any?> get() = io.github.rexstarbsv.simplysats.core.JsonReader.parseObject(body)
}

/** What the fake host answers. [hangUp]: it reads the request and closes without answering. */
class HostResp(
    val status: Int = 200,
    val body: String = "",
    val type: String = "application/json",
    val location: String? = null,
    val delayMs: Long = 0,
    val hangUp: Boolean = false,
    val extraHeader: String? = null,
    /** The answer's bytes, when it is not text. */
    val raw: ByteArray? = null,
    /** The answer states no length and ends at the close of the connection. */
    val noLength: Boolean = false,
)

/** The host name the test certificate is for. */
const val HOST = "tls.test.invalid"

fun wellKnown(caps: Map<String, String>): String = JsonWriter.write(linkedMapOf("bsvalias" to "1.0", "capabilities" to caps))

fun standardCaps(host: String = HOST): Map<String, String> = linkedMapOf(
    PayMailCaps.P2P_DESTINATION to "https://$host/api/dest/{alias}@{domain.tld}",
    PayMailCaps.P2P_RECEIVE_TX to "https://$host/api/tx/{alias}@{domain.tld}",
    PayMailCaps.P2P_RECEIVE_BEEF to "https://$host/api/beef/{alias}@{domain.tld}",
)

fun destinationBody(vararg outputs: Pair<String, Long>, reference: String = "ref1"): String =
    JsonWriter.write(linkedMapOf("outputs" to outputs.map { linkedMapOf("script" to it.first, "satoshis" to it.second) }, "reference" to reference))

val P2PKH_SCRIPT = "76a914" + "22".repeat(20) + "88ac"

/**
 * A PayMail host behind the test TLS certificate, reached through a fake of the Tor proxy that relays to it, with the real
 * [Transport] and [PayMailClient] in front: every test here runs the client's own network code, with no network.
 * [handler] answers each request; [seen] records them all.
 */
class PayMailRig(
    socksReply: Int = 0x00,
    private val trust: Boolean = true,
    socksReplyForHost: ((String) -> Int)? = null,
    log: (String) -> Unit = {},
    handler: (HostReq) -> HostResp,
) : AutoCloseable {
    val seen = java.util.Collections.synchronizedList(ArrayList<HostReq>())

    val host = LoopbackServer.tls { s ->
        val (head, body) = readRequest(s.getInputStream())
        val line = head.lineSequence().first().split(" ")
        val req = HostReq(line[0], line[1], body.toString(Charsets.UTF_8), body, head)
        seen.add(req)
        val r = handler(req)
        if (r.hangUp) return@tls
        if (r.delayMs > 0) Thread.sleep(r.delayMs)
        val payload = r.raw ?: r.body.toByteArray(Charsets.UTF_8)
        val out = StringBuilder("HTTP/1.1 ${r.status} X\r\nContent-Type: ${r.type}\r\n${if (r.noLength) "" else "Content-Length: ${payload.size}\r\n"}Connection: close\r\n")
        r.location?.let { out.append("Location: $it\r\n") }
        r.extraHeader?.let { out.append("$it\r\n") }
        out.append("\r\n")
        s.getOutputStream().write(out.toString().toByteArray(Charsets.ISO_8859_1) + payload)
        s.getOutputStream().flush()
    }

    val socks = FakeSocks(reply = socksReply, relayTo = host.port, replyForHost = socksReplyForHost)

    val transport = Transport(
        tor = { socks.proxy }, trustManagers = if (trust) LoopbackServer.trustingTestCert() else null,
        connectTimeoutMs = 3_000, readTimeoutMs = 5_000, deadlineMs = 10_000, log = log, gate = NetworkGate.OPEN,
    )

    /** [resolvers] are the DNS-over-HTTPS resolvers of an SRV lookup: by default one, on this rig's host at /dns-query. */
    fun client(
        requestMs: Long = 5_000, totalMs: Long = 20_000, maxBody: Int = 64 * 1024, nanoTime: () -> Long = System::nanoTime,
        resolvers: List<DohResolver> = listOf(DohResolver("https://$HOST")),
    ) = PayMailClient(transport, Random(7), nanoTime, requestMs, totalMs, maxBody, srv = DohSrvResolver(transport, Random(11), resolvers, resolverMs = requestMs))

    /** Every credential the proxy was shown, in order. */
    val credentials: List<String> get() = socks.credentials.map { it.second }

    override fun close() {
        host.close()
        socks.server.close()
    }
}

/** The usual host: the standard capabilities, and a destination of [outputs] for whatever amount is asked, in the sizes given. */
fun usualHost(outputs: (Long) -> String = { sats -> destinationBody(P2PKH_SCRIPT to sats) }): (HostReq) -> HostResp = { req ->
    when {
        req.path == "/.well-known/bsvalias" -> HostResp(body = wellKnown(standardCaps()))
        req.path.startsWith("/api/dest/") -> HostResp(body = outputs(req.json["satoshis"] as Long))
        req.path.startsWith("/api/beef/") || req.path.startsWith("/api/tx/") -> HostResp(body = "{}")
        else -> HostResp(status = 404)
    }
}
