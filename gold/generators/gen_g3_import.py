# MIT License. Copyright (c) 2026 RexStarBSV.
"""G3: Import from SimplyCash. Writes three files:
  g3-noncompliant-library.json      the original library's own published vector, reproduced, plus BIP 32 vector 3 under both derivations
  g3-simplycash-import.json         word sets: m/44'/145'/0' xpub and the first 5 addresses of chains 0 and 1, both derivations
  g3-recovery-string-parsing.json   recovery string cases: valid, custom path, passphrase with colons or Unicode, malformed
Usage: gen_g3_import.py <source dir>

The upstream wallet's pre-0.0.80 derivation is the library call deriveNonCompliantChild (bsv 0.27.0,
from bitcore-lib). In a HARDENED step it feeds HMAC-SHA512 with 0x00 || k || index where k is the
parent private key as minimal big-endian bytes (bn.toBuffer() with no size), so a key with leading
zero bytes is fed shorter than 32 bytes. BIP 32 requires ser256(k), always 32 bytes. Non-hardened
steps use the public key and are the same in both."""
import hashlib
import os
import sys
import unicodedata

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from bitcoinx import BIP39Mnemonic  # noqa: E402
import common  # noqa: E402
import indep  # noqa: E402

src = sys.argv[1]
WORDS = indep.load_wordlist(os.path.join(src, 'bip39-english.txt'))
DEFAULT_PATH = "m/44'/145'/0'"
H = 0x80000000


def fail(msg):
    sys.exit('DISAGREEMENT: ' + msg)


def node_hex(n):
    return n.k.to_bytes(32, 'big').hex()


# ------------------------------------------------------------- the library's own vector
LIB_K = '00000055378cf5fafb56c711c674143f9b0ee82ab0ba2924f19b64f5ae7cdbfd'
LIB_CC = '9c8a5c863e5941f3d99453e6ba66b328bb17cf0b8dec89ed4fc5ace397a1c089'
LIB_PATH = "m/44'/0'/0'/0/0'"
LIB_STD = '3348069561d2a0fb925e74bf198762acc47dce7db27372257d2d959a9e6f8aeb'
LIB_NC = '4811a079bab267bfdca855b3bddff20231ff7044e648514fa099158472df2836'
k = int(LIB_K, 16)
root = indep.Node(k, indep.point_mul(k), bytes.fromhex(LIB_CC))
std_i, nc_i = node_hex(root.path(LIB_PATH)), node_hex(root.path(LIB_PATH, True))
# bitcoinx side: build the same root from an xprv string
xprv_root = root.xprv()
bx_root = __import__('bitcoinx').bip32_key_from_string(xprv_root)
std_b = common.bx_path(bx_root, LIB_PATH).to_hex()
nc_b = common.bx_path_noncompliant(bx_root, LIB_PATH).to_hex()
if not (std_i == std_b == LIB_STD and nc_i == nc_b == LIB_NC):
    fail('library vector')

V3_SEED = '4b381541583be4423346c643850da4b320e46a87ae3d2a4e6da11eba819cd4acba45d239319ac14f863b8d5ab5a0d0c64d2e8a1e7d1457df2e5a3c51c73235be'
V3_M0H = 'xprv9uPDJpEQgRQfDcW7BkF7eTya6RPxXeJCqCJGHuCJ4GiRVLzkTXBAJMu2qaMWPrS7AANYqdq6vcBcBUdJCVVFceUvJFjaPdGZ2y9WACViL4L'
m3 = indep.master(bytes.fromhex(V3_SEED))
m3b = common.bx_master(bytes.fromhex(V3_SEED))
v3_std, v3_nc = m3.path("m/0'").xprv(), m3.path("m/0'", True).xprv()
if v3_std != V3_M0H or common.bx_path(m3b, "m/0'").to_extended_key_string() != V3_M0H:
    fail('bip32 v3 standard')
if common.bx_path_noncompliant(m3b, "m/0'").to_extended_key_string() != v3_nc or v3_nc == V3_M0H:
    fail('bip32 v3 noncompliant')

