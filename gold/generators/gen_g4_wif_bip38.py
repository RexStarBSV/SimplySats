# MIT License. Copyright (c) 2026 RexStarBSV.
"""G4: WIF and BIP 38. Writes three files:
  g4-wif.json              WIF compressed and uncompressed, valid and refused
  g4-bip38-official.json   the nine BIP 38 test vectors, parsed from the BIP text
  g4-bip38-extra.json      EC-multiplied compressed keys (the BIP has none) and the leading-zero set (spec 6.5)
Usage: gen_g4_wif_bip38.py <source dir>"""
import hashlib
import json
import os
import re
import sys
import unicodedata

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from bitcoinx import Bitcoin, PrivateKey  # noqa: E402
from bip38 import BIP38  # noqa: E402
from bip38.cryptocurrencies import Bitcoin as B38Bitcoin  # noqa: E402
import common  # noqa: E402
import indep  # noqa: E402

src = sys.argv[1]
B38 = BIP38(B38Bitcoin, 'mainnet')
findings = []


def fail(msg):
    sys.exit('DISAGREEMENT: ' + msg)


def addr_of(k_bytes, compressed):
    return indep.p2pkh_address(indep.priv_to_pub(int.from_bytes(k_bytes, 'big'), compressed))


def bx_addr(k_bytes, compressed):
    return PrivateKey(k_bytes, compressed=compressed).public_key.to_address(network=Bitcoin).to_string()


# ------------------------------------------------------------- WIF
core = json.load(open(os.path.join(src, 'core-key_io_valid.json'), encoding='utf-8'))
wif_rows = []
for s, hexkey, meta in core:
    if meta.get('chain') == 'main' and meta.get('isPrivkey'):
        wif_rows.append(('Bitcoin Core key_io_valid.json', s, hexkey, meta['isCompressed']))
for s, hexkey, comp in (
        ('5KN7MzqK5wt2TP1fQCYyHBtDrXdJuXbUzm4A9rKAteGu3Qi5CVR', 'cbf4b9f70470856bb4f40f80b87edb90865997ffee6df315ab166d713af433a5', False),
        ('L44B5gGEpqEDRS9vVPz7QT35jcBG2r3CZwSwQ4fCewXAhAhqGVpP', 'cbf4b9f70470856bb4f40f80b87edb90865997ffee6df315ab166d713af433a5', True),
        ('5HtasZ6ofTHP6HCwTqTkLDuLQisYPah7aUnSKfC7h4hMUVw2gi5', '09c2686880095b1a4c249ee3ac4eea8a014f11e6f986d0b5025ac1f39afbd9ae', False),
        ('KwYgW8gcxj1JWJXhPSu4Fqwzfhp5Yfi42mdYmMa4XqK7NJxXUSK7', '09c2686880095b1a4c249ee3ac4eea8a014f11e6f986d0b5025ac1f39afbd9ae', True)):
    wif_rows.append(('BIP 38 test vectors (unencrypted forms)', s, hexkey, comp))
own_keys = [('own: private key 1', '00' * 31 + '01'),
            ('own: private key n - 1', '%064x' % (indep.N - 1)),
            ('own: leading zero byte', '00' + hashlib.sha256(b'simplysats-gold/g4/wif-lz').hexdigest()[2:]),
            ('own: two leading zero bytes', '0000' + hashlib.sha256(b'simplysats-gold/g4/wif-lz2').hexdigest()[4:])]
for label, hexkey in own_keys:
    for comp in (False, True):
        wif_rows.append((label, indep.wif_encode(bytes.fromhex(hexkey), comp), hexkey, comp))

wifs = []
for origin, s, hexkey, comp in wif_rows:
    ver, kb, c = indep.wif_decode(s)
    bk = PrivateKey.from_WIF(s)
    if ver != 0x80 or kb.hex() != hexkey or c != comp or bk.to_hex() != hexkey or bk.is_compressed() != comp:
        fail('wif ' + s)
    if bk.to_WIF(network=Bitcoin) != s or indep.wif_encode(kb, comp) != s:
        fail('wif encode ' + s)
    a_c, a_u = addr_of(kb, True), addr_of(kb, False)
    if a_c != bx_addr(kb, True) or a_u != bx_addr(kb, False):
        fail('wif addresses ' + s)
    wifs.append({'origin': origin, 'wif': s, 'private_key': hexkey, 'compressed': comp,
                 'address_compressed': a_c, 'address_uncompressed': a_u,
                 'sweep_looks_up': [a_u, a_c] if not comp else [a_c]})

