// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.radio

/** The radios that must be off while the words of a level 2 wallet are shown or typed. */
enum class Radio {
    /** Flight mode is off, so mobile data may be on. Mobile data cannot be read without a permission, so it counts as off only with flight mode on. */
    MOBILE,
    WIFI,
    BLUETOOTH,
    NFC,
}

/** What the phone says about its radios right now. A setting the phone does not answer counts as on. */
data class RadioReading(
    val flightMode: Boolean,
    val wifiOn: Boolean,
    val bluetoothOn: Boolean,
    /** The phone has NFC at all. */
    val nfcPresent: Boolean = false,
    val nfcOn: Boolean = false,
) {
    /** The radios that are on, in a fixed order. */
    fun on(): List<Radio> = buildList {
        if (!flightMode) add(Radio.MOBILE)
        if (wifiOn) add(Radio.WIFI)
        if (bluetoothOn) add(Radio.BLUETOOTH)
        if (nfcPresent && nfcOn) add(Radio.NFC)
    }

    val quiet: Boolean get() = on().isEmpty()

    companion object {
        val ALL_OFF = RadioReading(flightMode = true, wifiOn = false, bluetoothOn = false)
    }
}

/**
 * What the platform's `wifi_on` and `bluetooth_on` global settings mean. A null (unreadable) or any value not listed
 * counts as on: a radio that cannot be read cannot be called off.
 *  - `wifi_on`: 0 off, 1 on, 2 on while flight mode is on, 3 off because flight mode turned it off.
 *  - `bluetooth_on`: 0 off, 1 on, 2 on when flight mode ends (so off while flight mode is on).
 */
object RadioSettings {
    fun wifiOn(value: Int?): Boolean = when (value) {
        0, 3 -> false
        else -> true
    }

    fun bluetoothOn(value: Int?, flightMode: Boolean): Boolean = when (value) {
        0 -> false
        2 -> !flightMode
        else -> true
    }
}

/**
 * Reads the radios. It never switches one: the app tells the user which are on and waits. The Android reader is in
 * `:app` and uses `Settings.Global` and `NfcAdapter.isEnabled`, which need no permission.
 */
interface RadioGuard {
    fun read(): RadioReading
}

/** For phones and tests that have no radios to read: everything is off. */
object QuietRadios : RadioGuard {
    override fun read(): RadioReading = RadioReading.ALL_OFF
}
