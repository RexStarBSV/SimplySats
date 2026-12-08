// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.scale

import io.github.rexstarbsv.simplysats.core.electrum.ElectrumClient
import io.github.rexstarbsv.simplysats.core.electrum.LimitExceeded
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The client-side half of predicted findings H1 and H2 (plan section 1.3): what ElectrumClient does with a history of 10,000
 * and 10,001 lines and with a transaction over its 3,000,000-byte cap. That the refusal then freezes every pass at INCOMPLETE
 * is the engine's behaviour and belongs to the lookup engine; this only shows the refusal itself.
 */
class ClientCapsScaleTest {
    private val chain = VirtualChain(1L)

    private fun history(lines: Int): ScaleOperator {
        val op = ScaleOperator(chain)
        op.custom = { method, _ ->
            if (method != "blockchain.scripthash.get_history") null
            else (1..lines).joinToString(",", "[", "]") { """{"height":1,"tx_hash":"%064x"}""".format(it) }
        }
        return op
    }

    private val scripthash = "ab".repeat(32)

    @Test
    fun `H-03 client, 10000 history lines are read and 10001 are refused`() {
        val ok = history(10_000)
        assertEquals(10_000, ElectrumClient(ok).history(scripthash).size)
        val over = history(10_001)
        assertFailsWith<LimitExceeded> { ElectrumClient(over).history(scripthash) }
        ScaleReport.record("H-03-client", "linesAtCap" to 10_000, "bytesAtCap" to ok.replyBytes, "bytesJustOver" to over.replyBytes)
    }

    @Test
    fun `H-07 client, a transaction of 3000001 bytes is refused whole`() {
        val op = ScaleOperator(chain)
        val hex = "00".repeat(3_000_001)
        op.custom = { method, _ -> if (method == "blockchain.transaction.get") "\"$hex\"" else null }
        assertFailsWith<LimitExceeded> { ElectrumClient(op).transaction("cd".repeat(32)) }
        ScaleReport.record("H-07-client", "replyBytes" to op.replyBytes)
    }
}
