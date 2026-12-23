// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.data.WalletNetwork
import io.github.rexstarbsv.simplysats.core.lock.MemoryThrottleStore
import io.github.rexstarbsv.simplysats.core.lock.Throttle
import io.github.rexstarbsv.simplysats.core.model.Balance
import io.github.rexstarbsv.simplysats.core.model.RouteState
import io.github.rexstarbsv.simplysats.core.vault.Vault
import io.github.rexstarbsv.simplysats.core.vault.VaultAppLock
import io.github.rexstarbsv.simplysats.core.vault.VaultFiles
import io.github.rexstarbsv.simplysats.core.vault.VaultKeys
import io.github.rexstarbsv.simplysats.core.vault.VaultWallets
import java.security.SecureRandom
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

open class MemoryFiles : VaultFiles {
    val map = LinkedHashMap<String, ByteArray>()

    /** Files read since the rig was made, for the scale counts. */
    var reads = 0

    override fun read(path: String): ByteArray? { reads++; return map[path]?.copyOf() }
    override fun write(path: String, bytes: ByteArray) { map[path] = bytes.copyOf() }
    /** Like the Android store: a `.tmp` name (a write in flight, or stranded by a crash) is not listed. */
    override fun names(dir: String): List<String> =
        map.keys.filter { it.startsWith("$dir/") && !it.removePrefix("$dir/").contains('/') }.map { it.substringAfterLast('/') }
            .filter { !it.endsWith(".tmp") }

    override fun allNames(dir: String): List<String>? =
        map.keys.filter { it.startsWith("$dir/") && !it.removePrefix("$dir/").contains('/') }.map { it.substringAfterLast('/') }

    override fun dirs(dir: String): List<String> =
        map.keys.filter { it.startsWith("$dir/") && it.removePrefix("$dir/").contains('/') }
            .map { it.removePrefix("$dir/").substringBefore('/') }.distinct()

    override fun deleteTree(dir: String) { map.keys.removeAll { it == dir || it.startsWith("$dir/") } }

    override fun deleteFile(path: String) { map.remove(path) }

    fun snapshot(): Map<String, List<Byte>> = map.mapValues { it.value.toList() }
    fun under(prefix: String): Map<String, List<Byte>> = snapshot().filterKeys { it.startsWith(prefix) }
}

/** Keys in memory, standing in for the Android Keystore: AES keys for the wallets, one HMAC key for the lock. */
class SoftKeys : VaultKeys {
    val keys = LinkedHashMap<String, SecretKey>()
    private val random = SecureRandom()

    /** Set to make every call fail the way a busy or broken Keystore does, with a [fault]. */
    var fault: Exception? = null

    /** Called at the start of every HMAC, so a test can see how many run at once. */
    var macHook: (() -> Unit)? = null

    private fun check() { fault?.let { throw it } }

    /** Every alias a key was fetched for, in order: each fetch of a wallet's key is one open of its record. */
    val getCalls = mutableListOf<String>()

    /** Every Keystore call of any kind, and the time they would take at [callDelayMs] each (counted, never slept). */
    var calls = 0
        private set
    var macs = 0
        private set
    var callDelayMs = 0L
    val simulatedMs: Long get() = calls * callDelayMs
    private fun tick() { calls++ }

    override fun get(alias: String): SecretKey? { check(); tick(); getCalls += alias; return keys[alias] }
    override fun create(alias: String): SecretKey {
        check(); tick()
        return SecretKeySpec(ByteArray(32).also { random.nextBytes(it) }, "AES").also { keys[alias] = it }
    }
    /** Set to make deleting a key fail, with everything else working. */
    var deleteFault: RuntimeException? = null

    /** Aliases whose deletion fails while listed here; every other key deletes normally. */
    val deleteFaultAliases = mutableSetOf<String>()

    /** Every alias a delete was asked for, in order. */
    val deleteCalls = mutableListOf<String>()

    override fun delete(alias: String) {
        tick()
        deleteCalls += alias
        deleteFault?.let { throw it }
        if (alias in deleteFaultAliases) throw IllegalStateException("cannot delete $alias")
        keys.remove(alias)
    }
    override fun has(alias: String): Boolean { check(); tick(); return alias in keys }
    override fun createMac(alias: String) {
        check(); tick()
        keys[alias] = SecretKeySpec(ByteArray(32).also { random.nextBytes(it) }, "HmacSHA256")
    }
    override fun mac(alias: String, data: ByteArray): ByteArray {
        check(); tick(); macs++
        macHook?.invoke()
        val key = keys[alias] ?: throw io.github.rexstarbsv.simplysats.core.vault.KeyAbsent("no such key")
        return javax.crypto.Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.encoded, "HmacSHA256")) }.doFinal(data)
    }
    fun put(alias: String, key: ByteArray) { keys[alias] = SecretKeySpec(key, "AES") }
}

class StubNetwork : WalletNetwork {
    override fun balance(id: String) = Balance(0, 0)
    override fun route() = RouteState.TOR
    override fun retryRoute() {}
}

/** A vault on in-memory files and keys. The lock's Argon2 uses the smallest accepted cost, to keep tests quick. */
class VaultRig(
    val sdk: Int = 34,
    var now: Long = NOW,
    secureHardware: Boolean = true,
    kdf: SeedPassphraseWrap.Params = FAST_KDF,
    val files: MemoryFiles = MemoryFiles(),
) {
    init { io.github.rexstarbsv.simplysats.core.vault.ProcessStarts.reset() }   // a new rig stands for a new run of the app
    val keys = SoftKeys()
    val throttleStore = MemoryThrottleStore()
    /** What the vault noted about a clean-up that failed. */
    val logged = mutableListOf<String>()
    val vault = Vault(files, keys, sdk, Throttle(throttleStore, { now }), { now }, SecureRandom(), kdf) { logged += it }
    val lock = VaultAppLock(vault, secureHardware)
    val seals = InkanSealProvider()
    var nextWords: (Int, String?) -> String = { n, rolls -> NewWords.generate(n, rolls) }
    val wallets = VaultWallets(vault, seals, StubNetwork(), sdk) { n, rolls -> nextWords(n, rolls) }

    /** The same phone after the app was closed and opened again: same files, same keys, a new process. */
    fun restart(): VaultRig = VaultRig(sdk, now).also {
        it.files.map.putAll(files.map)
        it.keys.keys.putAll(keys.keys)
        throttleStore.load()?.let { s -> it.throttleStore.save(s) }
    }
}

/** The smallest cost the vault accepts, so tests that make many locks stay quick. */
val FAST_KDF = SeedPassphraseWrap.Params(SeedEnvelope.MIN_MEMORY_KIB, SeedEnvelope.MIN_ITERATIONS, SeedEnvelope.MIN_PARALLELISM)

const val PHRASE_12 = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
const val PHRASE_24 = "legal winner thank year wave sausage worth useful legal winner thank year " +
    "wave sausage worth useful legal winner thank year wave sausage worth title"
const val PHRASE_12_B = "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong"
