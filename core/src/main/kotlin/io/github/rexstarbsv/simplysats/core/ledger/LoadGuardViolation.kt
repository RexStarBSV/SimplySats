// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

package io.github.rexstarbsv.simplysats.core.ledger

/** Thrown by the debug guard of [LedgerHub] when a wallet's saved history is opened where it must not be. Never swallowed. */
class LoadGuardViolation(message: String) : RuntimeException(message)
