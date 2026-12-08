// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.check

import io.github.rexstarbsv.simplysats.core.Keygen
import io.github.rexstarbsv.simplysats.core.PHRASE_12
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.model.SealDetails
import io.github.rexstarbsv.simplysats.core.print.PageSeals
import io.github.rexstarbsv.simplysats.core.print.PrintStamp
import io.github.rexstarbsv.simplysats.core.vm.CheckMode
import io.github.rexstarbsv.simplysats.core.vm.InkanCheckerViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The Open in Inkan Checker button: the prefilled checker draws the very seal that was tapped. */
class CheckerPrefillTest {
    private val seals = InkanSealProvider()
    private val account = Keygen.account(PHRASE_12)
    private val address = Keygen.address(account, Keygen.RECEIVE, 0)

    private fun open(seal: Seal): CheckResult.Drawn {
        val vm = InkanCheckerViewModel { null }
        vm.prefill(assertNotNull(SealDetails(seal).checkerPrefill, "no prefill for ${seal.kind}"))
        return assertIs<CheckResult.Drawn>(vm.state.result)
    }

    @Test
    fun theWalletSealIsReproducedFromThePublicAccountKey() {
        val seal = seals.wallet(account.pubKey)
        val r = open(seal)
        assertEquals(seal.anchor, r.seal.anchor)
        assertEquals(seal.code, r.seal.code)
        assertEquals(CheckMode.ANY, InkanCheckerViewModel { null }.also { it.prefill(SealDetails(seal).checkerPrefill!!) }.state.mode)
    }

    @Test
    fun theAddressSealIsReproducedFromTheAddress() {
        val seal = seals.address(address)
        assertEquals(seal.anchor, open(seal).seal.anchor)
    }

    @Test
    fun theSignerAndReleaseSealsAreReproduced() {
        val signer = seals.signer("03" + "cd".repeat(32))
        val file = seals.file("ef".repeat(32))
        assertEquals(signer.anchor, open(signer).seal.anchor)
        assertEquals(file.anchor, open(file).seal.anchor)
    }

    @Test
    fun aPageSealOpensSheetPageWithItsFourValuesAndIsReproduced() {
        for (ref in listOf(seals.wallet(account.pubKey).code, null)) {
            val stamp = PrintStamp.create(ref, 1_764_000_000_000L, ByteArray(8) { it.toByte() })
            for ((n, m) in listOf(1 to 2, 2 to 2, 7 to 12)) {
                val seal = PageSeals.seal(stamp, n, m)
                val vm = InkanCheckerViewModel { null }
                vm.prefill(assertNotNull(SealDetails(seal).checkerPrefill))
                assertEquals(CheckMode.SHEET, vm.state.mode)
                assertEquals(stamp.id, vm.state.printId)
                assertEquals("$n", vm.state.page)
                assertEquals("$m", vm.state.pages)
                assertEquals(ref ?: InkanChecker.NONE, vm.state.wallet)
                assertEquals(seal.anchor, assertIs<CheckResult.Drawn>(vm.state.result).seal.anchor, "page $n of $m ref $ref")
            }
        }
    }

    @Test
    fun anUnreservedKindGoesToOtherKind() {
        val seal = Seal("ss:other@t1", inkan.Hex.encode(inkan.Inkan.digest("abc", "ss:other@t1")), "abc")
        val r = open(seal)
        assertEquals(seal.anchor, r.seal.anchor)
        val vm = InkanCheckerViewModel { null }
        vm.prefill(SealDetails(seal).checkerPrefill!!)
        assertNull(vm.state.kind)
        assertEquals("ss:other@t1", vm.state.otherKind)
    }

    @Test
    fun aPrefillReplacesWhatWasTypedAndKeepsNoBinaryFlag() {
        val vm = InkanCheckerViewModel { null }
        vm.setHex(true)
        vm.setPrintId("junk")
        vm.prefill(CheckerPrefill("address", address))
        assertEquals(false, vm.state.hex)
        assertEquals("", vm.state.printId)
        assertIs<CheckResult.Drawn>(vm.state.result)
    }

    @Test
    fun theSealsTheCheckerDrawsThemselvesOfferNoButton() {
        val r = assertIs<CheckResult.Drawn>(InkanChecker.text("address", address))
        assertNull(SealDetails(r.seal, generic = true).checkerPrefill)
    }

    @Test
    fun theDescriptionOfAPrefillHidesTheText() {
        assert(!CheckerPrefill("address", address).toString().contains(address))
    }
}
