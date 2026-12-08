# Spending

One planner, `core/send/WalletSpender`, serves every level; nothing bypasses it. Every level ends in the same private
`out(...)` path. Code also in `core/SpendBuilder.kt`, `core/CoinSelection.kt`, `core/FeePolicy.kt`, `core/TxBuilder.kt`,
`core/PreBroadcast.kt`, `core/Broadcast.kt`, `core/send/SecondOperatorCheck.kt`, `core/paymail/`, `core/bridge/`.
Tests: `SendTest`, `BroadcastTest`, `SpendBuilderTest`, `PaperSpendTest`, `SignerSendTest`, `SignerMergeTest`,
`DnsSrvTest`, `PayMailDnsTest`, `PayMailDnsSendTest`, `PayMailSendTest`, `PayMailClientTest`, `PayMailBasicTest`, `PayMailBasicSendTest`, `PayMailOnionTest`, `PayMailOnionSendTest`, `RelayBridgeTest`, `SpendingReviewFixesTest`.

## The order

1. **Prepare** (needs the network): proven coins only (`SpendSource`; never a coin of 1 satoshi, an unproven coin, an
   immature coin, or a coin held by a payment still going out); selection (`SpendBuilder.estimate`, or every proven coin
   for send max); the plan is **frozen** exactly as it will be reviewed (destination scripts, amounts, fee, change,
   change index, coins); then the **second-operator check** on those coins; only then is the quote offered.
2. **Review**: every output with its address seal, the fee, the change with its seal, a line when a remainder went to
   the fee, the total. One composable (`QuoteRows`) draws it at every level.
3. **Sign**, by level:
   - Level 1: the typed PIN or password (and the 25th word) opens the account through `Vault.withAccount` (Argon2id,
     the Keystore HMAC, the throttle; never the fingerprint).
   - Level 2: `PaperSpender.sign` with the typed words (see below).
   - Level 3: the signer's response, checked by `SignerWire.readResponse` (see the [wire format](signer-wire-format.md)).
4. **Reserve** the coins and the change index in the ledger; sign exactly the reviewed coins (`buildSignedFromPayments`), so no
   second selection can change them.
5. **Compare**: `SpendBuilder.verifyPlanPayments` compares the signed transaction with the frozen review:
   every payment output in order, the change output and its key, the fee, the balance, the set of coins, the reviewed
   change and coin values. Any difference releases the reservation and returns `Refused`; nothing is sent.
6. **Final check** `PreBroadcast.check` on the signed bytes: scripts, signatures, fee caps.
7. **Out**: the PayMail host if any, then the wallet's own broadcast, with the relay bridge alongside.
   Before the first request the payment is saved as handed over and flagged `MayHaveGoneOut`; only a judged answer clears the
   flag, and from then on the coins stay held until a mined proof (see Outcomes).

Review lifetimes: 5 minutes at level 1 (`MAX_REVIEW_MS`), 30 minutes at level 2 (`PAPER_MAX_REVIEW_MS`) and level 3
(`SIGNER_MAX_REVIEW_MS`). A stale, replaced or used review is `Stale` and signs nothing. If the second operator's last
answer is older than 5 minutes (`MAX_REVIEW_MS`) at level 3, or older than 30 minutes (`PAPER_MAX_REVIEW_MS`) at level 2,
when the spend goes out, the coins are asked about again first.

## Amounts, dust and change

- Send max: every proven spendable coin minus the fee. Not offered for a PayMail name (the host needs an amount).
- An amount above the proven spendable balance, or one the balance cannot pay with its fee: `Insufficient(spendable,
  wanted)`, both shown.
- A payment under 546 satoshis (`TxBuilder.DUST_SATS`): `Dust`.
- One change output at the lowest safe change index (see [gap rules](gap-rules.md)). A remainder of 545 satoshis or less
  has no output and goes to the fee; exactly 546 is kept as change.
- The address on the review is read back from the script that will be paid. A wrong-network address is `BadAddress`.

## Coin selection

`CoinSelection` implements BRC-221: deterministic and order-independent. Candidates are put in canonical order of their
36-byte outpoints; the seed and the random stream come from that order and a wallet secret; ties are broken with the seed
key; a key's coins are spent all or nothing; coins of 1 satoshi are never selected.

