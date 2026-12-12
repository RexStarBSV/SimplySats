# Time, time zones and daylight saving

One rule governs every date and time in SimplySats:

> **Calculate in UTC epoch (or a monotonic clock). Localize only for display. Convert instant to local, never local to instant.**

This keeps money, consensus and clock logic independent of the device's time zone and of daylight-saving
transitions, and it makes the classic time-zone and DST bugs structurally unreachable.

## The three layers

**1. Calculations and comparisons: UTC epoch or monotonic — zone-independent.**
Block timestamps are UTC epoch seconds, and the device "now" is `System.currentTimeMillis()/1000`, which is
UTC-since-1970 regardless of the device's zone. So the header clock checks (`ClockCheck`, `MAX_FUTURE_SECONDS`,
median-time-past), coin/ledger times, and all spend logic are pure epoch arithmetic. The unlock throttle uses a
monotonic clock plus a boot id, not wall time. Changing the phone's time zone, or a DST spring-forward or
fall-back, changes none of these: an instant is the same count of seconds whatever its local representation.

**2. Portable artifacts: explicit UTC.**
Anything written to a file or printed uses `ZoneOffset.UTC`, so two users in different zones produce the same
string for the same instant and the output is reproducible (the gold vectors depend on it):
- backup filename date — `BackupFormat.isoDate` (`core/backup/BackupFormat.kt`).
- PDF backup-sheet date — `PrintViewModel.date` (`core/vm/PrintViewModel.kt`).
`ZoneOffset.UTC` is a fixed offset with no DST, so these never shift.

**3. Human-facing display: the device's local zone.**
Dates shown to the user use `ZoneId.systemDefault()`, so they read against the user's own calendar:
- history day-grouping — `WalletViewModels` (`core/vm/WalletViewModels.kt`).
- date/time formatting — `ui/Format.kt`.
- the fiat "today / entered on" date — `ShellViewModels` (`core/vm/ShellViewModels.kt`).
`java.time` applies the correct offset, DST included, for each specific instant from the IANA zone database. A
day that contains a DST transition is 23 or 25 hours long, but each instant still maps to exactly one local
calendar day, so the grouping has no off-by-one.

## Why DST can never cause an ambiguity bug here

The two classic DST bugs only happen when you take a local wall-clock time and ask "what instant is that?":
- the spring-forward **gap** — a local time that does not exist (2:30 a.m. when clocks jump 2:00 to 3:00);
- the fall-back **overlap** — a local time that happens twice (1:30 a.m. before and after the shift).

SimplySats never asks that question. Every conversion starts from an epoch instant and produces a local
date-time, which is always unambiguous. There is no `LocalDateTime` or `LocalDate` that is parsed back into an
instant for any calculation. (The only `Instant.parse` in the code, in `core/signer/SignerWire.kt`, parses
ISO-8601 instants — UTC/offset timestamps, not local wall times — and compares them as `epochSecond`.)

## Relation to the clock-correctness work

Time zone and DST are a *display* concern and are separate from the clock being *wrong*. A phone that springs
forward still has a correct epoch clock; only its displayed local time jumps an hour, so a DST transition never
trips a clock-behind/ahead flag. The thing that does affect logic is the *absolute* time being wrong, which is
handled in the header layer (see `headers.md`): the chain is the trusted clock, a header dated past the device
clock is flagged, not refused, and a clock set far behind real time is told to set the date and time accurately.

## Rule for contributors

New time code keeps calculations in UTC epoch (or monotonic) and converts an instant to local only for display.
Never parse a local wall-clock time into an instant for logic. Use `ZoneOffset.UTC` for anything stored,
printed or hashed; use `ZoneId.systemDefault()` only for what the user reads.
