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
 * The money path against a real regtest node and an ElectrumX-protocol server in front of it, with no stubs: a wallet from
 * real words receives, sends to an outside address, sends again, and is then restored from the words alone on a fresh state;
 * every change coin must be found. The real header sync, scan, second-operator check, signing, final check and broadcast
 * run; only the account is opened from the words directly instead of through the vault, and the two "operators" are two
 * entries for the one regtest server. Run by hand against a real node (docs/reference/maintaining.md, "Regtest tests"); skipped, not failed,
 * when `SIMPLYSATS_REGTEST` and `SIMPLYSATS_REGTEST_RPC` are not set.
 */
@Category(RegtestNode::class)
class RegtestSendTest {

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

    private fun ledgerOf(account: Bip32, service: HeaderService, files: MemoryFiles) =
        WalletLedger("regtest", account.xpub(), Chain.REGTEST, LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), service, engine())

    private fun serviceOver(files: MemoryFiles) =
        HeaderService(Chain.REGTEST, files, { listOf(node.headers) }, { Chain.REGTEST.startStore() }, { null })

    @Test
    fun `receive, send to an outside address, send again, restore from the words, every change coin found`() {
        val words = Keygen.newMnemonic(12)
        val account = Keygen.account(words)
        val files = MemoryFiles()
        val service = serviceOver(files)
        val ledger = ledgerOf(account, service, files)

        if ((node.rpc("getbalance") as Number).toDouble() < 2.0) node.mine(101)
        node.waitFor("the server to catch up with the node") { service.sync(System.currentTimeMillis() / 1000) is SyncOutcome.Synced }

        // Receive: 1 BSV to the first address and 0.4 to the second, mined and proven by the app's own headers.
        node.rpc("sendtoaddress", Address.p2pkh(account.child(0).child(0).pubKey, Address.P2PKH_TESTNET), 1.0)
        node.rpc("sendtoaddress", Address.p2pkh(account.child(0).child(1).pubKey, Address.P2PKH_TESTNET), 0.4)
        node.mine(1)
        fun refreshed(): LedgerSnapshot = ledger.refresh().also { assertEquals(Notice.NONE, it.notice, "notice") }
        node.waitFor("the deposits to be proven") { refreshed().proven == 140_000_000L }

        val info = WalletInfo("regtest", "Regtest", ColdLevel.ONE, TestnetSeals.wallet(account.pubKey), false, true, 12, false)
        val opener = object : AccountOpener {
            override fun <T> open(walletId: String, secret: String, passphrase: String, block: (Bip32) -> T) = VaultOutcome.Done(block(account))
        }
        val broadcaster = Broadcaster(node.direct, operators)
        val sent = ArrayList<Tx>()
        val spender = WalletSpender(
            { info }, { ledger }, { account.xpub() }, opener,
            { tx, coins -> broadcaster.send(tx, coins).also { sent += tx } }, TestnetSeals, Address.P2PKH_TESTNET, SelectionSecrets(),
        )

        // Send to an outside address (the node's own wallet), twice, each time after the last one is mined and proven.
        val outside = node.rpc("getnewaddress") as String
        val amounts = listOf(30_000_000L, 12_345_678L)
        for ((n, amount) in amounts.withIndex()) {
            val quote = assertIs<Prepared.Ready>(spender.prepare("regtest", outside, amount)).quote
            assertEquals(account.child(1).child(n.toLong()).pubKey.let { Address.p2pkh(it, Address.P2PKH_TESTNET) }, quote.change!!.address,
                "change goes to the lowest unused change index")
            assertIs<SendResult.Sent>(spender.send("regtest", quote, "pin", ""))
            node.mine(1)
            node.waitFor("the payment to be proven") { refreshed().state.txs.any { it.txid == sent.last().txidHex() && it.state == CoinState.PROVEN } }
        }
        val before = refreshed()
        assertEquals(setOf(0L, 1L), before.state.usedChange)
        val received = node.receivedSats(outside)
        assertEquals(amounts.sum(), received, "the outside address got exactly what was sent")
        val changeCoins = before.state.coins.filter { it.chain == 1L && it.state == CoinState.PROVEN }
        assertTrue(changeCoins.isNotEmpty())

        // Restore from the words alone: a new header store, no saved state, two operators for every address.
        val fresh = MemoryFiles()
        val restored = ledgerOf(Keygen.account(words), serviceOver(fresh), fresh).restore()
        assertEquals(Notice.NONE, restored.notice)
        fun coins(s: LedgerSnapshot) = s.state.coins.map { listOf(it.txid, it.vout, it.sats, it.chain, it.index, it.height, it.state) }.toSet()
        assertEquals(coins(before), coins(restored), "the restore found other coins")
        assertEquals(before.proven, restored.proven)
        assertEquals(setOf(0L, 1L), restored.state.usedChange)
        assertTrue(changeCoins.all { c -> restored.state.coins.any { it.txid == c.txid && it.vout == c.vout && it.chain == 1L } }, "a change coin was not found")
    }
}
