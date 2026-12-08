// Copyright (c) 2026 SimplySats contributors. Licensed under the MIT licence, see LICENSE.

//! Bounded isolation-group pool for the shim's SOCKS listener.
//!
//! Before: every accepted SOCKS connection called `TorClient::isolated_client()`, which mints a fresh
//! Arti isolation token, so every connection needed its own circuit: the circuit rate equalled the
//! connection rate. That is the worst case on a network that is already struggling to build circuits.
//!
//! Now: connections are grouped by a key, (identity, purpose), taken from the RFC 1929 password the
//! client sends. All connections with the same key share ONE isolated client, so they may share
//! circuits; connections with different keys never do. At most `MAX_GROUPS` groups are alive. A group
//! with no open connection that has been idle for `IDLE_EXPIRY` is dropped. Per-identity groups (a key
//! with an identity) are capped `RESERVED_SHARED` below the total, so the app-wide purposes (keys with
//! no identity) always have room. When a new key needs room, the least recently used group with NO open
//! connection is dropped (for a per-identity key, only another per-identity group). Only when every
//! candidate has an open connection is the new key REFUSED with a coded error (`PoolError::Full`, SOCKS
//! reply `REPLY_POOL_FULL`). Without the reserve, many busy per-identity groups could keep every slot
//! fresh and refuse the app-wide purposes for as long as the app was open. The pool never hands an
//! existing group to a different key (a dropped key comes back with a NEW client), and the caller never
//! falls back to a non-Tor path.
//!
//! The password format is `purpose` or `purpose:identity` (split at the first ':'). An absent identity
//! means "the app's single identity". Existing clients that send one fixed password therefore map
//! to one group, as they did when Tor itself keyed circuits by SOCKS credentials.
//!
//! Pure std: no Arti types, so it is unit-tested on the host. `T` is the client handle (an
//! `Arc<TorClient<..>>` in the shim).

use std::collections::{HashMap, VecDeque};
use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// The most isolation groups alive at once.
pub const MAX_GROUPS: usize = 16;
/// Slots per-identity groups can never take, kept for the app-wide purposes (keys with no identity).
pub const RESERVED_SHARED: usize = 5;
/// A group with no open connection is dropped after this long unused.
pub const IDLE_EXPIRY: Duration = Duration::from_secs(10 * 60);
/// Longest key (RFC 1929 limits the password to 255 bytes).
pub const MAX_KEY_LEN: usize = 255;
/// SOCKS5 reply code the shim sends when the pool is full. Outside RFC 1928 (0x00..0x08) and Tor's
/// onion codes (0xF0..0xF7), so a client can tell it from every other failure.
pub const REPLY_POOL_FULL: u8 = 0xE0;
/// SOCKS5 reply code for an unusable isolation key.
pub const REPLY_BAD_KEY: u8 = 0xE1;

#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct GroupKey {
    pub identity: String,
    pub purpose: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PoolError {
    /// `MAX_GROUPS` groups are alive and none is idle long enough to drop.
    Full,
    /// The key is empty, not UTF-8, or has an empty purpose.
    BadKey,
}

impl PoolError {
    pub fn reply_code(self) -> u8 {
        match self {
            PoolError::Full => REPLY_POOL_FULL,
            PoolError::BadKey => REPLY_BAD_KEY,
        }
    }
}

/// Map the RFC 1929 password to a group key.
pub fn parse_key(password: &[u8]) -> Result<GroupKey, PoolError> {
    if password.is_empty() || password.len() > MAX_KEY_LEN {
        return Err(PoolError::BadKey);
    }
    let text = std::str::from_utf8(password).map_err(|_| PoolError::BadKey)?;
    let (purpose, identity) = match text.split_once(':') {
        Some((p, i)) => (p, i),
        None => (text, ""),
    };
    if purpose.is_empty() {
        return Err(PoolError::BadKey);
    }
    Ok(GroupKey { identity: identity.to_string(), purpose: purpose.to_string() })
}

struct Group<T> {
    client: T,
    active: Arc<AtomicUsize>,
    last_used: Instant,
}

#[derive(Default)]
struct Counters {
    groups_created: AtomicU64,
    groups_expired: AtomicU64,
    refusals: AtomicU64,
    connects: AtomicU64,
}

