// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.backup.Age
import io.github.rexstarbsv.simplysats.core.backup.AgeException
import io.github.rexstarbsv.simplysats.core.backup.BackupCandidate
import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.BackupInspector
import io.github.rexstarbsv.simplysats.core.backup.BackupKind
import io.github.rexstarbsv.simplysats.core.backup.BackupPassword
import io.github.rexstarbsv.simplysats.core.backup.BackupPayload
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
import io.github.rexstarbsv.simplysats.core.print.SheetTexts

/** Held by a screen's view model so the app can zero what it holds when the app goes to the background. */
interface Wipeable {
    fun wipe()
}

enum class ExportPhase {
    PIN, SELECT, PASSWORD, PHRASE, PHRASE_CONFIRM, WORKING, LOCATION, CLOUD_WARNING, WRITING, CHECKING,
    TOOL_LOCATION, TOOL_CLOUD_WARNING, TOOL_WRITING, DONE, FAILED,
}

enum class ExportError {
    PIN_WRONG, THROTTLED, STORAGE, NOT_AVAILABLE, NONE_SELECTED, PASSWORD_WEAK, PASSWORD_MISMATCH, PHRASE_MISMATCH,
    NOT_ENOUGH_MEMORY, WRITE_FAILED, READBACK_FAILED, MISMATCH, EXPORT_FAILED,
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
    /** Add the printable words sheet (a PDF) to the file. Off unless ticked. */
    val includeWords: Boolean = false,
    /** The paper of the PDF sheets inside the file. */
    val paper: Paper = Paper.A4,
    /** Also write the `simplysats-decrypt` folder after the file is checked. On unless unticked. */
    val saveTool: Boolean = true,
    /** Set once the tool step is over (null when it was not asked). */
    val tool: ToolOutcome? = null,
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
    private val encrypt: (plain: ByteArray, password: ByteArray) -> ByteArray = { p, w -> Age.encrypt(p, w) },
) : Store<ExportState>(ExportState(paper = defaultPaper)), Wipeable {
    private var collected: List<Collected> = emptyList()
    private var expected: List<Expected> = emptyList()
    private var expectedFiles: List<ExpectedAttachment> = emptyList()
    private var password: ByteArray? = null
    private var file: ByteArray? = null
    private var typedPhrase: String = ""
    private val lock = Any()
    private var epoch = 0

    init {
        state = state.copy(candidates = s.backupVault.candidates())
    }

    fun unlock(secret: String) {
        if (state.phase != ExportPhase.PIN) return
        val ids = state.candidates.map { it.id }
        when (val r = s.backupVault.collect(secret, ids)) {
            is CollectOutcome.Done -> {
                collected = r.wallets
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
        update { it.copy(phase = ExportPhase.PASSWORD, error = null, problem = null) }
    }

    /** A typed password: checked for strength and typed twice. Runs scrypt, so the screen calls it off the main thread. */
    fun submitTyped(typed: String, confirm: String) {
        if (state.phase != ExportPhase.PASSWORD) return
        val problem = BackupPassword.check(typed)
        if (problem != null) return update { it.copy(problem = problem, error = ExportError.PASSWORD_WEAK) }
        if (BackupPassword.nfc(typed) != BackupPassword.nfc(confirm)) return update { it.copy(problem = null, error = ExportError.PASSWORD_MISMATCH) }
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

    fun submitPhrase(typed: String) {
        if (state.phase != ExportPhase.PHRASE_CONFIRM) return
        if (!BackupPassword.phraseMatches(typedPhrase, typed)) return update { it.copy(error = ExportError.PHRASE_MISMATCH) }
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
        val mine = synchronized(lock) { epoch }
        try {
            expected = chosen.map { Expected.of(it) }
            val files = BackupSheets.attachments(chosen, state.includeWords && state.wordsSheetPossible, state.paper, date, sheetTexts())
            expectedFiles = Expected.digests(files)
            payload = BackupPayload(date, chosen.map { it.wallet }, files)
            plain = BackupFormat.encode(payload)
            val made = encrypt(plain, pw)
            synchronized(lock) {
                // a wipe that ran while scrypt was working has already zeroed everything: keep nothing
                check(epoch == mine) { "wiped while working" }
                file = made
                password = pw
            }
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
            update { it.copy(phase = ExportPhase.LOCATION, suggestedName = suggested(), error = null) }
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
        wipe()
        update { it.copy(phase = ExportPhase.FAILED, error = ExportError.WRITE_FAILED) }
    }

    /** The file read back through the same address. Decrypts it and compares every wallet with the vault. Runs scrypt: off the main thread. */
    fun check(readBack: ByteArray?) {
        if (state.phase != ExportPhase.WRITING) return
        val pw = password
        if (readBack == null || pw == null) {
            wipe()
            return update { it.copy(phase = ExportPhase.FAILED, error = ExportError.READBACK_FAILED) }
        }
        update { it.copy(phase = ExportPhase.CHECKING) }
        val result = try {
            BackupVerifier.check(readBack, pw, expected, s.seals, expectedFiles)
        } catch (e: OutOfMemoryError) {
            VerifyResult.Unreadable(OpenError.NOT_ENOUGH_MEMORY)
        }
        wipe()
        when (result) {
            VerifyResult.Ok -> update { it.copy(phase = if (it.saveTool) ExportPhase.TOOL_LOCATION else ExportPhase.DONE, error = null) }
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

    override fun wipe() {
        collected.forEach { it.wallet.wipe() }
        collected = emptyList()
        synchronized(lock) {
            epoch++
            password?.fill(0)
            password = null
            file = null
        }
        expected = emptyList()
        expectedFiles = emptyList()
        typedPhrase = ""
    }

    /** Back to the start (cancel, or the screen goes). Everything held is zeroed. */
    fun reset() {
        wipe()
        state = ExportState(candidates = s.backupVault.candidates())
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

    /** A cloner copy opens no backup file, before any password is asked: nothing it could decrypt is read or kept. */
    private fun refused(): Boolean {
        if (!s.copyGate.refuses) return false
        wipe()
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
    fun open(typed: String) {
        if (state.phase != OpenPhase.PASSWORD || refused()) return
        val f = file ?: return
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
            if (keepRecords) payload = p else p.wipe()
            update { it.copy(phase = OpenPhase.SHOWN, views = views, created = p.created, attachmentsDamaged = p.damagedAttachments, selected = views.filter { v -> v.restorable && v.onPhone == null }.map { v -> v.index }.toSet()) }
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

    fun toggle(index: Int) {
        if (state.phase != OpenPhase.SHOWN) return
        val v = state.views.firstOrNull { it.index == index } ?: return
        if (!v.restorable) return
        update { it.copy(selected = if (index in it.selected) it.selected - index else it.selected + index) }
    }

    /** The chosen records, for the restore. The caller wipes them after use ([wipe] does too). */
    fun chosenRecords(): List<BackupWallet> {
        val p = payload ?: return emptyList()
        return state.selected.sorted().mapNotNull { p.wallets.getOrNull(it) }
    }

    override fun wipe() {
        payload?.wipe()
        payload = null
        file = null
    }

    fun reset() {
        wipe()
        state = OpenState()
    }
}
