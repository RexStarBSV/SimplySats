// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.BackupSource
import io.github.rexstarbsv.simplysats.core.data.RevealResult
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.vm.BackupViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The words a slow unlock reveals do not come back into the screen's state after the screen was wiped. */
class BackupUnlockWipeTest {
    private class Slow(private val inner: BackupSource, val entered: CountDownLatch, val release: CountDownLatch) : BackupSource by inner {
        override fun reveal(walletId: String, secret: String): RevealResult {
            entered.countDown()
            release.await(10, TimeUnit.SECONDS)
            return inner.reveal(walletId, secret)
        }
    }

    @Test fun a_late_unlock_after_a_wipe_shows_no_words() {
        val env = TestEnv(seeded = 1)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val s = env.services
        val services = Services(s.wallets, s.gate, Slow(s.backup, entered, release), s.addresses, s.history, s.send, s.lock, s.words, s.seals, secrets = s.secrets) { env.now }
        val vm = BackupViewModel(services)
        val t = Thread { vm.unlock(PASSWORD) }
        t.start()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        vm.wipe()
        release.countDown()
        t.join(10_000)
        assertNull(vm.state.words)
    }
}
