# Lookups, spreading and circuits

Code: `core/electrum/` (`Spreader`, `LookupEngine`, `ElectrumClient`, `ElectrumAddressSource`, `TorElectrumTransport`,
`PinnedTrust`, `UserServer`, `Scripthash`), `core/TorGroups.kt`, `core/EgressPolicy.kt`, `core/Transport.kt`,
`core/net/` (`NetworkSession`, `NetworkSettings`), `core/OlderHeaders.kt`, `tor-shim/`. Tests: `SpreaderTest`, `PrivacyTest`,
`LyingServersTest`, `ClientStrictnessTest`, `ScanSpreadTest`, `ScanEgressTest`, `SendEgressTest`, `PayMailEgressTest`,
`BridgeEgressTest`, `EgressPolicyTest`, `TorElectrumTransportTest`, `PinningTest`, `NetworkModesTest`,
`ModeChangeSocketsTest`, `OperatorIdentityTest`, `SecondOperatorReporterTest`, `BucketGapTest`, `OlderHeadersRouteTest`,
`ClientNameTest`, `PinMismatchReportTest`, `SweepCircuitsTest`, `ClosingTest`.

## Rules

1. The xpub never leaves the phone: not to a source, not to a host, not in a log. `PrivacyTest` searches every request
   byte for the xpub text, its raw 78 bytes, the chain code, the account public key, the spreader secret, the words and
   the address strings.
2. Lookups are per address, as ElectrumX script hashes: SHA-256 of the P2PKH locking script, byte-reversed, hex
   (`Scripthash`; vectors `gold/g8-scripthash.json`). A server that indexes the chain can map a script hash back to the
   address, so a server learns the addresses it is asked about.
3. Tor first. A direct connection needs the user's switch, per session, and is refused for every request, not only the
   first, once the mode is no longer `ONLINE_DIRECT`.
4. No accounts, no device id, no telemetry. Logs hold no key, word, address or amount; error texts are kept as the system gives them.

## Operators

An operator is who runs the servers, judged from address blocks, certificates, software and banners. The app counts
operators, not hosts (`BuiltInOperators.mainnet` in `Spreader.kt`):

| Operator id | Endpoints (TLS, port 50002) |
|---|---|
| `gorillapool` | `electrumx.gorillapool.io` |
| `satoshi-io` | `sv.satoshi.io`, `sv2.satoshi.io`, `sv3.satoshi.io`, `sv.electrumr.sv`, `sv2.electrumr.sv`; `electrum.api.sv` pinned `70ded2ee13d587e7a371d02a85c56451987155db3f312cb827c1b09f93f2d77b`; `neptune.api.sv` pinned `397ab30438dc76e05a493ae909256cf83739fa7dfa0541e26797170c39ae025e` |

The `api.sv` hosts use self-signed certificates issued by Satoshi.io, so they are endpoints of that operator, not a
third operator. Each built-in server passed, over Tor, with remote name resolution: verified TLS (or the pin),
`server.version` 1.4 or newer, an equal tip hash across servers and against a public explorer, the genesis and block 170
headers, history and unspent lists for an old public address, a transaction that hashes to its id, and a Merkle branch
that folds to the header's root. The list is re-checked before each release. Candidates that failed: a self-signed
server that did not serve old transactions, an adapter that returned an empty history for a used address, and servers
that did not answer. No built-in server publishes an onion address.

**User-added servers.** `UserServer.parse(address, pin)` reads `host[:port]`, `ssl://host[:port]` or
`tcp://<v3 onion>[:port]`, and an optional pin (64 hex, either case, colons or spaces allowed, optional `sha256:` or
`sha256/` prefix). It refuses a bad pin, a pin on plain TCP, plain TCP to a clearnet host, address literals, `localhost`
and local names. An operator is named by host, not by host and port (`NetworkSettings`, `UserEntry.operatorId`): servers
of one host are one operator (their endpoints are grouped), and a host that is, or is under, one of the domains in
`BuiltInOperators.domains` (`satoshi-io`: `satoshi.io`, `electrumr.sv`, `api.sv`, `electrum.server.sv`,
`electrumx.stn.sv`; `gorillapool`: `gorillapool.io`) is an endpoint of that built-in operator. Any other host is an
operator `own-<12 hex of SHA-256 of the host>`. "Use only my servers" needs two operators at a minimum of 2.

