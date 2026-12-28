# Hako design, from Kazumi's source

What Kazumi's Flutter code actually does, what hako does today, and the Compose
Material 3 design hako implements next. Written for the owner's approval before
code changes; the slice list at the end is the build order, Explore first.
Citations name `vendor/kazumi/lib/...` and `refs/media-tracking-apps/mihon/...`
relative to the workstation root, and hako paths relative to this repository.
Every Kazumi and Mihon claim carries a `path:line`; the numbers are read from
that source. Owner-approved decisions this doc implements: five tabs
Home · Collection · Explore · Stats · Settings, Kazumi green `#4CAF50` tonal
spot, system font, Mihon tracker rows, native titles first.

## 0. Shared geometry

Kazumi's alignment grid, from `utils/constants.dart:6-11`: `cardSpace = 8`,
`safeSpace = 12`, `mdRadius = 10`, `imgRadius = 12`, player aspect `16/10`.
The grid the rest of this doc uses:

| Token | Value | Kazumi source |
| --- | --- | --- |
| Page gutter (compact) | 16dp | `pages/timeline/timeline_page.dart:151`, `pages/collect/collect_library_view.dart:171-172` |
| Page gutter (wide) | 24–32dp | `timeline_page.dart:151`, `collect_library_view.dart:171-172`, `pages/my/my_space_view.dart:35` |
| Grid cross gap | 8dp | `pages/popular/popular_page.dart:141` |
| Grid main gap (posters) | 6dp | `popular_page.dart:139` |
| List/grid gap (cards, calendar, search) | 12dp | `timeline_page.dart:410-411`, `collect_library_view.dart:373`, `search_widgets.dart:110-111` |
| Poster ratio | 0.65 | `bean/card/bangumi_card.dart:25`, `pages/collect/collect_library_card.dart:19` |
| Search cover ratio | 0.7 | `pages/search/search_widgets.dart:136` |
| Cover radius (default) | 12dp | `network_img_layer.dart:178-186` |
| Poster card radius | 16dp compact, 20dp wide | `collect_library_card.dart:183` |
| Tonal container radius | 16dp | `bean/widget/tonal_card.dart:3,18` |
| Hero/calendar card radius | 28dp | `bean/card/bangumi_timeline_card.dart:28`, `my_space_view.dart:20` |
| Related-work card radius | 14dp | `pages/info/info_tabview.dart:547-549` |
| Tracking stats bar radius | 12dp | `pages/info/tracking_sheet.dart:481-482` |
| Pill indicator radius / height | 24dp / 48dp | `collect_library_controls.dart:44,62` |
| Connected button group | 40dp high, 2dp gap, corners 8 (pressed 4), selected = full pill | `bean/widget/connected_button_group.dart:8-11,123-128` |
| Search bar | 64dp (search page), 48dp (inline) | `pages/search/search_page.dart:147`, `collect_library_view.dart:312-330` |
| App bar | 56dp default, 72dp on tab pages | `bean/appbar/sys_app_bar.dart:95`, `timeline_page.dart:181` |
| Content max width | 1280 (timeline), 1120 (my space), 1560 (collect) | `timeline_page.dart:153`, `my_space_view.dart:44`, `collect_library_view.dart:170` |
| Breakpoints | compact 600×480, medium 840×900 | `utils/constants.dart:68-70` |

hako adopts this table as-is; it is the answer to "the alignment is pretty
bad": one grid, cited above, that every screen obeys.

## 1. Navigation shell

**Kazumi does.** The shell is `ScaffoldMenu` (`pages/menu/menu.dart`).
Portrait draws a bottom `NavigationBar` with four destinations — 推荐 (home),
时间表 (timeline), 追番 (collection), 我的 (my) — icons `home`/`timeline`/
`favorite`/`settings`, selected filled and unselected outlined
(`menu.dart:142-166`). Landscape draws a `NavigationRail` on a
`surfaceContainer` background, `groupAlignment: 1`, with a zero-elevation
`FloatingActionButton` leading that pushes `/search/`, and
`labelType: NavigationRailLabelType.selected`
(`menu.dart:181-190`); the content beside the rail sits in a `primaryContainer`
container clipped to a 16dp top-start/bottom-start radius
(`menu.dart:128-135,172-174`). The choice is made by `OrientationBuilder`
(`menu.dart:110`), with the 600/840 width breakpoints available as
`LayoutBreakpoint` (`constants.dart:68-70`). Tapping the selected tab again is
a no-op — `_selectDestination` returns early
(`menu.dart:64-71`). System back pops the tab's own stack, then falls back to
tab 0, then requires a second press within 2s to exit
(`menu.dart:75-97`).

**hako today.** The shell is `ShellUi` (`shell/ShellUi.kt`): five stock
`NavigationBar` items below 600dp and a stock `NavigationRail` at 600dp and
above (`ShellUi.kt:81-99,105-141`), five destinations Home · Collection · Explore ·
Stats · Settings (`ShellScreen.kt:28-38`), the rail on `surfaceContainer` and
the content clipped to a 16dp start radius (`ShellUi.kt:112-137`), all five
tabs over one Circuit nav stack that always enters a tab at its root and
reselect popping back to it: a different tab lands on its root with its
pushed screens dropped and never restored, a second tap on the current tab
pops back to the root (the owner's decision of 2026-12-20;
`ShellPresenter.kt:63-92`). Divergence from Kazumi: the rail's destinations are
top-aligned with no leading action; tab roots share one flat
`SysAppBar` (`ShellUi.kt:100-103,148-184`), while Kazumi gives each tab page its own
72dp bar (`timeline_page.dart:181`, `pages/my/my_page.dart:50-53`); and the
rail shows at 600dp by width while Kazumi switches on orientation
(`menu.dart:110`). hako's width-based switch is the better Android behavior
and stays; the five tabs are the owner's decision and stay.

**hako will.** Keep the stock `NavigationBar`/`NavigationRail` pair and the
five destinations; nothing replaces them. Align the details to Kazumi: the
rail keeps its `surfaceContainer` background (`ShellUi.kt:114`, already true)
and gains `NavigationRailItem` labels on the selected item only
(`NavigationRailLabelType.selected` ↔ Compose's always/selected label
behavior via `NavigationRail`'s own item `label`); no leading FAB — Search
lives in Explore, so Kazumi's rail search FAB (`menu.dart:184-188`) maps to
the Explore tab itself. Each tab root renders the shell's 72dp-high flat top
bar (`SysAppBar` gets an explicit 72dp height on tab roots, Kazumi
`timeline_page.dart:181`), keeping the pushed screens' own 56dp bars.
Tab reselect pops to the tab's root (landed 2026-12-20,
`ShellPresenter.kt:80-92`); Kazumi's scroll-to-top is *not* adopted because Kazumi
does not do it (`menu.dart:66-67`). System back already behaves as Kazumi's:
pop, then root, then exit.

## 2. Page transitions and the shared-element cover

