# Hako plan

The slice queues for hako, in dependency order, one per milestone.
Each slice is one complete behavior, ends green on its *done when* command, and names the [spec](spec.md) criteria it covers.
Progress is tracked on the milestone's issue and the run's PR, not here.

## v0.1

| # | Slice | Covers | Done when |
| --- | --- | --- | --- |
| 1 | **Scaffold.** Gradle project with a version catalog, modules `:core`, `:trackers`, `:app`; Compose, Circuit with Metro codegen, a placeholder home screen; Makefile targets `fmt`, `check`, `validate`, `e2e`; `.mise.toml`; `.gitignore`; `local.properties` stays ignored | AC-23 | `make validate` exits 0 |
| 2 | **Core.** Domain model, status and progress mapping per tracker, `Tracker` interface, the merge engine (rules 1–11) on fake trackers with a test clock, one named test per rule | AC-13, AC-15 to AC-18 (engine) | `make check` exits 0 and `./gradlew :core:test` lists a test for each rule |
| 3 | **Bangumi client.** Viewer, subject search, collection list by subject type, read entry, write status, anime episode progress (per-episode watched state, from which Bangumi derives completion), book status | AC-1, AC-2, AC-5 (client) | `make check` exits 0 with `MockEngine` tests for every operation, including 401, 404, 429 |
| 4 | **AniList client.** Viewer, media search by name, `MediaListCollection`, `SaveMediaListEntry`, rate-limit headers | AC-1, AC-2, AC-6 (client) | `make check` exits 0 with `MockEngine` tests for every operation, including 401 and 429 |
| 5 | **Hardcover client.** Viewer, book search by ISBN and title, `user_books` list, status upsert, pages on the current read; record the `paused` mapping in the spec | AC-1, AC-2, AC-7 (client) | `make check` exits 0 with `MockEngine` tests for every operation |
| 6 | **Persistence and workers.** Room schema (items, links, outbox, inbox), repository, outbox drain worker and periodic pull worker over the core engine, token store excluded from backup | AC-4, AC-14, AC-17 | `make check` exits 0 with Room, WorkManager and backup-rule tests |
| 7 | **Accounts screen.** Token paste for Bangumi and Hardcover, AniList implicit OAuth via `hako://anilist-auth` plus paste fallback, viewer validation, sign out | AC-1 to AC-4 | `make validate` exits 0 with presenter tests |
| 8 | **Add and link.** Search, suggested counterpart, confirm or skip, re-search, remove link, anime offset | AC-5 to AC-8 | `make validate` exits 0 with presenter tests |
| 9 | **In progress and item detail.** +1, status, correct progress, per-tracker sync state, pull-to-refresh | AC-9 to AC-12, AC-14 | `make validate` exits 0 with presenter and Room tests |
| 10 | **Import and inbox.** Bangumi import, bulk AniList suggestions, idempotence, inbox from AniList and Hardcover pulls | AC-19 to AC-22 | `make validate` exits 0 with import and inbox tests |
| 11 | **Journey.** Debug-only fake trackers, the instrumented journey, `make e2e` | AC-24 | `make e2e` exits 0 on an API 35 emulator |

AC-25 is the owner's live check after slice 11.

### Before slice 7: owner actions

- Register an AniList API client with the redirect `hako://anilist-auth` and put its client id in the gitignored `local.properties` as `hako.anilist.clientId`.
  Slices before 7 do not need it; slice 7 tests use a placeholder id.

## v0.2

