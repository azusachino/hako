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

## Not in v0.1

- Scores, notes, comments, start and finish dates, rewatch counts.
- Propagating deletions in either direction.
- Other trackers (MyAnimeList, Kitsu, Trakt).
- Widgets, quick-settings tiles, notifications.
- Any desktop or iOS target.
- Detecting activity in other apps: Android gives no access to another app's history, so logging is manual by design.

## Prior art

- Mihon: tracker UX patterns (sign-in, search, confirm).

This is a reference to read; hako copies no code wholesale.
