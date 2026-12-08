// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.WatchOnlyScan.Complete
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan.Incomplete
import io.github.rexstarbsv.simplysats.core.WatchOnlyScan.State
import io.github.rexstarbsv.simplysats.core.electrum.Reply
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A watch-only account's scan against ElectrumX servers (the production [io.github.rexstarbsv.simplysats.core.electrum.ElectrumAddressSource]
 * over three fake operators, each round through the lookup engine's buckets) serving regtest blocks this test mines with its own
 * transactions, so every branch they serve folds to a header the store really holds: the gap found in rounds (the mempool
 * counting as use), the depth carried from pass to pass, change found, spent coins dropped (with change back or none),
 * the mempool, the unproven and the immature told apart, servers that lie, invent or stall never making a coin CONFIRMED
 * or a pass Complete, a change of chain taking a proof back, and a coin below the store's pack proven through the ladder's
 * older headers.
 */
class WatchOnlyScanTest {

    private val account = Bip32.fromSeed(ByteArray(32) { (it * 13 + 1).toByte() })
        .derivePath(listOf(44 + Bip32.HARDENED, Bip32.HARDENED, Bip32.HARDENED))
    private val xpub = account.xpub()
    private val version = Address.P2PKH_TESTNET

    private fun script(chain: Long, index: Long) = TxBuilder.p2pkhScript(account.child(chain).child(index).pubKey)
    private fun sh(chain: Long, index: Long) = ChainRig.scripthashOf(script(chain, index))
    private val other = byteArrayOf(0x76, 0xa9.toByte(), 0x14) + ByteArray(20) { 9 } + byteArrayOf(0x88.toByte(), 0xac.toByte())

    private class Rig(val chain: TestChain, val fake: ChainRig)

    private fun rig(block: (Rig) -> Unit) {
        val chain = TestChain(Chain.REGTEST.startStore())
        ChainRig(chain).use { block(Rig(chain, it)) }
    }

    private fun scan(r: Rig, seed: Long = 7) = WatchOnlyScan(r.fake.source(), r.chain.store, xpub, version, random = java.util.Random(seed))

    /** A pack starting above every block mined so far, as a phone's starts above an old wallet's coins, and the ladder below it. */
    private fun packAbove(r: Rig): Pair<HeaderStore, List<ByteArray>> {
        val base = r.chain.store.tipHeight + 1
        repeat(50) { r.chain.mine(emptyList()) }
        val ladder = (0..(base - 1) / OlderHeaders.STEP).map { r.chain.store.header(it * OlderHeaders.STEP)!!.hash() }
        return HeaderStore(base, r.chain.store.headersFrom(base)) to ladder
    }

    /** The operators refuse older headers, so a segment comes from the header feed (the fallback). */
    private val noSegments: (String, List<Any?>, String) -> Reply? = { m, _, _ -> if (m == ChainRig.HEADERS) Reply.Error(2) else null }

    private fun proofsAsked(r: Rig) = r.fake.count(ChainRig.MERKLE)

    private fun historyOf(vararg rows: Pair<String, Int>) =
        Reply.Result(rows.joinToString(",", "[", "]") { (txid, height) -> """{"height":$height,"tx_hash":"$txid"}""" })

    /** Funds receive 0, 3, 22 and 45 and change 1; r22's funding is last in a block of six (a duplicate above the leaves in its path). */
    private fun funded(r: Rig): Map<String, Tx> {
        val txs = mapOf(
            "r0" to payment(1, listOf(script(0, 0) to 100_000L)),
            "r3" to payment(2, listOf(script(0, 3) to 50_000L)),
            "r22" to payment(3, listOf(script(0, 22) to 20_000L, other to 1L)),
            "r45" to payment(4, listOf(script(0, 45) to 10_000L)),
            "c1" to payment(5, listOf(script(1, 1) to 5_000L)),
        )
        r.fake.add(*txs.values.toTypedArray())
        r.chain.mine(listOf(txs.getValue("r0"), txs.getValue("r45")))
        r.chain.mine(listOf(payment(90, listOf(other to 1L)), payment(91, listOf(other to 1L)), txs.getValue("c1"), txs.getValue("r3"),
                            txs.getValue("r22")))
        return txs
    }

