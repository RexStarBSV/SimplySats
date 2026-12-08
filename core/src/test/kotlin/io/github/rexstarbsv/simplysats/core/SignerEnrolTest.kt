// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.BitcoinMessage
import io.github.rexstarbsv.simplysats.core.signer.Collected
import io.github.rexstarbsv.simplysats.core.signer.FrameCollector
import io.github.rexstarbsv.simplysats.core.signer.Level3
import io.github.rexstarbsv.simplysats.core.signer.PairPart
import io.github.rexstarbsv.simplysats.core.signer.SignerProblem
import io.github.rexstarbsv.simplysats.core.signer.SignerWire
import io.github.rexstarbsv.simplysats.core.vm.EnrolStep
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import java.math.BigInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The phone side of pairing an offline signer in two exchanges: the invite, the combined code, the seals, and what is saved. */
class SignerEnrolTest {
    @BeforeTest
    fun on() { Level3.enabled = true }

    @AfterTest
    fun off() { Level3.enabled = false }

    private val pin = "4829150731"
    private val deviceKey = BigInteger(1, ByteArray(32) { (it + 3).toByte() })
    private val devicePub = Secp256k1.pubKey(deviceKey)
    private val seed = Bip39.seed(PHRASE_12, "")
    private val account = Keygen.account(PHRASE_12)

