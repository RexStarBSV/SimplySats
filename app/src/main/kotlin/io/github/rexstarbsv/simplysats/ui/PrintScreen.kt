// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.vm.PrintError
import io.github.rexstarbsv.simplysats.core.vm.PrintPhase
import io.github.rexstarbsv.simplysats.core.vm.PrintViewModel
import io.github.rexstarbsv.simplysats.core.backup.PrintGuard
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.print.startPrint

@Composable
fun PrintScreen(vm: PrintViewModel, printJob: PrintGuard, onBack: () -> Unit,
                savePdf: @Composable () -> Unit = {}) {
    val st = vm.observe()
    val context = LocalContext.current
    DisposableEffect(vm) { onDispose { vm.reset() } }
    var typed by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    val jobSheet = stringResource(R.string.print_job_sheet)
    val jobSecret = stringResource(R.string.print_job_secret)

    ScreenScaffold(stringResource(R.string.print_title), onBack) {
        Body(stringResource(R.string.print_intro))
        if (!vm.receiveWaiting) Muted(stringResource(R.string.print_intro_receive))
        if (vm.wallet.hasPassphrase) Muted(stringResource(R.string.print_intro_passphrase))
        PaperLanguageNote()
        if (vm.receiveWaiting) Muted(stringResource(if (vm.receiveScanHeld) R.string.receive_held_neutral else R.string.receive_waiting))
        val secretButtons = st.phase == PrintPhase.CONFIRM || st.phase == PrintPhase.PASSWORD || st.phase == PrintPhase.PDF_NOTICE || st.phase == PrintPhase.DONE
        val printSheet: @Composable () -> Unit = {
            AppButton(
                stringResource(R.string.print_button),
                {
                    // The system print UI is another app's activity on top of this one: hold the
                    // print guard (longer than the picker's) so onBackground() does not take this
                    // screen away underneath the job.
                    printJob.tryStart(secret = false) {
                        startPrint(context, jobSheet, vm.standardJob()) { printJob.finish() }
                        true
                    }
                },
                Modifier.fillMaxWidth(),
            )
        }
        if (secretButtons) printSheet() else PinnedBottom { printSheet() }
        savePdf()
        Divider()
        Heading(stringResource(R.string.print_secret_title))
        when (st.phase) {
            PrintPhase.MENU -> {
                if (vm.canPrintSecret) {
                    Muted(stringResource(R.string.print_secret_off))
                    QuietButton(stringResource(R.string.print_secret_start), { typed = ""; password = ""; passphrase = ""; vm.beginSecret() })
                } else {
                    Muted(stringResource(R.string.print_secret_unavailable))
                }
            }
            PrintPhase.CONFIRM -> {
                WarningCard(stringResource(R.string.print_secret_warning))
                Body(stringResource(R.string.print_secret_type, PrintViewModel.CONFIRM_PHRASE))
                AppField(typed, { typed = it }, stringResource(R.string.erase_phrase_label))
                ErrorText(printError(st.error, st.waitSeconds))
                PinnedBottom {
                    DangerButton(stringResource(R.string.print_secret_continue), { vm.confirm(typed) }, Modifier.fillMaxWidth(), typed.isNotEmpty())
                    QuietButton(stringResource(R.string.cancel), { vm.reset() }, Modifier.fillMaxWidth())
                }
            }
            PrintPhase.PASSWORD -> {
                val pin = vm.lockKind == LockKind.PIN
                val offMain = rememberOffMain()
                Body(stringResource(R.string.print_password_intro))
                AppField(password, { password = it }, stringResource(R.string.pin_or_password), password = !pin, numeric = pin)
                if (vm.needsPassphrase) {
                    Muted(stringResource(R.string.print_passphrase_intro))
                    AppField(passphrase, { passphrase = it }, stringResource(R.string.passphrase), password = true, kind = FieldKind.PASSPHRASE)
                }
                ErrorText(printError(st.error, st.waitSeconds))
                PinnedBottom {
                    DangerButton(
                        stringResource(R.string.unlock),
                        {
                            val typed = password
                            val word = passphrase
                            password = ""
                            passphrase = ""
                            offMain { vm.unlock(typed, word) }
                        },
                        Modifier.fillMaxWidth(), password.isNotEmpty(),
                    )
                    QuietButton(stringResource(R.string.cancel), { vm.reset() }, Modifier.fillMaxWidth())
                }
            }
            PrintPhase.PDF_NOTICE -> {
                PinnedBottom {
                    WarningCard(stringResource(R.string.print_pdf_notice))
                    DangerButton(
                        stringResource(R.string.print_open_dialog),
                        {
                            // The secret sheet is the one that crashed: leaving this screen
                            // disposes the view model, and the framework then asks for a
                            // document the view model no longer holds.
                            printJob.tryStart(secret = true, onFail = { vm.reset() }) {
                                if (!vm.startPrinting()) return@tryStart false
                                val sheet = startPrint(context, jobSecret, { paper -> vm.secretDocument(paper) }) {
                                    printJob.finish(); vm.finished()
                                }
                                printJob.onLock(sheet::drop)
                                true
                            }
                        },
                        Modifier.fillMaxWidth(),
                    )
                    QuietButton(stringResource(R.string.cancel), { vm.reset() }, Modifier.fillMaxWidth())
                }
            }
            PrintPhase.PRINTING -> Muted(stringResource(R.string.print_in_progress))
            PrintPhase.DONE -> {
                PinnedBottom {
                    WarningCard(stringResource(R.string.print_done_reminder))
                    AppButton(stringResource(R.string.print_done), { typed = ""; vm.reset() }, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun printError(e: PrintError?, wait: Int): String? = when (e) {
    PrintError.PHRASE -> stringResource(R.string.error_phrase)
    PrintError.PASSWORD_WRONG -> stringResource(R.string.error_password_wrong)
    PrintError.PASSPHRASE_WRONG -> stringResource(R.string.print_passphrase_wrong)
    PrintError.PASSPHRASE_EMPTY -> stringResource(R.string.print_passphrase_empty)
    PrintError.THROTTLED -> pluralText(R.plurals.error_throttled, wait)
    PrintError.NO_PASSWORD -> stringResource(R.string.print_no_password)
    PrintError.NOT_AVAILABLE -> stringResource(R.string.print_secret_unavailable)
    PrintError.STORAGE -> stringResource(R.string.error_storage_lost)
    null -> null
}
