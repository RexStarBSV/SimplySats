// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.radio

/** A reading that tests and the gallery set by hand, or script call by call. */
class FakeRadios(@Volatile var reading: RadioReading = RadioReading.ALL_OFF) : RadioGuard {
    /** Called before every read with how many reads came before it, so a test can switch a radio on mid-way. */
    @Volatile var onRead: (Int) -> Unit = {}

    @Volatile var reads = 0
        private set

    override fun read(): RadioReading {
        onRead(reads++)
        return reading
    }

    fun set(
        flightMode: Boolean = reading.flightMode, wifi: Boolean = reading.wifiOn, bluetooth: Boolean = reading.bluetoothOn,
        nfcPresent: Boolean = reading.nfcPresent, nfc: Boolean = reading.nfcOn,
    ) {
        reading = RadioReading(flightMode, wifi, bluetooth, nfcPresent, nfc)
    }
}
