// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.backup.Age
import io.github.rexstarbsv.simplysats.core.backup.AgeException
import io.github.rexstarbsv.simplysats.core.backup.BackupCandidate
import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.BackupInspector
import io.github.rexstarbsv.simplysats.core.backup.BackupKind
import io.github.rexstarbsv.simplysats.core.backup.BackupPassword
import io.github.rexstarbsv.simplysats.core.backup.BackupFrozenCoin
import io.github.rexstarbsv.simplysats.core.backup.BackupPayee
import io.github.rexstarbsv.simplysats.core.backup.BackupPayload
import io.github.rexstarbsv.simplysats.core.backup.BackupTxNote
import io.github.rexstarbsv.simplysats.core.backup.BackupSheets
import io.github.rexstarbsv.simplysats.core.backup.BackupVerifier
import io.github.rexstarbsv.simplysats.core.backup.BackupWallet
import io.github.rexstarbsv.simplysats.core.backup.BackupWalletView
import io.github.rexstarbsv.simplysats.core.backup.CollectOutcome
import io.github.rexstarbsv.simplysats.core.backup.Collected
import io.github.rexstarbsv.simplysats.core.backup.DocumentAuthority
import io.github.rexstarbsv.simplysats.core.backup.ToolSaveResult
import io.github.rexstarbsv.simplysats.core.backup.Expected
import io.github.rexstarbsv.simplysats.core.backup.ExpectedAttachment
import io.github.rexstarbsv.simplysats.core.backup.FormatException
import io.github.rexstarbsv.simplysats.core.backup.OpenError
import io.github.rexstarbsv.simplysats.core.backup.PasswordProblem
import io.github.rexstarbsv.simplysats.core.backup.VerifyResult
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.print.Paper
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.model.AddressBookStore
import io.github.rexstarbsv.simplysats.core.model.BackupFreshness
import io.github.rexstarbsv.simplysats.core.model.BackupFreshnessState
import io.github.rexstarbsv.simplysats.core.model.BackupFreshnessStore
import io.github.rexstarbsv.simplysats.core.model.FrozenCoins
import io.github.rexstarbsv.simplysats.core.model.FrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.model.LastBackup
import io.github.rexstarbsv.simplysats.core.model.MemoryAddressBookStore
import io.github.rexstarbsv.simplysats.core.model.MemoryBackupFreshnessStore
import io.github.rexstarbsv.simplysats.core.model.MemoryFrozenCoinsStore
import io.github.rexstarbsv.simplysats.core.model.MemoryTxNoteStore
import io.github.rexstarbsv.simplysats.core.model.MutableFingerprint
import io.github.rexstarbsv.simplysats.core.model.TxNoteStore
import io.github.rexstarbsv.simplysats.core.print.SheetTexts

/** Held by a screen's view model so the app can zero what it holds when the app goes to the background. */
interface Wipeable {
    fun wipe()
}

/** The phases of the backup file flow in which a file is being made, written or read back. */
private val WORKING_PHASES = setOf(ExportPhase.WORKING, ExportPhase.WRITING, ExportPhase.CHECKING, ExportPhase.TOOL_WRITING)

/** The file this export would make is over the size the reader accepts; nothing has been written. */
private class FileTooLarge : Exception()

enum class ExportPhase {
    PIN, SELECT, PASSWORD, PHRASE, PHRASE_CONFIRM, WORKING, LOCATION, CLOUD_WARNING, WRITING, CHECKING,
    TOOL_LOCATION, TOOL_CLOUD_WARNING, TOOL_WRITING, DONE, FAILED,
}

enum class ExportError {
    PIN_WRONG, THROTTLED, STORAGE, NOT_AVAILABLE, NONE_SELECTED, PASSWORD_WEAK, PASSWORD_MISMATCH, PHRASE_MISMATCH,
    NOT_ENOUGH_MEMORY, WRITE_FAILED, READBACK_FAILED, MISMATCH, EXPORT_FAILED,
    /** More wallets ticked than one file holds ([BackupFormat.MAX_WALLETS]); said before the password is asked. */
    TOO_MANY_WALLETS,
    /** The made file would be over what the reader accepts ([Age.MAX_FILE_BYTES]); said before anything is written. */
    FILE_TOO_LARGE,
}

/** What became of the optional decryption tool folder. */
enum class ToolOutcome { SAVED, SKIPPED, WRITE_FAILED, MISMATCH, MISSING }