    private class Env(val rig: VaultRig) {
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }
        val setup = SetupViewModel(services)
    }

    private fun env() = Env(VaultRig())

    @Suppress("UNCHECKED_CAST")
    private fun payloadOf(frames: List<String>): Map<String, Any?> {
        val c = FrameCollector()
        var out: ByteArray? = null
        for (f in frames) (c.add(f) as? Collected.Complete)?.let { out = it.payload }
        return JsonReader.parseObject(String(assertNotNull(out)))
    }

    private fun Env.begin() {
        setup.chooseNew(); setup.setLevel(ColdLevel.THREE); setup.nextFromOptions()
        assertEquals(SetupStep.SIGNER, setup.state.step)
    }

    @Suppress("UNCHECKED_CAST")
    private fun challengeOf(invite: Map<String, Any?>) = (invite["keycheck"] as Map<String, Any?>)["challenge"] as String

    private fun exportFor(invite: Map<String, Any?>, node: Bip32 = account, sign: Boolean = true, edit: (MutableMap<String, Any?>) -> Unit = {}): Map<String, Any?> {
        val body = linkedMapOf<String, Any?>(
            "v" to 1L, "type" to "cold-signer-export", "instance" to invite["instance"], "account_ref" to invite["account_ref"],
            "mode" to "standard", "name" to "Phone", "account_label" to invite["account_label"], "xpub" to node.xpub(),
            "account_pubkey" to Hex.encode(node.pubKey), "device" to Hex.encode(devicePub),
        )
        edit(body)
        var sig = Secp256k1.signDer(deviceKey, SignerWire.exportDigest(body))
        if (!sign) sig = sig.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        return mapOf("body" to body, "sig" to Hex.encode(sig))
    }

    /** What the signer's unlock signs: the compact signature of the challenge by the key at 0/0 of [node]. */
    private fun keyCheckFor(challenge: String, node: Bip32 = account, edit: (MutableMap<String, Any?>) -> Unit = {}): Map<String, Any?> {
        val key = Keygen.signingKey(node, 0, 0)
        val der = Secp256k1.signDer(key.privKey!!, BitcoinMessage.hash(challenge))
        val (r, s) = rsOf(der)
        val compact = (0..1).map { byteArrayOf((31 + it).toByte()) + r + s }.first { BitcoinMessage.verifyCompact(it, challenge, key.pubKey) }
        val m = linkedMapOf<String, Any?>(
            "challenge_sha256" to SignerWire.challengeSha256(challenge), "pubkey" to Hex.encode(key.pubKey), "signature" to Base64Std.encode(compact),
        )
        edit(m)
        return m
    }

    private fun rsOf(der: ByteArray): Pair<ByteArray, ByteArray> {
        val rl = der[3].toInt()
        val r = BigInteger(1, der.copyOfRange(4, 4 + rl))
        val sl = der[5 + rl].toInt()
        val s = BigInteger(1, der.copyOfRange(6 + rl, 6 + rl + sl))
        fun b32(v: BigInteger) = v.toByteArray().let { b -> ByteArray(32).also { b.takeLast(32).toByteArray().copyInto(it, 32 - minOf(32, b.size)) } }
        return b32(r) to b32(s)
    }

    /** The code the signer shows: its export and key check together. */
    private fun pairing(invite: Map<String, Any?>, export: Map<String, Any?> = exportFor(invite), keycheck: Map<String, Any?> = keyCheckFor(challengeOf(invite))): ByteArray =
        SignerWire.canonical(mapOf("v" to 2L, "type" to "cold-signer-export-keycheck", "export" to export, "keycheck" to keycheck)).toByteArray()

    private fun Env.scan(bytes: ByteArray, chunk: Int = 90) = AnimatedQr.frames(bytes, chunk).forEach { setup.signer.scanned(it) }

    /** Runs the pairing to the seals: the invite shown, the signer's code scanned. Returns the invite. */
    private fun Env.toSeals(): Map<String, Any?> {
        begin()
        val invite = payloadOf(setup.signer.state.frames)
        setup.signer.inviteShown()
        scan(pairing(invite))
        assertEquals(EnrolStep.COMPARE, setup.signer.state.step, "the scan moves on to the seals by itself")
        return invite
    }

    @Test
    fun `enrolment needs no network - offline, the whole run to the seals asks nothing`() {
        val e = env()
        val net = io.github.rexstarbsv.simplysats.core.net.NetworkSession()
        e.services.net = net
        e.toSeals()
        assertEquals(null, net.state.prompt, "no Go online question")
        assertEquals(io.github.rexstarbsv.simplysats.core.net.NetworkMode.OFFLINE, net.mode)
    }

    @Test
    fun `the invite is canonical v2, names a fresh instance key, carries the label and a challenge of the exact shape`() {
        val e = env()
        e.begin()
        val frames = e.setup.signer.state.frames
        val c = FrameCollector()
        var bytes = ByteArray(0)
        for (f in frames) (c.add(f) as? Collected.Complete)?.let { bytes = it.payload }
        val text = String(bytes)
        assertEquals(SignerWire.canonical(JsonReader.parseObject(text)), text)
        assertNull(SignerWire.inviteProblem(bytes), "the invite is one the signer's reader takes")
        val invite = JsonReader.parseObject(text)
        assertEquals(setOf("v", "type", "mode", "instance", "account_ref", "instance_name", "account_label", "keycheck"), invite.keys)
        assertEquals(2L, invite["v"])
        assertEquals("cold-signer-invite", invite["type"])
        assertEquals("standard", invite["mode"])
        val instance = Hex.decode(invite["instance"] as String)
        assertTrue(instance.size == 33 && Secp256k1.decodePoint(instance).isValid)
        @Suppress("UNCHECKED_CAST")
        val kc = invite["keycheck"] as Map<String, Any?>
        assertEquals(setOf("network", "challenge"), kc.keys)
        assertEquals("mainnet", kc["network"])
        val lines = challengeOf(invite).split("\n")
        assertEquals(7, lines.size)
        assertEquals("BSV address ownership challenge v1", lines[0])
        assertEquals("Purpose: Signer key check", lines[1])
        assertEquals("Verifier: Level 3 wallet", lines[2])
        assertEquals("Network: mainnet", lines[3])
        assertTrue(lines[4].matches(Regex("Nonce: [0-9a-f]{32}")))
        assertTrue(lines[5].matches(Regex("Issued: \\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ")))
        assertTrue(lines[6].matches(Regex("Expires: \\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ")))
        val first = invite["instance"]
        e.setup.signer.begin()
        val second = payloadOf(e.setup.signer.state.frames)
        assertTrue(second["instance"] != first, "a fresh key for each wallet")
        assertTrue(challengeOf(second) != challengeOf(invite), "a fresh nonce for each wallet")
        // the label is ASCII, part of the invite, and the verifier of the challenge
        e.setup.signer.setLabel("Safe \u00e9 box")
        assertEquals("Safe  box", e.setup.signer.state.label)
        val renamed = payloadOf(e.setup.signer.state.frames)
        assertEquals("Safe  box", renamed["account_label"])
        assertTrue(challengeOf(renamed).contains("Verifier: Safe  box\n"))
        assertEquals(challengeOf(second).lines()[4], challengeOf(renamed).lines()[4], "the label does not change the nonce")
        // showing the invite again after the signer missed it makes a new nonce
        e.setup.signer.inviteShown()
        e.setup.signer.showInviteAgain()
        assertTrue(challengeOf(payloadOf(e.setup.signer.state.frames)).lines()[4] != challengeOf(renamed).lines()[4])
    }

    @Test
    fun `the steps are numbered 1, 2 and 3 on the phone`() {
        val e = env()
        e.begin()
        assertEquals(1, e.setup.signer.state.stepNumber)
        e.setup.signer.inviteShown()
        assertEquals(2, e.setup.signer.state.stepNumber)
    }

    @Test
    fun `a good code shows the seals first and the wallet is made only after they are confirmed - an xpub and the signer, nothing else`() {
        val e = env()
        val invite = e.toSeals()
        assertEquals(e.rig.seals.signer(Hex.encode(devicePub)), e.setup.signer.state.deviceSeal)
        assertEquals(e.rig.seals.wallet(account.pubKey), e.setup.signer.state.walletSeal)
        assertEquals("Phone", e.setup.signer.state.deviceName)
        assertTrue(e.services.wallets.wallets().isEmpty(), "nothing is made before the seals are confirmed")
        e.setup.signer.confirmSeals()
        assertTrue(e.services.wallets.wallets().isEmpty(), "unticked seals confirm nothing")
        e.setup.signer.setSealsMatch(device = true, wallet = false)
        e.setup.signer.confirmSeals()
        assertTrue(e.services.wallets.wallets().isEmpty())
        e.setup.signer.setSealsMatch(device = true, wallet = true)
        e.setup.signer.confirmSeals()
        assertEquals(SetupStep.PASSWORD, e.setup.state.step, "the wallet is ready; the lock comes next")
        e.setup.setPassword(pin); e.setup.setPasswordConfirm(pin); e.setup.submitPassword()
        assertTrue(e.setup.finished)
        val w = e.services.wallets.wallets().single()
        assertEquals(ColdLevel.THREE, w.level)
        assertTrue(w.signer && w.watchOnly)
        assertEquals(account.xpub(), e.services.addresses.xpub(w.id))
        val stored = assertNotNull(e.services.wallets.signerOf(w.id))
        assertEquals(invite["instance"], stored.instance)
        assertEquals(invite["account_ref"], stored.accountRef)
        assertEquals(Hex.encode(devicePub), stored.device)
        assertEquals("Phone", stored.name)
        val files = e.rig.files.map.keys.filter { it.startsWith("wallets/") }
        assertEquals(setOf("wallets/${w.id}/wallet.json", "wallets/${w.id}/signer.json"), files.toSet())
        for (f in files) {
            val text = String(e.rig.files.map.getValue(f))
            assertFalse(text.contains(stored.instance) || text.contains(stored.device) || text.contains(account.xpub()), f)
        }
        val again = e.rig.restart()
        again.wallets.start()
        assertEquals(stored.instance, again.wallets.signerOf(w.id)?.instance)
        assertTrue(again.wallets.wallets().single().signer)
    }

    @Test
    fun `an export that is not valid is refused for each fault, named as the export, and nothing is made`() {
        val faults: Map<String, Pair<SignerProblem, (Map<String, Any?>) -> Map<String, Any?>>> = mapOf(
            "a bad signature" to (SignerProblem.EXPORT_SIGNATURE to { i -> exportFor(i, sign = false) }),
            "a body changed after signing" to (SignerProblem.EXPORT_SIGNATURE to { i ->
                @Suppress("UNCHECKED_CAST")
                val ex = exportFor(i)
                mapOf("body" to (ex["body"] as Map<String, Any?>).plus("name" to "Fone"), "sig" to ex["sig"])
            }),
            "an xpub of depth 2" to (SignerProblem.XPUB_NOT_ACCOUNT to { i ->
                exportFor(i, Bip32.fromSeed(seed).derivePath(listOf(44L or Bip32.HARDENED, Bip32.HARDENED)))
            }),
            "an xpub of depth 4" to (SignerProblem.XPUB_NOT_ACCOUNT to { i -> exportFor(i, account.child(0)) }),
            "an account that is not hardened" to (SignerProblem.XPUB_NOT_ACCOUNT to { i ->
                exportFor(i, Bip32.fromSeed(seed).derivePath(listOf(44L or Bip32.HARDENED, Bip32.HARDENED, 0L)))
            }),
            "the child number 1'" to (SignerProblem.XPUB_NOT_ACCOUNT to { i ->
                exportFor(i, Bip32.fromSeed(seed).derivePath(listOf(44L or Bip32.HARDENED, Bip32.HARDENED, 1L or Bip32.HARDENED)))
            }),
            "an xpub of another key than the account pubkey" to (SignerProblem.XPUB_KEY_MISMATCH to { i ->
                exportFor(i, account) { it["account_pubkey"] = Hex.encode(devicePub) }
            }),
            "another instance" to (SignerProblem.WRONG_INSTANCE to { i -> exportFor(i) { it["instance"] = "02" + "55".repeat(32) } }),
            "another account_ref" to (SignerProblem.WRONG_ACCOUNT_REF to { i -> exportFor(i) { it["account_ref"] = "std-other" } }),
            "another mode" to (SignerProblem.WRONG_MODE to { i -> exportFor(i) { it["mode"] = "multi" } }),
            "another version" to (SignerProblem.WRONG_VERSION to { i -> exportFor(i) { it["v"] = 2L } }),
            "a version that is not an integer" to (SignerProblem.WRONG_VERSION to { i -> exportFor(i) { it["v"] = "1" } }),
            "another type" to (SignerProblem.WRONG_TYPE to { i -> exportFor(i) { it["type"] = "cold-signer-request" } }),
            "an unknown member" to (SignerProblem.BAD_MEMBERS to { i -> exportFor(i) { it["extra"] = "x" } }),
            "a missing member" to (SignerProblem.BAD_MEMBERS to { i -> exportFor(i) { it.remove("name") } }),
        )
        for ((name, fault) in faults) {
            val e = env()
            e.begin()
            val invite = payloadOf(e.setup.signer.state.frames)
            e.setup.signer.inviteShown()
            e.scan(pairing(invite, export = fault.second(invite)))
            assertEquals(EnrolStep.SCAN, e.setup.signer.state.step, name)
            assertEquals(fault.first, e.setup.signer.state.problem, name)
            assertEquals(PairPart.EXPORT, e.setup.signer.state.part, name)
            assertTrue(e.services.wallets.wallets().isEmpty(), name)
            assertNull(e.setup.signer.state.deviceSeal, name)
        }
    }

    @Test
    fun `a key check that fails creates no wallet and names the key check, the two unlocks did not match`() {
        val other = Keygen.account(PHRASE_12_B)
        val faults: Map<String, Pair<SignerProblem, (String) -> Map<String, Any?>>> = mapOf(
            "another seed answers (its key is not the one derived from the xpub)" to (SignerProblem.KEYCHECK_KEY to { c -> keyCheckFor(c, other) }),
            "a wrong challenge hash" to (SignerProblem.KEYCHECK_CHALLENGE to { c -> keyCheckFor(c) { it["challenge_sha256"] = "00".repeat(32) } }),
            "a signature of the challenge of another invite" to (SignerProblem.KEYCHECK_CHALLENGE to { c ->
                keyCheckFor(c.replace(Regex("Nonce: [0-9a-f]{32}"), "Nonce: " + "ab".repeat(16)))
            }),
            "a wrong pubkey named" to (SignerProblem.KEYCHECK_KEY to { c -> keyCheckFor(c) { it["pubkey"] = Hex.encode(other.child(0).child(0).pubKey) } }),
            "a bad signature" to (SignerProblem.KEYCHECK_SIGNATURE to { c ->
                keyCheckFor(c) {
                    val sig = Base64Std.decode(it["signature"] as String)
                    sig[40] = (sig[40].toInt() xor 1).toByte()
                    it["signature"] = Base64Std.encode(sig)
                }
            }),
            "a signature of another text" to (SignerProblem.KEYCHECK_SIGNATURE to { c ->
                keyCheckFor(c) {
                    val key = Keygen.signingKey(account, 0, 0)
                    val der = Secp256k1.signDer(key.privKey!!, BitcoinMessage.hash("something else"))
                    val (r, s) = rsOf(der)
                    it["signature"] = Base64Std.encode(byteArrayOf(31) + r + s)
                }
            }),
            "a header for an uncompressed key" to (SignerProblem.KEYCHECK_SIGNATURE to { c ->
                keyCheckFor(c) { val sig = Base64Std.decode(it["signature"] as String); sig[0] = 27; it["signature"] = Base64Std.encode(sig) }
            }),
            "a signature that is not 65 bytes" to (SignerProblem.KEYCHECK_SIGNATURE to { c -> keyCheckFor(c) { it["signature"] = Base64Std.encode(ByteArray(64)) } }),
        )
        for ((name, fault) in faults) {
            val e = env()
            e.begin()
            val invite = payloadOf(e.setup.signer.state.frames)
            e.setup.signer.inviteShown()
            e.scan(pairing(invite, keycheck = fault.second(challengeOf(invite))))
            assertEquals(EnrolStep.FAILED, e.setup.signer.state.step, name)
            assertEquals(fault.first, e.setup.signer.state.problem, name)
            assertEquals(PairPart.KEY_CHECK, e.setup.signer.state.part, name)
            assertNull(e.setup.signer.state.deviceSeal, "$name: no seal is shown for a pairing that failed")
            assertEquals(SetupStep.SIGNER, e.setup.state.step, name)
            assertTrue(e.services.wallets.wallets().isEmpty(), "$name: the wallet is NOT created")
            assertTrue(e.rig.files.map.keys.none { it.startsWith("wallets/") }, name)
        }
    }

    @Test
    fun `a key check that is not readable stays on the scan and creates nothing`() {
        for ((name, edit) in mapOf<String, (MutableMap<String, Any?>) -> Unit>(
            "an unknown member" to { it["x"] = 1L },
            "a missing member" to { it.remove("pubkey") },
            "a pubkey that is not a key" to { it["pubkey"] = "zz" },
        )) {
            val e = env()
            e.begin()
            val invite = payloadOf(e.setup.signer.state.frames)
            e.setup.signer.inviteShown()
            e.scan(pairing(invite, keycheck = keyCheckFor(challengeOf(invite), edit = edit)))
            assertEquals(EnrolStep.SCAN, e.setup.signer.state.step, name)
            assertEquals(PairPart.KEY_CHECK, e.setup.signer.state.part, name)
            assertTrue(e.services.wallets.wallets().isEmpty(), name)
        }
    }

    @Test
    fun `a code that is not the pairing code is refused as a whole`() {
        val e = env()
        e.begin()
        val invite = payloadOf(e.setup.signer.state.frames)
        e.setup.signer.inviteShown()
        e.scan(SignerWire.canonical(exportFor(invite)).toByteArray())
        assertEquals(EnrolStep.SCAN, e.setup.signer.state.step)
        assertEquals(PairPart.MESSAGE, e.setup.signer.state.part)
        assertEquals(SignerProblem.BAD_MEMBERS, e.setup.signer.state.problem)
        e.scan(pairing(invite))
        assertEquals(EnrolStep.COMPARE, e.setup.signer.state.step, "a good code after a bad one still works")
    }

    @Test
    fun `frames of two payloads, a broken frame and a stray code are handled and a good scan still works`() {
        val e = env()
        e.begin()
        val invite = payloadOf(e.setup.signer.state.frames)
        e.setup.signer.inviteShown()
        val a = AnimatedQr.frames(pairing(invite), 90)
        val b = AnimatedQr.frames(pairing(invite, export = exportFor(invite) { it["name"] = "Other phone" }), 90)
        assertTrue(a.size > 2)
        e.setup.signer.scanned("https://example.com")
        assertEquals(0, e.setup.signer.state.scanHave, "a code of another kind is ignored")
        e.setup.signer.scanned(a[0])
        assertEquals(1, e.setup.signer.state.scanHave)
        e.setup.signer.scanned(b[1])
        assertEquals(AnimatedQr.Problem.MIXED, e.setup.signer.state.frameProblem)
        assertEquals(0, e.setup.signer.state.scanHave, "mixed frames start the collection again")
        e.setup.signer.scanned(a[1].dropLast(1) + "!")
        assertEquals(AnimatedQr.Problem.BAD_FRAME, e.setup.signer.state.frameProblem)
        a.reversed().plus(a[0]).forEach { e.setup.signer.scanned(it) }
        assertEquals(EnrolStep.COMPARE, e.setup.signer.state.step)
    }

    @Test
    fun `going back from the invite or the scan throws everything away and nothing was saved`() {
        val e = env()
        e.toSeals()
        assertTrue(e.setup.back())
        assertEquals(SetupStep.NEW_OPTIONS, e.setup.state.step)
        assertEquals(EnrolStep.INVITE, e.setup.signer.state.step)
        assertNull(e.setup.signer.state.deviceSeal)
        assertTrue(e.services.wallets.wallets().isEmpty())
        assertTrue(e.rig.files.map.keys.none { it.startsWith("wallets/") })
    }

    @Test
    fun `the same signer cannot be enrolled twice`() {
        val e = env()
        e.toSeals()
        e.setup.signer.setSealsMatch(true, true); e.setup.signer.confirmSeals()
        e.setup.setPassword(pin); e.setup.setPasswordConfirm(pin); e.setup.submitPassword()
        assertTrue(e.setup.finished)
        val again = SetupViewModel(e.services)
        again.chooseSigner()
        val invite = payloadOf(again.signer.state.frames)
        again.signer.inviteShown()
        AnimatedQr.frames(pairing(invite), 90).forEach { again.signer.scanned(it) }
        again.signer.setSealsMatch(true, true); again.signer.confirmSeals()
        again.setPassword(pin); again.submitPassword()
        assertEquals(io.github.rexstarbsv.simplysats.core.vm.SetupError.DUPLICATE, again.state.error)
        assertFalse(again.finished)
        assertEquals(1, e.rig.files.map.keys.count { it.endsWith("/signer.json") }, "nothing more was saved")
    }
}
