// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * The egress ladder as a pure decision: for one endpoint and one kind of traffic, the tier it may go
 * over, or why it may not go at all. This is the privacy posture in code. [Transport] asks it for
 * every request: a caller names what it sends and where, never the tier.
 *
 * The invariant that matters most: **nothing leaves the device without Tor unless the user switched that on.**
 * Address lookups go over Tor to a clearnet ElectrumX server by default (the server sees a Tor exit, not
 * the phone), or to an onion; with Tor down they are BLOCKED, unless the user has switched on the
 * no-Tor option in Network settings. Headers are public and identical for everyone, so they go Tor-first;
 * a clearnet fallback while Tor is DOWN is the user's explicit opt-in (OFF by default), because the
 * connection itself reveals the device's IP to the header host even though the bytes say nothing.
 */
object EgressPolicy {

    /** What the traffic would reveal: the axis the whole ladder turns on. */
    enum class TrafficKind {
        /** Watch-only queries: they reveal which addresses are yours. Always over Tor; without Tor only with the opt-in. */
        ADDRESS_LINKING,

        /**
         * A signed transaction being sent. It is public once it is; what sending it reveals is who
         * sent it. So Tor to your own onion, else Tor to a public broadcast service, else the guarded
         * opt-in.
         */
        BROADCAST,

        /**
         * Older headers fetched to check a proof: public, but which ranges are asked for hints at which
         * blocks hold the wallet's coins. So, as a broadcast: over Tor, and over clearnet only with the
         * opt-in.
         */
        PROOF_HEADERS,

        /** Headers: public, identical for everyone. Tor first; a clearnet fallback (Tor down) is opt-in. */
        NON_LINKING,

        /**
         * A PayMail host's discovery, destination and receive requests. They name the payee and the amount, so they go
         * over Tor on a credential of their own. A host that refuses Tor can be asked directly for one payment, only
         * after the user was told the host will see the phone's address ([Config.directOnce]).
         */
        PAYMAIL,

        /**
         * The user's own relay bridge: a transaction it is handed, and the headers it serves. A clearnet bridge goes
         * over Tor, and without Tor only with the no-Tor switch; an onion bridge only over Tor. Its credential is its own.
         */
        BRIDGE,
    }

    /** The ladder, best first. */
    enum class Tier {
        TOR_OWN_ONION,        // (a) Tor to your own node's onion
        TOR_MANIFEST_ONION,   // (b) Tor to a public onion that is not your own
        TOR_CLEARNET,         // (c) Tor to a clearnet endpoint
        DIRECT_CLEARNET,      // (d) direct clearnet: headers at your discretion, else the guarded opt-in
    }

    data class Config(
        val torReady: Boolean,                        // the bundled Tor is up
        val allowClearnetHeaders: Boolean = false,    // OPT-IN: headers over clearnet when Tor is down
        val allowClearnetLinking: Boolean = false,    // GUARDED opt-in: linking traffic over clearnet
        val directOnce: Boolean = false,              // ONE payment's PayMail requests go direct, even with Tor up (the user said so for it)
    )

    sealed interface Decision {
        data class Use(val tier: Tier) : Decision
        data class Blocked(val reason: String) : Decision
    }

    /**
     * The tier [kind] traffic may take to [endpoint] under [cfg]; [own] says an onion is your own
     * node's (else a public one). Never silently downgrades:
     *  - an onion only over Tor, and with Tor down nothing at all;
     *  - this machine (a development build's regtest rig) directly; it never leaves the device;
     *  - a clearnet host: headers over Tor, else directly if allowed; a broadcast, headers asked
     *    for a proof, and address queries over Tor, else only with the opt-in.
     */
    fun tierFor(kind: TrafficKind, endpoint: Endpoint, own: Boolean, cfg: Config): Decision = when {
        endpoint.isOnion ->
            if (cfg.torReady) Decision.Use(if (own) Tier.TOR_OWN_ONION else Tier.TOR_MANIFEST_ONION)
            else Decision.Blocked("Tor is not running, and an onion is reached only through it")
        endpoint.isLoopback -> Decision.Use(Tier.DIRECT_CLEARNET)
        else -> when (kind) {
            TrafficKind.NON_LINKING -> when {
                cfg.torReady -> Decision.Use(Tier.TOR_CLEARNET)
                cfg.allowClearnetHeaders -> Decision.Use(Tier.DIRECT_CLEARNET)
                else -> Decision.Blocked("no header source reachable (no Tor, clearnet disabled)")
            }
            TrafficKind.BROADCAST -> when {
                cfg.torReady -> Decision.Use(Tier.TOR_CLEARNET)
                cfg.allowClearnetLinking -> Decision.Use(Tier.DIRECT_CLEARNET)
                else -> Decision.Blocked("Tor is not running, so the transaction is not sent; " +
                    "it is sent in the clear only if you allow that")
            }
            TrafficKind.PROOF_HEADERS -> when {
                cfg.torReady -> Decision.Use(Tier.TOR_CLEARNET)
                cfg.allowClearnetLinking -> Decision.Use(Tier.DIRECT_CLEARNET)
                else -> Decision.Blocked("Tor is not running, so older headers are not fetched; " +
                    "they are fetched in the clear only if you allow that")
            }
            TrafficKind.PAYMAIL -> when {
                cfg.directOnce -> Decision.Use(Tier.DIRECT_CLEARNET)
                cfg.torReady -> Decision.Use(Tier.TOR_CLEARNET)
                cfg.allowClearnetLinking -> Decision.Use(Tier.DIRECT_CLEARNET)
                else -> Decision.Blocked("Tor is not running, so the PayMail host is not asked; " +
                    "it is asked without Tor only if you allow that")
            }
            TrafficKind.BRIDGE -> when {
                cfg.torReady -> Decision.Use(Tier.TOR_CLEARNET)
                cfg.allowClearnetLinking -> Decision.Use(Tier.DIRECT_CLEARNET)
                else -> Decision.Blocked("Tor is not running, so the relay bridge is not asked; " +
                    "it is asked without Tor only if you allow that")
            }
            TrafficKind.ADDRESS_LINKING -> when {
                cfg.torReady -> Decision.Use(Tier.TOR_CLEARNET)
                cfg.allowClearnetLinking -> Decision.Use(Tier.DIRECT_CLEARNET)
                else -> Decision.Blocked("Tor is not running, so addresses are not looked up; " +
                    "they are looked up without Tor only if you switch that on in Network settings")
            }
        }
    }

    /** True for the Tor-carried tiers: the transport must have the bundled Tor up for these. */
    fun isTor(tier: Tier): Boolean =
        tier == Tier.TOR_OWN_ONION || tier == Tier.TOR_MANIFEST_ONION || tier == Tier.TOR_CLEARNET

    /** True if this tier touches clearnet directly (no Tor): the UI shows a distinct warning. */
    fun isDirectClearnet(tier: Tier): Boolean = tier == Tier.DIRECT_CLEARNET
}
