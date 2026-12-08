// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.vm.MoveBannerState

/**
 * On the old wallet while its coins are moving to a fresh level 3 wallet. While coins are proven it only says so. When the
 * move is proven it offers Erase, or to keep the wallet for watching only (typed PIN or password; a level 1 wallet's words go then).
 */
@Composable
fun MoveBanner(state: MoveBannerState, onErase: () -> Unit, onFinish: (String) -> UnlockResult, onCancel: (String) -> UnlockResult) {
    if (state == MoveBannerState.NONE) return
    // 0 none, 1 keep for watching, 2 cancel the move
    var open by remember { mutableIntStateOf(0) }
    var secret by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf<UnlockResult?>(null) }
    val offMain = rememberOffMain()
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.tertiaryContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(if (state == MoveBannerState.WAITING) R.string.move_banner_waiting else R.string.move_banner_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            if (state == MoveBannerState.CAN_FINISH) {
                QuietButton(stringResource(R.string.move_keep_watching), { secret = ""; failure = null; open = 1 }, Modifier.fillMaxWidth())
                QuietButton(stringResource(R.string.move_erase), onErase, Modifier.fillMaxWidth())
            }
            QuietButton(stringResource(R.string.move_cancel), { secret = ""; failure = null; open = 2 }, Modifier.fillMaxWidth())
        }
    }
    if (open != 0) {
        val keep = open == 1
        AlertDialog(
            onDismissRequest = { secret = ""; open = 0 },
            title = { Text(stringResource(if (keep) R.string.move_keep_watching else R.string.move_cancel)) },
            text = {
                DialogColumn {
                    Text(stringResource(if (keep) R.string.move_keep_body else R.string.move_cancel_body))
                    AppField(secret, { secret = it; failure = null }, stringResource(R.string.pin_or_password), password = true, kind = FieldKind.PASSWORD)
                    failure?.let {
                        ErrorText(stringResource(if (it == UnlockResult.NotVerified) R.string.move_error_not_verified else R.string.error_password_wrong))
                    }
                }
            },
            confirmButton = {
                QuietButton(stringResource(if (keep) R.string.move_keep_confirm else R.string.move_cancel_confirm), {
                    val typed = secret
                    offMain {
                        val r = if (keep) onFinish(typed) else onCancel(typed)
                        failure = r.takeIf { it != UnlockResult.Ok }
                        if (r == UnlockResult.Ok) { secret = ""; open = 0 }
                    }
                }, enabled = secret.isNotEmpty())
            },
            dismissButton = { QuietButton(stringResource(R.string.cancel), { secret = ""; open = 0 }) },
        )
    }
}
