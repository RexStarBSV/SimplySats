// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.NOW
import io.github.rexstarbsv.simplysats.core.PHRASE_12
import io.github.rexstarbsv.simplysats.core.backup.Age
import io.github.rexstarbsv.simplysats.core.backup.AgeException
import io.github.rexstarbsv.simplysats.core.backup.BackupPassword
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.HeaderStart
import io.github.rexstarbsv.simplysats.core.ledger.LedgerState
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.lock.ThrottlePolicy
import io.github.rexstarbsv.simplysats.core.net.FileNetworkStore
import io.github.rexstarbsv.simplysats.core.net.SavedNetwork
import io.github.rexstarbsv.simplysats.core.upgrade.Rc1Fixture
import io.github.rexstarbsv.simplysats.core.vault.DamageReason
import io.github.rexstarbsv.simplysats.core.vault.LockHealth
import io.github.rexstarbsv.simplysats.core.vault.SealedThrottleStore
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Target 18: the readers of everything the phone persists, over the frozen rc1 files (gold/g12-upgrade) with random bit flips,
 * byte changes, cuts, extensions and splices. Each reader gives its own typed refusal (damaged, unreadable, the longest wait,
 * the defaults shown as reset, a typed age error) or reads exactly what the original reads, and never an empty or a smaller
 * wallet, a missing file, fewer failures, another seed phrase or a different balance. The cut-at-every-byte pass of
 * UpgradeTruncationTest stays; this one adds the flips and the mixtures.
 */
class UpgradeFormatFuzzTest {
    private val doc: Map<String, Any?> by lazy { Rc1Fixture.load() }
    private fun device(now: Long = NOW + 60_000) = Rc1Fixture.Device(doc, now)

    private val reference by lazy { device() }
    private val pin = Rc1Fixture.PIN

    /** One to three bit flips (half the time), or any of the kit's byte mutations. */
    private fun flips(r: Random, c: List<ByteArray>, maxLen: Int): ByteArray {
        if (r.nextBoolean()) return Mutator(r).mutate(c, maxLen)
        val b = c[r.nextInt(c.size)].copyOf()
        if (b.isEmpty()) return b
        repeat(1 + r.nextInt(3)) { val i = r.nextInt(b.size); b[i] = (b[i].toInt() xor (1 shl r.nextInt(8))).toByte() }
        return b
    }

    private fun campaign(name: String, path: String, weight: Int = 1, check: (Rc1Fixture.Device, ByteArray, FuzzKit.Stats) -> Unit) {
        val whole = reference.bytes(path)
        val s = FuzzKit.campaign("upgrade-$name", listOf(whole), maxLen = whole.size + 4096, weight = weight, mutate = ::flips) { input, stats ->
            val d = device()
            d.files.map[path] = input
            check(d, input, stats)
        }
        assertTrue(s.done > 0, s.toString())
    }

    private fun sig(s: LedgerState): String = buildString {
        append(listOf(s.knownReceive, s.knownChange, s.cursor, s.seenReceive, s.completeMillis, s.viewedMillis, s.secret, s.restorePending, s.usedChange.sorted()))
        for (c in s.coins) append("|c:${c.txid}:${c.vout}:${c.sats}:${c.chain}:${c.index}:${c.height}:${c.state}:${c.pin}")
        for (t in s.txs) append("|t:${t.txid}:${t.height}:${t.delta}:${t.state}:${t.timeSeconds}:${t.firstSeenMillis}:${t.pin}:${t.paid}")
        for (p in s.pending) append("|p:${p.id}:${p.txid}:${p.spent}:${p.changeIndex}:${p.changeSats}:${p.delta}:${p.sentMillis}:${p.mayHaveGoneOut}:${p.handedOver}:${p.changeVout}")
        append("|r:" + s.reporters.toSortedMap().map { it.key to it.value.sorted() })
    }

    @Test
    fun `lock json with flips and cuts opens as the original with the right PIN, or is refused, and never opens for a wrong PIN`() {
        campaign("lock", "lock.json", weight = 20) { d, input, stats ->
            val health = d.vault.lockHealth()
            val right = d.vault.verify(pin)
            if (right is VaultOutcome.Done<*>) {
                assertEquals(LockHealth.OK, health, "opened though the lock reads as $health")
                val wrong = d.vault.verify("0000000000")
                assertTrue(wrong !is VaultOutcome.Done<*>, "a wrong PIN opened the lock")
                stats.accepted++
            } else stats.refused++
            assertContentEquals(input, d.bytes("lock.json"), "nothing is written over a lock file it cannot read")
        }
    }

