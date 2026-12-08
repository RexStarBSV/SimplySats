# Proofs and coin states

Code: `core/Tsc.kt`, `core/Merkle.kt`, `core/WatchOnlyScan.kt`, `core/electrum/DepositCheck.kt`,
`core/electrum/ElectrumAddressSource.kt`, `core/ledger/` (`WalletLedger`, `LedgerState`, `LedgerHub`). Tests:
`WatchOnlyScanTest`, `LedgerTest`, `ScanFixesTest`, `ScanSpreadTest`, `ScanEgressTest`, `RegtestTest` (needs a node).

## What a pass does

A pass reads the wallet's addresses in rounds, through the spreader (see [lookups](lookups-and-privacy.md)), per
address: `blockchain.scripthash.get_history`, then `blockchain.transaction.get` for every transaction it lacks, then
`blockchain.transaction.get_merkle` for every mined one. It continues until 20 unused addresses follow the last used
one on each chain. Caps on bytes read, bytes held, requests and time end a pass as **incomplete**: no coins at all.
What is wrong with one address or one transaction does not: such a pass is **complete with a set-aside list** (below).

## Progress

A pass, restore or long read that has run 3 seconds shows a bar and one line (`ScanUi`, `scanUi`): "Reading address 34 of about 80" (filled bar),
"Reading a large transaction: 12 MB from server 1", "Waiting for a server: 20 s" (after 5 s with no answer), or the time so far (moving bar); the
set-aside count links to the list; Cancel ends the pass incomplete, blaming nobody and losing nothing proven. With the system's animations off the
bar does not move; a screen reader hears the line at most every ten seconds. It reads memory only: it makes no request. Home and the restore step
show it; the sweep screens do not yet.

## What a pass sets aside

A pass that read and proved everything except named places ends `Notice.PARTIAL`, never `NONE`, and lists each place with
its reason (`WatchOnlyScan.Complete.setAside`, `LedgerSnapshot.setAside`); Home says it in one line per reason. No coin at
a set-aside place is in a total, and nothing is skipped without a reason on screen.

| Reason | What it is | What happens to its coins |
|---|---|---|
| `HISTORY_TOO_LONG` | the address lists more than 10,000 lines, or a reply over 8,000,000 bytes, and its unspent list is over the same caps at both operators | none counted; coins proven earlier are held |
| `TOO_MANY_TRANSACTIONS` | the pass would list over 10,000 transactions, and this address, one of the longest, could not be read by its unspent list either | as above |
| `TRANSACTION_TOO_LARGE` | a listed transaction is over 32,000,000 bytes (as said by every operator asked), or pays or spends more than 10,000 entries a summary keeps: what it pays and spends is unknown | a coin at an address that lists it, mined at or below its height (it could spend it), is not counted; newer coins and other addresses are |
| `BUSY_BUDGET` | not read this pass: the share of the pass kept for crowded addresses (16 MiB of replies) or for long transactions (128 MiB) was spent | none counted this pass; held; read again next pass, in a random order |
| `COINS_NOT_READ` | a crowded address was read by its unspent list, and more than 100 smaller coins on it were left unread | the coins that were read count; a coin proven earlier that is not among them is held |

**A crowded address** (over 10,000 lines or 8,000,000 bytes in a reply, or one of the longest when a pass would list over
10,000 transactions, longest first whatever their size) is read by `listunspent` of the same operator instead of its history: every listed coin's transaction
is fetched and proven as for any coin (largest value first, at most 100 a pass), so a coin with no proof is Reported and
never Proven. That a coin is unspent rests on the operator's word, as it always does; the check that every unspent line
is in the history is the one thing given up. A crowded address counts as used for the search and moves the proven depth
only through a proven payment, as ever. An address both lists of which are over the caps is asked once of the next ranked
operator (it then learns that address; see [lookups](lookups-and-privacy.md)); if that is over the caps too the address is
set aside. The ledger remembers a crowded address for 8 passes and asks its unspent list only, then tries its history again.

