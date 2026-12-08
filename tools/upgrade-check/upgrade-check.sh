#!/usr/bin/env bash
# Update check for a test phone: with build A installed and a prepared test wallet in it, install build B over it with
# `adb install -r` and check that the wallet, lock and history are still there. Also checks that a downgrade and an install
# signed with another key are refused.
#
# It never uninstalls anything, never clears data, never touches a package other than the one named below, and never takes a
# screenshot. It reads only: the radio settings, this package's record (version, signer), this package's own windows (the
# screen text of nodes whose package is ours, searched for fixed words, never saved), and this package's own crash lines.
#
# Radios: the phone stays in airplane mode with Wi-Fi, Bluetooth and location off for the whole run; the script refuses to start
# otherwise and checks again at the end. The checks below need no network, because they look for words that show offline (the
# unlock screen, the wallet name, History) and the person running the check compares the balance by eye. The balance is already proven when the
# phone is prepared. Preparing the wallet is the only step that needs a network (funding a test wallet and one scan to
# prove it). Do that BEFORE this script, in a brief network window that the person running the check has explicitly allowed, on a test network or
# regtest, or restore a prepared test wallet from its words offline and let a regtest node through `adb reverse` supply the scan
# with radios still off. Nothing in this script turns a radio on or asks you to.
#
# usage: upgrade-check.sh -s SERIAL -b B.apk -w WALLETNAME [-k OTHERKEY.apk] [-a A.apk] [-o OUTDIR]
#   -b B.apk     the update: same throwaway key as the installed build, higher versionCode
#   -w NAME      the name of the prepared test wallet, as shown in the app
#   -a A.apk     the build that is installed (used only for the downgrade check; not installed by this script)
#   -k C.apk     optional: same package, a higher versionCode, signed with another key
set -u
PKG=io.github.rexstarbsv.simplysats
OURS=io.github.rexstarbsv.simplysats
SERIAL=; A=; B=; K=; W=; OUT=./upgrade-check-out
while getopts "s:a:b:k:w:o:" o; do
  case $o in s) SERIAL=$OPTARG;; a) A=$OPTARG;; b) B=$OPTARG;; k) K=$OPTARG;; w) W=$OPTARG;; o) OUT=$OPTARG;; *) exit 2;; esac
done
[ "$PKG" = "$OURS" ] || { echo "refused: this script works on $OURS only"; exit 2; }
[ -n "$SERIAL" ] && [ -f "$B" ] && [ -n "$W" ] || { sed -n 2,26p "$0"; exit 2; }
for f in "$A" "$B" "$K"; do [ -z "$f" ] || [ -f "$f" ] || { echo "no such file: $f"; exit 2; }; done
adb() { command adb -s "$SERIAL" "$@"; }
[ "$(adb get-state 2>/dev/null | tr -d '\r')" = "device" ] || { echo "refused: the phone $SERIAL is not connected and authorised"; exit 2; }

mkdir -p "$OUT"; REPORT="$OUT/report.txt"; : > "$REPORT"
FAILS=0
say() { echo "$*" | tee -a "$REPORT"; }
ok() { say "PASS  $*"; }
bad() { say "FAIL  $*"; FAILS=$((FAILS+1)); }
pause() { echo; echo ">> $*"; read -r -p ">> press Enter when done " _; }

# the owner types the phone's model before anything else is run
MODEL=$(adb shell getprop ro.product.model | tr -d '\r')
echo "This phone reports its model as: $MODEL"
read -r -p "Type the model name exactly to confirm this is the TEST phone (nothing else is run until then): " typed
[ "$typed" = "$MODEL" ] && [ -n "$MODEL" ] || { echo "refused: the model name did not match"; exit 2; }

radios_off() {
  say "radio audit:"
  local air wifi bt loc
  air=$(adb shell settings get global airplane_mode_on | tr -d '\r')
  wifi=$(adb shell settings get global wifi_on | tr -d '\r')
  bt=$(adb shell settings get global bluetooth_on | tr -d '\r')
  loc=$(adb shell settings get secure location_mode | tr -d '\r')
  say "  airplane_mode_on=$air wifi_on=$wifi bluetooth_on=$bt location_mode=$loc"
  [ "$air" = "1" ] && [ "$wifi" != "1" ] && [ "$bt" != "1" ] && [ "$loc" = "0" ]
}
radios_off || { say "refused: airplane mode must be on, Wi-Fi, Bluetooth and location off"; exit 2; }
read -r -p "NFC is off on the phone (type yes): " nfc
[ "$nfc" = "yes" ] || { echo "refused: switch NFC off first"; exit 2; }

installed=$(adb shell pm list packages "$PKG" | tr -d '\r' | grep -c "^package:$PKG\$")
[ "$installed" = "1" ] || { say "refused: $PKG is not installed. Prepare the phone first (build A, a test wallet, proven)."; exit 2; }
version_code() { adb shell dumpsys package "$PKG" | tr -d '\r' | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | head -1; }
version_line() { adb shell dumpsys package "$PKG" | tr -d '\r' | grep -E "^\s*(versionCode|versionName)=" | head -2 | tr '\n' ' '; }
signer_line() { adb shell dumpsys package "$PKG" | tr -d '\r' | grep -E "signatures=|signer" | head -3 | tr '\n' ' '; }
CODE_A=$(version_code); say "installed before the update: $(version_line)"; say "signer: $(signer_line)"

