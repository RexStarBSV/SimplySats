// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.ledger.LedgerHub
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.StateUnavailable
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.lock.ThrottlePolicy
import io.github.rexstarbsv.simplysats.core.lock.ThrottleState
import io.github.rexstarbsv.simplysats.core.net.FileNetworkStore
import io.github.rexstarbsv.simplysats.core.net.NetworkSettings
import io.github.rexstarbsv.simplysats.core.net.SavedNetwork
import io.github.rexstarbsv.simplysats.core.net.SavedServer
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.LegacyThrottle
import io.github.rexstarbsv.simplysats.core.vault.SealedThrottleStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The scan state, the network choices and the unlock counters are sealed, padded records: what they hold is not in the file. */
class SealedTracesTest {
    private class FailingFiles : MemoryFiles() {
        var failWrites = false
        var failDeletes = false
        override fun write(path: String, bytes: ByteArray) { if (failWrites) throw java.io.IOException("disk full"); super.write(path, bytes) }
        override fun deleteFile(path: String) { if (failDeletes) throw java.io.IOException("busy"); super.deleteFile(path) }
    }

    private fun flip(b: ByteArray, at: Int) = b.copyOf().also { it[at] = if (it[at] == 'A'.code.toByte()) 'B'.code.toByte() else 'A'.code.toByte() }

    // ---- the mechanism

    @Test
    fun `a record opens to its payload and shows only its size class`() {
        val seal = DeviceSeal(SoftKeys())
        val rec = DeviceSeal.THROTTLE
        val a = seal.seal(rec, byteArrayOf(1, 2, 3))
        val b = seal.seal(rec, ByteArray(100) { 7 })
        assertEquals(rec.fileBytes(128), a.size)
        assertEquals(a.size, b.size)
        assertEquals(208, a.size)
        assertContentEquals(byteArrayOf(1, 2, 3), (seal.open(rec, a) as DeviceSeal.Opened.Ok).payload)
        assertContentEquals(ByteArray(100) { 7 }, (seal.open(rec, b) as DeviceSeal.Opened.Ok).payload)
        assertFailsWith<IllegalArgumentException> { seal.seal(rec, ByteArray(124)) }
        val scan = DeviceSeal.scan("w1")
        assertEquals(seal.seal(scan, ByteArray(10)).size, seal.seal(scan, ByteArray(60_000)).size)
        assertNotEquals(seal.seal(scan, ByteArray(10)).size, seal.seal(scan, ByteArray(70_000)).size)
        assertEquals(scan.fileBytes(64 * 1024), seal.seal(scan, ByteArray(10)).size)
        assertNotEquals(String(a), String(seal.seal(rec, byteArrayOf(1, 2, 3))), "a fresh IV each time")
    }

    private fun assertContentEquals(a: ByteArray, b: ByteArray) = assertTrue(a.contentEquals(b))

    @Test
    fun `a changed, cut, foreign or wrong-key record is Damaged and a Keystore that fails is Unavailable`() {
        val keys = SoftKeys()
        val seal = DeviceSeal(keys)
        val rec = DeviceSeal.NETWORK
        val file = seal.seal(rec, "hello".toByteArray())
        for (at in listOf(0, 5, file.size / 2, file.size - 5)) assertEquals(DeviceSeal.Opened.Damaged, seal.open(rec, flip(file, at)), "byte $at")
        assertEquals(DeviceSeal.Opened.Damaged, seal.open(rec, file.copyOf(file.size - 4)))
        assertEquals(DeviceSeal.Opened.Damaged, seal.open(rec, ByteArray(0)))
        assertEquals(DeviceSeal.Opened.Damaged, seal.open(rec, "not base64 !!".toByteArray()))
        assertEquals(DeviceSeal.Opened.Damaged, seal.open(DeviceSeal.THROTTLE, file), "another kind of record")
        assertEquals(DeviceSeal.Opened.Damaged, DeviceSeal(SoftKeys()).open(rec, file), "another phone's key")
        val other = DeviceSeal.scan("w1")
        val scan = seal.seal(other, byteArrayOf(9))
        assertEquals(DeviceSeal.Opened.Damaged, seal.open(DeviceSeal.scan("w2"), scan), "another wallet's record")
        keys.keys.remove(DeviceSeal.ALIAS)
        assertEquals(DeviceSeal.Opened.Damaged, seal.open(rec, file), "the seal key is gone")
        val keys2 = SoftKeys()
        val seal2 = DeviceSeal(keys2)
        val f2 = seal2.seal(rec, byteArrayOf(1))
        keys2.fault = IllegalStateException("busy")
        assertEquals(DeviceSeal.Opened.Unavailable, seal2.open(rec, f2))
        assertFailsWith<DeviceSeal.SealFault> { seal2.seal(rec, byteArrayOf(1)) }
    }

