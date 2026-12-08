// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.bridge

import io.github.rexstarbsv.simplysats.core.Endpoint

/**
 * The address of the user's own relay bridge: https on a public host name, or http or https on a v3 `.onion`
 * address. Everything else is refused with its reason (the rules are [Endpoint.parse]'s: no address literal, no
 * local name, no user name, query or fragment).
 */
object BridgeUrl {

    enum class Problem { EMPTY, NO_SCHEME, WRONG_SCHEME, PLAIN_HTTP, NOT_A_PUBLIC_HOST, BAD_ONION, EXTRAS, OTHER, STORAGE_BUSY }

    sealed interface Result {
        data class Ok(val endpoint: Endpoint) : Result
        data class Refused(val problem: Problem) : Result
    }

    fun parse(text: String): Result {
        if (text.isBlank()) return Result.Refused(Problem.EMPTY)
        return try {
            Result.Ok(Endpoint.parse(text))
        } catch (e: Endpoint.EndpointError) {
            val m = e.message.orEmpty()
            Result.Refused(when {
                m.startsWith("the address has no scheme") -> Problem.NO_SCHEME
                m.startsWith("only https") -> Problem.WRONG_SCHEME
                m.startsWith("plain http") -> Problem.PLAIN_HTTP
                m.startsWith("not a v3 onion") -> Problem.BAD_ONION
                m.startsWith("this machine") || m.startsWith("a clearnet backend is named") || m.startsWith("not a host on the network") ->
                    Problem.NOT_A_PUBLIC_HOST
                m.startsWith("the address carries") -> Problem.EXTRAS
                else -> Problem.OTHER
            })
        }
    }
}
