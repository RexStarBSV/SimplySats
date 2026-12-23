// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.DocumentAuthority
import io.github.rexstarbsv.simplysats.core.print.Paper
import io.github.rexstarbsv.simplysats.core.print.PdfWriter
import io.github.rexstarbsv.simplysats.core.print.PrintDocument
import io.github.rexstarbsv.simplysats.core.print.SecretPageException

enum class PdfPhase { IDLE, NOTE, LOCATION, CLOUD_WARNING, WRITING, DONE, FAILED }

enum class PdfError { WRITE_FAILED, NOT_AVAILABLE, SECRET }

data class PdfSaveState(
    val phase: PdfPhase = PdfPhase.IDLE,
    val paper: Paper = Paper.A4,
    val error: PdfError? = null,
    val suggestedName: String = "",
)

/**
 * Save as PDF for the standard sheet or one receive card: a plain note first (the watch-only card's code shows every
 * payment), the paper the user picks, the system file picker, and the same cloud-folder warning as the backup file. The
 * pages are built from the same model as the printed sheet and written by [PdfWriter], which refuses a page with secrets:
 * the opt-in words sheet is never a plain PDF.
 */
class PdfSaveViewModel(
    private val clock: () -> Long,
    private val fileName: (date: String) -> String,
    private val build: (Paper) -> PrintDocument?,
    defaultPaper: Paper = Paper.A4,
) : Store<PdfSaveState>(PdfSaveState(paper = defaultPaper)), Busy {
    override val busy: Boolean get() = state.phase == PdfPhase.WRITING

    fun begin() {
        if (state.phase == PdfPhase.IDLE || state.phase == PdfPhase.DONE || state.phase == PdfPhase.FAILED) {
            update { it.copy(phase = PdfPhase.NOTE, error = null) }
        }
    }

    fun setPaper(paper: Paper) {
        if (state.phase == PdfPhase.NOTE) update { it.copy(paper = paper) }
    }

    /** The note is read: on to the file picker. */
    fun continueFromNote() {
        if (state.phase != PdfPhase.NOTE) return
        update { it.copy(phase = PdfPhase.LOCATION, suggestedName = fileName(BackupFormat.isoDate(clock()))) }
    }

    fun pickCancelled() {
        if (state.phase == PdfPhase.LOCATION) update { it.copy(phase = PdfPhase.NOTE) }
    }

    /** The picker returned a place. Anything that is not the phone's own storage or Downloads gets a warning first. */
    fun locationChosen(authority: String?) {
        if (state.phase != PdfPhase.LOCATION) return
        update { it.copy(phase = if (DocumentAuthority.isLocal(authority)) PdfPhase.WRITING else PdfPhase.CLOUD_WARNING) }
    }

    fun cloudAccepted() {
        if (state.phase == PdfPhase.CLOUD_WARNING) update { it.copy(phase = PdfPhase.WRITING) }
    }

    fun cloudBack() {
        if (state.phase == PdfPhase.CLOUD_WARNING) update { it.copy(phase = PdfPhase.LOCATION) }
    }

    /** The PDF to write, made now and not kept. Null (and the state is FAILED) when it cannot be made. */
    fun bytes(): ByteArray? {
        if (state.phase != PdfPhase.WRITING) return null
        val doc = build(state.paper)
        if (doc == null) {
            update { it.copy(phase = PdfPhase.FAILED, error = PdfError.NOT_AVAILABLE) }
            return null
        }
        return try {
            PdfWriter.write(doc)
        } catch (e: SecretPageException) {
            update { it.copy(phase = PdfPhase.FAILED, error = PdfError.SECRET) }
            null
        }
    }

    fun written(ok: Boolean) {
        if (state.phase != PdfPhase.WRITING) return
        update { if (ok) it.copy(phase = PdfPhase.DONE, error = null) else it.copy(phase = PdfPhase.FAILED, error = PdfError.WRITE_FAILED) }
    }

    fun reset() {
        state = PdfSaveState(paper = state.paper)
    }
}