**Kazumi does.** `pageTransitionsTheme2024` gives Android, iOS and macOS the
`CupertinoPageTransitionsBuilder` — the horizontal push/pop slide with
interactive back — and desktop the `FadeUpwardsPageTransitionsBuilder`
(`constants.dart:28-38`); the settings navigator swaps desktop to
`FadeForwardsPageTransitionsBuilder` (`constants.dart:41-46`). Every poster
card and list tile wraps its cover in a `Hero` tagged by the Bangumi subject
id with `transitionOnUserGestures: true` and a shuttle builder that keeps the
image rendering through the flight
(`bean/card/bangumi_card.dart:27-34`, `network_img_layer.dart:41-77`,
`collect_library_card.dart:348-364`); the detail page carries the matching
Hero (`bean/card/bangumi_info_card.dart:140-159`). Covers fade in and out over
120ms (`network_img_layer.dart:124-129`).

**hako today.** The shell's motion is Material 3's own, which the owner
explicitly asked for on 2026-12-21 after the earlier full-width opaque slide
felt wrong on Settings ("plz follow best practice"); Compose ships no
`MaterialSharedAxis`, so each pattern is built from Compose's own enter/exit
transitions on Circuit's animated `NavDecorator`
(`shell/ShellTransitions.kt`, slice 10) with the values and choreography the
M3 spec (m3.material.io → Styles → Motion → Transitions) and its reference
implementations (`MaterialSharedAxis`, `MaterialFadeThrough`,
`FadeThroughProvider` in Material Components Android) ship. **Shared axis X**
carries every hierarchical push and pop (Settings → a section, Collection →
item detail, Search, any pushed screen): the arriving screen slides in from
+30dp while fading in, the leaving one slides to −30dp while fading out —
not a full-width slide — over 300ms with the emphasized pair (arriving on
`EasingEmphasizedDecelerate` 0.05/0.7/0.1/1, leaving on
`EasingEmphasizedAccelerate` 0.3/0/0.8/0.15), and the back reverses both
sides (`ShellTransitions.kt:100,208-232`). The alphas follow M3's
fade-through choreography (`FadeThroughProvider.FADE_THROUGH_THRESHOLD =
0.35`): the leaving screen is fully faded at 35% of the duration (105ms) and
the arriving one fades in over the remaining 65% (195ms), so the window the
2026-12-20 frame strip (`ux/p2/fr/nav-roundtrip.png`) caught as blank is now
filled by the arriving screen still sliding into place — the surfaces show
through each other mid-move by the pattern's own design. **Fade through**
carries bottom-nav tab switches, M3's guidance for top-level destinations:
the outgoing screen fades out over 90ms, the incoming fades in with a slight
scale 0.92 → 1 over the next 210ms, the scale decelerating into place and
the fades linear (`ShellTransitions.kt:101-103,238-247`). Android predictive
back on a pushed screen drives the shared-axis pop through Circuit's
`PredictiveBackEventHandler` and a `SeekableTransitionState`: the 30dp shift
and the fade follow the finger, a cancelled gesture settles back, a completed
one pops (`ShellTransitions.kt:173-179`), on the system opt-in
`android:enableOnBackInvokedCallback` (`AndroidManifest.xml:14`). The
moving screens draw in a fixed stack-depth z-order
(`ShellTransitions.kt:223-228`). Container transform (the cover shared
element below, §14 slice 5) is deliberately absent here: shared axis carries
no scale and no shared-element coupling, so the later `SharedTransitionLayout`
wraps this content without fighting the spec. `CoverImage` uses Coil's
`crossfade(true)` (`ui/CoverImage.kt`), and since AC-97 cards load Bangumi's
own card-sized address (`common` `/r/400/`, or `medium` `/r/800/` for cards
drawn wider than 400 px) through one pure address function and one shared
request builder, while each card's memory key follows the address it loads
(`"card:" + cardCoverUrl(url, width)` — one for Bangumi's 400 image and one for
its 800, one at every width for other addresses). The detail page keeps the
full stored address for its poster and backdrop, its full-image key never
shares a card key, and it reads memory once per opened work to point its
placeholder at whichever card bitmap is cached, wider first, so the
shared-element flight starts from the cached card image. One `HakoApplication`
image loader keeps a 500 MB disk cache at Coil's default
`cacheDir/coil3_disk_cache` for the cover library.

**hako will.** The cover becomes a shared element: a `SharedTransitionLayout`
wraps the shell's navigable content, every poster/list/home/search card's
cover calls `Modifier.sharedElement(rememberSharedContentState(key =
"cover:<tracker>:<remoteId>"), animatedVisibilityScope)` and the detail
header's poster carries the same key — the Compose analog of Kazumi's id-tagged
`Hero` pair (`bangumi_card.dart:27-34` ↔ `bangumi_info_card.dart:140-159`).
Cover fades keep Coil's 120ms crossfade, matching `network_img_layer.dart:124-129`.

## 3. Theme and typography

**Kazumi does.** `MaterialApp` with `useMaterial3: true`, light and dark
schemes both seeded from the chosen color with `colorSchemeSeed`, plus the
"year 2024" progress-indicator and slider appearances
(`app_widget.dart:134-155`). The seed default is Flutter `Colors.green`
`#4CAF50`, stored as `'default'` (`app_widget.dart:123-128`), and the picker
offers nine colors — green, teal, blue, indigo, `#6750A4`, pink, yellow,
orange, deep orange (`bean/settings/color_type.dart:1-12`). Dynamic color
comes from `DynamicColorBuilder` behind a toggle (`app_widget.dart:262-267`),
dark mode is system/light/dark (`app_widget.dart:117-121`); the settings page
holds the mode dropdown, the palette dialog, and dynamic-color, system-font
and OLED toggles (`theme_settings_page.dart:120-260`), the palette laid out
as nine `PaletteCard` swatches in an 8dp `Wrap`
(`theme_settings_page.dart:156-176`). OLED enhancement flattens the dark
theme's scaffold and surface to black with white
on-surface (`utils/theme.dart:3-13`). The default font is bundled MI Sans
(`constants.dart:13`); a *use system font* toggle falls back to the platform
font (`theme_settings_page.dart:209-231`).

**hako today.** The same structure in Compose: nine presets seeded green
`#4CAF50` first in Kazumi's picker order (`ui/theme/ThemePresets.kt:38-67`,
citing `lib/bean/settings/color_type.dart`), tonal-spot schemes pinned to the
2021 spec that Flutter's generator produces (`ThemePresets.kt:77-82`),
Dynamic on Android 12+, system/light/dark mode, and Pure black that empties
`background`/`surface`/`surfaceDim`/`surfaceContainerLowest` while keeping
`surfaceContainerLow` at tone 10 so tonal cards stay visible
(`ui/theme/Theme.kt:35-53`, `ThemePresets.kt:92-105`). The owner has decided:
system font, no bundled font — divergence from Kazumi's MI Sans default is
intentional.

**hako will.** No change to the scheme machinery; it already matches Kazumi's
derivation. Keep hako's Pure black as the stricter of the two OLED variants —
Kazumi blackens only scaffold/surface/onPrimary/onSecondary
(`utils/theme.dart:3-13`) and would dissolve the zero-elevation cards, while
hako preserves the container tier (AC-76). Typography stays the system font at
M3 defaults; the weights Kazumi hardcodes per surface (w500 card titles,
w600/w700 headers and stats) are named in each section below and carried as
`FontWeight` on stock text styles, not a custom typeface.