    @Test
    fun `the gap is found in rounds, change too, and a coin past the gap is not`() = rig { r ->
        val txs = funded(r)
        assertEquals(5, r.chain.placed.getValue(txs.getValue("r22").txidHex()).index)          // last of six: duplicates above the leaves
        val result = assertIs<Complete>(scan(r).pass())
        assertEquals(setOf("r0" to 0L, "r3" to 3L, "r22" to 22L, "c1" to 1L),
            result.coins.map { c -> txs.entries.first { it.value.txidHex() == c.txid }.key to c.index }.toSet())
        assertTrue(result.coins.all { it.state == State.CONFIRMED })
        assertEquals(175_000L, result.confirmedSats)
        assertEquals(0L, result.pendingSats)
        assertEquals(22L, result.usedReceive); assertEquals(1L, result.usedChange); assertEquals(23L, result.nextReceive)
        // Receiving 0 to 42 (20 past 22) and change 0 to 21 (20 past 1), each asked once; 45 never.
        val asked = r.fake.historiesAsked()
        assertEquals(asked.size, asked.toSet().size)
        assertEquals(((0L..42L).map { sh(0, it) } + (0L..21L).map { sh(1, it) }).toSet(), asked.toSet())
        assertFalse(sh(0, 45) in asked)
        // Shuffled within each round: not the order they were derived in.
        assertTrue(asked.take(40) != (0L..19L).map { sh(0, it) } + (0L..19L).map { sh(1, it) })
        assertEquals(setOf(0L, 3L, 22L, 45L).filter { it <= 42 }.toSet(), result.usedReceiveIndices)
        assertEquals(setOf(1L), result.usedChangeIndices)
        // Nothing that prints a coin or an entry carries its txid.
        assertFalse(result.toString().contains(txs.getValue("r0").txidHex()))
        assertFalse(AddressSource.Entry(txs.getValue("r0").txidHex(), 1).toString().contains(txs.getValue("r0").txidHex()))
    }

    @Test
    fun `the source counts every byte of every reply it reads, the version replies and the errors too`() = rig { r ->
        funded(r)
        r.fake.lie = { m, p, _ -> if (m == ChainRig.TX && p[0] == "00".repeat(32)) Reply.Error(2) else null }
        val source = r.fake.source()
        val before = source.bytesRead
        assertIs<Complete>(WatchOnlyScan(source, r.chain.store, xpub, version, random = java.util.Random(2)).pass())
        assertTrue(source.bytesRead > 0)
        assertEquals(r.fake.replyBytes.get(), source.bytesRead - before)
        assertEquals(r.fake.replyBytes.get(), r.fake.engine.bytesRead)
    }

    @Test
    fun `an address with only a mempool payment counts as used`() = rig { r ->
        val r3 = payment(10, listOf(script(0, 3) to 1_000L))
        val r23 = payment(11, listOf(script(0, 23) to 2_000L))           // mempool only
        val r40 = payment(12, listOf(script(0, 40) to 3_000L))           // found only through 23
        r.fake.add(r3, r23, r40)
        r.chain.mine(listOf(r3, r40))
        val result = assertIs<Complete>(scan(r).pass())
        assertEquals(setOf(3L, 23L, 40L), result.coins.map { it.index }.toSet())
        assertEquals(State.UNCONFIRMED, result.coins.single { it.index == 23L }.state)
        // Changed with the walk rule: 40 is proven but 37 past the proven 3 (the mempool payment at 23 proves nothing), so it
        // shows as a coin and moves neither the depth nor the address: at most 3 + 20 away.
        assertEquals(3L, result.knownReceive)
        assertEquals(22L, result.usedReceive)
    }

    @Test
    fun `a spent coin is dropped, with its change back or without, and the mempool is unconfirmed until mined`() = rig { r ->
        val txs = funded(r)
        val scan = scan(r)
        scan.pass()
        val spend = spending(listOf(txs.getValue("r0").txidHex() to 0), listOf(other to 60_000L, script(1, 2) to 39_000L))
        r.fake.add(spend)
        val pending = assertIs<Complete>(scan.pass())
        assertFalse(pending.coins.any { it.txid == txs.getValue("r0").txidHex() })
        val change = pending.coins.single { it.txid == spend.txidHex() }
        assertEquals(listOf(1L, 2L, 39_000L), listOf(change.chain, change.index, change.sats))
        assertEquals(State.UNCONFIRMED, change.state)
        assertEquals(75_000L, pending.confirmedSats); assertEquals(39_000L, pending.pendingSats)
        assertEquals(-100_000L + 39_000L, pending.transactions.single { it.txid == spend.txidHex() }.delta)
        r.chain.mine(listOf(spend))
        val mined = assertIs<Complete>(scan.pass())
        assertEquals(State.CONFIRMED, mined.coins.single { it.txid == spend.txidHex() }.state)
        assertEquals(114_000L, mined.confirmedSats)
        // A spend that sends nothing back: only "it spends a coin of ours" keeps it, and the coin goes.
        val away = spending(listOf(txs.getValue("r3").txidHex() to 0), listOf(other to 49_000L))
        r.fake.add(away)
        val after = assertIs<Complete>(scan.pass())
        assertFalse(after.coins.any { it.txid == txs.getValue("r3").txidHex() })
        assertEquals(64_000L, after.confirmedSats)
    }

