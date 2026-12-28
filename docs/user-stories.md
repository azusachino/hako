# Hako user stories

Canonical UX contract for the app as it stands (v0.5 through AC-96). Each story states its trigger, flow, sync rules, layout cues, and proving acceptance criteria in [spec.md](spec.md).

## Screen and navigation map

| Surface | Entry | Role |
| --- | --- | --- |
| **Home** (tab 1) | Bottom bar / `NavigationRail` | Active desk: `CURRENT` works started and not finished (AC-62, AC-88), today's airing anime first then `updatedAt` desc; progress number opens the keypad sheet; conditional banners for triage, duplicates and works that look finished; no `+1` or `Finish` shortcut |
| **Collection** (tab 2) | Bottom bar / `NavigationRail` | Full shelf: `All` + 5 status pill tabs, kind chips and the `Completed` chip in `All`, sort, inline search, Grid/List, display-options menu (grid size, progress badges), calendar year/season filter and its clear chip (AC-96), pull-to-refresh |
| **Explore** (tab 3) | Bottom bar / `NavigationRail` | This week's Bangumi calendar (day pills, today selected, one horizontal row of that day's airing cards) above the trending grid; source switch Bangumi \| AniList, Bangumi tag menu, year/season period menu on both (AC-91), load-more, error/countdown Retry, session-held pages |
| **Stats** (tab 4) | Bottom bar / `NavigationRail` | `Finished` hero (this year, this month, all time), Finished-by-month chart with year control and tap-to-mark month, By year rows, In progress by kind counting the same works Home lists (AC-93), Recent log in the device zone |
| **Settings** (tab 5) | Bottom bar / `NavigationRail` | Short index of three groups — Display (`Appearance`), Sync (`Trackers`, `Sync`), App (`Backup`, `About`) — each row showing its current value and opening its own screen |
| **Global Search** | Explore tab's top-bar Search glyph | Search-as-you-type over enabled pinned `TrackerPlugin`s plus *Create local item*; kind chips; recents; `In Collection` badge; failures |
| **Sync** | Top-bar tonal Sync pill (hidden while no tracker is signed in) | Overall state `Synced` / `Pending` / `Retrying` / `Failed`; tap opens the per-tracker sheet with `Sync now` (pull + drain) |
| **Detail** (`ItemScreen` / `WorkScreen`) | Tap any work card (Home, Collection, Explore, Search, Stats Recent log), or a related work already in the library | Mihon-fashion page: blurred-cover header with cover, titles and subject info rows; action row (item: Status / Tracking / Bangumi; untracked work: Add to tracking / Bangumi); description/tags; anime episode list or compact progress control with `+`; Related works; Activity; overflow Remove / Split |
| **Add & Track** (modal sheet) | Tap *Add to tracking* on a work page, or an untracked Related work | Prefilled pick and counterparts on other enabled, signed-in plugins; best match pre-selected; `Confirm`, `Change`, `Skip`; footer `Add to Collection` and `Mark Finished` |
| **Tracking** (modal sheet) | Tap `Tracking` on the item detail page | One row per enabled plugin for the kind: bound logo/title and `[Status \| Progress / Total]` bar, or `+ Add tracking`; a line only when the owner must act; overflow Re-match / Episode offset (anime) / Unlink |
| **Triage** (modal sheet) | Tap `Review` on Home's triage banner | Open remote-pull entries with cover, names, tracker/kind/status/progress and `Link to…`, `Add to Collection`, `Ignore` |
| **Duplicates** (pushed page) | Tap `Review` on Home's duplicates banner | Rule 15 pairs with their trackers/titles, caution or safe tick, `Different`, and one `Merge N` button |
| **Looks finished** (pushed page) | Tap `Review` on Home's looks-finished banner | Current works already at their known total, cover/title/progress, all ticked, one `Mark N completed` button |
| **Import** (pushed page) | Accepting the first-sign-in offer for Bangumi or AniList, or `Import collection` in a signed-in Bangumi/AniList sheet | `Import from <tracker>`: reading progress, then `Imported N titles.`, and only when at least one imported title has a counterpart suggestion (the other tracker is signed in, the title is not a book, and its search found a match) one row per such title with the counterpart's cover and name, a checkbox, and `Select all` / `Select none`; `Confirm` is always shown and links only the ticked suggestions; titles without a suggestion appear only in the imported count |
| **Settings sections** | Tap a row in Settings | `Appearance` (presets, Dynamic, mode, Pure black, Open Collection on), `Trackers` (per-plugin Enable/Pin, sign-in, import, first-sign-in offer), `Sync` (Sync now, interval, Wi-Fi only, sync on app open), `Backup` (create, restore, automatic backup schedule, folder, retention), `About` (version, license, source link) |

