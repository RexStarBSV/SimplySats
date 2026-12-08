// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Hex
import java.security.SecureRandom
import java.util.Random
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** One party that runs servers. All of its endpoints are one operator: they see the same share. */
class Operator(val id: String, val endpoints: List<Endpoint>, val builtIn: Boolean = false) {
    init {
        require(id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }) { "bad operator id" }
        require(endpoints.isNotEmpty()) { "an operator needs an endpoint" }
    }
}

object BuiltInOperators {
    /**
     * Public ElectrumX-protocol servers for BSV mainnet, grouped by who runs them, checked live over Tor (docs/reference/maintaining.md,
     * "Built-in servers"). A server is listed with a certificate that verifies, or with the pin of the key of its
     * self-signed certificate. None has a published onion address.
     */
    /**
     * The domains each built-in operator runs servers under, a name and every name below it. A server the user adds at one of
     * these counts as that operator, whatever its port: the same party sees what it is asked.
     */
    val domains: Map<String, List<String>> = mapOf(
        "gorillapool" to listOf("gorillapool.io"),
        "satoshi-io" to listOf("satoshi.io", "electrumr.sv", "api.sv", "electrum.server.sv", "electrumx.stn.sv"),
    )

    val mainnet: List<Operator> = listOf(
        Operator("gorillapool", listOf(Endpoint("electrumx.gorillapool.io", 50002)), builtIn = true),
        Operator(
            "satoshi-io",
            // api.sv is satoshi.io's too: its certificates were issued by Satoshi.io (O=iHost Limited, OU=SATOSHI.IO), so it is
            // the same operator, reached with pinned keys because its certificates are self-signed
            listOf("sv.satoshi.io", "sv2.satoshi.io", "sv3.satoshi.io", "sv.electrumr.sv", "sv2.electrumr.sv").map { Endpoint(it, 50002) } + listOf(
                Endpoint("electrum.api.sv", 50002, pins = listOf("70ded2ee13d587e7a371d02a85c56451987155db3f312cb827c1b09f93f2d77b")),
                Endpoint("neptune.api.sv", 50002, pins = listOf("397ab30438dc76e05a493ae909256cf83739fa7dfa0541e26797170c39ae025e")),
            ),
            builtIn = true,
        ),
    )
}

enum class Purpose(val traffic: Traffic) {
    /** One operator per address. */
    ROUTINE(Traffic.LOOKUP),

    /** Two operators per address. */
    RESTORE(Traffic.RESTORE),

    /** The second operator only, for coins about to be spent. */
    PRE_SPEND(Traffic.PRE_SPEND),

    /** The second operator only, for the whole wallet on request. */
    SECOND_SOURCE(Traffic.SECOND_SOURCE),

    /** Every operator, for a paper key: the answer says how many sources read it. Circuits of the sweep kind. */
    SWEEP_KEY(Traffic.SWEEP),

    /** Two operators per address, for the keys of an old wallet; circuits of the sweep kind. */
    SWEEP_IMPORT(Traffic.SWEEP);

    /** The purposes that need a second operator to exist at all. */
    val needsTwo: Boolean get() = this == RESTORE || this == PRE_SPEND || this == SECOND_SOURCE
}

class SpreadConfig(
    val maxBuckets: Int = 4,
    val maxAddressesPerOperatorPerPass: Int = 200,
    val minGapMs: Long = 400,
    val maxGapMs: Long = 4_000,
) {
    init {
        require(maxBuckets >= 1 && maxAddressesPerOperatorPerPass >= 1)
        require(minGapMs in 0..maxGapMs)
    }
}

/** [gapMs] is the random wait before this bucket, counted from the end of the one before it (from the round's start for the first). */
class Batch(val operator: Operator, val circuit: Circuit, val addresses: List<String>, val gapMs: Long)

class Deferral(val address: String, val operatorId: String)

class Plan(val purpose: Purpose, val batches: List<Batch>, val deferred: List<Deferral>)

class NotEnoughOperators : IllegalStateException("a second operator is needed")

/**
 * Decides which operator is asked about which address. Assignment is highest random weight over HMAC-SHA256 keyed
 * by a wallet-held secret: stable for the same operators, near even, unpredictable without the secret, and when an
 * operator is added or removed only the addresses that rank it first move. An operator is only ever given its own
 * addresses, and never anything but scripthashes (the engine builds those). The spreader never sees the xpub.
 */
