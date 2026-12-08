# MIT License. Copyright (c) 2026 RexStarBSV.
"""Second, independent implementation of BIP39, BIP32, WIF, P2PKH and BIP38,
written from the BIP texts. It imports nothing from bitcoinx. It uses only the
Python standard library (hashlib for SHA-256, SHA-512, RIPEMD-160 and scrypt;
hmac for HMAC) plus the `cryptography` package for one AES-256 block
operation in BIP38. Elliptic curve arithmetic is pure Python here.
"""
import hashlib
import hmac
import unicodedata

# ---------------------------------------------------------------- secp256k1
P = 2**256 - 2**32 - 977
N = 0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141
GX = 0x79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798
GY = 0x483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8
G = (GX, GY)


def _jac_double(p):
    x, y, z = p
    if y == 0:
        return (0, 0, 0)
    ysq = y * y % P
    s = 4 * x * ysq % P
    m = 3 * x * x % P
    nx = (m * m - 2 * s) % P
    ny = (m * (s - nx) - 8 * ysq * ysq) % P
    nz = 2 * y * z % P
    return (nx, ny, nz)


def _jac_add(p, q):
    if p[2] == 0:
        return q
    if q[2] == 0:
        return p
    x1, y1, z1 = p
    x2, y2, z2 = q
    z1s, z2s = z1 * z1 % P, z2 * z2 % P
    u1, u2 = x1 * z2s % P, x2 * z1s % P
    s1, s2 = y1 * z2s * z2 % P, y2 * z1s * z1 % P
    if u1 == u2:
        if s1 != s2:
            return (0, 0, 0)
        return _jac_double(p)
    h, r = (u2 - u1) % P, (s2 - s1) % P
    h2 = h * h % P
    h3 = h * h2 % P
    u1h2 = u1 * h2 % P
    nx = (r * r - h3 - 2 * u1h2) % P
    ny = (r * (u1h2 - nx) - s1 * h3) % P
    nz = h * z1 * z2 % P
    return (nx, ny, nz)


def _to_affine(p):
    if p[2] == 0:
        return None
    zi = pow(p[2], P - 2, P)
    return (p[0] * zi * zi % P, p[1] * zi * zi * zi % P)


def point_mul(k, pt=G):
    k %= N
    r = (0, 0, 0)
    a = (pt[0], pt[1], 1)
    while k:
        if k & 1:
            r = _jac_add(r, a)
        a = _jac_double(a)
        k >>= 1
    return _to_affine(r)


def point_add(a, b):
    return _to_affine(_jac_add((a[0], a[1], 1), (b[0], b[1], 1)))


def ser_p(pt, compressed=True):
    x, y = pt
    if compressed:
        return bytes([2 + (y & 1)]) + x.to_bytes(32, 'big')
    return b'\x04' + x.to_bytes(32, 'big') + y.to_bytes(32, 'big')