The secret (`SelectionSecrets`) is HMAC-SHA-256 of `simplysats coin selection v1` under the 32-byte account private key,
derived inside the level 1 unlock, held in memory only and wiped when the app locks. The first review of an app run, and
every level 2 and level 3 review, is selected with an empty secret (the documented degraded mode), because no account
private key exists on the phone at that moment. Signing always uses exactly the reviewed coins, whatever the secret.

## Fees

One fixed rate, `TxBuilder.DEFAULT_FEE_PER_KB` = 500 satoshis per 1,000 bytes; no server is asked. `FeePolicy` hard caps:
more than 50 satoshis per byte, or more than 10,000,000 satoshis (0.1 BSV) on one transaction, is refused outright; a
warning shows at a fee of 10 percent of the amount or more (amounts under 546 are not judged). Checked by the builders
before signing and again by `PreBroadcast` from the coins and outputs.

## The second-operator check

`SecondOperatorCheck` runs `listunspent` for each coin's address through `Purpose.PRE_SPEND`, so each address goes to its
**second** ranked operator, on circuits of the `PRE_SPEND` kind. Every coin must be listed unspent, with the same value
and at the coin's proven height.

- Listed spent, another value, another height, or unknown: `Prepared.CoinSpent`; the coin is marked for a fresh pass
  (back to Reported until proven again); no signing is offered. There is no warning-only path.
- No second operator answers for every coin: `Prepared.CannotCheck`, nothing marked. With the minimum independent
  sources set to 1 and no second operator reachable, the spend can go on with the per-spend "Checked by one source only"
  tick.

The same lookup is behind the manual check (`SecondSourceCheck`, `WalletLedger.checkWithSecondSource`, More >
Addresses): `Purpose.SECOND_SOURCE`, every coin of the ledger, a verdict per coin (`CoinVerdict`: still unspent, spent,
unknown). Spent coins are marked for a fresh pass with `markForRecheck`, as above. With fewer than two operators it
returns `CannotCheck`. Tests: `SecondSourceCheckTest`.

## Broadcast

`Broadcaster` sends `blockchain.transaction.broadcast` to two different operators, one after the other, each on a fresh
circuit of the `BROADCAST` kind. Fewer operators than the minimum of sources (2 by default, 1 if set): `NotSent`, nothing opened.

| Operator's answer | Meaning |
|---|---|
| result is the transaction's id | taken (`ACCEPTED`) |
| error saying already known, already in the mempool or chain (not "conflict") | counted as taken (`ALREADY_KNOWN`), but no node judged it: when no operator accepted it with its id, the outcome is `MayHaveGoneOut`, shown as may have gone out, and the hold is flagged, except for the one case of a P2P host's own acceptance below |
| error code 1 or 2 (the node judged it) | `Rejected`, final; the second operator is not asked. The refusing operator has the signed bytes, so the coins stay held (`MayHaveGoneOut` outcome) |
| could not open | nothing taken; the next operator is asked |
| anything else (lost, timed out, cut, not JSON, off protocol, another txid, any other code, including -32700, -32600, -32601, -32602) | unclear: it may have gone out |
| route blocked by the policy | stops everything: `NotSent` |

A rejection after one operator already took it does not undo it, and it does not make the payment plain `Sent`: the outcome is `MayHaveGoneOut` with the refusing operator's words, and the coins stay held.

## Outcomes and pending spends

- `Sent`: a pending spend (`PendingSpend`, saved as `pend` in the scan state) holds the coins and the change index until
  a pass reports the transaction. Home: "Sent, not yet seen by a source". A payment that was handed over, is not flagged and
  is not reported after a day (`MAX_AGE_MS`) with a complete pass is flagged `MayHaveGoneOut`, never let go. An unmined listing only stops that age flag; the hold goes only on a mined proof. A payment that was
  never handed over is not flagged: it is dropped at that age as before.
