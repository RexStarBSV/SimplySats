# Level 3 wire format, pairing version 2

Level 3 is switched off in this release. The setup choice is shown greyed out. This page documents how it works so it can be audited.

What a SimplySats phone and a compatible offline signer show each other as animated QR codes. **Pairing uses version 2**
(two camera exchanges). **Payments use version 1** (the request and the response). Both are frozen (ledger rows "level 3
wire format" and the pairing v2 row). Vectors made by the signer: `gold/g10-signer/standard-account-v2-vectors.json`
(pairing v2) and `gold/g10-signer/standard-account-vectors.json` (v1). `SignerPairingGoldTest` reproduces the v2 invite
byte for byte, reads both cases end to end into the wallet's xpub and first address (also with the frames in reverse
order), and checks the failure naming; `SignerGoldTest` does the same for the v1 values, including the phone's own
signatures (RFC 6979). Code: `core/signer/SignerWire.kt`, `core/signer/AnimatedQr.kt`, `core/signer/SignerEnrolment.kt`,
`core/vm/SignerEnrolViewModel.kt`.

The signer side for this mode is a **standard account**: the account sits at the fixed path `m/44'/0'/0'`, so the words
alone restore it. The instance key and account reference only name the entry in the signer's list; they take no part in
the keys. A standard account needs no activation: it enrols from the invite, the seals and the key check.

## Which version is used where

| Payload | Version | Used by |
|---|---|---|
| `cold-signer-invite` | 2 | pairing: phone to signer |
| `cold-signer-export-keycheck` | 2 | pairing: signer to phone. Carries the export and the key check together. |
| `cold-signer-export` (the `export` member inside the pairing code) | 1 | the v1 export body and its signature are unchanged and sit inside the v2 code |
| `cold-signer-request`, `cold-signer-response` | 1 | every payment signed by the signer |

The phone sends v2 invites only. It no longer writes the v1 invite and no longer sends or reads the v1 key check
messages (`cold-signer-keycheck-request` and `cold-signer-keycheck-response`): the key check now travels inside the v2
invite and the v2 code. The v1 export reader, the challenge text, and the v1 request and response code are all still in
use. The v1 vector file is still checked for the export, the request and the response, and for the key check values
through the check the v2 code shares.

## Transport: BRC-225 animated QR

```
frame = <prefix> "|" hex(sha256(payload)[0..8]) "|" seq "|" total "|" b64url(chunk)
```

