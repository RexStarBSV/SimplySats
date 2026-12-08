// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.backup

import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.WatchOnlySheet
import io.github.rexstarbsv.simplysats.core.print.EncryptedBackupOnly
import io.github.rexstarbsv.simplysats.core.print.Paper
import io.github.rexstarbsv.simplysats.core.print.PdfNames
import io.github.rexstarbsv.simplysats.core.print.PdfWriter
import io.github.rexstarbsv.simplysats.core.print.PrintDocument
import io.github.rexstarbsv.simplysats.core.print.PrintSheets
import io.github.rexstarbsv.simplysats.core.print.SecretInput
import io.github.rexstarbsv.simplysats.core.print.SheetTexts

/**
 * The sheets that ride inside a backup file as PDFs. Every wallet gets its standard sheet (no words). A wallet that has words and a
 * 25th word gets only the front page: no card, no receive card, no xpub, address or seal. The words sheet is made
 * only when [includeWords] is set and only for a wallet with words; it is the one place a secret page becomes a PDF, and
 * its bytes go straight into the payload that is encrypted.
 */
object BackupSheets {
    @OptIn(EncryptedBackupOnly::class)
    fun attachments(
        wallets: List<Collected>,
        includeWords: Boolean,
        paper: Paper,
        date: String,
        texts: SheetTexts = SheetTexts.ENGLISH,
    ): List<BackupAttachment> {
        val out = ArrayList<BackupAttachment>()
        val used = HashSet<String>()
        fun unique(name: String): String {
            var n = name
            var k = 2
            while (!used.add(n)) n = name.removeSuffix(".pdf") + "-" + k++ + ".pdf"
            return n
        }
        wallets.forEachIndexed { i, c ->
            val w = c.wallet
            val watch = w.kind == BackupKind.WATCH
            val doc = if (w.hasPassphrase && !watch) {
                // words and an xpub, an address or a seal in one file would let whoever opens it test 25th-word guesses offline
                PrintDocument(listOf(PrintSheets.front(c.sheet, paper, texts)))
            } else {
                PrintSheets.standard(c.sheet, paper, watchOnly = watch, t = texts)
            }
            val standard = PdfWriter.write(doc)
            out += BackupAttachment(i, unique(PdfNames.sheet(w.name, date)), BackupFormat.PDF_TYPE, AttachmentKind.STANDARD, standard)
            if (includeWords && !watch) {
                val words = String(requireNotNull(w.words)).split(' ')
                val xprv = if (w.hasPassphrase) null else WatchOnlySheet.optInXprv(Keygen.account(words.joinToString(" "), ""))
                val doc = PrintDocument(listOf(PrintSheets.printed(c.sheet, SecretInput(words, xprv, date), paper, texts)))
                out += BackupAttachment(i, unique(PdfNames.words(w.name, date)), BackupFormat.PDF_TYPE, AttachmentKind.WORDS, PdfWriter.writeForEncryptedBackup(doc))
            }
        }
        return out
    }
}
