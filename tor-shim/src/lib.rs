// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

//! SimplySats: bundled Tor (Arti) as a local SOCKS5 proxy.
//!
//! The app carries its own Tor, with no Orbot dependency. Rather than expose Arti's stream API across
//! JNI per-connection, this boots a Tor client and runs a **local SOCKS5 listener on 127.0.0.1**, so
//! the Kotlin side stays an ordinary client pointed at a proxy (socks5h: names resolve at the proxy
//! and never leak).
//!
//! JNI surface, deliberately tiny:
//!   * `nativeStart(stateDir) -> int`  boot Tor + bind the SOCKS listener; returns the bound port,
//!                                     or a negative error code. Blocks until Tor is bootstrapped.
//!   * `nativeStop()`                  shut the listener + client down.
//!   * `nativeIsRunning() -> boolean`, `nativePort() -> int`
//!   * `nativeSecret() -> String?`     the credential a client must present (see below).
//!   * `nativePoolStats() -> String?`  JSON counters of the isolation pool (groups alive, created per
//!                                     minute, connects per minute, refusals).
//!
//! Only 127.0.0.1 is ever bound: the proxy must never be reachable off-device. Loopback is shared
//! by every app on a phone, so:
//!   * a client must present this start's secret as its SOCKS user name (RFC 1929); another app
//!     cannot use this app's Tor;
//!   * a connection that has not presented the secret waits in a small pool of its own (8, 2 seconds,
//!     the oldest dropped to make room), and takes one of the 64 served slots only after it has
//!     authenticated, so silent connections cannot use up the descriptors or shut the wallet out;
//!   * a failed accept is retried, never the end of the listener, so the port is never left free
//!     for another app to take while the app still believes it is its own.
//! Isolation (bounded pool, `pool.rs`): connections are grouped by (identity, purpose), taken from the
//! RFC 1929 password (`purpose` or `purpose:identity`). One group = one `isolated_client`, shared by its
//! connections; different keys never share a circuit. At most 16 groups live; an idle group expires after
//! 10 minutes; a key that finds no room is refused (SOCKS reply 0xE0), never served from another group or outside Tor.
//! The target is never logged: it can be the user's own server.

mod pool;

use std::io::Read;
use std::net::{Ipv4Addr, SocketAddr};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use arti_client::{ErrorKind, HasKind, TorClient, TorClientConfig};
use tor_keymgr::config::ArtiKeystoreKind;
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::runtime::Runtime;
use tokio::sync::{oneshot, Semaphore};

const ERR_ALREADY_RUNNING: jint = -1;
const ERR_BAD_ARGS: jint = -2;
const ERR_RUNTIME: jint = -3;
const ERR_BOOTSTRAP: jint = -4;
const ERR_BIND: jint = -5;
const ERR_BOOTSTRAP_TIMEOUT: jint = -6;
/// A Rust panic inside the shim. Caught, logged and returned rather than let through: a panic that
/// reaches the JNI boundary aborts the whole app, and its message is lost with it.
const ERR_PANIC: jint = -7;
/// A stop was asked for while the start ran.
const ERR_CANCELLED: jint = -8;

static PANIC_HOOK: std::sync::Once = std::sync::Once::new();

/// Panics go to logcat: Android discards stderr, where Rust writes them by default.
fn install_panic_hook() {
    PANIC_HOOK.call_once(|| {
        std::panic::set_hook(Box::new(|info| log::error!("tor shim panicked: {info}")));
    });
}

/// How long to let Arti try before giving up. Arti retries a failed bootstrap INDEFINITELY, which on
/// a network that blocks Tor means `create_bootstrapped` simply never returns, so the caller would sit
/// on "starting" forever with nothing to report and no way to cancel. A wallet that cannot say
/// "this network is blocking Tor" has failed silently, so we bound it and fail loud instead.
/// Generous: a cold first bootstrap on a slow link legitimately takes minutes.
const BOOTSTRAP_TIMEOUT_SECS: u64 = 300;

/// How long a client has to finish the SOCKS handshake.
const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(10);
/// The most connections served at once; more are closed at once. A slot is taken only after the
/// client has presented the secret.
const MAX_CONNECTIONS: usize = 64;
/// How long a client that has not yet presented the secret may hold a place in the pre-auth pool.
const AUTH_TIMEOUT: Duration = Duration::from_secs(2);
/// The most connections that may be waiting to authenticate. When it is full, the oldest waiting
/// one is dropped to make room, so silent connections cannot keep the wallet's own out.
const MAX_UNAUTHENTICATED: usize = 8;