# only our own windows: the focus must be our package, and only nodes of our package are kept; the dump goes to the shell's own
# folder, is never saved on the computer, and is deleted at once
screen() {
  if ! adb shell dumpsys window | tr -d '\r' | grep -E "mCurrentFocus" | grep -q "$PKG"; then echo "__NOT_OURS__"; return; fi
  adb shell uiautomator dump /data/local/tmp/ss-ui.xml >/dev/null 2>&1
  adb exec-out cat /data/local/tmp/ss-ui.xml 2>/dev/null | tr '>' '\n' | grep "package=\"$PKG\"" | sed -n 's/.*[[:space:]]text="\([^"]*\)".*/\1/p'
  adb shell rm -f /data/local/tmp/ss-ui.xml
}
want() {  # want "label" "fixed word" ...
  local label=$1; shift; local text; text=$(screen)
  [ "$text" = "__NOT_OURS__" ] && { bad "$label: SimplySats is not the window in front, nothing read"; return; }
  for w in "$@"; do
    if printf '%s\n' "$text" | grep -qiF -- "$w"; then ok "$label shows \"$w\""; else bad "$label does not show \"$w\""; fi
  done
}
unwant() {  # unwant "label" "word" ...: none of these may show
  local label=$1; shift; local text; text=$(screen)
  [ "$text" = "__NOT_OURS__" ] && { bad "$label: SimplySats is not the window in front, nothing read"; return; }
  for w in "$@"; do
    if printf '%s\n' "$text" | grep -qiF -- "$w"; then bad "$label shows \"$w\""; else ok "$label does not show \"$w\""; fi
  done
}
crashes() {  # our own crash lines only
  local n; n=$(adb logcat -d -b crash 2>/dev/null | grep -c "$PKG")
  if [ "${n:-0}" -eq 0 ]; then ok "no crash line for $PKG"; else bad "$n crash lines name $PKG"; fi
}
launch() { adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 4; }

say "== 1. before the update"
pause "On the phone, in the installed build: unlock the prepared wallet \"$W\", note its proven balance and its History rows, then enter a WRONG PIN twice (note that the wrong-try counter started), unlock with the right PIN, then close the app."
launch
want "before the update" "Unlock"

say "== 2. install B over it (adb install -r)"
adb install -r "$B" 2>&1 | tee -a "$REPORT" | grep -q Success && ok "B installed over the old build" || bad "B did not install over the old build"
CODE_B=$(version_code); say "after: $(version_line)"; say "signer: $(signer_line)"
if [ -n "$CODE_A" ] && [ -n "$CODE_B" ] && [ "$CODE_B" -gt "$CODE_A" ]; then ok "versionCode went up ($CODE_A to $CODE_B)"; else bad "versionCode did not go up ($CODE_A to $CODE_B)"; fi
launch
want "B first screen" "Unlock"
unwant "B first screen" "damaged" "newer version" "were reset"
crashes

pause "In B: unlock with the PIN (a wrong PIN counts on from the two you made, it does not start again at zero). Compare by eye: the wallet name, the proven balance, the History rows, More > Network choices and the language. Leave B unlocked on Home."
want "B Home" "$W"
want "B Home" "History"
unwant "B Home" "damaged" "newer version" "were reset"
pause "In B: More > Backup wallet: make a NEW backup and check it. Restore the backup made in the old build on another test phone (Setup > Restore from backup file): the same wallet name and seal must come back."

say "== 3. downgrade refused"
if [ -n "$A" ]; then
  OUTD=$(adb install -r "$A" 2>&1); say "$OUTD"
  echo "$OUTD" | grep -q INSTALL_FAILED_VERSION_DOWNGRADE && ok "downgrade refused (INSTALL_FAILED_VERSION_DOWNGRADE)" || bad "downgrade was not refused as a downgrade"
  [ "$(version_code)" = "$CODE_B" ] && ok "still at B after the refusal" || bad "version changed after a refused downgrade"
else say "SKIP  no -a file given"; fi

if [ -n "$K" ]; then
  say "== 4. install over a differently signed build"
  OUTK=$(adb install -r "$K" 2>&1); say "$OUTK"
  echo "$OUTK" | grep -q "INSTALL_FAILED_UPDATE_INCOMPATIBLE\|signatures do not match" && ok "other signature refused (INSTALL_FAILED_UPDATE_INCOMPATIBLE)" || bad "other signature was not refused as incompatible"
  [ "$(version_code)" = "$CODE_B" ] && ok "still at B after the refusal" || bad "version changed after the refused install"
  say "If Android refuses an update on a phone that matters, do NOT uninstall: it erases every wallet."
fi

say "== 5. after everything"
launch
want "final" "Unlock"
crashes
radios_off && ok "radios still off" || bad "a radio is on at the end"
say "failures: $FAILS"
exit $((FAILS>0))
