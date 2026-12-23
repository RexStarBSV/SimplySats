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
import io.github.rexstarbsv.simplysats.core.sweep.SweepBuilder
import io.github.rexstarbsv.simplysats.core.vm.ImportPhase
import io.github.rexstarbsv.simplysats.core.vm.SweepPhase
import io.github.rexstarbsv.simplysats.core.vm.SweepViewModel
import io.github.rexstarbsv.simplysats.core.vm.ImportViewModel
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Keep apart and One payment against a real regtest node (docs/reference/maintaining.md, "Regtest tests"). Three old addresses
 * of one SimplyCash-style account are funded by the node; the sweep runs through the import view model over the real ElectrumX
 * endpoint; then the node itself is asked what is on the chain: Keep apart is three transactions to three distinct fresh receive
 * addresses and no transaction spends from two old addresses; One payment is one transaction with one output. Skipped, not
 * failed, when the variables are absent.
 */
@Category(RegtestNode::class)
class RegtestSplitSweepTest {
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

    private fun synced(service: HeaderService) = node.waitFor("the headers to follow") { service.sync(System.currentTimeMillis() / 1000) is SyncOutcome.Synced }

    @Suppress("UNCHECKED_CAST")
    private fun rawTx(txid: String) = node.rpc("getrawtransaction", txid, 1) as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun outScript(txid: String, n: Int): String = (((rawTx(txid)["vout"] as List<Map<String, Any?>>)[n]["scriptPubKey"]) as Map<String, Any?>)["hex"] as String

    @Suppress("UNCHECKED_CAST")
    @Test
    fun `Keep apart makes one transaction for each old address to distinct fresh addresses and One payment makes one`() {
        val files = MemoryFiles()
        val service = HeaderService(Chain.REGTEST, files, { listOf(node.headers) }, { Chain.REGTEST.startStore() }, { null })
        val account = Keygen.account(Keygen.newMnemonic(12))
        val wallet = WalletLedger("wallet", account.xpub(), Chain.REGTEST, LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), service, engine)
        if ((node.rpc("getbalance") as Number).toDouble() < 2.0) node.mine(101)
        synced(service)

