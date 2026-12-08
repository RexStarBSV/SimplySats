// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.net

import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.electrum.BuiltInOperators
import io.github.rexstarbsv.simplysats.core.electrum.Operator
import io.github.rexstarbsv.simplysats.core.electrum.UserServer
import java.security.MessageDigest
import io.github.rexstarbsv.simplysats.core.bridge.BridgeBroadcast
import io.github.rexstarbsv.simplysats.core.bridge.BridgeProbe
import io.github.rexstarbsv.simplysats.core.bridge.BridgeUrl
import io.github.rexstarbsv.simplysats.core.bridge.BroadcastExtra
import io.github.rexstarbsv.simplysats.core.bridge.RelayBridge

/**
 * A server the user added. [id] names the entry (the host and port, to remove it); [operatorId] is the operator it counts as,
 * by host alone: one host is one operator whatever its port, and a host of a built-in operator's domains is that operator.
 */
class UserEntry(val id: String, val endpoint: io.github.rexstarbsv.simplysats.core.electrum.Endpoint, val saved: SavedServer, val operatorId: String) {
    fun display(): String = endpoint.host + ":" + endpoint.port
}

/**
 * The user's network choices. The no-Tor switch is per session: off by default, held in memory only and never saved, so
 * every start is back on Tor ([NetworkSession] turns it into the route the transports take). The lasting choices are
 * kept in [store]: the relay bridge (off unless the user adds one), the minimum of independent sources (2, or 1, never
 * 0), the user's own servers and "use only my servers".
 */
