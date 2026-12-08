// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.data.LedgerView
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.SecondSourceOutcome
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.electrum.Scripthash
import io.github.rexstarbsv.simplysats.core.ledger.CoinState
import io.github.rexstarbsv.simplysats.core.net.NetworkSession
import io.github.rexstarbsv.simplysats.core.send.CoinVerdict
import io.github.rexstarbsv.simplysats.core.vm.AddressesViewModel
import io.github.rexstarbsv.simplysats.core.vm.SecondCheckPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SecondSourceCheckTest {
    private fun host(r: LedgerRig, ledgerEngineAddress: String, i: Int, l: io.github.rexstarbsv.simplysats.core.ledger.WalletLedger) =
        l.checkEngine().spreader.ranked(ledgerEngineAddress)[i].endpoints[0].host

    @Test
    fun `every coin is asked of the second ranked operator and reads still unspent`() = LedgerRig().use { r ->
        r.pay(0, 0, 40_000, mine = true)
        r.pay(0, 1, 25_000, mine = false)
        val l = r.ledger()
        l.refresh()
        val before = r.rig.requests.size
        val out = assertIs<SecondSourceOutcome.Checked>(l.checkWithSecondSource())
        assertEquals(2, out.rows.size)
        assertTrue(out.rows.all { it.verdict == CoinVerdict.STILL_UNSPENT })
        val asked = r.rig.requests.drop(before).filter { it.method == ChainRig.UNSPENT }
        assertEquals(2, asked.size)
        for (row in out.rows) {
            val second = host(r, row.address, 1, l)
            val first = host(r, row.address, 0, l)
            assertNotEquals(first, second)
            assertTrue(asked.any { it.host == second }, "the second operator was asked")
            assertTrue(asked.none { it.host == first && it.first == Scripthash.ofAddress(row.address, Address.P2PKH_TESTNET) })
        }
        assertEquals(2, l.snapshot().state.coins.size)
    }

    @Test
    fun `a coin the second operator lists as spent is marked for a fresh pass and one it does not know reads unknown`() = LedgerRig().use { r ->
        val tx = r.pay(0, 0, 40_000, mine = true)
        val other = r.pay(0, 1, 25_000, mine = true)
        val l = r.ledger()
        l.refresh()
        assertEquals(2, l.snapshot().state.coins.count { it.state == CoinState.PROVEN })
        r.rig.add(spending(listOf(tx.txidHex() to 0), listOf(r.script(1, 5) to 39_000L)))
        val otherAddress = r.address(0, 1)
        r.rig.lie = { m, _, h -> if (m == ChainRig.UNSPENT && h == host(r, otherAddress, 1, l)) Reply.Result("[]") else null }
        val out = assertIs<SecondSourceOutcome.Checked>(l.checkWithSecondSource())
        val byTx = out.rows.associateBy { it.txid }
        assertEquals(CoinVerdict.SPENT, byTx.getValue(tx.txidHex()).verdict)
        assertEquals(CoinVerdict.SPENT, byTx.getValue(other.txidHex()).verdict)
        assertTrue(l.snapshot().state.coins.none { it.state == CoinState.PROVEN }, "both are marked for a fresh pass")
    }

    @Test
    fun `with one source the check says it cannot check and changes nothing`() {
        val chain = TestChain(Chain.REGTEST.startStore())
        LedgerRig(chain = chain, rig = ChainRig(chain, operatorCount = 1)).use { r ->
        r.pay(0, 0, 40_000, mine = false)
        val l = r.ledger()
        l.refresh()
        assertEquals(SecondSourceOutcome.CannotCheck, l.checkWithSecondSource())
        assertEquals(1, l.snapshot().state.coins.size)
        }
    }

    @Test
    fun `no coins and no route`() = LedgerRig().use { r ->
        val empty = r.ledger("w0")
        assertEquals(SecondSourceOutcome.NoCoins, empty.checkWithSecondSource())
        r.pay(0, 0, 40_000, mine = true)
        val l = r.ledger()
        l.refresh()
        r.rig.net.down = true
        val out = l.checkWithSecondSource()
        val rows = (out as? SecondSourceOutcome.Checked)?.rows
        assertTrue(out == SecondSourceOutcome.CannotCheck || rows!!.all { it.verdict == CoinVerdict.UNKNOWN })
        assertTrue(l.snapshot().state.coins.all { it.state == CoinState.PROVEN })
    }

    private class Spy(var out: SecondSourceOutcome) : LedgerView {
        var calls = 0
        override fun status(walletId: String) = io.github.rexstarbsv.simplysats.core.data.NoLedger.status(walletId)
        override fun refresh(walletId: String) {}
        override fun restore(walletId: String) {}
        override fun secondSource(walletId: String): SecondSourceOutcome { calls++; return out }
    }

    private fun services(online: Boolean, spy: Spy): Services {
        val seals = InkanSealProvider()
        val b = FakeBackend(seals, SampleWordList(), { 0L }, 1, null)
        return Services(b, b, b, b, b, b, io.github.rexstarbsv.simplysats.core.data.FakeAppLock({ 0L }), SampleWordList(), seals, secrets = b) { 0L }
            .withLedger(spy).also { it.net = NetworkSession(startOnline = online) }
    }

    @Test
    fun `the screen explains the cost first and asks nothing until it is confirmed`() {
        val spy = Spy(SecondSourceOutcome.NoCoins)
        val vm = AddressesViewModel(services(true, spy))
        vm.startSecondCheck()
        assertEquals(SecondCheckPhase.EXPLAIN, vm.state.checkPhase)
        assertEquals(0, spy.calls)
        vm.closeSecondCheck()
        vm.confirmSecondCheck()
        assertEquals(0, spy.calls)
        vm.startSecondCheck()
        vm.confirmSecondCheck()
        assertEquals(1, spy.calls)
        assertEquals(SecondCheckPhase.DONE, vm.state.checkPhase)
        assertEquals(SecondSourceOutcome.NoCoins, vm.state.checkOutcome)
    }

    @Test
    fun `offline it asks Go online first and runs only after the user agrees`() {
        val spy = Spy(SecondSourceOutcome.CannotCheck)
        val s = services(false, spy)
        val vm = AddressesViewModel(s)
        vm.startSecondCheck()
        vm.confirmSecondCheck()
        assertEquals(0, spy.calls)
        assertTrue(s.net.state.prompt != null, "Go online?")
        s.net.decline()
        assertEquals(0, spy.calls)
        assertEquals(SecondCheckPhase.IDLE, vm.state.checkPhase)

        vm.startSecondCheck()
        vm.confirmSecondCheck()
        s.net.accept()
        assertEquals(1, spy.calls)
        assertEquals(SecondSourceOutcome.CannotCheck, vm.state.checkOutcome)
    }
}
