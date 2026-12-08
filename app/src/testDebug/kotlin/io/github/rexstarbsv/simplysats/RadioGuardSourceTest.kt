// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source checks (there is no device) for level 2: what the radio reader may use, and where the screens and the wiring use it. */
class RadioGuardSourceTest {
    private val main = File("src/main/kotlin/io/github/rexstarbsv/simplysats")

    @Test
    fun theRadioReaderNeedsNoPermissionAndSwitchesNothing() {
        val src = File(main, "app/AndroidRadioGuard.kt").readText()
        for (banned in listOf(
            "WifiManager", "BluetoothAdapter", "BluetoothManager", "ConnectivityManager", "TelephonyManager", "LocationManager",
            "setWifiEnabled", "enable()", "disable()", "setBluetooth", "Settings.Global.putInt", "WRITE_SETTINGS",
        )) assertFalse("the radio reader names $banned", src.contains(banned))
        assertTrue(src.contains("Settings.Global.AIRPLANE_MODE_ON"))
        val manifest = File("src/main/AndroidManifest.xml").readText()
        for (permission in listOf("ACCESS_WIFI_STATE", "BLUETOOTH", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "NFC", "READ_PHONE_STATE", "CHANGE_WIFI_STATE")) {
            assertFalse("the manifest asks for $permission", manifest.contains("android.permission.$permission"))
        }
    }

    @Test
    fun theWiringGivesTheServicesAndTheSignerTheRealRadioReader() {
        val holder = File(main, "AppHolder.kt").readText()
        assertTrue(holder.contains("AndroidRadioGuard(app)"))
        assertTrue(holder.contains("radios = radios"))
        assertTrue(holder.contains("it.radios = radios"))
        assertTrue(holder.contains("it.paper = spender"))
    }

    @Test
    fun everyScreenThatShowsOrTakesLevelTwoWordsReadsTheRadios() {
        val setup = File(main, "ui/SetupScreens.kt").readText()
        assertTrue(setup.contains("RadioTicker { vm.radioTick() }"))
        assertTrue(setup.contains("RadioCover(st.radiosOn)"))
        val send = File(main, "ui/SendScreens.kt").readText()
        assertTrue(send.contains("RadioTicker { vm.radioTick() }"))
        assertTrue(send.contains("RadioCover(st.radiosOn)"))
    }

    @Test
    fun theWordFieldsAreNeverSavedAcrossARecreation() {
        val send = File(main, "ui/SendScreens.kt").readText()
        assertFalse(send.contains("rememberSaveable"))
    }

    @Test
    fun theRadioValuesGoThroughTheTestedRulesAndNfcUsesTheFeature() {
        val src = File(main, "app/AndroidRadioGuard.kt").readText()
        assertTrue(src.contains("RadioSettings.wifiOn("))
        assertTrue(src.contains("RadioSettings.bluetoothOn("))
        assertFalse("the raw != 0 reading is gone", src.contains("!= 0 }") || src.contains("getInt(resolver, name, 1)"))
        assertTrue(src.contains("PackageManager.FEATURE_NFC"))
        // the adapter is read each time, never kept from the start
        assertFalse(src.contains("private val nfc"))
        assertTrue(src.contains("getDefaultAdapter(app)"))
    }

    @Test
    fun thePaperScreensKeepTheScreenOnAndTellTheUserToUseTheQuickSettings() {
        val send = File(main, "ui/SendScreens.kt").readText()
        assertTrue(send.contains("FLAG_KEEP_SCREEN_ON"))
        assertTrue(send.contains("KeepScreenOn()"))
        val strings = File("src/main/res/values/strings.xml").readText()
        assertTrue(strings.contains("Use the quick settings panel; leaving SimplySats cancels this payment."))
        assertTrue(strings.contains("a short absence of up to 5 minutes"))
    }

    @Test
    fun theLevelOneConfirmAndTheLevelTwoPaperReviewShowTheSameRowsFromOneComposable() {
        val send = File(main, "ui/SendScreens.kt").readText()
        assertTrue(send.contains("fun QuoteRows("))
        // the confirm dialog and the paper review both call it, and neither lists the rows itself any more
        assertEquals(2, Regex("QuoteRows\\(").findAll(send).count() - 1)
        assertTrue(send.contains("InfoCard { QuoteRows(q, st.unit) }"))
        assertEquals("the rows live in the one composable", 1, Regex("R\\.string\\.confirm_fee").findAll(send).count())
        assertEquals(1, Regex("R\\.string\\.confirm_change").findAll(send).count())
        assertEquals(1, Regex("R\\.string\\.confirm_total").findAll(send).count())
        assertEquals(1, Regex("R\\.string\\.confirm_dust_to_fee").findAll(send).count())
    }

    @Test
    fun theLevelThreeReviewIsTheSameQuoteRowsBeforeTheRequestLoopIsShown() {
        val send = File(main, "ui/SendScreens.kt").readText()
        val dialog = send.substringAfter("R.string.confirm_title").substringBefore("confirmButton")
        assertTrue("the confirm dialog every level uses shows the rows", dialog.contains("QuoteRows(quote, st.unit)"))
        assertTrue("the level 3 note and the skipped coins come after the shared rows", dialog.indexOf("QuoteRows(") < dialog.indexOf("ColdLevel.THREE"))
        assertTrue(send.contains("R.string.confirm_show_request"))
        assertEquals("level 3 has no rows of its own", 1, Regex("R\\.string\\.confirm_fee").findAll(send).count())
    }
}
