// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.net

import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.JsonWriter
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.VaultFiles

/** A server the user added, as typed: the address and the optional pin. */
data class SavedServer(val address: String, val pin: String = "")

/** The lasting network choices. [minSources] is 1 or 2 and never anything else. */
data class SavedNetwork(
    val bridge: String? = null,
    val minSources: Int = 2,
    val servers: List<SavedServer> = emptyList(),
    val onlyMine: Boolean = false,
)

/** Where the user's lasting network choices are kept. */
interface NetworkStore {
    fun load(): SavedNetwork

    /** Throws when the choices were not read and so cannot be told from what the user chose; nothing is written then. */
    fun save(saved: SavedNetwork)

    /** False after a load that could not read the saved choices because the phone's secure storage did not answer. */
    val readable: Boolean get() = true

    /** True after a load whose saved record did not open for good: the defaults are shown and stay unconfirmed until the user saves. */
    val needsReview: Boolean get() = false
}

/** Kept in memory only (tests, the gallery). */
class MemoryNetworkStore(bridge: String? = null) : NetworkStore {
    var saved: SavedNetwork = SavedNetwork(bridge = bridge)
    override fun load(): SavedNetwork = saved
    override fun save(saved: SavedNetwork) { this.saved = saved }
}

/**
 * `settings/network` in the vault's folder: private to the app and left out of every backup, like the rest. It is a sealed,
 * fixed-size record ([DeviceSeal.NETWORK]) so the file shows neither the user's servers nor whether there are any. A plain
 * file written by an earlier build is read once and sealed in its place (the same path, replaced whole, so there is no moment
 * with both). A record that does not open is never read as the user's choices and never silently overwritten: it is kept beside
 * (`settings/network.unreadable-<millis>`, one copy) before the next save, and until then the defaults apply. A plain file that
 * does not parse is removed, not kept. A Keystore that does not answer reads as the defaults, and every save in that run of the
 * app is refused, so the saved choices are never replaced by defaults.
 */
class FileNetworkStore(
    private val files: VaultFiles,
    private val seal: DeviceSeal,
    private val path: String = DeviceSeal.NETWORK.name,
    private val clock: () -> Long = System::currentTimeMillis,
) : NetworkStore {
    private enum class Seen { FINE, DAMAGED, UNAVAILABLE }

    @Volatile
    private var seen = Seen.FINE

    override val readable: Boolean get() = seen != Seen.UNAVAILABLE

    override val needsReview: Boolean get() = seen == Seen.DAMAGED

    @Synchronized
    override fun load(): SavedNetwork {
        val bytes = files.read(path) ?: return SavedNetwork().also { seen = Seen.FINE }
        if (bytes.isNotEmpty() && bytes[0] == '{'.code.toByte()) {
            val old = parse(bytes)
            seen = if (old == null) Seen.DAMAGED else Seen.FINE
            if (old != null) runCatching { save(old) } else runCatching { files.deleteFile(path) }
            return old ?: SavedNetwork()
        }
        return when (val o = seal.open(DeviceSeal.NETWORK, bytes)) {
            is DeviceSeal.Opened.Ok -> parse(o.payload).also { seen = if (it == null) Seen.DAMAGED else Seen.FINE } ?: SavedNetwork()
            DeviceSeal.Opened.Damaged -> SavedNetwork().also { seen = Seen.DAMAGED }
            DeviceSeal.Opened.Unavailable -> SavedNetwork().also { seen = Seen.UNAVAILABLE }
        }
    }

    @Synchronized
    override fun save(saved: SavedNetwork) {
        check(seen != Seen.UNAVAILABLE) { "the phone's secure storage did not answer when the network choices were read; they are kept and not replaced" }
        val doc = linkedMapOf<String, Any?>(
            "v" to 1L, "bridge" to saved.bridge, "minSources" to saved.minSources.toLong(),
            "servers" to saved.servers.map { linkedMapOf("address" to it.address, "pin" to it.pin) },
            "onlyMine" to saved.onlyMine,
        )
        val record = seal.seal(DeviceSeal.NETWORK, JsonWriter.write(doc).toByteArray(Charsets.UTF_8))
        if (seen == Seen.DAMAGED) setAside()
        files.write(path, record)
        seen = Seen.FINE
    }

    /** The sealed record that did not open is kept beside, once: an earlier copy goes. A plain file is not kept. */
    private fun setAside() {
        val old = files.read(path) ?: return
        if (old.isNotEmpty() && old[0] == '{'.code.toByte()) return
        val dir = path.substringBeforeLast('/', "")
        val prefix = path.substringAfterLast('/') + ".unreadable-"
        for (n in files.names(dir)) if (n.startsWith(prefix)) files.deleteFile(if (dir.isEmpty()) n else "$dir/$n")
        files.write("$path.unreadable-${clock()}", old)
    }

    private fun parse(bytes: ByteArray): SavedNetwork? = try {
        val map = JsonReader.parse(String(bytes, Charsets.UTF_8), 65536, 64) as? Map<*, *>
        if (map == null || map["v"] != 1L) null
        else {
            val min = (map["minSources"] as? Long)?.toInt()?.takeIf { it == 1 || it == 2 } ?: 2
            val servers = (map["servers"] as? List<*>).orEmpty().mapNotNull { e ->
                val m = e as? Map<*, *> ?: return@mapNotNull null
                SavedServer(m["address"] as? String ?: return@mapNotNull null, m["pin"] as? String ?: "")
            }
            SavedNetwork(map["bridge"] as? String, min, servers, map["onlyMine"] == true)
        }
    } catch (e: JsonReader.JsonError) {
        null
    }
}