- Host-accepted payment (ruling S-1, changed 2026-12-05; before, host acceptance with every operator "already known" stayed held):
  `Sent` (not flagged, `judged = false`, `hostConfirmed = true`, the coins reserved as a normal unmined payment until a pass
  proves or beats it) exactly when all of these hold: the P2P host's receive answer is `HostAnswer.Accepted` and names a txid
  equal to the transaction the wallet built (`Accepted.txid`; a host that names none, or another id, does not count); every
  operator asked answered with the id or with "already known" (`Broadcaster.Sent.everyAnswerTaken`: no rejection, error,
  timeout, unreachable or blocked operator, and no endpoint with a certificate that is not its pinned key); and at least one operator answered. The reading: the host put the payment on the
  network first, so the operators' "already known" is the host's own broadcast. Anything else keeps the held outcome:
  "already known" from operators with no host acceptance, a host that named another id or none, any operator that
  failed, and the basic destination (no host acceptance exists there). Tests: `PayMailHostAcceptedTest` (all four
  combinations, no-answer and error cases, that a txid mismatch is never `Sent`, the basic destination), `BroadcastTest`
  (the `everyAnswerTaken` count),
  with the level 2 case in `PaperPayMailTest` and the level 3 case in `SignerMergeTest`.
- `MayHaveGoneOut`: the pending spend is flagged. It is **never aged out**. A flagged hold is settled only by a mined proof:
  a pass that proves the transaction (confirmed or immature), a proven mined transaction that spends one of its coins, or the
  user's explicit "Release these coins" after a warning. A listing that is not mined does not settle it, and neither does the listing stopping or the transaction vanishing from it. It applies to a refusal by a node or a host that has seen the bytes (`Rejected`, `HostRejected`), a lost or
  unclear answer, an "already known" answer when no operator accepted the payment and no P2P host accepted it naming this transaction, an operator that refused it after another took it, a PayMail host that took or may hold the transaction when the
  operators then refuse it, and a relay bridge that took it after the operators refused.
- `handedOver`: saved at the top of the broadcast, before the first request. A pending spend that was signed but never
  handed over (a level 2 payment waiting for a radio when the app stopped) is released when the state is read again. A row
  saved before the marker existed (eight elements) counts as handed over when it has a txid, and as never sent when it has
  none. If the reservation is gone when the hand-over is saved, the payment is refused before any request. While a
  broadcast is in flight "Release these coins" skips its hold, and Home counts it as sent, not as may have gone out; the
  answer then lands on the hold. After a process death only the saved flagged hold remains, and it is a normal
  `MayHaveGoneOut` hold.
- A reorganisation after a flagged hold was settled by proof can bring the coins back with no hold, while anyone can
  still rebroadcast the old bytes. It is rare, and only a later payment that spends those coins can lose.
- `NotSent` and `Refused`: the reservation is released, because no party holds the signed bytes. The exceptions are a
  `NotSent` or a `Refused` after a PayMail host took the payment or may hold it, which are flagged `MayHaveGoneOut`, and a
  level 2 `NotSent` that is kept for a retry, which goes back to "not handed over".
- A send runs to its end in a process-scoped runner (`SpendRunner`), so a rebuilt screen reads the outcome and never
  offers a second payment while one is in flight.

## Level 2 specifics

`PaperSpender.sign`: radios read before deriving, after deriving and after the last use of a key; words, 25th word,
seed, entropy and checksum bits held in char and byte arrays and zeroed in `finally`; `NotThisWallet` (one answer for any
mismatch) unless the derived public key and chain code equal the stored xpub; the signed transaction is held in memory;
`broadcast` refuses while every radio is off; a signed transaction is kept through an absence of up to 5 minutes
(`ABSENCE_MS`); no secret is ever kept through an absence. `PaperMemoryTest` dumps the heap after a whole paper spend and
searches it for the phrase, the 25th word, the seed, the entropy, the master, account and signing keys and the xprv.

## Level 3 specifics

Level 3 is switched off in this release. The setup choice is shown greyed out. This section documents how it works so it can be audited.

The request is built once from the frozen plan (payments in order, then change). A coin whose parent transaction is over
4,000 bytes (`MAX_PARENT_BYTES`) or whose parent is not held is left out, named, and the others offered
(`Prepared.SignerParents`); a request over 150 frames (`MAX_REQUEST_FRAMES`, 160 bytes each) is refused whole
(`Prepared.RequestTooBig`). Parents come from the proofs the last pass held in memory. A bad answer is
`SendResult.BadAnswer`: nothing reserved, the review stands, another answer can be scanned.

## PayMail

Send only (`core/paymail`).

