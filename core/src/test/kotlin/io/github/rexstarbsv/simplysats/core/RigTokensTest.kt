// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.electrum.Traffic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The cause of a flaky "the wallet's circuits are not the sweep's": every engine a [ChainRig] made drew its circuit tokens from
 * the same seeded stream, so a sweep's engine and a restore's engine produced the very same tokens, and whether two of them met
 * at one position depended on which bucket thread drew first. The app's engines each hold a SecureRandom, so tokens never repeat
 * there; the rig now gives each engine a stream of its own.
 */
class RigTokensTest {
    @Test
    fun `engines of one rig never draw the same circuit token`() {
        ChainRig(TestChain(Chain.REGTEST.startStore())).use { rig ->
            val a = rig.engineOver(rig.net)
            val b = rig.engineOver(rig.net)
            val ta = List(300) { a.freshCircuit(Traffic.SWEEP).token }
            val tb = List(300) { b.freshCircuit(Traffic.RESTORE).token }
            assertEquals(300, ta.toSet().size)
            assertTrue(ta.intersect(tb.toSet()).isEmpty(), "two engines drew the same token")
        }
    }
}
