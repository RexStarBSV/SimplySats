// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.paymail

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.JsonWriter
import io.github.rexstarbsv.simplysats.core.PreBroadcast
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The basic destination fallback: the policy on what such a host may answer (one plain P2PKH output, nothing else), and
 * the client's choice between the P2P route and the basic one, over the real transport against a fake host.
 */
class PayMailBasicTest {
    private val name = PayMailName.parse("alice@$HOST")!!
    private val hash = ByteArray(20) { (it + 1).toByte() }
    private val script = Hex.decode("76a914") + hash + Hex.decode("88ac")
    private val scriptHex = Hex.encode(script)
    private val mainnet = Address.p2pkh(ByteArray(33) { if (it == 0) 2 else 7 }, Address.P2PKH_MAINNET)
    private val testnet = Address.p2pkh(ByteArray(33) { if (it == 0) 2 else 7 }, Address.P2PKH_TESTNET)

    private fun refused(answer: Map<String, Any?>): PayMailProblem =
        assertFailsWith<PayMailFailure> { PayMailHost.checkBasicAnswer(answer, 3_000) }.problem

    private fun outputOf(text: String): Map<String, Any?> = mapOf("output" to text)

    @Test
    fun `a plain P2PKH script is accepted, as hex of either case`() {
        for (text in listOf(scriptHex, scriptHex.uppercase())) {
            val out = PayMailHost.checkBasicAnswer(outputOf(text), 3_000).single()
            assertContentEquals(script, out.script)
            assertEquals(3_000L, out.sats)
            assertTrue(out.isAddress)
        }
    }

    @Test
    fun `a mainnet P2PKH address is turned into the script by the wallet, and no other address is`() {
        val out = PayMailHost.checkBasicAnswer(outputOf(mainnet), 3_000).single()
        assertEquals(mainnet, Address.addressOfP2pkhScript(out.script, Address.P2PKH_MAINNET))
        assertEquals(PayMailProblem.NOT_PLAIN_ADDRESS, refused(outputOf(testnet)), "a test network address")
        assertEquals(PayMailProblem.NOT_PLAIN_ADDRESS, refused(outputOf(mainnet.dropLast(1) + (if (mainnet.last() == 'z') "y" else "z"))), "a bad checksum")
        assertEquals(PayMailProblem.NOT_PLAIN_ADDRESS, refused(outputOf("3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy")), "a script hash address")
        assertEquals(PayMailProblem.NOT_PLAIN_ADDRESS, refused(outputOf("bitcoincash:qpm2qsznhks23z7629mms6s4cwef74vcwvy22gdx6a")))
        assertEquals(PayMailProblem.NOT_PLAIN_ADDRESS, refused(outputOf("")))
        assertEquals(PayMailProblem.NOT_PLAIN_ADDRESS, refused(outputOf("not hex or an address")))
    }

    @Test
    fun `any other script is refused`() {
        val table = linkedMapOf(
            "pay to script hash" to "a914" + "11".repeat(20) + "87",
            "data output" to "6a0b68656c6c6f20776f726c64",
            "false then data" to "006a0b68656c6c6f20776f726c64",
            "empty" to "",
            "24 bytes" to scriptHex.dropLast(2),
            "26 bytes" to scriptHex + "ac",
            "p2pkh with a trailer" to scriptHex + "6a",
            "wrong push length" to "76a913" + "11".repeat(20) + "88ac",
            "public key lock" to "21" + "02" + "11".repeat(32) + "ac",
            "odd length hex" to scriptHex.dropLast(1),
            "bad hex" to "zz".repeat(25),
        )
        for ((label, hex) in table) assertEquals(PayMailProblem.NOT_PLAIN_ADDRESS, refused(outputOf(hex)), label)
    }

    @Test
    fun `an answer with no output, a list of outputs, or an amount of its own is refused`() {
        assertEquals(PayMailProblem.BAD_ANSWER, refused(emptyMap()))
        assertEquals(PayMailProblem.NOT_PLAIN_ADDRESS, refused(mapOf("output" to listOf(scriptHex))), "several outputs")
        assertEquals(PayMailProblem.NOT_PLAIN_ADDRESS, refused(mapOf("output" to 7L)))
        assertEquals(PayMailProblem.NOT_PLAIN_ADDRESS, refused(mapOf("output" to scriptHex, "outputs" to listOf(mapOf("script" to scriptHex, "satoshis" to 3_000L)))))
        for (key in listOf("amount", "satoshis", "sats", "value")) {
            assertEquals(PayMailProblem.NOT_PLAIN_ADDRESS, refused(mapOf("output" to scriptHex, key to 3_000L)), key)
        }
        assertEquals(PayMailProblem.NOT_PLAIN_ADDRESS, refused(mapOf("output" to scriptHex, "amount" to 1L)), "an amount the request did not set")
    }

