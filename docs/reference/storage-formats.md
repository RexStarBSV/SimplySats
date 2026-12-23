# Storage formats

Everything the phone writes, at the level a reviewer needs to judge it. No secret is shown here because none is stored
in the clear. Some files hold no secret and are not sealed; they are listed under "Not sealed" below. The authoritative list, with dates, is `gold/FORMAT-LEDGER.md`; sample vaults of every version, with the
secrets and test Keystore keys that open them, are in `gold/g6-storage.json`. Code: `core/vault/` (`Vault`,
`VaultWallets`, `VaultAppLock`, `OnDeviceFormats`), `core/SeedEnvelope.kt`, `core/SealedFile.kt`,
`core/PassphraseKdf.kt`, `core/lock/`, `core/ledger/LedgerState.kt`, `app/.../AndroidKeystoreKeys`. Tests: `VaultTest`,
`VaultReviewTest`, `StorageGoldTest`, `LockTest`, `WalletsTest`, `ScanStorageTest`, `ManifestTest`.

## Where

All files sit in the app's private files folder (`filesDir/vault/`). The manifest sets `allowBackup="false"`,
`fullBackupContent="false"` and data extraction rules that exclude every domain for cloud backup and device transfer, so
nothing reaches a cloud account or another phone. `allowAudioPlaybackCapture="false"`, `FLAG_SECURE` on the window
before any content, one exported component (the launcher activity). `ManifestTest` pins these.

Keystore keys are created StrongBox first, the TEE otherwise, non-exportable, with no screen-lock binding. A Keystore
fault is classified: permanent (key gone, failed authentication, unrecoverable) or "try again"; never a wrong secret.

## The app lock: `lock.json`

**Version 2** (written now):

```
{"v":2,"kind","salt","mem","iters","par","bind":"keystore-hmac-sha256","wrapped","seal","fp"}
A        = Argon2id(PIN or password, salt, mem, iters, par)               # 64 MiB, 3 passes, 1 lane by default
K        = HMAC-SHA256(Keystore key "simplysats.lock.mac.v2", "SimplySats-lock-bind-v2" || A)
wrapped  = iv || AES-256-GCM_K(lock key)   AAD = "SimplySats-lock-v2" || v, mem, iters, par (32-bit BE) || salt
seal     = HMAC-SHA256(Keystore key, "SimplySats-lock-seal-v2" || AAD || kind || wrapped)
```

- The lock key is 32 random bytes. The PIN or password is never stored.
- Every guess needs this phone's Keystore (the HMAC), so a copy of the file cannot be attacked elsewhere.
- `seal` needs no secret, so a lost Keystore key or a changed file is reported as damage (`KEY_UNAVAILABLE`, `DAMAGED`),
  never as a wrong secret, never counted, never delayed.
- `kind` is `pin` or `password`. Floor (`LockRules`): PIN 10 digits or password 8 characters, for every wallet including watch-only. At most 128
  characters. A lock written by an older version below that floor still opens the app; the lock screen then asks for a
  new one before going on.
- `fp` is the fingerprint add-on switch. The fingerprint opens screens only and never a key.

Version 1 (Argon2id wrapping the lock key under the Keystore AES key `simplysats.lock.v1`) is no longer read: a file of that
version reads as damaged. A `v` above 2 is refused as from a newer build and left alone.

## Wrong tries: `unlock throttle prefs`

SharedPreferences `simplysats-vault`, version 2: `unlock_v`, `unlock_fails`, `unlock_delay_ms`, `unlock_start_mono`,
`unlock_start_wall`, `unlock_boot`. Rule (`ThrottlePolicy`): 4 free tries, then 1 s doubling to at most 5 minutes. The
wait is measured on the monotonic clock within one boot; after a restart the wall clock is used and can never lengthen
the wait beyond the delay started. A `unlock_v` above 2 reads as the longest wait. Checks run one at a time under one
lock. **Never a wipe.**

## Each wallet: `wallets/<id>/`

Each wallet has its own folder and its own Keystore key `simplysats.wallet.<id>`. Adding, renaming or erasing one
wallet touches only its folder and key. Deleting the Keystore key is the real erase.

**`wallet.json`**: envelope version 2 `{"v":2,"alg":"aes-256-gcm","iv","ct"}`, sealed under the wallet's Keystore key,
with `wallet-<id>.json` as authenticated data. Contents version 1:

```
{"v":1,"id","name","level","watch","xpub","pub","words","bit25","created"}
```

`words` is the word count, `bit25` the one bit for a 25th word, `pub` the account public key. No private key, no word.
An optional `"move":true` (left out when false) marks a wallet whose coins are being moved to a new wallet; older
readers ignore it.

