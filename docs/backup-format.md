# SimplySats backup file, format v1 and v2

A backup file is a second copy of your wallets. The paper words stay the main backup. The file is an
[age](https://age-encryption.org/v1) file with one passphrase recipient, so `age -d` opens it on any computer without
SimplySats. Inside is a UTF-8 JSON record.

## 1. The file layer: age v1, passphrase recipient

Exactly as the age specification (age-encryption.org/v1):

```
age-encryption.org/v1
-> scrypt <salt, base64 no padding> <logN>
<the 16-byte file key sealed with ChaCha20-Poly1305, base64 no padding>
--- <header MAC, base64 no padding>
<16-byte payload nonce><STREAM chunks>
```

- One stanza, type `scrypt`, 16-byte salt, work factor `logN`. The wrap key is
  `scrypt(passphrase, "age-encryption.org/v1/scrypt" || salt, N = 2^logN, r = 8, p = 1, 32 bytes)`. The file key is sealed with
  ChaCha20-Poly1305, 12 zero bytes as nonce.
- The header MAC is HMAC-SHA-256 under `HKDF-SHA-256(file key, salt "", info "header")` over the header from the version line
  through the three dashes.
- The payload key is `HKDF-SHA-256(file key, salt = payload nonce, info "payload")`. The payload is cut in chunks of 64 KiB,
  each sealed with ChaCha20-Poly1305. The nonce is an 11-byte big-endian counter and one flag byte, 1 on the last chunk. An empty
  payload is one empty chunk; an empty last chunk after other chunks is refused.
- **Work factor.** SimplySats writes logN 18 (age's own default; 256 MiB of memory, about 268 MB measured with BouncyCastle) and
  never less. It reads logN 1 to 22 and refuses anything above 22 before running scrypt.
- **What a reader refuses, each with its own message:** not an age file, a damaged header, bad base64 (padding, stray characters,
  wrong length, non-zero trailing bits), another recipient type, more than one stanza, a work factor above 22, a wrong password, a
  header MAC that does not match, a truncated payload, a payload with data after its end, an empty last chunk that is not the only
  chunk, a damaged chunk, a file over 8 MiB, and (for this app) too little memory.

## 2. The password

The backup password is separate from the app PIN or password. Either 12 or more characters, or a phrase of 6 words from the
BIP 39 English list made by the app (66 bits; shown once, the user types it back). The app refuses a password that is one
character repeated, a simple sequence or repeating pattern, one of the 20 most common passwords, or a common word followed only
by digits or symbols (`password1234`).

**The phrase is locked in its exact form: lower case, one space between the words.** The confirm step requires that form. When
the phrase typed to open a file fails as typed and its lower-case, single-spaced form is 6 BIP 39 words that differ from the
typed text, the app tries that form too (one more scrypt). The `age` tool takes the typed bytes as they are, so type the exact
form there.

**Unicode NFC.** The password is normalised to Unicode NFC and used as UTF-8 bytes. With the `age` tool, type the password in NFC
(most keyboards and systems already do). A password with accents typed in NFD form on another system is a different byte string
and will not open the file. `gold/g9-backup/writer/w2-passphrase-unicode-n10.age` uses a non-ASCII password.

## 3. The record (payload), version 1

```json
{
  "format": "simplysats-backup",
  "version": 1,
  "created": "2026-12-01",
  "wallets": [
    {
      "name": "Everyday",
      "cold_level": 1,
      "kind": "words",
      "words": ["abandon", "abandon", "...", "about"],
      "word_count": 12,
      "path": "m/44'/0'/0'",
      "has_passphrase": false,
      "seal": "ik10123456789abcdef",
      "created": "2026-11-30"
    },
    {
      "name": "Signer",
      "cold_level": 3,
      "kind": "watch",
      "xpub": "xpub6...",
      "seal": "ik1...",
      "created": "2026-11-28"
    },
    {
      "name": "Paper",
      "cold_level": 2,
      "kind": "watch",
      "xpub": "xpub6...",
      "word_count": 12,
      "has_passphrase": false,
      "seal": "ik1...",
      "created": "2026-11-27"
    }
  ]
}
```

| Field | Meaning |
|---|---|
| `format` | always `simplysats-backup` |
| `version` | the major version, an integer. This document is 1 |
| `created` | UTC ISO date the file was made |
| `wallets` | the list, at most 100 |
| `name` | the wallet's name |
| `cold_level` | 1 (phone), 2 (paper) or 3 (offline signer) |
| `kind` | `words` or `watch` |
| `words` | `words` only: the BIP 39 English words, 12, 15, 18, 21 or 24 |
| `word_count` | `words`: must equal the length of `words`. `watch` with `cold_level` 2: optional, the word count of the paper backup (12, 15, 18, 21 or 24); see "Level 2 word shape" |
| `path` | `words` only: always `m/44'/0'/0'` |
| `has_passphrase` | `words`: true when the wallet also uses a 25th word. `watch` with `cold_level` 2: optional, the same answer for the paper backup (a boolean); see "Level 2 word shape" |
| `xpub` | `watch` only: the account xpub at `m/44'/0'/0'` |
| `seal` | the wallet seal short code (`ik1` and 16 hex characters). **Absent when `has_passphrase` is true** |
| `created` | the wallet's creation date |

- **The 25th word is never in the file.** A wallet with a 25th word has `has_passphrase: true` and no `seal`: words plus a seal
  code would let whoever decrypts the file test 25th-word guesses offline (the same rule as the paper sheet). A reader drops a
  `seal` it finds on such a record. For the same reason no attachment of that wallet carries an xpub, a card, an address or a
  seal (see Attachments).
- A level 2 wallet (paper) or level 3 wallet (offline signer) holds no words on the phone, so it is written as a `watch` record.
  A level 2 record also carries its word shape (next section) and restores as **level 2, able to spend from paper**. A level 3
  record, and a level 2 record from a file that has no word shape, restore **watching only, not spending**.
- **Limits a writer stays inside.** A reader refuses the whole file (`BAD_JSON`) when the JSON nests deeper than 8 levels or holds
  more than 58,500 values in total (sized to hold the largest valid record — the frozen-coins, notes and address-book
  sections at their limits — so any file the app writes always decodes), unknown fields included. Names are at most 100 characters on read; the app keeps the first 40
  (its own limit) when it restores a longer name. Attachment Base64 must be canonical (the unused trailing bits are zero).
- **Versioning.** A reader ignores fields it does not know, within the limits above. A higher `version` is refused with a plain message ("made by a newer
  version of SimplySats"). A version is never redefined; a change is a new version.
- `seal` is the Inkan wallet seal of the account public key (kind `account`, see
  [keys and paths](reference/keys-and-paths.md#seals)); a reader recomputes it from the words or the xpub and refuses a record
  whose seal does not match.

### Level 2 word shape (optional, still version 1)

A `watch` record with `"cold_level": 2` may carry `word_count` and `has_passphrase` after `xpub`, the same names a `words` record
uses. A spend from paper types the words, so the phone has to know how many fields to show and whether to ask for the 25th word.
They are the count and a boolean and nothing else: **never the words, never the 25th word, nothing secret.** SimplySats writes
them for every level 2 wallet (`gold/g9-backup/format/f7-level2-shape.json`); the seal short code stays as it was.

A reader that does not know the fields ignores them (the version rule below), as an older SimplySats does. A reader that knows them:

- **both present and valid** (`word_count` a JSON integer of 12, 15, 18, 21 or 24, `has_passphrase` a JSON boolean): the wallet
  restores as level 2 with that word count and 25th-word answer. Its xpub, seal and first addresses are the record's;
- **both absent** (a file from before this field): the wallet restores watching only, as a level 3 watch-only wallet, and the app
  says in plain words that the paper spend needs the word count and the 25th-word answer, and where to set them (More, Change cold
  level, to level 2, which asks for both);
- **anything else** (only one of the two, a count that is not one of the five, a number written as text or with a fraction, a
  `has_passphrase` that is not a boolean, `null`): that wallet is refused with a plain message, and every other wallet in the file
  restores. It is not a damaged file;
- on a record that is not level 2 (a level 3 record, a `words` record's own fields excepted) they are not read at all.

### Attachments (optional, still version 1)

After `wallets`, a record may have an `attachments` array: a list of files, each with a name, a media type
(`application/pdf`) and the file's bytes in base64. It is optional and new inside version 1: a reader that does not know it
ignores it (the rule above), so older readers still restore every wallet, and a record without it is exactly what it was
before. SimplySats puts there each included wallet's standard paper backup sheet as a PDF (no words, no key), and the printed
words sheet PDF of a wallet only when the user ticked it at export. The PDFs carry no metadata (no Producer, Creator, Author,
Title, dates, XMP or time-based id), so the same sheet always gives the same bytes. Gold samples with attachments sit in
`gold/g9-backup/` (`f5`, `f6`) with their ledger rows.

**A wallet that has words and a 25th word never has its xpub, its watch-only card, its receive card, an address QR code or a
seal anywhere in the file, attachments included.** The words are in the same record, so any of these would let whoever opens the
file test 25th-word guesses offline. Its standard sheet is the empty front page alone (no card, no receive card). A level 2
wallet with a 25th word is a `watch` record that holds no words, so its sheet is the card, on its own page and without a seal.

```json
"attachments": [
  {"wallet": 0, "name": "simplysats-sheet-Everyday-2026-12-01.pdf", "type": "application/pdf", "kind": "standard", "data": "<Base64>"},
  {"wallet": 0, "name": "simplysats-words-Everyday-2026-12-01.pdf", "type": "application/pdf", "kind": "words", "data": "<Base64>"}
]
```

| Field | Meaning |
|---|---|
| `wallet` | the index of the wallet in `wallets` the file belongs to |
| `name` | a file name ending in `.pdf`, no `/` or `\`, at most 150 characters |
| `type` | `application/pdf` |
| `kind` | `standard`: the standard sheet (empty boxes, watch-only card, receive card; no word, key or passphrase), written for every wallet; for a wallet with words and a 25th word, the empty front page alone. `words`: the opt-in sheet with the words and the account private key (for a wallet with a 25th word, the words only), written only when the user ticks it, never for a `watch` wallet |
| `data` | the PDF, standard Base64 with padding |

A `words` PDF is as secret as `words`. A reader skips an entry of a `type` or `kind` it does not know, and counts one it cannot take
(bad Base64, an index out of range, a bad name) as damaged without refusing the wallets. SimplySats checks every attachment after
writing the file (it must decode and start with `%PDF-`), lists them in Test backup file, and ignores them when restoring: they are
for printing again from a computer.

### Address book and transaction notes (format version 2)

A record gains two more optional top-level sections, `address_book` and `tx_notes`: your saved payees and the notes you put on
transactions. Neither is a secret; the age file still protects them.

**The version.** A record is written as `"version": 2` only when it carries one of these sections, so a backup with neither stays
version 1 and an older app reads it unchanged. A backup that does carry them is version 2: an app that knows only version 1 refuses
the whole file (so it cannot restore the wallets and silently drop the new data). A version 2 reader opens a version 1 file with an
empty book and no notes.

`address_book` is a list of payees, each an object:

```
"address_book": [
  {"kind": "address", "value": "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa", "label": "Alice", "note": "bubble gum"},
  {"kind": "paymail", "value": "bob@example.com", "label": "Bob"},
  {"kind": "address", "value": "1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2", "label": "Charlie", "note": "books"},
  {"kind": "paymail", "value": "dave@example.com", "label": "Dave"}
]
```

`kind` is `address` or `paymail`; `value` is the address or PayMail (1 to 120 characters); `label` is the name (up to 100); `note`
is optional (up to 500). `tx_notes` is a list of `{"txid": <64 lower-case hex>, "note": <1 to 500 characters>}`. Both are written
sorted (address book by value then label then kind, notes by txid) so the same data always writes the same bytes.

A third optional version 2 section, `frozen_coins`, carries the coins you have frozen (kept out of spends), each an object
`{"txid": <64 lower-case hex>, "vout": <integer 0 or more>}`:

```
"frozen_coins": [
  {"txid": "cccc...cccc", "vout": 0},
  {"txid": "dddd...dddd", "vout": 2}
]
```

The list is written sorted by `txid` then `vout` and de-duplicated, so the same data always writes the same bytes.

The writer writes only an entry a reader will take back, and a reader skips (and counts) one it cannot, so a bad entry never blocks
the wallet backup and nothing changes on a round trip. No field here carries a word, key or seal.

## 4. Open a file without SimplySats

```
age -d -o backup.json simplysats-backup-2026-12-01.age
```

Any age v1 implementation works. SimplySats bundles age v1.2.1 (filippo.io/age, BSD-3-Clause), built reproducibly from its
published source for Windows x86-64, Linux x86-64 and ARM64, and macOS Intel and Apple Silicon. At export, once the backup file
is checked, **Also save the decryption tool** (ticked by default) asks for a folder through the system folder picker (the same
cloud-folder warning as the backup file) and writes a `simplysats-decrypt` folder there: the five binaries, `AGE-LICENSE.txt`,
`GO-LICENSES.txt`, `HOW-TO-OPEN.txt` and `SHA256SUMS`. The app then reads every file back and compares its SHA-256 with `SHA256SUMS` (the binaries)
or with the bytes it wrote (the other files); a difference is reported plainly and everything it wrote is deleted. The same files
are in the repository (`app/src/main/assets/decrypt/`, checked against `SHA256SUMS` by a unit test);
`tools/build-age.sh` rebuilds and compares them. Step by step instructions per system are in the user guide,
[Backups](guide/backups.md#opening-the-file-on-a-computer).

Type the backup password. Then read `backup.json`: `words` are your BIP 39 words (and `has_passphrase` tells you whether a 25th
word is also needed, which is not in the file); `xpub` is the account extended public key; an attachment's base64 data,
decoded, is the PDF file it names. **The decrypted JSON holds your
words. Anyone who reads it can spend your coins. Delete it when you are done and do not leave it in a cloud folder.**

To write the PDF sheets out as files (any JSON viewer works too):

```
jq -r '.attachments[] | [.name, .data] | @tsv' backup.json | while IFS=$'\t' read -r n d; do printf %s "$d" | base64 -d > "$n"; done
```

A `words` PDF, if there is one, is as secret as the words.

## 5. Reference files

`gold/g9-backup/` holds files made by the official age library, files made by SimplySats's writer with a fixed salt, nonce
and file key, and record samples. Every build decrypts every one.
