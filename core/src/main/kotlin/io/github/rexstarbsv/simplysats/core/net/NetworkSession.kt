// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.net

import io.github.rexstarbsv.simplysats.core.TorProxy
import io.github.rexstarbsv.simplysats.core.Transport

/** What the app may do with the network right now. Never saved: a new session is [OFFLINE] and goes over Tor. */
enum class NetworkMode {
    OFFLINE, ONLINE_TOR, ONLINE_DIRECT;

    val online: Boolean get() = this != OFFLINE
}

/** Refused before any socket or Tor start: the app is offline. Everything that handles a blocked route handles this too. */
class Offline(reason: String = "the app is offline, so nothing is sent") : Transport.EgressBlocked(reason)

/** Asked by every transport before it connects and before every request on an open connection. */
interface NetworkGate {
    /** Refuses when the app is offline. */
    fun check()

    /**
     * Asked for a connection that was opened without Tor: refused unless the app is still in the non-Tor mode, or the one
     * request was agreed to on its own ([consentedOnce]). A connection opened over Tor never asks this.
     */
    fun checkDirect(consentedOnce: Boolean = false) = check()

    /**
     * Registers [close] to run when the mode changes in either direction, so no socket outlives the mode it was opened
     * in. Returns what unregisters it.
     */
    fun watch(close: () -> Unit): () -> Unit = { }

    companion object {
        /** For transports that are not the app's (tests of the transport itself). */
        val OPEN: NetworkGate = object : NetworkGate {
            override fun check() {}
        }

        /** Refuses everything: what a transport made without the session's gate gets. */
        val CLOSED: NetworkGate = object : NetworkGate {
            override fun check() { throw Offline() }
        }
    }
}

/** The bundled Tor as the session drives it: started only on "Go online", stopped on offline or the switch. */
interface TorControl {
    /** Begins the start and returns at once. */
    fun start()

    fun stop()

    /** Blocks until a start that is under way has finished, whichever way it ended. */
    fun awaitStarted()

    companion object {
        val NONE = object : TorControl {
            override fun start() {}
            override fun stop() {}
            override fun awaitStarted() {}
        }
    }
}

/** The "Go online?" question. [viaTor] is false when the non-Tor switch is on, which the prompt then says. */
data class GoOnlinePrompt(val viaTor: Boolean)

/** What the screens read: the mode, the switch (shown as a banner whatever the mode) and the question being asked. */
data class NetworkState(
    val mode: NetworkMode,
    val withoutTor: Boolean,
    val prompt: GoOnlinePrompt? = null,
    /** The saved minimum of independent sources is 1: Home says "Single source". */
    val singleSource: Boolean = false,
)

/**
 * The app's network state: online or not, and the non-Tor switch. Owned by the app session, never persisted, so
 * a new one is offline and over Tor. Every transport asks [check]; every action that needs the network goes through
 * [ensure], which asks the user once and then continues.
 */
