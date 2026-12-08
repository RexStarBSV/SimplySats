// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * Does this device hold a sealed seed? Answered WITHOUT opening anything, and fail-closed.
 *
 * WHY THIS EXISTS
 * ---------------
 * `Vault.hasSeed()` used to be `stateFile.exists()` against the single literal name
 * `seed_state.json`, and it is the ONLY guard on `createSeed()` and `importSeed()`. Two ways that
 * answered "no seed" on a device that has one:
 *
 *  1. A newer build renames or restructures the file. An older build then sees nothing, routes to
 *     first-run, and `check(!hasSeed())` passes.
 *  2. The file is present but corrupt. `readState()` threw on launch (no try/catch), which was its
 *     own bug; catching that throw and returning null would have converted a crash into the same
 *     fail-open.
 *
 * Both are fail-OPEN: the app concludes "blank device" and is then willing to write a seed over the
 * one that is actually there. The recovery phrase is the single irreplaceable thing on this device,
 * so the answer has to err the other way. Anything that looks like a seed file counts as a seed,
 * even if this build cannot read it.
 *
 * This object is deliberately PURE -- it takes file NAMES, never a `File` or a `Context` -- so it
 * lives in the core module with the rest of the tested logic and needs no Android to exercise. The
 * Android shell does the `listFiles()` and passes the names in.
 */
object SeedPresence {

    /** The name this build writes. */
    const val PRIMARY = "seed_state.json"

    /** The suffix `persist()` writes to before its atomic rename. */
    const val TEMP_SUFFIX = ".tmp"

    /**
     * What the names in the data directory say about this device.
     *
     * [ABSENT] is the only verdict that permits creating or importing a seed, and the only one that
     * permits discarding one.
     */
    enum class Verdict {
        /** Nothing seed-shaped is present. A genuinely blank device; first-run may proceed. */
        ABSENT,

        /** The primary file is present and this build can read it. Normal operation. */
        READABLE,

        /**
         * Something seed-shaped is here that this build cannot use: the primary is missing but a
         * differently-named candidate exists, or the primary is present and will not parse, or it
         * parses but declares a format version from the future.
         *
         * Treated as PRESENT throughout. Do not create, do not import, do not discard.
         */
        PRESENT_BUT_UNREADABLE,
    }

    /**
     * Would a file with this name hold a sealed seed, in this format or a plausible future one?
     *
     * Matched on a `seed` prefix and a `.json` suffix rather than on an exact name, because the
     * hazard being defended against is precisely a name this build has never heard of. Kept narrow
     * on purpose: the data directory is shared with Tor's own state, so a broad "any file" test
     * would report a seed on every device that has ever opened a circuit.
     *
     * The `.json` suffix test also excludes `seed_state.json.tmp`. That exclusion is deliberate. A
     * stranded temp file is not a seed, and counting it would make `hasSeed()` true while the
     * primary is absent, which routes the app into a step that then throws for want of a seed it was
     * told existed.
     */
    fun looksLikeSeedFile(name: String): Boolean =
        name.startsWith("seed") && name.endsWith(".json") && !name.endsWith(TEMP_SUFFIX)

    /** Every seed-shaped name among [names], sorted for a stable diagnostic. */
    fun candidates(names: Iterable<String>): List<String> =
        names.filter { looksLikeSeedFile(it) }.sorted()

    /**
     * Classify the device.
     *
     * @param names every file name in the app's data directory.
     * @param primaryIsUsable whether the primary file could be read AND its declared format version
     *   is one this build understands. Pass `null` when the primary is not present at all; the
     *   caller must not invent an answer.
     */
    fun classify(names: Iterable<String>, primaryIsUsable: Boolean?): Verdict {
        val found = candidates(names)
        val hasPrimary = found.contains(PRIMARY)
        if (!hasPrimary) {
            // No primary. Any other seed-shaped name means a build we are not is managing this
            // device's seed, and we must keep our hands off it.
            return if (found.isEmpty()) Verdict.ABSENT else Verdict.PRESENT_BUT_UNREADABLE
        }
        return when (primaryIsUsable) {
            true -> Verdict.READABLE
            // Present and unusable: corrupt, or from the future. Same answer either way, because
            // the only decision that hangs on it is "may we write over this", and the answer is no.
            false -> Verdict.PRESENT_BUT_UNREADABLE
            // The caller said the primary is not present while the names say it is. Contradictory
            // input; fail closed rather than guess.
            null -> Verdict.PRESENT_BUT_UNREADABLE
        }
    }

    /** True unless the device is demonstrably blank. The fail-closed question `hasSeed()` asks. */
    fun seedIsPresent(names: Iterable<String>, primaryIsUsable: Boolean?): Boolean =
        classify(names, primaryIsUsable) != Verdict.ABSENT
}