1. `GET https://<domain>/.well-known/bsvalias` over Tor (a v3 onion domain: see "Onion hosts" below), then `POST {"satoshis": n}` to the P2P payment destination
   (capability `2a40af698840`). If that gives no PayMail document, the SRV record is looked up: see "DNS SRV discovery" below.
2. Templates: `{alias}` and `{domain.tld}` filled URL-encoded; the result must be https, no user name or fragment, port
   443 or none, the PayMail domain or a subdomain; leftover braces refused. Redirects: same host exactly, https, port 443,
   at most 3; a POST is repeated only on 307 or 308.
3. The offer, checked in the client and again in the spender: 1 to 10 outputs, none below 546, summing to exactly the
   amount, scripts 1 to 1,000 bytes, a printable reference. A host with neither destination: `NO_P2P_DESTINATION`;
   without a receive route: `NO_RECEIVE_ROUTE`. Caps: 64 KiB body, 16 KiB headers, 45 s per request, 120 s for the
   conversation.
4. The review shows "Claimed by the host: *name*" and every host output with its seal; a non-P2PKH output is "Not an
   address" and needs a second confirm.
5. After signing and `PreBroadcast`: hand-over through the BEEF route (`5c55a7fdb7bb`) when the host lists it and every
   parent proof is held and folds to a held header, else the raw route (`5f1323cddf31`); metadata `{}`. Then the wallet's
   own broadcast. BEEF is plain BRC-62 (`0100beef`), parents sorted by txid with their BUMPs (BRC-74), then the payment,
   under 2 MiB.

| Host answer | Result |
|---|---|
| 2xx (a txid in the body must be ours) | taken; broadcast; `Sent` |
| 4xx except 408, 425, 429 | `HostRejected`: nothing broadcast by this app, the host has the bytes, so the coins stay held |
| 5xx, 408, 425, 429, redirect, another txid, cut, slow, oversized, lost | broadcast anyway; `Sent(hostConfirmed = false)` |
| BEEF route refused (4xx) | the raw route is tried |

A host that refuses Tor (SOCKS refusal, 403 or 451 on discovery; 403 or 451 on the destination)
gives `PayMailTorRefused`; "Ask without Tor, this once" then covers that one payment's requests only
(`EgressPolicy.Config.directOnce`), stored nowhere. If a rejection mentions a note, the same transaction is sent once
more with `{"note":"Payment"}`. Discovery parses the body as JSON whatever its content type: a 200 that is not a capability document is `NOT_PAYMAIL` (or an SRV trigger), a 503 is `UNREACHABLE`. A hand-over that was answered by a followed redirect and then failed on a later hop is `Lost(mayHold = true)`: the host read the body.

### DNS SRV discovery

For a clearnet domain only (`DnsSrv`, `SrvResolver`, `DohSrvResolver`, `PayMailClient.viaDns`). The lookup is made only when
discovery at `https://<domain>/.well-known/bsvalias` ended in one of: HTTP 404 or 410; a 200 whose body is
not JSON; a body over the size cap (`TOO_BIG`); a name Tor cannot resolve (SOCKS 0x04). A 403, 451, 503, a refused
connection, a 500, a JSON document without capabilities, or an untrusted certificate is not a trigger.

- Tor only. With Tor not running (including the mode that connects without Tor), no lookup is made: `DNS_NEEDS_TOR`,
  with no connection. Tor is enforced again by the transport at send time (`torOnly`): Tor lost between the check and
  the send sends nothing. With `direct` set ("ask without Tor, this once") no lookup is asked for at all, and the
  ordinary outcome for the domain's own address stands. A lookup that fails is `DNS_LOOKUP_FAILED`. When the resolver says there is no
  record (NXDOMAIN or no answer), the earlier outcome stands: `NOT_PAYMAIL`.
- Resolvers (`DohSrvResolver.BUILT_IN`, one constant), tried in order, each with its own time (20 s) and size cap
  (4096 bytes): `https://cloudflare-dns.com/dns-query`, then `https://dns.quad9.net/dns-query` (Cloudflare's onion resolver
  did not answer over Tor in a live check and is not listed). An RFC 8484 POST of `application/dns-message`; the answer must be 200 with that
  media type. An unreachable resolver, a late or oversized answer, a malformed one or SERVFAIL hands over to the next;
  NXDOMAIN or an empty NOERROR answer ends the lookup. The lookup rides a Tor credential of its own, not the payment's.
  The first resolver sees every name looked up; the second only those the first could not answer. Never
  the system resolver, never UDP or port 53.