Adaptive shell: `<600dp` uses a five-entry Material 3 `NavigationBar`; `>=600dp` uses a `NavigationRail` on `surfaceContainer` with the tab content on a 16dp left-rounded surface. The four content destinations are Home, Collection, Explore and Stats, with Settings as the fifth entry. Selecting a tab lands on that tab's root with its pushed screens dropped; re-selecting the current tab pops back to its root. Tab roots share one flat (`scrolledUnderElevation = 0dp`) top bar holding the title, Explore's Search glyph, and the Sync pill; pushed screens bring their own bar — Search brings its own search field at the status-bar inset — and the shell's bar steps aside.

## Visual tokens

Elevation is `0dp` throughout; hierarchy comes from M3 tonal surfaces rather than drop shadows. Shared-element cover transitions fly a tapped card's cover into the detail poster and back on predictive back; with Android's *Remove animations* on, nothing flies (AC-86).

| Element | Surface / container | Geometry & typography | Notes |
| --- | --- | --- | --- |
| Screen backdrop | `surface` | Edge-to-edge, transparent status/nav bars | Pure Black sets `background`, `surface`, `surfaceDim`, `surfaceContainerLowest` to `#000000` |
| Top bar (`SysAppBar`) | `surface` (`scrolledUnderElevation = 0dp`) | Flat bar at tab roots, tab title; Explore search glyph; tonal Sync pill | Pushed screens carry their own back arrow and title |
| Tonal card / list tile | `surfaceContainerLow` | `16dp` radius; list cover `80×120dp` (`8dp` radius), `12dp` gap | Pure Black keeps `surfaceContainerLow` at `neutral.tone(10)` so cards stay visibly raised (AC-76) |
| Collection poster card | `surfaceContainerLow` | `0.65` cover flush to top, `16dp` top radius, adaptive columns per grid size | Footer below art: title, progress/kind, `more_horiz` status menu; no text over a cover |
| No-cover row / tile | Same card, no art box in rows | Row text starts at the padding; grid tile shows its title in the art area without repeating it below | Rows keep every control and at least 48dp targets; loading/failed covers keep their placeholder (AC-94) |
| Status pill `TabBar` | `primary` pill (`24dp` radius) | `48dp` height, no divider, horizontally scrollable | `All`, `Current`, `Planning`, `Completed`, `Paused`, `Dropped` with live counts |
| Grid/List and source switches | Tonal segmented buttons | M3 `SingleChoiceSegmentedButtonRow`, `40dp` height | Selection reads from the container color, no check in the icon slot |
| Explore period menu | 48dp tonal outlined button | Reads `Any time`, `2026` or `Fall 2026`; opens years then that year's seasons | Sits beside the tag menu on Bangumi; both sources (AC-91) |
| Detail header | Blurred cover at Mihon's alpha `0.2` fading into `background` | `100dp` 2:3 rounded poster beside `titleLarge`, other names, 16dp-icon info rows | Action row: equal-width icon-over-label buttons; episode list with checks, compact progress control with `+` |
| Related works | `surfaceContainerLow` rows | 14dp-radius cards in the detail page | A tap opens the linked item, or the pre-filled add flow when none links it |
| Modal sheets | `surface` | `28dp` top corners, drag handle, scrim | Shared by Add & Track, Tracking, Triage and Home's keypad |
| Tracking stats bar | `surfaceContainerHighest` | `12dp` radius, two centered cells `[Status \| Progress / Total]` | Score cell omitted; a line only for signed out, missing, or a refused write |
| Stats hero panel | `primaryContainer` | `28dp` radius, `displaySmall` w800 `tnum` numerals | Heading `Finished`, cells This year / This month / All time; kind colors fixed `#0072B2`, `#D55E00`, `#009E73` on the month chart |
| Settings index | Three group headers over three `TonalCard`s | `titleSmall` `primary` w600 group header 8dp above rows | Every row shows its title plus current value; five sections only |

