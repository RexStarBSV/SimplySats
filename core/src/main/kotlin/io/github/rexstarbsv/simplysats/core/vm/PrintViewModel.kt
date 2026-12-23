// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.OpenedSecrets
import io.github.rexstarbsv.simplysats.core.data.SecretOutcome
import io.github.rexstarbsv.simplysats.core.data.current
import io.github.rexstarbsv.simplysats.core.model.AddressEntry
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.print.Paper
import io.github.rexstarbsv.simplysats.core.print.PageMarks
import io.github.rexstarbsv.simplysats.core.print.PdfNames
import io.github.rexstarbsv.simplysats.core.print.PrintDocument
import io.github.rexstarbsv.simplysats.core.print.PrintIds
import io.github.rexstarbsv.simplysats.core.print.PrintSheets
import io.github.rexstarbsv.simplysats.core.print.PrintStamp
import io.github.rexstarbsv.simplysats.core.print.SecretInput
import io.github.rexstarbsv.simplysats.core.print.SheetInput
import io.github.rexstarbsv.simplysats.core.print.SheetTexts
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset

enum class PrintPhase { MENU, CONFIRM, PASSWORD, PDF_NOTICE, PRINTING, DONE }

enum class PrintError { PHRASE, PASSWORD_WRONG, PASSPHRASE_WRONG, PASSPHRASE_EMPTY, THROTTLED, NO_PASSWORD, NOT_AVAILABLE, STORAGE }

data class PrintState(
    val phase: PrintPhase = PrintPhase.MENU,
    val error: PrintError? = null,
    val waitSeconds: Int = 0,
)

/**
 * The standard sheet prints with no gate: it holds nothing secret. The opt-in sheet is off by default and each print
 * walks CONFIRM (typed phrase after the warning), PASSWORD (the typed PIN or password, and the 25th word if the wallet
 * has one; never the fingerprint), PDF_NOTICE, PRINTING, DONE. The words and the account key come from the vault only at
 * PASSWORD, are held here for this one print (the system may ask for the pages again, for another paper size), and are
 * dropped when the job ends, is cancelled, or the screen goes. A watch-only wallet never gets here.
 */
