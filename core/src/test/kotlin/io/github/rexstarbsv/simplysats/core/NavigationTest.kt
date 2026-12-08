// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.NewWalletRequest
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.nav.Route
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NavigationTest {
    @kotlin.test.BeforeTest
    fun on() { io.github.rexstarbsv.simplysats.core.signer.Level3.enabled = true }

    @kotlin.test.AfterTest
    fun off() { io.github.rexstarbsv.simplysats.core.signer.Level3.enabled = false }

    private val open = setOf(Route.Boot, Route.Setup, Route.Unlock)
    private val guarded = Route.all.filter { it !in open }

    private fun assertAllBlocked(env: TestEnv) {
        assertTrue(guarded.isNotEmpty())
        for (r in guarded) {
            assertFalse(env.policy.allows(r), "$r must be blocked")
            assertFalse(env.nav.navigate(r), "$r must not be reachable")
            assertFalse(env.nav.replaceAll(r), "$r must not be reachable by reset")
        }
        assertEquals(Route.Boot, env.nav.top)
    }

    @Test
    fun noWalletMeansNoRouteBeyondSetup() {
        val env = TestEnv()
        assertAllBlocked(env)
        assertEquals(Route.Setup, env.policy.landing())
    }

    @Test
    fun newWalletBeforeGateHasNoRouteToHomeOrAnyAddress() {
        val env = TestEnv(passwordSet = true)
        env.backend.beginNew(NewWalletRequest(ColdLevel.ONE, 24, null, null))
        assertAllBlocked(env)
        assertFalse(env.policy.allows(Route.Address(io.github.rexstarbsv.simplysats.core.model.Chain.RECEIVE, 4)))
        assertEquals(Route.Setup, env.policy.landing())
    }

    @Test
    fun wrongWordsKeepTheGateClosed() {
        val env = TestEnv()
        val s = env.setup
        s.chooseNew(); s.nextFromOptions(); s.nextFromPassphrase(); s.nextFromWords()
        val words = env.backend.words(s.state.walletId!!)!!
        words.indices.forEach { s.setWord(it, if (it == 5) "zoo" else words[it]) }
        s.submitGate()
        assertEquals(SetupStep.GATE, s.state.step)
        assertAllBlocked(env)
    }

    @Test
    fun leavingTheGateLeavesItClosed() {
        val env = TestEnv()
        val s = env.setup
        s.chooseNew(); s.nextFromOptions(); s.nextFromPassphrase(); s.nextFromWords()
        assertTrue(s.back())
        assertEquals(SetupStep.WORDS, s.state.step)
        s.abandon()
        assertAllBlocked(env)
        assertTrue(env.backend.wallets().isEmpty())
    }

    @Test
    fun leavingTheScreenDuringWordsSaysSetupWasStopped() {
        val env = TestEnv()
        val s = env.setup
        s.chooseNew(); s.nextFromOptions(); s.nextFromPassphrase()
        assertEquals(SetupStep.WORDS, s.state.step)
        s.abandon(leftScreen = true)
        assertEquals(SetupStep.CHOOSE, s.state.step)
        assertTrue(s.state.stopped)
        assertTrue(env.backend.wallets().isEmpty())
        s.chooseNew()
        assertFalse(s.state.stopped)
    }

    @Test
    fun leavingTheScreenAtTheFirstStepOrByChoiceSaysNothing() {
        val env = TestEnv()
        val s = env.setup
        s.abandon(leftScreen = true)
        assertFalse(s.state.stopped)
        s.chooseNew(); s.nextFromOptions(); s.nextFromPassphrase()
        s.abandon()
        assertFalse(s.state.stopped)
    }

    @Test
    fun levelOneNeedsThePasswordAfterTheGate() {
        val env = TestEnv()
        val s = env.setup
        s.chooseNew(); s.nextFromOptions(); s.nextFromPassphrase(); s.nextFromWords()
        val words = env.backend.words(s.state.walletId!!)!!
        words.indices.forEach { s.setWord(it, words[it]) }
        s.submitGate()
        assertEquals(SetupStep.PASSWORD, s.state.step)
        assertFalse(env.policy.allows(Route.Home))
        s.setLockKind(io.github.rexstarbsv.simplysats.core.lock.LockKind.PASSWORD)
        s.setPassword(PASSWORD); s.setPasswordConfirm(PASSWORD); s.submitPassword()
        assertTrue(s.finished)
        assertTrue(env.nav.replaceAll(Route.Home))
        assertTrue(guarded.all { env.policy.allows(it) })
    }

    @Test
    fun backCannotRevealHomeOverAnUnpassedWallet() {
        val env = TestEnv(seeded = 1)
        assertTrue(env.nav.replaceAll(Route.Home))
        env.nav.navigate(Route.Setup)
        env.backend.beginNew(NewWalletRequest(ColdLevel.ONE, 12, null, null))
        assertFalse(env.nav.back())
        assertEquals(Route.Setup, env.nav.top)
        env.backend.discardUnpassed()
        assertTrue(env.nav.back())
        assertEquals(Route.Home, env.nav.top)
    }

    @Test
    fun bootIsNotAReturnTarget() {
        val env = TestEnv(seeded = 1)
        assertFalse(env.nav.navigate(Route.Boot))
        assertTrue(env.nav.replaceAll(Route.Home))
        assertFalse(env.nav.back())
    }
}
