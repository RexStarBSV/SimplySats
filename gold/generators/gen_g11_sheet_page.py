# MIT License. Copyright (c) 2026 RexStarBSV.
"""G11: the Print ID of a print job and the page seal of every page, for the wallets of g6-seals.json.
Standard library only (hashlib, json). Reads g6-seals.json and g1-simplysats-wallets.json (which wallets use a 25th word)
and writes g11-sheet-page.json. Nothing secret is read or written: only wallet seal codes and fixed test times and bytes.
The picture of a page seal depends on the Inkan engine, so its pixel hashes come from a second step: write the file,
run `gradle :core:writeG11Pixels` (it reads the file and writes a map from anchor to the SHA-256 of the 128x128x3 pixels),
then run this generator again with that map. The Kotlin test checks every hash against the engine.
Usage: python3 -I -B gen_g11_sheet_page.py [pixels.json]"""
import datetime
import hashlib
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.dirname(HERE)

ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'
PRINT_DOMAIN = 'simplysats/print-id/v1'
KIND = 'ss:page'
BASE = datetime.datetime(2026, 12, 5, 9, 30, 0, tzinfo=datetime.timezone.utc)


def inkan_anchor(kind, data):
    k = kind.encode('utf-8')
    return hashlib.sha256(b'inkan/v1\x00' + bytes([len(k)]) + k + data.encode('utf-8')).hexdigest()


def print_id(wallet_ref, when, rnd):
    stamp = when.strftime('%Y-%m-%dT%H:%M:%SZ')
    text = '%s\nwallet=%s\ntime=%s\nrandom=%s' % (PRINT_DOMAIN, wallet_ref or 'none', stamp, rnd.hex())
    bits = int.from_bytes(hashlib.sha256(text.encode('utf-8')).digest()[:5], 'big')
    chars = ''.join(ALPHABET[(bits >> (5 * i)) & 31] for i in range(7, -1, -1))
    return chars[:4] + '-' + chars[4:], text


def page_data(pid, page, count, wallet_ref):
    ref = wallet_ref[3:] if wallet_ref else '-'
    assert wallet_ref is None or (wallet_ref.startswith('ik1') and len(ref) == 16), wallet_ref
    return '%s|%d|%d|%s' % (pid.replace('-', ''), page, count, ref)


pixels = json.load(open(sys.argv[1], encoding='utf-8')) if len(sys.argv) > 1 else {}


def with_pixels(row):
    if pixels:
        row['pixels_sha256'] = pixels[row['anchor']]
    return row


g6 = json.load(open(os.path.join(OUT, 'g6-seals.json'), encoding='utf-8'))
g1 = json.load(open(os.path.join(OUT, 'g1-simplysats-wallets.json'), encoding='utf-8'))
uses_25th = {w['id']: bool(w['passphrase']) for w in g1['wallets']}

prints = []
for n, row in enumerate(g6['seals']):
    wid = row['wallet']
    code = row['wallet_short_code']
    assert inkan_anchor('account', row['account_pubkey_hex']) == row['wallet_anchor'], wid
    assert code == 'ik1' + row['wallet_anchor'][:16], wid
    ref = None if uses_25th[wid] else code
    when = BASE + datetime.timedelta(seconds=3601 * n)
    rnd = hashlib.sha256(('simplysats print id gold %d' % n).encode()).digest()[:8]
    pid, text = print_id(ref, when, rnd)
    count = 3 if uses_25th[wid] else 2
    pages = []
    for page in range(1, count + 1):
        data = page_data(pid, page, count, ref)
        pages.append(with_pixels({'page': page, 'of': count, 'data': data, 'anchor': inkan_anchor(KIND, data), 'short_code': 'ik1' + inkan_anchor(KIND, data)[:16]}))
    prints.append({
        'wallet': wid,
        'wallet_ref': ref,
        'time_utc': when.strftime('%Y-%m-%dT%H:%M:%SZ'),
        'time_millis': int(when.timestamp()) * 1000,
        'random_hex': rnd.hex(),
        'print_id_input': text,
        'print_id': pid,
        'pages': pages,
    })

extra = []
for page, count in ((1, 1), (1, 24), (24, 24)):
    pid = prints[0]['print_id']
    data = page_data(pid, page, count, prints[0]['wallet_ref'])
    extra.append(with_pixels({'print_id': pid, 'page': page, 'of': count, 'wallet_ref': prints[0]['wallet_ref'], 'data': data, 'anchor': inkan_anchor(KIND, data)}))

