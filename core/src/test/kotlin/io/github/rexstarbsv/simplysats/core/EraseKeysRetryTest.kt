// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What an erase could not delete is named, and a retry tries only that. */
class EraseKeysRetryTest {
    private val pin = "4829150731"
    private val seedOf = { id: String -> Vault.WALLET_ALIAS_PREFIX + id + Vault.SEED_ALIAS_SUFFIX }

    private fun rig(): Pair<VaultRig, String> {
        val r = VaultRig()
        assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, pin))
        val m = r.vault.addWithSeed(r.vault.newId(), PHRASE_24, "", "One", pin)
        return r to (m as VaultOutcome.Done).value.id
    }

    @Test
    fun `a clean erase leaves nothing to retry`() {
        val (r, id) = rig()
        assertIs<VaultOutcome.Done<Unit>>(r.vault.erase(id, pin))
        assertEquals(emptyList(), r.vault.undeletedKeys())
    }

    @Test
    fun `the key left behind is named by what it was for`() {
        val (r, id) = rig()
        r.keys.deleteFaultAliases += seedOf(id)
        r.vault.erase(id, pin)
        assertEquals(listOf(Vault.KeyRole.WORDS), r.vault.undeletedKeys())
        val (r2, id2) = rig()
        r2.keys.deleteFaultAliases += Vault.WALLET_ALIAS_PREFIX + id2
        r2.vault.erase(id2, pin)
        assertEquals(listOf(Vault.KeyRole.RECORD), r2.vault.undeletedKeys())
    }

    @Test
    fun `a retry tries only the keys still left, and a key that fails again stays listed`() {
        val (r, id) = rig()
        r.keys.deleteFaultAliases += seedOf(id)
        r.vault.erase(id, pin)
        r.keys.deleteCalls.clear()
        assertEquals(listOf(Vault.KeyRole.WORDS), r.vault.retryKeyDeletes())
        assertEquals(listOf(seedOf(id)), r.keys.deleteCalls)
        r.keys.deleteFaultAliases.clear()
        r.keys.deleteCalls.clear()
        assertEquals(emptyList(), r.vault.retryKeyDeletes())
        assertEquals(listOf(seedOf(id)), r.keys.deleteCalls)
        assertTrue(seedOf(id) !in r.keys.keys)
        r.keys.deleteCalls.clear()
        assertEquals(emptyList(), r.vault.retryKeyDeletes())
        assertEquals(emptyList(), r.keys.deleteCalls)
    }

    @Test
    fun `the wallet list reports the same keys`() {
        val (r, id) = rig()
        r.keys.deleteFaultAliases += seedOf(id)
        assertEquals(UnlockResult.Ok, r.wallets.erase(id, pin))
        assertEquals(listOf(Vault.KeyRole.WORDS), r.wallets.undeletedKeys())
        r.keys.deleteFaultAliases.clear()
        assertEquals(emptyList(), r.wallets.retryKeyDeletes())
    }

    @Test
    fun `a later erase of another wallet does not report or retry the keys of the first`() {
        val (r, a) = rig()
        val b = (r.vault.addWithSeed(r.vault.newId(), PHRASE_24, "x", "Two", pin) as VaultOutcome.Done).value.id
        r.keys.deleteFaultAliases += seedOf(a)
        r.vault.erase(a, pin)
        assertEquals(listOf(Vault.KeyRole.WORDS), r.vault.undeletedKeys())
        r.keys.deleteFaultAliases.clear()
        r.keys.deleteCalls.clear()
        assertIs<VaultOutcome.Done<Unit>>(r.vault.erase(b, pin))
        assertEquals(emptyList(), r.vault.undeletedKeys(), "the screen for B must not mention A")
        r.keys.deleteCalls.clear()
        assertEquals(emptyList(), r.vault.retryKeyDeletes())
        assertEquals(emptyList(), r.keys.deleteCalls, "nothing is retried once another erase has run")
    }

    @Test
    fun `a retry touches only the erased wallet's own two keys`() {
        val (r, a) = rig()
        val b = (r.vault.addWithSeed(r.vault.newId(), PHRASE_12, "", "Two", pin) as VaultOutcome.Done).value.id
        r.keys.deleteFaultAliases += seedOf(a)
        r.vault.erase(a, pin)
        r.keys.deleteCalls.clear()
        r.vault.retryKeyDeletes()
        assertEquals(listOf(seedOf(a)), r.keys.deleteCalls)
        assertTrue(Vault.LOCK_MAC_ALIAS in r.keys.keys && (Vault.WALLET_ALIAS_PREFIX + b) in r.keys.keys && seedOf(b) in r.keys.keys)
    }

    @Test
    fun `closing the screen drops the list`() {
        val (r, a) = rig()
        r.keys.deleteFaultAliases += seedOf(a)
        r.vault.erase(a, pin)
        r.vault.forgetUndeletedKeys()
        assertEquals(emptyList(), r.vault.undeletedKeys())
    }
}
