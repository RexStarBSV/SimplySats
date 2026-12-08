// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.Collected
import io.github.rexstarbsv.simplysats.core.signer.FrameCollector
import io.github.rexstarbsv.simplysats.core.signer.PairPart
import io.github.rexstarbsv.simplysats.core.signer.SignerInvite
import io.github.rexstarbsv.simplysats.core.signer.SignerProblem
import io.github.rexstarbsv.simplysats.core.signer.SignerWire
import io.github.rexstarbsv.simplysats.core.signer.SignerWireException
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The frozen vectors of pairing in two exchanges (gold/g10-signer/standard-account-v2-vectors.json): the invite of the fixed
 * challenge reproduces exactly, the combined code of both cases is read end to end into the wallet's xpub and first address,
 * and every refusal invite is one the phone would not write (a signer's invite reader refuses them; the phone checks its
 * own invite against the same rules).
 */
class SignerPairingGoldTest {
    private val doc = JsonReader.parseObject(GoldFiles.text("g10-signer/standard-account-v2-vectors.json"))

    @Suppress("UNCHECKED_CAST")
    private val cases = doc["cases"] as Map<String, Map<String, Any?>>
    private val invite = SignerInvite(doc["instance"] as String, doc["account_ref"] as String, "My wallet", "My wallet")
    private val challenge = SignerWire.challengeText(
        "My wallet", "0123456789abcdef0123456789abcdef", Instant.parse("2026-11-13T10:00:00Z").epochSecond,
        Instant.parse("2026-11-13T10:00:00Z").epochSecond + 900,
    )

    private fun Map<String, Any?>.s(k: String) = this[k] as String

    @Test
    fun theChallengeAndTheInviteReproduceTheVectorExactly() {
        assertEquals(doc.s("challenge_text"), challenge)
        assertEquals(doc.s("invite_v2_text"), SignerWire.inviteText(invite, challenge))
        assertNull(SignerWire.inviteProblem(doc.s("invite_v2_text").toByteArray()), "the phone's own invite is one a signer reads")
    }

    @Test
    fun theCombinedCodeOfBothCasesIsReadIntoTheXpubAndTheFirstAddress() {
        assertEquals(setOf("no_25th_word", "with_25th_word"), cases.keys)
        for ((name, c) in cases) {
            val account = Keygen.account(doc.s("mnemonic"), c.s("passphrase"))
            val read = SignerWire.readPairing(c.s("payload_text").toByteArray(), invite, challenge)
            assertEquals(c.s("account_xpub"), read.xpub, name)
            assertEquals(c.s("account_xpub"), account.xpub(), name)
            assertContentEquals(account.pubKey, read.accountPub, name)
            assertEquals(c.s("first_address"), WatchOnly.receiveAddress(read.xpub, 0, Address.P2PKH_MAINNET), name)
            assertEquals(c.s("keycheck_pubkey"), Hex.encode(WatchOnly.publicKeyAt(read.xpub, 0, 0)), name)
            assertEquals("Phone", read.name)
            // the payload is canonical, and it arrives as frames in any order
            assertEquals(SignerWire.canonical(JsonReader.parseObject(c.s("payload_text"))), c.s("payload_text"), name)
            val collector = FrameCollector()
            var out: ByteArray? = null
            for (f in AnimatedQr.frames(c.s("payload_text").toByteArray()).reversed()) (collector.add(f) as? Collected.Complete)?.let { out = it.payload }
            assertEquals(c.s("payload_text"), String(assertNotNull(out)), name)
        }
    }

    @Test
    fun aKeyCheckFromAnotherSeedOrAnotherChallengeIsRefusedAndNamedAsTheKeyCheck() {
        val a = cases.getValue("no_25th_word")
        val b = cases.getValue("with_25th_word")
        // the export of one case with the key check of the other: the unlocks did not open the same seed
        val top = JsonReader.parseObject(a.s("payload_text"))
        val other = JsonReader.parseObject(b.s("payload_text"))
        val mixed = SignerWire.canonical(mapOf("v" to 2L, "type" to "cold-signer-export-keycheck", "export" to top["export"], "keycheck" to other["keycheck"]))
        val e1 = assertFailsWith<SignerWireException> { SignerWire.readPairing(mixed.toByteArray(), invite, challenge) }
        assertEquals(PairPart.KEY_CHECK, e1.part)
        assertEquals(SignerProblem.KEYCHECK_KEY, e1.problem)
        // the right code against a challenge of another nonce
        val newer = SignerWire.challengeText("My wallet", "ffffffffffffffffffffffffffffffff", Instant.parse("2026-11-13T10:00:00Z").epochSecond, Instant.parse("2026-11-13T10:15:00Z").epochSecond)
        val e2 = assertFailsWith<SignerWireException> { SignerWire.readPairing(a.s("payload_text").toByteArray(), invite, newer) }
        assertEquals(PairPart.KEY_CHECK, e2.part)
        assertEquals(SignerProblem.KEYCHECK_CHALLENGE, e2.problem)
        // an export that is not for this invite is named as the export
        val e3 = assertFailsWith<SignerWireException> { SignerWire.readPairing(a.s("payload_text").toByteArray(), invite.copy(accountRef = "std-2"), challenge) }
        assertEquals(PairPart.EXPORT, e3.part)
        assertEquals(SignerProblem.WRONG_ACCOUNT_REF, e3.problem)
    }

    @Test
    fun theCombinedCodeReaderIsStrictAboutTheEnvelope() {
        val good = cases.getValue("no_25th_word").s("payload_text")
        SignerWire.readPairing(good.toByteArray(), invite, challenge)
        val faults = mapOf(
            "v as 2.0" to good.replace("\"v\":2}", "\"v\":2.0}"),
            "v as a string" to good.replace("\"v\":2}", "\"v\":\"2\"}"),
            "v as 1" to good.replace("\"v\":2}", "\"v\":1}"),
            "another type" to good.replace("cold-signer-export-keycheck", "cold-signer-export"),
            "an extra member" to good.replace("\"type\":", "\"x\":1,\"type\":"),
            "an extra member of the key check" to good.replace("\"challenge_sha256\":", "\"x\":1,\"challenge_sha256\":"),
            "no key check" to good.replace(Regex("\"keycheck\":\\{[^}]*\\},"), ""),
        )
        for ((name, text) in faults) {
            assertTrue(text != good, name)
            assertFailsWith<SignerWireException>(name) { SignerWire.readPairing(text.toByteArray(), invite, challenge) }
        }
    }

    @Test
    fun everyRefusalInviteIsOneThePhoneWouldNotWriteAndIsRefusedByTheRules() {
        @Suppress("UNCHECKED_CAST")
        val refusals = doc["refusals"] as List<Map<String, Any?>>
        assertEquals(14, refusals.size)
        for (r in refusals) {
            val name = r.s("name")
            assertNotNull(SignerWire.inviteProblem(r.s("invite_text").toByteArray()), "$name is refused")
        }
        // and what the phone writes, with other labels, nonces and times, always reads
        for (label in listOf("A", "Savings, 2026", "x".repeat(40))) {
            val c = SignerWire.challengeText(label, "00112233445566778899aabbccddeeff", 1_800_000_000L, 1_800_000_900L)
            assertNull(SignerWire.inviteProblem(SignerWire.inviteText(invite.copy(instanceName = label, accountLabel = label), c).toByteArray()), label)
        }
    }
}
