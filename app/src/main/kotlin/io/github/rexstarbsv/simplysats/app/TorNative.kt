// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

/**
 * The JNI surface of the bundled Arti (Tor) shim, `tor-shim/src/lib.rs`, compiled to
 * `jniLibs/<abi>/libsimplysats_tor.so`.
 *
 * Arti runs a **SOCKS5 listener on 127.0.0.1** and the Kotlin side stays an ordinary client
 * pointed at that proxy (socks5h, so DNS resolves at the proxy and never leaks). The proxy is bound to loopback only and is never reachable
 * off-device.
 *
 * These are the raw natives; use [TorService] rather than calling them directly.
 */
internal object TorNative {

    /** Error codes returned by [nativeStart] (mirrors the Rust constants). */
    const val ERR_ALREADY_RUNNING = -1
    const val ERR_BAD_ARGS = -2
    const val ERR_RUNTIME = -3
    const val ERR_BOOTSTRAP = -4
    const val ERR_BIND = -5

    /** Arti retries forever by default; the shim bounds it so a Tor-blocking network fails LOUD. */
    const val ERR_BOOTSTRAP_TIMEOUT = -6

    /** A stop was asked for while the start ran; the start gave up on purpose. */
    const val ERR_CANCELLED = -8

    @Volatile
    private var loaded = false

    /** Load the native library, once. Returns false if it is missing for this ABI. */
    fun load(): Boolean {
        if (loaded) return true
        return try {
            System.loadLibrary("simplysats_tor")
            loaded = true
            true
        } catch (e: UnsatisfiedLinkError) {
            false
        }
    }

    /**
     * Boot Tor and bind the SOCKS listener. [stateDir] must be app-private storage (Arti caches
     * directory state there). BLOCKS until Tor is bootstrapped, so call off the main thread.
     *
     * @return the bound loopback port, or a negative ERR_* code.
     */
    external fun nativeStart(stateDir: String): Int

    external fun nativeStop()

    external fun nativeIsRunning(): Boolean

    /** The bound SOCKS port, or -1 when not running. */
    external fun nativePort(): Int

    /**
     * This start's credential, which the shim requires as the SOCKS user name (RFC 1929) so no other
     * app on the phone can use this app's Tor; null when not running. Never logged.
     */
    external fun nativeSecret(): String?

    /**
     * The isolation pool's counters as JSON (groups alive, groups created and connects in the last minute,
     * refusals), or null when not running.
     */
    external fun nativePoolStats(): String?
}
