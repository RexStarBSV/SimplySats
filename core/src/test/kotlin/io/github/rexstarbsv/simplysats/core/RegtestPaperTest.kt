// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.Bip39WordList
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.Prepared
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.SendResult
import io.github.rexstarbsv.simplysats.core.data.Services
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
import io.github.rexstarbsv.simplysats.core.radio.FakeRadios
import io.github.rexstarbsv.simplysats.core.send.PaperSignResult
import io.github.rexstarbsv.simplysats.core.send.SelectionSecrets
import io.github.rexstarbsv.simplysats.core.send.WalletSpender
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Level 2 against a real regtest node and an ElectrumX-protocol server in front of it, with no stubs on the money path: a
 * level 2 wallet is made from known words through the setup steps (so the vault keeps the xpub only), receives, spends from
 * paper twice (online plan, radios off, words typed as arrays, signed, wiped, radios back, broadcast), and is then restored
 * from the words alone; every coin and every change coin must be found. Run by hand against a real node (docs/reference/maintaining.md,
 * "Regtest tests"); skipped, not failed, when `SIMPLYSATS_REGTEST` and `SIMPLYSATS_REGTEST_RPC` are not set.
 */
@Category(RegtestNode::class)
class RegtestPaperTest {

    private val node = RegtestRig()

    /** A level 2 wallet has no account to open with a PIN: the paper path never asks. */
    private val noAccounts = object : io.github.rexstarbsv.simplysats.core.send.AccountOpener {
        override fun <T> open(walletId: String, secret: String, passphrase: String, block: (Bip32) -> T) =
            io.github.rexstarbsv.simplysats.core.vault.VaultOutcome.Refused(io.github.rexstarbsv.simplysats.core.vault.Refusal.NOT_LEVEL_ONE)
    }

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

    private fun ledgerOf(xpub: String, service: HeaderService, files: MemoryFiles) =
        WalletLedger("regtest", xpub, Chain.REGTEST, LedgerStore(files, io.github.rexstarbsv.simplysats.core.vault.DeviceSeal(SoftKeys())), service, engine())

    private fun serviceOver(files: MemoryFiles) =
        HeaderService(Chain.REGTEST, files, { listOf(node.headers) }, { Chain.REGTEST.startStore() }, { null })

    /** The level 2 wallet through the real setup steps with every radio off; returns the xpub the vault kept. */
    private fun setUpLevelTwo(words: String): String {
        val rig = VaultRig()
        rig.nextWords = { _, _ -> words }
        val radios = FakeRadios()
        val fixtures = FakeBackend(rig.seals, SampleWordList(), { rig.now }, 0, null) { rig.wallets.wallets() }
        val services = Services(
            rig.wallets, rig.wallets, rig.wallets, rig.wallets.addressBook(fixtures), fixtures, fixtures, rig.lock, Bip39WordList(), rig.seals,
        ) { rig.now }.also { it.radios = radios }
        val setup = SetupViewModel(services)
        setup.chooseNew(); setup.setLevel(ColdLevel.TWO); setup.nextFromOptions(); setup.nextFromPassphrase(); setup.nextFromWords()
        words.split(" ").forEachIndexed { i, w -> setup.setWord(i, w) }
        setup.submitGate()
        setup.setPassword("4281639075"); setup.setPasswordConfirm("4281639075"); setup.submitPassword()
        assertTrue(setup.finished)
        val w = rig.wallets.wallets().single()
        assertEquals(ColdLevel.TWO, w.level)
        assertEquals(listOf("wallet.json"), rig.files.names("wallets/${w.id}"), "the vault keeps no seed")
        return rig.wallets.xpubOf(w.id)!!
    }

