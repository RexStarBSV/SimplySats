// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.lock.IdleLock
import io.github.rexstarbsv.simplysats.core.model.IdleTimeout
import io.github.rexstarbsv.simplysats.core.model.MemoryIdleTimeoutStore
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IdleLockTest {
    private var now = 0L
    private var busy = false
    private var timeout = IdleTimeout.MIN_5
    private var held = false
    private val idle = IdleLock({ now }, { timeout.millis }, { busy }, { held })

    @Test
    fun theChoicesAreOneTwoFiveTenFifteenAndFiveIsTheDefault() {
        assertEquals(listOf(1, 2, 5, 10, 15), IdleTimeout.entries.map { it.minutes })
        assertEquals(IdleTimeout.MIN_5, IdleTimeout.DEFAULT)
        assertEquals(300_000L, IdleTimeout.DEFAULT.millis)
    }

    @Test
    fun itFallsDueExactlyWhenTheTimeIsUp() {
        now = 299_999
        assertFalse(idle.due())
        now = 300_000
        assertTrue(idle.due())
    }

    @Test
    fun inputRestartsTheTimer() {
        now = 200_000
        idle.input()
        now = 499_999
        assertFalse(idle.due())
        now = 500_000
        assertTrue(idle.due())
    }

    @Test
    fun theChosenTimeIsUsedAtOnce() {
        timeout = IdleTimeout.MIN_1
        now = 60_000
        assertTrue(idle.due())
        timeout = IdleTimeout.MIN_15
        assertFalse(idle.due())
        now = 900_000
        assertTrue(idle.due())
    }

    @Test
    fun aRunningSendOrBackupWriteDefersTheLockUntilItEnds() {
        now = 6 * 60_000
        busy = true
        assertFalse(idle.due())
        now += 60_000
        assertFalse(idle.due())
        busy = false
        assertTrue(idle.due(), "locks as soon as the work ends")
    }

    @Test
    fun theWaitForRunningWorkIsCappedAtFiveMinutes() {
        busy = true
        now = 300_000 + IdleLock.MAX_DEFER_MS - 1
        assertFalse(idle.due())
        now = 300_000 + IdleLock.MAX_DEFER_MS
        assertTrue(idle.due())
    }

    @Test
    fun aScreenThatKeepsTheDisplayAwakeStretchesTheTimeToFifteenMinutesButNeverOff() {
        timeout = IdleTimeout.MIN_1
        held = true
        now = 899_999
        assertFalse(idle.due())
        now = 900_000
        assertTrue(idle.due())
        timeout = IdleTimeout.MIN_15
        now = 100
        idle.input()
        now = 100 + 900_000
        assertTrue(idle.due(), "a longer chosen time is kept")
        held = false
        timeout = IdleTimeout.MIN_1
        idle.input()
        now += 60_000
        assertTrue(idle.due())
    }

    @Test
    fun theLockScreenKeepsTheTimerFreshSoAnUnlockStartsFromZero() {
        now = 20 * 60_000
        assertFalse(idle.tick(unlocked = false))
        assertFalse(idle.tick(unlocked = true), "an unlock without a touch (fingerprint) is not locked at once")
        now += 299_999
        assertFalse(idle.tick(true))
        now += 1
        assertTrue(idle.tick(true))
    }

    @Test
    fun aClockThatWentBackNeverLocksEarly() {
        now = 100_000
        idle.input()
        now = 10_000
        assertFalse(idle.due())
        now = 10_000 + 299_999
        assertFalse(idle.due())
        now = 10_000 + 300_000
        assertTrue(idle.due())
    }

    @Test
    fun theSettingPersistsAcrossANewSettingsScreen() {
        val env = TestEnv()
        val store = MemoryIdleTimeoutStore()
        val vm = SettingsViewModel(env.services, idleStore = store)
        assertEquals(IdleTimeout.MIN_5, vm.state.idleTimeout)
        vm.setIdleTimeout(IdleTimeout.MIN_10)
        assertEquals(IdleTimeout.MIN_10, vm.state.idleTimeout)
        assertEquals(IdleTimeout.MIN_10, store.value)
        assertEquals(IdleTimeout.MIN_10, SettingsViewModel(env.services, idleStore = store).state.idleTimeout)
    }
}
