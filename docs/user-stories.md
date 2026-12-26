# Hako user stories (v0.3)

Canonical UX contract for v0.3. Each story states its trigger, flow, sync rules, Kazumi-aligned layout cues, and proving acceptance criteria in [spec.md](spec.md).

## Screen and navigation map

| Surface | Entry | Role |
| --- | --- | --- |
| **Home** (tab 1) | Bottom nav / `NavigationRail` | `CURRENT` items started and not finished, today's airing anime first, then `updatedAt` desc, plus conditional banners for triage, duplicates and works that look finished |
| **Collection** (tab 2) | Bottom nav / `NavigationRail` | Full shelf: `All` + 5 status pill tabs, `Kind` filter chips, sort, inline search, Grid/List toggle |
| **Stats** (tab 3) | Bottom nav / `NavigationRail` | Hero totals, 14-day bar / 12-week heatmap, in-progress breakdown, reverse-chronological activity feed |
| **Global Search** | Top-bar Search icon (`<600dp`) or `NavigationRail` Search FAB (`>=600dp`) | Pinned search across enabled pinned `TrackerPlugin`s + *Create local item* |
| **Sync** | Top-bar tonal Sync pill (and pull-to-refresh on Home/Collection) | Shows overall sync state (synced, pending, failed); tap runs pull + outbox drain |
| **Settings** | Top-bar Settings icon | Six sections: `Appearance`, `Collection`, `Sync`, `Trackers`, `Backup`, `About` |
| **Detail** (`ItemScreen`) | Tap any item card (Home, Collection, Stats Recent Log, or tracked Search result) | Blurred-cover hero, local status/progress/correction/remove, `Tracking` button, related works, item activity slice |
| **Add & Track** (modal sheet) | Tap a Global Search result or an untracked Related work | 1-step `Add to Collection` or `Mark Finished` with auto-suggested counterparts |
| **Tracking** (modal sheet) | Tap `Tracking` button on Detail | Per-plugin bindings, `[Status | Progress / Total]` bar, inline sync state + Retry, bind/re-match/unlink/offset |
| **Triage** (modal sheet) | Tap `Review` on Home Triage banner | Resolve unmatched remote pull entries (`Link to…`, `Add to Collection`, `Ignore`) |

Adaptive shell: `<600dp` uses a 3-destination Material 3 `NavigationBar` (`Home`, `Collection`, `Stats`) with independent per-tab back stacks; `>=600dp` uses a `NavigationRail` (`surfaceContainer`, leading flat Search FAB) beside a `16dp` left-rounded content surface.

## Kazumi-to-Compose visual tokens

Elevation is `0dp` throughout; hierarchy comes from M3 tonal surfaces rather than drop shadows.

| Element | Surface / container | Geometry & typography | Notes |
| --- | --- | --- | --- |
| Screen backdrop | `surface` | Edge-to-edge, transparent status/nav bars | Pure Black sets `background`, `surface`, `surfaceDim`, `surfaceContainerLowest` to `#000000` |
| Top bar (`SysAppBar`) | `surface` (`scrolledUnderElevation = 0dp`) | Fixed height (`64`–`72dp`), left-aligned `headlineSmall` w700 | Trailing Search icon, tonal Sync pill, Settings icon |
| Tonal card / list tile | `surfaceContainerLow` | `16dp` radius (`20dp` wide); list cover `80×120dp` (`8dp` radius), `12dp` gap | Pure Black preserves `surfaceContainerLow` at `neutral.tone(10)` so cards stay visibly raised (AC-76) |
| Collection poster card | `surfaceContainerLow` | `0.65` cover flush to top, `16dp` radius, 3 cols portrait (up to 6 landscape) | No text or scrim overlaid on cover; 2-line w600 title + metadata + `more_horiz` in footer below art |
| Search poster card | Transparent / borderless | `0.7` rounded cover (`12`–`16dp`), `12dp` cross / `20dp` main gap | Clean cover; 2-line `titleSmall` w600 + plugin/total line below |
| Search bar | `surfaceContainerHigh` | `64dp` height pill, `0dp` elevation | Pins above results once submitted |
| Status pill `TabBar` | `primary` pill (`24dp` radius) | `48dp` height, `0dp` divider, horizontally scrollable | `All`, `Current`, `Planning`, `Completed`, `Paused`, `Dropped` with live counts |
| Grid/List toggle | `surfaceContainer` / `secondaryContainer` | M3 Expressive `ConnectedButtonGroup`, `40dp` height, `2dp` gap | Outer `20dp` pill, inner `8dp` (`20dp` selected) |
| Detail hero header | Blurred cover (`0.4` alpha gradient -> `surface`) | `0.65` sharp poster (`16dp` gap) + metadata + `OutlinedButton` `Tracking` | Related works use `108dp`-high `14dp`-radius `surfaceContainerLow` cards |
| Modal sheets | `surface` | `28dp` top corners, `32×4dp` drag handle, max height `0.9` | Used for `Add & Track`, `Tracking`, `Triage` |
| Tracking stats bar | `surfaceContainerHighest` | `12dp` radius, 2-cell segmented row `[Status | Progress / Total]` | Score cell omitted (scores are out of scope) |
| Stats hero panel | `primaryContainer` | `28dp` radius, `displaySmall` w800 with `tnum` tabular numerals | Vertical dividers between Completed, Active, This month |

