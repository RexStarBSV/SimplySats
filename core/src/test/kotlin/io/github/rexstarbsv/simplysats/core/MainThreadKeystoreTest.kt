// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.MemoryThrottleStore
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.vault.KeyProbe
import io.github.rexstarbsv.simplysats.core.vault.ProbedKeys
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultAppLock
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vault.VaultWallets
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Which calls reach the Keystore from the thread that draws the screen. A thread called "ui" stands for the main thread.
 * What the app runs on that thread after the work was done elsewhere (wallet data, the picker, a switch) must ask the
 * Keystore nothing; the start check and the PIN check are shown to count, so the guard is known to see them.
 */
class MainThreadKeystoreTest {
    private val pin = "4829150731"

    private class Rig {
        val soft = SoftKeys()
        val files = MemoryFiles()
        val vault = Vault(files, ProbedKeys(soft) { Thread.currentThread().name == "ui" }, 34, Throttle(MemoryThrottleStore(), { 1L }), { 1L }, SecureRandom(), FAST_KDF)
        val lock = VaultAppLock(vault, true)
        val wallets = VaultWallets(vault, InkanSealProvider(), StubNetwork(), 34) { n, r -> NewWords.generate(n, r) }
    }

    private fun <T> onThread(name: String, block: () -> T): T {
        var out: Result<T>? = null
        val t = Thread({ out = runCatching(block) }, name)
        t.start(); t.join()
        return out!!.getOrThrow()
    }

    @Test
    fun theDrawingThreadAsksTheKeystoreNothingOnceTheWorkWasDoneElsewhere() {
        KeyProbe.sink = {}
        try {
            val r = Rig()
            onThread("worker") {
                assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, pin))
                repeat(20) { i -> assertIs<VaultOutcome.Done<*>>(r.vault.addWithSeed(r.vault.newId(), NewWords.generate(12, null), "", "W$i", pin)) }
            }
            // start and unlock run off the main thread
            KeyProbe.reset()
            onThread("worker") { r.wallets.start(); r.lock.verify(pin) }
            assertEquals(0, KeyProbe.mainThreadCalls.get(), "start and unlock on a worker thread")
            // first Home, the wallet list and a switch, on the main thread
            onThread("ui") {
                val all = r.wallets.wallets()
                assertEquals(20, all.size)
                r.wallets.currentId()
                r.vault.list()
                r.vault.meta(all.first().id)
                r.wallets.select(all.last().id)
                r.wallets.wallets()
            }
            assertEquals(0, KeyProbe.mainThreadCalls.get(), "first Home, wallet list and switch on the main thread")
        } finally {
            KeyProbe.sink = null
            KeyProbe.reset()
        }
    }

    @Test
    fun theGuardSeesTheStartCheckWhenRunOnTheMainThread() {
        KeyProbe.sink = {}
        try {
            val r = Rig()
            onThread("worker") {
                assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, pin))
                repeat(3) { i -> assertIs<VaultOutcome.Done<*>>(r.vault.addWithSeed(r.vault.newId(), NewWords.generate(12, null), "", "W$i", pin)) }
            }
            KeyProbe.reset()
            val r2 = Rig().also { it.files.map.putAll(r.files.map); it.soft.keys.putAll(r.soft.keys) }
            onThread("ui") { r2.wallets.start() }
            assertTrue(KeyProbe.mainThreadCalls.get() >= 3, "start on the main thread is seen")
        } finally {
            KeyProbe.sink = null
            KeyProbe.reset()
        }
    }
}
