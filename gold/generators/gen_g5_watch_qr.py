# MIT License. Copyright (c) 2026 RexStarBSV.
"""G5: the exact strings the watch-only xpub QR, the receive address QR and the opt-in xprv QR
carry, for G1 wallets, and what the paper sheet must never contain.
Reads g1-simplysats-wallets.json (run gen_g1_bip39.py first). Usage: gen_g5_watch_qr.py"""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common  # noqa: E402
import indep  # noqa: E402

g1 = json.load(open(os.path.join(common.OUT, 'g1-simplysats-wallets.json'), encoding='utf-8'))
by = {w['id']: w for w in g1['wallets']}
PATH_LINE = "BIP39  m/44'/0'/0'  P2PKH  gap 20  BSV"
sheets = []
for wid in ('W24-B', 'W24-D', 'W12-A'):
    w = by[wid]
    # Recompute from the words with the independent implementation, so G5 does not just copy G1.
    seed = indep.bip39_seed(w['words'], w['passphrase'])
    m = indep.master(seed)
    acct = m.path("m/44'/0'/0'")
    xpub, xprv = acct.neuter().xpub(), acct.xprv()
    addr0 = indep.p2pkh_address(acct.ckd(0).ckd(0).pubkey)
    if (xpub, xprv, addr0) != (w['account_xpub'], w['account_xprv'], w['receive_m_44h_0h_0h_0_i'][0]):
        sys.exit('DISAGREEMENT with G1 for ' + wid)
    node = indep.parse_extended(xpub)
    if node.depth != 3 or node.index != 0x80000000 or node.pubkey.hex() != w['account_pubkey_hex']:
        sys.exit('xpub shape ' + wid)
    ws = w['words'].split(' ')
    sheets.append({
        'wallet': wid,
        'word_count': len(ws),
        'passphrase_used': bool(w['passphrase']),
        'qr': {
            'watch_only_xpub': {'payload': xpub, 'payload_bytes_utf8': len(xpub.encode()), 'must_decode_to': 'exactly payload, no prefix, no URI, no trailing newline'},
            'receive_address': {'payload': addr0, 'receive_index': 0, 'must_decode_to': 'exactly payload, no prefix, no URI, no trailing newline'},
            'opt_in_account_xprv': {'payload': xprv, 'printed_only_when': 'opt-in printing, typed confirmation (decision 2026-12-01)'},
        },
        'printed_text': {
            'path_line': PATH_LINE, 'path': "m/44'/0'/0'", 'word_count': str(len(ws)),
            'passphrase_used': 'yes' if w['passphrase'] else 'no',
        },
        'seal_inputs_for_slice_12': {
            'wallet_seal': {'kind': 'account', 'data_utf8': w['account_pubkey_hex']},
            'receive_address_seal': {'kind': 'address', 'data_utf8': addr0},
        },
        'must_never_appear_on_the_standard_sheet': {
            'full_phrase': w['words'],
            'any_run_of_3_consecutive_words': [' '.join(ws[i:i + 3]) for i in range(len(ws) - 2)],
            'seed_hex': seed.hex(), 'master_xprv': m.xprv(), 'account_xprv': xprv,
            'passphrase': w['passphrase'] if w['passphrase'] else None,
        },
        'must_never_appear_on_any_sheet': {'passphrase': w['passphrase'] if w['passphrase'] else None},
    })

common.write_set('g5-watch-only-qr.json', {
    'set': 'G5 Watch-only QR and paper sheet contents',
    'source': [{'title': 'SimplySats spec sections 5.1, 8.2, 8.3 and the decisions of 2026-12-01 (paper print layout, opt-in printing)', 'licence': 'own document'},
               common.src_record('bip32')],
    'licence_of_source': 'Own work, MIT, Copyright (c) 2026 RexStarBSV. Values come from g1-simplysats-wallets.json.',
    'how_produced': 'generators/gen_g5_watch_qr.py, recomputing each value from the words with generators/indep.py.',
    'how_cross_checked': 'Each payload equals the G1 value, which bitcoinx and indep.py already agree on. The xpub parses back to depth 3, child 0\' and the account public key.',
    'format_decision': ('The spec says each QR "decodes to exactly the xpub / address shown" and does not fix a wrapper. Proposed and used here: the plain '
                        'Base58 xpub string (version 0488B21E) and the plain Base58 P2PKH address, ASCII, nothing before or after. No URI scheme, no '
                        'amount, no label, no checksum wrapper. The opt-in xprv QR is the plain account xprv. QR version, error-correction level and '
                        'module size are layout choices and not gold: the test decodes the rendered QR and compares the text, it never compares pixels. '
                        'Any later wrapper is a new format version in the ledger; the plain forms stay readable.'),
    'rule': ('The rendered standard sheet (text and every QR, decoded) must contain each must_never_appear_on_the_standard_sheet value nowhere. '
             'Single words are not checked alone because ordinary English on the sheet can match a word. The passphrase never appears on any sheet.'),
}, {'sheets': sheets})
print('G5 ok: %d sheets' % len(sheets))