    @Test
    fun `receive, spend from paper twice, restore from the words, every coin and the change found`() {
        val words = Keygen.newMnemonic(12)
        val xpub = setUpLevelTwo(words)
        val account = ExtendedFormat.parseXpub(xpub)
        val files = MemoryFiles()
        val service = serviceOver(files)
        val ledger = ledgerOf(xpub, service, files)

        if ((node.rpc("getbalance") as Number).toDouble() < 2.0) node.mine(101)
        node.waitFor("the server to catch up with the node") { service.sync(System.currentTimeMillis() / 1000) is SyncOutcome.Synced }

        node.rpc("sendtoaddress", Address.p2pkh(account.child(0).child(0).pubKey, Address.P2PKH_TESTNET), 1.0)
        node.rpc("sendtoaddress", Address.p2pkh(account.child(0).child(1).pubKey, Address.P2PKH_TESTNET), 0.4)
        node.mine(1)
        fun refreshed(): LedgerSnapshot = ledger.refresh().also { assertEquals(Notice.NONE, it.notice, "notice") }
        node.waitFor("the deposits to be proven") { refreshed().proven == 140_000_000L }

        val info = io.github.rexstarbsv.simplysats.core.model.WalletInfo(
            "regtest", "Regtest", ColdLevel.TWO, TestnetSeals.wallet(account.pubKey), false, true, 12, false,
        )
        val radios = FakeRadios()
        val broadcaster = Broadcaster(node.direct, operators)
        val sent = ArrayList<Tx>()
        val spender = WalletSpender(
            { info }, { ledger }, { xpub }, noAccounts,
            { tx, coins -> broadcaster.send(tx, coins).also { sent += tx } }, TestnetSeals, Address.P2PKH_TESTNET, SelectionSecrets(),
            radios = radios,
        )

        val outside = node.rpc("getnewaddress") as String
        val amounts = listOf(30_000_000L, 12_345_678L)
        for ((n, amount) in amounts.withIndex()) {
            // online: plan and check; radios off: type the words and sign; radios back: broadcast
            radios.set(flightMode = false, wifi = true)
            val quote = assertIs<Prepared.Ready>(spender.prepare("regtest", outside, amount)).quote
            assertEquals(Address.p2pkh(account.child(1).child(n.toLong()).pubKey, Address.P2PKH_TESTNET), quote.change!!.address)
            radios.set(flightMode = true, wifi = false)
            val typed = words.toCharArray()
            assertIs<PaperSignResult.Signed>(spender.sign("regtest", quote, typed, CharArray(0)))
            assertTrue(typed.all { it == '\u0000' })
            assertEquals(sent.size, n, "nothing goes out before the radios are back")
            assertIs<SendResult.NotSent>(spender.broadcast("regtest"))
            radios.set(flightMode = false, wifi = true)
            assertIs<SendResult.Sent>(spender.broadcast("regtest"))
            node.mine(1)
            node.waitFor("the payment to be proven") { refreshed().state.txs.any { it.txid == sent.last().txidHex() && it.state == CoinState.PROVEN } }
        }
        val before = refreshed()
        assertEquals(setOf(0L, 1L), before.state.usedChange)
        assertEquals(amounts.sum(), node.receivedSats(outside))
        val changeCoins = before.state.coins.filter { it.chain == 1L && it.state == CoinState.PROVEN }
        assertTrue(changeCoins.isNotEmpty())

        // Restore from the words alone (a level 2 restore keeps the xpub only): a new header store, no saved state.
        val fresh = MemoryFiles()
        val restoredXpub = Keygen.account(words).xpub()
        assertEquals(xpub, restoredXpub)
        val restored = ledgerOf(restoredXpub, serviceOver(fresh), fresh).restore()
        assertEquals(Notice.NONE, restored.notice)
        fun coins(s: LedgerSnapshot) = s.state.coins.map { listOf(it.txid, it.vout, it.sats, it.chain, it.index, it.height, it.state) }.toSet()
        assertEquals(coins(before), coins(restored), "the restore found other coins")
        assertEquals(before.proven, restored.proven)
        assertEquals(setOf(0L, 1L), restored.state.usedChange)
        assertTrue(changeCoins.all { c -> restored.state.coins.any { it.txid == c.txid && it.vout == c.vout && it.chain == 1L } }, "a change coin was not found")
        assertFalse(sent.isEmpty())
    }
}