Built on v0.1's sync engine; the criteria are AC-26 to AC-56, each proved by the slice's done-when in [verification](verification.md#v02-criterion-to-evidence).

| # | Slice | Covers | Depends on | Done when |
| --- | --- | --- | --- | --- |
| 1 | **Spec first.** v0.2 intent, AC-26 to 43, verification rows, ADR 0003 (Coil; the Bangumi secret in a personal APK) | all | none | `make check` |
| 2 | **Core model.** Optional `coverUrl` and `titles` on `Candidate` and `RemoteEntry`, defaults that keep the clients compiling | AC-26 | 1 | `make check` |
| 3 | **Bangumi cover and titles** from search and collection, against Bangumi's public API | AC-26 | 2 | `./gradlew :trackers:test --tests '*Bangumi*'` |
| 4 | **AniList cover and titles** from `coverImage` and `title`, against AniList's reference | AC-26 | 2 | `./gradlew :trackers:test --tests '*AniList*'` |
| 5 | **Hardcover cover and title** from the book's image, against Hardcover's API | AC-26 | 2 | `./gradlew :trackers:test --tests '*Hardcover*'` |
| 6 | **Bangumi relations.** A `Relation` model, `Tracker.related` with an empty default, Bangumi's subject relation endpoint | AC-27 | 2 | `make check` |
| 7 | **Persist covers and titles.** Room v5 migration, the repository writes on add, pull and import, and the Library read model exposes both | AC-26, AC-29 | 3, 4, 5 | `make check`, including the migration test from 4 to 5 |
| 8 | **Theme.** Dynamic color, icon-palette fallback, light and dark, edge-to-edge | AC-35 | 1 | `make validate` |
| 9 | **`CoverImage`.** Coil 3, a placeholder and a content description | AC-29, AC-31, AC-34 | 1 | `make validate` plus a Robolectric placeholder test |
| 10 | **Navigation shell.** Bottom bar with Library, Search, Inbox and Me (renamed Settings by slice 24), a back stack per tab, Me linking Accounts and Import | AC-28 | 8 | `make validate` plus a shell presenter test |
| 11 | **Library presenter.** Status and kind filters, cover and title per item, refresh kept | AC-29, AC-30, AC-38 | 7 | `make check`, with the filter and refresh presenter tests |
| 12 | **Library UI.** Cover card grid, status tabs, kind chips, pull-to-refresh | AC-29, AC-30, AC-38 | 9, 10, 11 | `make validate` |
| 13 | **Detail page.** Large cover, per-tracker titles, progress control, per-tracker state | AC-31 | 7, 9, 10 | `make validate` plus an `ItemPresenter` test |
| 14 | **Related works.** Fetched through `Tracker.related`, a section on the detail page, one-tap add into a prefilled flow | AC-32 | 6, 13 | `make validate` plus a presenter test |
| 15 | **Search tab.** Tracker search with cover rows; a tracked result opens the detail page, else the add flow | AC-34 | 3, 4, 5, 9, 10 | `make validate` plus a presenter test |
| 16 | **Match suggestion.** Pre-select the best counterpart, by ISBN else by exact normalised title, with covers and one confirm tap; the bulk import screen likewise | AC-36 | 3, 4, 5 | `make check`, with match, no match and ambiguous cases |
| 17 | **Sync state.** An overall summary and a retry that clears the wait and drains the item, with the note in spec rule 10 | AC-37 | 1, 12, 13 | `make check`, with an engine test that retry ignores backoff and a 401 stays signed out |
| 18 | **Hardcover sign-in.** Open the token page, paste from the clipboard | AC-40 | 10 | `make check`, with a presenter test using a fake clipboard |
| 19 | **Bangumi OAuth client.** Authorize URL, code exchange and refresh, no secret in code | AC-39 | 1 | `./gradlew :trackers:test --tests '*BangumiAuth*'`, with `MockEngine` for exchange, refresh and a rejected code |
| 20 | **Bangumi OAuth wiring.** Client id and secret from `local.properties`, the redirect `hako://bangumi-auth`, Custom Tabs, token and refresh token in the store, refresh on 401, and no token field for Bangumi anywhere | AC-39 | 18, 19, owner registration | `make validate` with placeholder credentials; the owner confirms the live sign-in |
| 21 | **Sync fix.** Waiting on the owner's description; it starts with a repro test that fails | AC-41 | the owner's comment on #7 | `make check`, with the repro test passing after the fix |
| 22 | **Franchise grouping.** A group key from Bangumi's relation chains, one stack in the Library, Room v6 | AC-33 | 6, 7, 12 | `make check`, with anime, manga and novel entries grouped and no relation grouping nothing |
| 23 | **E2E.** Fake trackers carrying covers, the journey through tabs, sign-in, add, +1, drain and pull | AC-42 | 12, 13, 15, 17 | `make e2e` with `ANDROID_SERIAL` |

AC-43 is the owner's live check after slice 23, extended by step 7 for the settings slices.

- Slice 1 comes first, because every later slice cites its criteria.
- If the owner's sync problem turns out to touch the merge rules, slice 21 moves to just after slice 1.
- If the Bangumi app is not registered, slices 19 and 20 stay blocked and v0.2 ships without Bangumi sign-in.
- Slice 22 is the first to drop: it is the most speculative, and nothing depends on it.

### Disposition of remaining v0.2 slices

Four v0.2 slices remained unlanded when v0.3 was scoped:

- **Slice 17 (`AC-37` sync state & retry):** folded into v0.3 Slice 5 (top-bar Sync pill) and Slice 9 (`TrackingSheet` inline status + 1-tap Retry).
- **Slice 21 (`AC-41` owner sync fix):** kept reserved pending the owner's description on #7; v0.3 Slices 2 and 4 separately fix dropped initial `OwedWrite`s on add/bind/offset and `#1`'s multi-flow Room snapshot flicker (`AC-74`).
- **Slice 22 (`AC-33` franchise grouping):** deferred past v0.3 so Room v6 serves local-first `items`, `inbox` covers, and `activity_log` cleanly.
- **Slice 23 (`AC-42` v0.2 4-tab E2E):** superseded by v0.3 Slice 12 (`AC-77`, 3-tab E2E journey).

### Before slice 20: owner actions

- Register the app at <https://bgm.tv/dev/app> with the redirect `hako://bangumi-auth`, and put its id and secret in the gitignored `local.properties` as `hako.bangumi.clientId` and `hako.bangumi.clientSecret`.
  Slice 19's tests need neither; slice 20's tests use placeholders.

## v0.2 settings

The slices that build the owner's settings decisions ([spec](spec.md#v02-settings), [ADR 0004](decisions/0004-settings-appearance-and-backup.md)).
Every one of them cites ACs numbered AC-44 and up, and each owns one settings section directory so the sections can be built in parallel once the shell lands.
Paths are relative to `app/src/main/kotlin/com/azusachino/hako/`, except the test files, which sit under `app/src/test/kotlin/com/azusachino/hako/`, and the `core/` rows, which name their own path.

| # | Slice | Covers | Owns | Deny | Depends on | Done when |
| --- | --- | --- | --- | --- | --- | --- |
| 24 | **Settings shell and storage.** A `Settings` model with a default for every key, a DataStore-backed store read as a `Flow`, the fourth tab and its label renamed Settings, and the six section routes; Me's entries move into the relevant sections | AC-46 | `settings/Settings.kt`, `settings/SettingsStore.kt`, `settings/SettingsScreen.kt`, `shell/`, `me/` (removed), test `settings/SettingsStoreTest.kt` | every `settings/` section directory, `core/**`, `trackers/**` | 10 | `make validate` exits 0, and the store test shows the defaults hold and a written value survives a new store instance |
| 25 | **Appearance and theme presets.** At least six named presets, each from one seed color through Material 3 tonal palettes, a light and a dark variant each, Dynamic on Android 12 and later, Light/Dark/System mode, Pure black over preset colors, applied live | AC-44, AC-45, AC-35 | `settings/appearance/`, `ui/theme/`, test `settings/AppearancePresenterTest.kt` | `settings/` sections other than `appearance/`, `core/**`, `trackers/**` | 24 | `make validate` exits 0, and a test shows every preset yields a distinct light and a distinct dark scheme, Pure black gives `#000000`, and a stored choice is applied on a cold start |
| 26 | **Trackers list and browser-only sign-in.** Rows with a logo or the initial, the account name or *Sign in*, and sign out behind the signed-in row; Bangumi's and AniList's token fields and paste fallbacks go away, Hardcover's stays | AC-49, AC-3, AC-40 | `settings/trackers/`, `accounts/`, tests `settings/TrackersPresenterTest.kt`, `accounts/AccountsPresenterTest.kt` | `settings/trackers/import/`, other `settings/` sections, `core/**`, `trackers/**` | 18, 24 | `make validate` exits 0, and the presenter test covers a signed-out row, a signed-in row, and no token field left for Bangumi or AniList |
| 27 | **Import entry and first-sign-in offer.** Settings → Trackers → tracker → *Import collection*, and one offer after the first Bangumi or AniList sign-in carrying that collection's count, answered once; the Library's import control is removed | AC-50, AC-51, AC-19, AC-20 | `settings/trackers/import/`, `importer/ImportEntry.kt`, `library/` (the import control's removal only), test `settings/ImportOfferPresenterTest.kt` | other `settings/` sections, `core/**`, `trackers/**` | 16, 26 | `make check` exits 0, and the tests cover offered once, accept, decline, and a later sign-in offering nothing |
| 28 | **Library display options.** Grid size, default tab, sort order and progress badges, read by the Library | AC-47, AC-29, AC-30 | `settings/library/`, `library/`, test `settings/LibrarySettingsPresenterTest.kt` | other `settings/` sections, `core/**`, `trackers/**` | 12, 24, 27 | `make validate` exits 0, and each option changes what the Library read model returns and survives a restart |
| 29 | **Sync settings.** Interval, Wi-Fi only and sync on app open, mapped onto the existing periodic pull request as spec rule 12 states | AC-48, AC-14 | `settings/sync/`, `sync/PeriodicPullScheduling.kt`, tests `settings/SyncSettingsPresenterTest.kt`, `sync/PeriodicPullSchedulingTest.kt` | other `settings/` sections, `core/**`, `trackers/**` | 24 | `make check` exits 0, and the work-testing test shows the interval and network constraint, and `off` cancelling the request |
| 30 | **Backup format.** The versioned JSON document, its serializer and its version rule, kept in `:core` so it needs no Android | AC-52 | `core/src/main/kotlin/com/azusachino/hako/core/backup/`, `core/src/test/kotlin/com/azusachino/hako/core/backup/` | `app/**`, `trackers/**` | 1 | `make check` exits 0, and the tests cover a round trip, a newer `version` refused and an older one migrated |
| 31 | **Create and restore UI.** *Create backup* through `ACTION_CREATE_DOCUMENT` and *Restore* through `ACTION_OPEN_DOCUMENT` with the item count in the confirm dialog | AC-53, AC-54 | `settings/backup/`, test `settings/BackupPresenterTest.kt` | `settings/backup/auto/`, other `settings/` sections, `core/**`, `trackers/**` | 24, 30 | `make validate` exits 0, and the tests show the create intent, the confirm dialog's count, and a refused newer file leaving the library unchanged |
| 32 | **Auto backup worker.** Off, daily or weekly into a folder picked with `ACTION_OPEN_DOCUMENT_TREE`, the last N files kept, and a failure shown on the Backup row with its reason | AC-55 | `settings/backup/auto/`, `settings/backup/BackupRow.kt`, tests `settings/AutoBackupWorkerTest.kt`, `settings/BackupRowTest.kt` | other `settings/` sections, `core/**`, `trackers/**` | 29, 31 | `make check` exits 0, and the tests cover the schedule choices, the retention count and a failed run's reason on the row |
| 33 | **About.** Version, license and the source link | AC-56 | `settings/about/`, test `settings/AboutPresenterTest.kt` | other `settings/` sections, `core/**`, `trackers/**` | 24 | `make validate` exits 0, and the presenter test reads the version, the license and the source link |

- Slice 24 comes first, because every other settings slice mounts into its shell.
- Slices 25, 26, 28, 29 and 33 then run in parallel lanes: each owns one section directory and touches no other.
- Slices 27 and 28 both touch `library/`, and 27 lands first.
- Slice 30 is the only one whose work is in `:core`; it can start before the shell.
- If the Bangumi app is not registered, slice 26 still lands AniList's browser-only cleanup, Hardcover's row and sign out; Bangumi's row shows *Sign in* only once slices 19 and 20 land.

## v0.3

Local-first `0..N` collection, `TrackerPlugin` registry, `activity_log` + Stats, Rule 14 silent auto-merge, and the 3-tab Kazumi shell ([user-stories.md](user-stories.md), [ADR 0005](decisions/0005-local-first-collection-tracker-plugins-and-kazumi-shell.md)).
Criteria are `AC-57` to `AC-78`, proved in [verification.md](verification.md#v03-criterion-to-evidence).
Paths under `app/` are relative to `app/src/main/kotlin/com/azusachino/hako/` (with matching tests under `app/src/test/kotlin/com/azusachino/hako/`) unless prefixed with `core/`, `trackers/`, `docs/`, or `app/src/`.

| # | Slice | Covers | Owns | Deny | Depends on | Done when |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | **Spec first & ADR 0005.** `user-stories.md`, ADR 0005, updated `intent.md`, `spec.md` (Rules 13–14, AC-57..78), `verification.md`, `plan.md`, `README.md` | all v0.3 | `docs/**`, `README.md` | `core/**`, `trackers/**`, `app/**` | none | `make check` |
| 2 | **`:core` plugins, `0..N` engine, Rules 13–14, Stats math, Backup v3.** `TrackerPlugin` descriptor, 0-link engine & initial `OwedWrite` on add/bind/offset, `AutoMerge` (Rule 14), `ActivityEvent` (Rule 13), `StatsAggregator`, `BackupDocument` v3 + v1/v2 migrations | AC-58, AC-60, AC-64, AC-67, AC-68, AC-70, AC-72, AC-75 | `core/**` | `trackers/**`, `app/**` | 1 | `./gradlew :core:test && make check` |
| 3 | **`:trackers` plugin descriptors & unauthenticated public search.** Plugin descriptors for Bangumi, AniList, Hardcover; omit `Authorization` when `token.isBlank()` on Bangumi/AniList `search`/`facts`/`related` | AC-59, AC-72 | `trackers/**` | `core/**`, `app/**` | 2 | `./gradlew :trackers:test && make check` |
| 4 | **Room v6, Repository, Backup v3 wiring, Settings keys & Pure Black contrast.** `MIGRATION_5_6` (items cover/titles/`updatedAt`, inbox cover/titles, `activity_log`), `HakoDao.save()` column preservation, atomic `@Transaction` `library()` snapshot (`#1`), `TrackerPluginRegistry`, `BackupLibrary` v3, DataStore keys (`enabledPlugins`, `pinnedSearchPlugins`, `collectionViewMode`, `All` default tab), `ThemePresets.withPureBlack()` keeping `surfaceContainerLow` distinct | AC-58, AC-61, AC-66, AC-67, AC-72, AC-74, AC-75, AC-76 | `data/`, `di/`, `plugin/`, `sync/`, `settings/Settings.kt`, `settings/SettingsStore.kt`, `ui/theme/`, `app/schemas/**` | `core/**`, `trackers/**`, feature UI dirs | 2, 3 | `make check`, including `Migration5To6Test`, `LibrarySnapshotEmissionTest`, `ThemePresetsTest` |
| 5 | **Kazumi shared UI components & 3-tab adaptive Shell.** `SysAppBar`, `TonalCard`, `ConnectedButtonGroup`, pill `TabBar`, adaptive `NavigationBar` (`<600dp`) / `NavigationRail` + Search FAB (`>=600dp`), top-bar `Search` / tonal `Sync` pill / `Settings` | AC-37, AC-57, AC-76 | `ui/components/`, `shell/` | `core/**`, `trackers/**`, `data/`, feature dirs | 4 | `make validate` plus `ShellPresenterTest` and `ShellUiTest` |
| 6 | *(Parallel)* **Home active desk + Triage banner & `TriageSheet`.** `CURRENT` list sorted by `updatedAt` desc, `+1`, progress keypad sheet, `Finish`, snackbar `Undo`, pull-to-refresh, conditional triage banner -> `TriageSheet` | AC-62, AC-69 | `home/`, `triage/` | `collection/`, `search/`, `add/`, `item/`, `tracking/`, `stats/`, `settings/` | 5 | `make validate` plus `HomePresenterTest`, `TriagePresenterTest`, `HomeUiTest` |
| 7 | *(Parallel)* **Collection full shelf.** `All` + 5 status pill tabs with live counts, `Kind` chips, sort, multi-language inline search, `ConnectedButtonGroup` Grid/List toggle, clean-cover poster cards & tonal list tiles | AC-65, AC-66 | `collection/` | `home/`, `triage/`, `search/`, `add/`, `item/`, `tracking/`, `stats/`, `settings/` | 5 | `make validate` plus `CollectionPresenterTest`, `CollectionUiTest` |
| 8 | *(Parallel)* **Global Search + `Add & Track` / `Mark Finished` sheet + Local item create.** Pinned `64dp` `SearchBar`, concurrent pinned-plugin search, recent queries, `In Collection` badge, *Create local item*, `Add & Track` modal sheet with counterpart pre-selection and idempotent 1-step save + drain | AC-59, AC-60, AC-61 | `search/`, `add/` | `home/`, `triage/`, `collection/`, `item/`, `tracking/`, `stats/`, `settings/` | 5 | `make validate` plus `SearchPresenterTest`, `AddTrackPresenterTest` |
| 9 | *(Parallel)* **Kazumi Detail page + `TrackingSheet`.** Blurred-cover hero, `0.65` poster, local controls + Rule 4 correction, related works -> `Add & Track`, item activity slice, `TrackingSheet` (2-cell bar, inline sync state + 1-tap Retry, bind/re-match/unlink/offset) | AC-37, AC-63, AC-64 | `item/`, `tracking/` | `home/`, `triage/`, `collection/`, `search/`, `add/`, `stats/`, `settings/` | 5, 8 | `make validate` plus `ItemPresenterTest`, `TrackingSheetPresenterTest`, `ItemUiTest` |
| 10 | *(Parallel)* **Stats tab.** `primaryContainer` `28dp` hero panel (Completed by kind, Active, This month), 14-day bar / 12-week heatmap, in-progress breakdown, reverse-chronological Recent log with tap-to-open `ItemScreen` | AC-70, AC-71 | `stats/` | `home/`, `triage/`, `collection/`, `search/`, `add/`, `item/`, `tracking/`, `settings/` | 5 | `make validate` plus `StatsPresenterTest` |
| 11 | *(Parallel)* **Settings -> Trackers (enable/pin) & Collection display + retire `inbox/` tab.** Plugin Enable/Pin toggles in `Settings -> Trackers`, rename `Settings -> Library` to `Collection` (`All` tab, Grid/List), remove legacy `inbox/` screen | AC-72, AC-73 | `settings/trackers/`, `settings/library/`, `settings/SettingsScreen.kt`, `inbox/` (removed) | `home/`, `triage/`, `collection/`, `search/`, `add/`, `item/`, `tracking/`, `stats/` | 5, 6, 7 | `make validate` plus `TrackersPresenterTest`, `SettingsPresenterTest`, `CollectionSettingsPresenterTest` |
| 12 | **v0.3 E2E emulator journey.** Fake trackers + `E2eJourneyTest` driving Settings sign-in, Global Search `Mark Finished` & `Add to Collection`, Home offline `+1`, drain, pull silent auto-merge + Home Triage banner, Stats verification | AC-77 | `app/src/androidTest/**`, `app/src/debug/**` | `core/**`, `trackers/**`, `docs/**` | 6, 7, 8, 9, 10, 11 | `make validate && make e2e` with `ANDROID_SERIAL` |

AC-78 is the owner's live check on a physical phone after Slice 12.

## v0.4

The Kazumi-study implementation slices of [design.md](design.md) §14, Explore first. Each lands as its own PR; a slice that adds a client operation writes its spec and verification rows in the same commit. The rows below are the queue; design §14 names each slice's files and done-when.

| # | Slice | Done when |
| --- | --- | --- |
| 1 | **Explore: Bangumi trending.** `explore/` (new ExploreScreen/Presenter/Ui behind `Destination.EXPLORE`), `:trackers` `BangumiTracker.trending` (`next.bgm.tv/p1/trending/subjects`) through the `TrendingSource` port, the shell's Explore top-bar search glyph, journey opens search from the glyph | `make validate` exits 0, with the named tests in [verification](verification.md#v04-criterion-to-evidence) |
| 2 | **Explore: tag selector.** The 15-tag menu over `/v0/search/subjects` (`BangumiTracker.tagged`) | choosing a tag swaps the grid's source and title |
| 3 | **Explore: weekly calendar.** `BangumiTracker.calendar` (`/p1/calendar`) through the `TrendingSource` port, the day `TabRow` defaulting to today (injectable clock), the section above the trending grid — the lead's placement, the grid loading more forever — and its row one horizontal run of the same poster cards | each weekday shows that day's airing titles |
| 4 | **Explore: AniList trending.** AniList trending query (`AniListTracker.trending`), a source switch on the trending grid — the lead's placement, the grid loading more forever, so a second section would be unreachable — instead of a second section with source chips | both sources render and a tap routes to the right tracker flow |
| 5 | **Shared-element covers.** `SharedTransitionLayout` in the shell | tapping any card flies its cover into the detail hero, both directions |
| 6 | **Pill `TabRow` + stock `ConnectedButtonGroup`.** Stock pill indicator, stock expressive group | the components' tests read the same state off stock components |
| 7 | **Home desk cards to timeline-card geometry.** Kazumi timeline card numbers | Home rows match `bangumi_timeline_card.dart` and `HomeUiTest` still passes |
| 8 | **Detail page pass.** Blur, `PrimaryTabRow`, stats box, 600ms skeleton | `ItemUiTest` + `TrackingSheetPresenterTest` pass on the new geometry |
| 9 | **Settings groups + tracker rows.** Grouped index, two-pane rail, Mihon rows | `TrackersPresenterTest` and a shell test show the pill absent with zero signed-in plugins |
| 10 | **Transitions.** Slide push/pop, crossfade on tab switch, 120ms Coil crossfade | a pushed screen animates in/out and back-gesture cancellation restores the previous screen |

- Slices 1 -> 2 -> 3 -> 4 -> 5 form the serial spine; once Slice 5 lands, Slices 6, 7, 8, and 10 can run in parallel lanes with disjoint `Owns` directories.
- Slice 9 depends on Slice 8's `Add & Track` sheet entry point for related works; Slice 11 removes legacy `inbox/` once Slice 6 replaces it with Home triage.

## v0.5 (proposed)

**Status: proposed 2026-12-23, waiting for the owner's decisions below.** The evidence is in [the December 2026 landscape](research/2026-12-23-landscape.md).
The goal is a hako that syncs quickly and politely, runs as a real release build, and is quicker to log from.
Acceptance criteria get their `AC-n` numbers in slice 1, once the owner settles the scope.

### Decisions for the owner

| # | Question | Recommendation |
| --- | --- | --- |
| D1 | Which key signs the release build? | A new key, kept outside the repository and backed up. The first install replaces the debug build, so back up in hako, uninstall, install, restore, then sign in again |
| D2 | Install Android SDK Platform 37.1 on the build machine? | Yes. It releases both held-back pins |
| D3 | Register hako as a Hardcover OAuth app? | Yes: type *Mobile, desktop, or CLI*, redirect `hako://hardcover-auth`, Device Authorization Grant off |
| D4 | Add a home screen widget? Widgets are out of scope in v0.1 to v0.3 | Yes: it makes +1 one tap from the home screen |
| D5 | Sync scores? They are out of scope in v0.1 and v0.3 | Not in v0.5. It needs a new sync rule and three score formats, so it gets its own spec first |

### Slices

Paths under `app/` are relative to `app/src/main/kotlin/com/azusachino/hako/`.
Test names are proposals until slice 1 records them in [verification.md](verification.md).

| # | Slice | Owns | Depends on | Done when |
| --- | --- | --- | --- | --- |
| 1 | **Spec first.** v0.5 scope in `intent.md`; criteria and changed sync rules in `spec.md`; evidence rows in `verification.md`; an ADR for Hardcover OAuth, which corrects ADR 0004's assumption | `docs/**` | D1 to D5 | `make check` exits 0 |
| 2 | **Search survives Back.** Move `SearchPresenter`'s query, kind and settled results to `rememberRetained`. A search still running when the screen leaves is asked again, not retained as a dead job. Check the other presenters for the same loss | `search/`, its tests | none | A test that opens a result and goes back fails first, then passes with the same query and rows and no second request |
| 3 | **A pull reads collections, not titles.** One collection snapshot per tracker serves both the merge and Rule 14. Only a link missing from a complete collection is read on its own, to confirm rule 11's *missing* | `core/.../sync/`, `data/HakoRepository.kt` | 1 | With N linked titles all present, a test counts zero single-entry reads during the pull's read phase; a failed or partial collection marks nothing missing; the existing Rule 14 and mid-pull tests pass |
| 4 | **A 429 stops that tracker.** The first `RateLimited` answer ends that tracker's reads and writes for the run; the other trackers go on. The remainder waits for `Retry-After` under rule 10 | `core/.../sync/SyncDriver.kt`, `data/HakoRepository.kt`, `sync/` | 3 | Tests show no further request to the limited tracker, the others finishing, and a retry no earlier than `Retry-After` |
| 5 | **SDK 37.1 and dependency updates.** Compose BOM 2026.12.00, Coil 3.7.0, Ktor 3.6.3, activity-compose 1.13.1; delete the two held-back comments | `gradle/libs.versions.toml`, `app/build.gradle.kts` | D2 | `make validate` and `make e2e` exit 0 |
| 6 | **Release build.** R8 through AGP's `optimization` block, signing values from `local.properties`, a `make release` target; a checkout without a key still passes `make validate` | `app/build.gradle.kts`, `Makefile`, `CONTRIBUTING.md` | 5, D1 | The signed APK installs; sign-in, a pull, a drain, and backup and restore work on it; APK size and cold start are recorded for debug and release |
| 7 | **Launch theme.** A day and night launch theme that also follows the app's own Light, Dark or System choice | `res/`, `AndroidManifest.xml`, `ui/theme/` | none | A cold start shows no light frame in dark mode, checked on an emulator recording for both system modes |
| 8 | **Screenshot tests.** Roborazzi over Home, Collection (grid and list), Explore, Search, Detail and Stats, light and dark, with fixed data and no network covers | `app/src/test/`, Gradle files, `Makefile` | 5 | `make check` verifies the images, and moving one element on purpose makes it fail |
| 9 | **Hardcover OAuth.** Authorization code with PKCE, checked `state` and `iss`, only the scopes hako uses. One refresh at a time, and the new refresh token is stored before the new access token is used. An existing pasted token works until it expires | `trackers/` Hardcover auth, `accounts/`, `settings/trackers/` | 1, D3 | `MockEngine` tests cover the exchange, a wrong `state`, two callers causing one refresh, and a rejected refresh signing out with owed writes kept |
| 10 | **Auth Tab for all three sign-ins.** `androidx.browser` Auth Tab, with the present redirect filters kept for the fallback | `accounts/`, `MainActivity.kt` | 9 | Tests cover result, cancel and fallback, and one redirect is never handled twice |
| 11 | **Widget.** A Glance list of current titles with +1, through `HakoRepository.increment`, so rules 1, 2 and 13 hold unchanged. It redraws after a local log or a pull | new `widget/`, `AndroidManifest.xml` | 1, 5, D4 | Tests show a tap writes one log row and one owed write per link; on an emulator the widget works with the app closed and offline |
| 12 | **Airing today.** Home marks a tracked title that Bangumi's weekly calendar lists for today. It reuses Explore's calendar read and session cache; no notification | `home/`, `explore/` | 1 | A fixed clock shows the mark on the right day only, and a failed calendar read leaves Home as it is now |
| 13 | **Shared-element covers and stock components.** Design §14 slices 5 and 6: a cover flies from card to detail, and Material 3's stable `ButtonGroup` replaces `ConnectedButtonGroup.kt` | `shell/`, `ui/components/`, card call sites | 5, 8 | Design §14's own done-when for both, plus updated screenshots |
| 14 | **Journey and owner check.** Extend `E2eJourneyTest` with Back to search, and with the widget if D4 is yes; add the live-check steps | `app/src/androidTest/`, `docs/verification.md` | all chosen slices | `make validate` and `make e2e` exit 0, then the owner signs off on the release build |

### Order

1. **Fix first:** 2, 3, 4. They repair what exists, need no new dependency, and 3 and 4 lower the risk of AniList blocking the app.
2. **Foundation:** 5, 6, 7, 8. The release build comes early, so every later phone check runs on what the owner keeps.
3. **Sign-in:** 9, 10.
4. **Everyday use:** 11, 12, 13.
5. **Close:** 14.

Slice 2 needs no owner decision and can start at once. Slices 3 and 4 change sync rules, so their spec text lands in the same commit as the code if slice 1 has not landed yet.
If v0.5 has to shrink, drop 12 first, then 13, then 10.

### Risks

- **Slice 3 touches the sync contract.** A collection that was cut short must never look like deleted entries. Only a complete read may lead to *missing*, and only after the single read confirms it.
- **Slice 6 can break at run time only.** R8 may remove code that is reached by reflection, so the slice is checked on the installed release build, not by the build passing.
- **Slice 9 can sign the owner out.** Hardcover revokes the whole token chain when a refresh token is used twice, so a refresh whose answer was lost must ask for a new sign-in, not retry.
- **Slice 8 images can differ between machines.** Record and verify them on the same machine until that is shown not to matter.

### After v0.5

- **Franchise grouping (AC-33):** needs a stored relation and a new Room version, and it should wait until pulls are cheap (slice 3).
- **Scores (D5):** decide which side wins a conflict, and how Bangumi, AniList and Hardcover scales map, before any code.
- **Design §14 slices 7 to 9:** recheck against the current screens first. #70 and #73 already changed the shell and the detail page.
- **Open issues:** #32 (flaky refresh test) should be fixed with slice 9, which adds the same kind of refresh. #1 looks fixed by the single library read; confirm and close it.

## Rules for every slice

- `:core` stays free of Android and network dependencies.
- No token, account name or personal data in tests, fixtures or logs.
- A slice that changes a sync rule changes the spec in the same commit.
