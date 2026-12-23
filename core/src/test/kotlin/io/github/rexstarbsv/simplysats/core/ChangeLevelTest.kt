// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.LevelChange
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.BitcoinMessage
import io.github.rexstarbsv.simplysats.core.signer.Collected
import io.github.rexstarbsv.simplysats.core.signer.FrameCollector
import io.github.rexstarbsv.simplysats.core.signer.KeyCheckProof
import io.github.rexstarbsv.simplysats.core.signer.Level3
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment
import io.github.rexstarbsv.simplysats.core.signer.SignerWire
import io.github.rexstarbsv.simplysats.core.vault.Refusal
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vm.ChangeLevelViewModel
import io.github.rexstarbsv.simplysats.core.vm.EnrolStep
import io.github.rexstarbsv.simplysats.core.vm.LevelError
import io.github.rexstarbsv.simplysats.core.vm.LevelState
import io.github.rexstarbsv.simplysats.core.vm.LevelStep
import io.github.rexstarbsv.simplysats.core.vm.LevelTarget
import io.github.rexstarbsv.simplysats.core.vm.MoreRow
import io.github.rexstarbsv.simplysats.core.vm.MoreViewModel
import java.math.BigInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Changing a wallet's cold level: what the vault holds before and after, and the refusals. The words never change, so neither does the xpub. */
class ChangeLevelTest {
    @AfterTest
    fun switchOff() { Level3.enabled = false }

    private val pin = "4829150731"
    private val short = "482915"
    private val extra = "extra word"
    private val words24 = PHRASE_24
    private val words12 = PHRASE_12

    private val SWAPPED_REFUSAL = Refusal.BAD_WORDS

    private class Stubborn : MemoryFiles() {
        override fun deleteFile(path: String) {}
    }

    private fun VaultRig.ready(secret: String = pin, kind: LockKind = LockKind.PIN): VaultRig {
        // a lock below the rule can only come from an older version
        val made = if (io.github.rexstarbsv.simplysats.core.lock.LockRules.meets(kind, secret)) vault.setLock(kind, secret) else vault.setLockOlderRules(kind, secret)
        assertIs<VaultOutcome.Done<Unit>>(made)
        return this
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> VaultOutcome<T>.done(): T {
        if (this !is VaultOutcome.Done<*>) kotlin.test.fail("expected Done, got $this")
        return value as T
    }

    private fun VaultRig.one(words: String = words24, pass: String = "") =
        vault.addWithSeed(vault.newId(), words, pass, "One", pin).done()

    private fun VaultRig.two(words: String = words24, pass: String = "", count: Int = words.split(" ").size) =
        vault.addLevelTwo(vault.newId(), Keygen.account(words, pass).xpub(), count, pass.isNotEmpty(), "Two").done()

    private fun VaultRig.receive(id: String) = (0..4).map { WatchOnly.receiveAddress(vault.meta(id)!!.xpub, it.toLong(), Address.P2PKH_MAINNET) }

    private fun VaultRig.walletBytes(id: String): List<ByteArray> = files.names("wallets/$id").map { files.read("wallets/$id/$it")!! }

    private fun contains(hay: ByteArray, text: String): Boolean {
        val n = text.toByteArray()
        return (0..hay.size - n.size).any { i -> n.indices.all { hay[i + it] == n[it] } }
    }

    private fun enrolment() =
        SignerEnrolment("02" + "11".repeat(32), "std-aabbccdd", "03" + "22".repeat(32), "Signer", "Phone")

    /** A key check answered by a signer that holds these words, over a challenge of this phone's. */
    private fun proof(words: String, pass: String = ""): KeyCheckProof {
        val challenge = SignerWire.challengeText("Wallet", "ab".repeat(16), 1_000_000L, 1_000_900L)
        return KeyCheckProof(challenge, keyCheckFor(challenge, Keygen.account(words, pass)))
    }

    private val proof24 get() = proof(words24)

    // ── 1 to 2 ────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `one to two deletes the seed, keeps the xpub-only record and moves no address`() {
        val r = VaultRig().ready()
        val m = r.one()
        val addressesBefore = r.receive(m.id)
        assertTrue(r.files.names("wallets/${m.id}").contains("seed_state.json"))
        val out = r.vault.lowerToLevelTwo(m.id, words24, "", pin).done()
        assertEquals(ColdLevel.TWO, out.level)
        assertFalse(out.watchOnly)
        assertEquals(m.xpub, out.xpub)
        assertContentEquals(m.accountPub, out.accountPub)
        val after = r.vault.meta(m.id)!!
        assertEquals(ColdLevel.TWO, after.level)
        assertEquals(m.xpub, after.xpub)
        assertEquals(addressesBefore, r.receive(m.id))
        assertEquals(listOf("wallet.json"), r.files.names("wallets/${m.id}"), "only the xpub-only record is left")
        assertTrue(r.keys.keys.keys.none { it.endsWith(Vault.SEED_ALIAS_SUFFIX) }, "the seed's own Keystore key is deleted")
        assertTrue(r.keys.keys.containsKey(Vault.WALLET_ALIAS_PREFIX + m.id), "the wallet key stays: wallet.json needs it")
        assertEquals(VaultOutcome.Refused(Refusal.NOT_LEVEL_ONE), r.vault.reveal(m.id, pin))
        r.wallets.start()
        assertFalse(r.wallets.wallets().first().holdsWords)
    }

