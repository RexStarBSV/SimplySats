// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.SealedFile
import io.github.rexstarbsv.simplysats.core.SeedEnvelope

/**
 * The formats this build writes to the phone, with the version each is at now. A version here is never
 * redefined. A change to a format is a new version: it gets a row in gold/FORMAT-LEDGER.md and a sample in
 * gold/g6-storage.json (StorageGoldTest checks all three). Formats of builds that only the two test phones ever ran are no
 * longer read; the ledger rows say so.
 */
object OnDeviceFormats {
    class Format(val name: String, val version: Int, val readBy: String)

    val CURRENT: List<Format> = listOf(
        Format("lock.json", Vault.LOCK_VERSION, "Vault.readLock, Vault.openLock"),
        Format("seed_state.json", SeedEnvelope.FORMAT_VERSION, "Vault.openSeedChars with SeedEnvelope.openChars"),
        Format("seed_state.json wrapKey", Vault.WRAP_OWN_VERSION, "Vault.openSeedChars (wrapKey v3: the seed's own Keystore key)"),
        Format("wallet.json envelope", SealedFile.VERSION, "Vault.readMeta with SealedFile.open"),
        Format("wallet.json contents", Vault.META_VERSION, "Vault.readMeta"),
        Format("signer.json", Vault.SIGNER_VERSION, "Vault.signerOf"),
        Format("settings/fiat", FiatRecord.VERSION, "Vault.readFiat, Vault.writeFiat, Vault.readFiatBook, Vault.writeFiatBook with FiatRecord"),
        Format("settings/throttle", SealedThrottleStore.VERSION, "SealedThrottleStore.load with DeviceSeal"),
        Format("settings/network", DeviceSeal.VERSION, "FileNetworkStore.load with DeviceSeal"),
        Format("settings/addressbook", DeviceSeal.VERSION, "VaultAddressBook.load with DeviceSeal"),
        Format("settings/txnotes", DeviceSeal.VERSION, "VaultTxNotes.load with DeviceSeal"),
        Format("frozen coins", DeviceSeal.VERSION, "VaultFrozenCoins.load with DeviceSeal"),
        Format("scan state", DeviceSeal.VERSION, "LedgerStore.load with DeviceSeal"),
    )
}
