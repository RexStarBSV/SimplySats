// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.ledger

import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.JsonReader
import io.github.rexstarbsv.simplysats.core.JsonWriter
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan
import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import io.github.rexstarbsv.simplysats.core.vault.VaultFiles
import java.security.MessageDigest
import java.security.SecureRandom

/** Where a coin or a transaction stands: Proven (folds to our header), Reported (a source says so), Immature (coinbase under 100 blocks). */
enum class CoinState {
    PROVEN, REPORTED, IMMATURE;

    companion object {
        fun of(s: WatchOnlyScan.State): CoinState = when (s) {
            WatchOnlyScan.State.CONFIRMED -> PROVEN
            WatchOnlyScan.State.IMMATURE -> IMMATURE
            WatchOnlyScan.State.UNPROVEN, WatchOnlyScan.State.UNCONFIRMED -> REPORTED
        }
    }
}

/**
 * [pin] is the hash of the header (hex) the coin's proof folded to, "-" below the shipped pack. A coin is Proven or
 * Immature only while the header store still holds that header at [height]: [WalletLedger] checks it at every read.
 */
class StoredCoin(
    val txid: String, val vout: Int, val sats: Long, val chain: Long, val index: Long, val height: Int, val state: CoinState,
    val pin: String? = null,
) {
    override fun toString(): String = "StoredCoin(chain=$chain, index=$index, state=$state)"
}

/**
 * A coin that an earlier pass proved and a later complete pass could not re-check, because its address (or a transaction that
 * could spend it) was set aside with a reason. It is never in a total: shown as "held, last proven [lastProvenMillis], not
 * re-checked", and spendable only by an explicit "spend anyway" that says the pre-spend check could not run. [pin] is as for
 * [StoredCoin]: the coin stays held only while the header it was proven against is still held.
 */
class HeldCoin(
    val txid: String, val vout: Int, val sats: Long, val chain: Long, val index: Long, val height: Int,
    val pin: String?, val lastProvenMillis: Long, val reason: WatchOnlyScan.SetAsideReason,
    val immature: Boolean = false,
) {
    override fun toString(): String = "HeldCoin(chain=$chain, index=$index, reason=$reason)"
}

/**
 * One transaction of the wallet for the history. [pin] is the hash of the header the proof folded to (hex), kept so a
 * spent deposit stays proven only while that same block is the one held at [height]; "-" below the shipped pack.
 */
class StoredTx(
    val txid: String, val height: Int, val delta: Long, val state: CoinState, val timeSeconds: Long?,
    val firstSeenMillis: Long, val pin: String?, val paid: List<Pair<Long, Long>>,
) {
    override fun toString(): String = "StoredTx(height=$height, state=$state)"
}

/**
 * A payment of this wallet that went out, or may have, and that no complete pass has reported yet. Until one does, its
 * coins count as spent, its change as an unmined coin, and its change index as used, so the next payment never reuses
 * them. [txid] is null for a payment that was being signed when the process died: nothing was sent, so it is released when the state is read.
 * A payment flagged [mayHaveGoneOut] is never let go by age: only a pass that proves it, or the user's explicit release.
 * [handedOver] is saved before the first request of the broadcast: a payment that was only signed (kept in memory) and
 * never handed over is given back when the state is read again, since nobody holds its bytes.
 */
class PendingSpend(
    val id: String,
    val txid: String?,
    val spent: List<Pair<String, Int>>,
    val changeIndex: Long?,
    val changeSats: Long,
    /** What the wallet's balance changes by: minus the coins spent plus the change. */
    val delta: Long,
    val sentMillis: Long,
    /** An operator's answer was lost: it may or may not have gone out. */
    val mayHaveGoneOut: Boolean,
    val handedOver: Boolean,
    /** The output the change takes in the signed transaction: after the payments, so 1 only for a single payment. */
    val changeVout: Int = 1,
) {
    override fun toString(): String = "PendingSpend(coins=${spent.size})"

    fun copy(txid: String? = this.txid, mayHaveGoneOut: Boolean = this.mayHaveGoneOut, handedOver: Boolean = this.handedOver) =
        PendingSpend(id, txid, spent, changeIndex, changeSats, delta, sentMillis, mayHaveGoneOut, handedOver, changeVout)

    companion object {
        /** A pending payment no pass has reported after this long, once a pass has read everything, is flagged as may have gone out if it was handed over, and let go if not. */
        const val MAX_AGE_MS = 24 * 3_600_000L
    }
}

