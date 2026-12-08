// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import java.security.MessageDigest

/**
 * The Tor isolation group of a stream: `purpose` or `purpose:identity`, the RFC 1929 password the shim
 * reads. A group is one set of circuits shared by its streams, never with another group; the shim keeps a
 * bounded number of groups alive and refuses a new one with reply 0xE0.
 *
 * The identity is a tag, never a key: the first 16 hex of SHA-256("simplysats/tor-group/v1" 0x00 public key text).
 * It names a wallet (its xpub), and only that tag reaches the
 * shim, the SOCKS password or any log.
 */
object TorGroups {
    const val HEADERS = "headers"
    const val BROADCAST = "broadcast"
    /** Address and transaction lookups: the one that reveals which addresses are yours, so it is per wallet. */
    const val LOOKUP = "lookup"
    /** PayMail host requests: one circuit per payment, never shared with a lookup, a broadcast or headers. */
    const val PAYMAIL = "paymail"
    /** The user's own relay bridge: its own group, never shared with lookups, broadcasts, headers or PayMail. */
    const val BRIDGE = "bridge"

    /** The whole set of purposes; the key's purpose is always one of these. */
    val PURPOSES: List<String> = listOf(HEADERS, BROADCAST, LOOKUP, PAYMAIL, BRIDGE)

    private const val LABEL = "simplysats/tor-group/v1"

    /** The non-revealing tag of a wallet named by its public key text. */
    fun tag(publicKeyText: String): String {
        require(publicKeyText.isNotEmpty()) { "no key to tag" }
        val d = MessageDigest.getInstance("SHA-256").digest((LABEL + "\u0000" + publicKeyText).toByteArray(Charsets.UTF_8))
        return d.take(8).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private const val CIRCUIT_LABEL = "simplysats/tor-circuit/v1"

    /**
     * The group of one lookup circuit: [kind] (the traffic kind's name) and the random [token] of a bucket give
     * one 16 hex tag, so every token is a group of its own and two kinds never share one. Only the tag reaches
     * the shim.
     */
    fun circuitKey(kind: String, token: String, purpose: String = LOOKUP): String {
        require(kind.isNotEmpty() && token.length in 16..128) { "not a circuit token" }
        val d = MessageDigest.getInstance("SHA-256").digest((CIRCUIT_LABEL + "\u0000" + kind + "\u0000" + token).toByteArray(Charsets.UTF_8))
        return key(purpose, d.take(8).joinToString("") { "%02x".format(it.toInt() and 0xff) })
    }

    /** The SOCKS password for [purpose] and the optional [identity] tag (empty: the wallet-wide group of that purpose). */
    fun key(purpose: String, identity: String = ""): String {
        require(purpose in PURPOSES) { "unknown purpose" }
        require(identity.isEmpty() || (identity.length == 16 && identity.all { it in '0'..'9' || it in 'a'..'f' })) { "not an identity tag" }
        return if (identity.isEmpty()) purpose else "$purpose:$identity"
    }

    /**
     * The group of [kind] traffic; [identity] matters only where separation does: lookups (per wallet), PayMail, and the
     * headers a proof asks for (a fresh tag for each segment fetched, so no two fetches share a circuit).
     */
    fun forKind(kind: EgressPolicy.TrafficKind, identity: String = ""): String = when (kind) {
        EgressPolicy.TrafficKind.NON_LINKING -> key(HEADERS)
        EgressPolicy.TrafficKind.PROOF_HEADERS -> key(HEADERS, identity)
        EgressPolicy.TrafficKind.BROADCAST -> key(BROADCAST)
        EgressPolicy.TrafficKind.ADDRESS_LINKING -> key(LOOKUP, identity)
        EgressPolicy.TrafficKind.PAYMAIL -> key(PAYMAIL, identity)
        EgressPolicy.TrafficKind.BRIDGE -> key(BRIDGE, identity)
    }

    /** The shim's reply code for a refused new group (pool full). */
    const val REPLY_POOL_FULL = 0xE0

    /** How long a group that was refused is not asked for again (the shim frees idle groups after 10 minutes). */
    const val POOL_FULL_BACKOFF_MS = 30_000L

    private val refusedUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Clock for the backoff; tests replace it. */
    @Volatile var nowMs: () -> Long = { System.currentTimeMillis() }

    /** Remember that the shim refused [key]: it is not asked again for [POOL_FULL_BACKOFF_MS] (no retry loop). */
    fun noteRefused(key: String) { refusedUntil[key] = nowMs() + POOL_FULL_BACKOFF_MS }

    /** Whether [key] was refused a moment ago and must fail at once without a connection to the shim. */
    fun inBackoff(key: String): Boolean {
        val until = refusedUntil[key] ?: return false
        if (nowMs() >= until) { refusedUntil.remove(key, until); return false }
        return true
    }

    /** Forget every backoff (tests; a Tor restart). */
    fun clearBackoff() { refusedUntil.clear() }
}
