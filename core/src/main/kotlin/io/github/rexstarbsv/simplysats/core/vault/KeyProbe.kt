// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vault

import javax.crypto.SecretKey

/**
 * Timing of Keystore calls and of the PIN check, for the debug build. The app installs [sink] only in a debug build;
 * with no sink nothing is measured and nothing is logged. A line names the kind of call, the time and the thread kind,
 * never an alias, a wallet id, a name or a key.
 */
object KeyProbe {
    @Volatile
    var sink: ((String) -> Unit)? = null

    /** Keystore calls that ran on the main thread since [reset] (only counted while a [sink] is set). */
    val mainThreadCalls = java.util.concurrent.atomic.AtomicInteger()

    fun reset() { mainThreadCalls.set(0) }

    internal inline fun <T> timed(what: String, isMain: () -> Boolean, block: () -> T): T {
        val out = sink ?: return block()
        val start = System.nanoTime()
        try {
            return block()
        } finally {
            val main = isMain()
            val onMain = if (main) mainThreadCalls.incrementAndGet() else 0
            out("$what ${(System.nanoTime() - start) / 1_000} us${if (main) " ON MAIN THREAD (call $onMain since start)" else ""}")
        }
    }
}

/** The vault's keys, each call timed through [KeyProbe]. Built only for a debug build. */
class ProbedKeys(private val inner: VaultKeys, private val isMain: () -> Boolean) : VaultKeys {
    override fun get(alias: String): SecretKey? = KeyProbe.timed("keystore get", isMain) { inner.get(alias) }
    override fun create(alias: String): SecretKey = KeyProbe.timed("keystore create", isMain) { inner.create(alias) }
    override fun delete(alias: String) = KeyProbe.timed("keystore delete", isMain) { inner.delete(alias) }
    override fun has(alias: String): Boolean = KeyProbe.timed("keystore has", isMain) { inner.has(alias) }
    override fun createMac(alias: String) = KeyProbe.timed("keystore createMac", isMain) { inner.createMac(alias) }
    override fun mac(alias: String, data: ByteArray): ByteArray = KeyProbe.timed("keystore mac", isMain) { inner.mac(alias, data) }
}
