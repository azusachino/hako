# Hako intent

Recorded from the owner's discussion on 2026-12-11 and 2026-12-12.

## Problem

The owner watches anime and reads manga and books on platforms that track nothing.
Each time, the progress has to be entered by hand on Bangumi and again on AniList (or Hardcover for books).
Two sites, the same edit, and they drift apart.

## Goal

Record progress once, on the phone, and every tracker the title is linked to receives it.
Changes made directly on a tracker's website flow back into the app and on to the other trackers.

## Who and where

- One user, the owner.
- Android only, installed as a personal APK.
- No server, no hosted component: the app talks to the trackers' public APIs directly.

## v0.1 scope

- Trackers: Bangumi, AniList and Hardcover.

- Media and the trackers each kind reaches:

  | Media | Trackers |
  | --- | --- |
  | Anime | Bangumi, AniList |
  | Manga and light novels | Bangumi, AniList |
  | Books | Bangumi, Hardcover |

- Synced fields: status and progress only.

- Progress units: episodes for anime, chapters for manga and light novels, pages for books.

- A book's pages go to Hardcover; Bangumi receives a book's status only.

- The app's own log is the source of truth; trackers receive copies through an outbox.

- Pull: the app reads each tracker's collection periodically and on demand, and merges remote changes.

- Linking a title to its counterpart on another tracker is suggested by the app and confirmed by the owner, once.

- Import of the existing Bangumi collection, so the app starts with the owner's current list.

## v0.2 scope

v0.2 makes the app pleasant to use every day, on top of v0.1's sync engine.
It comes from the owner's v0.2 issue (#7) and changes how the app looks, navigates and signs in, not what it syncs.

- Shape: bottom navigation with **Library**, **Search**, **Inbox** and **Settings**, where Settings holds the appearance, the library display, the sync schedule, the trackers and the backup.

- Library: a cover grid of the owner's items, with status tabs (current, planning, completed, paused, dropped) and a kind filter (anime, manga, book), and pull-to-refresh that runs a pull now.

- Detail page: a large cover, the title as each tracker has it, a progress control, each tracker's sync state, and the item's related works.

- Search: tracker search with cover results; a result opens the item when it is already tracked, and the add flow when it is not.

- Related works: Bangumi's relations (prequels, sequels, adaptations, spin-offs) on the detail page, each one tap from being added.

- Franchise: the Library groups one franchise's anime, manga and novel entries together.

- Matching: on add and on import the best counterpart is pre-selected, one confirm tap links it, and nothing links without that confirmation.

- Sync state: per item and overall (synced, pending, failed), with a *Sync now* that runs the owed writes at once.

- Look: edge-to-edge with correct insets, light and dark, and a theme picked from named color schemes generated from a seed color, with Material You's wallpaper color on Android 12 and later as one choice among them.

- Settings: a Settings tab with appearance, library display (grid size, default tab, sort order, progress badges), the sync schedule (interval, Wi-Fi only, sync on app open), the tracker list, backup and restore, and about.

- Backup: one file the owner saves and can restore, holding the library, its links, progress, owed writes and settings, and never a token or an account name; an automatic backup can run daily or weekly into a folder the owner picks.

- Sign-in: Bangumi and AniList sign in through the browser only, with no token field: Bangumi with OAuth's authorization code grant to the redirect `hako://bangumi-auth`, keeping a refresh token, AniList with its implicit grant. Hardcover offers personal tokens only, so it keeps its token page and a paste, until its documentation shows an OAuth flow.

- Import: no import button in the Library; the first sign-in to Bangumi or AniList offers to bring in that tracker's titles once, and the import stays reachable from Settings.

### Read-only display data

