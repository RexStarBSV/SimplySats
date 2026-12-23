// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.model.PaymentInput
import io.github.rexstarbsv.simplysats.core.model.PaymentRefusal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

/**
 * The request QR must be payable by any other BIP21 wallet. These tests pin the wire shape of the
 * URI that [PaymentInput.buildUri] produces: a plain `bitcoin:<address>` with an optional
 * `?amount=` in BSV, a literal '.' decimal point (never a locale comma), no grouping marks, no
 * trailing zeros and no scientific notation. The round-trip through [PaymentInput.parse] proves a
 * reader recovers the exact satoshi amount we encoded.
 */
class PaymentUriInteropTest {

    private val address = "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa"

    @Test
    fun noAmountIsABareBitcoinUri() {
        assertEquals("bitcoin:$address", PaymentInput.buildUri(address, null))
        assertEquals("bitcoin:$address", PaymentInput.buildUri(address, 0))
        assertEquals("bitcoin:$address", PaymentInput.buildUri(address, -1))
    }

    @Test
    fun amountIsBsvWithADotAndNoGroupingOrTrailingZeros() {
        // one satoshi: the smallest payable amount, eight decimals, leading zero kept
        assertEquals("bitcoin:$address?amount=0.00000001", PaymentInput.buildUri(address, 1))
        // whole BSV: no decimal point at all
        assertEquals("bitcoin:$address?amount=1", PaymentInput.buildUri(address, 100_000_000))
        // trailing zeros trimmed
        assertEquals("bitcoin:$address?amount=1.5", PaymentInput.buildUri(address, 150_000_000))
        // thousands of BSV with all eight decimals, and no grouping comma in the amount
        assertEquals(
            "bitcoin:$address?amount=9999.99999999",
            PaymentInput.buildUri(address, 999_999_999_999),
        )
        // the largest whole amount the parser accepts (eight whole digits): still no grouping
        assertEquals(
            "bitcoin:$address?amount=99999999",
            PaymentInput.buildUri(address, 9_999_999_900_000_000),
        )
    }

    @Test
    fun theAmountNeverCarriesAGroupingComma() {
        // A wallet in a comma-decimal locale must not misread our amount: the wire form has no comma.
        for (sats in longArrayOf(1, 150_000_000, 999_999_999_999, 9_999_999_900_000_000)) {
            val uri = PaymentInput.buildUri(address, sats)
            assertFalse(uri.contains(','), "amount URI must not contain a comma: $uri")
        }
    }

    @Test
    fun roundTripsBackToTheSameSatoshiAmount() {
        for (sats in longArrayOf(1, 100_000_000, 150_000_000, 999_999_999_999, 9_999_999_900_000_000)) {
            val parsed = PaymentInput.parse(PaymentInput.buildUri(address, sats))
            val uri = assertIs<PaymentInput.Uri>(parsed, "expected a Uri for sats=$sats")
            assertEquals(address, uri.address)
            assertEquals(sats, uri.sats, "amount did not round-trip for sats=$sats")
        }
    }

    @Test
    fun aBareUriRoundTripsWithNoAmount() {
        val parsed = PaymentInput.parse(PaymentInput.buildUri(address, null))
        val uri = assertIs<PaymentInput.Uri>(parsed)
        assertEquals(address, uri.address)
        assertEquals(null, uri.sats)
    }

    @Test
    fun aLinkAmountWithAnyCommaIsInvalidEvenWhenItLooksLikeThousands() {
        for (amount in listOf("1,500", "1,5", "0,5", "12,345,678", "1,000.5")) {
            assertEquals(PaymentInput.Invalid, PaymentInput.parse("bitcoin:$address?amount=$amount"), amount)
        }
        assertIs<PaymentInput.Uri>(PaymentInput.parse("bitcoin:$address?amount=1500"))
    }

    @Test
    fun aPeerPayCodeAndABarePublicKeyAreNamedNotCalledJustInvalid() {
        assertEquals(PaymentRefusal.PEERPAY_CODE, PaymentInput.refusalFor("peerpay:abc123"))
        assertEquals(PaymentRefusal.PEERPAY_CODE, PaymentInput.refusalFor(" PeerPay:xyz "))
        assertEquals(PaymentRefusal.PUBLIC_KEY, PaymentInput.refusalFor("02" + "ab".repeat(32)))
        assertEquals(PaymentRefusal.PUBLIC_KEY, PaymentInput.refusalFor("03" + "AB".repeat(32)))
        assertEquals(null, PaymentInput.refusalFor("04" + "ab".repeat(32)))
        assertEquals(null, PaymentInput.refusalFor(address))
        assertEquals(PaymentInput.Invalid, PaymentInput.parse("peerpay:abc123"))
    }
}
