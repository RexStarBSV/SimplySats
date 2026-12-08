// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import io.github.rexstarbsv.simplysats.core.Hex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The rules on what a host may say, with no network: names, templates, outputs, references. */
class PayMailParseTest {
    private val name = PayMailName.parse("alice@host.example")!!
    private val p2pkh = "76a914" + "11".repeat(20) + "88ac"

    private fun problem(block: () -> Unit): PayMailProblem = assertFailsWith<PayMailFailure> { block() }.problem

    @Test
    fun `a name is an alias and a host name, and nothing else`() {
        assertEquals("alice@host.example", PayMailName.parse("Alice@Host.Example")!!.text)
        for (bad in listOf("alice", "@host.example", "a@b@host.example", "alice@localhost", "alice@127.0.0.1", "alice@host", "ali ce@host.example",
            "alice@host.example/x", "alice@host.example:8080", "alice@a.local", "a".repeat(65) + "@host.example")) {
            assertNull(PayMailName.parse(bad), bad)
        }
        assertEquals("PayMailName(hidden)", name.toString())
    }

    @Test
    fun `F7 a template with a malformed address literal is a bad template, not an undeclared exception`() {
        val hosts = listOf(
            "[::1844674407370955161.]", "[::ffff:999.1.1.1]", "[::ffff:1.2.3.4.5]", "[::1.2.3.99999999999999999999]", "[1:2:3:4:5:6:7:99999999999999999999]",
            "[fe80::1%25eth0]", "[fe80::1%eth0]", "[::1.]", "[::1]", "[::ffff:1.2.3.4]", "[1::2::3]", "[::g]", "[::1:2:3:4:5:6:7:8:9]",
            "1844674407370955161", "99999999999999999999999999.1.1.1", "1.2.3.4.", "999.999.999.999", "0x7f.1", "[1:2:3:4:5:6:7:8:", "[]", "[:::]",
            "[::1]:99999999999999999999", "host.example:99999999999999999999", "host.example:1844674407370955161", "[0:0:0:0:0:0:0:1844674407370955161]",
        )
        for (h in hosts) {
            val template = "https://$h/x"
            val e = runCatching { PayMailTemplate.expand(template, name) }.exceptionOrNull()
            assertTrue(e is PayMailFailure && e.problem == PayMailProblem.BAD_TEMPLATE, "$template: $e")
        }
        assertFailsWith<io.github.rexstarbsv.simplysats.core.Endpoint.EndpointError> {
            io.github.rexstarbsv.simplysats.core.Endpoint.parse("https://[::1844674407370955161.]")
        }
    }

    @Test
    fun `templates fill in alias and domain, URL encoded`() {
        val odd = PayMailName.parse("a+b.c_d@host.example")!!
        assertEquals(HostUrl("host.example", "/api/dest/a%2Bb.c_d@host.example"),
            PayMailTemplate.expand("https://host.example/api/dest/{alias}@{domain.tld}", odd))
        assertEquals("a%2Bb", PayMailTemplate.encode("a+b"))
        assertEquals("%C3%A9", PayMailTemplate.encode("é"))
        assertEquals("a-b._~", PayMailTemplate.encode("a-b._~"))
        assertEquals(HostUrl("host.example", "/d/alice/host.example?x=1"),
            PayMailTemplate.expand("https://host.example/d/{alias}/{domain.tld}?x=1", name))
        assertEquals(HostUrl("host.example", "/"), PayMailTemplate.expand("https://host.example", name))
    }

    @Test
    fun `a template that is not https on the same host or a subdomain of it is refused`() {
        assertEquals(HostUrl("api.host.example", "/d/alice"), PayMailTemplate.expand("https://api.host.example/d/{alias}", name))
        assertEquals(HostUrl("a.b.host.example", "/"), PayMailTemplate.expand("https://A.B.Host.Example/", name))
        for (bad in listOf(
            "http://host.example/d/{alias}",                    // not https
            "https://other.example/d/{alias}",                  // another host
            "https://evilhost.example/d/{alias}",               // ends with the name but is not a subdomain
            "https://host.example.evil.example/d/{alias}",      // starts with it
            "https://user:pw@host.example/d",                   // a user name
            "https://host.example:8443/d",                      // another port
            "https://host.example/d#frag",                      // a fragment
            "https://127.0.0.1/d",                              // an address
            "//host.example/d",                                 // no scheme
            "/d/{alias}",                                       // no host
            "https://host.example/{alias}/{other}",             // a placeholder left over
            "https://host.example/d/{alias",                    // a broken one
            "ftp://host.example/d", "", "https://host.example/d e", "https://host.example/é",
            "https://" + "a".repeat(2100),
        )) {
            assertEquals(PayMailProblem.BAD_TEMPLATE, problem { PayMailTemplate.expand(bad, name) }, bad)
        }
        // an alias cannot carry a slash or a dot-dot path into the template: such a name is not a name
        assertNull(PayMailName.parse("a/../b@host.example"))
        assertNull(PayMailName.parse("a?x=1@host.example"))
    }