k1 = bytes.fromhex('cbf4b9f70470856bb4f40f80b87edb90865997ffee6df315ab166d713af433a5')
bad = []


def bad_case(label, s, reason):
    for f in (indep.wif_decode,):
        try:
            v, _, _ = f(s)
            if v == 0x80:
                fail('indep accepted bad wif ' + label)
        except ValueError:
            pass
    try:
        PrivateKey.from_WIF(s)
        bxr = 'accepted (bitcoinx accepts any known network; SimplySats must refuse)'
    except Exception as e:  # noqa: BLE001
        bxr = 'rejected: ' + str(e)
    bad.append({'case': label, 'input': s, 'expected': 'refuse', 'reason': reason, 'bitcoinx': bxr})


bad_case('testnet WIF, compressed', indep.wif_encode(k1, True, 0xEF), 'another network (version 0xEF)')
bad_case('testnet WIF, uncompressed', indep.wif_encode(k1, False, 0xEF), 'another network (version 0xEF)')
bad_case('bad checksum', wifs[0]['wif'][:-1] + ('a' if wifs[0]['wif'][-1] != 'a' else 'b'), 'Base58Check checksum fails')
bad_case('compression flag 0x02', indep.b58check_encode(b'\x80' + k1 + b'\x02'), 'the 34th byte must be 0x01')
bad_case('31-byte key', indep.b58check_encode(b'\x80' + k1[:31]), 'wrong length')
bad_case('key zero', indep.wif_encode(b'\x00' * 32, True), 'private key 0 is not in 1..n-1')
bad_case('key n', indep.wif_encode(indep.N.to_bytes(32, 'big'), True), 'private key n is not in 1..n-1')

common.write_set('g4-wif.json', {
    'set': 'G4a WIF private keys, compressed and uncompressed, for the paper-key sweep (spec 6.5)',
    'source': [common.src_record('core_key_io', src), common.src_record('bip38', src)],
    'licence_of_source': 'Bitcoin Core entries: MIT, Copyright (c) 2009-2026 The Bitcoin Core developers. BIP 38 entries: public domain. Own entries: MIT, Copyright (c) 2026 RexStarBSV. All fit an MIT repo.',
    'how_produced': 'generators/gen_g4_wif_bip38.py: the 4 mainnet private key entries of key_io_valid.json, the 4 unencrypted WIFs printed in BIP 38, and own keys (1, n - 1, one and two leading zero bytes) in both forms.',
    'how_cross_checked': 'bitcoinx 0.9 and generators/indep.py agree on decode, encode, compression flag and both addresses for all %d entries. Refusals: indep.py refuses all; bitcoinx results are recorded per case.' % len(wifs),
    'rule': ('Decode, re-encode and derive both addresses exactly. A WIF without the compression flag is looked up at BOTH addresses (spec 6.5 step 2); '
             'a compressed WIF at the compressed address. Every refused case must be refused with its reason.'),
}, {'valid': wifs, 'refused': bad})

# ------------------------------------------------------------- BIP 38 official
text = open(os.path.join(src, 'bip-0038.mediawiki'), encoding='utf-8').read()
tvs = text[text.index('==Test vectors=='):]
_end = re.search(r'\n==[^=]', tvs[5:])
tvs = tvs[:_end.start() + 5] if _end else tvs
sections = re.split(r'===(.+?)===', tvs)[1:]
official = []
PASS_FIX_CP = '\u03D2\u0301\u0000\U00010400\U0001F4A9'


def field(block, *names):
    for n in names:
        m = re.search(r'\*' + re.escape(n) + r'[^:\n]*: ?(.+)', block)
        if m:
            return m.group(1).strip()
    return None


