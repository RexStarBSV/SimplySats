// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.app.DocumentTreeToolFolder
import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.Age
import io.github.rexstarbsv.simplysats.core.backup.AttachmentKind
import io.github.rexstarbsv.simplysats.core.backup.DecryptTool
import io.github.rexstarbsv.simplysats.core.backup.ToolSaveResult
import io.github.rexstarbsv.simplysats.core.vm.ToolOutcome
import io.github.rexstarbsv.simplysats.core.backup.BackupKind
import io.github.rexstarbsv.simplysats.core.backup.BackupWalletView
import io.github.rexstarbsv.simplysats.core.backup.OpenError
import io.github.rexstarbsv.simplysats.core.backup.PasswordProblem
import io.github.rexstarbsv.simplysats.core.backup.PickerGuard
import io.github.rexstarbsv.simplysats.core.backup.SealState
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.model.BackupFreshnessState
import io.github.rexstarbsv.simplysats.core.model.BackupFreshnessStatus
import io.github.rexstarbsv.simplysats.core.vm.BackupExportViewModel
import io.github.rexstarbsv.simplysats.core.vm.BackupOpenViewModel
import io.github.rexstarbsv.simplysats.core.vm.ExportError
import io.github.rexstarbsv.simplysats.core.vm.ExportPhase
import io.github.rexstarbsv.simplysats.core.vm.OpenPhase
import io.github.rexstarbsv.simplysats.core.vm.OpenState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The bytes of a chosen file, or null when it cannot be read; [tooLarge] when it is bigger than any backup file. */
private fun readFile(context: Context, uri: Uri): Pair<ByteArray?, Boolean> {
    val limit = Age.MAX_FILE_BYTES
    return try {
        context.contentResolver.openInputStream(uri).use { input ->
            if (input == null) return null to false
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > limit) return null to true
            }
            out.toByteArray() to false
        }
    } catch (e: Exception) {
        null to false
    }
}

private fun deleteQuietly(context: Context, uri: Uri) {
    try { DocumentsContract.deleteDocument(context.contentResolver, uri) } catch (e: Exception) { /* the user can delete it */ }
}

@Composable
private fun WorkingNote(text: String) {
    LinearProgressIndicator(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primary,
        trackColor = MaterialTheme.colorScheme.primaryContainer,
    )
    Body(text)
}

@Composable
fun openErrorText(e: OpenError?): String? = when (e) {
    OpenError.NOT_AGE -> stringResource(R.string.open_err_not_age)
    OpenError.MALFORMED_HEADER -> stringResource(R.string.open_err_malformed)
    OpenError.BAD_BASE64 -> stringResource(R.string.open_err_base64)
    OpenError.UNSUPPORTED_RECIPIENT -> stringResource(R.string.open_err_unsupported)
    OpenError.TOO_MANY_RECIPIENTS -> stringResource(R.string.open_err_many)
    OpenError.WORK_FACTOR_TOO_HIGH -> stringResource(R.string.open_err_work)
    OpenError.WRONG_PASSWORD -> stringResource(R.string.open_err_wrong_password)
    OpenError.HEADER_MAC -> stringResource(R.string.open_err_mac)
    OpenError.TRUNCATED -> stringResource(R.string.open_err_truncated)
    OpenError.EXTENDED -> stringResource(R.string.open_err_extended)
    OpenError.EMPTY_FINAL_CHUNK -> stringResource(R.string.open_err_empty_final)
    OpenError.CORRUPT_PAYLOAD -> stringResource(R.string.open_err_corrupt)
    OpenError.TOO_LARGE -> stringResource(R.string.open_err_large)
    OpenError.NOT_ENOUGH_MEMORY -> stringResource(R.string.open_err_memory)
    OpenError.NOT_A_BACKUP -> stringResource(R.string.open_err_not_backup)
    OpenError.TOO_NEW -> stringResource(R.string.open_err_new)
    OpenError.BAD_RECORD -> stringResource(R.string.open_err_record)
    OpenError.BAD_JSON -> stringResource(R.string.open_err_json)
    OpenError.FILE_UNREADABLE -> stringResource(R.string.open_err_unreadable)
    OpenError.COPY_REFUSED -> stringResource(R.string.error_copy_refused)
    null -> null
}

// ── export ──────────────────────────────────────────────────────────────────────────────────────

