// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.net

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.ChainRig
import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.FakeSocks
import io.github.rexstarbsv.simplysats.core.LedgerRig
import io.github.rexstarbsv.simplysats.core.LoopbackServer
import io.github.rexstarbsv.simplysats.core.MemoryFiles
import io.github.rexstarbsv.simplysats.core.PIN
import io.github.rexstarbsv.simplysats.core.SendFlowRig
import io.github.rexstarbsv.simplysats.core.TestChain
import io.github.rexstarbsv.simplysats.core.TestEnv
import io.github.rexstarbsv.simplysats.core.data.LedgerStatus
import io.github.rexstarbsv.simplysats.core.data.LedgerView
import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.electrum.Behavior
import io.github.rexstarbsv.simplysats.core.electrum.BuiltInOperators
import io.github.rexstarbsv.simplysats.core.electrum.Circuit
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumConnection
import io.github.rexstarbsv.simplysats.core.electrum.ElectrumTransport
import io.github.rexstarbsv.simplysats.core.electrum.FakeServer
import io.github.rexstarbsv.simplysats.core.electrum.Operator
import io.github.rexstarbsv.simplysats.core.electrum.PinnedTrust
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.electrum.Scripthash
import io.github.rexstarbsv.simplysats.core.electrum.ServerCheck
import io.github.rexstarbsv.simplysats.core.electrum.ServerCheckResult
import io.github.rexstarbsv.simplysats.core.electrum.ServerWhy
import io.github.rexstarbsv.simplysats.core.electrum.TorElectrumTransport
import io.github.rexstarbsv.simplysats.core.electrum.UserServer
import io.github.rexstarbsv.simplysats.core.electrum.World
import io.github.rexstarbsv.simplysats.core.electrum.serveElectrum
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import io.github.rexstarbsv.simplysats.core.payment
import io.github.rexstarbsv.simplysats.core.send.CheckCoin
import io.github.rexstarbsv.simplysats.core.send.SecondOperatorCheck
import io.github.rexstarbsv.simplysats.core.send.SpendCheckResult
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.ServerTestState
import io.github.rexstarbsv.simplysats.core.vm.ServersAsk
import io.github.rexstarbsv.simplysats.core.vm.ServersViewModel
import io.github.rexstarbsv.simplysats.core.vm.SetupStep
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import java.io.IOException
import java.security.KeyStore
import java.security.cert.X509Certificate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The minimum of independent sources and the user's own servers. */
class NetworkSettingsTest {
    private val keys = io.github.rexstarbsv.simplysats.core.SoftKeys()


    private val op0 = Operator("op0", listOf(io.github.rexstarbsv.simplysats.core.electrum.Endpoint("op0.invalid", 50002)))
    private val mine = "mine.example.org"

    // ---- Part A: the saved minimum

    @Test
    fun `the minimum is 2 by default, 1 or 2 only, never 0`() {
        val s = NetworkSettings()
        assertEquals(2, s.minSources)
        assertFalse(s.setMinSources(0))
        assertFalse(s.setMinSources(3))
        assertFalse(s.setMinSources(-1))
        assertEquals(2, s.minSources)
        assertTrue(s.setMinSources(1))
        assertEquals(1, s.minSources)
        assertTrue(s.setMinSources(2))
        assertEquals(2, s.minSources)
    }

