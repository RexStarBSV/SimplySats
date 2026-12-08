// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * The version stamp in the phone's own JSON files, and its reader.
 *
 * A stamp that nothing reads is decoration: anyone reasoning "the format is versioned, so a change
 * is safe" would be reasoning from a field with no reader. This is the reader: a file stamped beyond
 * what this build understands is REFUSED rather than opened and half-understood, because writing
 * to a shape you cannot read is how data is lost.
 *
 * Pure by design -- it takes an already-extracted integer, never a file -- so it is testable in
 * the core module without Android.
 */
object StoredFormat {

    /** The version this build writes, and the highest it will read. */
    const val CURRENT_VERSION = 1

    enum class Verdict {
        /** This build understands the file. */
        USABLE,

        /**
         * Written by a NEWER build. The file is intact and its owner can read it; this build
         * cannot, and must not write to it. Recoverable by updating the app.
         */
        FROM_THE_FUTURE,

        /**
         * No usable version could be determined: the field was absent, or not an integer, or the
         * surrounding JSON did not parse.
         *
         * Every file this app has ever written carries the stamp (it was present in the commit that
         * introduced each store), so an absent stamp means a file this app did not write. Fail
         * closed: unreadable, not "probably fine".
         */
        UNREADABLE,
    }

    /**
     * @param declaredVersion the `"v"` field as an integer, or `null` when it was absent, was not a
     *   number, or the file did not parse at all.
     */
    fun classify(declaredVersion: Int?): Verdict = classify(declaredVersion, CURRENT_VERSION)

    /**
     * The same for one format with its own highest version [highest]. Each file format has its own number, so
     * raising one never makes another file accept a version nobody defined.
     */
    fun classify(declaredVersion: Int?, highest: Int): Verdict = when {
        declaredVersion == null -> Verdict.UNREADABLE
        // A zero or negative stamp is not an older format, it is a malformed one: version numbering
        // starts at 1 and no build has ever written anything else.
        declaredVersion < 1 -> Verdict.UNREADABLE
        declaredVersion > highest -> Verdict.FROM_THE_FUTURE
        else -> Verdict.USABLE
    }

    /** Whether this build may READ the file. */
    fun isUsable(declaredVersion: Int?): Boolean = classify(declaredVersion) == Verdict.USABLE

    /**
     * A sentence for the user, or null when there is nothing to say.
     *
     * Deliberately does not promise an export or a read-only mode. The phone has neither, and the
     * one remedy that always works is the recovery phrase.
     */
    fun explain(declaredVersion: Int?): String? = when (classify(declaredVersion)) {
        Verdict.USABLE -> null
        Verdict.FROM_THE_FUTURE -> "This wallet's data was written by a newer version of SimplySats " +
            "(format $declaredVersion; this version supports $CURRENT_VERSION). Update the app to " +
            "open it. Your recovery phrase can always restore the wallet."
        Verdict.UNREADABLE -> "This wallet's data could not be read. Nothing has been changed. " +
            "Your recovery phrase can always restore the wallet."
    }
}
