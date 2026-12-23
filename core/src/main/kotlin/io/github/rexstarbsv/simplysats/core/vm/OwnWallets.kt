// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.vm

import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.model.ColdLevel
import io.github.rexstarbsv.simplysats.core.model.Seal

/**
 * Sending to another wallet of this app, without the address going through the clipboard.
 *
 * Copying a receive address and pasting it into Send works, and it is the one route out of an app that
 * otherwise refuses to leak: screenshots are off, the fields deny the clipboard. Clipboard-replacement
 * malware watches for something address-shaped and swaps it between the copy and the paste, and nobody
 * verifies thirty-four characters. Here the address is derived in process and the destination is named
 * on the review by its wallet name and seal, which a person can actually check.
 *
 * The address comes from [Services.addresses]'s own receiveAddress, the same one Home shows and
 * [FreshMove] already uses to move coins to a fresh wallet: it advances past used addresses and never
 * runs further ahead than the receive guard allows, so a later restore still finds what arrives.
 */
object OwnWallets {

    /**
     * One wallet this one may send to. [address] is null when no address could be read, which is the
     * only reason a destination cannot be offered.
     *
     * [provenSats] and [ageMillis] are what the app last saw, NOT what is there now: going online
     * refreshes only the wallet in use, so another wallet's figure is as old as the last time it was
     * open. The screen says so rather than presenting it as current.
     */
    data class Destination(
        val id: String,
        val name: String,
        val level: ColdLevel,
        val watchOnly: Boolean,
        val seal: Seal,
        val address: String?,
        val provenSats: Long,
        val ageMillis: Long?,
        /** No complete pass has ever read this wallet, so there is no figure at all, not even an old one. */
        val neverScanned: Boolean,
        /** Its restore check has not completed, so it gives no receive address now. */
        val scanWait: Boolean = false,
    ) {
        /** This phone holds no key for it: it can receive and watch, and cannot spend. */
        val cannotSpendHere: Boolean get() = watchOnly || level == ColdLevel.TWO
    }

    /**
     * Every wallet this app holds except [fromId], in the order the app lists them, each with an
     * address to pay and the last figures seen for it.
     *
     * A watch-only or level 2 wallet is INCLUDED: receiving needs only the xpub, and moving coins to
     * paper is exactly what somebody wants this for. The screen says what each one means instead of
     * hiding it, because sending to a level 2 wallet puts the coins where this phone cannot spend them.
     */
    fun destinations(s: Services, fromId: String): List<Destination> =
        s.wallets.wallets()
            .filter { it.id != fromId && it.backupPassed }
            .map { w ->
                val status = unlessGuard { s.ledger.status(w.id) }
                val coins = unlessGuard { s.ledger.coins(w.id) }.orEmpty()
                Destination(
                    id = w.id,
                    name = w.title,
                    level = w.level,
                    watchOnly = w.watchOnly,
                    seal = w.seal,
                    address = unlessGuard { s.addresses.receiveAddress(w.id)?.address },
                    provenSats = coins.sumOf { it.sats },
                    ageMillis = status?.ageMillis,
                    neverScanned = status?.ageMillis == null,
                    scanWait = unlessGuard { s.addresses.gap(w.id).scanWait } ?: false,
                )
            }

    /** A read that may fail, as a null; the debug guard against opening a history on the main thread is never swallowed. */
    private inline fun <T> unlessGuard(block: () -> T): T? = try {
        block()
    } catch (e: io.github.rexstarbsv.simplysats.core.ledger.LoadGuardViolation) {
        throw e
    } catch (e: Exception) {
        null
    }

    /**
     * What the first transfer to a given pair must say, once, before any amount is typed.
     *
     * A payment from one of your wallets to another ties the two together on the public record for
     * good: anyone reading the chain sees that both belong to one person. Somebody keeping separate
     * wallets for privacy is undoing the reason they have two, and the app says so rather than letting
     * it happen quietly (operator decision, 2026-12-15).
     */
    fun linkWarningNeeded(seen: Set<String>, fromId: String, toId: String): Boolean = pairKey(fromId, toId) !in seen

    /** The two wallets of a link, in a fixed order, so A to B and B to A are the same pair. */
    fun pairKey(a: String, b: String): String = if (a <= b) "$a|$b" else "$b|$a"
}