common.write_set('g3-noncompliant-library.json', {
    'set': 'G3a The non-compliant child derivation: the original library\'s published vector, reproduced',
    'source': [common.src_record('bsv027', src), common.src_record('bitcore', src), common.src_record('bip32', src),
               common.src_record('upstream')],
    'licence_of_source': 'MIT (bsv 0.27.0: Yours Inc. and BitPay, Inc.; bitcore-lib: BitPay, Inc.) and BSD-2-Clause (BIP 32 vector 3). All fit an MIT repo; keep the notices.',
    'how_produced': ('The vector is copied from test/hdkeys.js, tests "should use full 32 bytes for private key data that is hashed" and '
                     '"should NOT use full 32 bytes for private key data that is hashed with nonCompliant flag". It is the same in bitcore-lib '
                     '0.14.0, bitcore-lib 8.25.10 and bsv 0.27.0. The root is built from the raw private key and chain code (the tests use '
                     'testnet; the network does not enter the derived private key). The BIP 32 vector 3 entry is computed here.'),
    'how_cross_checked': ('Reproduced by generators/indep.py (pure Python) and by a bitcoinx-based derivation (bitcoinx tweak and public keys, '
                          'HMAC message built with the stripped key). Both give the library\'s standard and non-compliant results exactly. '
                          'BIP 32 vector 3 m/0H: the standard result equals the BIP and the non-compliant result differs, in both implementations.'),
    'algorithm': {
        'standard_bip32_hardened': 'I = HMAC-SHA512(chain_code, 0x00 || ser256(k_par) || ser32(i)); ser256 is always 32 bytes',
        'noncompliant_hardened': 'I = HMAC-SHA512(chain_code, 0x00 || minimal_big_endian(k_par) || ser32(i)); every leading zero byte of k_par is dropped, so the message is 37 - z bytes for z leading zero bytes',
        'non_hardened': 'identical in both: I = HMAC-SHA512(chain_code, serP(K_par) || ser32(i))',
        'rest': 'identical in both: k_child = (IL + k_par) mod n; chain_code_child = IR; a k_child that is invalid moves to index i + 1 in both modes (the library checks k_child only, not IL >= n; probability about 2^-127, no vector can reach it)',
        'when_they_differ': 'only when a parent of a hardened step has a private key whose first byte is 0x00 (about 1 in 256 per hardened step). Once one step differs, every key below it differs.',
        'source_lines': ('bsv 0.27.0 lib/hdprivatekey.js HDPrivateKey.prototype._deriveWithNumber: "if (hardened && nonCompliant) { var nonZeroPadded = '
                         'this.privateKey.bn.toBuffer(); data = BufferUtil.concat([buffer.Buffer.from([0]), nonZeroPadded, indexBuffer]) }". '
                         'Its origin is bitcore-lib 0.13.x derive(), which used PrivateKey.toBuffer() = this.bn.toBuffer() (unpadded); '
                         'bitcore-lib 0.14.0 fixed derive as deriveChild and kept the old behaviour as deriveNonCompliantChild. BIP 32 vector 3 '
                         'was added to the BIP for this bug (it cites bitpay/bitcore-lib#47).'),
        'upstream_use': ('The upstream wallet (package.json: bsv 0.27.0) calls new Mnemonic(words).toHDPrivateKey(passphrase).deriveNonCompliantChild(path) '
                         'for wallets marked compliant = false, and deriveChild(path) otherwise. Its storage migration marks every wallet created before '
                         'version 0.0.80 as compliant = false. Addresses are always derived below the account with deriveChild(0 or 1).deriveChild(i), '
                         'non-hardened, so only the hardened steps of the account path can differ.'),
    },
    'rule': 'SimplySats must reproduce both results of each vector. The non-compliant derivation exists in SimplySats only inside the import sweep.',
}, {
    'library_vector': {
        'root_private_key': LIB_K, 'root_chain_code': LIB_CC, 'root_leading_zero_bytes': 3, 'path': LIB_PATH,
        'standard_child_private_key': LIB_STD, 'noncompliant_child_private_key': LIB_NC,
        'root_as_mainnet_xprv': xprv_root,
    },
    'bip32_vector3_cross_reference': {
        'seed_hex': V3_SEED, 'master_private_key': node_hex(m3), 'master_leading_zero_bytes': 1, 'path': "m/0'",
        'standard_xprv': v3_std, 'noncompliant_xprv': v3_nc,
    },
})


