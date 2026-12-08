// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.electrum.LookupEngine
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger

/** A generator that gives the same bytes for the same [seed], so the wallet's secret, and with it the order the operators are asked in, is fixed. */
fun seededRandom(seed: Long): java.security.SecureRandom =
    java.security.SecureRandom.getInstance("SHA1PRNG").also { it.setSeed(seed) }

/**
 * A wallet's ledger over a regtest [TestChain] and fake ElectrumX operators ([ChainRig]): the header service either holds the
 * chain's own store (so a block the test mines is held at once) or syncs a store of its own from a feed of the chain's headers
 * ([ownStore]), as the app does. [now] is this phone's clock in milliseconds.
 */
class LedgerRig(
    val chain: TestChain = TestChain(Chain.REGTEST.startStore()),
    val rig: ChainRig = ChainRig(chain),
    val files: MemoryFiles = MemoryFiles(),
    ownStore: Boolean = false,
    val account: Bip32 = Bip32.fromSeed(ByteArray(32) { (it * 11 + 5).toByte() })
        .derivePath(listOf(44 + Bip32.HARDENED, Bip32.HARDENED, Bip32.HARDENED)),
) : AutoCloseable {
    val xpub: String = account.xpub()
    val feed = HeaderFeedFake { chain.store.header(it) }
    var now = 1_900_000_000_000L
    val service = HeaderService(Chain.REGTEST, files, { listOf(feed.headers) }, { if (ownStore) Chain.REGTEST.startStore() else chain.store }, { null })
    val keys = SoftKeys()
    val deviceSeal = io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(keys)
    val store = LedgerStore(files, deviceSeal)

    fun script(chain: Long, index: Long) = TxBuilder.p2pkhScript(account.child(chain).child(index).pubKey)
    fun address(chain: Long, index: Long) = Address.p2pkh(account.child(chain).child(index).pubKey, Address.P2PKH_TESTNET)

    /** The tip of the chain the ledgers hold. */
    fun held(): io.github.rexstarbsv.simplysats.core.send.HeldTip = io.github.rexstarbsv.simplysats.core.send.HeldTip(chain.store.tipHeight, chain.store::header)

    fun engine(): (ByteArray, Int) -> LookupEngine = { secret, version -> rig.engineOver(rig.net, secret, version) }

    /** [random] draws the wallet's secret, which keys how the operators are spread: a test that needs one fixed order passes a seeded one. */
    fun ledger(id: String = "w1", engine: (ByteArray, Int) -> LookupEngine = engine(), service: HeaderService = this.service,
               random: java.security.SecureRandom = java.security.SecureRandom()): WalletLedger =
        WalletLedger(id, xpub, Chain.REGTEST, store, service, engine, { now }, random)

    private var tag = 1_000

    /** A payment of [sats] to receive/change [index], shown to the servers. Mined in the next block when [mine]. */
    fun pay(chainIndex: Long, index: Long, sats: Long, mine: Boolean): Tx {
        val tx = payment(tag++, listOf(script(chainIndex, index) to sats))
        rig.add(tx)
        if (mine) chain.mine(listOf(tx))
        return tx
    }

    override fun close() { rig.close(); feed.close() }
}
