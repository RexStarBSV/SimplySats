// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.explorer.ExplorerLink
import io.github.rexstarbsv.simplysats.core.explorer.ExplorerSettings

/** What the settings menu shows under the name: the explorer's site name while on, Off otherwise. */
@Composable
fun explorerMenuValue(settings: ExplorerSettings): String =
    if (settings.enabled) ExplorerLink.hostOf(settings.template).orEmpty() else stringResource(R.string.setting_off)

@Composable
private fun explorerProblemText(p: ExplorerLink.Problem): String = stringResource(
    when (p) {
        ExplorerLink.Problem.EMPTY, ExplorerLink.Problem.NOT_HTTPS_OR_ONION -> R.string.explorer_err_scheme
        ExplorerLink.Problem.TOO_LONG, ExplorerLink.Problem.BAD_CHARACTERS -> R.string.explorer_err_chars
        ExplorerLink.Problem.BAD_HOST -> R.string.explorer_err_host
        ExplorerLink.Problem.NO_TXID, ExplorerLink.Problem.TXID_REPEATED, ExplorerLink.Problem.TXID_IN_HOST -> R.string.explorer_err_txid
        ExplorerLink.Problem.OTHER_PLACEHOLDER -> R.string.explorer_err_placeholder
        ExplorerLink.Problem.HAS_ID -> R.string.explorer_err_has_id
    },
)

/**
 * The block explorer setting. It says, before anything is saved, what the explorer learns. Saving turns the lookup on;
 * nothing is contacted by this dialog, only by the Open in explorer button on a transaction, one tap at a time.
 */
@Composable
fun ExplorerDialog(settings: ExplorerSettings, onClose: () -> Unit) {
    var draft by remember { mutableStateOf(settings.template) }
    var on by remember { mutableStateOf(settings.enabled) }
    var problem by remember { mutableStateOf<ExplorerLink.Problem?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.setting_explorer)) },
        text = {
            DialogColumn {
                Body(stringResource(R.string.explorer_explain))
                AppField(draft, { draft = it; problem = null }, stringResource(R.string.explorer_template_field), mono = true, keyboard = androidx.compose.ui.text.input.KeyboardType.Uri, autoCorrect = false, singleLine = false)
                ErrorText(problem?.let { explorerProblemText(it) })
            }
        },
        confirmButton = {
            QuietButton(stringResource(R.string.explorer_turn_on), {
                problem = settings.turnOn(draft)
                if (problem == null) onClose()
            })
        },
        dismissButton = {
            if (on) QuietButton(stringResource(R.string.explorer_turn_off), { settings.turnOff(); on = false; onClose() })
            else QuietButton(stringResource(R.string.close), onClose)
        },
    )
}
