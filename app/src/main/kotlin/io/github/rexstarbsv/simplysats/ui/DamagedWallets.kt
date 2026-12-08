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
import io.github.rexstarbsv.simplysats.core.vm.HomeState
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.UnlockError

/** The wallets that cannot be opened on this phone, each with what to do and an erase that takes the typed PIN or password. */
@Composable
fun DamagedWallets(vm: HomeViewModel, st: HomeState) {
    var secret by remember { mutableStateOf("") }
    val offMain = rememberOffMain()
    AlertDialog(
        onDismissRequest = { secret = ""; vm.closeDamaged() },
        title = { Heading(stringResource(R.string.damaged_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                st.damaged.forEach { d ->
                    Body(
                        stringResource(
                            when (d.problem) {
                                StorageProblem.NEWER_VERSION -> R.string.damaged_newer
                                StorageProblem.BUSY -> R.string.damaged_busy
                                StorageProblem.LOST -> R.string.damaged_lost
                            },
                        ),
                    )
                    if (d.problem == StorageProblem.LOST) {
                        QuietButton(stringResource(R.string.damaged_erase), { val typed = secret; secret = ""; offMain { vm.eraseDamaged(d.id, typed) } }, enabled = secret.isNotEmpty())
                    }
                }
                if (st.damaged.any { it.problem == StorageProblem.LOST }) {
                    AppField(secret, { secret = it }, stringResource(R.string.pin_or_password), password = true)
                }
                ErrorText(
                    when (st.damagedError) {
                        UnlockError.WRONG -> stringResource(R.string.error_password_wrong)
                        UnlockError.THROTTLED -> stringResource(R.string.error_throttled, st.damagedWait)
                        UnlockError.STORAGE, UnlockError.UNAVAILABLE -> storageProblemText(st.damagedProblem)
                        null -> null
                    },
                )
            }
        },
        confirmButton = { QuietButton(stringResource(R.string.done), { secret = ""; vm.closeDamaged() }) },
    )
}