- Wire format (`DnsSrv`): a random id, recursion desired, one question of type SRV, class IN, no EDNS. The answer is
  refused unless: QR set, opcode 0, TC clear, the id matches, one question that echoes the asked name (case folded), at
  most 8 answers, each an IN SRV record for exactly the asked name, rdlength within the message and ending exactly at the
  target name. Names are read with at most 4 pointers, each strictly backwards, labels of letters, digits, hyphen and
  underscore, 255 bytes at most. Every record is validated first (`DnsSrv.choose`): the target the
  domain or under it, a lower-case plain host name (letters, digits, hyphens; at least two labels; not an address, not a
  local name; at most 253 bytes), port exactly 443, never the root name ("no service"). The choice is then RFC 2782
  (lowest priority, then a weighted choice with the injected random) among the records that pass; none passing is
  `DNS_TARGET_REFUSED`. A domain whose service name (`_bsvalias._tcp.` + domain) exceeds 253 characters is
  `DNS_LOOKUP_FAILED` before any query, and any exception on the DNS path is converted to the same.
- The target must be the domain or a subdomain of it, else `DNS_TARGET_REFUSED` and no connection to it. It is then
  fetched at `https://<target>/.well-known/bsvalias` over Tor with full TLS validation for the target name, and its
  capability templates must stay on the target or under it (`PayMailTemplate.expand(..., scope)`), not merely under the
  domain. A host that turns Tor away on that leg is `HOST_DECLINED`; the direct offer is for the domain's own address.