for title, body in zip(sections[0::2], sections[1::2]):
    for tnum, block in re.findall(r'Test (\d):\n(.*?)(?=\nTest \d:|\Z)', body, re.S):
        m = re.search(r'\*Passphrase \S+ \(<tt>([^<]+)</tt>', block)
        pw = m.group(1).encode('ascii').decode('unicode_escape') if m else field(block, 'Passphrase')
        if m and pw != PASS_FIX_CP:
            fail('BIP 38 test 3 passphrase code points')
        enc = field(block, 'Encrypted key', 'Encrypted private key', 'Encrypted')
        wif = field(block, 'Unencrypted private key (WIF)', 'Unencrypted (WIF)')
        hexkey = field(block, 'Unencrypted private key (hex)', 'Unencrypted (hex)')
        addr = field(block, 'Bitcoin address', 'Bitcoin Address')
        v = {'kind': title.strip(), 'test': int(tnum), 'passphrase': pw,
             'passphrase_codepoints': ' '.join('U+%04X' % ord(c) for c in pw), 'encrypted': enc, 'wif': wif}
        if hexkey:
            v['private_key'] = hexkey.lower()
        if addr:
            v['address'] = addr
        for name, label in (('passphrase_code', 'Passphrase code'), ('confirmation_code', 'Confirmation code'), ('lot_sequence', 'Lot/Sequence')):
            val = field(block, label)
            if val:
                v[name] = val
        official.append(v)
assert len(official) == 9, len(official)


def confirmation_code(flag, ah, ownerentropy, factorb, passpoint):
    pointb = indep.ser_p(indep.point_mul(int.from_bytes(factorb, 'big')), True)
    d = indep._scrypt(passpoint, ah + ownerentropy, 1024, 1, 1, 64)
    prefix = bytes([pointb[0] ^ (d[63] & 1)])
    x1 = indep._aes_ecb(d[32:], indep._xor(pointb[1:17], d[:16]))
    x2 = indep._aes_ecb(d[32:], indep._xor(pointb[17:33], d[16:32]))
    return indep.b58check_encode(bytes.fromhex('643BF6A89A') + bytes([flag]) + ah + ownerentropy + prefix + x1 + x2)


def bx_decrypt(enc, passphrase):
    """A second decrypt path, written separately: pycryptodome scrypt and AES, bitcoinx keys,
    Base58 and addresses. Shares no code with indep.py."""
    from Crypto.Cipher import AES
    from Crypto.Protocol.KDF import scrypt as cscrypt
    from bitcoinx import base58_decode_check, double_sha256
    raw = base58_decode_check(enc)
    pw = unicodedata.normalize('NFC', passphrase).encode('utf-8')
    flag, ah = raw[2], raw[3:7]
    comp = bool(flag & 0x20)

    def dec(key, block):
        return AES.new(key, AES.MODE_ECB).decrypt(block)

    def x(a, b):
        return bytes(i ^ j for i, j in zip(a, b))
    if raw[1] == 0x42:
        d = cscrypt(pw, ah, 64, N=16384, r=8, p=8)
        kb = x(dec(d[32:], raw[7:23]), d[:16]) + x(dec(d[32:], raw[23:39]), d[16:32])
        key = PrivateKey(kb, compressed=comp)
    else:
        oe = raw[7:15]
        if flag & 0x04:
            pf = double_sha256(cscrypt(pw, oe[:4], 32, N=16384, r=8, p=8) + oe)
        else:
            pf = cscrypt(pw, oe, 32, N=16384, r=8, p=8)
        pp = PrivateKey(pf).public_key.to_bytes(compressed=True)
        d = cscrypt(pp, ah + oe, 64, N=1024, r=1, p=1)
        d2 = x(dec(d[32:], raw[23:39]), d[16:32])
        seedb = x(dec(d[32:], raw[15:23] + d2[:8]), d[:16]) + d2[8:16]
        key = PrivateKey(pf, compressed=comp).multiply(double_sha256(seedb))
        key = PrivateKey(key.to_bytes(), compressed=comp)
    addr = key.public_key.to_address(network=Bitcoin).to_string()
    if double_sha256(addr.encode('ascii'))[:4] != ah:
        raise ValueError('wrong passphrase')
    return key.to_WIF(network=Bitcoin), addr


