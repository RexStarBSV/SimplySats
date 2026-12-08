// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.HeaderStore
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.net.Offline
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.SecureRandom

/** Why a user's server did not pass the test. */
enum class ServerWhy {
    OFFLINE, NO_ROUTE, UNREACHABLE, TIMEOUT, PIN_MISMATCH, NOT_ELECTRUM, NO_CHAIN, TIP_MISMATCH, BEHIND, HISTORY_FAILED,
}

sealed interface ServerCheckResult {
    /** [height] is the server's tip, held against the chain; [historyLines] what it said of the fixed address. */
    data class Passed(val height: Int, val historyLines: Int) : ServerCheckResult
    data class Failed(val why: ServerWhy) : ServerCheckResult
}

/**
 * The Test button of "Your own servers": one connection on a circuit of its own, `server.version`, the server's tip
 * header held against the chain the phone holds, and one history lookup of a fixed public address (the first address
 * of all, so it carries no wallet data). Nothing from the wallet is asked and nothing is saved.
 */
class ServerCheck(
    private val transport: ElectrumTransport,
    /** The header store the phone holds, or null when none could be started. */
    private val chain: () -> HeaderStore?,
    private val limits: ElectrumClient.Limits = ElectrumClient.Limits(),
    private val random: SecureRandom = SecureRandom(),
) {
    fun test(endpoint: Endpoint): ServerCheckResult {
        val circuit = Circuit(Traffic.LOOKUP, Hex.encode(ByteArray(16).also { random.nextBytes(it) }))
        val conn = try {
            transport.open(endpoint, circuit)
        } catch (x: Offline) {
            return fail(ServerWhy.OFFLINE)
        } catch (x: Transport.EgressBlocked) {
            return fail(ServerWhy.NO_ROUTE)
        } catch (x: Transport.PinMismatch) {
            return fail(ServerWhy.PIN_MISMATCH)
        } catch (x: IOException) {
            return fail(if (x is SocketTimeoutException) ServerWhy.TIMEOUT else ServerWhy.UNREACHABLE)
        }
        try {
            val client = ElectrumClient(conn, limits)
            val tip = try {
                client.serverVersion()
                client.tip()
            } catch (x: ProtocolViolation) {
                return fail(ServerWhy.NOT_ELECTRUM)
            } catch (x: ServerRefused) {
                return fail(ServerWhy.NOT_ELECTRUM)
            } catch (x: IOException) {
                return fail(ServerWhy.UNREACHABLE)
            }
            val store = chain() ?: return fail(ServerWhy.NO_CHAIN)
            val held = store.tipHeight
            val ours = try {
                when {
                    tip.height == held -> tip.header
                    tip.height > held -> client.blockHeader(held)
                    held - tip.height > MAX_BEHIND -> return fail(ServerWhy.BEHIND)
                    else -> tip.header
                }
            } catch (x: IOException) {
                return fail(ServerWhy.NOT_ELECTRUM)
            }
            val at = if (tip.height > held) held else tip.height
            val mine = store.header(at) ?: return fail(ServerWhy.NO_CHAIN)
            if (!mine.raw.contentEquals(ours)) return fail(ServerWhy.TIP_MISMATCH)
            val script = Address.scriptForP2pkhAddress(TEST_ADDRESS, Address.P2PKH_MAINNET) ?: return fail(ServerWhy.HISTORY_FAILED)
            val lines = try {
                client.history(Scripthash.ofScript(script)).size
            } catch (x: IOException) {
                return fail(ServerWhy.HISTORY_FAILED)
            }
            return ServerCheckResult.Passed(tip.height, lines)
        } finally {
            try { conn.close() } catch (_: IOException) {}
        }
    }

    private fun fail(why: ServerWhy) = ServerCheckResult.Failed(why)

    companion object {
        /** The address of the first block's coinbase: public, and not any wallet's. */
        const val TEST_ADDRESS = "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa"
        const val MAX_BEHIND = 6
    }
}