/// The pool of connections that have not yet authenticated. It is separate from the served slots.
struct PreAuth {
    inner: Mutex<(u64, std::collections::VecDeque<(u64, oneshot::Sender<()>)>)>,
}

struct PreAuthGuard<'a> {
    pool: &'a PreAuth,
    id: u64,
}

impl PreAuth {
    fn new() -> Self {
        PreAuth { inner: Mutex::new((0, std::collections::VecDeque::new())) }
    }

    fn enter(&self) -> (PreAuthGuard<'_>, oneshot::Receiver<()>) {
        let (tx, rx) = oneshot::channel();
        let mut g = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        if g.1.len() >= MAX_UNAUTHENTICATED {
            if let Some((_, old)) = g.1.pop_front() {
                let _ = old.send(());
            }
        }
        g.0 += 1;
        let id = g.0;
        g.1.push_back((id, tx));
        (PreAuthGuard { pool: self, id }, rx)
    }
}

impl Drop for PreAuthGuard<'_> {
    fn drop(&mut self) {
        let mut g = self.pool.inner.lock().unwrap_or_else(|e| e.into_inner());
        g.1.retain(|(i, _)| *i != self.id);
    }
}

/// The credentials step, under the pre-auth pool. On success the connection takes a served slot;
/// a failed or timed-out handshake gets no further reply, so nothing follows the refusal.
async fn admit(
    mut sock: TcpStream,
    secret: &[u8],
    pre: &PreAuth,
    slots: &Arc<Semaphore>,
) -> Option<(TcpStream, Vec<u8>, tokio::sync::OwnedSemaphorePermit)> {
    let pass = {
        let (_guard, mut evicted) = pre.enter();
        tokio::select! {
            _ = &mut evicted => return None,
            r = tokio::time::timeout(AUTH_TIMEOUT, socks_handshake(&mut sock, secret)) => match r {
                Ok(Ok(p)) => p,
                _ => return None,
            },
        }
    };
    let slot = slots.clone().try_acquire_owned().ok()?;
    Some((sock, pass, slot))
}

/// Everything the running proxy owns. Dropping it stops Tor and the listener.
/// Clears `STARTING` however `start` leaves, including an early return.
struct Starting;

impl Drop for Starting {
    fn drop(&mut self) {
        STARTING.store(false, Ordering::SeqCst);
    }
}

struct Running {
    runtime: Runtime,
    shutdown: Option<oneshot::Sender<()>>,
    port: u16,
    secret: String,
}

static STATE: Mutex<Option<Running>> = Mutex::new(None);

/// A bootstrap is in flight. Set and cleared by `start`, which does NOT hold `STATE` while it waits.
///
/// `start` used to take `STATE.lock()` at entry and keep the guard across
/// `create_bootstrapped`, which can take the full `BOOTSTRAP_TIMEOUT_SECS`. Every other entry point
/// takes the same mutex, so for up to five minutes `nativeStop` could not stop, and
/// `nativeIsRunning` could not even answer: the screen had nothing to render and looked frozen
/// rather than slow (review finding 2, 2026-12-15). The lock is now held only to look at and to
/// publish the state; this flag is what keeps two starts from racing in between.
static STARTING: AtomicBool = AtomicBool::new(false);

/// Asks an in-flight bootstrap to give up. Set by `nativeStop`, read by the race in `start`.
///
/// Arti has no cancel of its own here, so `start` races the bootstrap against a poll of this flag.
/// Without it, "Stay offline" and closing the app could only ask and then wait.
static CANCEL: AtomicBool = AtomicBool::new(false);

/// Reads the running pool's counters as JSON (`nativePoolStats`). Set at start, cleared at stop.
#[allow(clippy::type_complexity)]
static POOL_STATS: Mutex<Option<Box<dyn Fn() -> String + Send>>> = Mutex::new(None);

/// The start was dropped at the last look at the cancel flag: the listener task is told to end and
/// the pool counters set for this start are taken down, so a stopped shim never reports a pool.
fn drop_start(tx: oneshot::Sender<()>) -> jint {
    let _ = tx.send(());
    if let Ok(mut g) = POOL_STATS.lock() {
        *g = None;
    }
    ERR_CANCELLED
}

fn pool_stats_json() -> Option<String> {
    POOL_STATS.lock().ok().and_then(|g| g.as_ref().map(|f| f()))
}

/// True while the accept loop runs. Cleared by a guard when the loop ends for any reason, a panic
/// included, so `nativeIsRunning` never reports a listener that is gone.
static LISTENING: AtomicBool = AtomicBool::new(false);

struct ListeningGuard;
impl Drop for ListeningGuard {
    fn drop(&mut self) {
        LISTENING.store(false, Ordering::SeqCst);
    }
}

