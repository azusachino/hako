# 0005: Local-first collection, tracker plugins, activity log, and Kazumi shell

Status: accepted, 2026-12-14.
Supersedes v0.2's 4-tab navigation (AC-28), AC-8's non-empty link requirement, and [ADR 0004](0004-settings-appearance-and-backup.md)'s 4th-tab Settings placement, Backup v2 shape, and Pure Black `surfaceContainerLow` tone.

## Context

v0.2 put covers, titles, themes, and settings on top of v0.1's sync engine, but left four structural debts:

1. **Tracker-bound items.** `Item` required at least one tracker link (AC-8), and covers and multi-language titles lived only on `links.confirmed_*`. A title not yet on a signed-in tracker could not be logged, and `SortOrder.LAST_UPDATED` read `statusChangedAt`, which `+1` never updated.
2. **No activity history.** `items` held only current status and progress, so the app could not answer what was watched or read this week without faking counts from `statusChangedAt`.
3. **Hard-coded tracker branching.** Search, add, and detail screens branched directly on the three `TrackerId`s instead of reading a plugin registry, and `AniListTracker` sent an empty Bearer `Authorization` header when signed out, blocking unauthenticated catalog search.
4. **Heavy navigation chrome and permanent Inbox.** Four bottom tabs (`Library`, `Search`, `Inbox`, `Settings`) gave Settings and an usually-empty Inbox permanent primary slots, while cover cards drew text over dark scrims on top of art.

v0.3 resolves all four in one coordinated domain and UI redesign before adding more trackers.

## Decision

### 1. Local-first `0..N` links with app-owned metadata on `items` (Room v6)

An `Item` may have `0` to `N` links (at most one per plugin supporting its `Kind`).
`items` gains app-owned `coverUrl`, `titles` (multi-language display names), and `updatedAt` (updated on every status or progress change).
`HakoDao.save(SyncState)` preserves those columns across sync-engine writes, and `HakoRepository.library()` reads `Item`, `Link`s, and `OwedWrite`s in a single `@Transaction` Room query so UI observers never see an intermediate frame with a pending write next to stale progress (`#1`).
v0.2 Slice 22 (franchise grouping, which had claimed Room v6) is deferred past v0.3 so Room v6 serves this migration cleanly.

### 2. Append-only `activity_log` in Room v6 and Backup v3

Room v6 adds an append-only `activity_log` table (`ActivityEvent`: timestamp, `itemId`, `itemTitle` snapshot, `kind`, `source` in `LOCAL` / `REMOTE_PULL` / `CORRECTION`, previous/new status and progress, signed `delta`).
Events are written on local logging (`+1`, page edit, `Finish`, status change, *Correct progress*) and on remote-pull advances — never on bulk collection imports or Rule 14 silent link hydrations.
Deleting an item keeps its historical log rows.
`BackupDocument` bumps to `version = 3` to include `activityLog` and the v6 item/inbox cover and title fields; `BackupCodec` migrates `v1` and `v2` forward and refuses `version > 3`, still carrying zero credentials.

### 3. Modular `TrackerPlugin` registry with DataStore enable/pin preferences

`:core` defines a `TrackerPlugin` descriptor (id, display name, supported kinds, auth requirement for search, import capability, link URL template); `:app` wires a `TrackerPluginRegistry` backed by DataStore keys `enabledPlugins` and `pinnedSearchPlugins`.
Global Search queries all enabled, pinned plugins for the selected `Kind` concurrently; `BangumiTracker` and `AniListTracker` omit the `Authorization` header when `token.isBlank()` so 0-tracker users can search and hydrate covers/metadata without signing in.
Disabling a plugin pauses its pull, drain, and search while preserving stored `Link` rows.

### 4. 3-tab Kazumi shell, Rule 14 silent auto-merge, and OLED tonal contrast

- **Navigation:** Portrait (`<600dp`) uses a 3-tab `NavigationBar` (`Home`, `Collection`, `Stats`); wide layouts (`>=600dp`) use a `NavigationRail` with a leading Search FAB. `Search`, tonal `Sync`, and `Settings` live in a flat (`0dp` scrolled-under elevation) top bar.
- **Silent auto-merge & triage (Rule 14):** Pulled remote entries with no link auto-link silently when all 6 conjunctive guards in [spec.md](../spec.md#sync-rules) pass (same `Kind`, free plugin slot, not ignored, exact ISBN or exact normalized title with compatible `total`, 1-to-1 unique locally and in the pull batch). Only exceptions persist in `inbox` (now with `coverUrl` and `titles`) and appear as a conditional tonal banner atop Home opening `TriageSheet`.
- **Kazumi M3 tonal hierarchy & Pure Black:** Cards use `0dp` elevation and M3 surface tiers (`surface` -> `surfaceContainerLow` -> `surfaceContainerHigh` -> `surfaceContainerHighest`), with clean art and metadata footers below covers instead of scrim overlays. Because tonal cards rely on `surfaceContainerLow` rather than shadows, `ColorScheme.withPureBlack()` sets only `background`, `surface`, `surfaceDim`, and `surfaceContainerLowest` to `#000000`, keeping `surfaceContainerLow` at `neutral.tone(10)` so cards remain visibly raised on OLED screens.

## Why

- **Local-first before multi-tracker:** Letting items exist with `0` links makes offline logging, manual entries, and delayed tracker binding first-class instead of special cases, and aligns `hako` with Mihon's collection model.
- **Truthful Stats from day one:** Separating `activity_log` from `items` and excluding bulk imports prevents importing 200 historical titles from creating a fake 200-item spike today, while signed `CORRECTION` deltas let accidental `+1` fixes net to `0` on the same day.
- **Plugins over switch statements:** Adding MyAnimeList, Douban, or another tracker later becomes one plugin implementation and registry entry instead of touching Search, Add, Detail, and Settings screens.
- **3 tabs + exception-only triage:** Daily use is 90% logging active items (`Home`), browsing (`Collection`), and reviewing rhythm (`Stats`). Moving `Settings` and `Search` to the top bar and retiring the permanent `Inbox` tab removes dead chrome while keeping every action one tap away.
- **Strict 6-guard auto-merge:** Requiring exact `Kind`, unique 1-to-1 matches, and compatible `total` / ISBN prevents silent corruption between Season 1 / Season 2, TV / OVA, or Manga / Light Novel entries; anything ambiguous falls back to `TriageSheet`.

## Consequences

- `MIGRATION_5_6` must backfill `items.coverUrl`, `items.titles`, and `items.updatedAt` from existing `links` and `statusChangedAt` without losing user data, and must be proven by a Room migration test on a v5 fixture.
- Adding, quick-finishing, binding, or relinking a tracker now reads the remote entry best-effort and immediately queues an `OwedWrite` + drain when remote differs, fixing v0.2's dropped initial writes.
- `Settings -> Library` is renamed `Settings -> Collection` and gains `All` as a valid default tab plus Grid/List view persistence.
- Franchise grouping (AC-33) remains unimplemented until a post-v0.3 release; no schema column is reserved for it in Room v6.
- Existing v0.1 and v0.2 backups (`version: 1`, `version: 2`) remain restorable through `BackupCodec` migration to `version: 3` with an empty `activityLog`.