class PrintViewModel(
    private val s: Services,
    /** Fresh random bytes for a Print ID. */
    private val random: (Int) -> ByteArray = { n -> ByteArray(n).also { secureRandom.nextBytes(it) } },
    /** The texts of the sheets, read each time a page is built so a changed language is used. */
    private val texts: () -> SheetTexts = { SheetTexts.ENGLISH },
) : Store<PrintState>(PrintState()), Wipeable {
    val wallet: WalletInfo get() = s.wallets.current()!!

    @Volatile private var held: OpenedSecrets? = null

    /** Counts resets, so an unlock still running when the app let go of everything does not bring the secrets back. */
    @Volatile private var resets = 0
    private var secretStamp: PrintStamp? = null

    /** The wallet the secret print began with. Every later step uses this one, even if the current wallet changes meanwhile. */
    private var secretWallet: WalletInfo? = null

    val lockKind get() = s.lock.kind

    val canPrintSecret: Boolean get() = wallet.holdsWords && s.secrets.available(wallet.id)

    /** The wallet has a 25th word, which is not stored: it is typed again to print the key. */
    val needsPassphrase: Boolean get() = (secretWallet ?: wallet).hasPassphrase

    /** A new Print ID, for one print job: its time is the clock now and its random bytes are fresh. Nothing is stored. */
    private fun newStamp(w: WalletInfo = wallet): PrintStamp {
        return PrintStamp.create(PrintStamp.forWallet(w.seal, w.hasPassphrase), s.clock(), random(PrintIds.RANDOM_BYTES))
    }

    /** The receive card prints no wallet seal and goes to payers, so its marks carry no link to the wallet. */
    private fun newReceiveStamp(): PrintStamp = PrintStamp.create(null, s.clock(), random(PrintIds.RANDOM_BYTES))

    /** The standard sheet with every page marked by [stamp]. A caller that builds it again for another paper size passes the same stamp. */
    fun standardDocument(paper: Paper, stamp: PrintStamp = newStamp()): PrintDocument? {
        val input = sheetInput() ?: return null
        return PageMarks.stamped(PrintSheets.standard(input, paper, watchOnly = wallet.watchOnly, t = texts()), stamp, texts())
    }

    /** One print job of the standard sheet: the system may ask for the pages again, and every call of the result has the same Print ID. */
    fun standardJob(): (Paper) -> PrintDocument {
        val stamp = newStamp()
        return { paper -> standardDocument(paper, stamp)!! }
    }

    fun receiveDocument(entry: AddressEntry, paper: Paper, stamp: PrintStamp = newReceiveStamp()): PrintDocument =
        PageMarks.stamped(PrintDocument(listOf(PrintSheets.receiveCard(entry.address, entry.seal, paper, texts()))), stamp, texts())

    /** One print job of one receive card. */
    fun receiveJob(entry: AddressEntry): (Paper) -> PrintDocument {
        val stamp = newReceiveStamp()
        return { paper -> receiveDocument(entry, paper, stamp) }
    }

    /** Save as PDF for the standard sheet: the same pages as the printed sheet, no gate, nothing secret in them. */
    fun standardPdfSaver(defaultPaper: Paper): PdfSaveViewModel {
        val name = wallet.title
        return PdfSaveViewModel(s.clock, { PdfNames.sheet(name, it) }, { paper -> standardDocument(paper) }, defaultPaper)
    }

    /** Save as PDF for one receive card. */
    fun receivePdfSaver(entry: AddressEntry, defaultPaper: Paper): PdfSaveViewModel {
        val name = wallet.title
        return PdfSaveViewModel(s.clock, { PdfNames.sheet(name, it) }, { paper -> receiveDocument(entry, paper) }, defaultPaper)
    }

    fun beginSecret() {
        if (!canPrintSecret) return fail(PrintError.NOT_AVAILABLE)
        secretWallet = wallet
        state = PrintState(PrintPhase.CONFIRM)
    }

    fun confirm(typed: String) {
        if (state.phase != PrintPhase.CONFIRM) return
        if (typed.trim() != CONFIRM_PHRASE) return update { it.copy(error = PrintError.PHRASE) }
        if (!s.lock.isSet) return fail(PrintError.NO_PASSWORD)
        state = PrintState(PrintPhase.PASSWORD)
    }

    fun unlock(password: String, passphrase: String = "") {
        if (state.phase != PrintPhase.PASSWORD) return
        val w = secretWallet ?: wallet
        if (w.hasPassphrase && passphrase.isEmpty()) return update { it.copy(error = PrintError.PASSPHRASE_EMPTY) }
        val before = resets
        when (val r = s.secrets.open(w.id, password, if (w.hasPassphrase) passphrase else "")) {
            is SecretOutcome.Opened -> {
                if (resets != before) return r.secrets.wipe()
                held?.wipe()
                held = r.secrets.also { if (w.hasPassphrase) it.dropXprv() }
                state = PrintState(PrintPhase.PDF_NOTICE)
            }
            SecretOutcome.Wrong -> update { it.copy(error = PrintError.PASSWORD_WRONG) }
            SecretOutcome.WrongPassphrase -> update { it.copy(error = PrintError.PASSPHRASE_WRONG) }
            is SecretOutcome.Throttled -> update { it.copy(error = PrintError.THROTTLED, waitSeconds = r.waitSeconds) }
            SecretOutcome.Unavailable -> fail(PrintError.NOT_AVAILABLE)
            is SecretOutcome.CannotOpen -> update { it.copy(error = PrintError.STORAGE) }
        }
    }

    /** Called when the user has read the "do not choose Save as PDF" notice, right before the print dialog. */
    fun startPrinting(): Boolean {
        if (state.phase != PrintPhase.PDF_NOTICE) return false
        secretStamp = newStamp(secretWallet ?: wallet)
        state = PrintState(PrintPhase.PRINTING)
        return true
    }

    /** The secret page, built now from what [unlock] opened and not stored. Only while PRINTING. */
    fun secretDocument(paper: Paper): PrintDocument {
        check(state.phase == PrintPhase.PRINTING) { "the printed variant needs the confirmation and the password first" }
        val secrets = held ?: error("no secrets were opened")
        val w = secretWallet ?: wallet
        val input = sheetInput(w) ?: error("no receive address")
        val stamp = secretStamp ?: error("no print job")
        val page = PrintSheets.printed(input, SecretInput(secrets.wordList(), secrets.xprv?.takeIf { !w.hasPassphrase }?.let { String(it) }, date(s.clock())), paper, texts())
        return PageMarks.stamped(PrintDocument(listOf(page)), stamp, texts())
    }

    /** The job ended (printed, cancelled or failed). The secrets are dropped; the reminder to destroy test prints shows in DONE. */
    fun finished() {
        io.github.rexstarbsv.simplysats.core.print.QrFalseFinder.clear()
        held?.wipe()
        held = null
        secretStamp = null
        secretWallet = null
        state = if (state.phase == PrintPhase.PRINTING) PrintState(PrintPhase.DONE) else PrintState()
    }

    /** The app locked while a secret print was open: nothing is held, but the reminder to destroy the test prints still shows. */
    fun showReminder() {
        io.github.rexstarbsv.simplysats.core.print.QrFalseFinder.clear()
        held?.wipe()
        held = null
        secretStamp = null
        secretWallet = null
        state = PrintState(PrintPhase.DONE)
    }

    /** The app left the screen: the opened secrets are zeroed at once. */
    override fun wipe() = reset()

    fun reset() {
        resets++
        io.github.rexstarbsv.simplysats.core.print.QrFalseFinder.clear()
        held?.wipe()
        held = null
        secretStamp = null
        secretWallet = null
        state = PrintState()
    }

    private fun fail(e: PrintError) = update { it.copy(error = e) }

    private fun waitingFor(id: String) = s.addresses.gap(id).let { it.waiting || it.scanWait }

    /** The receive card is missing because the restore check of this wallet has not completed (not because of a sweep). */
    val receiveScanHeld: Boolean get() = s.addresses.gap(wallet.id).scanWait

    /** No receive address is given out now, so the sheet is made without its receive card: the screen says why. */
    val receiveWaiting: Boolean get() = waitingFor(wallet.id) && s.addresses.receiveAddress(wallet.id) == null

    private fun sheetInput(w: WalletInfo = wallet): SheetInput? {
        val receive = s.addresses.receiveAddress(w.id)
        if (receive == null && !waitingFor(w.id)) return null
        return SheetInput(
            walletName = w.title,
            wordCount = w.wordCount,
            passphraseUsed = w.hasPassphrase,
            created = w.createdMillis?.let { date(it) },
            xpub = s.addresses.xpub(w.id),
            receiveAddress = receive?.address,
            walletSeal = w.seal,
            addressSeal = receive?.seal,
        )
    }

    companion object {
        private val secureRandom = SecureRandom()
        const val CONFIRM_PHRASE = "PRINT SECRET"

        fun date(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate().toString()
    }
}