def check_decrypt(v, label):
    """Decrypt with indep.py, with the second path bx_decrypt, and with the bip38 package.
    Fails on any mismatch of the first two; records the package result."""
    k, comp, addr, inter = indep.bip38_decrypt(v['encrypted'], v['passphrase'])
    wif = indep.wif_encode(k, comp)
    if wif != v['wif'] or ('private_key' in v and k.hex() != v['private_key']) or ('address' in v and addr != v['address']):
        fail('indep decrypt ' + label)
    if bx_decrypt(v['encrypted'], v['passphrase']) != (wif, addr):
        fail('second decrypt path ' + label)
    if addr != bx_addr(k, comp):
        fail('bitcoinx address ' + label)
    try:
        d = B38.decrypt(v['encrypted'], v['passphrase'], detail=True)
        pkg = 'agrees' if (d['wif'] == wif and d['address'] == addr) else 'DIFFERS: wif %s address %s' % (d['wif'], d['address'])
    except Exception as e:  # noqa: BLE001
        pkg = 'FAILS: %s %s' % (type(e).__name__, e)
    if pkg != 'agrees':
        findings.append('%s: bip38 1.4.1 package %s' % (label, pkg))
    return k, comp, addr, inter, pkg


for v in official:
    label = '%s test %d' % (v['kind'], v['test'])
    k, comp, addr, inter, pkg = check_decrypt(v, label)
    v['address'] = addr
    v['compressed'] = comp
    v['private_key'] = k.hex()
    v['cross_check'] = {'independent_impl': 'agrees', 'second_decrypt_path': 'agrees', 'bip38_package_1_4_1': pkg}
    raw = indep.b58check_decode(v['encrypted'])
    if raw[1] == 0x42:
        if indep.bip38_encrypt_plain(k, v['passphrase'], comp) != v['encrypted']:
            fail('indep encrypt ' + label)
        v['cross_check']['independent_impl_encrypt'] = 'agrees'
    else:
        v.update({kk: inter[kk] for kk in ('passfactor', 'passpoint', 'seedb', 'factorb')})
        ownerentropy = raw[7:15]
        lot = inter.get('lot')
        code = indep.bip38_intermediate(v['passphrase'], ownerentropy[:4] if lot is not None else ownerentropy,
                                        lot, inter.get('sequence'))[0]
        if code != v['passphrase_code']:
            fail('intermediate ' + label)
        if lot is not None and '%d/%d' % (lot, inter['sequence']) != v['lot_sequence']:
            fail('lot ' + label)
        if indep.bip38_encrypt_ec(code, bytes.fromhex(inter['seedb']), comp)[0] != v['encrypted']:
            fail('indep ec encrypt ' + label)
        if 'confirmation_code' in v:
            cc = confirmation_code(raw[2], raw[3:7], ownerentropy, bytes.fromhex(inter['factorb']), bytes.fromhex(inter['passpoint']))
            if cc != v['confirmation_code']:
                fail('confirmation ' + label)
            v['cross_check']['confirmation_code'] = 'reproduced by indep.py'
        v['cross_check']['independent_impl_intermediate_and_encrypt'] = 'agrees'

common.write_set('g4-bip38-official.json', {
    'set': 'G4b BIP 38 official test vectors (9): no EC multiply uncompressed (3) and compressed (2); EC multiply uncompressed without (2) and with (2) lot/sequence',
    'source': [common.src_record('bip38', src)],
    'licence_of_source': 'Public domain. Fits an MIT repo.',
    'how_produced': ('Parsed from the "Test vectors" section of the BIP text. The third no-EC passphrase is written in the BIP as glyphs plus code points; '
                     'it is stored here from the code points (U+03D2 U+0301 U+0000 U+10400 U+1F4A9). BIP 38 normalises passphrases with NFC. '
                     'Address, private key hex and, for EC multiply, passfactor, passpoint, seedb and factorb are added from decryption where the BIP does not print them.'),
    'how_cross_checked': ('generators/indep.py (written from the BIP text: hashlib scrypt, AES-256 from the cryptography package, pure Python EC) decrypts all 9, '
                          're-encrypts the no-EC keys byte for byte, rebuilds every passphrase code from the passphrase and owner entropy, re-encrypts every '
                          'EC key from its seedb, and rebuilds both confirmation codes. A second decrypt path written separately (pycryptodome scrypt '
                          'and AES, bitcoinx keys, Base58 and addresses; no shared code) decrypts all 9 to the same WIF and address. The bip38 1.4.1 '
                          'package (MIT, Meheret Tesfaye Batu), a third-party implementation, decrypts all 9 to the same result (recorded per vector).'),
    'rule': 'SimplySats must decrypt each to exactly wif and address, and refuse a wrong passphrase as "Wrong passphrase" (spec 6.5).',
}, {'vectors': official})

