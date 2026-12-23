# Maintaining SimplySats

For the person who builds, checks and releases the app. Users should read the [guide](../guide/) instead. The signing steps
are in [Release signing](release-signing.md), the build checks in [Build and release](build-and-release.md), the phone
checks in [Device checks](device-checks.md).

## The upgrade and migration gate

The upgrade and migration gate: these tests must pass and the on-device procedure must be run before a beta release is announced.

- Tests (`:core:test`, package `upgrade`): `UpgradeGateTest` opens the frozen rc1 shapes in `gold/g12-upgrade` (wallets, lock and its
  throttle counter, held coins and pending spends, scan state, network choices, fiat rate, headers, and a backup file made by rc1,
  restored on a new phone); `UpgradeForwardTest` checks that a file with a newer version is refused with its own answer and
  left as it is; `UpgradeTruncationTest` cuts files at the end, at every byte (sampled for the network record and the backup file with paper pages, which cost a scrypt or are large), and requires a typed refusal or the exact original; it cuts one wallet's `wallet.json` and the first wallet's scan state;
  `VersionCodeOrderTest` requires `versionCode` to be strictly higher than the last line of `releases/version-codes.txt`
  for every new version. `StorageGoldTest` still opens every sample of `gold/g6-storage.json`.
- The upgrade chain: `UpgradeChainTest` opens a phone and a backup file written by each earlier release (rc1 before its tag and at its tag, rc2, rc3) and by
  rc4, and checks the rc4-only data (address book, notes, frozen coins, Keep apart records, backup version 2). Each pair is made by the writers of that
  release, never by hand: check out the release's source commit in a scratch worktree, run `Rc1FixtureMakerTest` (rc1 to rc3 source) or
  `Rc4FixtureMakerTest` with `UPGRADE_WRITE_GOLD=1` with the file absent, and add it with a dated ledger row. For every new release candidate, add its pair the
  same way before its tag, and add it to `UpgradeChainTest`. A candidate that changes no storage or backup writer needs none:
  rc5 writes what rc4 writes.
- Hashes: `StorageGoldTest` fails when any file in `gold/` (except `g9-backup`, which has its own `SHA256SUMS`), any vendored Inkan vector or any file under
  `releases/<version>/` has no ledger line or differs from its latest line. When a release's records are added to `releases/`, add one ledger row per file in
  the same commit.
- The rc1 files are frozen. A change to `gold/g12-upgrade` needs a dated entry in `gold/FORMAT-LEDGER.md`, and a format change
  needs a new version beside the old one, never a rewrite. When a new format version ships, add its frozen files beside the rc1 ones
  and keep the rc1 tests as they are.
- Add a line `<versionName> <versionCode>` to `releases/version-codes.txt` when a version is released, and raise the code by at least one for
  the next. `tools/release-files.py` refuses a release (not a rehearsal) unless that line is the last one.
- On a device: the [update and migration check](device-checks.md#update-and-migration-check) with `tools/upgrade-check/upgrade-check.sh`
  on a test phone, through the computer it is plugged into, radios off, no personal data read.

## Release files and naming

- One universal APK for phones, `simplysats-universal.apk` (arm64-v8a and armeabi-v7a), and a separate emulator-only
  asset, `simplysats-emulator-x86_64.apk`. Phones must not use the second one. Both carry the same signature, and each is
  sealed with its own `.inkan.json` and `.inkan.png`.
- A build without a key is named `...-unsigned.apk` and is not sealed.
- The tag is the version name exactly, with no `v` prefix (`0.1.0-rc1`, then `0.1.0`). `versionName` is set in
  `app/build.gradle.kts` and nowhere else; each later release adds one to `versionCode` and a line to `releases/version-codes.txt`.

## Order of a release

The APK embeds the source commit it was built from (`source_commit`, shown in More > About). The release must therefore
be built from a clone of the published repository at the release tag, never from the working repository, or the commit in
About would not exist where readers can fetch it.

1. Bump the version in the working repository. The tree must be clean, and `releases/signing-certificate.sha256.txt` must hold the pin.
2. The numbered steps of [Release signing](release-signing.md) are the one ordered list: snapshot, pass 1 (no key), pass 2 (fresh
   `HOME` and Gradle home), compare, `release-files.py`, then push the commit and the tag, then
   `gh release create <version> --verify-tag --prerelease` (a prerelease for `-rc1`), then commit `releases/<version>/` in the working repository.
   Nothing is pushed before the checks have passed in the clone; the undo recipe for an unpushed snapshot is in that document.

The details of the signing inputs are in [Release signing](release-signing.md).

## Reproducibility

- Two builds of the same commit, both unsigned, must be byte-identical. A signed APK is the unsigned one plus the signing
  block, which `compare-apk.py` checks.
- Two entries embed the git HEAD of the checkout that built them: `META-INF/version-control-info.textproto` and
  `resources.arsc`. A build in a checkout whose HEAD is another commit differs in exactly those two entries and nowhere
  else. Build at the release commit, or compare entry by entry.
- The Tor library is built by `:app:buildTorShim` with `cargo ndk` and `--locked --offline`. Compiler paths are remapped
  (`--remap-path-prefix` for the cargo home, the vendored crate folder and `tor-shim/`), so the library does not depend on
  where it was built. Rebuild it from a fresh `CARGO_TARGET_DIR` and compare the three hashes (arm64-v8a, armeabi-v7a,
  x86_64) when `tor-shim/` changes.
- The five `age` decryption tools under `app/src/main/assets/decrypt/` are checked against `SHA256SUMS`. Run
  `tools/build-age.sh` once before a release and confirm the hashes still match.

## Built-in servers

`BuiltInOperators.mainnet` in `core/electrum/Spreader.kt` lists only servers that passed every check below over Tor, with a
certificate that verifies against the platform trust store, or with the pinned key of a self-signed one. Servers are
grouped by who runs them, judged from address blocks, certificates, software and banner. Two hosts that share an operator
count as one.

Checks, run over Tor with names resolved by the proxy:

- TLS verifies (or the pin matches), `server.version` answers 1.4 or newer.
- `blockchain.headers.subscribe` returns a tip hash equal across servers and equal to a public block explorer's.
- The genesis header and the header at height 170 match.
- `scripthash.get_history` and `listunspent` are right for an old public address (the block 170 recipient).
- `transaction.get` hashes to its id, and `transaction.get_merkle` folds to the header's Merkle root.

Nothing is broadcast and no wallet data is sent. Re-check every built-in server before each release and update the list.
A third operator is added only when it passes; today two independent operators qualify. No server publishes an onion
address, so none is built in; a user can add one.

## Regtest tests

`RegtestTest`, `RegtestSendTest`, `RegtestSweepTest` and `RegtestPaperTest` run against a real regtest node with an
ElectrumX-protocol server in front of it (plain TCP, following reorganisations). They are tagged `RegtestNode` and are
reported as skipped, not failed, unless both variables are set:

```
export SIMPLYSATS_REGTEST=127.0.0.1:50001
export SIMPLYSATS_REGTEST_RPC=http://user:pass@127.0.0.1:18332
./gradlew --offline :core:test --tests '*RegtestSendTest*'
```

The first variable is the ElectrumX endpoint, the second the node's JSON-RPC (used for `getbalance`, `generate`,
`sendtoaddress` and `invalidateblock`). Run all four against a fresh node for each release. The tests use their own
in-memory files, never touch a vault, and name two entries for the one server so that the restore and the pre-spend check
have the two operators they need.

