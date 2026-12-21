# Hako specification

The [intent](intent.md) says why; this file says what hako does and how each claim is checked.
Acceptance criteria are numbered `AC-n` and mirrored in a tracking issue: AC-1 to AC-25 in the v0.1 issue, AC-26 to AC-56 in the v0.2 issue (#7), and AC-57 to AC-78 for v0.3 (with canonical user flows in [user-stories.md](user-stories.md)).
[Verification](verification.md) says which gate proves each one.

## Terms

- **Item**: one title the owner tracks in the local collection, with a kind (`anime`, `manga`, `book`), a local status, a local progress, app-owned `coverUrl`, multi-language `titles`, and `updatedAt` (updated on every status or progress edit). Every screen displays the native title first — original → romaji → english → localized, the owner's title preference — reading the item's own `titles` and falling back to the stored display title an older add wrote; stored rows are never rewritten.
- **Tracker / TrackerPlugin**: a registered sync and catalog backend (Bangumi, AniList, Hardcover, or future plugins) described in `:core` by `TrackerPlugin` (id, display name, supported kinds, whether search requires auth, import capability) and wired in `:app` via `TrackerPluginRegistry` with per-plugin `Enable` and `Pin in Global Search` preferences.
- **Link**: an item's confirmed counterpart on one tracker plugin: the remote id, an episode offset (default 0) and the last state that tracker confirmed (`confirmed`).
- **Outbox**: at most one owed write per (item, tracker), holding the target status and progress.
- **Pull**: reading each enabled signed-in tracker's collection and merging it into the items.
- **Activity log**: append-only `activity_log` rows recording local logging (`LOCAL`), remote-pull advances (`REMOTE_PULL`), and explicit downward corrections (`CORRECTION`) with title/kind snapshots and signed progress deltas (Rule 13).
- **Inbox / Triage**: the remote collection entries Rule 14 still finds **ambiguous** — two or more local candidates, one work twice in a batch, a work already tracked on the pulling plugin, or an ignored entry — stored with `coverUrl` and `titles` and surfaced via a conditional Home banner opening `TriageSheet` to link, add, or ignore.
- **Related work**: a subject a Bangumi subject relates to, with that relation's name (prequel, sequel, adaptation, spin-off).
- **Franchise**: *(deferred past v0.3)* the items whose entries relate to each other across kinds.
- **Settings**: the app's own preferences, kept on the device in DataStore: appearance, collection display, sync schedule, tracker plugin enable/pin/auth, and auto backup.
- **Backup file**: one versioned JSON document (`version: 3` in v0.3) holding `items`, `links`, `outbox`, `inbox`, `activityLog`, and `settings`, and no credential (AC-52, AC-75).

## Model

- An item has `0` to `N` links, at most one per plugin, and only plugins its kind allows (intent's table). A `0`-link item is a full local-first item: it logs offline, stores its own `coverUrl`, `titles`, and `updatedAt`, and appears in Home, Collection, and Stats.
- Local status is one of `planning`, `current`, `completed`, `paused`, `dropped`.
- Local progress is a non-negative integer in the kind's unit; `total` is known or unknown.
- Each status change records `statusChangedAt` (device clock, UTC); every status or progress change records `updatedAt` (device clock, UTC). An item a pull founds or links (Rule 14) or an auto-import imports takes the linked entries' **newest** `updatedAt` instead — clamped to the pull's clock, never moved backwards over the item's own later edit — and an item the owner never edited re-stamps once from its linked entries on the next pull (AC-58's import and link rule, 2026-12-20: 575 imported items carrying only the import instant read alphabetically).
- **Unauthenticated public search**: when `token.isBlank()`, `BangumiTracker` and `AniListTracker` omit the `Authorization` header on `search`, `facts`, and `related`, and `:app` callers (`ItemSetup.factsOf`, `RelatedWorks.of`) pass `token.orEmpty()` for public-search plugins instead of short-circuiting when `TokenStore` has no token, enabling catalog search and cover/metadata hydration for 0-tracker users. Only auth-gated plugins (`HardcoverTracker`) require a token to search.
- **Unauthenticated public trending** (design.md §5.1, §14 slice 1): `BangumiTracker.trending(limit, offset)` reads `GET https://next.bgm.tv/p1/trending/subjects?type=2&limit=&offset=` with no `Authorization` header at all and maps each `data[].subject` exactly as a search result is mapped — the widest cover, both names, no episode count (the p1 subject carries none) — so the Explore tab's card opens the same add/detail flow a search result opens. The grid displays the native name first, the owner's title preference; the tab reaches both reads through `:app`'s `TrendingSource` port, whose debug binding keeps `make e2e` on the fake network. Named tests: `BangumiTrackerTest.trending*`, `ExplorePresenterTest`.
- **Unauthenticated public tag browse** (design.md §5.1, §14 slice 2): `BangumiTracker.tagged(tag, limit, offset)` reads `POST https://api.bgm.tv/v0/search/subjects?limit=&offset=` with no `Authorization` header, body `{"keyword":"","sort":"rank","filter":{"type":[2],"tag":[<tag>],"rank":[">0"],"nsfw":false}}` — the OpenAPI document's 条目搜索 body: required `keyword`, `sort` `rank`, an AND'd `filter.tag`, anime `filter.type`, an AND'd `filter.rank` excluding the unranked (`">0"`: `sort: rank` alone leads with the rank-0 subjects, the comparison Kazumi pairs with the same sort), NSFW excluded — and maps each `data[]` `Subject` exactly as `search` maps one: the widest cover, both names, and the episode count, so a tagged card opens the same flow and carries the same total a search result does. Kazumi's tag menu drives it: the Explore header lists *Popular* plus the 15 `defaultAnimeTags` in Kazumi's order (`constants.dart:206-222`), a tag swaps the grid to this read and titles the section with the tag, *Popular* returns to trending, and §12's Retry reloads whichever source failed. Named tests: `BangumiTrackerTest.tagged*`, `ExplorePresenterTest`.
- **Unauthenticated public calendar** (design.md §5.2, §14 slice 3): `BangumiTracker.calendar()` reads `GET https://next.bgm.tv/p1/calendar` with no `Authorization` header at all, one call for the whole week — an object keyed `"1"`..`"7"`, Monday first (Bangumi's own week order and ISO's), each key that day's airing list whose `subject` maps exactly as a trending subject is mapped — the widest cover, both names, no episode count — so a calendar card opens the same add/detail flow a search result opens. A day the answer omits, or sends empty, is a day with nothing airing, not a failure; a key outside the week is not a day and is dropped, a key the client cannot read is retried. The Explore tab reads it through the same `TrendingSource` port and places the section above the trending grid (the lead's slice-3 call: the grid loads more forever, so anything below it is unreachable), its day selector a stock pill `TabRow` in a 28dp-radius `surfaceContainerLow` box defaulting to today in the device's own zone (`java.time`, `1` = Monday), today's tab reading *Today* with each day's airing count beneath, the selected day's titles one horizontal row of the same 0.65 poster cards, and §12's error carrying a Retry for the calendar alone. Named tests: `BangumiTrackerTest.calendar*`, `ExplorePresenterTest`.
- **Unauthenticated public AniList trending** (design.md §5.3, §14 slice 4): `AniListTracker.trending(page, perPage)` reads `POST https://graphql.anilist.co` — GraphQL `query ($page: Int, $perPage: Int) { Page(page:, perPage:) { media(type: ANIME, sort: TRENDING_DESC, isAdult: false) { ... } } }`, AniList's own trending order with adult media excluded, paged by page number because that is what `Page` takes — with no `Authorization` header at all, and maps each media exactly as a search result is mapped: the widest cover, every name, and the episode count where AniList keeps one, so an AniList trending card opens the same add/detail flow an AniList Global Search result opens. The grid displays the native name first, falling back to the romaji one; the Explore tab reads it through the same `TrendingSource` port. AniList trending is a second *source* of the trending grid, not a section beneath it (the lead's slice-4 call, recorded in design.md §5.3: the grid loads more forever, so a section beneath it is unreachable): a stock M3 source switch of *Bangumi* | *AniList* under the section title — Bangumi's source keeps the tag menu and the tag title, AniList's hides the menu and titles the section *Trending on AniList*, and switching source restarts paging from the first page while the selected Bangumi tag is kept across the switch. Named tests: `AniListTrackerTest.trending*`, `ExplorePresenterTest`.
- **Explore error states and the session's pages** (owner phone review 2026-12-20): a section's failed first read says why, as one centered sentence above a text Retry — a tracker's 429 names it and counts its `Retry-After` down ("AniList is busy. Retrying in 32s…", the seconds as `HttpFailures` parsed them), with one automatic retry when the countdown elapses and only the Retry button after that one is spent; a read that cannot reach the network reads *You're offline*; anything else reads the section could not load. The same three cases answer the calendar, whose countdown retries `/p1/calendar` alone. The tab keeps the session's last successful pages in memory only — one snapshot per trending source and the week's calendar — so switching Bangumi ↔ AniList, swapping a tag or revisiting the tab restores them and spends no tracker's limit twice; Retry (and the calendar's Retry) is the one way a held grid asks the network again. No disk cache, and nothing here touches the sync/write scheduling of rules 2–12. Named tests: `AniListTrackerTest.trendingSurfacesARateLimitRetryAfterSeconds`, `ExplorePresenterTest.aRateLimited*`, `ExplorePresenterTest.aSecondRateLimit*`, `ExplorePresenterTest.anUnreachableNetwork*`, `ExplorePresenterTest.aTabRevisit*`, `ExplorePresenterTest.retryBypasses*`.
- **Unauthenticated public subject and the Mihon detail page** (owner decision 2026-12-20: "the detail page was shit, I'd prefer mihon fashion"): `BangumiTracker.subject(remoteId)` reads `GET https://api.bgm.tv/v0/subjects/{id}` with no `Authorization` header at all (`OptionalHTTPBearer`), and maps the read-only display fields the rebuilt detail page draws — the wiki `summary`, the `tags[].name` most-used first cut at ten, `date`, `platform`, `rating.score`, and the count `total_episodes` carries falling back to `eps` — into a `SubjectDetail`; a field the wiki never set reads as absent, never as empty text. `:app` reaches it through the `SubjectSource` port (the way Explore reaches `TrendingSource`), bound in `di/` and faked in the journey's debug graph; the page asks it once per visit through the item's Bangumi link and keeps the answer in a session cache, so a revisit asks nothing, and a failed read — or no Bangumi link — hides the description section whole. The page itself follows Mihon's manga screen: the blurred-cover header at Mihon's alpha 0.2 with a `100dp` 2:3 cover beside the titles and 16dp-icon info rows (kind · progress, air date · platform, Bangumi rating), `MangaActionRow`'s equal-width Status / Tracking / Bangumi buttons, the description collapsed to three lines under a chevron with the tags as chips, Mihon's chapter list as the anime's episode list — one "N episodes" header, one row per episode, a tap setting progress exactly (downward through rule 4's exact write, the last episode completing the item by rule 5), manga and books keeping the compact progress control instead — related works and activity under Mihon's section headers, and the toolbar that fades its title in once the header scrolled away. The same page, one composable, also draws a work the collection does not track yet (owner request 2026-12-20: "why not display a detail page for the work? then add to tracking features"): a tap in Explore or Global Search opens `WorkScreen` carrying the row's pick whole — the header, the subject description for a Bangumi work, the episode count and a plain, unticked episode list — with one primary *Add to tracking* that opens the pre-filled add sheet the tap used to open directly; a work the collection already links opens its item's page (the badge's own (tracker, remote id) key). Status and the episode ticks belong to a tracked work and do not apply there. No loading flashes anywhere on the rebuilt pages: a section renders nothing until its first data (a running related-works read draws no placeholders, the same way the subject sections stay hidden), and Settings → Trackers renders nothing under its title before its first load. Named tests: `BangumiTrackerTest.subject*`, `ItemPresenterTest.theSubjectRead*`, `ItemPresenterTest.aRevisit*`, `ItemPresenterTest.anEpisodeTap*`, `WorkPresenterTest`, `WorkUiTest`, `ExplorePresenterTest.aTappedCardOpensTheWorkPageOrTheItemItLinks`, `SearchPresenterTest.anUntrackedResultOpensTheWorksOwnPageWithThatPick`, `ItemUiTest`, `TrackersPresenterTest.theListIsNotAnEmptyListBeforeItsFirstLoad`.
- **Persistence and theme invariants**:
  - `HakoDao.save(SyncState)` preserves app-owned `title`, `coverUrl`, `titles`, and `updatedAt` (advancing `updatedAt` whenever the state's is newer than the stored row's — a Rule 14 hydration's AC-58 link stamp survives a save whose status and progress did not change — and never moving it below what was stored), and writes **only what changed** — new and changed rows upserted, rows the state dropped deleted — never a clear-and-rewrite of every table (the pullstall report of 2026-12-20: a pull that changed nothing rewrote ~1200 rows inside the transaction the screens read behind).
  - `HakoRepository.library()` reads `Item`, `Link`s, and `OwedWrite`s in **one** SQL statement — statement-level atomicity gives every observer the post-commit state whole with no intermediate pending+stale-progress frame (`#1`), and the statement runs as a plain read that needs no writer connection: a `@Transaction` flow query opens a write-mode transaction that waits behind a pull's writer and starves the screens into drawing zero.
  - `ThemePresets.withPureBlack()` sets `background`, `surface`, `surfaceDim`, and `surfaceContainerLowest` to `#000000` while keeping `surfaceContainerLow` at `neutral.tone(10)` so zero-elevation tonal cards remain visibly raised on OLED screens.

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

1. **Local first.** A log action changes the item at once (including `updatedAt`) and never waits on the network. Items with `0` links work identically with `0` owed writes.
2. **Outbox and initial writes.** Every log action computes, for each enabled link, the target remote status and progress, and replaces that link's owed write. On `Add to Collection`, `Mark Finished`, `bindLink`, `relink`, or anime episode-offset change: read the remote entry first (best-effort; `null` if missing or offline). If `confirmed` already equals the target `(status, remoteProgress)`, `owed = null` (rule 9); otherwise create `OwedWrite(status = item.status, progress = item.progress)` and enqueue drain immediately. A remote entry the read cannot find does not hold the write: the drain writes the target state and the tracker's write **creates** the entry (AniList's `SaveMediaListEntry`, Bangumi's collection POST) — `missing` clears, the write confirms what it sent, and a refused create follows rule 10. Named tests: `SyncDriverRuleTest.rule02_anOwedWriteCreatesAMissingRemoteEntry`, `MissingEntryDrainLoopTest`. On `bindLink`, if `confirmed` exists and has higher progress or a newer status than local, merge via rules 6–8 and fan out.
3. **Read before write.** Draining an owed write reads the remote entry first and writes only fields that differ.
4. **Never lower.** A drained write never lowers remote progress, except one made by the explicit *correct progress* action, which writes the exact value.
5. **Completion.** When progress reaches a known `total` (a book: its page count), local status becomes `completed`.
6. **Pull merge, progress.** After a pull, local progress becomes the maximum of local progress and each linked tracker's progress mapped back to the local unit, except while a *correct progress* write is owed for the item: then local progress keeps the corrected value, and that owed write keeps its exact progress, while its status follows the merged status (rule 7).
7. **Pull merge, status.** A remote status counts as changed when it differs from that link's `confirmed` status.
   A changed remote status replaces the local one only when the remote entry's update time is later than the local `statusChangedAt`; otherwise the local status stands.
8. **Fan-out.** After a merge, every link whose remote state differs from the merged local state gets an owed write, so a change made on one tracker's website reaches the others.
9. **No echo.** A tracker whose remote state already equals the merged state gets no write; `confirmed` is updated after each successful read or write.
10. **Failures.** Transient failures back off 30 s, 2 min, 10 min, 1 h, then show as a failure on the item and retry on the next pull; HTTP 429 waits for `Retry-After`; HTTP 401 marks that tracker signed out and keeps its owed writes; a rejected request (other 4xx) fails the write visibly without retry. A drain run is a write's one immediate attempt: anything it does not resolve waits a real backoff or nothing at all, and the reschedule never reads an unresolved write as due now — no drain re-enqueues itself at delay zero. Named test: `SyncSchedulerTest.noShapeADrainLeavesBehindIsDueNow`.
11. **No deletes.** Removing an item or a link never changes a tracker; an entry missing remotely shows as *missing on <tracker>* and is not deleted locally. The *missing* marking is for a link with **no owed write**: a pull marks it, writing nothing, and a drain never reaches it. A link that *owes* a write is rule 2's create: the drain writes the entry into existence and clears the flag on success. Named tests: `SyncDriverRuleTest.rule11_aLinkWithNothingOwedIsNotDrained`, `SyncEngineRuleTest.rule11_aMissingRemoteEntryIsMarkedAndNotDeleted`, `MissingEntryDrainLoopTest`.
12. **Schedule.** A pull runs periodically as one WorkManager request at the interval the Sync settings choose (1, 6, 12 or 24 hours; `off` cancels the request), under a constraint that requires a network, and an unmetered one when Wi-Fi only is on. The app-open pull and pull-to-refresh stay manual triggers; the app-open one runs only while *sync on app open* is on. A pull request that arrives while a pull stands — pending or running — is **kept, never replaced**: `REPLACE` interrupted the running worker mid-read, rolled its write back, and started a new pull on the same long read, a loop that held the write lock and starved the screens (the pullstall report of 2026-12-20); the standing pull reads everything a new one would, so nothing is lost by keeping it. Named tests: `SyncSchedulerTest.noShapeADrainLeavesBehindIsDueNow`, `WorkerTest.aPullRequestWhileAPullStandsIsKeptNotReplaced`.
13. **Activity log.** Every local logging action (`+1`, page edit, `Finish`, status change, add/quick-finish) appends a `LOCAL` row to `activity_log` with timestamp, `itemId`, `itemTitle` and `kind` snapshot, previous/new status and progress, and signed `delta = newProgress - oldProgress`. A remote pull appends a `REMOTE_PULL` row only when local progress or status actually advances. Bulk collection imports (`importItem`) and Rule 14's silent hydrations and founded items append **zero** rows. Tapping snackbar **Undo** after a local `+1` / `Finish` deletes the transient `activity_log` row and restores prior item and outbox state. Downward *Correct progress* appends a `CORRECTION` row with negative `delta`; Stats daily aggregation computes `eventsByDayAndItem.sumOf { it.delta }.coerceAtLeast(0)` per item per day, so a same-day fix nets against that day's increment while correcting an older entry clamps that day at `0` rather than going negative. Removing an item keeps its historical `activity_log` rows.
14. **Silent remote auto-merge, auto-import, and triage.** During a pull from any enabled, signed-in plugin, the collections are planned in the tracker order **Bangumi, then AniList, then Hardcover**, so a work one tracker's entry founds is on the shelf — a candidate — before the other trackers' entries for it are planned, and those link onto it (guard 4 matches every title language both ways) instead of founding a duplicate; within one pull, an item founded earlier is a candidate for the later trackers' entries. An unlinked remote entry auto-links and merges silently into an existing local item **if and only if** all six guards hold simultaneously:
    1. **Exact `Kind` match** (Bangumi `SUBJECT_BOOK` checks wiki platform when known so a Manga never auto-merges into a Light Novel/Book of the same name).
    2. **Free plugin slot**: the target local item has no existing link for that plugin (`item.link(plugin) == null`). Its create form keeps an entry from duplicating a work the pulling plugin already tracks: when the slot is taken but the entry matches an item otherwise, it is that tracker's own second entry for a tracked work and goes to the inbox.
    3. **Not ignored**: `(plugin, remoteId)` is not marked `ignored` in `inbox`.
    4. **Exact identifier or title match**: exact normalized ISBN-10/13 match (disqualifying title matching when both sides carry *different* ISBNs, so Book Vol. 1 and Vol. 2 never merge), **or** exact normalized title intersection (`>= 2` CJK characters or `>= 4` ASCII alphanumeric characters; no fuzzy or substring matching) **with compatible `total`** (if both local `item.total` and remote `entry.total` are non-null, `item.total == entry.total` for `offset = 0`, preventing a TV series from auto-merging with an OVA sharing a base alias).
    5. **Unique local target**: `matchingItems.size == 1`.
    6. **Unique remote candidate in batch**: `matchingRemoteEntries.size == 1`; its create form: two entries of one batch matching each other are one work twice, and founding both would duplicate it.
    An entry with exactly one matching item **links** and merges through rules 6–9 (rule 13 appends zero rows). An entry with **no** local match **founds its own local item** from the entry — the kind, status, progress, `total`, the entry's ISBN, the cover, the names, the entry's own time (AC-58) and the tracker's stored title — linked to the pulling tracker and born confirmed from the entry, so rule 9 owes the tracker the entry came from nothing; the merge and fan-out run on it like any linked entry, its fan-out's write drains once, and rule 13 appends zero rows. What remains **ambiguous** goes to the `inbox`, with its `coverUrl` and `titles`, for manual triage in `TriageSheet`: two or more local candidates (guard 5), one work twice in a batch (guard 6), a work already tracked on the pulling plugin (guard 2's create form), or an ignored entry (guard 3) — and an open inbox row drains once its entry passes here again, founded or linked like a fresh one, so the rows an older install left behind clear on the first pull.
A pull applies its result to the state current at commit time: its reads take the network (one read per link — minutes under 429s on the owner's phone), so they run **before any transaction opens** — a read the write transaction wrapped held the one writer for the whole read, and the screens' queries waited minutes behind it (the pullstall report of 2026-12-20). What the reads decide is applied at commit time, where the repository re-reads what the database holds and applies only the outcomes the reads and the drain earned — a hydration whose target item went away or was linked meanwhile is skipped, a founding whose entry was linked, became matchable, or became ambiguous in between re-resolves through its guards, and a title the owner adds, edits or links while a collection read runs is never overwritten by the snapshot the reads planned against. Named tests: `AutoMergeTest` (one per guard and per decision), `Rule14PullTest.aPullAutoLinksThePassingEntrySilentlyAndCreatesTheUnmatchedOne`, `Rule14PullTest.aWorkOnBothTrackersEndsAsOneItemWithTwoLinks`, `MidPullChangeTest.anItemAddedOrEditedWhileARule14CollectionReadIsSuspendedSurvivesThePull`, and, at scale, `PullScaleTest.aPullReadsItsTrackersOutsideTheDatabaseTransaction` (a 600-link pull's every tracker read outside any transaction), `PullScaleTest.aPullThatChangesNothingRewritesNoRows` (a pull that changed nothing prepares no mutation statement — the pullstall report's clear-and-rewrite save) and `PullScaleTest.aPullLeavesTheScreensReadFreeWhileItRuns` (with the pull suspended mid-read, the screens' first emission is granted).

## Acceptance criteria

### Accounts

- **AC-1** Each tracker can be signed in, and the settings screen shows the account name the tracker's viewer endpoint returns.
- **AC-2** A token the viewer endpoint rejects is not saved, and the screen says it was rejected.
- **AC-3** Bangumi and AniList sign in through the browser only, with no token field: Bangumi with the OAuth authorization code grant (AC-39), AniList with the implicit grant to the redirect `hako://anilist-auth`.
  Hardcover keeps its token page and a paste (AC-40), because its API offers personal tokens only ([ADR 0004](decisions/0004-settings-appearance-and-backup.md)); if its documentation turns out to document an OAuth flow, it moves to the browser and this criterion follows.
- **AC-4** Signing out deletes the token; tokens live in app-private storage excluded from Android backup and never appear in logs.

### Add and link

- **AC-5** *(superseded in v0.3 by AC-59, AC-60, AC-61)* Adding an anime or manga searches Bangumi and shows the Chinese and original names for each result.
- **AC-6** *(superseded in v0.3 by AC-59, AC-60, AC-61)* After a Bangumi result is chosen, the app searches AniList by the subject's original name and shows the candidates; the owner confirms one or skips AniList.
- **AC-7** *(superseded in v0.3 by AC-59, AC-60, AC-61)* Adding a book searches Bangumi or Hardcover, and suggests the other side's candidates (by ISBN when Bangumi's infobox has one, else by title); the owner confirms or skips.
- **AC-8** *(superseded in v0.3 by AC-58, AC-64)* An item may be linked to any non-empty subset of its kind's trackers; a link can be re-searched or removed later, with an episode offset editable for anime.

### Log

- **AC-9** *(extended in v0.3 by AC-62)* The *in progress* screen lists `current` items, each with a +1 control and its progress (`n / total` when known); +1 works offline and updates the screen at once.
- **AC-10** Changing status, +1 and *correct progress* each replace the item's owed write for every link (rules 2 and 4).
- **AC-11** Reaching a known total marks the item `completed` (rule 5).
- **AC-12** Each item shows a per-tracker sync state: synced, pending, failed with the reason, signed out, or missing.

### Sync

- **AC-13** Draining reads before it writes, writes only differing fields, and never lowers remote progress outside *correct progress* (rules 3 and 4).
- **AC-14** A pull runs on app start while *sync on app open* is on, on pull-to-refresh, and periodically through WorkManager at the interval the Sync settings choose: 1, 6, 12 or 24 hours, off cancels it, the default is every 6 hours, and the request requires a network (rule 12, AC-48).
- **AC-15** A remote progress higher than local is adopted and fanned out to the item's other trackers, with no write back to the tracker it came from (rules 6, 8, 9).
- **AC-16** A remote status change made after the local `statusChangedAt` is adopted and fanned out; one made before it is overwritten by the local status (rule 7).
- **AC-17** Failures follow rule 10: backoff schedule, `Retry-After`, signed-out on 401 with owed writes kept, visible failure on 4xx.
- **AC-18** Removing an item or link changes no tracker, and a remote entry that disappears is shown as missing, not deleted (rule 11).

### Import and inbox

- **AC-19** Import reads the signed-in tracker's own collection — Bangumi's anime and book collections, or AniList's anime and manga lists — and creates one item per entry with its status and progress, linked to that tracker.
  It starts from the first-sign-in offer for that tracker (AC-50) or from Settings → Trackers → <tracker> → *Import collection* (AC-51).
- **AC-20** Imported anime and manga get suggested counterparts on the other tracker of the pair — AniList for a Bangumi run, Bangumi for an AniList run — that the owner can confirm in bulk, with the best match pre-selected (AC-36); nothing links without confirmation.
- **AC-21** Running import again creates no duplicates.
- **AC-22** *(superseded in v0.3 by AC-68, AC-69)* Entries in a pulled AniList or Hardcover collection that match no link appear in the inbox, where each can be linked to an item, made a new item, or ignored.

### Build and run

- **AC-23** `make validate` exits 0 on a clean checkout.
- **AC-24** *(superseded in v0.3 by AC-77)* `make e2e` runs the instrumented journey against fake trackers on an API 35 emulator: sign in, add and link, +1 offline, reconnect and drain, pull a remote change and see it fan out.
- **AC-25** The owner's live check passes on a real device with real accounts ([verification](verification.md#owner-live-check)).

## v0.2 acceptance criteria

### Layout and look

- **AC-26** Each tracker client returns a cover image URL and per-language titles for search results and collection entries: Bangumi's `name` and `name_cn`, AniList's `romaji`, `english` and `native`, Hardcover's title and image.
- **AC-27** The Bangumi client returns a subject's related subjects, each with its relation.
- **AC-28** *(superseded in v0.3 by AC-57)* Bottom navigation has Library, Search, Inbox and Settings, and Settings holds the appearance, the library display, the sync schedule, the trackers and the backup (AC-46).
- **AC-29** *(superseded in v0.3 by AC-65, AC-66)* Library is a cover grid of the owner's items.
- **AC-30** *(superseded in v0.3 by AC-65, AC-66)* Library has status tabs (current, planning, completed, paused, dropped) and a kind filter (anime, manga, book).
- **AC-31** *(amended in v0.3 by AC-63, AC-64)* The detail page shows a large cover, the title as each linked tracker has it, a progress control and each tracker's sync state.
- **AC-32** The detail page lists the item's related works, each one tap from being added.
- **AC-33** *(deferred past v0.3)* The library groups one franchise's anime, manga and novel entries together.
- **AC-34** *(superseded in v0.3 by AC-59, AC-60, AC-61)* The search tab searches a tracker and shows cover results; a result opens the item when it is tracked, and the add flow when it is not.
- **AC-35** The app is edge-to-edge with correct insets, has a light and a dark theme, and takes its color from the theme preset the owner picked, dynamically on Android 12 and later when the owner picks Dynamic (AC-44).

### Matching and relations

- **AC-36** *(scoped in v0.3 to interactive `Add & Track` and `Import`; background pulls follow Rule 14 / AC-68)* On add and on import the best counterpart is pre-selected, one confirm tap links it, and nothing links unconfirmed.

### Sync state

- **AC-37** *(delivered in v0.3 via top-bar Sync pill and `TrackingSheet`, AC-64; amended after the owner's phone review of 2026-12-20)* Sync state is shown per item and overall as synced, pending, retrying or failed; the overall pill hides while no tracker is signed in, reads *Retrying* (neutral, not the error color) while every failure is transient — rate-limited, network, 5xx — with a due retry, and reads *Failed* only for a failure that needs the owner (a rule-10 401 or a rejected write); tapping the pill opens a small sheet listing each signed-in tracker's state in one line ("AniList — rate-limited, retrying in 30 s"), and its *Sync now* — like the per-item Retry below — runs the owed write now.
- **AC-38** Pull-to-refresh in the Library runs a pull now, as AC-14 does from the app and from WorkManager.

### Sign-in

- **AC-39** Bangumi signs in through the browser with the OAuth authorization code grant to the redirect `hako://bangumi-auth`; the client id and secret come from untracked build properties, and the refresh token is stored so the tokens can be renewed.
- **AC-40** Hardcover sign-in opens its token page and accepts a paste from the clipboard, because it offers personal tokens only; should its documentation gain an OAuth flow, its sign-in moves to the browser and this criterion goes away (AC-3, [ADR 0004](decisions/0004-settings-appearance-and-backup.md)).
- **AC-41** Reserved for the sync fix the owner saw; its claim is written when the owner describes the problem on #7.

### Build and run (v0.2)

- **AC-42** *(superseded in v0.3 by AC-77)* `make e2e` runs the journey through the v0.2 navigation with fake trackers.
- **AC-43** *(superseded in v0.3 by AC-78)* The owner's live check passes on a phone, through the v0.2 screens ([verification](verification.md#owner-live-check)).

## v0.2 settings

The owner's decisions of 2026-12-12: one Settings tab for appearance, library display, the sync schedule, the trackers and backup, with sign-in through the browser and a backup file that carries no credential.
Each choice behind them is recorded in [ADR 0004](decisions/0004-settings-appearance-and-backup.md).
Settings are device preferences rather than domain state: they live outside Room, in app-private storage, and they survive a reinstall only if the owner restores a backup file.

### Appearance

- **AC-44** Settings → Appearance offers at least six theme presets, each with a name, a light and a dark variant, and each generated from one seed color through Material 3 tonal palettes; below them, *Dynamic (wallpaper)* is offered only on Android 12 and later.
  The default is a hako preset, not Dynamic.
- **AC-45** *(refined in v0.3 by AC-76)* Theme mode is Light, Dark or System (the default, following the device), and a *Pure black* toggle draws dark surfaces as `#000000`.
  The preset, the mode and the toggle apply without restarting the app and are still in force after a restart.

### Settings and library display

- **AC-46** *(amended in v0.3 by AC-57, AC-73: Settings moves to the top bar and Library is renamed Collection)* The bottom navigation's fourth tab and its label read Settings, and Settings has the sections Appearance, Library, Sync, Trackers, Backup and About, each opening its own screen.
- **AC-47** *(amended in v0.3 by AC-66, AC-73)* Settings → Library holds the grid size (compact, comfortable, large), the tab the Library opens on (current, planning, completed, paused, dropped), the sort order (title, last updated, progress) and progress badges on or off; a change reaches the Library without a restart and survives one.

### Sync schedule

- **AC-48** Settings → Sync holds the periodic pull interval (off, 1h, 6h, 12h, 24h; default 6h), *Wi-Fi only* (default off) and *sync on app open* (default on), and rule 12 maps them onto the WorkManager request: the interval is the periodic work's repeat interval or its cancellation, and *Wi-Fi only* narrows the network constraint to unmetered.

### Trackers and import

- **AC-49** *(extended in v0.3 by AC-72 with plugin Enable and Pin in Global Search)* Settings → Trackers lists the three trackers, each row showing its logo or, without one, its initial, and the signed-in account name or *Sign in*; tapping a signed-out row signs that tracker in, and tapping a signed-in row opens its sign out.
- **AC-50** The first sign-in to Bangumi or AniList offers once: *Bring in your N titles from <tracker>?*, where <tracker> is the tracker just signed in and N is that tracker's collection's size; accepting runs the import on that tracker's collection, suggesting the counterpart entry on the other tracker with the best match pre-selected (AC-19, AC-20, AC-36), declining creates nothing, and the answer is recorded so the offer does not return for that tracker.
- **AC-51** Import runs from Settings → Trackers → <tracker> → *Import collection*, on Bangumi and AniList, the two trackers whose collection it reads; the Library and its empty state carry no import control.

### Backup

- **AC-52** *(extended in v0.3 by AC-75 to `version: 3`)* A backup file is one versioned JSON document whose top-level fields are `format` (`hako-backup`), `version` (an integer), `createdAt` (UTC, ISO 8601) and `data`, and whose `data` holds `items`, `links`, `outbox`, `inbox` and `settings`. A file with a `version` newer than the app's is refused with a message; an older one is migrated.
- **AC-53** *(extended in v0.3 by AC-75)* *Create backup* writes one such file through the Storage Access Framework (`ACTION_CREATE_DOCUMENT`), holding the library items, their links and statuses, their progress, the owed writes, the inbox and the settings; it never holds a token, a client secret or an account name.
- **AC-54** *(extended in v0.3 by AC-75)* *Restore* reads one such file through `ACTION_OPEN_DOCUMENT`, shows a confirm dialog stating how many items it will restore, and on confirm replaces the local library with the file's contents; a newer `version` is refused and leaves the library unchanged (AC-52).
- **AC-55** Auto backup is off, daily or weekly, into a folder the owner picks with `ACTION_OPEN_DOCUMENT_TREE` and a persisted permission, keeping the last N files with N chosen from 1, 3, 5 or 10; it runs in WorkManager, and a failure shows on the Backup row with its reason.

### About

- **AC-56** Settings → About shows the app's version, its license and a link to the source repository.

## v0.3 acceptance criteria

Design choices are recorded in [ADR 0005](decisions/0005-local-first-collection-tracker-plugins-and-kazumi-shell.md) and user flows in [user-stories.md](user-stories.md).

### Shell and local-first collection

- **AC-57** *(amended in v0.3 by AC-73's owner decision of 2026-12-19: five tabs — Home, Collection, Explore, Stats, Settings — a rail without a Search FAB, and Explore's Search glyph on the top bar; amended after the owner's phone review of 2026-12-20)* Portrait (`<600dp`) uses a five-tab Material 3 `NavigationBar` and wide screens (`>=600dp`) a `NavigationRail`; selecting a tab opens that tab's root — its pushed screens are *not* restored, and re-selecting the current tab pops back to its root; a flat (`scrolledUnderElevation = 0dp`) top bar holds the tab's title, the tab's own action, and a tonal `Sync` pill.
- **AC-58** *(amended 2026-12-20, the owner's phone measurement — all 575 imported items carrying only the import instant, so the shelf read alphabetically — after which `updatedAt` reads the tracker's own time wherever the tracker set it)* An `Item` supports `0..N` links; `items` stores app-owned `coverUrl`, `titles`, and `updatedAt`; 0-tracker items log offline, display their cover and titles, and sort by `updatedAt`. The import and link rule: an item a pull founds (Rule 14) or links onto, and one an auto-import imports, takes the linked entries' **newest** `updatedAt` — a founded item's `statusChangedAt` too, with rule 7 moving that stamp when it adopts a status — clamped to the pull's clock and never moved backwards over the item's own later edit; an entry the app itself wrote carries the write's instant, the fallback for an entry that had no time before it existed. The one-time backfill: on the next pull, an item with no owner edit (no `LOCAL` or `CORRECTION` row in `activity_log`) takes its linked entries' newest `updatedAt`, clamped, written only where it differs — the already-imported library re-stamps once, and a pull that then changes nothing writes nothing; an item whose entries were never read keeps its own time. Local edits keep stamping the device clock, and a pull merge that advances status or progress keeps stamping the pull's instant, never backwards (AC-58 for edits is unchanged). Named tests: `AutoMergeTest.ac58_aLinkedItemTakesTheLinkedEntrysTimeNotThePulls`, `AutoMergeTest.ac58_aHydratedItemWithSeveralEntriesTakesTheNewestEntrysTime`, `AutoMergeTest.ac58_aHydrationNeverMovesUpdatedAtBackwardsOverALocalEdit`, `Rule14PullTest.aFoundedItemIsBornAtItsEntrysOwnTime`, `Rule14PullTest.aLinkedItemIsStampedWithTheEntrysOwnTime`, `Rule14PullTest.aMultiEntryItemCarriesTheNewestEntrysTime`, `Rule14PullTest.anImportedItemWithoutLocalEditsTakesTheNewestLinkedEntrysTimeOnTheNextPull`, `Rule14PullTest.aLocallyEditedItemIsNeverMoved`, `Rule14PullTest.theBackfillNeverMovesUpdatedAtIntoTheFuture`, `Rule14PullTest.anItemNoEntryWasEverReadForKeepsItsOwnTime`, `Rule14PullTest.aLinkedLocallyEditedItemTakesTheEntrysNewerTime` (the link's newer stamp survives a status-and-progress-identical save on an edited item), and the desk reading it, `HomePresenterTest.theDeskReadsNewestFirstByTheTrackersOwnTimeForImportedItems`.

### Global Search and 1-step add

- **AC-59** Global Search queries all enabled, pinned `TrackerPlugin`s for the selected `Kind` concurrently, executes unauthenticated public search on Bangumi and AniList when signed out (omitting `Authorization` when `token.isBlank()`), shows recent queries, badges already-tracked results as `In Collection`, and offers *Create local item*. Each result rows the native title first and the localized one beneath it when it differs (the owner's title preference), while the pick the sheet records stays the tracker's own name.
- **AC-60** Tapping an untracked search result or related work opens the `Add & Track` modal sheet, which suggests counterparts across all other enabled, signed-in plugins for `Kind` via `bestMatch` with 1-tap `Confirm`, `Change`, or `Skip`, working across `0`, `1`, or `N` plugins.
- **AC-61** `Add to Collection` and `Mark Finished` save the item in 1 step, immediately queue initial `OwedWrite`s + drain for every confirmed link whose remote entry differs (rule 2), append 1 `LOCAL` activity event (rule 13), and update idempotently in place if triggered on an already-tracked item.

### Home, Detail, and TrackingSheet

- **AC-62** **Home** lists `CURRENT` items ordered by `updatedAt` descending using Kazumi tonal cards with `+1`, book/progress keypad sheet, `Finish`, snackbar `Undo` (reverting item, outbox, and transient `activity_log` row), and pull-to-refresh.
- **AC-63** **Detail** shows a blurred-cover hero header, `0.65` sharp poster, multi-language titles, local status/progress/Rule-4-correction/remove controls, a `Tracking` summary button, Bangumi `Related works` opening `Add & Track` prefilled, and the item's recent activity slice. *(Rebuilt 2026-12-20 by the owner's Mihon decision, above: the hero cover is `100dp` at 2:3, the per-tracker rows live wholly in the `TrackingSheet` behind the Tracking button, and the subject's read-only summary, tags, air date, platform and rating join the header and a collapsible description; anime with a known total draw Mihon's episode list, a tap setting progress exactly — downward through rule 4's correction.)*
- **AC-64** **`TrackingSheet`** lists every enabled plugin supporting `item.kind` with a 2-cell `[Status | Progress / Total]` bar, inline sync state + 1-tap **Retry** clearing backoff (AC-37), bind and re-match (immediately merging via rules 6–8 or queuing an `OwedWrite` + drain), unlink (rule 11), and anime episode offset recomputing that link's owed write.

### Collection

- **AC-65** **Collection** offers horizontally scrollable pill status tabs (`All` + 5 statuses with live kind-filtered counts), `Kind` chips, sort (`Last updated` via `Item.updatedAt`, `Title`, `Progress`), and expandable inline search matching `Item.title` and all `Titles` languages.
- **AC-66** **Collection** switches between a clean-cover poster grid (metadata footer below art, no scrim text on covers) and horizontal tonal list tiles via an M3 Expressive `ConnectedButtonGroup`, persisted in DataStore.

### Activity log, Rule 14 auto-merge, and Stats

- **AC-67** **Rule 13 (`activity_log`)**: local logging and remote-pull advances append `ActivityEvent` rows with title/kind snapshot and signed `delta`; bulk imports and Rule 14's silent hydrations and founded items append nothing; removing an item keeps its historical log rows.
- **AC-68** **Rule 14 (Silent auto-merge and auto-import)**: pulls plan the collections Bangumi, then AniList, then Hardcover; an unlinked remote entry auto-links onto its unique local match if and only if all 6 conjunctive guards hold (exact `Kind`, free plugin slot, not ignored, exact ISBN or exact normalized title with compatible `total`, unique local item, unique remote candidate in batch), then merges and fans out (rules 6–9); an entry with no local match founds its own item from the entry — born confirmed from it, so nothing is owed to the tracker it came from — unless a guard's create form makes it ambiguous.
- **AC-69** Only ambiguous pull entries persist in `inbox` with `coverUrl` and `titles` — two or more local candidates, one work twice in a batch, a work already tracked on the pulling plugin, or an ignored entry — and an open row drains once its entry passes a later pull; **Home** renders the triage banner **only** when ambiguous rows remain, opening `TriageSheet` (`Link to…`, `Add to Collection`, `Ignore`).
- **AC-70** **Stats** hero panel (`primaryContainer`, `28dp` radius, tabular numerals) displays Completed (with per-kind counts), Active, and This-month units, alongside a 14-day bar chart / 12-week heatmap where same-day downward `CORRECTION` deltas net against same-day increments and each item-day clamps at `>= 0`.
- **AC-71** **Stats** displays an in-progress breakdown by kind and a reverse-chronological Recent activity feed with cover thumbnails, `Local` / `via <Plugin>` badges, and tap-to-open `ItemScreen`.

### Plugins, Settings, persistence, and theme

- **AC-72** `TrackerPlugin` descriptors live in `:core` and `TrackerPluginRegistry` in `:app`; `Settings -> Trackers` controls per-plugin `Enable` and `Pin in Global Search` in DataStore (disabling a plugin pauses pull, drain, and search while preserving stored `Link` rows).
- **AC-73** Top-bar `Settings` retains all 6 sections, with `Library` renamed `Collection` and supporting `All` as a default tab plus Grid/List view persistence.
- **AC-74** Room `MIGRATION_5_6` upgrades v5 -> v6 without data loss (backfilling `items` cover/titles/`updatedAt` from `links` and `statusChangedAt`, adding `inbox` cover/titles, creating `activity_log`), `HakoDao.save()` preserves app-owned columns, and `HakoRepository.library()` emits atomic snapshots (`#1`).
- **AC-75** `BackupDocument` `version = 3` includes `activityLog` and v6 item/inbox fields; `BackupCodec` migrates `v1 -> v3` and `v2 -> v3`, refuses `version > 3`, and carries zero credentials.
- **AC-76** Screens use zero-elevation M3 tonal container hierarchy; `ThemePresets.withPureBlack()` sets `surface` to `#000000` while keeping `surfaceContainerLow` distinct (`neutral.tone(10)`) so tonal cards remain visibly raised on OLED displays.

### Build and run (v0.3)

- **AC-77** `make e2e` drives the 3-tab journey on an API 35 emulator with fake trackers: Settings sign-in, Global Search `Mark Finished` and `Add to Collection`, Home offline `+1`, reconnect and drain, pull silent auto-merge plus the ambiguous entry's Home Triage banner, and Stats verification.
- **AC-78** The owner's live check passes on a physical phone across the 3 tabs, `Mark Finished`, `TrackingSheet`, `TriageSheet`, and Backup v3 ([verification](verification.md#owner-live-check)).
