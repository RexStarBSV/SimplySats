// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.FakeSocks
import io.github.rexstarbsv.simplysats.core.LoopbackServer
import io.github.rexstarbsv.simplysats.core.TorProxy
import io.github.rexstarbsv.simplysats.core.readN
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Socket
import java.security.Permission
import java.util.concurrent.atomic.AtomicInteger

/**
 * Records every connection the JVM is asked to open and every name it is asked to look up, and refuses the lookups. A
 * test then says which connections were allowed: anything else left the process some other way than it should.
 */
class NetRecorder : SecurityManager() {
    val connects = java.util.Collections.synchronizedList(ArrayList<String>())
    val lookups = java.util.Collections.synchronizedList(ArrayList<String>())

    override fun checkConnect(host: String, port: Int) {
        if (port == -1) {
            lookups.add(host)
            throw SecurityException("a test may not look up a name")
        }
        connects.add("$host:$port")
    }

    override fun checkConnect(host: String, port: Int, context: Any?) = checkConnect(host, port)
    override fun checkPermission(perm: Permission) {}
    override fun checkPermission(perm: Permission, context: Any?) {}

    companion object {
        @Suppress("DEPRECATION", "removal")
        fun <T> during(block: (NetRecorder) -> T): T {
            val recorder = NetRecorder()
            val before = System.getSecurityManager()
            System.setSecurityManager(recorder)
            try { return block(recorder) } finally { System.setSecurityManager(before) }
        }
    }
}

/** Serves one ElectrumX [server] on a socket: one JSON line in, one line out, until the client closes. */
fun serveElectrum(server: FakeServer, s: Socket) {
    val inp = s.getInputStream()
    val out = s.getOutputStream()
    val clock = FakeClock()
    while (true) {
        val line = ByteArrayOutputStream()
        while (true) {
            val b = try { inp.read() } catch (e: java.net.SocketException) { return }
            if (b < 0) return
            if (b == '\n'.code) break
            line.write(b)
        }
        val reply = try { server.handle(line.toByteArray(), 10_000, clock) } catch (e: IOException) { return }
        out.write(reply + byteArrayOf('\n'.code.toByte()))
        out.flush()
    }
}

/**
 * A fake of the shim's listener that also models its isolation pool (`tor-shim/src/pool.rs`): at most [maxGroups] groups,
 * [reserved] of them kept for keys without an identity, a group is busy while a stream of it is open (plus [leaseLagMs]
 * after it ended, the shim's stream teardown), the least recently used idle group makes way, and a key that finds no room
 * gets reply 0xE0. It records every credential, every target, every refusal and the most groups busy at once.
 */
class PoolSocks(
    private val secret: String = FakeSocks.SECRET,
    private val maxGroups: Int = 16,
    private val reserved: Int = 5,
    private val leaseLagMs: Long = 0,
    private val serve: (host: String, port: Int, socket: Socket) -> Unit,
) : AutoCloseable {
    private class Group(var active: Int, var lastUsed: Long)

    private val lock = Any()
    private val groups = LinkedHashMap<String, Group>()
    private var tick = 0L

    val credentials = java.util.Collections.synchronizedList(ArrayList<Pair<String, String>>())
    val targets = java.util.Collections.synchronizedList(ArrayList<Triple<Int, String, Int>>())
    val refusals = AtomicInteger()
    val created = AtomicInteger()
    @Volatile var maxBusy = 0
    val keysSeen: Set<String> get() = synchronized(lock) { createdKeys.toSet() }
    private val createdKeys = LinkedHashSet<String>()

    val server = LoopbackServer.plain { s -> handle(s) }
    val proxy: TorProxy get() = TorProxy(server.port, secret)

    private fun identity(key: String) = key.substringAfter(':', "")

    private fun acquire(key: String): Boolean = synchronized(lock) {
        tick++
        if (key !in groups) {
            val perIdentity = { k: String -> identity(k).isNotEmpty() }
            val shared = !perIdentity(key)
            val cap = maxGroups - reserved
            val alive = groups.keys.count(perIdentity)
            if (groups.size >= maxGroups || (!shared && alive >= cap)) {
                val sharedAlive = groups.size - alive
                fun lru(ok: (String) -> Boolean) = groups.entries.filter { ok(it.key) && it.value.active == 0 }.minByOrNull { it.value.lastUsed }?.key
                val victim = lru(perIdentity) ?: if (shared || sharedAlive > reserved) lru { true } else null
                if (victim == null) { refusals.incrementAndGet(); return false }
                groups.remove(victim)
            }
            groups[key] = Group(0, tick)
            created.incrementAndGet()
            createdKeys += key
        }
        val g = groups.getValue(key)
        g.lastUsed = tick
        g.active++
        maxBusy = maxOf(maxBusy, groups.values.count { it.active > 0 })
        true
    }

    private fun release(key: String) = synchronized(lock) { groups[key]?.let { it.active-- } }

    private fun handle(s: Socket) {
        val inp = s.getInputStream()
        val out = s.getOutputStream()
        val greet = inp.readN(2)
        inp.readN(greet[1].toInt())
        out.write(byteArrayOf(5, 2)); out.flush()
        inp.read()
        val user = String(inp.readN(inp.read()), Charsets.US_ASCII)
        val pass = String(inp.readN(inp.read()), Charsets.US_ASCII)
        credentials.add(user to pass)
        val ok = user == secret
        out.write(byteArrayOf(1, if (ok) 0 else 1)); out.flush()
        if (!ok) return
        val head = inp.readN(4)
        val host = String(inp.readN(inp.read()), Charsets.US_ASCII)
        val port = (inp.read() shl 8) or inp.read()
        targets.add(Triple(head[3].toInt(), host, port))
        if (!acquire(pass)) {
            out.write(byteArrayOf(5, 0xE0.toByte(), 0, 1, 0, 0, 0, 0, 0, 0)); out.flush()
            return
        }
        try {
            out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush()
            serve(host, port, s)
        } finally {
            if (leaseLagMs > 0) {
                Thread { Thread.sleep(leaseLagMs); release(pass) }.apply { isDaemon = true; start() }
            } else {
                release(pass)
            }
        }
    }

    override fun close() = server.close()
}
