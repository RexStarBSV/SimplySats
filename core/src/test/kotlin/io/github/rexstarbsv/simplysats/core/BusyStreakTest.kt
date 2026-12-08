// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.StartFailureCause
import io.github.rexstarbsv.simplysats.core.model.StartResult
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.data.UnreadableKind
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.vault.BusyStreak
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BusyStreakTest {
    private val pin = "4829150731"
    private val hour = 60L * 60 * 1000
    private val busyFault get() = UnrecoverableKeyException("Failed to obtain information about key")
        .apply { initCause(KeyStoreException("Keystore error")) }

    private fun ready(): VaultRig = VaultRig().also { assertIs<VaultOutcome.Done<Unit>>(it.vault.setLock(LockKind.PIN, pin)) }

    /** A new app run on the same phone, [afterHours] later, with the Keystore answering [fault]. */
    private fun VaultRig.next(afterHours: Long, fault: Exception?): VaultRig {
        now += afterHours * hour
        return restart().also { it.keys.fault = fault }
    }

    @Test
    fun `a key loss that shows as busy becomes the lost-lock path after several starts over hours`() {
        var rig = ready()
        val busy = StartResult.Failed(StartFailureCause.STORAGE_UNREADABLE)
        for (i in 1..4) {
            rig = rig.next(2, busyFault)
            assertEquals(busy, rig.wallets.start(), "start $i")
            assertEquals(UnreadableKind.NONE, rig.wallets.unreadable())
        }
        rig = rig.next(2, busyFault)
        assertEquals(StartResult.Failed(StartFailureCause.DATA_DAMAGED), rig.wallets.start())
        assertEquals(UnreadableKind.LOCK_RETRY, rig.wallets.unreadable(), "the first lost start offers no erase")
        rig = rig.next(1, busyFault)
        assertEquals(StartResult.Failed(StartFailureCause.DATA_DAMAGED), rig.wallets.start())
        assertEquals(UnreadableKind.LOCK_LOST, rig.wallets.unreadable(), "the owner's second separate start")
        assertIs<UnlockResult.Ok>(rig.wallets.eraseUnreadable(null))
        assertFalse(rig.files.map.containsKey(BusyStreak.NAME))
    }

    @Test
    fun `many busy starts in a short time never open the escape`() {
        var rig = ready()
        repeat(12) {
            rig = rig.next(0, busyFault)
            assertEquals(StartResult.Failed(StartFailureCause.STORAGE_UNREADABLE), rig.wallets.start())
            assertEquals(UnreadableKind.NONE, rig.wallets.unreadable())
        }
    }

    @Test
    fun `retry in the same run counts once, and one good start ends the streak`() {
        var rig = ready()
        repeat(4) { rig = rig.next(3, busyFault); rig.wallets.start() }
        repeat(10) { rig.wallets.start() }
        rig = rig.next(3, null)
        assertEquals(StartResult.FirstRun, rig.wallets.start())
        assertFalse(rig.files.map.containsKey(BusyStreak.NAME))
        repeat(4) {
            rig = rig.next(3, busyFault)
            assertEquals(StartResult.Failed(StartFailureCause.STORAGE_UNREADABLE), rig.wallets.start())
        }
        assertEquals(UnreadableKind.NONE, rig.wallets.unreadable())
    }

    @Test
    fun `a streak that cannot be written never reaches the limit`() {
        val files = object : MemoryFiles() {
            override fun write(path: String, bytes: ByteArray) {
                if (path == BusyStreak.NAME) error("disk full")
                super.write(path, bytes)
            }
        }
        var t = 0L
        repeat(10) {
            t += 3 * hour
            val s = BusyStreak(files) { t }
            s.note()
            assertFalse(s.exhausted)
        }
        assertTrue(files.map.none { it.key == BusyStreak.NAME })
    }
}
