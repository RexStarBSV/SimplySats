// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.data

import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.signer.KeyCheckProof
import io.github.rexstarbsv.simplysats.core.signer.SignerEnrolment

/** One change of a saved wallet's cold level. The words never change, so the xpub and every address stay the same. */
sealed interface LevelChange {
    /** Level 1 to 2: the typed words go through the re-entry gate, then the stored words and seed are deleted. */
    class ToTwo(val words: List<String>, val passphrase: String?) : LevelChange {
        override fun toString(): String = "LevelChange.ToTwo(hidden)"
    }

    /** Level 2 or 3 to 1 (Android 11 and newer): the typed words are stored under the lock. */
    class ToOne(val words: List<String>, val passphrase: String?) : LevelChange {
        override fun toString(): String = "LevelChange.ToOne(hidden)"
    }

    /**
     * Level 3 to 2: the phone holds only the xpub already. [wordCount] and [usesPassphrase] are what a paper spend asks for.
     * A wallet with no enrolled signer also carries the typed [words]: they must give the stored xpub.
     */
    class SignerToTwo(val wordCount: Int, val usesPassphrase: Boolean, val words: List<String>? = null, val passphrase: String? = null) : LevelChange {
        override fun toString(): String = "LevelChange.SignerToTwo(hidden)"
    }

    /**
     * Level 1 or 2 to 3 with the same words: the signer was paired and its xpub must be this wallet's. [proof] is the key
     * check of the pairing; the vault verifies it before it lets a level 1 seed go.
     */
    class ToSigner(val xpub: String, val signer: SignerEnrolment, val proof: KeyCheckProof) : LevelChange {
        override fun toString(): String = "LevelChange.ToSigner(hidden)"
    }
}

sealed interface LevelChangeResult {
    data class Done(val wallet: WalletInfo) : LevelChangeResult
    data object WrongWords : LevelChangeResult
    data object NotThisLevel : LevelChangeResult
    data object NeedsNewerAndroid : LevelChangeResult
    data object LockTooWeak : LevelChangeResult
    data object WrongSecret : LevelChangeResult
    data class Throttled(val waitSeconds: Int) : LevelChangeResult
    data object WrongXpub : LevelChangeResult

    /** The key check does not prove that the signer holds this wallet's words. */
    data object NotProven : LevelChangeResult

    /** The stored words could not be proven gone: the level did not change. */
    data object DeletionNotVerified : LevelChangeResult
    data class CannotOpen(val problem: StorageProblem) : LevelChangeResult
    data object Failed : LevelChangeResult
}
