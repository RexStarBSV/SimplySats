// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.model.Seal
import io.github.rexstarbsv.simplysats.core.model.SealDetails
import io.github.rexstarbsv.simplysats.core.model.SealOrigin
import io.github.rexstarbsv.simplysats.core.model.SealRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SealDetailsTest {
    private val seals = InkanSealProvider()
    private val account = Keygen.account(PHRASE_12)
    private val address = Keygen.address(account, Keygen.RECEIVE, 0)

    @Test
    fun everyKindOfSealHasARoleAndAnOrigin() {
        val cases = listOf(
            seals.wallet(account.pubKey) to (SealRole.WALLET to SealOrigin.ACCOUNT_KEY),
            seals.address(address) to (SealRole.ADDRESS to SealOrigin.ADDRESS_TEXT),
            seals.signer("02" + "ab".repeat(32)) to (SealRole.SIGNER to SealOrigin.SIGNER_KEY),
            seals.file("ab".repeat(32)) to (SealRole.RELEASE to SealOrigin.FILE_HASH),
        )
        for ((seal, expected) in cases) {
            val d = SealDetails(seal)
            assertEquals(expected.first, d.role, seal.kind)
            assertEquals(expected.second, d.origin, seal.kind)
        }
        assertNull(SealDetails(Seal("contract", "00".repeat(32))).role)
    }

    @Test
    fun theSheetShowsTheShortCodeAndTheFullAnchor() {
        val seal = seals.address(address)
        val d = SealDetails(seal, address)
        assertEquals(seal.code, d.shortCode)
        assertEquals(64, d.anchor.length)
        assertTrue(d.anchor.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(d.anchor, d.anchorGroups.replace(" ", ""))
        assertTrue(seal.code.startsWith("ik1") && seal.fullCode.endsWith(d.anchor) && seal.fullCode.startsWith(seal.code))
        assertEquals(address, d.subject)
    }

    @Test
    fun theWalletSealIsComputedFromThePublicAccountKeyOnly() {
        // the sheet says "the wallet's public account key"; the anchor is exactly the hash of that key's hex
        val d = SealDetails(seals.wallet(account.pubKey))
        assertEquals(seals.wallet(account.pubKey).anchor, d.anchor)
        assertNull(d.subject, "nothing but the anchor is carried for a wallet seal")
    }

    @Test
    fun theSheetNamesKindCellsAndTheDataTheCheckerTakes() {
        val cases = listOf(
            seals.wallet(account.pubKey) to Pair("account", Hex.encode(account.pubKey)),
            seals.address(address) to Pair("address", address),
            seals.signer("02" + "ab".repeat(32)) to Pair("signer", "02" + "ab".repeat(32)),
            seals.file("ab".repeat(32)) to Pair("code", "ab".repeat(32)),
        )
        for ((seal, want) in cases) {
            val d = SealDetails(seal)
            assertEquals(want.first, d.kind)
            assertEquals(inkan.SealV3.resolveKind(want.first).first, d.cells, seal.kind)
            assertEquals(want.second, d.data, seal.kind)
            assertEquals(want.first, d.checkerPrefill?.kind)
            assertEquals(want.second, d.checkerPrefill?.data)
        }
        assertEquals(66, SealDetails(seals.wallet(account.pubKey)).data!!.length)
    }

    @Test
    fun aSealMadeInTheCheckerOrWithoutDataOffersNoPrefill() {
        assertNull(SealDetails(seals.address(address), generic = true).checkerPrefill)
        assertNull(SealDetails(Seal("address", "00".repeat(32))).checkerPrefill)
        assertNull(SealDetails(Seal("address", "00".repeat(32))).data)
    }

    @Test
    fun theDataIsNeverPartOfEqualityOrTheDescription() {
        val a = seals.address(address)
        assertEquals(a, Seal(a.kind, a.anchor))
        assertEquals(a.hashCode(), Seal(a.kind, a.anchor).hashCode())
        assertTrue(!a.toString().contains(address))
    }

    @Test
    fun noDatumIsEverAKeyBeyondThePublicAccountKey() {
        // the wallet seal's data is the 66-hex compressed public key: not the xpub, the chain code, the xprv or the words
        val d = seals.wallet(account.pubKey).datum!!
        assertTrue(Regex("0[23][0-9a-f]{64}").matches(d))
        assertTrue(!d.contains("xpub") && !d.contains("xprv"))
    }
}
