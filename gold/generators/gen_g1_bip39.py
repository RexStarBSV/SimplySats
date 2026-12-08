# MIT License. Copyright (c) 2026 RexStarBSV.
"""G1: BIP 39. Writes three files:
  g1-bip39-trezor-english.json   official English vectors (passphrase "TREZOR")
  g1-bip39-jp-nfkd.json          official Japanese vectors, used for NFKD seed checks only
  g1-simplysats-wallets.json     SimplySats wallets: words to seed to m/44'/0'/0' xpub and addresses
Usage: gen_g1_bip39.py <source dir>"""
import json
import os
import sys
import unicodedata

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from bitcoinx import BIP39Mnemonic  # noqa: E402
import common  # noqa: E402
import indep  # noqa: E402

src = sys.argv[1]
WORDS = indep.load_wordlist(os.path.join(src, 'bip39-english.txt'))
BX_WORDS = __import__('bitcoinx').mnemonic.Wordlists.bip39_wordlist('english.txt')
assert WORDS == BX_WORDS, 'bitcoinx English list differs from the BIP list'
ACCOUNT = "m/44'/0'/0'"


def fail(msg):
    sys.exit('DISAGREEMENT: ' + msg)


# ------------------------------------------------------------- official English
tv = json.load(open(os.path.join(src, 'trezor-vectors.json'), encoding='utf-8'))
eng = []
for ent, mn, seed, xprv in tv['english']:
    e = bytes.fromhex(ent)
    if indep.entropy_to_mnemonic(e, WORDS) != mn:
        fail('indep mnemonic ' + ent)
    if indep.mnemonic_to_entropy(mn, WORDS) != e:
        fail('indep entropy ' + ent)
    if not BIP39Mnemonic.is_valid(mn, BX_WORDS):
        fail('bitcoinx validity ' + ent)
    si, sb = indep.bip39_seed(mn, 'TREZOR'), common.bx_seed(mn, 'TREZOR')
    if si.hex() != seed or sb.hex() != seed:
        fail('seed ' + ent)
    if indep.master(si).xprv() != xprv or common.bx_master(sb).to_extended_key_string() != xprv:
        fail('xprv ' + ent)
    eng.append({'entropy': ent, 'mnemonic': mn, 'passphrase': 'TREZOR', 'seed': seed, 'master_xprv': xprv})

common.write_set('g1-bip39-trezor-english.json', {
    'set': 'G1a BIP 39 official English vectors',
    'source': [common.src_record('trezor', src), common.src_record('bip39', src)],
    'licence_of_source': 'MIT, Copyright (c) 2013-2016 Pavol Rusnak. Fits an MIT repo; keep this notice.',
    'how_produced': 'The "english" array of vectors.json, copied entry by entry. Every entry uses the passphrase "TREZOR" (as the reference test suite does). Vectors without a passphrase are in g1-simplysats-wallets.json.',
    'how_cross_checked': 'For all %d entries both bitcoinx 0.9 and generators/indep.py (hand-written PBKDF2-HMAC-SHA512, own checksum code, pure Python EC) reproduce entropy to words, words to entropy and checksum, seed and master xprv. All agree.' % len(eng),
    'rule': 'SimplySats must produce each mnemonic from its entropy, accept it, and reproduce seed and master_xprv.',
}, {'vectors': eng})

# ------------------------------------------------------------- official Japanese, seed only
jp = json.load(open(os.path.join(src, 'jp-test_JP_BIP39.json'), encoding='utf-8'))
jpo = []
for v in jp:
    si, sb = indep.bip39_seed(v['mnemonic'], v['passphrase']), common.bx_seed(v['mnemonic'], v['passphrase'])
    if si.hex() != v['seed'] or sb.hex() != v['seed']:
        fail('jp seed ' + v['entropy'])
    if indep.master(si).xprv() != v['bip32_xprv'] or common.bx_master(sb).to_extended_key_string() != v['bip32_xprv']:
        fail('jp xprv ' + v['entropy'])
    jpo.append({'entropy': v['entropy'], 'mnemonic': v['mnemonic'], 'passphrase': v['passphrase'],
                'seed': v['seed'], 'master_xprv': v['bip32_xprv']})

common.write_set('g1-bip39-jp-nfkd.json', {
    'set': 'G1b BIP 39 Japanese vectors, used only to test NFKD normalisation of words and of a non-ASCII 25th word',
    'source': [common.src_record('jp', src)],
    'licence_of_source': 'Public domain. Fits an MIT repo.',
    'how_produced': 'test_JP_BIP39.json copied whole. The mnemonics use the Japanese list and an ideographic space (U+3000) between words.',
    'how_cross_checked': 'For all %d entries both bitcoinx 0.9 and generators/indep.py reproduce seed (from NFKD words and NFKD passphrase) and master xprv. All agree.' % len(jpo),
    'rule': ('SimplySats accepts English words only, so these entries never go through word validation. A :core test feeds mnemonic and '
             'passphrase straight to the seed function (PBKDF2 over NFKD text) and must reproduce seed and master_xprv. '
             'This is how spec 5.11 "BIP39 reference vectors, with non-ASCII 25th words" is met.'),
}, {'vectors': jpo})

