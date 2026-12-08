// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core

import io.github.rexstarbsv.simplysats.core.data.FakeAppLock
import io.github.rexstarbsv.simplysats.core.data.FakeBackend
import io.github.rexstarbsv.simplysats.core.data.InkanSealProvider
import io.github.rexstarbsv.simplysats.core.data.SampleWordList
import io.github.rexstarbsv.simplysats.core.data.Services
import io.github.rexstarbsv.simplysats.core.nav.AccessPolicy
import io.github.rexstarbsv.simplysats.core.nav.Navigator
import io.github.rexstarbsv.simplysats.core.vm.SetupViewModel
import io.github.rexstarbsv.simplysats.core.vm.SettingsViewModel

const val NOW = 1_780_000_000_000L
const val PASSWORD = "correct horse"

/** View model tests on the fixture backend. The real vault is tested in VaultTest and WalletsTest. */
class TestEnv(seeded: Int = 0, passwordSet: Boolean = seeded > 0, var now: Long = NOW) {
    val seals = InkanSealProvider()
    val lock = FakeAppLock({ now }).also { if (passwordSet) it.setPassword(PASSWORD) }
    val backend = FakeBackend(seals, SampleWordList(), { now }, seeded, lock)
    val services = Services(backend, backend, backend, backend, backend, backend, lock, SampleWordList(), seals, secrets = backend) { now }
    val policy = AccessPolicy(backend, lock)
    val nav = Navigator(policy)
    val settings = SettingsViewModel(services)
    val setup = SetupViewModel(services)
}
