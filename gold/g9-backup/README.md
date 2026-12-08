# G9 backup file (format "backup file v1")

Frozen fixtures for the encrypted backup file: an age file (age-encryption.org/v1, one scrypt recipient) holding a UTF-8 JSON
record (`docs/backup-format.md`). Every build decrypts every file here (`BackupGoldTest`). All wallets are public test words: never fund them.

| Folder | What | Made by |
|---|---|---|
| `age-reference/` | 7 files made with the official age library (filippo.io/age v1.2.1), logN 10 and 18, plain files beside them. Its own README has the passphrases. | the official library |
| `writer/` | 8 files made by SimplySats's own writer with a fixed salt, file key and nonce, each with its passphrase and its plain file (`w5` has its plain file in `age-reference/`). `writer.json` lists them (passphrase, work factor, salt, file key, nonce). | `gradle :core:writeG9Gold` |
| `format/` | 7 JSON record samples: words, a wallet with a 25th word (no seal code), watch, all kinds in one file, one with PDF attachments (`f5`), a wallet with a 25th word with its sheets (`f6`: the empty front page only, no xpub, address, QR code or seal), and level 2 watch records with the optional word shape (`f7`: `word_count` and `has_passphrase`, the count and the boolean, never the 25th word; a level 3 record beside them has neither). | `gradle :core:writeG9Gold` |

Open any file without SimplySats: `age -d -o out.json writer/w1-words-n10.age`, type the passphrase from `writer/writer.json`.
Passphrases are Unicode NFC, UTF-8. `w4-all-n18.age` uses the real work factor (logN 18, 256 MiB of memory). `w5-200k-n10.age` holds
`age-reference/plain-200k.bin` (several 64 KiB chunks).

`SHA256SUMS` lists every file except itself. Its hash is in `gold/FORMAT-LEDGER.md`. A change needs a dated ledger entry.
