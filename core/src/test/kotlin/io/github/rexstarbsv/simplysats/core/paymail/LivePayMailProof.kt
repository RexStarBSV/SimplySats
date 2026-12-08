// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import io.github.rexstarbsv.simplysats.core.EgressPolicy
import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.Http
import io.github.rexstarbsv.simplysats.core.Route
import io.github.rexstarbsv.simplysats.core.TorGroups
import io.github.rexstarbsv.simplysats.core.TorProxy
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import java.io.File
import java.security.SecureRandom
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Opt-in proof against real PayMail hosts, through a local Tor SOCKS proxy only. Refuses to run unless SIMPLYSATS_LIVE=1.
 * Run it by its main (the Gradle build drops SIMPLYSATS_* variables from test processes, so the JUnit wrapper skips under Gradle).
 * Needs SIMPLYSATS_TOR_PORT (a running Tor's SocksPort on 127.0.0.1) and writes its findings to SIMPLYSATS_LIVE_OUT.
 * Made-up aliases only; no signed request and no transaction is ever sent.
 */
object LivePayMailProof {
    private val hosts = listOf("simply.cash", "relayx.io", "twetch.com", "handcash.io")

    /** The production transport, recording every exchange and refusing anything that is not Tor-only. */
    private class Recording(tor: () -> TorProxy?, log: (String) -> Unit) : Transport(
        tor = tor, connectTimeoutMs = 30_000, readTimeoutMs = 45_000, deadlineMs = 60_000, log = log, gate = NetworkGate.OPEN,
    ) {
        val lines = ArrayList<String>()
        var sends = 0
        var directAttempts = 0
        var blocked = 0

        override fun send(
            kind: EgressPolicy.TrafficKind, route: Route, method: String, path: String, headers: Map<String, String>, body: ByteArray?,
            limits: Http.Limits, identity: String, directOnce: Boolean, exchangeDeadlineMs: Long, torOnly: Boolean,
        ): Http.Response {
            if (directOnce) { directAttempts++; throw EgressBlocked("live proof: a direct request is refused") }
            val tier = (decide(kind, route, false) as? EgressPolicy.Decision.Use)?.tier
            if (tier == null) { blocked++; throw EgressBlocked("live proof: the policy allows no route") }
            if (!EgressPolicy.isTor(tier)) { directAttempts++; throw EgressBlocked("live proof: not a Tor tier") }
            sends++
            val t0 = System.nanoTime()
            try {
                val r = super.send(kind, route, method, path, headers, body, limits, identity, directOnce, exchangeDeadlineMs, torOnly)
                val ct = r.header("content-type") ?: "-"
                val shown = if (path.contains("well-known")) " body=" + String(r.body.copyOf(minOf(r.body.size, 700)), Charsets.ISO_8859_1).replace(Regex("[\\r\\n]+"), " ") else ""
                lines.add("  HTTP $method ${route.endpoint.host}$path -> ${r.status} type=$ct bytes=${r.body.size} loc=${r.header("location") ?: "-"} tier=$tier ms=${(System.nanoTime() - t0) / 1_000_000}$shown")
                return r
            } catch (e: Exception) {
                val code = (e as? Unreachable)?.socksCode
                lines.add("  HTTP $method ${route.endpoint.host}$path -> ${e.javaClass.simpleName}: ${e.message} socks=$code tier=$tier ms=${(System.nanoTime() - t0) / 1_000_000}")
                throw e
            }
        }
    }

    /** The SRV records a domain publishes, asked once of Cloudflare, as text (target, port, priority, weight). */
    private fun rawSrv(t: Transport, domain: String): String = try {
        val name = DnsSrv.serviceName(domain)
        val id = SecureRandom().nextInt(0x10000)
        val route = Route(Endpoint.parse("https://cloudflare-dns.com"), own = false, role = "dns")
        val r = t.send(EgressPolicy.TrafficKind.PAYMAIL, route, "POST", "/dns-query",
            mapOf("Content-Type" to DohSrvResolver.DNS_MESSAGE, "Accept" to DohSrvResolver.DNS_MESSAGE), DnsSrv.buildQuery(name, id),
            Http.Limits(maxHeaderBytes = 16 * 1024, maxBodyBytes = 4096, closeDelimited = true), TorGroups.tag("live-proof-raw\u0000$domain"), false, 60_000, torOnly = true)
        when (val a = DnsSrv.parse(r.body, name, id)) {
            is SrvAnswer.Records -> a.records.joinToString("; ") { "target=${it.target} port=${it.port} prio=${it.priority} weight=${it.weight}" }
            else -> a.toString()
        }
    } catch (e: Exception) { "UNEXPECTED ${e.javaClass.name}: ${e.message}" }

    private fun out(): File = File(System.getenv("SIMPLYSATS_LIVE_OUT") ?: "live-paymail-proof.txt")

    @JvmStatic
    fun main(args: Array<String>) {
        check(System.getenv("SIMPLYSATS_LIVE") == "1") { "set SIMPLYSATS_LIVE=1" }
        run()
    }

    fun run() {
        val port = System.getenv("SIMPLYSATS_TOR_PORT")?.toInt()
        assertNotNull(port, "SIMPLYSATS_TOR_PORT")
        val report = StringBuilder()
        fun say(s: String) { report.appendLine(s); out().writeText(report.toString()) }
        val tiers = ArrayList<String>()
        val t = Recording({ TorProxy(port, "live-proof") }) { tiers.add(it) }
        val rnd = SecureRandom()
        fun alias() = "zzprobe" + ByteArray(4).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }

        // Controls with no network: Tor off must send nothing; an onion must not go direct.
        run {
            val off = Recording({ null }) {}
            val c = PayMailClient(off)
            val r = try { c.offer(PayMailName.parse("zzprobe00000000@simply.cash")!!, 1000, direct = false); "no failure" } catch (e: PayMailFailure) { e.problem.toString() } catch (e: java.io.IOException) { e.javaClass.simpleName }
            say("CONTROL tor-off offer -> $r sends=${off.sends} blockedBeforeAnySocket=${off.blocked}")
            assertEquals(0, off.sends)
            val onion = "kz7bfttwycoognd2y3gc6teekupb3cmivu2knezvcbuhugz4wa6sjgqd.onion"
            val r2 = try { PayMailClient(off).offer(PayMailName.parse("x@$onion")!!, 1000, direct = true); "no failure" } catch (e: PayMailFailure) { e.problem.toString() }
            say("CONTROL onion-direct offer -> $r2 sends=${off.sends}")
            assertEquals(0, off.sends)
        }

        for ((i, h) in hosts.withIndex()) {
            if (i > 0) Thread.sleep(2_000)
            val name = PayMailName.parse("${alias()}@$h")!!
            say("HOST $h (alias hidden, 8-hex random)")
            // SRV lookup alone, built-in resolvers (Cloudflare, then Quad9 on failure)
            t.lines.clear()
            val srvResult = try {
                "target=" + DohSrvResolver(t, SecureRandom()).lookup(h, TorGroups.tag("live-proof-srv\u0000$h")) { 60_000 }
            } catch (e: SrvFailure) { "SrvFailure.${e.kind}" } catch (e: Exception) { "UNEXPECTED ${e.javaClass.name}: ${e.message}" }
            say("  SRV(built-in) -> $srvResult")
            if (srvResult == "SrvFailure.REFUSED") say("  SRV records (refused, shown for the report) -> " + rawSrv(t, h))
            t.lines.forEach { say(it) }
            // the whole production offer: discovery, SRV fallback if any, destination request (no amount signed, no money)
            if (System.getenv("SIMPLYSATS_LIVE_SKIP_OFFER") == "1") continue
            t.lines.clear()
            val client = PayMailClient(t)
            val outcome = try {
                val o = client.offer(name, 1000, direct = false)
                "OFFER ok outputs=${o.outputs.size} basic=${o.basic} viaDns=${o.viaDns} receiveTx=${o.receiveTx != null} receiveBeef=${o.receiveBeef != null} (nothing submitted)"
            } catch (e: PayMailFailure) { "PayMailFailure.${e.problem} requestSent=${e.requestSent} refused=${e.refused}"
            } catch (e: PayMailTorRefused) { "PayMailTorRefused"
            } catch (e: Throwable) { "UNEXPECTED ${e.javaClass.name}: ${e.message}" }
            say("  offer -> $outcome")
            t.lines.forEach { say(it) }
            assertEquals(0, t.directAttempts, "a direct attempt was made")
        }
        // Quad9 alone, once, to prove it answers over Tor.
        Thread.sleep(2_000)
        t.lines.clear()
        val q9 = try {
            "target=" + DohSrvResolver(t, SecureRandom(), listOf(DohResolver("https://dns.quad9.net"))).lookup("simply.cash", TorGroups.tag("live-proof-q9")) { 60_000 }
        } catch (e: SrvFailure) { "SrvFailure.${e.kind}" } catch (e: Exception) { "UNEXPECTED ${e.javaClass.name}: ${e.message}" }
        say("QUAD9-ONLY simply.cash -> $q9")
        t.lines.forEach { say(it) }
        val tierLog = tiers.distinct()
        say("TIER LOG (distinct): $tierLog; total sends=${t.sends} directAttempts=${t.directAttempts}")
        assertTrue(tierLog.all { "TOR" in it.uppercase() }, "every request must be a Tor tier: $tierLog")
        assertEquals(0, t.directAttempts)
    }
}
