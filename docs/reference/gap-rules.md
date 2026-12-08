# Gap rules

A restore from the words scans each chain until it has seen `GAP_LIMIT` (20) unused addresses in a row. Every rule
below exists so that nothing the app does can put a coin where that scan stops. Code: `core/ledger/ReceiveGuard.kt`,
`core/WatchOnlyScan.kt`, `core/ledger/WalletLedger.kt`. Tests: `ReceiveGuardTest`, `ScanFixesTest`, `ScanSpreadTest`.

## Inputs

| Name | Meaning |
|---|---|
| `provenUsed` (`kr`) | highest receive index paid by a **proven** transaction, or -1. Only moves up. |
| `seen` | highest receive index seen paid by any fetched transaction, mined or not, or -1 |
| `cursor` | where "New address" last moved to |
| `knownChange` (`kc`) | highest change index paid by a proven transaction, or -1 |
| `LIMIT` | 20 (`Keygen.GAP_LIMIT`) |
| `WARN_AT` | 15 |

## Receive

```
ceiling     = provenUsed + LIMIT
index       = min(max(cursor, seen + 1, provenUsed + 1, 0), ceiling)      # the address on Home
outstanding = index - provenUsed                                          # given out, not proven paid
stopped     = index >= ceiling
warn        = !stopped && outstanding >= WARN_AT                          # "N more before a restore could miss a payment", N = LIMIT - outstanding
mayHaveBeenUsed = seen >= index
next        = index + 1 if index + 1 <= ceiling, else none                # "New address"
```

With no proven payment (`provenUsed` = -1), indices 0 to 19 can be shown, which is exactly what a restore from nothing
reaches. At `stopped`, the app lists indices `provenUsed + 1 .. index` and explains the limit. There is no override.

Reported or invented payments cannot raise `ceiling`: they only move `seen`, and `index` is clamped. The property test
runs 40 seeds of 3,000 random taps, proven payments, invented seen counts and lost states, and a server that claims an
unmined payment to every address, and never sees `index` above `provenUsed + 20`. The stored cursor follows proven depth
only; reported use moves the screen live through `seen`.

## Proven depth moves like a restore

`WatchOnlyScan` moves `known` only along proven use, upward from where it was, **each step at most 20 past the one
before**, exactly as a restore walks. In each window the highest index is proven first, so one proof can still move it a
whole gap. A proven coin further out is still a Proven coin but moves neither the depth nor the shown address:
`LedgerSnapshot.beyondWindow` lists coins at an index over the chain's proven depth plus 20, and Home says "found beyond
the restore window: move it".

Example (a test): proven use at 3, an invented mempool payment at 23, real dust at 43 gives depth 3, a shown address at
most 24, and an honest restore reaches every address ever shown.

## Change

```
changeIndex = the lowest index i in 0 .. knownChange + LIMIT with no history (mined or mempool, the wallet's own
              pending change included), or none
```

When none is free, `WalletSpender.plan` answers `Prepared.ChangeBlocked` and plans nothing, whether or not the payment
would have had change. `reserve` refuses an index past the cap. Change never moves the receive guard.

## Restore

Two operators per address, until 20 unused follow the last used, per chain (`RestoreScan`). Incomplete if any answer is
missing. An address too crowded to list (more than a reply holds) counts as used for the search, so the 20 unused are
counted past it, and never as proven use: the proven depth moves only by a proven payment.

## Sweeps and imports

- A sweep or an import pays the wallet's **current** receive address (`AddressBook.receiveAddress`) and never calls
  "New address", so it never moves the cursor, also at the limit.
- The SimplyCash import scans with a gap of 30 per chain (then 60 and 100 with "Scan deeper", the most `WatchOnlyScan`
  takes), to match upstream. That is the import's own scan of the old wallet, not the SimplySats wallet's limit.

## Level 3

Level 3 is switched off in this release. The setup choice is shown greyed out. This section documents how it works so it can be audited.

An offline signer spend uses the same planner, so its change follows the same rule. The signer accepts a change claim
only on chain 1 at the index the phone names, paying the key it derives itself.
