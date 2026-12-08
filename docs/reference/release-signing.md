# Release signing: operator how-to

A release is two APKs, both signed with the same key:

- `simplysats-universal.apk`: the sideload APK for phones. One file with arm64-v8a and armeabi-v7a.
- `simplysats-emulator-x86_64.apk`: for emulators only. Phones must not use it.

No key lives in this repository. The build reads the key only on the machine that signs.

## Supplying the key

Either a file `signing.properties` in the repository root (gitignored) with four lines:

```
storeFile=<absolute path to the keystore, outside the repository folder>
keyAlias=<alias>
storePassword=<keystore password>
keyPassword=<key password>
```

or, when that file is absent, four environment variables: `SIMPLYSATS_KEYSTORE`, `SIMPLYSATS_KEY_ALIAS`,
`SIMPLYSATS_KEYSTORE_PASSWORD`, `SIMPLYSATS_KEY_PASSWORD`. Never pass them as arguments. Prefer the variables: enter the
passwords in the shell that runs pass 2 with `read -rs SIMPLYSATS_KEYSTORE_PASSWORD; export SIMPLYSATS_KEYSTORE_PASSWORD`
(nothing is typed into the command line or left in a file of the clone), and close that shell afterwards.

- Nothing supplied: `assembleRelease` builds the unsigned APKs (`...-unsigned.apk`) and `sealApks` says they are unsigned,
  not a release, and seals nothing.
- Some but not all supplied, or a `signing.properties` with no values, or a keystore file that does not exist or lies inside the repository folder: the build
  fails (it names the missing values, never the key path).
- All supplied: both APKs are signed (v2 and v3 only; minSdk is 24, so v1 is not needed) and `sealApks` seals each one after signing, so the seal covers the exact
  bytes users install.

## The pinned certificate

`releases/signing-certificate.sha256.txt` holds the SHA-256 of the release signing certificate: one line of 64 lower-case hex
digits, with `#` comment lines allowed. It is filled once, right after the keystore is made, and committed before the first
release is built:

1. Make the release keystore on the machine that signs, with an RSA key (`-keyalg RSA -keysize 3072`: RSA signing is deterministic, an EC key signs differently every time), **outside any clone** (a clone is replaced or deleted from time to
   time, and a lost keystore means no update can ever install over an earlier release; keep a second copy offline).
2. Read the certificate fingerprint of the keystore itself: `keytool -list -v -keystore <keystore> -alias <alias>`, the line
   `SHA256:` (remove the colons and lower-case it). This is the independent source of the pin. Do not copy the value from
   an APK or from `apksigner`: that pins whatever key happened to sign the build.
3. Put that value in the file, commit it in the working repository, and take it into the next snapshot.

`tools/release-files.py` then refuses any APK signed with another certificate, and refuses when an earlier release record
(`releases/<version>/signing-certificate.sha256.txt`) names another one. While the file holds no value the tool refuses too;
a rehearsal with a throwaway key passes `--unpinned`. `--unpinned` cannot be combined with `--records-into`, and its
`RELEASE.txt` says `pinned: no (rehearsal, not a release)`, so a rehearsal never becomes a record in the working repository.

## Steps

The key never meets third-party build code in the same Gradle run: Gradle runs the Rust build, the Rust and Python tests and every
unit test with all `SIMPLYSATS_*` variables removed, and `buildTorShim`, `cargoTestTorShim`, `checkThirdPartyNotices` and every unit test
task refuse to run while `signing.properties` exists, any of the four variables is set, or Gradle's execution history in `.gradle` still
holds the password hashes of an earlier signing pass. So a pass 2 for which the Rust output is not up to date fails instead of
rebuilding with the key present; in that case remove the key, delete `.gradle` and `app/build`, and run pass 1 again.
`checkTorToolchain` runs in every pass, but while a signing input is present it starts no program. Every program it starts in pass 1 gets the
environment without the signing variables.

