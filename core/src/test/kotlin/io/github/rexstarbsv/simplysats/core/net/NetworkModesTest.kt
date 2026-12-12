// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.net

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.ChainRig
import io.github.rexstarbsv.simplysats.core.EgressPolicy
import io.github.rexstarbsv.simplysats.core.LedgerRig
import io.github.rexstarbsv.simplysats.core.TestChain
import io.github.rexstarbsv.simplysats.core.TestEnv
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.TorProxy
import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.data.LedgerView
import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendPlanner
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.electrum.Circuit
import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.electrum.NetRecorder
import io.github.rexstarbsv.simplysats.core.electrum.PoolSocks
import io.github.rexstarbsv.simplysats.core.electrum.Traffic
import io.github.rexstarbsv.simplysats.core.electrum.TorElectrumTransport
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.model.Age
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.sweep.LedgerSweepNetwork
import io.github.rexstarbsv.simplysats.core.sweep.SweepRig
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.SendPhase
import io.github.rexstarbsv.simplysats.core.vm.SendViewModel
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SweepPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What Tor was asked to do. */
private class TorLog : TorControl {
    val calls = java.util.Collections.synchronizedList(ArrayList<String>())
    override fun start() { calls += "start" }
    override fun stop() { calls += "stop" }
    override fun awaitStarted() { calls += "await" }
}

class NetworkModesTest {

    // ---- the state: offline and over Tor at every start, never saved

    @Test
    fun `a new session is offline and over Tor, whatever an earlier one did`() {
        val first = NetworkSession()
        assertEquals(NetworkMode.OFFLINE, first.mode)
        assertFalse(first.settings.withoutTor)
        first.goOnline(); first.setWithoutTor(true)
        assertEquals(NetworkMode.ONLINE_DIRECT, first.mode)

        val restarted = NetworkSession()
        assertEquals(NetworkMode.OFFLINE, restarted.mode)
        assertFalse(restarted.settings.withoutTor)
        assertFalse(restarted.state.withoutTor)
        restarted.goOnline()
        assertEquals(NetworkMode.ONLINE_TOR, restarted.mode, "online means Tor until the switch is turned on")
    }

    @Test
    fun `Tor is started only by going online, and stopped by going offline or by the switch`() {
        val tor = TorLog()
        val net = NetworkSession(tor = tor)
        assertTrue(tor.calls.isEmpty(), "nothing starts with the session")
        net.setWithoutTor(true); net.setWithoutTor(false)
        assertTrue(tor.calls.isEmpty(), "the switch while offline touches nothing")
        net.goOnline()
        assertEquals(listOf("start"), tor.calls.toList())
        net.goOnline()
        assertEquals(listOf("start"), tor.calls.toList(), "going online again starts nothing twice")
        net.setWithoutTor(true)
        assertEquals(NetworkMode.ONLINE_DIRECT, net.mode)
        assertEquals(listOf("start", "stop"), tor.calls.toList())
        net.setWithoutTor(false)
        assertEquals(NetworkMode.ONLINE_TOR, net.mode)
        assertEquals(listOf("start", "stop", "start"), tor.calls.toList())
        net.goOffline()
        assertEquals(listOf("start", "stop", "start", "stop"), tor.calls.toList())
        net.goOffline()
        assertEquals(4, tor.calls.size)
    }

    @Test
    fun `the switch while offline is kept in memory and applies when the app goes online`() {
        val tor = TorLog()
        val net = NetworkSession(tor = tor)
        net.setWithoutTor(true)
        assertEquals(NetworkMode.OFFLINE, net.mode)
        assertTrue(net.state.withoutTor, "the banner shows at once")
        net.goOnline()
        assertEquals(NetworkMode.ONLINE_DIRECT, net.mode)
        assertTrue(tor.calls.isEmpty(), "no Tor is started for a direct route")
    }

