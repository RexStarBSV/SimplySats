// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.vault.DeviceSeal
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Opening many records asks the secure hardware for the seal root once, and every record is still checked on its own. */
class DeviceSealBatchTest {
    @Test
    fun manyRecordsInOneBatchAskForTheRootOnce() {
        val keys = SoftKeys()
        val seal = DeviceSeal(keys)
        val records = (1..6).map { DeviceSeal.scan("w$it") }
        val files = records.mapIndexed { i, r -> seal.seal(r, "state $i".toByteArray()) }
        val before = keys.macs
        records.forEachIndexed { i, r -> assertIs<DeviceSeal.Opened.Ok>(seal.open(r, files[i])) }
        assertEquals(6, keys.macs - before, "one HMAC per record without a batch")
        val mid = keys.macs
        seal.batch {
            records.forEachIndexed { i, r ->
                val o = assertIs<DeviceSeal.Opened.Ok>(seal.open(r, files[i]))
                assertContentEquals("state $i".toByteArray(), o.payload)
            }
        }
        assertEquals(1, keys.macs - mid, "one HMAC for the whole batch")
    }

    @Test
    fun aRecordOfAnotherWalletIsStillRefusedInsideABatch() {
        val keys = SoftKeys()
        val seal = DeviceSeal(keys)
        val a = DeviceSeal.scan("a"); val b = DeviceSeal.scan("b")
        val fa = seal.seal(a, "A".toByteArray())
        seal.batch { assertIs<DeviceSeal.Opened.Damaged>(seal.open(b, fa)) }
    }

    @Test
    fun theRootIsNotKeptAfterTheBatch() {
        val keys = SoftKeys()
        val seal = DeviceSeal(keys)
        val r = DeviceSeal.scan("w")
        val f = seal.seal(r, "x".toByteArray())
        seal.batch { seal.open(r, f) }
        val before = keys.macs
        seal.open(r, f)
        assertEquals(1, keys.macs - before)
    }
}