## Header checkpoint

The mainnet checkpoint pack, the ladder and a manifest are resources in `core/src/main/resources/checkpoints/`.

1. Get raw headers from height 0 to the new checkpoint plus 1,000, over Tor, from at least two independent public
   sources, and compare them byte for byte. The raw file is about 78 MB and is not in the repository.
2. `./gradlew --offline :core:writeHeaderPack -PrawHeaders=<raw file>` (optionally `-Pcheckpoint=<height>`, a multiple of
   1,000). The generator is a test-scoped tool; it checks every header from the genesis block to the checkpoint (linkage,
   proof of work, time, difficulty) and writes nothing on a failure.
3. Set `Checkpoints.MAINNET_BASE_HEIGHT`, the resource name, and the pinned values in `DifficultyTest`,
   `OlderHeadersTest` and `ShippedPackTest`; re-cut the two header fixtures from the raw file.
4. `python3 -I tools/verify_header_pack.py <raw file> [resource dir]` re-derives everything with the standard library
   only and shares no code with the generator. `--selftest` also feeds it corrupted copies, all of which must be refused.

## Gold vectors and the format ledger

Frozen fixtures that keep old backups, stored wallets and imports readable: see [Gold vectors](gold-vectors.md), `gold/GOLD.md`
and `gold/FORMAT-LEDGER.md`. A change to a gold file needs a ledger row, and a test enforces it.

## Device checks

Checks that need a real phone are collected in [Device checks](device-checks.md). Fill its record table for each release
and say in the release notes which checks ran and on what.

## Tor tests through an external proxy

Debug builds only: when `files/ext_socks.txt` (one line, `127.0.0.1:<port>`) exists in the app's private folder, `TorService`
reports Tor ready on that SOCKS5 proxy and does not start the bundled one. The code is `ExtSocks` and `ExtSocksProvider` in
`app/src/debug`; the provider installs `TorService.externalProxy` before the app starts, and `main` only holds the empty hook.
Steps for a test phone are in [Device checks](device-checks.md#tor-tests-through-an-external-proxy). `:app:checkReleaseNoExtSocks`
fails the build when a release class, the merged release manifest or a release APK's dex holds `ExtSocks` or the file name,
and `ExtSocksAbsentTest` runs against the release classes.

## Known limits

These are accepted limits of the current design, not unfixed faults.

- The paper card of a wallet with a 25th word carries the account xpub QR. Someone who holds the written words and the
  card can test 25th-word guesses offline. Keep the card and the words apart.
- The coin-selection secret is derived from the account key, which exists only after the typed secret opens it. The first
  review of each app run is therefore selected without it. The signed transaction always uses exactly the reviewed coins.
- The wrong-try throttle uses the wall clock after a restart of the phone. A thief who sets the date forward and restarts
  between tries saves the wait of one try per restart. The count of failures, Argon2id and the Keystore call per guess
  still apply.
- The Keystore HMAC key that binds the lock to this phone (`simplysats.lock.mac.v2`) is not rotated.
- The second-operator check is one more independent operator, not a proof: a coin that both operators hide is not caught.
  Only a proven coin can be spent, and a spend the network knows nothing of is rejected by the node at broadcast.
- A restore or a damaged state file drops every hold on coins, and Release frees every held payment at once.
- Lookup operators can try to link address buckets by timing; pauses and gaps reduce this and do not remove it.

## Cleartext to onion hosts

Plain http to a v3 .onion host runs on the app's own sockets through Tor, so it needs no manifest cleartext flag and does not go through the platform HTTP stack.
