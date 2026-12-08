// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.send

import io.github.rexstarbsv.simplysats.core.Bip32
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The secret that keys BRC-221 coin selection, one per wallet: HMAC-SHA-256 of a fixed domain string under the account
 * private key. It exists only where the account key does, at a typed-secret unlock, is kept in memory only (never
 * written anywhere, no new stored format) and is wiped at lock. Before the first unlock of a run there is none, and the
 * selection runs unkeyed (the degraded mode, still deterministic).
 */
open class SelectionSecrets {
    private val held = ConcurrentHashMap<String, ByteArray>()

    /** Works out and keeps the secret of [walletId] from its private [account] node. */
    fun derive(walletId: String, account: Bip32) {
        val scalar = account.privKey?.toByteArray() ?: return
        val key = ByteArray(32)
        val n = minOf(32, scalar.size)
        System.arraycopy(scalar, scalar.size - n, key, 32 - n, n)
        scalar.fill(0)
        try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            held.put(walletId, mac.doFinal(DOMAIN.toByteArray(Charsets.US_ASCII)))?.fill(0)
        } finally {
            key.fill(0)
        }
    }

    /** The secret of [walletId], or an empty one (the unkeyed mode) when none has been derived since the last lock. */
    open fun of(walletId: String): ByteArray = held[walletId]?.copyOf() ?: ByteArray(0)

    /** Wipes every secret: the app is locking. */
    fun wipe() {
        for (k in held.keys.toList()) held.remove(k)?.fill(0)
    }

    companion object {
        const val DOMAIN = "simplysats coin selection v1"
    }
}
