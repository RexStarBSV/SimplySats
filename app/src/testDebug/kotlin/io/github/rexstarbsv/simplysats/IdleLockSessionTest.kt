// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import io.github.rexstarbsv.simplysats.app.ScreenGuard
import io.github.rexstarbsv.simplysats.core.data.FakeAppLock
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.IdleTimeout
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.vm.Busy
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The idle lock on the app session: the existing lock path, the wait for running work, and the source checks that only real input restarts the timer. */
class IdleLockSessionTest {
    private val main = File("src/main/kotlin/io/github/rexstarbsv/simplysats")
    private val core = File("../core/src/main/kotlin/io/github/rexstarbsv/simplysats/core")
    private var now = 0L
    private val lock = FakeAppLock().also { it.setSecret(LockKind.PASSWORD, "a long enough password") }

    private fun session(): AppSession {
        val seals = InkanSealProvider()
        val backend = FakeBackend(seals, SampleWordList(), { 0L }, 0, lock)
        val s = AppSession(
            Services(
                wallets = backend, gate = backend, backup = backend, addresses = backend, history = backend, send = backend,
                lock = lock, words = SampleWordList(), seals = seals, secrets = backend, clock = { 0L },
            ),
            idleClock = { now },
        )
        assertTrue(lock.verify("a long enough password") == UnlockResult.Ok)
        s.nav.replaceAll(Route.Unlock)
        return s
    }

    @Test
    fun itLocksAfterFiveMinutesWithoutInputAndNotBefore() {
        val s = session()
        now = 299_999
        s.idleTick()
        assertTrue(lock.isUnlocked)
        now = 300_000
        s.idleTick()
        assertFalse(lock.isUnlocked)
    }

    @Test
    fun inputRestartsTheTimer() {
        val s = session()
        now = 250_000
        s.idle.input()
        now = 500_000
        s.idleTick()
        assertTrue(lock.isUnlocked)
        now = 550_000
        s.idleTick()
        assertFalse(lock.isUnlocked)
    }

    @Test
    fun theChosenTimeIsUsed() {
        val s = session()
        s.settings.setIdleTimeout(IdleTimeout.MIN_1)
        now = 60_000
        s.idleTick()
        assertFalse(lock.isUnlocked)
    }

    @Test
    fun aRunningSendDefersTheLockThenLocks() {
        val s = session()
        val running = object : Busy { override var busy = true }
        s.scoped(Route.Send, "send") { running }
        now = 400_000
        s.idleTick()
        assertTrue("a send is running", lock.isUnlocked)
        running.busy = false
        s.idleTick()
        assertFalse("locked as soon as it ended", lock.isUnlocked)
    }

    @Test
    fun aLockedAppIsNotLockedAgainAndTheTimerStartsAtUnlock() {
        val s = session()
        now = 400_000
        s.idleTick()
        assertFalse(lock.isUnlocked)
        now = 1_000_000
        s.idleTick()
        assertTrue(lock.verify("a long enough password") == UnlockResult.Ok)
        now = 1_000_001
        s.idleTick()
        assertTrue("a new unlock gets the whole time", lock.isUnlocked)
    }

    @Test
    fun theBaseActivityAndEveryWindowRestartTheTimerOnRealInputOnly() {
        val base = File(main, "GuardedActivity.kt").readText()
        assertTrue(base.contains("override fun dispatchKeyEvent"))
        assertTrue(Regex("dispatchKeyEvent[^}]*ScreenGuard\\.input\\(\\)").containsMatchIn(base))
        val guard = File(main, "app/ScreenGuard.kt").readText()
        val dropped = guard.substringAfter("fun dropped(").substringBefore("/** Hides other apps")
        assertTrue("a touch that is kept is input", dropped.contains("input()"))
        assertTrue("a covered touch is not input", dropped.indexOf("input()") < dropped.indexOf("notice(context)") && dropped.contains("return false"))
        assertTrue("dialogs count key presses", guard.contains("override fun dispatchKeyEvent"))
        val activity = File(main, "MainActivity.kt").readText()
        assertTrue(activity.contains("ScreenGuard.onInput = inputHook"))
        // nothing a screen draws (a QR code, a camera) calls the timer: only the guard and the activity do
        val callers = main.walkTopDown().filter { it.extension == "kt" && "idle.input()" in it.readText() }.map { it.name }.toSet()
        assertTrue(callers.toString(), callers == setOf("MainActivity.kt", "AppSession.kt") || callers == setOf("MainActivity.kt"))
    }

