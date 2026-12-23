// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

/** A screen's view model that is in the middle of a send, a broadcast or a file write: the idle lock waits for it to finish. */
interface Busy {
    val busy: Boolean
}
