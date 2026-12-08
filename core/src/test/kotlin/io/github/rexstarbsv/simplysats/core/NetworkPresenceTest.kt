// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.tor.ActiveLink
import io.github.rexstarbsv.simplysats.core.tor.NetworkPresence
import kotlin.test.Test
import kotlin.test.assertEquals

class NetworkPresenceTest {
    private fun present(source: () -> ActiveLink?) = NetworkPresence { source() }.present()

    @Test
    fun `no active network, or one that cannot carry Internet traffic, is no network`() {
        val table = listOf<Pair<String, () -> ActiveLink?>>(
            "flight mode, Wi-Fi and data off: no active network" to { null },
            "an active network without the Internet capability" to { ActiveLink(false) },
            "Wi-Fi or mobile data with the Internet capability" to { ActiveLink(true) },
        )
        val expected = listOf(false, false, true)
        for ((i, row) in table.withIndex()) assertEquals(expected[i], present(row.second), row.first)
    }

    @Test
    fun `a phone that cannot be asked is taken to have a network, so no false no network is told`() {
        assertEquals(true, present { throw SecurityException("no permission") })
        assertEquals(true, present { throw IllegalStateException("no service") })
    }

    @Test
    fun `the assumed presence is always true`() {
        assertEquals(true, NetworkPresence.ASSUMED.present())
    }
}
