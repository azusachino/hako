# Hako specification

The [intent](intent.md) says why; this file says what hako does and how each claim is checked.
Acceptance criteria are numbered `AC-n` and mirrored in a tracking issue: AC-1 to AC-25 in the v0.1 issue, AC-26 to AC-43 in the v0.2 issue (#7).
[Verification](verification.md) says which gate proves each one.

## Terms

- **Item**: one title the owner tracks, with a kind (`anime`, `manga`, `book`), a local status and a local progress.
- **Tracker**: Bangumi, AniList or Hardcover.
- **Link**: an item's confirmed counterpart on one tracker: the remote id, an episode offset (default 0) and the last state that tracker confirmed (`confirmed`).
- **Outbox**: at most one owed write per (item, tracker), holding the target status and progress.
- **Pull**: reading a tracker's collection and merging it into the items.
- **Inbox**: remote collection entries that match no link yet, waiting for the owner to link or ignore them.
- **Related work**: a subject a Bangumi subject relates to, with that relation's name (prequel, sequel, adaptation, spin-off).
- **Franchise**: the items whose entries relate to each other across kinds, shown as one group in the Library.

## Model

- An item has one to three links, at most one per tracker, and only trackers its kind allows (intent's table).
- Local status is one of `planning`, `current`, `completed`, `paused`, `dropped`.
- Local progress is a non-negative integer in the kind's unit; `total` is known or unknown.
- Each status change records `statusChangedAt` (device clock, UTC).

### Status mapping

| Local | Bangumi collection type | AniList `MediaListStatus` | Hardcover status |
| --- | --- | --- | --- |
| `planning` | 1 wish (想看) | `PLANNING` | 1 Want to Read |
| `current` | 3 doing (在看) | `CURRENT` | 2 Currently Reading |
| `completed` | 2 collect (看过) | `COMPLETED` | 3 Read |
| `paused` | 4 on_hold (搁置) | `PAUSED` | 4 Paused |
| `dropped` | 5 dropped (抛弃) | `DROPPED` | 5 Did Not Finish |

AniList `REPEATING` reads as `current`.
The mapping is one pure function per tracker in `:core`, tested in both directions.

### Progress mapping

- Anime: remote progress = local episodes + the link's offset; Bangumi anime progress is written per episode, as the watched episode ids on `/v0/users/-/collections/{subject_id}/episodes` of Bangumi's [public API](https://bangumi.github.io/api/), which recomputes the subject's completion.
- Manga and light novels: chapters, to Bangumi `ep_status` and AniList `progress`.
- Books: pages, to Hardcover's current read; Bangumi receives status only.

## Sync rules

1. **Local first.** A log action changes the item at once and never waits on the network.
2. **Outbox.** Every log action computes, for each link, the target remote status and progress, and replaces that link's owed write.
3. **Read before write.** Draining an owed write reads the remote entry first and writes only fields that differ.
4. **Never lower.** A drained write never lowers remote progress, except one made by the explicit *correct progress* action, which writes the exact value.
5. **Completion.** When progress reaches a known `total` (a book: its page count), local status becomes `completed`.
6. **Pull merge, progress.** After a pull, local progress becomes the maximum of local progress and each linked tracker's progress mapped back to the local unit, except while a *correct progress* write is owed for the item: then local progress keeps the corrected value, and that owed write keeps its exact progress, while its status follows the merged status (rule 7).
7. **Pull merge, status.** A remote status counts as changed when it differs from that link's `confirmed` status.
   A changed remote status replaces the local one only when the remote entry's update time is later than the local `statusChangedAt`; otherwise the local status stands.
8. **Fan-out.** After a merge, every link whose remote state differs from the merged local state gets an owed write, so a change made on one tracker's website reaches the others.
9. **No echo.** A tracker whose remote state already equals the merged state gets no write; `confirmed` is updated after each successful read or write.
10. **Failures.** Transient failures back off 30 s, 2 min, 10 min, 1 h, then show as a failure on the item and retry on the next pull; HTTP 429 waits for `Retry-After`; HTTP 401 marks that tracker signed out and keeps its owed writes; a rejected request (other 4xx) fails the write visibly without retry.
11. **No deletes.** Removing an item or a link never changes a tracker; an entry missing remotely shows as *missing on <tracker>* and is not deleted locally.

## Acceptance criteria

### Accounts

- **AC-1** Each tracker can be signed in, and the settings screen shows the account name the tracker's viewer endpoint returns.
- **AC-2** A token the viewer endpoint rejects is not saved, and the screen says it was rejected.
- **AC-3** Each tracker signs in the way it allows: Bangumi through the browser with the OAuth authorization code grant (AC-39), AniList through the implicit OAuth grant to the redirect `hako://anilist-auth`, and Hardcover by pasting a token from its token page (AC-40).
  Token paste stays as the fallback for Bangumi and AniList.
- **AC-4** Signing out deletes the token; tokens live in app-private storage excluded from Android backup and never appear in logs.

### Add and link

- **AC-5** Adding an anime or manga searches Bangumi and shows the Chinese and original names for each result.
- **AC-6** After a Bangumi result is chosen, the app searches AniList by the subject's original name and shows the candidates; the owner confirms one or skips AniList.
- **AC-7** Adding a book searches Bangumi or Hardcover, and suggests the other side's candidates (by ISBN when Bangumi's infobox has one, else by title); the owner confirms or skips.
- **AC-8** An item may be linked to any non-empty subset of its kind's trackers; a link can be re-searched or removed later, with an episode offset editable for anime.

### Log

- **AC-9** The *in progress* screen lists `current` items, each with a +1 control and its progress (`n / total` when known); +1 works offline and updates the screen at once.
- **AC-10** Changing status, +1 and *correct progress* each replace the item's owed write for every link (rules 2 and 4).
- **AC-11** Reaching a known total marks the item `completed` (rule 5).
- **AC-12** Each item shows a per-tracker sync state: synced, pending, failed with the reason, signed out, or missing.

### Sync

- **AC-13** Draining reads before it writes, writes only differing fields, and never lowers remote progress outside *correct progress* (rules 3 and 4).
- **AC-14** A pull runs on app start, on pull-to-refresh, and periodically through WorkManager (default every 6 hours, only with network).
- **AC-15** A remote progress higher than local is adopted and fanned out to the item's other trackers, with no write back to the tracker it came from (rules 6, 8, 9).
- **AC-16** A remote status change made after the local `statusChangedAt` is adopted and fanned out; one made before it is overwritten by the local status (rule 7).
- **AC-17** Failures follow rule 10: backoff schedule, `Retry-After`, signed-out on 401 with owed writes kept, visible failure on 4xx.
- **AC-18** Removing an item or link changes no tracker, and a remote entry that disappears is shown as missing, not deleted (rule 11).

### Import and inbox

- **AC-19** Import reads the owner's Bangumi anime and book collections and creates one item per entry with its status and progress, linked to Bangumi.
- **AC-20** Imported anime and manga get suggested AniList counterparts the owner can confirm in bulk; nothing links without confirmation.
- **AC-21** Running import again creates no duplicates.
- **AC-22** Entries in a pulled AniList or Hardcover collection that match no link appear in the inbox, where each can be linked to an item, made a new item, or ignored.

### Build and run

- **AC-23** `make validate` exits 0 on a clean checkout.
- **AC-24** `make e2e` runs the instrumented journey against fake trackers on an API 35 emulator: sign in, add and link, +1 offline, reconnect and drain, pull a remote change and see it fan out.
- **AC-25** The owner's live check passes on a real device with real accounts ([verification](verification.md#owner-live-check)).

## v0.2 acceptance criteria

### Layout and look

- **AC-26** Each tracker client returns a cover image URL and per-language titles for search results and collection entries: Bangumi's `name` and `name_cn`, AniList's `romaji`, `english` and `native`, Hardcover's title and image.
- **AC-27** The Bangumi client returns a subject's related subjects, each with its relation.
- **AC-28** Bottom navigation has Library, Search, Inbox and Me, and Me holds the accounts and the import.
- **AC-29** Library is a cover grid of the owner's items.
- **AC-30** Library has status tabs (current, planning, completed, paused, dropped) and a kind filter (anime, manga, book).
- **AC-31** The detail page shows a large cover, the title as each linked tracker has it, a progress control and each tracker's sync state.
- **AC-32** The detail page lists the item's related works, each one tap from being added.
- **AC-33** The library groups one franchise's anime, manga and novel entries together.
- **AC-34** The search tab searches a tracker and shows cover results; a result opens the item when it is tracked, and the add flow when it is not.
- **AC-35** The app is edge-to-edge with correct insets, has a light and a dark theme, and uses Material You dynamic color with the icon's palette as the fallback.

### Matching and relations

- **AC-36** On add and on import the best counterpart is pre-selected, one confirm tap links it, and nothing links unconfirmed.

### Sync state

- **AC-37** Sync state is shown per item and overall as synced, pending or failed; a retry runs the item's owed write now.
- **AC-38** Pull-to-refresh in the Library runs a pull now, as AC-14 does from the app and from WorkManager.

### Sign-in

- **AC-39** Bangumi signs in through the browser with the OAuth authorization code grant to the redirect `hako://bangumi-auth`; the client id and secret come from untracked build properties, and the refresh token is stored so the tokens can be renewed.
- **AC-40** Hardcover sign-in opens the token page and accepts a paste from the clipboard.
- **AC-41** Reserved for the sync fix the owner saw; its claim is written when the owner describes the problem on #7.

### Build and run (v0.2)

- **AC-42** `make e2e` runs the journey through the v0.2 navigation with fake trackers.
- **AC-43** The owner's live check passes on a phone, through the v0.2 screens ([verification](verification.md#owner-live-check)).
