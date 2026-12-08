// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.Unreadable
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A full reset that cannot delete a shared key says so once, and nothing can later delete a key a live wallet or lock needs. */
class EraseResetKeysTest {
    private val pin = "4829150731"
    private val shared = listOf(Vault.LOCK_MAC_ALIAS, DeviceSeal.ALIAS, DeviceSeal.THROTTLE_ALIAS)

    private fun add(r: VaultRig, name: String): String =
        ((r.vault.addWithSeed(r.vault.newId(), PHRASE_24, name, name, pin)) as VaultOutcome.Done).value.id

    /** The lock file is gone with a wallet on the phone, seen on two starts, so a full reset is offered. Returns the restarted phone. */
    private fun loseLock(first: VaultRig): VaultRig {
        first.files.map.remove("lock.json")
        first.vault.observeStart()
        val rig = first.restart()
        rig.vault.observeStart()
        assertEquals(Unreadable.LOCK_LOST, rig.vault.unreadable())
        return rig
    }

    private fun lostLock(): VaultRig {
        val first = VaultRig()
        assertIs<VaultOutcome.Done<Unit>>(first.vault.setLock(LockKind.PIN, pin))
        add(first, "one")
        return loseLock(first)
    }

    private fun newLockWithWallet(r: VaultRig): String {
        assertIs<VaultOutcome.Done<Unit>>(r.vault.setLock(LockKind.PIN, pin, true))
        return add(r, "two")
    }

    @Test
    fun `a shared key that will not delete is said once and never offered for a retry`() {
        val r = lostLock()
        r.keys.keys[DeviceSeal.ALIAS] = r.keys.create("tmp")
        r.keys.deleteFaultAliases += DeviceSeal.ALIAS
        r.keys.deleteCalls.clear()
        assertIs<VaultOutcome.Done<Unit>>(r.vault.eraseUnreadable(null))
        assertEquals(2, r.keys.deleteCalls.count { it == DeviceSeal.ALIAS }, "tried once more inside the same reset")
        assertEquals(emptyList(), r.vault.undeletedKeys(), "no retry list is offered for a shared key")
        assertTrue(r.vault.takeResetKeysLeft(), "the person is told")
        assertFalse(r.vault.takeResetKeysLeft(), "only once")
        r.keys.deleteFaultAliases.clear()
        val b = newLockWithWallet(r)
        r.keys.deleteCalls.clear()
        assertEquals(emptyList(), r.vault.retryKeyDeletes())
        assertEquals(emptyList(), r.keys.deleteCalls, "no retry can reach a key the new lock or wallet uses")
        assertTrue(Vault.LOCK_MAC_ALIAS in r.keys.keys && (Vault.WALLET_ALIAS_PREFIX + b) in r.keys.keys)
    }

    @Test
    fun `every shared key is tried even when the first one fails`() {
        val r = lostLock()
        r.keys.keys[DeviceSeal.ALIAS] = r.keys.create("tmp")
        r.keys.keys[DeviceSeal.THROTTLE_ALIAS] = r.keys.create("tmp2")
        r.keys.deleteFaultAliases += Vault.LOCK_MAC_ALIAS
        r.keys.deleteCalls.clear()
        assertIs<VaultOutcome.Done<Unit>>(r.vault.eraseUnreadable(null))
        assertTrue(DeviceSeal.ALIAS in r.keys.deleteCalls && DeviceSeal.THROTTLE_ALIAS in r.keys.deleteCalls, "the later keys are still tried")
        assertTrue(DeviceSeal.ALIAS !in r.keys.keys && DeviceSeal.THROTTLE_ALIAS !in r.keys.keys, "and deleted")
        assertTrue(r.vault.takeResetKeysLeft())
    }

    @Test
    fun `a second full reset in the same vault starts with a clean list`() {
        val r = lostLock()
        r.keys.deleteFaultAliases += shared
        assertIs<VaultOutcome.Done<Unit>>(r.vault.eraseUnreadable(null))
        // the first reset's flag is NOT read, so a version that keeps it would carry it into the second reset
        r.keys.deleteFaultAliases.clear()
        newLockWithWallet(r)
        r.files.map["lock_lost_seen"] = byteArrayOf(1)
        r.files.map.remove("lock.json")
        r.vault.observeStart()
        assertEquals(Unreadable.LOCK_LOST, r.vault.unreadable())
        assertIs<VaultOutcome.Done<Unit>>(r.vault.eraseUnreadable(null))
        assertFalse(r.vault.takeResetKeysLeft(), "the second reset deleted everything, so nothing is reported")
        assertEquals(emptyList(), r.vault.undeletedKeys())
    }

    @Test
    fun `wallet A leaves a key, a new lock is set, and the erase of wallet B never mentions or touches A's keys`() {
        val first = VaultRig()
        assertIs<VaultOutcome.Done<Unit>>(first.vault.setLock(LockKind.PIN, pin))
        val a = add(first, "A")
        add(first, "keeper")
        first.keys.deleteFaultAliases += Vault.WALLET_ALIAS_PREFIX + a + Vault.SEED_ALIAS_SUFFIX
        assertIs<VaultOutcome.Done<Unit>>(first.vault.erase(a, pin))
        assertEquals(listOf(Vault.KeyRole.WORDS), first.vault.undeletedKeys())
        // The same session: the phone is not restarted between A's erase and the reset.
        first.keys.deleteFaultAliases.clear()
        first.files.map["lock_lost_seen"] = byteArrayOf(1)
        first.files.map.remove("lock.json")
        first.vault.observeStart()
        assertEquals(Unreadable.LOCK_LOST, first.vault.unreadable())
        val r = first
        assertIs<VaultOutcome.Done<Unit>>(r.vault.eraseUnreadable(null))
        val b = newLockWithWallet(r)
        r.keys.deleteCalls.clear()
        assertIs<VaultOutcome.Done<Unit>>(r.vault.erase(b, pin))
        assertEquals(emptyList(), r.vault.undeletedKeys(), "B's screen does not mention A")
        r.keys.deleteCalls.clear()
        assertEquals(emptyList(), r.vault.retryKeyDeletes())
        assertEquals(emptyList(), r.keys.deleteCalls, "a retry for A touches nothing: not the shared keys, not B's")
    }
}
