// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.NewWalletRequest
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.StartResult
import io.github.rexstarbsv.simplysats.core.nav.AccessPolicy
import io.github.rexstarbsv.simplysats.core.nav.Navigator
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vm.BackupViewModel
import io.github.rexstarbsv.simplysats.core.vm.EraseError
import io.github.rexstarbsv.simplysats.core.vm.EraseViewModel
import io.github.rexstarbsv.simplysats.core.vm.LockScreenError
import io.github.rexstarbsv.simplysats.core.vm.LockScreenViewModel
import io.github.rexstarbsv.simplysats.core.vm.Discard
import io.github.rexstarbsv.simplysats.core.vm.SetupError
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import io.github.rexstarbsv.simplysats.core.vm.UnlockError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The app on the real vault (in-memory files and keys), through the same view models the screens use. */
class WalletsTest {
    private val pin = "4829150731"

    private class Env(val rig: VaultRig) {
        val fixtures = FakeBackend(rig.seals, io.github.rexstarbsv.simplysats.core.data.SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }
        val policy = AccessPolicy(rig.wallets, rig.lock)
        val nav = Navigator(policy)
        val setup = SetupViewModel(services)
    }

    private fun env(sdk: Int = 34) = Env(VaultRig(sdk))

    private fun Env.typeWords(words: List<String>) = words.indices.forEach { setup.setWord(it, words[it]) }

    /** New level 1 wallet through every setup step, with the PIN set at the end. Returns the wallet id. */
    private fun Env.createLevelOne(words: String = PHRASE_24, passphrase: String? = null, secret: String = pin): String {
        rig.nextWords = { _, _ -> words }
        setup.chooseNew(); setup.nextFromOptions()
        if (passphrase != null) { setup.setUsePassphrase(true); setup.setPassphrase(passphrase); setup.setPassphraseConfirm(passphrase) }
        setup.nextFromPassphrase(); setup.nextFromWords()
        typeWords(words.split(" "))
        if (passphrase != null) setup.setTypedPassphrase(passphrase)
        setup.submitGate()
        assertEquals(SetupStep.PASSWORD, setup.state.step)
        if (!services.lock.isSet) { setup.setPassword(secret); setup.setPasswordConfirm(secret) } else setup.setPassword(secret)
        setup.submitPassword()
        assertTrue(setup.finished, "setup ended at ${setup.state.step} with ${setup.state.error}")
        return setup.state.walletId!!
    }

    @Test
    fun aNewLevelOneWalletGoesThroughTheGateAndIntoTheVault() {
        val e = env()
        assertEquals(StartResult.FirstRun, e.rig.wallets.start())
        val id = e.createLevelOne()
        val w = e.services.wallets.wallets().single()
        assertEquals(id, w.id)
        assertEquals(ColdLevel.ONE, w.level)
        assertTrue(w.backupPassed)
        assertEquals(24, w.wordCount)
        assertEquals(1, e.rig.vault.list().wallets.size)
        assertTrue(e.rig.files.map.keys.any { it.endsWith("seed_state.json") })
        assertEquals(Route.Home, e.policy.landing())
        assertTrue(e.nav.replaceAll(Route.Home))
        assertEquals(e.rig.seals.wallet(Keygen.account(PHRASE_24).pubKey), w.seal)
    }

    @Test
    fun nothingIsSavedUntilTheGateIsPassedAndTheSecretIsGiven() {
        val e = env()
        e.rig.nextWords = { _, _ -> PHRASE_24 }
        e.setup.chooseNew(); e.setup.nextFromOptions(); e.setup.nextFromPassphrase(); e.setup.nextFromWords()
        assertTrue(e.rig.files.map.isEmpty(), "words shown, gate not passed: no byte on disk")
        e.typeWords(PHRASE_24.split(" "))
        e.setup.submitGate()
        assertEquals(SetupStep.PASSWORD, e.setup.state.step)
        assertTrue(e.rig.files.map.isEmpty(), "gate passed, lock and secret not given yet: no byte on disk")
        assertFalse(e.policy.allows(Route.Home))
        e.setup.abandon()
        assertTrue(e.services.wallets.wallets().isEmpty())
        assertTrue(e.rig.files.map.isEmpty())
    }

