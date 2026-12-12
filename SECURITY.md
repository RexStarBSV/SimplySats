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

## Supported versions

The latest release, and the latest release candidate while it is the newest build. Fixes are made on the main line and
published as a new release. An old build is not patched.

## Problems that are not security issues

A wrong word in a translation, a screen that is hard to read or a feature you would like: open an ordinary issue.
