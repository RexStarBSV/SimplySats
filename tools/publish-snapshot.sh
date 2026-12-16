#!/bin/bash
# Prepare one squashed release snapshot for the published repository. Nothing is pushed.
#   tools/publish-snapshot.sh [--orphan] [--rehearsal] <version> <path to a clone of the published repository>
# The working repository keeps the full history. The published repository gets one commit per release,
# holding exactly the tracked files of this repository at HEAD, tagged with the version (no "v" prefix).
# Files of the clone that git does not track (signing.properties, a keystore, build output) are left alone.
# The commit and the tag are made in UTC, dated at midnight UTC of the day of the source commit.
# The run refuses unless every commit already in the clone is a tagged release whose tree passes the same scans, so a stale
# clone is never built on. --orphan starts a new one-commit history on a new local branch instead (nothing is deleted or
# pushed). --rehearsal allows an empty certificate pin and marks the output as not for upload.
set -euo pipefail

orphan=0 rehearsal=0
while [ "${1:-}" = "--orphan" ] || [ "${1:-}" = "--rehearsal" ]; do
  case "$1" in --orphan) orphan=1;; --rehearsal) rehearsal=1;; esac
  shift
done
version="${1:-}"
target="${2:-}"
[ -n "$version" ] && [ -n "$target" ] || { echo "usage: $0 [--orphan] [--rehearsal] <version> <published clone>" >&2; exit 2; }
here="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$here"

[ -z "$(git status --porcelain)" ] || { echo "refused: the working tree is not clean" >&2; exit 1; }
grep -q -F "versionName = \"$version\"" app/build.gradle.kts \
  || { echo "refused: app/build.gradle.kts does not say versionName = \"$version\"" >&2; exit 1; }
case "$version" in v*) echo "refused: no v prefix" >&2; exit 1;; esac
[ -d "$target/.git" ] || { echo "refused: $target is not a git clone" >&2; exit 1; }
[ -z "$(git -C "$target" status --porcelain)" ] || { echo "refused: the published clone is not clean" >&2; exit 1; }
if [ "$orphan" -eq 0 ]; then
  branch="$(git -C "$target" symbolic-ref -q --short HEAD || true)"
  [ "$branch" = "main" ] || { echo "refused: the published clone is on '${branch:-no branch}', not main (an earlier --orphan release left it on its orphan branch: fetch the remote, then git checkout -B main origin/main, and run this again)" >&2; exit 1; }
fi
git -C "$target" rev-parse -q --verify "refs/tags/$version" >/dev/null \
  && { echo "refused: tag $version already exists in the published clone" >&2; exit 1; }

pin_values="$(git show HEAD:releases/signing-certificate.sha256.txt 2>/dev/null | grep -v -e '^[[:space:]]*#' -e '^[[:space:]]*$' || true)"
if [ -z "$pin_values" ] && [ "$rehearsal" -eq 0 ]; then
  echo "refused: releases/signing-certificate.sha256.txt holds no certificate (pin it before the snapshot, or pass --rehearsal)" >&2; exit 1
fi
if [ "$orphan" -eq 0 ] && git -C "$target" rev-parse -q --verify HEAD >/dev/null; then
  for c in $(git -C "$target" rev-list HEAD); do
    [ -n "$(git -C "$target" tag --points-at "$c")" ] \
      || { echo "refused: commit ${c:0:12} of the published clone is not a tagged release (start the clone again, or use --orphan)" >&2; exit 1; }
  done
fi

[ -n "$(git ls-files | head -n 1)" ] || { echo "refused: git ls-files gave no files" >&2; exit 1; }
# scan <git grep options>: prints the places (path:line) of each match and returns 1; a git grep error refuses the run.
# The paths searched are those in scan_paths (the whole tree unless set).
scan_paths=(.)
scan() {
  local out rc=0
  out="$(git grep -n -I "$@" HEAD -- "${scan_paths[@]}" 2>/dev/null)" || rc=$?
  [ "$rc" -le 1 ] || { echo "refused: git grep failed" >&2; exit 1; }
  [ -z "$out" ] || { printf '%s\n' "$out" | sed 's/^HEAD://' | cut -d: -f1,2 >&2; return 1; }
}