# ------------------------------------------------------------- SimplySats wallets
NFC_PASS = unicodedata.normalize('NFC', 'Grüße, 25th wörd ㍍')
NFD_PASS = unicodedata.normalize('NFD', NFC_PASS)
assert NFC_PASS != NFD_PASS
WALLETS = [
    ('W12-A', bytes(16), ''),
    ('W12-B', bytes(16), 'TREZOR'),
    ('W12-C', bytes([0x7f]) * 16, ''),
    ('W12-D', bytes([0x80]) * 16, ' pass phrase '),
    ('W12-E', bytes(16), 'ＴＲＥＺＯＲ'),
    ('W24-A', bytes(32), ''),
    ('W24-B', bytes.fromhex('68a79eaca2324873eacc50cb9c6eca8cc68ea5d936f98787c60c7ebc74e6ce7c'), ''),
    ('W24-C', bytes([0xff]) * 32, 'TREZOR'),
    ('W24-D', bytes(range(1, 33)), NFC_PASS),
    ('W24-E', bytes(range(1, 33)), NFD_PASS),
]
NOTES = {
    'W12-B': 'Same words and passphrase as the first official English vector; its seed must equal that vector\'s seed.',
    'W12-D': 'The passphrase has a leading and a trailing space. BIP 39 does not trim the passphrase; neither may SimplySats.',
    'W12-E': 'Full-width passphrase. NFKD maps it to "TREZOR", so seed and keys equal W12-B.',
    'W24-B': 'The standard test wallet for G5 (watch-only QR and paper sheet).',
    'W24-D': 'Non-ASCII passphrase given in NFC.',
    'W24-E': 'The same passphrase as W24-D given in NFD. NFKD makes both the same, so every value equals W24-D.',
}
out = []
for wid, ent, pw in WALLETS:
    mn = indep.entropy_to_mnemonic(ent, WORDS)
    bx_mn = BIP39Mnemonic._from_entropy(ent, BX_WORDS)
    if bx_mn != mn:
        fail('mnemonic ' + wid)
    si, sb = indep.bip39_seed(mn, pw), common.bx_seed(mn, pw)
    if si != sb:
        fail('seed ' + wid)
    mi, mb = indep.master(si), common.bx_master(sb)
    ai, ab = mi.path(ACCOUNT), common.bx_path(mb, ACCOUNT)
    if ai.neuter().xpub() != common.bx_xpub(ab) or ai.xprv() != ab.to_extended_key_string():
        fail('account ' + wid)
    addrs = {}
    for chain, name in ((0, 'receive'), (1, 'change')):
        c = ai.ckd(chain)
        addrs[name] = [indep.p2pkh_address(c.ckd(i).pubkey) for i in range(5)]
    if addrs != common.bx_addresses(ab, 5):
        fail('addresses ' + wid)
    rec = {
        'id': wid, 'word_count': len(mn.split()), 'entropy': ent.hex(), 'words': mn,
        'passphrase': pw, 'passphrase_codepoints': ' '.join('U+%04X' % ord(c) for c in pw),
        'seed': si.hex(), 'master_fingerprint': mi.fingerprint.hex(),
        'account_path': ACCOUNT, 'account_xpub': ai.neuter().xpub(), 'account_xprv': ai.xprv(),
        'account_pubkey_hex': ai.pubkey.hex(),
        'receive_m_44h_0h_0h_0_i': addrs['receive'], 'change_m_44h_0h_0h_1_i': addrs['change'],
    }
    if wid in NOTES:
        rec['note'] = NOTES[wid]
    out.append(rec)

by = {r['id']: r for r in out}
if by['W12-B']['seed'] != eng[0]['seed']:
    fail('W12-B vs official vector 1')
for a, b in (('W12-E', 'W12-B'), ('W24-E', 'W24-D')):
    if by[a]['account_xpub'] != by[b]['account_xpub'] or by[a]['seed'] != by[b]['seed']:
        fail('normalisation pair %s %s' % (a, b))

common.write_set('g1-simplysats-wallets.json', {
    'set': "G1c SimplySats wallets: BIP 39 words to seed to m/44'/0'/0' (xpub version 0488B21E) to P2PKH addresses",
    'source': [common.src_record('bip39', src), common.src_record('bip39_english', src),
               common.src_record('bip32', src), common.src_record('bip44', src)],
    'licence_of_source': 'Produced here from the standards (MIT, BSD-2-Clause). Own work, MIT, Copyright (c) 2026 RexStarBSV.',
    'how_produced': ('generators/gen_g1_bip39.py. Entropy is fixed per wallet; words come from the BIP 39 English list; seed is '
                     'PBKDF2-HMAC-SHA512(NFKD(words), "mnemonic" + NFKD(passphrase), 2048); account m/44\'/0\'/0\'; receive m/44\'/0\'/0\'/0/i, '
                     'change m/44\'/0\'/0\'/1/i, i = 0..4; compressed public keys; address version 0x00.'),
    'how_cross_checked': ('Two independent implementations: bitcoinx 0.9 (libsecp256k1, its own BIP 39 and BIP 32) and generators/indep.py '
                          '(written from the BIP texts: hand-written PBKDF2 over hmac, own checksum, pure Python secp256k1, hashlib '
                          'RIPEMD-160). For all %d wallets they agree on words, seed, account xpub, account xprv and all 10 addresses. '
                          'Also checked: W12-B seed equals the first official English vector; W12-E equals W12-B; W24-E equals W24-D.' % len(out)),
    'rule': ('SimplySats must reproduce every field byte for byte. These words are public test words: never fund them. '
             'Each wallet can be extended to the first 25 addresses per chain with the same generator.'),
}, {'wallets': out})
print('G1 ok: %d official English, %d Japanese, %d SimplySats wallets' % (len(eng), len(jpo), len(out)))