    /** The cut wallet file of the fuzz run (seed 101, iteration 21060): the envelope of the fixture with a ct of 13 bytes. */
    private val cutWallet = """{"v":2,"alg":"aes-256-gcm","iv":"RK3jzUlvg9tB5W/r","ct":"kDYdIe3yiBTxfU3c0w=="}""".toByteArray()

    private fun hexBytes(h: String) = ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private val damagedWallets: Map<String, ByteArray> = mapOf(
        "a ct of 13 bytes (seed 101, iteration 21060)" to cutWallet,
        "an empty iv (seed 404, iteration 115548)" to hexBytes("7b2276223a322c22616c67223a226165732d3235362d67636d222c226976223a22222c226374223a226b445964496533795761342f6f4d47414e733671746b6b497a68536e2f782b4264577a693249745668637675634170434632434131695545467575626b596f53526d3570316e783033436d6e5171726637422f7179752f79652b434775466e4d657331516a2f503265785339762f7771656943726975375055547930677730354f714a444f564168576579767743762f6f4f774e62584e445368713343713872476e78345143785a75575a3475477a6545426c7445736a6c6d4c474552693878763538387668767a6b445a3870553441384b4b636c636643385a596b4d73316b7371696d456a6d33713054616f2f5356554a362b42522f686c4371574d4d436d39694c4a46615641324f4d6f6455676c764b55496c6c396e37356c6466796c5637444e5263797869726632684e4a746f717158564f747a435961336a5761456b54483868674b33746d3539566938694753304d4853426d696567367a5a753232635177666d4a5256396447656d6678382f696e335845394c63474d71317469434c4e776779476130466b4d664530537976397a76653050747136733955366d5050524e4c6e38526e6678766a346c6558694254786655336330773d3d227d"),
        "an empty iv and a doubled ct (seed 505, iteration 105658)" to hexBytes("7b2276223a322c22616c67223a226165732d3235362d67636d222c226976223a22222c226374223a226b445964496533795761342f6f4d47414e733671746b6b497a68536e2f782b4264577a693249745668637675634170434632434131695545467575626b596f53526d3570316e783033436d6e5171726637422f7179752f79652b434775466e4d657331516a524b336a7a556c766739744235572f72222c226374223a226b445964496533795761342f6f4d47414e733671746b6b497a68536e2f782b4264577a693249745668637675634170434632434131695545467575626b596f53526d3570316e783033436d6e5171726637422f7179752f79652b434775466e4d657331516a2f503265785339762f7771656943726975375055547930677730354f714a444f564168576579767743762f6f4f774e62584e445368713343713872476e78345143785a75575a3475477a6545426c7445736a6c6d4c474552693878763538387668767a6b445a3870553441384b4b636c636643385a596b4d73316b7371696d456a6d33713054616f2f5356554a362b42522f686c4371574d4d436d39694c4a46615641324f4d6f6455676c764b55496c6c396e37356c6466796c5637444e5263797869726632684e4a746f717158564f747a435961336a5761456b54483868674b33746d3539566938694753304d4853426d696567367a5a753232635177666d4a5256396447656d6678382f696e335845394c63474d71317469434c4e776779476130466b4d664530537976397a76653050747136733955366d5050524e4c6e38526e6678766a346c6558694254786655336330773d3d227d"),
    )

