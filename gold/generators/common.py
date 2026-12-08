# MIT License. Copyright (c) 2026 RexStarBSV.
"""Shared helpers for the gold vector generators: file output with a header block,
source records, and the bitcoinx side of every cross-check."""
import hashlib
import json
import os

import bitcoinx
from bitcoinx import BIP32PrivateKey, BIP39Mnemonic, Bitcoin, PrivateKey

DATE = '2026-12-01'
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.dirname(HERE)

# Every outside source, pinned. sha256 is of the bytes fetched on DATE.
SOURCES = {
    'bip32': {
        'title': 'BIP 32, Hierarchical Deterministic Wallets, section Test Vectors',
        'url': 'https://raw.githubusercontent.com/bitcoin/bips/master/bip-0032.mediawiki',
        'pinned_commit': 'bitcoin/bips c0644a054fd1568ecbfc9c2b656ad5200b16ff74 (last change to the file, 2026-03-05)',
        'licence': 'BSD-2-Clause (the BIP says: "This BIP is licensed under the 2-clause BSD license."). Fits an MIT repo; keep this notice with the copied vectors.',
        'file': 'bip-0032.mediawiki',
    },
    'bip38': {
        'title': 'BIP 38, Passphrase-protected private key, section Test vectors',
        'url': 'https://raw.githubusercontent.com/bitcoin/bips/master/bip-0038.mediawiki',
        'pinned_commit': 'bitcoin/bips 885c7062cd5142b2aa6ed0ab29108cd90612bc5c (2026-05-20)',
        'licence': 'Public domain (the BIP says: "This proposal is hereby placed in the public domain."). Fits an MIT repo.',
        'file': 'bip-0038.mediawiki',
    },
    'bip39': {
        'title': 'BIP 39, Mnemonic code for generating deterministic keys (algorithm text)',
        'url': 'https://raw.githubusercontent.com/bitcoin/bips/master/bip-0039.mediawiki',
        'pinned_commit': 'bitcoin/bips 0d1b892ddb21c22def4af4541bfed7a2a3480e4a (2026-07-24)',
        'licence': 'MIT (the BIP says: "This BIP falls under the MIT License.").',
        'file': 'bip-0039.mediawiki',
    },
    'bip39_english': {
        'title': 'BIP 39 English word list',
        'url': 'https://raw.githubusercontent.com/bitcoin/bips/master/bip-0039/english.txt',
        'pinned_commit': 'bitcoin/bips ce1862ac6bcffa1dd20aad858380e51e66e949ea (2014-02-07)',
        'licence': 'Published beside BIP 39, whose text is MIT; the list file carries no notice of its own.',
        'file': 'bip39-english.txt',
    },
    'bip44': {
        'title': 'BIP 44, Multi-Account Hierarchy for Deterministic Wallets (path layout only, nothing copied)',
        'url': 'https://raw.githubusercontent.com/bitcoin/bips/master/bip-0044.mediawiki',
        'pinned_commit': 'bitcoin/bips 53dac1ba297a2e452f38f677f1041858eeaa90fb (2026-02-27)',
        'licence': 'No licence statement in the BIP. Nothing from it is copied; only the path layout m/purpose\'/coin\'/account\'/chain/index is used.',
        'file': 'bip-0044.mediawiki',
    },
    'trezor': {
        'title': 'python-mnemonic vectors.json (BIP 39 reference vectors), English entries, passphrase "TREZOR"',
        'url': 'https://raw.githubusercontent.com/trezor/python-mnemonic/master/vectors.json',
        'pinned_commit': 'trezor/python-mnemonic b57a5ad77a981e743f4167ab2f7927a55c1e82a8 (2024-08-27)',
        'licence': 'MIT, Copyright (c) 2013-2016 Pavol Rusnak (https://raw.githubusercontent.com/trezor/python-mnemonic/master/LICENSE). Fits an MIT repo; keep the notice.',
        'file': 'trezor-vectors.json',
    },
    'jp': {
        'title': 'bip32JP test_JP_BIP39.json (Japanese BIP 39 vectors with a non-ASCII passphrase)',
        'url': 'https://raw.githubusercontent.com/bip32JP/bip32JP.github.io/master/test_JP_BIP39.json',
        'pinned_commit': 'bip32JP/bip32JP.github.io 360c05a6439e5c461bbe5e84c7567ec38eb4ac5f (2017-08-20)',
        'licence': 'Public domain (repository LICENSE: "This work is public domain."). Fits an MIT repo.',
        'file': 'jp-test_JP_BIP39.json',
    },
    'core_key_io': {
        'title': 'Bitcoin Core src/test/data/key_io_valid.json, mainnet private key (WIF) entries',
        'url': 'https://raw.githubusercontent.com/bitcoin/bitcoin/master/src/test/data/key_io_valid.json',
        'pinned_commit': 'bitcoin/bitcoin 7c200ece80575d399a552f5757c07ac2c8c7ec6c (2025-03-26)',
        'licence': 'MIT, Copyright (c) 2009-2026 The Bitcoin Core developers (COPYING). Fits an MIT repo; keep the notice.',
        'file': 'core-key_io_valid.json',
    },
    'bsv027': {
        'title': 'bsv 0.27.0 npm package: lib/hdprivatekey.js (deriveNonCompliantChild) and test/hdkeys.js',
        'url': 'https://unpkg.com/bsv@0.27.0/lib/hdprivatekey.js ; https://unpkg.com/bsv@0.27.0/test/hdkeys.js',
        'pinned_commit': 'npm bsv@0.27.0 (the exact version in the upstream wallet package.json)',
        'licence': 'MIT, Copyright (c) 2018-2019 Yours Inc. and Copyright (c) 2013-2017 BitPay, Inc. (package LICENSE). Fits an MIT repo; keep the notices.',
        'file': 'bsv027/test_hdkeys.js',
    },
    'bitcore': {
        'title': 'bitcore-lib (the original library): 0.13.19 lib/hdprivatekey.js (the old derive), 0.14.0 and 8.25.10 test/hdkeys.js (the published non-compliant vector)',
        'url': 'https://unpkg.com/bitcore-lib@0.13.19/lib/hdprivatekey.js ; https://unpkg.com/bitcore-lib@0.13.19/lib/privatekey.js ; https://unpkg.com/bitcore-lib@0.14.0/test/hdkeys.js ; https://unpkg.com/bitcore-lib@8.25.10/test/hdkeys.js',
        'pinned_commit': 'npm bitcore-lib@0.13.19, @0.14.0, @8.25.10',
        'licence': 'MIT, Copyright (c) 2013-2017 BitPay, Inc. (package LICENSE). Fits an MIT repo; keep the notice.',
        'file': 'bitcore/0.14.0-test_hdkeys.js',
    },
    'upstream': {
        'title': 'Upstream wallet source (read only, never run): src/providers/wallet/wallet.ts (parseRecoveryString, makeRecoveryString, getHDPrivateKeyFromRecoveryString, formatMnemonic, autocorrectMnemonic, r_pathIsValid, r_recover, the pre-0.0.80 migration) and package.json (bsv 0.27.0)',
        'url': 'local copy of the upstream MIT repository',
        'pinned_commit': 'local tree as downloaded for the spec',
        'licence': 'MIT, Copyright (c) 2018 Simply Cash Limited. Only behaviour is described; no code is copied.',
        'file': None,
    },
}