    @Test
    fun `one to two with a 25th word keeps its bit and refuses a wrong one`() {
        val r = VaultRig().ready()
        val m = r.one(words12, extra)
        assertEquals(VaultOutcome.Refused(Refusal.WORDS_DO_NOT_MATCH), r.vault.lowerToLevelTwo(m.id, words12, "", pin))
        assertEquals(VaultOutcome.Refused(Refusal.WORDS_DO_NOT_MATCH), r.vault.lowerToLevelTwo(m.id, words12, "other", pin))
        assertTrue(r.files.names("wallets/${m.id}").contains("seed_state.json"), "a refusal changes nothing")
        val out = r.vault.lowerToLevelTwo(m.id, words12, extra, pin).done()
        assertTrue(out.uses25thWord)
        assertEquals(12, out.wordCount)
    }

    @Test
    fun `one to two refuses wrong words, a wrong order, a bad phrase and a wrong PIN, and keeps the seed`() {
        val r = VaultRig().ready()
        val m = r.one()
        assertEquals(VaultOutcome.Refused(Refusal.WORDS_DO_NOT_MATCH), r.vault.lowerToLevelTwo(m.id, PHRASE_12_B, "", pin))
        val swapped = words24.split(" ").toMutableList().also { val t = it[0]; it[0] = it[2]; it[2] = t }.joinToString(" ")
        assertEquals(VaultOutcome.Refused(SWAPPED_REFUSAL), r.vault.lowerToLevelTwo(m.id, swapped, "", pin))
        assertEquals(VaultOutcome.Refused(Refusal.BAD_WORDS), r.vault.lowerToLevelTwo(m.id, "abandon abandon", "", pin))
        assertEquals(VaultOutcome.WrongSecret, r.vault.lowerToLevelTwo(m.id, words24, "", "0000000000"))
        assertEquals(ColdLevel.ONE, r.vault.meta(m.id)!!.level)
        assertEquals(words24.split(" "), r.vault.reveal(m.id, pin).done())
    }

    @Test
    fun `the deletion is verified - a seed that stays keeps the level and removes nothing else`() {
        val files = Stubborn()
        val r = VaultRig(files = files).ready()
        val m = r.one()
        assertEquals(VaultOutcome.Refused(Refusal.DELETION_NOT_VERIFIED), r.vault.lowerToLevelTwo(m.id, words24, "", pin))
        assertEquals(ColdLevel.ONE, r.vault.meta(m.id)!!.level)
        assertEquals(words24.split(" "), r.vault.reveal(m.id, pin).done())
    }

    @Test
    fun `a stranded temp copy of the seed goes too`() {
        val r = VaultRig().ready()
        val m = r.one()
        r.files.write("wallets/${m.id}/seed_state.json.tmp", r.files.read("wallets/${m.id}/seed_state.json")!!)
        r.vault.lowerToLevelTwo(m.id, words24, "", pin).done()
        assertNull(r.files.read("wallets/${m.id}/seed_state.json.tmp"))
    }

