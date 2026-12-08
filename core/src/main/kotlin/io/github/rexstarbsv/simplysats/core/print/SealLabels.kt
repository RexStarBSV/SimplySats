// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

import inkan.Inkan
import inkan.SealV3

/**
 * The small muted line printed beside every seal picture: what kind of seal it is, how many cells it draws with, what it was
 * computed from, and where in the app to recreate it. English in every language, like the page mark, so a page reads the same
 * anywhere. The kinds and cell counts come from the code that makes the seals, so the words cannot drift from them.
 */
object SealLabels {
    const val VERSION = "v3"
    const val SIZE = 6.5
    private const val CHECKER = "More > Inkan Checker"

    private fun head(what: String, kind: String): String =
        "$what seal: Inkan $VERSION, kind $kind, ${SealV3.resolveKind(kind).first} cells."

    /** The wallet seal's data is the public account key, which the sheet does not print as hex: the app shows it on the seal. */
    val WALLET: String = "${head("Wallet", Inkan.KIND_ACCOUNT)} Data: account public key, 66 hex (tap the seal in the app to see it). $CHECKER."

    val ADDRESS: String = "${head("Address", Inkan.KIND_ADDRESS)} Data: the address printed here. $CHECKER."

    val PAGE: String =
        "${head("Page", PageSeals.KIND)} Data ID|n|m|ref (ref: wallet code without ik1, or ${PageSeals.NO_REF}). $CHECKER > Sheet page."
}