struct Inner<T> {
    groups: HashMap<GroupKey, Group<T>>,
    /// Times of recent group creations and connect attempts, for the per-minute figures.
    created_at: VecDeque<Instant>,
    connect_at: VecDeque<Instant>,
}

/// A snapshot for diagnostics. "Circuits" are not counted directly (Arti exposes no such counter);
/// `groups_created_last_min` is the number of NEW isolation groups, each of which forces at least one
/// new circuit, and `connects_last_min` is the number of stream attempts. Circuit creation is bounded
/// by groups_created plus whatever Arti rebuilds on its own inside a group.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Stats {
    pub groups_alive: usize,
    pub max_groups: usize,
    pub groups_created_total: u64,
    pub groups_created_last_min: usize,
    pub connects_total: u64,
    pub connects_last_min: usize,
    pub groups_expired_total: u64,
    pub refusals_total: u64,
}

impl Stats {
    pub fn to_json(&self) -> String {
        format!(
            "{{\"groupsAlive\":{},\"maxGroups\":{},\"groupsCreatedTotal\":{},\"groupsCreatedLastMin\":{},\"connectsTotal\":{},\"connectsLastMin\":{},\"groupsExpiredTotal\":{},\"refusalsTotal\":{}}}",
            self.groups_alive,
            self.max_groups,
            self.groups_created_total,
            self.groups_created_last_min,
            self.connects_total,
            self.connects_last_min,
            self.groups_expired_total,
            self.refusals_total
        )
    }
}

/// A claim on one group's client. While it lives the group counts as busy and is never dropped.
pub struct Lease<T> {
    pub client: T,
    active: Arc<AtomicUsize>,
}

impl<T> Drop for Lease<T> {
    fn drop(&mut self) {
        self.active.fetch_sub(1, Ordering::SeqCst);
    }
}

pub struct Pool<T: Clone> {
    inner: Mutex<Inner<T>>,
    counters: Counters,
    max_groups: usize,
    reserved_shared: usize,
    idle: Duration,
    now: Box<dyn Fn() -> Instant + Send + Sync>,
}

impl<T: Clone> Pool<T> {
    pub fn new() -> Self {
        Self::with_reserve(MAX_GROUPS, RESERVED_SHARED, IDLE_EXPIRY, Box::new(Instant::now))
    }

    /// A pool with no reserve for the app-wide purposes (tests of the plain cap).
    pub fn with(max_groups: usize, idle: Duration, now: Box<dyn Fn() -> Instant + Send + Sync>) -> Self {
        Self::with_reserve(max_groups, 0, idle, now)
    }

    pub fn with_reserve(max_groups: usize, reserved_shared: usize, idle: Duration,
                        now: Box<dyn Fn() -> Instant + Send + Sync>) -> Self {
        Pool {
            inner: Mutex::new(Inner { groups: HashMap::new(), created_at: VecDeque::new(), connect_at: VecDeque::new() }),
            counters: Counters::default(),
            max_groups,
            reserved_shared: reserved_shared.min(max_groups.saturating_sub(1)),
            idle,
            now,
        }
    }

    /// The least recently used group that `eligible` accepts and that has no open connection.
    fn lru_idle(inner: &Inner<T>, eligible: impl Fn(&GroupKey) -> bool) -> Option<GroupKey> {
        inner
            .groups
            .iter()
            .filter(|(k, g)| eligible(k) && g.active.load(Ordering::SeqCst) == 0)
            .min_by_key(|(_, g)| g.last_used)
            .map(|(k, _)| k.clone())
    }

    fn prune(window: &mut VecDeque<Instant>, now: Instant) {
        while let Some(t) = window.front() {
            if now.duration_since(*t) > Duration::from_secs(60) {
                window.pop_front();
            } else {
                break;
            }
        }
    }

    /// Drop every group with no open connection that has been idle for `idle`.
    fn expire(&self, inner: &mut Inner<T>, now: Instant) {
        let idle = self.idle;
        let before = inner.groups.len();
        inner
            .groups
            .retain(|_, g| g.active.load(Ordering::SeqCst) > 0 || now.duration_since(g.last_used) < idle);
        let dropped = (before - inner.groups.len()) as u64;
        if dropped > 0 {
            self.counters.groups_expired.fetch_add(dropped, Ordering::SeqCst);
        }
    }