## User stories

### US-1: Active daily logging on Home (`+1`, page edit, `Finish`, Undo)

- **Trigger**: App launch (opens **Home**).
- **Flow**:
  1. Home lists `CURRENT` items with progress above 0 and below a known total: today's airing anime first, then `updatedAt` descending (AC-62, AC-88).
  2. Tapping `+1` (anime/manga) increments progress by 1; tapping `Page n / total` (books and any kind) opens a compact numeric keypad sheet; tapping `Finish` sets `status = COMPLETED` and `progress = total ?: progress`.
  3. Room updates immediately offline, queues an `OwedWrite` per bound plugin (zero writes for 0-plugin items), updates `updatedAt`, and appends one `LOCAL` `activity_log` row.
  4. A snackbar reads `"Logged <Unit> <n> · Undo"`. Tapping **Undo** reverts the item's status/progress/`updatedAt`, restores prior owed writes, and deletes the transient `activity_log` row.
  5. When progress reaches a known `total`, the item auto-completes and moves off Home.
  6. Pull-to-refresh or tapping the top-bar Sync pill runs pull + outbox drain.
  7. Empty state offers `Search to Add` and `Browse Collection`, with no import button.
- **Sync rules**: Rules 1, 2, 5, 12, 13.
- **Layout & surface cues**: Flat `SysAppBar` with bold `Home` title, Search icon, tonal Sync pill, and Settings icon. Horizontal `TonalCard` rows (`surfaceContainerLow`, `16dp` radius, `80×120dp` left cover, 2-line `titleMedium` w700, `bodySmall` `onSurfaceVariant` unit/plugin/sync-dot subtitle, thin linear progress bar, `40dp` tonal action pills).
- **Proving ACs**: AC-9, AC-10, AC-11, AC-37, AC-38, AC-51, AC-57, AC-58, AC-62, AC-67, AC-88.

### US-2: Global Search to 1-step `Add & Track` or `Mark Finished`

- **Trigger**: Tap top-bar Search icon (`<600dp`) or `NavigationRail` Search FAB (`>=600dp`).
- **Flow**:
  1. Pre-search shows recent queries (with per-row remove and `Clear`) plus a `"Create local item"` row (manual title, kind, optional total, status) for offline or unlisted titles.
  2. Submitting a query searches all enabled, pinned `TrackerPlugin`s supporting the selected `Kind` concurrently. Bangumi and AniList execute unauthenticated public search when signed out; auth-gated plugins (Hardcover) require sign-in.
  3. Results already linked in Collection show an `"In Collection"` badge; tapping one opens `ItemScreen`.
  4. Tapping an untracked result opens the **`Add & Track`** modal sheet:
     - Header: cover, title, kind, total (hydrated via `factsOf` for book ISBN/pages), optional status selector (default `CURRENT`).
     - Counterparts: one row per *other* enabled, signed-in plugin for `Kind`, showing `bestMatch` (cover, title, year/count) pre-selected with `Confirm ✓`, `Change` (inline search), or `Skip`. Works cleanly with `0`, `1`, or `N` signed-in plugins.
     - Sticky footer: tonal **`Add to Collection`** and filled **`Mark Finished`** (`COMPLETED`, `progress = total ?: 0`).
  5. Confirming writes the `Item` (with app-owned `coverUrl`, `titles`, `updatedAt`), reads each confirmed remote entry best-effort to queue an initial `OwedWrite` only where remote differs, enqueues drain, and appends one `LOCAL` `activity_log` row. Re-tapping on an already-tracked work updates it idempotently in place.
- **Sync rules**: Rules 1, 2, 5, 9, 13.
- **Layout & surface cues**: Pinned `64dp` `surfaceContainerHigh` pill `SearchBar`, plugin + kind `FilterChip` row, borderless `0.7` poster grid (`12dp` cross / `20dp` main gap, clean rounded cover, 2-line title + plugin/total below), `28dp` modal `Add & Track` sheet.
- **Proving ACs**: AC-26, AC-36, AC-58, AC-59, AC-60, AC-61, AC-67.