## User stories

### US-1: Active logging on Home

- **Trigger**: App launch opens **Home**; pull-to-refresh runs a pull now, and the Sync pill's sheet offers `Sync now` (a pull and drain).
- **Flow**:
  1. Home lists `CURRENT` works that are started and not finished — progress above 0, and below the known total when one is known (AC-62, AC-88): today's airing anime first, then `updatedAt` descending, then title.
  2. Home has no `+1` and no `Finish` shortcut. Tapping the progress number opens the compact keypad sheet, which sets an exact page/episode/chapter and logs it; a snackbar reads `Logged <Unit> <n>` with `Undo`. Status changes happen on the item's detail page or from a Collection card's status menu.
  3. Room updates immediately offline, queues an `OwedWrite` per bound plugin (none for a 0-link item), updates `updatedAt`, and appends one `LOCAL` `activity_log` row. `Undo` restores the item and outbox and deletes the transient log row.
  4. Reaching a known total completes the item and moves it off Home; a work with no known total never auto-completes.
  5. Banners appear only while something needs review: `N remote entries need review` (triage), `N works are in hako twice` (duplicates), and `N works look finished` (AC-87, AC-88, AC-69).
  6. The empty desk offers `Search to Add` (Explore tab with Global Search opened) and `Browse Collection`, and when current works are unstarted says how many wait in the collection.
- **Sync rules**: Rules 1, 2, 5, 12, 13.
- **Layout & surface cues**: Flat `SysAppBar` titled Home with the Sync pill when a tracker is signed in; `surfaceContainerLow` `16dp` tonal cards with optional `80×120dp` cover, two-line w700 title, unit line (`Episode · Airs today` when AC-85 marks it), a thin progress bar when the total is known, the tappable progress number, and a dot while a link is pending or failed; rows without a cover omit the art box and its space (AC-94).
- **Proving ACs**: AC-10, AC-11, AC-13, AC-14, AC-37, AC-38, AC-57, AC-58, AC-62, AC-67, AC-85, AC-88, AC-94.

### US-2: Exploring the week, trending, tags and periods (`Explore` tab)

- **Trigger**: Switch to the **Explore** tab.
- **Flow**:
  1. The `This week` calendar section sits above the trending grid. Its seven day pills default to today in the device's zone (that pill reads `Today`), each shows that day's airing count beneath, and the selected day's airing titles show as one horizontal row of poster cards; an omitted or empty day says nothing airs.
  2. The trending section has a stock source switch (`Bangumi` \| `AniList`) under its title. Bangumi keeps Kazumi's *Popular* + 15-tag menu; AniList hides it and the section titles itself `Trending on AniList`. Switching source returns to that source's first page — restoring its held session pages when it has them — and keeps the selected Bangumi tag.
  3. Both sources carry a period menu beside the tag menu: `Any time`, a year, or a year + season (`Winter` Jan–Mar, `Spring` Apr–Jun, `Summer` Jul–Sep, `Fall` Oct–Dec). The section title names what is shown — `Trending on Bangumi`, the chosen tag, `Fall 2026 on AniList`, or `tag · Winter 2026` on Bangumi; choosing a period restarts paging.
  4. The poster grid loads more pages on scroll and keeps its session's last successful pages in memory across source swaps, tag/period changes and tab revisits without spending another request. Retry is the only explicit refetch.
  5. A failed first read or calendar read says why — `You're offline`, `<tracker> is busy. Retrying in Ns…` with one automatic retry when the countdown elapses (then `<tracker> is busy. Try again shortly.`), or `Couldn't load trending` / `Couldn't load the calendar` — above a `Retry`; the calendar retries itself alone while the trending grid stays up.
  6. Tapping any card opens the same target a Global Search result opens: the item page when the collection already links `(tracker, remoteId)`, otherwise that work's own page.