# A key store, a signing file or a binary key can never be published, whatever is written inside it: refused by file name and by
# the first bytes of the file (Java key store, PKCS12 and PEM start bytes), so a renamed one is caught too. The one test certificate is the only named exception.
key_names='(^|/)(signing\.properties|keystore\.properties)$|\.(jks|keystore|p12|pfx|bks|jceks|pem|key)$'
# Only blobs are read (a submodule entry has none). The first bytes come from `git cat-file` through head -c, which closes the pipe
# early on a large file, so that pipeline's status is ignored (a failed read leaves the bytes empty and the name check still ran).
while IFS= read -r -d '' rec; do
  meta="${rec%%$'\t'*}" f="${rec#*$'\t'}"
  case "$meta" in *" blob "*) ;; *) continue;; esac
  case "$f" in core/src/test/resources/tls/test-server.p12) continue;; esac
  if printf '%s' "$f" | grep -q -i -E -e "$key_names"; then
    echo "refused: a tracked file looks like a key or signing file: $f" >&2; exit 1
  fi
  sha="${meta##* }"
  magic="$( { git cat-file blob "$sha" 2>/dev/null | head -c 12 | od -An -tx1 | tr -d ' \n'; } || true )"
  case "$magic" in
    feedfeed*|cececece*) echo "refused: a tracked file is a Java key store: $f" >&2; exit 1;;
    3082????020103*|3081??020103*) echo "refused: a tracked file starts like a PKCS12 key store: $f" >&2; exit 1;;
    2d2d2d2d2d424547494e20*) echo "refused: a tracked file starts like a PEM block: $f" >&2; exit 1;;
  esac
done < <(git ls-tree -r -z HEAD)
scan -E -e '-----BEGIN [A-Z ]*PRIVATE KE[Y][A-Z ]*-----' || { echo "refused: the places above hold a private key" >&2; exit 1; }

# A release note or the README that still holds a fill-in marker is not ready to publish.
scan_paths=(README.md docs/release-notes)
scan -F -e '[to confirm]' -e '[fill' || { echo "refused: the places above hold a fill-in marker" >&2; exit 1; }
scan_paths=(.)

# Nothing that names a developer machine may be published, and neither may a match of the private list (a file kept outside
# the repository, one extended regular expression per line, matched without regard to case, in SIMPLYSATS_FORBIDDEN_NAMES;
# it holds the names and the process words). Only places are printed, never text.
traces='/run/medi[a]/|/hom[e]/|scratc[h]/'
scan -i -E "$traces" || { echo "refused: the places above hold a developer path" >&2; exit 1; }
names="${SIMPLYSATS_FORBIDDEN_NAMES:-}"
[ -n "$names" ] && [ -f "$names" ] || { echo "refused: set SIMPLYSATS_FORBIDDEN_NAMES to the private names file" >&2; exit 1; }
list="$(mktemp)"
trap 'rm -f "$list"' EXIT
sed -e '1s/^\xEF\xBB\xBF//' -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//' "$names" | grep -v '^$' > "$list" || true
[ -s "$list" ] || { echo "refused: the private names file is empty" >&2; exit 1; }
echo "private list: $(wc -l < "$list") entries"
# One named exception: the test that asserts BRC-225's own published vectors, which carry the standard's message type names
# verbatim. Changing them would no longer test the standard. Every other file, and every file name, is still scanned.
std_vectors=core/src/test/kotlin/io/github/rexstarbsv/simplysats/core/Brc225VectorsTest.kt
scan_paths=(. ":(exclude)$std_vectors")
scan -i -E -f "$list" || { echo "refused: the places above hold a match of the private list" >&2; exit 1; }
scan_paths=(.)
if git ls-files | grep -i -E -f "$list" > /dev/null; then
  echo "refused: a file name holds a match of the private list" >&2; exit 1
