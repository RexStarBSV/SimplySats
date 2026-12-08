// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.tor

import io.github.rexstarbsv.simplysats.core.model.RouteState

/** Where the bundled Tor is, as the screens need it. The Android service maps its own states onto this. */
enum class TorStatus {
    STOPPED, STARTING, READY, UNAVAILABLE;

    /** The route the footer shows: Tor, Tor still starting, or no route at all. */
    fun route(): RouteState = when (this) {
        READY -> RouteState.TOR
        STARTING -> RouteState.TOR_STARTING
        STOPPED, UNAVAILABLE -> RouteState.NONE
    }
}