class NetworkSession(
    val settings: NetworkSettings = NetworkSettings(),
    startOnline: Boolean = false,
    private val tor: TorControl = TorControl.NONE,
    /** Runs what continues after the user agreed. The app passes a background executor; the default is the caller's thread. */
    private val runner: (() -> Unit) -> Unit = { it() },
) : NetworkGate {

    private class Pending(val action: () -> Unit, val declined: () -> Unit)

    private val lock = Any()
    private var online = startOnline
    private var pending: Pending? = null
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private val watchers = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    var state: NetworkState = NetworkState(modeOf(startOnline, settings.withoutTor), settings.withoutTor, singleSource = settings.minSources == 1)
        private set

    val mode: NetworkMode get() = state.mode

    init {
        settings.changed = { changed() }
    }

    fun subscribe(listener: () -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    private fun modeOf(online: Boolean, withoutTor: Boolean): NetworkMode = when {
        !online -> NetworkMode.OFFLINE
        withoutTor -> NetworkMode.ONLINE_DIRECT
        else -> NetworkMode.ONLINE_TOR
    }

    override fun check() {
        if (state.mode == NetworkMode.OFFLINE) throw Offline()
    }

    override fun checkDirect(consentedOnce: Boolean) {
        check()
        if (!consentedOnce && state.mode != NetworkMode.ONLINE_DIRECT) throw Offline("a direct connection is not allowed in this mode")
    }

    override fun watch(close: () -> Unit): () -> Unit {
        watchers.add(close)
        return { watchers.remove(close) }
    }

    private fun set(change: (NetworkState) -> NetworkState): NetworkState {
        val before: NetworkState
        synchronized(lock) {
            before = state
            state = change(before)
        }
        if (before != state) listeners.forEach { it() }
        return before
    }

    private fun changed() {
        val before = set {
            it.copy(mode = modeOf(online, settings.withoutTor), withoutTor = settings.withoutTor, singleSource = settings.minSources == 1)
        }.mode
        val after = state.mode
        if (before == after) return
        for (w in watchers) w()
        if (after == NetworkMode.ONLINE_TOR) tor.start()
        else if (before == NetworkMode.ONLINE_TOR) tor.stop()
    }

    /** What the transports may do without Tor: only in the switch's mode. Read again for every connection. */
    fun allowances(): Transport.Allowances {
        val direct = state.mode == NetworkMode.ONLINE_DIRECT
        return Transport.Allowances(clearnetHeaders = direct, clearnetLinking = direct)
    }

    /** The proxy the transports are handed: Tor's, only while online over Tor. In every other mode there is none. */
    fun torProxy(tor: () -> TorProxy?): TorProxy? = if (state.mode == NetworkMode.ONLINE_TOR) tor() else null

    /** Waits for a Tor start under way to end, whichever way. Only over Tor: in any other mode there is no Tor to wait for. Blocking. */
    fun awaitTor() {
        if (state.mode == NetworkMode.ONLINE_TOR) tor.awaitStarted()
    }

    /** False, and stays offline, when the saved network choices cannot be read yet. */
    fun goOnline(): Boolean {
        if (!settings.recheckChoices() || settings.choicesReset) return false
        synchronized(lock) { online = true }
        changed()
        return true
    }

    /** Go online was refused because the saved server choices were reset, not because the storage is busy. */
    val choicesReset: Boolean get() = settings.choicesReset

    /** The user confirms the server choices shown after a reset. True when they were saved. */
    fun keepChoices(): Boolean = settings.keepChoices().also { changed() }

    fun goOffline() {
        synchronized(lock) { online = false }
        changed()
    }

    fun setWithoutTor(on: Boolean) {
        settings.withoutTor = on
    }

    /**
     * True when the action may go ahead now. When offline it returns false and asks the user: if they agree the app goes
     * online and [action] runs again (after Tor is up), if not [declined] runs and nothing is sent.
     */
    fun ensure(action: () -> Unit, declined: () -> Unit = {}): Boolean {
        synchronized(lock) {
            if (online) return true
            pending = Pending(action, declined)
        }
        set { it.copy(prompt = GoOnlinePrompt(viaTor = !settings.withoutTor)) }
        return false
    }

    private fun take(): Pending? {
        val p = synchronized(lock) { pending.also { pending = null } }
        set { it.copy(prompt = null) }
        return p
    }

    fun accept() {
        val p = take() ?: return
        if (!goOnline()) {
            p.declined()
            return
        }
        runner {
            tor.awaitStarted()
            p.action()
        }
    }

    fun decline() {
        take()?.let { it.declined() }
    }

    /**
     * The app locked or left the screen: the question and what waited on it are dropped, nothing runs and nothing is sent.
     * The screens it came from are gone, so the action is not run later; after unlock the user asks again and is asked again.
     */
    fun dismissPrompt() {
        take()
    }
}
