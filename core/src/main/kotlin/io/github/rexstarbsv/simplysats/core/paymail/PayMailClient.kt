// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Broadcaster
import io.github.rexstarbsv.simplysats.core.EgressPolicy
import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Http
import io.github.rexstarbsv.simplysats.core.Json
import io.github.rexstarbsv.simplysats.core.JsonWriter
import io.github.rexstarbsv.simplysats.core.Route
import io.github.rexstarbsv.simplysats.core.Socks5
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.TorGroups
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.security.SecureRandom
import java.util.Random

/**
 * The PayMail side of a payment (BSV Alias, send only), over the one [Transport] and a credential of its own
 * ([EgressPolicy.TrafficKind.PAYMAIL], one Tor circuit per payment, never a lookup's or a broadcast's):
 *  - a v3 onion host is reached only through Tor, never direct, and is asked over plain http (port 80) first, https only if that port
 *    is refused; a redirect from an onion is never followed, and every template of an onion must name that onion exactly;
 *  - discovery of a clearnet host is `https://<domain>/.well-known/bsvalias` first. Only when that gives no PayMail document (a 404 or
 *    410, an HTML page, an answer that is not JSON, one over the size cap, a name Tor cannot resolve) and the request goes through Tor, the
 *    domain's `_bsvalias._tcp` SRV record is looked up by DNS over HTTPS through Tor ([SrvResolver]; Cloudflare, then Quad9, whose reply states no length and is read to the server's close under the size and time caps, a cut one failing); the host it names must be the domain or
 *    under it, is fetched at `https://<host>:443/.well-known/bsvalias`, and its templates must stay on it or under it;
 *  - TLS is verified against the platform's trust anchors by the transport; a redirect is followed only to the same host
 *    over https, at most [MAX_REDIRECTS] times, and a POST is never re-sent as another kind of request;
 *  - every answer is capped in bytes ([maxBody]) and in time ([requestMs] each, [totalMs] for the conversation);
 *  - the P2P payment destination, receive-transaction and receive-BEEF templates are filled in and must stay on the
 *    PayMail domain or a subdomain of it ([PayMailTemplate]);
 *  - a host without the P2P destination is asked for its basic destination instead, and only a plain P2PKH answer is used.
 * What the host says is never shown as the host says it, except a rejection's words cut to one printable line.
 */