data class ExportState(
    val phase: ExportPhase = ExportPhase.PIN,
    val candidates: List<BackupCandidate> = emptyList(),
    val selected: Set<String> = emptySet(),
    val problem: PasswordProblem? = null,
    val error: ExportError? = null,
    val readError: OpenError? = null,
    val waitSeconds: Int = 0,
    /** The phrase made by the app, shown once on its own step. */
    val phrase: String = "",
    val suggestedName: String = "",
    val cloud: Boolean = false,
    /** True when a chosen wallet's frozen-coin record could not be read, so its freezes are NOT in this file: shown as a warning, the backup is still made. */
    val frozenUnread: Boolean = false,
    /** Add the printable words sheet (a PDF) to the file. Off unless ticked. */
    val includeWords: Boolean = false,
    /** The paper of the PDF sheets inside the file. */
    val paper: Paper = Paper.A4,
    /** Also write the `simplysats-decrypt` folder after the file is checked. On unless unticked. */
    val saveTool: Boolean = true,
    /** Set once the tool step is over (null when it was not asked). */
    val tool: ToolOutcome? = null,
    /** Whether the mutable user data (address book, notes, frozen coins) has changed since the last backup, for the passive indicator. */
    val freshness: BackupFreshnessState? = null,
    /** Wallets that cannot be opened now, so they are not among the candidates and not in the file. */
    val unreadable: Int = 0,
    /** Set when the file was made: it does not hold every wallet of the phone (some left unticked, or some that cannot be opened). */
    val partial: Boolean = false,
) {
    /** The words sheet can be added only for a wallet that has words. */
    val wordsSheetPossible: Boolean get() = candidates.any { it.id in selected && it.kind == BackupKind.WORDS }
    /** A record of a level 2 or 3 wallet restores watching only. The screens say so. */
    val watchOnlySelected: Boolean get() = candidates.any { it.id in selected && it.kind == BackupKind.WATCH }
    override fun toString(): String = "ExportState(phase=$phase, error=$error)"
}

/**
 * More > Backup file. The typed app PIN or password first (never the fingerprint), then the wallets, then the backup password,
 * then the file is made (scrypt, off the main thread), then the system picker and the check by reading the file back.
 * Words are held only from the PIN until the file is made; the password until the check is done. [wipe] zeroes what is held
 * and runs when the flow ends, fails, is cancelled or the app goes to the background.
 */