    @Test
    fun `each record has its own subkey, so one record cannot be opened as another`() {
        val seal = DeviceSeal(SoftKeys())
        val a = seal.seal(DeviceSeal.scan("w1"), byteArrayOf(1))
        val b = seal.seal(DeviceSeal.scan("w2"), byteArrayOf(1))
        assertNotEquals(String(a), String(b))
        assertTrue(DeviceSeal.scan("w1").info().contentEquals("simplysats scan/w1/state v1".toByteArray()))
        assertEquals(DeviceSeal.Opened.Damaged, seal.open(DeviceSeal.scan("w1"), b))
    }

    // ---- the unlock counters

    private class Legacy(var values: Map<String, Any?>?) : LegacyThrottle {
        var removed = 0
        var failRemove = false
        override fun read() = values
        override fun remove() { if (failRemove) throw java.io.IOException("busy"); removed++; values = null }
    }

    private class Clocks { var wall = 1_000_000L; var mono = 5_000L; var boot = "7" }

    private fun store(files: MemoryFiles, seal: DeviceSeal, legacy: LegacyThrottle = Legacy(null), c: Clocks = Clocks()) =
        SealedThrottleStore(files, seal, legacy, { c.wall }, { c.mono }, { c.boot })

    @Test
    fun `the counters round trip, the file is always the same size and a success leaves a zero record`() {
        val files = MemoryFiles()
        val seal = DeviceSeal(SoftKeys())
        val s = store(files, seal)
        assertNull(s.load())
        assertNull(files.read("settings/throttle"))
        s.save(ThrottleState(6, 4_000, 123, 456, "zq-boot-7731-kx"))
        val got = s.load()!!
        assertEquals(listOf(6, 4_000L, 123L, 456L, "zq-boot-7731-kx"), listOf(got.fails, got.delayMs, got.startMono, got.startWall, got.boot))
        val size = files.read("settings/throttle")!!.size
        assertEquals(208, size)
        s.save(ThrottleState(14, ThrottlePolicy.MAX_DELAY_MS, Long.MAX_VALUE, Long.MAX_VALUE, "0123456789012345678901234567890123456789"))
        assertEquals(size, files.read("settings/throttle")!!.size)
        s.clear()
        assertEquals(size, files.read("settings/throttle")!!.size)
        assertNull(s.load())
        assertFalse(String(files.read("settings/throttle")!!).contains("zq-boot-7731-kx"))
    }

    @Test
    fun `a throttle driven by the sealed store counts, waits and clears`() {
        val files = MemoryFiles()
        val seal = DeviceSeal(SoftKeys())
        val c = Clocks()
        val t = Throttle(store(files, seal, c = c), { c.wall }, { c.mono }, { c.boot })
        repeat(6) { t.recordFailure() }
        assertTrue(t.blockedMs() > 0)
        val again = Throttle(store(files, seal, c = c), { c.wall }, { c.mono }, { c.boot })
        assertEquals(6, again.fails())
        assertTrue(again.blockedMs() > 0)
        again.recordSuccess()
        assertEquals(0, Throttle(store(files, seal, c = c), { c.wall }, { c.mono }, { c.boot }).fails())
    }

