// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.lock

import io.github.rexstarbsv.simplysats.core.backup.BackupPassword

enum class LockKind(val id: String) {
    PIN("pin"), PASSWORD("password");

    companion object {
        fun fromId(id: String?): LockKind? = values().firstOrNull { it.id == id }
    }
}

enum class LockError { PIN_TOO_SHORT, PIN_NOT_DIGITS, PASSWORD_TOO_SHORT, TOO_LONG, PIN_TOO_SHORT_FOR_KEYS, PASSWORD_COMMON, PASSWORD_SEQUENCE, PIN_COMMON, PIN_SEQUENCE, STORAGE_FAILED }

/**
 * The one place the app lock's floors are written. Every creation and change path asks here.
 *
 * A lock that only guards watch-only wallets (levels 2 and 3, which hold no key) takes a PIN of 6 digits or a
 * password of 8 characters. A lock that guards keys on the phone (level 1) takes a password of 8 characters or a
 * PIN of 10 digits: a 6-digit PIN is 10^6 guesses, which falls in hours to anyone who can run code as the app. A password
 * made of digits only meets the PIN floor, and a password that is a sequence or a common one is refused.
 */
object LockRules {
    const val MIN_PIN_DIGITS = 6
    const val MIN_PIN_DIGITS_FOR_KEYS = 10
    const val MIN_PASSWORD_CHARS = 8
    const val MAX_CHARS = 128

    /** [forKeys]: the lock guards, or is about to guard, a level 1 wallet. */
    fun check(kind: LockKind, secret: String, forKeys: Boolean = false): LockError? {
        if (secret.codePointCount(0, secret.length) > MAX_CHARS) return LockError.TOO_LONG
        return when (kind) {
            LockKind.PIN -> when {
                !secret.all { it in '0'..'9' } -> LockError.PIN_NOT_DIGITS
                // The keys floor is tested FIRST when it applies. The other way round, a 5-digit PIN on
                // a level 1 wallet was answered "use at least 6 digits", contradicting the body text on
                // the same screen saying 10, and 6 digits then drew the real refusal: two presses to
                // learn one number (C10).
                forKeys && secret.length < MIN_PIN_DIGITS_FOR_KEYS -> LockError.PIN_TOO_SHORT_FOR_KEYS
                secret.length < MIN_PIN_DIGITS -> LockError.PIN_TOO_SHORT
                BackupPassword.isSequence(secret) -> LockError.PIN_SEQUENCE
                BackupPassword.isCommon(secret) -> LockError.PIN_COMMON
                else -> null
            }
            LockKind.PASSWORD -> when {
                secret.codePointCount(0, secret.length) < MIN_PASSWORD_CHARS -> LockError.PASSWORD_TOO_SHORT
                forKeys && onlyDigits(secret) && secret.codePointCount(0, secret.length) < MIN_PIN_DIGITS_FOR_KEYS -> LockError.PIN_TOO_SHORT_FOR_KEYS
                BackupPassword.isSequence(secret) -> LockError.PASSWORD_SEQUENCE
                BackupPassword.isCommon(secret) -> LockError.PASSWORD_COMMON
                else -> null
            }
        }
    }

    /** Digits of any script count (Arabic-Indic, full-width), so they cannot slip under the digit-only floor. */
    private fun onlyDigits(secret: String): Boolean = secret.codePoints().allMatch { Character.isDigit(it) }

    /** Whether a lock of this kind and secret is strong enough to guard a level 1 wallet. */
    fun meetsKeysFloor(kind: LockKind, secret: String): Boolean = check(kind, secret, forKeys = true) == null
}
