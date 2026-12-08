// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.electrum.UserServer
import io.github.rexstarbsv.simplysats.core.ledger.LedgerHub
import io.github.rexstarbsv.simplysats.core.ledger.LedgerState
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.StateUnavailable
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.lock.ThrottlePolicy
import io.github.rexstarbsv.simplysats.core.net.FileNetworkStore
import io.github.rexstarbsv.simplysats.core.net.NetworkMode
import io.github.rexstarbsv.simplysats.core.net.NetworkSession
import io.github.rexstarbsv.simplysats.core.net.NetworkSettings
import io.github.rexstarbsv.simplysats.core.net.SavedNetwork
import io.github.rexstarbsv.simplysats.core.net.SavedServer
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.LegacyThrottle
import io.github.rexstarbsv.simplysats.core.vault.SealedThrottleStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The review of the sealed records: each fix and the test that pins it. */
class SealReviewFixesTest {
    private class FailingFiles : MemoryFiles() {
        var failWrites = false
        override fun write(path: String, bytes: ByteArray) { if (failWrites) throw java.io.IOException("disk full"); super.write(path, bytes) }
    }

    private val own = SavedNetwork(
        "https://bridge.example.org", 1,
        listOf(SavedServer("electrum.example.org:50002", ""), SavedServer("node.example.net", "")), true,
    )

    @Test
    fun `a Keystore that does not answer at start keeps the saved servers through a later edit and keeps the app offline`() {
        val files = MemoryFiles()
        val keys = SoftKeys()
        FileNetworkStore(files, DeviceSeal(keys)).save(own)
        val before = files.read("settings/network")!!
        keys.fault = IllegalStateException("busy")
        val settings = NetworkSettings(store = FileNetworkStore(files, DeviceSeal(keys)))
        assertFalse(settings.choicesReadable)
        assertEquals(
            UserServer.Result.Refused(UserServer.Problem.STORAGE_BUSY),
            settings.addUserServer("another.example.org:50002"),
        )
        assertTrue(before.contentEquals(files.read("settings/network")!!))
        val net = NetworkSession(settings)
        assertFalse(net.goOnline())
        assertEquals(NetworkMode.OFFLINE, net.mode)
        keys.fault = null
        assertEquals(own, FileNetworkStore(files, DeviceSeal(keys)).load())
    }

    @Test
    fun `a transient Keystore error does not make a scan state Damaged and a later save does not replace it`() {
        LedgerRig().use { r ->
            r.pay(0, 0, 25_000, mine = true)
            r.ledger().refresh()
            val before = r.files.read("scan/w1/state")!!
            r.keys.fault = java.security.UnrecoverableKeyException("Failed to obtain information about key")
            assertIs<LedgerStore.Loaded.Unavailable>(r.store.load("w1"))
            r.keys.fault = null
            assertIs<LedgerStore.Loaded.Ok>(r.store.load("w1"))
            assertTrue(before.contentEquals(r.files.read("scan/w1/state")!!))
        }
    }

    @Test
    fun `a damaged scan state is set aside before the first save over it`() {
        LedgerRig().use { r ->
            r.pay(0, 0, 25_000, mine = true)
            r.ledger().refresh()
            val bad = r.files.read("scan/w1/state")!!.copyOf().also { it[40] = if (it[40] == 'A'.code.toByte()) 'B'.code.toByte() else 'A'.code.toByte() }
            r.files.write("scan/w1/state", bad)
            assertIs<LedgerStore.Loaded.Damaged>(r.store.load("w1"))
            r.store.save("w1", LedgerState.fresh())
            assertTrue(bad.contentEquals(r.files.read("scan/w1/state.unreadable")!!))
            assertIs<LedgerStore.Loaded.Ok>(r.store.load("w1"))
        }
    }

    @Test
    fun `the hub asks a scan state that was unavailable again only after a pause`() {
        LedgerRig().use { r ->
            var now = 1_000L
            var asked = 0
            val seals = io.github.rexstarbsv.simplysats.core.data.InkanSealProvider()
            val info = io.github.rexstarbsv.simplysats.core.model.WalletInfo("w1", "W", io.github.rexstarbsv.simplysats.core.model.ColdLevel.THREE, seals.wallet(r.account.pubKey), true, true, 0, false)
            val hub = LedgerHub({ listOf(info) }, { r.xpub }, seals, r.store, { now }) { _, _ -> asked++; if (asked < 3) throw StateUnavailable() else r.ledger() }
            assertEquals(null, hub.ledger("w1"))
            assertEquals(null, hub.ledger("w1"))
            assertEquals(1, asked)
            now += 6_000
            assertEquals(null, hub.ledger("w1"))
            assertEquals(2, asked)
            now += 6_000
            assertTrue(hub.ledger("w1") != null)
        }
    }

    @Test
    fun `a throttle record that cannot be written still counts the wrong try and fails closed`() {
        val files = FailingFiles()
        val seal = DeviceSeal(SoftKeys())
        var now = 1_000_000L
        val legacy = object : LegacyThrottle { override fun read() = null; override fun remove() {} }
        val store = SealedThrottleStore(files, seal, legacy, { now }, { now }, { "b" })
        val throttle = Throttle(store, { now }, { now }, { "b" })
        files.failWrites = true
        repeat(2) { throttle.recordFailure() }
        assertTrue(throttle.fails() >= 2)
        assertEquals(ThrottlePolicy.MAX_DELAY_MS, throttle.blockedMs())
        files.failWrites = false
        throttle.recordSuccess()
        assertEquals(0L, throttle.blockedMs())
        assertEquals(0, throttle.fails())
    }

    @Test
    fun `the scan state limits agree and no step is larger than 16 MiB`() {
        assertEquals(16 * 1024 * 1024, DeviceSeal.SCAN_LARGEST)
        val rec = DeviceSeal.scan("w1")
        assertTrue(rec.sizes.last() == DeviceSeal.SCAN_LARGEST)
        assertTrue(LedgerStore.HEADER.length + 66 + 1 + LedgerStore.MAX_CHARS + DeviceSeal.HEADER <= rec.sizes.last())
    }

    @Test
    fun `a plain network file that does not parse is not kept as a copy, and a damaged sealed one leaves one copy`() {
        val files = MemoryFiles()
        val seal = DeviceSeal(SoftKeys())
        var now = 5L
        files.write("settings/network", """{"v":2,"servers":[{"address":"secret.example.org"}]}""".toByteArray())
        val s = FileNetworkStore(files, seal, clock = { now })
        assertEquals(SavedNetwork(), s.load())
        s.save(own)
        assertTrue(files.map.keys.none { it.startsWith("settings/network.unreadable") })
        assertTrue(files.map.values.none { String(it).contains("secret.example.org") })
        repeat(2) {
            val good = files.read("settings/network")!!
            files.write("settings/network", good.copyOf().also { b -> b[30] = if (b[30] == 'A'.code.toByte()) 'B'.code.toByte() else 'A'.code.toByte() })
            now += 1
            val t = FileNetworkStore(files, seal, clock = { now })
            t.load()
            t.save(own)
        }
        assertEquals(1, files.map.keys.count { it.startsWith("settings/network.unreadable") })
    }
}