    @Test
    fun `a transaction listed with two heights takes the mined one, whatever order the histories come in`() = rig { r ->
        val both = payment(20, listOf(script(0, 0) to 1_000L, script(0, 3) to 2_000L))
        r.fake.add(both)
        val height = r.chain.mine(listOf(both))
        r.fake.lie = { m, p, _ -> if (m == ChainRig.HISTORY && p[0] == sh(0, 3)) historyOf(both.txidHex() to 0) else null }
        for (seed in 1L..8L) {
            val result = assertIs<Complete>(scan(r, seed).pass())
            assertTrue(result.coins.all { it.state == State.CONFIRMED && it.height == height }, "seed $seed")
        }
    }

    @Test
    fun `a coinbase's coin waits a hundred blocks`() = rig { r ->
        val reward = Tx(1, listOf(Tx.Input(ByteArray(32), 0xffffffffL, byteArrayOf(0x51, 0x51), 0xffffffffL)),
            listOf(Tx.Output(5_000_000_000L, script(0, 5))), 0)
        r.fake.add(reward)
        val height = r.chain.mine(listOf(reward))
        val scan = scan(r)
        assertEquals(State.IMMATURE, assertIs<Complete>(scan.pass()).coins.single().state)
        repeat(98) { r.chain.mine(emptyList()) }
        assertEquals(height + 98, r.chain.store.tipHeight)                                  // 99 deep
        assertEquals(State.IMMATURE, assertIs<Complete>(scan.pass()).coins.single().state)
        r.chain.mine(emptyList())
        val ripe = assertIs<Complete>(scan.pass())
        assertEquals(State.CONFIRMED, ripe.coins.single().state)
        assertEquals(5_000_000_000L, ripe.confirmedSats)
    }

    @Test
    fun `a source that lies about a height or a proof never makes a coin confirmed`() = rig { r ->
        val txs = funded(r)
        val r3 = txs.getValue("r3").txidHex()
        val height = r.chain.placed.getValue(r3).height
        val siblingOf = r.chain.placed.entries.first { it.value.height == height && it.key != r3 }.key
        fun history(h: Int) = { m: String, p: List<Any?>, _: String -> if (m == ChainRig.HISTORY && p[0] == sh(0, 3)) historyOf(r3 to h) else null }
        fun merkle(json: String?) = { m: String, p: List<Any?>, _: String ->
            if (m == ChainRig.MERKLE && p[0] == r3) (if (json == null) Reply.Error(2) else Reply.Result(json)) else null
        }
        for ((what, lie) in listOf<Pair<String, (String, List<Any?>, String) -> Reply?>>(
            "a height one off" to history(height - 1),
            "a height above the store's tip" to history(height + 5),
            "no proof yet" to merkle(null),
            "another transaction's proof" to merkle(r.fake.merkleJson(siblingOf)),
            "a proof that folds elsewhere" to merkle(r.fake.merkleJson(r3) { it[0] = "11".repeat(32) }),
            "a proof naming another block" to merkle(r.fake.merkleJson(r3).replace("\"block_height\":$height", "\"block_height\":${height + 1}")),
            "a proof that is not one" to merkle("{\"pos\":\"x\"}"),
        )) {
            r.fake.lie = lie
            val result = assertIs<Complete>(scan(r).pass(), what)                // a proof missing hides no coin
            assertEquals(State.UNPROVEN, result.coins.single { it.txid == r3 }.state, what)
            assertEquals(125_000L, result.confirmedSats, what)
        }
    }

    @Test
    fun `a branch that does not fold marks its source and another operator is asked`() = rig { r ->
        val txs = funded(r)
        val r3 = txs.getValue("r3").txidHex()
        val bent = r.fake.merkleJson(r3) { it[0] = "11".repeat(32) }
        val source = r.fake.source()
        // Only the operator that lists r3 first sends the bent branch; the others are honest.
        val liar = r.fake.spreader.primary(Address.p2pkh(account.child(0).child(3).pubKey, version))
        val liarHost = liar.endpoints.first().host
        r.fake.lie = { m, p, host -> if (m == ChainRig.MERKLE && p[0] == r3 && host == liarHost) Reply.Result(bent) else null }
        val result = assertIs<Complete>(WatchOnlyScan(source, r.chain.store, xpub, version, random = java.util.Random(3)).pass())
        assertEquals(State.CONFIRMED, result.coins.single { it.txid == r3 }.state)
        assertEquals(setOf(liar.id), source.badSources.keys)
        val hosts = r.fake.requests.filter { it.method == ChainRig.MERKLE && it.first == r3 }.map { it.host }
        assertEquals(liarHost, hosts.first())
        assertTrue(hosts.size >= 2 && hosts.drop(1).none { it == liarHost })
    }

