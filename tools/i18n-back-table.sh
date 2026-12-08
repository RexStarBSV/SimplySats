#!/bin/sh
# Writes docs/i18n/back-translations-<lang>.md from the back-translations of one language.
# Usage: tools/i18n-back-table.sh <lang> <language name> <back.tsv> <exceptions.tsv>
#   back.tsv        key TAB back-translation      (written from the translated text alone)
#   exceptions.tsv  key TAB verdict TAB note      (a key that is not listed has the verdict "match"; start with one "-" line)
set -e
lang=$1
name=$2
back=$3
exc=$4
table=$(mktemp)
awk -f tools/i18n-table.awk app/src/main/res/values/strings.xml "$exc" "$back" > "$table"
n=$(awk 'END{print NR}' "$table")
{
  printf '# Back-translations: %s\n\n' "$name"
  printf 'The %s security texts of the list in `security-keys.txt` (every string that warns about money, words, keys, the 25th word, cold levels, backups, sweeps, the network or erasing), translated back into English in a separate pass and compared with the English source. The back-translation was written from the %s text alone, before the English was looked at again. Verdicts: **match** (same meaning), **minor** (different wording, same meaning), **corrected** (the %s text was wrong or unclear and was changed; the note says how).\n\n' "$n" "$name" "$name"
  printf 'The drafts and the back-translations were made by the same process, so this pass catches slips, not misjudgements, and is not an independent review. The review by native readers follows.\n\n'
  printf '| Key | English | Back-translation | Verdict |\n|---|---|---|---|\n'
  cat "$table"
} > "docs/i18n/back-translations-$lang.md"
rm -f "$table"
