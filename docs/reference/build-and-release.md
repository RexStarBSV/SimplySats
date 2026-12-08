# Building, reproducibility and releases

## What you need

| Tool | Version |
|---|---|
| JDK | 17 |
| Gradle | 8.7, through the wrapper (`distributionSha256Sum` pinned) |
| Android SDK | platform 34 (compileSdk and targetSdk 34, minSdk 24) |
| Android NDK | r27.3.13750724 |
| Rust | 1.97.1, pinned by `tor-shim/rust-toolchain.toml`, installed once with rustup (see below) with the targets `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android` |
| cargo-ndk | 4.1.2 |
| Go (only to rebuild the decryption tool) | 1.27.4 |

Install the pinned Rust toolchain once, online, before the first offline build (rustup 1.29 or newer):

```bash
rustup toolchain install 1.97.1 --profile minimal -t aarch64-linux-android -t armv7-linux-androideabi -t x86_64-linux-android
```

`--offline` of Gradle and cargo does not cover rustup, which would download a missing toolchain by itself. The build sets
`RUSTUP_AUTO_INSTALL=0` for every cargo and rustc it starts (a cargo or rustc you run by hand in `tor-shim/` is not covered), so on a machine without the toolchain it fails with
"toolchain '1.97.1-...' is not installed" instead of fetching it.

Kotlin 1.9.24, Android Gradle Plugin 8.5.2, Compose BOM 2024.06.00, Bouncy Castle 1.78.1, CameraX 1.3.4, ZXing 3.5.3,
Arti 0.44.0.

## Modules

- `:core`: pure JVM Kotlin. Keys, transactions, proofs, headers, wire formats, scan, spreader, vault rules, view models.
  Every money rule is tested here, with no phone.
- `:app`: Compose screens, the Android Keystore, the camera, the Tor service, printing.
- `:inkan`: the Inkan seal engine, vendored unchanged.
- `tor-shim/`: the Rust crate that compiles Arti into `libsimplysats_tor.so`.

## Build

```bash
./gradlew assembleRelease                         # first build, online: fills the Gradle cache
./gradlew --offline clean check assembleRelease   # every build after that
```

A release is built in two passes, one without the signing key and one with it (`release-signing.md`), never with plain
`clean check assembleRelease` while the key is present. The Rust build, the Rust tests, the notices check and every unit test refuse to
run while `signing.properties` or a signing variable is present.

Gradle's dependency verification is on: every artifact's SHA-256 is pinned in `gradle/verification-metadata.xml` and a
file that differs is refused. After a dependency change, regenerate the file online with
`--write-verification-metadata sha256` over `check assembleRelease assembleDebug lint test`.

### The Tor library

`:app:buildTorShim` runs, from `tor-shim/`:

```
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -P 24 -o <build>/tor-jniLibs build --offline --locked --release
```

with `CARGO_INCREMENTAL=0`, the variables that change what cargo or the C compiler produce removed from its environment (`RUSTFLAGS`, `CARGO_ENCODED_RUSTFLAGS`, `CARGO_PROFILE_*`, `RUSTC_WRAPPER`, `LIBSQLITE3_FLAGS`, `CFLAGS*` and the like) and `RUSTFLAGS` set to `--remap-path-prefix` for `$CARGO_HOME` (to `/cargo`), `tor-shim/`
(to `/tor-shim`) and any vendored source directory named in `$CARGO_HOME/config.toml` (to `/vendor`), so the bytes do
not depend on where the build ran. The crates of `tor-shim/Cargo.lock` come from one place only, a vendored directory: run `cd tor-shim && cargo vendor --locked <dir>` once and
set the source replacement it prints in `$CARGO_HOME/config.toml`. `:app:checkTorToolchain` fails on any other way (a registry cache gives
different library bytes: the compiler writes the source paths into it), and cargo checks every vendored file against `Cargo.lock`. The build starts cargo
with only `PATH`, `HOME`, `USER`, `LOGNAME`, `CARGO_HOME`, `RUSTUP_HOME`, the Android SDK and NDK variables, `JAVA_HOME`, the temporary-folder variables and `LANG`/`LC_ALL`.

- `:app:checkTorToolchain` runs first, writes `build/tor-toolchain.txt` (rustc with its commit and host, cargo-ndk, the NDK, the crate source with the hash of `Cargo.lock`, Gradle, the JVM and the Android build-tools that built) and fails the build unless `rustc` is the version in `tor-shim/rust-toolchain.toml`, the three
  Android targets are installed, the NDK (`ANDROID_NDK_HOME`, else the newest under the SDK) is r27.3.13750724 and `cargo ndk
  --version` says 4.1.2. The versions it saw are an input of the build, so a changed tool rebuilds the library. While a signing input is present (pass 2) it starts no program. In pass 1 every program it starts has the signing and cargo-changing variables removed.
- `:app:checkTorLibs` (a dependency of `preBuild`) fails the build when a library is missing, too small, not ELF,
  built for another processor, or lacks the JNI entry points. No variant builds without it.
