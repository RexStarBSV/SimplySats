# SimplySats format ledger

This is the list of everything the phone writes to its own storage, and of every frozen gold file. A format
version is never redefined: a change is a new version, with a new row here and a new sample in
`g6-storage.json` beside the old ones. Every release opens every version listed below, except those named under "No longer read". A reader refuses a version it
does not know and says so; it never guesses. `StorageGoldTest` fails the build if a format has no row or no
sample, if a ledger row has no sample, or if a gold file has no line or changed since its latest line.

## On-device formats

| Name | Version | Date | Read by |
|---|---|---|---|
| `lock.json` | 2 | 2026-12-01 | `Vault.readLock`, `Vault.openLock` |
| `seed_state.json` | 2 | 2026-12-01 | `Vault.openSeed` with `SeedEnvelope.open` |
| `wallet.json envelope` | 2 | 2026-12-01 | `Vault.readMeta` with `SealedFile.open` |
| `wallet.json contents` | 1 | 2026-12-01 | `Vault.readMeta` |
| `unlock throttle prefs` | 2 | 2026-12-01 | `ThrottlePrefs.read`, `UnlockThrottle.store` |
| `signer.json` | 1 | 2026-12-01 | `Vault.signerOf` |
| `seed_state.json wrapKey` | 3 | 2026-12-02 | `Vault.openSeed` |
| `settings/fiat` | 1 | 2026-12-05 | `Vault.readFiat`, `Vault.writeFiat` with `FiatRecord` |
| `settings/fiat` | 2 | 2026-12-21 | `Vault.readFiat`, `Vault.writeFiat`, `Vault.readFiatBook`, `Vault.writeFiatBook` with `FiatRecord` |
| `settings/throttle` | 1 | 2026-12-05 | `SealedThrottleStore.load` with `DeviceSeal` |
| `settings/network` | 1 | 2026-12-05 | `FileNetworkStore.load` with `DeviceSeal` |
| `settings/addressbook` | 1 | 2026-12-09 | `VaultAddressBook.load` with `DeviceSeal` |
| `settings/txnotes` | 1 | 2026-12-09 | `VaultTxNotes.load` with `DeviceSeal` |
| `frozen coins` | 1 | 2026-12-10 | `VaultFrozenCoins.load` with `DeviceSeal` |
| `scan state` | 1 | 2026-12-05 | `LedgerStore.load` with `DeviceSeal` |
| `settings/network plain` | 1 | 2026-12-05 | `FileNetworkStore.load` (read once, then sealed in place) |
| `scan state plain` | 1 | 2026-12-05 | `LedgerStore.load` (read once, then sealed in place) |

What each one is (all under the app's private files folder, none in any backup):

- `lock.json`, version 1 (no longer read, 2026-12-05). The app lock. `{"v","kind","salt","mem","iters","par","wrapIv","wrapped","fp"}`. `kind` is
  `pin` (10 or more digits; older locks of 6 or more are still read) or `password` (8 or more characters). A random 32-byte lock key is wrapped under the
  PIN or password with Argon2id (`SeedPassphraseWrap`, cost in `mem`, `iters`, `par`, salt in `salt`; the version,
  cost and salt are the authenticated data, prefix `SimplySats-lock-v1`), and that blob is wrapped again under the
  AES-256-GCM Keystore key `simplysats.lock.v1` (`wrapIv`, `wrapped`). `fp` is the fingerprint add-on switch. The
  fingerprint opens screens only, never a key. The PIN and password are not stored.
- `lock.json`, version 2 (2026-12-01). `{"v","kind","salt","mem","iters","par","bind","wrapped","seal","fp"}`.
  Every guess of the PIN or password needs this phone's secure hardware: Argon2id (`PassphraseKdf`, cost in `mem`,
  `iters`, `par`, salt in `salt`) gives A; `K = HMAC-SHA256(Keystore key simplysats.lock.mac.v2, "SimplySats-lock-bind-v2" ||
  A)`; the random 32-byte lock key is sealed under K with AES-256-GCM (`wrapped` is `iv || ct+tag`, authenticated data
  `"SimplySats-lock-v2"` plus version, `mem`, `iters`, `par` as 32-bit big-endian and the salt). `bind` is
  `keystore-hmac-sha256`. `seal` is `HMAC-SHA256(Keystore key, "SimplySats-lock-seal-v2" || the authenticated data || kind ||
  wrapped)`: it needs no secret, so a lost Keystore key or a changed file is told apart from a wrong secret. The HMAC key is
  non-exportable and needs no screen lock. A level 1 lock is a password of 8 or more characters or a PIN of 10 or more digits;
  a lock that only guards watch-only wallets keeps PIN 6 and password 8. Version 1 is still read, with its own authenticated
  data (`"SimplySats-lock-v1"`, built from the file's own `v`); it is rewritten as version 2 at the next successful unlock,
  the HMAC key first, then the file, then the old Keystore key `simplysats.lock.v1` is removed. A `v` above 2 is refused as
  from a newer build and the file is left as it is.
- `unlock throttle prefs` (2026-12-01; the app's SharedPreferences `simplysats-vault`). Version 1 (no
  version field, written before the review): `unlock_fails`, `unlock_next_at` (wall clock milliseconds). Version 2:
  `unlock_v` 2, `unlock_fails`, `unlock_delay_ms` (the wait the last failure started), `unlock_start_mono` (the phone's
  elapsed-realtime clock then), `unlock_start_wall`, `unlock_boot` (the boot count then). The wait is measured on the
  monotonic clock inside one boot; after a restart of the phone the wall clock is used and can never lengthen the wait beyond
  `unlock_delay_ms`. Version 1 is no longer read as a short wait: it, like a `unlock_v` above 2, reads as the longest wait from now,
  never as no wait.
- `seed_state.json`, version 2 (level 1 wallets only), in `wallets/<id>/`. The imported seed envelope format 2
  (`SeedEnvelope`): the words in a fixed-size AES-256-GCM blob under a random data key (`seedCt`, `seedIv`), the data
  key wrapped under the lock key in hex as its passphrase with Argon2id (`pwSalt`, `argonMemKiB`, `argonIters`,
  `argonPar`), and that blob wrapped under the wallet's own Keystore key `simplysats.wallet.<id>` (`wrappedDek`,
  `wrapIv`). `wrapKey` is `v3` (under the seed's own Keystore key, see below), a plain key that needs no screen lock; `v2` (the wallet's
  own key, written before 2026-12-02) is no longer read; the reader refuses any other value. No 25th word is in it.
