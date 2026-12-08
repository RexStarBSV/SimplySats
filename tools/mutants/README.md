# Hand-written mutants for the money, key and proof paths

A mutant is one small change to production code in `:core` (an operator flipped, a check weakened or removed, a constant
changed, a branch swapped). The tests that should catch it are run. The mutant is KILLED when at least one test fails for a
reason connected to the change, and SURVIVES when everything passes. A survivor means the tests do not pin that behaviour.

There are 83 mutants in `mutants.tsv`, in four areas: `keys` (seed, BIP 32, addresses, WIF, BIP 38), `spend` (fee, change,
the signed-equals-shown check, selection, held coins), `proofs` (Merkle, headers, difficulty, TSC, BUMP, second operator,
the proven-or-reported decision) and `vault` (lock seal, Argon2id floors, lock-lost gate, Keystore mapping, age, backup
decode, sealed files).

## Run

    python3 tools/mutants/run.py --list                 # check every mutant still matches its file exactly once
    python3 tools/mutants/run.py --only KEY01,SPEND03   # run some
    python3 tools/mutants/run.py --area proofs          # run one area
    python3 tools/mutants/run.py --baseline '*.SomeTest'  # run test selectors on the unchanged copy
    python3 tools/mutants/run.py --clean ...            # delete the copy when done

Python 3 standard library only. It runs `gradle --offline`, so Gradle, the Android toolchain and the offline Gradle home must
already work in your shell (set `GRADLE_USER_HOME` as you normally do). Optional environment variables:
`SIMPLYSATS_MUT_TMP` (the folder for the working copy, default a folder in the system temp directory),
`SIMPLYSATS_MUT_ENV` (a shell file to source before Gradle, for example one that sets up the Android SDK) and
`SIMPLYSATS_MUT_ADMIT` (a command that must succeed before each Gradle run, to wait for free memory).
One mutant takes about one to two minutes (a few take longer when their selectors include slow tests); run them in
batches of about eight.

How it works:

- The tree is copied (no `.git`, no build output) to `mut-work` inside `SIMPLYSATS_MUT_TMP`. A copy that already
  exists is brought up to date file by file, so its build output is kept and only what changed is compiled again. The
  repository and the worktree are never written.
- One mutant is applied to the copy, `gradle --offline --no-daemon :core:compileKotlin :core:test --tests <selectors>` runs
  in it, and the file is put back byte for byte. A mutant whose `find` text no longer occurs exactly once is reported
  STALE and not run. A mutant that does not compile is INVALID (never counted as killed); it must be fixed.
- Killing test names come from the JUnit XML. Read the failure message: a kill must be for a reason connected to the change.
- At the end it asserts that the real files of the mutants and the real `git status` are unchanged.

Columns of `mutants.tsv`: id, area, file (from the repository root), `find` (must occur exactly once), `replace`, the
Gradle test selectors that should kill it, why it matters, and a written reason when the mutant is declared EQUIVALENT.
`\n`, `\t` and `\\` are escapes inside a cell.

## Reading a survivor

1. Read the code and the tests. If the behaviour is real and nothing pins it, write a test (test sources only) that fails on
   the mutant and passes on the real code, add its class to the mutant's selectors, and run the mutant again.
2. If the mutant changes no result that any input can reach, declare it EQUIVALENT in the last column with a reason a
   reviewer can check.
3. Never weaken a mutant, and never change the product, to make a mutant die. If a survivor shows a real product bug,
   stop and report a minimal reproducer.

The test that closes each gap has the mutant's id in its name.

## Result (2026-12-05)

| Area | Mutants | Killed by existing tests | Killed after a new test | Equivalent |
|---|---|---|---|---|
| keys | 15 | 13 | 1 (KEY12) | 1 (KEY10) |
| spend | 22 | 16 | 5 (SPEND02, 06, 09, 15, 17) | 1 (SPEND22) |
| proofs | 23 | 21 | 2 (PROOF21, 22) | 0 |
| vault | 19 | 16 | 3 (VAULT02, 05, 16) | 0 |
| total | 79 | 66 | 11 | 2 |

New tests: `MutationGapsTest`, `MutationGapsLedgerTest`, `MutationGapsProofsTest` and one test in `BackupFormatTest`.

VAULT20 to VAULT23 (2026-12-05, the sealed records of the unlock counters, the scan state and the network choices) were added later and are all killed by `SealedTracesTest`.

Equivalent:

- KEY10 removes the BIP 32 check `IL < n`. It differs only when the left half of an HMAC-SHA512 output is at or above the
  curve order (probability about 2^-127), so no vector exists and no test can reach it without a hash preimage.
- SPEND22 drops the second-`@` test in `PayMailName.parse`. A second `@` always falls in the domain, whose characters are
  limited to letters, digits, dot and hyphen, so the domain check refuses it anyway.