That is all the build can enforce. Code that ran in pass 1 (a build script of one of the crates, a test) runs as your
account, so it could leave something that Gradle or the shell loads later (a file in `$GRADLE_USER_HOME/init.d/`, a changed
`gradle.properties`, a shell start-up file, a changed JDK, a changed `.gradle` or source file in the clone, a program left running). Pass 2 therefore
starts from a trust record that you wrote before pass 1 (step 2) and a script that checks every one of those against it (step 4).

**What this protects and what it does not.** The primary defence is step 0: build and sign as a throwaway user (or in a throwaway VM) that owns
nothing else, then delete it. The record and script of steps 2 and 4 are defence in depth on top of that. The record catches a changed JDK, a changed NDK
`llvm` tool or library, a changed Gradle zip, a changed pass 2 script, and any changed or extra file of the clone outside its build folders. It can only do that
if it lives where build code cannot write: root-owned (step 2), and the script refuses to start otherwise. What stays open, plainly:

- A process that pass 1 left running as the build user can read the passwords from the environment or `signing.properties` of pass 2. Step 0 kills every
  process of the build user between the passes and you check with `ps -u`; a VM restored from a snapshot does the same.
- The content of the APK. A hostile crate is a dependency, so it can always put its own code in the APK. Neither step 0 nor the record checks that; only an
  independent rebuild on a second clean machine (`cmp` of the two unsigned APKs) does.
