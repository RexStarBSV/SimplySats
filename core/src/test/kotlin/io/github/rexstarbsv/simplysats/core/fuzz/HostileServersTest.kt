// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.fuzz

import io.github.rexstarbsv.simplysats.core.AnvilHeaderSource
import io.github.rexstarbsv.simplysats.core.BlockHeader
import io.github.rexstarbsv.simplysats.core.Chain
import io.github.rexstarbsv.simplysats.core.ChainRig
import io.github.rexstarbsv.simplysats.core.Checkpoints
import io.github.rexstarbsv.simplysats.core.ElectrumHeaderSource
import io.github.rexstarbsv.simplysats.core.Endpoint
import io.github.rexstarbsv.simplysats.core.HeaderFeed
import io.github.rexstarbsv.simplysats.core.HeaderSync
import io.github.rexstarbsv.simplysats.core.Hex
import io.github.rexstarbsv.simplysats.core.LedgerRig
import io.github.rexstarbsv.simplysats.core.LoopbackServer
import io.github.rexstarbsv.simplysats.core.Route
import io.github.rexstarbsv.simplysats.core.Transport
import io.github.rexstarbsv.simplysats.core.data.SecondSourceOutcome
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import io.github.rexstarbsv.simplysats.core.net.NetworkGate
import io.github.rexstarbsv.simplysats.core.readRequest
import io.github.rexstarbsv.simplysats.core.send.CheckCoin
import io.github.rexstarbsv.simplysats.core.send.CoinVerdict
import io.github.rexstarbsv.simplysats.core.send.SecondOperatorCheck
import io.github.rexstarbsv.simplysats.core.send.SpendCheckResult
import io.github.rexstarbsv.simplysats.core.spending
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Part B of the scan: hostile servers that were only partly covered, as scripted fake servers. */
class HostileServersTest {
    private val genesis = BlockHeader.fromHex(Checkpoints.REGTEST_GENESIS)
    private val now = 1_296_688_602L + 3_000_000L

    private fun ByteArrayOutputStream.le(v: Long) { for (i in 0 until 4) write(((v ushr (8 * i)) and 0xff).toInt()) }

    private fun chain(n: Int, tag: Int, from: BlockHeader = genesis): List<BlockHeader> {
        val out = ArrayList<BlockHeader>()
        var prev = from
        repeat(n) { i ->
            var nonce = 0L
            while (true) {
                val raw = ByteArrayOutputStream().apply {
                    le(0x20000000); write(prev.hash()); write(ByteArray(32) { (tag + i + it).toByte() }); le(prev.time + 1); le(0x207fffffL); le(nonce)
                }.toByteArray()
                val h = BlockHeader(raw)
                if (h.meetsProofOfWork()) { prev = h; break }
                nonce++
            }
            out.add(prev)
        }
        return out
    }

    /** A batch as a lying source arranges it, from the honest chain [good] of 40 headers (heights 1 to 40). */
    private val good = chain(40, 1)
    private val other = chain(40, 500)

    private val lies: Map<String, (List<BlockHeader>) -> List<BlockHeader>> = mapOf(
        "two headers swapped" to { l -> l.toMutableList().also { val t = it[10]; it[10] = it[11]; it[11] = t } },
        "the first two swapped" to { l -> l.toMutableList().also { val t = it[0]; it[0] = it[1]; it[1] = t } },
        "the last two swapped" to { l -> l.toMutableList().also { val t = it[l.size - 1]; it[l.size - 1] = it[l.size - 2]; it[l.size - 2] = t } },
        "one header dropped" to { l -> l.filterIndexed { i, _ -> i != 15 } },
        "the first header dropped" to { l -> l.drop(1) },
        "one header repeated" to { l -> l.take(16) + l[15] + l.drop(16) },
        "the whole batch reversed" to { l -> l.reversed() },
        "a header of another chain in the middle" to { l -> l.take(20) + other[20] + l.drop(21) },
        "the tail from another chain" to { l -> l.take(25) + other.drop(25) },
    )

    // ── an ElectrumX-shaped server answering every batch with the arranged headers ─────────────

    private fun electrum(served: () -> List<BlockHeader>): Pair<LoopbackServer, () -> HeaderFeed> {
        val server = LoopbackServer.plain { s ->
            val inp = s.getInputStream().bufferedReader()
            val out = s.getOutputStream()
            inp.readLine(); val second = inp.readLine()
            val chain = served()
            val method = Regex("\"method\":\"([^\"]+)\"").find(second)!!.groupValues[1]
            val result = when (method) {
                "blockchain.headers.subscribe" -> "{\"height\":40,\"hex\":\"${Hex.encode(good.last().raw)}\"}"
                else -> {
                    val (start, count) = Regex("\\[(\\d+),(\\d+)\\]").find(second)!!.destructured
                    val rows = chain.drop(start.toInt() - 1).take(minOf(count.toInt(), 2016))
                    "{\"count\":${rows.size},\"hex\":\"${rows.joinToString("") { Hex.encode(it.raw) }}\",\"max\":2016}"
                }
            }
            out.write("{\"id\":1,\"result\":[\"ElectrumX 1.16\",\"1.4\"]}\n{\"id\":2,\"result\":$result}\n".toByteArray())
            out.flush()
        }
        return server to {
            ElectrumHeaderSource(Transport(tor = { null }, gate = NetworkGate.OPEN)) {
                Route(Endpoint.parse("http://127.0.0.1:${server.port}", allowLoopback = true), own = false, role = "headers")
            }
        }
    }