// ── SOCKS5 ───────────────────────────────────────────────────────────────────────────────────────

fn invalid(why: &'static str) -> std::io::Error {
    std::io::Error::new(std::io::ErrorKind::InvalidData, why)
}

/// Equal in length and content, compared without an early exit.
fn same(a: &[u8], b: &[u8]) -> bool {
    a.len() == b.len() && a.iter().zip(b).fold(0u8, |acc, (x, y)| acc | (x ^ y)) == 0
}

/// Read the client's greeting and its credentials (RFC 1929): only a client that presents this
/// start's secret as its user name is served.
/// Returns the RFC 1929 password, which names the isolation group (see `pool`).
async fn socks_handshake<S: AsyncRead + AsyncWrite + Unpin>(sock: &mut S, secret: &[u8]) -> std::io::Result<Vec<u8>> {
    let mut head = [0u8; 2];
    sock.read_exact(&mut head).await?;
    if head[0] != 0x05 {
        return Err(invalid("not SOCKS5"));
    }
    let mut methods = vec![0u8; head[1] as usize];
    sock.read_exact(&mut methods).await?;
    if !methods.contains(&0x02) {
        sock.write_all(&[0x05, 0xFF]).await?; // no acceptable method
        return Err(invalid("no credentials offered"));
    }
    sock.write_all(&[0x05, 0x02]).await?;
    let mut ver_len = [0u8; 2];
    sock.read_exact(&mut ver_len).await?;
    if ver_len[0] != 0x01 {
        return Err(invalid("not RFC 1929 credentials"));
    }
    let mut user = vec![0u8; ver_len[1] as usize];
    sock.read_exact(&mut user).await?;
    let mut plen = [0u8; 1];
    sock.read_exact(&mut plen).await?;
    let mut pass = vec![0u8; plen[0] as usize];
    sock.read_exact(&mut pass).await?;
    let ok = same(&user, secret);
    sock.write_all(&[0x01, if ok { 0x00 } else { 0x01 }]).await?;
    if ok { Ok(pass) } else { Err(invalid("wrong credentials")) }
}

/// Read the CONNECT request and return (host, port). Domain names are passed through to Tor
/// UNRESOLVED: that is what makes this socks5h, and what lets `.onion` work at all.
async fn socks_target(sock: &mut TcpStream) -> std::io::Result<(String, u16)> {
    let mut head = [0u8; 4];
    sock.read_exact(&mut head).await?;
    let (ver, cmd, atyp) = (head[0], head[1], head[3]);
    if ver != 0x05 || cmd != 0x01 {
        return Err(std::io::Error::new(
            std::io::ErrorKind::InvalidData,
            "only CONNECT is supported",
        ));
    }
    let host = match atyp {
        0x01 => {
            let mut b = [0u8; 4];
            sock.read_exact(&mut b).await?;
            Ipv4Addr::from(b).to_string()
        }
        0x03 => {
            let mut len = [0u8; 1];
            sock.read_exact(&mut len).await?;
            let mut name = vec![0u8; len[0] as usize];
            sock.read_exact(&mut name).await?;
            String::from_utf8(name)
                .map_err(|_| std::io::Error::new(std::io::ErrorKind::InvalidData, "bad host"))?
        }
        0x04 => {
            let mut b = [0u8; 16];
            sock.read_exact(&mut b).await?;
            std::net::Ipv6Addr::from(b).to_string()
        }
        _ => {
            return Err(std::io::Error::new(
                std::io::ErrorKind::InvalidData,
                "bad address type",
            ))
        }
    };
    let mut p = [0u8; 2];
    sock.read_exact(&mut p).await?;
    Ok((host, u16::from_be_bytes(p)))
}

async fn socks_reply(sock: &mut TcpStream, rep: u8) -> std::io::Result<()> {
    // REP, then a dummy IPv4 bind address.
    sock.write_all(&[0x05, rep, 0x00, 0x01, 0, 0, 0, 0, 0, 0]).await
}