fi
if [ "$orphan" -eq 0 ] && git -C "$target" rev-parse -q --verify HEAD >/dev/null; then
  for c in $(git -C "$target" rev-list HEAD); do
    if git -C "$target" grep -q -I -i -E -e "$traces" "$c" -- . 2>/dev/null \
       || git -C "$target" grep -q -I -i -E -f "$list" "$c" -- . ":(exclude)$std_vectors" 2>/dev/null \
       || git -C "$target" ls-tree -r --name-only "$c" | grep -i -E -q -e "$traces" -f "$list"; then
      echo "refused: the tree of ancestor ${c:0:12} of the published clone holds a developer path or a match of the private list" >&2; exit 1
    fi
  done
fi

# Replace the clone's tracked files with this repository's tracked files at HEAD. Only files git tracks in the clone
# are removed, so an untracked or ignored file of the clone survives.
(cd "$target" && git ls-files -z | xargs -0 -r rm -f --)
find "$target" -mindepth 1 -type d -empty -not -path "$target/.git/*" -not -path "$target/.git" -delete
git archive HEAD | tar -x -C "$target"

export TZ=UTC
day="$(git log -1 --format=%cd --date=format-local:%Y-%m-%d HEAD)T00:00:00+0000"
export GIT_AUTHOR_DATE="$day" GIT_COMMITTER_DATE="$day"
# The environment wins over -c user.*, so the four variables are set here.
export GIT_AUTHOR_NAME=RexStarBSV GIT_AUTHOR_EMAIL=RexStarBSV@protonmail.com GIT_COMMITTER_NAME=RexStarBSV GIT_COMMITTER_EMAIL=RexStarBSV@protonmail.com
ident=(-c commit.gpgsign=false -c tag.gpgsign=false)

cd "$target"
git add -A
if [ "$orphan" -eq 0 ] && git diff --cached --quiet; then echo "refused: nothing changed since the last snapshot" >&2; exit 1; fi
want="$(git -C "$here" rev-parse 'HEAD^{tree}')"
[ "$(git write-tree)" = "$want" ] \
  || { git reset -q; git checkout -q -- . 2>/dev/null || true
       LC_ALL=C comm -z -23 <(git -C "$here" ls-files -z | LC_ALL=C sort -z) <(git ls-files -z | LC_ALL=C sort -z) | xargs -0 -r rm -f --
       find . -mindepth 1 -type d -empty -not -path "./.git/*" -not -path "./.git" -delete
       echo "refused: the snapshot is not exactly the tracked files of HEAD (an ignore rule of this tree hides a tracked file); the clone was put back as it was" >&2; exit 1; }
[ "$orphan" -eq 0 ] || git checkout -q --orphan "orphan-$version"
git "${ident[@]}" commit -q -m "SimplySats $version"
[ "$(git rev-parse 'HEAD^{tree}')" = "$want" ] || { echo "refused: the committed tree differs from HEAD of the working repository" >&2; exit 1; }
git "${ident[@]}" tag -a "$version" -m "SimplySats $version"
echo "snapshot $version committed and tagged in $target (source commit $(git -C "$here" rev-parse --short HEAD))"
if [ "$rehearsal" -eq 1 ]; then
  echo "REHEARSAL, do not upload. Undo it in the clone before a real snapshot (git tag -d, git reset --hard HEAD~1)."
  exit 0
fi
if [ "$orphan" -eq 1 ]; then
  echo "new one-commit history on branch orphan-$version; review it, then push yourself: git -C $target push --atomic origin orphan-$version:main $version"
else
  echo "review it, then push yourself: git -C $target push --atomic origin HEAD:main $version"
fi