def src_record(key, src_dir=None):
    rec = {k: v for k, v in SOURCES[key].items() if k != 'file'}
    f = SOURCES[key]['file']
    if f and src_dir:
        p = os.path.join(src_dir, f)
        if os.path.exists(p):
            rec['sha256_of_fetched_bytes'] = hashlib.sha256(open(p, 'rb').read()).hexdigest()
    return rec


def write_set(name, header, body):
    header = dict(header)
    header.setdefault('date', DATE)
    doc = {'header': header}
    doc.update(body)
    path = os.path.join(OUT, name)
    with open(path, 'w', encoding='utf-8') as f:
        json.dump(doc, f, ensure_ascii=False, indent=1)
        f.write('\n')
    print('wrote', path)
    return path


# ---------------------------------------------------------------- bitcoinx side
def bx_seed(mnemonic, passphrase):
    return BIP39Mnemonic.to_seed(mnemonic, passphrase)


def bx_master(seed):
    return BIP32PrivateKey.from_seed(seed, Bitcoin)


def bx_path(node, path):
    for step in path.split('/')[1:]:
        h = step.endswith("'")
        i = int(step[:-1] if h else step) + (0x80000000 if h else 0)
        node = node.child(i)
    return node


def bx_child_noncompliant(node, i):
    """Non-compliant hardened child built from bitcoinx key objects: the HMAC message uses the
    parent private key with its leading zero bytes dropped; the tweak and the public key are
    bitcoinx's own."""
    import hmac
    if i < 0x80000000:
        return node.child(i)
    kb = node.to_bytes().lstrip(b'\x00')
    I = hmac.new(node.derivation().chain_code, b'\x00' + kb + i.to_bytes(4, 'big'), hashlib.sha512).digest()
    child_priv = node.add(I[:32])
    deriv = bitcoinx.BIP32Derivation(chain_code=I[32:], n=i, depth=node.derivation().depth + 1,
                                     parent_fingerprint=node.fingerprint())
    return BIP32PrivateKey(child_priv.to_bytes(), deriv, Bitcoin)


def bx_path_noncompliant(node, path):
    for step in path.split('/')[1:]:
        h = step.endswith("'")
        i = int(step[:-1] if h else step) + (0x80000000 if h else 0)
        node = bx_child_noncompliant(node, i)
    return node


def bx_xpub(node):
    return node.public_key.to_extended_key_string()


def bx_addresses(account, count=5):
    out = {}
    for chain, name in ((0, 'receive'), (1, 'change')):
        c = account.public_key.child(chain)
        out[name] = [c.child(i).to_address(network=Bitcoin).to_string() for i in range(count)]
    return out