- **Sync rules**: Read-only display data; no tracker is written.
- **Layout & surface cues**: One scroll with the calendar header, 28dp-radius `surfaceContainerLow` day-pill box, 120dp-wide airing cards, section title, period and tag controls, source switch, 4dp loading bar and 3/5/6-column poster grid at 412/600/840dp; shared-element cover flight into Detail (AC-86).
- **Proving ACs**: AC-26, AC-57, AC-86, AC-91, plus the Model's Explore bullets (unauthenticated public trending, tag browse, calendar, AniList trending, error states and the session's pages) and [verification](verification.md)'s Explore rows (the rate-limit countdown, its one automatic retry and the session cache).

### US-3: Global Search to 1-step `Add & Track` or `Mark Finished`

- **Trigger**: Tap Explore's top-bar Search glyph. Search is pushed above the Explore root with its own status-bar inset, the field focused and the keyboard open.
- **Flow**:
  1. Pre-search shows recent queries (per-row `Remove` and `Clear`) plus a `Create local item` row for an offline 0-link title.
  2. Typing searches as you type after a 400 ms quiet window over the enabled, pinned plugins supporting the selected kind; the IME Search action searches at once. Queries shorter than the minimum (2 characters, or 1 CJK character) ask nothing and show no *No results*.
  3. Bangumi and AniList search unauthenticated when signed out; Hardcover requires sign-in. Previous results stay on screen until the new answer replaces them, and each plugin's rows land as it answers.
  4. Results already linked in the collection show `In Collection` and open the item page; an untracked result opens that work's own page (`WorkScreen`) carrying the pick, whose *Add to tracking* opens the add sheet over the page.
  5. The **Add & Track** sheet shows the pick's cover, title and tracker, and suggests counterparts on every other enabled, signed-in plugin for the kind: each row lists candidates best match first with the match pre-selected, a tap on a candidate or on the selected match's `Confirm` picks it, `Change` swaps the row for an inline search, and `Skip` drops that plugin from the save. Its footer `Add to Collection` or `Mark Finished` saves in one step.
  6. Confirming saves the item with app-owned `coverUrl`, `titles`, `updatedAt` and links, reads each confirmed remote entry best-effort to queue an initial `OwedWrite` only where remote differs, enqueues a drain, and appends one `LOCAL` row. Re-adding an already tracked work updates in place; nothing links without confirmation.
- **Sync rules**: Rules 1, 2, 5, 9, 13.
- **Layout & surface cues**: `56dp` `surfaceContainerHigh` stock search field with leading search glyph and trailing clear; kind `FilterChip`s; result rows with a 56dp cover, the title, the localized name beneath when it differs, and a `<tracker> · <total> · In Collection` line; `28dp` modal `Add & Track` sheet with the pick's cover/titles and counterpart rows; search results share their cover key with the detail poster (AC-86).
- **Proving ACs**: AC-26, AC-36, AC-58, AC-59, AC-60, AC-61, AC-67, AC-72, AC-86.

### US-4: Inspecting an item and managing bindings (`Detail` → `TrackingSheet`)