    @Test
    fun `W1 a wallet file with a cut ciphertext or an iv of the wrong size is listed as unreadable, never busy, never absent, and left as it is`() {
        for ((label, bytes) in damagedWallets) {
            val d = device()
            val id = d.walletId("Paper")
            d.files.map["wallets/$id/wallet.json"] = bytes
            val l = d.vault.list()
            assertEquals(listOf(id), l.damaged.map { it.id }, label)
            assertEquals(DamageReason.UNREADABLE, l.damaged.single().reason, label)
            assertEquals(2, l.wallets.size, label)
            assertContentEquals(bytes, d.bytes("wallets/$id/wallet.json"), label)
        }
        val d = device()
        val id = d.walletId("Paper")
        val whole = d.bytes("wallets/$id/wallet.json")
        for (iv in listOf("", "AAAA", "AAAAAAAAAAAAAAAAAAAA")) {
            d.files.map["wallets/$id/wallet.json"] = String(whole).replace(Regex("\"iv\":\"[^\"]*\""), "\"iv\":\"$iv\"").toByteArray()
            assertEquals(DamageReason.UNREADABLE, d.vault.list().damaged.single().reason, "iv '$iv'")
        }
        for (ct in listOf("", "AAAA", "AAAAAAAAAAAAAAAAAAAAAAAAAAA=", "!!!!")) {
            d.files.map["wallets/$id/wallet.json"] = String(whole).replace(Regex("\"ct\":\"[^\"]*\""), "\"ct\":\"$ct\"").toByteArray()
            assertEquals(DamageReason.UNREADABLE, d.vault.list().damaged.single().reason, "ct '$ct'")
        }
        d.files.map["wallets/$id/wallet.json"] = whole
        assertTrue(d.vault.list().damaged.isEmpty(), "the original still opens")
    }

    /** A cipher that fails the way a busy or broken Keystore does, chosen by [FaultCipher.onInit] and [FaultCipher.onFinal]. */
    @Test
    fun `W1 a fault of the cipher or the Keystore is busy, never unreadable, and never offers an erase on the first start`() {
        val faults: List<Pair<String, Pair<Exception?, Exception?>>> = listOf(
            "IllegalBlockSizeException in doFinal" to (null to javax.crypto.IllegalBlockSizeException("StrongBox busy")),
            "BadPaddingException in doFinal" to (null to javax.crypto.BadPaddingException("not an authentication failure")),
            "ProviderException in doFinal" to (null to java.security.ProviderException("system error")),
            "KeyStoreException in doFinal" to (null to java.security.KeyStoreException("pruned operation")),
        )
        val provider = object : java.security.Provider("FaultJce", "1", "fake cipher for a test") {
            init { put("Cipher.AES/GCM/NoPadding", FaultCipher::class.java.name) }
        }
        java.security.Security.insertProviderAt(provider, 1)
        try {
            for ((label, f) in faults) {
                val d = device()
                val keep = d.walletId("Paper")
                for (dir in d.files.map.keys.filter { it.startsWith("wallets/") && !it.startsWith("wallets/$keep/") }.toList()) d.files.map.remove(dir)
                val path = "wallets/$keep/wallet.json"
                val before = d.bytes(path)
                FaultCipher.onInit = f.first; FaultCipher.onFinal = f.second
                val l = d.vault.list()
                assertEquals(listOf(keep), l.damaged.map { it.id }, label)
                assertEquals(DamageReason.KEYSTORE_BUSY, l.damaged.single().reason, label)
                assertEquals(io.github.rexstarbsv.simplysats.core.vault.Unreadable.NONE, d.vault.unreadable(), "$label: an erase was offered")
                d.vault.observeStart()
                assertEquals(io.github.rexstarbsv.simplysats.core.vault.Unreadable.NONE, d.vault.unreadable(), "$label: an erase was offered on the first start")
                assertContentEquals(before, d.bytes(path), label)
            }
        } finally {
            FaultCipher.onInit = null; FaultCipher.onFinal = null
            java.security.Security.removeProvider("FaultJce")
        }
    }

    @Test
    fun `N1 a record whose first byte is a brace is read as the plain file of an earlier build, and removed when it does not parse`() {
        val d = device()
        val bad = reference.bytes("settings/network").also { it[0] = '{'.code.toByte() }
        d.files.map["settings/network"] = bad
        val store = FileNetworkStore(d.files, d.seal)
        assertEquals(SavedNetwork(), store.load())
        assertTrue(store.needsReview, "the reset is shown")
        assertTrue(d.files.map["settings/network"] == null, "documented: a plain file that does not parse is removed")
    }

