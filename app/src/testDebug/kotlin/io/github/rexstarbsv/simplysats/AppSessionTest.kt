// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.core.data.FakeAppLock
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.FiatRate
import io.github.rexstarbsv.simplysats.core.model.FiatRateStore
import io.github.rexstarbsv.simplysats.core.model.MemoryFiatRateStore
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the app forgets when it goes to the background, in every state. */
class AppSessionTest {
    private fun session(lock: FakeAppLock = FakeAppLock(), fiat: FiatRateStore = MemoryFiatRateStore()): AppSession {
        val seals = InkanSealProvider()
        val backend = FakeBackend(seals, SampleWordList(), { 0L }, 0, lock)
        return AppSession(
            Services(
                wallets = backend, gate = backend, backup = backend, addresses = backend, history = backend, send = backend,
                lock = lock, words = SampleWordList(), seals = seals, secrets = backend, clock = { 0L },
            ),
            fiat = fiat,
        )
    }

    @Test
    fun onAFirstRunTheShownWordsAreForgottenInTheBackground() {
        val s = session()
        assertTrue(!s.services.lock.isSet)
        s.setup.chooseNew(); s.setup.nextFromOptions(); s.setup.nextFromPassphrase()
        assertEquals(SetupStep.WORDS, s.setup.state.step)
        assertTrue(s.setup.state.shownWords.isNotEmpty())
        assertEquals(1, s.services.wallets.wallets().size)
        s.onBackground()
        assertTrue(s.setup.state.shownWords.isEmpty())
        assertEquals(SetupStep.CHOOSE, s.setup.state.step)
        assertTrue("the pending wallet is dropped", s.services.wallets.wallets().isEmpty())
        assertEquals(null, s.setup.state.walletId)
    }

    @Test
    fun theCheckerCannotBeOpenedFromASealDuringSetup() {
        val s = session()
        s.setup.chooseNew(); s.setup.nextFromOptions(); s.setup.nextFromPassphrase()
        val seal = s.services.seals.address("1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2")
        val prefill = io.github.rexstarbsv.simplysats.core.model.SealDetails(seal).checkerPrefill!!
        assertTrue(!s.canOpenChecker())
        assertTrue(!s.openChecker(prefill))
        assertEquals(Route.Boot, s.nav.top)
    }

    @Test
    fun theCheckerIsNotOfferedOverSetupOrAChangeOfLevel() {
        assertTrue(!checkerMayLeave(Route.Setup))
        assertTrue(!checkerMayLeave(Route.ChangeLevel))
        assertTrue(checkerMayLeave(Route.Home))
        assertTrue(checkerMayLeave(Route.Send))
    }

    @Test
    fun onAFirstRunTheTypedWordsAndThePasswordAreForgottenToo() {
        val s = session()
        s.setup.chooseNew(); s.setup.nextFromOptions(); s.setup.nextFromPassphrase()
        val words = s.setup.state.shownWords
        s.setup.nextFromWords()
        words.indices.forEach { s.setup.setWord(it, words[it]) }
        s.setup.submitGate()
        assertEquals(SetupStep.PASSWORD, s.setup.state.step)
        s.setup.setLockKind(LockKind.PASSWORD)
        s.setup.setPassword("a long enough password")
        s.onBackground()
        assertEquals("", s.setup.state.password)
        assertTrue(s.setup.state.typed.isEmpty())
        assertEquals(SetupStep.CHOOSE, s.setup.state.step)
    }

    @Test
    fun theSystemFilePickerDoesNotLockButAForgottenOneDoes() {
        val lock = FakeAppLock()
        lock.setSecret(LockKind.PASSWORD, "a long enough password")
        val s = session(lock)
        assertTrue(lock.verify("a long enough password") == io.github.rexstarbsv.simplysats.core.data.UnlockResult.Ok)
        s.nav.replaceAll(Route.Unlock)
        s.picker.begin()
        s.onBackground()
        assertTrue("the picker is on top of the app, not the app leaving", lock.isUnlocked)
        s.picker.end()
        s.onBackground()
        assertTrue(!lock.isUnlocked)
        // a picker left open for longer than the limit no longer holds: the next stop locks
        val t = longArrayOf(0L)
        val guard = io.github.rexstarbsv.simplysats.core.backup.PickerGuard { t[0] }
        guard.begin()
        t[0] = io.github.rexstarbsv.simplysats.core.backup.PickerGuard.MAX_MS - 1
        assertTrue(guard.holding())
        t[0] = io.github.rexstarbsv.simplysats.core.backup.PickerGuard.MAX_MS
        assertTrue(!guard.holding() && guard.expired())
    }