    // ── 2 to 1 ────────────────────────────────────────────────────────────────────────────────

    @Test
    fun `two to one stores the words under the lock and leaves the xpub and addresses alone`() {
        val r = VaultRig().ready()
        val m = r.two()
        val addressesBefore = r.receive(m.id)
        assertFalse(r.files.names("wallets/${m.id}").contains("seed_state.json"))
        val out = r.vault.raiseToLevelOne(m.id, words24, "", pin).done()
        assertEquals(ColdLevel.ONE, out.level)
        assertEquals(m.xpub, out.xpub)
        assertEquals(addressesBefore, r.receive(m.id))
        assertTrue(r.files.names("wallets/${m.id}").contains("seed_state.json"))
        assertEquals(words24.split(" "), r.vault.reveal(m.id, pin).done())
        r.wallets.start()
        assertTrue(r.wallets.wallets().first().holdsWords)
    }

    @Test
    fun `two to one with a 25th word`() {
        val r = VaultRig().ready()
        val m = r.two(words12, extra)
        assertEquals(VaultOutcome.Refused(Refusal.WORDS_DO_NOT_MATCH), r.vault.raiseToLevelOne(m.id, words12, "", pin))
        val out = r.vault.raiseToLevelOne(m.id, words12, extra, pin).done()
        assertTrue(out.uses25thWord)
        assertNotNull(r.vault.withAccount(m.id, pin, extra) { it.xpub() }.done())
    }

    @Test
    fun `two to one is refused on Android 7 to 10`() {
        for (sdk in listOf(24, 26, 29)) {
            val r = VaultRig(sdk = sdk).ready()
            val m = r.two()
            assertEquals(VaultOutcome.Refused(Refusal.NEEDS_NEWER_ANDROID), r.vault.raiseToLevelOne(m.id, words24, "", pin), "sdk $sdk")
            assertEquals(ColdLevel.TWO, r.vault.meta(m.id)!!.level)
            assertFalse(r.files.names("wallets/${m.id}").contains("seed_state.json"))
        }
        val r30 = VaultRig(sdk = 30).ready()
        assertIs<VaultOutcome.Done<*>>(r30.vault.raiseToLevelOne(r30.two().id, words24, "", pin))
    }

    @Test
    fun `two to one refuses wrong words and a lock that is too weak, writing nothing`() {
        val r = VaultRig().ready(short)
        val m = r.two()
        assertEquals(VaultOutcome.Refused(Refusal.WORDS_DO_NOT_MATCH), r.vault.raiseToLevelOne(m.id, words12, "", short))
        assertEquals(VaultOutcome.Refused(Refusal.LOCK_TOO_WEAK_FOR_KEYS), r.vault.raiseToLevelOne(m.id, words24, "", short))
        assertFalse(r.files.names("wallets/${m.id}").contains("seed_state.json"))
        assertEquals(ColdLevel.TWO, r.vault.meta(m.id)!!.level)
        // a password of 8 meets the level 1 floor
        assertIs<VaultOutcome.Done<Unit>>(r.vault.changeLock(short, LockKind.PASSWORD, "longenough"))
        assertIs<VaultOutcome.Done<*>>(r.vault.raiseToLevelOne(m.id, words24, "", "longenough"))
    }

    @Test
    fun `two to one with a PIN of 10 meets the floor too`() {
        val r = VaultRig().ready(short)
        val m = r.two()
        assertEquals(VaultOutcome.Refused(Refusal.LOCK_TOO_WEAK_FOR_KEYS), r.vault.raiseToLevelOne(m.id, words24, "", short))
        assertIs<VaultOutcome.Done<Unit>>(r.vault.changeLock(short, LockKind.PIN, pin))
        assertIs<VaultOutcome.Done<*>>(r.vault.raiseToLevelOne(m.id, words24, "", pin))
    }

    // ── 1 or 2 to 3, and 3 to 2 or 1 ──────────────────────────────────────────────────────────

