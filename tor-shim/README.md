# tor-shim: bundled Tor (Arti) for SimplySats

Compiles [Arti](https://gitlab.torproject.org/tpo/core/arti) (the Rust Tor implementation) into a
native library the APK carries, so the app has its own Tor with no Orbot dependency.

## What it does

Rather than expose Arti's stream API across JNI per connection, the shim boots a Tor client and runs
a **SOCKS5 listener bound to 127.0.0.1 only**. The Kotlin side stays an ordinary client pointed at a
local proxy (socks5h: names resolve at the proxy and never leak). The proxy is never reachable
off-device.

JNI surface (see `TorNative.kt` / `TorService.kt`):

| Native | Meaning |
|---|---|
| `nativeStart(stateDir) -> int` | boot Tor + bind SOCKS; returns the port, or a negative `ERR_*`. **Blocks until bootstrapped**: call off the main thread. |
| `nativeStop()` | stop the listener and client |
| `nativeIsRunning() -> boolean` | |
| `nativePort() -> int` | bound port, or -1 |
| `nativeSecret() -> String?` | this start's credential, or null when not running |
| `nativePoolStats() -> String?` | the isolation pool's counters as JSON, or null when not running |

`stateDir` must be app-private storage: Arti caches directory state there.

Loopback is shared by every app on a phone, so the listener serves only a client that presents this
start's credential as its SOCKS user name (RFC 1929; 16 bytes from `/dev/urandom`, as hex, returned
by `nativeSecret` and never logged); drops a connection whose handshake takes more than 10 seconds;
serves at most 64 at once; retries a failed accept rather than let the port go free for another app
to take; and reports `nativeIsRunning` false once its accept loop has ended for any reason, a panic
included. A failed stream is answered with Tor's own reply codes (0xF0-0xF7 for onion services),
and its target is never logged.

The RFC 1929 password names the isolation group (`purpose` or `purpose:identity`, see `src/pool.rs`):
streams of one group may share circuits, streams of different groups never do. At most 16 groups
live, 5 of them kept for keys with no identity; a key that finds no room is refused with reply 0xE0.

Onion services are compiled in (`onion-service-client`; tor-hsclient 0.44.0, MIT OR Apache-2.0), and
so are vanguards (`vanguards`, no extra crates).

## Building

The `.so` files are build artifacts and are not committed; this crate is the source of truth. Gradle builds them
(`./gradlew :app:buildTorShim`, into `app/build/tor-jniLibs`) after `:app:checkTorToolchain` has checked the tools, and the
app packs them from there. Do not put libraries in `app/src/main/jniLibs`: git ignores that folder, so a stale file there
would go unseen.

Toolchain, and the build refuses any other: Rust 1.97.1 (`rust-toolchain.toml`: install it and the three Android
targets once with rustup, `docs/reference/build-and-release.md`; the Gradle build never downloads it), Android NDK r27.3.13750724 (`ANDROID_NDK_HOME`), cargo-ndk 4.1.2. The same command by hand:

```bash
cd tor-shim
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -P 24 -o <an empty folder> build --offline --locked --release
```

Every crate in `Cargo.lock` is third-party and keeps its own licence. `THIRD-PARTY-NOTICES` in the repository root lists
the crates that reach the library with the licence each is used under and carries every licence text;
`python3 tools/third_party_notices.py` writes it from the lock file and fails on a licence outside its allow-list, and
`./gradlew checkThirdPartyNotices` checks that the committed file is current.

## Notes worth keeping

- **`rusqlite` must match Arti's version with the `bundled` feature.** Arti's `tor-dirmgr` uses
  rusqlite, which links the *system* `libsqlite3`; the Android NDK ships none, so linking fails with
  `unable to find library -lsqlite3`. Depending on the **same** rusqlite version Arti pins (0.39) with
  `features = ["bundled"]` makes cargo's feature unification compile SQLite from source instead. A
  *different* version does not unify and produces a resolver conflict.
- **`jni` is pinned to 0.21.** 0.22 split `JNIEnv` into `Env`/`EnvUnowned` and native-method arguments
  no longer expose `get_string`; 0.21 is the well-trodden Android API.
- **Size.** The release profile sets `strip = true` + `opt-level = "s"`, and the release APK carries only
  the two phone libraries (the emulator APK only x86_64).
- **Missing library fails CLOSED.** If the `.so` is absent for a device's ABI, `TorNative.load()`
  returns false, `TorService` reports `Unavailable`, `EgressPolicy` sees Tor as not ready, and traffic
  that needs Tor is refused rather than quietly sent another way.
