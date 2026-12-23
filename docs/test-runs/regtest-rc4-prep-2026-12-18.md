# Regtest run, rc4 preparation, 2026-12-18

Real SV Node 1.2.2 and ElectrumX 1.20.2 in one throwaway container with no network (six-plus test classes), source `rc4-prep-1217`.

Run 1, source 907269e1 (full set, one Gradle group plus the reorg test):
- RegtestSplitSweepTest 3 of 3 passed, RegtestSweepTest 1, RegtestSendTest 1, RegtestPaperTest 1, RegtestOwnWalletTest 1, RegtestTest 1 passed.
- RegtestElectrumSweepTest: standard words (receive and change) passed; old words failed twice, with
  "expected 60000000 but was 40000000" (the coin at receive index 33 was never asked for). The rerun saw 80000000 because the first
  attempt's coins were still on the node. The tap log shows no request for the index 33 script at all.
- Cause: a test expectation, not product code. The scan window is 30 past the last used address (GAPS[0] = 30), and the test used index 0
  as the only used receive address, so index 33 is outside the window by design.

Fix, commit ca312ffa (test only): the old-words coins are at receive 10, receive 33 and change 2. Index 10 is inside the first window, which
moves the window to 41 and reaches 33.

Run 2, source ca312ffa, RegtestElectrumSweepTest only: 2 of 2 passed (old words 134.6 s, standard words 55.0 s), container removed, no leftover processes.