# ------------------------------------------------------------- import vectors
def leading_zero_parents(master_node, path):
    """Hardened steps whose parent key has a leading zero byte, along the non-compliant chain
    (identical to the standard chain up to the first such step)."""
    hits = []
    n = master_node
    steps = indep.parse_path(path)
    sofar = 'm'
    for i in steps:
        if i >= H and n.k.to_bytes(32, 'big')[0] == 0:
            z = len(n.k.to_bytes(32, 'big')) - len(n.k.to_bytes(32, 'big').lstrip(b'\x00'))
            hits.append({'parent_path': sofar, 'parent_depth': n.depth, 'leading_zero_bytes': z,
                         'parent_private_key': node_hex(n)})
        n = n.ckd(i, True)
        sofar += '/' + (str(i - H) + "'" if i >= H else str(i))
    return hits


def derive_both(words, passphrase, path):
    si, sb = indep.bip39_seed(words, passphrase), common.bx_seed(words, passphrase)
    if si != sb:
        fail('seed ' + words)
    mi, mb = indep.master(si), common.bx_master(sb)
    out = {}
    for mode, nc in (('standard', False), ('noncompliant', True)):
        ai = mi.path(path, nc)
        ab = common.bx_path_noncompliant(mb, path) if nc else common.bx_path(mb, path)
        if ai.neuter().xpub() != common.bx_xpub(ab):
            fail('%s xpub %s' % (mode, words))
        addrs = {}
        for chain, name in ((0, 'receive'), (1, 'change')):
            c = ai.ckd(chain)
            addrs[name] = [indep.p2pkh_address(c.ckd(i).pubkey) for i in range(5)]
        if addrs != common.bx_addresses(ab, 5):
            fail('%s addresses %s' % (mode, words))
        out[mode] = {'account_xpub': ai.neuter().xpub(), 'chain0_receive': addrs['receive'], 'chain1_change': addrs['change']}
    return si, mi, out


def search(prefix, nbytes, passphrase, path, want, limit):
    """Deterministic search: entropy_j = SHA-256(prefix || decimal j)[:nbytes]. Returns the first j
    whose shared chain meets want(hits)."""
    for j in range(limit):
        ent = hashlib.sha256((prefix + str(j)).encode()).digest()[:nbytes]
        words = indep.entropy_to_mnemonic(ent, WORDS)
        seed = BIP39Mnemonic.to_seed(words, passphrase)
        m = common.bx_master(seed)
        hits = []
        n, sofar = m, 'm'
        for step in path.split('/')[1:]:
            i = int(step.rstrip("'")) + (H if step.endswith("'") else 0)
            kb = n.to_bytes()
            if i >= H and kb[0] == 0:
                hits.append((n.derivation().depth, len(kb) - len(kb.lstrip(b'\x00'))))
            n = common.bx_child_noncompliant(n, i)
        if want(hits):
            return j, ent, words
    fail('search found nothing for ' + prefix)


PREFIX = 'simplysats-gold/g3/'
cases = [
    ('IMP-01', 'zero byte in the master key (depth 0)', 16, '', DEFAULT_PATH, lambda h: [d for d, z in h] == [0]),
    ('IMP-02', "zero byte in m/44' (depth 1)", 16, '', DEFAULT_PATH, lambda h: [d for d, z in h] == [1]),
    ('IMP-03', "zero byte in m/44'/145' (depth 2)", 16, '', DEFAULT_PATH, lambda h: [d for d, z in h] == [2]),
    ('IMP-04', 'two leading zero bytes in one parent key', 16, '', DEFAULT_PATH, lambda h: any(z >= 2 for d, z in h)),
    ('IMP-05', 'zero byte, with a passphrase that holds colons and non-ASCII', 16, 'pass:wörd:25', DEFAULT_PATH, lambda h: len(h) >= 1),
    ('IMP-06', 'zero byte, 24 words', 32, '', DEFAULT_PATH, lambda h: len(h) >= 1),
    ('IMP-07', "zero byte on a custom path m/44'/0'/0' named in a recovery string", 16, '', "m/44'/0'/0'", lambda h: len(h) >= 1),
    ('IMP-08', 'no zero byte: both derivations agree', 16, '', DEFAULT_PATH, lambda h: len(h) == 0),
    ('IMP-09', 'no zero byte, with a passphrase: both derivations agree', 16, 'TREZOR', DEFAULT_PATH, lambda h: len(h) == 0),
]
imports = []
for cid, why, nbytes, pw, path, want in cases:
    j, ent, words = search(PREFIX + cid + '/', nbytes, pw, path, want, 400000)
    seed, mi, both = derive_both(words, pw, path)
    hits = leading_zero_parents(mi, path)
    differ = both['standard'] != both['noncompliant']
    if differ != bool(hits):
        fail('differ flag ' + cid)
    imports.append({
        'id': cid, 'what': why,
        'search': {'entropy_rule': 'SHA-256(UTF-8 "%s%s/" + decimal j)[:%d]' % (PREFIX, cid, nbytes), 'j': j},
        'entropy': ent.hex(), 'words': words, 'passphrase': pw, 'path': path,
        'recovery_string': words + ':' + path + ':' + pw,
        'seed': seed.hex(), 'leading_zero_parents': hits, 'derivations_differ': differ, **both,
    })

