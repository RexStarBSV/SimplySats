// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.Address
import io.github.rexstarbsv.simplysats.core.Bip38
import io.github.rexstarbsv.simplysats.core.Wif
import io.github.rexstarbsv.simplysats.core.model.PaymentInput
import io.github.rexstarbsv.simplysats.core.signer.AnimatedQr
import io.github.rexstarbsv.simplysats.core.signer.Level3

/** What a scanned QR text is, as far as the Home scan strip cares. Texts are never logged. */
sealed interface Scanned {
    /** A BSV address, or a `bitcoin:` link with a valid BSV address. */
    class Pay(val text: String) : Scanned

    /** A WIF key or a BIP 38 encrypted key. */
    class PaperKey(val text: String) : Scanned

    /** A frame of the signer's animated QR (BRC-225). */
    class SignerFrame(val text: String) : Scanned

    data object Other : Scanned
}

object ScanClassifier {
    fun classify(raw: String, addressVersion: Int = Address.P2PKH_MAINNET): Scanned {
        val text = raw.trim()
        if (text.isEmpty() || text.length > MAX_TEXT) return Scanned.Other
        if (Level3.enabled && AnimatedQr.parse(text).first != null) return Scanned.SignerFrame(text)
        when (val p = PaymentInput.parse(text)) {
            is PaymentInput.Address -> if (valid(p.address, addressVersion)) return Scanned.Pay(text)
            is PaymentInput.Uri -> if (valid(p.address, addressVersion)) return Scanned.Pay(text)
            else -> {}
        }
        if (Bip38.looksLikeKey(text)) return Scanned.PaperKey(text)
        val wif = try { Wif.decode(text) } catch (e: Exception) { null }
        if (wif != null) return Scanned.PaperKey(text)
        return Scanned.Other
    }

    private fun valid(address: String, version: Int) = Address.scriptForP2pkhAddress(address, version) != null

    private const val MAX_TEXT = 8_000
}

enum class ScanReject {
    /** Not an address, a payment link, a paper key or a signer answer. */
    NOT_RECOGNISED,

    /** A signer frame, and no payment is waiting for a signer's answer. */
    NO_WAITING_SEND,
}

sealed interface ScanRoute {
    /** Open Send. It is filled in (an address or link), or waits for the rest of a signer's answer. */
    data object ToSend : ScanRoute

    /** Open Sweep with the key filled in. */
    data object ToSweep : ScanRoute

    class Rejected(val why: ScanReject) : ScanRoute
}

/**
 * The Home scan strip: what a scanned text opens. The two view models are fetched only when needed (they are the ones the
 * Send and Sweep screens use, so the screens find them filled in).
 */
class ScanRouter(
    private val send: () -> SendViewModel,
    private val sweep: () -> SweepViewModel,
    private val addressVersion: Int = Address.P2PKH_MAINNET,
) {
    fun route(raw: String): ScanRoute = when (val c = ScanClassifier.classify(raw, addressVersion)) {
        is Scanned.Pay -> { send().setInput(c.text); ScanRoute.ToSend }
        is Scanned.PaperKey -> { sweep().setKey(c.text); ScanRoute.ToSweep }
        is Scanned.SignerFrame -> if (send().openWaiting(c.text)) ScanRoute.ToSend else ScanRoute.Rejected(ScanReject.NO_WAITING_SEND)
        Scanned.Other -> ScanRoute.Rejected(ScanReject.NOT_RECOGNISED)
    }
}
