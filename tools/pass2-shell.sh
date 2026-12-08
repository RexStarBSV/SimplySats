#!/bin/bash
# Start the shell for release pass 2 (docs/reference/release-signing.md, step 3) from a clean environment.
# Run it from a TRUSTED COPY outside the clone (taken from the tagged commit before pass 1), and start it so that nothing reads a start-up file or looks up a program first:
#   env -i PATH=/usr/bin:/bin TERM="$TERM" /usr/bin/bash --noprofile --norc <trusted dir>/pass2-shell.sh <trust record> <clone> <Gradle zip> <old Gradle home> <new empty folder> [-- command ...]
# The trust record is the owner's file written by pass2-trust.py before pass 1. In order, this script:
#   1. refuses when the calling environment holds anything that changes what a program loads (BASH_ENV, LD_PRELOAD, GRADLE_OPTS, JAVA_*OPTIONS, ORG_GRADLE_PROJECT_*, exported functions);
#   2. refuses unless the record and this folder are owned by root and not writable by anyone else (parents included), and lie outside the clone;
#      checks itself, pass2-trust.py, the JDK folder, the NDK llvm bin and lib folders and the Gradle zip against the SHA-256 values of the record;
#   3. checks every file of the clone outside its build folders against the tagged tree of the record, and refuses any other file;
#   4. copies the zip into the new folder, checks it again, and unpacks it there; copies only caches/modules-2 of the old Gradle home;
#   5. starts `env -i` with the toolchain paths of the record, a fresh HOME, GRADLE_USER_HOME and TMPDIR, and a PATH of only the new Gradle's bin, the JDK's bin, /usr/bin and /bin.
set -euo pipefail
PATH=/usr/bin:/bin
self="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
[ "$#" -ge 5 ] || { echo "usage: $0 <trust record> <clone> <Gradle zip> <old Gradle home> <new empty folder> [-- command ...]" >&2; exit 2; }
record="$1" clone="$2" zip="$3" old="$4" fresh="$5"
shift 5
[ "${1:-}" != "--" ] || shift
for v in BASH_ENV ENV LD_PRELOAD LD_LIBRARY_PATH GRADLE_OPTS JAVA_OPTS JAVA_TOOL_OPTIONS _JAVA_OPTIONS JDK_JAVA_OPTIONS; do
  [ -z "${!v:-}" ] || { echo "refused: $v is set; start with env -i (see the header of this script)" >&2; exit 1; }
done
if [ -n "$(env | grep -E '^(ORG_GRADLE_PROJECT_|BASH_FUNC_)' | cut -d= -f1)" ] || [ -n "$(declare -F)" ]; then
  echo "refused: the environment holds ORG_GRADLE_PROJECT_* variables or exported shell functions" >&2; exit 1
fi
field() { sed -n "s/^$1=//p" "$record" | head -n 1; }
[ -f "$record" ] || { echo "refused: $record is not a file" >&2; exit 1; }
[ "$(sha256sum "${BASH_SOURCE[0]}" | cut -d' ' -f1)" = "$(field script_sha256)" ] || { echo "refused: this script is not the one the trust record names" >&2; exit 1; }
[ "$(sha256sum "$self/pass2-trust.py" | cut -d' ' -f1)" = "$(field helper_sha256)" ] || { echo "refused: pass2-trust.py is not the one the trust record names" >&2; exit 1; }
trust() { /usr/bin/python3 -I "$self/pass2-trust.py" "$@"; }
# The record and this folder must be root-owned and unwritable by anyone else, all the way up, and outside the clone. (PASS2_ANCHOR_UID exists for the tests only: it names another owner and skips the judgement of the folders above the checked ones.)
trust check-anchor --clone "$clone" ${PASS2_ANCHOR_UID:+--test-layout} --uid "${PASS2_ANCHOR_UID:-0}" "$record" "$self" "$self/pass2-trust.py" "${BASH_SOURCE[0]}"
[ -f "$zip" ] || { echo "refused: $zip is not a file" >&2; exit 1; }
trust verify --file "$record" --tools-dir "$self" --gradle-zip "$zip"
trust check-clone --file "$record" --clone "$clone"
java_home="$(field java_home)" android_home="$(field android_home)" ndk_home="$(field ndk_home)" cargo_home="$(field cargo_home)" rustup_home="$(field rustup_home)"
[ -x "$java_home/bin/java" ] && [ -d "$cargo_home" ] && [ -d "$rustup_home" ] || { echo "refused: a toolchain folder of the trust record is missing" >&2; exit 1; }
[ -d "$old/caches/modules-2" ] || { echo "refused: $old holds no caches/modules-2" >&2; exit 1; }
want="$(sed -n 's/^distributionSha256Sum=//p' "$clone/gradle/wrapper/gradle-wrapper.properties")"
[ -n "$want" ] && [ "$(sha256sum "$zip" | cut -d' ' -f1)" = "$want" ] || { echo "refused: the Gradle zip is not the pinned distribution (distributionSha256Sum)" >&2; exit 1; }
fresh_abs="$(realpath -m "$fresh")"
case "$fresh_abs/" in "$(realpath "$old")/"*|"$(realpath "$clone")/"*) echo "refused: the new folder lies inside the old Gradle home or the clone" >&2; exit 1;; esac
if [ -e "$fresh_abs" ]; then
  [ -d "$fresh_abs" ] && [ -z "$(ls -A "$fresh_abs")" ] || { echo "refused: $fresh is not an empty folder" >&2; exit 1; }
fi
fresh="$fresh_abs"
mkdir -p "$fresh/home" "$fresh/tmp" "$fresh/gradle-home/caches" "$fresh/dist"
cp -- "$zip" "$fresh/gradle.zip"
[ "$(sha256sum "$fresh/gradle.zip" | cut -d' ' -f1)" = "$want" ] || { echo "refused: the copied Gradle zip differs" >&2; exit 1; }
unzip -q "$fresh/gradle.zip" -d "$fresh/dist"
# The project's checksum cache is dropped: it maps file names, sizes and times to hashes and could carry a planted entry into pass 2.
rm -rf -- "$clone"/.gradle/*/checksums "$clone"/.gradle/*/signature-verification
cp -r "$old/caches/modules-2" "$fresh/gradle-home/caches/modules-2"
gradle_bin="$(echo "$fresh"/dist/gradle-*/bin)"
[ -x "$gradle_bin/gradle" ] || { echo "refused: the Gradle zip holds no bin/gradle" >&2; exit 1; }
allow=(HOME="$fresh/home" TMPDIR="$fresh/tmp" GRADLE_USER_HOME="$fresh/gradle-home" PATH="$gradle_bin:$java_home/bin:/usr/bin:/bin"
       JAVA_HOME="$java_home" ANDROID_HOME="$android_home" ANDROID_SDK_ROOT="$android_home" ANDROID_NDK_HOME="$ndk_home" ANDROID_NDK_ROOT="$ndk_home"
       CARGO_HOME="$cargo_home" RUSTUP_HOME="$rustup_home")
for v in TERM LANG LC_ALL TZ; do
  [ -z "${!v:-}" ] || allow+=("$v=${!v}")
done
if [ "$#" -gt 0 ]; then exec /usr/bin/env -i "${allow[@]}" "$@"; fi
echo "pass 2 shell: HOME=$fresh/home GRADLE_USER_HOME=$fresh/gradle-home (Gradle: $gradle_bin)" >&2
exec /usr/bin/env -i "${allow[@]}" /usr/bin/bash --noprofile --norc -i
