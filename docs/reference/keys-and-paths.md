# Keys, derivation and paths

Code: `core/Keygen.kt`, `core/Bip39.kt`, `core/Bip32.kt`, `core/ExtendedFormat.kt`, `core/NewWords.kt`,
`core/ImportKeys.kt`, `core/Wif.kt`, `core/Bip38.kt`, `core/data/InkanSeals.kt`. Vectors: `gold/g1-*`, `g2-*`, `g3-*`,
`g4-*`, `g6-dice*.json`, `g6-seals.json`.

## The wallet: fixed constants

| Item | Value |
|---|---|
| Words | BIP 39, English list (SHA-256 of the list pinned in a test), with checksum; the import from another wallet also reads the nine other official lists (see The import from another wallet) |
| New wallets | 24 words (256 bits) by default, 12 words (128 bits) as a choice |
| Restore from words | 12, 15, 18, 21 or 24 words; the checksum (ENT/32 bits of SHA-256) is checked for each (`RestoreWordCountsTest`) |
| Seed | PBKDF2-HMAC-SHA512, 2048 rounds, password NFKD(words joined by one space), salt `"mnemonic"` + NFKD(25th word), 64 bytes |
| Typed words | normalised before seeding: case, repeated spaces, edge spaces, NBSP, tab and newline give the same phrase (`g1c_messy_typed_words_give_the_same_wallet`) |
| 25th word | used exactly as typed (NFKD only); spaces at the ends belong to it |
| Master key | BIP 32, mainnet versions (`xprv` `0488ADE4`, `xpub` `0488B21E`) |
| Account | `m/44'/0'/0'` (`Keygen.PATH`) |
| Receive | `m/44'/0'/0'/0/i` |
| Change | `m/44'/0'/0'/1/i` |
| Address | P2PKH, compressed public key, version byte `0x00` |
| Gap limit | 20 per chain (`Keygen.GAP_LIMIT`) |
| Path line | `BIP39  m/44'/0'/0'  P2PKH  gap 20  BSV` (`Keygen.PATH_LINE`) |

These constants can never change: no ledger entry may alter them (see [gold vectors](gold-vectors.md)). Known answer:
the BIP 39 test words (`abandon` x 11, `about`) give `1LqBGSKuX5yYUonjxT5qGfpUsXKYYWeabA` at `m/44'/0'/0'/0/0`.

xpub and xprv strings are parsed strictly (`ExtendedFormat.parseXpub`): all 16 invalid keys of BIP 32 test vector 5
are refused, each for its reason.

Signatures are `SIGHASH_ALL | FORKID` (`0x41`) over the BIP 143 digest, RFC 6979 nonces, low S, strict DER. Private
scalar multiplication uses a fixed-point comb (`Secp256k1.mulG`).

## Making the words

`Keygen.newMnemonic` and `NewWords`. The phone's `SecureRandom` gives the entropy. Generated words are turned back into
entropy and compared before they are shown.

### Dice, mixed with the phone (`NewWords`, `DiceEntropy`)

```
digits  = the typed rolls, only characters '1'..'6' kept, as ASCII
entropy = HMAC-SHA512(key = n random bytes from SecureRandom, message = SHA-256(digits))[0 .. n)
n       = 32 for 24 words, 16 for 12 words
```

The dice can only add entropy: the output is at least as unpredictable as the stronger of the two inputs. No minimum
number of rolls. Up to 500 digits. Vectors: `gold/g6-dice.json`, made by `gold/generators/gen_g6_dice.sh` (sha256sum,
openssl, awk; no SimplySats code).

### Dice only (`DiceOnly`)

```
entropy = SHA-256(digits)[0 .. 32)   for 24 words, at least 99 rolls
entropy = SHA-256(digits)[0 .. 16)   for 12 words, at least 50 rolls
```

Nothing else is mixed in, so any tool can rebuild the words: `printf %s 'ROLLS' | sha256sum`, first 64 or 32 hex
characters as BIP 39 entropy. Too few rolls throw (`SetupError.DICE_TOO_FEW`; `VaultWallets` refuses again). 99 rolls of
a fair die hold 255.9 bits; 50 hold 129.2 bits. The rolls and the digest are dropped when the backup check passes.
Vectors: `gold/g6-dice-only.json` (6 vectors, 4 refusals), made by `gold/generators/gen_g6_dice_only.sh` with sha256sum,
xxd, cut and awk only.

