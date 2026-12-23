// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.data.StorageProblem
import io.github.rexstarbsv.simplysats.core.lock.LockError
import javax.crypto.SecretKey

/** The files the vault keeps, by path with `/` between names. The Android side writes under `filesDir`. */
interface VaultFiles {
    fun read(path: String): ByteArray?

    /** Whether a plain file is there, without reading it. */
    fun exists(path: String): Boolean = read(path) != null

    /** True only when the path is proven not to be there; false when it is there or when that cannot be told (an I/O fault). */
    fun provenAbsent(path: String): Boolean = !exists(path)

    /** Names of every plain file in [dir], stranded temp copies included; null when the folder cannot be listed. */
    fun allNames(dir: String): List<String>? = names(dir)

    /** Durable and whole or not at all: a temp file, synced, then renamed over the old one. */
    fun write(path: String, bytes: ByteArray)

    /** Names of the plain files directly inside [dir]. */
    fun names(dir: String): List<String>

    /** Names of the folders directly inside [dir]. */
    fun dirs(dir: String): List<String>

    /** Overwrites what it can, then removes [dir] and everything in it. */
    fun deleteTree(dir: String)

    /** Overwrites what it can, then removes the one file [path]. A file that is not there is not an error. */
    fun deleteFile(path: String)
}

/**
 * The hardware keys, by alias. They need no screen lock and no fingerprint and never leave the secure hardware.
 * AES-256-GCM keys wrap the wallets' files; one HMAC-SHA256 key binds every guess of the lock to this phone.
 * A call may throw when the Keystore itself fails; the vault tells a lost key (permanent) from a fault (try again).
 */
interface VaultKeys {
    fun get(alias: String): SecretKey?
    fun create(alias: String): SecretKey
    fun delete(alias: String)

    /** Whether a key (of either kind) exists under [alias]. */
    fun has(alias: String): Boolean

    /** A new non-exportable HMAC-SHA256 key. */
    fun createMac(alias: String)

    /** HMAC-SHA256 of [data] under the key [alias], computed by the secure hardware. Throws [KeyAbsent] when the key does not exist. */
    fun mac(alias: String, data: ByteArray): ByteArray
}

/** The key under an alias is not in the Keystore. The one failure of a key call that is always permanent; every other fault may pass. */
class KeyAbsent(message: String) : java.security.GeneralSecurityException(message)

enum class Refusal {
    /** The phone already holds [WalletLimit.MAX] wallets: nothing is added. Never given for a change to a wallet that exists. */
    WALLET_LIMIT,
    NEEDS_NEWER_ANDROID,
    NO_LOCK,
    LOCK_EXISTS,
    NOT_FOUND,
    NOT_LEVEL_ONE,
    SEED_UNREADABLE,
    WRONG_25TH_WORD,
    BAD_WORDS,
    BAD_XPUB,
    BAD_NAME,
    DUPLICATE,
    /** A Keystore key is gone or can no longer be used. Permanent: only the recovery words bring the wallets back. */
    KEY_UNAVAILABLE,

    /** A stored file does not read or does not check. Permanent, as above. */
    DAMAGED,

    /** A stored file was written by a newer version of the app. Updating the app opens it. */
    NEWER_FORMAT,

    /** The Keystore failed for now. Nothing is lost; try again. */
    KEYSTORE_BUSY,

    /** A level 1 wallet needs a stronger lock than the one set. */
    LOCK_TOO_WEAK_FOR_KEYS,

    /** Changing the level: the typed words (or 25th word) do not give this wallet's account key. */
    WORDS_DO_NOT_MATCH,

    /** Changing the level: the wallet is not at a level this change starts from. */
    NOT_THIS_LEVEL,

    /** Changing the level: the offline signer was paired with another wallet's xpub. */
    WRONG_XPUB,

    /** Level 1 to 2 or 3: the stored words and seed could not be proven gone, so the level did not change. */
    DELETION_NOT_VERIFIED,

    /** Erase of an unreadable vault was asked for, but the vault reads fine. */
    NOT_DAMAGED,

    /** Pairing to a signer: the key check does not prove that the signer holds this wallet's words. */
    SIGNER_NOT_PROVEN,

    /** Changing the level: the word count is not 12, 15, 18, 21 or 24. */
    BAD_WORD_COUNT,
}

/** The answer for a refusal that means the stored data cannot be opened, or null when it is some other refusal. */
fun Refusal.storageProblem(): StorageProblem? = when (this) {
    Refusal.KEY_UNAVAILABLE, Refusal.DAMAGED, Refusal.SEED_UNREADABLE -> StorageProblem.LOST
    Refusal.NEWER_FORMAT -> StorageProblem.NEWER_VERSION
    Refusal.KEYSTORE_BUSY -> StorageProblem.BUSY
    else -> null
}

sealed interface VaultOutcome<out T> {
    data class Done<T>(val value: T) : VaultOutcome<T> {
        override fun toString(): String = "VaultOutcome.Done"
    }
    data object WrongSecret : VaultOutcome<Nothing>
    data class Throttled(val waitSeconds: Int) : VaultOutcome<Nothing>
    data class Invalid(val error: LockError) : VaultOutcome<Nothing>
    data class Refused(val reason: Refusal) : VaultOutcome<Nothing>
}
