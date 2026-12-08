// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

/**
 * The networks the sync layer follows, and the checkpoint each one starts from.
 *
 * MAINNET: the 148 headers ending at block 976,000, shipped in the app
 * (`checkpoints/mainnet-975853.bin`). 147 headers of history, so the difficulty of the first
 * new header can already be checked.
 *
 * TESTNET: one pinned checkpoint, block 1,530,084, alone (no difficulty rule on testnet,
 * see [Difficulty]).
 *
 * REGTEST: the regtest genesis block, which every regtest chain shares; a regtest chain is otherwise
 * made fresh by whoever runs the node, so nothing later can be pinned.
 *
 * Below the pack, MAINNET ships a ladder (`checkpoints/mainnet-ladder.bin`): the hash of every 1,000th
 * header from the genesis block to 975,000, the last one below the pack. [OlderHeaders] fetches the headers between two rungs when a
 * proof needs one. TESTNET and REGTEST have none.
 */
enum class Chain(val addressVersion: Int) {
    MAINNET(Address.P2PKH_MAINNET),
    TESTNET(Address.P2PKH_TESTNET),
    REGTEST(Address.P2PKH_TESTNET);

    /** The hashes of every 1,000th header below the pack, from the genesis block, or null where none ships. */
    fun ladder(): List<ByteArray>? = when (this) {
        MAINNET -> Checkpoints.ladder("/checkpoints/mainnet-ladder.bin")
        TESTNET, REGTEST -> null
    }

    /** A store holding this network's checkpoint pack, with its difficulty rule. */
    fun startStore(): HeaderStore = when (this) {
        MAINNET -> HeaderStore(Checkpoints.MAINNET_BASE_HEIGHT, Checkpoints.pack("/checkpoints/mainnet-975853.bin"), Difficulty.mainnet)
        TESTNET -> HeaderStore(1_530_084, listOf(BlockHeader.fromHex(Checkpoints.TESTNET_1530084)))
        REGTEST -> HeaderStore(0, listOf(BlockHeader.fromHex(Checkpoints.REGTEST_GENESIS)), Difficulty.regtest)
    }
}

object Checkpoints {

    /** The height of the first header of the shipped mainnet pack (`checkpoints/mainnet-975853.bin`). */
    const val MAINNET_BASE_HEIGHT = 975_853

    /** Testnet block 1,530,084 (hash 000000000000006b07c5f2623f9a07f0f2bccd562401a8a35f8316c6d0d49dbf). */
    const val TESTNET_1530084 =
        "00000020f248a5cf335bb0964833cb81bae10b2f47cc640f477d44926d000000000000005e737849" +
            "ae351b1d17e0fc3e9032ffd889ad218d561143a883a3664a4e20e0729bc1b3634485021a68ca47cc"

    /** The regtest genesis block (hash 0f9188f13cb7b2c71f2a335e3a4fc328bf5beb436012afca590b1a11466e2206). */
    const val REGTEST_GENESIS =
        "0100000000000000000000000000000000000000000000000000000000000000000000003ba3edfd" +
            "7a7b12b27ac72c3e67768f617fc81bc3888a51323a9fb8aa4b1e5e4adae5494dffff7f2002000000"

    /** The hashes (internal order) in a shipped ladder resource, from the genesis block up. */
    fun ladder(resource: String): List<ByteArray> {
        val bytes = Checkpoints::class.java.getResourceAsStream(resource)?.use { it.readBytes() }
            ?: throw IllegalStateException("header ladder $resource is missing from the build")
        require(bytes.size % 32 == 0 && bytes.isNotEmpty()) { "header ladder $resource is not whole hashes" }
        return (0 until bytes.size / 32).map { bytes.copyOfRange(32 * it, 32 * it + 32) }
    }

    /** The headers in a shipped pack resource, oldest first. */
    fun pack(resource: String): List<BlockHeader> {
        val bytes = Checkpoints::class.java.getResourceAsStream(resource)?.use { it.readBytes() }
            ?: throw IllegalStateException("checkpoint pack $resource is missing from the build")
        require(bytes.size % 80 == 0 && bytes.isNotEmpty()) { "checkpoint pack $resource is not whole headers" }
        return (0 until bytes.size / 80).map { BlockHeader(bytes.copyOfRange(80 * it, 80 * it + 80)) }
    }
}