**`seed_state.json`** (level 1 only), version 2: the words in a fixed-size AES-256-GCM blob under a random data key; the
data key wrapped with Argon2id under the lock key (in hex) as its passphrase; that blob wrapped under a Keystore key
(`wrapKey` is `v3`, nothing else is read). No 25th word. Opening a seed needs the PIN or password, the lock's
Keystore HMAC and the seed's Keystore key: this phone's hardware.

- `wrapKey` `v3` (since 2026-12-02): the blob is wrapped under a key of its own, `simplysats.wallet.<id>.seed`, separate
  from the wallet key. Moving a wallet to level 2 deletes the seed file, reads the folder back to check it is
  gone, and then deletes this key; the wallet key stays, because `wallet.json` needs it.
- This deletes the words and the key from the phone. It cannot reach blocks the flash memory may keep: a copy of an old file
  that survives there is wrapped under a key that is deleted.

At start the phone repairs a move that did not finish: a level 1 record whose folder holds no seed file becomes level 2, and a
level 2 record never keeps a seed file, its temp copy or the seed key.

**`signer.json`** (enrolled level 3 only), version 1: same envelope, authenticated data `signer-<id>.json`; contents
`{"v":1,"instance","account_ref","device","label","name"}`, all public. Written before `wallet.json`, so a crash
leaves an unfinished folder that start-up sweeps.

Levels 2 and 3 have no `seed_state.json`: the level 2 folder holds `wallet.json` only (`Level2SetupTest` checks the
whole vault for any phrase, seed, entropy, private key, xprv or 25th word in raw, hex and Base64 forms).

**`current.txt`**: the id of the wallet last shown. No version.

## The fiat rate: `settings/fiat`

