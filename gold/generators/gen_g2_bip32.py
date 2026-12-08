# MIT License. Copyright (c) 2026 RexStarBSV.
"""G2: the official BIP 32 test vectors 1 to 5, parsed from the BIP text and checked
with two implementations. Usage: gen_g2_bip32.py <source dir>"""
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bitcoinx  # noqa: E402
import common  # noqa: E402
import indep  # noqa: E402

src = sys.argv[1]
text = open(os.path.join(src, 'bip-0032.mediawiki'), encoding='utf-8').read()
tv = text[text.index('==Test Vectors=='):text.index('==Acknowledgements==')]
blocks = re.split(r'===Test vector (\d)===', tv)[1:]
vectors, invalid = [], []
agree = True
for num, body in zip(blocks[0::2], blocks[1::2]):
    num = int(num)
    if num == 5:
        for line in body.splitlines():
            m = re.match(r'\* (\S+) \((.+)\)$', line.strip())
            if not m:
                continue
            key, reason = m.groups()
            try:
                indep.parse_extended(key)
                ind = 'accepted'
            except Exception as e:  # noqa: BLE001
                ind = 'rejected: ' + str(e)
            try:
                bitcoinx.bip32_key_from_string(key)
                bx = 'accepted'
            except Exception as e:  # noqa: BLE001
                bx = 'rejected: ' + type(e).__name__ + ' ' + str(e)
            invalid.append({'key': key, 'reason': reason, 'expected': 'reject',
                            'independent_impl': ind, 'bitcoinx': bx})
            if ind == 'accepted':
                agree = False
        continue
    seed = re.search(r'Seed \(hex\): ([0-9a-f]+)', body).group(1)
    chains = []
    for m in re.finditer(r'\* Chain (\S+)\n\*\* ext pub: (\S+)\n\*\* ext prv: (\S+)', body):
        path = m.group(1).replace('<sub>H</sub>', "'")
        chains.append({'path': path, 'xpub': m.group(2), 'xprv': m.group(3)})
    note = None
    nm = re.search(r'These vectors test[^\n]*', body)
    if nm:
        note = re.sub(r'\[(\S+) ([^\]]+)\]', r'\2 (\1)', nm.group(0))
    mi = indep.master(bytes.fromhex(seed))
    mb = common.bx_master(bytes.fromhex(seed))
    for c in chains:
        ni = mi.path(c['path'])
        nb = common.bx_path(mb, c['path'])
        ok = (ni.xprv() == c['xprv'] and ni.neuter().xpub() == c['xpub'] and
              nb.to_extended_key_string() == c['xprv'] and common.bx_xpub(nb) == c['xpub'])
        c['both_implementations_match'] = ok
        agree &= ok
    v = {'vector': num, 'seed_hex': seed, 'chains': chains}
    if note:
        v['bip_note'] = note
    vectors.append(v)

# BIP 32 test vector 5 lists one key per line; bitcoinx is a library check, not the gate.
bx_misses = [i['key'] for i in invalid if i['bitcoinx'] == 'accepted']
header = {
    'set': 'G2 BIP 32 official test vectors 1 to 5',
    'source': [common.src_record('bip32', src)],
    'licence_of_source': 'BSD-2-Clause (BIP 32 text). Copying these vectors into an MIT repo is allowed; keep this header.',
    'how_produced': 'Parsed from the "Test Vectors" section of the BIP text by generators/gen_g2_bip32.py. Paths use \' for hardened (the BIP writes a subscript H).',
    'how_cross_checked': ('Every chain of vectors 1 to 4 derived from the seed by two implementations: bitcoinx 0.9 and '
                          'generators/indep.py (written from the BIP text, pure Python EC). Both reproduce every xprv and xpub: '
                          + str(agree) + '. Vector 5: the independent implementation rejects all '
                          + str(len(invalid)) + ' keys. bitcoinx accepts ' + str(len(bx_misses))
                          + ' of them (recorded per key under bitcoinx); SimplySats must reject all, as the BIP requires.'),
    'rule': 'SimplySats must reproduce every xprv and xpub in vectors 1 to 4 and reject every key in vector 5.',
}
common.write_set('g2-bip32-official.json', header, {'vectors': vectors, 'vector5_invalid_keys': invalid})
if not all(not i['independent_impl'].startswith('accepted') for i in invalid):
    sys.exit('independent implementation accepted an invalid key')
if not agree:
    sys.exit('disagreement')