/// Tor's reply code for a failed stream: the RFC 1928 ones, and Tor's own for onion services
/// (0xF0..0xF7), so the app can say what went wrong.
fn reply_code(kind: ErrorKind, onion: bool) -> u8 {
    match kind {
        ErrorKind::OnionServiceNotFound => 0xF0,
        ErrorKind::OnionServiceProtocolViolation => 0xF1,
        ErrorKind::OnionServiceNotRunning => 0xF2,
        ErrorKind::OnionServiceConnectionFailed => 0xF3,
        ErrorKind::OnionServiceMissingClientAuth => 0xF4,
        ErrorKind::OnionServiceWrongClientAuth => 0xF5,
        ErrorKind::OnionServiceAddressInvalid => 0xF6,
        // arti reports a malformed onion name as an invalid target, not as OnionServiceAddressInvalid.
        ErrorKind::InvalidStreamTarget if onion => 0xF6,
        ErrorKind::TorNetworkTimeout | ErrorKind::RemoteNetworkTimeout => if onion { 0xF7 } else { 0x06 },
        ErrorKind::RemoteConnectionRefused => 0x05,
        ErrorKind::RemoteHostNotFound | ErrorKind::RemoteHostResolutionFailed => 0x04,
        // Loopback and private targets are refused locally by arti; the exit's own policy refusal is the same code.
        ErrorKind::ExitPolicyRejected | ErrorKind::ForbiddenStreamTarget | ErrorKind::InvalidStreamTarget => 0x02,
        _ => 0x01,
    }
}

/// Serve one SOCKS connection by opening a Tor stream and relaying bytes both ways.
async fn serve_conn(
    mut sock: TcpStream,
    pass: Vec<u8>,
    tor: std::sync::Arc<TorClient<tor_rtcompat::PreferredRuntime>>,
    pool: Arc<pool::Pool<Arc<TorClient<tor_rtcompat::PreferredRuntime>>>>,
) {
    let target = tokio::time::timeout(HANDSHAKE_TIMEOUT, socks_target(&mut sock)).await;
    let (host, port) = match target {
        Ok(Ok(t)) => t,
        _ => {
            let _ = socks_reply(&mut sock, 0x01).await;
            return;
        }
    };
    // The isolation group: (identity, purpose) from the password. A full pool or an unusable key is
    // refused with its own coded reply; it is never served from another group and never from outside Tor.
    let key = match pool::parse_key(&pass) {
        Ok(k) => k,
        Err(e) => {
            log::warn!("tor isolation key refused: {e:?}");
            let _ = socks_reply(&mut sock, e.reply_code()).await;
            return;
        }
    };
    let lease = match pool.acquire(&key, || tor.isolated_client()) {
        Ok(l) => l,
        Err(e) => {
            log::warn!("tor isolation pool refused a new group: {e:?}");
            let _ = socks_reply(&mut sock, e.reply_code()).await;
            return;
        }
    };
    // One attempt per call: no retry here, the caller backs off. The lease keeps the group busy until
    // this connection ends.
    let stream = match lease.client.connect((host.as_str(), port)).await {
        Ok(s) => s,
        Err(e) => {
            // The kind only: the target can be the user's own server.
            log::warn!("tor connect failed: {:?}", e.kind());
            let _ = socks_reply(&mut sock, reply_code(e.kind(), host.ends_with(".onion"))).await;
            return;
        }
    };
    if socks_reply(&mut sock, 0x00).await.is_err() {
        return;
    }
    relay(sock, stream).await;
}

/// How long to wait for the two write sides to close once the relay has ended.
const CLOSE_BOUND: Duration = Duration::from_secs(2);

/// Copy bytes both ways until EITHER side ends, then close both write sides. The Tor stream and its
/// isolation lease are held for as long as this runs, so a peer that closes must not wait for the
/// other one to do the same: a server that never closes would hold the group, and a connection slot,
/// for good.
async fn relay<C, T>(client: C, tor: T)
where
    C: AsyncRead + AsyncWrite + Unpin,
    T: AsyncRead + AsyncWrite + Unpin,
{
    let (mut cr, mut cw) = tokio::io::split(client);
    let (mut tr, mut tw) = tokio::io::split(tor);
    {
        let up = tokio::io::copy(&mut cr, &mut tw);
        let down = tokio::io::copy(&mut tr, &mut cw);
        tokio::pin!(up, down);
        tokio::select! {
            _ = &mut up => {}
            _ = &mut down => {}
        }
    }
    let _ = tokio::time::timeout(CLOSE_BOUND, async {
        let _ = tw.shutdown().await;
        let _ = cw.shutdown().await;
    })
    .await;
}

// ── JNI ──────────────────────────────────────────────────────────────────────────────────────────

/// Owns the runtime until it is published; every early return drops it without waiting on blocking work.
struct RuntimeGuard(Option<Runtime>);

impl std::ops::Deref for RuntimeGuard {
    type Target = Runtime;
    fn deref(&self) -> &Runtime {
        self.0.as_ref().expect("runtime already released")
    }
}

impl RuntimeGuard {
    fn release(mut self) -> Runtime {
        self.0.take().expect("runtime already released")
    }
}

