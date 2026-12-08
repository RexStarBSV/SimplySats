// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.electrum

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Hex
import java.security.MessageDigest

/** The ElectrumX index key of a locking script: SHA-256 of the script, bytes reversed, as lowercase hex. */
object Scripthash {
    fun ofScript(script: ByteArray): String =
        Hex.encode(MessageDigest.getInstance("SHA-256").digest(script).reversedArray())

    /** For a P2PKH address on [version]; refuses anything that is not one. */
    fun ofAddress(address: String, version: Int = Address.P2PKH_MAINNET): String {
        val script = Address.scriptForP2pkhAddress(address, version)
            ?: throw IllegalArgumentException("not a P2PKH address for this network")
        return ofScript(script)
    }
}
