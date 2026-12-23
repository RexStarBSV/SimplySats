# Gold vectors and the format ledger

Gold vectors are frozen compatibility fixtures. Their purpose is one promise: **no release may stop restoring an old
SimplySats backup, stop reading an old stored wallet, or stop importing a SimplyCash wallet.** The plan and sources are in
`gold/GOLD.md`; the decisions are in `gold/FORMAT-LEDGER.md`.

## The rules

1. Each set is a JSON file (or folder) under `gold/`, with a header block: source, licence, how produced, how
   cross-checked, date.
2. `GoldVectorsTest` (and `StorageGoldTest`, `BackupGoldTest`, `SealTest`, `SignerGoldTest`, `SignerPairingGoldTest`, `PrintSheetsTest`) read every
   set on every build, on the JVM, with no network. A failing vector fails the build. There is no skip list.
3. Changing, adding or retiring a gold file needs a dated row in `gold/FORMAT-LEDGER.md`: file, SHA-256 after the change,
   what changed, why, who decided. A test checks that every file has a row and that its SHA-256 matches the latest row,
   so an edit without a row fails the build.
4. The restore constants (`m/44'/0'/0'`, chains 0 and 1, P2PKH, compressed keys, address version `0x00`, xpub version
   `0488B21E`, gap limit 20, the path line) cannot be changed by any row.
5. Generators live beside the files (`gold/generators/`). The build never runs them; it only reads the frozen files.
   Where possible a set is made by tools that share no code with the app (shell `sha256sum`, `openssl`, `xxd`, an
   independent Python implementation, the official age library).

## Adding a format version without dropping the old one

- Every stored or transmitted format carries a version. A reader refuses a version it does not know.
- A version is never redefined. A new version arrives with new gold files beside the old ones, which keep passing.
- Retiring a reader needs its own dated decision and a path the user can follow from the words alone; for anything the
  words restore, retiring is not allowed.
- A wrapper added later around a QR or a string is a new format version; the plain form stays readable.

## The sets

| File | What it protects |
|---|---|
| `g1-bip39-trezor-english.json` | BIP 39 official English vectors: words, checksum, seed, master key |
| `g1-bip39-jp-nfkd.json` | NFKD of words and of a non-ASCII 25th word |
| `g1-simplysats-wallets.json` | 10 SimplySats wallets (12 and 24 words, with and without a 25th word, spaces, full-width and NFC/NFD pairs): `m/44'/0'/0'` xpub, xprv, account key, 5 receive and 5 change addresses |
| `g2-bip32-official.json` | BIP 32 vectors 1 to 4, and all 16 invalid keys of vector 5 refused |
| `g3-noncompliant-library.json` | the pre-0.0.80 SimplyCash derivation, by the library's own vector and BIP 32 vector 3 |
| `g3-simplycash-import.json` | 10 SimplyCash import sets under both derivations (7 differ) |
| `g3-recovery-string-parsing.json` | 25 recovery strings (15 accepted, 10 refused) |
| `g4-wif.json`, `g4-bip38-official.json`, `g4-bip38-extra.json` | WIF both forms; BIP 38 official 9 and 13 extra, including leading zero bytes |
| `g5-watch-only-qr.json` | the exact xpub, address and opt-in xprv QR strings, and what the standard sheet must never hold |
| `g6-dice.json`, `g6-dice-only.json` | the two dice rules |
| `g6-seals.json` | wallet and address seals: anchors, codes, pixel digests |
| `g6-storage.json` | sample vaults of every on-device format version, and the throttle counter samples |
| `g7-print.json` | the paper sheet page model, A4 and Letter, standard and 25th-word wallets |
| `g8-scripthash.json` | 100 ElectrumX script hashes |
| `g9-backup/` | 7 files made by the official age library, files made by SimplySats' writer with fixed salt and keys (one at logN 18, one with a 200 KB payload), record samples; frozen by `g9-backup/SHA256SUMS`. A version 1 sample with attachments joins the set with its own row. |
| `g10-signer/standard-account-vectors.json` | the level 3 wire format v1 (export, request and response), made by the compatible offline signer |
| `g10-signer/standard-account-v2-vectors.json` | the level 3 pairing format v2: the invite with the key check challenge, the combined code (two cases: with and without a 25th word) and 14 refused invites |
| `g12-upgrade/*-device.json`, `g12-upgrade/*-backup.age` | a whole phone and a backup file written by each earlier release (rc1 before its tag and at its tag, rc2, rc3) and by rc4; rc4 also holds the address book, notes, frozen coins and Keep apart records, and is a version 2 backup file |
| `g11-sheet-page.json` | the Print ID of a print job and the page seal (kind `ss:page`, data `ID|n|m|ref`) of each page and of the receive card: inputs, text that is hashed, 8-character ID, Inkan anchors, picture hashes; no secret is an input |

Every set fits an MIT repository: the sources are MIT, BSD-2-Clause, CC0, public domain, the official age library
(BSD-3-Clause) or own work. Notices are in `NOTICE` and the file headers. All G1 and G3 words are public test words:
never fund them.

## Rows so far

The ledger records, among others: the Keystore binding of the lock (`lock.json` version 2, sample S3); the
25th-word print rule (`g7-print.json` changed); the SimplyCash import corrections (`m/2147483648` read as `m/0'`, any
multiple of 3 words from 12, gap 30), dated, with the reason "match what upstream actually accepted so every real
SimplyCash wallet stays importable"; and `signer.json` version 1 (sample S4).

## Regenerating

```
sh gold/generators/fetch_sources.sh <empty dir>
python3 -I -B gold/generators/gen_g1_bip39.py <dir>      # and gen_g2, gen_g3, gen_g4, gen_g5
python3 -I -B gold/generators/gen_g11_sheet_page.py       # hashlib only; reads g1 and g6-seals; step 1
./gradlew --offline :core:writeG11Pixels                    # picture hashes into core/build/g11-pixels.json
python3 -I -B gold/generators/gen_g11_sheet_page.py core/build/g11-pixels.json   # step 2, with the hashes
sh gold/generators/gen_g6_dice.sh <random bytes hex> <rolls> <n bytes>   # one vector per call
sh gold/generators/gen_g6_dice_only.sh ...                                 # usage in its header
./gradlew --offline :core:writeG7Gold :core:writeG8Gold :core:writeG9Gold
```

Every generator exits non-zero on any disagreement between implementations, and the output is deterministic. A
regenerated file that differs is a change and needs a ledger row. (The Python generators need bitcoinx 0.9, bip38 1.4.1,
pycryptodome and cryptography; `gen_g3_import.py` predates the import corrections, whose two files were edited by hand
with ledger rows as the record.)