    @Test
    fun `a record that is changed, cut or from another key reads as the longest wait and is written back, never as no failures`() {
        for (damage in listOf<(ByteArray) -> ByteArray>({ flip(it, 20) }, { it.copyOf(it.size - 8) }, { ByteArray(0) }, { "garbage".toByteArray() })) {
            val files = MemoryFiles()
            val seal = DeviceSeal(SoftKeys())
            val c = Clocks()
            val s = store(files, seal, c = c)
            s.save(ThrottleState(1, 0, 1, 1, "7"))
            files.write("settings/throttle", damage(files.read("settings/throttle")!!))
            val got = s.load()!!
            assertTrue(got.fails > ThrottlePolicy.FREE_ATTEMPTS)
            assertEquals(ThrottlePolicy.MAX_DELAY_MS, got.delayMs)
            assertEquals(c.mono, got.startMono)
            c.mono += 60_000
            val next = s.load()!!
            assertEquals(c.mono - 60_000, next.startMono, "written back: the wait counts down and does not restart at each read")
            s.clear()
            assertNull(s.load(), "the right secret clears it: no lockout for good")
        }
        val files = MemoryFiles()
        val s = store(files, DeviceSeal(SoftKeys()))
        s.save(ThrottleState(3, 0, 1, 1, "7"))
        val other = store(files, DeviceSeal(SoftKeys()))
        assertTrue(other.load()!!.fails > ThrottlePolicy.FREE_ATTEMPTS, "a record of another phone's key")
    }

    @Test
    fun `a Keystore that does not answer reads as the longest wait and writes nothing`() {
        val files = MemoryFiles()
        val keys = SoftKeys()
        val s = store(files, DeviceSeal(keys))
        s.save(ThrottleState(2, 0, 1, 1, "7"))
        val before = files.read("settings/throttle")!!
        keys.fault = IllegalStateException("busy")
        assertEquals(ThrottlePolicy.MAX_DELAY_MS, s.load()!!.delayMs)
        assertTrue(before.contentEquals(files.read("settings/throttle")!!))
        keys.fault = null
        assertEquals(2, s.load()!!.fails)
    }

    @Test
    fun `plain counters are moved over in a crash safe order`() {
        val v2 = mapOf("unlock_v" to 2, "unlock_fails" to 6, "unlock_delay_ms" to 8_000L, "unlock_start_mono" to 11L, "unlock_start_wall" to 22L, "unlock_boot" to "9")
        // the normal move
        run {
            val files = MemoryFiles()
            val legacy = Legacy(v2)
            val got = store(files, DeviceSeal(SoftKeys()), legacy).load()!!
            assertEquals(6, got.fails)
            assertNull(legacy.values)
            assertNotNull(files.read("settings/throttle"))
        }
        // version 1 (no unlock_v) is no longer read as a short wait: it reads as the longest wait, starting now
        run {
            val c = Clocks()
            val legacy = Legacy(mapOf("unlock_fails" to 7, "unlock_next_at" to c.wall + 3_000))
            val got = store(MemoryFiles(), DeviceSeal(SoftKeys()), legacy, c).load()!!
            assertEquals(ThrottlePolicy.FREE_ATTEMPTS + 10, got.fails)
            assertEquals(ThrottlePolicy.MAX_DELAY_MS, got.delayMs)
            assertEquals(c.mono, got.startMono)
        }
        // a stop after the sealed record is written and before the old counters are removed: both exist, the sealed one wins, the old goes
        run {
            val files = MemoryFiles()
            val seal = DeviceSeal(SoftKeys())
            val legacy = Legacy(v2)
            legacy.failRemove = true
            store(files, seal, legacy).load()
            assertNotNull(files.read("settings/throttle"))
            assertNotNull(legacy.values)
            files.write("settings/throttle", seal.seal(DeviceSeal.THROTTLE, ByteArray(29 + 1).also { java.nio.ByteBuffer.wrap(it).putInt(8).putLong(1000).putLong(1).putLong(1).put(1).put('9'.code.toByte()) }))
            legacy.failRemove = false
            assertEquals(8, store(files, seal, legacy).load()!!.fails)
            assertNull(legacy.values)
        }
        // a stop before the sealed record could be written: the old counters stay and are still counted
        run {
            val files = FailingFiles().also { it.failWrites = true }
            val legacy = Legacy(v2)
            assertEquals(6, store(files, DeviceSeal(SoftKeys()), legacy).load()!!.fails)
            assertNotNull(legacy.values)
            assertNull(files.read("settings/throttle"))
            files.failWrites = false
            assertEquals(6, store(files, DeviceSeal(SoftKeys()), legacy).load()!!.fails)
        }
        // plain counters with no failures are only removed
        run {
            val legacy = Legacy(mapOf("unlock_v" to 2, "unlock_fails" to 0))
            assertNull(store(MemoryFiles(), DeviceSeal(SoftKeys()), legacy).load())
            assertNull(legacy.values)
        }
        // a plain version this build does not know is the longest wait, as before
        run {
            val got = store(MemoryFiles(), DeviceSeal(SoftKeys()), Legacy(mapOf("unlock_v" to 9, "unlock_fails" to 3))).load()!!
            assertEquals(ThrottlePolicy.MAX_DELAY_MS, got.delayMs)
        }
    }