    /// The client for `key`, created with `make` if the group is new. One call is one stream
    /// attempt: nothing here retries.
    pub fn acquire(&self, key: &GroupKey, make: impl FnOnce() -> T) -> Result<Lease<T>, PoolError> {
        let now = (self.now)();
        let mut inner = self.inner.lock().unwrap_or_else(|p| p.into_inner());
        Self::prune(&mut inner.connect_at, now);
        inner.connect_at.push_back(now);
        self.counters.connects.fetch_add(1, Ordering::SeqCst);
        self.expire(&mut inner, now);
        if !inner.groups.contains_key(key) {
            let per_identity = |k: &GroupKey| !k.identity.is_empty();
            let shared = !per_identity(key);
            let per_identity_cap = self.max_groups - self.reserved_shared;
            let per_identity_alive = inner.groups.keys().filter(|k| per_identity(k)).count();
            if inner.groups.len() >= self.max_groups || (!shared && per_identity_alive >= per_identity_cap) {
                // Make room from a group with no open connection, least recently used first. A per-identity key displaces
                // another per-identity group, or an app-wide one only beyond the reserve; an app-wide key takes any idle
                // group, per-identity ones first.
                let shared_alive = inner.groups.len() - per_identity_alive;
                let victim = Self::lru_idle(&inner, per_identity).or_else(|| {
                    if shared || shared_alive > self.reserved_shared { Self::lru_idle(&inner, |_| true) } else { None }
                });
                match victim {
                    Some(v) => {
                        inner.groups.remove(&v);
                        self.counters.groups_expired.fetch_add(1, Ordering::SeqCst);
                    }
                    None => {
                        self.counters.refusals.fetch_add(1, Ordering::SeqCst);
                        return Err(PoolError::Full);
                    }
                }
            }
            Self::prune(&mut inner.created_at, now);
            inner.created_at.push_back(now);
            self.counters.groups_created.fetch_add(1, Ordering::SeqCst);
            inner.groups.insert(
                key.clone(),
                Group { client: make(), active: Arc::new(AtomicUsize::new(0)), last_used: now },
            );
        }
        let g = inner.groups.get_mut(key).expect("group present");
        g.last_used = now;
        g.active.fetch_add(1, Ordering::SeqCst);
        Ok(Lease { client: g.client.clone(), active: g.active.clone() })
    }