    @Test
    fun `a history or a transaction that cannot be read gives no coins, never a half-read balance`() = rig { r ->
        val txs = funded(r)
        r.fake.lie = { m, p, _ -> if (m == ChainRig.HISTORY && p[0] == sh(0, 3)) Reply.Error(503) else null }
        assertIs<Incomplete>(scan(r).pass())
        r.fake.lie = { m, p, _ -> if (m == ChainRig.TX && p[0] == txs.getValue("r22").txidHex()) Reply.Result("\"" + txs.getValue("r45").toHex() + "\"") else null }
        assertIs<Incomplete>(scan(r).pass())
        // A spend whose own hex cannot be read: the coin it spends is not shown as still there.
        r.fake.lie = { _, _, _ -> null }
        val scan = scan(r)
        assertIs<Complete>(scan.pass())
        val away = spending(listOf(txs.getValue("r0").txidHex() to 0), listOf(other to 99_000L))
        r.fake.add(away)
        r.fake.lie = { m, p, _ -> if (m == ChainRig.TX && p[0] == away.txidHex()) Reply.Error(500) else null }
        assertIs<Incomplete>(scan.pass())
        r.fake.lie = { _, _, _ -> null }
        assertEquals(75_000L, assertIs<Complete>(scan.pass()).confirmedSats)
    }

    @Test
    fun `a pass over the transaction count sheds the longest addresses first, whatever their size, and still reads every coin`() = rig { r ->
        funded(r)
        // 8 addresses, each paid 6 times and each payment spent again: 12 lines an address, no coin left on any
        val pays = (0 until 8).flatMap { a -> (0 until 6).map { k -> payment(900 + a * 10 + k, listOf(script(0, 20L + a) to 1_000L)) } }
        r.fake.add(*pays.toTypedArray())
        r.chain.mine(pays)
        val spends = pays.map { spending(listOf(it.txidHex() to 0), listOf(other to 900L)) }
        r.fake.add(*spends.toTypedArray())
        r.chain.mine(spends)
        val full = assertIs<Complete>(scan(r).pass())
        val baseline = full.confirmedSats
        // every address is under the floor of 100 lines: the count alone is over the limit, by 15
        val limit = full.transactions.size - 15
        r.fake.requests.clear()
        val done = assertIs<Complete>(WatchOnlyScan(r.fake.source(), r.chain.store, xpub, version, maxTxs = limit, random = java.util.Random(7)).pass())
        val shed = r.fake.requests.filter { it.method == ChainRig.UNSPENT }.map { it.first }.toSet().size
        assertTrue(shed in 1..3, "only what exceeds the budget is shed: $shed addresses")
        assertEquals(baseline, done.confirmedSats)
        assertTrue(done.setAside.isEmpty(), "each shed address was read by its unspent list")
    }

    @Test
    fun `the round limit leaves a pass incomplete, and the next pass carries on from the depth found`() = rig { r ->
        val funds = listOf(15L, 30L, 45L).map { payment(30 + it.toInt(), listOf(script(0, it) to 1_000L)) }
        r.fake.add(*funds.toTypedArray())
        r.chain.mine(funds)
        val scan = WatchOnlyScan(r.fake.source(), r.chain.store, xpub, version, maxRounds = 2)
        val first = assertIs<Incomplete>(scan.pass())                      // 0-19, then 20-35; 36-50 is a third round
        assertEquals(30L, first.knownReceive)                               // what it found is proven all the same
        val second = assertIs<Complete>(scan.pass())                       // 0-50 at once, then 51-65
        assertEquals(setOf(15L, 30L, 45L), second.coins.map { it.index }.toSet())
        // The depth a restarted app gives back is where a new scan starts.
        val restarted = WatchOnlyScan(r.fake.source(), r.chain.store, xpub, version, maxRounds = 2, knownUsed = second.knownReceive to second.knownChange)
        assertIs<Complete>(restarted.pass())
    }

