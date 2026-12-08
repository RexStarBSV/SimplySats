# SimplySats gold vectors: plan and first set

Date: 2026-12-01. Status: first set built and cross-checked.

Gold vectors are frozen compatibility fixtures. Every future release must pass all of them, so a release can never stop restoring an old backup, stop reading an old stored wallet, or stop importing a SimplyCash wallet.

## 1. The rule

1. Gold vectors live in the repo under `gold/`, one JSON file per set, each with a `header` block: source, licence of the source, how produced, how cross-checked, date.
2. A `:core` test (`GoldVectorsTest`) reads every file in `gold/` and runs it on every build, on the JVM, with no network. A gold vector that fails fails the build. There is no skip list and no "known failure" marker.
3. Changing, adding or retiring a gold file needs a dated decision in `gold/FORMAT-LEDGER.md`: date, file, sha256 after the change, what changed, why, who decided. A `:core` test checks that every file in `gold/` has a ledger line and that its sha256 matches the latest line. So an edit without a ledger entry fails the build too.
4. The restore constants (`m/44'/0'/0'`, chains 0 and 1, P2PKH, compressed keys, address version `0x00`, xpub version `0488B21E`, gap limit 20, the path line) cannot be changed by any ledger entry. Changing one would strand every backup ever written.
5. Generators stay in the repo beside the files (`gold/generators/`), so anyone can rebuild a set from its sources. A generator is never run by the build; the build only reads the frozen files.

## 2. Adding a new format version without dropping old ones

- Every stored or transmitted format carries a version number. A reader refuses a version it does not know and says so; it never guesses.
- A version number is never redefined. A change to any member is a new version.
- A new version arrives with new gold files beside the old ones (for example `gold/store-v1/` and `gold/store-v2/`). The old files stay and keep passing: the new release must still read v1 and, where it writes, writes v2.
- The ledger gets one line per new file. Retiring a reader for an old version needs its own dated decision and a migration path the user can follow from the words alone; for anything the words restore, retiring is not allowed.
- A wrapper added later to a QR or a string (for example a URI around the xpub) is a new format version. The plain form stays readable.

## 3. The sets

