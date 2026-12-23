// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.backup.BackupFormat
import io.github.rexstarbsv.simplysats.core.backup.BackupPayee
import io.github.rexstarbsv.simplysats.core.model.FieldKind
import io.github.rexstarbsv.simplysats.core.vm.AddressBookViewModel
import io.github.rexstarbsv.simplysats.ui.theme.LocalSatsColors

/**
 * The saved payees of the current wallet: a list to look at, with Add, and a tap to change or remove one. No secret is here
 * (a payee is an address or a PayMail and a name), and the backup carries the same list. The view model only refuses what
 * cannot be kept; the screen clamps what is typed to what the backup accepts, so anything saved here reads back whole.
 */
@Composable
fun AddressBookScreen(vm: AddressBookViewModel, onBack: () -> Unit) {
    val st = vm.observe()
    val haptic = rememberHaptic()
    // null = closed; a payee with a blank value = the Add form; an existing payee = the Edit form.
    var editing by remember { mutableStateOf<BackupPayee?>(null) }
    var adding by remember { mutableStateOf(false) }

    ScreenScaffold(
        stringResource(R.string.more_address_book),
        onBack,
        actions = {
            IconButton(onClick = { adding = true }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.address_book_add))
            }
        },
    ) {
        if (st.payees.isEmpty()) {
            Body(stringResource(R.string.address_book_empty))
        } else {
            for (p in st.payees) {
                PayeeRow(p) { editing = p }
                Divider()
            }
        }
        Muted(stringResource(R.string.address_book_note))
    }

    if (adding) {
        PayeeDialog(
            existing = null,
            onDismiss = { adding = false },
            onSave = { p -> vm.add(p).also { if (it) { adding = false; haptic(Tap.Confirm) } else haptic(Tap.Reject) } },
            onDelete = null,
        )
    }
    editing?.let { old ->
        PayeeDialog(
            existing = old,
            onDismiss = { editing = null },
            onSave = { p -> vm.edit(old, p).also { if (it) { editing = null; haptic(Tap.Confirm) } else haptic(Tap.Reject) } },
            onDelete = { vm.delete(old); editing = null; haptic(Tap.Confirm) },
        )
    }
}

@Composable
private fun PayeeRow(p: BackupPayee, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp)) {
        if (p.label.isNotEmpty()) {
            Text(p.label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
        }
        Text(
            p.value,
            modifier = Modifier.copyOnLongPress(p.value, stringResource(if (p.kind == "address") R.string.copy_address_label else R.string.copy_paymail_label), CopyKind.ADDRESS, onClick),
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = if (p.kind == "address") FontFamily.Monospace else FontFamily.Default,
            color = if (p.label.isEmpty()) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        p.note?.let { Muted(it) }
    }
}

/**
 * Add or change a payee. [existing] is null for Add. Save hands back false when the view model refused it (a payee of the
 * same kind and value is already there, the book is full, or it could not be written); the dialog then stays open with the
 * reason, so nothing typed is lost.
 */
@Composable
private fun PayeeDialog(
    existing: BackupPayee?,
    onDismiss: () -> Unit,
    onSave: (BackupPayee) -> Boolean,
    onDelete: (() -> Unit)?,
) {
    var paymail by remember { mutableStateOf(existing?.kind == "paymail") }
    var value by remember { mutableStateOf(existing?.value ?: "") }
    var label by remember { mutableStateOf(existing?.label ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var failed by remember { mutableStateOf(false) }
    val labelFocus = rememberAutoFocus()

    fun built() = BackupPayee(
        kind = if (paymail) "paymail" else "address",
        value = value.trim().take(BackupFormat.MAX_PAYEE_VALUE),
        label = label.trim().take(BackupFormat.MAX_LABEL),
        note = note.trim().take(BackupFormat.MAX_NOTE).ifEmpty { null },
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (existing == null) R.string.address_book_add else R.string.address_book_edit)) },
        text = {
            DialogColumn {
                AppField(label, { label = it }, stringResource(R.string.address_book_name), focus = null, modifier = Modifier.focusRequester(labelFocus))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KindButton(stringResource(R.string.address_book_kind_address), selected = !paymail) { paymail = false }
                    KindButton(stringResource(R.string.address_book_kind_paymail), selected = paymail) { paymail = true }
                }
                AppField(
                    value, { value = it; failed = false },
                    stringResource(if (paymail) R.string.address_book_paymail else R.string.address_book_address),
                    kind = FieldKind.ADDRESS, mono = !paymail,
                    error = if (failed) stringResource(R.string.address_book_not_saved) else null,
                )
                AppField(note, { note = it }, stringResource(R.string.address_book_note_field), singleLine = false)
            }
        },
        confirmButton = {
            QuietButton(stringResource(R.string.save), { if (value.isNotBlank() && !onSave(built())) failed = true }, enabled = value.isNotBlank())
        },
        dismissButton = {
            if (onDelete != null) QuietButton(stringResource(R.string.address_book_delete), onDelete)
            else QuietButton(stringResource(R.string.cancel), onDismiss)
        },
    )
}

@Composable
private fun KindButton(text: String, selected: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        colors = if (selected) ButtonDefaults.outlinedButtonColors(
            containerColor = LocalSatsColors.current.brand,
            contentColor = LocalSatsColors.current.onBrand,
        ) else ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onBackground),
    ) { Text(text) }
}