    @Test
    fun theGateRefusesAWrongWordTwoSwappedWordsAWrongTwentyFifthWordAndLeavingAndReturning() {
        val e = env()
        e.rig.nextWords = { _, _ -> PHRASE_24 }
        e.setup.chooseNew(); e.setup.nextFromOptions()
        e.setup.setUsePassphrase(true); e.setup.setPassphrase("river"); e.setup.setPassphraseConfirm("river")
        e.setup.nextFromPassphrase(); e.setup.nextFromWords()
        val good = PHRASE_24.split(" ")
        fun attempt(words: List<String>, word: String): SetupError? {
            e.typeWords(words); e.setup.setTypedPassphrase(word); e.setup.submitGate()
            return e.setup.state.error
        }
        val oneWrong = good.toMutableList().also { it[4] = "zoo" }
        assertEquals(SetupError.MISMATCH, attempt(oneWrong, "river"))
        val swapped = good.toMutableList().also { val t = it[0]; it[0] = it[1]; it[1] = t }
        assertEquals(SetupError.MISMATCH, attempt(swapped, "river"))
        // Right words, wrong 25th word: still refused, but no longer reported as wrong words. The two
        // cases above (a wrong word, two swapped words) stay MISMATCH, which is the distinction (C6).
        assertEquals(SetupError.GATE_PASSPHRASE_WRONG, attempt(good, "rivet"))
        assertEquals(SetupStep.GATE, e.setup.state.step)
        // leaving and returning does not open it: back to the words, forward again, still closed
        assertTrue(e.setup.back()); assertTrue(e.setup.back())
        assertEquals(SetupStep.PASSPHRASE, e.setup.state.step)
        assertFalse(e.policy.allows(Route.Home))
        assertTrue(e.rig.files.map.isEmpty())
        assertTrue(e.services.wallets.wallets().none { it.backupPassed })
    }

    @Test
    fun aTwentyFifthWordWalletNeedsTheWordAtTheGateAndKeepsOnlyOneBit() {
        val e = env()
        val id = e.createLevelOne(PHRASE_12, passphrase = "Zebra-Umbrella")
        val w = e.services.wallets.wallets().single { it.id == id }
        assertTrue(w.hasPassphrase)
        assertEquals(12, w.wordCount)
        assertEquals(e.rig.seals.wallet(Keygen.account(PHRASE_12, "Zebra-Umbrella").pubKey), w.seal)
        assertNotEquals(e.rig.seals.wallet(Keygen.account(PHRASE_12).pubKey), w.seal)
        for (bytes in e.rig.files.map.values) assertFalse("Zebra" in String(bytes, Charsets.ISO_8859_1))
        // the saved wallet's gate: the same rule, against the stored account key
        assertTrue(e.services.gate.verify(id, PHRASE_12.split(" "), "Zebra-Umbrella"))
        assertFalse(e.services.gate.verify(id, PHRASE_12.split(" "), "Zebra-Umbrelli"))
        assertFalse(e.services.gate.verify(id, PHRASE_12.split(" "), null))
    }

    @Test
    fun restoreChecksTheWordsShowsTheSealAndSavesAfterTheLock() {
        val e = env()
        e.setup.chooseRestore()
        e.setup.setWordCount(12)
        val bad = PHRASE_12.split(" ").toMutableList().also { it[11] = "abandon" }
        e.typeWords(bad); e.setup.submitRestoreWords()
        assertEquals(SetupError.WORDS_INVALID, e.setup.state.error)
        e.typeWords(PHRASE_12.split(" ")); e.setup.submitRestoreWords()
        assertEquals(SetupStep.RESTORE_SEAL, e.setup.state.step)
        assertEquals(e.rig.seals.wallet(Keygen.account(PHRASE_12).pubKey), e.setup.state.seal)
        assertTrue(e.rig.files.map.isEmpty())
        e.setup.confirmRestoreSeal()
        repeat(5) { e.setup.tickScan() }
        e.setup.finishScan()
        assertEquals(SetupStep.PASSWORD, e.setup.state.step)
        e.setup.setPassword(pin); e.setup.setPasswordConfirm(pin); e.setup.submitPassword()
        assertTrue(e.setup.finished)
        val id = e.setup.state.walletId!!
        assertEquals(PHRASE_12.split(" "), (e.services.backup.reveal(id, pin) as io.github.rexstarbsv.simplysats.core.data.RevealResult.Words).words)
    }

