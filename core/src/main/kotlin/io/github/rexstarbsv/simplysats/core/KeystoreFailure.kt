// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.UnrecoverableKeyException

/**
 * Reads an Android Keystore failure: has Android ERASED the key for good (the screen lock was removed,
 * or removed and set again), or is it something that may pass (no lock right now, a Keystore that
 * cannot answer yet, a missing fresh authentication)?
 *
 * Two shapes mean erased:
 *  - a `KeyPermanentlyInvalidatedException` anywhere in the cause chain (Android 12 and later, and
 *    `Cipher.init` on older versions);
 *  - on Android 11 and older, `KeyStore.getKey` itself turns that exception into a bare
 *    [UnrecoverableKeyException] carrying the platform's fixed text [LEGACY_ERASED_TEXT] and no cause
 *    (measured on an API 30 emulator, 2026-10-28).
 *
 * Anything else is NOT erased. A miss is the safe direction: the user is told the key is unavailable
 * instead of being offered the restore. A false "erased" is also contained, because a seed is only
 * discarded for a restore from that phone's own recovery phrase.
 *
 * Pure JVM (matched by class name) so it can be unit-tested off the device.
 */
object KeystoreFailure {

    const val INVALIDATED_CLASS = "KeyPermanentlyInvalidatedException"
    const val LEGACY_ERASED_TEXT = "User changed or deleted their auth credentials"
    private const val MAX_DEPTH = 16

    fun keyErased(t: Throwable?): Boolean {
        var e = t
        var depth = 0
        while (e != null && depth < MAX_DEPTH) {
            if (e.javaClass.simpleName == INVALIDATED_CLASS) return true
            if (e is UnrecoverableKeyException && e.message == LEGACY_ERASED_TEXT) return true
            if (e.cause === e) break
            e = e.cause
            depth++
        }
        return false
    }
}
