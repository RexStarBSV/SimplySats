// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.lock

import io.github.rexstarbsv.simplysats.core.backup.BackupPassword

enum class LockKind(val id: String) {
    PIN("pin"), PASSWORD("password");

    companion object {
        fun fromId(id: String?): LockKind? = values().firstOrNull { it.id == id }
    }
}

enum class LockError { PIN_TOO_SHORT, PIN_NOT_DIGITS, PASSWORD_TOO_SHORT, PASSWORD_DIGITS_TOO_SHORT, TOO_LONG, PASSWORD_COMMON, PASSWORD_SEQUENCE, PIN_COMMON, PIN_SEQUENCE, STORAGE_FAILED }

/**
 * The one place the app lock's floor is written. Every creation, change and unlock path asks here.
 *
 * One rule for every wallet, watch-only included: a PIN of 10 digits or a password of 8 characters. A short PIN is
 * few guesses, which fall in hours to anyone who can run code as the app. A password made of digits only meets the
 * PIN floor, and a password that is a sequence or a common one is refused.
 */
object LockRules {
    const val MIN_PIN_DIGITS = 10
    const val MIN_PASSWORD_CHARS = 8
    const val MAX_CHARS = 128

    fun check(kind: LockKind, secret: String): LockError? {
        if (secret.codePointCount(0, secret.length) > MAX_CHARS) return LockError.TOO_LONG
        return when (kind) {
            LockKind.PIN -> when {
                !secret.all { it in '0'..'9' } -> LockError.PIN_NOT_DIGITS
                secret.length < MIN_PIN_DIGITS -> LockError.PIN_TOO_SHORT
                BackupPassword.isSequence(secret) -> LockError.PIN_SEQUENCE
                BackupPassword.isCommon(secret) -> LockError.PIN_COMMON
                else -> null
            }
            LockKind.PASSWORD -> when {
                secret.codePointCount(0, secret.length) < MIN_PASSWORD_CHARS -> LockError.PASSWORD_TOO_SHORT
                onlyDigits(secret) && secret.codePointCount(0, secret.length) < MIN_PIN_DIGITS -> LockError.PASSWORD_DIGITS_TOO_SHORT
                BackupPassword.isSequence(secret) -> LockError.PASSWORD_SEQUENCE
                BackupPassword.isCommon(secret) -> LockError.PASSWORD_COMMON
                else -> null
            }
        }
    }

    /** Digits of any script count (Arabic-Indic, full-width), so they cannot slip under the digit-only floor. */
    private fun onlyDigits(secret: String): Boolean = secret.codePoints().allMatch { Character.isDigit(it) }

    /** Whether a lock of this kind and secret meets the rule. A lock set by an older version may not. */
    fun meets(kind: LockKind, secret: String): Boolean = check(kind, secret) == null
}