/**
 * What the wallet knows between runs. Rebuilt by a fresh pass when the file is missing or damaged; nothing in it is
 * believed without being checked again, except that the depth only ever moves up. [secret] keys the spreader.
 */
class LedgerState(
    val knownReceive: Long = -1,
    val knownChange: Long = -1,
    /** Where the user moved the receive address to with "New address". */
    val cursor: Long = 0,
    /** The highest receive index seen paid by any transaction, mined or not, at the last complete pass. */
    val seenReceive: Long = -1,
    val usedChange: Set<Long> = emptySet(),
    val coins: List<StoredCoin> = emptyList(),
    val txs: List<StoredTx> = emptyList(),
    /** When the last complete pass ended, or null if none has. */
    val completeMillis: Long? = null,
    /** When the history was last opened: rows first seen later are unseen. */
    val viewedMillis: Long = 0,
    val secret: String,
    val pending: List<PendingSpend> = emptyList(),
    /** The two-operator restore check has not completed since the wallet was kept: the next pass runs it. */
    val restorePending: Boolean = false,
    /**
     * For each coin of [coins] (key `txid:vout`), the operators that listed its transaction in the history of the coin's own
     * address in the pass that found it: the second-operator check never asks one of them. A key of a file saved before this
     * was kept per coin is the bare txid and covers every coin of it, until a pass rewrites the map. Absent in older files,
     * which read as empty: the reporter is then unknown and no check is made.
     */
    val reporters: Map<String, Set<String>> = emptyMap(),
    /** Proven by an earlier pass, not re-checked by the last complete one (see [HeldCoin]). Never in a total. */
    val held: List<HeldCoin> = emptyList(),
) {
    fun copy(
        knownReceive: Long = this.knownReceive, knownChange: Long = this.knownChange, cursor: Long = this.cursor,
        seenReceive: Long = this.seenReceive, usedChange: Set<Long> = this.usedChange, coins: List<StoredCoin> = this.coins,
        txs: List<StoredTx> = this.txs, completeMillis: Long? = this.completeMillis, viewedMillis: Long = this.viewedMillis,
        pending: List<PendingSpend> = this.pending, restorePending: Boolean = this.restorePending,
        reporters: Map<String, Set<String>> = this.reporters, held: List<HeldCoin> = this.held,
    ) = LedgerState(knownReceive, knownChange, cursor, seenReceive, usedChange, coins, txs, completeMillis, viewedMillis, secret, pending, restorePending, reporters, held)

    override fun toString(): String = "LedgerState(coins=${coins.size})"

    companion object {
        fun fresh(random: SecureRandom = SecureRandom()) = LedgerState(secret = Hex.encode(ByteArray(32).also { random.nextBytes(it) }))
    }
}

/**
 * The state files, one folder per wallet (`scan/<id>/state`) under the same private folder as the vault and so under
 * the same backup exclusions. A file is one sealed, padded record ([DeviceSeal.scan]) of a header line, the SHA-256 of
 * the body, and the body, so what it holds (coins, payments, times) is not readable from the file. A plain file written by
 * an earlier build is read once and sealed in its place. One that does not check, or is of another version, reads as
 * [Loaded.Damaged] and is replaced by a fresh pass, never trusted; the screens say so ([WalletLedger.rebuilt]). A Keystore
 * that does not answer is [Loaded.Unavailable]: nothing is read and nothing is replaced.
 */
class LedgerStore(private val files: VaultFiles, private val seal: DeviceSeal) {
    sealed interface Loaded {
        data object Missing : Loaded
        data object Damaged : Loaded
        data object Unavailable : Loaded
        class Ok(val state: LedgerState) : Loaded
    }