### US-3: Inspecting an item and managing bindings (`Detail` -> `TrackingSheet`)

- **Trigger**: Tap any item card from Home, Collection, Stats Recent Log, or an `"In Collection"` search result.
- **Flow**:
  1. Detail shows local status menu, tappable `Progress / Total` (*Correct progress* dialog with Rule 4 exact-overwrite warning), `+1` / `Update page`, a **`Tracking`** summary button (`"N trackers · Synced/Pending/Failed"`, or `"Local only"` when 0), Bangumi `Related works` (tapping an untracked relation opens `Add & Track` prefilled), the item's recent activity rows, and overflow `Remove from Collection` (local-only delete, Rule 11).
  2. Tapping **`Tracking`** opens **`TrackingSheet`**, listing every enabled `TrackerPlugin` supporting `item.kind`:
     - Bound plugin: `[Logo | Remote Title | Overflow (Re-match, Episode offset [anime], Open URL, Unlink)]` above a 2-cell `[Remote Status | Remote Progress / Total]` bar, plus an inline sync row (`Synced`, `Pending`, `Failed: <reason>` with 1-tap **Retry** that clears backoff and drains now, `Signed out -> Sign in`, or `Missing`).
     - Unbound plugin: `[Logo | Plugin Name | "+ Add tracking"]` opens an inline search prefilled via `queryFor` with `bestMatch` pre-selected; confirming binds the link, merges if remote is ahead (Rules 6–8), or queues an initial `OwedWrite` and drains immediately.
  3. Changing an anime episode offset recomputes that link's owed write and enqueues drain.
- **Sync rules**: Rules 1–4, 6–11, 13.
- **Layout & surface cues**: Blurred cover backdrop (`0.4` alpha gradient into `surface`), sharp `0.65` hero poster, metadata column, `108dp`-high `14dp`-radius `surfaceContainerLow` related-work cards, and `28dp` modal `TrackingSheet` with `surfaceContainerHighest` (`12dp` radius) 2-cell stats bars.
- **Proving ACs**: AC-12, AC-18, AC-27, AC-31, AC-32, AC-37, AC-58, AC-63, AC-64.

### US-4: Browsing, searching, and switching views on the full shelf (`Collection` tab)

- **Trigger**: Switch to the **Collection** bottom tab.
- **Flow**:
  1. Filter by status pill tab (`All`, `Current`, `Planning`, `Completed`, `Paused`, `Dropped`, each showing its live kind-filtered count) and `Kind` chips (`All`, `Anime`, `Manga`, `Book`).
  2. Narrow via expandable inline search-in-library matching `Item.title` and every language in `Item.titles`.
  3. Sort by `Last updated` (`Item.updatedAt`, updated on both status and progress edits), `Title`, or `Progress`.
  4. Switch between clean-cover **Grid** and horizontal **List** via `ConnectedButtonGroup`; the choice persists in DataStore.
  5. Change an item's status inline via the poster card's `more_horiz` menu or the list tile's status pill.
  6. Pull-to-refresh runs pull + drain.
- **Sync rules**: Rules 1, 2, 12, 13.
- **Layout & surface cues**: `48dp` scrollable pill-indicator `TabBar` (`24dp` `primary` pill, no divider), compact count + Sort menu + inline expandable search + `40dp` `ConnectedButtonGroup` Grid/List toggle; `surfaceContainerLow` `16dp` `_CollectPosterCard` (`0.65` cover flush to top, clean art, footer below) and `_CollectListTile`.
- **Proving ACs**: AC-38, AC-47, AC-57, AC-58, AC-65, AC-66, AC-73.

### US-5: Silent remote auto-merge and exception-only Home triage (`Home Banner` -> `TriageSheet`)

- **Trigger**: App-open, scheduled WorkManager, top-bar Sync, or pull-to-refresh pull completes.
- **Flow**:
  1. Linked remote entries merge and fan out (Rules 6–9), appending `REMOTE_PULL` `activity_log` rows only when local progress or status advances.
  2. Unlinked remote entries from any enabled signed-in plugin run through **Rule 14 (Silent auto-merge)**: entries satisfying all 6 conjunctive guards link and merge silently without creating an `activity_log` row for the hydration itself.
  3. Only entries failing Rule 14's guards persist in `inbox` (with `coverUrl` and `titles`).
  4. When open `inbox` count is `0`, Home renders no banner. When `> 0`, Home shows a single tonal banner atop the list (`"N remote entries need review" · [Review]`).
  5. Tapping `[Review]` opens **`TriageSheet`**, showing each entry's cover, plugin badge, remote status/progress, and 1-tap `Link to…` (same-kind local items with a free slot for that plugin, best match first), `Add to Collection`, or `Ignore`.