| File | Set | Count | What it protects | Source licence |
|---|---|---|---|---|
| `g1-bip39-trezor-english.json` | G1a BIP 39 official English | 24 (passphrase "TREZOR") | words from entropy, checksum, seed, master key | MIT (Pavol Rusnak) |
| `g1-bip39-jp-nfkd.json` | G1b BIP 39 Japanese | 24 | NFKD of words and of a non-ASCII 25th word (seed only; no Japanese word list in the app) | public domain |
| `g1-simplysats-wallets.json` | G1c SimplySats wallets | 10 (5 of 12 words, 5 of 24) | words to seed to `m/44'/0'/0'` xpub, xprv, account public key, 5 receive and 5 change addresses; with and without 25th word, spaces kept, full-width and NFC/NFD pairs | own, MIT |
| `g2-bip32-official.json` | G2 BIP 32 official | vectors 1 to 4 (17 chains) and vector 5 (16 invalid keys) | BIP 32 derivation and extended-key parsing | BSD-2-Clause |
| `g3-noncompliant-library.json` | G3a the old derivation, as published | 1 library vector and BIP 32 vector 3 under both derivations | the non-compliant child derivation itself | MIT (Yours Inc., BitPay); BSD-2-Clause |
| `g3-simplycash-import.json` | G3b SimplyCash import | 10 word sets (7 where the derivations differ, 3 where they agree) | `m/44'/145'/0'` (and a custom path) xpub and the first 5 addresses of chains 0 and 1 under both derivations | own, MIT |
| `g3-recovery-string-parsing.json` | G3c recovery string | 25 cases (15 accepted, 10 refused) | the `words:path:passphrase` form, colons and Unicode in the passphrase, custom paths, xprv form, malformed input | own, MIT |
| `g4-wif.json` | G4a WIF | 16 valid, 7 refused | WIF both forms, both addresses for an uncompressed WIF, other-network refusal | MIT (Bitcoin Core); public domain; own |
| `g4-bip38-official.json` | G4b BIP 38 official | 9 | no-EC (uncompressed and compressed) and EC-multiplied (with and without lot/sequence) decryption | public domain |
| `g4-bip38-extra.json` | G4c BIP 38 extra | 13, plus 3 refusal entries | EC-multiplied compressed keys (the BIP has none); leading zero bytes in the private key, passfactor, factorb and the final key; wrong passphrase versus damaged key | own, MIT |
| `g5-watch-only-qr.json` | G5 watch-only QR and paper sheet | 3 sheets | the exact xpub, address and opt-in xprv QR strings; what the standard sheet must never contain | own, MIT |
| `g8-scripthash.json` | G8 ElectrumX script hashes | 100 (every G1c receive and change address) | SHA-256 of the P2PKH script, reversed, as ElectrumX indexes it | own, MIT |
| `g6-seals.json` | G6 Inkan seals | 10 wallets | wallet and address seals from the account public key | own, MIT |
| `g6-dice.json` | G6 dice rule | 5 | the dice entropy rule: SHA-256 of the digits, mixed with the random bytes by HMAC-SHA512, words from it; made by `generators/gen_g6_dice.sh` with no SimplySats code | own, MIT |
| `g6-dice-only.json` | G6 dice-only rule | 6 vectors and 4 refusals | the verifiable dice rule: entropy is the first 32 (24 words) or 16 (12 words) bytes of SHA-256 of the roll digits as ASCII, nothing else mixed in; at least 99 rolls for 24 words and 50 for 12; made by `generators/gen_g6_dice_only.sh` with sha256sum, xxd, cut and awk | own, MIT |
| `g6-storage.json` | G6 storage format | 3 sample vaults (S1 and S2 with `lock.json` v1, S3 with v2) and 2 throttle counter samples | `lock.json` v1 and v2, `seed_state.json` v2, `wallet.json` envelope v2 and contents v1, the unlock throttle prefs v1 and v2, each opened with the PIN or password and test Keystore keys given beside it; the formats are in `FORMAT-LEDGER.md` | own, MIT |
| `g9-backup/` | G9 backup file | 7 official age files, 8 files from our writer (one at logN 18, one with a 200 KB payload), 7 JSON record samples | the encrypted backup file: age v1 with one scrypt recipient, our JSON record v1, the NFC passphrase; made by the official age library and by `gradle :core:writeG9Gold`; `BackupGoldTest` opens every file on each build; the set is frozen by `g9-backup/SHA256SUMS` in the ledger | official age library (BSD-3-Clause), own work, MIT |
| `g10-signer/standard-account-vectors.json` | G10 offline signer, standard account | 2 cases (the BIP 39 test words, with and without a 25th word) | the level 3 wire format v1: account xpub, first address, invite text, export (canonical body, digest, signature), request text, response, key check request and response; made and reproduced by the compatible offline signer; `SignerGoldTest` reproduces every value byte for byte, including the phone's own signatures | own work of the compatible offline signer, MIT |
| `g10-signer/standard-account-v2-vectors.json` | G10 offline signer, pairing v2 | 2 cases (the BIP 39 test words, with and without a 25th word), 14 refusal invites | pairing in two exchanges: the invite v2 with the key check challenge, the combined export and key check code, the refusals; `SignerPairingGoldTest` reproduces the invite and reads both codes | own work of the compatible offline signer, MIT |
| `g6-placeholders.json` (not made yet) | G6 placeholders | - | signing QR, restore constants | own, MIT |


All G1 and G3 words are public test words. Never fund them.

## 4. The non-compliant derivation, confirmed from the code

The upstream wallet's `package.json` pins `bsv` 0.27.0. Its `getHDPrivateKeyFromRecoveryString` calls `new Mnemonic(words).toHDPrivateKey(passphrase).deriveNonCompliantChild(path)` for a wallet with `compliant = false`, and `deriveChild(path)` otherwise. Its storage migration sets `compliant = false` on every wallet created before 0.0.80. Addresses are always derived below the account with `deriveChild(0 or 1).deriveChild(i)`, which is non-hardened.

In bsv 0.27.0 `lib/hdprivatekey.js`, `_deriveWithNumber(index, hardened, nonCompliant)` builds the HMAC message for a hardened step as `0x00 || this.privateKey.bn.toBuffer() || ser32(index)` when `nonCompliant` is set. `bn.toBuffer()` with no size gives the minimal big-endian bytes, so every leading zero byte of the parent private key is dropped and the message is 37 minus that many bytes. The compliant branch uses `toBuffer({ size: 32 })`. Non-hardened steps use the public key in both modes. Everything else (IL plus parent key mod n, chain code from IR, skip to index + 1 on an invalid child) is the same.

