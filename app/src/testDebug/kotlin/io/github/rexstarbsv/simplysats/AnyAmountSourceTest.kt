// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Receive any amount": the full-screen view draws the label and the code only, and the box is remembered in the app's preferences. */
class AnyAmountSourceTest {
    private val home = File("src/main/kotlin/io/github/rexstarbsv/simplysats/ui/HomeScreen.kt").readText()

    private fun body(start: String, end: String): String {
        val a = home.indexOf(start)
        return home.substring(a, home.indexOf(end, a))
    }

    @Test
    fun theAnyAmountPresentViewDrawsNoAmountFiatAddressOrSeal() {
        val present = body("private fun PresentRequest(", "private fun MenuValue(")
        assertTrue(present.contains("if (amount == null)"))
        assertTrue(present.contains("R.string.request_pay_me"))
        for (banned in listOf("FiatFigureText", "SealView", "shortAddress", "walletName", "address.address")) assertFalse(banned, present.contains(banned))
    }

    @Test
    fun theFrameInAnyAmountModeShowsPayMeWithoutAnAmount() {
        val frame = body("private fun RequestFrame(", "The full-screen")
        assertTrue(frame.contains("R.string.request_pay_me"))
    }

    @Test
    fun theBoxIsAPlainPreferenceNotTheVault() {
        val store = File("src/main/kotlin/io/github/rexstarbsv/simplysats/app/AndroidAnyAmountStore.kt").readText()
        assertTrue(store.contains("getSharedPreferences"))
        assertFalse(store.contains("vault", ignoreCase = true))
        assertTrue(File("src/main/kotlin/io/github/rexstarbsv/simplysats/AppHolder.kt").readText().contains("AndroidAnyAmountStore(app)"))
        assertTrue(home.contains("vm.setAnyAmount("))
    }
}
