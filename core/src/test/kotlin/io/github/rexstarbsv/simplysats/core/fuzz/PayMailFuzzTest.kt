// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.TxBuilder
import io.github.rexstarbsv.simplysats.core.model.PaymentInput
import io.github.rexstarbsv.simplysats.core.paymail.HostResp
import io.github.rexstarbsv.simplysats.core.paymail.HOST
import io.github.rexstarbsv.simplysats.core.paymail.P2PKH_SCRIPT
import io.github.rexstarbsv.simplysats.core.paymail.PayMailFailure
import io.github.rexstarbsv.simplysats.core.paymail.PayMailHost
import io.github.rexstarbsv.simplysats.core.paymail.PayMailName
import io.github.rexstarbsv.simplysats.core.paymail.PayMailProblem
import io.github.rexstarbsv.simplysats.core.paymail.PayMailRig
import io.github.rexstarbsv.simplysats.core.paymail.PayMailTemplate
import io.github.rexstarbsv.simplysats.core.paymail.destinationBody
import io.github.rexstarbsv.simplysats.core.paymail.standardCaps
import io.github.rexstarbsv.simplysats.core.paymail.usualHost
import io.github.rexstarbsv.simplysats.core.paymail.wellKnown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Target 7: what a PayMail host answers (outputs, reference, capability templates, redirects) and the handle the user typed. */
class PayMailFuzzTest {
    private val name = PayMailName.parse("alice@example.com")!!
    private val sats = 3_000L
    private val p2pkh = P2PKH_SCRIPT

    private val bodies = listOf(
        destinationBody(p2pkh to sats),
        destinationBody(p2pkh to 1_000, p2pkh to 2_000),
        destinationBody("6a0b68656c6c6f20776f726c64" to sats),
        destinationBody(*(1..10).map { _ -> p2pkh to 300L }.toTypedArray()),
        """{"outputs":[{"script":"$p2pkh","satoshis":3000}],"reference":"a b c"}""",
        """{"outputs":[{"script":"${"ab".repeat(1000)}","satoshis":3000}],"reference":"r"}""",
    ).map { it.toByteArray() }

    private fun outputsCheck(input: ByteArray, stats: FuzzKit.Stats) {
        try {
            val obj = PayMailHost.parseObject(input)
            val outs = PayMailHost.checkOutputs(obj["outputs"], sats)
            val ref = PayMailHost.checkReference(obj["reference"])
            stats.accepted++
            assertTrue(outs.size in 1..PayMailHost.MAX_OUTPUTS, "output count")
            assertEquals(sats, outs.sumOf { it.sats }, "the outputs add up to the amount")
            assertTrue(outs.all { it.sats >= TxBuilder.DUST_SATS && it.script.isNotEmpty() && it.script.size <= PayMailHost.MAX_SCRIPT }, "dust, empty or oversize script")
            assertTrue(ref.isNotEmpty() && ref.length <= PayMailHost.MAX_REFERENCE && ref.none { it.isISOControl() || it.isWhitespace() && it != ' ' }, "reference")
        } catch (e: PayMailFailure) {
            stats.refused++
        }
    }

    @Test
    fun `a mutated destination answer is refused with a PayMailFailure or gives outputs that add up, are not dust and stay small`() {
        val s = FuzzKit.campaign("paymail-outputs", bodies, maxLen = 70_000, mutate = { r, c, n ->
            if (r.nextInt(3) == 0) Mutator(r).mutate(c, n) else JsonMutator.mutate(r, c, n)
        }) { input, stats -> outputsCheck(input, stats) }
        assertTrue(s.accepted > 0 && s.refused > 0)
    }

    private val templates = listOf(
        "https://example.com/api/dest/{alias}@{domain.tld}", "https://pay.example.com/p/{alias}", "https://example.com/{alias}?d={domain.tld}",
        "https://example.com:443/x", "https://EXAMPLE.com/x", "https://example.com/a%20b", "https://u:p@example.com/x", "https://example.com/x#f",
        "http://example.com/x", "https://example.com.evil.test/x", "https://evilexample.com/x", "https://example.com@evil.test/x",
        "https://example.com\\@evil.test/x", "https://example.com/{x}", "https://[::1]/x", "https://127.0.0.1/x", "https://例え.jp/x", "https:///x",
        "https://example.com/../../x", "https://example.com/%00", "https://.example.com/x", "https://example.com./x", "https://exa mple.com/x",
        "https://example.com/" + "a".repeat(2100), "", "{alias}", "https://example.com/\u0001",
    ).map { it.toByteArray() }

