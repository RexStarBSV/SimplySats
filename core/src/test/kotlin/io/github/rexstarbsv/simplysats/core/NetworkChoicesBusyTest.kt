// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.bridge.BridgeUrl
import io.github.rexstarbsv.simplysats.core.electrum.UserServer
import io.github.rexstarbsv.simplysats.core.net.FileNetworkStore
import io.github.rexstarbsv.simplysats.core.net.NetworkMode
import io.github.rexstarbsv.simplysats.core.net.NetworkSession
import io.github.rexstarbsv.simplysats.core.net.NetworkSettings
import io.github.rexstarbsv.simplysats.core.net.SavedNetwork
import io.github.rexstarbsv.simplysats.core.net.SavedServer
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vm.BridgeViewModel
import io.github.rexstarbsv.simplysats.core.vm.ServersViewModel
import io.github.rexstarbsv.simplysats.core.electrum.ServerCheckResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class NetworkChoicesBusyTest {
    private val own = SavedNetwork("https://bridge.example.org", 1, listOf(SavedServer("electrum.example.org:50002", "")), true)

    private class Phone {
        val files = MemoryFiles()
        val keys = SoftKeys()
        fun store() = FileNetworkStore(files, DeviceSeal(keys))
    }

    private fun busyStart(): Pair<Phone, NetworkSettings> {
        val phone = Phone()
        phone.store().save(own)
        phone.keys.fault = IllegalStateException("busy")
        return phone to NetworkSettings(store = phone.store())
    }

    @Test
    fun `every edit is refused without an exception while the saved choices are unreadable`() {
        val (phone, settings) = busyStart()
        val before = phone.files.read("settings/network")!!.toList()
        assertEquals(UserServer.Result.Refused(UserServer.Problem.STORAGE_BUSY), settings.addUserServer("a.example.org:50002"))
        assertFalse(settings.setMinSources(2))
        assertFalse(settings.setOnlyMine(true))
        assertFalse(settings.removeUserServer("own-x"))
        assertEquals(BridgeUrl.Result.Refused(BridgeUrl.Problem.STORAGE_BUSY), settings.setBridge("https://b.example.org"))
        assertFalse(settings.removeBridge())
        assertTrue(settings.userServers.isEmpty(), "nothing changed in memory")
        assertEquals(before, phone.files.read("settings/network")!!.toList())
    }

    @Test
    fun `the screens show the busy refusal and do not throw`() {
        val (_, settings) = busyStart()
        val servers = ServersViewModel(settings) { ServerCheckResult.Failed(io.github.rexstarbsv.simplysats.core.electrum.ServerWhy.UNREACHABLE) }
        servers.editAddress("a.example.org:50002")
        servers.add()
        assertEquals(UserServer.Problem.STORAGE_BUSY, servers.state.problem)
        servers.setMinSources(2)
        assertEquals(UserServer.Problem.STORAGE_BUSY, servers.state.problem)
        assertFalse(servers.state.minLocked)
        val bridge = BridgeViewModel(settings) { error("no probe") }
        bridge.edit("https://b.example.org")
        bridge.add()
        assertEquals(BridgeUrl.Problem.STORAGE_BUSY, bridge.state.problem)
    }

    @Test
    fun `once the Keystore answers, go online works and the saved choices come back`() {
        val (phone, settings) = busyStart()
        val net = NetworkSession(settings)
        assertFalse(net.goOnline())
        assertEquals(NetworkMode.OFFLINE, net.mode)
        phone.keys.fault = null
        assertTrue(net.goOnline())
        assertEquals(NetworkMode.ONLINE_TOR, net.mode)
        assertEquals(1, settings.minSources)
        assertEquals(1, settings.userServers.size)
        assertTrue(settings.onlyMine)
        assertIs<UserServer.Result.Ok>(settings.addUserServer("another.example.org:50002"))
        assertEquals(2, phone.store().load().servers.size)
    }

    @Test
    fun `a refused go online declines the waiting action and never runs it`() {
        val (_, settings) = busyStart()
        var ran = false
        var declined = false
        val net = NetworkSession(settings)
        assertFalse(net.ensure({ ran = true }, { declined = true }))
        net.accept()
        assertFalse(ran)
        assertTrue(declined)
        assertEquals(NetworkMode.OFFLINE, net.mode)
    }

    @Test
    fun `a store that cannot write is a refusal and leaves the choices as they were`() {
        val files = object : MemoryFiles() {
            var fail = false
            override fun write(path: String, bytes: ByteArray) { if (fail) throw java.io.IOException("disk full"); super.write(path, bytes) }
        }
        val settings = NetworkSettings(store = FileNetworkStore(files, DeviceSeal(SoftKeys())))
        files.fail = true
        assertEquals(UserServer.Result.Refused(UserServer.Problem.STORAGE_BUSY), settings.addUserServer("a.example.org:50002"))
        assertTrue(settings.userServers.isEmpty())
        files.fail = false
        assertIs<UserServer.Result.Ok>(settings.addUserServer("a.example.org:50002"))
    }
}
