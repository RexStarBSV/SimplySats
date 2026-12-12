// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay

/** How long a no-network or no-route notice stays on screen before the plain offline view returns. */
const val NOTICE_SECONDS = 5

/** Counts the times the phone got a network; a notice that was shown before a count change clears at once. */
val LocalNetworkReturns = compositionLocalOf { 0 }

/** The count for [LocalNetworkReturns]: bumps whenever a network becomes available. Reads connectivity state only. */
@Composable
fun rememberNetworkReturns(): Int {
    val context = LocalContext.current
    var count by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val main = Handler(Looper.getMainLooper())
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { main.post { count += 1 } }
        }
        val registered = try { manager?.registerDefaultNetworkCallback(callback); manager != null } catch (e: RuntimeException) { false }
        onDispose { if (registered) try { manager?.unregisterNetworkCallback(callback) } catch (e: RuntimeException) { } }
    }
    return count
}

/**
 * True while a notice that is [active] should show: for [NOTICE_SECONDS] after it appeared (or after any of [keys] changed,
 * which is a new failure), and only until the network returns.
 */
@Composable
fun rememberTimedNotice(active: Boolean, vararg keys: Any?, returns: Int = LocalNetworkReturns.current): Boolean {
    val all = arrayOf<Any?>(active, *keys)
    val startReturns = remember(*all) { returns }
    var shown by remember(*all) { mutableStateOf(true) }
    LaunchedEffect(*all) {
        if (active) {
            delay(NOTICE_SECONDS * 1000L)
            shown = false
        }
    }
    return active && shown && returns == startReturns
}