    @Test
    fun `a source that invents or stalls is held to a pass's limits, and only what concerns the account is kept`() = rig { r ->
        val txs = funded(r)
        val r0 = txs.getValue("r0").txidHex()
        val junk = (0 until 20).map { payment(500 + it, listOf(other to 1L)) }
        val fakes = (0 until 3).map { payment(600 + it, listOf(script(0, 0) to 1L)) }        // invented, paying the account
        r.fake.add(*(junk + fakes).toTypedArray())
        fun history(extra: List<Tx>) = historyOf(*(listOf(r0 to r.fake.heightOf(r0)) + extra.map { it.txidHex() to 0 }).toTypedArray())
        var listed: List<Tx> = junk + fakes
        r.fake.lie = { m, p, _ -> if (m == ChainRig.HISTORY && p[0] == sh(0, 0)) history(listed) else null }
        val scan = scan(r)
        assertEquals(175_000L, assertIs<Complete>(scan.pass()).confirmedSats)
        scan.pass()
        fun fetched(tx: Tx) = r.fake.count(ChainRig.TX, tx.txidHex())
        assertTrue(junk.all { fetched(it) == 2 }, "junk was not kept between passes")
        assertTrue(fakes.all { fetched(it) == 1 }, "what pays the account is kept while it is listed")
        listed = emptyList(); scan.pass()                                  // no longer listed: let go of
        listed = fakes; scan.pass()
        assertTrue(fakes.all { fetched(it) == 2 }, "a transaction no longer listed was kept")
        assertEquals(1, r.fake.count(ChainRig.TX, r0))
        // The limits: transactions listed, bytes read, and time.
        listed = junk + fakes
        // over the count, the longest address is read by its unspent list instead: the pass completes
        assertIs<Complete>(WatchOnlyScan(r.fake.source(), r.chain.store, xpub, version, maxTxs = 10).pass())
        assertIs<Incomplete>(WatchOnlyScan(r.fake.source(), r.chain.store, xpub, version, maxPassBytes = 500).pass())
        var clock = 0L
        assertIs<Incomplete>(WatchOnlyScan(r.fake.source(), r.chain.store, xpub, version, passDeadlineMs = 5,
            nanoTime = { clock += 1_000_000; clock }).pass())
        // Called off (the app left the front): it stops before asking anything more.
        val asked = r.fake.requests.size
        assertIs<Incomplete>(WatchOnlyScan(r.fake.source(), r.chain.store, xpub, version, cancelled = { true }).pass())
        assertEquals(asked, r.fake.requests.size)
    }

    @Test
    fun `a receipt swept since still moves the depth, so an address once paid is not handed out again`() = rig { r ->
        // Receiving 0 to 24 each paid in a block, then all swept elsewhere with nothing back.
        val receipts = (0L..24L).map { payment(800 + it.toInt(), listOf(script(0, it) to 1_000L)) }
        r.fake.add(*receipts.toTypedArray())
        r.chain.mine(receipts)
        val sweep = spending(receipts.map { it.txidHex() to 0 }, listOf(other to 24_000L))
        r.fake.add(sweep)
        r.chain.mine(listOf(sweep))
        val scan = scan(r)
        val first = assertIs<Complete>(scan.pass())
        assertTrue(first.coins.isEmpty())
        assertEquals(24L, first.knownReceive)
        assertEquals(25L, first.nextReceive)
        assertFalse(first.beyondProven)
        // Changed with the walk rule: the highest receipt in reach first (19, as far as -1 + 20 reaches), then 24 from there;
        // the rest cannot move the depth; their rows (no coin) are proven, at most MAX_ROW_PROOFS a pass.
        assertEquals(2 + WatchOnlyScan.MAX_ROW_PROOFS, proofsAsked(r))
        // A later pass, and one after a restart from the depth handed back: the same depth, and the rows left are proven.
        assertEquals(25L, assertIs<Complete>(scan.pass()).nextReceive)
        assertEquals(2 + 24, proofsAsked(r))
        val again = assertIs<Complete>(WatchOnlyScan(r.fake.source(), r.chain.store, xpub, version,
            knownUsed = first.knownReceive to first.knownChange).pass())
        assertEquals(25L, again.nextReceive)
        assertTrue(proofsAsked(r) <= 2 + 24 + WatchOnlyScan.MAX_ROW_PROOFS + 2)
    }

