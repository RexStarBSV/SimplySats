// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu as MaterialDropdownMenu
import androidx.compose.material3.AlertDialog as MaterialAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet as MaterialModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog as ComposeDialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import io.github.rexstarbsv.simplysats.app.ScreenGuard

/**
 * Every window the app opens besides its activities goes through here: a dialog, a bottom sheet or a popup menu hides
 * other apps' overlays and drops touches while it is covered, like the activity under it.
 */
@Composable
fun GuardWindow() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.parent as? DialogWindowProvider)?.window
        if (window != null) ScreenGuard.protectDialog(window, view.context) else ScreenGuard.protectView(view)
        onDispose { }
    }
}

/**
 * Sheets and menus are popup windows, where Android only drops fully covered touches. This drops partly covered ones too
 * and shows the notice, as in a dialog.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Modifier.dropCoveredTouches(): Modifier {
    val ctx = LocalView.current.context
    return pointerInteropFilter { ScreenGuard.dropped(it, ctx) }
}

@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
) {
    MaterialAlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = { GuardWindow(); confirmButton() },
        dismissButton = dismissButton,
        title = title,
        text = text,
    )
}

@Composable
fun Dialog(onDismissRequest: () -> Unit, properties: DialogProperties = DialogProperties(), content: @Composable () -> Unit) {
    ComposeDialog(onDismissRequest = onDismissRequest, properties = properties) {
        GuardWindow()
        content()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModalBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberModalBottomSheetState(),
    containerColor: Color,
    content: @Composable ColumnScope.() -> Unit,
) {
    MaterialModalBottomSheet(onDismissRequest = onDismissRequest, sheetState = sheetState, containerColor = containerColor) {
        GuardWindow()
        Column(Modifier.fillMaxWidth().dropCoveredTouches()) { content() }
    }
}

@Composable
fun DropdownMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    MaterialDropdownMenu(expanded = expanded, onDismissRequest = onDismissRequest) {
        GuardWindow()
        Column(Modifier.dropCoveredTouches()) { content() }
    }
}