    @Test
    fun `a success with nothing counted leaves the record and its file time alone`() {
        val files = MemoryFiles()
        val s = store(files, DeviceSeal(SoftKeys()))
        s.save(ThrottleState(2, 0, 1, 1, "7"))
        s.clear()
        val zero = files.read("settings/throttle")!!
        s.clear()
        assertTrue(zero.contentEquals(files.read("settings/throttle")!!))
    }

    @Test
    fun `clearing works when the record cannot be written`() {
        val files = FailingFiles()
        val s = store(files, DeviceSeal(SoftKeys()))
        s.save(ThrottleState(5, 0, 1, 1, "7"))
        files.failWrites = true
        s.clear()
        assertNull(s.load())
    }

    // ---- the network choices

    private val own = SavedNetwork("https://bridge.example.org", 1, listOf(SavedServer("electrum.example.org:50002", "sha256//" + "A".repeat(43) + "="), SavedServer("node.example.net", "")), true)

    @Test
    fun `the network choices round trip in a file of one size whatever they hold`() {
        val files = MemoryFiles()
        val seal = DeviceSeal(SoftKeys())
        val s = FileNetworkStore(files, seal)
        assertEquals(SavedNetwork(), s.load())
        assertNull(files.read("settings/network"))
        s.save(SavedNetwork())
        val size = files.read("settings/network")!!.size
        assertEquals(DeviceSeal.NETWORK.fileBytes(16384), size)
        s.save(own)
        assertEquals(size, files.read("settings/network")!!.size)
        val got = FileNetworkStore(files, seal).load()
        assertEquals(own, got)
        val text = String(files.read("settings/network")!!)
        assertFalse(text.contains("example") || text.contains("{"))
        val worst = SavedNetwork("https://" + "b".repeat(240) + ".example.org", 2, List(NetworkSettings.MAX_SERVERS) { SavedServer("ssl://" + "h".repeat(250) + ":50002", "x".repeat(200)) }, false)
        s.save(worst)
        assertEquals(size, files.read("settings/network")!!.size)
        assertEquals(worst, s.load())
    }

    @Test
    fun `a plain network file from an earlier build is read once and sealed in its place`() {
        val files = MemoryFiles()
        val seal = DeviceSeal(SoftKeys())
        files.write("settings/network", """{"v":1,"bridge":"https://bridge.example.org","minSources":1,"servers":[{"address":"node.example.net","pin":""}],"onlyMine":true}""".toByteArray())
        val got = FileNetworkStore(files, seal).load()
        assertEquals("https://bridge.example.org", got.bridge)
        assertEquals(1, got.minSources)
        assertTrue(got.onlyMine)
        val now = files.read("settings/network")!!
        assertNotEquals('{'.code.toByte(), now[0])
        assertFalse(String(now).contains("example"))
        assertEquals(got, FileNetworkStore(files, seal).load())
        // a stop before the sealed file could be written leaves the plain file whole
        val broken = FailingFiles()
        broken.write("settings/network", """{"v":1,"bridge":"https://bridge.example.org"}""".toByteArray())
        broken.failWrites = true
        assertEquals("https://bridge.example.org", FileNetworkStore(broken, seal).load().bridge)
        assertEquals('{'.code.toByte(), broken.read("settings/network")!![0])
    }

