// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import io.github.rexstarbsv.simplysats.core.print.SheetTexts
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.backup.PickerGuard
import io.github.rexstarbsv.simplysats.core.print.Paper
import io.github.rexstarbsv.simplysats.core.vm.PdfError
import io.github.rexstarbsv.simplysats.core.vm.PdfPhase
import io.github.rexstarbsv.simplysats.core.vm.PdfSaveViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** US Letter where it is the usual paper (North America and a few more), A4 everywhere else. The user can change it. */
fun defaultPaper(): Paper = when (java.util.Locale.getDefault().country) {
    "US", "CA", "MX", "CL", "CO", "VE", "PH" -> Paper.LETTER
    else -> Paper.A4
}

/** The texts of one language's `sheet_*` strings, read by name from the resources the context holds. */
private fun sheetGetter(context: android.content.Context): (String) -> String = { name ->
    context.getString(context.resources.getIdentifier(name, "string", context.packageName))
}

/**
 * The printed sheet and the PDF use the language of the screen when the PDF writer can print every character of it (German,
 * Spanish, French, Portuguese) and English otherwise (Japanese, Russian, Chinese): see [SheetTexts.forLanguage].
 */
@Composable
fun rememberSheetTexts(): SheetTexts {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(configuration) { SheetTexts.forLanguage(sheetGetter(context)) }
}

/** One line, in the user's language, saying the sheet and the PDF are in English: shown only when they are. */
@Composable
fun PaperLanguageNote() {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val english = remember(configuration) { !SheetTexts.followsAppLanguage(sheetGetter(context)) }
    if (english) Muted(stringResource(R.string.paper_english_note))
}

@Composable
fun paperName(p: Paper): String = stringResource(if (p == Paper.A4) R.string.pdf_paper_a4 else R.string.pdf_paper_letter)

/** The A4 / US Letter choice, shared by Save as PDF and the backup file. */
@Composable
fun PaperChoice(current: Paper, onPick: (Paper) -> Unit) {
    Muted(stringResource(R.string.pdf_paper))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (p in Paper.values()) {
            if (p == current) AppButton(paperName(p), { onPick(p) }) else QuietButton(paperName(p), { onPick(p) })
        }
    }
}

private fun deleteQuietly(context: android.content.Context, uri: Uri) {
    try { DocumentsContract.deleteDocument(context.contentResolver, uri) } catch (e: Exception) { /* the user can delete it */ }
}

/**
 * "Save as PDF" for the standard sheet or one receive card: a plain note, the paper, the system file picker (a new
 * document named by the view model), and the cloud-folder warning. The PDF is made when the place is chosen and not kept.
 */
@Composable
fun SaveAsPdf(vm: PdfSaveViewModel, picker: PickerGuard, receiveCard: Boolean = false) {
    val st = vm.observe()
    val context = LocalContext.current
    var target by remember { mutableStateOf<Uri?>(null) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        picker.end()
        if (uri != null) {
            target = uri
            vm.locationChosen(uri.authority)
        } else {
            vm.pickCancelled()
        }
    }
    LaunchedEffect(st.phase) {
        if (st.phase == PdfPhase.WRITING) {
            val ok = withContext(Dispatchers.IO) {
                val uri = target ?: return@withContext false
                val bytes = vm.bytes() ?: return@withContext null
                try {
                    val out = context.contentResolver.openOutputStream(uri, "wt") ?: return@withContext false
                    out.use { it.write(bytes); it.flush() }
                    true
                } catch (e: Exception) {
                    false
                }
            }
            if (ok != null) vm.written(ok)
            target = null
        }
    }
    when (st.phase) {
        PdfPhase.IDLE, PdfPhase.DONE, PdfPhase.FAILED -> {
            if (st.phase == PdfPhase.IDLE) {
                Muted(stringResource(R.string.pdf_intro))
                PaperLanguageNote()
            }
            if (st.phase == PdfPhase.DONE) Body(stringResource(R.string.pdf_done))
            if (st.phase == PdfPhase.FAILED) {
                ErrorText(
                    stringResource(
                        when (st.error) {
                            PdfError.NOT_AVAILABLE -> R.string.pdf_fail_unavailable
                            PdfError.SECRET -> R.string.pdf_fail_secret
                            else -> R.string.pdf_fail_write
                        },
                    ),
                )
            }
            QuietButton(stringResource(R.string.pdf_save), { vm.begin() }, Modifier.fillMaxWidth())
        }
        PdfPhase.NOTE -> {
            WarningCard(stringResource(if (receiveCard) R.string.pdf_note_receive else R.string.pdf_note))
            PaperChoice(st.paper) { vm.setPaper(it) }
            PinnedBottom {
                AppButton(
                    stringResource(R.string.pdf_choose_place),
                    { vm.continueFromNote(); picker.begin(); create.launch(vm.state.suggestedName) },
                    Modifier.fillMaxWidth(),
                )
                QuietButton(stringResource(R.string.cancel), { vm.reset() }, Modifier.fillMaxWidth())
            }
        }
        PdfPhase.LOCATION -> Muted(stringResource(R.string.pdf_writing))
        PdfPhase.CLOUD_WARNING -> {
            Heading(stringResource(R.string.pdf_cloud_title))
            WarningCard(stringResource(R.string.pdf_cloud_body))
            PinnedBottom {
                AppButton(
                    stringResource(R.string.bf_cloud_back),
                    { target?.let { deleteQuietly(context, it) }; target = null; vm.cloudBack(); picker.begin(); create.launch(vm.state.suggestedName) },
                    Modifier.fillMaxWidth(),
                )
                QuietButton(stringResource(R.string.bf_cloud_go), { vm.cloudAccepted() }, Modifier.fillMaxWidth())
            }
        }
        PdfPhase.WRITING -> {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.primaryContainer,
            )
            Body(stringResource(R.string.pdf_writing))
        }
    }
}