    @Test
    fun `same words to level 3 needs the same xpub`() {
        val r = VaultRig().ready()
        val m = r.one()
        val wrong = Keygen.account(PHRASE_12_B).xpub()
        assertEquals(VaultOutcome.Refused(Refusal.WRONG_XPUB), r.vault.pairToSigner(m.id, wrong, enrolment(), proof24, pin))
        assertEquals(VaultOutcome.Refused(Refusal.BAD_XPUB), r.vault.pairToSigner(m.id, "xpub-not", enrolment(), proof24, pin))
        assertEquals(ColdLevel.ONE, r.vault.meta(m.id)!!.level)
        assertTrue(r.files.names("wallets/${m.id}").contains("seed_state.json"))
        assertNull(r.vault.signerOf(m.id))
        val addressesBefore = r.receive(m.id)
        val out = r.vault.pairToSigner(m.id, m.xpub, enrolment(), proof24, pin).done()
        assertEquals(ColdLevel.THREE, out.level)
        assertTrue(out.watchOnly)
        assertEquals(m.xpub, out.xpub)
        assertEquals(addressesBefore, r.receive(m.id))
        assertNotNull(r.vault.signerOf(m.id))
        assertFalse(r.files.names("wallets/${m.id}").contains("seed_state.json"), "the words of a level 1 wallet go when it is paired")
    }

    @Test
    fun `a level 2 wallet pairs to level 3 and a stubborn seed blocks level 1 to 3`() {
        val r = VaultRig().ready()
        val m = r.two()
        assertEquals(VaultOutcome.WrongSecret, r.vault.pairToSigner(m.id, m.xpub, enrolment(), proof24, "0000000000"))
        assertEquals(ColdLevel.THREE, r.vault.pairToSigner(m.id, m.xpub, enrolment(), proof24, pin).done().level)
        val files = Stubborn()
        val s = VaultRig(files = files).ready()
        val one = s.one()
        assertEquals(VaultOutcome.Refused(Refusal.DELETION_NOT_VERIFIED), s.vault.pairToSigner(one.id, one.xpub, enrolment(), proof24, pin))
        assertEquals(ColdLevel.ONE, s.vault.meta(one.id)!!.level)
        assertNull(s.vault.signerOf(one.id), "the enrolment is not kept for a change that did not happen")
    }

    @Test
    fun `three to two keeps the xpub and drops the enrolment, three to one asks the words`() {
        val r = VaultRig().ready()
        val m = r.two()
        r.vault.pairToSigner(m.id, m.xpub, enrolment(), proof24, pin).done()
        val before = r.receive(m.id)
        val bad = r.vault.raiseToLevelOne(m.id, words12, "", pin)
        assertEquals(VaultOutcome.Refused(Refusal.WORDS_DO_NOT_MATCH), bad)
        val up = r.vault.raiseToLevelOne(m.id, words24, "", pin).done()
        assertEquals(ColdLevel.ONE, up.level)
        assertEquals(before, r.receive(m.id))
        assertNull(r.vault.signerOf(m.id))
        val s = VaultRig().ready()
        val t = s.two(words12, extra)
        s.vault.pairToSigner(t.id, t.xpub, enrolment(), proof(words12, extra), pin).done()
        val down = s.vault.lowerSignerToLevelTwo(t.id, 12, true, pin).done()
        assertEquals(ColdLevel.TWO, down.level)
        assertFalse(down.watchOnly)
        assertTrue(down.uses25thWord)
        assertEquals(t.xpub, down.xpub)
        assertNull(s.vault.signerOf(t.id))
        assertEquals(VaultOutcome.Refused(Refusal.NOT_THIS_LEVEL), s.vault.lowerSignerToLevelTwo(t.id, 12, true, pin))
    }

    // ── the view model ────────────────────────────────────────────────────────────────────────