# ------------------------------------------------------------- BIP 38 extra: compressed EC, leading zeros
extra = []


def lz(b):
    return len(b) - len(b.lstrip(b'\x00'))


def add_plain(cid, what, k, pw, comp):
    enc = indep.bip38_encrypt_plain(k, pw, comp)
    v = {'id': cid, 'what': what, 'kind': 'no EC multiply, ' + ('compressed' if comp else 'uncompressed'),
         'passphrase': pw, 'encrypted': enc, 'private_key': k.hex(), 'compressed': comp,
         'wif': indep.wif_encode(k, comp), 'address': addr_of(k, comp), 'private_key_leading_zero_bytes': lz(k)}
    try:
        pkg_enc = B38.encrypt(v['wif'], pw)
        enc_note = 'agrees' if pkg_enc == enc else 'DIFFERS: ' + pkg_enc
    except Exception as e:  # noqa: BLE001
        enc_note = 'FAILS: %s %s' % (type(e).__name__, e)
    if enc_note != 'agrees':
        findings.append('%s: bip38 1.4.1 package encrypt %s' % (cid, enc_note))
    *_, pkg = check_decrypt(v, cid)
    v['cross_check'] = {'independent_impl': 'encrypt and decrypt agree', 'second_decrypt_path': 'agrees', 'bitcoinx_address': 'agrees',
                        'bip38_package_1_4_1_encrypt': enc_note, 'bip38_package_1_4_1_decrypt': pkg}
    extra.append(v)


def add_ec(cid, what, pw, ownersalt, lot, seq, seedb, comp):
    code, passfactor, ownerentropy, passpoint = indep.bip38_intermediate(pw, ownersalt, lot, seq)
    enc, addr, factorb = indep.bip38_encrypt_ec(code, seedb, comp)
    k = (int.from_bytes(passfactor, 'big') * int.from_bytes(factorb, 'big') % indep.N).to_bytes(32, 'big')
    raw = indep.b58check_decode(enc)
    v = {'id': cid, 'what': what, 'kind': 'EC multiply, ' + ('compressed' if comp else 'uncompressed') +
         (', lot/sequence %d/%d' % (lot, seq) if lot is not None else ', no lot/sequence'),
         'passphrase': pw, 'owner_salt': ownersalt.hex(), 'passphrase_code': code, 'seedb': seedb.hex(),
         'encrypted': enc, 'confirmation_code': confirmation_code(raw[2], raw[3:7], ownerentropy, factorb, passpoint),
         'passfactor': passfactor.hex(), 'passpoint': passpoint.hex(), 'factorb': factorb.hex(),
         'private_key': k.hex(), 'compressed': comp, 'wif': indep.wif_encode(k, comp), 'address': addr,
         'leading_zero_bytes': {'passfactor': lz(passfactor), 'factorb': lz(factorb), 'private_key': lz(k)}}
    if addr != addr_of(k, comp):
        fail('ec address ' + cid)
    notes = {}
    try:
        pc = B38.intermediate_code(pw, lot=lot, sequence=seq, owner_salt=ownersalt)
        notes['bip38_package_1_4_1_intermediate'] = 'agrees' if pc == code else 'DIFFERS: ' + pc
    except Exception as e:  # noqa: BLE001
        notes['bip38_package_1_4_1_intermediate'] = 'FAILS: %s %s' % (type(e).__name__, e)
    try:
        r = B38.create_new_encrypted_wif(code, 'wif-compressed' if comp else 'wif', seed=seedb)
        notes['bip38_package_1_4_1_encrypt'] = 'agrees' if r.get('encrypted_wif') == enc else 'DIFFERS: ' + json.dumps(r)
    except Exception as e:  # noqa: BLE001
        notes['bip38_package_1_4_1_encrypt'] = 'FAILS: %s %s' % (type(e).__name__, e)
    for kk, vv in notes.items():
        if vv != 'agrees':
            findings.append('%s: %s %s' % (cid, kk, vv))
    *_, pkg = check_decrypt(v, cid)
    notes['bip38_package_1_4_1_decrypt'] = pkg
    v['cross_check'] = {'independent_impl': 'intermediate, encrypt, decrypt and confirmation code agree', 'second_decrypt_path': 'agrees', 'bitcoinx_address': 'agrees', **notes}
    extra.append(v)


