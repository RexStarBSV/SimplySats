// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.NoSecrets
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.SecretOutcome
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.WalletNetwork
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.print.Paper
import io.github.rexstarbsv.simplysats.core.vault.VaultSecrets
import io.github.rexstarbsv.simplysats.core.vault.VaultWallets
import io.github.rexstarbsv.simplysats.core.vm.PrintError
import io.github.rexstarbsv.simplysats.core.vm.PrintPhase
import io.github.rexstarbsv.simplysats.core.vm.PrintViewModel
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Setup on the real vault: the setup order, restore before any network call, and the opt-in print secrets. */
class SetupOrderTest {
    private val pin = "4829150731"

    private class Recorder : WalletNetwork {
        val calls = ArrayList<String>()
        override fun balance(id: String): Balance { calls += "balance"; return Balance(0, 0) }
        override fun route(): RouteState { calls += "route"; return RouteState.TOR }
        override fun retryRoute() { calls += "retry" }
    }

    private class Env(val rig: VaultRig) {
        val net = Recorder()
        val wallets = VaultWallets(rig.vault, rig.seals, net, rig.sdk) { n, rolls -> rig.nextWords(n, rolls) }
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { wallets.wallets() }
        val services = Services(
            wallets, wallets, wallets, wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals, VaultSecrets(rig.vault),
        ) { rig.now }
        val setup = SetupViewModel(services)
        fun type(words: List<String>) = words.indices.forEach { setup.setWord(it, words[it]) }
    }

    private fun env(sdk: Int = 34, secure: Boolean = true) = Env(VaultRig(sdk, secureHardware = secure))

    private fun Env.create(words: String = PHRASE_24, passphrase: String? = null, fingerprint: Boolean = false): String {
        rig.nextWords = { _, _ -> words }
        setup.chooseNew(); setup.nextFromOptions()
        if (passphrase != null) { setup.setUsePassphrase(true); setup.setPassphrase(passphrase); setup.setPassphraseConfirm(passphrase) }
        setup.nextFromPassphrase(); setup.nextFromWords()
        type(words.split(" "))
        if (passphrase != null) setup.setTypedPassphrase(passphrase)
        setup.submitGate()
        if (!services.lock.isSet) {
            setup.setPassword(pin); setup.setPasswordConfirm(pin)
            setup.setUseFingerprint(fingerprint)
        } else setup.setPassword(pin)
        setup.submitPassword()
        assertTrue(setup.finished, "setup ended at ${setup.state.step} with ${setup.state.error}")
        return setup.state.walletId!!
    }

    // start-up

    @Test
    fun bootChecksFirstAndLeavesOnlyWhenToldTo() {
        val e = TestEnv()
        val boot = io.github.rexstarbsv.simplysats.core.vm.BootViewModel(e.services, e.nav, e.policy)
        e.backend.startOverride = io.github.rexstarbsv.simplysats.core.model.StartResult.Failed(
            io.github.rexstarbsv.simplysats.core.model.StartFailureCause.DATA_DAMAGED,
        )
        assertFalse(boot.check())
        assertEquals(io.github.rexstarbsv.simplysats.core.model.StartFailureCause.DATA_DAMAGED, boot.state.failed)
        e.backend.startOverride = null
        assertTrue(boot.check())
        assertEquals(null, boot.state.failed)
        assertEquals(io.github.rexstarbsv.simplysats.core.nav.Route.Boot, e.nav.top, "the animation holds the panel")
        boot.proceed()
        assertEquals(io.github.rexstarbsv.simplysats.core.nav.Route.Setup, e.nav.top)
        boot.torStarting(true)
        assertTrue(boot.state.torStarting)
        boot.torStarting(false)
        assertFalse(boot.state.torStarting)
    }

    // setup against 2.3

    @Test
    fun restoreShowsTheSealBeforeAnyNetworkCall() {
        val e = env()
        e.setup.chooseRestore(); e.setup.setWordCount(12)
        e.type(PHRASE_12.split(" "))
        e.setup.submitRestoreWords()
        assertEquals(SetupStep.RESTORE_SEAL, e.setup.state.step)
        assertEquals(e.rig.seals.wallet(Keygen.account(PHRASE_12).pubKey), e.setup.state.seal)
        assertTrue(e.net.calls.isEmpty(), "no network call before the user has compared the seal: ${e.net.calls}")
        assertTrue(e.rig.files.map.isEmpty())
    }

    @Test
    fun aWrongSealGoesBackWithTheTypedWordsKept() {
        val e = env()
        e.setup.chooseRestore(); e.setup.setWordCount(12)
        e.type(PHRASE_12.split(" "))
        e.setup.submitRestoreWords()
        assertTrue(e.setup.back())
        assertEquals(SetupStep.RESTORE_WORDS, e.setup.state.step)
        assertEquals(PHRASE_12.split(" "), e.setup.state.typed)
    }