class BackupExportViewModel(
    private val s: Services,
    defaultPaper: Paper = Paper.A4,
    private val sheetTexts: () -> SheetTexts = { SheetTexts.ENGLISH },
    /** The address book and the transaction notes go into the file as they are on the phone. Memory for the gallery and the tests. */
    private val addressBook: AddressBookStore = MemoryAddressBookStore(),
    private val txNotes: TxNoteStore = MemoryTxNoteStore(),
    /** The frozen coins go into the file as the union of the chosen wallets' sets. Memory for the gallery and the tests. */
    private val frozen: FrozenCoinsStore = MemoryFrozenCoinsStore(),
    /** The last-backup marker, written when a file is checked, so the screen can say whether the mutable data changed since. */
    private val freshness: BackupFreshnessStore = MemoryBackupFreshnessStore(),
    private val freshnessBackground: ((() -> Unit) -> Unit)? = null,
    private val encrypt: (plain: ByteArray, password: ByteArray) -> ByteArray = { p, w -> Age.encrypt(p, w) },
) : Store<ExportState>(ExportState(paper = defaultPaper)), Wipeable, Busy {
    override val busy: Boolean get() = state.phase in WORKING_PHASES

    private val freshGen = java.util.concurrent.atomic.AtomicInteger()
    private var collected: List<Collected> = emptyList()
    private var expected: List<Expected> = emptyList()
    private var expectedFiles: List<ExpectedAttachment> = emptyList()
    private var password: ByteArray? = null
    private var file: ByteArray? = null
    private var typedPhrase: String = ""
    private val lock = Any()
    private var epoch = 0
    // The fingerprint of what a successful export wrote, captured while the lists are in hand and used once the file is checked.
    private var pendingBookHash: String? = null
    private var pendingNotesHash: String? = null
    private var pendingFrozenHash: String? = null
    private var pendingHeight: Int? = null
    private var pendingStamp: Long = 0

    init {
        state = state.copy(candidates = s.backupVault.candidates(), unreadable = s.wallets.damaged().size)
        val look = {
            val g = freshGen.get()
            val f = s.wallets.batched { computeFreshness() }
            // a look that was slow must not overwrite what a backup made in the meantime
            update { if (freshGen.get() == g) it.copy(freshness = f) else it }
        }
        if (freshnessBackground == null) look() else freshnessBackground.invoke(look)
    }

    /** The wallet whose sync state carries the clock hint (chain-global, so any one does); null when there is none. */
    private fun clockWalletId(): String? = s.wallets.currentId() ?: state.candidates.firstOrNull()?.id

    private fun clockTrusted(): Boolean {
        val id = clockWalletId() ?: return false
        val st = s.ledger.status(id)
        return st.ageMillis != null &&
            st.notice != Notice.CLOCK_BEHIND && st.notice != Notice.CLOCK_AHEAD && st.notice != Notice.CLOCK_FAR_BEHIND
    }

    /** The current mutable-data fingerprint over every candidate wallet; the frozen hash is null if any set cannot be read. */
    private fun currentFingerprint(): MutableFingerprint {
        val book = try { addressBook.load() } catch (e: Exception) { emptyList() }
        val notes = try { txNotes.load() } catch (e: Exception) { emptyList() }
        var unread = false
        val frozenCoins = state.candidates.flatMap { c ->
            when (val f = try { frozen.load(c.id) } catch (e: Exception) { FrozenCoins.Unreadable }) {
                is FrozenCoins.Known -> f.coins
                FrozenCoins.Unreadable -> { unread = true; emptyList() }
            }
        }.distinctBy { it.txid to it.vout }
        return MutableFingerprint(BackupFreshness.bookHash(book), BackupFreshness.notesHash(notes),
            if (unread) null else BackupFreshness.frozenHash(frozenCoins))
    }

    private fun computeFreshness(): BackupFreshnessState =
        BackupFreshness.state(currentFingerprint(), freshness.load(), clockTrusted())

    /** Called once a file is written and checked: records what was backed up so the indicator can read "up to date". */
    private fun recordBackup() {
        val book = pendingBookHash ?: return
        val notes = pendingNotesHash ?: return
        try { freshness.save(LastBackup(book, notes, pendingFrozenHash, pendingHeight, pendingStamp)) } catch (e: Exception) { return }
    }

    fun unlock(secret: String): Unit = work {
        if (state.phase != ExportPhase.PIN) return@work
        val ids = state.candidates.map { it.id }
        when (val r = s.backupVault.collect(secret, ids)) {
            is CollectOutcome.Done -> {
                // a wipe that ran while the vault was opening has already gone: the words collected after it are zeroed, not kept
                val kept = synchronized(lock) { if (stale) false else { collected = r.wallets; true } }
                if (!kept) { r.wallets.forEach { it.wallet.wipe() }; return@work }
                update { it.copy(phase = ExportPhase.SELECT, selected = ids.toSet(), error = null) }
            }
            CollectOutcome.Wrong -> update { it.copy(error = ExportError.PIN_WRONG) }
            is CollectOutcome.Throttled -> update { it.copy(error = ExportError.THROTTLED, waitSeconds = r.waitSeconds) }
            is CollectOutcome.CannotOpen -> update { it.copy(error = ExportError.STORAGE) }
            CollectOutcome.Unavailable -> update { it.copy(error = ExportError.NOT_AVAILABLE) }
        }
    }

    fun toggle(id: String) {
        if (state.phase != ExportPhase.SELECT) return
        update { it.copy(selected = if (id in it.selected) it.selected - id else it.selected + id, error = null) }
    }

    fun setIncludeWords(on: Boolean) {
        if (state.phase == ExportPhase.SELECT) update { it.copy(includeWords = on) }
    }

    fun setSaveTool(on: Boolean) {
        if (state.phase == ExportPhase.SELECT) update { it.copy(saveTool = on) }
    }

    fun setPaper(paper: Paper) {
        if (state.phase == ExportPhase.SELECT) update { it.copy(paper = paper) }
    }

    fun continueFromSelect() {
        if (state.phase != ExportPhase.SELECT) return
        if (state.selected.isEmpty()) return update { it.copy(error = ExportError.NONE_SELECTED) }
        if (state.selected.size > BackupFormat.MAX_WALLETS) return update { it.copy(error = ExportError.TOO_MANY_WALLETS) }
        update { it.copy(phase = ExportPhase.PASSWORD, error = null, problem = null) }
    }

    /** A typed password: checked for strength and typed twice. Runs scrypt, so the screen calls it off the main thread. */
    fun submitTyped(typed: String, confirm: String): Unit = work {
        if (state.phase != ExportPhase.PASSWORD) return@work
        val problem = BackupPassword.check(typed)
        if (problem != null) return@work update { it.copy(problem = problem, error = ExportError.PASSWORD_WEAK) }
        if (BackupPassword.nfc(typed) != BackupPassword.nfc(confirm)) return@work update { it.copy(problem = null, error = ExportError.PASSWORD_MISMATCH) }
        make(BackupPassword.bytes(typed))
    }

    fun usePhrase() {
        if (state.phase != ExportPhase.PASSWORD) return
        typedPhrase = BackupPassword.makePhrase()
        update { it.copy(phase = ExportPhase.PHRASE, phrase = typedPhrase, error = null, problem = null) }
    }

    /** The phrase is shown once. After this step it is gone from the screen. */
    fun phraseWritten() {
        if (state.phase != ExportPhase.PHRASE) return
        update { it.copy(phase = ExportPhase.PHRASE_CONFIRM, phrase = "", error = null) }
    }

    fun submitPhrase(typed: String): Unit = work {
        if (state.phase != ExportPhase.PHRASE_CONFIRM) return@work
        if (!BackupPassword.phraseMatches(typedPhrase, typed)) return@work update { it.copy(error = ExportError.PHRASE_MISMATCH) }
        val bytes = BackupPassword.bytes(typedPhrase)
        typedPhrase = ""
        make(bytes)
    }

    fun backToPassword() {
        if (state.phase == ExportPhase.PHRASE || state.phase == ExportPhase.PHRASE_CONFIRM) {
            typedPhrase = ""
            update { it.copy(phase = ExportPhase.PASSWORD, phrase = "", error = null) }
        }
    }

    private fun make(pw: ByteArray) {
        update { it.copy(phase = ExportPhase.WORKING, error = null, problem = null, phrase = "") }
        val chosen = collected.filter { it.id in state.selected }
        val date = BackupFormat.isoDate(s.clock())
        var payload: BackupPayload? = null
        var plain: ByteArray? = null
        var failure: ExportError? = null
        var frozenUnread = false
        val mine = synchronized(lock) { epoch }
        try {
            expected = chosen.map { Expected.of(it) }
            val files = BackupSheets.attachments(chosen, state.includeWords && state.wordsSheetPossible, state.paper, date, sheetTexts())
            expectedFiles = Expected.digests(files)
            // the encoder drops what it could not read back; a list that cannot be read now never stops the wallet backup
            val book = try { addressBook.load() } catch (e: Exception) { emptyList() }
            val notes = try { txNotes.load() } catch (e: Exception) { emptyList() }
            // one flat list for the file: the union of the chosen wallets' frozen coins, deduped by outpoint. A wallet whose record
            // cannot be read adds none AND raises frozenUnread, so the backup is still made (the words are what matter) but the user
            // is told loudly that its freezes are not in this file, rather than losing them in silence.
            val frozenCoins = s.wallets.batched {
                chosen.flatMap { c ->
                    when (val f = try { frozen.load(c.id) } catch (e: Exception) { FrozenCoins.Unreadable }) {
                        is FrozenCoins.Known -> f.coins
                        FrozenCoins.Unreadable -> { frozenUnread = true; emptyList() }
                    }
                }.distinctBy { it.txid to it.vout }
            }
            // The fingerprint of exactly what this file holds, so the indicator reads "up to date" right after a successful check.
            pendingBookHash = BackupFreshness.bookHash(book)
            pendingNotesHash = BackupFreshness.notesHash(notes)
            pendingFrozenHash = if (frozenUnread) null else BackupFreshness.frozenHash(frozenCoins)
            pendingHeight = s.ledger.tipHeight()
            pendingStamp = s.clock()
            payload = BackupPayload(date, chosen.map { it.wallet }, files, addressBook = book, txNotes = notes, frozenCoins = frozenCoins)
            plain = BackupFormat.encode(payload)
            if (!Age.fits(plain.size)) throw FileTooLarge()
            val made = encrypt(plain, pw)
            synchronized(lock) {
                // a wipe that ran while scrypt was working has already zeroed everything: keep nothing
                check(epoch == mine) { "wiped while working" }
                file = made
                password = pw
            }
        } catch (e: FileTooLarge) {
            failure = ExportError.FILE_TOO_LARGE
        } catch (e: AgeException) {
            failure = ExportError.NOT_ENOUGH_MEMORY
        } catch (e: OutOfMemoryError) {
            failure = ExportError.NOT_ENOUGH_MEMORY
        } catch (e: Exception) {
            failure = ExportError.EXPORT_FAILED
        } finally {
            plain?.fill(0)
            payload?.wipe()
            // the words are not needed any more: only the file and the checks remain
            collected.forEach { it.wallet.wipe() }
            collected = emptyList()
        }
        if (failure != null) {
            pw.fill(0)
            synchronized(lock) { file = null; password = null }
            expected = emptyList()
            expectedFiles = emptyList()
            update { it.copy(phase = ExportPhase.FAILED, error = failure) }
        } else {
            update { it.copy(phase = ExportPhase.LOCATION, suggestedName = suggested(), error = null, frozenUnread = frozenUnread, partial = it.selected.size < it.candidates.size || it.unreadable > 0) }
        }
    }

    private fun suggested(): String = "simplysats-backup-" + BackupFormat.isoDate(s.clock()) + ".age"

    /** The picker returned a place. Null authority or one that is not the phone's own storage or Downloads gets a warning first. */
    fun locationChosen(authority: String?) {
        if (state.phase != ExportPhase.LOCATION) return
        if (DocumentAuthority.isLocal(authority)) update { it.copy(phase = ExportPhase.WRITING, cloud = false) }
        else update { it.copy(phase = ExportPhase.CLOUD_WARNING, cloud = true) }
    }

    fun cloudAccepted() {
        if (state.phase == ExportPhase.CLOUD_WARNING) update { it.copy(phase = ExportPhase.WRITING) }
    }

    fun cloudBack() {
        if (state.phase == ExportPhase.CLOUD_WARNING) update { it.copy(phase = ExportPhase.LOCATION, cloud = false) }
    }

    fun pickCancelled() {
        // stays on LOCATION
    }

    /** The encrypted bytes to write. Not secret. */
    fun fileBytes(): ByteArray? = if (state.phase == ExportPhase.WRITING) file else null

    fun writeFailed() {
        if (state.phase != ExportPhase.WRITING) return
        zero()
        update { it.copy(phase = ExportPhase.FAILED, error = ExportError.WRITE_FAILED) }
    }

    /** The file read back through the same address. Decrypts it and compares every wallet with the vault. Runs scrypt: off the main thread. */
    fun check(readBack: ByteArray?): Unit = work {
        if (state.phase != ExportPhase.WRITING) return@work
        val pw = password
        if (readBack == null || pw == null) {
            zero()
            return@work update { it.copy(phase = ExportPhase.FAILED, error = ExportError.READBACK_FAILED) }
        }
        update { it.copy(phase = ExportPhase.CHECKING) }
        val result = try {
            BackupVerifier.check(readBack, pw, expected, s.seals, expectedFiles)
        } catch (e: OutOfMemoryError) {
            VerifyResult.Unreadable(OpenError.NOT_ENOUGH_MEMORY)
        }
        zero()
        when (result) {
            VerifyResult.Ok -> {
                recordBackup()
                freshGen.incrementAndGet()
                val fresh = s.wallets.batched { computeFreshness() }
                update { it.copy(phase = if (it.saveTool) ExportPhase.TOOL_LOCATION else ExportPhase.DONE, error = null, freshness = fresh) }
            }
            VerifyResult.Mismatch -> update { it.copy(phase = ExportPhase.FAILED, error = ExportError.MISMATCH) }
            is VerifyResult.Unreadable -> update { it.copy(phase = ExportPhase.FAILED, error = ExportError.READBACK_FAILED, readError = result.error) }
        }
    }

    /** The folder picker returned a place for the decryption tool. The same cloud warning as the file. */
    fun toolLocationChosen(authority: String?) {
        if (state.phase != ExportPhase.TOOL_LOCATION) return
        if (DocumentAuthority.isLocal(authority)) update { it.copy(phase = ExportPhase.TOOL_WRITING, cloud = false) }
        else update { it.copy(phase = ExportPhase.TOOL_CLOUD_WARNING, cloud = true) }
    }

    fun toolCloudAccepted() {
        if (state.phase == ExportPhase.TOOL_CLOUD_WARNING) update { it.copy(phase = ExportPhase.TOOL_WRITING) }
    }

    fun toolCloudBack() {
        if (state.phase == ExportPhase.TOOL_CLOUD_WARNING) update { it.copy(phase = ExportPhase.TOOL_LOCATION, cloud = false) }
    }

    /** The user does not want the tool folder. The backup file itself was written and checked already. */
    fun toolSkipped() {
        if (state.phase == ExportPhase.TOOL_LOCATION) update { it.copy(phase = ExportPhase.DONE, tool = ToolOutcome.SKIPPED) }
    }

    /** The folder was written (and read back), or not. A failure of the tool never makes the checked backup file a failure. */
    fun toolFinished(result: ToolSaveResult) {
        if (state.phase != ExportPhase.TOOL_WRITING) return
        val outcome = when (result) {
            ToolSaveResult.SAVED -> ToolOutcome.SAVED
            ToolSaveResult.WRITE_FAILED -> ToolOutcome.WRITE_FAILED
            ToolSaveResult.MISMATCH -> ToolOutcome.MISMATCH
            ToolSaveResult.MISSING -> ToolOutcome.MISSING
        }
        update { it.copy(phase = ExportPhase.DONE, tool = outcome) }
    }

    /** Zeroes what is held, for the flow's own ends. The screen-off [wipe] also stops running work and clears the screen. */
    private fun zero() {
        synchronized(lock) {
            collected.forEach { it.wallet.wipe() }
            collected = emptyList()
            epoch++
            password?.fill(0)
            password = null
            file = null
        }
        expected = emptyList()
        expectedFiles = emptyList()
        typedPhrase = ""
    }

    /** Work still running stops writing, what is held is zeroed, and a shown phrase leaves the state. */
    override fun wipe() {
        markWiped()
        zero()
        reset(ExportState(candidates = s.backupVault.candidates()))
    }

    /** Back to the start (cancel, or the screen goes). Everything held is zeroed. */
    fun reset() = wipe()

    /**
     * The screen was taken down. A turn of the phone is not leaving: the step, the chosen wallets and the other choices stay, and
     * only what the screen itself typed is gone. Anything else wipes, as [reset] does. Returns whether it wiped.
     */
    fun screenGone(rotating: Boolean): Boolean {
        if (rotating) return false
        reset()
        return true
    }

    val lockKind get() = s.lock.kind
}