    private fun path(id: String) = "$DIR/$id/state"

    private val damaged = HashSet<String>()

    fun load(id: String): Loaded {
        val bytes = files.read(path(id)) ?: return Loaded.Missing
        val plain = bytes.size >= HEADER.length && String(bytes, 0, HEADER.length, Charsets.ISO_8859_1) == HEADER
        val text = if (plain) bytes else when (val o = seal.open(DeviceSeal.scan(id), bytes)) {
            is DeviceSeal.Opened.Ok -> o.payload
            DeviceSeal.Opened.Damaged -> return markDamaged(id)
            DeviceSeal.Opened.Unavailable -> return Loaded.Unavailable
        }
        val state = decodeText(text) ?: return markDamaged(id)
        if (plain) runCatching { save(id, state) }
        return Loaded.Ok(state)
    }

    private fun decodeText(bytes: ByteArray): LedgerState? = try {
        val lines = String(bytes, Charsets.UTF_8).split("\n", limit = 3)
        if (lines.size != 3 || lines[0] != HEADER || lines[1] != sha(lines[2])) null
        else decode(JsonReader.parseObject(lines[2], MAX_CHARS, MAX_VALUES))
    } catch (e: Exception) {
        null
    }

    private fun markDamaged(id: String): Loaded {
        synchronized(damaged) { damaged += id }
        return Loaded.Damaged
    }

    fun save(id: String, state: LedgerState) {
        val body = JsonWriter.write(encode(state))
        if (synchronized(damaged) { damaged.remove(id) }) files.read(path(id))?.let { files.write("${path(id)}.unreadable", it) }
        files.write(path(id), seal.seal(DeviceSeal.scan(id), (HEADER + "\n" + sha(body) + "\n" + body).toByteArray(Charsets.UTF_8)))
    }

    /** Removes the state of every wallet not in [keep]. An empty [keep] removes nothing: a listing that failed looks the same. */
    fun prune(keep: Set<String>) {
        if (keep.isEmpty()) return
        for (id in files.dirs(DIR)) if (id !in keep) files.deleteTree("$DIR/$id")
    }