Version 2 (2026-12-21) keeps a typed rate for each of several currencies (a frozen list of currencies, plus one unit of the user's own) and
the one shown: a fixed size whatever it holds, the same seal, 16-byte slots in a frozen, append-only order (layout in
`gold/FORMAT-LEDGER.md`, sample S7). A version 1 record is still read and carries over as one rate; a build that only knows version 1
reads a version 2 record as no rate and opens normally. Version 1 (2026-12-05). The user's own fiat rate, kept so it can be shown beside amounts (display only; nothing is fetched).
It is sealed under an HKDF-SHA256 subkey of the lock key (the 32 random bytes the PIN or password opens), with the same `SealedFile` AES-256-GCM seal
the wallet files use. The file is a fixed 208 characters of Base64 (156 bytes: IV, 128 plain bytes, tag), written when the
lock is set and always there after, so neither its presence nor its size shows whether a rate is kept. With no rate (never
set, or removed) it holds random bytes of the same length. A record that is missing, cut, changed, from another phone or made
under another key reads as no rate: never an error, never damage, never an erase offer. The lock key does not change when the
PIN or password is changed, so a change keeps the record readable. The app can read or change it only with the typed PIN or
password, and forgets it when it locks; after a fingerprint unlock it stays hidden until the secret is typed. It is not in the
backup file. Details in `gold/FORMAT-LEDGER.md`, samples S6 and S7 in `gold/g6-storage.json`. Code: `core/vault/FiatRecord.kt`,
`Vault.readFiat`, `Vault.writeFiat`, `Vault.readFiatBook`, `Vault.writeFiatBook`. Tests: `FiatRecordTest`, `StorageGoldTest`.

## Sealed records of use and history: `settings/throttle`, `settings/network`, `scan/<wallet id>/state`

Version 1 (2026-12-05). What a person inspecting the phone could read about the wallet's history and use is sealed, with the
mechanism of `settings/fiat` (`SealedFile` AES-256-GCM under an HKDF-SHA256 subkey) and a different root: a non-exportable Keystore
HMAC key of this phone (`simplysats.seal.mac.v1`; the unlock counters use their own, `simplysats.seal.throttle.v1`, released since rc1) instead of the lock key, because the app reads these before and while it is
locked and a PIN is not available then. Each record has its own subkey (its path, with the wallet id for a scan state, is the
HKDF info), a fixed plain size (throttle 128 bytes, network 16 KiB; scan state the smallest of 64 KiB and four times each step
up to 16 MiB that holds it; a larger state is refused) and zero padding, so the file shows its size step and nothing else. A copy of the files is useless on another
phone; code that runs as the app on this phone can open them. Plain files of earlier builds are read once and sealed in place.
Details, the migration order and the failure rules are in `gold/FORMAT-LEDGER.md`; samples in `g6-storage.json`
(`sealed_records`). Code: `core/vault/DeviceSeal.kt`, `SealedThrottleStore.kt`, `net/NetworkStore.kt`, `ledger/LedgerState.kt`.
Tests: `SealedTracesTest`, `StorageGoldTest`.

## Scan state: a frozen, additive record

**`scan/<wallet id>/state`** (sealed, see above) is a format every release opens. Line 1 `simplysats-scan-v1`, line 2 the SHA-256 of
line 3, line 3 JSON `{"v":1,"kr","kc","cursor","seen","uc","done","viewed","secret","rp","pend","rep","held","coins","txs"}` and the
optional `rsv`, `out` and `lap`:

- `kr`, `kc`: the highest receive and change index paid by a proven transaction. `cursor`: where "New address" was moved to.
  `seen`: the highest receive index seen paid by any transaction. `uc`: the used change indices. `done`: when the last complete
  pass ended. `viewed`: when the history was last opened. `secret`: the spreader's random 32-byte key (not key material).
- `rp`: 1 or 0, the restore-pending flag (the two-operator restore check has not completed since the wallet was kept). Absent reads as 0.
- `pend`: payments sent that no complete pass has reported yet. `rep`: for each coin, the operators that listed its transaction.
- `held`: coins proven earlier that the last complete pass could not re-check (txid, vout, sats, place, height, pin, when last
  proven, why, immature flag).
- `coins`, `txs`: the coins and transactions of the last complete pass, with their states and pins.
- `rsv`: the receive indices claimed for a Keep apart batch and not yet proven paid.
- `out`: the claimed indices whose sweep went out, may have, or is being sent. Rows of index, txid (null while it is being sent),
  when it was handed over, and the old coins it takes (`txid:vout`). Such an index is held back from every use.
- `lap`: the claimed indices whose hold ran out by age while their sweep's old coins were still unspent. Rows of index and those
  coins. A later batch that sweeps any of them pays the same address again, so two old groups are never linked through one
  address pair. Dropped when the address is proven paid or the coins are gone.

`held`, `rep`, `rsv`, `out` and `lap` are additive: absent in older files, read as none. A body that breaks any rule (an `out`
row not of 4 members, a `lap` row not of 2, a `held` row not of 10) is read as damaged as a whole; the damaged notice shows and a fresh
pass rebuilds it. No xpub, no word. Samples: `gold/g12-upgrade/` (rc4 has a row in each of `rsv`, `out`, `lap`, `held` and `pend`).

## Rebuilt, never trusted

Not formats a later release must open as plain files: the headers are re-checked on load and the network choices fall back to defaults.

- **`headers/<network>`**: accepted headers above the pack, 80 bytes each; re-checked on load. Public chain data, not sealed.
- **`settings/network`** (sealed, see above): `{"v":1,"bridge":...}`, the minimum independent sources, the user's servers and
  "only mine". A record that does not open reads as the defaults and is kept beside before the next save.
- **`settings/addressbook`** (sealed, see above): `{"v":1,"items":[...]}`, your saved payees (a name, an address or PayMail, an
  optional note). Not a secret. A record that does not open reads as an empty book and is kept beside before the next save.
- **`settings/txnotes`** (sealed, see above): `{"v":1,"items":[...]}`, the notes you put on transactions, by transaction id. Not a
  secret; the same open-and-set-aside behaviour as the address book.

## Not sealed

Files that hold no secret and no history of use. A reader of the files sees them, and `docs/guide/security-model.md` says so.

- **`lock.json`**: the lock kind, its cost settings, the fingerprint switch, the wrapped lock key and the seal. See above.
- **`lock_lost_seen`**: a one-byte marker of the first start that could not open the lock, cleared when the lock opens again.
- **`keystore_busy_seen`**: a start count and a first-seen time for starts where the Keystore could not say whether the lock key
  is there. After five such starts over at least six hours the lock is treated as unreadable (then the two-start rule above
  applies). Cleared when the lock opens again.
- **`headers/<network>-older-<start>`**: segments of older public headers kept for a restore. Their names and sizes show which
  block range a restore needed.
- **`tor-cache` and `tor-state`**: the Tor library's own cache and state, in the app's private storage. Their times show when
  the app was last online, and the state holds the entry relays Tor chose.
- **`current.txt`**: the id of the wallet shown first.
- **`simplysats_settings`** (Android preferences, outside the vault folder): the app language.
- **`settings/network.unreadable-<millis>`**: a network record that did not open, kept beside the new one.
- **`settings/addressbook.unreadable-<millis>` and `settings/txnotes.unreadable-<millis>`**: an address book or notes record that did not open, kept beside the new one.

## Rules every format follows

- Each format has its own version. A reader refuses a version it does not know and says so; it never guesses.
- A version is never redefined; a change is a new version, with a ledger row and a new sample beside the old ones.
- Every release opens every old version (`StorageGoldTest` opens every sample on every build).
- The restore constants cannot be changed by any of these formats.