# The best-known test words, as a plain agree case.
std_words = 'abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about'
seed, mi, both = derive_both(std_words, '', DEFAULT_PATH)
hits = leading_zero_parents(mi, DEFAULT_PATH)
imports.append({'id': 'IMP-10', 'what': 'the common test words, default path, no passphrase',
                'entropy': '00' * 16, 'words': std_words, 'passphrase': '', 'path': DEFAULT_PATH,
                'recovery_string': std_words + ':' + DEFAULT_PATH + ':', 'seed': seed.hex(),
                'leading_zero_parents': hits, 'derivations_differ': both['standard'] != both['noncompliant'], **both})

n_differ = sum(1 for v in imports if v['derivations_differ'])
common.write_set('g3-simplycash-import.json', {
    'set': "G3b Import from SimplyCash: m/44'/145'/0' (or a custom path) under standard BIP 32 and under the pre-0.0.80 non-compliant derivation",
    'source': [common.src_record('upstream'), common.src_record('bsv027', src), common.src_record('bip39', src), common.src_record('bip32', src)],
    'licence_of_source': 'Produced here. Own work, MIT, Copyright (c) 2026 RexStarBSV. The algorithm is described in g3-noncompliant-library.json.',
    'how_produced': ('generators/gen_g3_import.py. Word sets were found by a deterministic search (entropy rule and j recorded per entry) so that '
                     'some hardened step of the path has a parent private key with a leading zero byte. Seed is standard BIP 39 (the library does '
                     'PBKDF2 over NFKD words and NFKD "mnemonic" + passphrase, 2048 rounds, as BIP 39). Addresses: P2PKH, compressed keys, '
                     'version 0x00, shown as legacy Base58 (bsv 0.27.0 toString). The upstream app derived 20 per chain; 5 are listed here.'),
    'how_cross_checked': ('Standard derivation: bitcoinx 0.9 and generators/indep.py agree on every xpub and address. Non-compliant derivation: '
                          'indep.py and the bitcoinx-based variant agree on every xpub and address, and both reproduce the library\'s own vector '
                          '(g3-noncompliant-library.json). %d of %d entries differ between the derivations, exactly those with a leading-zero parent.'
                          % (n_differ, len(imports))),
    'rule': ('The import derives both, scans both (chain 0 and chain 1, gap limit 20 each) and sweeps what it finds. When derivations_differ is false '
             'the two sets of keys are the same and are scanned once. SimplySats must reproduce every xpub and address here.'),
}, {'imports': imports})

# ------------------------------------------------------------- recovery string parsing
W = imports[0]['words']          # a word set whose two derivations differ on the default path
W24 = imports[5]['words']


def parsed(words, path, pw):
    seed, mi, both = derive_both(words, pw, path)
    return {'words': words, 'path': path, 'passphrase': pw, 'passphrase_codepoints': ' '.join('U+%04X' % ord(c) for c in pw),
            'standard_account_xpub': both['standard']['account_xpub'],
            'noncompliant_account_xpub': both['noncompliant']['account_xpub']}


acct_xprv = indep.master(indep.bip39_seed(W, '')).path(DEFAULT_PATH).xprv()
acct_node = indep.parse_extended(acct_xprv)
xprv_case_addr = indep.p2pkh_address(acct_node.ckd(0).ckd(0).pubkey)
for repl in WORDS:
    bad_ck = ' '.join(W.split(' ')[:-1] + [repl])
    try:
        indep.mnemonic_to_entropy(bad_ck, WORDS)
    except ValueError:
        break
