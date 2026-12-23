// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.PHRASE_12
import io.github.rexstarbsv.simplysats.core.VaultRig
import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.vault.VaultBackup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A backup saved while the receive address waits for a sweep never puts a sweep destination on the receive card. */
class WaitingSheetTest {
    private val pin = "4829150731"

    private fun sheets(waiting: Boolean, address: String?) {
        val rig = VaultRig(34)
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures, rig.lock, Bip39WordList(), rig.seals) { rig.now }
        assertEquals(null, services.lock.setSecret(LockKind.PIN, pin))
        val w = services.wallets.commitRestore(PHRASE_12.split(" "), null, io.github.rexstarbsv.simplysats.core.model.ColdLevel.ONE)
        services.wallets.commit(w.id, pin)
        val done = VaultBackup(rig.vault, rig.seals, { address }, { waiting }).collect(pin, listOf(w.id))
        assertIs<CollectOutcome.Done>(done)
        val sheet = done.wallets.single().sheet
        if (waiting && address == null) {
            assertNull(sheet.receiveAddress, "waiting: no destination of the sweep on the card that goes to payers")
            assertNull(sheet.addressSeal)
        } else {
            assertNotNull(sheet.receiveAddress)
        }
    }

    @Test
    fun `a backup saved while the receive address waits has no receive card`() = sheets(waiting = true, address = null)

    @Test
    fun `with no ledger at all the first address of the account is still used`() = sheets(waiting = false, address = null)

    @Test
    fun `an address the ledger gives is used as it is`() = sheets(waiting = false, address = "1BoatSLRHtKNngkdXEeobR76b53LETtpyT")
}
