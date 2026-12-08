// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import io.github.rexstarbsv.simplysats.core.EgressPolicy
import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.Http
import io.github.rexstarbsv.simplysats.core.Route
import io.github.rexstarbsv.simplysats.core.Transport
import java.util.Random

/** Finds the host a domain publishes for PayMail in a DNS SRV record. */
fun interface SrvResolver {
    /**
     * The host name in the domain's `_bsvalias._tcp` SRV record (port 443). [circuit] is the Tor credential tag for the
     * lookup, and [leftMs] the time the whole payment has left. Throws [SrvFailure].
     */
    fun lookup(domain: String, circuit: String, leftMs: () -> Long): String
}

/** A DNS-over-HTTPS resolver: [origin] is its scheme and host (plain http only for a v3 onion), [path] its query path. */
data class DohResolver(val origin: String, val path: String = "/dns-query")

/**
 * The SRV lookup, by DNS over HTTPS (RFC 8484, a POST of `application/dns-message`) and only through Tor:
 *  - the resolvers are asked in order, each with its own time and size limit; a resolver that cannot be reached, answers
 *    late, answers badly or says SERVFAIL hands over to the next; a resolver that says the record does not exist ends it;
 *  - with Tor not running nothing is sent: never the system resolver, never UDP, never a clearnet fallback;
 *  - a resolver's reply may state no length (Quad9's does not): it is then read to the server's close, within the size cap
 *    and the time limit, and a reply cut short fails (the DNS message is checked whole when parsed);
 *  - nothing is cached and no name is logged.
 * Which resolver sees which name: the first sees every name asked, the others only those it could not answer.
 */
class DohSrvResolver(
    private val transport: Transport,
    private val random: Random,
    private val resolvers: List<DohResolver> = BUILT_IN,
    private val resolverMs: Long = 20_000,
    private val maxAnswer: Int = 4096,
) : SrvResolver {

    override fun lookup(domain: String, circuit: String, leftMs: () -> Long): String {
        if (!DnsSrv.fits(domain)) throw SrvFailure(SrvFailure.Kind.FAILED)
        val name = DnsSrv.serviceName(domain)
        for (r in resolvers) {
            val left = leftMs()
            if (left <= 0) break
            val route = Route(Endpoint.parse(r.origin), own = false, role = "dns")
            val tier = (transport.decide(EgressPolicy.TrafficKind.PAYMAIL, route, false) as? EgressPolicy.Decision.Use)?.tier
            if (tier == null || !EgressPolicy.isTor(tier)) throw SrvFailure(SrvFailure.Kind.NEEDS_TOR)
            val id = random.nextInt(0x10000)
            val resp = try {
                transport.send(EgressPolicy.TrafficKind.PAYMAIL, route, "POST", r.path,
                    mapOf("Content-Type" to DNS_MESSAGE, "Accept" to DNS_MESSAGE), DnsSrv.buildQuery(name, id),
                    Http.Limits(maxHeaderBytes = 16 * 1024, maxBodyBytes = maxAnswer, closeDelimited = true), circuit, false, minOf(resolverMs, left), torOnly = true)
            } catch (e: Transport.EgressBlocked) {
                throw SrvFailure(SrvFailure.Kind.NEEDS_TOR)
            } catch (e: Transport.Unreachable) {
                continue
            } catch (e: Transport.ExchangeFailed) {
                continue
            } catch (e: Http.HttpError) {
                continue
            }
            if (resp.status != 200 || resp.header("content-type")?.lowercase()?.substringBefore(';')?.trim() != DNS_MESSAGE) continue
            val answer = try { DnsSrv.parse(resp.body, name, id) } catch (e: DnsFormatException) { continue }
            when (answer) {
                is SrvAnswer.NoRecord -> throw SrvFailure(SrvFailure.Kind.NO_RECORD)
                is SrvAnswer.ServerFailure -> continue
                is SrvAnswer.Records -> return DnsSrv.choose(answer.records, random, domain)
            }
        }
        throw SrvFailure(SrvFailure.Kind.FAILED)
    }

    companion object {
        const val DNS_MESSAGE = "application/dns-message"

        /**
         * The built-in resolvers, in the order they are asked, all over Tor with https and the platform's trust: Cloudflare's,
         * then Quad9's. The first sees every name looked up and the exit address of a Tor circuit, not the phone's; the second
         * sees a name only when the first could not answer. Cloudflare's onion resolver did not answer over Tor in a live
         * check, so it is not listed.
         */
        val BUILT_IN: List<DohResolver> = listOf(
            DohResolver("https://cloudflare-dns.com"),
            DohResolver("https://dns.quad9.net"),
        )
    }
}
