// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.NoLedger
import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.data.LedgerView
import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.LevelChange
import io.github.rexstarbsv.simplysats.core.data.LevelChangeResult
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.data.WalletNetwork
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.signer.BitcoinMessage
import io.github.rexstarbsv.simplysats.core.signer.KeyCheckProof
import io.github.rexstarbsv.simplysats.core.signer.Level3
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment
import io.github.rexstarbsv.simplysats.core.signer.SignerWire
import io.github.rexstarbsv.simplysats.core.vault.Refusal
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vault.VaultWallets
import io.github.rexstarbsv.simplysats.core.vm.ChangeLevelViewModel
import io.github.rexstarbsv.simplysats.core.vm.FreshMove
import io.github.rexstarbsv.simplysats.core.vm.LevelStep
import io.github.rexstarbsv.simplysats.core.vm.LevelTarget
import io.github.rexstarbsv.simplysats.core.vm.MoveBannerState
import io.github.rexstarbsv.simplysats.core.vm.MoveBannerViewModel
import java.io.IOException
import java.math.BigInteger
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The fixes of "Change cold level": seal before deleting, the start-up reconcile, the seed's own Keystore key,
 * the signer's proof, the shape of the words, and the fresh-words move.
 */
class ChangeLevelReviewTest {
    @AfterTest
    fun switchOff() { Level3.enabled = false }

    private val pin = "4829150731"
    private val words24 = PHRASE_24
    private val words12 = PHRASE_12
    private val extra = "extra word"

    /** Files that can be told to fail a write or a delete, or to do something right after a delete. */
    private class Flaky : MemoryFiles() {
        var failWrite: (String) -> Boolean = { false }
        var failDelete: (String) -> Boolean = { false }
        var afterDelete: (String) -> Unit = {}
        override fun write(path: String, bytes: ByteArray) {
            if (failWrite(path)) throw IOException("disk")
            super.write(path, bytes)
        }
        override fun deleteFile(path: String) {
            if (failDelete(path)) throw IOException("busy")
            super.deleteFile(path)
            afterDelete(path)
        }
    }