**A long transaction** (over 3,000,000 bytes, up to 32,000,000) is read as a stream: hashed to its txid while it arrives and
read by a parser that accepts exactly what `Tx.parseExact` accepts, keeping only the outputs that pay the account and the
inputs that spend a transaction listed in the pass (`SparseTx`). The bytes are not kept, so it cannot be sent on or put in
a BEEF. Its proof is required before any coin from it counts. A summary keeps at most 10,000 matching inputs and outputs (about 1 MiB),
whatever the transaction pays the wallet; one with more is set aside `TRANSACTION_TOO_LARGE` once its bytes have hashed to its
txid. A reply over the limit is only an operator's claim before that hash can be checked, so the next ranked operator is asked
once as well: if one serves it within the limit the first is marked as a source that sends what cannot be true, and only when
every operator that could be asked sent more is it set aside, with the operators named on Home. It is read once per run. A long
read waits for bytes (no byte for 20 s ends it) and for as long as a 50 KB/s link needs for 64 MB; one that stalls or runs out
of time is left for a later pass (`BUSY_BUDGET`), once, and is never asked of a second operator in the same pass. A streamed read must keep 8 KB/s of the transaction it carries (16 KB/s of hex) once its first 30 s are over (rate cut), ends at the user's cancel, and may take 30 minutes by the engine's cap, but the transport ends every streamed read at 1,280 s (64 MB reply cap / 50 KB/s), so in practice 21.3 minutes and a 32 MB transaction needs about 25 KB/s of transaction (50 KB/s on the wire) (one operator may spend at most half of a pass's 1 hour and 128 MiB of long reads); the time long reads take does not count against the pass deadline. One that is cut, stalls or is too slow is tried on the next operator in the same pass (a strike, nothing
more); it marks the first operator only when that operator had sent more bytes than the whole transaction the other one then served.
When every operator was cut it is left for a later pass (`BUSY_BUDGET`), and after three cuts for four passes. A summary keeps the 10,000
largest matching outputs (the dust left out is counted and named `COINS_NOT_READ`) and refuses, once its hash checks, a transaction with
more than 10,000 matching inputs. A summary is read
again only when a transaction listed since could be one it spends (mined at or below its own height), or when more scripts are asked.

**Held coins.** A coin an earlier pass proved at a place a later complete pass set aside is not dropped and not counted: it is
kept as a held coin (`LedgerState.held`, with its pin and the time it was last proven), shown as "held, last proven
<date>, not re-checked" outside the balance. It is spendable only by "Spend held coins anyway", a per-screen choice whose
review says that the check before spending could not run for it and needs its own tick; a coin that is already spent is
simply refused by the network. A held coin is dropped when a pass reads its place again, or proves it spent.

## The proof rule

One proof checker: `Tsc.verify`. A transaction is **Proven** only if:

1. its raw bytes hash (double SHA-256) to the txid asked for;
2. the bytes are not exactly 64 long (a 64-byte transaction could pose as an inner Merkle node);
3. the Merkle branch the server gave, folded from that txid with 32-byte siblings, equals the Merkle root of the
   header **the phone holds** at the claimed height.

An ElectrumX branch becomes a `Tsc.Proof` (`MerkleClaim.toTsc()`); `StoreProofChecker` applies the hash and length checks
and calls the same `Tsc.verify`. There is no second fold. Below the checkpoint pack, the header comes from a ladder
segment (see [headers](headers.md)).

When the operators gave different heights for a transaction, each mined height not above the tip is tried, highest
first, within `MAX_PROOF_TRIES` (3) failures, asking first the operators that gave that height. A coin is Proven if a
proof folds at any of them.

A branch that does not fold is held against that source for that transaction, and the next operator is asked. A source
that sends bytes that do not hash to the txid, or a reply off the protocol, is marked for the rest of the pass. The
count is shown on Home ("N sources sent a proof that did not fold"). Marks do not last across passes.

## States