    private fun basicCaps(host: String = HOST, extra: Map<String, String> = emptyMap()): Map<String, String> =
        linkedMapOf("pki" to "https://$host/pki/{alias}@{domain.tld}", PayMailCaps.BASIC_DESTINATION to "https://$host/address/{alias}@{domain.tld}") + extra

    private fun basicHost(answer: String = JsonWriter.write(mapOf("output" to scriptHex)), caps: Map<String, String> = basicCaps()): (HostReq) -> HostResp = { req ->
        when {
            req.path == "/.well-known/bsvalias" -> HostResp(body = wellKnown(caps))
            req.path.startsWith("/address/") ->
                if (req.json["senderHandle"] == null) HostResp(status = 400, body = """{"code":"missing-sender-paymail"}""") else HostResp(body = answer)
            else -> HostResp(status = 404)
        }
    }

    @Test
    fun `a host with only the basic destination is asked once, with a placeholder sender handle and no amount, and gives one P2PKH output`() {
        PayMailRig(handler = basicHost()).use { rig ->
            val client = PayMailClient(rig.transport, java.util.Random(7), wallClockMs = { 1_800_000_000_123L })
            val offer = client.offer(name, 3_000, direct = false)
            assertTrue(offer.basic)
            assertNull(offer.receiveTx)
            assertNull(offer.receiveBeef)
            assertContentEquals(script, offer.outputs.single().script)
            assertEquals(3_000L, offer.outputs.single().sats)
            assertEquals(listOf("GET /.well-known/bsvalias", "POST /address/alice@$HOST"), rig.seen.map { "${it.method} ${it.path}" })
            assertEquals("""{"senderHandle":"anonymous@invalid.invalid","dt":"2027-01-15T08:00:00Z"}""", rig.seen[1].body)
            assertEquals(2, rig.credentials.size)
            assertEquals(1, rig.credentials.toSet().size, "one circuit for the payment")
            assertTrue(rig.credentials.first().matches(Regex("paymail:[0-9a-f]{16}")))
        }
    }

    @Test
    fun `the request asks for no verification and no public key lookup`() {
        PayMailRig(handler = basicHost(caps = basicCaps(extra = mapOf("a9f510c16bde" to "https://$HOST/verify/{alias}@{domain.tld}/{pubkey}")))).use { rig ->
            rig.client().offer(name, 3_000, direct = false)
            assertTrue(rig.seen.none { it.path.startsWith("/pki") || it.path.startsWith("/verify") }, rig.seen.map { it.path }.toString())
        }
    }

    @Test
    fun `a host that offers both is paid through the P2P route, and the basic destination is never asked`() {
        val both = standardCaps() + (PayMailCaps.BASIC_DESTINATION to "https://$HOST/address/{alias}@{domain.tld}")
        val handler: (HostReq) -> HostResp = { req ->
            when {
                req.path == "/.well-known/bsvalias" -> HostResp(body = wellKnown(both))
                req.path.startsWith("/api/dest/") -> HostResp(body = destinationBody(P2PKH_SCRIPT to (req.json["satoshis"] as Long)))
                else -> HostResp(status = 404)
            }
        }
        PayMailRig(handler = handler).use { rig ->
            val offer = rig.client().offer(name, 3_000, direct = false)
            assertFalse(offer.basic)
            assertEquals("ref1", offer.reference)
            assertTrue(rig.seen.none { it.path.startsWith("/address/") })
        }
    }

    @Test
    fun `a P2P destination without a receive route is still refused and does not fall back to the basic one`() {
        val caps = basicCaps(extra = mapOf(PayMailCaps.P2P_DESTINATION to "https://$HOST/api/dest/{alias}@{domain.tld}"))
        PayMailRig(handler = basicHost(caps = caps)).use { rig ->
            assertEquals(PayMailProblem.NO_RECEIVE_ROUTE, assertFailsWith<PayMailFailure> { rig.client().offer(name, 3_000, false) }.problem)
            assertTrue(rig.seen.none { it.path.startsWith("/address/") })
        }
    }