receive_cards = []
for n, row in enumerate(g6['seals']):
    when = BASE + datetime.timedelta(seconds=3601 * n + 1800)
    rnd = hashlib.sha256(('simplysats receive card gold %d' % n).encode()).digest()[:8]
    pid, text = print_id(None, when, rnd)
    data = page_data(pid, 1, 1, None)
    receive_cards.append(with_pixels({
        'wallet': row['wallet'], 'wallet_ref': None, 'time_utc': when.strftime('%Y-%m-%dT%H:%M:%SZ'),
        'time_millis': int(when.timestamp()) * 1000, 'random_hex': rnd.hex(), 'print_id_input': text, 'print_id': pid,
        'page': 1, 'of': 1, 'data': data, 'anchor': inkan_anchor(KIND, data),
    }))

doc = {
    'header': {
        'set': 'G11 sheet page: the Print ID of a print job and the page seal of each page',
        'source': [{'title': 'Inkan Standard anchor: SHA-256("inkan/v1\\u0000" || u8(len(kind)) || kind || data), data is UTF-8 text', 'licence': 'Apache-2.0 engine under inkan/, vectors CC0'}],
        'licence_of_source': 'Own work, MIT. Wallet seal codes come from g6-seals.json; which wallets use a 25th word comes from g1-simplysats-wallets.json.',
        'derivation': {
            'print_id': 'SHA-256 of the UTF-8 text "simplysats/print-id/v1" LF "wallet=" ref LF "time=" UTC time to the second LF "random=" 8 random bytes in hex; the first 5 bytes are read as 40 bits, 5 bits per character of the alphabet ' + ALPHABET + ', printed XXXX-XXXX. ref is the wallet seal short code, or "none" for a wallet with a 25th word (its seal is never printed).',
            'page_seal': 'Inkan seal of kind "ss:page" over the UTF-8 data "ID|n|m|ref": ID is the 8-character Print ID in upper case without its hyphen, n and m are the page number and the page count in decimal with no padding, ref is the 16 lower-case hex characters of the wallet seal short code after "ik1", or "-" when no wallet seal is printed. The anchor is the 32 bytes of the Inkan digest; the picture is the Inkan seal of that kind and anchor.',
            'secrets': 'None: no word, key, passphrase or xpub is an input. The Print ID is not a secret and is not needed to restore. Nothing is stored.',
        },
        'receive_card': 'A receive card prints no wallet seal and is handed to payers, so its Print ID and page seal use "-" for the wallet for every wallet: the card carries no link to the wallet.',
        'pixels': 'pixels_sha256 is the SHA-256 of the 128 by 128 by 3 channel bytes (row-major, 0..255) the Inkan engine renders for the anchor and the kind ss:page, as in g6-seals.json.',
        'how_cross_checked': 'This generator uses only hashlib and the byte layout of the Inkan anchor; the Kotlin test reproduces every Print ID and anchor through the app code and the Inkan engine. The anchor of any row also equals printf \'inkan/v1\\0\\007ss:page<data>\' | sha256sum.',
        'print_id_text': 'XXXX-XXXX: 8 upper-case characters of ABCDEFGHJKLMNPQRSTUVWXYZ23456789 in two groups of 4 joined by a hyphen. Bits: the first 5 bytes of the digest read big-endian as 40 bits, 5 bits per character, most significant first. Time: UTC, YYYY-MM-DDTHH:MM:SSZ (seconds, no fraction). Random: 8 bytes as lower-case hex. Lines are separated by LF with no trailing LF.',
        'reason': 'Since 2026-12-05 every paper backup page is individually marked, so copies and pages can be told apart and a page whose Print ID or page number was changed shows. From 2026-12-05 (not yet released) the page seal has the short namespaced kind ss:page (BRC-145 form) and the short data ID|n|m|ref, so little has to be typed into the Inkan Checker.',
        'date': '2026-12-05',
    },
    'prints': prints,
    'extra_pages': extra,
    'receive_cards': receive_cards,
}
path = os.path.join(OUT, 'g11-sheet-page.json')
with open(path, 'w', encoding='utf-8') as f:
    json.dump(doc, f, ensure_ascii=False, indent=1)
    f.write('\n')
print('wrote', path)
