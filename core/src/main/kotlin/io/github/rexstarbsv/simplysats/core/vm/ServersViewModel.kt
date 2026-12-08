// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.electrum.Endpoint
import io.github.rexstarbsv.simplysats.core.electrum.ServerCheckResult
import io.github.rexstarbsv.simplysats.core.electrum.UserServer
import io.github.rexstarbsv.simplysats.core.net.NetworkSettings

/** A question the user answers before a setting changes. Each says plainly what the change costs. */
enum class ServersAsk {
    /** The minimum of independent sources goes to 1: "a server could hide a coin or a spend from you...". */
    MIN_ONE,

    /** "Use only my servers" with two or more servers: the privacy and completeness note. */
    ONLY_MINE,

    /** "Use only my servers" with one server: the minimum must be 1 first, with the same warning as [MIN_ONE]. */
    ONLY_MINE_NEEDS_ONE,
}

sealed interface ServerTestState {
    data object Testing : ServerTestState
    data class Done(val result: ServerCheckResult) : ServerTestState
}

data class ServerRow(val id: String, val display: String, val tls: Boolean, val pinned: Boolean, val onion: Boolean, val test: ServerTestState? = null)

data class ServersState(
    /** The saved minimum of independent sources: 2 or 1. */
    val minSources: Int = 2,
    val servers: List<ServerRow> = emptyList(),
    val onlyMine: Boolean = false,
    val address: String = "",
    val pin: String = "",
    val problem: UserServer.Problem? = null,
    val ask: ServersAsk? = null,
    /** The minimum cannot go back to 2 while "only my servers" has one server to ask. */
    val minLocked: Boolean = false,
)

/**
 * "Minimum independent sources" and "Your own servers" of the network settings. Both are saved with the other network
 * settings, never in a backup. [check] runs the Test (it blocks, so the screen runs [test] off the main thread).
 */
class ServersViewModel(private val settings: NetworkSettings, private val check: (Endpoint) -> ServerCheckResult) :
    Store<ServersState>(ServersState()) {

    init { update { read(it) } }

    private fun read(s: ServersState): ServersState = s.copy(
        minSources = settings.minSources,
        onlyMine = settings.onlyMine,
        servers = settings.userServers.map { e ->
            val old = s.servers.firstOrNull { it.id == e.id }
            ServerRow(e.id, e.display(), e.endpoint.tls, e.endpoint.pins.isNotEmpty(), e.endpoint.onion, old?.test)
        },
    )

    @Synchronized
    fun editAddress(text: String) = update { it.copy(address = text, problem = null) }

    @Synchronized
    fun editPin(text: String) = update { it.copy(pin = text, problem = null) }

    @Synchronized
    fun add() {
        when (val r = settings.addUserServer(state.address, state.pin)) {
            is UserServer.Result.Ok -> update { read(it.copy(address = "", pin = "", problem = null)) }
            is UserServer.Result.Refused -> update { it.copy(problem = r.problem) }
        }
    }

    @Synchronized
    fun remove(id: String) {
        val done = settings.removeUserServer(id)
        update { read(it.copy(ask = null, minLocked = false, problem = if (done) null else UserServer.Problem.STORAGE_BUSY)) }
    }

    /** Asks the server at [id] its version, tip and one history; the answer stays on its row. Nothing is saved. */
    fun test(id: String) {
        val entry = settings.userServers.firstOrNull { it.id == id } ?: return
        synchronized(this) { update { s -> s.copy(servers = s.servers.map { if (it.id == id) it.copy(test = ServerTestState.Testing) else it }) } }
        val result = try {
            check(entry.endpoint)
        } catch (e: RuntimeException) {
            ServerCheckResult.Failed(io.github.rexstarbsv.simplysats.core.electrum.ServerWhy.UNREACHABLE)
        }
        synchronized(this) { update { s -> s.copy(servers = s.servers.map { if (it.id == id) it.copy(test = ServerTestState.Done(result)) else it }) } }
    }

    /** 1 asks first (the warning); 2 is taken at once unless "only my servers" has one server to ask. */
    @Synchronized
    fun setMinSources(n: Int) {
        if (n == 1) {
            if (settings.minSources != 1) update { it.copy(ask = ServersAsk.MIN_ONE, minLocked = false) }
            return
        }
        val taken = settings.setMinSources(n)
        val busy = !taken && !settings.choicesReadable
        update { read(it.copy(minLocked = !taken && !busy, problem = if (busy) UserServer.Problem.STORAGE_BUSY else null)) }
    }

    /** On asks first; off is taken at once. With no server it is refused (the screen has the switch off). */
    @Synchronized
    fun setOnlyMine(on: Boolean) {
        if (!on) {
            val done = settings.setOnlyMine(false)
            return update { read(it.copy(problem = if (done) null else UserServer.Problem.STORAGE_BUSY)) }
        }
        val count = settings.userOperatorCount
        if (count == 0) return
        update { it.copy(ask = if (count == 1 && settings.minSources == 2) ServersAsk.ONLY_MINE_NEEDS_ONE else ServersAsk.ONLY_MINE) }
    }

    @Synchronized
    fun confirm() {
        when (state.ask) {
            ServersAsk.MIN_ONE -> settings.setMinSources(1)
            ServersAsk.ONLY_MINE -> settings.setOnlyMine(true)
            ServersAsk.ONLY_MINE_NEEDS_ONE -> if (settings.setMinSources(1)) settings.setOnlyMine(true)
            null -> return
        }
        val busy = !settings.choicesReadable
        update { read(it.copy(ask = null, minLocked = false, problem = if (busy) UserServer.Problem.STORAGE_BUSY else null)) }
    }

    @Synchronized
    fun dismiss() = update { it.copy(ask = null) }
}
