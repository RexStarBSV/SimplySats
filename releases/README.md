# Release records

`signing-certificate.sha256.txt` in this folder holds the SHA-256 of the release signing certificate, pinned once after the keystore was made; the release tool refuses any APK signed with another certificate.

A release's folder is added to the repository with the following release (until then its records are on the release page). One folder per release, named by the version (no `v` prefix), holding the public records of that release: the seal files (`*.inkan.json` and `*.inkan.png`), `SHA256SUMS`, `signing-certificate.sha256.txt` and `RELEASE.txt`.
The APKs are not here. They are only on the [release page](https://github.com/RexStarBSV/SimplySats/releases).
To verify, hash the downloaded APK and compare it with `SHA256SUMS`, check the signing certificate against `signing-certificate.sha256.txt`, and compare the seal's `ik1` code with the sidecar.
Step by step: [Installing SimplySats](../docs/guide/install.md).

Every file in a release folder has a line in `gold/FORMAT-LEDGER.md` ("Vendored vectors and past release records"), and `StorageGoldTest` fails if one is missing or changed. When a release's folder is added, add its lines in the same commit.