## 4. Cards

**Poster card (Kazumi).** `_CollectPosterCard` is raw `Material` in
`surfaceContainerLow`, radius 16 (cards narrower than 160dp) or 20,
`Clip.antiAlias`, the 0.65 cover flush to the top corners, then a footer: title
at 14px w600 height 1.35 (13px compact) clamped to two lines, one 12px detail
line in `onSurfaceVariant` (rating · status), and a 48dp `more_horiz` status
menu on the footer's end
(`collect_library_card.dart:182-199,226-247,409-417`). The card height is
computed text-scale-aware from `width / 0.65 + footerHeight`
(`collect_library_card.dart:48-62`). Grid: three columns in portrait; on wide
screens `floor((contentWidth + spacing) / (minWidth + spacing))` clamped 1–6
with minWidth 136 (172 on large text), spacing 8 below 600dp, else 12 (16
landscape), main gap 12 (`collect_library_view.dart:428-447`).

**hako today.** `CollectionUi.PosterCard` is a `TonalCard` (16dp radius,
`ui/components/TonalCard.kt:34-56`) with a 0.65 cover clipped to 16dp top
corners, a 10/8-padded footer, `titleSmall` semibold two-line title, a
kind·progress line and a status menu (`collection/CollectionUi.kt:279-320`) —
structurally Kazumi's card. Divergences: the grid is
`GridCells.Adaptive(108.dp)` with 8dp gaps and 12dp content padding
(`CollectionUi.kt:234-241`) instead of Kazumi's three-column portrait rule and
12dp main gap; the footer lacks Kazumi's rating/status single-line composition
(hako's kind·progress line plays that role — acceptable); and the card radius
never widens to 20dp.

**hako will.** Keep the poster card's structure; tune the numbers to Kazumi's:
three fixed columns in portrait (Kazumi `collect_library_view.dart:436-441`),
`GridCells.Adaptive(136.dp)` beyond portrait with 12dp main gap, and 20dp
radius on card widths ≥160dp. `TonalCard` remains the container (it is stock
`Card` with `surfaceContainerLow` and pinned 0dp elevation, the Compose
equivalent of Kazumi's raw `Material` + `tonal_card.dart:14-19`).

**List tile (Kazumi).** `TonalCard` (16dp, `surfaceContainerLow`) with
`LTRB(12,12,16,8)` padding, an 80×120 cover at radius 8, a 12dp gap, a
two-line `titleMedium` w700 height-1.35 title, an `onSurfaceVariant`
`bodySmall` metadata line, and a 40dp-high `FilledButton.tonal` status pill
(`collect_library_card.dart:255-266,389-407`).

**hako today.** Same 80×120 radius-8 cover and 12dp gap (`CollectionUi.kt:328-360`),
status drawn as a small `secondaryContainer` pill instead of Kazumi's
40dp filled-tonal button.

**hako will.** Swap the status pill for a 40dp-high filled-tonal status button
that opens the same status menu (Kazumi `collect_library_card.dart:389-407`) —
one control, same gesture, taller touch target.

**Timeline / desk card (Kazumi).** `BangumiTimelineCard`: `surfaceContainerLow`
card at radius 28 with 12dp padding, cover 88dp wide (80 compact) at radius
`28 − 12 = 16`, 16dp gap (12 compact), 16px w700 two-line title, 8dp gap, one
12px `onSurfaceVariant` metadata line, and a footer row holding a stadium
`secondaryContainer` rating pill (star 16 + score w700) and a `primary`
bookmark icon for watched titles (`bangumi_timeline_card.dart:27-49,75-90,170-177,115-124,210-250`).
Grid: 1–3 columns from a 340dp (440 on large text) minimum card width inside a
1280dp content clamp, 12dp gaps (`timeline_page.dart:148-157,410-413`).

**hako today.** `HomeUi.DeskCard` is a 16dp `TonalCard` row
(`home/HomeUi.kt:191-266`) with a cover, two-line `titleMedium` bold title,
unit/plugin subtitle, progress bar and 20dp-radius action pills
(`HomeUi.kt:267`).

**hako will.** Adopt the timeline card's geometry for Home's desk rows: 28dp
card radius, 88dp cover at 16dp radius, 12dp card padding, title at
`titleMedium` w700, metadata `bodySmall` `onSurfaceVariant`, action pills kept
at 40dp with the 20dp radius they have. The 12dp row gap Kazumi uses
(`timeline_page.dart:410`) matches hako's existing 12dp spacing
(`HomeUi.kt:170`).

**Info card (Kazumi).** `BangumiInfoCardV` is a 300dp-high, 950dp-max-width
header block: `headlineSmall` two-line title, 16dp gap, the 0.65 Hero cover,
16dp gap, then a metadata column — air date at 20px bold `primary`, vote
count, score 16px bold `primary` beside five 20px stars, rank 20px bold
`primary`, and a 120×40 collect button; a fl-chart vote histogram joins on
widths ≥600dp (`bean/card/bangumi_info_card.dart:123-124,132-134,141-161,170-246,277-280`).

**hako today.** `ItemUi.Header` is a 260dp-min hero with the blurred cover
behind and a 120dp-wide 0.65 poster beside `headlineSmall` titles, kind/status
chips and per-language titles (`item/ItemUi.kt:279-340,712-718`).

**hako will.** Keep hako's hero arrangement (it is the Kazumi hero translated
to a tracking app: local status replaces Kazumi's rank/air-date column) and
adopt its fixed rhythm: title `headlineSmall` two lines max, 16dp gaps between
poster, title and chips, poster 0.65 at `shapes.medium` (12dp — already the
case). The per-item tracker summary moves from `ElevatedCard`
(`ItemUi.kt:458-460`) — the one shadow-bearing card left in the app — to the
Mihon stats box described in §9.

**No cover (AC-94).** When a work's `coverUrl` is null or blank, Home's desk
card, Collection's list tile, *Looks finished*, and Duplicates drop the cover
box and its gap: the row is only as tall as its text and the text starts at the
row's own padding, keeping the title, status, progress bar and label, sync dot,
*Airs today*, menu and tick, with touch targets at least 48dp. A cover still
loading or failed keeps the placeholder so a scrolling list never changes a
row's height. Collection's poster grid keeps the tile: a coverless tile shows
the work's title in its art area in place of the placeholder icon, does not
repeat it in the footer, keeps progress and the status menu, and reserves the
two-line title slot so tiles in one row stay one height. The rows hold at
412dp wide and 200% font scale; screenshot fixtures use local `file://` cover
addresses with one uncovered work per screen so both forms show without
network.

## 5. Explore

The owner found Explore empty; v0.3 parked Global Search there
(`ShellScreen.kt:36`). This section is what fills it.

### 5.1 Bangumi trending

**Kazumi does.** The popular page is a `CustomScrollView`: a pinned, stretching
`SliverAppBar` with `expandedHeight: 120`, elevation 0, on `surface`
(`popular_page.dart:160-166`), whose title is the collapsing tag selector —
`headlineMedium` text that lerps 28→20px and w700→w500 as it collapses
(`popular_page.dart:180-186`) and opens a menu of 热门番组 plus the 15
`defaultAnimeTags` (`popular_page.dart:198-201`, `constants.dart:206-222`).
The grid is 3 columns, 5 above 600dp, 6 above 840
(`popular_page.dart:127-132`), 8dp cross / 6dp main gaps, each cell's height
`width / columns / 0.65 + textScale × 32`
(`popular_page.dart:139-144`). Infinite scroll loads the next batch within
200px of the end (`popular_page.dart:53-56`) behind a 300ms-fading
`LinearProgressIndicator(minHeight: 4)` (`popular_page.dart:74-82`); a FAB
scrolls back to top over 350ms (`popular_page.dart:118-121`). Fetch errors
render a retry widget in a 400dp slot (`popular_page.dart:88-102`). Data: GET
`https://next.bgm.tv/p1/trending/subjects?type=2&limit=24&offset=n`, reading
`data[].subject`
(`request/apis/bangumi_api.dart:169-190`,
`request/config/api_endpoints.dart:83,91`); a tag selection switches to
POST `https://api.bgm.tv/v0/search/subjects?limit=100&offset=0` with a
`{keyword: '', sort: 'rank', filter: {type: [2], tag: [...], rank, nsfw: false}}`
body (`bangumi_api.dart:100-167`).

**hako today.** Explore renders `SearchScreen` only (`ShellScreen.kt:36`);
the trending endpoint is unread and hako's Bangumi client has no trending
operation (`trackers/`).

**hako will.** Explore becomes a screen with three stacked sections — the weekly calendar
(§5.2) above Bangumi trending (the lead's slice-3 call: the trending grid loads more forever, so
anything beneath it is unreachable), then AniList trending (§5.3) — and keeps search reachable
from the top bar's search glyph. Trending: a
`LazyVerticalGrid` inside the scroll with Kazumi's 3/5/6 columns at
600/840dp window width, 8/6dp gaps, 0.65 poster cards (§4's poster card with
`bangumi_card.dart`'s footer: w500 two-line title). The tag selector is
Kazumi's app-bar dropdown rendered as a 48dp tonal outlined menu button beside
the section header (Compose `ExposedDropdownMenu` or `DropdownMenu` anchored
to a `TextButton` — Kazumi's `KazumiMenuButton`), listing the same 15 tags
plus *Popular*. New read-only operations in `:trackers`:
`BangumiClient.trending(limit, offset)` against
`next.bgm.tv/p1/trending/subjects` and `BangumiClient.tagged(tag, limit,
offset)` against `/v0/search/subjects`, each with MockEngine tests per the
project's client rules; unauthenticated, like the existing public search
(v0.3 slice 3's precedent). Load-more at 200px from the end drives a
4dp-high `LinearProgressIndicator` under the section header.

### 5.2 Weekly calendar

**Kazumi does.** The timeline page opens a 7-tab controller on today's weekday
(`timeline_page.dart:137-139`) under a 72dp app bar
(`timeline_page.dart:181`). The week selector is a `surfaceContainerLow`
container at radius 28 with 4dp padding holding a `TabBar`: divider height 0,
tab-filling `primary` indicator at radius 24 with the elastic indicator
animation, selected label `onPrimary` w700 `labelLarge`, unselected
`onSurfaceVariant`; each tab reads 今天/周X above the day's airing count
(`timeline_week_selector.dart:28-66,16-17`), 48–112dp per tab, scrollable
when seven do not fit (`timeline_week_selector.dart:25-26`). Days are grids
under §4's timeline card rules; empty days show a GeneralEmptyState with a
clear-filter action (`timeline_page.dart:383-402`). A season picker — app-bar
button in narrow portrait, headline header otherwise — opens an adaptive
bottom sheet at maxHeightFactor .86 listing 20 years × four 48dp season
buttons, the selected one on `secondaryContainer`
(`timeline_page.dart:56-99,295-330`). Data: GET
`https://next.bgm.tv/p1/calendar`, seven day keys `1..7`, each entry's
`subject` (`bangumi_api.dart:14-36`); season switching falls back to the
`/v0/search/subjects` air-date filter (`bangumi_api.dart:38-53`).

**hako will.** One calendar section on Explore: the day selector is a stock
`PrimaryScrollableTabRow`-style `TabRow` (Compose) with a custom full-pill
`primary` indicator — the same pill-indicator component §7 introduces for
Collection — inside a 28dp-radius `surfaceContainerLow` box with 4dp padding,
defaulting to today. Each day is a 12dp-gap grid of timeline-card rows
(§4's timeline card). The Bangumi calendar operation lands in `:trackers`
(`next.bgm.tv/p1/calendar`, MockEngine-tested), mapped into hako's existing
display model; hako shows only the current week (Kazumi's season sheet is
*not* adopted for v0.4 — the owner's calendar interest is "what airs today",
and the season archive is a documented non-goal until asked for).
*(AC-91, #98: the owner asked for year and season narrowing, so the Explore
period menu now picks a year or one of its seasons on both sources. It is a
48dp-period button beside the tag menu reading *Any time*, `2026` or
`Fall 2026`, opening a `DropdownMenu` of years newest first from next year back
to 1990 and, for a chosen year, *All year* plus *Winter*, *Spring*, *Summer* and
*Fall* — not Kazumi's 20-year sheet. Bangumi narrows `/v0/search/subjects`
with the documented `filter.air_date` comparison strings (`>=`, `<`), sorted by
`heat` with no `rank` key because new shows are unranked, with the `tag`
filter only when a tag is chosen; AniList narrows with
`media(type: ANIME, season:, seasonYear:)` or `seasonYear` alone, both sorted
`POPULARITY_DESC`. Both sources
use Winter January–March, Spring April–June, Summer July–September and Fall
October–December — AniList's `MediaSeason` documentation lists the same
starting months, not a December Winter — and the section title names the
chosen period.)*
*(Slice 3 as landed: the section sits above the trending grid — the grid loads
more forever, so anything beneath it is unreachable — and the selected day
renders as one horizontal row of the same 0.65 poster cards at a fixed ~120dp
width, not a grid of timeline cards.)*
*(Owner phone review 2026-12-20, as landed: the `ScrollableTabRow` centred the
selected day and slid its neighbours under the rounded container's edge — a
half-cut day read "hu" — so the selector is one snapped `LazyRow` of day
pills instead, each day a seventh of the row's width (one per day, all seven
on screen) with 4dp inner padding and a `rememberSnapFlingBehavior` rest: a
cut can only ever land in padding, never a glyph. The selected day — *Today*
— is scrolled into view on first layout and on every selection change; the
pill still rides the selected day's
own background, and a day keeps `Role.Tab` selection semantics.)*

### 5.3 AniList trending

**Kazumi does (no AniList trending).** Kazumi tracks AniList bindings but has
no AniList discovery surface (`pages/info/anilist_search_page.dart` is search
only). There is nothing to copy here; this is hako's own extension.

**hako will.** A second trending section beneath Bangumi's, from AniList's
GraphQL `Page(media(type: ANIME), sort: TRENDING_DESC)` — hako's AniList
client already speaks the schema for search (`trackers/`), so this is one new
read-only query operation with MockEngine tests. Rendered as the same poster
grid with a small source chip per card (Bangumi/AniList), so a tap can route
to the right tracker's detail/add flow. Order: Bangumi first (the owner's
primary tracker), AniList second, search on top.
*(Slice 4 as landed: a second section beneath the trending grid is unreachable — the grid
loads more forever, the lead's slice-3 reasoning again — so AniList trending is a second
*source* of the same grid instead: a stock M3 `SingleChoiceSegmentedButtonRow` of Bangumi |
AniList under the section title, Bangumi's keeping the tag menu, AniList's hiding it and
titling the section "Trending on AniList"; switching source restarts paging, and a tap routes
to the row's own tracker's flow. The per-card source chip goes with the second section it
served.)*
*(Owner phone review 2026-12-20, as landed: the switch's stock `icon` slot is
emptied — `icon = {}` — because M3's default draws a ✓ in the selected segment
and shoves its label off-centre; selection reads only from the container
colour. The kind chips (FilterChip, material3 1.5) draw no selection mark by
default, and hako's other selected surfaces — the connected button group, the
pill tabs — already read from the container alone.)*

### 5.4 Search

**Kazumi does.** The search page's `SearchBar` is 64dp high, elevation 0, on
`surfaceContainerHigh`, with a leading search icon and clear/image-search
trailing icons (`search_page.dart:144-153`); the header sits 24dp from the top
pre-search, 8dp after, 16dp below (`search_page.dart:155-159`) and pins above
results once a query is submitted (`search_page.dart:383-400`). Pre-search
shows a filter entry row (radius 20 `ListTile`) and up to 10 recent queries
with a manage mode (`search_page.dart:180-233`). Results run under a
`titleMedium` w600 header with a sort menu and a `tune` `IconButton` whose
6dp `Badge` dot marks active filters, plus a `bodySmall` count line
(`search_page.dart:260-285`); the grid is `max(2, width/180)` columns, 12dp
cross / 20dp main gaps (`search_widgets.dart:104-114`), of transparent
borderless cards: 0.7 cover at radius 16, 10dp gap, two-line `titleSmall` w600
title, 4dp gap, star-14 score + year line (`search_widgets.dart:136-170`).
Load-more triggers within 360px of the end (`search_page.dart:88-92`), the
footer alternating a 32dp loading spinner, a *load more* button and an end
note (`search_page.dart:302-325`, spinner `search_widgets.dart:203-220`).

**hako today.** The search field is the stock M3
`SearchBarDefaults.InputField` on a plain `Surface` pill (the state-based
`SearchBar` blocks the soft keyboard), the standard
`surfaceContainerHigh` pill with a leading search glyph and a trailing clear
(`search/SearchUi.kt`) — sitting inside the status-bar insets, which the
screen pads itself (`statusBarsPadding()`): the shell's bar steps aside while
this screen is pushed, so nothing crosses the clock. The typed query lives in
a `TextFieldState` that echoes every edit to the presenter as `ChangeQuery`
and is written back when a query is set outside the field (a recents tap).
Results, recents, the failures and *Create local item* exist
(`SearchUi.kt:88-97,150-193`) and the bar already pins.
*(Owner phone review 2026-12-20, as landed: this replaces the hand-built
32dp-radius `Surface` around an `OutlinedTextField` whose focused border ran
under the status bar and crossed the clock — the last hand-built text-entry
surface.)*

**hako will.** Keep the recents and the pinned behavior; adopt Kazumi's 0.7
borderless result card and `max(2, width/180)` columns with 12/20dp gaps for
the results grid (today's grid numbers come from the add flow, not this
spec). The result count line moves under the bar as `bodySmall`
`onSurfaceVariant`.

**hako will — search as you type.** Results appear while the owner types,
without waiting for the IME search key. Every edit to the query — and a kind
change — restarts a 400 ms quiet window over one `snapshotFlow` on the query
and the kind (`debounce`'s shape by hand: `collectLatest` + `delay`, so the
blank case clears *now* rather than after the wait), and the settled query
asks the pinned plugins once; a keystroke stream asks nothing until it rests.
The **minimum-query rule**: blank or whitespace clears the results and asks
nothing; two characters are needed, one when the text carries CJK (Han,
Hiragana, Katakana or Hangul — one such character already carries a word);
below the minimum no request is made and no *No results* is shown, because
AniList rate-limits and a half-typed word is not a question. The IME search
action searches at once, with no wait, and never repeats the query already in
flight or done. Recent queries record only on the IME submit or on a result's
tap — a stream of typing fills nothing. The trailing clear empties the query
and the results and keeps the focus in the field. Old results stay on screen
until the new search's first answer replaces them, and *No results* shows
only after a completed search for the current query.

## 6. Item detail

**Kazumi does.** The info page is a `NestedScrollView` over a
`SliverAppBar.medium` (`info_page.dart:337`) whose `expandedHeight` is
`308 + tab bar + toolbar` (`info_page.dart:379-385`), scrolledUnderElevation 0,
title collapsing to the subject name, back arrow, collect action appearing
when scrolled, and an actions menu (`info_page.dart:337-410`). The flexible
space holds the info card (§4) over a blurred cover backdrop: the image
rastered at half size, blurred at sigma 15, modulated with 40% white, and
feathered 48dp into the scaffold background at the bottom
(`info_page.dart:479-483,555-568`). Below, a scrollable centered `TabBar`
with no divider switches five lazy-loaded tabs — overview, comments,
characters, relations, staff — each tab fetching on first visit
(`info_page.dart:424-429,205-218`), with a skeleton minimum loading time of
600ms (`info_page.dart:54-55,318-327`). Related works are 108dp-high cards:
`surfaceContainerLow`, radius 14, 8dp padding, a 92dp-tall 0.65 cover up to
42% of the card width, a two-line `titleSmall` w600 title and the relation
label in `primary`
(`info_tabview.dart:528-531,543-549,556-570,590-603`). 开始观看 is a
`FloatingActionButton.extended` opening a source sheet at maxHeightFactor
0.88 (`info_page.dart:576-582,306-315`).

**hako today.** `ItemScreen` draws its own hero — blur 24dp, a
transparent→surface gradient (0.45 at 55%, 0.8 at full) — with the 120dp
poster, `headlineSmall` title, per-language titles and kind/status chips
(`ItemUi.kt:279-340`); trackers render as `ElevatedCard`s (`ItemUi.kt:458-460`);
related works are `RelatedWorks.kt` rows opened from Bangumi relations; no
tabs; no skeleton; no collapsing bar.

**hako will.** *(This Kazumi-tab plan is superseded — see the owner's decision below.)* One
column, Kazumi's rhythm: a `LargeTopAppBar`-style pinned
header is *not* adopted (hako's hero carries the poster the shared element
flies to); instead the existing hero gains Kazumi's exact treatment — blur
reduced from 24dp toward Kazumi's effective strength (sigma 15 at half
raster ≈ a soft 8–12dp full-res blur; hako will rasterize at 0.5 and blur 15dp
on the half-size draw, matching `info_page.dart:479-535`), the 40% white
modulate in light mode, and the 48dp bottom feather into `surface`
(hako's gradient stops 0.45/0.8 already approximate
`info_page.dart:557-568` and stay). Below the hero: title, native-first
titles, kind/status chips (owner: native titles first), the 40dp tracking
summary button, then a `PrimaryTabRow` — Overview (status, progress,
correction and the activity slice) and Related — no-divider, scrollable,
centered when they
fit (`info_page.dart:424-429`). Related cards adopt the 108dp/14dp/radius-14
geometry above. The tracker section becomes the Mihon stats box of §9,
replacing the `ElevatedCard`s. Progress correction keeps Rule 4's dialog; a
skeleton (minimum 600ms, Kazumi's anti-flicker floor
`info_page.dart:54-55`) covers the first hydrating frame.

**Owner decision, 2026-12-20** ("the detail page was shit, I'd prefer mihon
fashion"): the page is rebuilt after Mihon's manga screen instead of the
Kazumi-tab plan above — `MangaInfoBox`'s header (the cover blurred full-bleed
at Mihon's alpha 0.2 under a gradient into `background`, a `100dp` 2:3 rounded
cover beside the `titleLarge` title, the other names in `bodyMedium`, and
16dp-icon info rows carrying kind · progress and the subject's air date ·
platform and Bangumi rating), `MangaActionRow`'s equal-width icon-over-label
buttons (Status opening the status menu, Tracking — "N trackers", primary at
≥ 1 link — opening the `TrackingSheet`, Bangumi opening the subject page in
the browser when linked), `ExpandableMangaDescription`'s three-line collapse
under a gradient and chevron with the tags as `bodySmall` chips (row collapsed,
flow expanded), Mihon's chapter list as the anime's episode list — one "N
episodes" header, one row per episode, checked and dimmed once progress
passed, a tap setting progress exactly (downward through rule 4's correction),
manga and books keeping the compact progress control instead — and related
works and activity under Mihon's section headers. The tracker cards leave the
page: their state lives in the `TrackingSheet` behind the Tracking button. The
subject facts come from a read-only `BangumiTracker.subject`
(docs/spec.md), asked once per visit through the item's Bangumi link and kept
in a session cache; a failed read or no Bangumi link hides the description
whole. *(Since AC-90 an item without a Bangumi link reads its Hardcover link's
book instead, and the rating row names that source.)* The toolbar fades its title in once the header scrolled away (Mihon's
`MangaToolbar`). No loading flashes: a section renders nothing until its first
data, never placeholder text, and Settings → Trackers renders nothing before
its first load for the same reason. The same page also draws a work the
collection does not track yet (owner request, same day: "why not display a
detail page for the work? then add to tracking features"): a tap in Explore
or Global Search opens `WorkScreen` carrying the row's pick whole, whose one
primary *Add to tracking* opens the pre-filled add sheet the tap used to open
directly; a work the collection links opens its item's page, and status and
the episode ticks do not apply until it is added.

## 7. Collection

**Kazumi does.** The collect page titles itself in a 72dp app bar
(`collect_page.dart:97-108`). The library header is two rows
(`collect_library_view.dart:229-273`): the status `TabBar` — scrollable,
start-aligned, divider 0, a `primary` pill indicator at radius 24 with elastic
animation, 48dp tabs with 16dp horizontal padding and a 64dp minimum, labels
`titleSmall` w500 that turn w700 when selected, selected text `onPrimary` on
the pill, unselected `onSurfaceVariant`
(`collect_library_controls.dart:22-77`) — then a controls row: an inline
48dp `SearchBar` (elevation 0, `surfaceContainerLow`, 16dp horizontal
padding, `collect_library_view.dart:312-330`), a sort menu
(recently-changed/title/rating/air-date, `collect_library_query.dart:5-10`),
and the M3 Expressive `ConnectedButtonGroup` grid/list switch
(`collect_library_controls.dart:79-100`), 12dp between the rows
(`collect_library_view.dart:229-273`). Counts ride
each tab's semantics and a `labelLarge` `onSurfaceVariant` count label
(`collect_library_view.dart:300-310`). Search narrows by every whitespace term
across cn/romaji/alias names (`collect_library_query.dart:17-33`); expanding
search resets scroll (`collect_library_view.dart:123-137`).

**hako today.** `CollectionUi` has the pill `TabBar` hand-built from `Box`es —
48dp, 24dp radius, selected `primary`/`onPrimary` bold, unselected drawn as
`surfaceContainerLow` pills
(`ui/components/TabBar.kt:29-76`) — and the count inside the label
(`TabBar.kt:22`); the filter row is count + sort + inline search +
`ConnectedButtonGroup` (`CollectionUi.kt:130-227`), the toggle hand-built at
40dp/2dp gap/20-8dp corners on `surfaceContainer`/`secondaryContainer`
(`ui/components/ConnectedButtonGroup.kt:28-70`), and pull-to-refresh is stock
`PullToRefreshBox` (`CollectionUi.kt:106`).

**hako will.** Two component replacements, both toward stock M3:

- The status pills become a stock `PrimaryScrollableTabRow`/`TabRow` with a
  custom full-pill `primary` indicator (Compose `TabRow(indicator = ...)`) in
  a plain row — Kazumi draws unselected tabs *bare*, no `surfaceContainerLow`
  background (`collect_library_controls.dart:44-56`), so the hand-built
  unselected pill background goes away; selected label w700 `onPrimary`,
  unselected `onSurfaceVariant`, 48dp tabs. `TabBar.kt`'s `PillTab`/count
  contract stays (semantics + counts), only the drawing changes. The same
  component serves Explore's section tabs.
- The grid/list toggle becomes the stock M3 Expressive
  `ConnectedButtonGroup` (Compose material3 1.5, BOM 2026.09), which ships
  the exact tokens Kazumi's Flutter widget replicates — 40dp height, 2dp gap,
  8dp inner corners collapsing to a full pill when selected, pressed-corner
  4dp (`bean/widget/connected_button_group.dart:8-11,123-128`) — deleting
  `ConnectedButtonGroup.kt`'s hand-built surfaces.

Grid columns and poster geometry per §4. Everything else (All + five status
tabs with live counts, kind chips, sort, query matching all title languages,
persisted view mode) is already the owner-approved contract and stays.

## 8. Stats

**Kazumi does.** The my page is a 72dp app bar over `MySpaceView`
(`my_page.dart:46-67`). The stats panel is `primaryContainer` at radius 28
(compact; `surfaceContainerHigh` at 48 on wide) with 24/16dp padding, a
compact header row (sunny-shape badge + `titleSmall` w700), and the two
counts — `displaySmall` w800 with tabular figures above `labelMedium` labels,
divided by a 32dp `onPrimaryContainer`-at-16% vertical rule
(`my_space_view.dart:245-247,318-345,295-305`). Every tile is an expressive
action: press scales to .97 over 150ms and springs back over 300ms while the
radius collapses to 16 (`my_space_view.dart:666-690`); tool tiles sit on
`secondaryContainer`/`tertiaryContainer`/`surfaceContainer`
(`my_space_view.dart:84-115`), and the preferences strip is a connected
button group of 24/8dp-radius container buttons
(`my_space_view.dart:499-595`). Compact layout stacks the panel, the tool
pairs, then grouped settings tiles (`my_space_view.dart:137-204`).

**hako today.** `StatsUi.Hero` is already `primaryContainer` at 28dp with
`displaySmall` ExtraBold tabular numerals and weight-based cells
(`stats/StatsUi.kt:86-146`) — the Kazumi panel, minus its divider color,
badge and press motion. Sections are 16dp `TonalCard`s
(`StatsUi.kt:149,242,277`).

**hako will.** Keep the hero's shape, now counting works finished this year (the
primary number), this month and all time; a `COMPLETED` item finishes on the
earlier of `statusChangedAt` and `updatedAt`, computed in `:core` on the
device's zone; a finish dated after today counts on today, so no future month
or year appears. Finished by month is a stacked bar chart of the chosen year —
twelve bars in two rows of six on narrow screens or one row of twelve where
each month can be 48dp wide, on one shared height scale, each month's touch
area at least 48dp by 48dp and neighbours touching but never overlapping — one
fixed color per kind independent of the theme (Anime `#0072B2`, Manga
`#D55E00`, Book `#009E73`, each at least 3:1 against the card in every preset
and mode), a legend giving each kind's count for the year, and a year control
stepping between the first year with a finished work and the current one,
following the current year until the owner picks one and then keeping the
picked year; the page re-reads the clock and zone once a minute while open and
recomputes totals only when the library, date or zone changed; a future month
is an empty bar, not a missing one. Tapping a month marks it with a rounded
`outline` border of at least 1.5dp in a theme color that keeps at least 3:1
against the card in every preset and mode — no fill behind the bars, clear of
each bar and its total, corners included, and moving nothing when toggled — shows its per-kind
counts as text and clears on a second tap, and each bar carries a content
description naming its month and counts; the Recent log's times
render in the device zone. By year lists one row per year, newest first, with the
total and each kind's count; tapping a row chooses that year in the chart. One
line under the chart reads *Imported works count on the date their tracker
last changed them.* With nothing finished the page says so in one sentence in
place of the chart. In progress keeps its per-kind counts without a unit total
across kinds, and the Recent log stays last. Section cards stay 16dp
`TonalCard`; the 14-day bars, 12-week heatmap and unit totals are removed with
the code and tests only they used. The page holds at 412dp wide and 200% font
scale in light and dark.

## 9. Trackers (Mihon)

**Mihon does.** The per-item tracking sheet lists one row per tracker inside a
16dp-padded, 24dp-spaced column
(`presentation/track/TrackInfoDialogHome.kt:85-98`). A bound row: the tracker
logo at 48dp clipped to `shapes.medium` (12dp), tap opens the tracker's site
and long-press copies the link (`components/TrackLogoIcon.kt:17-34`); a
48dp-high title block that tap-rebinds (search again) and long-press copies
the title; a `VerticalDivider`; and an overflow menu — open in browser, copy
link, remove (`TrackInfoDialogHome.kt:186-217,326-374`). Under it, the stats
box: 12dp top gap, `surfaceContainerHighest`, 8dp padding, inner 6dp clip,
cells equal-weight and 12dp-padded — status | chapters | score, each
`bodyMedium`, centered, placeholders at 50% alpha
(`TrackInfoDialogHome.kt:219-232,240-262,278-301`). An unbound row is logo +
*Add tracking* `TextButton` (`TrackInfoDialogHome.kt:304-322`). The settings
row (`more/settings/widget/TrackingPreferenceWidget.kt:35-115`): logo, tracker
name at `titleLarge` medium, signed-in username at `bodyMedium` beneath,
then a refresh icon button (24dp spinner while refreshing) and a green check
`0xFF4CAF50` when logged in.

**hako today.** `TrackingSheet` is a 28dp-corner sheet
(`tracking/TrackingSheet.kt:170`) with per-plugin rows and a 2-cell
`surfaceContainerHighest` bar at radius 12 (`TrackingSheet.kt:302`); the
detail page's tracker summary is an `ElevatedCard` (`ItemUi.kt:458-460`);
Settings → Trackers rows exist with enable/pin toggles (owner-approved spec).

**hako will.** Adopt Mihon's row as the tracking-row contract, replacing
hako's ad-hoc compositions:

- `TrackingSheet` rows: 48dp logo (`TrackerLogo`, clipped 12dp), 48dp title
  block (tap = re-match, already implemented), divider, overflow menu
  (open URL, copy link, episode offset, unlink); the stats bar becomes
  Mihon's geometry — 12dp above, `surfaceContainerHighest`, 8dp outer + 6dp
  inner clip, equal-weight 12dp-padded cells, bodyMedium centered, missing
  values at 50% alpha — with hako's two cells [status | progress/total]
  (score stays out of scope per intent).
- The detail summary card drops `ElevatedCard` for the same
  `surfaceContainerHighest` box (zero-elevation rule restored app-wide).
- Settings → Trackers rows keep hako's Enable/Pin toggles and add Mihon's
  signed-in affordances: account name at `bodyMedium` under the tracker name,
  a refresh action, and the `0xFF4CAF50` check when signed in
  (`TrackingPreferenceWidget.kt:92-116`) — the same green as the theme seed,
  already hako's default.

## 10. Settings

**Kazumi does.** Settings is grouped: four groups (播放, 资源, 应用, 其他) of
icon + title + description tiles rendered as `ContentSection` groups — a
`titleSmall` `primary` w600 header 8dp above a 16dp `TonalCard` holding the
tiles (`settings_page.dart:32-116`, `bean/widget/content_section.dart:41-79`).
Above 600dp it becomes a two-pane layout: a 280dp rail of 56dp-high,
28dp-radius destinations — selected on `secondaryContainer`, 24dp icon,
`labelLarge` — beside the section's pane
(`settings_page.dart:241-262,356-410`); the pane's pushes use the fade-forwards
transition on desktop (`constants.dart:41-46`). Theme settings: mode dropdown,
palette dialog of nine `PaletteCard` swatches in an 8dp `Wrap`, dynamic-color
and system-font and OLED toggles (`theme_settings_page.dart:120-260`).

**hako today.** `SettingsScreen` is a short grouped page of three groups —
Display (Appearance), Sync (Trackers, then Sync) and App (Backup, About) — each
a `titleSmall` `primary` w600 header 8dp above one 16dp `TonalCard` of rows,
with every row showing the current value in place of a fixed description and
opening its own screen (`settings/SettingsScreen.kt`, `settings/SettingsUi.kt`).
The Collection section is gone (AC-92): View, grid size, sort and progress
badges live on Collection, and the tab Collection opens on sits on Appearance
under *Open Collection on*.

**hako will.** The two-pane layout from Kazumi — a 280dp rail of 56dp-high,
28dp-radius destinations selected on `secondaryContainer` beside the section's
pane at ≥600dp (`settings_page.dart:241-262,356-410`) — is **not built**.
The grouped index is the whole Settings surface at every width.

## 11. Sync indicator

**hako today.** The shell's top bar draws the Sync pill at every tab root
while at least one tracker is signed in (`ShellUi.kt:148-184`), colored by
overall state (`ShellScreen.kt:44-81` `SyncPill`): *Failed* only for a
failure that needs the owner — a signed-out 401 or a rejected write (spec
rule 10); *Retrying* — neutral, not the error red — while every failure is
transient (rate-limited, network) with a due retry; *Pending* while writes
are owed and none has failed; *Synced* otherwise. Tapping it opens a small
bottom sheet listing each signed-in tracker's state in one line ("AniList —
rate-limited, retrying in 30 s") with a *Sync now* action that runs the pull
and drain the pill's tap used to run (`shell/SyncStatusSheet.kt:52-110`). The
pill hides while nothing is signed in — a signed-out app shows just the tab
title, like Kazumi's quiet bars, and pull-to-refresh and Settings → Sync
remain the ways to sync before signing in anywhere — and sits with a proper
end gap inside the bar's actions (`ShellUi.kt:162-177`), which the phone's
1272px-wide bar clipped before: the owner's decisions of 2026-12-20, landed
after the phone read Failed on an AniList write that was only rate-limited.

**hako will.** Nothing further for the pill itself — the rules above are the
landed contract; what remains of slice 9 is Settings → Trackers' rows (§9).

## 12. Empty, loading and error states

**Kazumi does.** `GeneralEmptyState` centers a `secondaryContainer` icon badge
(88dp, 36dp icon; 56/28 compact), a `titleLarge` w700 (compact:
`titleMedium`) header, and optional tonal action buttons in an 8dp wrap,
max width 440 (`bean/widget/empty_state_widget.dart:18-79`); pages specialize
the copy per cause (`collect_library_view.dart:460-476`,
`timeline_page.dart:383-402`). Errors render `BangumiMirrorErrorWidget` with a
retry (`popular_page.dart:88-102`, `timeline_page.dart:237-252`); load-more
runs behind the 4dp linear bar or a 32/40dp spinner
(`popular_page.dart:74-82`, `search_widgets.dart:203-220`); detail hydrates
behind a skeleton held ≥600ms (`info_page.dart:54-55`).

**hako today.** Empty states are local `Text`/icon compositions per screen
(`collection/CollectionUi.kt:425` `Empty`, `SearchUi.kt:88-97` "No results" plain text,
`HomeUi.kt` `EmptyDesk`); pull-to-refresh is stock; there is no retry surface
or skeleton.

**hako will.** One shared `EmptyState` composable — `secondaryContainer` 56dp
icon badge, `titleMedium`/`titleLarge` w700 line, optional tonal action —
used by Home, Collection, Explore and Search with per-cause copy
("Nothing tracked yet · Search to add", "No results", per-tab counts zero),
plus one `ErrorState` (message + *Retry*) for failed trending/calendar/search
loads, and a 4dp `LinearProgressIndicator` under section headers during
load-more. Kazumi's 600ms skeleton floor is adopted on the detail page only
(§6). Loading the trending/calendar sections shows the empty-state badge with
a spinner until first data.

## 13. What stays hako's

Deliberate divergences, so they are not "fixed" later by mistake:
system font (no MI Sans bundle); five tabs (Kazumi has four and a rail FAB);
width-based rail switch (Kazumi uses orientation); hako's stricter Pure black;
no season-archive sheet in v0.4; no comment/character/staff tabs (out of
hako's scope); no AniList mirror fallbacks (Kazumi's `api.kazumi.fyi` is its
own infrastructure).

## 14. Slice list

Ordered implementation slices; each is one behavior with its files and its
done-when. Explore first, per the owner's complaint. Every slice runs
`make check`, and a slice that adds a client operation updates the tracker's
spec text in the same commit per the project rule.

1. **Explore: Bangumi trending.** `explore/` (new ExploreUi/Presenter behind
   `Destination.EXPLORE`), `trackers/` `BangumiClient.trending`
   (`next.bgm.tv/p1/trending/subjects`), repository wiring. Done when: the
   Explore tab renders the trending grid from live-shaped MockEngine data,
   3 columns portrait, 0.65 poster cards, `make validate` green.
2. **Explore: tag selector.** The 15-tag menu over `/v0/search/subjects`
   (`BangumiClient.tagged`). Done when: choosing a tag swaps the grid's
   source and title.
3. **Explore: weekly calendar.** `BangumiClient.calendar` (`/p1/calendar`),
   day `TabRow` defaulting to today, per-day timeline-card lists. Done when:
   each weekday shows that day's airing titles.
4. **Explore: AniList trending.** AniList trending query operation, second
   section with source chips. Done when: both sections render and a tap
   routes to the right tracker flow.
5. **Shared-element covers.** *(Done — AC-86.)* `SharedTransitionLayout` in the
   shell (one for both widths), `LocalCoverTransition` and
   `Modifier.sharedCover` over Collection/Home/Search/Explore cards ↔ detail
   poster, one flight at a time keyed to the tapped card slot, Coil memory cache
   continuity (AC-97's address-following card key and distinct full key keep
   the cached card bitmap as the poster's placeholder, wider first), and
   "Remove animations" respected.
6. **Pill `TabRow` + stock `ConnectedButtonGroup`.** *(Done.)*
   `ui/components/TabBar.kt` already draws the stock `PrimaryScrollableTabRow`
   with bare unselected labels; `ConnectedButtonGroup.kt` is deleted and Stats
   uses Material 3's stable `ButtonGroup` with connected `ToggleButton`s,
   single-choice semantics, and 48dp touch targets.
7. **Home desk cards to timeline-card geometry.** 28dp radius, 88/16dp cover,
   w700 title, 12px metadata line, 40dp pills. Done when: Home rows match
   `bangumi_timeline_card.dart`'s numbers and `HomeUiTest` still passes.
8. **Detail page pass.** Blur at Kazumi's raster/sigma, white-modulate light
   backdrop, 48dp feather, `PrimaryTabRow` (Overview/Related), related cards
   108dp/14dp, tracker summary + sheet bars to Mihon's stats box, 600ms
   skeleton, `ElevatedCard` removed. Done when: `ItemUiTest` +
   `TrackingSheetPresenterTest` pass on the new geometry.
9. **Settings groups + tracker rows.** `ContentSection`-style grouped index,
   two-pane 280dp rail ≥600dp, Mihon tracker-row affordances (username,
   refresh, green check), sync pill hidden when nothing is signed in.
   Done when: `TrackersPresenterTest` and a shell test show the pill absent
   with zero signed-in plugins.
10. **Transitions.** Slide push/pop with predictive back on pushed screens,
    crossfade on tab switch, Coil crossfade pinned at 120ms. Done when: a
    pushed screen animates in/out and back-gesture cancellation restores the
    previous screen.

Each slice lands as its own PR; spec/plan/verification rows for Explore's
client operations are written with slice 1.