    @Test
    fun `the minimum, the servers and only-mine survive a restart, and a bad stored value is 2`() {
        val files = MemoryFiles()
        val a = NetworkSettings(store = FileNetworkStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(keys)))
        a.setBridge("https://bridge.example.org")
        assertTrue(a.setMinSources(1))
        assertIs<UserServer.Result.Ok>(a.addUserServer("electrum.example.org:50002", PIN_OF_TEST))
        assertIs<UserServer.Result.Ok>(a.addUserServer("node.example.net"))
        assertTrue(a.setOnlyMine(true))
        val b = NetworkSettings(store = FileNetworkStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(keys)))
        assertEquals(1, b.minSources)
        assertTrue(b.onlyMine)
        assertEquals(listOf("electrum.example.org:50002", "node.example.net:50002"), b.userServers.map { it.display() })
        assertEquals(listOf(listOf(PIN_OF_TEST), emptyList()), b.userServers.map { it.endpoint.pins })
        assertEquals("https://bridge.example.org", b.bridge?.display())
        assertEquals(a.userServers.map { it.id }, b.userServers.map { it.id })
        assertFalse(b.withoutTor, "the no-Tor switch is still never saved")

        for (bad in listOf("""{"v":1,"minSources":0}""", """{"v":1,"minSources":3}""", """{"v":1,"minSources":"1"}""", """{"v":2,"minSources":1}""", "nonsense")) {
            files.write("settings/network", bad.toByteArray())
            assertEquals(2, NetworkSettings(store = FileNetworkStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(keys))).minSources, bad)
        }
        // a file from before these settings still reads: the bridge, and the defaults
        files.write("settings/network", """{"v":1,"bridge":"https://bridge.example.org"}""".toByteArray())
        val old = NetworkSettings(store = FileNetworkStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(keys)))
        assertEquals("https://bridge.example.org", old.bridge?.display())
        assertEquals(2, old.minSources)
        assertTrue(old.userServers.isEmpty())
        assertFalse(old.onlyMine)
    }

    @Test
    fun `switching to 1 asks first with the plain warning, and Home shows the badge while it is 1`() {
        val settings = NetworkSettings()
        val net = NetworkSession(settings)
        val vm = ServersViewModel(settings) { ServerCheckResult.Failed(ServerWhy.NO_ROUTE) }
        assertFalse(net.state.singleSource)
        vm.setMinSources(1)
        assertEquals(ServersAsk.MIN_ONE, vm.state.ask)
        assertEquals(2, settings.minSources, "nothing changes before the confirm")
        assertFalse(net.state.singleSource)
        vm.dismiss()
        assertNull(vm.state.ask)
        assertEquals(2, settings.minSources)
        vm.setMinSources(1)
        vm.confirm()
        assertEquals(1, settings.minSources)
        assertEquals(1, vm.state.minSources)
        assertTrue(net.state.singleSource)
        val env = TestEnv(seeded = 1)
        env.services.net = net
        assertTrue(HomeViewModel(env.services, env.settings).state.singleSource)
        // back to 2 needs no question, and the badge goes
        vm.setMinSources(2)
        assertEquals(2, settings.minSources)
        assertFalse(net.state.singleSource)
        env.services.net = net
        assertFalse(HomeViewModel(env.services, env.settings).state.singleSource)
    }

    @Test
    fun `setting 1 with two operators still asks the second source`() {
        SendFlowRig(operators = 2, minSources = { 1 }).use { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            assertFalse(quote.oneSourceOnly)
            val second = r.secondHost(r.ledger.address(0, 0))
            assertTrue(r.rig.requests.any { it.method == ChainRig.UNSPENT && it.host == second })
            assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
        }
    }

    @Test
    fun `setting 1 asks the next operator when the second cannot be reached`() {
        SendFlowRig(operators = 3, minSources = { 1 }).use { r ->
            r.fund(0, 1_000_000)
            val ranked = r.ledger.checkEngine().spreader.ranked(r.ledger.address(0, 0))
            r.rig.lie = { m, _, h -> if (m == ChainRig.UNSPENT && h == ranked[1].endpoints[0].host) Reply.Disconnect else null }
            val quote = r.ready(100_000)
            assertFalse(quote.oneSourceOnly, "a third source answered")
            assertTrue(r.rig.requests.any { it.method == ChainRig.UNSPENT && it.host == ranked[2].endpoints[0].host })
            assertFalse(r.rig.requests.any { it.method == ChainRig.UNSPENT && it.host == ranked[0].endpoints[0].host }, "never the one that reported")
        }
        // at 2 the same failure is "cannot check now", as before
        SendFlowRig(operators = 3).use { r ->
            r.fund(0, 1_000_000)
            val second = r.secondHost(r.ledger.address(0, 0))
            r.rig.lie = { m, _, h -> if (m == ChainRig.UNSPENT && h == second) Reply.Disconnect else null }
            assertEquals(Prepared.CannotCheck, r.prepare(100_000))
        }
    }

    @Test
    fun `setting 1 with no second source reachable skips the check and needs the tick for that spend`() {
        SendFlowRig(operators = 1, minSources = { 1 }).use { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            assertTrue(quote.oneSourceOnly)
            assertFalse(quote.oneSourceTicked)
            // not ticked: refused before anything is unlocked, signed or sent
            assertEquals(SendResult.OneSourceNotTicked, r.spender.send("w1", quote, PIN, ""))
            assertFalse("unlock" in r.events)
            assertEquals(0, r.rig.count(ChainRig.BROADCAST))
            // ticked: it goes out, through the one source
            assertIs<SendResult.Sent>(r.spender.send("w1", quote.copy(oneSourceTicked = true), PIN, ""))
            assertEquals(1, r.rig.count(ChainRig.BROADCAST))
            // the tick is per spend: the next spend asks again
            r.mineSent()
            r.fund(1, 1_000_000)
            val next = r.ready(100_000)
            assertTrue(next.oneSourceOnly)
            assertFalse(next.oneSourceTicked)
            assertEquals(SendResult.OneSourceNotTicked, r.spender.send("w1", next, PIN, ""))
        }
        // two operators set but the second is down: the same
        SendFlowRig(operators = 2, minSources = { 1 }).use { r ->
            r.fund(0, 1_000_000)
            val second = r.secondHost(r.ledger.address(0, 0))
            r.rig.lie = { m, _, h -> if (m == ChainRig.UNSPENT && h == second) Reply.Disconnect else null }
            assertTrue(r.ready(100_000).oneSourceOnly)
        }
    }

    @Test
    fun `a spend the second source says is spent is refused at 1 as at 2, and a blocked route is never a skip`() {
        SendFlowRig(operators = 2, minSources = { 1 }).use { r ->
            r.fund(0, 1_000_000)
            val second = r.secondHost(r.ledger.address(0, 0))
            r.rig.lie = { m, _, h -> if (m == ChainRig.UNSPENT && h == second) Reply.Result("[]") else null }
            assertEquals(Prepared.CoinSpent, r.prepare(100_000))
        }
        val chain = TestChain(Chain.REGTEST.startStore())
        LedgerRig(chain = chain, rig = ChainRig(chain, 2)).use { lr ->
            val offline = object : ElectrumTransport {
                override fun open(endpoint: io.github.rexstarbsv.simplysats.core.electrum.Endpoint, circuit: Circuit): ElectrumConnection = throw Offline()
            }
            val coin = CheckCoin("aa".repeat(32), 0, 1000, lr.address(0, 0))
            val engine = lr.rig.engineOver(offline)
            assertEquals(SpendCheckResult.CannotCheck, SecondOperatorCheck.run(engine, listOf(coin), allowOne = true, held = lr.held()))
            assertEquals(SpendCheckResult.CannotCheck, SecondOperatorCheck.run(engine, listOf(coin), allowOne = false, held = lr.held()))
        }
    }

    @Test
    fun `setting 2 is as it was`() {
        SendFlowRig(operators = 1).use { r ->
            r.fund(0, 1_000_000)
            assertEquals(Prepared.CannotCheck, r.prepare(100_000))
        }
        SendFlowRig(operators = 2).use { r ->
            r.fund(0, 1_000_000)
            val quote = r.ready(100_000)
            assertFalse(quote.oneSourceOnly)
            // a tick on a spend that did not need one changes nothing
            assertIs<SendResult.Sent>(r.spender.send("w1", quote.copy(oneSourceTicked = true), PIN, ""))
        }
    }

    private fun restoreOf(operators: Int, min: Int, forge: Boolean = false): Pair<Notice, Pair<Int, Long>> {
        val chain = TestChain(Chain.REGTEST.startStore())
        return LedgerRig(chain = chain, rig = ChainRig(chain, operators, minSources = { min })).use { lr ->
            val tx = lr.pay(0, 0, 50_000, mine = true)
            if (forge) {
                val h = chain.placed.getValue(tx.txidHex()).height
                lr.rig.lie = { m, _, _ ->
                    if (m == ChainRig.MERKLE) Reply.Result("""{"block_height":$h,"merkle":["${"00".repeat(32)}"],"pos":0}""") else null
                }
            }
            val snap = lr.ledger().restore()
            snap.notice to (snap.sources.restoreAsked to snap.proven)
        }
    }

    @Test
    fun `a restore at 1 asks every source there is and says how many`() {
        assertEquals(Notice.NONE to (2 to 50_000L), restoreOf(2, 1))
        assertEquals(Notice.NONE to (1 to 50_000L), restoreOf(1, 1))
        assertEquals(Notice.NONE to (2 to 50_000L), restoreOf(2, 2))
        // with three set, each address goes to two of them, and the count is of the operators asked in all
        assertEquals(Notice.NONE to (3 to 50_000L), restoreOf(3, 1))
        // at 2 one operator is not enough, as before
        assertEquals(Notice.NOT_ENOUGH_SOURCES, restoreOf(1, 2).first)
    }

    @Test
    fun `a restore at 1 with one of two sources down stops as incomplete, it does not go on with the one that answered`() {
        val chain = TestChain(Chain.REGTEST.startStore())
        LedgerRig(chain = chain, rig = ChainRig(chain, 2, minSources = { 1 })).use { lr ->
            lr.pay(0, 0, 50_000, mine = true)
            lr.rig.lie = { _, _, host -> if (host == "op1.invalid") Reply.Disconnect else null }
            val snap = lr.ledger().restore()
            assertEquals(Notice.INCOMPLETE, snap.notice)
            assertEquals(0L, snap.proven)
        }
    }

    @Test
    fun `the result screen of a restore with one source waits for a tick of Next and shows the count`() {
        for ((count, min) in listOf(1 to 1, 2 to 1, 2 to 2)) {
            val view = object : LedgerView {
                override fun status(walletId: String) = LedgerStatus(Notice.NONE, null, false, restoreSources = count)
                override fun refresh(walletId: String) {}
                override fun restore(walletId: String) {}
            }
            val settings = NetworkSettings().also { it.setMinSources(min) }
            val env = TestEnv()
            val src = TestEnv().setup
            src.chooseNew(); src.nextFromOptions(); src.nextFromPassphrase()
            val words = src.state.shownWords
            val setup = SetupViewModel(env.services.withLedger(view).also { it.net = NetworkSession(settings, startOnline = true) })
            setup.chooseRestore()
            words.forEachIndexed { i, w -> setup.setWord(i, w) }
            setup.submitRestoreWords(); setup.confirmRestoreSeal()
            setup.runRestoreScan()
            assertEquals(count, setup.state.scanSources)
            assertEquals(min == 1, setup.state.scanHold, "at 1 the result is read before it moves on")
            assertEquals(SetupStep.RESTORE_SCAN, setup.state.step)
            if (min == 1) {
                setup.finishScan()
                assertNotEquals(SetupStep.RESTORE_SCAN, setup.state.step)
            }
        }
    }

    @Test
    fun `a coin is Proven only when its proof folds to a held header, at 1 as at 2`() {
        assertEquals(Notice.NONE to (1 to 50_000L), restoreOf(1, 1))
        val (notice, forged) = restoreOf(1, 1, forge = true)
        assertEquals(Notice.NONE, notice)
        assertEquals(0L, forged.second, "a branch that does not fold proves nothing, with one source too")
    }

    // ---- Part B: your own servers

    private fun entryOf(s: NetworkSettings, text: String) = assertIs<UserServer.Result.Ok>(s.addUserServer(text)).endpoint

    @Test
    fun `a user server at a built-in operator's host joins that operator, any other is an operator of its own`() {
        val s = NetworkSettings()
        val sameHost = BuiltInOperators.mainnet.first().endpoints.first()
        s.addUserServer("${sameHost.host}:${sameHost.port}")
        val ops = s.operators()
        assertEquals(BuiltInOperators.mainnet.map { it.id }, ops.map { it.id })
        assertTrue(ops.all { it.builtIn })
        assertEquals(BuiltInOperators.mainnet.first().endpoints.size, ops.first().endpoints.size)
        assertEquals(ops.map { it.id }.toSet().size, ops.size)
        // the same address twice is refused, other addresses get other ids
        assertEquals(UserServer.Problem.DUPLICATE, assertIs<UserServer.Result.Refused>(s.addUserServer("${sameHost.host}:${sameHost.port}")).problem)
        s.addUserServer("other.example.net")
        assertNotEquals(s.userServers[0].id, s.userServers[1].id)
        // a bad address is refused with the reason, a full list too
        assertEquals(UserServer.Problem.NOT_AN_ADDRESS, assertIs<UserServer.Result.Refused>(s.addUserServer("localhost")).problem)
        assertEquals(UserServer.Problem.PLAIN_TCP_NEEDS_ONION, assertIs<UserServer.Result.Refused>(s.addUserServer("tcp://x.example.org")).problem)
        for (i in 0 until NetworkSettings.MAX_SERVERS) s.addUserServer("n$i.example.net")
        assertEquals(NetworkSettings.MAX_SERVERS, s.userServers.size)
        assertEquals(UserServer.Problem.TOO_MANY, assertIs<UserServer.Result.Refused>(s.addUserServer("more.example.net")).problem)
    }

    @Test
    fun `an onion server may use plain TCP, a pinned one keeps its pin`() {
        val s = NetworkSettings()
        val onion = Endpoint.onionFor(ByteArray(32) { (it + 3).toByte() })
        val o = entryOf(s, "tcp://$onion")
        assertTrue(o.onion && !o.tls && o.port == 50001)
        assertIs<UserServer.Result.Ok>(s.addUserServer("selfsigned.example.org", PIN_OF_TEST))
        assertEquals(listOf(PIN_OF_TEST), s.userServers.last().endpoint.pins)
    }

    @Test
    fun `only-my-servers leaves the built-in operators out, and with one server needs the minimum at 1`() {
        val s = NetworkSettings(builtIn = listOf(op0))
        val net = NetworkSession(s)
        val vm = ServersViewModel(s) { ServerCheckResult.Failed(ServerWhy.NO_ROUTE) }
        // with no server there is nothing to use
        assertFalse(s.setOnlyMine(true))
        vm.setOnlyMine(true)
        assertNull(vm.state.ask)
        vm.editAddress("electrum.example.org"); vm.add()
        assertEquals(1, vm.state.servers.size)
        assertEquals(listOf("op0", s.userServers[0].operatorId), s.operators().map { it.id })
        // one server, minimum 2: refused by the setting, and the screen offers the change with the warning
        assertFalse(s.setOnlyMine(true))
        vm.setOnlyMine(true)
        assertEquals(ServersAsk.ONLY_MINE_NEEDS_ONE, vm.state.ask)
        assertFalse(s.onlyMine)
        assertEquals(2, s.minSources)
        vm.dismiss()
        assertFalse(s.onlyMine)
        vm.setOnlyMine(true)
        vm.confirm()
        assertTrue(s.onlyMine)
        assertEquals(1, s.minSources)
        assertTrue(net.state.singleSource)
        assertEquals(listOf(s.userServers[0].operatorId), s.operators().map { it.id })
        // going back to 2 is refused while a single server is all there is
        vm.setMinSources(2)
        assertEquals(1, s.minSources)
        assertTrue(vm.state.minLocked)
        // taking the server away turns it off again
        vm.remove(vm.state.servers[0].id)
        assertFalse(s.onlyMine)
        assertEquals(listOf("op0"), s.operators().map { it.id })
        // two servers need no change of the minimum, but ask first (the privacy and completeness note)
        s.setMinSources(2)
        vm.editAddress("a.example.org"); vm.add()
        vm.editAddress("b.example.org"); vm.add()
        vm.setOnlyMine(true)
        assertEquals(ServersAsk.ONLY_MINE, vm.state.ask)
        vm.confirm()
        assertTrue(s.onlyMine)
        assertEquals(2, s.minSources)
        assertEquals(2, s.operators().size)
        // one of two removed at 2: the single one left cannot stand alone
        vm.remove(vm.state.servers[0].id)
        assertFalse(s.onlyMine)
    }

    @Test
    fun `a user server takes part in spreading, the second-source check, restore and broadcast`() {
        val settings = NetworkSettings(builtIn = listOf(op0))
        settings.addUserServer(mine)
        val ownId = settings.userServers.single().operatorId
        SendFlowRig(operators = 1, liveOperators = settings::operators, minSources = settings::minSources).use { r ->
            // spreading: the routine passes ask both operators, each only its own addresses
            for (i in 0L until 12) r.lr.pay(0, i, 10_000, mine = true)
            r.ledger.refresh()
            val histories = r.rig.requests.filter { it.method == ChainRig.HISTORY }
            assertEquals(setOf("op0.invalid", mine), histories.map { it.host }.toSet())
            val byScripthash = histories.groupBy { it.first!! }
            assertTrue(byScripthash.values.all { rows -> rows.map { it.host }.toSet().size == 1 }, "a routine pass asks one operator per address")
            // the user server is on circuits of its own, never one an other operator was asked on
            val circuits = histories.groupBy { it.circuit.token }
            assertTrue(circuits.values.all { rows -> rows.map { it.host }.toSet().size == 1 })

            // restore asks both
            val snap = r.ledger.restore()
            assertEquals(2, snap.sources.restoreAsked)
            assertEquals(120_000L, snap.proven)
        }
        // the second-source check and the broadcast: a coin whose routine operator is op0 has the user server as its second
        SendFlowRig(operators = 1, liveOperators = settings::operators, minSources = settings::minSources).use { r ->
            val index = (0L until 40).first { r.ledger.checkEngine().spreader.primary(r.ledger.address(0, it)).id == "op0" }
            assertEquals(ownId, r.ledger.checkEngine().spreader.ranked(r.ledger.address(0, index))[1].id)
            r.fund(index, 1_000_000)
            val before = r.rig.requests.size
            val quote = r.ready(100_000)
            assertFalse(quote.oneSourceOnly)
            assertEquals(setOf(mine), r.rig.requests.drop(before).filter { it.method == ChainRig.UNSPENT }.map { it.host }.toSet())
            assertIs<SendResult.Sent>(r.spender.send("w1", quote, PIN, ""))
            val sentTo = r.rig.requests.filter { it.method == ChainRig.BROADCAST }.map { it.host }.toSet()
            assertEquals(setOf("op0.invalid", mine), sentTo, "a broadcast goes to two different operators, the user's among them")
        }
    }

    @Test
    fun `only my servers with one server asks that one alone, and the spend needs its tick`() {
        val settings = NetworkSettings(builtIn = listOf(op0))
        settings.addUserServer(mine)
        settings.setMinSources(1)
        assertTrue(settings.setOnlyMine(true))
        SendFlowRig(operators = 1, liveOperators = settings::operators, minSources = settings::minSources).use { r ->
            r.fund(0, 1_000_000)
            assertTrue(r.rig.requests.isNotEmpty() && r.rig.requests.all { it.host == mine }, "the built-in operator is never asked")
            val quote = r.ready(100_000)
            assertTrue(quote.oneSourceOnly)
            assertIs<SendResult.Sent>(r.spender.send("w1", quote.copy(oneSourceTicked = true), PIN, ""))
            assertTrue(r.rig.requests.all { it.host == mine })
        }
    }

    // ---- the Test button, over the TLS rig

    private val rightPinOfRig: String by lazy {
        val ks = KeyStore.getInstance("PKCS12")
        LoopbackServer::class.java.getResourceAsStream("/tls/test-server.p12")!!.use { ks.load(it, "testpass".toCharArray()) }
        PinnedTrust.pinOf(ks.getCertificate(ks.aliases().toList().first()) as X509Certificate)
    }

    private fun chainOf(blocks: Int, tag: Int = 1): TestChain {
        val c = TestChain(Chain.REGTEST.startStore())
        repeat(blocks) { c.mine(listOf(payment(tag * 100 + it, listOf(byteArrayOf(0x51) to 1000L)))) }
        return c
    }

    private fun serverOf(store: () -> io.github.rexstarbsv.simplysats.core.HeaderStore, seen: MutableList<Pair<String, List<Any?>>>) =
        Behavior { method, params, honest ->
            seen += method to params
            val s = store()
            when (method) {
                "blockchain.headers.subscribe" -> Reply.Result("""{"height":${s.tipHeight},"hex":"${Hex.encode(s.tip.raw)}"}""")
                "blockchain.block.header" -> Reply.Result("\"" + Hex.encode(s.header((params[0] as Long).toInt())!!.raw) + "\"")
                else -> Reply.Result(honest)
            }
        }

    private fun test(held: TestChain, behavior: Behavior, endpoint: io.github.rexstarbsv.simplysats.core.electrum.Endpoint): ServerCheckResult =
        LoopbackServer.tls { s -> serveElectrum(FakeServer(World().seal(), behavior), s) }.use { tls ->
            val tor = FakeSocks(relayTo = tls.port)
            tor.server.use { ServerCheck(TorElectrumTransport({ tor.proxy }, gate = NetworkGate.OPEN), { held.store }).test(endpoint) }
        }

    private fun pinned(pin: String) = io.github.rexstarbsv.simplysats.core.electrum.Endpoint("mine.test.invalid", 50002, pins = listOf(pin))

    @Test
    fun `the test asks version, the tip held against the chain and one history of a fixed public address, and nothing else`() {
        val held = chainOf(3)
        val seen = ArrayList<Pair<String, List<Any?>>>()
        val r = test(held, serverOf({ held.store }, seen), pinned(rightPinOfRig))
        assertEquals(ServerCheckResult.Passed(held.store.tipHeight, 0), r)
        assertEquals(listOf("server.version", "blockchain.headers.subscribe", "blockchain.scripthash.get_history"), seen.map { it.first })
        val script = Address.scriptForP2pkhAddress(ServerCheck.TEST_ADDRESS, Address.P2PKH_MAINNET)!!
        assertEquals(listOf<Any?>(Scripthash.ofScript(script)), seen.last().second)
    }

    @Test
    fun `a server ahead of the held chain is checked at the held tip, one on another chain or far behind is refused`() {
        val held = chainOf(3)
        val ahead = Behavior { method, params, honest ->
            when (method) {
                "blockchain.headers.subscribe" -> Reply.Result("""{"height":${held.store.tipHeight + 1},"hex":"${"ab".repeat(80)}"}""")
                "blockchain.block.header" -> Reply.Result("\"" + Hex.encode(held.store.header((params[0] as Long).toInt())!!.raw) + "\"")
                else -> Reply.Result(honest)
            }
        }
        assertIs<ServerCheckResult.Passed>(test(held, ahead, pinned(rightPinOfRig)))
        val other = chainOf(3, tag = 7)
        assertEquals(held.store.tipHeight, other.store.tipHeight)
        assertEquals(ServerCheckResult.Failed(ServerWhy.TIP_MISMATCH), test(held, serverOf({ other.store }, ArrayList()), pinned(rightPinOfRig)))
        val longer = chainOf(12)
        assertEquals(ServerCheckResult.Failed(ServerWhy.BEHIND), test(longer, serverOf({ held.store }, ArrayList()), pinned(rightPinOfRig)))
    }

    @Test
    fun `a server that does not speak the protocol, or cannot read a history, fails with its reason`() {
        val held = chainOf(2)
        val silent = Behavior { _, _, _ -> Reply.Result("null") }
        assertEquals(ServerCheckResult.Failed(ServerWhy.NOT_ELECTRUM), test(held, silent, pinned(rightPinOfRig)))
        val noHistory = Behavior { method, params, honest ->
            if (method == "blockchain.scripthash.get_history") Reply.Error(2, "history too large")
            else serverOf({ held.store }, ArrayList()).apply(method, params, honest)
        }
        assertEquals(ServerCheckResult.Failed(ServerWhy.HISTORY_FAILED), test(held, noHistory, pinned(rightPinOfRig)))
    }

    @Test
    fun `a pin is accepted with the right key and refused with another, and a self-signed server without one is refused`() {
        val held = chainOf(2)
        val behavior = serverOf({ held.store }, ArrayList())
        assertIs<ServerCheckResult.Passed>(test(held, behavior, pinned(rightPinOfRig)))
        assertEquals(ServerCheckResult.Failed(ServerWhy.PIN_MISMATCH), test(held, behavior, pinned("00".repeat(32))))
        assertEquals(ServerCheckResult.Failed(ServerWhy.UNREACHABLE),
            test(held, behavior, io.github.rexstarbsv.simplysats.core.electrum.Endpoint("selfsigned.test.invalid", 50002)))
    }

    @Test
    fun `the test button through the view model shows the result on the row`() {
        val s = NetworkSettings()
        s.addUserServer("electrum.example.org")
        val vm = ServersViewModel(s) { ep ->
            assertEquals("electrum.example.org", ep.host)
            ServerCheckResult.Passed(10, 0)
        }
        val id = vm.state.servers.single().id
        assertNull(vm.state.servers.single().test)
        vm.test(id)
        assertEquals(ServerTestState.Done(ServerCheckResult.Passed(10, 0)), vm.state.servers.single().test)
        // a failure of the test itself is shown, never thrown to the screen
        val broken = ServersViewModel(s) { throw IllegalStateException("boom") }
        broken.test(id)
        assertEquals(ServerTestState.Done(ServerCheckResult.Failed(ServerWhy.UNREACHABLE)), broken.state.servers.single().test)
    }

    // ---- offline mode, the no-Tor switch and the onion rule apply to user servers like everything else

    @Test
    fun `offline refuses a user server, and an onion server needs Tor`() {
        val held = chainOf(2)
        val net = NetworkSession(NetworkSettings())
        val transport = TorElectrumTransport({ null }, allowances = net::allowances, gate = net)
        val check = ServerCheck(transport, { held.store })
        val clearnet = io.github.rexstarbsv.simplysats.core.electrum.Endpoint("electrum.example.org", 50002)
        val onion = io.github.rexstarbsv.simplysats.core.electrum.Endpoint(Endpoint.onionFor(ByteArray(32) { (it + 3).toByte() }), 50001, tls = false)
        assertEquals(ServerCheckResult.Failed(ServerWhy.OFFLINE), check.test(clearnet))
        assertEquals(ServerCheckResult.Failed(ServerWhy.OFFLINE), check.test(onion))
        // online without Tor (the switch): an onion address has no route, and neither has a clearnet one while Tor is not up
        net.goOnline()
        net.setWithoutTor(true)
        assertEquals(ServerCheckResult.Failed(ServerWhy.NO_ROUTE), check.test(onion))
        net.setWithoutTor(false)
        assertEquals(ServerCheckResult.Failed(ServerWhy.NO_ROUTE), check.test(onion))
        assertEquals(ServerCheckResult.Failed(ServerWhy.NO_ROUTE), check.test(clearnet))
    }

    @Test
    fun `a lookup of a user server while offline reads as blocked, never as a failure of the server`() {
        val settings = NetworkSettings(builtIn = emptyList())
        settings.addUserServer(mine)
        val net = NetworkSession(settings)
        val chain = TestChain(Chain.REGTEST.startStore())
        LedgerRig(chain = chain, rig = ChainRig(chain, 1, liveOperators = settings::operators, minSources = { 1 })).use { lr ->
            val transport = TorElectrumTransport({ null }, allowances = net::allowances, gate = net)
            val engine = lr.rig.engineOver(transport)
            val r = engine.lookup(listOf(lr.address(0, 0)), io.github.rexstarbsv.simplysats.core.electrum.Purpose.ROUTINE)
            val a = r.answers.getValue(lr.address(0, 0)).single()
            assertIs<io.github.rexstarbsv.simplysats.core.electrum.OperatorAnswer.Failed>(a)
            assertEquals(io.github.rexstarbsv.simplysats.core.electrum.FailReason.BLOCKED, a.reason)
            assertEquals(ownIdOf(settings), a.operatorId)
        }
    }

    private fun ownIdOf(s: NetworkSettings) = s.userServers.single().operatorId

    private companion object {
        val PIN_OF_TEST = "70ded2ee13d587e7a371d02a85c56451987155db3f312cb827c1b09f93f2d77b"
    }
}