    @Test
    fun theLevelCannotChangeAfterTheOptions() {
        val e = env()
        e.rig.nextWords = { _, _ -> PHRASE_24 }
        e.setup.chooseNew(); e.setup.nextFromOptions(); e.setup.nextFromPassphrase(); e.setup.nextFromWords()
        e.setup.setLevel(ColdLevel.TWO)
        assertEquals(ColdLevel.ONE, e.setup.state.level)
    }

    @Test
    fun theFingerprintIsAnOptionalAddOnOfTheFirstLock() {
        val on = env()
        on.create(fingerprint = true)
        assertTrue(on.services.lock.fingerprintOn)
        val off = env()
        off.create(fingerprint = false)
        assertFalse(off.services.lock.fingerprintOn)
        val none = env(secure = false)
        assertFalse(none.setup.fingerprintOffered)
        none.create(fingerprint = true)
        assertFalse(none.services.lock.fingerprintOn, "no secure hardware, no fingerprint")
    }

    @Test
    fun theLockIsPinOfSixOrPasswordOfEightAndNothingElse() {
        val e = env()
        e.rig.nextWords = { _, _ -> PHRASE_24 }
        e.setup.chooseNew(); e.setup.nextFromOptions(); e.setup.nextFromPassphrase(); e.setup.nextFromWords()
        e.type(PHRASE_24.split(" ")); e.setup.submitGate()
        e.setup.setPassword("12345"); e.setup.setPasswordConfirm("12345"); e.setup.submitPassword()
        assertEquals(SetupStep.PASSWORD, e.setup.state.step)
        assertTrue(e.rig.files.map.isEmpty())
        e.setup.setLockKind(io.github.rexstarbsv.simplysats.core.lock.LockKind.PASSWORD)
        e.setup.setPassword("1234567"); e.setup.setPasswordConfirm("1234567"); e.setup.submitPassword()
        assertEquals(SetupStep.PASSWORD, e.setup.state.step)
        e.setup.setPassword("tulip harbour 7"); e.setup.setPasswordConfirm("tulip harbour 7"); e.setup.submitPassword()
        assertTrue(e.setup.finished)
    }

    @Test
    fun diceOnlyWordsComeFromTheRollsThroughTheRealVault() {
        val e = env()
        val rolls = "6543212345".repeat(10)
        e.setup.chooseNew(); e.setup.setDiceOnly(true); e.setup.setDice(rolls)
        e.setup.nextFromOptions(); e.setup.nextFromPassphrase()
        assertEquals(DiceOnly.words(rolls, 24).split(" "), e.setup.state.shownWords)
        assertEquals(Hex.encode(DiceEntropy.userEntropy(rolls)), e.setup.state.diceDigest)
        e.setup.nextFromWords(); e.type(e.setup.state.shownWords.toList()); e.setup.submitGate()
        assertEquals("", e.setup.state.dice, "the rolls are dropped once the gate has passed")
        assertEquals("", e.setup.state.diceDigest)
    }

    // the opt-in print secrets

    private fun Env.toPassword(vm: PrintViewModel) {
        vm.beginSecret(); vm.confirm(PrintViewModel.CONFIRM_PHRASE)
        assertEquals(PrintPhase.PASSWORD, vm.state.phase)
    }

    @Test
    fun theVaultGivesTheWordsAndTheKeyOnlyAfterTheTypedSecret() {
        val e = env()
        val id = e.create()
        val secrets = VaultSecrets(e.rig.vault)
        assertTrue(secrets.available(id))
        assertIs<SecretOutcome.Wrong>(secrets.open(id, "000000", ""))
        val opened = assertIs<SecretOutcome.Opened>(secrets.open(id, pin, ""))
        assertEquals(PHRASE_24.split(" "), opened.secrets.wordList())
        assertEquals(Keygen.account(PHRASE_24).xprv(), String(opened.secrets.xprv!!))
        assertFalse(opened.toString().contains(String(opened.secrets.xprv!!)) || opened.secrets.toString().contains(PHRASE_24.take(10)))
    }

    @Test
    fun aWalletWithATwentyFifthWordNeedsItAgain() {
        val e = env()
        val id = e.create(passphrase = "river")
        val secrets = VaultSecrets(e.rig.vault)
        assertIs<SecretOutcome.WrongPassphrase>(secrets.open(id, pin, ""))
        assertIs<SecretOutcome.WrongPassphrase>(secrets.open(id, pin, "rivet"))
        val opened = assertIs<SecretOutcome.Opened>(secrets.open(id, pin, "river"))
        assertNull(opened.secrets.xprv, "a 25th word wallet prints no private key")
    }

    @Test
    fun watchOnlyAndLevelTwoWalletsHoldNothingToPrint() {
        val e = env()
        e.create()
        val xpub = Keygen.account(PHRASE_12).xpub()
        e.setup.abandon()
        e.setup.chooseWatch(); e.setup.setXpub(xpub); e.setup.submitWatch()
        e.setup.setPassword(pin); e.setup.submitPassword()
        assertTrue(e.setup.finished)
        val watchId = e.setup.state.walletId!!
        assertFalse(VaultSecrets(e.rig.vault).available(watchId))
        assertIs<SecretOutcome.Unavailable>(VaultSecrets(e.rig.vault).open(watchId, pin, ""))
        assertFalse(NoSecrets.available(watchId))
        assertIs<SecretOutcome.Unavailable>(NoSecrets.open(watchId, pin, ""))
        e.services.wallets.select(watchId)
        val vm = PrintViewModel(e.services)
        assertFalse(vm.canPrintSecret)
        vm.beginSecret()
        assertEquals(PrintError.NOT_AVAILABLE, vm.state.error)
        assertEquals(PrintPhase.MENU, vm.state.phase)
    }