    pub fn stats(&self) -> Stats {
        let now = (self.now)();
        let mut inner = self.inner.lock().unwrap_or_else(|p| p.into_inner());
        Self::prune(&mut inner.created_at, now);
        Self::prune(&mut inner.connect_at, now);
        Stats {
            groups_alive: inner.groups.len(),
            max_groups: self.max_groups,
            groups_created_total: self.counters.groups_created.load(Ordering::SeqCst),
            groups_created_last_min: inner.created_at.len(),
            connects_total: self.counters.connects.load(Ordering::SeqCst),
            connects_last_min: inner.connect_at.len(),
            groups_expired_total: self.counters.groups_expired.load(Ordering::SeqCst),
            refusals_total: self.counters.refusals.load(Ordering::SeqCst),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn clock() -> (Arc<Mutex<Instant>>, Box<dyn Fn() -> Instant + Send + Sync>) {
        let t = Arc::new(Mutex::new(Instant::now()));
        let t2 = t.clone();
        (t, Box::new(move || *t2.lock().unwrap()))
    }

    fn key(p: &str, i: &str) -> GroupKey {
        GroupKey { identity: i.into(), purpose: p.into() }
    }

    #[test]
    fn key_mapping() {
        assert_eq!(parse_key(b"x").unwrap(), key("x", ""));
        assert_eq!(parse_key(b"relay:alice").unwrap(), key("relay", "alice"));
        assert_eq!(parse_key(b"relay:a:b").unwrap(), key("relay", "a:b"));
        assert_eq!(parse_key(b"relay:").unwrap(), key("relay", ""));
        assert_ne!(parse_key(b"relay:alice").unwrap(), parse_key(b"relay:bob").unwrap());
        assert_ne!(parse_key(b"relay:alice").unwrap(), parse_key(b"node:alice").unwrap());
        for bad in [&b""[..], b":alice", &[0xff, 0xfe][..], &[b'a'; 256][..]] {
            assert_eq!(parse_key(bad), Err(PoolError::BadKey));
        }
        assert!(parse_key(&[b'a'; 255]).is_ok());
    }

    #[test]
    fn same_key_shares_a_client_different_keys_never_do() {
        let (_t, c) = clock();
        let p: Pool<u32> = Pool::with(8, IDLE_EXPIRY, c);
        let mut n = 0;
        let mut mk = || { n += 1; n };
        let a1 = p.acquire(&key("r", "a"), &mut mk).unwrap();
        let a2 = p.acquire(&key("r", "a"), &mut mk).unwrap();
        let b = p.acquire(&key("r", "b"), &mut mk).unwrap();
        let a_node = p.acquire(&key("n", "a"), &mut mk).unwrap();
        assert_eq!(a1.client, a2.client);
        assert_ne!(a1.client, b.client);
        assert_ne!(a1.client, a_node.client);
        assert_ne!(b.client, a_node.client);
        let s = p.stats();
        assert_eq!((s.groups_alive, s.groups_created_total, s.connects_total), (3, 3, 4));
    }

    #[test]
    fn cap_refuses_and_never_shares() {
        let (_t, c) = clock();
        let p: Pool<u32> = Pool::with(2, IDLE_EXPIRY, c);
        let _a = p.acquire(&key("r", "a"), || 1).unwrap();
        let _b = p.acquire(&key("r", "b"), || 2).unwrap();
        let err = p.acquire(&key("r", "c"), || 3).err().unwrap();
        assert_eq!(err, PoolError::Full);
        assert_eq!(err.reply_code(), REPLY_POOL_FULL);
        // existing keys still work
        assert_eq!(p.acquire(&key("r", "a"), || 9).unwrap().client, 1);
        let s = p.stats();
        assert_eq!((s.groups_alive, s.refusals_total), (2, 1));
    }

    #[test]
    fn default_cap_is_max_groups() {
        let (_t, c) = clock();
        let p: Pool<u32> = Pool::with(MAX_GROUPS, IDLE_EXPIRY, c);
        let mut held = Vec::new();
        for i in 0..MAX_GROUPS {
            held.push(p.acquire(&key("r", &i.to_string()), || i as u32).unwrap());
        }
        assert_eq!(MAX_GROUPS, 16);
        assert_eq!(p.stats().max_groups, 16);
        assert_eq!(p.acquire(&key("r", "extra"), || 99).err(), Some(PoolError::Full));
    }

    #[test]
    fn idle_groups_expire_busy_ones_do_not() {
        let (t, c) = clock();
        let p: Pool<u32> = Pool::with(3, Duration::from_secs(600), c);
        let busy = p.acquire(&key("r", "a"), || 1).unwrap(); // held open
        drop(p.acquire(&key("r", "b"), || 2).unwrap());       // released at once
        *t.lock().unwrap() += Duration::from_secs(601);
        // b expired on its own; a is busy so it stays
        let c3 = p.acquire(&key("r", "c"), || 3).unwrap();
        assert_eq!(c3.client, 3);
        let s = p.stats();
        assert_eq!((s.groups_alive, s.groups_expired_total), (2, 1));
        assert_eq!(busy.client, 1);
        // b comes back as a NEW group (new client), not the old one
        assert_eq!(p.acquire(&key("r", "b"), || 22).unwrap().client, 22);
    }

    #[test]
    fn a_full_pool_drops_its_least_recently_used_idle_group_rather_than_refuse() {
        let (t, c) = clock();
        let p: Pool<u32> = Pool::with(2, Duration::from_secs(600), c);
        let busy = p.acquire(&key("r", "a"), || 1).unwrap(); // held open: never dropped
        drop(p.acquire(&key("r", "b"), || 2).unwrap());       // idle, but well inside its expiry
        *t.lock().unwrap() += Duration::from_secs(5);
        let c3 = p.acquire(&key("r", "c"), || 3).unwrap();    // b makes way, not a
        assert_eq!((busy.client, c3.client), (1, 3));
        // nothing left that is idle: refused, and never shared
        assert_eq!(p.acquire(&key("r", "d"), || 4).err(), Some(PoolError::Full));
        drop(c3);
        // b comes back as a NEW client, never c's
        assert_eq!(p.acquire(&key("r", "b"), || 22).unwrap().client, 22);
    }

    #[test]
    fn account_lookups_can_never_take_the_app_wide_reserve() {
        // 16 slots, 5 reserved: a pass over many identities keeps its lookup groups busy or fresh, and
        // the app-wide purposes must still get through.
        let (_t, c) = clock();
        let p: Pool<u32> = Pool::with_reserve(MAX_GROUPS, RESERVED_SHARED, IDLE_EXPIRY, c);
        let mut held = Vec::new();
        for i in 0..(MAX_GROUPS - RESERVED_SHARED) {
            held.push(p.acquire(&key("lookup", &format!("acct{i}")), || i as u32).unwrap());
        }
        // the per-identity cap is reached and every lookup is busy: one more account waits ...
        assert_eq!(p.acquire(&key("lookup", "acct-extra"), || 99).err(), Some(PoolError::Full));
        // ... but every app-wide purpose still fits
        for (n, purpose) in ["broadcast", "headers", "lookup", "sweep", "paymail"].iter().enumerate() {
            assert!(p.acquire(&key(purpose, ""), || 100 + n as u32).is_ok(), "{purpose} refused");
        }
        assert_eq!(p.stats().groups_alive, MAX_GROUPS);
    }

    #[test]
    fn an_extra_account_displaces_an_idle_account_never_an_app_wide_group() {
        let (t, c) = clock();
        let p: Pool<u32> = Pool::with_reserve(4, 2, IDLE_EXPIRY, c);
        drop(p.acquire(&key("broadcast", ""), || 1).unwrap()); // idle app-wide group, oldest of all
        *t.lock().unwrap() += Duration::from_secs(1);
        drop(p.acquire(&key("lookup", "a"), || 2).unwrap());   // idle account
        *t.lock().unwrap() += Duration::from_secs(1);
        let _b = p.acquire(&key("lookup", "b"), || 3).unwrap(); // busy account
        *t.lock().unwrap() += Duration::from_secs(1);
        // per-identity cap (4 - 2 = 2) reached: account c displaces idle account a, not broadcast
        let c4 = p.acquire(&key("lookup", "c"), || 4).unwrap();
        assert_eq!(c4.client, 4);
        assert_eq!(p.acquire(&key("broadcast", ""), || 9).unwrap().client, 1); // still the same client
        assert_eq!(p.acquire(&key("lookup", "a"), || 5).err(), Some(PoolError::Full)); // b and c busy
    }

    #[test]
    fn use_refreshes_the_idle_clock() {
        let (t, c) = clock();
        let p: Pool<u32> = Pool::with(1, Duration::from_secs(600), c);
        drop(p.acquire(&key("r", "a"), || 1).unwrap());
        *t.lock().unwrap() += Duration::from_secs(400);
        drop(p.acquire(&key("r", "a"), || 9).unwrap());
        *t.lock().unwrap() += Duration::from_secs(400);
        assert_eq!(p.acquire(&key("r", "a"), || 9).unwrap().client, 1); // still the first client
    }

    #[test]
    fn per_minute_figures_window() {
        let (t, c) = clock();
        let p: Pool<u32> = Pool::with(8, IDLE_EXPIRY, c);
        for i in 0..5 {
            drop(p.acquire(&key("r", &i.to_string()), || 0).unwrap());
        }
        for _ in 0..20 {
            drop(p.acquire(&key("r", "0"), || 0).unwrap());
        }
        let s = p.stats();
        assert_eq!((s.groups_created_last_min, s.connects_last_min), (5, 25));
        *t.lock().unwrap() += Duration::from_secs(61);
        let s = p.stats();
        assert_eq!((s.groups_created_last_min, s.connects_last_min), (0, 0));
        assert_eq!((s.groups_created_total, s.connects_total), (5, 25));
        assert!(s.to_json().contains("\"groupsCreatedLastMin\":0"));
    }
}
