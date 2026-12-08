// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.tor

/** Why the bundled Tor is not usable, in the terms the person can act on. */
enum class TorProblem {
    /** The phone has no network that reaches the Internet: Wi-Fi and mobile data are off, or flight mode is on. */
    NO_NETWORK,

    /** There is a network and Tor still could not connect: it is probably blocked there. */
    BLOCKED,

    /** Any other failure; the screens use their general words. */
    OTHER,
}

/** The phone's active network: whether it can carry Internet traffic at all (not whether it works). */
class ActiveLink(val hasInternet: Boolean)

/** What the phone says about its active network: null when there is none. Throws when it cannot be asked. */
fun interface ConnectivitySource {
    fun active(): ActiveLink?
}

/** Whether the phone has a usable network, read before Tor starts and again when it fails. */
class NetworkPresence(private val source: ConnectivitySource) {
    /** False only when the phone says it has no usable network. A phone that cannot be asked is taken to have one. */
    fun present(): Boolean {
        val link = try { source.active() } catch (e: RuntimeException) { return true }
        return link != null && link.hasInternet
    }

    companion object {
        /** For a service made without the phone's connectivity (tests, the debug proxy). */
        val ASSUMED = NetworkPresence { ActiveLink(true) }
    }
}