- Anything the record does not cover: the SDK besides the NDK (AGP runs its Java tools from the verified Gradle cache; the one native tool it can start, the NDK's
  `llvm-strip`, is covered, but that it runs at all was inferred from AGP's design and not proven by a run), `/usr/bin` and `/bin` (assumed root-owned), the `.git` folder of
  the clone (only `git rev-parse HEAD` reads it in pass 2), the kernel and the build user's session files.
- A record written after a hostile build already ran as your normal account trusts what that build left. Write it at the first install of the toolchain, before any
  development build (step 2), and take the JDK, NDK and Gradle from the vendors' downloads checked against their published SHA-256, unpacked root-owned.

One ordered list. Do not push before step 7, and never make the release in the GitHub web page before the tag is pushed.

0. **Throwaway build user (or VM).** Pass 1 and pass 2 run as a Linux user that owns nothing else, which you delete afterwards. For example (the home on a separate data disk
   when the system disk is small; adjust paths):
   ```
   sudo useradd -m -d <data-disk>/ss-build -s /bin/bash ss-build && sudo chmod 700 <data-disk>/ss-build
   sudo -u ss-build -H env -i PATH=/usr/bin:/bin HOME=<data-disk>/ss-build TERM="$TERM" /usr/bin/bash --noprofile --norc -i
   ```
   The user needs a readable JDK, Android SDK, NDK, rustup and cargo home (with the vendored crates and `config.toml`); give it its own writable `GRADLE_USER_HOME`
   and, if cargo writes there, its own `CARGO_HOME` copy. Who runs what: you run steps 1 and 2 as yourself (the clone is yours, so git does not refuse it as `dubious ownership`). Then hand the clone to the build user, `sudo chown -R ss-build: <published clone>` (the clone only; the toolchain stays root-owned and read-only to that user), and run steps 3 to 6 in that shell as `ss-build`. Before step 7 take it back, `sudo chown -R <you>: <published clone>`, and push and release as yourself. Between the passes, from your own account: `sudo loginctl terminate-user ss-build;
   sudo pkill -KILL -u ss-build; ps -u ss-build` (must list nothing), then start pass 2 again as that user. Copy the keystore into the user's home only for pass 2
   (`sudo install -o ss-build -m 600 <keystore> ...`). When the release is done: `sudo pkill -KILL -u ss-build; sudo userdel -r ss-build`, and keep only the files step 6 and 8 name. A
   VM works the same way: snapshot before pass 1, restore it after pass 1, copy in only the clone and the unsigned outputs, and do pass 2.
1. In the working repository, at the release commit with a clean tree: `tools/publish-snapshot.sh <version> <published clone>`
   (it needs `SIMPLYSATS_FORBIDDEN_NAMES`, the private names file: one regular expression per line, matched without regard to
   case, so escape literal `+ ? ( ) | { } .` in a name and use only `\b`, `|` and plain classes; it holds the names and the process words, and an
   empty or missing file refuses the run, and so does an unset variable in this script; `checkNoDeveloperTraces` refuses a missing, empty or unreadable file and only warns when the variable is not set). It writes one commit and the tag `<version>` into the clone and pushes nothing.
   It refuses unless every commit already in the clone is a tagged release whose tree passes the same scans (`--orphan` starts a
   new one-commit history on a new local branch instead), and refuses while `releases/signing-certificate.sha256.txt` holds no
   certificate (`--rehearsal` allows that and marks the output "REHEARSAL, do not upload"). The clone's HEAD is now the tagged commit.
2. **The trust record and the trusted tools, in a root-owned folder.** Install the JDK, NDK and Gradle zip once, at the first install of the toolchain and before any development
   build ran there: from the vendors' downloads, checked against their published SHA-256, unpacked root-owned (`sudo`), and again whenever one of them changes. Write the record for
   each release after step 1 and before step 3. Take the two tools from the working repository at the release commit: `git --no-replace-objects archive <version> tools/pass2-shell.sh tools/pass2-trust.py | tar -x -C <scratch folder>`
   (the tag exists in the published clone after step 1; use `-C <published clone>` only if the working repository has none). Then, as yourself,
   write the record: `/usr/bin/python3 -I <scratch folder>/tools/pass2-trust.py record --out <scratch folder>/record.txt --repo <published clone> --ref <version> --java-home <JDK>
   --android-home <SDK> --ndk-home <NDK> --cargo-home <CARGO_HOME> --rustup-home <RUSTUP_HOME> --gradle-zip <zip> --tools-dir <scratch folder>/tools`, and install all three files
   root-owned: `sudo install -d -o root -g root -m 0755 /opt/simplysats-release && sudo install -o root -g root -m 0444 <scratch folder>/record.txt <scratch folder>/tools/pass2-shell.sh <scratch folder>/tools/pass2-trust.py /opt/simplysats-release/`,
   then delete the scratch folder. Write the output of `sha256sum /opt/simplysats-release/*` on paper. The record holds SHA-256 values of the whole JDK folder, the NDK's
   `toolchains/llvm/prebuilt/*/bin` and `lib` folders, the zip, the two tools and the tagged tree (read from the clone's git objects before any build ran), and the toolchain paths.
3. In the published clone, **pass 1, no key** (no `signing.properties`, none of the four variables set):
   `./gradlew --offline clean check assembleRelease`. This runs cargo, the tests and the build scripts, and writes the unsigned
   APKs (`...-unsigned.apk`). Copy them aside, for example into a folder `pass1` beside the clone. `sealApks` says they are unsigned and seals nothing.
   Pass 2 needs the dependency cache of this build: `caches/modules-2` of the Gradle home that ran pass 1 (step 4 copies it). Crate code of pass 1
   could have changed that folder, but Gradle checks every artifact against `gradle/verification-metadata.xml`. The unpacked Gradle distribution of that
   home is not reused (nothing checks it once it is unpacked): pass 2 unpacks the pinned zip itself.
4. **Pass 2, the key.** Restart the machine (required: a Gradle daemon and a Kotlin daemon from pass 1 are still running otherwise; with step 0 kill them as shown there). Compare
   `sha256sum /opt/simplysats-release/*` with your paper copy and check `ls -ln /opt/simplysats-release` (owner 0, no write bit for group or others). Then, in a new login, run exactly
   `env -i PATH=/usr/bin:/bin TERM="$TERM" /usr/bin/bash --noprofile --norc /opt/simplysats-release/pass2-shell.sh /opt/simplysats-release/record.txt <published clone> <gradle zip> <Gradle home of pass 1> <new empty folder outside the clone>`
   (do not source an environment script first: `env -i` and the absolute `bash` mean no start-up file, no `PATH` entry such as `$CARGO_HOME/bin` and no inherited variable runs before
   the script's own checks). The script refuses to start unless the record and its own folder are owned by root and not writable by anyone else, parents included, and lie outside the clone.
   It then checks itself and `pass2-trust.py` against the record, the JDK folder, the NDK tool folders and the zip against the record, every file of the clone outside the `build`
   (at any depth), `.gradle`, `.git`, `.cxx`, `.externalNativeBuild` and `__pycache__` folders and `tor-shim/target` against the tagged tree of the record (byte for byte, modes included; a
   `local.properties`, `buildSrc/` or any other extra file is refused, so is a changed pin or build script; a source folder that is named `build` is not checked, which can
   change the APK content but not reach the key), deletes the project's `.gradle/*/checksums` and `signature-verification` caches, copies the zip into the new folder and checks it again,
   unpacks it, copies in only `caches/modules-2` (new file times), and starts `env -i` with the paths of the record, a fresh `HOME`, `GRADLE_USER_HOME` and `TMPDIR`, and a `PATH` of only the new
   Gradle's `bin`, the JDK's `bin`, `/usr/bin` and `/bin`. In the new shell `cd` into the published clone, put `signing.properties` in the
   clone (or export the four variables; a long random passphrase, at least 20 characters, for both passwords, because Gradle keeps an unsalted SHA-256
   of each in its history), delete only `app/build/outputs/apk`, and run `gradle --offline --no-daemon assembleRelease` (the unpacked pinned Gradle; never `clean`).
   The compile and Rust tasks are up to date, so the Rust tools do not run; the packaging, signing and `sealApks` run, plus `git rev-parse HEAD` for the build
   info. If Android's strip task is not up to date it runs the NDK's `llvm-strip`, which the record has checked together with the libraries it loads. Remove `signing.properties` and unset the variables afterwards.
   The ceremony has not been rehearsed end to end with the new script: do one rehearsal with a throwaway key first. If a Rust task is not up to date in the fresh Gradle home, pass 2 refuses and you start again from pass 1.
5. Reproducibility: `python3 -I tools/compare-apk.py <pass 1 unsigned apk> <signed apk>` for each pair. It proves the two files are
   byte-identical apart from the signing block, and refuses otherwise. (Compare two signed files with `cmp`.)
6. `python3 -I tools/release-files.py --desugar-source <desugar_jdk_libs-2.0.4-source.tar.gz> --records-into <working repository>` refuses while `signing.properties` or
   a signing variable exists, while a keystore lies in the clone, or while git ignores a file outside the build folders. It verifies both signatures, the pinned certificate,
   the seal files, that each APK was built from the clone's HEAD (its `META-INF/version-control-info.textproto`), that it
   says the `versionName` of `app/build.gradle.kts`, and that the tag of that version points at HEAD. It writes
   `app/build/release-files/` with the APKs, their `.inkan.json` and `.inkan.png`, `signing-certificate.sha256.txt`,
   `SHA256SUMS`, `RELEASE.txt` (the tools and the crate source the build recorded, and the versions of the tools used to verify) and the source archive, and
   prints the certificate SHA-256, the commit, the tag (the `versionName` exactly, no `v` prefix), the full seal code of each APK
   and the exact asset names. The short seal code printed beside it is a label, not a check. It empties its own output
   folder first (and refuses a non-empty folder it did not make).
   **Do not run `clean` after this step.** If anything has to be rebuilt, go back to step 4 and run this step again.
7. Push the commit and the tag from the published clone: `git push --atomic origin HEAD:main <version>` (`--atomic` pushes the tag only if the branch is accepted; the script refuses a non-orphan snapshot while the clone is not on `main`, so after an orphan release first `git fetch origin && git checkout -B main origin/main`). For a snapshot made with `--orphan` the form
   is `git push --atomic origin orphan-<version>:main <version>`, and it is accepted only against a remote that was deleted and recreated empty
   first (an existing `main` rejects it; never force it). Then make the release from the
   existing tag: `gh release create <version> --verify-tag --prerelease <the listed assets>` (drop `--prerelease` for 0.1.0). The assets
   are the two APKs, their seal files, `signing-certificate.sha256.txt`, `SHA256SUMS`, `RELEASE.txt` and `desugar_jdk_libs-2.0.4-source.tar.gz`.
   Attach the same archive to every release that uses that library version. The tools never upload.
8. In the working repository, commit `releases/<version>/` (step 6 wrote it there). It reaches the published repository with
   the next snapshot, so until then the release page is where `RELEASE.txt` is public. Never commit in the published clone: the next snapshot replaces its tracked files.
9. Clean up the clone: delete `app/build` and `.gradle` in it, delete the fresh `HOME` and Gradle home of pass 2, and close the shell that held the variables.
   Gradle keeps the keystore path, the alias and an unsalted SHA-256 of each password in `.gradle`; the next pass 1 refuses to run while it is there.
   Do this after step 8, never between steps 4 and 6. Better still, sign in a clone that is deleted after the release.

Settings for the published repository, once, before it is public: switch on private vulnerability reporting (Settings, Code security;
SECURITY.md names it as the only private channel).

### Undo before the push

If pass 1 or the checks fail after step 1 and nothing was pushed: in the published clone `git tag -d <version>` and
`git reset --hard HEAD~1` (for an `--orphan` snapshot: `git checkout main`, `git branch -D orphan-<version>`, `git tag -d <version>`), fix the working repository, and run step 1 again. After the push a version is burned: a public tag is never moved.

### The source archive of the desugaring library

`gradle/desugar-source.sha256` holds the SHA-256 of `desugar_jdk_libs-2.0.4-source.tar.gz`. Make it once, keep the file, and give the same file to
`release-files.py` for every release that uses that library version (a new archive made later is not byte-identical, so the hash would
not be met again). In a clone of `https://github.com/google/desugar_jdk_libs`:
`git archive --format=tar --prefix=desugar_jdk_libs-2.0.4/ 0afb816e1090b754d7d8ad04731cd0ff8424145e | gzip -n > desugar_jdk_libs-2.0.4-source.tar.gz`.
When the library version changes, make a new archive and replace the hash with it.

Build in a real clone, not in a git worktree: a worktree gives an APK with no usable
`META-INF/version-control-info.textproto`, and `release-files.py` refuses it.

Records: `--records-into <repository>` copies the non-APK files (seal sidecars and pictures, `SHA256SUMS`,
`signing-certificate.sha256.txt`, `RELEASE.txt`) into `releases/<version>/` of that repository. It refuses if that folder
exists, never overwrites, copies the bytes exactly, checks the copies against `SHA256SUMS`, and prints the `git add` command
without running git. Because the seal comes from the signed APK, which is built from the tagged commit, the records are
committed after the release.

Install guide: phones use the universal APK; the x86_64 file is for emulators only.

Tests: `python3 -m unittest discover -s tools/tests` (also run by `./gradlew check`). The Gradle key-input tests run with
`SIMPLYSATS_GRADLE_TESTS=1`.

## Rehearsal result (2026-12-04)

A signed build was rehearsed at commit `4f3af5e` with a throwaway key (deleted afterwards; it is not the release key). Both signed APKs verified with `apksigner` (v2 and v3 present, v1 off, one signer), `tools/release-files.py` wrote its eight files plus `RELEASE.txt` and `sha256sum -c` passed on `SHA256SUMS`, and `tools/compare-apk.py` showed each signed APK identical to its unsigned build apart from the signing block (574 and 572 entries). A second fresh clone signed with the same key produced byte-identical signed APKs, so signing is deterministic here.

Two practical notes. `apksigner` is not on `PATH`: it is in the Android SDK's `build-tools/<version>/` folder, and `release-files.py` finds it by itself. `compare-apk.py` takes one unsigned and one signed file; to compare two signed files use `cmp`.
