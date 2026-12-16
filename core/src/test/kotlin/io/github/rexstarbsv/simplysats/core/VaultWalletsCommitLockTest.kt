// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.CommitResult
import io.github.rexstarbsv.simplysats.core.data.NewWalletRequest
import io.github.rexstarbsv.simplysats.core.data.RevealResult
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** commit never holds the pending lock across the vault's KDF and Keystore work, and a discard leaves a committing record alone. */
class VaultWalletsCommitLockTest {
    private val pin = "4829150731"

    private fun ready(): VaultRig = VaultRig().also { assertIs<VaultOutcome.Done<Unit>>(it.vault.setLock(LockKind.PIN, pin)) }

    /** Runs discardUnpassed on another thread from inside the first Keystore call, and reports whether it came back. */
    private fun VaultRig.discardFromInsideTheVaultCall(returned: AtomicBoolean) {
        val fired = AtomicBoolean(false)
        keys.macHook = {
            if (fired.compareAndSet(false, true)) {
                val t = Thread { wallets.discardUnpassed(); returned.set(true) }
                t.start()
                t.join(5_000)
            }
        }
    }

    private fun VaultRig.passedLevelOne(): String {
        nextWords = { _, _ -> PHRASE_24 }
        val info = wallets.beginNew(NewWalletRequest(ColdLevel.ONE, 24, null, null))
        assertTrue(wallets.verify(info.id, PHRASE_24.split(" "), null))
        return info.id
    }

    @Test
    fun discardDuringACommitDoesNotBlockAndTheSavedWalletStands() {
        val rig = ready()
        val id = rig.passedLevelOne()
        val returned = AtomicBoolean(false)
        rig.discardFromInsideTheVaultCall(returned)
        val r = rig.wallets.commit(id, pin)
        rig.keys.macHook = null
        assertTrue(returned.get(), "discardUnpassed must not wait for the vault call")
        assertIs<CommitResult.Saved>(r)
        assertEquals(listOf(id), rig.wallets.wallets().map { it.id }, "saved once, not dropped and not doubled")
        assertEquals(id, rig.wallets.currentId())
        assertEquals(PHRASE_24.split(" "), assertIs<RevealResult.Words>(rig.wallets.reveal(id, pin)).words)
    }

    @Test
    fun aCommitThatFailsAfterADiscardDropsItsSecrets() {
        val rig = ready()
        nextTwo(rig)
        val id = rig.wallets.wallets().single().id
        val returned = AtomicBoolean(false)
        rig.discardFromInsideTheVaultCall(returned)
        val r = rig.wallets.commit(id, "0000000000")
        rig.keys.macHook = null
        assertTrue(returned.get())
        assertEquals(CommitResult.WrongSecret, r)
        assertTrue(rig.wallets.wallets().isEmpty(), "the discard asked for during the commit takes effect when it fails")
        assertEquals(CommitResult.Failed, rig.wallets.commit(id, pin))
    }

    @Test
    fun aFailedCommitWithNoDiscardKeepsTheRecordForARetry() {
        val rig = ready()
        nextTwo(rig)
        val id = rig.wallets.wallets().single().id
        assertEquals(CommitResult.WrongSecret, rig.wallets.commit(id, "0000000000"))
        assertEquals(1, rig.wallets.wallets().size)
        assertIs<CommitResult.Saved>(rig.wallets.commit(id, pin))
    }

    @Test
    fun anAbandonedUncommittedRecordIsStillDiscarded() {
        val rig = ready()
        val id = rig.passedLevelOne()
        rig.wallets.discardUnpassed()
        assertTrue(rig.wallets.wallets().isEmpty())
        assertEquals(CommitResult.Failed, rig.wallets.commit(id, pin))
        assertNull(rig.wallets.currentId())
    }

    @Test
    fun beginAndDiscardFromTwoThreadsNeverCorruptThePendingMap() {
        val rig = ready()
        val xpub = io.github.rexstarbsv.simplysats.core.Keygen.account(PHRASE_24, "").xpub()
        val failure = AtomicReference<Throwable?>(null)
        val pool = Executors.newFixedThreadPool(2)
        val go = CountDownLatch(1)
        val a = pool.submit {
            try { go.await(); repeat(300) { rig.wallets.addLevelTwo(xpub, 24, false); rig.wallets.wallets(); rig.wallets.rename("x", "y") } }
            catch (t: Throwable) { failure.set(t) }
        }
        val b = pool.submit {
            try { go.await(); repeat(300) { rig.wallets.discardUnpassed() } }
            catch (t: Throwable) { failure.set(t) }
        }
        go.countDown()
        a.get(120, TimeUnit.SECONDS); b.get(120, TimeUnit.SECONDS)
        pool.shutdown()
        assertNull(failure.get(), "no ConcurrentModificationException")
    }

    private fun nextTwo(rig: VaultRig) {
        val xpub = io.github.rexstarbsv.simplysats.core.Keygen.account(PHRASE_24, "").xpub()
        assertTrue(rig.wallets.addLevelTwo(xpub, 24, false) != null)
    }
}