    @Test
    fun `outputs must add up to the amount, none below dust, one to ten`() {
        fun outs(vararg pairs: Pair<String, Any?>) = pairs.map { mapOf("script" to it.first, "satoshis" to it.second) }
        val ok = PayMailHost.checkOutputs(outs(p2pkh to 1_000L, p2pkh to 2_000L), 3_000)
        assertEquals(2, ok.size)
        assertTrue(ok.all { it.isAddress })

        assertEquals(PayMailProblem.WRONG_SUM, problem { PayMailHost.checkOutputs(outs(p2pkh to 1_000L, p2pkh to 2_001L), 3_000) })
        assertEquals(PayMailProblem.WRONG_SUM, problem { PayMailHost.checkOutputs(outs(p2pkh to 999L + 1), 1_001) })
        assertEquals(PayMailProblem.WRONG_SUM, problem { PayMailHost.checkOutputs(outs(p2pkh to Long.MAX_VALUE, p2pkh to Long.MAX_VALUE), 3_000) })
        assertEquals(PayMailProblem.DUST_OUTPUT, problem { PayMailHost.checkOutputs(outs(p2pkh to 545L, p2pkh to 2_455L), 3_000) })
        assertEquals(PayMailProblem.DUST_OUTPUT, problem { PayMailHost.checkOutputs(outs(p2pkh to 0L, p2pkh to 3_000L), 3_000) })
        assertEquals(PayMailProblem.DUST_OUTPUT, problem { PayMailHost.checkOutputs(outs(p2pkh to -5L, p2pkh to 3_005L), 3_000) })
        assertEquals(1, PayMailHost.checkOutputs(outs(p2pkh to 546L), 546).size)

        val ten = (1..10).map { p2pkh to 1_000L }.toTypedArray()
        assertEquals(10, PayMailHost.checkOutputs(outs(*ten), 10_000).size)
        val eleven = (1..11).map { p2pkh to 1_000L }.toTypedArray()
        assertEquals(PayMailProblem.TOO_MANY_OUTPUTS, problem { PayMailHost.checkOutputs(outs(*eleven), 11_000) })

        assertEquals(PayMailProblem.BAD_ANSWER, problem { PayMailHost.checkOutputs(emptyList<Any>(), 1_000) })
        assertEquals(PayMailProblem.BAD_ANSWER, problem { PayMailHost.checkOutputs("x", 1_000) })
        assertEquals(PayMailProblem.BAD_ANSWER, problem { PayMailHost.checkOutputs(null, 1_000) })
        assertEquals(PayMailProblem.BAD_ANSWER, problem { PayMailHost.checkOutputs(outs(p2pkh to 1_000.0), 1_000) })      // not a whole number
        assertEquals(PayMailProblem.BAD_ANSWER, problem { PayMailHost.checkOutputs(outs(p2pkh to "1000"), 1_000) })
        assertEquals(PayMailProblem.BAD_ANSWER, problem { PayMailHost.checkOutputs(outs("zz" to 1_000L), 1_000) })
        assertEquals(PayMailProblem.BAD_ANSWER, problem { PayMailHost.checkOutputs(outs("" to 1_000L), 1_000) })
        assertEquals(PayMailProblem.BAD_ANSWER, problem { PayMailHost.checkOutputs(outs("51".repeat(1_001) to 1_000L), 1_000) })
        assertEquals(PayMailProblem.BAD_ANSWER, problem { PayMailHost.checkOutputs(listOf("x"), 1_000) })
        assertEquals(PayMailProblem.BAD_ANSWER, problem { PayMailHost.checkOutputs(listOf(mapOf("satoshis" to 1_000L)), 1_000) })
    }

    @Test
    fun `an output that is not a plain address lock is marked, and its words stay off the failure`() {
        val script = "6a0b68656c6c6f20776f726c64"
        val out = PayMailHost.checkOutputs(listOf(mapOf("script" to script, "satoshis" to 2_000L)), 2_000).single()
        assertFalse(out.isAddress)
        assertEquals(script, Hex.encode(out.script))
        for (almost in listOf("76a914" + "11".repeat(20) + "88ad", "76a913" + "11".repeat(19) + "88ac", p2pkh + "00", "a914" + "11".repeat(20) + "87")) {
            assertFalse(PayMailHost.checkOutputs(listOf(mapOf("script" to almost, "satoshis" to 2_000L)), 2_000).single().isAddress, almost)
        }
        val failure = assertFailsWith<PayMailFailure> { PayMailHost.checkOutputs(listOf(mapOf("script" to script, "satoshis" to 1_000L)), 5) }
        assertEquals("the PayMail host: WRONG_SUM", failure.message)
    }

    @Test
    fun `a reference is one short printable line`() {
        assertEquals("ref-123 abc", PayMailHost.checkReference("ref-123 abc"))
        for (bad in listOf("", "a\nb", "a\tb", "\u0000", "x".repeat(257))) {
            assertEquals(PayMailProblem.BAD_ANSWER, problem { PayMailHost.checkReference(bad) }, bad.length.toString())
        }
        assertEquals(PayMailProblem.BAD_ANSWER, problem { PayMailHost.checkReference(5L) })
        assertEquals(PayMailProblem.BAD_ANSWER, problem { PayMailHost.checkReference(null) })
        assertNotNull(PayMailHost.checkReference("x".repeat(256)))
    }
}
