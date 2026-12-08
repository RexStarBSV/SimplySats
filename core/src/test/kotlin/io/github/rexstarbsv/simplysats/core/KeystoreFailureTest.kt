// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.KeyStoreException
import java.security.UnrecoverableKeyException
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Stands in for android.security.keystore.KeyPermanentlyInvalidatedException (matched by class name). */
private class KeyPermanentlyInvalidatedException : Exception("Key permanently invalidated")

/**
 * Which Keystore failures mean "Android erased this key for good". The shapes below are the ones
 * measured on emulators on 2026-10-28 (API 30 and API 34).
 */
class KeystoreFailureTest {

    @Test
    fun `an invalidated key is erased, directly or as a cause`() {
        assertTrue(KeystoreFailure.keyErased(KeyPermanentlyInvalidatedException()))
        assertTrue(KeystoreFailure.keyErased(RuntimeException("wrap", KeyPermanentlyInvalidatedException())))
    }

    @Test
    fun `android 11's bare UnrecoverableKeyException text is erased`() {
        assertTrue(KeystoreFailure.keyErased(UnrecoverableKeyException(KeystoreFailure.LEGACY_ERASED_TEXT)))
    }

    @Test
    fun `a keystore with no lock set is not erased`() {
        // API 30 with the screen lock removed and none set again: transient until a lock exists.
        val e = UnrecoverableKeyException("Failed to obtain information about key")
            .apply { initCause(KeyStoreException("Keystore not initialized")) }
        assertFalse(KeystoreFailure.keyErased(e))
    }

    @Test
    fun `other failures are not erased`() {
        assertFalse(KeystoreFailure.keyErased(null))
        assertFalse(KeystoreFailure.keyErased(UnrecoverableKeyException("something else")))
        assertFalse(KeystoreFailure.keyErased(IllegalStateException("Secure lock screen must be enabled")))
        assertFalse(KeystoreFailure.keyErased(KeyStoreException("Failed to delete entry")))
    }

    @Test
    fun `a cause loop terminates`() {
        val a = RuntimeException("a")
        val b = RuntimeException("b", a)
        a.initCause(b)
        assertFalse(KeystoreFailure.keyErased(a))
    }
}
