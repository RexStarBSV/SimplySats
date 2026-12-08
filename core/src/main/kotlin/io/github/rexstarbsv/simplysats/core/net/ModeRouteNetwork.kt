// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.net

import io.github.rexstarbsv.simplysats.core.data.WalletNetwork
import io.github.rexstarbsv.simplysats.core.model.RouteState

/**
 * The route the footer and the send guard read, by the network mode: offline has none, the switch's mode is direct, and
 * online over Tor is whatever Tor itself reports ([inner]).
 */
class ModeRouteNetwork(private val inner: WalletNetwork, private val net: NetworkSession) : WalletNetwork by inner {
    override fun route(): RouteState = when (net.mode) {
        NetworkMode.OFFLINE -> RouteState.NONE
        NetworkMode.ONLINE_DIRECT -> RouteState.DIRECT
        NetworkMode.ONLINE_TOR -> inner.route()
    }

    /** Only Tor is ever restarted, and only while online over Tor: offline never starts it. */
    override fun retryRoute() {
        if (net.mode == NetworkMode.ONLINE_TOR) inner.retryRoute()
    }
}
