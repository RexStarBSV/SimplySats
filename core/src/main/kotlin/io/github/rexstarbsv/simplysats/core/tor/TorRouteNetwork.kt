// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.tor

import io.github.rexstarbsv.simplysats.core.data.WalletNetwork
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.RouteState

/** A [WalletNetwork] whose route is the real Tor's: what the footer and the send guard read, and what Retry restarts. */
class TorRouteNetwork(
    private val inner: WalletNetwork,
    private val status: () -> TorStatus,
    private val restart: () -> Unit,
) : WalletNetwork by inner {
    override fun route(): RouteState = status().route()

    /** Starts Tor again unless it is running or already starting. */
    override fun retryRoute() {
        if (status() == TorStatus.STOPPED || status() == TorStatus.UNAVAILABLE) restart()
    }
}

/** The base of the app's route chain: it holds no balance and no route of its own, the layers above answer both. */
object RouteOnlyNetwork : WalletNetwork {
    override fun balance(id: String): Balance = Balance(0, 0)
    override fun route(): RouteState = RouteState.NONE
    override fun retryRoute() {}
}