    @Test
    fun theSameWordsRestoreTheSameWalletAfterAWipe() {
        val a = env()
        val id = a.createLevelOne(PHRASE_24, passphrase = "river")
        val seal = a.services.wallets.wallets().single { it.id == id }.seal
        val xpub = a.rig.vault.meta(id)!!.xpub

        val b = env()                       // a new phone, or the app erased
        b.setup.chooseRestore()
        b.typeWords(PHRASE_24.split(" ")); b.setup.setUsePassphrase(true); b.setup.setPassphrase("river"); b.setup.setPassphraseConfirm("river")
        b.setup.submitRestoreWords()
        assertEquals(seal, b.setup.state.seal)
        b.setup.confirmRestoreSeal(); repeat(5) { b.setup.tickScan() }; b.setup.finishScan()
        b.setup.setPassword("2468101357"); b.setup.setPasswordConfirm("2468101357"); b.setup.submitPassword()
        assertTrue(b.setup.finished)
        val restored = b.services.wallets.wallets().single()
        assertEquals(seal, restored.seal)
        assertEquals(xpub, b.rig.vault.meta(restored.id)!!.xpub)
        // the same wallet twice is refused
        val again = b.services.wallets.commitRestore(PHRASE_24.split(" "), "river", ColdLevel.ONE)
        assertEquals(io.github.rexstarbsv.simplysats.core.data.CommitResult.Duplicate, b.services.wallets.commit(again.id, "2468101357"))
    }

    // ── level gating through the screens' own model ────────────────────────────────────────────

    @Test
    fun onAndroid10AndOlderLevelOneIsRefusedWithAWayToWatchOnly() {
        for (sdk in listOf(24, 28, 29)) {
            val e = env(sdk)
            assertFalse(e.setup.keysAllowed)
            e.setup.chooseNew()
            assertTrue(e.setup.state.keysRefusedHere, "said before anything is chosen")
            assertEquals(ColdLevel.TWO, e.setup.state.level, "level 2 is already picked")
            e.setup.setLevel(ColdLevel.ONE) // greyed out on screen; Next refuses it as well
            e.setup.nextFromOptions()
            assertEquals(SetupStep.NEW_OPTIONS, e.setup.state.step, "API $sdk")
            assertEquals(SetupError.KEYS_NEED_NEWER_ANDROID, e.setup.state.error)
            e.setup.useWatchOnly()
            assertEquals(SetupStep.WATCH, e.setup.state.step)
            e.setup.setXpub(Keygen.account(PHRASE_12).xpub()); e.setup.submitWatch()
            assertEquals(SetupStep.PASSWORD, e.setup.state.step)
            e.setup.setPassword(pin); e.setup.setPasswordConfirm(pin); e.setup.submitPassword()
            assertTrue(e.setup.finished)
            assertEquals(ColdLevel.THREE, e.services.wallets.wallets().single().level)
            assertTrue(e.rig.files.map.keys.none { it.endsWith("seed_state.json") })
        }
    }

