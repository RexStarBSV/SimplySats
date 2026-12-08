// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The phone's metadata files, sealed: what can be encrypted is.
 *
 * A metadata file (the wallet list with its xpubs, say) holds no key, but the xpubs give away every
 * balance and payment. From format 2 each file keeps its NAME (the app looks for these names) and
 * holds an envelope instead:
 *
 *     {"v": 2, "alg": "aes-256-gcm", "iv": <base64>, "ct": <base64>}
 *
 * `ct` is the format-1 contents, unchanged, sealed with AES-256-GCM under a key that never leaves
 * the hardware Keystore (the Android layer supplies it). The file's name is the associated data,
 * so one file's envelope cannot be passed off as another's. Format 1, the plain JSON, is still read,
 * once, and written back sealed.
 *
 * Pure JVM: the key is any [SecretKey], so this is tested with an ordinary one.
 */
object SealedFile {
    /** The `v` of an envelope. The sealed contents keep their own format-1 `v`, where they had one. */
    const val VERSION = 2
    const val ALGORITHM = "aes-256-gcm"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
    private const val AAD_DOMAIN = "simplysats-wallet-file-v2"

    class Sealed(val iv: ByteArray, val ct: ByteArray)

    /** What a file holds, from its shape: a JSON array (a format-1 list file) or the `v` of
     *  its top-level object, null when absent. */
    enum class Kind { PLAINTEXT, SEALED, FROM_THE_FUTURE, UNKNOWN }

    fun kindOf(isArray: Boolean, declaredVersion: Int?): Kind = when {
        isArray -> Kind.PLAINTEXT
        declaredVersion == 1 -> Kind.PLAINTEXT                      // a format-1 object file
        declaredVersion == VERSION -> Kind.SEALED
        declaredVersion != null && declaredVersion > VERSION -> Kind.FROM_THE_FUTURE
        else -> Kind.UNKNOWN                                        // no stamp, 0, negative, junk
    }

    /**
     * What a store found when it last read its file, which decides what a save may do. A failure
     * to open is PERMANENT only when the bytes failed authentication ([isPermanentOpenFailure]) or
     * are not an envelope at all; any other failure (the Keystore busy or erroring, an I/O error)
     * may clear on the next try, and a save must never write over a file it merely could not read
     * just now.
     */
    enum class FileState { ABSENT, OPENED, PLAINTEXT, UNAVAILABLE, UNREADABLE, FROM_THE_FUTURE }

    enum class WritePlan {
        WRITE,
        /** Keep the old bytes beside it (`<name>.unreadable-<millis>`), then write. */
        SET_ASIDE_THEN_WRITE,
        /** Write nothing: the file may read in a moment, or belongs to a newer build. */
        REFUSE,
    }

    fun writePlan(state: FileState): WritePlan = when (state) {
        FileState.ABSENT, FileState.OPENED, FileState.PLAINTEXT -> WritePlan.WRITE
        FileState.UNREADABLE -> WritePlan.SET_ASIDE_THEN_WRITE
        FileState.UNAVAILABLE, FileState.FROM_THE_FUTURE -> WritePlan.REFUSE
    }

    /** No account, for certain: no file, or a file read in full with nothing in it. */
    fun knownEmpty(state: FileState, accounts: Int, unparsed: Int): Boolean = when (state) {
        FileState.ABSENT -> true
        FileState.OPENED, FileState.PLAINTEXT -> accounts == 0 && unparsed == 0
        else -> false
    }

    /** The bytes will never open under this key: they failed GCM authentication. */
    fun isPermanentOpenFailure(e: Throwable): Boolean = e is javax.crypto.AEADBadTagException

    fun aad(fileName: String): ByteArray = (AAD_DOMAIN + "\u0000" + fileName).toByteArray(Charsets.UTF_8)

    /** The IV is the cipher's own: a Keystore key refuses one chosen by the caller. */
    fun seal(key: SecretKey, fileName: String, plaintext: ByteArray): Sealed {
        val cipher = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.ENCRYPT_MODE, key)
            updateAAD(aad(fileName))
        }
        val ct = cipher.doFinal(plaintext)
        return Sealed(cipher.iv, ct)
    }

    /** Throws on a wrong key, a different file's envelope, or any change to the bytes. */
    fun open(key: SecretKey, fileName: String, sealed: Sealed): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed.iv))
            updateAAD(aad(fileName))
        }
        return cipher.doFinal(sealed.ct)
    }
}
