// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.electrum.Endpoint
import io.github.rexstarbsv.simplysats.core.electrum.EngineConfig
import io.github.rexstarbsv.simplysats.core.electrum.LookupEngine
import io.github.rexstarbsv.simplysats.core.electrum.Operator
import io.github.rexstarbsv.simplysats.core.electrum.Spreader
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The scan against a real regtest node and an ElectrumX-protocol server in front of it, run by hand (see docs/reference/maintaining.md,
 * "Regtest tests"). A deposit goes Reported, then Proven after a block, then Reported after the block is invalidated, then Proven again
 * after re-mining. Skipped, not failed, when the variables are absent ([RegtestRig] names them).
 */
@Category(RegtestNode::class)
class RegtestTest {

    private val node = RegtestRig()

    @Before
    fun onlyWithARegtestNode() {
        assumeTrue("set SIMPLYSATS_REGTEST (host:port of an ElectrumX endpoint on a regtest node) to run this", !node.endpointVar.isNullOrBlank())
        assumeTrue("set SIMPLYSATS_REGTEST_RPC (the node's JSON-RPC URL with credentials) to run this", !node.rpcVar.isNullOrBlank())
    }

    @Test
    fun `a deposit goes reported, proven after a block, reported after the block is invalidated, proven again after re-mining`() {
        val account = Bip32.fromSeed(ByteArray(32) { (it * 7 + 9).toByte() })
            .derivePath(listOf(44 + Bip32.HARDENED, Bip32.HARDENED, Bip32.HARDENED))
        val address = Address.p2pkh(account.child(0).child(0).pubKey, Address.P2PKH_TESTNET)
        val operator = Operator("regtest", listOf(Endpoint(node.host, node.port, false)))
        val files = MemoryFiles()
        val service = HeaderService(Chain.REGTEST, files, { listOf(node.headers) }, { Chain.REGTEST.startStore() }, { null })
        val ledger = WalletLedger("regtest", account.xpub(), Chain.REGTEST, LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), service, { secret, version ->
            LookupEngine(node.direct, Spreader(listOf(operator), secret), EngineConfig(jitterMinMs = 0, jitterMaxMs = 0, withUnspent = false),
                System::currentTimeMillis, { Thread.sleep(it) }, java.security.SecureRandom(), null, version)
        })

        // The node needs spendable coins: mature some if its wallet is empty.
        if ((node.rpc("getbalance") as Number).toDouble() < 1.0) node.mine(101)
        node.waitFor("the server to catch up with the node") { service.sync(System.currentTimeMillis() / 1000) is io.github.rexstarbsv.simplysats.core.ledger.SyncOutcome.Synced }

        val txid = node.rpc("sendtoaddress", address, 0.5) as String

        fun coin() = ledger.refresh().also { assertEquals(Notice.NONE, it.notice, "notice") }.state.coins.firstOrNull { it.txid == txid }

        // 1. In the mempool: reported, never proven.
        node.waitFor("the deposit to show as reported") { coin()?.state == CoinState.REPORTED }
        assertEquals(0L, ledger.snapshot().proven)
        assertEquals(50_000_000L, ledger.snapshot().reported)

        // 2. After a block: proven, because its branch folds to the header this app holds.
        val mined = node.mine(1).single()
        node.waitFor("the deposit to be proven") { coin()?.state == CoinState.PROVEN }
        assertEquals(50_000_000L, ledger.snapshot().proven)
        assertEquals(0L, ledger.snapshot().reported)

        // 3. The block is invalidated: the deposit is back in the mempool, and the app says reported again.
        node.rpc("invalidateblock", mined)
        node.waitFor("the deposit to go back to reported") { coin()?.state == CoinState.REPORTED }
        assertEquals(0L, ledger.snapshot().proven)

        // 4. Re-mined (two blocks, so the new branch carries more work than the old): proven again, on the new chain.
        val blocks = node.mine(2)
        assertTrue(mined !in blocks)
        node.waitFor("the deposit to be proven again") { coin()?.state == CoinState.PROVEN }
        assertEquals(50_000_000L, ledger.snapshot().proven)
        assertTrue(service.start().let { it is io.github.rexstarbsv.simplysats.core.ledger.HeaderStart.Ready })
    }
}
