// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.electrum.EngineConfig
import io.github.rexstarbsv.simplysats.core.electrum.Endpoint
import io.github.rexstarbsv.simplysats.core.electrum.LookupEngine
import io.github.rexstarbsv.simplysats.core.electrum.Operator
import io.github.rexstarbsv.simplysats.core.electrum.Spreader
import io.github.rexstarbsv.simplysats.core.ledger.HeaderService
import io.github.rexstarbsv.simplysats.core.ledger.LedgerStore
import io.github.rexstarbsv.simplysats.core.ledger.SyncOutcome
import io.github.rexstarbsv.simplysats.core.ledger.WalletLedger
import io.github.rexstarbsv.simplysats.core.sweep.LedgerSweepNetwork
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.ImportViewModel
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Electrum words against a real regtest node: a standard phrase (receive and change) and an old 1.x phrase (uncompressed keys) are
 * funded by the node, swept through the import view model over the real ElectrumX endpoint, and the node is asked what is on the
 * chain: each coin is spent by a transaction that pays a fresh receive address of the wallet. Skipped, not failed, when the
 * variables are absent (docs/reference/maintaining.md, "Regtest tests").
 */
@Category(RegtestNode::class)
class RegtestElectrumSweepTest {
    private val node = RegtestRig()

    @Before
    fun onlyWithARegtestNode() {
        assumeTrue("set SIMPLYSATS_REGTEST and SIMPLYSATS_REGTEST_RPC to run this", node.configured)
    }

    private val engine = { secret: ByteArray, version: Int ->
        val operators = listOf(Operator("regtest-a", listOf(Endpoint(node.host, node.port, false))), Operator("regtest-b", listOf(Endpoint(node.host, node.port, false))))
        LookupEngine(node.direct, Spreader(operators, secret), EngineConfig(jitterMinMs = 0, jitterMaxMs = 0, withUnspent = false),
            System::currentTimeMillis, { ms -> Thread.sleep(ms) }, java.security.SecureRandom(), null, version)
    }

    @Suppress("UNCHECKED_CAST")
    private fun rawTx(txid: String) = node.rpc("getrawtransaction", txid, 1) as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun outScript(txid: String, n: Int): String = (((rawTx(txid)["vout"] as List<Map<String, Any?>>)[n]["scriptPubKey"]) as Map<String, Any?>)["hex"] as String

    /** Funds [scripts] (one 0.2 BSV coin each) and sweeps [words] through the import; returns the spent scripts and the transactions. */
    @Suppress("UNCHECKED_CAST")
    private fun sweepOf(words: String, addresses: List<String>, scripts: List<String>) {
        val files = MemoryFiles()
        val service = HeaderService(Chain.REGTEST, files, { listOf(node.headers) }, { Chain.REGTEST.startStore() }, { null })
        val account = Keygen.account(Keygen.newMnemonic(12))
        val wallet = WalletLedger("wallet", account.xpub(), Chain.REGTEST, LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), service, engine)
        if ((node.rpc("getbalance") as Number).toDouble() < 2.0) node.mine(101)
        node.waitFor("the headers to follow") { service.sync(System.currentTimeMillis() / 1000) is SyncOutcome.Synced }
        val env = TestEnv(seeded = 1)
        val book = realBook(env, wallet, account.pubKey, account.xpub(), LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())))
        val services = Services(env.backend, env.backend, env.backend, book, env.backend, env.backend, env.lock, env.services.words, env.seals,
            secrets = env.backend, clock = env.services.clock).also { it.sweepNet = LedgerSweepNetwork(Chain.REGTEST, service, engine) }
        addresses.forEach { node.rpc("sendtoaddress", it, 0.2) }
        node.mine(1)
        node.waitFor("the headers to follow") { service.sync(System.currentTimeMillis() / 1000) is SyncOutcome.Synced }
        val index0 = wallet.snapshot().receive.index
        val vm = ImportViewModel(services)
        vm.setBox(words); vm.read(); vm.scan()
        assertEquals(ImportPhase.RESULT, vm.state.phase, "${vm.state.error}")
        assertEquals(addresses.size * 20_000_000L, vm.state.provenSats)
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase, "${vm.state.error}")
        val ids = vm.state.txids
        assertEquals(addresses.size, ids.size)
        node.mine(1)
        val spent = ids.flatMap { id -> (rawTx(id)["vin"] as List<Map<String, Any?>>).map { outScript(it["txid"] as String, (it["vout"] as Number).toInt()) } }
        assertEquals(scripts.toSet(), spent.toSet(), "each funded address was swept")
        val paidTo = ids.map { id -> ((rawTx(id)["vout"] as List<Map<String, Any?>>)[0]["scriptPubKey"] as Map<String, Any?>)["hex"] as String }
        val fresh = (0 until addresses.size).map { Hex.encode(TxBuilder.p2pkhScript(WatchOnly.publicKeyAt(account.xpub(), 0, index0 + it))) }
        assertEquals(fresh.toSet(), paidTo.toSet(), "the coins arrived at fresh receive addresses of the wallet")
        println("E2E electrum sweep txids=$ids")
    }

    @Test
    fun `standard Electrum words are swept from receive and change`() {
        val words = "future demand grief flush borrow ceiling tattoo curious chuckle crowd leg bundle"
        val root = ElectrumWords.standardRoot(words, "")
        val nodes = listOf(root.child(0).child(0), root.child(0).child(3), root.child(1).child(1))
        sweepOf(words, nodes.map { Address.p2pkh(it.pubKey, Address.P2PKH_TESTNET) }, nodes.map { Hex.encode(TxBuilder.p2pkhScript(it.pubKey)) })
    }

    @Test
    fun `old Electrum words are swept from uncompressed addresses, one past the first window`() {
        val words = "powerful random nobody notice nothing important anyway look away hidden message over"
        val w = ElectrumWords.OldWallet.fromHexSeed(ElectrumWords.oldSeedHex(words)!!)
        val pubs = listOf(w.publicKey(0, 10), w.publicKey(0, 33), w.publicKey(1, 2))
        sweepOf(words, pubs.map { Address.p2pkh(it, Address.P2PKH_TESTNET) }, pubs.map { Hex.encode(TxBuilder.p2pkhScript(it)) })
    }
}
