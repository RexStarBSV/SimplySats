// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.signer

/**
 * The one switch for level 3 (pairing and spending through an offline signer). The app sets it once at start from its
 * build (`BuildConfig.LEVEL3_ENABLED`: true for debug, false for release). While it is off no level 3 screen, help or guide can be
 * reached, signer codes are not routed, a signer wallet that is already on the phone opens as a watch-only wallet, and the
 * level 3 choice in setup is shown disabled. It starts off, so nothing level 3 is reachable until the app turns it on.
 */
object Level3 {
    @Volatile
    var enabled: Boolean = false

    /** Runs [block] with the switch set to [on] and puts it back. For tests and the debug gallery. */
    fun <T> with(on: Boolean, block: () -> T): T {
        val before = enabled
        enabled = on
        try {
            return block()
        } finally {
            enabled = before
        }
    }
}