- **Sync rules**: Rules 6–9, 13, 14.
- **Layout & surface cues**: Conditional `surfaceContainerLow` tonal banner atop Home; `28dp` modal `TriageSheet` with cover thumbnails and single-tap action chips.
- **Proving ACs**: AC-15, AC-16, AC-67, AC-68, AC-69.

### US-6: Reading and watching rhythm (`Stats` tab)

- **Trigger**: Switch to the **Stats** bottom tab.
- **Flow**:
  1. Hero card shows **Completed** (with `Anime · Manga · Book` sub-counts), **Active** (`CURRENT` count), and **This month** (net units logged).
  2. **Activity over time** toggles between a 14-day bar chart and a 12-week heatmap computed from `activity_log`, netting same-day downward `CORRECTION` deltas against same-day increments and clamping each item-day at `>= 0`.
  3. **In-progress overview** breaks down active items by kind and shows aggregate completion progress across items with a known `total`.
  4. **Recent log** lists the latest `activity_log` events in reverse chronological order with cover thumbnail, action summary, source badge (`Local` or `via <Plugin>`), and timestamp; tapping an existing item opens `ItemScreen`.
- **Sync rules**: Rule 13.
- **Layout & surface cues**: Kazumi `MySpaceView` hero card (`primaryContainer`, `28dp` radius, `displaySmall` w800 `tnum` tabular numerals, vertical dividers) followed by `surfaceContainerLow` `16dp` `TonalCard` sections.
- **Proving ACs**: AC-57, AC-67, AC-70, AC-71.

### US-7: Configuring tracker plugins, auth, and import (`Settings -> Trackers`)

- **Trigger**: Top-bar `Settings` -> `Trackers`.
- **Flow**:
  1. Lists every registered `TrackerPlugin` from `TrackerPluginRegistry`: each row shows logo/initial, viewer account name or `Sign in`, an **Enable** toggle, and a **Pin in Global Search** toggle (stored in DataStore).
  2. Disabling a plugin pauses pull, drain, and Global Search for it while keeping existing `Link` rows intact.
  3. Bangumi and AniList sign in via browser OAuth only; Hardcover uses its token page and clipboard paste.
  4. First sign-in to an import-capable plugin (Bangumi, AniList) offers once: `"Bring in your N titles from <Plugin>?"` (AC-50). Manual `Import collection` stays inside the signed-in plugin sheet (AC-51). Bulk imports write zero `activity_log` rows (Rule 13).
- **Sync rules**: Rules 10, 13.
- **Layout & surface cues**: Flat `SysAppBar` sub-screen with `TonalCard` plugin rows.
- **Proving ACs**: AC-1 to AC-4, AC-19 to AC-21, AC-39, AC-40, AC-49 to AC-51, AC-67, AC-72.

### US-8: Theme, Collection display, sync schedule, and Backup v3 (`Settings`)

- **Trigger**: Top-bar `Settings`.
- **Flow**:
  1. Six sections: `Appearance`, `Collection` (renamed from `Library`), `Sync`, `Trackers`, `Backup`, `About`.
  2. `Appearance` offers >= 6 seeded M3 presets, `Dynamic (wallpaper)` on Android 12+, `Light`/`Dark`/`System` mode, and `Pure black` (keeping `surfaceContainerLow` at `neutral.tone(10)` so tonal cards stay distinct on OLED).
  3. `Collection` configures grid size, default tab (`All` + 5 statuses), default view (`Grid`/`List`), sort order, and progress badges.
  4. `Sync` configures periodic pull interval (`off`, `1h`, `6h`, `12h`, `24h`), `Wi-Fi only`, and `sync on app open`.
  5. `Backup` creates, restores, and auto-rotates `hako-backup` `version: 3` files (holding `items` with covers/titles/`updatedAt`, `links`, `outbox`, `inbox` with covers/titles, `activityLog`, and `settings`, with zero credentials), migrating `v1` and `v2` forward and refusing `version > 3`.
- **Sync rules**: Rule 12.
- **Layout & surface cues**: Flat `SysAppBar` settings list with `surfaceContainerLow` grouped rows.
- **Proving ACs**: AC-35, AC-44 to AC-48, AC-52 to AC-56, AC-73, AC-75, AC-76.