def h(tag, n):
    return hashlib.sha256(('simplysats-gold/g4/' + tag).encode()).digest()[:n]


# no EC multiply, leading zeros in the private key
add_plain('B38X-01', 'private key with one leading zero byte', bytes.fromhex(own_keys[2][1]), 'TestingOneTwoThree', False)
add_plain('B38X-02', 'private key with one leading zero byte', bytes.fromhex(own_keys[2][1]), 'TestingOneTwoThree', True)
add_plain('B38X-03', 'private key with two leading zero bytes', bytes.fromhex(own_keys[3][1]), 'Satoshi', True)
# EC multiply, compressed (the BIP has no compressed EC vector)
add_ec('B38X-04', 'EC multiply, compressed, no lot/sequence', 'TestingOneTwoThree', h('ec-c-salt', 8), None, None, h('ec-c-seedb', 24), True)
add_ec('B38X-05', 'EC multiply, compressed, with lot/sequence', 'MOLON LABE', h('ec-cl-salt', 4), 263183, 1, h('ec-cl-seedb', 24), True)


# leading zero in passfactor, no lot/sequence: search owner salt (one scrypt per try)
def search_salt():
    for j in range(5000):
        salt = h('pf-lz/%d' % j, 8)
        pf = indep._scrypt(indep._bip38_pass('Satoshi'), salt, 16384, 8, 8, 32)
        if pf[0] == 0 and 0 < int.from_bytes(pf, 'big') < indep.N:
            return j, salt
    fail('no passfactor salt')


j_pf, salt_pf = search_salt()


# leading zero in passfactor with lot/sequence: one scrypt, then search the sequence number
def search_lotseq(salt4):
    pre = indep._scrypt(indep._bip38_pass('MOLON LABE'), salt4, 16384, 8, 8, 32)
    for lot in range(100000, 1048576):
        for seq in range(4096):
            pf = indep.dsha256(pre + salt4 + (lot * 4096 + seq).to_bytes(4, 'big'))
            if pf[0] == 0:
                return lot, seq
    fail('no lot/sequence')


salt_ls = h('pf-lz-lot-salt', 4)
lot_pf, seq_pf = search_lotseq(salt_ls)


def search_seedb(tag, pf_bytes, want):
    pf = int.from_bytes(pf_bytes, 'big')
    for j in range(200000):
        seedb = h('%s/%d' % (tag, j), 24)
        fb = indep.dsha256(seedb)
        k = (pf * int.from_bytes(fb, 'big') % indep.N).to_bytes(32, 'big')
        if want(fb, k):
            return seedb
    fail('no seedb ' + tag)


pf_plain = indep._scrypt(indep._bip38_pass('TestingOneTwoThree'), h('lz-base-salt', 8), 16384, 8, 8, 32)
seed_fb = search_seedb('fb-lz', pf_plain, lambda fb, k: fb[0] == 0 and k[0] != 0)
seed_k = search_seedb('k-lz', pf_plain, lambda fb, k: k[0] == 0 and fb[0] != 0)
seed_k2 = search_seedb('k-lz2', pf_plain, lambda fb, k: k[0] == 0 and k[1] == 0)

