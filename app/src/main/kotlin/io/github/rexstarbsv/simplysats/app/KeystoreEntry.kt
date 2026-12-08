// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import java.security.KeyStore
import java.security.KeyStoreException

/** Android Keystore entry housekeeping shared by the seed key and the spend-gate key. */
internal object KeystoreEntry {

    /**
     * Delete [alias]. Android 11's Keystore removes an erased key's files yet still reports the delete
     * as failed (measured on an API 30 emulator, 2026-10-28), so the delete counts as done when the
     * alias is gone afterwards. A delete that really left the entry behind still throws.
     */
    fun delete(alias: String) {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        try {
            ks.deleteEntry(alias)
        } catch (e: KeyStoreException) {
            if (ks.containsAlias(alias)) throw e
            WalletLog.info("Keystore", "delete of $alias reported a failure but the entry is gone")
        }
    }
}