        val env = TestEnv(seeded = 1)
        val book = realBook(env, wallet, account.pubKey, account.xpub(), LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())))
        val services = Services(env.backend, env.backend, env.backend, book, env.backend, env.backend, env.lock, env.services.words, env.seals,
            secrets = env.backend, clock = env.services.clock).also { it.sweepNet = LedgerSweepNetwork(Chain.REGTEST, service, engine) }

        /** Funds three old addresses (receive 0, receive 1, change 0 of the account of [words]) with 0.2 BSV each and opens the review. */
        fun funded(words: String): Pair<ImportViewModel, List<String>> {
            val old = ImportKeys.account(ImportKeys.parse(words), true)
            val nodes = listOf(old.child(0).child(0), old.child(0).child(1), old.child(1).child(0))
            val addresses = nodes.map { Address.p2pkh(it.pubKey, Address.P2PKH_TESTNET) }
            addresses.forEach { node.rpc("sendtoaddress", it, 0.2) }
            node.mine(1)
            synced(service)
            val vm = ImportViewModel(services)
            vm.setBox(words); vm.read(); vm.scan()
            assertEquals(ImportPhase.RESULT, vm.state.phase, "${vm.state.error}")
            assertEquals(60_000_000L, vm.state.provenSats)
            return vm to nodes.map { Hex.encode(TxBuilder.p2pkhScript(it.pubKey)) }
        }

        // ── Keep apart (the default) ──
        val index0 = wallet.snapshot().receive.index
        val (apart, oldScripts) = funded(Keygen.newMnemonic(12))
        assertEquals(SweepBuilder.Mode.KEEP_APART, apart.state.mode)
        val reviewed = apart.state.review!!
        assertEquals(3, reviewed.lines.size)
        apart.confirm()
        assertEquals(ImportPhase.DONE, apart.state.phase, "${apart.state.error}")
        val ids = apart.state.txids
        assertEquals(3, ids.size)
        node.mine(1)
        val freshScripts = (0 until 3).map { Hex.encode(TxBuilder.p2pkhScript(WatchOnly.publicKeyAt(account.xpub(), 0, index0 + it))) }
        val spentFrom = ids.map { id ->
            val tx = rawTx(id)
            val vout = tx["vout"] as List<Map<String, Any?>>
            val vin = tx["vin"] as List<Map<String, Any?>>
            assertEquals(1, vout.size, "one output")
            assertEquals(1, vin.size, "one old address, one coin here")
            val from = vin.map { outScript(it["txid"] as String, (it["vout"] as Number).toInt()) }.toSet()
            assertEquals(1, from.size, "no transaction spends inputs of two old addresses")
            assertTrue(((tx["confirmations"] as Number?)?.toInt() ?: 0) >= 1)
            println("E2E keep-apart txid=$id from-script=${from.single()} to-script=${(vout[0]["scriptPubKey"] as Map<String, Any?>)["hex"]} sats=${vout[0]["value"]}")
            from.single()
        }
        assertEquals(oldScripts.toSet(), spentFrom.toSet(), "each old address was swept by its own transaction")
        val paidTo = ids.map { id -> ((rawTx(id)["vout"] as List<Map<String, Any?>>)[0]["scriptPubKey"] as Map<String, Any?>)["hex"] as String }
        assertEquals(3, paidTo.toSet().size, "three distinct fresh addresses")
        assertEquals(freshScripts.toSet(), paidTo.toSet(), "the three consecutive unused receive addresses of the wallet")
        assertEquals(index0 + 3, wallet.snapshot().receive.index, "the receive screen moved past the three")
        println("E2E keep-apart receive addresses=${(0 until 3).map { wallet.address(0, index0 + it) }}")

        // ── One payment ──
        val index1 = wallet.snapshot().receive.index
        val (one, oldScripts2) = funded(Keygen.newMnemonic(12))
        one.setMode(SweepBuilder.Mode.ONE_PAYMENT)
        assertEquals(1, one.state.review!!.lines.size)
        one.confirm()
        assertEquals(ImportPhase.DONE, one.state.phase, "${one.state.error}")
        assertEquals(1, one.state.txids.size)
        node.mine(1)
        val tx = rawTx(one.state.txids.single())
        val vin = tx["vin"] as List<Map<String, Any?>>
        val vout = tx["vout"] as List<Map<String, Any?>>
        assertEquals(1, vout.size, "One payment: one output")
        assertEquals(3, vin.size)
        assertEquals(oldScripts2.toSet(), vin.map { outScript(it["txid"] as String, (it["vout"] as Number).toInt()) }.toSet())
        assertEquals(Hex.encode(TxBuilder.p2pkhScript(WatchOnly.publicKeyAt(account.xpub(), 0, index1))), (vout[0]["scriptPubKey"] as Map<String, Any?>)["hex"])
        assertEquals(index1, wallet.snapshot().receive.index, "One payment does not move the receive screen")
        println("E2E one-payment txid=${one.state.txids.single()} inputs=${vin.size} outputs=${vout.size} to=${wallet.address(0, index1)}")
        assertNotNull(tx["blockhash"])
    }

    /**
     * A paper key with NO compression flag has two addresses (its uncompressed and its compressed public key), and the node funds
     * both. Keep apart sweeps it as two transactions of one input each, from different old addresses, to two distinct receive
     * addresses of the wallet; the node is asked what is on the chain.
     */
    @Suppress("UNCHECKED_CAST")
    @Test
    fun `an uncompressed paper key funded at both addresses is swept apart into two transactions to two distinct fresh addresses`() {
        val files = MemoryFiles()
        val service = HeaderService(Chain.REGTEST, files, { listOf(node.headers) }, { Chain.REGTEST.startStore() }, { null })
        val account = Keygen.account(Keygen.newMnemonic(12))
        val wallet = WalletLedger("wallet", account.xpub(), Chain.REGTEST, LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), service, engine)
        if ((node.rpc("getbalance") as Number).toDouble() < 2.0) node.mine(101)
        synced(service)

        val env = TestEnv(seeded = 1)
        val book = realBook(env, wallet, account.pubKey, account.xpub(), LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())))
        val services = Services(env.backend, env.backend, env.backend, book, env.backend, env.backend, env.lock, env.services.words, env.seals,
            secrets = env.backend, clock = env.services.clock).also { it.sweepNet = LedgerSweepNetwork(Chain.REGTEST, service, engine) }

        val key = java.math.BigInteger(1, java.security.MessageDigest.getInstance("SHA-256").digest(("split-paper-" + System.nanoTime()).toByteArray()))
        val kb = ByteArray(32).also { val b = key.toByteArray(); System.arraycopy(b, maxOf(0, b.size - 32), it, 32 - minOf(32, b.size), minOf(32, b.size)) }
        val wif = Base58.encodeCheck(byteArrayOf(0xEF.toByte()) + kb)                                   // no trailing 01: uncompressed
        val uncompressed = Secp256k1.mulG(key).getEncoded(false)
        val compressed = Secp256k1.pubKey(key)
        val paperScripts = listOf(uncompressed, compressed).map { Hex.encode(TxBuilder.p2pkhScript(it)) }
        node.rpc("sendtoaddress", Address.p2pkh(uncompressed, Address.P2PKH_TESTNET), 0.2)
        node.rpc("sendtoaddress", Address.p2pkh(compressed, Address.P2PKH_TESTNET), 0.3)
        node.mine(1)
        synced(service)

        val index0 = wallet.snapshot().receive.index
        val vm = SweepViewModel(services)
        vm.setKey(wif); vm.lookup()
        assertEquals(SweepPhase.REVIEW, vm.state.phase, "${vm.state.error}")
        assertEquals(SweepBuilder.Mode.KEEP_APART, vm.state.mode)
        assertEquals(50_000_000L, vm.state.provenSats)
        assertEquals(2, vm.state.review!!.lines.size)
        vm.confirm()
        assertEquals(SweepPhase.DONE, vm.state.phase, "${vm.state.error}")
        val ids = vm.state.txids
        node.mine(1)
        assertEquals(2, ids.size, "two transactions on the chain")
        val spentFrom = ids.map { id ->
            val tx = rawTx(id)
            val vin = tx["vin"] as List<Map<String, Any?>>
            val vout = tx["vout"] as List<Map<String, Any?>>
            assertEquals(1, vin.size, "one input each")
            assertEquals(1, vout.size, "one output each")
            assertTrue(((tx["confirmations"] as Number?)?.toInt() ?: 0) >= 1)
            val from = outScript(vin[0]["txid"] as String, (vin[0]["vout"] as Number).toInt())
            println("E2E paper keep-apart txid=$id from-script=$from to-script=${(vout[0]["scriptPubKey"] as Map<String, Any?>)["hex"]} sats=${vout[0]["value"]}")
            from
        }
        assertEquals(paperScripts.toSet(), spentFrom.toSet(), "one transaction from each of the key's two addresses")
        val paidTo = ids.map { id -> ((rawTx(id)["vout"] as List<Map<String, Any?>>)[0]["scriptPubKey"] as Map<String, Any?>)["hex"] as String }
        assertEquals(2, paidTo.toSet().size, "two distinct receive addresses")
        val expected = (0 until 2).map { Hex.encode(TxBuilder.p2pkhScript(WatchOnly.publicKeyAt(account.xpub(), 0, index0 + it))) }
        assertEquals(expected.toSet(), paidTo.toSet(), "the two consecutive unused receive addresses of the wallet")
        assertEquals(index0 + 2, wallet.snapshot().receive.index)
        println("E2E paper keep-apart receive addresses=${(0 until 2).map { wallet.address(0, index0 + it) }}")
    }

    /**
     * An import with 30 funded old addresses (more than the 20 the gap limit gives) goes in ONE round: 30 transactions, all
     * confirmed, to 30 consecutive fresh receive addresses; then a restore from the words on a fresh store (a second ledger over
     * the same node) finds the whole balance, because every one of those addresses is paid by the batch.
     */
    @Suppress("UNCHECKED_CAST")
    @Test
    fun `thirty old addresses go in one round to thirty consecutive fresh addresses and a restore from the words finds every coin`() {
        val files = MemoryFiles()
        val service = HeaderService(Chain.REGTEST, files, { listOf(node.headers) }, { Chain.REGTEST.startStore() }, { null })
        val account = Keygen.account(Keygen.newMnemonic(12))
        val wallet = WalletLedger("wallet", account.xpub(), Chain.REGTEST, LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), service, engine)
        if ((node.rpc("getbalance") as Number).toDouble() < 3.0) node.mine(101)
        synced(service)

        val env = TestEnv(seeded = 1)
        val book = realBook(env, wallet, account.pubKey, account.xpub(), LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())))
        val services = Services(env.backend, env.backend, env.backend, book, env.backend, env.backend, env.lock, env.services.words, env.seals,
            secrets = env.backend, clock = env.services.clock).also { it.sweepNet = LedgerSweepNetwork(Chain.REGTEST, service, engine) }

        val words = Keygen.newMnemonic(12)
        val old = ImportKeys.account(ImportKeys.parse(words), true)
        val nodes = (0 until 30).map { old.child(0).child(it.toLong()) }
        nodes.forEachIndexed { i, n -> node.rpc("sendtoaddress", Address.p2pkh(n.pubKey, Address.P2PKH_TESTNET), (40 + i) / 1000.0) }
        node.mine(1)
        synced(service)

        val index0 = wallet.snapshot().receive.index
        val vm = ImportViewModel(services)
        vm.setBox(words); vm.read(); vm.scan()
        assertEquals(ImportPhase.RESULT, vm.state.phase, "${vm.state.error}")
        assertEquals(SweepBuilder.Mode.KEEP_APART, vm.state.mode)
        assertEquals(30, vm.state.review!!.lines.size, "one round: every old address has its transaction")
        assertEquals((0 until 30).map { wallet.address(0, index0 + it) }, vm.state.review!!.lines.map { it.address }, "thirty consecutive fresh addresses")
        vm.confirm()
        assertEquals(ImportPhase.DONE, vm.state.phase, "${vm.state.error}")
        assertEquals(30, vm.state.txids.size)
        assertTrue(vm.state.unsent.isEmpty())
        node.mine(1)

        val freshScripts = (0 until 30).map { Hex.encode(TxBuilder.p2pkhScript(WatchOnly.publicKeyAt(account.xpub(), 0, index0 + it))) }
        val oldScripts = nodes.map { Hex.encode(TxBuilder.p2pkhScript(it.pubKey)) }
        var onChain = 0L
        val spentFrom = HashSet<String>()
        val paidTo = HashSet<String>()
        for (id in vm.state.txids) {
            val tx = rawTx(id)
            val vout = tx["vout"] as List<Map<String, Any?>>
            val vin = tx["vin"] as List<Map<String, Any?>>
            assertEquals(1, vout.size)
            assertEquals(1, vin.size)
            assertTrue(((tx["confirmations"] as Number?)?.toInt() ?: 0) >= 1, "confirmed")
            spentFrom += outScript(vin[0]["txid"] as String, (vin[0]["vout"] as Number).toInt())
            paidTo += (vout[0]["scriptPubKey"] as Map<String, Any?>)["hex"] as String
            onChain += Math.round(((vout[0]["value"] as Number).toDouble()) * 1e8)
        }
        assertEquals(oldScripts.toSet(), spentFrom, "each old address was swept by its own transaction")
        assertEquals(freshScripts.toSet(), paidTo, "thirty consecutive unused receive addresses of the wallet")
        assertEquals(index0 + 30, wallet.snapshot().state.cursor, "the claim covers all thirty")
        synced(service)
        wallet.refresh()
        assertEquals(index0 + 30, wallet.snapshot().receive.index, "once the batch is proven the next new address follows it")
        assertEquals(0, wallet.snapshot().receive.holes)
        println("E2E one-round txs=${vm.state.txids.size} first=${vm.state.txids.first()} last=${vm.state.txids.last()} receive=${wallet.address(0, index0)}..${wallet.address(0, index0 + 29)} indices=$index0..${index0 + 29} sats=$onChain")

        // a restore from the words alone: a second ledger on a fresh store, over the same node
        val files2 = MemoryFiles()
        val service2 = HeaderService(Chain.REGTEST, files2, { listOf(node.headers) }, { Chain.REGTEST.startStore() }, { null })
        val restored = WalletLedger("restored", account.xpub(), Chain.REGTEST, LedgerStore(files2, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), service2, engine)
        synced(service2)
        val snap = restored.restore()
        println("E2E one-round restore proven=${snap.proven} coins=${snap.state.coins.count { it.chain == 0L }} knownReceive=${snap.state.knownReceive} notice=${snap.notice}")
        assertEquals(onChain, snap.proven, "a restore from the words finds the whole balance")
        assertEquals(30, snap.state.coins.count { it.chain == 0L })
        assertEquals(index0 + 29, snap.state.knownReceive)
    }
}