    @Test
    fun `a damaged network record is not read as the user's choices and is kept beside before the next save`() {
        val files = MemoryFiles()
        val seal = DeviceSeal(SoftKeys())
        var now = 1_700_000_000_000L
        val s = FileNetworkStore(files, seal, clock = { now })
        s.save(own)
        val good = files.read("settings/network")!!
        files.write("settings/network", flip(good, 30))
        val broken = flip(good, 30)
        assertEquals(SavedNetwork(), s.load())
        assertTrue(broken.contentEquals(files.read("settings/network")!!), "reading changes nothing")
        s.save(SavedNetwork(minSources = 1))
        assertTrue(broken.contentEquals(files.read("settings/network.unreadable-$now")!!))
        assertEquals(1, s.load().minSources)
    }

    @Test
    fun `a Keystore that does not answer neither reads nor overwrites the network record`() {
        val files = MemoryFiles()
        val keys = SoftKeys()
        val s = FileNetworkStore(files, DeviceSeal(keys))
        s.save(own)
        val before = files.read("settings/network")!!
        keys.fault = IllegalStateException("busy")
        assertEquals(SavedNetwork(), s.load())
        assertFailsWith<IllegalStateException> { s.save(SavedNetwork(minSources = 2)) }
        assertTrue(before.contentEquals(files.read("settings/network")!!))
        keys.fault = null
        assertEquals(own, s.load())
        s.save(SavedNetwork())
        assertEquals(SavedNetwork(), s.load())
    }

    // ---- the scan state

    @Test
    fun `the scan state is sealed in a padded file, read back, and moved over from a plain file`() {
        LedgerRig().use { r ->
            r.pay(0, 0, 25_000, mine = true)
            val ledger = r.ledger()
            ledger.refresh()
            val raw = r.files.read("scan/w1/state")!!
            val text = String(raw)
            assertFalse(text.contains(LedgerStore.HEADER) || text.contains(r.xpub) || text.contains("25000"))
            assertEquals(DeviceSeal.scan("w1").fileBytes(64 * 1024), raw.size)
            val saved = (r.store.load("w1") as LedgerStore.Loaded.Ok).state
            assertEquals(25_000L, saved.coins.sumOf { it.sats })
            // the plain file of an earlier build
            val payload = (r.deviceSeal.open(DeviceSeal.scan("w1"), raw) as DeviceSeal.Opened.Ok).payload
            assertTrue(String(payload).startsWith(LedgerStore.HEADER))
            r.files.write("scan/w1/state", payload)
            val moved = r.store.load("w1")
            assertIs<LedgerStore.Loaded.Ok>(moved)
            assertEquals(saved.secret, moved.state.secret)
            assertNotEquals(LedgerStore.HEADER, String(r.files.read("scan/w1/state")!!, 0, 6))
            assertEquals(raw.size, r.files.read("scan/w1/state")!!.size)
            // a plain file that does not check is Damaged, and stays as it was
            val bad = payload.copyOf().also { it[it.size - 10] = (it[it.size - 10] + 1).toByte() }
            r.files.write("scan/w1/state", bad)
            assertIs<LedgerStore.Loaded.Damaged>(r.store.load("w1"))
            assertTrue(bad.contentEquals(r.files.read("scan/w1/state")!!))
        }
    }

    @Test
    fun `a wallet's state moved to another wallet's folder is Damaged, and another header line is Damaged`() {
        LedgerRig().use { r ->
            r.pay(0, 0, 25_000, mine = true)
            r.ledger().refresh()
            r.files.write("scan/w2/state", r.files.read("scan/w1/state")!!)
            assertIs<LedgerStore.Loaded.Damaged>(r.store.load("w2"))
            val payload = (r.deviceSeal.open(DeviceSeal.scan("w1"), r.files.read("scan/w1/state")!!) as DeviceSeal.Opened.Ok).payload
            r.files.write("scan/w1/state", r.deviceSeal.seal(DeviceSeal.scan("w1"), String(payload).replace(LedgerStore.HEADER, "simplysats-scan-v9").toByteArray()))
            assertIs<LedgerStore.Loaded.Damaged>(r.store.load("w1"))
        }
    }