    @Test
    fun `a mutated template stays on the PayMail domain over https or is refused as a bad template`() {
        val s = FuzzKit.campaign("paymail-template", templates, maxLen = 4000, maxAllocBytes = 16L shl 20) { input, stats ->
            val text = String(input, Charsets.UTF_8)
            val url = try { PayMailTemplate.expand(text, name) } catch (e: PayMailFailure) {
                assertEquals(PayMailProblem.BAD_TEMPLATE, e.problem)
                stats.refused++
                return@campaign
            }
            stats.accepted++
            assertTrue(url.host == "example.com" || url.host.endsWith(".example.com"), "left the domain: ${url.host}")
            assertTrue(url.path.startsWith("/") && url.path.none { it.code <= 0x20 || it.code >= 0x7f || it == '\\' }, "path: ${url.path}")
            assertTrue(url.host.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }, "host: ${url.host}")
            Endpoint.parse("https://${url.host}")
        }
        assertTrue(s.accepted > 0 && s.refused > 0)
    }

    private val handles = listOf(
        "alice@example.com", "a.b-c_d+e@sub.example.co.uk", "ALICE@EXAMPLE.COM", "@example.com", "alice@", "a@b@c.com", "alice@example", "al ice@example.com",
        "alïce@example.com", "alice@éxample.com", "alice@example.com.", "alice@.example.com", "alice@exa..mple.com", "x@" + "a".repeat(300) + ".com",
        "y".repeat(65) + "@example.com", "alice@localhost", "alice@127.0.0.1", "alice@[::1]", "alice@example.com:443", "alice@exa_mple.com", "١@example.com",
    ).map { it.toByteArray() }

    @Test
    fun `a handle the client reads is a handle the screen reads, and the screen reads nothing else`() {
        val s = FuzzKit.campaign("paymail-name", handles, maxLen = 600, maxAllocBytes = 8L shl 20) { input, stats ->
            val text = String(input, Charsets.UTF_8)
            val handle = text.trim { it == ' ' || it == '\t' || it == '\r' || it == '\n' }
            val parsed = PayMailName.parse(handle)
            val shown = PaymentInput.parse(text)
            val screen = shown is PaymentInput.PayMail
            if (shown is PaymentInput.PayMail) assertEquals(handle.lowercase(), shown.handle, "the screen passes on the trimmed handle")
            if (parsed != null) {
                stats.accepted++
                assertTrue(parsed.alias.length <= 64 && parsed.domain.isNotEmpty() && parsed.text == "${parsed.alias}@${parsed.domain}")
                assertTrue(parsed.alias.all { it.code < 0x80 }, "a non-ASCII alias was accepted")
                assertTrue(screen, "the client reads a handle the screen refuses")
            } else {
                stats.refused++
                assertTrue(!screen, "the screen reads a handle the client refuses")
            }
        }
        assertTrue(s.accepted > 0 && s.refused > 0)
    }

    @Test
    fun `F5 the screen and the client read the same handles`() {
        for (h in listOf("al\u00efce@example.com", "alice@\u00e9xample.com")) {
            assertEquals(PayMailName.parse(h) != null, PaymentInput.parse(h) is PaymentInput.PayMail, h)
        }
    }

    @Test
    fun `F8 the screen reads a handle exactly when the client reads the handle it is passed`() {
        val accepted = listOf("alice@host.example ", "\talice@host.example\n", " \r\nAlice@Host.Example  ", "a.b-c_d+e@sub.ee.co")
        for (h in accepted) {
            val shown = PaymentInput.parse(h)
            assertTrue(shown is PaymentInput.PayMail, h)
            assertTrue(PayMailName.parse(shown.handle) != null, h)
            assertEquals(h.trim { it == ' ' || it == '\t' || it == '\r' || it == '\n' }.lowercase(), shown.handle)
        }
        val refused = listOf(
            "\u001f.b-c_d+e@sub.ee.co", "\u001calice@host.example", "alice@host.example\u001f", "\u007falice@host.example", "\u200balice@host.example",
            "alice@host.example\u200b", "ali\u200bce@host.example", "alice@host.\u200bexample", "\u00a0alice@host.example", "\u2003alice@host.example",
            "\ufeffalice@host.example", "alice@host.example\u0000", "al ice@host.example", "alice@host", "alice@localhost",
        )
        for (h in refused) {
            assertEquals(PaymentInput.Invalid, PaymentInput.parse(h), h.map { it.code }.toString())
        }
    }

    @Test
    fun `hostile Location headers and capability answers end in the declared refusal and in no request to another host`() {
        val locations = listOf(
            "https://tls.test.invalid@evil.test.invalid/x", "https://tls.test.invalid\\@evil.test.invalid/x", "https:/\\evil.test.invalid/x",
            "https://TLS.TEST.INVALID/ok", "https://tls.test.invalid./x", "https://tls.test.invalid:0443/x", "https://tls.test.invalid:443@evil.test.invalid/",
            "/\\evil.test.invalid", "//evil.test.invalid", "\u0000", "https://tls.test.invalid/x#frag", "https://tls.test.invalid/" + "a".repeat(3000),
            "javascript:alert(1)", "https://tls.test.invalid/x\r\nSet-Cookie: a=b", "  https://evil.test.invalid/", "file:///etc/passwd",
        )
        for (loc in locations) {
            PayMailRig { HostResp(status = 302, location = loc.replace("\r", "").replace("\n", "")) }.use { rig ->
                val e = runCatching { rig.client().offer(PayMailName.parse("alice@$HOST")!!, 3_000, direct = false) }.exceptionOrNull()
                assertTrue(e is PayMailFailure || e == null, "$loc: ${e?.javaClass?.name}")
                assertTrue(rig.socks.targets.all { it.second == HOST }, "$loc: a connection to another host")
                assertTrue(rig.seen.all { it.path.startsWith("/") && !it.path.contains("evil") }, "$loc: ${rig.seen.map { it.path }}")
            }
        }
    }

    @Test
    fun `a host answering the destination request with a mutated body is read by the real client with the same rules`() {
        val rigBodies = listOf(
            destinationBody(p2pkh to sats), destinationBody(p2pkh to 1_000, p2pkh to 2_000), """{"outputs":[],"reference":"r"}""".trim(),
        ).map { it.toByteArray() }
        val handlerBody = java.util.concurrent.atomic.AtomicReference<ByteArray>(rigBodies[0])
        PayMailRig(handler = { req ->
            when {
                req.path == "/.well-known/bsvalias" -> HostResp(body = wellKnown(standardCaps()))
                req.path.startsWith("/api/dest/") -> HostResp(body = String(handlerBody.get(), Charsets.UTF_8))
                else -> HostResp(body = "{}")
            }
        }).use { rig ->
            val client = rig.client()
            val s = FuzzKit.campaign("paymail-client", rigBodies, maxLen = 20_000, weight = 30, mutate = { r, c, n ->
                if (r.nextInt(3) == 0) Mutator(r).mutate(c, n) else JsonMutator.mutate(r, c, n)
            }) { input, stats ->
                // a lone surrogate or invalid UTF-8 cannot travel as the fake host's text, so the body is the decoded text
                val text = String(input, Charsets.UTF_8)
                handlerBody.set(text.toByteArray(Charsets.UTF_8))
                try {
                    val offer = client.offer(PayMailName.parse("alice@$HOST")!!, sats, direct = false)
                    stats.accepted++
                    assertEquals(sats, offer.outputs.sumOf { it.sats })
                } catch (e: PayMailFailure) { stats.refused++ }
            }
            assertTrue(s.done > 0)
            assertNotNull(rig.seen.firstOrNull())
        }
    }
}