    @Test
    fun `an imported account's first pass proves its depth before its coins, so no paid address is handed out`() = rig { r ->
        // Below the pack: a coin at receiving 0 to 3, each in a segment of its own, then receipts at 4
        // to 44 in a fifth, swept since; four segments a pass.
        val coins = (0L..3L).map { payment(500 + it.toInt(), listOf(script(0, it) to 1_000L)) }
        val receipts = (4L..44L).map { payment(600 + it.toInt(), listOf(script(0, it) to 1_000L)) }
        r.fake.add(*(coins + receipts).toTypedArray())
        for (tx in coins) { repeat(1_000) { r.chain.mine(emptyList()) }; r.chain.mine(listOf(tx)) }
        repeat(1_000) { r.chain.mine(emptyList()) }
        r.chain.mine(receipts)
        val sweep = spending(receipts.map { it.txidHex() to 0 }, listOf(other to 40_000L))
        r.fake.add(sweep)
        r.chain.mine(listOf(sweep))
        val (pack, ladder) = packAbove(r)
        HeaderFeedFake { r.chain.store.header(it) }.use { headers ->
            val scan = WatchOnlyScan(r.fake.source(), pack, xpub, version, older = OlderHeaders(ladder, pack) to headers.headers)
            val first = assertIs<Complete>(scan.pass())
            assertEquals(44L, first.knownReceive)
            assertEquals(45L, first.nextReceive)
            assertFalse(first.beyondProven)
            assertEquals(3, first.coins.count { it.state == State.CONFIRMED })   // the coins take what segments are left
            val second = assertIs<Complete>(scan.pass())
            assertTrue(second.coins.all { it.state == State.CONFIRMED }, "${second.coins}")
        }
    }

    @Test
    fun `an old coin's segment is not asked for again once its proof folds, and a proof waits for its segment`() = rig { r ->
        r.fake.lie = noSegments
        // Six coins below the pack, each in a segment of its own, on a phone holding four segments.
        val coins = (0L..5L).map { payment(700 + it.toInt(), listOf(script(0, it) to 1_000L)) }
        r.fake.add(*coins.toTypedArray())
        for (tx in coins) { repeat(1_000) { r.chain.mine(emptyList()) }; r.chain.mine(listOf(tx)) }
        val (pack, ladder) = packAbove(r)
        HeaderFeedFake { r.chain.store.header(it) }.use { headers ->
            val scan = WatchOnlyScan(r.fake.source(), pack, xpub, version,
                older = OlderHeaders(ladder, pack, maxSegments = 4) to headers.headers)
            val first = assertIs<Complete>(scan.pass())
            assertEquals(4, headers.paths.size)
            assertEquals(6, proofsAsked(r))
            assertEquals(2, first.coins.count { it.state == State.UNPROVEN })
            // The two left kept their proofs for their segments: none is asked for again.
            val second = assertIs<Complete>(scan.pass())
            assertTrue(second.coins.all { it.state == State.CONFIRMED }, "${second.coins}")
            assertEquals(6, headers.paths.size)
            assertEquals(6, proofsAsked(r))
            // Proven below the pack, where the ladder fixes every header: nothing more, pass after pass,
            // though two of the six segments are no longer held.
            repeat(5) { assertTrue(assertIs<Complete>(scan.pass()).coins.all { it.state == State.CONFIRMED }) }
            assertEquals(6, headers.paths.size)
            assertEquals(6, proofsAsked(r))
        }
    }

    @Test
    fun `invented payments that stay listed are held to a pass's bytes, cached or not`() = rig { r ->
        val r0 = funded(r).getValue("r0").txidHex()
        val listed = ArrayList<Tx>()
        r.fake.lie = { m, p, _ ->
            if (m == ChainRig.HISTORY && p[0] == sh(0, 0)) historyOf(*(listOf(r0 to r.fake.heightOf(r0)) + listed.map { it.txidHex() to 0 }).toTypedArray())
            else null
        }
        val scan = WatchOnlyScan(r.fake.source(), r.chain.store, xpub, version, maxHeldBytes = 2_000)
        var incompleteAt = -1
        for (pass in 1..30) {
            val fakes = (0 until 4).map { payment(1_000 * pass + it, listOf(script(0, 0) to 1L)) }
            r.fake.add(*fakes.toTypedArray()); listed.addAll(fakes)
            if (scan.pass() is Incomplete) { incompleteAt = pass; break }
        }
        // Each made-up payment is about 85 bytes: the pass stops, Incomplete, before they pass the cap.
        assertTrue(incompleteAt in 2..8, "incomplete at pass $incompleteAt")
    }