    @Test
    fun typingInAFieldCountsOnlyWhileItHasFocus() {
        val ui = File(main, "ui")
        val comp = File(ui, "Components.kt").readText()
        assertTrue(comp.contains("onValueChange = { if (focused) ScreenGuard.input(); onChange(it) }"))
        assertTrue(comp.contains("onFocusChanged { focused = it.isFocused }"))
        val priv = File(ui, "PrivateField.kt").readText()
        assertTrue(priv.contains("if (edit.hasFocus()) ScreenGuard.input()"))
        assertTrue(priv.indexOf("if (edit.hasFocus()) ScreenGuard.input()") > priv.indexOf("afterTextChanged"))
    }

    @Test
    fun aKeepScreenOnScreenHoldsTheIdleTimeAt15Minutes() {
        val src = File(main, "ui/SendScreens.kt").readText().substringAfter("internal fun KeepScreenOn()")
        assertTrue(src.contains("ScreenGuard.holdIdle()"))
        assertTrue(src.contains("ScreenGuard.releaseIdle()"))
        assertFalse(ScreenGuard.idleHeld)
        ScreenGuard.holdIdle(); ScreenGuard.holdIdle()
        assertTrue(ScreenGuard.idleHeld)
        ScreenGuard.releaseIdle()
        assertTrue(ScreenGuard.idleHeld)
        ScreenGuard.releaseIdle(); ScreenGuard.releaseIdle()
        assertFalse(ScreenGuard.idleHeld)
        assertTrue(File(main, "AppSession.kt").readText().contains("{ ScreenGuard.idleHeld }"))
    }

    @Test
    fun theTickRunsFromStartToStopAndTheTimerRestartsAtStart() {
        val a = File(main, "MainActivity.kt").readText()
        val start = a.substringAfter("override fun onStart()").substringBefore("override fun onResume()")
        assertTrue(start.contains("idle.input()") && start.contains("postDelayed(idleSweep"))
        val stop = a.substringAfter("override fun onStop()").substringBefore("private fun askFingerprint")
        assertTrue(stop.contains("removeCallbacks(idleSweep)"))
        val resume = a.substringAfter("override fun onResume()").substringBefore("override fun onPause()")
        assertFalse(resume.contains("idle"))
        assertTrue(a.contains("if (ScreenGuard.onInput === inputHook)"))
    }

    @Test
    fun mouseStylusAndScrollEventsAreGuardedAndCountAsInput() {
        val g = File(main, "GuardedActivity.kt").readText()
        assertTrue(Regex("dispatchGenericMotionEvent[^}]*ScreenGuard\\.dropped").containsMatchIn(g))
        assertTrue(File(main, "app/ScreenGuard.kt").readText().contains("override fun dispatchGenericMotionEvent(event: MotionEvent)"))
    }

    @Test
    fun aTickThatDidNotLockDoesNotRestartTheTimer() {
        val s = session()
        s.picker.begin()
        now = 300_000
        s.idleTick()
        assertTrue(lock.isUnlocked)
        s.picker.end()
        s.idleTick()
        assertFalse("still idle: it locks as soon as the picker is done", lock.isUnlocked)
    }

    @Test
    fun aWrongTypedStoredValueFallsBackToFiveMinutes() {
        val src = File(main, "app/AndroidIdleTimeoutStore.kt").readText()
        assertTrue(src.contains("runCatching { prefs.getString(KEY, null)"))
    }

    @Test
    fun theWorkThatMustFinishFirstIsMarkedBusy() {
        val vm = File(core, "vm")
        for ((file, cls) in listOf("SendViewModels.kt" to "SendViewModel", "SweepViewModels.kt" to "SweepViewModel", "SweepViewModels.kt" to "ImportViewModel",
            "BackupFileViewModels.kt" to "BackupExportViewModel", "PdfSaveViewModel.kt" to "PdfSaveViewModel")) {
            val src = File(vm, file).readText().substringAfter("class $cls(")
            assertTrue("$cls must be Busy", src.substringBefore("{\n").contains("Busy"))
        }
    }
}
