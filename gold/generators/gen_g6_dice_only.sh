#!/bin/sh
# Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.
#
# Dice-only vectors for gold/g6-dice-only.json, from the rule alone, with sha256sum, xxd, cut and awk
# (no SimplySats code, no Python, no random source):
#
#   entropy = first n bytes of SHA-256(ASCII(the digits of the rolls))     n = 32 (24 words) or 16 (12 words)
#   words   = BIP 39 English from entropy (checksum = first n/4 bits of SHA-256(entropy))
#   rolls needed: at least 99 for 24 words, 50 for 12
#
# Never run by the build. From the repository root:   sh gold/generators/gen_g6_dice_only.sh > gold/g6-dice-only.json
set -eu

WORDLIST=core/src/main/resources/bip39-english.txt

words_of() {
  awk -v ent="$1" -v sum="$2" -v n="$3" '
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
    }' "$WORDLIST"
}

# a roll string of $1 digits: the pattern 1..6 repeated from digit $2
rolls_of() {
  awk -v len="$1" -v start="$2" 'BEGIN { s = ""; for (i = 0; i < len; i++) s = s (((i + start) % 6) + 1); printf "%s", s }'
}

vector() {
  name=$1; rolls=$2; n=$3
  digest=$(printf '%s' "$rolls" | sha256sum | cut -d' ' -f1)
  ent=$(printf '%s' "$digest" | cut -c1-$((n * 2)))
  sum=$(printf '%s' "$ent" | xxd -r -p | sha256sum | cut -d' ' -f1)
  words=$(words_of "$ent" "$sum" "$n")
  count=$(printf '%s' "$rolls" | wc -c | tr -d ' ')
  printf '  {\n   "name": "%s",\n   "word_count": %s,\n   "roll_count": %s,\n   "rolls": "%s",\n   "sha256_of_digits": "%s",\n   "entropy": "%s",\n   "words": "%s"\n  }' \
    "$name" $((n / 4 * 3)) "$count" "$rolls" "$digest" "$ent" "$words"
}

refusal() {
  printf '  {\n   "name": "%s",\n   "word_count": %s,\n   "roll_count": %s,\n   "rolls": "%s"\n  }' "$1" "$2" "$(printf '%s' "$3" | wc -c | tr -d ' ')" "$3"
}

cat <<'EOF'
{
 "header": {
  "set": "G6 dice-only rule",
  "source": "own, MIT",
  "rule": "entropy = first n bytes of SHA-256(ASCII(the roll digits 1-6, typed one after another)); n = 32 for 24 words, 16 for 12 words; nothing else is mixed in; at least 99 rolls for 24 words and 50 for 12",
  "produced": "gold/generators/gen_g6_dice_only.sh (sha256sum, xxd, cut, awk; no SimplySats code, no random source). The word mapping is the one of gen_g6_dice.sh, checked there on the BIP 39 vectors.",
  "cross_check": "SimplySats DiceOnly.words reproduces every word list byte for byte (DiceOnlyTest); the digest of the six-digit text 111111 is bcb15f821479b4d5772bd0ca866c00ad5f926e3580720659cc80d39c9d09802a (sha256sum)",
  "date": "2026-12-01"
 },
 "vectors": [
EOF
vector "DO1 24 words, exactly 99 rolls" "$(rolls_of 99 0)" 32
printf ',\n'
vector "DO2 24 words, 100 sixes" "$(rolls_of 100 5 | tr '1-5' '6')" 32
printf ',\n'
vector "DO3 24 words, 150 rolls" "$(rolls_of 150 2)" 32
printf ',\n'
vector "DO4 12 words, exactly 50 rolls" "$(rolls_of 50 0)" 16
printf ',\n'
vector "DO5 12 words, 99 rolls" "$(rolls_of 99 3)" 16
printf ',\n'
vector "DO6 12 words, 50 ones" "$(rolls_of 50 0 | tr '2-6' '1')" 16
cat <<'EOF'

 ],
 "refused": [
EOF
refusal "R1 24 words, 98 rolls" 24 "$(rolls_of 98 0)"
printf ',\n'
refusal "R2 24 words, 50 rolls" 24 "$(rolls_of 50 0)"
printf ',\n'
refusal "R3 12 words, 49 rolls" 12 "$(rolls_of 49 0)"
printf ',\n'
refusal "R4 12 words, no rolls" 12 ""
cat <<'EOF'

 ]
}
EOF
