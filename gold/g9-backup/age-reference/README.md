# age reference files

Made 2026-12-01 with the official age library (filippo.io/age v1.2.1, Go 1.27.4), using its scrypt
recipient: `age.NewScryptRecipient(passphrase)` with `SetWorkFactor(logN)`, then `age.Encrypt`.
They are an independent check of SimplySats's own age reader.

| File | Passphrase | logN | Plain file |
|---|---|---|---|
| a1-empty-n10.age | `correct horse battery staple` | 10 | plain-empty.bin (0 bytes) |
| a2-small-n10.age | `correct horse battery staple` | 10 | plain-small.txt |
| a3-64k-exact-n10.age | `correct horse battery staple` | 10 | plain-64k.bin (65536 bytes, one full chunk) |
| a4-64k-plus1-n10.age | `correct horse battery staple` | 10 | plain-64k1.bin (65537 bytes) |
| a5-200k-n10.age | `correct horse battery staple` | 10 | plain-200k.bin (200000 bytes) |
| a6-small-n18.age | `correct horse battery staple` | 18 | plain-small.txt |
| a7-unicode-pass-n10.age | `pässwörd ÄÖÜ 錠` (UTF-8, NFC) | 10 | plain-small.txt |

The plain .bin files are byte patterns (byte i = (i*7+3), (i*11+5) or (i*13+1) mod 256), not secrets.
`SHA256SUMS` lists every file. A wrong passphrase must be refused.
