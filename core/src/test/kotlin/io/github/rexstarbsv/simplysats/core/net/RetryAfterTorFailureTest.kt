// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.net

import io.github.rexstarbsv.simplysats.core.TestEnv
import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.data.LedgerView
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.tor.TorRouteNetwork
import io.github.rexstarbsv.simplysats.core.tor.TorStatus
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

private class Calls : TorControl {
    val log = java.util.Collections.synchronizedList(ArrayList<String>())
    override fun start() { log += "start" }
    override fun stop() { log += "stop" }
    override fun awaitStarted() { log += "await" }
}

class RetryAfterTorFailureTest {
    private class Scan : LedgerView {
        var restores = 0
        override fun status(walletId: String) = LedgerStatus(Notice.NO_ROUTE, null, false)
        override fun refresh(walletId: String) {}
        override fun restore(walletId: String) { restores++ }
    }

    private fun restoring(env: TestEnv, net: NetworkSession, scan: Scan): SetupViewModel {
        val src = TestEnv().setup
        src.chooseNew(); src.nextFromOptions(); src.nextFromPassphrase()
        val words = src.state.shownWords
        val setup = SetupViewModel(env.services.withLedger(scan).also { it.net = net })
        setup.chooseRestore()
        words.forEachIndexed { i, w -> setup.setWord(i, w) }
        setup.submitRestoreWords(); setup.confirmRestoreSeal()
        assertEquals(SetupStep.RESTORE_SCAN, setup.state.step)
        return setup
    }

    @Test
    fun `Check again after a failed Tor start starts Tor again and waits for it before the scan`() {
        val env = TestEnv()
        val calls = Calls()
        val net = NetworkSession(tor = calls).also { it.goOnline() }
        calls.log.clear()
        env.backend.setRoute(RouteState.NONE)
        val scan = Scan()
        val setup = restoring(env, net, scan)

        setup.runRestoreScan()
        assertEquals(Notice.NO_ROUTE, setup.state.scanNotice)
        assertEquals(RouteState.NONE, env.services.wallets.route(), "the first try starts nothing: Tor was just started")
        assertEquals(1, scan.restores)

        setup.retryRestoreScan()
        assertEquals(null, setup.state.scanNotice)
        setup.runRestoreScan()
        assertEquals(RouteState.TOR_STARTING, env.services.wallets.route(), "the retry restarted the route")
        assertEquals(listOf("await"), calls.log.toList(), "and waited for the start to end")
        assertEquals(2, scan.restores)
    }

    @Test
    fun `a retry while offline asks Go online and starts Tor through that answer`() {
        val env = TestEnv()
        val calls = Calls()
        val net = NetworkSession(tor = calls)
        val scan = Scan()
        val setup = restoring(env, net, scan)
        setup.runRestoreScan()
        assertNotNull(net.state.prompt)
        net.decline()
        assertEquals(Notice.NO_ROUTE, setup.state.scanNotice)
        setup.retryRestoreScan()
        setup.runRestoreScan()
        assertNotNull(net.state.prompt, "the question is asked again")
        net.accept()
        assertEquals(listOf("start", "await"), calls.log.take(2))
        assertEquals(1, scan.restores)
    }

    @Test
    fun `the route restarts Tor only when it is down, and awaitTor waits only over Tor`() {
        val calls = Calls()
        val net = NetworkSession(tor = calls)
        net.awaitTor()
        assertEquals(emptyList(), calls.log.toList(), "offline there is nothing to wait for")
        net.goOnline()
        calls.log.clear()
        var status = TorStatus.UNAVAILABLE
        val route = ModeRouteNetwork(TorRouteNetwork(io.github.rexstarbsv.simplysats.core.tor.RouteOnlyNetwork, { status }, { calls.start() }), net)
        route.retryRoute()
        net.awaitTor()
        assertEquals(listOf("start", "await"), calls.log.toList())
        status = TorStatus.STARTING
        route.retryRoute()
        assertEquals(2, calls.log.size, "a start under way is not started again")
    }
}