if BIP39Mnemonic.is_valid(bad_ck, WORDS):
    fail('bad checksum case is valid in bitcoinx')
abbrev = ' '.join(w[:4] for w in W.split(' '))
uc_spaced = '  ' + '   '.join(w.upper() for w in W.split(' ')) + ' '
uni_pw = unicodedata.normalize('NFC', 'ちょっと:テスト Ünïcödé')

P = []


def ok(cid, inp, expect, basis, words, path, pw):
    P.append({'id': cid, 'input': inp, 'outcome': 'accept', 'expected': parsed(words, path, pw), 'basis': basis, 'status': expect})


def refuse(cid, inp, reason, basis, status):
    P.append({'id': cid, 'input': inp, 'outcome': 'refuse', 'reason': reason, 'basis': basis, 'status': status})


UP = 'upstream behaviour (parseRecoveryString / makeRecoveryString)'
ok('RS-01', W + ':' + DEFAULT_PATH + ':', UP, 'The form upstream stores when there is no passphrase: a trailing colon, passphrase "".', W, DEFAULT_PATH, '')
ok('RS-02', W, UP, 'No path: upstream defaults to m/44\'/145\'/0\' (the default before 0.0.60 and after). No passphrase: "".', W, DEFAULT_PATH, '')
ok('RS-03', W + '::secret', UP, 'Empty path part: the default path is used.', W, DEFAULT_PATH, 'secret')
ok('RS-04', W + ':' + DEFAULT_PATH + ':secret', UP, 'Plain passphrase.', W, DEFAULT_PATH, 'secret')
ok('RS-05', W + ":m/44'/0'/0':pass:with:colons", UP, 'Custom path; the passphrase is every part after the second colon joined with ":" (a.slice(2).join(":")).', W, "m/44'/0'/0'", 'pass:with:colons')
ok('RS-06', W + ':' + DEFAULT_PATH + '::', UP, 'Passphrase ":" survives the round trip: parts after the second colon are "" and "", joined with ":".', W, DEFAULT_PATH, ':')
ok('RS-07', W + ':' + DEFAULT_PATH + ':' + uni_pw, UP, 'Unicode passphrase with a colon and a space; passed to BIP 39 as is (NFKD there).', W, DEFAULT_PATH, uni_pw)
ok('RS-08', W + ':' + DEFAULT_PATH + ': pad ', UP + '; upstream never trims the passphrase', 'Leading and trailing spaces belong to the passphrase and are kept.', W, DEFAULT_PATH, ' pad ')
ok('RS-09', W24 + ":m/0'", UP, 'A 24-word set (upstream restored any valid length) and a custom one-step path.', W24, "m/0'", '')
ok('RS-10', W + ":m/44'/145'/1'/7:x", UP, 'A custom path may mix hardened and plain steps (upstream path check: ^m(/\\d+\'?)*$). Only the hardened steps can differ.', W, "m/44'/145'/1'/7", 'x')
ok('RS-11', uc_spaced + ':' + DEFAULT_PATH + ':', 'upstream formatMnemonic: trim, collapse white space, lower case',
   'Words part normalised; path part trimmed; passphrase untouched.', W, DEFAULT_PATH, '')
ok('RS-12', abbrev + ':' + DEFAULT_PATH + ':', 'upstream autocorrectMnemonic (first four letters); SimplySats proposal: accept and show the full words for confirmation',
   'Four-letter prefixes expand to the unique English word.', W, DEFAULT_PATH, '')
ok('RS-13', W + ":m/44’/145’/0’:", 'upstream recovery dialog replaces curly quotes with \' before storing; SimplySats proposal: do the same for pasted strings',
   'Curly quotes in the path normalised to \'.', W, DEFAULT_PATH, '')
P.append({'id': 'RS-14', 'input': acct_xprv, 'outcome': 'accept_xprv',
          'expected': {'account_xprv': acct_xprv, 'account_xpub': acct_node.neuter().xpub(), 'chain0_receive_0': xprv_case_addr,
                       'derivations_differ': False},
          'basis': 'A string matching ^xprv[0-9A-Za-z_]+$ is the account key itself (upstream wallets restored from an xprv). No path step is applied, so both derivations are the same key. Here it is the standard account key of the RS-01 words.',
          'status': UP + '; SimplySats proposal: accept'})