The behaviour comes from bitcore-lib 0.13.x, whose `derive()` used `PrivateKey.toBuffer()`, itself `this.bn.toBuffer()` with no padding. bitcore-lib 0.14.0 fixed `derive` as `deriveChild` and kept the old way as `deriveNonCompliantChild`. bsv copied both. BIP 32 test vector 3 was added to the BIP because of this bug.

So the expected behaviour is confirmed. The two derivations differ only when a parent of a hardened step has a private key starting with `0x00`, about 1 in 256 per hardened step, so about 3 in 256 wallets on `m/44'/145'/0'`. From that step down every key differs.

The library's own published test (bitcore-lib 0.14.0 and 8.25.10, bsv 0.27.0, `test/hdkeys.js`): root key `00000055378c...dbfd`, path `m/44'/0'/0'/0/0'`, standard result `3348069561d2...8aeb`, non-compliant result `4811a079bab2...2836`. Both implementations here reproduce both results.

## 5. Cross-checks

- Second implementation: `generators/indep.py`, written from the BIP texts. Pure Python secp256k1, hand-written PBKDF2 over `hmac`, its own BIP 39 checksum, BIP 32, Base58Check, WIF and BIP 38. It imports nothing from bitcoinx. It shares only standard hash primitives from `hashlib` (SHA-256, SHA-512, RIPEMD-160, scrypt) and one AES block call from `cryptography`.
- G1: bitcoinx 0.9 and indep.py agree on all 24 + 24 official vectors and on every field of all 10 SimplySats wallets. Known answer: the common test words give `1LqBGSKuX5yYUonjxT5qGfpUsXKYYWeabA` at `m/44'/0'/0'/0/0`.
- G2: both reproduce every xprv and xpub of vectors 1 to 4. indep.py rejects all 16 keys of vector 5. bitcoinx accepts 4 of them (depth 0 with a non-zero parent fingerprint or index), recorded per key. SimplySats must reject all 16.
- G3: standard derivation, bitcoinx and indep.py agree on every xpub and address. Non-compliant derivation: indep.py and a bitcoinx-based variant (bitcoinx key tweak and public keys, HMAC message with the stripped key) agree on every xpub and address, and both reproduce the library vector. 7 of 10 import sets differ, exactly those with a leading-zero parent (one at depth 0, 1 and 2 each, one with two zero bytes, one with a colon and Unicode passphrase, one of 24 words, one on a custom path).
- G4: bitcoinx and indep.py agree on all WIF entries. All BIP 38 entries are decrypted by indep.py and by a second decrypt path with no shared code (pycryptodome scrypt and AES, bitcoinx keys). indep.py also re-encrypts every entry, rebuilds every passphrase code and both official confirmation codes. The third-party `bip38` 1.4.1 package (MIT) agrees on all 9 official vectors. It fails to decrypt every entry whose final private key starts with a zero byte (B38X-01, 02, 03, 11, 12, 13), and its EC encrypt fails on B38X-08 and B38X-11. Where it can encrypt, its ciphertext equals ours byte for byte. This is the one-byte-short failure spec 6.5 warns about, now reproduced.

## 6. Findings

- The upstream `new Mnemonic("")` makes a random phrase, because the empty string skips validation. The import must refuse empty input (G3c RS-15).
- Upstream never trims the passphrase. Spaces at either end belong to it (G1c W12-D, G3c RS-08).
- Upstream accepted four-letter word prefixes and every word list its library knew (Chinese, English, French, Italian, Japanese, Spanish). The English prefixes are a proposal to accept (RS-12). Other word lists are open (RS-25).
- An upstream recovery string can be a bare `xprv`; it is the account key and both derivations are the same key (RS-14, proposal to accept).
- bitcoinx accepts four BIP 32 vector 5 keys. Any SimplySats code that leans on bitcoinx-like parsing must add the depth-0 checks.

## 7. Sources and licences

