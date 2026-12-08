// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.model.StartFailureCause
import io.github.rexstarbsv.simplysats.core.tor.TorRouteNetwork
import io.github.rexstarbsv.simplysats.core.tor.TorStatus
import io.github.rexstarbsv.simplysats.core.vm.BootViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TorBootTest {
    @Test
    fun `the boot panel follows the real Tor and clears when it is ready or gave up`() {
        val e = TestEnv()
        val boot = BootViewModel(e.services, e.nav, e.policy)
        assertFalse(boot.state.torStarting)
        boot.torStatus(TorStatus.STARTING)
        assertTrue(boot.state.torStarting)
        boot.torStatus(TorStatus.READY)
        assertFalse(boot.state.torStarting)
        boot.torStatus(TorStatus.STARTING)
        boot.torStatus(TorStatus.UNAVAILABLE)
        assertFalse(boot.state.torStarting)
        assertEquals(null, boot.state.failed, "a Tor that did not start is not a boot failure")
        boot.torStatus(TorStatus.STOPPED)
        assertFalse(boot.state.torStarting)
    }

    @Test
    fun `a storage failure stays on the panel while Tor starts and ends`() {
        val e = TestEnv()
        val boot = BootViewModel(e.services, e.nav, e.policy)
        e.backend.startOverride = io.github.rexstarbsv.simplysats.core.model.StartResult.Failed(StartFailureCause.DATA_DAMAGED)
        assertFalse(boot.check())
        boot.torStatus(TorStatus.UNAVAILABLE)
        assertEquals(StartFailureCause.DATA_DAMAGED, boot.state.failed)
    }

    @Test
    fun `the route is the Tor's, and Retry starts it again only when it is down`() {
        val e = TestEnv()
        var status = TorStatus.STARTING
        var restarts = 0
        val net = TorRouteNetwork(e.backend, { status }, { restarts++ })
        assertEquals(RouteState.TOR_STARTING, net.route())
        net.retryRoute()
        assertEquals(0, restarts)
        status = TorStatus.READY
        assertEquals(RouteState.TOR, net.route())
        net.retryRoute()
        assertEquals(0, restarts)
        for (down in listOf(TorStatus.UNAVAILABLE, TorStatus.STOPPED)) {
            status = down
            assertEquals(RouteState.NONE, net.route())
            net.retryRoute()
        }
        assertEquals(2, restarts)
    }
}