Covers, per-language titles and relations are read-only display data read from the trackers.
hako never writes a cover, a title or a relation back to a tracker: the synced fields stay status and progress, as [v0.1 scope](#v01-scope) says.

## Not in v0.1

- Scores, notes, comments, start and finish dates, rewatch counts.
- Propagating deletions in either direction.
- Other trackers (MyAnimeList, Kitsu, Trakt).
- Widgets, quick-settings tiles, notifications.
- Any desktop or iOS target.
- Detecting activity in other apps: Android gives no access to another app's history, so logging is manual by design.

## Not in v0.2

- Widgets, quick-settings tiles, notifications.
- Other trackers (MyAnimeList, Kitsu, Trakt).
- Any desktop or iOS target.
- Propagating deletions in either direction.

## v0.3 scope

v0.3 makes the collection genuinely local-first, modularizes trackers behind a plugin registry, adds truthful activity statistics, and adopts a focused 3-tab Kazumi-aligned Material 3 shell.
Canonical user flows live in [user-stories.md](user-stories.md); the structural decisions live in [ADR 0005](decisions/0005-local-first-collection-tracker-plugins-and-kazumi-shell.md).

- **Local-first collection (`0..N` links):** Items live in the app's own collection with app-owned cover, multi-language titles, and `updatedAt`, whether bound to 0, 1, or N trackers. Manual local items can be created offline with no tracker account.
- **Modular `TrackerPlugin` registry:** Trackers register through a `:core` descriptor and `:app` registry, with per-plugin `Enable` and `Pin in Global Search` preferences in Settings. Bangumi and AniList support unauthenticated public search so 0-tracker users get covers and metadata before signing in.
- **3-tab adaptive shell:** Bottom navigation holds **Home** (active daily logging desk), **Collection** (full shelf with `All` + 5 status pill tabs, kind filter, inline search, and Grid/List toggle), and **Stats** (hero totals, 14-day bar / 12-week heatmap, in-progress breakdown, recent activity log). Wide screens (`>=600dp`) use a `NavigationRail` with a leading Search FAB. **Search**, tonal **Sync**, and **Settings** sit in the flat top bar.
- **1-step Search to `Add & Track` / `Mark Finished`:** Global Search queries pinned enabled plugins concurrently; tapping a result opens a modal sheet with pre-selected counterparts across other signed-in plugins and dual `Add to Collection` / `Mark Finished` actions that immediately queue owed writes and drain.
- **Detail & `TrackingSheet`:** Blurred-cover hero header, clean `0.65` poster, local controls, related works, item activity slice, and a modal `TrackingSheet` for per-plugin status/progress, a line only when a tracker needs the owner, bind/re-match, unlink, and anime episode offset.
- **Silent auto-merge & exception-only Home triage:** Unlinked remote pull entries satisfying strict 1-to-1 guards link and merge silently; only ambiguous or unmatched entries appear in a conditional Home banner opening `TriageSheet` with cover art.
- **Activity log & backup:** An append-only `activity_log` records local logging and remote-pull advances (never bulk imports or silent hydrations) to drive Stats, exported in `hako-backup` with zero credentials.
- **Duplicates:** Works that two trackers' imports left as two items are offered as pairs; the owner agrees to each merge, no tracker is written, and a merge can be split again.
- **Kazumi M3 tonal aesthetic:** Zero-shadow surface hierarchy (`surface` -> `surfaceContainerLow` -> `surfaceContainerHigh` -> `surfaceContainerHighest`), clean covers with metadata footers below art, and Pure Black OLED contrast that keeps tonal cards raised.

## Not in v0.3

- Scores, notes, comments, start and finish dates, rewatch counts.
- Propagating deletions in either direction.
- Franchise grouping (v0.2 AC-33, deferred past v0.3 so Room v6 stays focused).
- Streaming, airing schedules, community comments, or discovery feeds.
- Widgets, quick-settings tiles, notifications, desktop or iOS targets.

## v0.5 scope

v0.5 makes hako sync quickly and politely, run as a real release build, and sign in to every tracker through the browser (owner decisions D1–D5 of 2026-12-23).

- **Polite, collection-first pulls:** One collection snapshot per tracker per kind serves both the pull merge and Rule 14, with single-entry reads only to confirm rule 11's *missing* on a complete collection. The first HTTP 429 stops that tracker for the whole run and respects `Retry-After` from arrival while other trackers finish.
- **Release build & platform baseline:** Android SDK 37.1 with current stable dependencies, R8-optimized signed release builds (`make release`), a day/night launch theme that follows the app's own theme mode with no light flash on dark cold starts, and Roborazzi screenshot verification over the main screens.
- **Browser sign-in for every tracker:** Hardcover moves to OAuth 2.1 authorization code with PKCE (`hako://hardcover-auth`) and rotating refresh tokens ([ADR 0006](decisions/0006-hardcover-oauth.md)), with Auth Tab for all three sign-ins and personal-token paste kept only until the owner's live check.
- **Everyday polish:** Search state survives Back, Home marks titles airing today from Explore's calendar cache, covers fly into the detail hero with shared-element transitions, and stock Material 3 components replace custom wrappers.

## Not in v0.5

- Home screen widgets, quick-settings tiles, or notifications (D4).
- Syncing scores, notes, comments, start/finish dates, or rewatch counts (D5: scores wait for a dedicated spec after v0.5).
- Franchise grouping (AC-33) or propagating deletions in either direction.
- Desktop or iOS targets.

## Prior art

- Mihon: local-first collection model and tracker UX patterns (sign-in, search, confirm).
- Kazumi: zero-shadow Material 3 tonal surface hierarchy, clean poster cards with metadata footers below art, adaptive 3-tab/rail shell, `CollectLibraryView` controls, `InfoPage` hero, `TrackingSheet`, and `MySpaceView` stats panel.

This is a reference to read; hako copies no code wholesale.