- **Trigger**: Tap any work card on Home, Collection, Stats Recent log, Explore or Search, or a Related work already in the library.
- **Flow**:
  1. A tracked item's page draws the Mihon-fashion header: blurred cover behind, `100dp` poster, title and other names, info rows for kind/progress, air date/platform and rating, the last naming its source (`Bangumi 8.1` or `Hardcover 4.1`). A work without a cover shows its initial in the poster box.
  2. The action row offers `Status` (the current status; opens a menu of the five statuses with the current one checked), `Tracking` (reads `N trackers` once linked, else `Tracking`; opens the sheet) and `Bangumi` (opens `bgm.tv/subject/<id>`, hidden without a Bangumi link).
  3. The description section reads one subject: the item's Bangumi link when it has one, otherwise its Hardcover link's book (AC-90). It shows the summary collapsed to three lines with a chevron and expandable, plus the subject's tags; every field is optional, a failed or unavailable read hides the section without retrying, and a signed-out Hardcover read sends nothing.
  4. For a manga or book (or an anime whose total is unknown), the compact control shows the progress label, which opens *Correct progress* (Rule 4's exact write), and a `+` increment disabled once progress reaches a known total; a progress bar appears only when the total is known. For an anime with a known total, the episode list appears instead: one `N episodes` header, one row per episode, checked and dimmed past progress, and a tap sets progress exactly (downward through Rule 4's exact write).
  5. Related works and the item's recent activity render under section headers when non-empty; no placeholders flash while a read is running. Each related card shows its cover, title and relation label, and a tap opens the item the library links or, when it links none, the pre-filled Add & Track sheet; a failed related read says so with a Retry.
  6. Overflow offers `Remove from Collection` (local delete, no tracker write); a merged item also offers `Split into two works`.
  7. `Tracking` opens the modal sheet listing every enabled plugin supporting the item's kind. A bound row shows the tracker logo, its remote title, the `[Status | Progress / Total]` bar, and only the action-needed line (`Signed out. Sign in again in Settings.`, `No longer on <tracker>.`, or `<tracker> refused the last change: <reason>`). Synced, pending and retrying need no line. Overflow has `Re-match`, `Episode offset` (anime), and `Unlink`; an unbound row offers `+ Add tracking`, opening the prefilled bind search whose title names the kind and whose candidates show cover, title, form, year and — for anime and books — length.
  8. Confirm bind merges through rules 6–9 and drains; `Unlink` writes nothing (rule 11); an anime offset recomputes that link's owed write and drains.
  9. An untracked work's page (`WorkScreen`) shows the same header, and for a Bangumi work the same subject description, a plain unticked episode list when the count is known, the `Bangumi` button when it is a Bangumi subject, and one primary `Add to tracking` opening the add sheet over the page; once the work is linked the page becomes that item's page. Status and ticks do not apply before it is added.
- **Sync rules**: Rules 1–4, 6–11, 13.
- **Layout & surface cues**: Blurred full-bleed header fading to `background`, `100dp` 2:3 cover, 16dp info-row glyphs, equal-width icon-over-label action buttons, `3-line + chevron` summary with `bodySmall` tag chips, `40dp`-min episode rows, compact progress control on the same grid, `28dp` modal `TrackingSheet` with `surfaceContainerHighest` 12dp two-cell bars; covers fly from the source card into the poster (AC-86).
- **Proving ACs**: AC-12, AC-18, AC-27, AC-31, AC-32, AC-37, AC-58, AC-63, AC-64, AC-86, AC-87, AC-90.

### US-5: Browsing the full shelf (`Collection` tab)

- **Trigger**: Switch to the **Collection** tab.
- **Flow**:
  1. Status pill tabs are `All`, `Current`, `Planning`, `Completed`, `Paused`, `Dropped`, each showing its live kind-filtered count. `All` hides completed works by default and shows a `Completed` chip (content description *Show completed*) to bring them back for this visit; the `Completed` tab always shows them.
  2. Kind chips (`All`, `Anime`, `Manga`, `Book`) narrow the shelf and the counts. The inline search matches the display title, stored title and every `Titles` language; if a search in `All` matches only hidden completed works, the empty state says so and offers to show them.
  3. The Sort button shows the chosen order (`Sort: Last updated`, `Sort: Title`, or `Sort: Progress`) and opens a menu whose items read the same labels — the orders Last updated (`updatedAt`), Title, and Progress; the chosen sort is stored for the next start. Sort and view changes persist in the settings store.
  4. Grid/List is a stock segmented toggle; beside it the display-options menu changes grid size (`Compact`, `Comfortable`, `Large`; disabled in list view) and `Progress badges`. A grid card footer shows progress when badges are on, or the kind when off; list tiles always keep their progress text.
  5. A calendar button opens the library's release years and, with Anime chosen, its seasons; picking one narrows the shelf and an active-filter chip clears it (AC-96, using the AC-95 release dates).
  6. A card or tile opens the item page; the status menu changes status inline through the repository, and pull-to-refresh runs a pull now.
  7. A grid tile without a cover shows the work's title in its art area instead of a placeholder and keeps the title slot reserved below; a list tile without a cover omits the cover box and its gap. Rows hold at 412dp wide and 200% font scale.