    @Test
    fun aSavedWalletPrintsItsRealWordsAndKeyForOnePrintAndThenDropsThem() {
        val e = env()
        val id = e.create()
        val vm = PrintViewModel(e.services)
        assertTrue(vm.canPrintSecret)
        e.toPassword(vm)
        vm.unlock("000000")
        assertEquals(PrintError.PASSWORD_WRONG, vm.state.error)
        assertFailsWith<IllegalStateException> { vm.secretDocument(Paper.A4) }
        vm.unlock(pin)
        assertEquals(PrintPhase.PDF_NOTICE, vm.state.phase)
        assertTrue(vm.startPrinting())
        val page = vm.secretDocument(Paper.A4).pages.single()
        assertEquals(Keygen.account(PHRASE_24).xprv(), page.qrs.single().payload)
        assertTrue(PHRASE_24.split(" ").all { w -> page.lines().contains(w) })
        // the system may lay the job out again for another paper
        assertEquals(page.lines(), vm.secretDocument(Paper.A4).pages.single().lines())
        vm.finished()
        assertEquals(PrintPhase.DONE, vm.state.phase)
        assertFailsWith<IllegalStateException> { vm.secretDocument(Paper.A4) }
        vm.reset()
        e.toPassword(vm)
        assertFailsWith<IllegalStateException> { vm.secretDocument(Paper.A4) }
        assertNotEquals(PrintPhase.PRINTING, vm.state.phase)
        assertEquals(id, e.services.wallets.currentId())
    }

    @Test
    fun thePrintedSecretsAreZeroedWhenTheJobEndsOrTheScreenGoes() {
        val e = env()
        e.create(passphrase = "river")
        val kept = mutableListOf<io.github.rexstarbsv.simplysats.core.data.OpenedSecrets>()
        val real = VaultSecrets(e.rig.vault)
        val recording = object : io.github.rexstarbsv.simplysats.core.data.SecretSource by real {
            override fun open(walletId: String, secret: String, passphrase: String) = real.open(walletId, secret, passphrase)
                .also { (it as? SecretOutcome.Opened)?.let { o -> kept += o.secrets } }
        }
        val svc = Services(
            e.wallets, e.wallets, e.wallets, e.wallets.addressBook(e.fixtures), e.fixtures, e.fixtures,
            e.rig.lock, Bip39WordList(), e.rig.seals, recording,
        ) { e.rig.now }
        for (end in listOf<(PrintViewModel) -> Unit>({ it.finished() }, { it.reset() }, { it.wipe() })) {
            val vm = PrintViewModel(svc)
            e.toPassword(vm)
            vm.unlock(pin, "river")
            assertEquals(PrintPhase.PDF_NOTICE, vm.state.phase)
            val o = kept.last()
            assertEquals(PHRASE_24.split(" "), o.wordList())
            end(vm)
            assertTrue(o.phrase.all { it == '\u0000' }, "the phrase array is zeroed")
        }
    }

    @Test
    fun aPassphraseWalletAsksForTheWordBeforePrintingTheKey() {
        val e = env()
        e.create(passphrase = "river")
        val vm = PrintViewModel(e.services)
        assertTrue(vm.needsPassphrase)
        e.toPassword(vm)
        vm.unlock(pin)
        assertEquals(PrintError.PASSPHRASE_EMPTY, vm.state.error)
        vm.unlock(pin, "rivet")
        assertEquals(PrintError.PASSPHRASE_WRONG, vm.state.error)
        vm.unlock(pin, "river")
        assertEquals(PrintPhase.PDF_NOTICE, vm.state.phase)
        assertTrue(vm.startPrinting())
        val page = vm.secretDocument(Paper.LETTER).pages.single()
        assertTrue(page.qrs.none { it.payload.startsWith("xprv") })
        assertFalse(page.content().joinToString("\n").contains("river"), "the 25th word is never printed")
    }

    @Test
    fun theWrongPinThrottlesThePrintAndNeverWipes() {
        val e = env()
        val id = e.create()
        val vm = PrintViewModel(e.services)
        e.toPassword(vm)
        repeat(5) { vm.unlock("000000") }
        assertEquals(PrintError.THROTTLED, vm.state.error)
        vm.unlock(pin)
        assertEquals(PrintPhase.PASSWORD, vm.state.phase, "still throttled with the right PIN")
        assertTrue(VaultSecrets(e.rig.vault).available(id))
        e.rig.now += 10 * 60_000
        vm.unlock(pin)
        assertEquals(PrintPhase.PDF_NOTICE, vm.state.phase)
    }
}
