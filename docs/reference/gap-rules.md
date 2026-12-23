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

- A One payment sweep or a paper-key sweep of one transaction pays the wallet's **current** receive address
  (`AddressBook.receiveAddress`) and never calls "New address", so it never moves the cursor, also at the limit. When a
  reserved address is unpaid (below) the current address is that one. While the receive side is waiting for a sweep to
  confirm there is no current address, and these sweeps are refused with that reason.
- The import from another wallet scans with a gap of 30 per chain (then 60 and 100 with "Scan deeper", the most `WatchOnlyScan`
  takes), to match upstream. That is the import's own scan of the old wallet, not the SimplySats wallet's limit. An old
  Electrum wallet's chains are scanned one at a time, the window moving out to the gap past the highest used index, at most
  100 keys per lookup.

### Keep apart in one round: what keeps a restore safe

A Keep apart batch of N transactions reserves N receive addresses even when N is more than the 20 the limit allows,
because a restore walks consecutive used addresses without limit: it stops only at 20 unused in a row after the last
used one. The guarantee is this single rule, `ReceiveGuard.batchReachable`, enforced three times:

> Walking the batch's receive indices upward, no index lies more than `LIMIT` (20) past the nearest used index (or
> batch index) below it. Every reserved index is the destination of a transaction of the batch.

1. **At the reservation** (`WalletLedger.peekBatch` / `reserveBatch`, through `AddressBook.peekReceive` /
   `reserveReceive`): the batch is the unpaid reserved indices first (lowest first), then new ones in a row from where
   addresses are given (`max(cursor, seen + 1, provenUsed + 1)`). It is refused unless the rule holds. It is the only
   way past `ceiling`, and only for the exact destination list of one sweep.
2. **At the send** (`SweepSender`): destinations are in address order and sent in that order. A transaction is not
   tried (`Result.Waiting`) if its index is more than 20 past the nearest used index below it or the nearest batch
   transaction already accepted. Failures are therefore never followed by a coin across a run of 20 unused indices.
3. **While it is out and after a failure.** From the moment of the claim every address of the batch is **held**
   (`LedgerState.outgoing`, index to the sweep's transaction id, its old coins and the time it was handed over; saved
   with the state, so a restart or an app kill does not forget it). A held address is never a hole, never the address
   shown, never listed to reuse and never offered to a batch, and `mayHaveBeenUsed` is true for any reserved address.
   Results record what became of each transaction: sent or answer lost (held until settled), or certainly not out
   (refused, failed its check, nothing sent, or the screen let go of it: freed). A hold ends only when (a) the
   address is proven paid, (b) a complete pass shows a confirmed transaction taking the sweep's old coins (the rule of
   `beaten` for a pending payment), or (c) `PendingSpend.MAX_AGE_MS` (a day) has passed and no source lists the
   transaction. So a source that has not yet indexed a transaction cannot turn its address into a hole that the next
   sweep would pay with another old group, which would link the two groups.
   When the guard would land on a held address (no proven use yet, the limit inside the batch), Receive shows no address
   and says it is waiting for the sweep to confirm (`ReceiveView.waiting`); "New address" refuses with that reason, and so
   does a One payment or paper-key sweep (`SweepError.RECEIVE_WAITING`). The same state is shown when the lowest hole lies
   beyond what a restore reaches from the proven depth.
   A hold has a hard limit: after a day with no source listing it, or after 7 days whatever a source lists (an unconfirmed
   listing proves nothing, and one source can keep a dropped transaction for ever), the hold ends. Its old coins are kept
   (`LedgerState.lapsed`) while still unspent, and a later Keep apart batch that sweeps any of them is given that same address
   (`AddressBook.lapsedHolds`, `peekReceive` with `prefer`), so two old groups are never linked through two addresses.
   A transaction handed to the network (accepted, answer lost, or a source holds it) is never released by a later failed try
   or by leaving the screen: its hold ends only by proof, a confirmed spend of its coins, or the limit above.
   A new batch counts only the proven use a restore reaches from nothing (`WalletLedger.reachableUsed`), so a second import during
   a gap-risk window cannot widen the stretch a restore misses.
4. **Holes.** An unpaid reserved index that is no longer held (`ReceiveGuard.holes`) is the address shown (lowest first;
   `holes` counts them; no "New address" meanwhile), the first destinations of the next Keep apart batch, and the
   destinations Send again pays. After every complete pass a reserved index is kept only while it bridges a gap
   (`ReceiveGuard.keepReserved`): some used index lies above it and the unused run around it, counting proven use only
   below it, is 20 or longer. A refused transaction whose coins moved elsewhere therefore does not hold up "New address":
   its address is let go at the next pass.
5. **Send again that can never work.** If 20 or more refused or failed transactions in a row stand before waiting ones,
   `SweepSender.canStillSend` says so, the waiting ones are listed as "cannot be sent" (`UnsentWhy.BLOCKED`) and Send again is
   not offered.

If a run of 20 or more unused indices before a proven used one exists anyway (`ReceiveGuard.gapRisk`, over proven use
only, so an invented payment cannot raise it), for example when 20 or more consecutive accepted transactions were dropped
from the mempool while a later one confirmed, Home and the Addresses screen say a restore could miss the later coins. The
remedy is **to receive any payment at the address shown**. While this risk stands, the address shown is the highest hole a restore
reaches (`ReceiveGuard.reachTop` plus the limit), because one payment there lets a restore read on 20 past it: it closes a
run of unused addresses only up to 39 long (a payment at index 19 from nothing, then up to index 39), a longer run needs more
than one payment, each at the highest hole then reachable. A small payment from another of the user's own wallets (My wallets),
or a Request of that address, does it, and the reserved addresses that then bridge nothing are let go. While the held addresses
are not yet holes no address is shown and the notice says it will appear once the sweep confirms; with no hole and nothing held (a
rebuilt ledger that lost its reserved set) it says the wallet cannot name one to pay. The wallet's own scan keeps looking: `WatchOnlyScan.searchFloor` is the highest reserved index, so the search
reaches 20 past it without ever moving the proven depth. A release after total failure removes only the new indices of the
claim, and only if the Receive screen has not shown an address after them.

Tests: `OneRoundSweepTest` (50 groups in one round, a failed transaction in the middle and its retry, the same address
paid by Send again, a refused transaction's address let go, no attempt after 20 unpaid in a row, a restore from the words
after a 30-destination batch with and without a failed transaction, the scan reaching a reserved address, the hold of a
transaction no source lists yet and its reload, a restart mid-batch, the waiting state and the refused second sweep,
twenty dropped transactions paid at the lowest hole and then restored, and the blocked Send again). `RegtestSplitSweepTest`
does the 30-address import and the restore against a real node.

## Level 3

Level 3 is switched off in this release. The setup choice is shown greyed out. This section documents how it works so it can be audited.

An offline signer spend uses the same planner, so its change follows the same rule. The signer accepts a change claim
only on chain 1 at the index the phone names, paying the key it derives itself.