### Pinning

`PinnedTrust`: for an endpoint with pins, the connection is accepted only when the SHA-256 of the leaf certificate's
SubjectPublicKeyInfo equals a pin (constant-time compare). The host name check and validity dates are not applied to a
pinned endpoint: the key is the identity. No trust on first use: a pin is only one written in code or typed by the user.
A mismatch is `PinMismatch`: in a lookup it flags the operator as a bad source, also when another endpoint of the same
operator then served (`LookupEngine.Pass` keeps the mismatches and `LookupReport.flagged` carries them); in a broadcast
it counts as "did not take" for that endpoint, and `Broadcaster.Sent.pinMismatch` names the operator even when another of
its endpoints took the transaction. Endpoints without pins use the platform trust store with the host name check.

## The spreader

`Spreader(operators, secret)`: highest random weight over HMAC-SHA256 keyed by the wallet's spreader secret (32 random
bytes, stored in the scan state file; it decides who is asked what and is not key material). For each address the
operators are ranked; the assignment is stable across passes, close to even, and adding an operator moves only the
addresses the new one takes.

| Purpose | Traffic kind | Operators asked per address |
|---|---|---|
| `ROUTINE` | LOOKUP | the first ranked |
| `RESTORE` | RESTORE | the first two |
| `PRE_SPEND` | PRE_SPEND | the second ranked, never one that reported the coin (see below) |
| `SECOND_SOURCE` | SECOND_SOURCE | the same, for the manual check of every coin (More > Addresses) |
| `SWEEP_KEY` | SWEEP | every operator |
| `SWEEP_IMPORT` | SWEEP | the first two |

`PRE_SPEND` and `SECOND_SOURCE` need two operators, and `RESTORE` does too unless the minimum of sources is 1; without them
they throw `NotEnoughOperators`, which the app shows as "cannot check" or "fewer than two are set". A sweep uses a fresh random spreader secret, never the wallet's.

With the two built-in operators, routine use shows each operator about half of the addresses; a restore shows both every
address. A restore from words and a restore from a backup file ask two operators; a watch-only xpub does not.

**Who confirms a coin.** `CheckCoin.reportedBy` holds the operators that listed the coin's transaction in the history of the coin's own address in the pass that
found it (`ElectrumAddressSource.reportersAt`, saved per coin by `WalletLedger`). `Spreader.plan` takes them
as `avoid`: the checker is the first operator of the address's ranking that is not one of them (rank 1 is the first such
operator, rank 2 the next), whatever the ranking is at the time of the check, so adding or removing a server between a
pass and a spend cannot make an operator confirm its own coin. The reporters are saved in the scan state file (`rep`, keyed `txid:vout`; a file from before it was per coin has the bare txid, read for each of its coins until a pass rewrites it; absent
in older files, read as unknown). An address whose reporter is unknown gets no checker: the pre-spend check is "cannot
check now" and the manual check says Unknown; nothing is guessed.

**Batches.** Each operator's addresses in a pass are cut into 4 buckets by a keyed hash of the operator and the address
(the same bucket in every pass), each bucket's order shuffled. Each bucket runs on its own connection and Tor circuit. Before each bucket the engine waits a random gap (400 to
4,000 ms) counted from the end of the bucket before it (`Batch.gapMs`; from the start of the round for the first), so a
long bucket never shortens the gap after it. Every request is preceded by a random pause (50 to 700 ms). A per-operator sliding rate limit, a request cap
and a pass deadline apply; a restore and an import have no pass deadline, since a large wallet over Tor needs more than the
routine bound. Every pass, a restore included, has a stall bound: once attempts that got no reply at all (an open or a request that timed out or broke) have added up to 90 s since the last reply, nothing more is asked, the pass ends incomplete and no operator is blamed; the screen says there was no answer from the network, with Retry and Go offline. A Tor stream open is cut at 60 s. A per-operator cap per pass defers extra addresses (never moves them to another operator);
the deferred ones are asked in further rounds of the same pass on fresh buckets. Transactions and branches are asked of
an operator that listed them, on the circuit of the bucket that asked about the address. Each transaction is fetched once, on the first bucket that listed it; if that operator refuses or fails, the other operator is asked and so learns the transaction id. A reply over the length limit for a transaction is an operator's claim until another says the same: the next ranked operator is asked once (it learns that txid), the first is marked if the other serves it within the limit, and only when every operator asked sent more is it set aside (with their names on Home).

