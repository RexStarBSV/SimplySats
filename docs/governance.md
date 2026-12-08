# Governance roadmap

SimplySats is maintained today by one person, under the name RexStarBSV. One person writes, reviews and releases
it, which is a single point of failure for decisions and for release signing. This page says what limits that risk
now and how control is meant to spread. It is a plan, not a promise of dates.

## What protects you today

- **MIT licence.** Anyone may read, build, fork and continue the project.
- **No server of ours.** The app does not depend on the maintainer being around.
- **Standard formats.** Recovery words follow BIP39 and the encrypted backup uses the age format, so your coins
  do not depend on this app.
- **Reproducible builds.** Anyone can build a release from its source and compare it with the published APK. Apart
  from the signing block, the files should match.
- **Frozen test vectors** for keys, backups and signing run with the tests.

## The path

| Phase | Goal | State |
|---|---|---|
| 0 | One maintainer, with the protections above | today |
| 1 | A second set of eyes: independent reviewers and co-maintainers for changes to money, keys, network and signing, with a published review process | not started; outside reviewers are invited during the beta |
| 2 | Shared release authority: a release is approved by several maintainers, and no one person holds the signing key alone | not designed yet |
| 3 | Formal stewardship: a maintainers' group with defined roles and dated decision records | later |
| 4 | No maintainer-run default infrastructure | already true, and it stays so |

Phase 2 needs care. An Android app is signed with one certificate, and changing it has limits on older Android
versions. A written design and a review come before any claim that release control is shared.

No dates are set yet. They will be added here when they are.

## Money

SimplySats has no revenue: no fee, no paid feature, no subscription, no tip prompt, and no data collected or sold.

## Taking part

Open an issue to review code, report a bug or offer to help maintain. Report a security problem privately, as the
README says.
