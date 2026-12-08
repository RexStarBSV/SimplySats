// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * The strings of the standard watch-only paper sheet: two QR payloads (the account xpub and the first receive
 * address, each exactly the string with no prefix, URI or newline) and the printed lines. Never the words, the
 * seed, a passphrase or any private key. The account xprv has its own opt-in payload.
 */
class WatchOnlySheet(
    val xpubPayload: String,
    val addressPayload: String,
    val pathLine: String,
    val wordCount: String,
    val passphraseUsed: String,
) {
    /** Every string the standard sheet shows or encodes. */
    fun strings(): List<String> = listOf(xpubPayload, addressPayload, pathLine, wordCount, passphraseUsed)

    companion object {
        fun standard(account: Bip32, wordCount: Int, passphraseUsed: Boolean): WatchOnlySheet = WatchOnlySheet(
            xpubPayload = account.xpub(),
            addressPayload = Keygen.address(account, Keygen.RECEIVE, 0),
            pathLine = Keygen.PATH_LINE,
            wordCount = wordCount.toString(),
            passphraseUsed = if (passphraseUsed) "yes" else "no",
        )

        /** The opt-in payload that prints the account private key. */
        fun optInXprv(account: Bip32): String = account.xprv()
    }
}