**Strictness.** `ElectrumClient` refuses anything outside the protocol (`ProtocolViolation`); a JSON-RPC error is
`ServerRefused`, an abstention. The JSON reader refuses duplicate keys, bad UTF-8, leading zeros, control characters,
trailing text and depth over 32; messages never repeat input. Caps on history count, response bytes, transaction size
and Merkle depth.

## Circuits

The bundled Tor (`tor-shim`, Arti 0.44) runs a SOCKS5 listener on 127.0.0.1 only, on a random port. It serves only a
client that presents this start's 16-byte random secret as its SOCKS user name. The SOCKS password names the isolation
group: streams of one group may share circuits, streams of different groups never do. Names are resolved by Tor (SOCKS
address type 3), never on the phone. Arti's keystore is the memory-only ephemeral one.

| Traffic | SOCKS password | Shared by |
|---|---|---|
| Lookups, restore, pre-spend check | `lookup:<tag>` | one bucket |
| Broadcast | `broadcast:<tag>` | one broadcast to one operator |
| Sweep and import | `lookup:<tag>`, the sweep kind in the hash | one sweep bucket; a sweep's broadcast and "seen" checks, one operator each |
| Older headers of a proof | the circuit of the proof's bucket (`lookup:<tag>`) | that bucket; the proof's operator is asked |
| Older headers, fallback | `headers:<tag>`, a fresh tag for each segment fetch | one segment fetch |
| PayMail | `paymail:<tag>` | one payment's discovery, destination and hand-over |
| Header sources, tips and sync | `headers` group | header requests only |
| Relay bridge | `bridge` (`bridge:<tag>` for older headers asked of it) | bridge requests only |

`tag` = first 16 hex characters of SHA-256 over a label, the traffic kind and a random 128-bit token
(`TorGroups.circuitKey`). A new token is a new group; a kind never shares with another kind; a broadcast never rides a
circuit that carried lookups.