| Source | URL | Pinned to | Licence | Copied in |
|---|---|---|---|---|
| BIP 32 | https://raw.githubusercontent.com/bitcoin/bips/master/bip-0032.mediawiki | bitcoin/bips c0644a05 | BSD-2-Clause | yes, with notice |
| BIP 38 | https://raw.githubusercontent.com/bitcoin/bips/master/bip-0038.mediawiki | bitcoin/bips 885c7062 | public domain | yes |
| BIP 39 | https://raw.githubusercontent.com/bitcoin/bips/master/bip-0039.mediawiki | bitcoin/bips 0d1b892d | MIT | algorithm only |
| BIP 39 English list | https://raw.githubusercontent.com/bitcoin/bips/master/bip-0039/english.txt | bitcoin/bips ce1862ac, sha256 2f5eed53... | beside the MIT BIP, no notice of its own; to confirm | used, not copied here |
| BIP 44 | https://raw.githubusercontent.com/bitcoin/bips/master/bip-0044.mediawiki | bitcoin/bips 53dac1ba | none stated | nothing copied |
| python-mnemonic vectors | https://raw.githubusercontent.com/trezor/python-mnemonic/master/vectors.json | trezor/python-mnemonic b57a5ad7 | MIT, Pavol Rusnak | English entries |
| Japanese BIP 39 vectors | https://raw.githubusercontent.com/bip32JP/bip32JP.github.io/master/test_JP_BIP39.json | 360c05a6 | public domain | yes |
| Bitcoin Core key_io_valid.json | https://raw.githubusercontent.com/bitcoin/bitcoin/master/src/test/data/key_io_valid.json | bitcoin/bitcoin 7c200ece | MIT, Bitcoin Core developers | 4 mainnet WIF entries |
| bsv 0.27.0 | https://unpkg.com/bsv@0.27.0/lib/hdprivatekey.js, .../test/hdkeys.js | npm version | MIT, Yours Inc. and BitPay | 1 test vector |
| bitcore-lib | https://unpkg.com/bitcore-lib@0.13.19/lib/hdprivatekey.js, @0.14.0 and @8.25.10 test/hdkeys.js | npm versions | MIT, BitPay | same vector (origin) |
| Upstream wallet | local read-only copy | as downloaded | MIT, Simply Cash Limited | behaviour only, no code |
| Inkan vectors (for G6) | the Inkan repository, `test-vectors/` | to pin | CC0 | in the repository |

Every source fits an MIT repo, so no set had to be left out. The BSD-2-Clause and MIT notices go into `gold/NOTICE` with the files. Each JSON header also carries the sha256 of the bytes fetched.

## 8. Rebuilding

```
sh generators/fetch_sources.sh <empty dir>
PY="python3 -I -B"   # a Python with bitcoinx 0.9, bip38 1.4.1, pycryptodome and cryptography
$PY generators/gen_g1_bip39.py <dir>
$PY generators/gen_g2_bip32.py <dir>
$PY generators/gen_g3_import.py <dir>        # about 1 minute (deterministic searches)
$PY generators/gen_g4_wif_bip38.py <dir>     # about 3 minutes (scrypt searches)
$PY generators/gen_g5_watch_qr.py
```

Every generator exits non-zero on any disagreement between implementations. Outputs are deterministic: the same sources give the same bytes (the only date is the fixed one in each header).

## 9. Not verified

- The library itself was not run. Its behaviour was read from bsv 0.27.0 and bitcore-lib source, and checked by reproducing its own published vector. No upstream code was run.
- That releases before 0.0.80 derived exactly this way is inferred from the upstream migration (it marks them non-compliant and recovers them with `deriveNonCompliantChild`) and from the library history. The old releases themselves were not examined.
- The library checks the child key only, not IL >= n. That divergence from BIP 32 has probability about 2^-127; no vector can reach it.
- Upstream showed addresses in legacy Base58 at this version; earlier BCH-era releases may have shown CashAddr. The P2PKH scripts are the same, so the sweep is unaffected.
- Whether the import should accept non-English upstream words (RS-25), four-letter prefixes (RS-12), curly quotes in a pasted path (RS-13) and a bare xprv (RS-14): proposals.
- The QR wrapper: the spec does not fix one. Plain xpub and plain address strings are proposed and used in G5.
- The BIP 39 English word list's own licence (spec 11.3 item 6).