    @Test
    fun `a stopped write leaves the earlier state whole`() {
        val files = FailingFiles()
        val keys = SoftKeys()
        val store = LedgerStore(files, DeviceSeal(keys))
        store.save("w1", io.github.rexstarbsv.simplysats.core.ledger.LedgerState.fresh())
        val before = files.read("scan/w1/state")!!
        files.failWrites = true
        assertFailsWith<java.io.IOException> { store.save("w1", io.github.rexstarbsv.simplysats.core.ledger.LedgerState.fresh()) }
        assertTrue(before.contentEquals(files.read("scan/w1/state")!!))
        assertIs<LedgerStore.Loaded.Ok>(store.load("w1"))
    }

    @Test
    fun `a Keystore that does not answer is not a damaged state, nothing is read and nothing is replaced`() {
        LedgerRig().use { r ->
            r.pay(0, 0, 25_000, mine = true)
            r.ledger().refresh()
            val before = r.files.read("scan/w1/state")!!
            r.keys.fault = IllegalStateException("busy")
            assertIs<LedgerStore.Loaded.Unavailable>(r.store.load("w1"))
            assertFailsWith<StateUnavailable> { r.ledger() }
            val seals = io.github.rexstarbsv.simplysats.core.data.InkanSealProvider()
            val info = io.github.rexstarbsv.simplysats.core.model.WalletInfo("w1", "W", io.github.rexstarbsv.simplysats.core.model.ColdLevel.THREE, seals.wallet(r.account.pubKey), true, true, 0, false)
            val hub = LedgerHub({ listOf(info) }, { r.xpub }, seals, r.store) { _, _ -> r.ledger() }
            assertNull(hub.ledger("w1"))
            assertTrue(before.contentEquals(r.files.read("scan/w1/state")!!))
            r.keys.fault = null
            assertEquals(25_000L, r.ledger().snapshot().state.coins.sumOf { it.sats })
        }
    }

    @Test
    fun `a wallet with no readable scan shows no balance, whatever the inner network holds`() {
        LedgerRig().use { r ->
            r.pay(0, 0, 25_000, mine = true)
            r.ledger().refresh()
            r.keys.fault = IllegalStateException("busy")
            val seals = io.github.rexstarbsv.simplysats.core.data.InkanSealProvider()
            val info = io.github.rexstarbsv.simplysats.core.model.WalletInfo("w1", "W", io.github.rexstarbsv.simplysats.core.model.ColdLevel.THREE, seals.wallet(r.account.pubKey), true, true, 0, false)
            val hub = LedgerHub({ listOf(info) }, { r.xpub }, seals, r.store) { _, _ -> r.ledger() }
            val inner = object : io.github.rexstarbsv.simplysats.core.data.WalletNetwork {
                override fun balance(id: String) = io.github.rexstarbsv.simplysats.core.model.Balance(13_581_678, 180_000)
                override fun route() = io.github.rexstarbsv.simplysats.core.model.RouteState.TOR
                override fun retryRoute() {}
            }
            val net = io.github.rexstarbsv.simplysats.core.ledger.LedgerNetwork(inner, hub)
            assertNull(net.balance("w1"), "an unreadable scan is no balance, not zero")
            assertEquals(io.github.rexstarbsv.simplysats.core.model.Balance(0, 0), net.balance("nobody"))
            assertEquals(io.github.rexstarbsv.simplysats.core.model.Balance(0, 0), io.github.rexstarbsv.simplysats.core.tor.RouteOnlyNetwork.balance("w1"))
        }
    }

    @Test
    fun `the saved size grows by steps and a state of any wallet is the same size at the smallest step`() {
        LedgerRig().use { r ->
            r.ledger("a").refresh()
            r.pay(0, 0, 1_000, mine = true)
            r.ledger("b").refresh()
            assertEquals(r.files.read("scan/a/state")!!.size, r.files.read("scan/b/state")!!.size)
        }
    }
}