    private fun anvil(served: () -> List<BlockHeader>): Pair<LoopbackServer, () -> HeaderFeed> {
        val server = LoopbackServer.plain { s ->
            val (head, _) = readRequest(s.getInputStream())
            val path = head.substringAfter("GET ").substringBefore(" HTTP/1.1")
            val chain = served()
            val out = s.getOutputStream()
            if (path == "/headers/tip") {
                val body = "{\"height\":40,\"hash\":\"x\"}".toByteArray()
                out.write("HTTP/1.1 200 X\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray() + body)
            } else {
                val start = path.substringAfter("height=").substringBefore("&").toInt()
                val count = path.substringAfter("count=").toInt()
                val rows = chain.drop(start - 1).take(minOf(count, 2000))
                val body = rows.fold(ByteArray(0)) { a, h -> a + h.raw }
                out.write(("HTTP/1.1 200 X\r\nContent-Type: application/octet-stream\r\nX-Start-Height: $start\r\nX-Header-Count: ${rows.size}\r\n" +
                    "Content-Length: ${body.size}\r\n\r\n").toByteArray() + body)
            }
            out.flush()
        }
        return server to {
            AnvilHeaderSource(Transport(tor = { null }, gate = NetworkGate.OPEN)) {
                Route(Endpoint.parse("http://127.0.0.1:${server.port}", allowLoopback = true), own = false, role = "headers")
            }
        }
    }

    private fun refusedAndEmpty(make: (() -> List<BlockHeader>) -> Pair<LoopbackServer, () -> HeaderFeed>) {
        for ((label, lie) in lies) {
            val (server, feed) = make { lie(good) }
            server.use {
                val store = Chain.REGTEST.startStore()
                val e = assertFailsWith<IOException>(label) { HeaderSync.catchUp(store, feed(), now) }
                assertTrue(e.message!!.isNotEmpty(), label)
                // a prefix that links is taken by a store only as far as it links; nothing past a break, and never the lie itself
                for (h in 1..store.tipHeight) assertEquals(Hex.encode(good[h - 1].raw), Hex.encode(store.header(h)!!.raw), "$label: header $h is not the honest one")
                assertTrue(store.tipHeight < 40, "$label: the whole lie was taken")
            }
        }
    }

    @Test
    fun `an ElectrumX source that reorders, drops, repeats or swaps in headers of another chain is refused and never held`() = refusedAndEmpty(::electrum)

    @Test
    fun `an Anvil source that reorders, drops, repeats or swaps in headers of another chain is refused and never held`() = refusedAndEmpty(::anvil)

    @Test
    fun `an honest source of the same chain is taken whole, so the refusals above are the lies and not the fake`() {
        for (make in listOf(::electrum, ::anvil)) {
            val (server, feed) = make { good }
            server.use {
                val store = Chain.REGTEST.startStore()
                HeaderSync.catchUp(store, feed(), now)
                assertEquals(40, store.tipHeight)
            }
        }
    }

    // ── a second operator with a stale list ─────────────────────────────────────────────────────

    @Test
    fun `F6 a second operator that still lists a coin the chain has spent says it is unspent`() = LedgerRig().use { r ->
        val tx = r.pay(0, 0, 40_000, mine = true)
        val l = r.ledger()
        l.refresh()
        val coin = l.snapshot().state.coins.single()
        val address = r.address(0, 0)
        val second = l.checkEngine().spreader.ranked(address)[1].endpoints[0].host
        r.rig.add(spending(listOf(tx.txidHex() to 0), listOf(r.script(1, 5) to 39_000L)))
        // the operator answers from before the spend
        val stale = """[{"height":${coin.height},"tx_hash":"${coin.txid}","tx_pos":${coin.vout},"value":${coin.sats}}]"""
        r.rig.lie = { m, _, h -> if (m == ChainRig.UNSPENT && h == second) Reply.Result(stale) else null }
        val out = assertIs<SecondSourceOutcome.Checked>(l.checkWithSecondSource())
        // known limit: an operator that reports a fresh tip with an old list, or a spend only in the mempool, is not seen; the network refuses the spend at broadcast
        assertEquals(CoinVerdict.STILL_UNSPENT, out.rows.single().verdict)
    }

    @Test
    fun `F6 reproducer a coin the chain has spent is not reported unspent by a second operator that lags`() = LedgerRig().use { r ->
        val tx = r.pay(0, 0, 40_000, mine = true)
        val l = r.ledger()
        l.refresh()
        val coin = l.snapshot().state.coins.single()
        val second = l.checkEngine().spreader.ranked(r.address(0, 0))[1].endpoints[0].host
        val spend = spending(listOf(tx.txidHex() to 0), listOf(r.script(1, 5) to 39_000L))
        r.rig.add(spend)
        r.chain.mine(listOf(spend))
        repeat(2) { r.chain.mine(emptyList()) }
        // the operator answers from before the spend: its list and its tip are the old ones
        val stale = """[{"height":${coin.height},"tx_hash":"${coin.txid}","tx_pos":${coin.vout},"value":${coin.sats}}]"""
        val old = r.chain.store.header(coin.height)!!
        r.rig.lie = { m, _, h ->
            when {
                h != second -> null
                m == ChainRig.UNSPENT -> Reply.Result(stale)
                m == "blockchain.headers.subscribe" -> Reply.Result("""{"height":${coin.height},"hex":"${Hex.encode(old.raw)}"}""")
                else -> null
            }
        }
        val out = assertIs<SecondSourceOutcome.Checked>(l.checkWithSecondSource())
        assertEquals(CoinVerdict.UNKNOWN, out.rows.single().verdict)
        val c = CheckCoin(coin.txid, coin.vout, coin.sats, r.address(0, 0), coin.height, l.reportersOf(coin.txid, coin.vout))
        assertEquals(SpendCheckResult.CannotCheck, SecondOperatorCheck.run(l.checkEngine(), listOf(c), allowOne = false, held = l.heldTip()))
    }
}