## The 25th word

Never stored in any form. `wallet.json` holds one bit, `bit25`. Every time the word is typed (backup check, level 1
spend, paper spend, opt-in print, restore, backup file restore), the account key derived from what was typed is compared
with the stored account public key (`Vault.withAccount`, `PaperKeys`). A mismatch signs and opens nothing. Tested on
raw bytes, every opened layer and hex and Base64 forms (`VaultTest.theTwentyFifthWordIsNeverOnDiskInAnyForm`).

## Android version gate

`vault/LevelGate.kt`: a key-holding (level 1) wallet needs API 30 (Android 11) or newer. On API 24 to 29 creating or
restoring one is refused in `Vault.addWithSeed`, `VaultWallets` and `SetupViewModel`; tested on both sides of the line.
Watch-only wallets and the one-time paper spend stay open there, with a warning.

## Seals

All seals are Inkan anchors (BRC-145), drawn by the vendored engine:

```
anchor = SHA-256("inkan/v1\0" || len(kind) || kind || data)
code   = "ik1" || first 16 hex characters of the anchor
```

Screens show the code and the picture; every comparison the app makes uses the full 32-byte anchor.

Tapping a seal in the app opens its detail sheet: kind and cell count, the short code, the full anchor, what it was computed from and
the data to type in the Inkan Checker (`Seal.datum`, set by the provider that made the seal, public text only), with **Open in
Inkan Checker** to fill the checker in (`CheckerPrefill`, `InkanCheckerViewModel.prefill`). The datum is not part of a seal's
equality. A page seal prefills Sheet page from its `ID|n|m|ref`.

| Seal | Kind | Data |
|---|---|---|
| Wallet | `account` | the 33-byte compressed public key of `m/44'/0'/0'`, as 66 lower-case hex characters. The provider accepts exactly a valid 02/03 point, so a chain code, xprv, seed or words cannot be passed in. |
| Address | `address` | the address text (mainnet P2PKH only) |
| Signer | `signer` | the signer's device identity public key, 66 hex |
| Release | `code` | the lower-case hex SHA-256 of the APK bytes |
| Sheet page | `ss:page` | the text `ID\|n\|m\|ref`: the 8 characters of the Print ID of the print job without the hyphen, the page number, the page count, and the 16 hex characters of the wallet seal code after `ik1` (`-` for a wallet with a 25th word or a receive card) |

Seal kinds follow the BRC-145 form `[namespace:]name[@tier]`. The existing kinds above (`account`, `address`, `signer`,
`code`) are the plain names and stay as they are. A new SimplySats kind takes the namespace `ss` and a short name:
`ss:page` is the page seal of a printed sheet, and `ss:app` is reserved for the app release seal (the release seal keeps
kind `code` for now). The default tier needs no `@tier` suffix. The kind is part of what is hashed, so a change to the
data of a kind, or to how it is made, never changes that kind in place: it gets a new kind (for example `ss:page2`) and
the old one keeps its meaning. The constants are `PageSeals.KIND`, `PageSeals.SEPARATOR` and `PageSeals.NO_REF` in
`print/PrintId.kt`.

The wallet seal reveals nothing secret: it is a hash of a public key without its chain code, so no address can be
derived from it. Two xpubs with the same key and different chain codes share a seal. The account node never appears on chain. Edges: whoever holds the xpub can compute it; whoever holds
the words can use a written seal code to test 25th-word guesses offline (hence the print and backup file rules). Never a
seal of words, seed, private key, xprv or 25th word. Vectors: `gold/g6-seals.json` (anchors, codes, SHA-256 of the
128x128x3 pixels; `gold/g11-sheet-page.json` for the sheet page seal), plus the Inkan conformance vectors under `inkan/src/test/resources/test-vectors` (CC0).

### Seal labels on paper