- No cache, no logging of names (the transport's log line names the role `dns` and the tier only). One lookup per review.
- The offer carries `viaDns` (the target), the quote `hostDns`, and the review shows "PayMail host found through DNS:
  *target*" beside the address and its seal.

Tests: `DnsSrvTest` (query bytes, hand-built answers: compression loops and forward pointers, truncation at every length,
wrong id, type, class, owner and question, extra answers, mixed case, huge rdlength, record choice, target refusals, a
seeded fuzz), `PayMailDnsTest` (the end-to-end client over a fake Tor proxy and a fake resolver on the TLS rig: an SRV-only
domain paid, each trigger, the targets refused, a lying resolver, resolver order and limits, no cache, the built-in list,
Tor down), `PayMailDnsSendTest` (the review line).

### Onion hosts (plain http)

A PayMail domain that is a syntactically valid v3 onion (56 base32 characters, lower case, the checksum and version
byte right, `.onion`; no user name, no port, no subdomain: `Endpoint.isV3Onion`, `PayMailName.isOnion`) is a host on
its own terms:

- Discovery is `GET http://<onion>/.well-known/bsvalias` on port 80, never https first. Only when Tor reports the
  connection refused (port 80 not served) is https on 443 tried once; a host that did not answer at all is not asked twice.
- Templates: http (port 80 or none) or https (443 or none), and the host must be exactly that onion (no subdomain, no
  other onion, no clearnet host). A clearnet domain still takes https only: an http template there is `BAD_TEMPLATE`
  (`PayMailTemplate.checked`). `HostUrl.tls` carries the scheme of each target.
- Tor only: a request that would go direct (`direct`, or Tor not running) is `ONION_NEEDS_TOR`, with no connection
  made; there is no clearnet fallback and the "ask without Tor, this once" offer never arises for an onion
  (`PayMailTorRefused` is never thrown for one; a 403, 451, 503 or HTML page from an onion is `HOST_DECLINED`).
- A redirect is never followed (`BAD_REDIRECT`). Size, time and capability rules as for any host.
- An onion that does not answer (connection refused, timed out, descriptor not found or any other Tor failure) is
  `ONION_NOT_ANSWERING`; a 404 on discovery is `NOT_PAYMAIL` (no SRV record can exist for an onion).
- The quote carries `hostOnion`, and the review shows the line "The host is a private Tor address (onion)". The
  destination address, seal and the byte-for-byte checks are unchanged.

Plain http is accepted for a v3 onion because the onion address itself authenticates and encrypts the link, so TLS adds
nothing there. This is SimplySats's own rule for PayMail, not a published standard, and plain http is never accepted
for any other host.

Tests: `PayMailOnionTest` (name table, template table, scheme per host kind, direct and Tor-off refusal, off-onion
template, redirect, not-answering mapping, timeout, size and capability rules), `PayMailOnionSendTest` (the label).
The opt-in `RegtestPayMailHostTest` scenario onion-plain pays a handle on a second PayMail host on regtest in full over a real Tor client.

### Basic destination fallback

A host that lists no P2P destination but lists the basic one (capability name `paymentDestination`) is used as a
fallback, and only then; a host with both is paid by P2P. One `POST {"senderHandle":"anonymous@invalid.invalid","dt":"<UTC ISO-8601 seconds>"}`
(`PayMailClient.BASIC_SENDER_HANDLE`, a fixed placeholder: real basic hosts answer 400 without a sender handle) to the
expanded template (no amount, signature, `pki` or `verifypubkey` call, no retry; a 400 is `HOST_DECLINED`) must answer `{"output": ...}` with exactly one
output: hex of a 25-byte P2PKH script, or a Base58Check mainnet P2PKH address that the wallet turns into the script
(`PayMailHost.checkBasicAnswer`). Any other script, size, bad hex or address, a list of outputs or an `amount`,
`satoshis`, `sats`, `value` or `script` field is `NOT_PLAIN_ADDRESS` (a missing output is `BAD_ANSWER`). Capability keys are matched exactly (the lowercase BRFC id; a P2P destination that is not a string is
`BAD_TEMPLATE` and does not fall back, while a `paymentDestination` that is not a string counts as not offered). A resumed level 3 request returns to the
review for the tick before an answer frame is counted (`SendViewModel.openWaiting`). The offer is
`PayMailOffer.basic`, with no receive routes, one output of the requested amount, checked again in the spender. The quote
carries `hostNotTold`; signing is refused (`HostNotToldNotTicked`, `HOST_NOT_TOLD_UNTICKED`) unless
`hostNotToldTicked` was set for that review. After signing there is no hand-over: no `submit`, no BEEF, and the host
is not contacted again; the result is `Sent(hostConfirmed = true)` as there is no host answer to wait for.

## The relay bridge

`core/bridge`. Address rules (`BridgeUrl.parse`): https on a public host name, or http or https on a v3 onion; refused:
no or another scheme, plain http to a clearnet host, address literals, `localhost`, local names, a bad onion, a user
name, query or fragment. A path prefix is allowed. Kept in the sealed `settings/network` record in the private
folder (`v`, `bridge`, `minSources`, `servers` with each user server's address and pin, and `onlyMine`); see storage formats.

- **Broadcast**: `POST {bridge}/api/broadcast` with `{"rawTx":"<hex>"}`. 2xx with a string `txid` equal to ours (and an
  optional non-negative whole `peers`) is taken; another txid is `TXID_MISMATCH`; 402 is `Charges` (reported once per
  session and address, never paid); anything else, a lost answer or 60 s without one is `Failed`. Asked on its own thread
  at the same time as the operators, only after the phone's own check and the operator count passed. Never instead of
  the operators.
- **Headers**: `GET {bridge}/api/v1/chain/tip/longest` gives the tip; `GET {bridge}/chain/header/{height}` one header
  each (at most 200 per batch). Each answer is a JSON object: `height` (integer, 1 or more), `hash`, `merkleRoot`,
  `prevHash` (64-hex, display order), `timestamp`, `bits`, `nonce` (integers 0 to 2^32-1; `bits` as a number),
  `version` (signed 32-bit). The tip adds `validatedAt` and `peers`, ignored. The 80 bytes are rebuilt (`version` LE,
  `prevHash` and `merkleRoot` reversed, `timestamp`, `bits`, `nonce` LE) and their double SHA-256 must equal `hash`;
  `height` must be the one asked; `prevHash` must link. Then the usual header rules and the most-work rule.
- **Probe**: reads the tip and the header at the tip's height, both must hash to their claims and agree. 404 on the
  header endpoints means broadcast only.

These are the endpoints of Sable bridges; any bridge that serves the same API works.
