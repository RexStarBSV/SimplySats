# Header checkpoint and ladder

The phone proves deposits against block headers it holds and has checked. It does not download the whole header chain
from the genesis block. It ships a recent **checkpoint pack** and a **ladder** that commits to the whole chain below it.

Code: `core/Checkpoints.kt`, `core/HeaderStore.kt`, `core/Difficulty.kt`, `core/OlderHeaders.kt`,
`core/BlockHeader.kt`, `core/ledger/HeaderService.kt`. Resources: `core/src/main/resources/checkpoints/`. Tests:
`ShippedPackTest`, `DifficultyTest`, `OlderHeadersTest`, `HeaderOverTorTest`.

## What ships

| File | Contents |
|---|---|
| `mainnet-975853.bin` | 148 raw 80-byte headers, heights 975,853 to 976,000: 147 of history (so the difficulty of the first new header can be checked) and the checkpoint. `Checkpoints.MAINNET_BASE_HEIGHT` = 975,853. |
| `mainnet-ladder.bin` | 976 hashes of 32 bytes, internal byte order (as in a child's previous-hash field): the header hash at every 1,000th height, from the genesis block (entry 0) to height 975,000 (entry 975), the last rung below the pack. `OlderHeaders` requires `(base - 1) / 1000 == entries - 1`. |
| `mainnet-checkpoint.txt` | Height 976,000; hash `00000000000000000410f3a9b647da18f6421063b9a9a0c34889037d7fddee8f`; the 80-byte header; total chain work from the genesis block `0x016f6ca884a21083c6b94218`; the pack base and count; the SHA-256 of the pack and of the ladder. Read by the tests and the verifier, not by the app. |

The checkpoint is the last multiple of 1,000 at least 1,000 headers below the tip when it was made (tip 977,978 on
2026-12-01).

## New headers

Headers above the pack come from the header sources over Tor: an ElectrumX server (`electrum://sv.electrumr.sv:50002`),
a public Anvil node (`https://anvil.sendbsv.com`) and, if the user added one, the relay bridge. Each source only offers
candidates. `HeaderStore.offer` accepts a header only if it:

- links to the header before it;
- meets its own target (proof of work against its `bits`);
- carries the `bits` the difficulty rule demands (`Difficulty.mainnetBits`, the current BSV rule);
- is past the median time of the eleven before it, and not dated in the future of the phone's clock beyond the allowed
  margin.

The chain with the most total work wins. A source that offers a lighter chain is ignored; a header without proof of work
moves nothing, whichever source sent it. A store holds one lock for every read and write.

Clock checks: a header dated past this phone's clock is flagged, not refused, and gives `CLOCK_BEHIND`; a tip more than
a day old after a sync that reached the sources gives `CLOCK_AHEAD`. Both are advisory and show "Check this phone's
clock." while confirmations still appear.

One clock case does stop new headers, and is told apart so the user knows why. Each pass refuses a source whose claimed
height is past what time allows: a ceiling of the checkpoint height plus one block per ten minutes since the checkpoint,
plus about ten thousand blocks of slack (`HeaderSource.pass`). This caps how much a single reply can make the app fetch.
The same ceiling is time-derived, so a clock set far behind real time (more than the slack, about sixty-nine days)
pulls it below the real tip, and an honest source's height trips it. When that happens and a header the store already
holds is dated well past the clock (so the clock, not the source, is the cause), the pass takes nothing and reports
`FAR_BEHIND` instead of a bare source failure. This gives `CLOCK_FAR_BEHIND`, which tells the user to set the date and
time accurately and retry. A source over-claiming with a correct clock is still refused outright, so the fetch cap
holds either way. The clock-independent fix (far-behind clock just works, leaning on per-batch proof-of-work and the
batch cap instead of the time ceiling) is planned separately.

Accepted headers above the pack are saved in `headers/<network>` (80 bytes each). On start, `HeaderStore.restore`
re-checks linkage, work, time and difficulty; a file cut or changed part way is put back up to the first header that
fails.

## Older blocks

A proof for a transaction below the pack needs a header the phone does not hold. `OlderHeaders` fetches the
1,000-header segment that contains it and accepts the segment only if it links from the ladder hash below to the ladder
hash above. Both ends are fixed by hashes shipped in the app, so a
source cannot make the phone accept a segment that does not link between two rungs.

## Regenerate

1. Get raw headers: consecutive 80-byte headers from height 0 to at least the new checkpoint plus 1,000, over Tor, from
   at least two independent public header sources, compared byte for byte. The file is about 78 MB and is not in the
   repository.
2. Run the generator:

   ```
   ./gradlew --offline :core:writeHeaderPack -PrawHeaders=<raw file> [-Pcheckpoint=<height, a multiple of 1000>]
   ```

   The generator (`core/src/test/kotlin/.../tools/HeaderPackTool.kt`, test scoped, ships in no build) uses the app's
   own `BlockHeader` and `Difficulty`. Before it writes anything it checks every header from the genesis block to the
   checkpoint: the genesis hash, linkage, proof of work against the header's own bits, time (past the median of the
   eleven before, not more than two hours past the file's last header) and difficulty (the original 2,016-block retarget
   below height 478,559, the emergency adjustment until the first block built on 504,031, then the current rule). A
   failure prints `REFUSED` with the height and writes nothing.
3. Set `Checkpoints.MAINNET_BASE_HEIGHT`, the resource name in `Checkpoints.kt`, and the pinned values in
   `DifficultyTest`, `OlderHeadersTest` and `ShippedPackTest`; re-cut the two real-header test fixtures
   (`core/src/test/resources/headers/mainnet-974001-975000.bin`, `mainnet-975001-976000.bin`) from the raw file.
4. Run the independent verifier below.

## The independent verifier

`tools/verify_header_pack.py` is Python with only the standard library. It shares no code with the generator: it
re-derives everything from the header format and the published rules (its own double SHA-256, compact bits, the
2,016-block retarget, the emergency adjustment and the 144-block rule written from the published algorithm).

```
python3 -I tools/verify_header_pack.py <raw file> [resource dir]
python3 -I tools/verify_header_pack.py --selftest <raw file> [resource dir]
```

It checks the genesis hash, linkage, proof of work, bits and time for every header from the genesis block; that the
pack is exactly those headers of the raw chain; that every ladder entry is the hash of its 1,000th header and the count
is right; and the checkpoint hash, header, total work and digests. `--selftest` also feeds it seven corrupted copies and
requires every one to be refused: a flipped byte in the ladder (middle and genesis rung), a ladder one entry short, a
flipped pack byte, a wrong total work, a wrong checkpoint hash and a flipped byte in the raw headers. It takes about 15
seconds.

In the build, `ShippedPackTest` checks that the ladder size, its last entry (against the real header at height
975,000), the pack and the manifest agree with each other and with `Checkpoints`.

## Where the shipped data came from

The raw headers came over Tor from a public ElectrumX server (`blockchain.block.headers`), a second ElectrumX server of
another operator, and a JungleBus block-header list (rebuilt from its fields, each hash checked). The three files were
identical over heights 0 to 977,978. A public block explorer's API gave the hash at every rung and the 148 pack headers,
and its chain work at 976,000 equals the generator's. Every source is untrusted data: what ships is what the checks above
accept, and the ladder is only as good as those checks plus the proof of work of the chain it commits to.
