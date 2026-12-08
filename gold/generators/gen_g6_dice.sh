#!/bin/sh
# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
#
# Dice rule vectors for gold/g6-dice.json, from the rule alone, with sha256sum, openssl, xxd and awk
# (no SimplySats code, no Python):
#
#   userEntropy = SHA-256(ASCII(the digits 1 to 6 of the rolls))
#   entropy     = HMAC-SHA512(key = random bytes, message = userEntropy)[0 .. n]     n = 32 (24 words) or 16 (12 words)
#   words       = BIP 39 English from entropy (checksum = first n/4 bits of SHA-256(entropy))
#
# No usable rolls leaves the random bytes unchanged. Never run by the build.
# Usage, from the repository root:   sh gold/generators/gen_g6_dice.sh <random bytes hex> <rolls> <n bytes>
# Prints three lines: sha256 of the digits, entropy, words.
set -eu
csprng=$1
rolls=$2
n=$3
clean=$(printf '%s' "$rolls" | tr -cd '1-6')
if [ -z "$clean" ]; then
  user=none
  ent=$csprng
else
  user=$(printf '%s' "$clean" | sha256sum | cut -d' ' -f1)
  ent=$(printf '%s' "$user" | xxd -r -p | openssl dgst -sha512 -mac HMAC -macopt "hexkey:$csprng" -hex | sed 's/.*= //' | cut -c1-$((n * 2)))
fi
sum=$(printf '%s' "$ent" | xxd -r -p | sha256sum | cut -d' ' -f1)
printf '%s\n%s\n' "$user" "$ent"
awk -v ent="$ent" -v sum="$sum" -v n="$n" '
  function bits(hex,   i, c, out, v, b) {
    out = ""
    for (i = 1; i <= length(hex); i++) {
      c = substr(hex, i, 1)
      v = index("0123456789abcdef", c) - 1
      for (b = 3; b >= 0; b--) out = out (int(v / 2 ^ b) % 2)
    }
    return out
  }
  { w[NR - 1] = $1 }
  END {
    all = bits(ent) substr(bits(sum), 1, n * 8 / 32)
    line = ""
    for (i = 1; i <= length(all); i += 11) {
      idx = 0
      for (j = 0; j < 11; j++) idx = idx * 2 + substr(all, i + j, 1)
      line = line (i > 1 ? " " : "") w[idx]
    }
    print line
  }' core/src/main/resources/bip39-english.txt
