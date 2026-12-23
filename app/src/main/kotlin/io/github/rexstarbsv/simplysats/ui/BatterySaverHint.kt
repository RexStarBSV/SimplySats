// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.rexstarbsv.simplysats.R

/**
 * The battery saver hint on the screens that scan or show a moving code. An app cannot switch battery saver off, so it says
 * so in one line and offers a button to the phone's own setting. Nothing is stored and nothing is asked of the phone but
 * the one flag.
 */
object BatterySaverHint {
    fun visible(powerSaveOn: Boolean): Boolean = powerSaveOn

    /** The settings pages to try, first the battery saver page, then the general settings. */
    val actions: List<String> = listOf(Settings.ACTION_BATTERY_SAVER_SETTINGS, Settings.ACTION_SETTINGS)

    /** Tries each page in turn; [start] throws when a page cannot be opened. Returns false, without crashing, when none opens. */
    fun open(start: (String) -> Unit): Boolean {
        for (action in actions) {
            if (runCatching { start(action) }.isSuccess) return true
        }
        return false
    }

    fun read(context: Context): Boolean = try {
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    } catch (e: Exception) {
        false
    }
}

/** One line and a button, read when the screen shows and again each time it resumes. Draws nothing when battery saver is off. */
@Composable
fun BatterySaverHint(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var on by remember { mutableStateOf(BatterySaverHint.read(context)) }
    DisposableEffect(owner) {
        val watch = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) on = BatterySaverHint.read(context) }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }
    if (!BatterySaverHint.visible(on)) return
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.battery_saver_hint), Modifier.weight(1f), color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.bodySmall)
        QuietButton(stringResource(R.string.battery_saver_open), {
            BatterySaverHint.open { action -> context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        })
    }
}
