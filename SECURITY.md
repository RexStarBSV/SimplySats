# Security policy

## Reporting a problem

Report a security problem **privately**, through GitHub's private vulnerability reporting on this repository (Security,
then Report a vulnerability). Please do not open a public issue or pull request for it.

If you cannot use private reporting, email the project at **SimplySats@protonmail.com**, or the author, RexStarBSV, at
**RexStarBSV@protonmail.com**. Email is not encrypted, so send only enough to describe the problem.

Include the version or commit, what you found, how to reproduce it, and what you think it allows. A short test or a
description of the steps is enough.

**Never send recovery words, private keys, a PIN or password, or a backup file that holds real coins.** Use a test wallet
with a tiny amount, or made-up data.

## What is in scope

- The app: keys, the lock, the backup file, spending, the checks before a payment, restore, and the network traffic.
- The release files: signatures, seals and the build instructions in `docs/reference/`.
- The documentation, where it says something the app does not do.

Not in scope: a phone that is already controlled by malware or by someone who knows your PIN, and the public servers the
app asks, which are run by others. What the app does and does not defend against is written down in the
[security model](docs/guide/security-model.md).

For the release candidate, a bug bounty may apply: see the scope and exclusions in the [rc4 release notes](docs/release-notes/0.1.0-rc4.md).

## Supported versions

The latest release, and the latest release candidate while it is the newest build. Fixes are made on the main line and
published as a new release. An old build is not patched.

## Automated code scanning, and what it does not cover

CodeQL runs on this repository on every push and pull request to `main`, and weekly
(`.github/workflows/codeql.yml`). It covers **Python**, **Rust**, and the Kotlin in **`:core`** and
**`:inkan`**, roughly 32,000 lines, holding the keys, the signing, the wire formats, the seals and
the backup.

**`:app` is not scanned.** Those 10,000 lines are the Android screens. CodeQL can only analyse
Kotlin by observing a real build, and any build that reaches `:app` runs `checkTorToolchain`, which
refuses on a machine without the pinned Rust toolchain, cargo-ndk, the three Android Rust targets and
the vendored crates. A CI runner has none of them, and the guard is right to refuse. Giving the
runner that toolchain, or letting CI past the guard, are both changes worth deciding on their own
rather than slipping in; until one is made, this is a known gap and is written here so it is not
mistaken for coverage.

Scanning is a net, not a proof. It is not a substitute for reading the code, and a clean scan is not
a claim that the app is free of defects.

## Problems that are not security issues

A wrong word in a translation, a screen that is hard to read or a feature you would like: open an ordinary issue.
