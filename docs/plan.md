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

Built on v0.1's sync engine; the criteria are AC-26 to AC-43, each proved by the slice's done-when in [verification](verification.md#v02-criterion-to-evidence).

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
| 10 | **Navigation shell.** Bottom bar with Library, Search, Inbox and Me, a back stack per tab, Me linking Accounts and Import | AC-28 | 8 | `make validate` plus a shell presenter test |
| 11 | **Library presenter.** Status and kind filters, cover and title per item, refresh kept | AC-29, AC-30, AC-38 | 7 | `make check`, with the filter and refresh presenter tests |
| 12 | **Library UI.** Cover card grid, status tabs, kind chips, pull-to-refresh | AC-29, AC-30, AC-38 | 9, 10, 11 | `make validate` |
| 13 | **Detail page.** Large cover, per-tracker titles, progress control, per-tracker state | AC-31 | 7, 9, 10 | `make validate` plus an `ItemPresenter` test |
| 14 | **Related works.** Fetched through `Tracker.related`, a section on the detail page, one-tap add into a prefilled flow | AC-32 | 6, 13 | `make validate` plus a presenter test |
| 15 | **Search tab.** Tracker search with cover rows; a tracked result opens the detail page, else the add flow | AC-34 | 3, 4, 5, 9, 10 | `make validate` plus a presenter test |
| 16 | **Match suggestion.** Pre-select the best counterpart, by ISBN else by exact normalised title, with covers and one confirm tap; the bulk import screen likewise | AC-36 | 3, 4, 5 | `make check`, with match, no match and ambiguous cases |
| 17 | **Sync state.** An overall summary and a retry that clears the wait and drains the item, with the note in spec rule 10 | AC-37 | 1, 12, 13 | `make check`, with an engine test that retry ignores backoff and a 401 stays signed out |
| 18 | **Hardcover sign-in.** Open the token page, paste from the clipboard | AC-40 | 10 | `make check`, with a presenter test using a fake clipboard |
| 19 | **Bangumi OAuth client.** Authorize URL, code exchange and refresh, no secret in code | AC-39 | 1 | `./gradlew :trackers:test --tests '*BangumiAuth*'`, with `MockEngine` for exchange, refresh and a rejected code |
| 20 | **Bangumi OAuth wiring.** Client id and secret from `local.properties`, the redirect `hako://bangumi-auth`, Custom Tabs, token and refresh token in the store, refresh on 401, paste fallback kept | AC-39 | 18, 19, owner registration | `make validate` with placeholder credentials; the owner confirms the live sign-in |
| 21 | **Sync fix.** Waiting on the owner's description; it starts with a repro test that fails | AC-41 | the owner's comment on #7 | `make check`, with the repro test passing after the fix |
| 22 | **Franchise grouping.** A group key from Bangumi's relation chains, one stack in the Library, Room v6 | AC-33 | 6, 7, 12 | `make check`, with anime, manga and novel entries grouped and no relation grouping nothing |
| 23 | **E2E.** Fake trackers carrying covers, the journey through tabs, sign-in, add, +1, drain and pull | AC-42 | 12, 13, 15, 17 | `make e2e` with `ANDROID_SERIAL` |

AC-43 is the owner's live check after slice 23, and the last word on v0.2.

- Slice 1 comes first, because every later slice cites its criteria.
- If the owner's sync problem turns out to touch the merge rules, slice 21 moves to just after slice 1.
- If the Bangumi app is not registered, slices 19 and 20 stay blocked and v0.2 ships without Bangumi sign-in.
- Slice 22 is the first to drop: it is the most speculative, and nothing depends on it.

### Before slice 20: owner actions

- Register the app at <https://bgm.tv/dev/app> with the redirect `hako://bangumi-auth`, and put its id and secret in the gitignored `local.properties` as `hako.bangumi.clientId` and `hako.bangumi.clientSecret`.
  Slice 19's tests need neither; slice 20's tests use placeholders.

## Rules for every slice

- `:core` stays free of Android and network dependencies.
- No token, account name or personal data in tests, fixtures or logs.
- A slice that changes a sync rule changes the spec in the same commit.
