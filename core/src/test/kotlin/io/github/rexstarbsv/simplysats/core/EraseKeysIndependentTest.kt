// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Erase deletes each key of the wallet on its own: a key that will not delete does not stop the others or the erase. */
class EraseKeysIndependentTest {
    private val pin = "4829150731"

    private fun rig(): Pair<VaultRig, String> {
        val r = VaultRig()
        assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, pin))
        val m = r.vault.addWithSeed(r.vault.newId(), PHRASE_24, "", "One", pin)
        assertIs<VaultOutcome.Done<*>>(m)
        return r to (m as VaultOutcome.Done).value.id
    }

    @Test
    fun `a seed key that will not delete does not stop the wallet key or the erase`() {
        val (r, id) = rig()
        r.keys.deleteFaultAliases += Vault.WALLET_ALIAS_PREFIX + id + Vault.SEED_ALIAS_SUFFIX
        assertIs<VaultOutcome.Done<Unit>>(r.vault.erase(id, pin))
        assertTrue(r.vault.meta(id) == null)
        assertTrue((Vault.WALLET_ALIAS_PREFIX + id) !in r.keys.keys, "the wallet key was still deleted")
    }

    @Test
    fun `a wallet key that will not delete does not stop the seed key or the erase`() {
        val (r, id) = rig()
        r.keys.deleteFaultAliases += Vault.WALLET_ALIAS_PREFIX + id
        assertIs<VaultOutcome.Done<Unit>>(r.vault.erase(id, pin))
        assertTrue((Vault.WALLET_ALIAS_PREFIX + id + Vault.SEED_ALIAS_SUFFIX) !in r.keys.keys, "the seed key was still deleted")
        assertEquals(null, r.vault.currentId())
    }
}