class NetworkSettings(
    withoutTor: Boolean = false,
    private val store: NetworkStore = MemoryNetworkStore(),
    private val builtIn: List<Operator> = BuiltInOperators.mainnet,
) {
    @Volatile
    var withoutTor: Boolean = withoutTor
        set(value) {
            field = value
            changed?.invoke()
        }

    @Volatile
    internal var changed: (() -> Unit)? = null

    /** False when the saved choices could not be read: the defaults are shown, nothing is saved and the app stays offline. */
    val choicesReadable: Boolean get() = store.readable

    /** The saved choices were lost (the record did not open for good): going online waits until the user has looked at Servers and saved. */
    val choicesReset: Boolean get() = store.needsReview

    /**
     * [choicesReadable], after asking the store once more when it was not: a Keystore that answers later gives the saved
     * choices back, and they replace the defaults shown until then. Edits and going online call this first.
     */
    @Synchronized
    fun recheckChoices(): Boolean {
        if (store.readable) return true
        val loaded = store.load()
        if (!store.readable) return false
        adopt(loaded)
        changed?.invoke()
        return true
    }

    /** 2 (the default) or 1. Saved. */
    @Volatile
    var minSources: Int = 2
        private set

    @Volatile
    var userServers: List<UserEntry> = emptyList()
        private set

    /** Only the user's own servers are used: the built-in operators are left out. Valid only with at least one server. */
    @Volatile
    var onlyMine: Boolean = false
        private set

    /** The user's relay bridge, or null. A stored address that no longer passes the rules is dropped. */
    @Volatile
    var bridge: Endpoint? = null
        private set

    /** What the last probe found: null before one ran, or with no bridge set. A broadcast-only bridge is not asked for headers. */
    @Volatile
    var bridgeProbe: BridgeProbe? = null
        private set

    @Volatile
    private var chargedNoticed: Endpoint? = null

    init {
        adopt(store.load())
    }

    private fun adopt(s: SavedNetwork) {
        minSources = s.minSources.takeIf { it == 1 || it == 2 } ?: 2
        userServers = s.servers.mapNotNull { entryOf(it) }.distinctBy { it.id }.take(MAX_SERVERS)
        onlyMine = s.onlyMine && onlyMineAllowed(true)
        bridge = (s.bridge?.let { BridgeUrl.parse(it) } as? BridgeUrl.Result.Ok)?.endpoint
        bridgeProbe = null
        chargedNoticed = null
    }

    private fun entryOf(s: SavedServer): UserEntry? {
        val r = UserServer.parse(s.address, s.pin) as? UserServer.Result.Ok ?: return null
        return entryFor(r.endpoint, s)
    }

    private fun entryFor(e: io.github.rexstarbsv.simplysats.core.electrum.Endpoint, saved: SavedServer): UserEntry =
        UserEntry(idOf(e.host + ":" + e.port), e, saved, operatorIdOf(e.host))

    private fun idOf(text: String): String =
        "own-" + Hex.encode(MessageDigest.getInstance("SHA-256").digest(text.lowercase().toByteArray(Charsets.UTF_8))).take(12)

    /** The built-in operator whose domains hold [host], else an operator of the host's own. */
    private fun operatorIdOf(host: String): String {
        val h = host.lowercase().trimEnd('.')
        for (o in builtIn) {
            if (BuiltInOperators.domains[o.id].orEmpty().any { h == it || h.endsWith(".$it") }) return o.id
        }
        return idOf(h)
    }

    /** After a reset: saves the choices as they are shown (the defaults, or what was read), so going online is the user's deliberate step. */
    @Synchronized
    fun keepChoices(): Boolean = store.readable && persist()

    /** True when the choices were written. A store that cannot write (or did not read) is a refusal, never an exception. */
    private fun persist(
        bridge: Endpoint? = this.bridge,
        minSources: Int = this.minSources,
        servers: List<UserEntry> = userServers,
        onlyMine: Boolean = this.onlyMine,
    ): Boolean {
        return try {
            store.save(SavedNetwork(bridge?.display(), minSources, servers.map { it.saved }, onlyMine))
            true
        } catch (e: Exception) {
            false
        }
    }

    /** What "Use only my servers" needs: a server, and a minimum of 1 unless there are two. */
    private fun onlyMineAllowed(on: Boolean, min: Int = minSources, count: Int = userServers.map { it.operatorId }.toSet().size): Boolean =
        !on || (count >= 1 && (count >= 2 || min == 1))

    /** True when [n] was taken: only 1 and 2 are. 2 is refused while "only my servers" has one server to ask. */
    fun setMinSources(n: Int): Boolean {
        if (n != 1 && n != 2) return false
        if (!recheckChoices()) return false
        if (!onlyMineAllowed(onlyMine, n)) return false
        if (!persist(minSources = n)) return false
        minSources = n
        changed?.invoke()
        return true
    }

    /** How many different operators the user's servers make: servers of one host, or of one built-in operator's domains, are one. */
    val userOperatorCount: Int get() = userServers.map { it.operatorId }.toSet().size

    /**
     * The operators in use now: the built-in ones (unless [onlyMine]) and the user's servers, grouped by [UserEntry.operatorId]:
     * a server of a built-in operator's domains is one more endpoint of it, and servers of one host are one operator.
     */
    fun operators(): List<Operator> {
        val out = LinkedHashMap<String, Operator>()
        if (!onlyMine) for (o in builtIn) out[o.id] = o
        for (u in userServers) {
            val have = out[u.operatorId]
            out[u.operatorId] = if (have == null) Operator(u.operatorId, listOf(u.endpoint))
            else Operator(have.id, (have.endpoints + u.endpoint).distinctBy { it.host to it.port }, have.builtIn)
        }
        return out.values.toList()
    }

    fun addUserServer(address: String, pin: String = ""): UserServer.Result {
        if (!recheckChoices()) return UserServer.Result.Refused(UserServer.Problem.STORAGE_BUSY)
        val r = UserServer.parse(address, pin)
        if (r !is UserServer.Result.Ok) return r
        val entry = entryFor(r.endpoint, SavedServer(address.trim(), pin.trim()))
        if (userServers.any { it.id == entry.id }) return UserServer.Result.Refused(UserServer.Problem.DUPLICATE)
        if (userServers.size >= MAX_SERVERS) return UserServer.Result.Refused(UserServer.Problem.TOO_MANY)
        if (!persist(servers = userServers + entry)) return UserServer.Result.Refused(UserServer.Problem.STORAGE_BUSY)
        userServers = userServers + entry
        changed?.invoke()
        return r
    }

    /**
     * Takes a server away. "Only my servers" is switched off when it would be left with nothing, or with one at a minimum of 2.
     * False when the choices could not be saved: nothing changed.
     */
    fun removeUserServer(id: String): Boolean {
        if (!recheckChoices()) return false
        val left = userServers.filter { it.id != id }
        if (left.size == userServers.size) return true
        val only = onlyMine && onlyMineAllowed(true, count = left.map { it.operatorId }.toSet().size)
        if (!persist(servers = left, onlyMine = only)) return false
        userServers = left
        onlyMine = only
        changed?.invoke()
        return true
    }

    /** True when taken. Refused with no server, and with one server at a minimum of 2 (the screen offers the change). */
    fun setOnlyMine(on: Boolean): Boolean {
        if (!recheckChoices()) return false
        if (!onlyMineAllowed(on)) return false
        if (!persist(onlyMine = on)) return false
        onlyMine = on
        changed?.invoke()
        return true
    }

    /** Whether the bridge may be asked for headers: unless a probe found it broadcast-only or refusing. */
    val bridgeServesHeaders: Boolean get() = bridge != null && bridgeProbe.let { it == null || it is BridgeProbe.Headers }

    fun setBridge(text: String): BridgeUrl.Result {
        if (!recheckChoices()) return BridgeUrl.Result.Refused(BridgeUrl.Problem.STORAGE_BUSY)
        val r = BridgeUrl.parse(text)
        if (r is BridgeUrl.Result.Ok) {
            if (!persist(bridge = r.endpoint)) return BridgeUrl.Result.Refused(BridgeUrl.Problem.STORAGE_BUSY)
            bridge = r.endpoint
            bridgeProbe = null
            chargedNoticed = null
        }
        return r
    }

    /** False when the choices could not be saved: the bridge stays. */
    fun removeBridge(): Boolean {
        if (!recheckChoices()) return false
        if (!persist(bridge = null)) return false
        bridge = null
        bridgeProbe = null
        chargedNoticed = null
        return true
    }

    fun noteProbe(endpoint: Endpoint, probe: BridgeProbe) {
        if (bridge == endpoint) bridgeProbe = probe
    }

    /**
     * Every signed transaction is also handed to the bridge when one is set, in addition to the ElectrumX operators. A
     * bridge that answered 402 is reported once ([BridgeBroadcast.Charges]) and not asked again this session: it is
     * never paid.
     */
    fun broadcastExtra(transport: Transport): BroadcastExtra = BroadcastExtra { rawHex, txid ->
        val ep = bridge
        if (ep == null || chargedNoticed == ep) null
        else RelayBridge(transport, ep).broadcast(rawHex, txid).also { if (it is BridgeBroadcast.Charges) chargedNoticed = ep }
    }

    companion object {
        const val MAX_SERVERS = 8
    }
}