/** A phrase copied onto paper by hand, and the encryption, writing and check after it: a screen timeout here would wipe it and lock the app. */
private val EXPORT_KEEP_ON = setOf(ExportPhase.PHRASE, ExportPhase.PHRASE_CONFIRM, ExportPhase.WORKING, ExportPhase.WRITING, ExportPhase.CHECKING, ExportPhase.TOOL_WRITING)

@Composable
fun BackupFileScreen(vm: BackupExportViewModel, picker: PickerGuard, onBack: () -> Unit) {
    HideKeyboardOnLeave()
    val st = vm.observe()
    val context = LocalContext.current
    val offMain = rememberOffMain()
    val activity = remember(context) { generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull() }
    DisposableEffect(vm) { onDispose { vm.screenGone(rotating = activity?.isChangingConfigurations == true) } }
    if (st.phase in EXPORT_KEEP_ON) KeepScreenOn()
    var pin by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var phraseTyped by remember { mutableStateOf("") }
    var target by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Uri?>(null) }
    var toolTarget by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Uri?>(null) }

    val chooseTool = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        picker.end()
        if (uri != null) {
            toolTarget = uri
            vm.toolLocationChosen(uri.authority)
        }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        picker.end()
        if (uri != null) {
            target = uri
            vm.locationChosen(uri.authority)
        } else {
            vm.pickCancelled()
        }
    }

    LaunchedEffect(st.phase) {
        if (st.phase == ExportPhase.WRITING) {
            withContext(Dispatchers.IO) {
                val uri = target
                val bytes = vm.fileBytes()
                if (uri == null || bytes == null) return@withContext vm.writeFailed()
                try {
                    val out = context.contentResolver.openOutputStream(uri, "wt") ?: return@withContext vm.writeFailed()
                    out.use { it.write(bytes); it.flush() }
                } catch (e: Exception) {
                    return@withContext vm.writeFailed()
                }
                // the same address, read back and compared with the vault before anything is called checked
                vm.check(readFile(context, uri).first)
            }
        }
        val tree = toolTarget
        if (st.phase == ExportPhase.TOOL_WRITING && tree != null) {
            val result = withContext(Dispatchers.IO) {
                DecryptTool.save({ DocumentTreeToolFolder.asset(context, it) }, DocumentTreeToolFolder(context, tree))
            }
            toolTarget = null
            vm.toolFinished(result)
        }
        if (st.phase == ExportPhase.DONE || st.phase == ExportPhase.FAILED) target = null
    }

    val busy = st.phase == ExportPhase.WORKING || st.phase == ExportPhase.CHECKING || st.phase == ExportPhase.WRITING || st.phase == ExportPhase.TOOL_WRITING
    ScreenScaffold(stringResource(R.string.bf_title), if (busy) null else onBack) {
        when (st.phase) {
            ExportPhase.PIN -> {
                st.freshness?.let { BackupFreshnessCard(it) }
                Body(stringResource(R.string.bf_intro))
                Body(stringResource(R.string.bf_pin_intro))
                val isPin = vm.lockKind == LockKind.PIN
                AppField(pin, { pin = it }, stringResource(R.string.pin_or_password), password = !isPin, numeric = isPin)
                ErrorText(exportError(st.error, st.waitSeconds))
                PinnedBottom {
                    AppButton(
                        stringResource(R.string.bf_continue),
                        { val s = pin; pin = ""; offMain { vm.unlock(s) } },
                        Modifier.fillMaxWidth(), pin.isNotEmpty(),
                    )
                }
            }
            ExportPhase.SELECT -> {
                Heading(stringResource(R.string.bf_choose_wallets))
                if (st.selected.size > BackupFormat.MAX_WALLETS) WarningCard(stringResource(R.string.bf_too_many_wallets))
                if (st.unreadable > 0) WarningCard(stringResource(R.string.bf_unreadable_note, st.unreadable))
                st.candidates.forEach { c ->
                    InfoCard {
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.toggle(c.id) },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(checked = c.id in st.selected, onCheckedChange = { vm.toggle(c.id) })
                            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                                Text(c.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                                Muted(
                                    stringResource(
                                        R.string.bf_wallet_meta, levelName(c.level),
                                        stringResource(if (c.kind == BackupKind.WORDS) R.string.bf_kind_words else R.string.bf_kind_watch),
                                    ),
                                )
                                Text(c.seal.code, Modifier.copySealCode(c.seal), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                            }
                            SealView(c.seal, SealSizes.ADDRESS)
                        }
                    }
                }
                if (st.watchOnlySelected) WarningCard(stringResource(R.string.bf_watch_note))
                if (st.candidates.any { it.hasPassphrase }) Muted(stringResource(R.string.bf_passphrase_note))
                Muted(stringResource(R.string.bf_sheets_note))
                PaperLanguageNote()
                PaperChoice(st.paper) { vm.setPaper(it) }
                if (st.wordsSheetPossible) {
                    FoldSection(
                        stringResource(R.string.bf_words_sheet),
                        stringResource(if (st.includeWords) R.string.fold_on else R.string.fold_off),
                        startOpen = st.includeWords, alert = st.includeWords,
                    ) {
                        InfoCard {
                            Row(
                                Modifier.fillMaxWidth().clickable { vm.setIncludeWords(!st.includeWords) },
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Checkbox(checked = st.includeWords, onCheckedChange = { vm.setIncludeWords(it) })
                                Text(stringResource(R.string.bf_words_sheet), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                            }
                            Muted(stringResource(R.string.bf_words_sheet_note))
                            if (st.candidates.any { it.id in st.selected && it.hasPassphrase }) Muted(stringResource(R.string.bf_words_sheet_passphrase))
                        }
                    }
                }
                InfoCard {
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.setSaveTool(!st.saveTool) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(checked = st.saveTool, onCheckedChange = { vm.setSaveTool(it) })
                        Text(stringResource(R.string.bf_tool_check), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                    }
                    Muted(stringResource(R.string.bf_tool_note))
                }
                ErrorText(exportError(st.error, st.waitSeconds))
                PinnedBottom { AppButton(stringResource(R.string.bf_continue), { vm.continueFromSelect() }, Modifier.fillMaxWidth()) }
            }
            ExportPhase.PASSWORD -> {
                val passwordFocus = rememberFieldFocus(true)
                Heading(stringResource(R.string.bf_password_title))
                Body(stringResource(R.string.bf_password_body))
                AppField(typed, { typed = it }, stringResource(R.string.bf_password_field), password = true, focus = passwordFocus)
                AppField(again, { again = it }, stringResource(R.string.bf_password_again), password = true)
                ErrorText(exportError(st.error, st.waitSeconds, st.problem))
                PinnedBottom {
                    AppButton(
                        stringResource(R.string.bf_make_file),
                        { val a = typed; val b = again; typed = ""; again = ""; offMain { vm.submitTyped(a, b) } },
                        Modifier.fillMaxWidth(), typed.isNotEmpty(),
                    )
                    QuietButton(stringResource(R.string.bf_use_phrase), { typed = ""; again = ""; vm.usePhrase() }, Modifier.fillMaxWidth())
                }
            }
            ExportPhase.PHRASE -> {
                Heading(stringResource(R.string.bf_phrase_title))
                Body(stringResource(R.string.bf_phrase_body))
                InfoCard { Text(st.phrase, style = MaterialTheme.typography.headlineLarge, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface) }
                PinnedBottom {
                    AppButton(stringResource(R.string.bf_phrase_written), { vm.phraseWritten() }, Modifier.fillMaxWidth())
                    QuietButton(stringResource(R.string.back), { vm.backToPassword() }, Modifier.fillMaxWidth())
                }
            }
            ExportPhase.PHRASE_CONFIRM -> {
                Body(stringResource(R.string.bf_phrase_confirm_body))
                AppField(phraseTyped, { phraseTyped = it }, stringResource(R.string.bf_phrase_field), password = true)
                ErrorText(exportError(st.error, st.waitSeconds))
                PinnedBottom {
                    AppButton(
                        stringResource(R.string.bf_make_file),
                        { val p = phraseTyped; phraseTyped = ""; offMain { vm.submitPhrase(p) } },
                        Modifier.fillMaxWidth(), phraseTyped.isNotEmpty(),
                    )
                    QuietButton(stringResource(R.string.back), { phraseTyped = ""; vm.backToPassword() }, Modifier.fillMaxWidth())
                }
            }
            ExportPhase.WORKING -> WorkingNote(stringResource(R.string.bf_working))
            ExportPhase.LOCATION -> {
                Body(stringResource(R.string.bf_location_body))
                PinnedBottom {
                    AppButton(
                        stringResource(R.string.bf_choose_location),
                        { picker.begin(); create.launch(st.suggestedName) },
                        Modifier.fillMaxWidth(),
                    )
                }
            }
            ExportPhase.CLOUD_WARNING -> {
                Heading(stringResource(R.string.bf_cloud_title))
                WarningCard(stringResource(R.string.bf_cloud_body))
                PinnedBottom {
                    AppButton(
                        stringResource(R.string.bf_cloud_back),
                        { target?.let { deleteQuietly(context, it) }; target = null; vm.cloudBack() },
                        Modifier.fillMaxWidth(),
                    )
                    QuietButton(stringResource(R.string.bf_cloud_go), { vm.cloudAccepted() }, Modifier.fillMaxWidth())
                }
            }
            ExportPhase.WRITING, ExportPhase.CHECKING -> WorkingNote(stringResource(R.string.bf_checking))
            ExportPhase.TOOL_LOCATION -> {
                Heading(stringResource(R.string.bf_tool_title))
                Body(stringResource(R.string.bf_tool_body))
                PinnedBottom {
                    AppButton(stringResource(R.string.bf_tool_choose), { picker.begin(); chooseTool.launch(null) }, Modifier.fillMaxWidth())
                    QuietButton(stringResource(R.string.bf_tool_skip), { vm.toolSkipped() }, Modifier.fillMaxWidth())
                }
            }
            ExportPhase.TOOL_CLOUD_WARNING -> {
                Heading(stringResource(R.string.bf_cloud_title))
                WarningCard(stringResource(R.string.bf_tool_cloud_body))
                PinnedBottom {
                    AppButton(stringResource(R.string.bf_cloud_back), { toolTarget = null; vm.toolCloudBack() }, Modifier.fillMaxWidth())
                    QuietButton(stringResource(R.string.bf_cloud_go), { vm.toolCloudAccepted() }, Modifier.fillMaxWidth())
                }
            }
            ExportPhase.TOOL_WRITING -> WorkingNote(stringResource(R.string.bf_tool_working))
            ExportPhase.DONE -> {
                Heading(stringResource(R.string.bf_done))
                Body(stringResource(R.string.bf_done_note))
                Muted(stringResource(R.string.bf_done_sheets))
                if (st.partial) WarningCard(stringResource(R.string.bf_done_partial))
                if (st.frozenUnread) ErrorText(stringResource(R.string.bf_frozen_unread))
                when (st.tool) {
                    ToolOutcome.SAVED -> Body(stringResource(R.string.bf_tool_saved))
                    ToolOutcome.WRITE_FAILED -> ErrorText(stringResource(R.string.bf_tool_fail_write))
                    ToolOutcome.MISMATCH -> ErrorText(stringResource(R.string.bf_tool_fail_mismatch))
                    ToolOutcome.MISSING -> ErrorText(stringResource(R.string.bf_tool_fail_missing))
                    ToolOutcome.SKIPPED, null -> Unit
                }
                PinnedBottom { AppButton(stringResource(R.string.done), onBack, Modifier.fillMaxWidth()) }
            }
            ExportPhase.FAILED -> {
                ErrorText(exportError(st.error, st.waitSeconds))
                st.readError?.let { ErrorText(openErrorText(it)) }
                PinnedBottom { AppButton(stringResource(R.string.bf_again), { vm.reset() }, Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
private fun exportError(e: ExportError?, wait: Int, problem: PasswordProblem? = null): String? = when (e) {
    ExportError.PIN_WRONG -> stringResource(R.string.error_password_wrong)
    ExportError.THROTTLED -> pluralText(R.plurals.error_throttled, wait)
    ExportError.STORAGE -> stringResource(R.string.error_storage_lost)
    ExportError.NOT_AVAILABLE -> stringResource(R.string.bf_unavailable)
    ExportError.NONE_SELECTED -> stringResource(R.string.bf_none_selected)
    ExportError.TOO_MANY_WALLETS -> stringResource(R.string.bf_too_many_wallets)
    ExportError.FILE_TOO_LARGE -> stringResource(R.string.bf_file_too_large)
    ExportError.PASSWORD_WEAK -> stringResource(
        when (problem) {
            PasswordProblem.ALL_SAME -> R.string.bf_problem_same
            PasswordProblem.SEQUENCE -> R.string.bf_problem_sequence
            PasswordProblem.COMMON -> R.string.bf_problem_common
            else -> R.string.bf_problem_short
        },
    )
    ExportError.PASSWORD_MISMATCH -> stringResource(R.string.bf_error_mismatch)
    ExportError.PHRASE_MISMATCH -> stringResource(R.string.bf_phrase_wrong)
    ExportError.NOT_ENOUGH_MEMORY -> stringResource(R.string.bf_not_enough_memory)
    ExportError.WRITE_FAILED -> stringResource(R.string.bf_fail_write)
    ExportError.READBACK_FAILED -> stringResource(R.string.bf_fail_readback)
    ExportError.MISMATCH -> stringResource(R.string.bf_fail_mismatch)
    ExportError.EXPORT_FAILED -> stringResource(R.string.bf_fail_export)
    null -> null
}

// ── open: the test screen and the restore ───────────────────────────────────────────────────────

@Composable
fun TestBackupScreen(vm: BackupOpenViewModel, picker: PickerGuard, onBack: () -> Unit) {
    HideKeyboardOnLeave()
    DisposableEffect(vm) { onDispose { vm.reset() } }
    ScreenScaffold(stringResource(R.string.tb_title), onBack) {
        Body(stringResource(R.string.tb_intro))
        OpenFlow(vm, picker, selectable = false)
    }
}

/**
 * Pick a file, type its password, then each wallet with its seal. [selectable] adds a check box to each wallet that can be
 * restored; [below] draws what follows the list (the restore button).
 */
@Composable
fun OpenFlow(vm: BackupOpenViewModel, picker: PickerGuard, selectable: Boolean, below: @Composable (OpenState) -> Unit = {}) {
    val st = vm.observe()
    val context = LocalContext.current
    val offMain = rememberOffMain()
    var password by remember { mutableStateOf("") }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        picker.end()
        if (uri != null) offMain { val (bytes, big) = readFile(context, uri); vm.fileChosen(bytes, big) }
    }
    when (st.phase) {
        OpenPhase.PICK -> PinnedBottom { AppButton(stringResource(R.string.tb_choose_file), { picker.begin(); open.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth()) }
        OpenPhase.PASSWORD -> {
            val passwordFocus = rememberFieldFocus(true)
            Body(stringResource(R.string.tb_password_body))
            AppField(password, { password = it }, stringResource(R.string.bf_password_field), password = true, focus = passwordFocus)
            ErrorText(openErrorText(st.error))
            PinnedBottom {
                AppButton(
                    stringResource(R.string.tb_open),
                    { val p = password; password = ""; offMain { vm.open(p) } },
                    Modifier.fillMaxWidth(), password.isNotEmpty(),
                )
                QuietButton(stringResource(R.string.tb_again), { password = ""; vm.reset() }, Modifier.fillMaxWidth())
            }
        }
        OpenPhase.WORKING -> {
            KeepScreenOn()
            WorkingNote(stringResource(R.string.tb_working))
        }
        OpenPhase.SHOWN -> {
            Body(stringResource(R.string.tb_shown))
            Muted(stringResource(R.string.tb_created, st.created))
            if (st.attachmentsDamaged > 0) ErrorText(pluralText(R.plurals.tb_sheets_damaged, st.attachmentsDamaged, st.attachmentsDamaged))
            if (selectable && st.views.any { it.restorable && it.onPhone == null && vm.needsNewerAndroid(it) }) WarningCard(stringResource(R.string.bf_level_one_refused))
            st.views.forEach { v -> WalletCard(v, selectable, v.index in st.selected, vm.needsNewerAndroid(v)) { vm.toggle(v.index) } }
            PinnedBottom {
                below(st)
                QuietButton(stringResource(R.string.tb_again), { vm.reset() }, Modifier.fillMaxWidth())
            }
        }
        OpenPhase.FAILED -> {
            ErrorText(openErrorText(st.error))
            PinnedBottom { AppButton(stringResource(R.string.tb_again), { vm.reset() }, Modifier.fillMaxWidth()) }
        }
    }
}

@Composable
private fun WalletCard(v: BackupWalletView, selectable: Boolean, checked: Boolean, refused: Boolean, onToggle: () -> Unit) {
    val tickable = v.restorable && !refused
    val level = ColdLevel.values().first { it.number == v.coldLevel }
    InfoCard {
        Row(
            Modifier.fillMaxWidth().then(if (selectable && tickable) Modifier.clickable(onClick = onToggle) else Modifier),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (selectable) Checkbox(checked = checked && tickable, onCheckedChange = { onToggle() }, enabled = tickable)
            androidx.compose.foundation.layout.Column {
                Text(v.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                Muted(
                    stringResource(
                        R.string.tb_wallet_meta, levelName(level),
                        stringResource(if (v.kind == BackupKind.WORDS) R.string.bf_kind_words else R.string.bf_kind_watch),
                        if (v.kind == BackupKind.WORDS) stringResource(R.string.tb_words_count, v.wordCount) else stringResource(R.string.tb_no_words),
                    ),
                )
            }
        }
        val seal = v.seal
        if (seal != null) SealLine(seal, SealSizes.ADDRESS)
        if (v.sealState == SealState.HIDDEN_25TH) Text(stringResource(R.string.tb_seal_hidden), color = MaterialTheme.colorScheme.onSurface)
        if (v.kind == BackupKind.WATCH) {
            val shape = v.paper
            when {
                v.sealState == SealState.BAD_SHAPE -> Unit
                shape != null -> Muted(stringResource(if (shape.uses25thWord) R.string.tb_l2_note_25 else R.string.tb_l2_note, shape.wordCount))
                v.coldLevel == 2 -> Muted(stringResource(R.string.tb_l2_old_note))
                else -> Muted(stringResource(R.string.tb_watch_note))
            }
        }
        if (v.attachments.isNotEmpty()) {
            Muted(stringResource(R.string.tb_sheets_title))
            v.attachments.forEach { a ->
                val kind = stringResource(if (a.kind == AttachmentKind.WORDS) R.string.tb_sheet_words else R.string.tb_sheet_standard)
                Text(stringResource(R.string.tb_sheet_line, kind, a.name, (a.bytes + 1023) / 1024), color = MaterialTheme.colorScheme.onSurface)
            }
            if (v.attachments.any { it.kind == AttachmentKind.WORDS }) Muted(stringResource(R.string.tb_sheet_words_warn))
        }
        if (!v.restorable) ErrorText(stringResource(if (v.sealState == SealState.BAD_SHAPE) R.string.tb_bad_shape else R.string.tb_bad_record))
        val here = v.onPhone
        when {
            here != null -> Text(stringResource(R.string.tb_on_phone, here), color = MaterialTheme.colorScheme.onSurface)
            v.sealState == SealState.HIDDEN_25TH -> Muted(stringResource(R.string.tb_on_phone_unknown))
            else -> Muted(stringResource(R.string.tb_not_on_phone))
        }
    }
}

/**
 * The passive backup-freshness indicator: whether the mutable data (address book, notes, frozen coins) has changed since the
 * last backup, framed low-stakes (never "at risk"). The "when" is a block height, clock-free; a date is added only when the
 * device clock is trusted. There is no "N days ago" and no time-based nagging.
 */
@Composable
private fun BackupFreshnessCard(f: BackupFreshnessState) {
    val locale = currentLocale()
    val status = when (f.status) {
        BackupFreshnessStatus.NEVER -> stringResource(R.string.bf_fresh_never)
        BackupFreshnessStatus.UP_TO_DATE -> stringResource(R.string.bf_fresh_uptodate)
        BackupFreshnessStatus.CHANGED -> stringResource(R.string.bf_fresh_changed, f.changedCategories)
        BackupFreshnessStatus.UNCONFIRMED -> stringResource(R.string.bf_fresh_unconfirmed)
    }
    InfoCard {
        Body(status)
        val height = f.whenHeight
        if (height != null) {
            val blk = String.format(java.util.Locale.ROOT, "%,d", height)
            val stamp = f.whenStamp
            if (stamp != null) {
                val date = formatDate(
                    java.time.Instant.ofEpochMilli(stamp).atZone(java.time.ZoneId.systemDefault()).toLocalDate(), locale,
                )
                Muted(stringResource(R.string.bf_fresh_when_both, date, blk))
            } else {
                Muted(stringResource(R.string.bf_fresh_when_block, blk))
            }
        }
    }
}
