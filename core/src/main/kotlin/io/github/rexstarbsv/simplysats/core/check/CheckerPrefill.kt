// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.check

/** A kind and the public text under it, to open the Inkan Checker with. The text is typed as text, never as binary. */
class CheckerPrefill(val kind: String, val data: String) {
    override fun toString(): String = "CheckerPrefill(kind=$kind)"
}
