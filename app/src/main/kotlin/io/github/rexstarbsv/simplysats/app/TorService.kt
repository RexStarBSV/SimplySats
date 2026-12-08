// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import io.github.rexstarbsv.simplysats.core.EgressPolicy
import io.github.rexstarbsv.simplysats.core.TorProxy
import io.github.rexstarbsv.simplysats.core.tor.NetworkPresence
import io.github.rexstarbsv.simplysats.core.tor.TorProblem
import io.github.rexstarbsv.simplysats.core.tor.TorStatus

/**
 * A SOCKS5 proxy to use in place of starting the bundled Tor: its loopback port, null for none, or an exception whose message
 * says why it is unusable. Only a debug build installs one.
 */
internal fun interface ExternalProxy {
    fun port(): Int?
}

/**
 * Owns the bundled Tor. Boots Arti, exposes the loopback SOCKS port everything else routes through,
 * and reports readiness so [EgressPolicy] can decide what traffic is allowed right now.
 *
 * Bootstrapping Tor takes time (it fetches a consensus), so [start] is suspending and must never
 * gate first paint: the wallet renders, and the Connection state moves from
 * [State.Starting] to [State.Ready] when Tor is actually usable. If the native library is missing for
 * this ABI, or bootstrap fails, the state becomes [State.Unavailable] and `torReady` stays false,
 * which makes `EgressPolicy` refuse address-linking traffic rather than quietly fall back to
 * clearnet. Failing loudly here is the whole point.
 */