Every seal picture on a printed page has one muted line of 6.5 pt, English in every language (`SealLabels`, with the
`lSealWallet`, `lSealAddress` and `lSealPage` fields of `SheetTexts`): "Inkan v3, kind K, N cells" (K and N come from the code
that makes the seal, N from `SealV3.resolveKind`), what the data is, and "More > Inkan Checker". The wallet seal's data is the
66-hex account public key, which the sheet does not print (the app shows it when the seal is tapped); the address seal's data is
the address, which the receive card prints in full beside the short form; the page seal's data is `ID|n|m|ref` with the
Print ID without its hyphen, the page number, the page count and the wallet code without `ik1` or `-`, all printed on the
page. The label is part of the `g7-print.json` text. The layout is checked on A4 and Letter in all eight languages
(`SealLabelsTest`, `LocaleTest`, `PageMarksTest`).

### Print ID and page seal

Since 2026-12-05 every printed or saved page of a sheet is marked on its own, so copies and pages can be told
apart and a page whose Print ID or page number was changed shows. The seal does not cover what else is on the page and
is not a signature. Code: `print/PrintId.kt` (`PrintIds`, `PrintStamp`, `PageSeals`),
`print/PageMarks.kt`. Vectors: `gold/g11-sheet-page.json`.

- Print ID: made once per print job, shared by every page of that job. Its text is `XXXX-XXXX`: 8 upper-case characters
  of `ABCDEFGHJKLMNPQRSTUVWXYZ23456789` (no 0, 1, I or O) in two groups of 4 joined by a hyphen. The characters are the
  first 40 bits of SHA-256, read from the first 5 digest bytes big-endian, 5 bits per character, most significant first,
  over this UTF-8 text with LF between the lines and none at the end: `simplysats/print-id/v1`, then `wallet=` and the
  wallet seal short code (`ik1` and 16 lower-case hex characters) or `none`, then `time=` and the UTC time as
  `YYYY-MM-DDTHH:MM:SSZ` (to the second, no fraction), then `random=` and the 8 random bytes as lower-case hex. The
  `derivation` block of `gold/g11-sheet-page.json` is normative beside this text. Nothing is stored: no counter, no vault
  state. The words restore everything without it. The ID is not a
  secret. Two prints of the same wallet get different IDs on purpose. The clock and the random source are injected, so tests
  are deterministic.
- Page seal: the Inkan seal of kind `ss:page` over the text in the table above, for example `JPKSG5S8|1|2|20a2d9aea481c1e1`
  for page 1 of 2 of print `JPKS-G5S8`. The printed label keeps the readable `Print XXXX-XXXX, page n of m`; the seal text
  drops the hyphen, so the least possible has to be typed. The wallet part is exactly 16 lower-case hex characters or the
  single character `-`; anything else, and anything with `|` or white space, is refused. Each page prints the label and this seal at one place at the foot of the page, small and muted, below all content. Integers are in
  decimal with no padding. A page that prints the wallet seal code can be recomputed from what it prints, and the picture
  compared (the gold file pins the pixel hash of each picture). The app's Inkan Checker (More > Inkan Checker, `InkanChecker.kt`) draws it
  from a typed Print ID, page number, page count and wallet seal code (or `none`), and the tests reproduce every page of the gold file.
- A receive card prints no wallet seal and is handed to payers, so its Print ID and page seal always use `none` and `-`: the card
  carries no link to the wallet, and it can be recomputed from its own text.
- Wallets with a 25th word print no wallet seal, so their page seals use `-` in its place: a page seal made from the
  seal code would let anyone holding a page test 25th-word guesses offline. Words, keys, the xpub and the passphrase are
  never in the derivation.
- The label words (`Print`, `page`, `of`) are English on every sheet, in every language.
- The PDFs inside an encrypted backup file are not marked: they are stored copies, and the backup file format and its
  gold files stay as they were. A sheet printed from one of them has no Print ID or page seal.

## The import from another wallet

Code: `ImportKeys`, `vm/SweepViewModels.kt` (`ImportViewModel`), `sweep/`. Vectors: `gold/g3-*.json`.

### Entry and next step

- With no wallet, the first-run choice **Import from another wallet** calls `SetupViewModel.chooseImport()`: the usual new
  wallet steps, with `SetupState.thenImport` set. When setup reaches `DONE` (backup gate passed, lock set) the app opens
  `Route.ImportCash`. Stepping back to the first choice, or abandoning setup, clears `thenImport`. `AccessPolicy` is
  unchanged: the import route still needs a ready wallet.