class Spreader(
    private val operatorsOf: () -> List<Operator>,
    secret: ByteArray,
    val config: SpreadConfig = SpreadConfig(),
    private val random: Random = SecureRandom(),
    /** 1 lets a restore ask the one operator there is; 2 (the default) needs two. Read at every plan. */
    private val minSources: () -> Int = { 2 },
) {
    constructor(
        operators: List<Operator>, secret: ByteArray, config: SpreadConfig = SpreadConfig(), random: Random = SecureRandom(),
    ) : this({ operators }, secret, config, random)

    /** The operators in use now: read again at every use, so a change in the settings takes effect at once. */
    val operators: List<Operator> get() = operatorsOf()

    private val assignKey: SecretKeySpec
    private val bucketKey: SecretKeySpec

    init {
        require(operators.isNotEmpty()) { "no operators" }
        require(operators.map { it.id }.toSet().size == operators.size) { "duplicate operator id" }
        require(secret.size >= 16) { "the wallet secret is too short" }
        assignKey = SecretKeySpec(derive(secret, "simplysats-spread-v1/assign"), "HmacSHA256")
        bucketKey = SecretKeySpec(derive(secret, "simplysats-spread-v1/bucket"), "HmacSHA256")
    }

    /** Operators in order of preference for [address]. The first is its routine operator, the second its other source. */
    fun ranked(address: String): List<Operator> = rankedIn(operators, address)

    private fun rankedIn(ops: List<Operator>, address: String): List<Operator> {
        require(ops.map { it.id }.toSet().size == ops.size) { "duplicate operator id" }
        val scored = ops.map { it to score(assignKey, it.id + "\u0000" + address) }
        return scored.sortedWith { a, b ->
            val c = java.lang.Long.compareUnsigned(b.second, a.second)
            if (c != 0) c else a.first.id.compareTo(b.first.id)
        }.map { it.first }
    }

    fun primary(address: String): Operator = ranked(address)[0]

    /**
     * [rank] picks which other operator a [Purpose.PRE_SPEND] or [Purpose.SECOND_SOURCE] round asks: 1 is the second ranked.
     * [avoid] names, for an address, the operators that reported its coins: they are never the one asked, whatever the
     * ranking is now, and an address with none named gets no checker at all (the reporter is unknown, nothing is guessed). When the named operators cover every operator in use, the plain rule applies: two operators already agreed on the history.
     * Without [avoid] the plain rule applies: [rank] 1 is the second ranked.
     */
    fun plan(addresses: List<String>, purpose: Purpose, rank: Int = 1, avoid: ((String) -> Set<String>)? = null): Plan {
        val ops = operators
        if (ops.isEmpty()) throw NotEnoughOperators()
        val relaxed = purpose == Purpose.RESTORE && minSources() == 1
        if (purpose.needsTwo && ops.size < 2 && !relaxed) throw NotEnoughOperators()
        if ((purpose == Purpose.PRE_SPEND || purpose == Purpose.SECOND_SOURCE) && rank !in 1 until ops.size) throw NotEnoughOperators()
        val byOperator = LinkedHashMap<String, MutableList<String>>()
        val deferred = ArrayList<Deferral>()
        for (a in addresses.distinct()) {
            val r = rankedIn(ops, a)
            val targets = when (purpose) {
                Purpose.ROUTINE -> listOf(r[0])
                Purpose.RESTORE -> r.take(2)
                Purpose.PRE_SPEND, Purpose.SECOND_SOURCE -> {
                    if (avoid == null) listOf(r[rank])
                    else {
                        val reporters = avoid(a)
                        if (reporters.isEmpty()) emptyList()
                        else if (r.all { it.id in reporters }) listOf(r[rank])
                        else listOfNotNull(r.filter { it.id !in reporters }.getOrNull(rank - 1))
                    }
                }
                Purpose.SWEEP_KEY -> r
                Purpose.SWEEP_IMPORT -> r.take(2)
            }
            for (op in targets) {
                val list = byOperator.getOrPut(op.id) { ArrayList() }
                if (list.size >= config.maxAddressesPerOperatorPerPass) deferred += Deferral(a, op.id) else list += a
            }
        }
        val groups = ArrayList<Triple<Operator, Circuit, List<String>>>()
        for ((id, list) in byOperator) {
            val op = ops.first { it.id == id }
            val count = config.maxBuckets
            val buckets = List(count) { ArrayList<String>() }
            for (a in list) {
                val h = score(bucketKey, id + "\u0000" + a)
                buckets[java.lang.Long.remainderUnsigned(h, count.toLong()).toInt()] += a
            }
            for (b in buckets) {
                if (b.isEmpty()) continue
                b.shuffle(random)
                groups += Triple(op, Circuit(purpose.traffic, token()), b)
            }
        }
        groups.shuffle(random)
        val batches = groups.map { (op, circuit, list) ->
            val gap = config.minGapMs + (if (config.maxGapMs > config.minGapMs) nextLong(config.maxGapMs - config.minGapMs + 1) else 0L)
            Batch(op, circuit, list, gap)
        }
        return Plan(purpose, batches, deferred)
    }

    private fun token(): String = Hex.encode(ByteArray(16).also { random.nextBytes(it) })

    private fun nextLong(bound: Long): Long = (random.nextLong() and Long.MAX_VALUE) % bound

    private fun score(key: SecretKeySpec, data: String): Long {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key)
        val out = mac.doFinal(data.toByteArray(Charsets.UTF_8))
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (out[i].toLong() and 0xff)
        return v
    }

    private companion object {
        fun derive(secret: ByteArray, label: String): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret, "HmacSHA256"))
            return mac.doFinal(label.toByteArray(Charsets.UTF_8))
        }
    }
}
