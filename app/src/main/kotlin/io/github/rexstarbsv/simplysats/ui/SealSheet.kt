// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.check.CheckerPrefill
import io.github.rexstarbsv.simplysats.core.model.SealDetails
import io.github.rexstarbsv.simplysats.core.model.SealOrigin
import io.github.rexstarbsv.simplysats.core.model.SealRole

/** Opens the Inkan Checker filled in with a seal's kind and data. Null where the checker cannot be opened (setup, unlock). */
val LocalCheckerOpener = staticCompositionLocalOf<((CheckerPrefill) -> Unit)?> { null }

/** Opens a seal's sheet at screen level. Set by [SealHost]; a seal inside a dialog uses it so its sheet is not boxed in by the dialog window. */
val LocalSealOpener = staticCompositionLocalOf<((SealDetails) -> Unit)?> { null }

/** The guard that keeps the app unlocked while the system save dialog is open. Set by the app root. */
/** Starts the system save dialog for a seal picture. Set by [SealHost], which lives at the app root, so a turn of the phone cannot lose the answer. */
val LocalSealSaver = staticCompositionLocalOf<((io.github.rexstarbsv.simplysats.core.model.Seal) -> Unit)?> { null }

val LocalPickerGuard = staticCompositionLocalOf<io.github.rexstarbsv.simplysats.core.backup.PickerGuard?> { null }

/** Holds the one seal sheet for everything under it, drawn above the dialogs and screens it serves. */
@Composable
fun SealHost(locked: Boolean, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf<SealDetails?>(null) }
    // The sheet is drawn above the route switch, so it would otherwise linger over the lock screen.
    androidx.compose.runtime.LaunchedEffect(locked) { if (locked) shown = null }
    val picker = LocalPickerGuard.current
    val context = androidx.compose.ui.platform.LocalContext.current
    // the launcher is registered here, at the root, and the seal waits in SealSave.pending: after a rotation the answer still lands
    val save = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("image/png")) { uri ->
        picker?.end()
        val seal = SealSave.pending
        SealSave.pending = null
        if (uri != null && seal != null) SealSave.write(context, seal, uri)
        else if (uri != null) SealSave.discard(context, uri)
    }
    val saver: (io.github.rexstarbsv.simplysats.core.model.Seal) -> Unit = { seal -> SealSave.pending = seal; picker?.begin(); save.launch(SealSave.suggestedName(seal)) }
    // the sheet is drawn INSIDE the provider, so its Save image button finds the saver
    androidx.compose.runtime.CompositionLocalProvider(LocalSealOpener provides { shown = it }, LocalSealSaver provides saver) {
        content()
        shown?.let { SealSheet(it) { shown = null } }
    }
}

@Composable
private fun roleName(d: SealDetails): String = when (d.role) {
    SealRole.WALLET -> stringResource(R.string.seal_kind_wallet)
    SealRole.ADDRESS -> stringResource(R.string.seal_kind_address)
    SealRole.SIGNER -> stringResource(R.string.seal_kind_signer)
    SealRole.RELEASE -> stringResource(R.string.seal_kind_release)
    null -> stringResource(R.string.seal_kind_other, d.seal.kind)
}

@Composable
private fun originText(d: SealDetails): String = when (d.origin) {
    SealOrigin.ACCOUNT_KEY -> stringResource(R.string.seal_from_account)
    SealOrigin.ADDRESS_TEXT -> {
        val subject = d.subject
        if (subject != null) stringResource(R.string.seal_from_address, subject) else stringResource(R.string.seal_from_address_plain)
    }
    SealOrigin.SIGNER_KEY -> stringResource(R.string.seal_from_signer)
    SealOrigin.FILE_HASH -> stringResource(R.string.seal_from_file)
    null -> stringResource(R.string.seal_from_other)
}

/**
 * The seal large with what it is: its kind and cell count, the short code, the full 64-hex anchor, what it was computed from, and one
 * line on how to compare it. The picture is the engine's own pixels, never tinted. Seals elsewhere stay small.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SealSheet(details: SealDetails, onClose: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        SealSheetContent(details, onClose)
    }
}

@Composable
fun SealSheetContent(details: SealDetails, onClose: () -> Unit) {
    Column(
        // The sheet is drawn edge to edge: keep the Close button above the on-screen navigation buttons.
        Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberProbedScroll("SealSheet1")).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(roleName(details), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onSurface)
        var actions by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        val context = androidx.compose.ui.platform.LocalContext.current
        val actionsLabel = stringResource(R.string.seal_actions_label)
        val saver = LocalSealSaver.current
        SealPicture(
            details.seal, 200.dp,
            Modifier.longPressActions(actionsLabel) { actions = true },
        )
        if (actions) {
            AlertDialog(
                onDismissRequest = { actions = false },
                title = { Text(details.shortCode) },
                text = {
                    DialogColumn(12.dp) {
                        Text(stringResource(R.string.seal_actions_body))
                        AppButton(stringResource(R.string.seal_copy_code), { actions = false; AddressClipboard.copy(context, details.seal.fullCode, CopyKind.PRIVATE) }, Modifier.fillMaxWidth())
                        AppButton(stringResource(R.string.seal_share_image), { actions = false; SealShare.share(context, details.seal) }, Modifier.fillMaxWidth())
                        if (saver != null) AppButton(stringResource(R.string.seal_save_image), { actions = false; saver(details.seal) }, Modifier.fillMaxWidth())
                    }
                },
                confirmButton = { QuietButton(stringResource(R.string.cancel), { actions = false }, Modifier.fillMaxWidth()) },
            )
        }
        Text(
            details.shortCode,
            style = MaterialTheme.typography.bodyLarge,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
        )
        // the two buttons sit right under the picture and the code, so they are in reach without scrolling
        val open = LocalCheckerOpener.current
        val prefill = details.checkerPrefill
        if (open != null && prefill != null) {
            AppButton(stringResource(R.string.seal_open_checker), { onClose(); open(prefill) }, Modifier.fillMaxWidth())
        }
        AppButton(stringResource(R.string.close), onClose, Modifier.fillMaxWidth())
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Muted(stringResource(R.string.checker_kind))
            Text(
                "${details.kind.ifEmpty { stringResource(R.string.checker_kind_default) }}, ${stringResource(R.string.checker_cells, details.cells)}",
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Muted(stringResource(R.string.seal_anchor_label))
            Text(
                details.anchorGroups,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Muted(stringResource(R.string.seal_from_label))
            Text(originText(details), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            val data = details.data
            if (data != null) {
                Muted(stringResource(R.string.seal_recreate_label))
                Text(stringResource(R.string.seal_recreate_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                Muted(stringResource(R.string.seal_recreate_data))
                Text(data, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface)
                if (details.role == SealRole.WALLET) Muted(stringResource(R.string.seal_data_public_wallet))
            }
            Muted(stringResource(R.string.seal_compare))
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Modifier.longPressActions(label: String, onLong: () -> Unit): Modifier =
    this.combinedClickable(onLongClickLabel = label, onLongClick = onLong, onClick = {})
        .semantics { customActions = listOf(CustomAccessibilityAction(label) { onLong(); true }) }