    private class Env(val rig: VaultRig, level3: Boolean) {
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }.also { Level3.enabled = level3 }
        fun vm() = ChangeLevelViewModel(services)
    }

    private fun env(sdk: Int = 34, level3: Boolean = true, lock: String = pin, kind: LockKind = LockKind.PIN) =
        Env(VaultRig(sdk = sdk).ready(lock, kind), level3)

    private fun Env.use(id: String) { rig.vault.setCurrentId(id); rig.wallets.start() }

    private fun ChangeLevelViewModel.type(words: String, pass: String? = null) {
        words.split(" ").forEachIndexed { i, w -> setWord(i, w) }
        pass?.let { setTypedPassphrase(it) }
        submitWords()
    }

    @Test
    fun `the offered moves follow the level, and a release build offers only one and two`() {
        val on = env(level3 = true)
        val one = on.rig.one(); on.use(one.id)
        assertEquals(listOf(LevelTarget.TWO, LevelTarget.SIGNER_SAME, LevelTarget.SIGNER_FRESH), on.vm().options())
        val off = env(level3 = false)
        val a = off.rig.one(); off.use(a.id)
        assertEquals(listOf(LevelTarget.TWO), off.vm().options())
        val two = env(level3 = false)
        val b = two.rig.two(); two.use(b.id)
        assertEquals(listOf(LevelTarget.ONE), two.vm().options())
        val v = off.vm()
        v.choose(LevelTarget.SIGNER_SAME)
        v.choose(LevelTarget.SIGNER_FRESH)
        assertEquals(LevelStep.CHOOSE, v.state.step, "the level 3 moves cannot be started with the switch off")
        assertNull(v.state.target)
    }

    @Test
    fun `the wallet menu shows Change cold level only when a move exists`() {
        val off = env(level3 = false)
        val a = off.rig.two(); off.use(a.id)
        assertTrue(MoreRow.CHANGE_LEVEL in MoreViewModel(off.services).rows())
        val b = off.rig.two(PHRASE_12_B)
        off.rig.vault.pairToSigner(b.id, b.xpub, enrolment(), proof(PHRASE_12_B), pin).done()
        off.use(b.id)
        assertFalse(MoreRow.CHANGE_LEVEL in MoreViewModel(off.services).rows(), "a level 3 wallet has no move while level 3 is off")
        val on = env(level3 = true)
        val c = on.rig.two(); on.rig.vault.pairToSigner(c.id, c.xpub, enrolment(), proof24, pin).done(); on.use(c.id)
        assertTrue(MoreRow.CHANGE_LEVEL in MoreViewModel(on.services).rows())
    }

    @Test
    fun `one to two through the screens - review, every word, the typed PIN`() {
        val e = env()
        val m = e.rig.one(); e.use(m.id)
        val vm = e.vm()
        vm.choose(LevelTarget.TWO)
        assertEquals(LevelStep.REVIEW, vm.state.step)
        vm.confirmReview()
        assertEquals(LevelStep.WORDS, vm.state.step)
        assertEquals(24, vm.state.typed.size)
        vm.submitWords()
        assertEquals(LevelError.WORDS_INCOMPLETE, vm.state.error)
        vm.type(PHRASE_24.replaceFirst("legal", "winner"))
        assertEquals(LevelError.MISMATCH, vm.state.error)
        assertEquals(LevelStep.WORDS, vm.state.step)
        vm.type(PHRASE_24)
        assertEquals(LevelStep.SECRET, vm.state.step)
        vm.confirm()
        assertEquals(LevelError.SECRET_EMPTY, vm.state.error)
        vm.setSecret("0000000000"); vm.confirm()
        assertEquals(LevelError.WRONG_SECRET, vm.state.error)
        vm.setSecret(pin); vm.confirm()
        assertEquals(LevelStep.DONE, vm.state.step)
        assertEquals(ColdLevel.TWO, vm.state.done!!.level)
        assertEquals(ColdLevel.TWO, e.services.wallets.wallets().first().level)
        assertTrue(vm.state.typed.isEmpty() && vm.state.secret.isEmpty())
    }

    @Test
    fun `a wipe while the change runs leaves the change stored and writes nothing back to the wiped screen`() {
        var during: (() -> Unit)? = null
        val files = object : MemoryFiles() {
            override fun write(path: String, bytes: ByteArray) {
                super.write(path, bytes)
                during?.let { during = null; it() }
            }
        }
        val e = Env(VaultRig(files = files).ready(), true)
        val m = e.rig.one(); e.use(m.id)
        val vm = e.vm()
        vm.choose(LevelTarget.TWO); vm.confirmReview(); vm.type(PHRASE_24)
        vm.setSecret(pin)
        during = { vm.wipe() }
        vm.confirm()
        assertEquals(LevelState(), vm.state, "the screen stays wiped: no DONE, no secret written back")
        assertEquals(ColdLevel.TWO, e.services.wallets.wallets().first().level, "the change itself is whole")
    }

    @Test
    fun `two to one on Android 10 stops at the choice`() {
        val e = env(sdk = 29)
        val m = e.rig.two(); e.use(m.id)
        val vm = e.vm()
        vm.choose(LevelTarget.ONE)
        assertEquals(LevelStep.CHOOSE, vm.state.step)
        assertEquals(LevelError.NEEDS_NEWER_ANDROID, vm.state.error)
    }

    @Test
    fun `two to one with a weak lock goes through the Strengthen step`() {
        val e = env(lock = short)
        val m = e.rig.two(); e.use(m.id)
        val vm = e.vm()
        vm.choose(LevelTarget.ONE); vm.confirmReview()
        vm.type(PHRASE_24)
        vm.setSecret(short); vm.confirm()
        assertEquals(LevelStep.STRENGTHEN, vm.state.step)
        assertEquals(ColdLevel.TWO, e.rig.vault.meta(m.id)!!.level)
        vm.setNewSecret("12345678"); vm.setNewSecretConfirm("12345678")
        vm.setLockKind(LockKind.PIN); vm.setNewSecret("135790"); vm.setNewSecretConfirm("135790"); vm.submitStronger()
        assertEquals(LevelError.LOCK_WEAK, vm.state.error, "a PIN under 10 digits is still too weak")
        vm.setLockKind(LockKind.PASSWORD); vm.setNewSecret("longenough"); vm.setNewSecretConfirm("different!!"); vm.submitStronger()
        assertEquals(LevelError.LOCK_MISMATCH, vm.state.error)
        vm.setNewSecretConfirm("longenough"); vm.submitStronger()
        assertEquals(LevelStep.DONE, vm.state.step)
        assertEquals(ColdLevel.ONE, e.rig.vault.meta(m.id)!!.level)
        assertIs<VaultOutcome.Done<*>>(e.rig.vault.verify("longenough"))
    }

    @Test
    fun `three to two asks the word count and the 25th word, then the PIN`() {
        val e = env()
        val m = e.rig.two(words12, extra); e.rig.vault.pairToSigner(m.id, m.xpub, enrolment(), proof(words12, extra), pin).done(); e.use(m.id)
        val vm = e.vm()
        vm.choose(LevelTarget.TWO); vm.confirmReview()
        assertEquals(LevelStep.DETAILS, vm.state.step)
        vm.setWordCount(12); vm.setUsesPassphrase(true); vm.submitDetails()
        assertEquals(LevelStep.SECRET, vm.state.step)
        vm.setSecret(pin); vm.confirm()
        val w = e.services.wallets.wallets().first()
        assertEquals(ColdLevel.TWO, w.level)
        assertEquals(12, w.wordCount)
        assertTrue(w.hasPassphrase)
    }

    @Test
    fun `fresh words choice sends nothing and stays on its own page`() {
        val e = env()
        val m = e.rig.one(); e.use(m.id)
        val vm = e.vm()
        vm.choose(LevelTarget.TWO)
        vm.useFreshWords()
        assertEquals(LevelStep.FRESH, vm.state.step)
        assertEquals(ColdLevel.ONE, e.rig.vault.meta(m.id)!!.level)
        assertTrue(vm.back())
        assertEquals(LevelStep.REVIEW, vm.state.step)
    }

    // ── same words to level 3 through the pairing flow ────────────────────────────────────────

    private val deviceKey = BigInteger(1, ByteArray(32) { (it + 3).toByte() })
    private val devicePub = Secp256k1.pubKey(deviceKey)

    private fun payloadOf(frames: List<String>): Map<String, Any?> {
        val c = FrameCollector()
        var out: ByteArray? = null
        for (f in frames) (c.add(f) as? Collected.Complete)?.let { out = it.payload }
        return JsonReader.parseObject(String(assertNotNull(out)))
    }

    @Suppress("UNCHECKED_CAST")
    private fun challengeOf(invite: Map<String, Any?>) = (invite["keycheck"] as Map<String, Any?>)["challenge"] as String

    private fun exportFor(invite: Map<String, Any?>, node: Bip32): Map<String, Any?> {
        val body = linkedMapOf<String, Any?>(
            "v" to 1L, "type" to "cold-signer-export", "instance" to invite["instance"], "account_ref" to invite["account_ref"],
            "mode" to "standard", "name" to "Phone", "account_label" to invite["account_label"], "xpub" to node.xpub(),
            "account_pubkey" to Hex.encode(node.pubKey), "device" to Hex.encode(devicePub),
        )
        val sig = Secp256k1.signDer(deviceKey, SignerWire.exportDigest(body))
        return mapOf("body" to body, "sig" to Hex.encode(sig))
    }

    private fun keyCheckFor(challenge: String, node: Bip32): Map<String, Any?> {
        val key = Keygen.signingKey(node, 0, 0)
        val der = Secp256k1.signDer(key.privKey!!, BitcoinMessage.hash(challenge))
        val rl = der[3].toInt()
        val sl = der[5 + rl].toInt()
        fun b32(v: BigInteger) = v.toByteArray().let { b -> ByteArray(32).also { b.takeLast(32).toByteArray().copyInto(it, 32 - minOf(32, b.size)) } }
        val rs = b32(BigInteger(1, der.copyOfRange(4, 4 + rl))) + b32(BigInteger(1, der.copyOfRange(6 + rl, 6 + rl + sl)))
        val compact = (0..1).map { byteArrayOf((31 + it).toByte()) + rs }.first { BitcoinMessage.verifyCompact(it, challenge, key.pubKey) }
        return linkedMapOf(
            "challenge_sha256" to SignerWire.challengeSha256(challenge),
            "pubkey" to Hex.encode(key.pubKey), "signature" to Base64Std.encode(compact),
        )
    }

    private fun ChangeLevelViewModel.pairWith(node: Bip32) {
        val invite = payloadOf(pairing.state.frames)
        pairing.inviteShown()
        val code = SignerWire.canonical(
            mapOf("v" to 2L, "type" to "cold-signer-export-keycheck", "export" to exportFor(invite, node), "keycheck" to keyCheckFor(challengeOf(invite), node)),
        ).toByteArray()
        AnimatedQr.frames(code, 90).forEach { pairing.scanned(it) }
    }

    @Test
    fun `same words to level 3 - the paired xpub is checked, the words and the xpub stay what they were`() {
        val e = env()
        val m = e.rig.one(); e.use(m.id)
        val addressesBefore = e.rig.receive(m.id)
        val vm = e.vm()
        vm.choose(LevelTarget.SIGNER_SAME); vm.confirmReview()
        assertEquals(LevelStep.PAIR, vm.state.step)
        // a signer holding other words is refused at the code, before the seals
        vm.pairWith(Keygen.account(PHRASE_12_B))
        assertTrue(vm.pairing.state.wrongWallet)
        assertEquals(EnrolStep.SCAN, vm.pairing.state.step)
        assertEquals(ColdLevel.ONE, e.rig.vault.meta(m.id)!!.level)
        vm.pairing.showInviteAgain()
        val node = Keygen.account(words24)
        vm.pairWith(node)
        assertFalse(vm.pairing.state.wrongWallet)
        assertEquals(EnrolStep.COMPARE, vm.pairing.state.step)
        vm.pairing.setSealsMatch(device = true, wallet = true)
        vm.pairing.confirmSeals()
        assertEquals(LevelStep.SECRET, vm.state.step)
        assertEquals(ColdLevel.ONE, e.rig.vault.meta(m.id)!!.level, "nothing changes before the PIN")
        vm.setSecret(pin); vm.confirm()
        assertEquals(LevelStep.DONE, vm.state.step)
        val after = e.rig.vault.meta(m.id)!!
        assertEquals(ColdLevel.THREE, after.level)
        assertEquals(m.xpub, after.xpub)
        assertEquals(addressesBefore, e.rig.receive(m.id))
        assertTrue(e.services.wallets.wallets().first().signer)
        assertFalse(e.rig.files.names("wallets/${m.id}").contains("seed_state.json"))
    }

    @Test
    fun `a change result type never prints the words`() {
        assertFalse(LevelChange.ToTwo(words24.split(" "), "secret pass").toString().contains("legal"))
        assertFalse(LevelChange.ToOne(words24.split(" "), "secret pass").toString().contains("secret"))
    }
}