    @Test
    fun onAndroid10AndOlderRestoreAtLevelOneIsRefused() {
        val e = env(29)
        e.setup.chooseRestore()
        assertEquals(ColdLevel.TWO, e.setup.state.level, "level 2 is already picked")
        assertTrue(e.setup.state.keysRefusedHere)
        e.setup.setLevel(ColdLevel.ONE)
        e.setup.setWordCount(12)
        e.typeWords(PHRASE_12.split(" ")); e.setup.submitRestoreWords()
        assertEquals(SetupError.KEYS_NEED_NEWER_ANDROID, e.setup.state.error)
        assertEquals(SetupStep.RESTORE_WORDS, e.setup.state.step)
        assertTrue(e.rig.files.map.isEmpty())
        assertTrue(runCatching { e.services.wallets.commitRestore(PHRASE_12.split(" "), null, ColdLevel.ONE) }.isFailure)
        assertTrue(runCatching { e.services.wallets.beginNew(NewWalletRequest(ColdLevel.ONE, 24, null, null)) }.isFailure)
        // Watch-only has no use for the words, so it clears them, so it asks first now (sweep B8 family).
        e.setup.useWatchOnly()
        assertEquals(Discard.WatchOnly, e.setup.state.pendingDiscard)
        assertEquals(SetupStep.RESTORE_WORDS, e.setup.state.step, "nothing moves before the user agrees")
        e.setup.confirmDiscard()
        assertEquals(SetupStep.WATCH, e.setup.state.step)
    }

    @Test
    fun onAndroid10AndOlderLevelTwoStillWorks() {
        val e = env(29)
        e.rig.nextWords = { _, _ -> PHRASE_24 }
        e.setup.chooseNew(); e.setup.setLevel(ColdLevel.TWO); e.setup.nextFromOptions(); e.setup.nextFromPassphrase(); e.setup.nextFromWords()
        e.typeWords(PHRASE_24.split(" ")); e.setup.submitGate()
        e.setup.setPassword(pin); e.setup.setPasswordConfirm(pin); e.setup.submitPassword()
        assertTrue(e.setup.finished)
        assertEquals(ColdLevel.TWO, e.services.wallets.wallets().single().level)
        assertNull(e.services.backup.words(e.setup.state.walletId!!))
    }

    @Test
    fun onAndroid11AndNewerLevelOneIsOpen() {
        for (sdk in listOf(30, 34)) {
            val e = env(sdk)
            assertTrue(e.setup.keysAllowed)
            e.setup.chooseNew()
            assertFalse(e.setup.state.keysRefusedHere)
            assertEquals(ColdLevel.ONE, e.setup.state.level)
            e.setup.nextFromOptions()
            assertEquals(SetupStep.PASSPHRASE, e.setup.state.step, "API $sdk")
            assertNull(e.setup.state.error)
        }
    }

    // ── the lock, the backup screen and erase ──────────────────────────────────────────────────

    @Test
    fun afterARestartTheAppIsLockedAndOnlyTheTypedSecretOpensIt() {
        val e = env()
        e.createLevelOne()
        assertTrue(e.services.lock.isUnlocked)
        val again = Env(e.rig.restart())
        assertEquals(StartResult.Ready, again.rig.wallets.start())
        assertFalse(again.services.lock.isUnlocked)
        assertEquals(Route.Unlock, again.policy.landing())
        assertFalse(again.policy.allows(Route.Home))
        assertFalse(again.nav.replaceAll(Route.Home))
        val screen = LockScreenViewModel(again.services, again.nav, again.policy)
        screen.submit("000000")
        assertEquals(LockScreenError.WRONG, screen.state.error)
        assertFalse(again.services.lock.isUnlocked)
        screen.submit(pin)
        assertTrue(again.services.lock.isUnlocked)
        assertEquals(Route.Home, again.nav.top)
    }

