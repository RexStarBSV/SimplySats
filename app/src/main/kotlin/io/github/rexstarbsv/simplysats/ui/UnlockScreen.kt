// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.data.StorageProblem
import io.github.rexstarbsv.simplysats.core.data.UnreadableKind
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.vm.LockScreenError
import io.github.rexstarbsv.simplysats.core.vm.LockScreenViewModel

/**
 * The lock screen: the typed PIN or password always works. The fingerprint button shows only where the view model
 * offers it (on, secret typed since this run began, fewer than 5 failed tries) and [onFingerprint] runs the phone's prompt.
 */
@Composable
fun UnlockScreen(vm: LockScreenViewModel, onFingerprint: () -> Unit) {
    val st = vm.observe()
    var secret by remember { mutableStateOf("") }
    val pin = vm.kind == LockKind.PIN
    val offMain = rememberOffMain()
    val focus = rememberFieldFocus(true)
    val haptic = rememberHaptic()
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val watcher = androidx.lifecycle.LifecycleEventObserver { _, event -> if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) secret = "" }
        owner.lifecycle.addObserver(watcher)
        onDispose { owner.lifecycle.removeObserver(watcher) }
    }
    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(st.error) { if (st.error == LockScreenError.WRONG) haptic(Tap.Reject) }
    LaunchedEffect(st.fingerprintOffered) { if (st.fingerprintOffered) onFingerprint() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        CenteredScroll(horizontalAlignment = androidx.compose.ui.Alignment.Start) {
            Text(stringResource(R.string.unlock_title_screen), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onBackground)
            Body(stringResource(R.string.unlock_body))
            AppField(secret, { secret = it }, stringResource(R.string.pin_or_password), password = !pin, numeric = pin, focus = focus)
            ErrorText(
                when (st.error) {
                    LockScreenError.WRONG -> stringResource(R.string.error_password_wrong)
                    LockScreenError.THROTTLED -> stringResource(R.string.error_throttled, st.waitSeconds)
                    LockScreenError.FINGERPRINT_OFF -> stringResource(R.string.error_fingerprint_off)
                    LockScreenError.STORAGE -> storageProblemText(st.problem)
                    null -> null
                },
            )
            if (st.error == LockScreenError.STORAGE && st.problem == StorageProblem.LOST) {
                // looked at once per answer: it reads two small files and asks the Keystore once
                val kind = remember(st.error, st.problem) { vm.unreadableKind }
                if (kind == UnreadableKind.LOCK_RETRY) Body(stringResource(R.string.lock_retry))
                if (kind == UnreadableKind.LOCK_LOST) EraseUnreadable(needsSecret = false, error = null) { vm.eraseUnreadable() }
            }
            PinnedBottom {
                AppButton(stringResource(R.string.unlock), { val typed = secret; secret = ""; offMain { vm.submit(typed) } }, Modifier.fillMaxWidth(), secret.isNotEmpty())
                if (st.fingerprintOffered) AppButton(stringResource(R.string.unlock_fingerprint), onFingerprint, Modifier.fillMaxWidth())
            }
        }
    }
}