    @Test
    fun `the depth kept moves only on proven coins, and the address handed out stays within the gap`() = rig { r ->
        val real = payment(70, listOf(script(0, 3) to 1_000L))
        r.fake.add(real)
        r.chain.mine(listOf(real))
        // A source that claims an invented, unmined payment to every address it is asked about
        // (later, only to receiving addresses up to 60, so a pass can end).
        val invented = HashMap<String, Tx>()
        var claimed: (String) -> Boolean = { true }
        val scripts = (0L..200L).associate { sh(0, it) to script(0, it) } + (0L..200L).associate { sh(1, it) to script(1, it) }
        val upTo60 = (0L..60L).map { sh(0, it) }.toSet()
        r.fake.lie = { m, p, _ ->
            val a = p.firstOrNull() as? String
            if (m != ChainRig.HISTORY || a == null) null
            else if (!claimed(a)) (if (a == sh(0, 3)) null else Reply.Result("[]"))
            else {
                val fake = invented.getOrPut(a) { payment(80_000 + invented.size, listOf(scripts.getValue(a) to 1L)).also { r.fake.add(it) } }
                historyOf(*(listOf(fake.txidHex() to 0) + (if (a == sh(0, 3)) listOf(real.txidHex() to r.fake.heightOf(real.txidHex())) else emptyList())).toTypedArray())
            }
        }
        val scan = WatchOnlyScan(r.fake.source(), r.chain.store, xpub, version, maxRounds = 4)
        val pass = scan.pass()
        assertEquals(3L, pass.knownReceive)                                 // only the proven coin moves it
        assertEquals(-1L, pass.knownChange)
        // A complete pass with a source claiming up to 60 hands out the next address no further than
        // the gap past the proven depth: the last one a seed restore still finds.
        claimed = { it in upTo60 }
        val seen = assertIs<Complete>(WatchOnlyScan(r.fake.source(), r.chain.store, xpub, version).pass())
        assertEquals(3L + Keygen.GAP_LIMIT - 1, seen.usedReceive)
        assertEquals(3L + Keygen.GAP_LIMIT, seen.nextReceive)
        assertEquals(3L, seen.knownReceive)
        assertTrue(seen.beyondProven)                                       // and says so, for the receive screen
    }

    @Test
    fun `a payment the source says is mined but cannot prove never moves the depth`() = rig { r ->
        val real = payment(71, listOf(script(0, 3) to 1_000L))
        r.fake.add(real)
        r.chain.mine(listOf(real))
        // An invented payment to receiving 10, listed in the real block's height: no proof folds for it.
        val invented = payment(81_000, listOf(script(0, 10) to 1L))
        r.fake.add(invented)
        val at = r.fake.heightOf(real.txidHex())
        r.fake.lie = { m, p, _ -> if (m == ChainRig.HISTORY && p[0] == sh(0, 10)) historyOf(invented.txidHex() to at) else null }
        val pass = assertIs<Complete>(scan(r).pass())
        assertEquals(3L, pass.knownReceive)                                 // the depth carried: proven coins only
        assertEquals(State.UNPROVEN, pass.coins.single { it.index == 10L }.state)
        assertEquals(11L, pass.nextReceive)                                 // the claim is within the gap, so the next address counts it
    }

    @Test
    fun `a coin's older headers are asked for only with its proof, each segment once a pass, four a pass`() = rig { r ->
        r.fake.lie = noSegments
        // Thirty coins in one old block, and one in each of six other old segments.
        val crowd = (0 until 30).map { payment(300 + it, listOf(script(0, 2) to 100L)) }
        val spread = (0 until 6).map { payment(400 + it, listOf(script(0, 4 + it.toLong()) to 100L)) }
        r.fake.add(*(crowd + spread).toTypedArray())
        r.chain.mine(crowd)
        for (tx in spread) { repeat(1_000) { r.chain.mine(emptyList()) }; r.chain.mine(listOf(tx)) }
        repeat(100) { r.chain.mine(emptyList()) }
        val top = r.chain.store.tipHeight
        val base = (top / 1_000) * 1_000 + 51                               // a pack starting above every coin
        val pack = HeaderStore(base, r.chain.store.headersFrom(base))
        val ladder = (0..(base - 1) / 1_000).map { r.chain.store.header(it * 1_000)!!.hash() }
        HeaderFeedFake { null }.use { failing ->                             // a source with nothing: every segment fails
            val older = OlderHeaders(ladder, pack)
            val one = assertIs<Complete>(WatchOnlyScan(r.fake.source(), pack, xpub, version, older = older to failing.headers).pass())
            assertTrue(one.coins.all { it.state == State.UNPROVEN })
            assertEquals(4, failing.paths.size, "segments asked: ${failing.paths}")
            assertEquals(failing.paths.size, failing.paths.toSet().size)
        }
        // With no proofs at all, no header is asked for.
        r.fake.lie = { m, _, _ -> if (m == ChainRig.MERKLE || m == ChainRig.HEADERS) Reply.Error(2) else null }
        HeaderFeedFake { r.chain.store.header(it) }.use { headers ->
            assertIs<Complete>(WatchOnlyScan(r.fake.source(), pack, xpub, version, older = OlderHeaders(ladder, pack) to headers.headers).pass())
            assertEquals(0, headers.paths.size)
        }
        // With proofs and a real source: four segments a pass, all proven over two passes.
        r.fake.lie = noSegments
        HeaderFeedFake { r.chain.store.header(it) }.use { headers ->
            val scan = WatchOnlyScan(r.fake.source(), pack, xpub, version, older = OlderHeaders(ladder, pack) to headers.headers)
            val first = assertIs<Complete>(scan.pass())
            assertEquals(4, headers.paths.size)
            assertTrue(first.coins.any { it.state == State.UNPROVEN })
            val second = assertIs<Complete>(scan.pass())
            assertTrue(second.coins.all { it.state == State.CONFIRMED }, "${second.coins}")
        }
    }