    @Test
    fun `wallet json with flips and cuts lists the wallet as damaged or as exactly the original, never absent or changed`() {
        val id = reference.walletId("Paper")
        val path = "wallets/$id/wallet.json"
        fun metas(d: Rc1Fixture.Device) = d.vault.list().wallets.map { listOf(it.id, it.name, it.level.number, it.watchOnly, it.xpub, it.wordCount, it.uses25thWord, it.createdMillis, it.movePending) }.sortedBy { it[0].toString() }
        val original = metas(reference)
        assertEquals(3, original.size)
        campaign("wallet", path) { d, input, stats ->
            val l = d.vault.list()
            if (l.damaged.isEmpty()) {
                assertEquals(original, metas(d), "a wallet that opens must be the original")
                stats.accepted++
            } else {
                assertEquals(listOf(id), l.damaged.map { it.id })
                val reason = l.damaged.single().reason
                assertTrue(reason in setOf(DamageReason.UNREADABLE, DamageReason.NEWER_FORMAT), "reason $reason")
                assertEquals(2, l.wallets.size, "the damaged wallet is also listed as a wallet")
                stats.refused++
            }
            assertContentEquals(input, d.bytes(path), "the damaged file was written over")
        }
    }

    @Test
    fun `seed state with flips and cuts gives the same words or a refusal and keeps the file`() {
        val id = reference.walletId("Everyday")
        val path = "wallets/$id/seed_state.json"
        campaign("seed", path, weight = 5) { d, input, stats ->
            when (val r = d.vault.reveal(id, pin)) {
                is VaultOutcome.Done -> { assertEquals(PHRASE_12.split(" "), r.value, "other words came out"); stats.accepted++ }
                is VaultOutcome.Refused -> stats.refused++
                else -> throw AssertionError("neither the words nor a refusal: $r")
            }
            assertContentEquals(input, d.bytes(path), "the file was written over")
        }
    }

    @Test
    fun `fiat record with flips and cuts reads as the same rate or no rate`() {
        val want = (reference.vault.readFiat(pin) as VaultOutcome.Done).value
        assertTrue(want != null)
        campaign("fiat", "settings/fiat", weight = 5) { d, _, stats ->
            val got = (d.vault.readFiat(pin) as? VaultOutcome.Done)?.value ?: run {
                if (d.vault.readFiat(pin) !is VaultOutcome.Done<*>) throw AssertionError("neither a rate nor no rate")
                null
            }
            if (got == null) stats.refused++ else { assertEquals(want, got, "another rate was read"); stats.accepted++ }
        }
    }

    @Test
    fun `network record with flips and cuts reads as the same choices, or as the defaults shown as reset`() {
        campaign("network", "settings/network") { d, input, stats ->
            val store = FileNetworkStore(d.files, d.seal)
            val got = store.load()
            if (got == Rc1Fixture.network && !store.needsReview) stats.accepted++
            else {
                assertEquals(SavedNetwork(), got, "neither the choices nor the defaults: bytes ${input.size}")
                assertTrue(store.needsReview, "the reset is not shown (readable ${store.readable})")
                stats.refused++
            }
            val kept = d.files.map["settings/network"]
            if (kept != null) assertContentEquals(input, kept)
            else {
                // the one documented removal: a file that starts with { is read as the plain file of an earlier build, and one that does not parse is removed (shown as reset)
                assertTrue(input.isNotEmpty() && input[0] == '{'.code.toByte() && store.needsReview, "the record vanished: ${d.files.map.keys.filter { it.startsWith("settings") }}")
            }
        }
    }

    @Test
    fun `throttle record with flips and cuts never reads as fewer failures or a shorter wait`() {
        campaign("throttle", "settings/throttle", weight = 5) { d, _, stats ->
            val s = SealedThrottleStore(d.files, d.seal, Rc1Fixture.noLegacy, { NOW }, { NOW }, { Rc1Fixture.BOOT }).load()
                ?: throw AssertionError("a record that does not read left no failures")
            assertTrue(s.fails >= Rc1Fixture.THROTTLE_FAILS, "fewer failures: ${s.fails}")
            assertTrue(s.delayMs >= Rc1Fixture.THROTTLE_DELAY_MS && s.delayMs <= ThrottlePolicy.MAX_DELAY_MS, "a shorter wait: ${s.delayMs}")
            if (s.fails == Rc1Fixture.THROTTLE_FAILS && s.delayMs == Rc1Fixture.THROTTLE_DELAY_MS) stats.accepted++ else stats.refused++
        }
    }

