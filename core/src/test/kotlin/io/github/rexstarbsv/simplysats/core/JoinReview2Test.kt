// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.data.StorageProblem
import io.github.rexstarbsv.simplysats.core.data.UnlockResult
import io.github.rexstarbsv.simplysats.core.data.UnreadableKind
import io.github.rexstarbsv.simplysats.core.lock.LockKind
import io.github.rexstarbsv.simplysats.core.model.StartFailureCause
import io.github.rexstarbsv.simplysats.core.model.StartResult
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import io.github.rexstarbsv.simplysats.core.vm.HomeViewModel
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel
import io.github.rexstarbsv.simplysats.core.vm.UnlockError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What the re-check of the join found: a stale or busy entry is never erased, and a lock that cannot be looked at is never "no lock". */
class JoinReview2Test {
    private val pin = "4829150731"

    private fun two(files: MemoryFiles = MemoryFiles()): Pair<VaultRig, String> {
        val r = VaultRig(files = files); r.vault.setLock(LockKind.PIN, pin)
        val id = r.vault.newId(); r.vault.addWithSeed(id, PHRASE_24, "", "W", pin); r.vault.addWithSeed(r.vault.newId(), PHRASE_12, "", "O", pin)
        return r to id
    }

    @Test fun aLostEntryThatIsOnlyBusyNowIsNotErased() {
        var bad = ""
        val f = object : MemoryFiles() { override fun read(path: String): ByteArray? { if (bad.isNotEmpty() && path == bad) throw java.io.FileNotFoundException("EIO"); return super.read(path) } }
        val (r, id) = two(f)
        val rec = f.map.remove("wallets/$id/wallet.json")!!
        r.wallets.start(); assertEquals(1, r.wallets.damaged().size)
        f.map["wallets/$id/wallet.json"] = rec; bad = "wallets/$id/wallet.json"
        val out = r.wallets.eraseDamaged(id, pin)
        assertEquals(UnlockResult.CannotOpen(StorageProblem.CHANGED_NOW), out)
        assertTrue(f.map.containsKey("wallets/$id/seed_state.json"), "nothing was erased")
    }

    @Test fun anEntryThatIsTrulyDamagedCanStillBeErasedWithThePin() {
        val (r, id) = two()
        r.files.map.remove("wallets/$id/wallet.json")
        r.wallets.start(); assertEquals(1, r.wallets.damaged().size)
        assertEquals(UnlockResult.Wrong, r.wallets.eraseDamaged(id, "0000000000"))
        assertTrue(r.files.map.keys.any { it.startsWith("wallets/$id/seed") })
        assertEquals(UnlockResult.Ok, r.wallets.eraseDamaged(id, pin))
        assertTrue(r.files.map.keys.none { it.startsWith("wallets/$id/") })
    }

    @Test fun aRecordFromANewerVersionCanStillBeErasedWithThePin() {
        val (r, id) = two()
        val rec = String(r.files.map["wallets/$id/wallet.json"]!!).replaceFirst(Regex("\"v\"\\s*:\\s*\\d+"), "\"v\":99").toByteArray()
        r.files.map["wallets/$id/wallet.json"] = rec
        r.wallets.start()
        assertEquals(StorageProblem.NEWER_VERSION, r.wallets.damaged().single().problem)
        assertEquals(UnlockResult.Ok, r.wallets.eraseDamaged(id, pin))
    }

    @Test fun theScreenSaysTheWalletOpensAgainAndNothingWasErasedAndTheListIsRead() {
        val (r, id) = two()
        val rec = r.files.map.remove("wallets/$id/wallet.json")!!
        r.wallets.start()
        val fx = FakeBackend(r.seals, SampleWordList(), { r.now }, 0, null) { r.wallets.wallets() }
        val s = Services(r.wallets, r.wallets, r.wallets, r.wallets.addressBook(fx), fx, fx, r.lock, Bip39WordList(), r.seals) { r.now }
        val home = HomeViewModel(s, SettingsViewModel(s))
        assertEquals(1, home.state.damaged.size)
        r.files.map["wallets/$id/wallet.json"] = rec
        home.eraseDamaged(id, pin)
        assertEquals(UnlockError.STORAGE, home.state.damagedError)
        assertEquals(StorageProblem.CHANGED_NOW, home.state.damagedProblem)
        assertEquals(0, home.state.damaged.size, "the list was read again: it opens now")
        assertEquals(2, home.state.wallets.size)
        assertTrue(r.files.map.keys.any { it.startsWith("wallets/$id/seed") })
    }

    @Test fun aLockThatCannotBeLookedAtIsNeverNoLockOnAnyNumberOfStarts() {
        var on = false
        class F : MemoryFiles() {
            override fun read(path: String): ByteArray? = if (on && path == "lock.json") null else super.read(path)
            override fun provenAbsent(path: String): Boolean = if (on && path == "lock.json") false else super.provenAbsent(path)
        }
        val (r, id) = two(F())
        fun again(): VaultRig = VaultRig(files = F().also { it.map.putAll(r.files.map) }).also { it.keys.keys.putAll(r.keys.keys) }
        on = true
        val first = r.wallets.start()
        assertEquals(StartResult.Failed(StartFailureCause.STORAGE_UNREADABLE), first, "busy, never a first run")
        val b = again(); b.wallets.start()
        assertEquals(UnreadableKind.NONE, b.wallets.unreadable(), "never offered")
        assertTrue(b.wallets.eraseUnreadable(null) != UnlockResult.Ok)
        assertTrue(b.files.map.containsKey("wallets/$id/seed_state.json"))
        // a whole week of such starts still never offers it
        repeat(8) { again().also { x -> x.wallets.start(); assertEquals(UnreadableKind.NONE, x.wallets.unreadable()) } }
        assertTrue(r.lock.isSet, "a lock that cannot be looked at counts as set")
    }

    @Test fun aLockWhoseReadThrowsDoesNotStopTheStartAndTryAgainRecovers() {
        var on = false
        val f = object : MemoryFiles() { override fun read(path: String): ByteArray? { if (on && path == "lock.json") throw java.io.FileNotFoundException("EACCES"); return super.read(path) } }
        val (r, _) = two(f); on = true
        val out = runCatching { r.wallets.start() }
        assertTrue(out.isSuccess, "the start does not throw: ${out.exceptionOrNull()}")
        assertEquals(StartResult.Failed(StartFailureCause.STORAGE_UNREADABLE), out.getOrNull())
        on = false
        assertEquals(StartResult.Ready, r.wallets.start(), "Try again reads the lock and goes on")
    }
}
