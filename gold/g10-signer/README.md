# Standard account vectors from the compatible offline signer

Produced and reproduced by the compatible offline signer (its standard account mode, wire names `cold-signer-*`, version 1).
SimplySats must reproduce every value byte for byte: `account_xpub`, `first_address`, the export made from `invite_text`
(`export.sig`, `export_canonical_body`, `export_digest_sha256`), `request_text`, `response_text`, and the key check
(`keycheck_request_text`, `keycheck_response_text`, `keycheck_pubkey`, `keycheck_signature`). Test words: `abandon` x11 + `about`,
without and with the 25th word `vector 25th word`. Public test data only: never use these keys for money.

`standard-account-v2-vectors.json`: pairing in two exchanges (invite v2 with the key-check challenge, one combined export and
key-check payload). SimplySats reproduces `payload_text` for both cases and refuses every `refusals[*].invite_text`. One refusal
case of the source file (an older invite name of the signer's other modes) is left out of this copy.
