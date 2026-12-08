// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.data.StorageProblem

/** The plain sentence for stored data that cannot be opened. It is never shown as a wrong PIN. */
@Composable
fun storageProblemText(p: StorageProblem?): String = stringResource(
    when (p) {
        StorageProblem.NEWER_VERSION -> R.string.error_storage_newer
        StorageProblem.BUSY -> R.string.error_storage_busy
        else -> R.string.error_storage_lost
    },
)

/**
 * The way out when the stored data cannot be opened on this phone: erase it and restore from the recovery words. It takes the
 * typed word ERASE; when wallets exist that can still be read, it also takes the PIN or password.
 */
@Composable
fun EraseUnreadable(needsSecret: Boolean, error: String?, onErase: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var phrase by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    val offMain = rememberOffMain()
    val word = stringResource(R.string.erase_phrase)
    QuietButton(stringResource(R.string.cannot_open_erase), { open = true })
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false; phrase = ""; secret = "" },
            title = { Heading(stringResource(R.string.cannot_open_erase)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppField(phrase, { phrase = it }, stringResource(R.string.erase_phrase_label))
                    if (!needsSecret) Body(stringResource(R.string.cannot_open_erase_lock))
                    Body(stringResource(R.string.cannot_open_erase_body, word))
                    if (needsSecret) {
                        Muted(stringResource(R.string.cannot_open_erase_secret))
                        AppField(secret, { secret = it }, stringResource(R.string.pin_or_password), password = true)
                    }
                    ErrorText(error)
                }
            },
            confirmButton = {
                DangerButton(
                    stringResource(R.string.cannot_open_erase_go),
                    { val typed = secret; secret = ""; offMain { onErase(if (needsSecret) typed else null) } },
                    enabled = phrase.trim() == word && (!needsSecret || secret.isNotEmpty()),
                )
            },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { open = false; phrase = ""; secret = "" }) },
        )
    }
}