- `:app:checkApkTorLibs` opens the APKs this build wrote (not older files left in the output folders) and checks the library
  for each ABI, and that `assets/legal/LICENSE`, `NOTICE` and `THIRD-PARTY-NOTICES` are in the APK and equal the files of the
  repository, and that the age licences are in `assets/decrypt/`.
- Gradle runs the Rust build, the Rust tests, the Python tool tests and every unit test with all `SIMPLYSATS_*` variables
  removed from their environment (only the regtest rig, the gold writer and the tools' opt-in pass), so no build script,
  procedural macro or test sees a release key.
- `:app:cargoTestTorShim` runs the shim's own tests on the host.
- At run time a missing library fails closed: Tor reports unavailable and traffic that needs Tor is refused.

Debug and release APKs carry the same release-profile library (`strip = true`, `opt-level = "s"`).

### Checks in `check`

| Task | What it enforces |
|---|---|
| `:core:test` | every unit test and every gold vector (needs a 1 GiB test heap for scrypt at logN 18) |
| `checkHeaders` | the MIT header in every `.kt`, `.kts` and `.xml` source and the build scripts; exceptions only by name in `gradle/third-party-files.txt` |
| `checkLicences` | every shipped dependency's licence (from its POM, including `desugar_jdk_libs` of the desugaring configuration) is on the allowed list and named in NOTICE; the GPL-2.0 with Classpath Exception licence is allowed only for `desugar_jdk_libs`; NOTICE and `THIRD-PARTY-NOTICES` name desugar_jdk_libs and libyuv; `inkan/LICENSE` is Apache-2.0 and `inkan/NOTICE` exists |
| `checkThirdPartyNotices` | `tools/third_party_notices.py --check`: every Rust crate that reaches the Tor library has a licence on the script's allow-list (MPL-2.0 only for `option-ext` and `priority-queue`), and `THIRD-PARTY-NOTICES` is what the script writes from `tor-shim/Cargo.lock` |
| `checkChecksums` | every artifact against the verification metadata |
| `checkInkanVendored` | every file under `inkan/` equals its pinned SHA-256 (`gradle/inkan-files.sha256`), and no file was added |
| `:app:checkMergedManifest` | exactly one exported component in the merged release manifest |
| `:app:checkReleaseNoGallery` | the debug screen gallery is absent from release builds |
| `:app:checkReleaseNoExtSocks` | the debug-only external proxy code and its file name are absent from release classes, the merged manifest and release APKs |
| lint | Android lint |

### APKs

A release is two APKs: `simplysats-universal.apk` (arm64-v8a and armeabi-v7a, for phones) and
`simplysats-emulator-x86_64.apk` (emulators only). Debug builds carry all three ABIs. Signing and the release tools:
[Release signing](release-signing.md). The source commit is written into a generated
resource (`git rev-parse HEAD`), a function of the commit only. AGP's dependency info block is off.

## Reproducibility

- No build time in the APK; pinned dependencies; offline build; remapped compiler paths.
- Two clean `assembleRelease` runs of the same commit gave byte-identical unsigned APKs.
- The Tor library gave the same SHA-256 for each ABI from `cargo ndk` in the source folder, from a fresh target folder
  elsewhere (every crate rebuilt), from the Gradle task, and after a comment-only source edit; the library read back out
  of each APK is the same file.
- A signed release has the same contents as an unsigned build of its tag: `tools/compare-apk.py` shows the two files are
  byte-identical outside the signing block (v1 signing is off, so there are no signature files in `META-INF/`).

Two machines: a trial on 2026-12-05 built the same commit on two machines with the same pinned tools. Every entry was
identical except two, `META-INF/version-control-info.textproto` and `resources.arsc`, which both carry the git commit hash
of the checkout the build ran in (More > About shows it). The second machine had built from a copy whose HEAD was not the
release commit. So build from a checkout whose HEAD is the release commit (a clone of the published repository at the
tag), and expect those two entries to match as well. A rebuild on the second machine at the exact release commit has not
been done yet.

To check a release yourself: clone the published repository at the tag, build there with the same tool versions (the exact
versions are in `RELEASE.txt` of the release records), then run `tools/compare-apk.py` on your unsigned APK and the
published one, or compare the Tor library inside each with `sha256sum`. The APK holds the git commit of the checkout it
was built in, so a source archive without `.git` builds "unknown" and can never match.

## The bundled decryption tool

`app/src/main/assets/decrypt/` holds age v1.2.1 (filippo.io/age, BSD-3-Clause), built from its published source with Go
1.27.4, `CGO_ENABLED=0`, `-trimpath`, `-ldflags="-s -w -buildid="`, for `linux/amd64`, `linux/arm64`, `windows/amd64`,
`darwin/amd64` and `darwin/arm64`, with `AGE-LICENSE.txt`, `GO-LICENSES.txt` (the licences of the Go code compiled into the tools) and `SHA256SUMS`:

```
08478d1c18e9d236ea80b0f54541182486a13fb35d9fb21410f5ad747ae1a64a  age-darwin-amd64
62c970eb511e5aaa22a61cc4acd8c950257e640cf26f198e86bab68b3c8b2dde  age-darwin-arm64
f7207713c53f96a54b9b8d264d1c1cf68044facc25df3b1b9649e2a433b67546  age-linux-amd64
b527e1268f732f8f8c8d4e936415cd0628bcc22440df601355ae26717498a084  age-linux-arm64
8ec41fcd54575651c0ce09755c3e2f8fea08a6416539f2130b93ea2ca5b83c99  age-windows-amd64.exe
```

Rebuild and compare (needs network for the module download):

```
tools/build-age.sh [output dir]
```

It prints "identical to the shipped files" when every hash matches. The script pins `GOAMD64=v1`, `GOARM64=v8.0`, `GOFLAGS=`
and `GOTOOLCHAIN=local` so the environment of the person running it cannot change the bytes, and it resolves a relative output
folder against the folder it was run from. `DecryptToolTest` (in `:core`) checks the shipped files against `SHA256SUMS` on every
build. At export the app writes these files, with `AGE-LICENSE.txt`, `GO-LICENSES.txt` and `HOW-TO-OPEN.txt`, into a `simplysats-decrypt` folder the
user picks, reads each back and checks its hash. The release page does not carry them: a second `SHA256SUMS` could not sit
beside the release's own, and the files are in the repository and in the app.

## Releases

Each release carries, for the universal APK and for the emulator APK:

- the signed APK;
- its SHA-256;
- `<apk>.inkan.json`, the sidecar: file name, SHA-256, kind `code`, the full anchor, the `ik1` code, the short code and
  the seal version;
- `<apk>.inkan.png`, the tagged seal image;
- the signing certificate's SHA-256 and the source commit;
- `RELEASE.txt`: the tag, the source commit and the versions of the build tools.

`assembleRelease` is finalised by `sealApks`, which runs `ReleaseSeal` on every APK in `app/build/outputs/apk/release/`,
writes the two sidecar files next to each, reads them back and fails on any difference. The signing key is the app's
identity; it is held by the maintainer and never in the repository. If it were ever lost, users would reinstall and
restore from their words, which restore everything.

The built-in server list is re-checked over Tor before each release, and the pinned keys of `electrum.api.sv` and
`neptune.api.sv` measured again.

## Verifying a release

On a computer, before installing:

1. **Hash.** `sha256sum <apk>` (Linux), `shasum -a 256 <apk>` (macOS) or `certutil -hashfile <apk> SHA256` (Windows).
   Compare with the release page.
2. **Release seal.** The seal is the Inkan anchor of kind `code` over the lower-case hex SHA-256 of the APK:

   ```
   anchor = SHA-256("inkan/v1\0" || len("code") || "code" || "<64 lower-case hex of SHA-256(apk)>")
   code   = "ik1" || anchor            (the sidecar's `code`, 64 hex after `ik1`)
   short  = "ik1" || first 16 hex of anchor   (the sidecar's `short_code`: a label only, never a check)
   ```

   Compare the full code in the sidecar with what an Inkan verifier computes from your downloaded file. The short code and
   the picture in the image are labels only (a release seal picture holds about 31 bits, which a determined attacker can match with a changed file);
   the SHA-256 of step 1 and the full code are the check. `tools/release-files.py` prints both codes of each APK.
3. **Signing certificate.** `apksigner verify --print-certs <apk>` shows the certificate's SHA-256; compare it with the
   release page and with earlier releases. Android refuses an update signed by another key.
4. **Optional: rebuild** the tag and compare (see Reproducibility).

On the phone, More > About and licences shows the package name, the version name and code, the installed APK's SHA-256,
`ik1` code and seal (computed on the device from the installed file, by the derivation of step 2, so it equals the sidecar
and the image released beside the universal APK, not the emulator one), the signing certificate's SHA-256 (of the first signer: the app is signed with one key that never changes, and on a later key rotation Android 7 to 8.1 would still show the old certificate) and the source commit. A tampered app can lie about itself,
so the check on the computer is the strong one.

## Tests that need a node

`RegtestTest`, `RegtestSendTest`, `RegtestPaperTest` and `RegtestSweepTest` run end to end against a real regtest node
with an ElectrumX-protocol server on it (plain TCP, following reorganisations). They are skipped unless both are set:

```
export SIMPLYSATS_REGTEST=127.0.0.1:50001
export SIMPLYSATS_REGTEST_RPC=http://user:pass@127.0.0.1:18332
./gradlew --offline :core:test --tests '*Regtest*'
```

They cover a deposit going Reported, Proven, Reported after an invalidated block and Proven again; level 1 and level 2
sends with change, then a restore from the words alone that finds every coin and change index; and a paper key sweep
followed by a restore.

`RegtestPayMailHostTest` (the PayMail host rig) is opt-in with `SIMPLYSATS_PAYMAIL_HOST` and the `PAYMAIL_HOST_*` variables (handle, log, evidence, HTTP port, Tor SOCKS, trust PEM, sats, scenario); it is skipped otherwise. `LivePayMailProof` (read-only probe of public PayMail hosts over Tor, no money) runs only with `SIMPLYSATS_LIVE=1`. `tools/emu-tor/` holds emulator-only helpers for the built-in Tor checks and is not part of any build. The tool tests run with `python3 -I -m unittest discover -s tools/tests`.