- `<prefix>` is the standard's literal five-character wire constant (`AnimatedQr.PREFIX`).
- `seq` counts from 0; `total` is the number of frames; `chunk` is a slice of the payload bytes, **160 bytes** as the phone
  draws it (`DEFAULT_CHUNK`; the standard's default is 800, and the reader accepts any size), each chunk base64url-encoded
  on its own **with** `=` padding.
- A parser splits on `|` into at most 5 fields. The base64 must be exactly what the encoder writes for the bytes it
  decodes to: missing padding, padding in the middle, the standard alphabet and stray bits are refused.
- The collector accepts frames in any order and repeats; at most 400 frames; a frame of another payload, a repeated
  position with other bytes, or a joined payload whose hash does not fit refuses and starts over. A code that is not a
  frame of this transport is ignored. A scanned payload over 400,000 bytes is refused before it is read.
- The phone draws a 160-byte frame at up to 320 dp and keeps each frame on screen for 700 ms (`FRAME_DISPLAY_MS`, never under
  500). On the first device test 800-byte frames were never read by a phone camera off another phone's screen, 300-byte
  frames rarely, and 160-byte frames every time within seconds. The camera scan deduplicates by text for 1.5 seconds.

## Common rules

- Payloads are UTF-8 JSON. Canonical JSON (sorted keys, no spaces; characters kept as they are except `"`, `\` and
  control characters) for every payload.
- Every payload has `"v"` and `"type"`. A reader refuses a `v` other than the one expected (the JSON integer 2 for the pairing
  code, 1 for the rest; `1.0`, `1e0`, `"1"`, `true`, `01` are refused), duplicate keys, an unknown or missing member, and any
  type but the one expected at that step.
- A change to any member is a new `v`. No value of `v` is redefined.
- Public keys are 33-byte compressed points, lower-case hex. A name that is not ASCII in an export is checked in its raw
  form and, if that signature fails, in its `\uXXXX` form.

## 1. `cold-signer-invite`, v2 (phone to signer)

```json
{"account_label":"<name>","account_ref":"std-<8 hex>","instance":"<hex pubkey>","instance_name":"<name>",
 "keycheck":{"challenge":"<text>","network":"mainnet"},
 "mode":"standard","type":"cold-signer-invite","v":2}
```

`instance` is the public half of a fresh random key per attempt (the private half is dropped). `account_ref` is `std-`
and 4 random bytes in hex. The name is printable ASCII, at most 40 characters, the same in both name fields.
`keycheck.network` is `mainnet`.

The **challenge** is a v1 ownership challenge, written exactly like this (seven lines, no trailing newline):

```
BSV address ownership challenge v1
Purpose: Signer key check
Verifier: <the wallet name>
Network: mainnet
Nonce: <32 hex, 16 random bytes>
Issued: <UTC, 2026-11-13T10:00:00Z form>
Expires: <15 minutes later>
```

Changing the wallet name keeps the nonce and rewrites the `Verifier` line. **Show the invite again** makes a new nonce, so
a challenge is never shown twice. The phone does not enforce `Expires` (the signer may).

A signer's invite reader refuses an invite whose challenge has another Purpose (or the Purpose in another case or
missing), another network, an extra or missing member, a `v` that is not the integer 2, an extra address line, a window
longer than 15 minutes, or a challenge not in the normal shape: the 14 refusal invites of the vector file. The phone
only writes invites, so its test uses `SignerWire.inviteProblem`, a reader of the same rules, and checks that it refuses
all 14 and takes every invite the phone writes.

## 2. `cold-signer-export-keycheck`, v2 (signer to phone)

```json
{"export":{"body":{"account_label":"...","account_pubkey":"<hex>","account_ref":"...","device":"<hex>","instance":"<hex>",
                "mode":"standard","name":"...","type":"cold-signer-export","v":1,"xpub":"xpub..."},
            "sig":"<DER hex>"},
 "keycheck":{"challenge_sha256":"<hex>","pubkey":"<hex>","signature":"<Base64, 65 bytes>"},
 "type":"cold-signer-export-keycheck","v":2}
```

Exactly the members `v`, `type`, `export` and `keycheck`. The export is the v1 export, unchanged:

```
sig = ECDSA_DER(device identity key, SHA-256("cold-signer-export-v1" || canonical_json(body)))
```

The signer, in a fresh unlock (the 25th word typed again, if there is one), also signs the challenge of the invite as a
standard signed message with the key at `m/44'/0'/0'/0/0`.

### What the phone checks, in order

1. The code is at most 400,000 bytes, a JSON object, without duplicate keys.
2. `v` is the JSON integer 2; `type` is `cold-signer-export-keycheck`; the members are exactly the four named.
3. **The export**, as in v1: `v` 1, the type `cold-signer-export`, exactly the listed members, mode `standard`, the signature
   (strict DER, low S) under `device`, the xpub (public, depth 3, child number `0x80000000`), the xpub's key equals
   `account_pubkey`, and `instance` and `account_ref` equal the invite's.
4. **The key check**, against the challenge **the phone wrote**: exactly `challenge_sha256`, `pubkey` and `signature`;
   - `challenge_sha256` = SHA-256 of the phone's own challenge;
   - `pubkey` = the key **the phone derives** at `m/44'/0'/0'/0/0` from the export's xpub (never the key the code names
     alone);
   - `signature` is a compact signature over `SHA256d(0x18 || "Bitcoin Signed Message:\n" || varint(len) || text)`, header 31
     or 32 only (compressed), r and s in range, s in the lower half, recovering to that key and verifying.

A signed message is hashed over a prefix no transaction digest can equal, so the key check can never sign a spend. It
proves that the signer's unlock opens the same seed as the export, **before any address is shown**: a typo in the 25th
word on the signer would otherwise give the phone a wallet the signer can never sign for.

Then the user compares the **device seal** (kind `signer`, data `device`) and the **wallet seal** (kind `account`, data
`account_pubkey`) on both screens and ticks both boxes. Only then is the wallet made (an xpub and the public enrolment,
nothing else).

### What the phone says when it fails

Every fault names the part it is in (the export, the key check, or the code as a whole). Nothing is saved after any fault.

| Fault | What happens |
|---|---|
| Not the pairing code, or a fault in the top level (version, type, members) | The scan step stays, with "That is not the code expected here:" and the reason. |
| A fault in the export | The scan step stays, with "The export in the code did not check:" and the reason. |
| The key check cannot be read (an unknown, missing or invalid member) | The scan step stays, with "The key check in the code could not be read:" and the reason. |
| The key check is read and does not match (wrong challenge, wrong key, bad signature) | The key check failed step: "The two unlocks did not open the same seed. No wallet was made and nothing was saved. Check the words, and the 25th word if there is one, on the signer, then start again." |
| A frame that cannot be read, or frames of different codes, a repeated frame with other bytes, a joined code whose hash does not fit | The scan starts again, with a line for the frame fault. |
| Changing a level 3 wallet's level with the same words, and the wallet seal in the export is not this wallet's | The scan step stays: "That signer holds other words. Load this wallet's words into it and try again." |

The reasons are the lines of the app's `signer_problem_*` strings, for example "The signature on the export does not
check. It was changed, or it is not from the device it names." and "That export answers another invite."

## Worked example

From `standard-account-v2-vectors.json`, the case with no 25th word. The words are the BIP 39 test words (`abandon` 11
times, then `about`); never fund them. The fixed challenge is:

```
BSV address ownership challenge v1
Purpose: Signer key check
Verifier: My wallet
Network: mainnet
Nonce: 0123456789abcdef0123456789abcdef
Issued: 2026-11-13T10:00:00Z
Expires: 2026-11-13T10:15:00Z
```

The invite (`invite_v2_text`, the exact bytes the phone writes for these inputs):

```
{"account_label":"My wallet","account_ref":"std-1","instance":"02a64db41e2968c849c2a5615ba0d6e816734a6d3e6ea6ecd6f3acb7d59daa9102","instance_name":"My wallet","keycheck":{"challenge":"BSV address ownership challenge v1\nPurpose: Signer key check\nVerifier: My wallet\nNetwork: mainnet\nNonce: 0123456789abcdef0123456789abcdef\nIssued: 2026-11-13T10:00:00Z\nExpires: 2026-11-13T10:15:00Z","network":"mainnet"},"mode":"standard","type":"cold-signer-invite","v":2}
```

The code the signer shows (`payload_text`, case `no_25th_word`):

```
{"export":{"body":{"account_label":"My wallet","account_pubkey":"03774c910fcf07fa96886ea794f0d5caed9afe30b44b83f7e213bb92930e7df4bd","account_ref":"std-1","device":"03bded9199f133691930edaff42fc585e32846ffde67a36b6400a7914abab9f871","instance":"02a64db41e2968c849c2a5615ba0d6e816734a6d3e6ea6ecd6f3acb7d59daa9102","mode":"standard","name":"Phone","type":"cold-signer-export","v":1,"xpub":"xpub6BosfCnifzxcFwrSzQiqu2DBVTshkCXacvNsWGYJVVhhawA7d4R5WSWGFNbi8Aw6ZRc1brxMyWMzG3DSSSSoekkudhUd9yLb6qx39T9nMdj"},"sig":"30440220137533fad871b142f3cc5049a21f0068372b77b36ffb71c08641183d02461a1f022059b09ebcc93e6bdd911b90fee5c41580c4240ea53317147a0c11b7ba2de84179"},"keycheck":{"challenge_sha256":"e34da963f00d3444a6e8546b952d291cec3afeb5dbd9a5b8329628417e8279d2","pubkey":"03aaeb52dd7494c361049de67cc680e83ebcbbbdbeb13637d92cd845f70308af5e","signature":"IMOrr9u0i2qrVDiRuYuOiR4JArPYSCV9QSSekN0q5/VUXPipVkHqlgulF7Pmk1b7MO9nD4Ar8BDe03QssDKxeN8="},"type":"cold-signer-export-keycheck","v":2}
```

Reading it with the invite above gives the account xpub `xpub6BosfCnifzxcFwrSzQiqu2DBVTshkCXacvNsWGYJVVhhawA7d4R5WSWGFNbi8Aw6ZRc1brxMyWMzG3DSSSSoekkudhUd9yLb6qx39T9nMdj`, the key check key `03aaeb52dd7494c361049de67cc680e83ebcbbbdbeb13637d92cd845f70308af5e`
and the first receive address `1LqBGSKuX5yYUonjxT5qGfpUsXKYYWeabA`. The case `with_25th_word` (25th word `vector 25th word`)
gives another xpub and the first address `1CEmtf4KKkbr7pnEXWatJsRcBXx37Z2RkD`.

## 3. Key check, v1 (no longer sent)

Before pairing v2 the key check was a separate exchange: the phone showed a request (`cold-signer-keycheck-request`) and
the signer answered (`cold-signer-keycheck-response`). The phone no longer sends or reads those messages. The check itself
is unchanged and is the same code (`SignerWire.checkKeyCheck`): the same challenge text, the same hash, the same key, the
same signature rule.

## 4. `cold-signer-request`, v1 (phone to signer)

```json
{"account_label":"...","account_ref":"...","change_outputs":[{"derivation":[1,<j>],"index":<out>,"script_code":"<hex>"}],
 "device":"<account_pubkey hex>","inputs":[{"derivation":[<0|1>,<i>],"index":<in>,"script_code":"<P2PKH hex>","value":<sats>}],
 "instance":"<hex>","parents":{"<txid>":"<raw parent hex>"},"profile_id":"std-profile","tx":"<unsigned tx hex>",
 "type":"cold-signer-request","v":1}
```

- `tx` is the ordinary serialisation with empty input scripts (the inputs list carries values and script codes),
  transaction version 1.
- Every input is listed; `parents` holds exactly the spent parent transactions; the change is always claimed. So the
  signer always proves every input value and always shows a fee.
- `profile_id` is the constant `std-profile` for a standard account.

What the signer does (its side, for reference): parses the transaction itself, proves every input value and script from
the parents and refuses any mismatch, shows every output with its address seal and the fee (warning above 100,000
satoshis or 5 percent), accepts a change claim only on chain 1 paying exactly the key it derives at `[1, j]`, signs each
input with `SIGHASH_ALL | FORKID` (`0x41`), RFC 6979, low S, and refuses to sign while any radio is on.

## 5. `cold-signer-response`, v1 (signer to phone)

```json
{"profile_id":"std-profile","signatures":[{"index":<in>,"pubkey":"<leaf hex>","signature":"<DER || 41, hex>"}],
 "signer_pubkey":"<account_pubkey hex>","type":"cold-signer-response","v":1}
```

The phone requires: `profile_id` ours; `signer_pubkey` the account key; one signature for every input and no more (a
repeated or unknown index, or a different count, is refused); each under the key **the phone derives** from the xpub for
that coin (a different named key is refused); each strict DER ending in `0x41`; each valid over the BIP 143 digest of
the unsigned transaction **the phone froze**, with the script code the phone derived. Then the usual comparison with the
review and the final check. See [spending](spending.md#level-3-specifics).

## Storage

An enrolled wallet has `signer.json` v1 beside `wallet.json` (see [storage formats](storage-formats.md)). The backup
file does not carry the enrolment: a level 3 wallet restored from a backup file only watches until the signer is paired
again.