refuse('RS-15', '', 'empty input', 'Upstream new Mnemonic("") would make a fresh random phrase (the empty string skips validation). The import must refuse.', 'SimplySats rule')
refuse('RS-16', bad_ck + ':' + DEFAULT_PATH + ':', 'BIP 39 checksum fails', 'Last word changed.', 'upstream and SimplySats')
refuse('RS-17', ' '.join(W.split(' ')[:11]) + ':' + DEFAULT_PATH + ':', 'word count 11', 'Only 12, 15, 18, 21, 24.', 'upstream and SimplySats')
refuse('RS-18', W.replace(W.split(' ')[0], 'bitcoinz', 1) + ':' + DEFAULT_PATH + ':', 'unknown word', 'Not an English BIP 39 word and no four-letter prefix match.', 'upstream and SimplySats')
refuse('RS-19', W + ":m/44'/145'/x:", 'bad path step', 'Path check ^m(/\\d+\'?)*$ fails.', 'upstream and SimplySats')
refuse('RS-20', W + ":44'/145'/0':", 'path must start with m', 'Path check fails.', 'upstream and SimplySats')
refuse('RS-21', W + ':m/44h/145h/0h:', 'hardened marker h not accepted', "Upstream accepts only ' as the hardened mark.", 'upstream and SimplySats')
refuse('RS-22', W + ':m/2147483648:', 'path index out of range', 'Passes the upstream pattern but the library rejects index >= 2^31 (isValidPath).', 'upstream and SimplySats')
refuse('RS-23', acct_node.neuter().xpub(), 'no private key in an xpub', 'Nothing to sweep; upstream made a watch-only wallet from it.', 'SimplySats rule')
refuse('RS-24', acct_xprv[:-1] + ('a' if acct_xprv[-1] != 'a' else 'b'), 'bad checksum in xprv', 'Base58Check fails.', 'upstream and SimplySats')
refuse('RS-25', 'ábaco ábaco ábaco ábaco ábaco ábaco ábaco ábaco ábaco ábaco ábaco abdomen:' + DEFAULT_PATH + ':',
       'not English words', 'Upstream accepted every word list its library knew (Chinese, English, French, Italian, Japanese, Spanish). SimplySats is English only; whether the import accepts the others is open (GOLD.md).', 'SimplySats proposal; open')

common.write_set('g3-recovery-string-parsing.json', {
    'set': 'G3c Recovery string parsing for the import: the upstream words:path:passphrase form',
    'source': [common.src_record('upstream'), common.src_record('bsv027', src)],
    'licence_of_source': 'Behaviour read from the upstream MIT source; no code copied. Own work, MIT, Copyright (c) 2026 RexStarBSV.',
    'how_produced': ('generators/gen_g3_import.py, from the upstream parseRecoveryString: if the whole string matches ^xprv[\\d\\w]+$ it is an '
                     'xprv; otherwise split on ":"; part 0 = words; part 1 = path, default m/44\'/145\'/0\' when missing or empty; parts 2.. '
                     'joined with ":" = passphrase, "" when missing. makeRecoveryString writes words + ":" + path + ":" + passphrase.'),
    'how_cross_checked': ('Every accepted case is derived by bitcoinx and by generators/indep.py under both derivations; the xpubs agree. '
                          'The RS-01 words are IMP-01, so the standard and non-compliant xpubs differ there. Refusals were checked by reading the upstream '
                          'code and the library (no upstream code was run).'),
    'rules': [
        'Split on ":" before any normalisation. Never trim or change the passphrase part.',
        'Words part: trim, collapse white space to one space, lower case (upstream formatMnemonic), then validate as English BIP 39.',
        'Path part: trim; curly quotes to \' (proposed); must match ^m(/\\d+\'?)*$ and every index < 2^31.',
        'A pasted string may end in one line break (\\r\\n or \\n); it is removed before parsing (proposed). Spaces are never removed from the end.',
        'status says which cases are upstream behaviour and which are SimplySats proposals.',
    ],
}, {'cases': P})
print('G3 ok: library vector, %d imports (%d differ), %d parsing cases' % (len(imports), n_differ, len(P)))
