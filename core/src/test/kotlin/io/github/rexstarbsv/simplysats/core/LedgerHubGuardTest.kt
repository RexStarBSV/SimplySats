// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.ledger.LedgerHub
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

/** Opening another wallet's saved history on the main thread fails where the guard is on (tests, debug builds). */
class LedgerHubGuardTest {
    private fun <T> onThread(name: String, block: () -> T): Result<T> {
        var out: Result<T>? = null
        Thread({ out = runCatching(block) }, name).also { it.start(); it.join() }
        return out!!
    }

    @Test
    fun anotherWalletOnTheMainThreadFailsAndTheCurrentOneDoesNot() {
        LedgerRig().use { r ->
            val a = WalletInfo("w1", "A", ColdLevel.ONE, TestnetSeals.wallet(r.account.pubKey), true, true, 24, false)
            val b = WalletInfo("w2", "B", ColdLevel.ONE, TestnetSeals.wallet(r.account.pubKey), true, true, 24, false)
            val hub = LedgerHub({ listOf(a, b) }, { r.xpub }, TestnetSeals, r.store) { id, _ -> r.ledger(id) }
            hub.loadGuard = { id -> check(Thread.currentThread().name != "ui" || id == "w1") { "opened on the main thread" } }
            assertNotNull(onThread("ui") { hub.balance("w1") }.getOrThrow())
            assertFailsWith<IllegalStateException> { onThread("ui") { hub.balance("w2") }.getOrThrow() }
            assertNotNull(onThread("worker") { hub.balance("w2") }.getOrThrow())
            assertEquals(true, hub.loaded("w2"))
        }
    }
}
