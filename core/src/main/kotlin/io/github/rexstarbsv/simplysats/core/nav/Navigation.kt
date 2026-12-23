// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.nav

import io.github.rexstarbsv.simplysats.core.data.AppLock
import io.github.rexstarbsv.simplysats.core.data.WalletRepository
import io.github.rexstarbsv.simplysats.core.data.current
import io.github.rexstarbsv.simplysats.core.model.Chain
import io.github.rexstarbsv.simplysats.core.signer.Level3
import io.github.rexstarbsv.simplysats.core.vm.Store

sealed interface Route {
    data object Boot : Route
    data object Setup : Route
    data object Unlock : Route
    data object Home : Route
    data object History : Route
    data object Send : Route
    data object More : Route
    data object Backup : Route
    data object Print : Route
    data object BackupFile : Route
    data object TestBackup : Route
    data object Addresses : Route
    data object AddressBook : Route
    data object Coins : Route
    data class Address(val chain: Chain, val index: Int) : Route
    data object Xpub : Route
    data object Sweep : Route
    data object ImportCash : Route
    data object InkanChecker : Route
    data object Guide : Route
    data object Help : Route
    data object Disclaimer : Route
    data object About : Route
    data object Network : Route
    data object Signer : Route
    data object ChangeLevel : Route
    data object Erase : Route

    companion object {
        val all: List<Route> = listOf(
            Boot, Setup, Unlock, Home, History, Send, More, Backup, Print, BackupFile, TestBackup, Addresses, AddressBook, Coins,
            Address(Chain.RECEIVE, 0), Address(Chain.CHANGE, 0),
            Xpub, Sweep, ImportCash, InkanChecker, Guide, Help, Disclaimer, About, Network, Signer, ChangeLevel, Erase,
        )
    }
}

/**
 * Decides which routes can be entered. Every route outside Boot, Setup and Unlock needs the app unlocked
 * (a PIN or password is always set once a wallet exists) and a current wallet whose backup gate has passed.
 * Setup is open on a first run and, once a lock is set, only after unlocking.
 */
class AccessPolicy(private val wallets: WalletRepository, private val lock: AppLock) {
    fun walletReady(): Boolean {
        val w = wallets.current() ?: return false
        return w.backupPassed && lock.isSet && lock.isUnlocked
    }

    fun allows(route: Route): Boolean = when (route) {
        Route.Boot, Route.Unlock -> true
        Route.Setup -> !lock.isSet || lock.isUnlocked
        Route.Home, Route.History, Route.Send, Route.More, Route.Backup, Route.Print, Route.BackupFile, Route.TestBackup, Route.Addresses, Route.AddressBook, Route.Coins,
        is Route.Address, Route.Xpub, Route.Sweep, Route.ImportCash, Route.InkanChecker, Route.Guide, Route.Help, Route.Disclaimer,
        Route.About, Route.Network, Route.ChangeLevel, Route.Erase,
        -> walletReady()
        Route.Signer -> Level3.enabled && walletReady()
    }

    /** Where the app should start once boot is done. */
    fun landing(): Route = when {
        lock.isSet && !lock.isUnlocked -> Route.Unlock
        allows(Route.Home) -> Route.Home
        else -> Route.Setup
    }
}

class Navigator(private val policy: AccessPolicy, start: Route = Route.Boot) : Store<List<Route>>(listOf(start)) {
    val top: Route get() = state.last()

    fun allows(route: Route): Boolean = route != Route.Boot && policy.allows(route)

    fun navigate(route: Route): Boolean {
        if (route == Route.Boot || !policy.allows(route)) return false
        update { it + route }
        return true
    }

    fun replaceAll(route: Route): Boolean {
        if (!policy.allows(route)) return false
        state = listOf(route)
        return true
    }

    /** Pops to the nearest earlier route that is still allowed. Never leaves the stack empty. */
    fun back(): Boolean {
        var s = state
        while (s.size > 1) {
            s = s.dropLast(1)
            if (s.last() != Route.Boot && policy.allows(s.last())) {
                state = s
                return true
            }
        }
        return false
    }

    fun popToHome(): Boolean {
        val i = state.indexOf(Route.Home)
        if (i < 0 || !policy.allows(Route.Home)) return false
        state = state.take(i + 1)
        return true
    }
}