    private fun sha(text: String) = Hex.encode(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)))

    private fun encode(s: LedgerState): Map<String, Any?> = linkedMapOf(
        "v" to VERSION.toLong(),
        "kr" to s.knownReceive, "kc" to s.knownChange, "cursor" to s.cursor, "seen" to s.seenReceive,
        "uc" to s.usedChange.sorted(),
        "done" to s.completeMillis, "viewed" to s.viewedMillis, "secret" to s.secret, "rp" to if (s.restorePending) 1L else 0L,
        "pend" to s.pending.map {
            listOf(it.id, it.txid, it.spent.map { o -> listOf(o.first, o.second.toLong()) }, it.changeIndex, it.changeSats, it.delta,
                it.sentMillis, if (it.mayHaveGoneOut) 1L else 0L, if (it.handedOver) 1L else 0L, it.changeVout.toLong())
        },
        "rep" to s.reporters.toSortedMap().mapValues { it.value.sorted() },
        "held" to s.held.map {
            listOf(it.txid, it.vout.toLong(), it.sats, it.chain, it.index, it.height.toLong(), it.pin, it.lastProvenMillis, it.reason.name, if (it.immature) 1L else 0L)
        },
        "coins" to s.coins.map { listOf(it.txid, it.vout.toLong(), it.sats, it.chain, it.index, it.height.toLong(), it.state.name, it.pin) },
        "txs" to s.txs.map {
            listOf(it.txid, it.height.toLong(), it.delta, it.state.name, it.timeSeconds, it.firstSeenMillis, it.pin,
                it.paid.map { p -> listOf(p.first, p.second) })
        },
    )

    private fun decode(m: Map<String, Any?>): LedgerState {
        require(m["v"] == VERSION.toLong()) { "version" }
        fun long(k: String) = m[k] as Long
        val secret = m["secret"] as String
        require(secret.length == 64 && secret.all { it in '0'..'9' || it in 'a'..'f' }) { "secret" }
        fun list(k: String) = m[k] as List<*>
        val coins = list("coins").map { row ->
            val r = row as List<*>
            require(r.size == 7 || r.size == 8)                    // a coin saved before pins had no pin: it is Reported until a pass proves it again
            StoredCoin(hash(r[0]), (r[1] as Long).toInt(), r[2] as Long, r[3] as Long, r[4] as Long, (r[5] as Long).toInt(), CoinState.valueOf(r[6] as String),
                r.getOrNull(7) as String?)
        }
        val txs = list("txs").map { row ->
            val r = row as List<*>
            require(r.size == 8)
            StoredTx(hash(r[0]), (r[1] as Long).toInt(), r[2] as Long, CoinState.valueOf(r[3] as String), r[4] as Long?, r[5] as Long,
                r[6] as String?, (r[7] as List<*>).map { p -> (p as List<*>).let { (it[0] as Long) to (it[1] as Long) } })
        }
        val pending = (m["pend"] as List<*>? ?: emptyList<Any?>()).map { row ->
            val r = row as List<*>
            require(r.size in 8..10)
            val txid = (r[1] as String?)?.also { hash(it) }
            val flagged = r[7] == 1L
            // a row saved before the marker has none: with a txid it counts as handed over; without one nothing was signed, so nothing left the phone
            val handedOver = r.getOrNull(8)?.let { it == 1L } ?: (txid != null || flagged)
            PendingSpend(
                r[0] as String, txid,
                (r[2] as List<*>).map { o -> (o as List<*>).let { hash(it[0]) to (it[1] as Long).toInt() } },
                r[3] as Long?, r[4] as Long, r[5] as Long, r[6] as Long, flagged, handedOver,
                (r.getOrNull(9) as Long?)?.also { require(it in 1..100_000) { "change vout" } }?.toInt() ?: 1,
            )
        }
        val held = (m["held"] as List<*>? ?: emptyList<Any?>()).map { row ->
            val r = row as List<*>
            require(r.size == 10)
            HeldCoin(hash(r[0]), (r[1] as Long).toInt(), r[2] as Long, r[3] as Long, r[4] as Long, (r[5] as Long).toInt(), r[6] as String?,
                r[7] as Long, WatchOnlyScan.SetAsideReason.valueOf(r[8] as String), r[9] == 1L)
        }
        val reporters = (m["rep"] as Map<*, *>? ?: emptyMap<Any?, Any?>()).entries.associate { (k, v) ->
            reporterKey(k) to (v as List<*>).map { id -> (id as String).also { require(it.length in 1..64) { "operator id" } } }.toSet()
        }
        return LedgerState(
            pending = pending, reporters = reporters, held = held,
            knownReceive = long("kr").also { require(it >= -1) }, knownChange = long("kc").also { require(it >= -1) },
            cursor = long("cursor").also { require(it >= 0) }, seenReceive = long("seen").also { require(it >= -1) },
            usedChange = list("uc").map { it as Long }.toSet(), coins = coins, txs = txs,
            completeMillis = m["done"] as Long?, viewedMillis = long("viewed"), secret = secret,
            restorePending = m["rp"] == 1L,
        )
    }

    private fun reporterKey(k: Any?): String {
        val s = k as String
        val colon = s.indexOf(':')
        if (colon < 0) return hash(s)
        require(s.substring(colon + 1).let { it.isNotEmpty() && it.length <= 9 && it.all { c -> c in '0'..'9' } }) { "vout" }
        return hash(s.substring(0, colon)) + s.substring(colon)
    }

    private fun hash(v: Any?): String {
        val s = v as String
        require(s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' }) { "txid" }
        return s
    }

    companion object {
        const val DIR = "scan"
        const val VERSION = 1
        const val HEADER = "simplysats-scan-v1"
        /** What fits the largest sealed record, with its header and the hash line. */
        const val MAX_CHARS = DeviceSeal.SCAN_LARGEST - 256
        private const val MAX_VALUES = 4_000_000
    }
}