add_ec('B38X-06', 'EC multiply: passfactor with a leading zero byte (owner salt found by search j=%d), uncompressed' % j_pf, 'Satoshi', salt_pf, None, None, h('pf-lz-seedb', 24), False)
add_ec('B38X-07', 'EC multiply: passfactor with a leading zero byte, compressed', 'Satoshi', salt_pf, None, None, h('pf-lz-seedb', 24), True)
add_ec('B38X-08', 'EC multiply, lot/sequence: passfactor with a leading zero byte (lot and sequence found by search)', 'MOLON LABE', salt_ls, lot_pf, seq_pf, h('pf-lz-lot-seedb', 24), False)
add_ec('B38X-09', 'EC multiply: factorb with a leading zero byte, uncompressed', 'TestingOneTwoThree', h('lz-base-salt', 8), None, None, seed_fb, False)
add_ec('B38X-10', 'EC multiply: factorb with a leading zero byte, compressed', 'TestingOneTwoThree', h('lz-base-salt', 8), None, None, seed_fb, True)
add_ec('B38X-11', 'EC multiply: final private key with a leading zero byte, uncompressed', 'TestingOneTwoThree', h('lz-base-salt', 8), None, None, seed_k, False)
add_ec('B38X-12', 'EC multiply: final private key with a leading zero byte, compressed', 'TestingOneTwoThree', h('lz-base-salt', 8), None, None, seed_k, True)
add_ec('B38X-13', 'EC multiply: final private key with two leading zero bytes, compressed', 'TestingOneTwoThree', h('lz-base-salt', 8), None, None, seed_k2, True)

wrong = {'id': 'B38X-W1', 'what': 'wrong passphrase must give "Wrong passphrase", not "damaged"',
         'encrypted': official[0]['encrypted'], 'passphrase': 'TestingOneTwoThreee', 'expected': 'wrong passphrase'}
try:
    indep.bip38_decrypt(wrong['encrypted'], wrong['passphrase'])
    fail('wrong passphrase accepted')
except indep.WrongPassphrase:
    pass
damaged_raw = bytearray(indep.b58check_decode(official[0]['encrypted']))
damaged_raw[2] = 0xC8  # reserved multisig bit set
damaged = {'id': 'B38X-W2', 'what': 'a flag byte with reserved bits set is a damaged key, not a wrong passphrase',
           'encrypted': indep.b58check_encode(bytes(damaged_raw)), 'passphrase': 'TestingOneTwoThree', 'expected': 'damaged key'}
try:
    indep.bip38_decrypt(damaged['encrypted'], damaged['passphrase'])
    fail('damaged key accepted')
except indep.WrongPassphrase:
    fail('damaged key reported as wrong passphrase')
except ValueError:
    pass
testnet_like = {'id': 'B38X-W3', 'what': 'a BIP 38 key is network-free; the network rule applies to the WIF a sweep would show, which is always mainnet (0x80) here',
                'expected': 'not a vector; see g4-wif.json refused cases for other-network WIFs'}

common.write_set('g4-bip38-extra.json', {
    'set': 'G4c BIP 38 extra: EC multiply compressed, and the leading-zero set for every fixed-width value',
    'source': [common.src_record('bip38', src)],
    'licence_of_source': 'Produced here from the BIP 38 text (public domain). Own work, MIT, Copyright (c) 2026 RexStarBSV.',
    'how_produced': ('generators/gen_g4_wif_bip38.py. Owner salts and seedb values are SHA-256 of fixed tags (recorded via owner_salt and seedb); '
                     'searches pick the first salt, lot/sequence or seedb that puts a zero byte at the front of passfactor, factorb or the final key. '
                     'Lot numbers come from 100000 upward. Passphrases are NFC as BIP 38 says.'),
    'how_cross_checked': ('generators/indep.py encrypts, decrypts and rebuilds the confirmation code of every entry. A second decrypt path written '
                          'separately (pycryptodome scrypt and AES, bitcoinx keys and addresses; no shared code) decrypts every entry to the same WIF and '
                          'address. The third-party bip38 1.4.1 package was run on every entry; its results are recorded per entry. It FAILS exactly on '
                          'the entries whose final private key has a leading zero byte (and its EC encrypt fails on two more), which is the known '
                          'one-byte-short failure that spec 6.5 describes. Where the package can encrypt, its ciphertext equals ours byte for byte, so '
                          'those entries are confirmed by a third party even where its own decrypt fails.'),
    'rule': ('SimplySats must decrypt each entry to exactly wif and address, keeping every value at its fixed width (32-byte keys, passfactor and factorb; '
             '33-byte passpoint; 24-byte seedb). B38X-W1 must report a wrong passphrase; B38X-W2 a damaged key.'),
    'findings': findings,
}, {'vectors': extra, 'refusals': [wrong, damaged, testnet_like]})
print('G4 ok: %d WIF valid, %d WIF refused, %d BIP38 official, %d BIP38 extra' % (len(wifs), len(bad), len(official), len(extra)))
print('findings:', json.dumps(findings, indent=1))