    @Test
    fun `scan state with flips and cuts opens as the very same state or is damaged, never missing or smaller`() {
        val id = reference.walletId("Everyday")
        val path = "scan/$id/state"
        val want = sig((reference.ledger.load(id) as LedgerStore.Loaded.Ok).state)
        campaign("scan", path, weight = 4) { d, input, stats ->
            when (val l = d.ledger.load(id)) {
                is LedgerStore.Loaded.Ok -> { assertEquals(want, sig(l.state), "a different state was read"); stats.accepted++ }
                LedgerStore.Loaded.Damaged -> stats.refused++
                LedgerStore.Loaded.Missing -> throw AssertionError("a file that is there reads as missing")
                else -> throw AssertionError("neither a state nor damage: $l")
            }
            assertContentEquals(input, d.bytes(path))
        }
    }

    @Test
    fun `header file with flips and cuts restores the chain or a shorter part of it, and always starts`() {
        val tip = (reference.map("headers")["tip_height"] as Long).toInt()
        campaign("headers", "headers/regtest", weight = 3) { d, _, stats ->
            val ready = assertIs<HeaderStart.Ready>(HeaderService(Chain.REGTEST, d.files, { emptyList() }, ladder = { null }).start())
            assertTrue(ready.store.tipHeight in Chain.REGTEST.startStore().tipHeight..tip, "a chain longer than the file's: ${ready.store.tipHeight}")
            if (ready.store.tipHeight == tip) stats.accepted++ else stats.refused++
        }
    }

    @Test
    fun `the rc1 backup file with flips and cuts gives its exact contents or a typed age error`() {
        val whole = Rc1Fixture.backupFile().readBytes()
        val plain = Age.decrypt(whole, BackupPassword.bytes(Rc1Fixture.FILE_PASSWORD))
        val s = FuzzKit.campaign("upgrade-backup", listOf(whole), maxLen = whole.size + 4096, weight = 20, mutate = ::flips) { input, stats ->
            try {
                assertContentEquals(plain, Age.decrypt(input, BackupPassword.bytes(Rc1Fixture.FILE_PASSWORD)), "a changed file opened as something else")
                stats.accepted++
            } catch (e: AgeException) {
                stats.refused++
            }
        }
        assertTrue(s.done > 0, s.toString())
    }
}

/** A stand-in for the platform's AES/GCM cipher (a fault at init is not testable this way: the JDK then tries the next provider; a fault of the key fetch is SoftKeys.fault) that throws what a test sets; used only inside a test that installs its provider and removes it. */
class FaultCipher : javax.crypto.CipherSpi() {
    companion object {
        @Volatile var onInit: Exception? = null
        @Volatile var onFinal: Exception? = null
    }

    private fun initFault() { onInit?.let { throw it } }
    override fun engineSetMode(mode: String?) {}
    override fun engineSetPadding(padding: String?) {}
    override fun engineGetBlockSize() = 16
    override fun engineGetOutputSize(inputLen: Int) = inputLen + 16
    override fun engineGetIV(): ByteArray? = null
    override fun engineGetParameters(): java.security.AlgorithmParameters? = null
    override fun engineInit(opmode: Int, key: java.security.Key?, random: java.security.SecureRandom?) = initFault()
    override fun engineInit(opmode: Int, key: java.security.Key?, params: java.security.spec.AlgorithmParameterSpec?, random: java.security.SecureRandom?) = initFault()
    override fun engineInit(opmode: Int, key: java.security.Key?, params: java.security.AlgorithmParameters?, random: java.security.SecureRandom?) = initFault()
    override fun engineUpdate(input: ByteArray?, inputOffset: Int, inputLen: Int): ByteArray = ByteArray(0)
    override fun engineUpdate(input: ByteArray?, inputOffset: Int, inputLen: Int, output: ByteArray?, outputOffset: Int) = 0
    override fun engineUpdateAAD(src: ByteArray?, offset: Int, len: Int) {}
    override fun engineDoFinal(input: ByteArray?, inputOffset: Int, inputLen: Int): ByteArray { onFinal?.let { throw it }; return ByteArray(0) }
    override fun engineDoFinal(input: ByteArray?, inputOffset: Int, inputLen: Int, output: ByteArray?, outputOffset: Int): Int { onFinal?.let { throw it }; return 0 }
}