    private fun VaultRig.ready(secret: String = pin): VaultRig {
        assertIs<VaultOutcome.Done<Unit>>(vault.setLock(LockKind.PIN, secret))
        return this
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> VaultOutcome<T>.done(): T {
        if (this !is VaultOutcome.Done<*>) kotlin.test.fail("expected Done, got $this")
        return value as T
    }

    private fun VaultRig.one(words: String = words24, pass: String = "") = vault.addWithSeed(vault.newId(), words, pass, "One", pin).done()

    private fun VaultRig.two(words: String = words24, pass: String = "", count: Int = words.split(" ").size) =
        vault.addLevelTwo(vault.newId(), Keygen.account(words, pass).xpub(), count, pass.isNotEmpty(), "Two").done()

    private fun VaultRig.dir(id: String) = files.names("wallets/$id").sorted()
    private fun VaultRig.walletAlias(id: String) = Vault.WALLET_ALIAS_PREFIX + id
    private fun VaultRig.seedAlias(id: String) = Vault.WALLET_ALIAS_PREFIX + id + Vault.SEED_ALIAS_SUFFIX
    private fun VaultRig.seedPath(id: String) = "wallets/$id/seed_state.json"

    private fun enrolment() = SignerEnrolment("02" + "11".repeat(32), "std-aabbccdd", "03" + "22".repeat(32), "Signer", "Phone")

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

    private fun proof(words: String, pass: String = ""): KeyCheckProof {
        val challenge = SignerWire.challengeText("Wallet", "ab".repeat(16), 1_000_000L, 1_000_900L)
        return KeyCheckProof(challenge, keyCheckFor(challenge, Keygen.account(words, pass)))
    }

    private val proof24 get() = proof(words24)

    private fun wrapKeyOf(r: VaultRig, id: String): String = JsonReader.parseObject(String(r.files.read(r.seedPath(id))!!))["wrapKey"] as String

    // ── M1: seal before deleting, and the start-up reconcile ──────────────────────────────────

    @Test
    fun `a Keystore fault from the moment the seed file goes cannot strand the move - the record was sealed first`() {
        val files = Flaky()
        val r = VaultRig(files = files).ready()
        val m = r.one()
        files.afterDelete = { if (it.endsWith("seed_state.json")) r.keys.fault = IllegalStateException("busy") }
        val out = r.vault.lowerToLevelTwo(m.id, words24, "", pin)
        r.keys.fault = null
        assertEquals(ColdLevel.TWO, out.done().level)
        assertEquals(listOf("wallet.json"), r.dir(m.id))
    }

    @Test
    fun `a Keystore fault on deleting the seed key leaves a level 1 record with no seed, and start-up makes it level 2`() {
        val files = Flaky()
        val r = VaultRig(files = files).ready()
        val m = r.one(words12, extra)
        files.afterDelete = { if (it.endsWith("seed_state.json")) r.keys.deleteFault = IllegalStateException("busy") }
        assertEquals(VaultOutcome.Refused(Refusal.KEYSTORE_BUSY), r.vault.lowerToLevelTwo(m.id, words12, extra, pin))
        r.keys.deleteFault = null
        assertEquals(ColdLevel.ONE, r.vault.meta(m.id)!!.level, "the record is as it was")
        assertEquals(listOf("wallet.json"), r.dir(m.id), "and the seed is gone")
        val again = r.restart()
        again.wallets.start()
        val after = again.vault.meta(m.id)!!
        assertEquals(ColdLevel.TWO, after.level)
        assertEquals(12, after.wordCount)
        assertTrue(after.uses25thWord)
        assertFalse(again.wallets.wallets().first().holdsWords)
        assertFalse(again.keys.keys.containsKey(again.seedAlias(m.id)), "the orphaned seed key is dropped too")
        assertTrue(again.keys.keys.containsKey(again.walletAlias(m.id)))
        assertEquals(m.xpub, after.xpub)
    }

    @Test
    fun `a failed write of the new record is repaired at once through the repository and again at start`() {
        val files = Flaky()
        val r = VaultRig(files = files).ready()
        val m = r.one()
        var armed = true
        files.failWrite = { armed && it.endsWith("wallet.json").also { hit -> if (hit) armed = false } }
        r.wallets.start()
        val res = r.wallets.changeLevel(m.id, LevelChange.ToTwo(words24.split(" "), null), pin)
        assertEquals(LevelChangeResult.Failed, res)
        assertEquals(ColdLevel.TWO, r.vault.meta(m.id)!!.level)
    }

    @Test
    fun `a level 1 record with no seed at start becomes level 2, keeping its word count and 25th word bit`() {
        val r = VaultRig().ready()
        val m = r.one(words12, extra)
        r.files.map.remove(r.seedPath(m.id))
        r.keys.keys.remove(r.seedAlias(m.id))
        val again = r.restart()
        again.wallets.start()
        val w = again.wallets.wallets().first()
        assertEquals(ColdLevel.TWO, w.level)
        assertEquals(12, w.wordCount)
        assertTrue(w.hasPassphrase)
    }

    @Test
    fun `a level 1 record whose seed is only unreadable is left alone`() {
        val r = VaultRig().ready()
        val m = r.one()
        r.files.map[r.seedPath(m.id)] = "not json".toByteArray()
        val again = r.restart()
        again.wallets.start()
        assertEquals(ColdLevel.ONE, again.vault.meta(m.id)!!.level)
    }

    // ── S1: the opposite half-done state ───────────────────────────────────────────────────────

    @Test
    fun `start-up deletes every seed-shaped file and the temp copy under a level 2 or 3 record`() {
        val r = VaultRig().ready()
        val two = r.two()
        val three = r.two(words12)
        r.vault.pairToSigner(three.id, three.xpub, enrolment(), proof(words12), pin).done()
        for (id in listOf(two.id, three.id)) {
            r.files.write(r.seedPath(id), "seed".toByteArray())
            r.files.write("wallets/$id/seed_state.json.tmp", "sealed".toByteArray())
            r.files.write("wallets/$id/seed_old.json", "seed".toByteArray())
        }
        r.keys.keys[r.seedAlias(two.id)] = r.keys.keys[r.walletAlias(two.id)]!!
        val again = r.restart()
        again.wallets.start()
        assertEquals(listOf("wallet.json"), again.dir(two.id))
        assertEquals(listOf("signer.json", "wallet.json"), again.dir(three.id))
        assertTrue(again.files.map.keys.none { it.contains("seed") }, "not even the temp copy, which the file store does not list")
        assertFalse(again.keys.keys.containsKey(again.seedAlias(two.id)))
    }

    @Test
    fun `a signer file under a level 1 or 2 record goes at start, an enrolled level 3 keeps its own`() {
        val r = VaultRig().ready()
        val two = r.two()
        val signed = r.two(words12)
        r.vault.pairToSigner(signed.id, signed.xpub, enrolment(), proof(words12), pin).done()
        r.files.write("wallets/${two.id}/signer.json", r.files.read("wallets/${signed.id}/signer.json")!!)
        val again = r.restart()
        again.wallets.start()
        assertEquals(listOf("wallet.json"), again.dir(two.id))
        assertTrue("wallets/${signed.id}/signer.json" in again.files.map)
    }

    @Test
    fun `a raise whose record write fails removes the seed and its key, and a clean-up that fails is logged without a secret`() {
        val files = Flaky()
        val r = VaultRig(files = files).ready()
        val m = r.two(words12, extra)
        files.failWrite = { it.endsWith("wallet.json") }
        assertFailsWithIo { r.vault.raiseToLevelOne(m.id, words12, extra, pin) }
        assertEquals(listOf("wallet.json"), r.dir(m.id))
        assertFalse(r.keys.keys.containsKey(r.seedAlias(m.id)))
        assertTrue(r.logged.isEmpty())

        val stuck = Flaky()
        val s = VaultRig(files = stuck).ready()
        val n = s.two(words12, extra)
        stuck.failWrite = { it.endsWith("wallet.json") }
        stuck.failDelete = { true }
        assertFailsWithIo { s.vault.raiseToLevelOne(n.id, words12, extra, pin) }
        assertTrue(s.logged.isNotEmpty(), "a failed clean-up is not swallowed silently")
        assertTrue(s.logged.none { line -> words12.split(" ").any { it.length > 5 && line.contains(it) } || line.contains(pin) || line.contains(extra) })
        assertTrue(s.seedPath(n.id) in s.files.map, "the seed is still there under a level 2 record")
        stuck.failWrite = { false }
        stuck.failDelete = { false }
        val again = s.restart()
        again.wallets.start()
        assertFalse(again.seedPath(n.id) in again.files.map)
        assertEquals(ColdLevel.TWO, again.vault.meta(n.id)!!.level)
    }

    private fun assertFailsWithIo(block: () -> Unit) {
        try { block() } catch (e: IOException) { return }
        kotlin.test.fail("expected an IOException")
    }

    @Test
    fun `pairing and going down from level 3 delete a stray seed unconditionally`() {
        val r = VaultRig().ready()
        val a = r.two()
        r.files.write(r.seedPath(a.id), "seed".toByteArray())
        r.files.write("wallets/${a.id}/seed_state.json.tmp", "seed".toByteArray())
        r.vault.pairToSigner(a.id, a.xpub, enrolment(), proof24, pin).done()
        assertEquals(listOf("signer.json", "wallet.json"), r.dir(a.id))
        assertFalse("wallets/${a.id}/seed_state.json.tmp" in r.files.map)
        r.files.write(r.seedPath(a.id), "seed".toByteArray())
        r.vault.lowerSignerToLevelTwo(a.id, 24, false, pin).done()
        assertEquals(listOf("wallet.json"), r.dir(a.id))
    }

    @Test
    fun `a pairing whose signer write fails leaves a level 2 wallet and no signer`() {
        val files = Flaky()
        val r = VaultRig(files = files).ready()
        val m = r.one()
        files.failWrite = { it.endsWith("signer.json") }
        r.wallets.start()
        assertEquals(LevelChangeResult.Failed, r.wallets.changeLevel(m.id, LevelChange.ToSigner(m.xpub, enrolment(), proof24), pin))
        files.failWrite = { false }
        assertEquals(ColdLevel.TWO, r.vault.meta(m.id)!!.level)
        assertNull(r.vault.signerOf(m.id))
        assertEquals(listOf("wallet.json"), r.dir(m.id))
    }

    // ── S2: the seed's own Keystore key ────────────────────────────────────────────────────────

    @Test
    fun `a level 1 seed has its own Keystore key, and 1 to 2 and 1 to 3 delete it as the real erase`() {
        val r = VaultRig().ready()
        val a = r.one()
        val b = r.one(words12)
        assertEquals("v3", wrapKeyOf(r, a.id))
        assertTrue(r.keys.keys.containsKey(r.seedAlias(a.id)))
        val oldSeed = r.files.read(r.seedPath(a.id))!!
        val walletKeyBefore = r.keys.keys[r.walletAlias(a.id)]!!.encoded.toList()
        r.vault.lowerToLevelTwo(a.id, words24, "", pin).done()
        r.vault.pairToSigner(b.id, b.xpub, enrolment(), proof(words12), pin).done()
        for (id in listOf(a.id, b.id)) {
            assertFalse(r.keys.keys.containsKey(r.seedAlias(id)), "the seed key is deleted")
            assertTrue(r.keys.keys.containsKey(r.walletAlias(id)), "the meta key is never deleted by a level change")
        }
        assertEquals(walletKeyBefore, r.keys.keys[r.walletAlias(a.id)]!!.encoded.toList())
        val m = JsonReader.parseObject(String(oldSeed))
        val opens = r.keys.keys.values.any { key ->
            try {
                Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Hex.decode(m["wrapIv"] as String)))
                }.doFinal(Hex.decode(m["wrappedDek"] as String))
                true
            } catch (e: Exception) { false }
        }
        assertFalse(opens, "a copy of the old seed file cannot be opened with any key left on the phone")
    }

    @Test
    fun `erase drops both keys of a level 1 wallet`() {
        val r = VaultRig().ready()
        val a = r.one()
        r.vault.erase(a.id, pin).done()
        assertTrue(r.keys.keys.keys.none { it.startsWith(Vault.WALLET_ALIAS_PREFIX) })
    }

    @Test
    fun `typed words do not skip the word count check when a signer is enrolled`() {
        val r = VaultRig().ready()
        val m = r.two()
        r.vault.pairToSigner(m.id, m.xpub, enrolment(), proof24, pin).done()
        for (bad in listOf(0, 7, 25)) {
            assertEquals(VaultOutcome.Refused(Refusal.BAD_WORD_COUNT), r.vault.lowerSignerToLevelTwo(m.id, bad, false, pin, PHRASE_24, ""), "$bad")
        }
        assertEquals(ColdLevel.THREE, r.vault.meta(m.id)!!.level)
    }

    // ── S4: the shape of the words ─────────────────────────────────────────────────────────────

    @Test
    fun `the vault takes only the word counts of BIP 39 when going from level 3 to 2`() {
        val r = VaultRig().ready()
        val m = r.two()
        r.vault.pairToSigner(m.id, m.xpub, enrolment(), proof24, pin).done()
        for (bad in listOf(0, 7, 11, 13, 25, 48)) {
            assertEquals(VaultOutcome.Refused(Refusal.BAD_WORD_COUNT), r.vault.lowerSignerToLevelTwo(m.id, bad, false, pin), "$bad")
        }
        assertEquals(ColdLevel.THREE, r.vault.meta(m.id)!!.level)
        assertEquals(15, r.vault.lowerSignerToLevelTwo(m.id, 15, true, pin).done().wordCount)
    }

    @Test
    fun `a raise records the proven count and 25th word bit, not the old guess`() {
        val r = VaultRig().ready()
        val m = r.two(words12, extra, count = 24)
        assertEquals(24, r.vault.meta(m.id)!!.wordCount)
        val up = r.vault.raiseToLevelOne(m.id, words12, extra, pin).done()
        assertEquals(12, up.wordCount)
        assertTrue(up.uses25thWord)
    }

    @Test
    fun `correcting the word shape after a paper spend rewrites only a level 2 record, and only valid counts`() {
        val r = VaultRig().ready()
        val m = r.two(words12, extra, count = 24).id
        assertEquals(VaultOutcome.Refused(Refusal.BAD_WORD_COUNT), r.vault.correctWordShape(m, 7, true))
        val fixed = r.vault.correctWordShape(m, 12, true).done()
        assertEquals(12, fixed.wordCount)
        assertTrue(fixed.uses25thWord)
        assertEquals(12, r.vault.meta(m)!!.wordCount)
        val one = r.one(words12)
        assertEquals(VaultOutcome.Refused(Refusal.NOT_THIS_LEVEL), r.vault.correctWordShape(one.id, 12, false))
    }

    @Test
    fun `the words step of 2 to 1 can change the count and the 25th word, and the move then records the true ones`() {
        val e = env()
        val m = e.rig.two(words12, extra, count = 24); e.use(m.id)
        val vm = e.vm()
        vm.choose(LevelTarget.ONE); vm.confirmReview()
        assertEquals(LevelStep.WORDS, vm.state.step)
        assertEquals(24, vm.state.typed.size)
        vm.setWordCount(12); vm.setUsesPassphrase(true)
        assertEquals(12, vm.state.typed.size)
        vm.setWordCount(7)
        assertEquals(12, vm.state.typed.size, "only the BIP 39 counts")
        words12.split(" ").forEachIndexed { i, w -> vm.setWord(i, w) }
        vm.setTypedPassphrase(extra)
        vm.submitWords()
        assertEquals(LevelStep.SECRET, vm.state.step)
        vm.setSecret(pin); vm.confirm()
        val w = e.services.wallets.wallets().first()
        assertEquals(12, w.wordCount)
        assertTrue(w.hasPassphrase)
    }

    @Test
    fun `a radio that comes on while the words are typed wipes them`() {
        val e = env()
        val m = e.rig.two(); e.use(m.id)
        val vm = e.vm()
        vm.choose(LevelTarget.ONE); vm.confirmReview()
        vm.setWord(0, "legal")
        e.radios.on = true
        vm.radioTick()
        assertTrue(vm.state.typed.all { it.isEmpty() })
        assertTrue(vm.state.radiosOn.isNotEmpty())
        vm.submitWords()
        assertEquals(LevelStep.WORDS, vm.state.step)
    }

    // ── S5: the signer must prove it holds the words ───────────────────────────────────────────

    @Test
    fun `a made-up enrolment with the right xpub is refused and nothing is deleted`() {
        val r = VaultRig().ready()
        val m = r.one()
        val made = KeyCheckProof("anything", mapOf("challenge_sha256" to "00", "pubkey" to "00", "signature" to "AA=="))
        assertEquals(VaultOutcome.Refused(Refusal.SIGNER_NOT_PROVEN), r.vault.pairToSigner(m.id, m.xpub, enrolment(), made, pin))
        assertEquals(VaultOutcome.Refused(Refusal.SIGNER_NOT_PROVEN), r.vault.pairToSigner(m.id, m.xpub, enrolment(), proof(PHRASE_12_B), pin), "a signer with other words")
        val wrongChallenge = proof24.let { KeyCheckProof("another challenge text", it.response) }
        assertEquals(VaultOutcome.Refused(Refusal.SIGNER_NOT_PROVEN), r.vault.pairToSigner(m.id, m.xpub, enrolment(), wrongChallenge, pin))
        assertEquals(ColdLevel.ONE, r.vault.meta(m.id)!!.level)
        assertTrue(r.seedPath(m.id) in r.files.map)
        assertEquals(words24.split(" "), r.vault.reveal(m.id, pin).done())
        assertEquals(ColdLevel.THREE, r.vault.pairToSigner(m.id, m.xpub, enrolment(), proof24, pin).done().level)
    }

    // ── N5: a level 3 wallet with no signer has no level moves ─────────────────────────────────

    @Test
    fun `a watch-only level 3 wallet with no signer offers only level 2, so the word shape of a restored backup record can be set`() {
        for (level3 in listOf(true, false)) {
            val e = env(level3)
            val node = Keygen.account(words24)
            val id = e.rig.vault.newId()
            e.rig.vault.addWatch(id, node.xpub(), "Watch").done()
            e.use(id)
            assertEquals(listOf(LevelTarget.TWO), e.vm().options(), "level 3 on: $level3")
            assertTrue(e.vm().available())
            assertEquals(VaultOutcome.Refused(Refusal.NOT_THIS_LEVEL), e.rig.vault.raiseToLevelOne(id, words24, "", pin))
            e.vm().choose(LevelTarget.SIGNER_SAME)
            assertNull(e.vm().state.target, "no level 3 move is offered to it")
            val vm = e.vm()
            vm.choose(LevelTarget.ONE)
            assertNull(vm.state.target, "nor the warmer move")
        }
    }

    @Test
    fun `a watch-only wallet with no signer becomes level 2 with the word shape given, and its xpub does not change`() {
        val e = env()
        val node = Keygen.account(words24)
        val id = e.rig.vault.newId()
        e.rig.vault.addWatch(id, node.xpub(), "Watch").done()
        e.use(id)
        val done = e.rig.vault.lowerSignerToLevelTwo(id, 24, true, pin, words24, "").done()
        assertEquals(ColdLevel.TWO, done.level)
        assertFalse(done.watchOnly)
        assertEquals(24, done.wordCount)
        assertFalse(done.uses25thWord)
        assertEquals(node.xpub(), done.xpub)
        assertEquals(VaultOutcome.Refused(Refusal.NOT_THIS_LEVEL), e.rig.vault.lowerSignerToLevelTwo(id, 24, true, pin, words24, ""), "only once")
    }

    // ── S3: fresh words, move pending ──────────────────────────────────────────────────────────

    private class Radios : io.github.rexstarbsv.simplysats.core.radio.RadioGuard {
        var on = false
        override fun read() = io.github.rexstarbsv.simplysats.core.radio.RadioReading(flightMode = !on, wifiOn = false, bluetoothOn = false)
    }

    private class BalanceNet(var proven: Long = 0) : WalletNetwork {
        override fun balance(id: String) = Balance(proven, 0)
        override fun route() = RouteState.TOR
        override fun retryRoute() {}
    }

    private class StatusLedger : LedgerView by NoLedger {
        var status: LedgerStatus = NoLedger.status("")
        override fun status(walletId: String) = status
    }

    private class Env(val rig: VaultRig, level3: Boolean, val net: BalanceNet = BalanceNet()) {
        val radios = Radios()
        val ledger = StatusLedger()
        val wallets = VaultWallets(rig.vault, rig.seals, net, rig.sdk)
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { wallets.wallets() }
        val services = Services(
            wallets, wallets, wallets, wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }.also { Level3.enabled = level3; it.radios = radios }.withLedger(ledger)
        fun vm() = ChangeLevelViewModel(services)
        fun use(id: String) { rig.vault.setCurrentId(id); wallets.start() }
    }

    private fun env(level3: Boolean = true) = Env(VaultRig().ready(), level3)

    private fun Env.newSignerWallet(): String {
        val node = Keygen.account(PHRASE_12_B)
        val info = assertNotNull(wallets.addSigner(node.xpub(), enrolment(), "Fresh"))
        assertIs<io.github.rexstarbsv.simplysats.core.data.CommitResult.Saved>(wallets.commit(info.id, pin))
        return info.id
    }

    @Test
    fun `leaving Setup without finishing, or locking, forgets the move`() {
        val e = env()
        val old = e.rig.one(); e.use(old.id)
        val move = FreshMove()
        move.begin(old.id)
        assertTrue(move.active)
        move.clear()
        assertFalse(move.active)
        e.newSignerWallet()
        assertNull(move.offer(e.services), "nothing was offered for a wallet made later")
        assertFalse(e.wallets.wallets().first { it.id == old.id }.movePending)
    }

    @Test
    fun `the move is offered only for a new level 3 wallet with a signer`() {
        val e = env()
        val old = e.rig.one(); e.use(old.id)
        val move = FreshMove()
        // a new level 1 wallet made on the phone is not a move target
        val other = e.rig.one(words12)
        e.use(other.id)
        move.begin(old.id)
        assertNull(move.offer(e.services))
        assertFalse(move.active, "and the move is forgotten")
        assertFalse(e.wallets.wallets().first { it.id == old.id }.movePending)
        // a watch-only level 3 wallet has no signer
        val node = Keygen.account(PHRASE_12_B)
        val watch = e.wallets.addWatch(node.xpub())!!
        e.wallets.commit(watch.id, pin)
        move.begin(old.id)
        assertNull(move.offer(e.services))
        // with the switch off nothing is offered
        val e2 = env(level3 = false)
        val old2 = e2.rig.one(); e2.use(old2.id)
        Level3.enabled = true
        val fresh = e2.newSignerWallet()
        Level3.enabled = false
        move.begin(old2.id)
        assertNull(move.offer(e2.services))
        assertNotNull(fresh)
    }

    @Test
    fun `a new level 3 wallet with a signer gets the offer, and the old wallet is marked move pending and survives a restart`() {
        val e = env()
        val old = e.rig.one(); e.use(old.id)
        val fresh = e.newSignerWallet()
        val move = FreshMove()
        move.begin(old.id)
        val offer = assertNotNull(move.offer(e.services))
        assertEquals(old.id, offer.fromId)
        assertEquals(e.services.addresses.receiveAddress(fresh)!!.address, offer.address)
        assertTrue(e.wallets.wallets().first { it.id == old.id }.movePending)
        assertFalse(move.active)
        val again = e.rig.restart()
        again.wallets.start()
        assertTrue(again.wallets.wallets().first { it.id == old.id }.movePending)
        assertEquals(ColdLevel.ONE, again.vault.meta(old.id)!!.level, "the old wallet is not changed otherwise")
        assertTrue(again.seedPath(old.id) in again.files.map, "its seed stays until the coins have arrived")
    }

    @Test
    fun `the banner waits while coins are proven, then offers to finish, which makes the old wallet watch-only and deletes a level 1 seed and its key`() {
        val e = env()
        val old = e.rig.one(); e.use(old.id)
        e.newSignerWallet()
        val move = FreshMove(); move.begin(old.id)
        assertNotNull(move.offer(e.services))
        val banner = MoveBannerViewModel(e.services)
        val info = { e.wallets.wallets().first { it.id == old.id } }
        e.net.proven = 5_000
        assertEquals(MoveBannerState.WAITING, banner.state(info()))
        assertEquals(UnlockResult.Wrong, banner.finish(info(), pin), "not while coins are proven")
        assertEquals(ColdLevel.ONE, e.rig.vault.meta(old.id)!!.level)
        assertFalse(e.rig.vault.meta(old.id)!!.watchOnly)
        e.net.proven = 0
        assertEquals(MoveBannerState.WAITING, banner.state(info()), "no complete pass has read the wallet yet")
        e.ledger.status = LedgerStatus(io.github.rexstarbsv.simplysats.core.ledger.Notice.NONE, 0, false)
        assertEquals(MoveBannerState.CAN_FINISH, banner.state(info()))
        assertEquals(UnlockResult.Wrong, banner.finish(info(), "0000000000"))
        assertTrue(e.rig.seedPath(old.id) in e.rig.files.map, "a wrong PIN deletes nothing")
        assertEquals(UnlockResult.Ok, banner.finish(info(), pin))
        val done = info()
        assertTrue(done.watchOnly)
        assertFalse(done.movePending)
        assertEquals(MoveBannerState.NONE, banner.state(done))
        assertEquals(listOf("wallet.json"), e.rig.dir(old.id))
        assertFalse(e.rig.keys.keys.containsKey(e.rig.seedAlias(old.id)))
        assertEquals(VaultOutcome.Refused(Refusal.NOT_LEVEL_ONE), e.rig.vault.reveal(old.id, pin))
        assertEquals(VaultOutcome.Refused(Refusal.NOT_LEVEL_ONE), e.rig.vault.lowerToLevelTwo(old.id, words24, "", pin))
        // and a restart does not turn it back into anything else
        val again = e.rig.restart()
        again.wallets.start()
        assertTrue(again.wallets.wallets().first { it.id == old.id }.watchOnly)
        assertTrue(again.wallets.erase(old.id, pin) == UnlockResult.Ok, "and Erase works")
    }

    @Test
    fun `a level 2 old wallet is also kept for watching only, and a level 3 wallet cannot be marked`() {
        val e = env()
        val old = e.rig.two(); e.use(old.id)
        assertTrue(e.wallets.markMovePending(old.id))
        assertTrue(e.wallets.wallets().first().movePending)
        assertEquals(UnlockResult.Ok, e.wallets.finishMove(old.id, pin))
        assertTrue(e.wallets.wallets().first().watchOnly)
        val three = e.newSignerWallet()
        assertFalse(e.wallets.markMovePending(three))
        assertFalse(e.wallets.markMovePending(old.id), "a wallet kept for watching is not marked again")
    }

    @Test
    fun `a stuck deletion at the end of a move keeps the old wallet as it was`() {
        val files = object : MemoryFiles() { override fun deleteFile(path: String) {} }
        val e = Env(VaultRig(files = files).ready(), true)
        val old = e.rig.one(); e.use(old.id)
        assertTrue(e.wallets.markMovePending(old.id))
        assertEquals(UnlockResult.NotVerified, e.wallets.finishMove(old.id, pin))
        assertFalse(e.wallets.wallets().first().watchOnly)
        assertTrue(e.wallets.wallets().first().movePending)
    }

    // ── S7: with the switch off, nothing level 3 is reachable from here either ─────────────────

    @Test
    fun `with level 3 off the pending-move offer, the level 3 moves and the signer row are all closed`() {
        val e = env(level3 = false)
        val old = e.rig.one(); e.use(old.id)
        val move = FreshMove(); move.begin(old.id)
        assertNull(move.offer(e.services))
        assertEquals(listOf(LevelTarget.TWO), e.vm().options())
        val three = e.rig.two(words12)
        e.rig.vault.pairToSigner(three.id, three.xpub, enrolment(), proof(words12), pin).done()
        e.use(three.id)
        assertTrue(e.vm().options().isEmpty())
        assertFalse(io.github.rexstarbsv.simplysats.core.vm.MoreRow.SIGNER in io.github.rexstarbsv.simplysats.core.vm.MoreViewModel(e.services).rows())
        assertFalse(io.github.rexstarbsv.simplysats.core.nav.AccessPolicy(e.wallets, e.rig.lock).allows(io.github.rexstarbsv.simplysats.core.nav.Route.Signer))
        assertFalse(e.wallets.wallets().first().signer)
    }
}
