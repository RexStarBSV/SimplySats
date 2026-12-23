// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.AppLock
import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.CommitResult
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.WalletRepository
import io.github.rexstarbsv.simplysats.core.lock.LockError
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GatedWallets(
    private val inner: WalletRepository,
    val entered: CountDownLatch = CountDownLatch(1),
    val release: CountDownLatch = CountDownLatch(1),
) : WalletRepository by inner {
    @Volatile var gate = true
    @Volatile var fail = false
    val added = mutableListOf<String>()

    @Volatile private var waiting = false

    override fun commit(id: String, secret: String?): CommitResult {
        if (gate) {
            waiting = true
            entered.countDown()
            release.await(10, TimeUnit.SECONDS)
            waiting = false
        }
        return if (fail) CommitResult.Failed else inner.commit(id, secret)
    }

    /** A record whose commit is running is not discarded (it is marked committing in the real repository), so a discard in that window changes nothing. */
    override fun discardUnpassed() { if (!waiting) inner.discardUnpassed() }

    override fun addWatch(xpub: String) = inner.addWatch(xpub).also { added += xpub }
}

/** Follow-ups of the second review of the rc3 fixes, on the setup view model. */
class SetupReviewFollowupsTest {
    private val pin = "4829150731"

    private class FlagLock(private val inner: AppLock) : AppLock by inner {
        @Volatile var forcedUnset = false
        var fingerprintCalls = 0
        override val isSet: Boolean get() = if (forcedUnset) false else inner.isSet
        override fun setSecret(kind: LockKind, secret: String): LockError? =
            if (forcedUnset) null else inner.setSecret(kind, secret)
        override fun setFingerprint(secret: String, on: Boolean): VaultOutcome<Unit> {
            fingerprintCalls++
            return inner.setFingerprint(secret, on)
        }
    }

    private fun services(rig: VaultRig, repo: WalletRepository, lock: AppLock = rig.lock): Services {
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        return Services(repo, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures, lock, Bip39WordList(), rig.seals) { rig.now }
    }

    private fun SetupViewModel.newWallet(phrase: String) {
        chooseNew(); nextFromOptions(); nextFromPassphrase(); nextFromWords()
        phrase.split(" ").forEachIndexed { i, w -> setWord(i, w) }
        submitGate()
        setPassword(pin); setPasswordConfirm(pin)
    }

    @Test fun aFingerprintIsNotSwitchedOnBecauseAnEarlierSetupSavedAWallet() {
        val rig = VaultRig(34, secureHardware = true)
        val repo = GatedWallets(rig.wallets).also { it.gate = false }
        val lock = FlagLock(rig.lock)
        val setup = SetupViewModel(services(rig, repo, lock))
        rig.nextWords = { _, _ -> PHRASE_24 }
        assertEquals(null, rig.lock.setSecret(LockKind.PIN, pin))
        lock.forcedUnset = true
        setup.newWallet(PHRASE_24)
        setup.setUseFingerprint(true)
        setup.submitPassword()
        assertTrue(setup.finished)
        assertEquals(1, lock.fingerprintCalls, "a wallet saved by this call switches the fingerprint on")
        setup.abandon()
        // a later setup whose save fails must not count the wallet of the earlier one
        repo.fail = true
        rig.nextWords = { _, _ -> PHRASE_12 }
        setup.newWallet(PHRASE_12)
        setup.setUseFingerprint(true)
        setup.submitPassword()
        assertFalse(setup.finished)
        assertEquals(1, lock.fingerprintCalls, "a failed save switches nothing on")
    }
}