class TorService internal constructor(
    private val stateDir: String,
    private val network: NetworkPresence = NetworkPresence.ASSUMED,
) {

    sealed interface State {
        data object Stopped : State
        data object Starting : State
        data class Ready(val socksPort: Int) : State
        data class Unavailable(val reason: String, val problem: TorProblem = TorProblem.OTHER) : State
    }

    private val _state = MutableStateFlow<State>(State.Stopped)
    val state: StateFlow<State> = _state.asStateFlow()

    /** The state in the words the screens use. */
    fun status(): TorStatus = _state.value.toStatus()

    /** What [EgressPolicy.Config.torReady] should be fed. */
    val torReady: Boolean get() = _state.value is State.Ready

    /** The loopback SOCKS port to proxy through, or null when Tor isn't usable. */
    val socksPort: Int? get() = (_state.value as? State.Ready)?.socksPort

    /** This start's credential for the proxy; kept out of [State], whose text can reach a log. */
    @Volatile
    private var secret: String? = null

    /** True while the proxy in use is [ExternalProxy]'s and not the bundled Tor's listener. */
    @Volatile
    private var external = false

    /**
     * What [io.github.rexstarbsv.simplysats.core.Transport] is handed: the proxy while Tor is up, else null. The
     * listener is asked first: one that has gone is reported, and its port is never used again,
     * since another app could have bound it.
     */
    fun proxy(): TorProxy? {
        val port = socksPort ?: return null
        val s = secret ?: return null
        val listening = external || try { TorNative.nativeIsRunning() } catch (e: Throwable) { false }
        if (!listening) {
            secret = null
            _state.value = State.Unavailable("Tor's local proxy stopped; start Tor again")
            WalletLog.error("Tor", "the proxy's listener is gone")
            return null
        }
        return TorProxy(port, s)
    }

    private val lock = Mutex()

    /**
     * Boot Tor if it isn't already up. Safe to call repeatedly; suspends until bootstrapped. A start
     * runs to its end even if the caller goes away (the app leaving the front mid-bootstrap, or Back
     * from a screen), and its outcome always lands in [state]: otherwise Tor ran behind a state
     * stuck at Starting, and the next start was refused as "already running" (the
     * outcome was once set after a return a cancelled caller lost, so the whole start is kept from
     * cancelling).
     */
    suspend fun start(): State = withContext(NonCancellable) { lock.withLock {
        (_state.value as? State.Ready)?.let { return@withLock it }
        _state.value = State.Starting
        val result = withContext(Dispatchers.IO) {
            val source = externalProxy
            if (source != null) {
                val port = try { source.port() } catch (e: Exception) {
                    return@withContext State.Unavailable(e.message ?: "the external proxy is not usable")
                }
                if (port != null) {
                    secret = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
                    external = true
                    return@withContext State.Ready(port)
                }
            }
            if (!network.present()) {
                WalletLog.warn("Tor", "no network connection: Tor is not started")
                return@withContext State.Unavailable(NO_NETWORK_REASON, TorProblem.NO_NETWORK)
            }
            if (!TorNative.load()) {
                WalletLog.error("Tor", "native library not loadable for this ABI")
                return@withContext State.Unavailable("the Tor library is missing for this device's ABI")
            }
            // A listener already up (a start whose caller went away before it finished): taken over.
            if (TorNative.nativeIsRunning()) {
                val port = runCatching { TorNative.nativePort() }.getOrDefault(-1)
                val credential = runCatching { TorNative.nativeSecret() }.getOrNull()
                if (port > 0 && !credential.isNullOrEmpty()) {
                    secret = credential
                    WalletLog.info("Tor", "READY, the running proxy taken over")
                    return@withContext State.Ready(port)
                }
                runCatching { TorNative.nativeStop() }                  // up but unusable: start afresh
            }
            WalletLog.info("Tor", "library loaded; bootstrapping (this can take a minute or two)")
            // A start whose listener has gone (see proxy) still holds the native side, which would
            // refuse this start as "already running": it is stopped first.
            if (!TorNative.nativeIsRunning()) runCatching { TorNative.nativeStop() }
            val port = try {
                TorNative.nativeStart(stateDir)
            } catch (e: Throwable) {
                WalletLog.error("Tor", "nativeStart threw", e)
                return@withContext State.Unavailable("Tor failed to start")
            }
            if (port > 0) {
                val credential = try { TorNative.nativeSecret() } catch (e: Throwable) { null }
                if (credential.isNullOrEmpty()) {
                    WalletLog.error("Tor", "the proxy gave no credential")
                    runCatching { TorNative.nativeStop() }
                    return@withContext State.Unavailable("Tor started without a credential, so it is not used")
                }
                secret = credential
                WalletLog.info("Tor", "READY, the SOCKS5 listener is up")
                State.Ready(port)
            } else {
                val problem = problemFor(port, network.present())
                val reason = if (problem == TorProblem.NO_NETWORK) NO_NETWORK_REASON else reasonFor(port)
                WalletLog.error("Tor", "bootstrap failed (code $port): $reason")
                State.Unavailable(reason, problem)
            }
        }
        _state.value = result
        result
    } }

    suspend fun stop() = lock.withLock {
        // Not Ready first, then the port freed: nothing may be sent to a port another app could
        // bind once the listener has gone.
        _state.value = State.Stopped
        secret = null
        val wasExternal = external
        external = false
        withContext(Dispatchers.IO) {
            if (!wasExternal && TorNative.load()) {
                runCatching { TorNative.nativeStop() }
            }
        }
        WalletLog.info("Tor", "stopped")
    }

    companion object {
        fun State.toStatus(): TorStatus = when (this) {
            State.Stopped -> TorStatus.STOPPED
            State.Starting -> TorStatus.STARTING
            is State.Ready -> TorStatus.READY
            is State.Unavailable -> TorStatus.UNAVAILABLE
        }

        /** Left null in a release build; only a debug build installs one (see [ExternalProxy]). */
        @Volatile
        internal var externalProxy: ExternalProxy? = null

        @Volatile
        private var instance: TorService? = null

        /** The process-wide Tor. Its state lives in app-private storage, never world-readable. */
        fun get(context: Context): TorService =
            instance ?: synchronized(this) {
                instance ?: TorService(context.filesDir.absolutePath, NetworkPresence(AndroidConnectivity(context.applicationContext))).also { instance = it }
            }

        private const val NO_NETWORK_REASON = "no network connection"

        /**
         * What a failed start means to the person: no network when the phone has none (whatever Tor said, since a
         * bootstrap without a network can only fail), blocked when there is one and the bootstrap gave up, else other.
         */
        internal fun problemFor(code: Int, networkPresent: Boolean): TorProblem = when {
            code == TorNative.ERR_BOOTSTRAP || code == TorNative.ERR_BOOTSTRAP_TIMEOUT ->
                if (networkPresent) TorProblem.BLOCKED else TorProblem.NO_NETWORK
            else -> TorProblem.OTHER
        }
    }

    private fun reasonFor(code: Int): String = when (code) {
        TorNative.ERR_ALREADY_RUNNING -> "Tor is already running"
        TorNative.ERR_BAD_ARGS -> "no usable state directory for Tor"
        TorNative.ERR_RUNTIME -> "Tor could not start its runtime"
        TorNative.ERR_BOOTSTRAP -> "Tor could not bootstrap (no network, or it is blocked)"
        TorNative.ERR_BOOTSTRAP_TIMEOUT ->
            "Tor gave up after 5 minutes: this network is probably blocking Tor. Try mobile data " +
                "instead of Wi-Fi (or the reverse)."
        TorNative.ERR_BIND -> "Tor could not bind its local proxy"
        else -> "Tor failed to start (code $code)"
    }
}
