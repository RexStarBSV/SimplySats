// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.ledger.LedgerHub
import io.github.rexstarbsv.simplysats.core.ledger.LedgerState
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.StartResult
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.Unreadable
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vault.VaultWallets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class EraseScanStateTest {
    private val pin = "4829150731"

    private fun ready(): VaultRig = VaultRig().also { assertIs<VaultOutcome.Done<Unit>>(it.vault.setLock(LockKind.PIN, pin)) }

    private fun VaultRig.add(words: String, name: String): String {
        val r = vault.addWithSeed(vault.newId(), words, "", name, pin)
        assertIs<VaultOutcome.Done<*>>(r)
        return (r.value as io.github.rexstarbsv.simplysats.core.vault.WalletMeta).id
    }

    private fun VaultRig.scanned(id: String) = LedgerStore(files, DeviceSeal(keys)).save(id, LedgerState.fresh())

    @Test
    fun `erasing a wallet removes its scan state and keeps the other wallet's`() {
        val rig = ready()
        val a = rig.add(PHRASE_24, "A")
        val b = rig.add(PHRASE_12, "B")
        rig.scanned(a)
        rig.scanned(b)
        assertIs<VaultOutcome.Done<Unit>>(rig.vault.erase(a, pin))
        assertTrue(rig.files.under("scan/$a/").isEmpty())
        assertTrue(rig.files.under("scan/$b/").isNotEmpty())
    }

    @Test
    fun `erasing a lost lock removes every scan state`() {
        val first = ready()
        val a = first.add(PHRASE_24, "A")
        first.scanned(a)
        first.files.map.remove("lock.json")
        first.vault.observeStart()
        val rig = first.restart()
        rig.vault.observeStart()
        assertEquals(Unreadable.LOCK_LOST, rig.vault.unreadable())
        assertIs<VaultOutcome.Done<Unit>>(rig.vault.eraseUnreadable(null))
        assertTrue(rig.files.under("scan/").isEmpty())
    }

    @Test
    fun `erasing damaged wallets removes their scan state`() {
        val rig = ready()
        val a = rig.add(PHRASE_24, "A")
        rig.scanned(a)
        rig.keys.keys.remove(Vault.WALLET_ALIAS_PREFIX + a)
        assertEquals(Unreadable.WALLETS_DAMAGED, rig.vault.unreadable())
        assertIs<VaultOutcome.Done<Unit>>(rig.vault.eraseUnreadable(pin))
        assertTrue(rig.files.under("scan/").isEmpty())
    }

    @Test
    fun `a start prunes the scan state of a wallet that is gone and keeps the state of a wallet that is only unreadable`() {
        val rig = ready()
        val a = rig.add(PHRASE_24, "A")
        val b = rig.add(PHRASE_12, "B")
        rig.scanned(a)
        rig.scanned(b)
        rig.scanned("orphan")
        val store = LedgerStore(rig.files, DeviceSeal(rig.keys))
        val hub = LedgerHub({ emptyList() }, { null }, InkanSealProvider(), store) { _, _ -> error("not used") }
        val wallets = VaultWallets(rig.vault, rig.seals, StubNetwork(), rig.sdk, afterStart = hub::prune)
        assertEquals(StartResult.Ready, wallets.start())
        assertTrue(rig.files.under("scan/orphan/").isEmpty())
        assertTrue(rig.files.under("scan/$a/").isNotEmpty())
        assertTrue(rig.files.under("scan/$b/").isNotEmpty())
    }

    @Test
    fun `a prune with nothing to keep removes nothing, so a failed folder listing never wipes the scan state`() {
        val rig = ready()
        val a = rig.add(PHRASE_24, "A")
        rig.scanned(a)
        val store = LedgerStore(rig.files, DeviceSeal(rig.keys))
        val hub = LedgerHub({ emptyList() }, { null }, InkanSealProvider(), store) { _, _ -> error("not used") }
        hub.prune(emptySet())
        store.prune(emptySet())
        assertTrue(rig.files.under("scan/$a/").isNotEmpty())
    }
}
