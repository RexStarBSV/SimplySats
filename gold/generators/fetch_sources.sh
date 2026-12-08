#!/bin/sh
# MIT License. Copyright (c) 2026 RexStarBSV.
# Fetch the public inputs the generators read into an EMPTY directory given as $1.
# Read-only downloads; nothing fetched is ever run. Compare the sha256 values with the
# vector file headers (sha256_of_fetched_bytes). Files on a master branch can move on;
# the headers name the commit each was pinned to.
set -eu
d="$1"
mkdir -p "$d/bsv027" "$d/bitcore"
get() { curl -sSfL --max-time 60 -o "$d/$1" "$2"; }
get bip-0032.mediawiki      https://raw.githubusercontent.com/bitcoin/bips/master/bip-0032.mediawiki
get bip-0038.mediawiki      https://raw.githubusercontent.com/bitcoin/bips/master/bip-0038.mediawiki
get bip-0039.mediawiki      https://raw.githubusercontent.com/bitcoin/bips/master/bip-0039.mediawiki
get bip-0044.mediawiki      https://raw.githubusercontent.com/bitcoin/bips/master/bip-0044.mediawiki
get bip39-english.txt       https://raw.githubusercontent.com/bitcoin/bips/master/bip-0039/english.txt
get trezor-vectors.json     https://raw.githubusercontent.com/trezor/python-mnemonic/master/vectors.json
get trezor-LICENSE          https://raw.githubusercontent.com/trezor/python-mnemonic/master/LICENSE
get jp-test_JP_BIP39.json   https://raw.githubusercontent.com/bip32JP/bip32JP.github.io/master/test_JP_BIP39.json
get jp-LICENSE              https://raw.githubusercontent.com/bip32JP/bip32JP.github.io/master/LICENSE
get core-key_io_valid.json  https://raw.githubusercontent.com/bitcoin/bitcoin/master/src/test/data/key_io_valid.json
get core-COPYING            https://raw.githubusercontent.com/bitcoin/bitcoin/master/COPYING
get bsv027/lib_hdprivatekey.js         https://unpkg.com/bsv@0.27.0/lib/hdprivatekey.js
get bsv027/lib_mnemonic_mnemonic.js    https://unpkg.com/bsv@0.27.0/lib/mnemonic/mnemonic.js
get bsv027/test_hdkeys.js              https://unpkg.com/bsv@0.27.0/test/hdkeys.js
get bsv027/LICENSE                     https://unpkg.com/bsv@0.27.0/LICENSE
get bitcore/0.13.19-lib_hdprivatekey.js https://unpkg.com/bitcore-lib@0.13.19/lib/hdprivatekey.js
get bitcore/0.13.19-lib_privatekey.js   https://unpkg.com/bitcore-lib@0.13.19/lib/privatekey.js
get bitcore/0.14.0-test_hdkeys.js       https://unpkg.com/bitcore-lib@0.14.0/test/hdkeys.js
get bitcore/8.25.10-test_hdkeys.js      https://unpkg.com/bitcore-lib@8.25.10/test/hdkeys.js
get bitcore/0.14.0-LICENSE              https://unpkg.com/bitcore-lib@0.14.0/LICENSE
sha256sum "$d"/*.* "$d"/*/*
