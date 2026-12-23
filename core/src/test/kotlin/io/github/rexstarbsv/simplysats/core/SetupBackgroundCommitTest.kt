// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.CommitResult
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.WalletNetwork
import io.github.rexstarbsv.simplysats.core.data.WalletRepository
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.vault.VaultSecrets
import io.github.rexstarbsv.simplysats.core.vault.VaultWallets
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A single-wallet setup backgrounded while its commit runs: the late result writes nothing behind the lock screen. */
class SetupBackgroundCommitTest {
    private val pin = "4829150731"

    private class Net : WalletNetwork {
        override fun balance(id: String): Balance = Balance(0, 0)
        override fun route(): RouteState = RouteState.TOR
        override fun retryRoute() {}
    }

    private class Slow(private val inner: VaultWallets, val entered: CountDownLatch, val release: CountDownLatch, val fail: Boolean) :
        WalletRepository by inner {
        @Volatile private var waiting = false

        /** A record whose commit is running is not discarded (it is marked committing in the real repository). */
        override fun discardUnpassed() { if (!waiting) inner.discardUnpassed() }

        override fun commit(id: String, secret: String?): CommitResult {
            waiting = true
            entered.countDown()
            release.await(10, TimeUnit.SECONDS)
            waiting = false
            return if (fail) CommitResult.Failed else inner.commit(id, secret)
        }
    }

    private fun scenario(fail: Boolean, viaWipe: Boolean = false) {
        val rig = VaultRig(34, secureHardware = true)
        val wallets = VaultWallets(rig.vault, rig.seals, Net(), rig.sdk) { n, rolls -> rig.nextWords(n, rolls) }
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { wallets.wallets() }
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val services = Services(
            Slow(wallets, entered, release, fail), wallets, wallets, wallets.addressBook(fixtures), fixtures, fixtures,
            rig.lock, Bip39WordList(), rig.seals, VaultSecrets(rig.vault),
        ) { rig.now }
        val setup = SetupViewModel(services)
        rig.nextWords = { _, _ -> PHRASE_24 }
        setup.chooseNew(); setup.nextFromOptions(); setup.nextFromPassphrase(); setup.nextFromWords()
        PHRASE_24.split(" ").forEachIndexed { i, w -> setup.setWord(i, w) }
        setup.submitGate()
        setup.setPassword(pin); setup.setPasswordConfirm(pin)
        val t = Thread { setup.submitPassword() }
        t.start()
        assertTrue(entered.await(20, TimeUnit.SECONDS), "the commit was reached")
        if (viaWipe) setup.wipe() else {
            setup.abandon(leftScreen = true)
            assertEquals(SetupStep.CHOOSE, setup.state.step)
            assertTrue(setup.state.stopped)
        }
        val before = setup.state
        release.countDown()
        t.join(20_000)
        if (!viaWipe && !fail) {
            // the wallet is sealed and kept: the stopped first screen is replaced by a final state, so a person who unlocked
            // meanwhile is taken Home instead of being left on "setup was stopped" with a wallet that already exists
            assertTrue(setup.finished)
            assertEquals(wallets.wallets().single().id, setup.state.walletId)
            return
        }
        assertEquals(before, setup.state, "nothing was written after the background")
        assertNotEquals(SetupStep.DONE, setup.state.step)
        assertFalse(setup.finished)
        if (!viaWipe) assertNull(setup.state.walletId)
    }

    @Test fun a_saved_commit_finishing_after_the_background_does_not_mark_the_setup_done() = scenario(fail = false)

    @Test fun a_failed_commit_after_the_background_does_not_return_to_the_password_step() = scenario(fail = true)

    @Test fun a_wipe_during_the_commit_keeps_the_late_result_out_of_the_state() = scenario(fail = false, viaWipe = true)
}