**Older headers.** A coin below the shipped checkpoint pack needs a segment of up to 1,000 older headers.
`WatchOnlyScan.fetchOlder` asks the operator that served the proof (`AddressSource.headerFeed`, `blockchain.block.headers`
on the proof's own connection and circuit): that operator knows the height already. Only if it gives nothing valid are the
header feeds tried, in order, each wrapped with `HeaderFeed.withIdentity` and a fresh tag of its own, so the traffic kind
`PROOF_HEADERS` is in the group `headers:<tag>` and never in the shared `headers` group. No older-header request is ever
on a circuit shared by two buckets or two wallets. A segment is taken only if the shipped ladder anchors both ends
(`OlderHeaders.take`), then written to `headers/<network>-older-<start>` in the vault folder (at most 64 files) and read
back, checked again, at the next start (`OlderHeaders.Disk`, `HeaderService`), so each range is asked once per install.

The shim keeps at most 16 live groups, 5 of them for app-wide purposes, so 11 for per-identity groups; the transport
holds at most 10 connections open at once (`MAX_LIVE_CIRCUITS`) and retries a pool-full reply with the same token after
a pause. A group the shim refused is not asked again for 30 seconds.

## The egress rules

`EgressPolicy.tierFor` decides per traffic kind; `Transport` and `TorElectrumTransport` are the only classes that open
sockets, and both ask the `NetworkGate` (the session) first.

| Mode (`NetworkMode`) | Lookups, broadcast, headers, sweeps | PayMail | Relay bridge |
|---|---|---|---|
| `OFFLINE` (every start) | refused with `Offline` before any socket, name lookup or Tor start | refused | refused |
| `ONLINE_TOR` | Tor | Tor; direct only for one payment after a Tor refusal and the user's consent (`directOnce`) | Tor (clearnet https or onion) |
| `ONLINE_DIRECT` (the "Connect without Tor" switch) | direct to host names | direct | direct to a public host; an onion bridge is refused |

Only host names are connected to: an address literal, `localhost` or a local name is refused before anything is sent.
With Tor down and the switch off, nothing connects and the app says "No route". `NetworkSettings.withoutTor` lives in
memory only; every start is offline and on Tor (`NetworkModesTest` recreates the session and finds both).

Each connection records whether it was opened over Tor. A connection opened without Tor asks `NetworkGate.checkDirect`
before every request (`TorElectrumTransport.Connection.exchange`, `Transport.converse` writes, `Transport.send`), which
refuses unless the mode is still `ONLINE_DIRECT` (or, for PayMail, the one payment was agreed to). Every transport also
registers each socket with the gate (`NetworkGate.watch`), and `NetworkSession` closes all of them whenever the mode
changes, in either direction (`ModeChangeSocketsTest`). Both transports are made with the session's gate; the default is
`NetworkGate.CLOSED`, which refuses everything. A request already sent when the mode changes is cut; the next one is refused.

Closing the app (`AppHolder.onCleared`, when the last activity finishes or the task is removed) goes offline, cancels
every ledger's pass (`LedgerHub.cancelAll`) and the sweep session, and stops Tor on a scope that outlives the holder.
In the non-Tor mode only the move into it starts a bridge probe and a pass; a change of setting while in it does not.

"Go online?" is asked in the view models (`NetworkSession.ensure`) for send (planning, signing and submitting a signer
answer), sweep, import, restore and refresh. Opening Home runs a pass only when already online.

## Minimum independent sources

`Minimum independent sources`: 2 (default) or 1, saved in the network settings. Restore, the pre-spend check and
broadcast need two distinct operators at 2. At 1: a warning on switching; a "Single source" badge on Home; the pre-spend
check still uses a second operator whenever one answers and is skipped only when none can be reached, with the review
saying "Checked by one source only" and a per-spend tick; a restore asks two operators for each address (one when one is
set) and fails closed: with two set and one down it ends `INCOMPLETE`, it does not go on with the one that answered; never
0; proof checks against held headers are never relaxed.

## Header sources

`HeaderSourceSpecs.defaultsFor("mainnet")`: `electrum://sv.electrumr.sv:50002` (ElectrumX `blockchain.headers.subscribe`
and `blockchain.block.headers`; same operator as `satoshi-io`) and `https://anvil.sendbsv.com` (an Anvil node), plus the
relay bridge's header feed while it serves headers. All run under the most-work rule (see [headers](headers.md)). They are
used whether or not "Use only my servers" is on: that switch limits who is asked about addresses, not where headers come from.

## What each party learns

| Party | Learns | Does not learn |
|---|---|---|
| Lookup operator, routine | its share of the addresses (about half with two operators), in up to 4 fixed groups per round that it may be able to tie together by timing or through a transaction fetched once for several of them, and when | the IP address, the xpub, the rest |
| The same, after a restore | every address of the wallet | the IP address, the xpub |
| Second operator, pre-spend | the addresses of the coins being spent | the IP address, the xpub |
| The other operator, when the first cannot give a transaction | the transaction ids of its share, and the id of a transaction another operator said is over the length limit | the IP address, the xpub |
| The next ranked operator, for an address both lists of which the first operator refuses as too long | that one address, once, on a circuit of its own | the IP address, the xpub, the rest |
| Second operator, manual check | the addresses of every coin of the wallet | the IP address, the xpub |
| Every operator, paper key sweep | the paper key's address | the wallet's addresses |
| The operator that served a proof | the height of the coin's block again, as a request for older headers (it knew it) | nothing new |
| Header source, as fallback only | that someone downloads headers; which older segment, on a circuit of its own per fetch | addresses |
| Broadcast operators (the same two operators as the lookups) | the transaction, and it may link it to the addresses it already knows | the IP address |
| PayMail host | the amount, the payment, its own user (a basic-destination host: only that this name was asked, with a placeholder sender handle; no amount, no payment) | the IP address (unless consented), other addresses |
| PayMail host on a v3 onion | the same as any PayMail host, over plain http inside Tor's own end-to-end encryption; an onion is never asked without Tor and never by name outside Tor | the IP address, any clearnet name lookup |
| DNS-over-HTTPS resolver (SRV lookup, only when a PayMail domain's own address gives no PayMail document): `cloudflare-dns.com`, then `dns.quad9.net` only if the first could not answer (a resolver reply with no stated length is read to the server's close, within the size and time limits; elsewhere a reply without a length or chunks is refused) | the PayMail domain name (the first resolver sees every name looked up; the second only those the first could not answer) | the IP address (Tor only; never the system resolver, never UDP), the amount, the payee's alias, the wallet |
| Relay bridge | the transactions sent; header requests | addresses |
| The phone's network | that the phone uses Tor | anything else |
| The phone's network and DNS provider, only in the non-Tor mode or for one consented PayMail payment | the name of every server and PayMail host asked (the phone resolves it and sends it as SNI) | the requests |

## Stated limits

- The one browser handoff: More > About has a button, **Check for a newer version**. After a confirmation it opens the repository's releases page in the phone's browser, or copies that web address. The app itself makes no request: the browser is outside the app's Tor setting, so the site sees the connection, and SimplySats sends nothing.
- An address is always in the same bucket of its operator (the bucket follows a keyed hash and a fixed count of 4, never the
  pass or the size of the wallet), so each round of a pass shows an operator at most 4 groups; a pass that widens its search, or defers addresses past the cap, adds rounds on fresh circuits. It cannot join them by address, but a transaction fetched once for several groups, and timing, can.
- An address that lists more than a reply holds is read by its unspent list from the same operator and circuit; only when both lists are over the caps does a second operator learn it. A flood of an address past both operators' caps sets that address aside, named; its coins are held, never lost, and the rest of the wallet is read as ever.
- An operator can try to link buckets by timing; pauses and gaps reduce this, they do not remove it.
- Hidden common ownership between operators cannot be seen.
- The loopback SOCKS port is reachable by other apps; the per-start secret and the random port limit what they can do.
  The port is not written to the log. A connection that has not presented the secret waits in a pool of its own (8 places,
  2 seconds, the oldest dropped to make room) and takes one of the 64 served places only after it has, so silent
  connections from another app cannot shut the wallet's own out; a fast flood of connections can still push a handshake
  of the wallet's own out of that pool. Nothing is sent after a refused login.
- Every `server.version` says `electrum/4.5.8` with protocol `1.4` (`ClientId`): the string Electrum's desktop client
  sends, so the app is not named. It can still be recognised by behaviour (a history request per scripthash, no
  subscriptions, a Java TLS hello). The header source sends the same.
- The kept older segments are public data, but the set of them shows which ranges of the chain hold the wallet's older
  coins, to whoever can read the app's private storage.
- Not run on a device: that Conscrypt honours the host name check, and that the emoji font is no longer asked for (see
  [Device checks](device-checks.md)).
- The scan widens its search on unproven use, so a server can make it ask the next 20 addresses and so learn them. A
  restore stops, incomplete and blaming neither operator, once 3 windows of 20 have been read past the last address that
  both operators list as used. An operator is named for leaving out a transaction only when it is mined 6 blocks (`LAG_BLOCKS`)
  or more under the phone's own tip and was proven by this run: one that is only a few blocks behind, or a line only one
  operator has (the mempool, an invented one), names nobody. One operator that omits what the other lists can likewise keep the restore check of a
  wallet with 40 or more used addresses unfinished, and nobody is blamed. A wallet that was kept with its restore check unfinished tries that check once per
  session. Only where the proven depth, the shown address and the change index may move is bounded (see
  [gap rules](gap-rules.md)).