    @Test
    fun theFingerprintNeverOpensAFreshRunAndNeverOpensTheWords() {
        val e = env()
        val id = e.createLevelOne()
        assertIs<VaultOutcome.Done<Unit>>(e.services.lock.setFingerprint(pin, true))
        assertTrue(e.services.lock.fingerprintOn)

        val run2 = Env(e.rig.restart())
        run2.rig.wallets.start()
        val screen = LockScreenViewModel(run2.services, run2.nav, run2.policy)
        assertFalse(screen.state.fingerprintOffered, "after a restart the fingerprint is not offered")
        screen.fingerprintPassed()
        assertFalse(run2.services.lock.isUnlocked)
        assertEquals(LockScreenError.FINGERPRINT_OFF, screen.state.error)

        screen.submit(pin)                  // the typed secret, once
        assertTrue(run2.services.lock.isUnlocked)
        run2.services.lock.relock()         // the app was in the background
        val screen2 = LockScreenViewModel(run2.services, run2.nav, run2.policy)
        assertTrue(screen2.state.fingerprintOffered)
        screen2.fingerprintPassed()
        assertTrue(run2.services.lock.isUnlocked)
        assertEquals(Route.Home, run2.nav.top)

        // with the fingerprint the screens open, but the words, erase and the lock need the typed secret
        val backup = BackupViewModel(run2.services)
        assertFalse(backup.state.unlocked)
        backup.unlock("")
        assertEquals(UnlockError.WRONG, backup.state.error)
        assertNull(backup.state.words)
        assertIs<UnlockResult.Wrong>(run2.services.wallets.erase(id, ""))
        assertIs<VaultOutcome.WrongSecret>(run2.services.lock.change("", LockKind.PIN, "1357902468"))
        assertEquals(1, run2.services.wallets.wallets().size)
    }

    @Test
    fun fiveFailedFingerprintTriesNeedTheSecretAgain() {
        val e = env()
        e.createLevelOne()
        e.services.lock.setFingerprint(pin, true)
        val run2 = Env(e.rig.restart())
        run2.rig.wallets.start()
        val screen = LockScreenViewModel(run2.services, run2.nav, run2.policy)
        screen.submit(pin); run2.services.lock.relock(); screen.refresh()
        assertTrue(screen.state.fingerprintOffered)
        repeat(5) { screen.fingerprintFailed() }
        assertFalse(screen.state.fingerprintOffered)
        assertEquals(LockScreenError.FINGERPRINT_OFF, screen.state.error)
        screen.fingerprintPassed()
        assertFalse(run2.services.lock.isUnlocked)
        screen.submit(pin)
        assertTrue(run2.services.lock.isUnlocked)
    }

    @Test
    fun noFingerprintOnAPhoneWithoutSecureHardware() {
        val e = Env(VaultRig(secureHardware = false))
        e.createLevelOne()
        assertFalse(e.services.lock.hasSecureHardware)
        assertIs<VaultOutcome.Refused>(e.services.lock.setFingerprint(pin, true))
        assertFalse(e.services.lock.fingerprintOn)
        assertFalse(e.services.lock.fingerprintUsable)
    }

    @Test
    fun theBackupScreenShowsWordsOnlyAfterTheTypedSecret() {
        val e = env()
        val id = e.createLevelOne()
        val b = BackupViewModel(e.services)
        assertFalse(b.state.unlocked)
        assertNull(b.state.words)
        assertEquals("BIP39  m/44'/0'/0'  P2PKH  gap 20  BSV", b.pathLine)
        b.unlock("999999")
        assertEquals(UnlockError.WRONG, b.state.error)
        assertNull(b.state.words)
        b.unlock(pin)
        assertTrue(b.state.unlocked)
        assertEquals(PHRASE_24.split(" "), b.state.words)
        b.hide()
        assertNull(b.state.words)
        assertEquals(id, b.wallet.id)
    }

    @Test
    fun theBackupScreenIsThrottled() {
        val e = env()
        e.createLevelOne()
        val b = BackupViewModel(e.services)
        repeat(4) { b.unlock("999999"); assertEquals(UnlockError.WRONG, b.state.error) }
        b.unlock("999999")
        assertEquals(UnlockError.THROTTLED, b.state.error)
        b.unlock(pin)
        assertEquals(UnlockError.THROTTLED, b.state.error)
        assertNull(b.state.words)
        e.rig.now += 2_000
        b.unlock(pin)
        assertNotNull(b.state.words)
    }

