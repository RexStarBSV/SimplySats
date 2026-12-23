// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.lock.LockError
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.LockRules
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.vm.LockScreenViewModel
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vm.SetupError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One lock rule for every wallet (a PIN of 10 or more digits, or a password of 8 or more characters), and the upgrade of an older, shorter lock. */
class LockRuleTest {
    @Test
    fun aWatchOnlySixDigitPinIsRefused() {
        assertEquals(LockError.PIN_TOO_SHORT, LockRules.check(LockKind.PIN, "135790"))
        val env = TestEnv()
        assertEquals(LockError.PIN_TOO_SHORT, env.lock.setSecret(LockKind.PIN, "135790"))
        assertFalse(env.lock.isSet)
    }

    @Test
    fun aTenDigitPinIsAccepted() {
        assertNull(LockRules.check(LockKind.PIN, "1357902468"))
        assertNull(TestEnv().lock.setSecret(LockKind.PIN, "1357902468"))
    }

    @Test
    fun anEightCharacterPasswordIsAcceptedAndSevenIsRefused() {
        assertNull(LockRules.check(LockKind.PASSWORD, "plum-tree"))
        assertNull(LockRules.check(LockKind.PASSWORD, "plum-tre"))
        assertEquals(LockError.PASSWORD_TOO_SHORT, LockRules.check(LockKind.PASSWORD, "plum-tr"))
    }

    private fun olderLockEnv(kind: LockKind, secret: String): TestEnv {
        val env = TestEnv()
        env.lock.seedOlder(kind, secret)
        env.lock.relock()
        return env
    }

    @Test
    fun anOlderShortPinOpensTheAppOnlyAfterANewLockIsChosen() {
        val env = olderLockEnv(LockKind.PIN, "135790")
        val screen = LockScreenViewModel(env.services, env.nav, env.policy)
        screen.submit("135790")
        assertTrue(screen.state.mustChange)
        assertFalse(screen.state.fingerprintOffered)
        // nothing opened yet: the screen is still the lock screen
        assertTrue(env.lock.mustChange)
        // the app does not count as unlocked while the form is up
        assertFalse(env.lock.isUnlocked)
        assertEquals(Route.Unlock, env.policy.landing())
        assertFalse(env.policy.allows(Route.Home))
        assertFalse(env.nav.replaceAll(Route.Home))
        screen.refresh()
        assertTrue(screen.state.mustChange, "a rotation keeps the form")

        // too short again, then a mismatch, are refused and keep the screen
        screen.submitChange(LockKind.PIN, "246810", "246810")
        assertEquals(SetupError.PIN_SHORT, screen.state.changeError)
        assertTrue(screen.state.mustChange)
        screen.submitChange(LockKind.PASSWORD, "plum-tree", "plum-tre2")
        assertEquals(SetupError.PASSWORD_MISMATCH, screen.state.changeError)

        screen.submitChange(LockKind.PIN, "1357902468", "1357902468")
        assertFalse(screen.state.mustChange)
        assertFalse(env.lock.mustChange)
        assertEquals(LockKind.PIN, env.lock.kind)
        // the old PIN stops working once the change is done, the new one works
        env.lock.relock()
        assertTrue(env.lock.verify("135790") !is io.github.rexstarbsv.simplysats.core.data.UnlockResult.Ok)
    }

    @Test
    fun theNewSecretOpensTheAppAfterTheChange() {
        val env = olderLockEnv(LockKind.PIN, "135790")
        val screen = LockScreenViewModel(env.services, env.nav, env.policy)
        screen.submit("135790")
        screen.submitChange(LockKind.PASSWORD, "plum-tree", "plum-tree")
        assertEquals(LockKind.PASSWORD, env.lock.kind)
        env.lock.relock()
        val again = LockScreenViewModel(env.services, env.nav, env.policy)
        again.submit("plum-tree")
        assertFalse(again.state.mustChange)
        assertTrue(env.lock.isUnlocked)
    }

    @Test
    fun aSecondPressWhileTheNewSecretIsBeingSetDoesNothing() {
        val env = olderLockEnv(LockKind.PIN, "135790")
        var changes = 0
        lateinit var screen: LockScreenViewModel
        val slow = object : io.github.rexstarbsv.simplysats.core.data.AppLock by env.lock {
            override fun change(old: String, kind: LockKind, new: String): VaultOutcome<Unit> {
                changes++
                assertTrue(screen.state.changing)
                if (changes == 1) screen.submitChange(LockKind.PASSWORD, "other-tree", "other-tree")
                return env.lock.change(old, kind, new)
            }
        }
        val services = io.github.rexstarbsv.simplysats.core.data.Services(
            env.backend, env.backend, env.backend, env.backend, env.backend, env.backend, slow, SampleWordList(), env.seals, secrets = env.backend,
        ) { env.now }
        screen = LockScreenViewModel(services, env.nav, env.policy)
        screen.submit("135790")
        screen.submitChange(LockKind.PASSWORD, "plum-tree", "plum-tree")
        assertEquals(1, changes)
        assertFalse(screen.state.changing)
        env.lock.relock()
        assertIs<io.github.rexstarbsv.simplysats.core.data.UnlockResult.Ok>(env.lock.verify("plum-tree"))
    }