class PayMailClient(
    private val transport: Transport,
    private val random: Random = SecureRandom(),
    private val nanoTime: () -> Long = System::nanoTime,
    private val requestMs: Long = 45_000,
    private val totalMs: Long = 120_000,
    private val maxBody: Int = 64 * 1024,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    private val addressVersion: Int = Address.P2PKH_MAINNET,
    private val srv: SrvResolver = DohSrvResolver(transport, random),
) : PayMailHost {

    private class Ctx(val domain: String, val direct: Boolean, val circuit: String, val startedNanos: Long) {
        val onion: Boolean get() = Endpoint.isV3Onion(domain)
    }

    /** The host's capabilities, the host its templates must stay on or under, and the host named by DNS when it was. */
    private class Found(val caps: Map<String, String>, val scope: String, val viaDns: String?)

    /** Discovery at the domain's own address gave no PayMail document in a way a DNS SRV record may answer; [fallback] is what is said when there is none. */
    private class NeedsDns(val fallback: IOException) : RuntimeException(null, null, false, false)

    override fun offer(name: PayMailName, sats: Long, direct: Boolean): PayMailOffer {
        if (name.isOnion && direct) throw PayMailFailure(PayMailProblem.ONION_NEEDS_TOR)
        val token = Hex.encode(ByteArray(16).also { random.nextBytes(it) })
        val ctx = Ctx(name.domain, direct, TorGroups.tag("paymail\u0000$token"), nanoTime())
        val found = discover(ctx)
        val caps = found.caps
        if (PayMailCaps.P2P_DESTINATION !in caps) return basicOffer(ctx, found, name, sats, direct)
        val dest = PayMailTemplate.expand(caps.getValue(PayMailCaps.P2P_DESTINATION), name, found.scope)
        val rawRoute = caps[PayMailCaps.P2P_RECEIVE_TX]?.let { PayMailTemplate.expand(it, name, found.scope) }
        val beefRoute = caps[PayMailCaps.P2P_RECEIVE_BEEF]?.let { PayMailTemplate.expand(it, name, found.scope) }
        if (rawRoute == null && beefRoute == null) throw PayMailFailure(PayMailProblem.NO_RECEIVE_ROUTE)
        val resp = call(ctx, "POST", dest, JsonWriter.write(mapOf("satoshis" to sats)).toByteArray(Charsets.UTF_8))
        when {
            resp.status == 403 || resp.status == 451 -> blocked(ctx)
            resp.status !in 200..201 -> throw PayMailFailure(if (resp.status in 400..499) PayMailProblem.HOST_DECLINED else PayMailProblem.UNREACHABLE)
        }
        val obj = PayMailHost.parseObject(resp.body)
        val outputs = PayMailHost.checkOutputs(obj["outputs"], sats)
        val reference = PayMailHost.checkReference(obj["reference"])
        return PayMailOffer(name, sats, outputs, reference, rawRoute, beefRoute, ctx.circuit, direct, viaDns = found.viaDns)
    }

    /**
     * The fallback for a host that lists no P2P destination: one request to its basic destination, whose answer must be
     * one plain P2PKH output. The request carries a placeholder sender handle and the time, no amount and no signature, and
     * is asked once; the host is told nothing of the transaction afterwards.
     */
    private fun basicOffer(ctx: Ctx, found: Found, name: PayMailName, sats: Long, direct: Boolean): PayMailOffer {
        val dest = PayMailTemplate.expand(found.caps[PayMailCaps.BASIC_DESTINATION] ?: throw PayMailFailure(PayMailProblem.NO_P2P_DESTINATION), name, found.scope)
        val dt = java.time.Instant.ofEpochMilli(wallClockMs()).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString()
        val resp = call(ctx, "POST", dest, JsonWriter.write(linkedMapOf("senderHandle" to BASIC_SENDER_HANDLE, "dt" to dt)).toByteArray(Charsets.UTF_8))
        when {
            resp.status == 403 || resp.status == 451 -> blocked(ctx)
            resp.status !in 200..201 -> throw PayMailFailure(if (resp.status in 400..499) PayMailProblem.HOST_DECLINED else PayMailProblem.UNREACHABLE)
        }
        val outputs = PayMailHost.checkBasicAnswer(PayMailHost.parseObject(resp.body), sats, addressVersion)
        return PayMailOffer(name, sats, outputs, "", null, null, ctx.circuit, direct, basic = true, viaDns = found.viaDns)
    }

    private fun discover(ctx: Ctx): Found {
        val caps = try { wellKnown(ctx, ctx.domain, askDns = !ctx.onion && !ctx.direct) } catch (e: NeedsDns) { return viaDns(ctx, e.fallback) }
        return Found(caps, ctx.domain, null)
    }

    /**
     * The domain's PayMail host from its SRV record, only through Tor and only when the payment is not to go direct. The host
     * must be the domain or a subdomain of it: a DNS answer alone never sends a payment to another party's host.
     */
    private fun viaDns(ctx: Ctx, fallback: IOException): Found {
        if (ctx.direct) throw PayMailFailure(PayMailProblem.DNS_NEEDS_TOR)
        val target = try {
            srv.lookup(ctx.domain, TorGroups.tag("paymail-dns\u0000${ctx.circuit}")) { totalMs - (nanoTime() - ctx.startedNanos) / 1_000_000 }
        } catch (e: RuntimeException) {
            // nothing from the DNS path may escape as a crash: whatever went wrong, the lookup did not work
            throw PayMailFailure(PayMailProblem.DNS_LOOKUP_FAILED)
        } catch (e: SrvFailure) {
            throw when (e.kind) {
                SrvFailure.Kind.NEEDS_TOR -> PayMailFailure(PayMailProblem.DNS_NEEDS_TOR)
                SrvFailure.Kind.NO_RECORD -> fallback
                SrvFailure.Kind.REFUSED -> PayMailFailure(PayMailProblem.DNS_TARGET_REFUSED)
                SrvFailure.Kind.FAILED -> PayMailFailure(PayMailProblem.DNS_LOOKUP_FAILED)
            }
        }
        if (!DnsSrv.isPlainHostName(target) || (target != ctx.domain && !target.endsWith(".${ctx.domain}"))) throw PayMailFailure(PayMailProblem.DNS_TARGET_REFUSED)
        return Found(wellKnown(ctx, target, askDns = false), target, target)
    }

    /**
     * The capabilities of the PayMail document at [host]. With [askDns], what a DNS record may answer (a 404 or 410, an HTML page, an
     * answer that is not JSON, one over the size cap, a name Tor cannot resolve) is not an error yet: it is [NeedsDns].
     */
    private fun wellKnown(ctx: Ctx, host: String, askDns: Boolean): Map<String, String> {
        val resp = if (!ctx.onion) {
            try {
                call(ctx, "GET", HostUrl(host, WELL_KNOWN), null, nameHint = askDns)
            } catch (e: PayMailFailure) {
                if (askDns && e.problem == PayMailProblem.TOO_BIG) throw NeedsDns(PayMailFailure(PayMailProblem.NOT_PAYMAIL))
                throw e
            }
        } else {
            // an onion is asked over plain http (port 80, inside Tor's own encryption) first; https only if that port is refused
            try {
                call(ctx, "GET", HostUrl(host, WELL_KNOWN, tls = false), null, nameHint = false)
            } catch (e: PayMailFailure) {
                if (!e.refused) throw e
                call(ctx, "GET", HostUrl(host, WELL_KNOWN), null, nameHint = false)
            }
        }
        when {
            resp.status == 404 || resp.status == 410 -> {
                val no = PayMailFailure(PayMailProblem.NOT_PAYMAIL)
                throw if (askDns) NeedsDns(no) else no
            }
            resp.status == 403 || resp.status == 451 -> blocked(ctx, declineOnly = !askDns)
            resp.status == 503 -> throw PayMailFailure(PayMailProblem.UNREACHABLE)
            !resp.ok -> throw PayMailFailure(PayMailProblem.NOT_PAYMAIL)
        }
        val document = try {
            PayMailHost.parseObject(resp.body)
        } catch (e: PayMailFailure) {
            throw if (askDns) NeedsDns(e) else e
        }
        val caps = document["capabilities"] as? Map<*, *> ?: throw PayMailFailure(PayMailProblem.NOT_PAYMAIL)
        return buildMap {
            for (id in listOf(PayMailCaps.P2P_DESTINATION, PayMailCaps.P2P_RECEIVE_TX, PayMailCaps.P2P_RECEIVE_BEEF, PayMailCaps.BASIC_DESTINATION)) {
                if (id !in caps) continue
                // a basic destination that is not a template (a host may list it as false) counts as not offered
                if (id == PayMailCaps.BASIC_DESTINATION && caps[id] !is String) continue
                put(id, caps[id] as? String ?: throw PayMailFailure(PayMailProblem.BAD_TEMPLATE))
            }
        }
    }

    /** A host that turns Tor away: the caller may offer the guarded direct route; a host that turns a direct request away just declined. An onion has no direct route. */
    private fun blocked(ctx: Ctx, declineOnly: Boolean = false): Nothing = throw blockedFailure(ctx, declineOnly)

    /** What [blocked] throws. A host reached through its DNS record is only declined: the direct route is for the domain's own address. */
    private fun blockedFailure(ctx: Ctx, declineOnly: Boolean = false): IOException =
        if (ctx.direct || ctx.onion || declineOnly) PayMailFailure(PayMailProblem.HOST_DECLINED) else PayMailTorRefused()

    override fun submit(offer: PayMailOffer, txid: String, rawHex: String, beefHex: String?): HostAnswer {
        val ctx = Ctx(offer.name.domain, offer.direct, offer.circuit, nanoTime())
        var answer: HostAnswer? = null
        if (beefHex != null && offer.receiveBeef != null) {
            answer = post(ctx, offer.receiveBeef, "beef", beefHex, offer.reference, txid)
            if (answer !is HostAnswer.Rejected) return answer
        }
        if (offer.receiveTx != null) return afterRefusal(answer, post(ctx, offer.receiveTx, "hex", rawHex, offer.reference, txid))
        return answer ?: HostAnswer.Lost(false)
    }

    private fun post(ctx: Ctx, url: HostUrl, field: String, hex: String, reference: String, txid: String): HostAnswer {
        var answer = postOnce(ctx, url, field, hex, reference, txid, note = false)
        if (answer is HostAnswer.Rejected && "note" in answer.said.lowercase()) {
            answer = afterRefusal(answer, postOnce(ctx, url, field, hex, reference, txid, note = true))
        }
        return answer
    }

    /** A host that refused an earlier request has the signed bytes, so a later request that never reached it does not make it "never had it". */
    private fun afterRefusal(earlier: HostAnswer?, later: HostAnswer): HostAnswer =
        if (earlier is HostAnswer.Rejected && later is HostAnswer.Lost && !later.mayHold) HostAnswer.Lost(true) else later

    private fun postOnce(ctx: Ctx, url: HostUrl, field: String, hex: String, reference: String, txid: String, note: Boolean): HostAnswer {
        val metadata: Map<String, Any?> = if (note) mapOf("note" to NEUTRAL_NOTE) else emptyMap()
        val body = JsonWriter.write(linkedMapOf(field to hex, "metadata" to metadata, "reference" to reference)).toByteArray(Charsets.UTF_8)
        val resp = try {
            call(ctx, "POST", url, body)
        } catch (e: PayMailTorRefused) {
            return HostAnswer.Lost(false)
        } catch (e: PayMailFailure) {
            return HostAnswer.Lost(e.requestSent)
        }
        return when {
            resp.ok -> {
                val said = try { Json.parse(resp.body) as? Map<*, *> } catch (e: Json.JsonException) { null }
                val theirs = (said?.get("txid") as? String)?.lowercase()
                if (theirs != null && theirs != txid) HostAnswer.Lost(true) else HostAnswer.Accepted(theirs)
            }
            resp.status in 400..499 && resp.status !in LATER -> HostAnswer.Rejected(Broadcaster.said(sayingOf(resp)) ?: "")
            else -> HostAnswer.Lost(true)
        }
    }

    /** The host's own reason, as far as it is plain text: a JSON `message` or `error`, else the start of the body. */
    private fun sayingOf(resp: Http.Response): String = try {
        val m = try { Json.parse(resp.body) as? Map<*, *> } catch (e: Json.JsonException) { null }
        (m?.get("message") ?: m?.get("error") ?: m?.get("reason"))?.toString() ?: resp.text().take(200)
    } catch (e: Exception) {
        ""
    }

    private fun call(ctx: Ctx, method: String, first: HostUrl, body: ByteArray?, nameHint: Boolean = false): Http.Response {
        var url = first
        var redirects = 0
        val headers = if (body != null) mapOf("Accept" to "application/json", "Content-Type" to "application/json") else mapOf("Accept" to "application/json")
        while (true) {
            val left = totalMs - (nanoTime() - ctx.startedNanos) / 1_000_000
            val held = body != null && redirects > 0
            if (left <= 0) throw PayMailFailure(PayMailProblem.TOO_SLOW, requestSent = held)
            val route = Route(Endpoint.parse("${if (url.tls) "https" else "http"}://${url.host}"), own = false, role = "paymail")
            val resp = try {
                transport.send(EgressPolicy.TrafficKind.PAYMAIL, route, method, url.path, headers, body,
                    Http.Limits(maxHeaderBytes = 16 * 1024, maxBodyBytes = maxBody), ctx.circuit, ctx.direct, minOf(requestMs, left))
            } catch (e: Transport.EgressBlocked) {
                throw PayMailFailure(if (ctx.onion) PayMailProblem.ONION_NEEDS_TOR else PayMailProblem.NO_ROUTE, requestSent = held)
            } catch (e: Transport.Unreachable) {
                if (held) throw PayMailFailure(if (e.message.orEmpty().endsWith("it took too long")) PayMailProblem.TOO_SLOW else PayMailProblem.UNREACHABLE, requestSent = true)
                if (ctx.onion) throw PayMailFailure(PayMailProblem.ONION_NOT_ANSWERING, refused = Socks5.isRefusal(e.socksCode))
                throw when {
                    !ctx.direct && e.socksCode == SOCKS_HOST_UNREACHABLE && nameHint -> throw NeedsDns(PayMailFailure(PayMailProblem.NOT_PAYMAIL))
                    !ctx.direct && Socks5.isRefusal(e.socksCode) -> PayMailTorRefused()
                    e.message.orEmpty().endsWith("it took too long") -> PayMailFailure(PayMailProblem.TOO_SLOW)
                    else -> PayMailFailure(PayMailProblem.UNREACHABLE)
                }
            } catch (e: Transport.ExchangeFailed) {
                val said = e.message.orEmpty()
                throw PayMailFailure(when {
                    said.endsWith("it took too long") -> PayMailProblem.TOO_SLOW
                    "longer than" in said -> PayMailProblem.TOO_BIG
                    else -> PayMailProblem.BAD_ANSWER
                }, requestSent = true)
            } catch (e: Http.HttpError) {
                throw PayMailFailure(PayMailProblem.BAD_TEMPLATE, requestSent = held)
            }
            if (resp.status !in REDIRECTS) return resp
            if (ctx.onion) throw PayMailFailure(PayMailProblem.BAD_REDIRECT, requestSent = body != null)
            // A redirect is followed to the same host over https only; a POST is never repeated as another request.
            if (method != "GET" && resp.status !in KEEP_METHOD) throw PayMailFailure(PayMailProblem.BAD_REDIRECT, requestSent = true)
            if (++redirects > MAX_REDIRECTS) throw PayMailFailure(PayMailProblem.TOO_MANY_REDIRECTS, requestSent = body != null)
            url = redirectTarget(url, resp.header("location"), body != null)
        }
    }

    private fun redirectTarget(from: HostUrl, location: String?, sent: Boolean): HostUrl {
        val bad = PayMailFailure(PayMailProblem.BAD_REDIRECT, requestSent = sent)
        if (location == null || location.isEmpty() || location.length > 2048) throw bad
        val target = try { URI("https://" + from.host + from.path).resolve(location) } catch (e: URISyntaxException) { throw bad } catch (e: IllegalArgumentException) { throw bad }
        if (!"https".equals(target.scheme, ignoreCase = true) || target.rawUserInfo != null || target.rawFragment != null) throw bad
        if (target.host?.lowercase() != from.host || (target.port != -1 && target.port != 443)) throw bad
        val path = (target.rawPath ?: "").ifEmpty { "/" }
        return HostUrl(from.host, if (target.rawQuery != null) path + "?" + target.rawQuery else path)
    }

    companion object {
        const val MAX_REDIRECTS = 3
        private const val WELL_KNOWN = "/.well-known/bsvalias"

        /** The wallet has no PayMail handle, and real basic hosts refuse a request without one: this fixed placeholder identifies nothing. */
        const val BASIC_SENDER_HANDLE = "anonymous@invalid.invalid"
        /** The one note a host that insists on a note gets: it names no person and no wallet. */
        const val NEUTRAL_NOTE = "Payment"
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        private val KEEP_METHOD = setOf(307, 308)
        /** Answers that mean "not now", not "no": the host did not judge the payment. */
        private val LATER = setOf(408, 425, 429)
        private const val SOCKS_HOST_UNREACHABLE = 0x04
    }
}
