// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.model

/**
 * What a running scan has done so far, for the line on the screen: addresses read on each chain, from the sources' own
 * answers, and the time since it started. Only ever grows within one scan.
 */
data class ScanProgress(val receive: Int = 0, val change: Int = 0, val elapsedSeconds: Int = 0) {
    val total: Int get() = receive + change

    /** The receive and change counts are shown once both chains have begun; before that only the total is meaningful. */
    val split: Boolean get() = receive > 0 && change > 0

    /** The elapsed time as the screens word it: seconds, then minutes. */
    val elapsed: Age get() = Age.of(elapsedSeconds * 1000L)

    /** This progress with a later reading folded in: no figure ever goes back. */
    fun with(receive: Int, change: Int, elapsedSeconds: Int) =
        ScanProgress(maxOf(this.receive, receive), maxOf(this.change, change), maxOf(this.elapsedSeconds, elapsedSeconds))

    val started: Boolean get() = total > 0 || elapsedSeconds > 0
}
