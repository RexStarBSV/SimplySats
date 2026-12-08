// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Endpoint as WalletEndpoint

/**
 * An ElectrumX server the user adds: `host[:port]` or `ssl://host[:port]` (TLS, port 50002 unless given), or
 * `tcp://<v3 onion>[:port]` (port 50001), plus an optional pin of its certificate's key for a self-signed server.
 * Without a pin the platform's trust and the host name decide, as for every other server. There is no
 * trust-on-first-use: a pin is only ever the one the user pasted.
 */
object UserServer {

    /** [DUPLICATE] and [TOO_MANY] are found by the settings that hold the list, not by [parse]; so is [STORAGE_BUSY], when the choices cannot be saved. */
    enum class Problem { NOT_AN_ADDRESS, PLAIN_TCP_NEEDS_ONION, BAD_PIN, PIN_NEEDS_TLS, DUPLICATE, TOO_MANY, STORAGE_BUSY }

    sealed interface Result {
        data class Ok(val endpoint: Endpoint) : Result
        data class Refused(val problem: Problem) : Result
    }

    fun parse(address: String, pin: String = ""): Result {
        val text = address.trim()
        val lower = text.lowercase()
        val (tls, rest) = when {
            lower.startsWith("ssl://") -> true to text.substring(6)
            lower.startsWith("tcp://") -> false to text.substring(6)
            "://" in text -> return Result.Refused(Problem.NOT_AN_ADDRESS)
            else -> true to text
        }
        val withPort = if (Regex(":[0-9]+$").containsMatchIn(rest)) rest else rest + ":" + (if (tls) 50002 else 50001)
        val target = try {
            WalletEndpoint.parse((if (tls) "https://" else "http://") + withPort)
        } catch (e: WalletEndpoint.EndpointError) {
            return Result.Refused(if (!tls && !withPort.substringBefore(':').endsWith(".onion")) Problem.PLAIN_TCP_NEEDS_ONION else Problem.NOT_AN_ADDRESS)
        }
        if (target.basePath.isNotEmpty()) return Result.Refused(Problem.NOT_AN_ADDRESS)
        val pins = if (pin.isBlank()) emptyList() else {
            if (!tls) return Result.Refused(Problem.PIN_NEEDS_TLS)
            listOf(PinnedTrust.parsePin(pin) ?: return Result.Refused(Problem.BAD_PIN))
        }
        return Result.Ok(Endpoint(target.host, target.port, tls, pins))
    }
}