    @Test
    fun `coins that add up to more coins than there are are not believed`() = rig { r ->
        funded(r)
        val huge = (0 until 3).map { payment(700 + it, listOf(script(0, 5 + it.toLong()) to Tx.MAX_SATS)) }
        r.fake.add(*huge.toTypedArray())                                     // in the mempool, the source's word alone
        assertIs<Incomplete>(scan(r).pass())
    }

    @Test
    fun `a change of chain takes a proof back until a proof folds on the new chain`() = rig { r ->
        val txs = funded(r)
        val scan = scan(r)
        val r3 = txs.getValue("r3").txidHex()
        val before = r.chain.placed.getValue(r3).height
        assertEquals(State.CONFIRMED, assertIs<Complete>(scan.pass()).coins.single { it.txid == r3 }.state)
        val oldProof = r.fake.merkleJson(r3)
        // A heavier branch from that height without r3. A source that has not caught up still puts
        // r3 at its old height, with its old proof: the proof held is checked against the header now
        // held there, and neither it nor the one sent again folds to it.
        r.chain.fork(before, listOf(listOf(payment(92, listOf(other to 1L))), emptyList(), emptyList()))
        r.fake.lie = { m, p, _ ->
            when {
                m == ChainRig.HISTORY && p[0] == sh(0, 3) -> historyOf(r3 to before)
                m == ChainRig.MERKLE && p[0] == r3 -> Reply.Result(oldProof)
                else -> null
            }
        }
        assertEquals(State.UNPROVEN, assertIs<Complete>(scan.pass()).coins.single { it.txid == r3 }.state)
        // Caught up, it has r3 in the mempool ...
        r.fake.lie = { _, _, _ -> null }
        assertEquals(State.UNCONFIRMED, assertIs<Complete>(scan.pass()).coins.single { it.txid == r3 }.state)
        // ... and then in a block of its own on a heavier branch, at another height: proven again there.
        r.chain.fork(before, listOf(emptyList(), listOf(txs.getValue("r3")), emptyList(), emptyList()))
        val again = assertIs<Complete>(scan.pass()).coins.single { it.txid == r3 }
        assertEquals(State.CONFIRMED, again.state)
        assertEquals(before + 1, again.height)
    }

    @Test
    fun `a coin below the store's pack is proven through the ladder's older headers`() = rig { r ->
        r.fake.lie = noSegments
        val early = payment(40, listOf(script(0, 2) to 7_000L))
        r.fake.add(early)
        val height = r.chain.mine(listOf(early))
        repeat(2_100 - height) { r.chain.mine(emptyList()) }
        // A phone whose pack starts at 2,051, with rungs at 0, 1,000 and 2,000 of this chain.
        val pack = HeaderStore(2_051, r.chain.store.headersFrom(2_051))
        val ladder = listOf(0, 1_000, 2_000).map { r.chain.store.header(it)!!.hash() }
        HeaderFeedFake { r.chain.store.header(it) }.use { headers ->
            val without = assertIs<Complete>(WatchOnlyScan(r.fake.source(), pack, xpub, version).pass())
            assertEquals(State.UNPROVEN, without.coins.single().state)
            val older = OlderHeaders(ladder, pack)
            val with = assertIs<Complete>(WatchOnlyScan(r.fake.source(), pack, xpub, version, older = older to headers.headers).pass())
            assertEquals(State.CONFIRMED, with.coins.single().state)
            assertEquals(listOf("/v1/block_header/list/1?limit=1000"), headers.paths.toList())
        }
    }
}