- **Sync rules**: Rules 1, 2, 12, 13.
- **Layout & surface cues**: `48dp` scrollable pill `TabBar` (`24dp` `primary` pill, no divider), compact count + Sort menu + search glyph + Grid/List + display-options row, kind and `Completed` chips, clean-cover poster grid or tonal list tiles; covers share their key with the detail poster (AC-86).
- **Proving ACs**: AC-38, AC-47, AC-57, AC-65, AC-66, AC-73, AC-86, AC-89, AC-92, AC-94, AC-95 (the release dates feeding the AC-96 filter), AC-96.

### US-6: Silent remote auto-merge and exception-only Home triage

- **Trigger**: App-open or scheduled pull, the Sync pill's `Sync now`, or pull-to-refresh.
- **Flow**:
  1. Linked remote entries merge through rules 6–9 and fan out; a `REMOTE_PULL` `activity_log` row appends only when local progress or status advances (rule 13).
  2. Unlinked remote entries run through Rule 14's six guards. A unique match links and merges silently, a no-match entry founds its own item born confirmed from the entry, and neither appends an `activity_log` row.
  3. Ambiguous entries — two or more local candidates, one work twice in a batch, an entry for a work already tracked on that plugin, or an ignored entry — persist in the inbox and keep the Home triage banner up only while one is open.
  4. Tapping `Review` opens `TriageSheet`: each entry shows its cover, names, tracker, kind, status and pulled progress, with `Link to…` (a single target links in one tap; several unfold best-match first), `Add to Collection`, and `Ignore`. An ignored entry is remembered so later pulls neither offer nor link it.
  5. A pull reads each enabled, signed-in tracker's collection at most once per kind and shares that snapshot between the merge and Rule 14; a 429 stops that tracker for the whole run while the others finish, and no partial read marks links missing.
- **Sync rules**: Rules 6–9, 13, 14; AC-79, AC-80.
- **Layout & surface cues**: Conditional `surfaceContainerLow` tonal banner atop Home; `28dp` modal `TriageSheet` with cover thumbnails, compact names/state and text-button answers.
- **Proving ACs**: AC-15, AC-16, AC-17, AC-18, AC-67, AC-68, AC-69, AC-79, AC-80.

### US-7: Finished-works statistics (`Stats` tab)

- **Trigger**: Switch to the **Stats** tab.
- **Flow**:
  1. The hero card is headed `Finished` and shows works finished this year, this month and all time; a `COMPLETED` item's finish date is the earlier of `statusChangedAt` and `updatedAt` in the device's zone, and a future finish counts on today.
  2. `Finished by month` draws twelve stacked bars for the chosen year on one shared scale, two rows of six on narrow screens or one row when each month can be 48dp wide, labelled with the locale's short month names (one narrow letter when they do not fit). Each non-empty bar shows its total above it and its kind colors (`Anime #0072B2`, `Manga #D55E00`, `Book #009E73`), with a legend carrying each kind's count for the year. A year stepper moves between the first year with a finished work and the current year; the chart follows the current year until the owner picks one.
  3. Tapping a month marks it with a rounded `outline` border and shows its per-kind counts as text without moving anything; a second tap clears it. Each bar carries a month-and-counts content description. With nothing finished, the card says so instead of drawing the chart.
  4. `By year` lists one row per year newest first with the total and each kind's count; tapping a row chooses that year in the chart. A line under the chart reads `Imported works count on the date their tracker last changed them.`
  5. `In progress` breaks works down by kind using the same rule Home's desk counts (started and below a known total, AC-62/AC-88, through `Library.inProgress()`), with no unit total summed across kinds.
  6. `Recent log` lists activity newest first in the device's zone with a cover thumbnail (or initial placeholder), action summary, `Local` / `via <Plugin>` badge (`Remote pull` for a pull whose item is gone), and opens the item page on tap.
  7. The page re-reads the clock once a minute while open, so a date rollover recounts without a library change.
