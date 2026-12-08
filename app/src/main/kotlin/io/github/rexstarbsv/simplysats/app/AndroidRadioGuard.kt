// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.app

import android.content.Context
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.provider.Settings
import io.github.rexstarbsv.simplysats.core.radio.RadioGuard
import io.github.rexstarbsv.simplysats.core.radio.RadioReading
import io.github.rexstarbsv.simplysats.core.radio.RadioSettings

/**
 * Reads flight mode, Wi-Fi, Bluetooth and NFC with no permission: the global settings any app may read, and
 * `NfcAdapter.isEnabled`. Nothing here asks for location, Wi-Fi state or Bluetooth access, and nothing switches a radio.
 * A setting the phone does not answer counts as on (a radio that cannot be read cannot be called off); a phone without
 * the hardware has no such radio. Mobile data cannot be read without a permission, so it counts as off only when flight
 * mode is on.
 */
class AndroidRadioGuard(context: Context) : RadioGuard {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val hasWifi = app.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI)
    private val hasBluetooth = app.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)
    // The phone says whether it has NFC; the adapter is read again every time. A phone that has NFC but gives no adapter
    // (its service is not ready) counts as NFC on.
    private val hasNfc = app.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC)

    /** A setting the phone does not answer is null, which counts as on. */
    private fun setting(name: String): Int? = runCatching { Settings.Global.getInt(resolver, name) }.getOrNull()

    private fun nfcOn(): Boolean {
        val adapter: NfcAdapter = runCatching { NfcAdapter.getDefaultAdapter(app) }.getOrNull() ?: return true
        return runCatching { adapter.isEnabled }.getOrDefault(true)
    }

    override fun read(): RadioReading {
        val flight = Settings.Global.getInt(resolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        return RadioReading(
            flightMode = flight,
            wifiOn = hasWifi && RadioSettings.wifiOn(setting(WIFI_ON)),
            bluetoothOn = hasBluetooth && RadioSettings.bluetoothOn(setting(BLUETOOTH_ON), flight),
            nfcPresent = hasNfc,
            nfcOn = hasNfc && nfcOn(),
        )
    }

    private companion object {
        const val WIFI_ON = "wifi_on"
        const val BLUETOOTH_ON = "bluetooth_on"
    }
}
