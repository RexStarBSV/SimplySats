// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import io.github.rexstarbsv.simplysats.core.lock.ThrottlePolicy
import io.github.rexstarbsv.simplysats.core.lock.ThrottlePrefs
import io.github.rexstarbsv.simplysats.core.lock.ThrottleState
import io.github.rexstarbsv.simplysats.core.lock.ThrottleStore
import java.nio.ByteBuffer

/** The plain preferences the counters were kept in before they were sealed: read once, then removed. */
interface LegacyThrottle {
    /** The stored entries, or null when there are none. */
    fun read(): Map<String, Any?>?
    fun remove()
}

/**
 * The unlock counters as a sealed record (`settings/throttle`, [DeviceSeal.THROTTLE]), 208 characters whatever they hold and always
 * there once a lock was set (a success writes the zero state), so the file says nothing about how often unlocking failed.
 * It is sealed under the phone's Keystore seal key, not under the lock key: the counters are needed before any secret is typed.
 *
 * Payload: fails(4) delay(8) startMono(8) startWall(8) boot length(1) boot. Order of a move from the plain preferences: the
 * sealed record is written and synced first, the preferences are removed after, so a stop between the two leaves both and the
 * next read removes the old one. A record that does not open or does not read is never read as "no failures": it is
 * written back as the longest wait starting now (never a lockout for good: a right secret still clears it). A Keystore that
 * does not answer reads as the same wait without writing anything.
 */
class SealedThrottleStore(
    private val files: VaultFiles,
    private val seal: DeviceSeal,
    private val legacy: LegacyThrottle,
    private val wall: () -> Long,
    private val mono: () -> Long,
    private val boot: () -> String,
) : ThrottleStore {
    /** The state of a record that could not be written: the count lives on in this process, at the longest wait. */
    @Volatile
    private var unwritten: ThrottleState? = null

    /** The one wait of a seal key that does not answer, made once per run so that it runs out and the lock's own check decides. */
    @Volatile
    private var unreadable: ThrottleState? = null

    private val busy = BusyStreak(files, BUSY_FILE, wall)

    override fun load(): ThrottleState? {
        val disk = loadFromDisk()
        val held = unwritten ?: return disk
        return if (disk == null || disk.fails <= held.fails) held else disk
    }

    private fun loadFromDisk(): ThrottleState? {
        val file = files.read(PATH)
        if (file != null) {
            runCatching { legacy.remove() }
            return when (val o = seal.open(DeviceSeal.THROTTLE, file)) {
                is DeviceSeal.Opened.Ok -> {
                    busy.clear()
                    unreadable = null
                    decode(o.payload).let { s -> if (s == null) failClosed(persist = true) else s.takeIf { it.fails > 0 } }
                }
                DeviceSeal.Opened.Damaged -> carriedOver(file)
                DeviceSeal.Opened.Unavailable -> keyNotAnswering()
            }
        }
        val old = try { legacy.read() } catch (e: Exception) { null } ?: return null
        val state = ThrottlePrefs.read(old, wall(), mono(), boot())
        if (state == null) {
            runCatching { legacy.remove() }
            return null
        }
        runCatching { write(state) }
        return state
    }

    /** A write that fails does not lose the count: the try is held in memory at the longest wait, and the app goes on refusing. */
    override fun save(state: ThrottleState) {
        try {
            write(state)
            unwritten = null
        } catch (e: Exception) {
            unwritten = ThrottleState(
                maxOf(state.fails, ThrottlePolicy.FREE_ATTEMPTS + 10), ThrottlePolicy.MAX_DELAY_MS, mono(), wall(), boot(),
            )
        }
    }

    private fun write(state: ThrottleState) {
        files.write(PATH, seal.seal(DeviceSeal.THROTTLE, encode(state)))
        runCatching { legacy.remove() }
    }

    override fun clear() {
        unwritten = null
        if (unreadableNow()) return
        unreadable = null
        try {
            if (zeroKept()) {
                runCatching { legacy.remove() }
                return
            }
            write(ThrottleState(0, 0, 0, 0, ""))
        } catch (e: Exception) {
            runCatching { files.deleteFile(PATH) }
            runCatching { legacy.remove() }
        }
    }

    /** The record is there but the seal key does not answer: it is kept as it is until the key is replaced, so a restart never gives a fresh guess. */
    private fun unreadableNow(): Boolean {
        val file = files.read(PATH) ?: return false
        return seal.open(DeviceSeal.THROTTLE, file) == DeviceSeal.Opened.Unavailable
    }

    /** The record is there and already says no failures: writing it again would only leave a new file time. */
    private fun zeroKept(): Boolean {
        val file = files.read(PATH) ?: return false
        val o = seal.open(DeviceSeal.THROTTLE, file) as? DeviceSeal.Opened.Ok ?: return false
        return decode(o.payload)?.fails == 0
    }

    /** A record from before the counters had their own key opens under the shared one: the count moves over. Anything else reads as damaged. */
    private fun carriedOver(file: ByteArray): ThrottleState =
        when (val o = seal.open(DeviceSeal.THROTTLE_SHARED, file)) {
            is DeviceSeal.Opened.Ok -> {
                val s = decode(o.payload)
                if (s == null) failClosed(persist = true) else s.also { runCatching { write(it) } }
            }
            DeviceSeal.Opened.Damaged -> failClosed(persist = true)
            DeviceSeal.Opened.Unavailable -> unreadable ?: failClosed(persist = false).also { unreadable = it }
        }

    /** The seal key is there but fails. After a streak of such starts it is set aside and made again, and the record is read as damaged. */
    private fun keyNotAnswering(): ThrottleState {
        busy.note()
        if (busy.exhausted && seal.replaceKey(DeviceSeal.THROTTLE_ALIAS)) {
            busy.clear()
            unreadable = null
            return failClosed(persist = true)
        }
        return unreadable ?: failClosed(persist = false).also { unreadable = it }
    }

    private fun failClosed(persist: Boolean): ThrottleState {
        val s = ThrottleState(ThrottlePolicy.FREE_ATTEMPTS + 10, ThrottlePolicy.MAX_DELAY_MS, mono(), wall(), boot())
        if (persist) runCatching { write(s) }
        return s
    }

    private fun encode(s: ThrottleState): ByteArray {
        val boot = s.boot.toByteArray(Charsets.UTF_8)
        require(boot.size <= MAX_BOOT)
        return ByteBuffer.allocate(29 + boot.size).putInt(s.fails).putLong(s.delayMs).putLong(s.startMono).putLong(s.startWall)
            .put(boot.size.toByte()).put(boot).array()
    }

    private fun decode(p: ByteArray): ThrottleState? {
        if (p.size < 29) return null
        val b = ByteBuffer.wrap(p)
        val fails = b.getInt()
        val delay = b.getLong()
        val startMono = b.getLong()
        val startWall = b.getLong()
        val n = b.get().toInt() and 0xff
        if (n > MAX_BOOT || p.size != 29 + n || fails < 0 || delay !in 0..ThrottlePolicy.MAX_DELAY_MS) return null
        val boot = String(p, 29, n, Charsets.UTF_8)
        return ThrottleState(fails, delay, startMono, startWall, boot)
    }

    companion object {
        const val PATH = "settings/throttle"
        const val VERSION = 1
        const val BUSY_FILE = "keystore_seal_busy_seen"
        private const val MAX_BOOT = 40
    }
}