- **Sync rules**: Rule 13.
- **Layout & surface cues**: `primaryContainer` `28dp` hero with `displaySmall` w800 tabular numerals; `surfaceContainerLow` `16dp` cards for the month chart, year rows, In progress and Recent log; page holds at 412dp and 200% font scale in light and dark.
- **Proving ACs**: AC-57, AC-70, AC-71, AC-93.

### US-8: Trackers, sign-in and import (`Settings` → `Trackers`)

- **Trigger**: Settings tab → `Trackers`.
- **Flow**:
  1. The list shows every registered plugin from the registry in tracker order, each with its logo (Hardcover's initial on its own square, as it has no brand art); a signed-in row adds the account name (or `Signed in`) under the tracker name and a green check, while a signed-out row shows the tracker name alone. Rows draw from stored sign-ins first, then refresh accounts; a refused token turns its row signed out, while a slow or unreachable tracker keeps its row signed in.
  2. Tapping a signed-in row opens its sheet, which holds the `Enabled` and `Pin in Global Search` switches, `Import collection` (Bangumi and AniList only), and `Sign out`; a signed-out row carries neither switch. Disabling a plugin pauses its pull, drain and search while preserving its stored links.
  3. Bangumi and AniList sign in through the browser with OAuth (Bangumi authorization code to `hako://bangumi-auth`, AniList implicit to `hako://anilist-auth`) straight from the signed-out row; Hardcover's signed-out row opens its sheet, where browser OAuth 2.1 authorization code + PKCE to `hako://hardcover-auth` is the primary button and its token-paste path sits below. All three use the browser Auth Tab where available, with the Custom Tabs fallback and no token field for Bangumi/AniList. Signing out deletes local tokens and revokes Hardcover's grant best-effort.
  4. The first sign-in to Bangumi or AniList offers once: `Bring in your N titles from <tracker>?` (`Bring them in` / `Not now`). Accepting records the answer and opens the Import page for that tracker: it reads the collection into items linked to that tracker, shows `Imported N titles.`, and — only when the other tracker is signed in — lists the imported titles that have a counterpart suggestion on that other tracker (books and titles whose search finds none appear only in the count) — the best match ticked, the rest unticked — with `Select all` and `Select none`; `Confirm` is always shown and links only the ticked suggestions; with no suggestions it shows no suggestion rows or `Select all` / `Select none` (only the count and `Confirm`, plus any run message). Declining records the answer so the offer never returns. Bulk imports append zero activity rows.
  5. `Import collection` stays inside each signed-in tracker's sheet for Bangumi and AniList and opens the same Import page for that tracker's collection; nothing in Home or Collection offers import.
- **Sync rules**: Rules 1, 2, 10, 13; AC-36, AC-39, AC-40, AC-50, AC-51, AC-72, AC-83, AC-84.
- **Layout & surface cues**: Pushed screen with `HakoScreenScaffold` title/back; tracker rows with a 48dp logo or initial and, signed in, a green check; the signed-in sheet with the `Enabled` / `Pin in Global Search` switches, `Import collection` and `Sign out`; Hardcover's sheet with the browser sign-in button and paste field; the pushed Import page with its checkbox rows and `Select all` / `Select none` buttons.
- **Proving ACs**: AC-1, AC-2, AC-3, AC-4, AC-19, AC-20, AC-21, AC-36, AC-39, AC-40, AC-49, AC-50, AC-51, AC-72, AC-83, AC-84.

### US-9: Theme, sync schedule, backup and about (`Settings`)

- **Trigger**: Top-bar/rail **Settings** tab.
- **Flow**:
  1. The index is three groups — Display (`Appearance`), Sync (`Trackers`, `Sync`), App (`Backup`, `About`) — as three `TonalCard`s holding five rows between them (one on Display, two on Sync, two on App), each row with its glyph. Every row shows its title and current value (theme mode and color, `N of 3 signed in`, sync interval and network, automatic backup schedule or last failure, app version) and opens its section. The Collection section is gone; the opening Collection tab lives on `Appearance` under `Open Collection on`.
  2. `Appearance` offers at least six seeded M3 presets, `Dynamic (wallpaper)` on Android 12+ only, `Light` / `Dark` / `System` mode, and `Pure black` (keeps `surfaceContainerLow` at `neutral.tone(10)` so tonal cards stay distinct), plus the Collection opening tab. Changes apply without restart.
  3. `Sync` opens with `Sync now` (one pull and drain via WorkManager, showing `Syncing…` or `Waiting for a network` and not tappable until it ends), then the periodic pull interval (`Off`, `Every hour`, `Every 6 hours`, `Every 12 hours`, `Every 24 hours`; default `Every 6 hours`), `Wi-Fi only`, and `Sync on app open`. Rule 12 maps these to the WorkManager request; a pull request arriving while one stands is kept, never replaced.
  4. `Backup` creates one versioned `hako-backup` `version: 4` JSON file through the system document picker (items, links, outbox, inbox, activity log, merges, different pairs and settings — never a token, secret or account name), restores through the picker after stating the item count and the backup's date, and refuses a newer version while leaving the library unchanged. Automatic backup is `Off`, `Every day` or `Every week` into a chosen folder, keeping the newest 1, 3, 5 or 10 files, and shows the last failure reason on the row when one occurs.
  5. `About` shows the app version, license and a link to the source repository.
- **Sync rules**: Rule 12.
- **Layout & surface cues**: Grouped index with `titleSmall` `primary` headers 8dp above `16dp` `TonalCard`s, rows at least 48dp high holding at 412dp and 200% font scale; the wide two-pane Settings layout is not built; launch theme prevents a light flash on a dark cold start.
- **Proving ACs**: AC-35, AC-44, AC-45, AC-46, AC-47, AC-48, AC-52, AC-53, AC-54, AC-55, AC-56, AC-73, AC-75, AC-76, AC-81, AC-82, AC-92.

### US-10: Review lists for duplicates and looks-finished

- **Trigger**: Tap `Review` on Home's `N works are in hako twice` or `N works look finished` banner.
- **Flow**:
  1. **Duplicates**: Rule 15 pairs are listed with completed works last, each with both trackers' names and titles, the kept item's kind/status/progress, and a caution when only a sequel-capable mark differs or the totals differ. Safe pairs start ticked; cautioned pairs start unticked and state why. `Different` removes a pair from the list for good; the single `Merge N` button names how many ticked pairs it merges and merges only those. A merged item's Detail menu then offers `Split into two works`.
  2. **Looks finished**: `CURRENT` works that have reached a known total are listed with cover, title and progress, all ticked. The one button names how many it marks completed, and the screen states that doing so also updates the trackers. Confirming logs `COMPLETED` for the ticked works as one local log each; nothing changes without the button.
  3. Both lists omit the cover box and its space on rows with no cover, and both lists, merges, splits and different pairs survive a restart and a backup.
- **Sync rules**: Rules 1, 2, 5, 13, 15.
- **Layout & surface cues**: Pushed `HakoScreenScaffold` pages titled `Duplicates` / `Looks finished`; ticked rows with checkbox, optional 48dp cover, title and progress, explanatory line and one full-width action button.
- **Proving ACs**: AC-87, AC-88, AC-94.
