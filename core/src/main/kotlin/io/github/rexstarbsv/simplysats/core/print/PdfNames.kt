// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.print

/** File names of the sheets as PDFs. The wallet name is the user's, so what a file system or a shell would trip on is replaced. */
object PdfNames {
    private const val MAX_NAME = 60

    fun safe(name: String): String {
        val cleaned = name.map { if (it.isISOControl() || it in "/\\:*?\"<>|") '-' else it }.joinToString("").trim().trim('.')
        return cleaned.take(MAX_NAME).trim().ifEmpty { "wallet" }
    }

    /** `simplysats-sheet-<wallet name>-YYYY-MM-DD.pdf`, the standard sheet (no words). */
    fun sheet(walletName: String, date: String): String = "simplysats-sheet-${safe(walletName)}-$date.pdf"

    /** The words sheet kept inside the encrypted backup only. */
    fun words(walletName: String, date: String): String = "simplysats-words-${safe(walletName)}-$date.pdf"
}
