# S5: wipeable decrypted mnemonic (reveal / sign path)

**Status (0.1.0-rc3): Phase A and Phase B done.** Signing, printing, the backup file and revealing now open the stored
phrase as a `CharArray` that is zeroed when the work is done, on every exit (a wrong 25th word and an error included),
and the printed secrets are zeroed when the job ends or the app locks. Derivation is pinned byte-identical to the
`String` path (keys, addresses and a signature) across word counts and passphrases. What remains, stated rather than
hidden: words shown on screen are ordinary text while they are shown (the screen needs text), the printed page and
the backup sheet are built as text at the moment of printing, the `xprv` starts as text from the key library, and
NFKD makes one short-lived normalised copy (below).

Defense-in-depth against a device-compromise heap scrape. The decrypted mnemonic (and the
account `xprv`) currently live as immutable `String`s that cannot be zeroed and persist on the
heap until GC. This change moves them onto `CharArray`s that are wiped the moment the derivation
or the on-screen display is done, shortening the window a plaintext secret sits recoverable in
memory. It is NOT a fix for a correctness bug; the wallet is unaffected in normal use.

## Boundary (what is in scope)

Only the **decrypted mnemonic that comes out of the encrypted seed store** and the secrets derived
for one print:

    Vault.openSeed (decrypt)  ->  withWordsAndAccount (derive + 25th-word check)
                              ->  OpenedSecrets(words, xprv)  ->  PrintViewModel.held  ->  NumberedWords (UI)

Out of scope: user-TYPED words on the setup / restore / verify / re-entry screens
(`SetupViewModel`, `wordsMatch`, `VaultWallets`, `BackupSheets`). Those are a separate, already
in-memory exposure the user created by typing; folding them in would widen a fund-critical change
with no extra heap-scrape benefit for the stored seed. `ImportKeys` (one-way import) is also out.

## The hard guarantee: byte-identical derivation

The seed bytes produced for any phrase+passphrase MUST be byte-for-byte what the current
`String` path produces. The wallet's keys, addresses and signatures depend on it; a divergence
means wrong or unspendable keys. Enforced by:
- `Bip39.seed(String)` is left exactly as is (the canonical `abandon*11 about -> 5eb00bbd...`
  vector and `CodecParityTest` keep pinning it).
- `Bip39.seed(CharArray, CharArray)` and the `String` overload both funnel the SAME UTF-8 bytes
  into ONE shared private PBKDF2 core, so they cannot drift.
- A new parity test asserts `seed(chars) == seed(string)` over random phrases, non-ASCII among
  them, and the canonical vector.

## Residual (stated honestly, not hidden)

NFKD normalization has no `CharArray -> CharArray` form in the JDK / Android: `java.text.Normalizer`
returns a `String`. So one TRANSIENT normalized `String` is created inside `Bip39.seed` per
derivation. It is immediately eligible for GC and never retained, but it cannot be zeroed. This is
the one plaintext-fragment the change cannot remove; everything the caller holds across time
(the stored-seed plaintext, the words shown on screen, the xprv) becomes wipeable.

## Plan

- Phase A (core, fully testable without Android): shared PBKDF2 core; `Bip39.seed(CharArray,...)`;
  `SeedVault.openChars` / `SeedEnvelope.openChars` decoding the decrypted bytes straight to a wiped
  `CharArray`; parity + round-trip tests. The existing `String` entry points stay for compatibility.
- Phase B (thread through): `Keygen.account(CharArray,...)`; `Vault.openSeedChars` +
  `withWordsAndAccount` deriving then wiping the words; `OpenedSecrets` holding `CharArray` with a
  `wipe()`; `PrintViewModel` / `NumberedWords` wiping after the sheet closes.

This changes how the wallet's keys are derived from the stored words, so Phase B had an independent review before
release: byte-identical derivation confirmed, no read after a wipe; its four fixes are in.
