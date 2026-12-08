// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.github.rexstarbsv.simplysats.core.tor.ActiveLink
import io.github.rexstarbsv.simplysats.core.tor.ConnectivitySource

/** The phone's active network from the connectivity service: needs only the ACCESS_NETWORK_STATE permission, and sends nothing. */
internal class AndroidConnectivity(private val context: Context) : ConnectivitySource {
    override fun active(): ActiveLink? {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: error("no connectivity service")
        val network = manager.activeNetwork ?: return null
        val caps = manager.getNetworkCapabilities(network) ?: return null
        return ActiveLink(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
    }
}