- The import screen opens with the notice `import_new_words_notice`: the old wallet's words are a different wallet path
  (SimplyCash used `m/44'/145'/0'`, not the SimplySats `m/44'/0'/0'`), not the new wallet's words.
- With no path typed `ImportKeys.branches` scans `ImportKeys.COMMON_PATHS` (`m/44'/145'/0'` with its handle key, `m/44'/0'/0'`,
  `m/44'/236'/0'`); a typed path (`Recovery.Words.pathTyped`) is the only one scanned. `BranchResult.pathText` names the path.
- Coins under a reading that was not picked count as left (`ImportState.otherReadingSats`, part of `leftSats`): `anythingLeft`
  is true and `showNextStep` is false until they are swept.
- `ImportState.showNextStep` (phase `DONE`, an output was swept and nothing is left) shows `import_next_title` and `import_next_body`.
  The old words are never saved; the screen wipes them as before.

### Electrum and ElectrumSV words

Code: `ElectrumWords`, `ImportKeys` (`electrumRead`, `electrumBranches`, `Recovery.Electrum`, `Group`). Tests: `ElectrumWordsTest`,
`ElectrumImportSweepTest`. No stored format changes: nothing of it is kept, and the wallet's own path stays `m/44'/0'/0'`.

- **Reading.** A phrase that is not BIP 39 (unknown word, wrong count or failing check) is tried as Electrum. A phrase that is
  BIP 39 and also an Electrum phrase carries both readings (`Recovery.Words.electrum`); every reading is scanned, and
  `ImportViewModel.pick` chooses which is swept when more than one holds proven coins (`ImportState.choices`, `picked`).
- **Standard phrase (Electrum 2 and later, ElectrumSV).** The seed version is the HMAC-SHA512 of the normalised words under
  the key "Seed version" (`SeedOrigin.electrumKind`): prefix `01` is read; `100` (segwit) and `101` (two-factor) are refused
  (`Why.ELECTRUM_SEGWIT`, `Why.ELECTRUM_TWO_FACTOR`). The seed is PBKDF2-HMAC-SHA512 of the normalised words with the salt
  `"electrum" + normalised passphrase`, 2048 rounds. The BIP 32 master key comes from it (`"Bitcoin seed"`), receive is `m/0/i`,
  change `m/1/i`, unhardened, P2PKH of the compressed key. The master node is scanned like an account node.
- **Old phrase (Electrum 1.x).** 12 words (24 words, or 32 or 64 hex characters, are read too) of the 1626-word list
  `core/src/main/resources/electrum-old-words.txt` (SHA-256 `c8da327d...b599e`, pinned in `ElectrumWords`). Three words make
  eight hex digits: `x = w1 + 1626 * ((w2 - w1) mod 1626) + 1626^2 * ((w3 - w2) mod 1626)`. The hex text (as ASCII) is
  stretched: `x = SHA-256(x + seed)` 100000 times, starting from the seed. The master public key is the uncompressed key of that
  number, without its `04`. The key of address `index` on chain `change` adds `SHA-256d("index:change:" + master key)` to the
  secret, and the address is P2PKH of the **uncompressed** public key. Each chain is scanned in its own `scanKeys` call
  (a fixed-key scan holds at most 100 keys, `ImportViewModel.MAX_FIXED`), starting at the gap of the import (30, 60, 100) and
  moving the window out to `used + gap + 1` keys (at most 100) while the highest used index is near its end, as the account scan
  does. The depth reached per chain is carried to the next, deeper scan.
- **Normalisation** is Electrum's `normalize_text` (`ElectrumText`): NFKD; lower case; every character with a non-zero canonical
  combining class removed (the class, not the category: Thai and Devanagari marks of class 0 stay); split on Python's white
  space (including U+0085, U+1680, U+2000 to U+200A, U+2028, U+2029, U+202F, U+205F, U+3000 and U+001C to U+001F) and joined by
  single spaces; then a space between two CJK code points (Electrum's interval table, by whole code point) removed. The
  passphrase gets the same. `ElectrumNormalizeTest` pins it against seeds made with the Electrum 2.9 source.
- **Restore screen.** `SeedOrigin.ElectrumOldWords` names a typed 12 or 24 word old Electrum phrase and the restore screen
  points to More > Import from another wallet.
- **Vectors.** Published by Electrum: the standard phrase `cycle rocket west magnet ...` (first receive
  `1NNkttn1YvVGdqBW4PR6zvc3Zx3H5owKRf`, first change `1KSezYMhAJMWqFbVFB2JshYg69UpmEXR4D`), the BIP 32 seeds of the English
  test case with and without a passphrase and of `foobar` / `none`, and the old phrase `powerful random nobody ...` (master
  key `e9d4b786...`, first receive `1FJEEB8ihPMbzs2SkLmr37dHyRFzakqUmo`, first change `1KRW8pH6HFHZh889VDq6fEKvmrsmApwNfe`).
  Generated offline with an independent implementation (bitcoinx, and a separate wallet's old-keystore code): more standard
  phrases with and without an extension, a phrase valid under both BIP 39 and Electrum, and four old seeds (12 and 24 words).
  Only addresses are stored in the tests.
- **History notes.** `NoteKind.IMPORT_ELECTRUM` and `IMPORT_ELECTRUM_OLD` ("From Electrum import", "From old Electrum import");
  `IMPORT` now reads "From wallet import". Notes already written are text and are not changed.

### Input (`ImportKeys.parse(box, path, passphrase)`)

- Bare words; `words:path:passphrase`; words with the path and passphrase in separate fields; or a bare account xprv.
  A recovery string together with filled fields is refused (`TWICE`); an xpub is refused (`XPUB`); empty input is
  refused (upstream's library made a random phrase from an empty string).
- Words: any multiple of 3 from 12 up, checked with the generalised BIP 39 checksum (total bits / 33 checksum bits;
  equal to the standard check for 12 to 24). The wallet's own phrases stay strict and English.
- Word lists (`Bip39List`): the ten official BIP 39 lists, from bitcoin/bips `bip-0039/*.txt` (MIT, as BIP 39), stored
  as `core/src/main/resources/bip39-<name>.txt`, each 2048 distinct words and pinned by SHA-256 in `Bip39ListsTest`:

  | List | SHA-256 |
  |---|---|
  | english | `2f5eed53a4727b4bf8880d8f3f199efc90e58503646d9ff8eff3a2ed3b24dbda` |
  | chinese_simplified | `5c5942792bd8340cb8b27cd592f1015edf56a8c5b26276ee18a482428e7c5726` |
  | chinese_traditional | `417b26b3d8500a4ae3d59717d7011952db6fc2fb84b807f3f94ac734e89c1b5f` |
  | czech | `7e80e161c3e93d9554c2efb78d4e3cebf8fc727e9c52e03b83b94406bdcc95fc` |
  | french | `ebc3959ab7801a1df6bac4fa7d970652f1df76b683cd2f4003c941c63d517e59` |
  | italian | `d392c49fdb700a24cd1fceb237c1f65dcc128f6b34a8aacb58b59384b5c648c2` |
  | japanese | `2eed0aef492291e061633d7ad8117f1a2b03eb80a29d0e4e3117ac2528d05ffd` |
  | korean | `9e95f86c167de88f450f0aaf89e87f6624a57f973c67b516e338e8e8b8897f60` |
  | portuguese | `2685e9c194c82ae67e10ba59d9ea5345a23dc093e92276fc5361f6667d79cd3f` |
  | spanish | `46846a5a0139d1e3cb77293e521c2865f7bcdb82c44e8d0a06a2cd0ecba48c0b` |

  Input is NFKD-normalised, lower-cased and split on white space (the Japanese wide space U+3000 becomes a space)
  before lookup; the seed is PBKDF2-HMAC-SHA512, 2048 rounds, salt `mnemonic` + the NFKD passphrase, over the NFKD
  text, for every language. Chinese is read only when its words are separated. Detection is by the words: every word
  must be on one list. A word on two lists does not pick a list: each list that holds all the words is checked, and
  the input is accepted if any passes the generalised checksum. The seed depends on the text only, so a text two lists
  read alike is one reading. Four-letter prefixes are completed only on English, Italian, Portuguese and Czech (a test
  checks by code that each is unique by its first four letters; French and Spanish are not); where a shortened word
  completes differently under two lists that both pass the checksum, each text is a labelled reading and is scanned
  (`Recovery.Words.alsoReadAs`, `Branch.list`). If no list passes, the refusal is `CHECKSUM`. Vectors: the Trezor
  python-mnemonic `vectors.json` rows of the ten lists (passphrase `TREZOR`) and the bip32JP Japanese vectors, in
  `core/src/test/resources`. A word list that is not one of the ten is refused (`import_err_word`).
- Passphrase: kept exactly; one trailing line break removed; when it has spaces at an end, the trimmed variant is
  scanned as well and labelled.
- Path: `m` allowed (needs an acknowledgement), curly quotes read as `'`, `h` refused, an index of 2^31 or more is
  hardened (so `m/2147483648` is `m/0'`, as upstream's bsv 0.27.0 read it), 2^32 or more refused.
- An xprv not at depth 3 needs an acknowledgement.

### Key sets (`ImportKeys.branches`)

Each under **both** derivations, the old one skipped only where it gives the same key:

- with no path typed: `m/44'/145'/0'` (with its handle key `m/44'/145'/0'/2/0`), `m/44'/0'/0'` and `m/44'/236'/0'`, chains 0 and 1 of each;
- with a path typed (or named by a recovery string): only that path, with its own `/2/0`.

### The non-compliant derivation

Upstream pinned bsv 0.27.0 and recovered wallets made before 0.0.80 with `deriveNonCompliantChild`. In that function a
hardened step builds its HMAC message as `0x00 || parent private key as minimal big-endian bytes || ser32(index)`: every
leading zero byte of the parent key is dropped (BIP 32 pads it to 32 bytes). Non-hardened steps use the public key in
both modes, and everything else is BIP 32. The two derivations therefore differ only when a parent of a hardened step
has a private key beginning with `0x00`, about 1 in 256 per hardened step, so about 3 in 256 wallets on
`m/44'/145'/0'`; from that step down every key differs. Release 0.0.78 used the standard derivation briefly and 0.0.79
went back, so the import always scans both and merges.

The library's own published vector (root `00000055378c...dbfd`, path `m/44'/0'/0'/0/0'`: standard `3348069561d2...8aeb`,
non-compliant `4811a079bab2...2836`) and BIP 32 vector 3 are reproduced (`gold/g3-noncompliant-library.json`). Of the 10
import sets in `g3-simplycash-import.json`, 7 differ between the derivations. Every set was cross-checked by two
independent implementations (see `gold/GOLD.md`).

### Scan and sweep

Gap 30 per chain (`ImportViewModel.GAPS` = 30, 60, 100; "Scan deeper" continues from the depth reached). Two operators
per address (`Purpose.SWEEP_IMPORT`), on circuits of the sweep kind. Result per key set: found (proven, swept) and left
behind (reported, immature, or 1 satoshi or less). The sweep is Keep apart by default (one transaction for each old address, each to its own unused receive address, in one
round) or, if chosen, One payment (every proven coin of every set in one transaction to the wallet's current receive address). Outputs of 1 satoshi or less are never inputs and never fee. Nothing is written; the words,
seed and keys are wiped on leaving, on background and on success.

## Paper keys: WIF and BIP 38

- **WIF** (`Wif`): mainnet `0x80`, compressed (33-byte payload ending `0x01`) or not. An uncompressed WIF is looked up
  at both its uncompressed and compressed addresses. A test network key is refused (`OTHER_NETWORK`). Vectors:
  `gold/g4-wif.json`.
- **BIP 38** (`Bip38`), written from the BIP text: the plain (non-EC) and the EC-multiplied kinds, with and without
  lot/sequence, with the BIP's scrypt parameters (BouncyCastle scrypt, JDK AES). Every intermediate has a fixed byte width, so values with a leading zero byte
  decrypt correctly (a known failure of at least one common library, which the nine official vectors do not catch).
  "Wrong passphrase" (address hash mismatch) is told apart from "damaged" (bad checksum or structure). Intermediates are
  wiped. Vectors: `gold/g4-bip38-official.json` (9) and `g4-bip38-extra.json` (13, including leading zero bytes in the
  private key, pass factor, factor b and final key, plus refusals).
- Lookup: `Purpose.SWEEP_KEY` asks **every** operator about the address, on circuits of the sweep kind, with a fresh
  spreader secret per sweep. Coins any operator lists are proven before they count. One transaction, all proven coins,
  one P2PKH output to the current receive address (`SweepBuilder`), signed, re-parsed and checked by `PreBroadcast`.
