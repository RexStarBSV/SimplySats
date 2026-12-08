// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.lock.LockError
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.lock.LockRules
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.LockHealth
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class KeystoreClassifyTest {
    private val pin = "4829150731"

    private fun ready(): VaultRig = VaultRig().also { assertIs<VaultOutcome.Done<Unit>>(it.vault.setLock(LockKind.PIN, pin)) }

    private val android12Fault get() = UnrecoverableKeyException("Failed to obtain information about key")
        .apply { initCause(KeyStoreException("Keystore error")) }

    @Test
    fun `a Keystore answer of Android 12 that may pass is busy, not a lost key`() {
        val rig = ready()
        rig.keys.fault = android12Fault
        assertEquals(LockHealth.KEYSTORE_BUSY, rig.vault.lockHealth())
        rig.keys.fault = null
        assertEquals(LockHealth.OK, rig.vault.lockHealth())
    }

    @Test
    fun `a bare unrecoverable key without the platform's erased text is busy`() {
        val rig = ready()
        rig.keys.fault = UnrecoverableKeyException("vendor wording")
        assertEquals(LockHealth.KEYSTORE_BUSY, rig.vault.lockHealth())
    }

    @Test
    fun `the erased text of Android 11 and an absent key are still a lost key`() {
        val a = ready()
        a.keys.fault = UnrecoverableKeyException(KeystoreFailure.LEGACY_ERASED_TEXT)
        assertEquals(LockHealth.CANNOT_OPEN, a.vault.lockHealth())
        val b = ready()
        b.keys.keys.remove(Vault.LOCK_MAC_ALIAS)
        assertEquals(LockHealth.CANNOT_OPEN, b.vault.lockHealth())
    }

    @Test
    fun `a sealed record read through a Keystore that may pass is unavailable, not damaged`() {
        val keys = SoftKeys()
        val seal = DeviceSeal(keys)
        val record = seal.seal(DeviceSeal.THROTTLE, ByteArray(10) { 1 })
        keys.fault = android12Fault
        assertEquals(DeviceSeal.Opened.Unavailable, seal.open(DeviceSeal.THROTTLE, record))
        keys.fault = null
        assertIs<DeviceSeal.Opened.Ok>(seal.open(DeviceSeal.THROTTLE, record))
    }

    @Test
    fun `a password of digits only meets the PIN floor, and a sequence or a common password is refused`() {
        assertNotNull(LockRules.check(LockKind.PASSWORD, "12345678", forKeys = true))
        assertEquals(LockError.PIN_TOO_SHORT_FOR_KEYS, LockRules.check(LockKind.PASSWORD, "48291507", forKeys = true))
        assertNull(LockRules.check(LockKind.PASSWORD, "48291507", forKeys = false))
        assertNull(LockRules.check(LockKind.PASSWORD, "4829150731", forKeys = true))
        assertEquals(LockError.PASSWORD_SEQUENCE, LockRules.check(LockKind.PASSWORD, "abcdefgh"))
        assertEquals(LockError.PASSWORD_COMMON, LockRules.check(LockKind.PASSWORD, "password"))
        assertNull(LockRules.check(LockKind.PASSWORD, "tulip harbour 7 lantern", forKeys = true))
    }

    @Test
    fun `digits of another script count as digits for the keys floor`() {
        val arabicIndic = "\u0664\u0668\u0662\u0669\u0661\u0665\u0660\u0667"
        val fullWidth = "\uFF14\uFF18\uFF12\uFF19\uFF11\uFF15\uFF10\uFF17"
        assertEquals(LockError.PIN_TOO_SHORT_FOR_KEYS, LockRules.check(LockKind.PASSWORD, arabicIndic, forKeys = true))
        assertEquals(LockError.PIN_TOO_SHORT_FOR_KEYS, LockRules.check(LockKind.PASSWORD, fullWidth, forKeys = true))
        assertEquals(LockError.PIN_TOO_SHORT_FOR_KEYS, LockRules.check(LockKind.PASSWORD, "48291507" , forKeys = true))
        assertNull(LockRules.check(LockKind.PASSWORD, arabicIndic + "31", forKeys = true))
        assertEquals(LockError.PIN_NOT_DIGITS, LockRules.check(LockKind.PIN, arabicIndic + "31"))
    }
}
