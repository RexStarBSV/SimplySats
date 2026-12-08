// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.rexstarbsv.simplysats.R
import io.github.rexstarbsv.simplysats.core.guard.CopyVerdict
import io.github.rexstarbsv.simplysats.core.guard.CopyWhy

@Composable
fun copyWhyText(why: CopyWhy): String = stringResource(
    when (why) {
        CopyWhy.OTHER_SPACE -> R.string.copy_guard_why_other_space
        CopyWhy.PACKAGE_NAME -> R.string.copy_guard_why_package
        CopyWhy.DATA_FOLDER -> R.string.copy_guard_why_data_folder
        CopyWhy.APP_FILE -> R.string.copy_guard_why_app_file
        CopyWhy.PROCESS -> R.string.copy_guard_why_process
        CopyWhy.OWNER -> R.string.copy_guard_why_owner
    },
)

/** On every screen but the first splash, at every start, while the app judges itself a cloner copy (it refuses to create, take words or keys, or spend): full width, with every reason in words. */
@Composable
fun CopyGuardBanner(verdict: CopyVerdict, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.errorContainer) {
        Column(
            Modifier.statusBarsPadding().heightIn(max = 240.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(stringResource(R.string.copy_guard_banner), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            for (why in CopyWhy.values()) if (why in verdict.reasons) {
                Text(copyWhyText(why), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

/** The softer line for an app that only runs in another user space: nothing is refused, and it says who may see that space. */
@Composable
fun CopyNoticeBanner(modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.statusBarsPadding().heightIn(max = 200.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.copy_guard_notice), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