def parse_p(b):
    if len(b) == 33 and b[0] in (2, 3):
        x = int.from_bytes(b[1:], 'big')
        if x >= P:
            raise ValueError('x out of range')
        y2 = (pow(x, 3, P) + 7) % P
        y = pow(y2, (P + 1) // 4, P)
        if y * y % P != y2:
            raise ValueError('not on curve')
        if (y & 1) != (b[0] & 1):
            y = P - y
        return (x, y)
    if len(b) == 65 and b[0] == 4:
        x, y = int.from_bytes(b[1:33], 'big'), int.from_bytes(b[33:], 'big')
        if (y * y - x ** 3 - 7) % P:
            raise ValueError('not on curve')
        return (x, y)
    raise ValueError('bad point encoding')


# ---------------------------------------------------------------- hashes
def sha256(b):
    return hashlib.sha256(b).digest()


def dsha256(b):
    return sha256(sha256(b))


def hash160(b):
    return hashlib.new('ripemd160', sha256(b)).digest()


def hmac512(key, msg):
    return hmac.new(key, msg, hashlib.sha512).digest()


def pbkdf2_sha512(password, salt, iterations, dklen=64):
    """PBKDF2-HMAC-SHA512 written out by hand (RFC 8018), one block is enough for 64 bytes."""
    assert dklen == 64
    u = hmac512(password, salt + b'\x00\x00\x00\x01')
    t = int.from_bytes(u, 'big')
    for _ in range(iterations - 1):
        u = hmac512(password, u)
        t ^= int.from_bytes(u, 'big')
    return t.to_bytes(64, 'big')


# ---------------------------------------------------------------- base58
B58 = '123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz'


def b58encode(b):
    n = int.from_bytes(b, 'big')
    s = ''
    while n:
        n, r = divmod(n, 58)
        s = B58[r] + s
    pad = len(b) - len(b.lstrip(b'\x00'))
    return '1' * pad + s


def b58decode(s):
    n = 0
    for c in s:
        i = B58.find(c)
        if i < 0:
            raise ValueError('bad base58 character')
        n = n * 58 + i
    pad = len(s) - len(s.lstrip('1'))
    body = n.to_bytes((n.bit_length() + 7) // 8, 'big') if n else b''
    return b'\x00' * pad + body


def b58check_encode(b):
    return b58encode(b + dsha256(b)[:4])


def b58check_decode(s):
    raw = b58decode(s)
    if len(raw) < 4 or dsha256(raw[:-4])[:4] != raw[-4:]:
        raise ValueError('bad checksum')
    return raw[:-4]


# ---------------------------------------------------------------- addresses, WIF
def p2pkh_address(pubkey_bytes, version=0x00):
    return b58check_encode(bytes([version]) + hash160(pubkey_bytes))


def priv_to_pub(k, compressed=True):
    return ser_p(point_mul(k), compressed)


def wif_encode(k_bytes, compressed=True, version=0x80):
    assert len(k_bytes) == 32
    return b58check_encode(bytes([version]) + k_bytes + (b'\x01' if compressed else b''))


def wif_decode(s):
    raw = b58check_decode(s)
    if len(raw) == 33:
        out = raw[0], raw[1:], False
    elif len(raw) == 34 and raw[33] == 1:
        out = raw[0], raw[1:33], True
    else:
        raise ValueError('bad WIF length or compression flag')
    if not 0 < int.from_bytes(out[1], 'big') < N:
        raise ValueError('private key not in 1..n-1')
    return out


# ---------------------------------------------------------------- BIP39
def load_wordlist(path):
    with open(path, encoding='utf-8') as f:
        words = [w.strip() for w in f if w.strip()]
    assert len(words) == 2048
    return words


def entropy_to_mnemonic(ent, words):
    assert len(ent) in (16, 20, 24, 28, 32)
    cs = len(ent) * 8 // 32
    bits = int.from_bytes(ent, 'big') << cs | (sha256(ent)[0] >> (8 - cs))
    total = len(ent) * 8 + cs
    out = []
    for i in range(total // 11):
        out.append(words[(bits >> (total - 11 * (i + 1))) & 2047])
    return ' '.join(out)


def mnemonic_to_entropy(mn, words):
    """Returns entropy bytes, or raises ValueError (unknown word, bad length, bad checksum)."""
    ws = mn.split(' ')
    if len(ws) not in (12, 15, 18, 21, 24):
        raise ValueError('word count')
    bits = 0
    for w in ws:
        try:
            idx = words.index(w)
        except ValueError:
            raise ValueError('unknown word: ' + w)
        bits = bits << 11 | idx
    total = len(ws) * 11
    cs = total // 33
    ent = (bits >> cs).to_bytes((total - cs) // 8, 'big')
    if (sha256(ent)[0] >> (8 - cs)) != bits & ((1 << cs) - 1):
        raise ValueError('checksum')
    return ent


def bip39_seed(mnemonic, passphrase=''):
    m = unicodedata.normalize('NFKD', mnemonic).encode('utf-8')
    s = ('mnemonic' + unicodedata.normalize('NFKD', passphrase)).encode('utf-8')
    return pbkdf2_sha512(m, s, 2048)


# ---------------------------------------------------------------- BIP32
HARD = 0x80000000
XPRV = bytes.fromhex('0488ADE4')
XPUB = bytes.fromhex('0488B21E')


class Node:
    """A BIP32 node. k is the private key int or None for a public-only node."""

    def __init__(self, k, pub, chain, depth=0, parent_fp=b'\x00' * 4, index=0):
        self.k, self.pub, self.chain = k, pub, chain
        self.depth, self.parent_fp, self.index = depth, parent_fp, index

    @property
    def pubkey(self):
        return ser_p(self.pub)

    @property
    def fingerprint(self):
        return hash160(self.pubkey)[:4]

    def xpub(self):
        return b58check_encode(XPUB + bytes([self.depth]) + self.parent_fp +
                               self.index.to_bytes(4, 'big') + self.chain + self.pubkey)

    def xprv(self):
        return b58check_encode(XPRV + bytes([self.depth]) + self.parent_fp +
                               self.index.to_bytes(4, 'big') + self.chain + b'\x00' +
                               self.k.to_bytes(32, 'big'))

    def neuter(self):
        return Node(None, self.pub, self.chain, self.depth, self.parent_fp, self.index)

    def ckd(self, i, noncompliant=False):
        """Child key derivation. noncompliant=True serialises the parent private key in a
        hardened step as its minimal big-endian bytes (leading zero bytes dropped), as the
        old library did. Non-hardened steps are identical in both modes."""
        if i >= HARD:
            if self.k is None:
                raise ValueError('hardened child of a public node')
            kb = self.k.to_bytes(32, 'big')
            if noncompliant:
                kb = kb.lstrip(b'\x00')
            data = b'\x00' + kb + i.to_bytes(4, 'big')
        else:
            data = self.pubkey + i.to_bytes(4, 'big')
        I = hmac512(self.chain, data)
        il = int.from_bytes(I[:32], 'big')
        if il >= N:
            raise ValueError('invalid child (IL >= n), use the next index')
        if self.k is not None:
            ck = (il + self.k) % N
            if ck == 0:
                raise ValueError('invalid child (k = 0), use the next index')
            return Node(ck, point_mul(ck), I[32:], self.depth + 1, self.fingerprint, i)
        pt = point_add(point_mul(il), self.pub)
        if pt is None:
            raise ValueError('invalid child (point at infinity), use the next index')
        return Node(None, pt, I[32:], self.depth + 1, self.fingerprint, i)

    def path(self, path, noncompliant=False):
        n = self
        for i in parse_path(path):
            n = n.ckd(i, noncompliant)
        return n


def master(seed):
    I = hmac512(b'Bitcoin seed', seed)
    k = int.from_bytes(I[:32], 'big')
    if k == 0 or k >= N:
        raise ValueError('invalid master key')
    return Node(k, point_mul(k), I[32:])


def parse_path(path):
    steps = path.split('/')
    if steps[0] != 'm':
        raise ValueError('path must start with m')
    out = []
    for s in steps[1:]:
        h = s.endswith("'")
        s = s[:-1] if h else s
        if not s.isdigit():
            raise ValueError('bad path step')
        v = int(s)
        if v >= HARD:
            raise ValueError('index out of range')
        out.append(v + HARD if h else v)
    return out


def parse_extended(s):
    raw = b58check_decode(s)
    if len(raw) != 78:
        raise ValueError('length')
    ver, depth, fp, idx, cc, key = raw[:4], raw[4], raw[5:9], int.from_bytes(raw[9:13], 'big'), raw[13:45], raw[45:]
    if depth == 0 and (fp != b'\x00' * 4):
        raise ValueError('zero depth with non-zero parent fingerprint')
    if depth == 0 and idx != 0:
        raise ValueError('zero depth with non-zero index')
    if ver == XPRV:
        if key[0] != 0:
            raise ValueError('invalid prvkey prefix')
        k = int.from_bytes(key[1:], 'big')
        if not 0 < k < N:
            raise ValueError('private key not in 1..n-1')
        return Node(k, point_mul(k), cc, depth, fp, idx)
    if ver == XPUB:
        if key[0] not in (2, 3):
            raise ValueError('invalid pubkey prefix')
        return Node(None, parse_p(key), cc, depth, fp, idx)
    raise ValueError('unknown extended key version')


# ---------------------------------------------------------------- BIP38
def _aes_ecb(key, block, decrypt=False):
    from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
    c = Cipher(algorithms.AES(key), modes.ECB())
    op = c.decryptor() if decrypt else c.encryptor()
    return op.update(block) + op.finalize()


def _scrypt(pw, salt, n, r, p, dklen):
    return hashlib.scrypt(pw, salt=salt, n=n, r=r, p=p, dklen=dklen, maxmem=64 * 1024 * 1024)


def _xor(a, b):
    return bytes(x ^ y for x, y in zip(a, b))


def _bip38_pass(passphrase):
    return unicodedata.normalize('NFC', passphrase).encode('utf-8')


def bip38_encrypt_plain(k_bytes, passphrase, compressed):
    assert len(k_bytes) == 32
    addr = p2pkh_address(priv_to_pub(int.from_bytes(k_bytes, 'big'), compressed))
    ah = dsha256(addr.encode('ascii'))[:4]
    d = _scrypt(_bip38_pass(passphrase), ah, 16384, 8, 8, 64)
    e1 = _aes_ecb(d[32:], _xor(k_bytes[:16], d[:16]))
    e2 = _aes_ecb(d[32:], _xor(k_bytes[16:], d[16:32]))
    flag = 0xE0 if compressed else 0xC0
    return b58check_encode(b'\x01\x42' + bytes([flag]) + ah + e1 + e2)


def bip38_intermediate(passphrase, ownersalt, lot=None, seq=None):
    """Returns (intermediate_code, passfactor_bytes, ownerentropy, passpoint)."""
    pw = _bip38_pass(passphrase)
    if lot is None:
        assert len(ownersalt) == 8
        ownerentropy = ownersalt
        passfactor = _scrypt(pw, ownersalt, 16384, 8, 8, 32)
        magic = bytes.fromhex('2CE9B3E1FF39E253')
    else:
        assert len(ownersalt) == 4
        ownerentropy = ownersalt + (lot * 4096 + seq).to_bytes(4, 'big')
        prefactor = _scrypt(pw, ownersalt, 16384, 8, 8, 32)
        passfactor = dsha256(prefactor + ownerentropy)
        magic = bytes.fromhex('2CE9B3E1FF39E251')
    pf = int.from_bytes(passfactor, 'big')
    if not 0 < pf < N:
        raise ValueError('passfactor out of range')
    passpoint = ser_p(point_mul(pf), True)
    return b58check_encode(magic + ownerentropy + passpoint), passfactor, ownerentropy, passpoint


def bip38_encrypt_ec(intermediate, seedb, compressed):
    """Printer side. Returns (encrypted_key, generated_address, factorb_bytes)."""
    raw = b58check_decode(intermediate)
    assert len(raw) == 49 and raw[:7] == bytes.fromhex('2CE9B3E1FF39E2')
    lotseq = raw[7] == 0x51
    ownerentropy, passpoint = raw[8:16], raw[16:49]
    assert len(seedb) == 24
    factorb = dsha256(seedb)
    fb = int.from_bytes(factorb, 'big')
    if not 0 < fb < N:
        raise ValueError('factorb out of range')
    gen_pt = point_mul(fb, parse_p(passpoint))
    addr = p2pkh_address(ser_p(gen_pt, compressed))
    ah = dsha256(addr.encode('ascii'))[:4]
    d = _scrypt(passpoint, ah + ownerentropy, 1024, 1, 1, 64)
    ep1 = _aes_ecb(d[32:], _xor(seedb[:16], d[:16]))
    ep2 = _aes_ecb(d[32:], _xor(ep1[8:16] + seedb[16:24], d[16:32]))
    flag = (0x20 if compressed else 0) | (0x04 if lotseq else 0)
    return b58check_encode(b'\x01\x43' + bytes([flag]) + ah + ownerentropy + ep1[:8] + ep2), addr, factorb


class WrongPassphrase(Exception):
    pass


def bip38_decrypt(enc, passphrase):
    """Returns (private key 32 bytes, compressed, address, intermediates dict).
    Every value keeps its fixed width: keys are always 32 bytes."""
    raw = b58check_decode(enc)
    if len(raw) != 39:
        raise ValueError('length')
    pw = _bip38_pass(passphrase)
    flag, ah = raw[2], raw[3:7]
    compressed = bool(flag & 0x20)
    inter = {}
    if raw[:2] == b'\x01\x42':
        if flag & 0xC0 != 0xC0 or flag & 0x1F:
            raise ValueError('bad flag byte')
        d = _scrypt(pw, ah, 16384, 8, 8, 64)
        k = _xor(_aes_ecb(d[32:], raw[7:23], True), d[:16]) + _xor(_aes_ecb(d[32:], raw[23:39], True), d[16:32])
        kint = int.from_bytes(k, 'big')
        if not 0 < kint < N:
            raise WrongPassphrase()
    elif raw[:2] == b'\x01\x43':
        if flag & 0xC0 or flag & 0x1B:
            raise ValueError('bad flag byte')
        lotseq = bool(flag & 0x04)
        ownerentropy = raw[7:15]
        if lotseq:
            prefactor = _scrypt(pw, ownerentropy[:4], 16384, 8, 8, 32)
            passfactor = dsha256(prefactor + ownerentropy)
        else:
            passfactor = _scrypt(pw, ownerentropy, 16384, 8, 8, 32)
        pf = int.from_bytes(passfactor, 'big')
        passpoint = ser_p(point_mul(pf), True)
        d = _scrypt(passpoint, ah + ownerentropy, 1024, 1, 1, 64)
        dec2 = _xor(_aes_ecb(d[32:], raw[23:39], True), d[16:32])
        ep1 = raw[15:23] + dec2[:8]
        seedb = _xor(_aes_ecb(d[32:], ep1, True), d[:16]) + dec2[8:16]
        factorb = dsha256(seedb)
        kint = pf * int.from_bytes(factorb, 'big') % N
        k = kint.to_bytes(32, 'big')
        inter = {'passfactor': passfactor.hex(), 'passpoint': passpoint.hex(),
                 'seedb': seedb.hex(), 'factorb': factorb.hex()}
        if lotseq:
            ls = int.from_bytes(ownerentropy[4:], 'big')
            inter['lot'], inter['sequence'] = ls // 4096, ls % 4096
    else:
        raise ValueError('not a BIP38 key')
    addr = p2pkh_address(priv_to_pub(kint, compressed))
    if dsha256(addr.encode('ascii'))[:4] != ah:
        raise WrongPassphrase()
    return k, compressed, addr, inter