enum class OpenPhase { PICK, PASSWORD, WORKING, SHOWN, FAILED }

data class OpenState(
    val phase: OpenPhase = OpenPhase.PICK,
    val error: OpenError? = null,
    val views: List<BackupWalletView> = emptyList(),
    val created: String = "",
    val selected: Set<Int> = emptySet(),
    /** Attachments the file lists but that could not be read. The test screen says so; restore does not care. */
    val attachmentsDamaged: Int = 0,
) {
    override fun toString(): String = "OpenState(phase=$phase, error=$error)"
}

/**
 * Opens a backup file: pick, password, then each wallet with its seal, before anything else happens. Changes nothing.
 * The test screen drops the records at once ([keepRecords] false); the restore in Setup keeps them (zeroed on [wipe]).
 */
class BackupOpenViewModel(
    private val s: Services,
    private val keepRecords: Boolean,
    private val decrypt: (file: ByteArray, password: ByteArray) -> ByteArray = { f, p -> Age.decrypt(f, p) },
) : Store<OpenState>(OpenState()), Wipeable {
    private var file: ByteArray? = null
    private var payload: BackupPayload? = null
    private val lock = Any()

    /** A cloner copy opens no backup file, before any password is asked: nothing it could decrypt is read or kept. */
    private fun refused(): Boolean {
        if (!s.copyGate.refuses) return false
        zero()
        update { it.copy(phase = OpenPhase.FAILED, error = OpenError.COPY_REFUSED) }
        return true
    }

    /** The bytes of the chosen file (or null when it could not be read). */
    fun fileChosen(bytes: ByteArray?, tooLarge: Boolean = false) {
        if (state.phase != OpenPhase.PICK) return
        if (refused()) return
        when {
            tooLarge -> update { it.copy(phase = OpenPhase.FAILED, error = OpenError.TOO_LARGE) }
            bytes == null -> update { it.copy(phase = OpenPhase.FAILED, error = OpenError.FILE_UNREADABLE) }
            else -> {
                file = bytes
                update { it.copy(phase = OpenPhase.PASSWORD, error = null) }
            }
        }
    }

    /** Runs scrypt: the screen calls it off the main thread and shows a progress note while the phase is WORKING. */
    fun open(typed: String): Unit = work {
        if (state.phase != OpenPhase.PASSWORD || refused()) return@work
        val f = file ?: return@work
        val pw = BackupPassword.bytes(typed)
        update { it.copy(phase = OpenPhase.WORKING, error = null) }
        var plain: ByteArray? = null
        try {
            plain = try {
                decrypt(f, pw)
            } catch (e: AgeException) {
                // a phrase typed in capitals or with extra spaces: the file holds the canonical form
                val alt = if (e.error == io.github.rexstarbsv.simplysats.core.backup.AgeError.WRONG_PASSPHRASE) BackupPassword.phraseForm(typed) else null
                if (alt == null) throw e
                val altBytes = BackupPassword.bytes(alt)
                try { decrypt(f, altBytes) } finally { altBytes.fill(0) }
            }
            val p = BackupFormat.decode(plain!!)
            val views = BackupInspector.views(p, s.seals, s.wallets.wallets())
            // a wipe that ran during scrypt has already gone: the records decoded after it are zeroed, not kept
            val kept = synchronized(lock) { if (stale || !keepRecords) false else { payload = p; true } }
            if (!kept) { p.wipe(); if (stale) return@work }
            update { it.copy(phase = OpenPhase.SHOWN, views = views, created = p.created, attachmentsDamaged = p.damagedAttachments, selected = views.filter { v -> v.restorable && v.onPhone == null && !needsNewerAndroid(v) }.map { v -> v.index }.toSet()) }
        } catch (e: AgeException) {
            // a wrong password can be tried again; anything else is the file itself
            if (e.error == io.github.rexstarbsv.simplysats.core.backup.AgeError.WRONG_PASSPHRASE) {
                update { it.copy(phase = OpenPhase.PASSWORD, error = OpenError.WRONG_PASSWORD) }
            } else {
                update { it.copy(phase = OpenPhase.FAILED, error = OpenError.of(e.error)) }
            }
        } catch (e: FormatException) {
            update { it.copy(phase = OpenPhase.FAILED, error = OpenError.of(e.error)) }
        } catch (e: OutOfMemoryError) {
            update { it.copy(phase = OpenPhase.FAILED, error = OpenError.NOT_ENOUGH_MEMORY) }
        } finally {
            pw.fill(0)
            plain?.fill(0)
        }
    }

    /** A wallet that comes with its words is level 1, which a phone before Android 11 cannot hold: it is shown and never ticked. */
    fun needsNewerAndroid(v: BackupWalletView): Boolean = v.kind == BackupKind.WORDS && !s.wallets.mayHoldKeys()

    fun toggle(index: Int) {
        if (state.phase != OpenPhase.SHOWN) return
        val v = state.views.firstOrNull { it.index == index } ?: return
        if (!v.restorable || needsNewerAndroid(v)) return
        update { it.copy(selected = if (index in it.selected) it.selected - index else it.selected + index) }
    }

    /** The address book of the opened file (empty when it has none or the records were not kept). */
    fun fileAddressBook(): List<BackupPayee> = payload?.addressBook.orEmpty()

    /** The transaction notes of the opened file (empty when it has none or the records were not kept). */
    fun fileTxNotes(): List<BackupTxNote> = payload?.txNotes.orEmpty()

    /** The frozen coins of the opened file (empty when it has none or the records were not kept). */
    fun fileFrozenCoins(): List<BackupFrozenCoin> = payload?.frozenCoins.orEmpty()

    /** The chosen records, for the restore. The caller wipes them after use ([wipe] does too). */
    fun chosenRecords(): List<BackupWallet> {
        val p = payload ?: return emptyList()
        return state.selected.sorted().mapNotNull { p.wallets.getOrNull(it) }
    }

    private fun zero() {
        synchronized(lock) {
            payload?.wipe()
            payload = null
            file = null
        }
    }

    override fun wipe() {
        markWiped()
        zero()
    }

    fun reset() {
        wipe()
        reset(OpenState())
    }
}