impl Drop for RuntimeGuard {
    fn drop(&mut self) {
        if let Some(r) = self.0.take() {
            r.shutdown_background();
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_io_github_rexstarbsv_simplysats_app_TorNative_nativeStart(
    mut env: JNIEnv,
    _class: JClass,
    state_dir: JString,
) -> jint {
    android_logger::init_once(
        android_logger::Config::default().with_max_level(log::LevelFilter::Info),
    );
    install_panic_hook();
    match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| start(&mut env, &state_dir))) {
        Ok(code) => code,
        Err(_) => ERR_PANIC,
    }
}

/// The Arti configuration. Besides the two directories it fixes the PRIMARY keystore to the
/// ephemeral (memory-only) one: with the `keymgr` feature compiled in, leaving it unset makes Arti
/// use its native keystore, which writes keys unencrypted under state_dir.
fn build_config(dir: &str) -> Result<TorClientConfig, arti_client::config::ConfigBuildError> {
    let mut cfg = TorClientConfig::builder();
    cfg.storage()
        .cache_dir(arti_client::config::CfgPath::new(format!("{dir}/tor-cache")))
        .state_dir(arti_client::config::CfgPath::new(format!("{dir}/tor-state")))
        .keystore()
        .primary()
        .kind(tor_config::ExplicitOrAuto::Explicit(ArtiKeystoreKind::Ephemeral));
    cfg.build()
}

fn start(env: &mut JNIEnv, state_dir: &JString) -> jint {
    // Look at the state, then LET GO. Nothing below this block holds the mutex until there is
    // something to publish, so stop and the status calls stay answerable throughout the bootstrap.
    match STATE.lock() {
        Ok(g) => {
            if g.is_some() {
                return ERR_ALREADY_RUNNING;
            }
        }
        Err(_) => return ERR_RUNTIME,
    }
    // Two starts without the mutex to separate them would both bootstrap and one would leak a
    // runtime. This claims the attempt; `Starting` puts it back on every path out of this function.
    if STARTING.swap(true, Ordering::SeqCst) {
        return ERR_ALREADY_RUNNING;
    }
    let _starting = Starting;
    CANCEL.store(false, Ordering::SeqCst);

    let dir: String = match env.get_string(state_dir) {
        Ok(s) => s.into(),
        Err(_) => return ERR_BAD_ARGS,
    };
    if dir.is_empty() {
        return ERR_BAD_ARGS;
    }

    // Before anything needs TLS: the one provider compiled in (see Cargo.toml). An Err only means
    // one is already installed, from an earlier start in this process.
    let _ = rustls::crypto::ring::default_provider().install_default();

    let runtime = match tokio::runtime::Builder::new_multi_thread().enable_all().build() {
        Ok(r) => RuntimeGuard(Some(r)),
        Err(_) => return ERR_RUNTIME,
    };

    // Arti needs somewhere to cache directory state; on Android that is the app's private dir,
    // handed in from Kotlin (never a world-readable location).
    let config = match build_config(&dir) {
        Ok(c) => c,
        Err(e) => {
            log::error!("tor config invalid: {e}");
            return ERR_BOOTSTRAP;
        }
    };

    // Raced against CANCEL, so a stop asked for while this is running is acted on rather than
    // queued behind it. Arti offers no cancellation of its own at this call, so the poll is the
    // mechanism; a quarter of a second is far below what a person notices and costs nothing.
    let boot = runtime.block_on(async {
        tokio::select! {
            r = tokio::time::timeout(
                std::time::Duration::from_secs(BOOTSTRAP_TIMEOUT_SECS),
                TorClient::create_bootstrapped(config),
            ) => Some(r),
            _ = async {
                while !CANCEL.load(Ordering::SeqCst) {
                    tokio::time::sleep(std::time::Duration::from_millis(250)).await;
                }
            } => None,
        }
    });
    let tor = match boot {
        Some(Ok(Ok(t))) => t,
        Some(Ok(Err(e))) => {
            log::error!("tor bootstrap failed: {e}");
            return ERR_BOOTSTRAP;
        }
        Some(Err(_)) => {
            log::error!("tor bootstrap timed out after {BOOTSTRAP_TIMEOUT_SECS}s");
            return ERR_BOOTSTRAP_TIMEOUT;
        }
        None => {
            log::info!("tor bootstrap was cancelled");
            return ERR_CANCELLED;
        }
    };
    // Asked to stop between the bootstrap finishing and the state being published: honour it rather
    // than leaving a client running that nobody asked for.
    if CANCEL.load(Ordering::SeqCst) {
        log::info!("tor bootstrap finished after a stop was asked for; dropping it");
        return ERR_CANCELLED;
    }

    // Loopback ONLY, ephemeral port, never reachable off-device.
    let listener =
        runtime.block_on(async { TcpListener::bind(SocketAddr::from((Ipv4Addr::LOCALHOST, 0u16))).await });
    let listener = match listener {
        Ok(l) => l,
        Err(e) => {
            log::error!("socks bind failed: {e}");
            return ERR_BIND;
        }
    };
    let port = match listener.local_addr() {
        Ok(a) => a.port(),
        Err(_) => return ERR_BIND,
    };

    // This start's credential: 16 bytes from the kernel's generator, as hex.
    let mut raw = [0u8; 16];
    if std::fs::File::open("/dev/urandom").and_then(|mut f| f.read_exact(&mut raw)).is_err() {
        log::error!("no random source for the proxy's credential");
        return ERR_RUNTIME;
    }
    let secret: String = raw.iter().map(|b| format!("{b:02x}")).collect();
    let secret_bytes = Arc::new(secret.clone().into_bytes());
    let slots = Arc::new(Semaphore::new(MAX_CONNECTIONS));
    let pre = Arc::new(PreAuth::new());
    // A fresh pool per start: no group outlives the Tor client it was made from.
    let pool: Arc<pool::Pool<Arc<TorClient<tor_rtcompat::PreferredRuntime>>>> = Arc::new(pool::Pool::new());
    if let Ok(mut g) = POOL_STATS.lock() {
        let p = pool.clone();
        *g = Some(Box::new(move || p.stats().to_json()));
    }

    let (tx, mut rx) = oneshot::channel::<()>();
    LISTENING.store(true, Ordering::SeqCst);
    runtime.spawn(async move {
        let _listening = ListeningGuard;
        loop {
            tokio::select! {
                _ = &mut rx => break,
                accepted = listener.accept() => match accepted {
                    Ok((sock, _peer)) => {
                        let tor = tor.clone();             // the base client; the group is chosen per key
                        let pool = pool.clone();
                        let secret = secret_bytes.clone();
                        let pre = pre.clone();
                        let slots = slots.clone();
                        tokio::spawn(async move {
                            let Some((sock, pass, slot)) = admit(sock, &secret, &pre, &slots).await else { return };
                            serve_conn(sock, pass, tor, pool).await;
                            drop(slot);
                        });
                    }
                    Err(e) => {
                        // Never the end of the listener: freeing the port would let another app
                        // take it while the app still sends there.
                        log::warn!("socks accept failed, retrying: {e}");
                        tokio::time::sleep(Duration::from_millis(100)).await;
                    }
                }
            }
        }
    });

    // The one moment the mutex is taken again: to publish what was built.
    let mut guard = match STATE.lock() {
        Ok(g) => g,
        Err(_) => return ERR_RUNTIME,
    };
    // A stop that came after the last look at the flag: published nothing, the listener task told to end.
    if CANCEL.load(Ordering::SeqCst) {
        log::info!("tor: stop asked for just before publishing; dropping the start");
        return drop_start(tx);
    }
    *guard = Some(Running { runtime: runtime.release(), shutdown: Some(tx), port, secret });
    log::info!("tor: the SOCKS5 listener is up");
    port as jint
}

#[no_mangle]
pub extern "system" fn Java_io_github_rexstarbsv_simplysats_app_TorNative_nativeStop(_env: JNIEnv, _class: JClass) {
    // First, so a bootstrap still in flight gives up instead of being waited for. This is set
    // before the lock on purpose: the lock is now free during a bootstrap, but the flag is what
    // actually ends one.
    CANCEL.store(true, Ordering::SeqCst);
    if let Ok(mut guard) = STATE.lock() {
        if let Some(mut running) = guard.take() {
            if let Ok(mut g) = POOL_STATS.lock() {
                *g = None;
            }
            if let Some(tx) = running.shutdown.take() {
                let _ = tx.send(());
            }
            running.runtime.shutdown_background();
            log::info!("tor: stopped");
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_io_github_rexstarbsv_simplysats_app_TorNative_nativeIsRunning(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    match STATE.lock() {
        Ok(g) if g.is_some() && LISTENING.load(Ordering::SeqCst) => JNI_TRUE,
        _ => JNI_FALSE,
    }
}

#[no_mangle]
pub extern "system" fn Java_io_github_rexstarbsv_simplysats_app_TorNative_nativeSecret<'a>(
    env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> JString<'a> {
    let secret = match STATE.lock() {
        Ok(g) => g.as_ref().map(|r| r.secret.clone()),
        Err(_) => None,
    };
    match secret {
        Some(s) => env.new_string(s).unwrap_or_else(|_| JString::default()),
        None => JString::default(),
    }
}

#[no_mangle]
pub extern "system" fn Java_io_github_rexstarbsv_simplysats_app_TorNative_nativePort(
    _env: JNIEnv,
    _class: JClass,
) -> jint {
    match STATE.lock() {
        Ok(g) => g.as_ref().map(|r| r.port as jint).unwrap_or(-1),
        Err(_) => -1,
    }
}

/// The isolation pool's counters as a JSON object, or null when not running.
#[no_mangle]
pub extern "system" fn Java_io_github_rexstarbsv_simplysats_app_TorNative_nativePoolStats<'a>(
    env: JNIEnv<'a>,
    _class: JClass<'a>,
) -> JString<'a> {
    match pool_stats_json() {
        Some(j) => env.new_string(j).unwrap_or_else(|_| JString::default()),
        None => JString::default(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dropping_the_guard_does_not_wait_for_blocking_work() {
        let rt = RuntimeGuard(Some(tokio::runtime::Builder::new_multi_thread().enable_all().build().unwrap()));
        rt.spawn_blocking(|| std::thread::sleep(Duration::from_secs(5)));
        std::thread::sleep(Duration::from_millis(100));
        let t = std::time::Instant::now();
        drop(rt);
        assert!(t.elapsed() < Duration::from_secs(2));
    }

    #[test]
    fn a_start_dropped_at_the_last_cancel_check_leaves_no_pool_counters() {
        *POOL_STATS.lock().unwrap() = Some(Box::new(|| "{}".to_string()));
        assert!(pool_stats_json().is_some());
        let (tx, mut rx) = oneshot::channel::<()>();
        assert_eq!(drop_start(tx), ERR_CANCELLED);
        assert!(rx.try_recv().is_ok(), "the listener task was told to end");
        assert!(pool_stats_json().is_none());
    }

    #[test]
    fn a_cancelled_start_has_its_own_code_apart_from_a_blocked_one() {
        let codes = [ERR_ALREADY_RUNNING, ERR_BAD_ARGS, ERR_RUNTIME, ERR_BOOTSTRAP, ERR_BIND, ERR_BOOTSTRAP_TIMEOUT, ERR_PANIC, ERR_CANCELLED];
        for (i, a) in codes.iter().enumerate() {
            for b in &codes[i + 1..] {
                assert_ne!(a, b);
            }
        }
    }

    #[test]
    fn reply_codes_follow_the_error_kinds_arti_really_reports() {
        assert_eq!(reply_code(ErrorKind::RemoteHostResolutionFailed, false), 0x04);
        assert_eq!(reply_code(ErrorKind::RemoteHostNotFound, false), 0x04);
        assert_eq!(reply_code(ErrorKind::ForbiddenStreamTarget, false), 0x02);
        assert_eq!(reply_code(ErrorKind::InvalidStreamTarget, false), 0x02);
        assert_eq!(reply_code(ErrorKind::ExitPolicyRejected, false), 0x02);
        assert_eq!(reply_code(ErrorKind::InvalidStreamTarget, true), 0xF6);
        assert_eq!(reply_code(ErrorKind::OnionServiceAddressInvalid, true), 0xF6);
        assert_eq!(reply_code(ErrorKind::OnionServiceNotFound, true), 0xF0);
        assert_eq!(reply_code(ErrorKind::RemoteNetworkTimeout, true), 0xF7);
        assert_eq!(reply_code(ErrorKind::RemoteNetworkTimeout, false), 0x06);
        assert_eq!(reply_code(ErrorKind::RemoteConnectionRefused, false), 0x05);
        assert_eq!(reply_code(ErrorKind::Other, false), 0x01);
    }

    fn scratch(name: &str) -> std::path::PathBuf {
        let base = std::env::var_os("TMPDIR").map(std::path::PathBuf::from).unwrap_or_else(std::env::temp_dir);
        let d = base.join(format!("simplysats-shim-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&d);
        std::fs::create_dir_all(&d).unwrap();
        d
    }

    #[test]
    fn the_primary_keystore_is_ephemeral() {
        let d = scratch("cfg");
        let cfg = build_config(d.to_str().unwrap()).unwrap();
        assert_eq!(cfg.keystore().primary_kind(), Some(ArtiKeystoreKind::Ephemeral));
        let _ = std::fs::remove_dir_all(&d);
    }

    #[tokio::test(flavor = "current_thread")]
    async fn the_relay_ends_when_the_app_closes_and_the_server_does_not() {
        let (app, app_side) = tokio::io::duplex(1024);
        let (server_side, mut server) = tokio::io::duplex(1024);
        let p: pool::Pool<u8> = pool::Pool::with(1, Duration::from_secs(600), Box::new(std::time::Instant::now));
        let key = pool::parse_key(b"lookup:a").unwrap();
        let lease = p.acquire(&key, || 0).unwrap();
        let task = tokio::spawn(async move {
            let _lease = lease;
            relay(app_side, server_side).await;
        });
        let mut app = app;
        app.write_all(b"ping").await.unwrap();
        let mut got = [0u8; 4];
        server.read_exact(&mut got).await.unwrap();
        assert_eq!(&got, b"ping");
        app.shutdown().await.unwrap();
        tokio::time::timeout(Duration::from_secs(5), task).await.expect("the relay is still waiting for the server").unwrap();
        assert_eq!(server.read(&mut got).await.unwrap(), 0, "the server saw no end of stream");
        let other = pool::parse_key(b"lookup:b").unwrap();
        assert!(p.acquire(&other, || 1).is_ok(), "the group is still held");
    }

    #[tokio::test(flavor = "current_thread")]
    async fn the_relay_ends_when_the_server_closes_and_the_app_does_not() {
        let (mut app, app_side) = tokio::io::duplex(1024);
        let (server_side, mut server) = tokio::io::duplex(1024);
        let task = tokio::spawn(relay(app_side, server_side));
        server.write_all(b"pong").await.unwrap();
        server.shutdown().await.unwrap();
        tokio::time::timeout(Duration::from_secs(5), task).await.expect("the relay is still waiting for the app").unwrap();
        let mut got = Vec::new();
        app.read_to_end(&mut got).await.unwrap();
        assert_eq!(got, b"pong");
    }

    async fn pair() -> (TcpStream, TcpStream) {
        let l = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let c = TcpStream::connect(l.local_addr().unwrap()).await.unwrap();
        let (s, _) = l.accept().await.unwrap();
        (c, s)
    }

    const SECRET: &[u8] = b"0123456789abcdef";

    async fn client_auth(c: &mut TcpStream, user: &[u8]) -> [u8; 2] {
        c.write_all(&[5, 1, 2]).await.unwrap();
        let mut m = [0u8; 2];
        c.read_exact(&mut m).await.unwrap();
        let mut msg = vec![1, user.len() as u8];
        msg.extend_from_slice(user);
        msg.extend_from_slice(&[1, b'x']);
        c.write_all(&msg).await.unwrap();
        let mut r = [0u8; 2];
        c.read_exact(&mut r).await.unwrap();
        r
    }

    #[tokio::test(flavor = "multi_thread", worker_threads = 2)]
    async fn silent_connections_do_not_shut_out_an_authenticated_one() {
        let pre = Arc::new(PreAuth::new());
        let slots = Arc::new(Semaphore::new(MAX_CONNECTIONS));
        let mut silent = Vec::new();
        let mut tasks = Vec::new();
        for _ in 0..MAX_CONNECTIONS {
            let (c, s) = pair().await;
            silent.push(c);
            let (pre, slots) = (pre.clone(), slots.clone());
            tasks.push(tokio::spawn(async move { admit(s, SECRET, &pre, &slots).await.is_some() }));
        }
        tokio::time::sleep(Duration::from_millis(200)).await;
        assert_eq!(slots.available_permits(), MAX_CONNECTIONS, "silent connections took served slots");
        let (mut c, s) = pair().await;
        let (pre2, slots2) = (pre.clone(), slots.clone());
        let t = tokio::spawn(async move { admit(s, SECRET, &pre2, &slots2).await });
        assert_eq!(client_auth(&mut c, SECRET).await, [1, 0]);
        let got = t.await.unwrap();
        assert!(got.is_some(), "the authenticated connection was refused");
        assert_eq!(slots.available_permits(), MAX_CONNECTIONS - 1);
        for t in tasks {
            assert!(!t.await.unwrap());
        }
    }

    #[tokio::test(flavor = "multi_thread", worker_threads = 2)]
    async fn a_failed_handshake_gets_only_its_own_refusal() {
        let pre = PreAuth::new();
        let slots = Arc::new(Semaphore::new(MAX_CONNECTIONS));
        let (mut c, s) = pair().await;
        let t = tokio::spawn(async move { admit(s, SECRET, &pre, &slots).await.is_some() });
        assert_eq!(client_auth(&mut c, b"wrong-credentials").await, [1, 1]);
        assert!(!t.await.unwrap());
        let mut rest = Vec::new();
        c.read_to_end(&mut rest).await.unwrap();
        assert!(rest.is_empty(), "bytes followed the refusal: {rest:?}");
    }
}