- `seed_state.json` `wrapKey` `v3` (2026-12-02, "Change cold level": going to level 2 or 3 must delete a key,
  which is the real erase). The data key blob is wrapped under a Keystore AES-256-GCM key of its own, `simplysats.wallet.<id>.seed`,
  separate from the wallet key, so that deleting it (after the seed file's deletion is read back) is what makes a leftover copy of the
  file unreadable. The wallet key is never deleted by a level change, because `wallet.json` needs it. Nothing else in the file
  changes (still envelope version 2). New level 1 wallets and every raise to level 1 write `v3`. A `v2` seed is rewrapped at the
  next unlock: the new wrap is made and opened in memory and compared with the words before any file is written, then the file is
  written whole (a temp file, then a rename), read back and opened. The old bytes are kept in memory and written back on any
  exception or mismatch (the new key goes only if that worked), so the old file is never lost unless the new one has been read
  back and opened. Blocks of the old file may stay on flash, wrapped under the wallet key. Start-up also repairs a
  move that did not finish: a level 1 record with no seed file becomes level 2, and a level 2 or 3 record never keeps a seed file, its
  temp copy or the seed key. Sample S5 in `g6-storage.json`. A `v2` seed is no longer read (see "No longer read").
- `wallet.json`, envelope version 2, in `wallets/<id>/`. `{"v":2,"alg":"aes-256-gcm","iv","ct"}` (Base64), sealed
  under the wallet's Keystore key with the file name `wallet-<id>.json` as authenticated data.
- `wallet.json` contents, version 1: `{"v","id","name","level","watch","xpub","pub","words","bit25","created"}`. No
  key. `bit25` is the one bit kept for a 25th word; the word is never written. Levels 2 and 3 have no
  `seed_state.json` at all. An optional `"move":true` (2026-12-02, same version: older readers ignore a member they do not
  know, and the writer leaves it out when false) marks a level 1 or 2 wallet whose coins are being moved to a fresh level 3
  wallet; it is cleared when the wallet is kept for watching only (`watch` true).
- `signer.json`, version 1 (2026-12-01, level 3), in `wallets/<id>/`, only for a level 3 wallet enrolled with an offline signer. Same
  envelope as `wallet.json` (`{"v":2,"alg":"aes-256-gcm","iv","ct"}`, sealed under the wallet's Keystore key with the file name
  `signer-<id>.json` as authenticated data). Contents `{"v":1,"instance","account_ref","device","label","name"}`: the public half of
  the phone instance key (it only names the entry), the account reference, the device identity key (hex), the label of the invite and
  the device's own name. All public; no key, word or seed. It is written before `wallet.json`, so a crash leaves an unfinished folder
  that start-up sweeps. A level 3 wallet without this file only watches. Sample S4 in `g6-storage.json`.
- `settings/fiat`, version 1 (2026-12-05: the user's own fiat rate, shown beside amounts, display only). A fixed-size
  text file in the vault's private folder, written when the lock is set (or at the first unlock of a phone that has none) and
  after that always present, so its presence and size say nothing about whether a rate is kept: 208 ASCII characters, the standard
  Base64 of 156 bytes. With a rate the 156 bytes are `iv(12) || ct+tag`, the AES-256-GCM seal of `SealedFile` (file name
  `fiat.rate` as authenticated data) under an HKDF-SHA256 subkey of the LOCK KEY (the 32 random bytes the PIN or password opens; no salt, info `simplysats settings/fiat v1`; the lock key itself is never a cipher key), of 128 plain bytes: byte 0
  the version `1`, byte 1 the set flag `1`, byte 2 the code length and bytes 3 to 26 the code (UTF-8), byte 27 the rate length and
  bytes 28 to 51 the rate (plain decimal text, a dot, at most 12 integer and 8 decimal digits), bytes 52 to 61 the date entered
  (`YYYY-MM-DD`), zeros after. With no rate (never set, or removed) the 156 bytes are random. A record of another size, version,
  layout or key, or one that fails authentication, reads as no rate: never an error, never damage, never an erase offer. The lock
  key stays the same when the PIN or password is changed (`Vault.changeLock` only re-wraps it), so a change keeps the record
  readable and needs no re-seal. Readable and changeable only with the typed secret; the app forgets it when it locks. Not in the
  backup file. Sample S6 in `g6-storage.json`.
- `settings/fiat`, version 2 (2026-12-21: a typed rate for each of several currencies, and the one shown; display only). The
  same file, the same seal (Base64 of `iv(12) || ct+tag`, AES-256-GCM of `SealedFile` with `fiat.rate` as authenticated data, under the
  HKDF-SHA256 subkey of the lock key with info `simplysats settings/fiat v1`), now of 3,152 plain bytes and so 4,240 ASCII characters,
  always that size. Plain bytes: byte 0 the version `2`, byte 1 the set flag `1`, bytes 2 and 3 the shown currency as its place in the list
  (the slot number, big endian; `0xFFFF` none, `0xFFFE` the unit of the user's own), byte 4 the length of that unit's name and bytes 5 to 52 the name (UTF-8, 12 letters of any script fit),
  zeros to byte 63; then 192 16-byte slots named by `FiatCurrency.SLOT_CODES` (157 used, the rest zero, room to append) and a last
  slot for the unit of the user's own: byte 0 the set flag, byte 1 the scale of the rate, bytes 2 to 11 the unscaled rate (big endian), bytes
  12 to 15 the day entered (days since 1970-01-01, big endian). The ORDER of `SLOT_CODES` is part of the format and pinned by a test: a currency is only ever APPENDED, never inserted, moved or sorted in; BGN, HRK and ANG
  are retired from the picker but keep their slots and still read. A record of version 1 is written again at the full size at the first unlock of this version, so the growth at a later save shows nothing. A version 1 record (one rate, 156 bytes, 208 characters) is still read and becomes a book of that one rate: a
  code of the list selects that currency, any other text becomes the unit of the user's own with that name. It is rewritten as a version 2
  record at the next save, not before. A version 2 record read by a build that only knows version 1 reads as no rate (it is another
  size): that build opens normally and shows no figure, and loses nothing until it saves its own, which a later build reads. A record of
  another size, version, layout or key reads as no rate. Sample S7 in `g6-storage.json`.
- `settings/throttle`, `settings/network` and `scan/<wallet id>/state`, version 1 of the sealed record (2026-12-05:
  seal what a person inspecting the phone could read about the wallet's history and use). One mechanism for all three
  (`DeviceSeal`): a text file of the standard Base64 of `iv(12) || ct+tag`, the AES-256-GCM seal of `SealedFile` (the record's
  path as authenticated data) of a fixed number of plain bytes, under an HKDF-SHA256 subkey (no salt, info `simplysats <path> v1`,
  the wallet id included for a scan state) of ROOT, where ROOT is `HMAC-SHA256(Keystore key simplysats.seal.mac.v1,
  "simplysats device seal root v1")` computed by the secure hardware. The key is a non-exportable HMAC key made the first time a
  record is sealed; it needs no PIN, no password and no fingerprint, because the counters are read before a secret is typed and the
  network and scan state while the app runs. A copy of the files is useless without this phone's key. Plain bytes: byte 0 the
  version `1`, bytes 1 to 4 the payload length (big endian), the payload, zeros to the size. The sizes: throttle 128 plain bytes (208
  characters), network 16384 (21,884 characters), scan state the smallest of 64 KiB, 256 KiB, 1 MiB, 4 MiB, 16 MiB that holds
  it. A reader refuses a size, a version, a length or a padding that does not fit, and anything that fails authentication.
  Payloads: throttle `fails(4) delay_ms(8) start_mono(8) start_wall(8) boot_length(1) boot(UTF-8, at most 40)`, all big endian, the
  fields of unlock throttle prefs version 2; network the JSON of the plain file; scan state the plain file (`simplysats-scan-v1`, the
  SHA-256 of the body, the body). Throttle: written whenever a wrong try is counted, and a zero record (fails 0) on a success that follows a count;
  once the lock is set the file is there, so its presence says nothing. A throttle record that is damaged, of another key
  or of another shape reads as the longest wait starting now and is written back as that, never as no failures; a Keystore that does not answer reads as
  the same wait and writes nothing; a right secret clears either. Network: a record that does not open reads as the defaults, is
  kept as `settings/network.unreadable-<millis>` before the next save, and a Keystore that does not answer refuses the save. Scan state:
  a record that does not open or check is rebuilt by a fresh pass, and the screens say so with the existing "scan state was damaged"
  notice; a Keystore that does not answer is not damage and nothing is replaced. A plain network file (a `{` first) or plain scan
  state file (the header first) of an earlier build, and plain counters in the preferences `simplysats-vault` (versions 1 and 2),
  are read once, written sealed (the same path is replaced whole, so no moment holds both; the counters are written first and the
  preferences removed after, so a stop between the two leaves both and the next read removes the old), and never written again.
  Not in the backup file. Samples R1 to R5 in `g6-storage.json` (`sealed_records`).
- The Keystore key of the unlock counters. The released form of `settings/throttle` (every release from rc1) is sealed under its
  own non-exportable HMAC key, alias `simplysats.seal.throttle.v1`, with ROOT computed from that key in place of
  `simplysats.seal.mac.v1` (`DeviceSeal.THROTTLE_ALIAS`; everything else about the record is as above). The reason: setting the
  counters aside never costs a wallet's scan state or holds. Sample R1 in `g6-storage.json` is the earlier form of the record, sealed
  under the shared key `simplysats.seal.mac.v1` (`DeviceSeal.THROTTLE_SHARED`); it is read once to carry the count over. The released
  own-key form is sampled by every `settings/throttle` file in `g12-upgrade` (the five `*-device.json` files).
- `settings/addressbook` and `settings/txnotes`, version 1 of the same sealed record (2026-12-09): one sealed, padded record each,
  sizes 16 KiB, 128 KiB or 1 MiB (address book) and 16 KiB, 128 KiB or 2 MiB (transaction notes), the smallest that holds the
  payload. The payload is `{"v":1,"items":[...]}`: the non-secret payees (kind, value, label, note) or transaction notes (txid,
  note). A record that does not open reads as an empty list and is kept as `<path>.unreadable-<millis>` (one copy) before the next
  save; a Keystore that does not answer reads as empty and refuses the save. Samples R6 and R7 in
  `g6-storage.json`.
- `frozen coins`, version 1 (2026-12-10): one sealed, padded record per wallet at `frozen/<id>/coins`, beside that wallet's
  scan state and under the same seal, sizes 16 KiB, 128 KiB or 1 MiB (the worst case is `MAX_FROZEN` = 10000 outpoints). The
  payload is `{"v":1,"items":[{"txid","vout"},...]}`: the outpoints the wallet keeps out of its spends. Unlike the address book,
  a record that does not open reads as **Unreadable**, not empty, so a spend fails closed rather than offer a coin whose freeze
  cannot be confirmed; a Keystore that does not answer still refuses the save. Sample R8 in `g6-storage.json`.
- `scan state` body, version 1 (additive; `scan/<wallet id>/state`; ledgered 2026-12-18, rc4): the sealed record is described above. Its plain text is line 1 `simplysats-scan-v1`, line 2 the SHA-256 (hex) of line 3, line 3 a JSON object
  `{"v":1,"kr","kc","cursor","seen","uc","done","viewed","secret","rp","pend","rep","held","coins","txs"}` plus the optional `rsv`, `out` and `lap`: the highest receive and change index paid by a
  proven transaction (`kr`, `kc`), where "New address" was moved to (`cursor`), the highest receive index seen paid by any
  transaction (`seen`), the used change indices, when the last complete pass ended, when the history was last opened, the
  random 32-byte key of the spreader (`secret`, hex; it decides which operator is asked about which address and is not
  key material), the coins and the transactions of the last complete pass with their states (PROVEN, REPORTED, IMMATURE), and
  (`rp`, always written, 1 or 0: the two-operator restore check has not completed since the wallet was kept, so the next pass runs it; a file without it reads as 0), and
  (`rsv`, additive, absent in older files and read as none) the receive indices claimed for a Keep apart batch and not yet proven paid, and
  (`out`, additive, absent in older files and read as none) the claimed indices whose sweep transaction went out, may have, or is being sent: rows of index, txid (or null while it is being sent), when it was handed over (milliseconds) and the old coins it takes (`txid:vout`); a held index is never offered to anyone until a proof pays it, a confirmed transaction takes those coins, or a day passes with no source listing it, and
  (`lap`, additive, absent in older files and read as none) the reserved indices whose hold ran out by age while their sweep's old coins were still unspent: rows of index and the list of those coins (`txid:vout`), so a later batch that sweeps any of them pays the same address again and never links two old groups through one address pair; dropped when the address is proven paid or the coins are gone, and
  (`held`, additive, absent in older files and read as none) the coins an earlier pass proved at a place a later complete pass could not read: txid, vout, sats, chain, index, height, pin, when last proven, the reason, an immature flag; and
  (`pend`, absent in older files and read as none) the payments sent that no complete pass has reported yet: an id, the
  txid once signed, the coins they spend (txid and index), the change index and amount, the balance change, when they were sent
  whether an operator's answer was lost, and (a ninth element, absent in older rows and read as true) whether the signed bytes were handed over. Until a pass reports the transaction, or a day has passed with a complete pass, their
  coins count as spent and their change index as used. A payment flagged as possibly gone out is settled only by a pass that proves its transaction mined, or a mined conflict; an unflagged one that is handed over and unreported after a day is flagged; one never handed over is dropped when the file is read. Also additive (`rep`, absent in older files, read as none): for each coin (`txid:vout`)
  the operator ids that listed its transaction at the coin's own address in the pass that found it (a key that is a bare txid, from an earlier file, covers every coin of that transaction until a pass rewrites the map); the second-operator check never asks them, and a coin with none
  recorded is "cannot check now". Nothing else changes in the file or its version. Losing them (a damaged file) costs only that hold: the second-operator check
  still refuses a coin an operator knows to be spent. A file that does not check is read as damaged: the wallet shows nothing from
  it, and a fresh pass proves everything again.
  Rules of the record: a later release opens every earlier body; a new field is optional and absent reads as none; no field changes
  meaning without a new version and a new row. A body that fails any rule (an `out` row not of 4 members, a `lap` row not of 2, a
  `held` row not of 10, a bad `secret`, a hash that does not match) is read as damaged as a whole, the damaged notice shows, and a
  fresh pass rebuilds the state. Sample: `g12-upgrade/rc4-device.json`, the first wallet's state, with a row in each of `rsv`, `out`,
  `lap`, `held` and `pend`, made by the rc4 writer (`LedgerStore.save`); the rc1 to rc3 files hold the earlier bodies.
- `current.txt` holds the id of the wallet last shown. It is a random id and nothing else, and has no version.

The restore constants (`m/44'/0'/0'`, chains 0 and 1, P2PKH, compressed keys, address version `0x00`, gap limit 20,
the path line) cannot be changed by any entry here.

## State that is rebuilt, never trusted

These files are not formats a later release must open: each is thrown away and re-fetched or rebuilt when it is missing,
damaged or of another version. They sit in the same private files folder as the vault (so under the same backup exclusions,
see `ManifestTest` and `ScanStorageTest`) and hold no key, no word and no xpub. The scan state is not here: it is a frozen,
additive record, listed under "On-device formats" (2026-12-18).

- `headers/<network>-older-<start>`: one segment of up to 1,000 headers below the checkpoint pack, 80 bytes each, kept so it is not fetched
  at every start; per network, not per wallet (an erased wallet leaves them). Read back through the same check against the shipped
  ladder as a fetched one; a file that fails it is fetched again. At most 64.
- `headers/<network>`: the headers above the checkpoint pack that the header store accepted, 80 bytes each, oldest first.
  `HeaderStore.restore` re-checks linkage, proof-of-work, time and difficulty on the way back in; a file cut or changed part way
  is put back up to the first header that fails and sync fetches the rest.

## Exchange formats

Formats a person takes off the phone. They are not stored by the app; `StorageGoldTest` does not look at this table, `BackupGoldTest` does.

| Name | Version | Date | Read by |
|---|---|---|---|
| `backup file` | 1 | 2026-12-01 | `Age.decrypt` (age-encryption.org/v1, one scrypt recipient, logN up to 22) and `BackupFormat.decode` |
| `backup file` | 2 | 2026-12-09 | adds the optional `address_book`, `tx_notes` and `frozen_coins` sections; written as version 2 only when that data is present |
| `backup file v1: optional attachments field` | 1 | 2026-12-01 | `BackupFormat.decode` (an older v1 reader ignores the field, as it ignores any unknown field) |
| `backup file v1: optional level 2 word shape` | 1 | 2026-12-02 | `BackupFormat.decode` (an older v1 reader ignores the two fields, as it ignores any unknown field) |
| `level 3 wire format` | 1 | 2026-12-01 | `SignerWire` (the six payloads) and `AnimatedQr` / `FrameCollector` (the transport) |

- `backup file`, version 1 (2026-12-01). An age file with exactly one `scrypt` stanza
  (written at logN 18, read up to 22), ChaCha20-Poly1305 STREAM in 64 KiB chunks, so `age -d` opens it anywhere. The payload
  is UTF-8 JSON `{"format":"simplysats-backup","version":1,"created","wallets":[...]}` (`docs/backup-format.md`). The password is
  Unicode NFC, UTF-8. The 25th word is never in the file; a wallet with a 25th word has no seal code. Samples and files made by
  the official age library and by our writer are in `g9-backup/`.
- `backup file v1: optional attachments field` (2026-12-01). The record gets an optional top-level
  `"attachments"` array after `"wallets"`: `[{"wallet":<index into wallets>,"name":"<file name>.pdf","type":"application/pdf","kind":"standard"|"words","data":"<standard Base64, padded>"}]`.
  The version stays 1: the field is new and optional, and a v1 reader ignores fields it does not know. A file without attachments is
  byte for byte what it was. `kind` `standard` is the standard sheet (no words) and is written for every wallet; `words` is the opt-in
  words sheet, only when the user ticks it at export and never for a watch wallet. A reader skips an entry of another `type` or `kind`
  and counts one it cannot take (bad Base64, a wallet index out of range, a bad name) as damaged, without refusing the wallets. Restore
  ignores attachments. The sample is `g9-backup/format/f5-attachments.json` and `g9-backup/writer/w6-attachments-n10.age`; every
  earlier sample is unchanged byte for byte.
  Fix (2026-12-02): a wallet that has words and a 25th word gets only the empty front page as its standard
  sheet, so no xpub, address, QR code or seal sits beside its words. This changes what the writer puts in an attachment, not the
  format. Sample: `g9-backup/format/f6-passphrase-attachments.json` and `g9-backup/writer/w7-passphrase-attachments-n10.age`.
- `backup file v1: optional level 2 word shape` (2026-12-02, level 2 restore). A level 2 watch record (`"cold_level": 2`,
  `"kind": "watch"`) gains two optional fields after `"xpub"`: `"word_count"` (the JSON integer 12, 15, 18, 21 or 24) and
  `"has_passphrase"` (a JSON boolean: whether a 25th word is used), the same names a words record uses. They are the count and the
  boolean only: never the words, never the 25th word. The version stays 1; a v1 reader that does not know them ignores them. A reader
  that knows them restores the wallet as level 2, able to spend from paper. A record without them is an old file and restores
  watching only, with a note. A level 2 watch record with only one of the two, or with a count that is not one of the five or a
  value of the wrong type, is refused for that wallet alone; the other wallets restore. A level 3 record never carries them and a
  reader ignores them there. The seal short code stays as it was. Sample: `g9-backup/format/f7-level2-shape.json` and
  `g9-backup/writer/w8-level2-shape-n10.age`; every earlier sample is unchanged, byte for byte (`writer/writer.json`, the list of the
  writer files, gained one entry, and the folder's `README.md` counts were corrected).
- `backup file v2: address book and transaction notes` (2026-12-09). The record gains two optional top-level sections after
  `attachments`: `address_book` (each entry `{"kind": "address"|"paymail", "value", "label", "note"?}`) and `tx_notes`
  (each `{"txid": <64 lower-case hex>, "note"}`). The writer emits `"version": 2` only when either section is present, so a
  backup with neither stays version 1 and an older app reads it unchanged; a backup that does carry them makes an older app refuse
  the whole file (`TOO_NEW`) rather than drop the new data silently. Both sections are written sorted (address_book by value then
  label, tx_notes by txid) so the bytes are reproducible, and an entry a reader cannot take is counted, never fatal, the same as
  `attachments`. Sample: `g9-backup/format/f8-address-book.json`; every earlier sample is unchanged, byte for byte.
- `backup file v2: frozen coins` (2026-12-09). The record gains a third optional top-level section, `frozen_coins`: each entry
  `{"txid": <64 lower-case hex>, "vout": <integer >= 0>}`, a coin the wallet keeps out of spends. It follows the same v2 rules as
  the address book: the writer emits `"version": 2` only when the section (or another v2 section) is present, the list is written
  sorted by `(txid, vout)` and de-duplicated so the bytes are reproducible, and an outpoint a reader cannot take is counted
  (`damagedFrozen`), never fatal. Sample: `g9-backup/format/f9-frozen-coins.json`; every earlier sample is unchanged, byte for byte.
- `level 3 wire format`, version 1 (2026-12-01; made and reproduced by the compatible offline signer, vectors in
  `g10-signer/`). What a phone and an offline signer show each other as animated QR. Every payload has `"v"` (the JSON integer 1) and
  `"type"`; a reader refuses another `v`, a `v` that is not a JSON integer, an unknown or missing member and a type not listed. Canonical JSON
  (sorted keys, no spaces) except the two key check payloads, whose member order is fixed. Types: `cold-signer-invite` (phone: `mode`
  `standard`, `instance` the phone instance key's public half, `account_ref`, `instance_name`, `account_label`), `cold-signer-export` (signer:
  `{"body","sig"}`, body `instance, account_ref, mode, name, account_label, xpub` of `m/44'/0'/0'`, `account_pubkey, device`; `sig` is the
  DER ECDSA of the device key over SHA-256 of `cold-signer-export-v1` and the canonical body), `cold-signer-keycheck-request` and
  `cold-signer-keycheck-response` (a v1 ownership challenge with Purpose `Signer key check`, answered by the compact signature of the key at
  `m/44'/0'/0'/0/0` over the Bitcoin signed message hash), `cold-signer-request` (phone: the unsigned transaction, every input with value,
  script code and derivation, exactly the spent parents, the change always claimed) and `cold-signer-response` (signer: one DER signature plus
  `0x41` for each input). Transport: BRC-225 frames `<prefix>|hex(sha256(payload)[0:8])|seq|total|b64url(chunk)`, chunks of 160 bytes as this app draws them (the reader takes any size; the standard's default is 800), each chunk
  on its own with padding; the prefix is the standard's literal five character wire constant (`AnimatedQr.PREFIX`). A change to any member is a new version.

## No longer read

Removed 2026-12-05, because only the two test phones ever ran a build that wrote them:

- `lock.json` version 1 (the lock key wrapped under the secret and a plain Keystore AES key `simplysats.lock.v1`). A file of this version reads as damaged.
- `seed_state.json` `wrapKey` `v2` (the seed's data key wrapped under the wallet's own Keystore key). It is no longer rewrapped at unlock; a seed with this value does not open.
- The unlock throttle preferences without `unlock_v` (version 1, `unlock_next_at`). They read as the longest wait, never as no wait.

## Gold files

| File | SHA-256 | Date | Decision |
|---|---|---|---|
| `g1-bip39-jp-nfkd.json` | `c9b4b7be6cfde182a8ce4d0b7448939bd469d88d09d15e788d5c1b04548d3c74` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g1-bip39-trezor-english.json` | `a64e509b9056332a62af6a8b153b66574f748e216f404be2f58057428c371358` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g1-simplysats-wallets.json` | `690e1175b76ac8bc59f05b61953a60c9434e03faf0e447c8d2eb03e633f0b6e2` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g2-bip32-official.json` | `2162ddffa8bd98dd702934abb2222abec247dcd0ff7bd03f32d52f015283f292` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g3-noncompliant-library.json` | `19c2b86e02d7fe792489b06a040c2d7416dd06cc7725a825bb94bffb4eb379fb` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g3-recovery-string-parsing.json` | `5ee437f3e76fb241198ffac1001d943573bf22d63cae621cfee860f4eda4b445` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g3-simplycash-import.json` | `cb817a4b39005b8d925f68793b75f34fbbdab393d3247534cc870a81411ef188` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g4-bip38-extra.json` | `b0dd08994a7b30ace4e5bf006f834f070f17a59c8c4c2d1a9a8589fe1dac929b` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g4-bip38-official.json` | `6af41dc034c7c4a3c0f5480c61e8c0af3acf2a2db08856277b31444019305007` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g4-wif.json` | `155bd0805a7df8e01776fe8d179131deae6b1d2abe1b51cf6960c9a5dfda0954` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g5-watch-only-qr.json` | `ed450312a5954e4c830d95af4c1d8f8a1d58803725e6872b9e912e4f21cece2f` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g6-dice.json` | `f7ac721fc2884b28b5eb2ae3f93d61302ab5075a514d7ee0bf68bcb482e5e856` | 2026-12-01 | Added 2026-12-01: the dice rule vectors, made by `generators/gen_g6_dice.sh`. |
| `g6-dice-only.json` | `8055d0d9e59afc3aa1f95a305157a34798c31a93f4ec8588d55ec1800410bbae` | 2026-12-01 | Added 2026-12-01, correcting the first dice rule: the verifiable dice-only rule, entropy = first 32 (24 words) or 16 (12 words) bytes of SHA-256 of the roll digits as ASCII, at least 99 or 50 rolls. Made by `generators/gen_g6_dice_only.sh` with sha256sum, xxd, cut and awk only. |
| `g6-seals.json` | `00abcd94ccf55ddd5457b278d1537041b6385e45d7454c9b9de52973cecda42a` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g6-storage.json` | `883821d398c48d191454a85b2376e43e89a2d399c839ccb266213939d4cad67f` | 2026-12-01 | Added 2026-12-01: one sample vault for each version of every on-device format above. |
| `g6-storage.json` | `ab7e395f057e85647135558d6ff43b5f718d588e1ec56cc304bd7cdbf4627c04` | 2026-12-01 | Changed 2026-12-01 (fixes: a Keystore binding for the lock, so a new `lock.json` version): sample vault S3 (`lock.json` version 2) and two samples of the unlock throttle counters (versions 1 and 2) were appended. S1 and S2 and every other line of the earlier file are unchanged, byte for byte (the authoring test writes the old file back with the same writer and fails if it differs before it adds anything). |
| `g7-print.json` | `b81c0ede633cd70d5c281631e35ddee6758494cacdd2d3c8ccc544e4c255043f` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g7-print.json` | `194c48a5a8f9f69c35e6ad4d0890d862cc7b3a93af3c70c7ee6eeac5bdacc066` | 2026-12-01 | Changed 2026-12-01: a wallet with a 25th word prints its watch-only card as its own page, headed "Keep this card apart from your recovery words", never on the back of the words sheet. The sheets of the five passphrase wallets now list `pages` (front, spacer, card) with `spacer_text` and `card_text` in place of `back_text`; a blank page sits between the words and the card so two-sided printing cannot put them on one sheet. The five standard wallets and every QR payload are unchanged. |
| `g7-print.json` | `e5b10c36dba94a7a957bcf3b53f34b0caf276cded9b9e47a8b5108030566fe09` | 2026-12-05 | Changed (2026-12-05: wherever an Inkan seal is shown, its type and what it is derived from are shown with it, so the Inkan Checker can recreate it). Every seal picture on the sheets has one muted label line (`SealLabels`: kind, cell count, the data, where to recreate it), and the receive card prints the full address in small type beside its seal, so its address seal can be recreated from the paper. The lines of the front, the back, the card and the sheets of the five passphrase wallets gain those lines; every QR payload, seal code and page list is unchanged. |
| `g8-scripthash.json` | `69cff139461c889fb1d8a66bcf7c240e5bd0f253dc615ac02c7dd0c37429b850` | 2026-12-01 | Entered as frozen. Ledger line added 2026-12-01. |
| `g9-backup/SHA256SUMS` | `9b54a2ef1e76bf07fd877fff00570a8ff9338abb679f31b2d2f4d56245274308` | 2026-12-01 | Entered as frozen: the age reference files made by the official library, the age files made by our own writer with a fixed salt, file key and nonce, and the JSON record samples. The file lists the hash of every file in `g9-backup/`. |
| `g3-recovery-string-parsing.json` | `2b2671a9ed5abf3fde2940b2d929cf87fb845294eec31b64afde1b01fc749b33` | 2026-12-01 | Changed (reason: match what upstream actually accepted so every real SimplyCash wallet stays importable). RS-22 is now accepted: upstream's bsv 0.27.0 reads `m/2147483648` as `m/0'` (an index of 2^31 or more is hardened; 2^32 or more is refused); its two account xpubs are those of `m/0'` for the RS-01 words. RS-17's basis now says any multiple of 3 words from 12 up is accepted (generalised checksum, total bits / 33); the 11 word input stays refused. The rules text of the header follows. No other vector changed. |
| `g3-simplycash-import.json` | `25366a571bfd15a85fa911b8f2fb2e4074494f90eb8f9c147839bab15a08e53a` | 2026-12-01 | Changed (reason: match what upstream actually accepted so every real SimplyCash wallet stays importable). The gap rule of the set is 30 on each chain, not 20 (the rule text and the sentence on what upstream derived). No vector, xpub or address changed. |
| `g6-storage.json` | `e411a2289024ed2923b158d577302d14ec8cb1f603c36c3de68dea60907fa8c0` | 2026-12-01 | Changed 2026-12-01 (level 3 remembers its offline signer, so a new `signer.json` version): sample vault S4 (a level 3 wallet enrolled with a signer, beside a plain watch-only one; `signer.json` version 1) was appended. Every sample before it is unchanged, byte for byte (the authoring test writes the old file back with the same writer and fails if it differs before it adds anything). |
| `g10-signer/standard-account-vectors.json` | `30d968bccfa82ef44938a90d669331524986134531030f72fd66ae6d9468fe29` | 2026-12-01 | Entered as frozen: vectors from the compatible offline signer for a standard account (`m/44'/0'/0'`), words alone and with a 25th word: xpub, first address, invite, export (body, digest, signature), request, response, key check. `SignerGoldTest` reproduces every value byte for byte. |
| `g9-backup/SHA256SUMS` | `c7e36bbbea8ff5e73c78364f0efb16bff62f81e6c18ea019f23a3bc196f78e8a` | 2026-12-01 | Changed: the optional `attachments` field of backup file v1. Added `format/f5-attachments.json` and `writer/w6-attachments-n10.age` (with its plain `.json`): a words wallet with its standard sheet and its words sheet as PDFs, and a watch wallet with its card. `writer/writer.json` lists the new file. Every earlier sample is unchanged, byte for byte. |
| `g10-signer/standard-account-v2-vectors.json` | `4476df5026eafd0de14f6f6d7d996012357908b1d5711d24016318f5aa72f81f` | 2026-12-01 | Entered as frozen (pairing v2: level 3 pairing in two camera exchanges instead of four): from the compatible offline signer, both seeds and a fixed key check challenge. The invite v2 (`invite_v2_text`, carrying the key check challenge), the combined export and key check code of both cases (`payload_text`) and 14 refusal invites. `SignerPairingGoldTest` reproduces the invite exactly, reads both codes into the wallet xpub and first address, and tests the refusals against the phone's own invite. The v1 file is unchanged and still holds the export, request and response vectors. |
| `g6-storage.json` | `49193d1a57ef4217b905377b57f5c1c20c550b570b06bb321f0f5f115a2082e0` | 2026-12-02 | Changed 2026-12-02 (fixes of "Change cold level": a level 1 seed has its own Keystore key, so deleting that key is the real erase): `seed_state.json` `wrapKey` v3 (format row `seed_state.json wrapKey`, version 3). Sample vault S5 (a level 1 wallet with a 25th word and a level 2 one, password lock) was appended. S1 to S4 and every other line of the earlier file are unchanged, byte for byte (the authoring test writes the old file back unchanged before it adds anything). S1 to S3 still hold `v2` seeds and `StorageGoldTest` checks that they open and are rewrapped at the next unlock. |
| `g9-backup/SHA256SUMS` | `6eef5cc7539ed9c26262295f96a4bb91f5ee6bf005f48421a5d90138b6cde3d9` | 2026-12-02 | Changed (backup file fixes): added `format/f6-passphrase-attachments.json` and `writer/w7-passphrase-attachments-n10.age` (with its plain `.json`): a wallet with a 25th word and its sheets. Its standard sheet is the empty front page alone, and no sheet of the file holds an xpub, an address, a QR code or a seal. `writer/writer.json` lists the new file, and the folder's `README.md` counts were corrected. Every earlier sample is unchanged, byte for byte. |
| `g9-backup/SHA256SUMS` | `184f33793fdc7147371bf76ea3e6a86c1a3023f40994e8066293ce7c61962a6f` | 2026-12-02 | Changed (level 2 restore): the optional word shape of a level 2 watch record in backup file v1. Added `format/f7-level2-shape.json` and `writer/w8-level2-shape-n10.age` (with its plain `.json`): two level 2 records with `word_count` and `has_passphrase` (12 words without a 25th word, 24 words with one) and a level 3 record with neither. `writer/writer.json` lists the new file and the folder's `README.md` counts were corrected. Every earlier sample is unchanged, byte for byte. |
| `g6-storage.json` | `d0830bd236b898898b69436a02b0da496043cdb254883e1eac5a96800e7f7d01` | 2026-12-05 | Changed (the user's own fiat rate is kept sealed in the vault, so a new `settings/fiat` format): sample vault S6 (a PIN lock whose lock key seals a rate, beside a level 2 and a watch-only wallet). Nothing before it changes: the file only gained S6, and S1 to S5 are byte for byte what they were. |
| `g6-storage.json` | `2a649791877cad6b70ad749c30db42e0c2f766368c83b2b4ec595488dad78a60` | 2026-12-05 | Changed (what a person inspecting the phone could read about the wallet's history and use is sealed): the scan state, the network choices and the unlock counters become sealed, padded records (`settings/throttle`, `settings/network`, `scan state`, version 1), and the plain files of earlier builds (`settings/network plain`, `scan state plain`) are read once and sealed. A new top-level list `sealed_records` holds samples R1 to R5. Nothing before it changes: `snapshots` and `prefs_snapshots` are byte for byte what they were. |
| `g6-storage.json` | `d917422adfe74f2d7826a9c86b19452dc01e7bf2ae1c0fec9c2d9b05f0b3e2cb` | 2026-12-05 | Changed (only the two test phones ever ran an earlier build, so the formats of those builds are no longer read): samples S1 to S3 (`lock.json` version 1, seeds with `wrapKey` v2) and the throttle counter sample P1 (version 1) were removed. S4 to S6 and P2 and the sealed record samples are byte for byte what they were. |
| `g6-storage.json` | `c08b9e36ff4f21dcc2be04a03aa355881d4321a227f1882ac8475ee99b316894` | 2026-12-09 | Changed (the saved address book and transaction notes are sealed records): added samples R6 and R7 (`settings/addressbook`, `settings/txnotes`, version 1). Nothing before it changes, byte for byte. |
| `g6-storage.json` | `bf84d85cd3550f8ba06ce3bb132b68e17a6fea36811db9a7e8f4905601820a20` | 2026-12-10 | Changed (the frozen coins are a sealed per-wallet record): added sample R8 (`frozen coins` version 1). Nothing before it changes, byte for byte. |
| `g6-storage.json` | `f3771101e0d6c468cf2bbde0c4d2c28018417fa9924c864042f3003eb9790236` | 2026-12-21 | Changed (the typed rate of each of several currencies, so a new `settings/fiat` version): added sample S7 (`settings/fiat` version 2). Nothing before it changes, byte for byte. |
| `g11-sheet-page.json` | `377e35fe629d28077b062a75ac247f544f9e3221f9ba7ad346dfc360b35e2e8e` | 2026-12-05 | Entered as frozen (2026-12-05: every paper backup page is individually marked, so copies and pages can be told apart and a swapped or altered page is spotted). The Print ID of a print job (SHA-256 of `simplysats/print-id/v1`, the wallet seal code or `none`, the UTC time to the second and 8 random bytes, 8 characters shown XXXX-XXXX) and the page seal of every page (Inkan kind `sheet page/v1`, data `print=XXXX-XXXX|page=n|of=m|wallet=ref`) for the 10 wallets of `g6-seals.json`, with fixed times and bytes. No word, key or secret is an input and nothing is stored. Made by `generators/gen_g11_sheet_page.py` with hashlib only; `PrintIdTest` reproduces every value through the app code. |
| `g11-sheet-page.json` | `526cbfeeb80c0e0dd2cb593220a556a41e66d2445c70f723d9c2425ca1001f9e` | 2026-12-05 | Changed (2026-12-05, Print ID wording: every paper backup page is individually marked). A receive card prints no wallet seal and goes to payers, so its Print ID and page seal use `wallet=none` for every wallet: new list `receive_cards` (10 vectors). Every page seal vector now carries `pixels_sha256`, the SHA-256 of the 128x128x3 pixels the Inkan engine draws for kind `sheet page/v1`, because the picture depends on the kind; made by `gradle :core:writeG11Pixels` and the second step of `generators/gen_g11_sheet_page.py`. The header gained `print_id_text`, `receive_card` and `pixels`. Every `prints` and `extra_pages` vector is unchanged (same Print IDs, anchors and short codes). |
| `g11-sheet-page.json` | `90b1a1eb86c5442745d700f02ddeedc150fef86872d8c5b39b218095477350af` | 2026-12-05 | Changed (2026-12-05: the paper page seal is not yet released, so it takes a short namespaced Inkan kind that follows the BRC-145 `namespace:name[@tier]` form and asks the least typing in the Inkan Checker). Kind `sheet page/v1` becomes `ss:page` (namespace `ss` is SimplySats, default tier, no suffix; a later change to the derivation gets a new kind such as `ss:page2`, never an in-place change). Data `print=XXXX-XXXX\|page=n\|of=m\|wallet=ref` becomes `ID\|n\|m\|ref`: the 8 Print ID characters without the hyphen, decimal page and count, and the 16 lower-case hex characters after `ik1` or `-` for none. The Print ID derivation, every Print ID and every printed label are unchanged; every page seal data string, anchor, short code and pixel hash changed. Made by `generators/gen_g11_sheet_page.py` and `gradle :core:writeG11Pixels`. |
| `g9-backup/SHA256SUMS` | `f990122c6427f8bfb77a7b589052646516c45f79c6cf9d2955108dcb2d7d4c0b` | 2026-12-06 | Changed (fix: a level 2 wallet with a 25th word goes into a backup file with its xpub and no seal code, the same as a words record with a 25th word): `format/f7-level2-shape.json` wallet "Zed" and `writer/w8-level2-shape-n10.age` lose the `seal` field. The reader already accepts a watch record without a seal. |
| `g9-backup/SHA256SUMS` | `6a4818f029fc0329e4902b0f37a10ec3c51977451484960ba418635305d930d1` | 2026-12-09 | Changed (backup format v2): added `format/f8-address-book.json`, a version 2 record carrying the optional `address_book` and `tx_notes` sections. `writer/writer.json` notes the v2 sample. Every earlier sample is unchanged, byte for byte. |
| `g9-backup/SHA256SUMS` | `e17e1b2f0ed4d01c50528ccad0f87955c553d16b69095c5aba13af49e1b1c0b1` | 2026-12-09 | Changed (backup format v2): added `format/f9-frozen-coins.json`, a version 2 record carrying the optional `frozen_coins` section (coins kept out of spends, by outpoint). Every earlier sample is unchanged, byte for byte. |
| `g11-sheet-page.json` | `14b1b738a2bd781897cd23132cb58e003558b2d3e71578c1edcce8bfc6a44b04` | 2026-12-06 | Changed (fix): the header `reason` says that a page whose Print ID or page number was changed shows, not that a swapped or altered page is spotted. The seal covers only its own four printed values and is not a signature. No vector changed. |
| `g12-upgrade/rc1-device.json` | `c31c7b50cb071a367438cc5a7f52fc615a6694e885ddca90c8fe694267b80543` | 2026-12-06 | Entered as frozen (upgrade and migration gate): the whole private files folder as the rc1 candidate writes it (rc1 shape, pre-tag: source commit 4fd53cd, no rc1 tag exists yet), with the test Keystore keys. Read by `UpgradeGateTest`, `UpgradeForwardTest`, `UpgradeTruncationTest`. |
| `g12-upgrade/rc1-backup.age` | `d7fd1264184d62462a81a0d9fded16ee4c2eabce4192fed643bd031516554276` | 2026-12-06 | Entered as frozen (upgrade and migration gate): a backup file of the same three wallets, with paper pages, as the rc1 candidate writes it (rc1 shape, pre-tag). |
| `g12-upgrade/rc1-device.json` | `d41cc78a53928d95d75afc1e2e762182cadf10e311530ea4d264252bc88d51b3` | 2026-12-06 | Changed (labels only): the header names the set "rc1 shape (pre-tag)" and its source commit 4fd53cd, because no rc1 tag exists yet. No file in the folder changed. At the rc1 tag, confirm this commit's writers still produce this shape (see docs/reference/maintaining.md). |
| `g7-print.json` | `690889dbb7ef0e215a2edbc762ba5ad928e490230166a26030dc5d76ae287387` | 2026-12-06 | Changed (privacy wording): the line under "Watch-only card" read "Safe to keep with your phone. It cannot spend.", which is wrong because the card lets anyone who sees it read every payment of the wallet. It now reads "Anyone who sees this card can see every payment of this wallet. Keep it private." Only that one line changes, in the back or card text of each of the ten sheets; no QR payload, seal or other text changes. |
| `g1-simplysats-wallets.json` | `b0ef33004ce4094919e8a9a8345f14c2e0cf50c75dfc79f643e0d4e9ae0e8dae` | 2026-12-06 | Wording only: process wording removed from the notes; vectors unchanged. Every data field is byte-identical to the previous version (checked by comparing the parsed JSON of the old and new file with the prose fields removed). |
| `g3-recovery-string-parsing.json` | `6530f45830eaa240b3bfd1c3e594062505a94fb933251850ac43033d88648798` | 2026-12-06 | Wording only: process wording removed from the notes; vectors unchanged. Every data field is byte-identical to the previous version (checked by comparing the parsed JSON of the old and new file with the prose fields removed). |
| `g11-sheet-page.json` | `e6b31de12881e1a6255f43c6b62a00a4962e2fb20f6b7dbd482ebb507ef7a3b2` | 2026-12-06 | Wording only: process wording removed from the notes; vectors unchanged. Every data field is byte-identical to the previous version (checked by comparing the parsed JSON of the old and new file with the prose fields removed). |
| `g1-simplysats-wallets.json` | `e4f5c5d59f469f0f9f351fd57b37584f298516c502b0a7f5dffb30a3f481455a` | 2026-12-06 | Wording only: the header `rule` says a wallet can be extended to 25 addresses per chain, since the file holds 5. Every data field is byte-identical to the previous version. |
| `g12-upgrade/rc1-tag-device.json` | `c41a375e160c6b123e0834b79ce97d265f75a4cf0925cde7f52ee7949371f191` | 2026-12-18 | Entered as frozen (upgrade chain): the whole private files folder as rc1 at its tag (0.1.0-rc1) writes it, from the maker test of that source (`Rc1FixtureMakerTest`) run in a scratch worktree. Same contents as `rc1-device.json`; read by `UpgradeChainTest`. |
| `g12-upgrade/rc1-tag-backup.age` | `3673a2959f65ee3a996eb9e18c4379651161d91bd3607945e2202e6c0654bad4` | 2026-12-18 | Entered as frozen (upgrade chain): the backup file of the same three wallets as rc1 at its tag (0.1.0-rc1) writes it. Read by `UpgradeChainTest`. |
| `g12-upgrade/rc2-device.json` | `8fafafbf5a0104d9c428c8aa42d84b4f3e1906eba4c74c96e8abe1f1ba0f54b6` | 2026-12-18 | Entered as frozen (upgrade chain): the whole private files folder as rc2 (source commit 61d9daa8) writes it, from the maker test of that source (`Rc1FixtureMakerTest`) run in a scratch worktree. Same contents as `rc1-device.json`; read by `UpgradeChainTest`. |
| `g12-upgrade/rc2-backup.age` | `f441c09b1f2a6a203d48c708cf7d675665e05210327cdd77d5385cbcf56faa68` | 2026-12-18 | Entered as frozen (upgrade chain): the backup file of the same three wallets as rc2 (source commit 61d9daa8) writes it. Read by `UpgradeChainTest`. |
| `g12-upgrade/rc3-device.json` | `423904b69f62a666a303ff42c0cc8123599cd66be927ebf86f0414bd28b52466` | 2026-12-18 | Entered as frozen (upgrade chain): the whole private files folder as rc3 (source commit 345f311e) writes it, from the maker test of that source (`Rc1FixtureMakerTest`) run in a scratch worktree. Same contents as `rc1-device.json`; read by `UpgradeChainTest`. |
| `g12-upgrade/rc3-backup.age` | `12b6de41f1dfd464c4a5a90e2fa41e3171c9f81fce2351ae41c92a5b09edd951` | 2026-12-18 | Entered as frozen (upgrade chain): the backup file of the same three wallets as rc3 (source commit 345f311e) writes it. Read by `UpgradeChainTest`. |
| `g12-upgrade/rc4-device.json` | `765afd4f1566e747e83d9124c80aa03899a2b4ac78da95a1c2131dabb9ca5ab6` | 2026-12-18 | Entered as frozen (Q16, before the rc4 tag): the whole private files folder as the rc4 writers make it (`Rc4FixtureMakerTest`: the vault, the sealed stores and `LedgerStore.save`, nothing typed by hand). Beside the rc1 contents: the address book, the transaction notes, the frozen coins, and a scan state with a row in each of `rsv`, `out`, `lap`, `held` and `pend` and `rp` set. Read by `UpgradeChainTest`. |
| `g12-upgrade/rc4-backup.age` | `27669126567b669485ed9a4dd8995f80905119f1d2c53d8b546b1cf96aa6614c` | 2026-12-18 | Entered as frozen (Q16): the encrypted backup file version 2 as the rc4 export writes it, carrying `address_book`, `tx_notes` and `frozen_coins`. Read by `UpgradeChainTest`. |

## Vendored vectors and past release records

Hashed since 2026-12-18 (sweep 1). `StorageGoldTest` fails if a file here changed, if a vendored Inkan vector or a file under `releases/<version>/` has no line, or if a line names a file that is gone. A change needs a dated decision, as for any gold file.

| File | SHA-256 | Date | Decision |
|---|---|---|---|
| `inkan/src/test/resources/test-vectors/LICENSE` | `54bbd2e4ccf4906ec6b96a709e32e4d022e987221eeff27fd5fc3b862c992e33` | 2026-12-18 | Vendored Inkan test vector, entered as frozen. |
| `inkan/src/test/resources/test-vectors/canary-vectors.json` | `9a0064615a4f56a9888f8c30cfa735da71bdb687da149d3ccd76ab822085cf02` | 2026-12-18 | Vendored Inkan test vector, entered as frozen. |
| `inkan/src/test/resources/test-vectors/fingerprint-vectors.json` | `f32b6ad53cc6908a8c6d61fff4d27196699a6e303f99ad2e2eccaa8480d244f1` | 2026-12-18 | Vendored Inkan test vector, entered as frozen. |
| `inkan/src/test/resources/test-vectors/normalization-vectors.json` | `3e9630946e2274a67d11fa52167eba13e0c34993a46458111640d4cc26503f67` | 2026-12-18 | Vendored Inkan test vector, entered as frozen. |
| `inkan/src/test/resources/test-vectors/png-profile-vectors.json` | `e85e37ce6fecd7cac3d4a8466cddaf62243f28723f0914e0e643cced20822c91` | 2026-12-18 | Vendored Inkan test vector, entered as frozen. |
| `inkan/src/test/resources/test-vectors/seal-v3-coverage-vectors.json` | `6a7304b25c1a7f27e3006627c6889f1660ceefeaaa82bca21d829e641a8c29a8` | 2026-12-18 | Vendored Inkan test vector, entered as frozen. |
| `inkan/src/test/resources/test-vectors/seal-v3-tables.json` | `441881915ddf6c213dadac507d714b57068e0f6bb0a6f6070acd3fb924dcdf4b` | 2026-12-18 | Vendored Inkan test vector, entered as frozen. |
| `inkan/src/test/resources/test-vectors/seal-v3-vectors.json` | `547829677a37104f62f3c1e6515d5dcc9d1b6e71a9a107715a8db3b81b4bffa0` | 2026-12-18 | Vendored Inkan test vector, entered as frozen. |
| `inkan/src/test/resources/test-vectors/unicode-vectors.json` | `27804e11266dde04706c4be5edb6c12f8dd953bc08e6a2fc8c2afebdc2f759f5` | 2026-12-18 | Vendored Inkan test vector, entered as frozen. |
| `inkan/src/test/resources/test-vectors/vectors.json` | `e3e0b171ade2dbf3330c916604fb7fbc5786b495fe3dc6556a5939656f82a5e0` | 2026-12-18 | Vendored Inkan test vector, entered as frozen. |
| `releases/0.1.0-rc1/RELEASE.txt` | `d3babb161fa04ef5f7be1cbd2d89971af1f4d8d4552ea829171432745c760b0f` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc1/SHA256SUMS` | `88888242acc28410a6bd7fee2dd0312e39216228729df434c932d9436a0a3365` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc1/signing-certificate.sha256.txt` | `d38ea263bc2d56314dde196733f2958d5a9448b53c020c622b5ee57a661308af` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc1/simplysats-emulator-x86_64.apk.inkan.json` | `4999c19d3bb7d1272677af3503f6cf643f75ef2deef67e9de748301acf0f426a` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc1/simplysats-emulator-x86_64.apk.inkan.png` | `f87801b70a5047dd34a73984c7bdff716dfabde31ab9b6f08cf8edc455969820` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc1/simplysats-universal.apk.inkan.json` | `cdc3b5ebf144b56ff61f80d8c6db1c7904947c186e2732aa8be4677b02e28046` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc1/simplysats-universal.apk.inkan.png` | `f8b5bfb947575c011b228e00a0d46f1b9dce8f50a383da5893cc772914fc11f0` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc2/RELEASE.txt` | `40517cdd596e1ddf01aecd17ed4886521f1e4c268c458f534d02611fc4c35344` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc2/SHA256SUMS` | `dbb88fa60c6b0a7f4782dbd2789e48c6f672d0b363702c3f410b6a25188038d9` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc2/signing-certificate.sha256.txt` | `d38ea263bc2d56314dde196733f2958d5a9448b53c020c622b5ee57a661308af` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc2/simplysats-emulator-x86_64.apk.inkan.json` | `2ae97dd04e7de446b88876536742852c4d66b488c30eca054b904be68d839522` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc2/simplysats-emulator-x86_64.apk.inkan.png` | `c530245c05e045ab4b522917bf8075d78a765dc2f3fe913a3ef658eecc21b674` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc2/simplysats-universal.apk.inkan.json` | `a64b54a9dddebfd447b936c88456f2a0f4f259d49f9247480978c784db2ba66b` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc2/simplysats-universal.apk.inkan.png` | `7a736ce086161285578d4c58f9cdae34ac6b579c6f6fa8599cb9830961d74f6f` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc3/RELEASE.txt` | `93dded287ad75d459cb88e855401d086ef919d4b2bfb8005cda263b38818fa44` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc3/SHA256SUMS` | `1b1ccbb2ee333b5bac7f55b68e39737218025a87c2b14ed0582567bce91a8484` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc3/signing-certificate.sha256.txt` | `d38ea263bc2d56314dde196733f2958d5a9448b53c020c622b5ee57a661308af` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc3/simplysats-emulator-x86_64.apk.inkan.json` | `58d17f808f113c09a4adeeab687a9b8f6424f219bf8abe4618dc01f5bbb0351a` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc3/simplysats-emulator-x86_64.apk.inkan.png` | `47b3cf12d38790258734295ed424495367531756636a77157fb2dc72265ad702` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc3/simplysats-universal.apk.inkan.json` | `7a890835d482453e89bbfe3b0f2192ad9fe155eaca813cceb38e9c6235daaf9b` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc3/simplysats-universal.apk.inkan.png` | `3d351ab8d9efa85225328dd38d94904934bcaadcd3b1546ac5f714b37d9e996a` | 2026-12-18 | Past release record, entered as frozen. |
| `releases/0.1.0-rc4/RELEASE.txt` | `d33045e48f6cbb263347bb8c49432037b9f2ae6ba2da918ed92d45c82ba77a0b` | 2026-12-23 | Past release record, entered as frozen. |
| `releases/0.1.0-rc4/SHA256SUMS` | `e53a7be786b82ed57985c60a04d879e5c51fba3054a20b72284272661300ff74` | 2026-12-23 | Past release record, entered as frozen. |
| `releases/0.1.0-rc4/signing-certificate.sha256.txt` | `d38ea263bc2d56314dde196733f2958d5a9448b53c020c622b5ee57a661308af` | 2026-12-23 | Past release record, entered as frozen. |
| `releases/0.1.0-rc4/simplysats-emulator-x86_64.apk.inkan.json` | `e4ba8812815311b82e0f18bc366cc24442dbdd6258867fd36659bb327cc8df08` | 2026-12-23 | Past release record, entered as frozen. |
| `releases/0.1.0-rc4/simplysats-emulator-x86_64.apk.inkan.png` | `02bca03ec4f1bbd1affed8d856f56e09431b3b96b7d65dce80cc510419cd2069` | 2026-12-23 | Past release record, entered as frozen. |
| `releases/0.1.0-rc4/simplysats-universal.apk.inkan.json` | `17cb3626f29cb2c164dbc0a8beffd1a643f7086ffb9f3a9617ee7eadd9477f89` | 2026-12-23 | Past release record, entered as frozen. |
| `releases/0.1.0-rc4/simplysats-universal.apk.inkan.png` | `571c3528c18296a2d17876c84eee7a16724d23f369de85131ae59e47380a3c0d` | 2026-12-23 | Past release record, entered as frozen. |