    @Test
    fun cancellingLocksTheAppAgainAndTheOldPinKeepsWorkingUntilTheChange() {
        val env = olderLockEnv(LockKind.PIN, "135790")
        val screen = LockScreenViewModel(env.services, env.nav, env.policy)
        screen.submit("135790")
        assertTrue(screen.state.mustChange)
        screen.cancelChange()
        assertFalse(screen.state.mustChange)
        assertFalse(env.lock.isUnlocked)
        assertEquals(Route.Unlock, env.policy.landing())
        // the old PIN still opens the lock screen, and asks for the change again
        screen.submit("135790")
        assertTrue(screen.state.mustChange)
        // showing the screen again (a rotation) keeps the form; leaving the app drops it
        screen.refresh()
        assertTrue(screen.state.mustChange)
        screen.locked()
        assertFalse(screen.state.mustChange)
        screen.submitChange(LockKind.PIN, "1357902468", "1357902468")
        assertTrue(env.lock.verify("135790") is io.github.rexstarbsv.simplysats.core.data.UnlockResult.Ok, "no change was made without the unlock")
        screen.submit("135790")
        screen.submitChange(LockKind.PIN, "1357902468", "1357902468")
        assertFalse(screen.state.mustChange)
        assertTrue(env.lock.verify("135790") !is io.github.rexstarbsv.simplysats.core.data.UnlockResult.Ok)
    }

    @Test
    fun aLockThatMeetsTheRuleOpensStraightAway() {
        val env = olderLockEnv(LockKind.PIN, "1357902468")
        val screen = LockScreenViewModel(env.services, env.nav, env.policy)
        screen.submit("1357902468")
        assertFalse(screen.state.mustChange)
        assertTrue(env.lock.isUnlocked)
    }

    @Test
    fun theRealLockFlagsAnOlderShortPinAndTheChangeClearsIt() {
        val rig = VaultRig()
        assertEquals(VaultOutcome.Invalid(LockError.PIN_TOO_SHORT), rig.vault.setLock(LockKind.PIN, "135790"))
        assertIs<VaultOutcome.Done<Unit>>(rig.vault.setLockOlderRules(LockKind.PIN, "135790"))
        rig.lock.relock()
        assertEquals(io.github.rexstarbsv.simplysats.core.data.UnlockResult.Ok, rig.lock.verify("135790"))
        assertTrue(rig.lock.mustChange)
        assertFalse(rig.lock.fingerprintUsable)
        assertEquals(VaultOutcome.Invalid(LockError.PIN_TOO_SHORT), rig.lock.change("135790", LockKind.PIN, "246810"))
        assertIs<VaultOutcome.Done<Unit>>(rig.lock.change("135790", LockKind.PIN, "1357902468"))
        assertFalse(rig.lock.mustChange)
        assertEquals(io.github.rexstarbsv.simplysats.core.data.UnlockResult.Ok, rig.lock.verify("1357902468"))
        assertFalse(rig.lock.mustChange)
        assertTrue(rig.lock.verify("135790") !is io.github.rexstarbsv.simplysats.core.data.UnlockResult.Ok)
    }

    @Test
    fun aDigitsOnlyPasswordGetsItsOwnError() {
        assertEquals(LockError.PASSWORD_DIGITS_TOO_SHORT, LockRules.check(LockKind.PASSWORD, "48291507"))
        assertNull(LockRules.check(LockKind.PASSWORD, "4829150731"))
        val env = olderLockEnv(LockKind.PIN, "135790")
        val screen = LockScreenViewModel(env.services, env.nav, env.policy)
        screen.submit("135790")
        screen.submitChange(LockKind.PASSWORD, "48291507", "48291507")
        assertEquals(SetupError.PASSWORD_DIGITS_SHORT, screen.state.changeError)
    }

    private fun servicesWith(env: TestEnv, lock: io.github.rexstarbsv.simplysats.core.data.AppLock) =
        io.github.rexstarbsv.simplysats.core.data.Services(
            env.backend, env.backend, env.backend, env.backend, env.backend, env.backend, lock,
            io.github.rexstarbsv.simplysats.core.data.SampleWordList(), env.seals, secrets = env.backend,
        ) { env.now }

    @Test
    fun aChangeThatFinishesAfterTheAppLockedDoesNotOpenIt() {
        val env = olderLockEnv(LockKind.PIN, "135790")
        lateinit var raced: LockScreenViewModel
        // the app goes to the background while the change is still running
        val racing = object : io.github.rexstarbsv.simplysats.core.data.AppLock by env.lock {
            override fun change(old: String, kind: LockKind, new: String): VaultOutcome<Unit> =
                env.lock.change(old, kind, new).also { raced.locked() }
        }
        raced = LockScreenViewModel(servicesWith(env, racing), env.nav, env.policy)
        raced.submit("135790")
        raced.submitChange(LockKind.PIN, "1357902468", "1357902468")
        assertFalse(env.lock.isUnlocked, "the lock is shut again")
        assertEquals(Route.Unlock, env.policy.landing())
        assertFalse(env.nav.top == Route.Home)
    }

    @Test
    fun anUnlockThatFinishesAfterTheAppLockedDoesNotOpenIt() {
        val env = olderLockEnv(LockKind.PIN, "1357902468")
        lateinit var screen: LockScreenViewModel
        val racing = object : io.github.rexstarbsv.simplysats.core.data.AppLock by env.lock {
            override fun verify(secret: String) = env.lock.verify(secret).also { screen.locked() }
        }
        screen = LockScreenViewModel(servicesWith(env, racing), env.nav, env.policy)
        screen.submit("1357902468")
        assertFalse(env.lock.isUnlocked)
        assertEquals(Route.Unlock, env.policy.landing())
    }
}
