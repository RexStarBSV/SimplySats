# SimplySats documentation

Two parts, for two kinds of reader.

Level 3 (an offline signer holds the words, the phone holds the xpub) is switched off in release builds. Its pages stay
here so it can be audited alongside its code; each one says so at the top and is marked in the lists below.

- The **user guide** is for people who keep their savings in SimplySats. It uses plain words and explains each term
  the first time it appears.
- The **technical reference** is for reviewers and developers who want to check how SimplySats works. It gives exact
  formats, constants and rules, and names the code and tests that hold them.

## Project

- [Governance roadmap](governance.md): who maintains SimplySats and how control is meant to spread

## User guide

Read these in order the first time.

1. [Installing SimplySats](guide/install.md): which file, where from, checking it, updating
   (then [Updating and migrating](guide/updating.md) when a new beta arrives)
2. [Getting started and choosing a level](guide/getting-started.md)
3. [Making a wallet](guide/making-a-wallet.md): words, dice, the 25th word, the backup check, the app lock
4. [Changing a wallet's level](guide/change-level.md): level 1 to level 2 and back, with the same words; the moves to and
   from level 3 (switched off in this release)
5. [Receiving](guide/receiving.md): your address, seals, and the limit on unused addresses
6. [Your balance](guide/balance.md): Proven, Reported, Immature, and the offline line
7. [Sending](guide/sending.md): levels 1, 2 and 3, the review, the second-source check, PayMail
8. [My coins are held](guide/held-coins.md): a payment that may have gone out, what ends the hold, when Release is safe
9. [Spend from paper (level 2)](guide/spend-from-paper.md)
10. [Pairing an offline signer (level 3)](guide/offline-signer.md) (switched off in this release)
11. [Backups](guide/backups.md): the words, the paper sheet, the encrypted backup file, the decryption tool
12. [Restore](guide/restore.md): from words, from a backup file, with an offline signer
    - [Importing a wallet from its words](guide/importing-a-wallet.md): restoring never moves coins; every case, the path, the gap
13. [Sweep a paper key](guide/sweep.md): WIF and BIP 38
14. [Import from another wallet](guide/import-from-another-wallet.md)
15. [Network and privacy](guide/network.md): offline at start, Tor, servers, your own relay bridge and server
16. [Languages](guide/languages.md)
17. [Security model](guide/security-model.md): what SimplySats defends against, and what it cannot
18. [Troubleshooting and FAQ](guide/troubleshooting.md)
19. [Reading your paper backup](guide/reading-your-paper-backup.md): every mark on the sheet, and how to spot a duplicate or a changed page
20. [Inkan Checker](guide/inkan-checker.md): compare a seal on paper or on another screen with the one the app computes

## Technical reference

- [Keys, derivation and paths](reference/keys-and-paths.md): BIP 39, `m/44'/0'/0'`, dice rules, seals, the
  SimplyCash import paths and the non-compliant derivation, WIF and BIP 38
- [Header checkpoint and ladder](reference/headers.md): what ships, the rules, how to regenerate and verify
- [Proofs and coin states](reference/proofs-and-states.md)
- [Lookups, spreading and circuits](reference/lookups-and-privacy.md): operators, the spreader, Tor circuits,
  the egress rules, the network modes
- [Gap rules](reference/gap-rules.md): receive, change, restore and import limits, exactly
- [Spending](reference/spending.md): the order of a payment, coin selection, fees, the final check, broadcast
  verdicts, PayMail, the relay bridge API
- [Backup file format](backup-format.md): age v1, the JSON record, attachments, opening it anywhere
- [Level 3 wire format](reference/signer-wire-format.md) (switched off in this release): pairing v2, the v1 payloads that
  still carry payments, and the BRC-225 animated QR
- [Storage formats](reference/storage-formats.md): the lock, the vault, the scan state
- [Gold vectors and the format ledger](reference/gold-vectors.md)
- [Reachability register](reachability-register.json): the production files nothing reachable from the app mentions, and why each is deliberately not reached. Written when `tools/reachability.py` reports one; the gate asks "who calls this?" on every `check`.
- [Device checks](reference/device-checks.md): the checks to run on real phones
- [Release signing](reference/release-signing.md): the signing inputs and the rehearsal
- [Maintaining](reference/maintaining.md): release order, reproducibility, server checks, regtest tests, known limits
- [Building, reproducibility and releases](reference/build-and-release.md): Gradle offline, the Tor library, the
  bundled decryption tool, release seals

## Words used in these documents

- **Words**, **recovery words**: the BIP 39 words that restore the wallet.
- **25th word**: an optional extra word or phrase (the BIP 39 passphrase). It makes a different wallet from the same
  words, and SimplySats never stores it.
- **xpub**: the public account key. It shows every address and payment of the wallet but cannot spend.
- **Seal**: a short code (`ik1` and 16 hex characters) and a small picture computed from public data, from the open
  Inkan seal standard (BRC-145). The same data gives the same seal on every device, so you can compare by eye.
- **Operator**: a company or person that runs one or more public servers. SimplySats counts operators, not servers.
- **Proven**: a payment whose proof the phone checked against a block header it holds.
- **A compatible offline signer**: a separate device that holds the words, never goes online, and signs payments the
  phone shows it by QR code.
