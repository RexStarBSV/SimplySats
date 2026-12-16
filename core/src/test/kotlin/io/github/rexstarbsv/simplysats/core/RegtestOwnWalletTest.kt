// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.electrum.Endpoint
import io.github.rexstarbsv.simplysats.core.electrum.EngineConfig
import io.github.rexstarbsv.simplysats.core.electrum.LookupEngine
import io.github.rexstarbsv.simplysats.core.electrum.Operator
import io.github.rexstarbsv.simplysats.core.electrum.Spreader
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.LedgerSnapshot
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.Notice
import io.github.rexstarbsv.simplysats.core.ledger.SyncOutcome
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.WalletInfo
import io.github.rexstarbsv.simplysats.core.send.AccountOpener
import io.github.rexstarbsv.simplysats.core.send.SelectionSecrets
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import io.github.rexstarbsv.simplysats.core.vault.VaultOutcome
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Moving coins from one wallet of this app to another, against a real regtest node and a real
 * ElectrumX-protocol server, with no stubs.
 *
 * The picker's whole claim is that the address it fills in is one the OTHER wallet will actually see
 * the money at. Nothing short of a real node proves that: a unit test can assert the app derived some
 * address, and still be describing an address nobody will ever find a coin at. Stubs have hidden a
 * shipped bug in this codebase before, which is why money paths are tested this way.
 *
 * Skipped, not failed, when `SIMPLYSATS_REGTEST` and `SIMPLYSATS_REGTEST_RPC` are not set.
 */
@Category(RegtestNode::class)
class RegtestOwnWalletTest {

    private val node = RegtestRig()

    @Before
    fun onlyWithARegtestNode() {
        assumeTrue("set SIMPLYSATS_REGTEST (host:port of an ElectrumX endpoint on a regtest node) to run this", !node.endpointVar.isNullOrBlank())
        assumeTrue("set SIMPLYSATS_REGTEST_RPC (the node's JSON-RPC URL with credentials) to run this", !node.rpcVar.isNullOrBlank())
    }

    private val operators get() = listOf("a", "b").map { Operator("regtest-$it", listOf(Endpoint(node.host, node.port, false))) }

    private fun engine(): (ByteArray, Int) -> LookupEngine = { secret, version ->
        LookupEngine(node.direct, Spreader(operators, secret), EngineConfig(jitterMinMs = 0, jitterMaxMs = 0, withUnspent = false),
            System::currentTimeMillis, { Thread.sleep(it) }, java.security.SecureRandom(), null, version)
    }

    private fun serviceOver(files: MemoryFiles) =
        HeaderService(Chain.REGTEST, files, { listOf(node.headers) }, { Chain.REGTEST.startStore() }, { null })

    private fun ledgerOf(name: String, account: Bip32, service: HeaderService, files: MemoryFiles) =
        WalletLedger(name, account.xpub(), Chain.REGTEST, LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), service, engine())

    @Test
    fun `a transfer to another wallet of this app arrives, at the address the picker would offer`() {
        // Two wallets, as a person would have: one to send from, one to send to.
        val fromWords = Keygen.newMnemonic(12)
        val toWords = Keygen.newMnemonic(12)
        val from = Keygen.account(fromWords)
        val to = Keygen.account(toWords)

        val fromFiles = MemoryFiles()
        val toFiles = MemoryFiles()
        val fromService = serviceOver(fromFiles)
        val toService = serviceOver(toFiles)
        val fromLedger = ledgerOf("from", from, fromService, fromFiles)
        val toLedger = ledgerOf("to", to, toService, toFiles)

        if ((node.rpc("getbalance") as Number).toDouble() < 2.0) node.mine(101)
        node.waitFor("the server to catch up with the node") { fromService.sync(System.currentTimeMillis() / 1000) is SyncOutcome.Synced }
        node.waitFor("the server to catch up for the destination") { toService.sync(System.currentTimeMillis() / 1000) is SyncOutcome.Synced }

        // Fund the sending wallet.
        node.rpc("sendtoaddress", Address.p2pkh(from.child(0).child(0).pubKey, Address.P2PKH_TESTNET), 1.0)
        node.mine(1)
        fun fromSnap(): LedgerSnapshot = fromLedger.refresh().also { assertEquals(Notice.NONE, it.notice, "notice") }
        node.waitFor("the deposit to be proven") { fromSnap().proven == 100_000_000L }

        // The destination has never been paid, so the address the picker offers is its first receive
        // address: the same one WalletLedger.address derives, which is what Home shows and what
        // Services.addresses.receiveAddress returns.
        val toSnapBefore = toLedger.refresh()
        assertEquals(0L, toSnapBefore.proven, "the destination starts empty")
        val destination = toLedger.address(0L, toSnapBefore.receive.index)
        assertEquals(
            Address.p2pkh(to.child(0).child(toSnapBefore.receive.index).pubKey, Address.P2PKH_TESTNET), destination,
            "the picker's address must be the destination wallet's own next receive address",
        )

        val info = WalletInfo("from", "From", ColdLevel.ONE, TestnetSeals.wallet(from.pubKey), false, true, 12, false)
        val opener = object : AccountOpener {
            override fun <T> open(walletId: String, secret: String, passphrase: String, block: (Bip32) -> T) = VaultOutcome.Done(block(from))
        }
        val broadcaster = Broadcaster(node.direct, operators)
        val sent = ArrayList<Tx>()
        val spender = WalletSpender(
            { info }, { fromLedger }, { from.xpub() }, opener,
            { tx, coins -> broadcaster.send(tx, coins).also { sent += tx } }, TestnetSeals, Address.P2PKH_TESTNET, SelectionSecrets(),
        )

        // The transfer itself.
        val amount = 25_000_000L
        val quote = assertIs<Prepared.Ready>(spender.prepare("from", destination, amount)).quote
        assertIs<SendResult.Sent>(spender.send("from", quote, "pin", ""))
        node.mine(1)
        node.waitFor("the transfer to be proven in the sending wallet") {
            fromSnap().state.txs.any { it.txid == sent.last().txidHex() && it.state == CoinState.PROVEN }
        }

        // What the whole feature rests on: the OTHER wallet sees it, from its own scan, with no help.
        node.waitFor("the destination wallet to see the coins") { toLedger.refresh().proven == amount }
        val toSnap = toLedger.refresh()
        assertEquals(Notice.NONE, toSnap.notice, "the destination's scan read everything")
        assertEquals(amount, toSnap.proven, "the destination's proven balance is exactly what was sent")
        assertTrue(
            toSnap.state.coins.any { it.sats == amount && it.chain == 0L && it.state == CoinState.PROVEN },
            "the coin is at a receive address of the destination wallet",
        )

        // And a restore of the destination from its words alone still finds it: a transfer must not
        // land somewhere only this install knows how to look.
        val freshFiles = MemoryFiles()
        val restored = ledgerOf("to", Keygen.account(toWords), serviceOver(freshFiles), freshFiles).restore()
        assertEquals(Notice.NONE, restored.notice)
        assertEquals(amount, restored.proven, "a restore of the destination did not find the transfer")
    }
}