    @Test
    fun eraseTakesTheTypedWordAndSecretAndLeavesOtherWalletsAlone() {
        val e = env()
        e.createLevelOne(PHRASE_24)
        e.setup.abandon()
        val setup2 = SetupViewModel(e.services)
        e.rig.nextWords = { _, _ -> PHRASE_12 }
        setup2.chooseNew(); setup2.setWordCount(12); setup2.nextFromOptions(); setup2.nextFromPassphrase(); setup2.nextFromWords()
        PHRASE_12.split(" ").forEachIndexed { i, w -> setup2.setWord(i, w) }
        setup2.submitGate()
        setup2.setPassword(pin); setup2.submitPassword()
        assertTrue(setup2.finished)
        val two = e.services.wallets.wallets()
        assertEquals(2, two.size)
        val second = two.first { it.wordCount == 12 }
        val firstBytes = e.rig.files.under("wallets/${two.first { it.wordCount == 24 }.id}/")

        e.services.wallets.select(second.id)
        val erase = EraseViewModel(e.services, "ERASE")
        erase.setPhrase("ERASE"); erase.setPassword("000000"); erase.confirm()
        assertEquals(EraseError.PASSWORD, erase.state.error)
        assertEquals(2, e.services.wallets.wallets().size)
        erase.setPassword(pin); erase.confirm()
        assertTrue(erase.state.erased)
        assertEquals(1, e.services.wallets.wallets().size)
        assertEquals(firstBytes, e.rig.files.under("wallets/${two.first { it.wordCount == 24 }.id}/"))
        assertTrue(e.rig.files.under("wallets/${second.id}/").isEmpty())
        assertEquals(two.first { it.wordCount == 24 }.id, e.services.wallets.currentId())
    }

    @Test
    fun changingThePinNeedsTheOldOneAndKeepsWalletsOpen() {
        val e = env()
        val id = e.createLevelOne()
        assertEquals(LockKind.PIN, e.services.lock.kind)
        assertIs<VaultOutcome.WrongSecret>(e.services.lock.change("000000", LockKind.PASSWORD, "a longer password"))
        assertIs<VaultOutcome.Invalid>(e.services.lock.change(pin, LockKind.PIN, "123"))
        assertIs<VaultOutcome.Done<Unit>>(e.services.lock.change(pin, LockKind.PASSWORD, "a longer password"))
        assertEquals(LockKind.PASSWORD, e.services.lock.kind)
        assertIs<UnlockResult.Wrong>(e.services.lock.verify(pin))
        assertIs<UnlockResult.Ok>(e.services.lock.verify("a longer password"))
        assertEquals(PHRASE_24.split(" "), (e.services.backup.reveal(id, "a longer password") as io.github.rexstarbsv.simplysats.core.data.RevealResult.Words).words)
    }

    @Test
    fun theXpubScreenGetsTheRealXpubAndOtherDataComesFromTheFixtures() {
        val e = env()
        val id = e.createLevelOne(PHRASE_12)
        assertEquals(Keygen.account(PHRASE_12).xpub(), e.services.addresses.xpub(id))
        assertNotNull(e.services.addresses.receiveAddress(id))
        assertEquals(0L, e.services.wallets.balance(id)!!.proven)
    }

    @Test
    fun aSecondWalletNeedsTheExistingSecretAndLeavesTheFirstAlone() {
        val e = env()
        val first = e.createLevelOne(PHRASE_24)
        val before = e.rig.files.under("wallets/$first/")
        e.setup.abandon()
        val s2 = SetupViewModel(e.services)
        e.rig.nextWords = { _, _ -> PHRASE_12 }
        s2.chooseNew(); s2.setWordCount(12); s2.nextFromOptions(); s2.nextFromPassphrase(); s2.nextFromWords()
        PHRASE_12.split(" ").forEachIndexed { i, w -> s2.setWord(i, w) }
        s2.submitGate()
        assertEquals(SetupStep.PASSWORD, s2.state.step)
        assertTrue(s2.lockIsSet)
        s2.setPassword("111111"); s2.submitPassword()
        assertEquals(SetupError.LOCK_WRONG, s2.state.error)
        assertEquals(1, e.rig.vault.list().wallets.size)
        s2.setPassword(pin); s2.submitPassword()
        assertTrue(s2.finished)
        assertEquals(2, e.rig.vault.list().wallets.size)
        assertEquals(before, e.rig.files.under("wallets/$first/"))
    }
}
