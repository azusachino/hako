# Hako v0.1 plan

The slice queue for v0.1, in dependency order.
Each slice is one complete behavior, ends green on its *done when* command, and names the [spec](spec.md) criteria it covers.
Progress is tracked on the v0.1 issue and the run's PR, not here.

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

## Before slice 7: owner actions

- Register an AniList API client with the redirect `hako://anilist-auth` and put its client id in the gitignored `local.properties` as `hako.anilist.clientId`.
  Slices before 7 do not need it; slice 7 tests use a placeholder id.

## Rules for every slice

- `:core` stays free of Android and network dependencies.
- No token, account name or personal data in tests, fixtures or logs.
- A slice that changes a sync rule changes the spec in the same commit.