    @Test
    fun `the transports are told Tor or direct by the mode, and nothing goes direct while online over Tor`() {
        val net = NetworkSession()
        val proxy = TorProxy(9, "x")
        assertNull(net.torProxy { proxy })
        assertEquals(Transport.Allowances(false, false), net.allowances())
        net.goOnline()
        assertEquals(proxy, net.torProxy { proxy })
        assertEquals(Transport.Allowances(false, false), net.allowances())
        net.setWithoutTor(true)
        assertNull(net.torProxy { proxy }, "no Tor route in the direct mode")
        assertEquals(Transport.Allowances(true, true), net.allowances())
        // the egress rules for a direct connection are unchanged
        val cfg = EgressPolicy.Config(torReady = false, allowClearnetHeaders = true, allowClearnetLinking = true)
        val endpoint = io.github.rexstarbsv.simplysats.core.Endpoint.parse("https://example.org")
        assertEquals(EgressPolicy.Tier.DIRECT_CLEARNET, (EgressPolicy.tierFor(EgressPolicy.TrafficKind.ADDRESS_LINKING, endpoint, false, cfg) as EgressPolicy.Decision.Use).tier)
    }

    @Test
    fun `the route the footer shows follows the mode`() {
        val net = NetworkSession()
        val inner = object : io.github.rexstarbsv.simplysats.core.data.WalletNetwork by io.github.rexstarbsv.simplysats.core.data.FakeBackend(
            io.github.rexstarbsv.simplysats.core.data.InkanSealProvider(), io.github.rexstarbsv.simplysats.core.data.SampleWordList(), { 0L }, 0, null,
        ) {
            var retried = 0
            override fun route() = RouteState.TOR
            override fun retryRoute() { retried++ }
        }
        val view = ModeRouteNetwork(inner, net)
        assertEquals(RouteState.NONE, view.route())
        view.retryRoute()
        assertEquals(0, inner.retried, "offline never restarts Tor")
        net.goOnline()
        assertEquals(RouteState.TOR, view.route())
        view.retryRoute()
        assertEquals(1, inner.retried)
        net.setWithoutTor(true)
        assertEquals(RouteState.DIRECT, view.route())
    }

    // ---- the question

    @Test
    fun `an action offline asks once, goes online when the user agrees and then continues`() {
        val tor = TorLog()
        val net = NetworkSession(tor = tor)
        var ran = 0
        assertFalse(net.ensure({ ran++ }))
        assertEquals(GoOnlinePrompt(viaTor = true), net.state.prompt)
        assertEquals(0, ran)
        assertEquals(NetworkMode.OFFLINE, net.mode)
        net.accept()
        assertNull(net.state.prompt)
        assertEquals(1, ran)
        assertEquals(NetworkMode.ONLINE_TOR, net.mode)
        assertEquals(listOf("start", "await"), tor.calls.toList(), "the action waits for the Tor start")
        assertTrue(net.ensure({ ran++ }), "online: no question")
        assertNull(net.state.prompt)
    }

    @Test
    fun `declining sends nothing and leaves the app offline`() {
        val tor = TorLog()
        val net = NetworkSession(tor = tor)
        var ran = 0; var declined = 0
        net.ensure({ ran++ }, { declined++ })
        net.decline()
        assertEquals(0, ran); assertEquals(1, declined)
        assertEquals(NetworkMode.OFFLINE, net.mode)
        assertTrue(tor.calls.isEmpty())
        net.accept()
        assertEquals(0, ran, "an answer with nothing asked does nothing")
        assertEquals(NetworkMode.OFFLINE, net.mode)
    }

    @Test
    fun `the question says so when the switch is on`() {
        val net = NetworkSession()
        net.setWithoutTor(true)
        net.ensure({ })
        assertEquals(GoOnlinePrompt(viaTor = false), net.state.prompt)
    }

    // ---- the gate in the transports

    private val outside = Address.p2pkh(io.github.rexstarbsv.simplysats.core.Bip32.fromSeed(ByteArray(32) { 9 }).pubKey, Address.P2PKH_TESTNET)