    @Test
    fun theScreenGoingOffLocksEvenWithThePickerOrAPrintDialogOpen() {
        for (secret in listOf(null, false, true)) {
            val lock = FakeAppLock()
            lock.setSecret(LockKind.PASSWORD, "a long enough password")
            val s = session(lock)
            assertTrue(lock.verify("a long enough password") == io.github.rexstarbsv.simplysats.core.data.UnlockResult.Ok)
            s.nav.replaceAll(Route.Unlock)
            var wiped = 0
            s.scoped(Route.BackupFile, "x") { object : io.github.rexstarbsv.simplysats.core.vm.Wipeable { override fun wipe() { wiped++ } } }
            if (secret == null) s.picker.begin() else s.printJob.begin(secret)
            s.onBackground()
            assertTrue("the dialog on top is not leaving", lock.isUnlocked)
            s.onScreenOff()
            assertTrue("the phone went dark", !lock.isUnlocked)
            assertEquals(1, wiped)
            assertTrue(!s.picker.holding() && !s.printJob.holding())
            assertEquals("a secret print still owes its reminder", secret == true, s.printReminderDue)
            // the dialog's late answer changes nothing
            s.printJob.finish(); s.picker.end()
            s.onForeground()
            assertTrue(!lock.isUnlocked)
        }
    }

    @Test
    fun theBackupFileScreensZeroTheirRecordsInTheBackground() {
        val s = session()
        var wiped = 0
        s.scoped(Route.BackupFile, "x") { object : io.github.rexstarbsv.simplysats.core.vm.Wipeable { override fun wipe() { wiped++ } } }
        s.onBackground()
        assertEquals(1, wiped)
        s.scoped(Route.TestBackup, "y") { object : io.github.rexstarbsv.simplysats.core.vm.Wipeable { override fun wipe() { wiped++ } } }
        s.prune(emptyList())
        assertEquals(2, wiped)
    }

    @Test
    fun withALockSetTheScreenLocksAndTheSetupIsForgottenToo() {
        val lock = FakeAppLock()
        lock.setSecret(LockKind.PASSWORD, "a long enough password")
        val s = session(lock)
        s.nav.replaceAll(Route.Unlock)
        s.setup.chooseNew(); s.setup.nextFromOptions(); s.setup.nextFromPassphrase()
        assertTrue(s.setup.state.shownWords.isNotEmpty())
        s.onBackground()
        assertTrue(s.setup.state.shownWords.isEmpty())
        assertTrue(!lock.isUnlocked)
        assertEquals(Route.Unlock, s.nav.top)
    }

    @Test
    fun aRefreshAsksBeforeGoingOnlineAndTheScreenOpeningNeverDoes() {
        val s = session()
        s.services.net = io.github.rexstarbsv.simplysats.core.net.NetworkSession()
        var passes = 0
        s.syncRequest = { passes++ }
        s.syncIfOnline()
        assertEquals(0, passes)
        assertTrue(s.net.state.prompt == null)
        s.refreshNow()
        assertEquals(0, passes)
        assertTrue(s.net.state.prompt != null)
        s.net.accept()
        assertEquals(1, passes)
        assertEquals(io.github.rexstarbsv.simplysats.core.net.NetworkMode.ONLINE_TOR, s.net.mode)
        s.syncIfOnline()
        assertEquals(2, passes)
        s.refreshNow()
        assertEquals(3, passes)
    }

    @Test
    fun theFiatRateIsOpenedByTheTypedSecretAndForgottenWhenTheAppLocks() {
        val password = "a long enough password"
        val lock = FakeAppLock()
        lock.setSecret(LockKind.PASSWORD, password)
        val rate = FiatRate("USD", java.math.BigDecimal("50"), java.time.LocalDate.of(2026, 12, 5))
        val s = session(lock, MemoryFiatRateStore(rate, password))
        assertEquals(null, s.settings.fiat.state.rate)
        s.nav.replaceAll(Route.Unlock)
        s.lockScreen.submit("not the password")
        Thread.sleep(200)
        assertEquals("a wrong secret opens nothing", null, s.settings.fiat.state.rate)
        s.lockScreen.submit(password)
        val end = System.nanoTime() + 5_000_000_000L
        while (s.settings.fiat.state.rate == null && System.nanoTime() < end) Thread.sleep(20)
        assertEquals("the typed secret opens the rate", rate, s.settings.fiat.state.rate)
        s.onBackground()
        assertEquals("the app locked: nothing is known", null, s.settings.fiat.state.rate)
        assertTrue(!s.settings.fiat.state.known)
        assertTrue(!lock.isUnlocked)
    }
}