    @Test
    fun `a basic destination listed as false, or no destination, offers nothing`() {
        val caps = linkedMapOf<String, Any?>("pki" to "https://$HOST/pki/{alias}@{domain.tld}", PayMailCaps.BASIC_DESTINATION to false, "f12f968c92d6" to false)
        PayMailRig { HostResp(body = JsonWriter.write(mapOf("bsvalias" to "1.0", "capabilities" to caps))) }.use { rig ->
            assertEquals(PayMailProblem.NO_P2P_DESTINATION, assertFailsWith<PayMailFailure> { rig.client().offer(name, 3_000, false) }.problem)
            assertEquals(1, rig.seen.size)
        }
    }

    @Test
    fun `a basic answer that is not one plain P2PKH output is refused with nothing offered`() {
        val answers = listOf(
            JsonWriter.write(mapOf("output" to "6a0b68656c6c6f20776f726c64")),
            JsonWriter.write(mapOf("output" to scriptHex, "amount" to 5L)),
            JsonWriter.write(mapOf("outputs" to listOf(mapOf("script" to scriptHex, "satoshis" to 3_000L)))),
            JsonWriter.write(mapOf("output" to testnet)),
            "not json",
        )
        for (a in answers) {
            PayMailRig(handler = basicHost(answer = a)).use { rig ->
                assertFailsWith<PayMailFailure> { rig.client().offer(name, 3_000, false) }
                assertEquals(2, rig.seen.size, "one request for the destination and no second try")
            }
        }
    }

    @Test
    fun `a basic template that leaves the PayMail domain, or is not https, is refused before any request to it`() {
        for (dest in listOf("https://evil.test.invalid/address/{alias}@{domain.tld}", "http://$HOST/address/{alias}@{domain.tld}")) {
            val caps = linkedMapOf(PayMailCaps.BASIC_DESTINATION to dest)
            PayMailRig { HostResp(body = wellKnown(caps)) }.use { rig ->
                assertEquals(PayMailProblem.BAD_TEMPLATE, assertFailsWith<PayMailFailure> { rig.client().offer(name, 3_000, false) }.problem, dest)
                assertEquals(1, rig.seen.size, "only the capability list was fetched")
            }
        }
    }

    @Test
    fun `a redirect on the basic request is refused and the request is not repeated`() {
        for (status in listOf(301, 302, 303)) {
            val handler: (HostReq) -> HostResp = { req ->
                if (req.method == "GET") HostResp(body = wellKnown(basicCaps())) else HostResp(status = status, location = "https://$HOST/elsewhere")
            }
            PayMailRig(handler = handler).use { rig ->
                val failure = assertFailsWith<PayMailFailure> { rig.client().offer(name, 3_000, false) }
                assertEquals(PayMailProblem.BAD_REDIRECT, failure.problem, status.toString())
                assertEquals(2, rig.seen.size, "the request was sent once and not followed")
            }
        }
    }

    @Test
    fun `a basic host that answers 400 is a decline, asked once`() {
        PayMailRig { req -> if (req.method == "GET") HostResp(body = wellKnown(basicCaps())) else HostResp(status = 400, body = """{"error":"Invalid request"}""") }.use { rig ->
            assertEquals(PayMailProblem.HOST_DECLINED, assertFailsWith<PayMailFailure> { rig.client().offer(name, 3_000, false) }.problem)
            assertEquals(2, rig.seen.size)
        }
    }

    @Test
    fun `a basic host that turns Tor away is reported as such, so the direct offer can be made`() {
        val blocked: (HostReq) -> HostResp = { req ->
            if (req.path == "/.well-known/bsvalias") HostResp(body = wellKnown(basicCaps())) else HostResp(status = 403)
        }
        PayMailRig(handler = blocked).use { rig ->
            assertFailsWith<PayMailTorRefused> { rig.client().offer(name, 3_000, direct = false) }
        }
    }

    @Test
    fun `the policy script check is the one the wallet uses for its own addresses`() {
        assertTrue(PreBroadcast.isP2pkh(script))
    }
}