    private class Rig : AutoCloseable {
        val hosts = (0 until 3).map { Endpoint.onionFor(ByteArray(32) { i -> (i * 7 + it + 3).toByte() }) }
        val chain = TestChain(Chain.REGTEST.startStore())
        val lr = LedgerRig(chain = chain, rig = ChainRig(chain, 3, hosts = hosts))
        val tor = TorLog()
        val net = NetworkSession(tor = tor)
        val socks = PoolSocks(serve = { host, _, s -> lr.rig.serveSocket(host, s) })
        val electrum = TorElectrumTransport({ net.torProxy { socks.proxy } }, net::allowances, gate = net)
        val transport = Transport(tor = { net.torProxy { socks.proxy } }, allowances = net::allowances, gate = net)
        val ledger: WalletLedger = lr.ledger("w1", { secret, version -> lr.rig.engineOver(electrum, secret, version) })

        /** Connections made to the fake proxy so far. */
        val connections: Int get() = socks.credentials.size

        override fun close() { socks.close(); lr.close() }
    }

    @Test
    fun `offline, a transport throws the typed error before a socket is opened or Tor is started`() {
        Rig().use { rig ->
            NetRecorder.during { rec ->
                val circuit = Circuit(Traffic.LOOKUP, "t")
                assertFailsWith<Offline> { rig.electrum.open(io.github.rexstarbsv.simplysats.core.electrum.Endpoint("a.invalid", 50002, true), circuit) }
                val route = io.github.rexstarbsv.simplysats.core.Route(io.github.rexstarbsv.simplysats.core.Endpoint.parse("https://example.org"), false, "test")
                assertFailsWith<Offline> { rig.transport.send(EgressPolicy.TrafficKind.ADDRESS_LINKING, route, "GET", "/") }
                assertFailsWith<Offline> { rig.transport.send(EgressPolicy.TrafficKind.PAYMAIL, route, "GET", "/", directOnce = true) }
                assertFailsWith<Offline> { rig.transport.exchangeLines(EgressPolicy.TrafficKind.ADDRESS_LINKING, route, listOf("x"), 1, 100) }
                // the relay bridge: a broadcast and a header probe, both refused before any socket or Tor start
                val bridgeEp = io.github.rexstarbsv.simplysats.core.Endpoint.parse("https://bridge.example.org")
                val onionEp = io.github.rexstarbsv.simplysats.core.Endpoint.parse("http://" + rig.hosts[0])
                for (ep in listOf(bridgeEp, onionEp)) {
                    val bridge = io.github.rexstarbsv.simplysats.core.bridge.RelayBridge(rig.transport, ep)
                    assertEquals(io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast.Failed(io.github.rexstarbsv.simplysats.core.bridge.BridgeWhy.OFFLINE),
                        bridge.broadcast("0100", "ab".repeat(32)))
                    assertEquals(io.github.rexstarbsv.simplysats.core.bridge.BridgeProbe.Failed(io.github.rexstarbsv.simplysats.core.bridge.BridgeWhy.OFFLINE), bridge.probe())
                    assertFailsWith<Offline> { rig.transport.send(EgressPolicy.TrafficKind.BRIDGE, io.github.rexstarbsv.simplysats.core.Route(ep, true, "bridge"), "GET", "/chain/header/1") }
                    assertFailsWith<Offline> { bridge.headerFeed().tipHeight() }
                }
                val settings = NetworkSettings()
                settings.setBridge("https://bridge.example.org")
                assertEquals(io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast.Failed(io.github.rexstarbsv.simplysats.core.bridge.BridgeWhy.OFFLINE),
                    settings.broadcastExtra(rig.transport).send("0100", "ab".repeat(32)))
                assertTrue(Offline() is Transport.EgressBlocked, "everything that handles a blocked route handles this too")
                assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty(), "connects ${rec.connects} lookups ${rec.lookups}")
            }
            assertEquals(0, rig.connections)
            assertTrue(rig.tor.calls.isEmpty())
        }
    }

    @Test
    fun `a caller that forgot to ask fails closed, the pass and the restore connect to nothing`() {
        Rig().use { rig ->
            rig.lr.pay(0, 0, 400_000, true)
            NetRecorder.during { rec ->
                // no screen asked: the engine's own transport refuses
                assertEquals(Notice.NO_ROUTE, rig.ledger.refresh().notice)
                assertTrue(rig.ledger.restore().notice in setOf(Notice.NO_ROUTE, Notice.INCOMPLETE), "a restore that reads nothing says so")
                assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty())
            }
            assertEquals(0, rig.connections)
            assertTrue(rig.tor.calls.isEmpty())
        }
    }

    // ---- every screen action, offline, against the real transport and a recording proxy

    /** A planner that only counts: the send screen's own steps are tested elsewhere. */
    private class CountingPlanner(val inner: SendPlanner) : SendPlanner by inner {
        var prepares = 0
        override fun prepare(walletId: String, address: String, sats: Long?, feePerKb: Long): Prepared { prepares++; return inner.prepare(walletId, address, sats, feePerKb) }
        override fun preparePayMail(walletId: String, handle: String, sats: Long, direct: Boolean, feePerKb: Long): Prepared {
            prepares++; return inner.preparePayMail(walletId, handle, sats, direct, feePerKb)
        }
    }

    @Test
    fun `a scripted run of every screen action offline connects to nothing, asks first, and carries on after the user agrees`() {
        Rig().use { rig ->
            val sweep = SweepRig(rig.lr)
            val key = sweep.key(11)
            val pub = sweep.pubs(key, true)[0]
            sweep.pay(sweep.script(pub), 30_000)
            sweep.services.net = rig.net
            sweep.services.sweepNet = LedgerSweepNetwork(Chain.REGTEST, rig.lr.service, { secret, version -> rig.lr.rig.engineOver(rig.electrum, secret, version) }, { rig.lr.now })
            val view = object : LedgerView {
                override fun status(walletId: String) = LedgerStatus(Notice.NONE, null, false)
                override fun refresh(walletId: String) { rig.ledger.refresh() }
                override fun restore(walletId: String) { rig.ledger.restore() }
            }

            NetRecorder.during { rec ->
                fun asks(what: String, action: () -> Unit) {
                    action()
                    assertNotNull(rig.net.state.prompt, "$what did not ask")
                    assertEquals(NetworkMode.OFFLINE, rig.net.mode, "$what went online without being asked")
                    rig.net.decline()
                    assertNull(rig.net.state.prompt)
                    assertEquals(0, rig.connections, "$what connected")
                    assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty(), "$what: connects ${rec.connects} lookups ${rec.lookups}")
                }

                // Send (an address) and PayMail: the review needs the network (the second-source check)
                val env = TestEnv(seeded = 1)
                val planner = CountingPlanner(env.backend)
                val sendServices = Services(env.services.wallets, env.services.gate, env.services.backup, env.services.addresses,
                    env.services.history, planner, env.services.lock, env.services.words, env.services.seals, env.services.secrets, env.services.clock)
                    .also { it.net = rig.net }
                val send = SendViewModel(sendServices, env.settings)
                send.setInput("1BoatSLRHtKNngkdXEeobR76b53LETtpyT"); send.setAmount("0.00001")
                asks("Send") { send.send() }
                assertEquals(SendPhase.EDIT, send.state.phase)
                assertEquals(0, planner.prepares)
                send.setInput("ann@example.org"); send.setAmount("0.00001")
                asks("PayMail") { send.send() }
                assertEquals(0, planner.prepares)

                // sweep a paper key
                val vm = sweep.sweepVm()
                vm.setKey(sweep.wif(key, true))
                asks("Sweep") { vm.lookup() }
                assertEquals(SweepPhase.INPUT, vm.state.phase)

                // import from SimplyCash: reading the words is offline, the scan asks
                val imp = sweep.importVm()
                imp.setBox("glimpse basket south private later black flush you rocket arm stool castle"); imp.read()
                assertEquals(ImportPhase.CONFIRM, imp.state.phase, "reading needs no network")
                assertNull(rig.net.state.prompt)
                asks("Import scan") { imp.scan() }
                assertEquals(ImportPhase.CONFIRM, imp.state.phase)

                // restore from the words: the scan asks, and declining leaves the choice to check later
                val setupEnv = TestEnv()
                val src = TestEnv().setup
                src.chooseNew(); src.nextFromOptions(); src.nextFromPassphrase()
                val words = src.state.shownWords
                val setup = io.github.rexstarbsv.simplysats.core.vm.SetupViewModel(setupEnv.services.withLedger(view).also { it.net = rig.net })
                setup.chooseRestore()
                words.forEachIndexed { i, w -> setup.setWord(i, w) }
                setup.submitRestoreWords(); setup.confirmRestoreSeal()
                assertEquals(SetupStep.RESTORE_SCAN, setup.state.step)
                asks("Restore") { setup.runRestoreScan() }
                assertEquals(Notice.NO_ROUTE, setup.state.scanNotice, "declined: nothing was checked, the wallet can be kept and checked later")
                assertEquals(100, setup.state.scanPercent)

                // refresh from Home
                val home = HomeViewModel(sendServices, env.settings)
                assertEquals(NetworkMode.OFFLINE, home.state.network)
                assertTrue(home.state.isOffline)

                // testing a backup file needs no network and asks nothing
                assertNull(rig.net.state.prompt)
                assertEquals(0, rig.connections)
                assertTrue(rec.connects.isEmpty() && rec.lookups.isEmpty())
            }
            assertTrue(rig.tor.calls.isEmpty(), "Tor was never started: ${rig.tor.calls}")

            // now the user agrees: the same actions go ahead, over Tor, on circuits of their own kinds
            val vm = sweep.sweepVm()
            vm.setKey(sweep.wif(key, true))
            vm.lookup()
            assertNotNull(rig.net.state.prompt)
            rig.net.accept()
            assertEquals(NetworkMode.ONLINE_TOR, rig.net.mode)
            assertEquals(listOf("start", "await"), rig.tor.calls.toList())
            assertEquals(SweepPhase.REVIEW, vm.state.phase, "the lookup carried on after the answer")
            assertEquals(30_000L, vm.state.provenSats)
            assertTrue(rig.connections > 0)
            assertTrue(rig.socks.credentials.all { it.second.startsWith("lookup:") || it.second.startsWith("sweep:") })
            vm.wipe()
        }
    }

    @Test
    fun `send asks again before the unlock when the app went offline during the review`() {
        val env = TestEnv(seeded = 1)
        val net = NetworkSession(startOnline = true)
        val planner = CountingPlanner(env.backend)
        val services = Services(env.services.wallets, env.services.gate, env.services.backup, env.services.addresses,
            env.services.history, planner, env.services.lock, env.services.words, env.services.seals, env.services.secrets, env.services.clock)
            .also { it.net = net }
        val send = SendViewModel(services, env.settings)
        send.setInput("1BoatSLRHtKNngkdXEeobR76b53LETtpyT"); send.setAmount("0.00001")
        send.send()
        assertEquals(SendPhase.CONFIRM, send.state.phase)
        assertEquals(1, planner.prepares)
        send.confirm()
        assertEquals(SendPhase.UNLOCK, send.state.phase)
        net.goOffline()
        send.setPassword("x")
        send.unlock()
        assertNotNull(net.state.prompt, "signing and broadcasting need the network")
        assertEquals(SendPhase.UNLOCK, send.state.phase, "nothing was signed")
        net.decline()
        assertEquals(SendPhase.UNLOCK, send.state.phase)
    }

    // ---- going offline in the middle of a scan

    @Test
    fun `going offline mid-scan stops the scan cleanly, keeps the last complete result, and a later pass completes`() {
        val chain = TestChain(Chain.REGTEST.startStore())
        val hosts = (0 until 3).map { Endpoint.onionFor(ByteArray(32) { i -> (i * 7 + it + 3).toByte() }) }
        LedgerRig(chain = chain, rig = ChainRig(chain, 3, hosts = hosts)).use { lr ->
            val net = NetworkSession(startOnline = true)
            var cut = false
            PoolSocks(serve = { host, _, s ->
                if (cut) net.goOffline()
                lr.rig.serveSocket(host, s)
            }).use { socks ->
                val electrum = TorElectrumTransport({ net.torProxy { socks.proxy } }, net::allowances, gate = net)
                val ledger = lr.ledger("w1", { secret, version -> lr.rig.engineOver(electrum, secret, version) })
                lr.pay(0, 0, 400_000, true)
                val first = ledger.refresh()
                assertEquals(Notice.NONE, first.notice)
                assertEquals(400_000L, first.proven)

                lr.pay(0, 1, 300_000, true)
                cut = true                                        // the next connection of the next pass goes offline first
                val cutShort = ledger.refresh()
                assertEquals(NetworkMode.OFFLINE, net.mode)
                assertTrue(cutShort.notice != Notice.NONE, "the pass says it did not finish")
                assertEquals(400_000L, cutShort.proven, "the last complete result is kept, nothing partial is shown")
                assertEquals(400_000L, ledger.snapshot().proven)

                cut = false
                net.goOnline()
                val again = ledger.refresh()
                assertEquals(Notice.NONE, again.notice)
                assertEquals(700_000L, again.proven)
            }
        }
    }

    // ---- the age of the figures

    @Test
    fun `the age of the last proven figures reads in the unit that fits, rounded down`() {
        fun age(ms: Long) = Age.of(ms)
        assertEquals(Age(Age.AgeUnit.SECONDS, 0), age(0))
        assertEquals(Age(Age.AgeUnit.SECONDS, 0), age(-5))
        assertEquals(Age(Age.AgeUnit.SECONDS, 89), age(89_999))
        assertEquals(Age(Age.AgeUnit.MINUTES, 1), age(90_000))
        assertEquals(Age(Age.AgeUnit.MINUTES, 40), age(40 * 60_000L))
        assertEquals(Age(Age.AgeUnit.HOURS, 1), age(90 * 60_000L))
        assertEquals(Age(Age.AgeUnit.HOURS, 3), age(3 * 3_600_000L + 59_000))
        assertEquals(Age(Age.AgeUnit.HOURS, 35), age(35 * 3_600_000L + 3_599_000))
        assertEquals(Age(Age.AgeUnit.DAYS, 1), age(36 * 3_600_000L))
        assertEquals(Age(Age.AgeUnit.DAYS, 12), age(12 * 86_400_000L + 5))
    }

    @Test
    fun `home reads offline from the session and online again when the user goes online`() {
        val env = TestEnv(seeded = 1)
        val net = NetworkSession()
        val s = Services(env.services.wallets, env.services.gate, env.services.backup, env.services.addresses,
            env.services.history, env.services.send, env.services.lock, env.services.words, env.services.seals, env.services.secrets, env.services.clock)
            .also { it.net = net }
        val home = HomeViewModel(s, env.settings)
        assertTrue(home.state.isOffline)
        assertFalse(home.state.offline, "offline by choice is not a missing route")
        home.goOnline()
        assertEquals(NetworkMode.ONLINE_TOR, home.state.network)
        home.goOffline()
        assertEquals(NetworkMode.OFFLINE, home.state.network)
        assertIs<NetworkSession>(s.net)
    }
}
