// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.net

/**
 * How long Home keeps showing "Route: No route" with Retry after Go online found no route. When the window runs out with
 * no route still, the app goes back to the plain offline view, as if Go offline had been tapped, so no attempt keeps
 * running. Retry starts the window again; a route appearing ends it.
 */
class NoRouteWindow(private val timeoutMs: Long = TIMEOUT_MS) {
    private var since: Long? = null

    /** Called about once a second. True when the window has run out and the app should go offline now. */
    fun tick(noRoute: Boolean, now: Long): Boolean {
        if (!noRoute) { since = null; return false }
        val start = since ?: now.also { since = it }
        if (now - start < timeoutMs) return false
        since = null
        return true
    }

    /** Retry was tapped: the window starts again from the next look. */
    fun restart() { since = null }

    companion object {
        /** The no-network notice on Home stays 5 seconds; this window is twice that. */
        const val NOTICE_MS = 5_000L
        const val TIMEOUT_MS = 10_000L
    }
}