| Scan state | Ledger state (`CoinState`) | Shown | Spendable |
|---|---|---|---|
| CONFIRMED | PROVEN | Proven | Yes |
| IMMATURE (coinbase under 100 blocks) | IMMATURE | Immature | No |
| UNPROVEN (mined, no proof folded yet) | REPORTED | Reported | No |
| UNCONFIRMED (mempool) | REPORTED | Reported | No |

`Balance(proven, reportedOnly, immature)`: the big number is `proven`. Spending reads the snapshot's coins through
`SpendSource`, which offers only Proven coins and never a coin of 1 satoshi.

## Pins and reorganisations

Each Proven or Immature coin and history row carries `pin`: the hash of the header its proof folded to (`-` below the
pack), recorded where the proof folded. `WalletLedger.held()` runs in `snapshot()`, `finish()` and `reserve()`: a coin
or row whose pin the shared `HeaderStore` no longer holds at that height reads as Reported. So a reorganisation seen by
any wallet's or a sweep's header sync reaches every wallet at once, with no pass of its own. When the header sync sees a
change of chain, every coin and row at or above the fork goes back to Reported before the next pass. Proofs are also
re-checked every pass against the header held then.

State files written before pins existed have no pin; their coins read as Reported until the next pass proves them.

## Failure modes

| Case | Behaviour |
|---|---|
| No header source | `NO_HEADERS`: the last complete figures stay with their age, "Cannot verify now", nothing new is marked proven |
| A proof that does not fold | the coin stays Reported, the source is counted, another is asked |
| A pass that cannot read everything | no partial balance: the last complete result stays with `INCOMPLETE` and its age; the proven depth still moves up on what was proven |
| One address or one transaction that cannot be read (too long) | the pass completes with `PARTIAL` and the set-aside list above; the rest is proven as ever |
| A transaction over 3 MB | read as a stream up to 32 MB; over that, set aside `TRANSACTION_TOO_LARGE`, read once per run |
| An address over the history caps | read by its unspent list; both lists over the caps: set aside `HISTORY_TOO_LONG` |
| A source that invents or stalls | caps end the pass as incomplete |
| The phone's clock far off | `CLOCK_BEHIND` or `CLOCK_AHEAD`: "Check this phone's clock." |
| No route | offline, or Tor down with the direct switch off: `NO_ROUTE`, nothing connects |
| Fewer operators than needed for a restore | `NOT_ENOUGH_SOURCES`, nothing shown |
| A damaged scan state file | rebuilt by a fresh pass |

## Restore

`WalletLedger.restore()` runs `RestoreScan`: **two operators for every address**, on while 20 unused follow the last
used one, per chain. An incomplete restore is incomplete, never a guess. An operator that left out what another reported
is named (`SourceNotes.disagreeing`) only for a transaction that is mined at least 6 blocks (`LAG_BLOCKS`) under the
phone's own header tip and that this run proved: a mempool line, a younger one and an unproven one name nobody (an
operator that is only behind, or an invented line, is not blamed), and an unfinished restore names nobody. "Keep the wallet and check later" sets `restorePending` (saved as `rp`); the
two-operator check then runs at the next online pass and gives `RESTORE_CHECKED`.

The release gate test: create a wallet, receive through every route, wipe, restore from the words only; the proven
balance and the coins must be identical. It runs as property tests over fakes (`ScanSpreadTest`, `SendTest`,
`ImportSweepTest`) and end to end against a regtest node (`RegtestTest`, `RegtestSendTest`, `RegtestPaperTest`,
`RegtestSweepTest`, skipped unless `SIMPLYSATS_REGTEST` and `SIMPLYSATS_REGTEST_RPC` are set).

## What a proof cannot show

A proof shows a transaction is in a block of the chain the phone holds. It cannot show a coin is unspent, and it cannot
show that no transaction was left out. Those rest on the operators; the second-operator paths (restore, the pre-spend
check) catch one operator that disagrees, not all operators hiding the same thing.

## BEEF

The BEEF (BRC-62), BUMP (BRC-74) and Atomic BEEF (BRC-95) code builds the BEEF handed to a PayMail host (see
[spending](spending.md#paymail)). Proofs used for it are held in memory only.
