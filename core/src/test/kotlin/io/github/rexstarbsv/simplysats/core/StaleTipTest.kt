// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.electrum.FailReason
import io.github.rexstarbsv.simplysats.core.electrum.Purpose
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.electrum.Scripthash
import io.github.rexstarbsv.simplysats.core.electrum.UnspentAnswer
import io.github.rexstarbsv.simplysats.core.send.CheckCoin
import io.github.rexstarbsv.simplysats.core.send.freshEnough
import io.github.rexstarbsv.simplysats.core.send.SecondOperatorCheck
import io.github.rexstarbsv.simplysats.core.send.SpendCheckResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The second operator's tip is held against ours before its unspent list is believed (F6). */
class StaleTipTest {
    private class Setup(val r: LedgerRig) {
        val tx = r.pay(0, 0, 40_000, mine = true)
        val height = r.chain.placed.getValue(tx.txidHex()).height
        init { repeat(3) { r.chain.mine(emptyList()) } }
        val tip = r.chain.store.tipHeight
        val address = r.address(0, 0)
        val second = r.rig.spreader.ranked(address)[1].endpoints[0].host
        val coin = CheckCoin(tx.txidHex(), 0, 40_000, address, height, setOf(r.rig.spreader.primary(address).id))
        fun reply(h: Int, at: Int) = Reply.Result("""{"height":$h,"hex":"${Hex.encode(r.chain.store.header(at)!!.raw)}"}""")
        fun tipOfSecond(h: Int, at: Int) { r.rig.lie = { m, _, host -> if (m == "blockchain.headers.subscribe" && host == second) reply(h, at) else null } }
        fun run(allowOne: Boolean = false) = SecondOperatorCheck.run(r.rig.engine, listOf(coin), allowOne, r.held())
    }

    private fun setup(body: Setup.() -> Unit) = LedgerRig().use { r -> Setup(r).body() }

    @Test
    fun `an operator at our tip, or one block behind, is believed`() = setup {
        assertEquals(4, tip)
        assertEquals(SpendCheckResult.Clear, run())
        tipOfSecond(tip - 1, tip - 1)
        assertEquals(SpendCheckResult.Clear, run())
    }

    @Test
    fun `an operator two blocks behind is not believed, and the next rank is asked`() = setup {
        tipOfSecond(tip - 2, tip - 2)
        assertEquals(SpendCheckResult.CannotCheck, run())
        assertEquals(SpendCheckResult.Clear, run(allowOne = true))
        assertTrue(r.rig.requests.any { it.method == ChainRig.UNSPENT && it.host != second && it.host != r.rig.spreader.primary(address).endpoints[0].host })
    }

    @Test
    fun `a tip header at our height that is not ours is not believed`() = setup {
        tipOfSecond(tip, tip - 1)
        assertEquals(SpendCheckResult.CannotCheck, run())
    }

    @Test
    fun `a tip above ours is accepted, and a tip that cannot be had is not believed`() = setup {
        tipOfSecond(tip + 5, tip)
        assertEquals(SpendCheckResult.Clear, run())
        r.rig.lie = { m, _, host -> if (m == "blockchain.headers.subscribe" && host == second) Reply.Error(1, "no") else null }
        assertEquals(SpendCheckResult.CannotCheck, run())
        r.rig.lie = { m, _, host -> if (m == "blockchain.headers.subscribe" && host == second) Reply.Disconnect else null }
        assertEquals(SpendCheckResult.CannotCheck, run())
    }

    @Test
    fun `no held tip is cannot check, and a stale answer is a stale failure`() = setup {
        assertEquals(SpendCheckResult.CannotCheck, SecondOperatorCheck.run(r.rig.engine, listOf(coin), false, null))
        tipOfSecond(tip - 3, tip - 3)
        val pass = r.rig.engine.newPass()
        val report = pass.unspent(listOf(address), Purpose.PRE_SPEND, 1, null, freshEnough(r.held()))
        pass.close()
        val answer = report.answers.getValue(address).single()
        assertIs<UnspentAnswer.Failed>(answer)
        assertEquals(FailReason.STALE, answer.reason)
    }

    @Test
    fun `a block announced after the subscribe does not break the next call, because the connection is dropped`() = setup {
        val last = HashMap<String, String>()
        r.rig.lie = { m, _, host ->
            val before = last.put(host, m)
            if (before == "blockchain.headers.subscribe" && m != "server.version")
                Reply.Raw("""{"jsonrpc":"2.0","method":"blockchain.headers.subscribe","params":[{"height":9,"hex":"00"}]}""".toByteArray()) else null
        }
        val pass = r.rig.engine.newPass()
        val first = pass.unspent(listOf(address), Purpose.PRE_SPEND, 1, null) { true }
        assertIs<UnspentAnswer.Listed>(first.answers.getValue(address).single())
        // the same operator on the same circuit: the connection that was subscribed must not be the one used
        val used = r.rig.requests.last { it.method == ChainRig.UNSPENT && it.host == second }
        val operator = r.rig.spreader.ranked(address)[1]
        val again = pass.withClient(operator, used.circuit) { it.unspent(Scripthash.ofScript(r.script(0, 0))) }
        pass.close()
        assertEquals(1, again.size)
    }
}
