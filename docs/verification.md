# Hako verification

How each acceptance criterion in the [spec](spec.md) is proven, and what the gates cannot prove.

## Gates

| Target | Runs | When |
| --- | --- | --- |
| `make check` | Kotlin formatting check, `:core` and `:trackers` JVM tests, `:app` unit tests (Robolectric) | Every commit |
| `make validate` | `check`, Android lint, debug APK and test APK assembly | Before a PR; the acceptance gate |
| `make e2e` | The instrumented journey on an emulator with fake trackers | Before marking v0.1 done, and on any slice that touches the journey |

The local gate is the acceptance; hako has no CI in v0.1.
`make e2e` needs `ANDROID_SERIAL` naming a running API 35 emulator (the SDK at `/opt/homebrew/share/android-commandlinetools` has the system image).

## Criterion to evidence

| Criteria | Evidence |
| --- | --- |
| AC-1 to AC-4 | Client tests on `MockEngine` for each viewer endpoint (accepted, rejected); presenter tests for the sign-in screens; a test that the token store is excluded from backup (`dataExtractionRules`) and that the HTTP logger redacts `Authorization`. Slice 26 removes Bangumi's and AniList's token fields and proves it with a presenter test, leaving Hardcover's paste as AC-40's |
| AC-5 to AC-8 | Client search tests on recorded JSON fixtures; presenter tests for the add-and-link flow, including skip and re-search |
| AC-9 to AC-12 | Presenter and Room tests: +1 offline, owed writes per link, completion at total, sync state per link |
| AC-13, AC-15 to AC-18 | `:core` merge-engine tests, one named test per sync rule, on fake trackers with a controllable clock |
| AC-14 | WorkManager test (`work-testing`) that the periodic pull is enqueued with a network constraint, plus presenter tests for start and refresh; slice 29 extends it to the interval from the Sync settings and to `off` cancelling the request |
| AC-19 to AC-22 | Import and inbox tests on fake trackers: `ImportPresenterTest` for counts, idempotence and nothing linked without confirmation, `AniListImportTest` for an AniList run reading AniList's own collection and suggesting Bangumi, and `ImportOfferPresenterTest` for the first sign-in's offer and the run accepting it starts |
| AC-23 | `make validate` exit 0 |
| AC-24 | `make e2e` exit 0 on an API 35 emulator |
| AC-25 | The owner's live check below |

Fixtures are recorded by hand from each API's documentation or from a real response with every account-identifying value replaced; no token ever enters the repository.

## v0.2 criterion to evidence

The gates and the gate list above do not change; each v0.2 criterion is proved by the *done when* of the slice that builds it, numbered as in the [v0.2 plan](plan.md#v02) and the [v0.2 settings plan](plan.md#v02-settings).

| Criteria | Evidence |
| --- | --- |
| AC-26 | Slice 2's `make check` for the model's defaults, then `MockEngine` tests on recorded fixtures in slices 3, 4 and 5: `./gradlew :trackers:test --tests '*Bangumi*'`, `./gradlew :trackers:test --tests '*AniList*'`, `./gradlew :trackers:test --tests '*Hardcover*'` |
| AC-27 | Slice 6's `make check`, with a `MockEngine` test on a recorded subject relation response |
| AC-28 | Slice 10's `make validate` plus a shell presenter test, and slice 24's shell test for the Settings label |
| AC-29 | Slice 7's Room and repository tests, slice 11's filter and refresh presenter tests, slice 12's `make validate` |
| AC-30 | Slice 11's `make check` with the filter presenter tests, and slice 12's `make validate` |
| AC-31 | Slice 13's `make validate` plus an `ItemPresenter` test |
| AC-32 | Slice 14's `make validate` plus a related-works presenter test |
| AC-33 | Slice 22's `make check`: anime, manga and novel entries of one franchise grouped, and no relation means no group |
| AC-34 | Slice 15's `make validate` plus a search presenter test |
| AC-35 | Slice 8's `make validate`, then slice 25's `make validate`, which replaces the dynamic-color default with the preset picker |
| AC-36 | Slice 16's `make check` with a match, a no-match and an ambiguous case |
| AC-37 | *(delivered in v0.3 via top-bar Sync pill and `TrackingSheet`, AC-64)* Slice 17's `make check`: the retry ignores backoff, and a 401 stays signed out; Slice 5's `ShellPresenterTest` derives the top-bar Sync pill's overall state from the repository's owed writes and failures (`thePillReadsSyncedWhenNothingIsOwed`, `thePillReadsPendingWhileAWriteIsOwed`, `thePillReadsFailedWhenAWriteFailed`, `thePillReadsFailedWhileASignedOutTrackerOwesAWrite`) and proves its tap pulls and drains now (`tappingThePillPullsAndDrainsNow`) |
| AC-38 | Slice 11's refresh presenter test and slice 12's `make validate` |
| AC-39 | Slice 19's `MockEngine` tests, exchange, refresh and a rejected code, and slice 20's `make validate` with placeholder credentials; the owner confirms a live sign-in |
| AC-40 | Slice 18's `make check` with a presenter test against a fake clipboard, and slice 26's presenter test, which keeps Hardcover as the only token field |
| AC-41 | Nothing yet: slice 21 starts with a repro test that must fail, and the criterion is written when the owner describes the problem. The fix is proved by that test passing and by `make check` |
| AC-42 | Slice 23's `make e2e` with `ANDROID_SERIAL` naming an API 35 emulator |
| AC-43 | The owner's live check below, extended by step 6 |

### v0.2 settings criterion to evidence

| Criteria | Evidence |
| --- | --- |
| AC-44 | Slice 25's `make validate` plus a Robolectric test that every preset yields a distinct light and a distinct dark scheme, and that Dynamic is offered only on Android 12 and later |
| AC-45 | Slice 25's test that the mode and Pure black reach the color scheme, that a change reaches the screen without a restart, and that a stored choice is applied on a cold start |
| AC-46 | Slice 24's `make validate` plus a shell presenter test naming the six sections and the tab's label |
| AC-47 | Slice 28's `make validate` plus a presenter test per option, each showing the Library read model change and the value after a restart |
| AC-48 | Slice 29's `make check`: the work-testing test asserts the chosen repeat interval, the unmetered constraint when Wi-Fi only is on, and `off` cancelling the request |
| AC-49 | Slice 26's presenter test: a logo or an initial, the account name or *Sign in*, and sign out behind a signed-in row |
| AC-50 | Slice 27's `make check`, with `ImportOfferPresenterTest`: the offer once, its acceptance on each tracker's own collection, its decline, a failed count showing and recording nothing, and a later sign-in offering nothing |
| AC-51 | Slice 27's `make validate` plus `TrackersPresenterTest`, which puts *Import collection* on Bangumi's and AniList's sheets and on Hardcover's not, and `HomeUiTest`, which shows the Library and its empty state carry no import control |
| AC-52 | Slice 30's `make check`: a round trip, the top-level fields, a newer `version` refused and an older one migrated |
| AC-53 | Slice 31's test that the create intent carries the document type and file name, and that the written document contains no token, client secret or account name |
| AC-54 | Slice 31's test that the confirm dialog states the item count and that a refused file leaves the library unchanged; the owner's live check picks a real file |
| AC-55 | Slice 32's `make check` for the schedule choices, the retention count and the failure reason on the row; the owner's live check picks a real folder |
| AC-56 | Slice 33's `make validate` plus a presenter test for the version, the license and the source link |

## v0.3 criterion to evidence

The gates stay `make check`, `make validate`, and `make e2e`. Each v0.3 criterion is proved by the *done when* of the slice that builds it, numbered as in the [v0.3 plan](plan.md#v03).

| Criteria | Evidence |
| --- | --- |
| AC-57 | Slice 5's `make validate` plus `ShellPresenterTest` (the three tabs, per-tab back stacks surviving a tab switch, Search / Settings opening above the current tab) and Robolectric `ShellUiTest` / `ShellUiWideTest` covering the 3-tab bottom bar (`<600dp`), `NavigationRail` + Search FAB (`>=600dp`), and flat top bar (`Search`, `Sync`, `Settings`) |
| AC-58 | Slice 2's `:core` `SyncEngineTest` (`ac58_a0LinkItemLogsOfflineWithNoOwedWrites`, `ac58_a0LinkItemCompletesAtItsKnownTotal`; the `updatedAt` bumps: `ac58_everyStatusOrProgressChangeBumpsUpdatedAt` on log actions, `ac58_aPullAdvanceBumpsUpdatedAtAndANonChangeDoesNot` and `ac58_aProgressOnlyPullOnAConfirmedLinkBumpsUpdatedAt` on a pull that advances status or progress — the latter with the link already confirming the pulled status, so only progress moves — while a no-change pull leaves it, and `ac58_aProgressOnlyPullAdvanceNeverMovesUpdatedAtBackwards` pins the no-regression) and Slice 4's Room `HakoRepositoryTest.aSyncWritePreservesTheAppOwnedColumnsAndBumpsUpdatedAtOnlyOnChange` (a sync write keeps app-owned `coverUrl`, `titles`, `isbn` and `updatedAt`, and the bump never regresses) and `HakoRepositoryTest.aPullThatAdvancesProgressStampsUpdatedAtWithThePullsInstant` (the shipped pull passes its own instant to `SyncDriver.pull`, so an entry older than the item's last edit still advances `updatedAt`) |
| AC-59 | Slice 3's `:trackers` `MockEngine` tests — `BangumiTrackerTest.searchSignedOutSendsNoAuthorizationHeaderAndStillParses`, `BangumiTrackerTest.factsSignedOutSendNoAuthorizationHeader`, `BangumiTrackerTest.relatedSignedOutSendsNoAuthorizationHeader`, `AniListTrackerTest.searchSignedOutSendsNoAuthorizationHeaderAndStillParses`, `HardcoverTrackerTest.searchWithoutATokenStillSendsTheHeaderAndIsSignedOut` — and Slice 8's `SearchPresenterTest`: concurrent pinned search with partial failure (`aSlowPluginDoesNotBlockTheOthersAnswers`, `aFailingPluginDoesNotBlockTheOthers`), signed-out public search (`signedOutPublicPluginsAreAskedWithTheBlankToken`, `aSignedOutAuthGatedPluginIsNotAskedAndSaysSo`), recent queries (`queriesJoinTheRecentsMostRecentFirstOnceEach`), the `In Collection` badge opening the item (`aTrackedResultIsBadgedAndOpensTheItemWhileAnUntrackedOneOpensTheSheet`), and *Create local item* (`createLocalItemWritesAZeroLinkItemAndPops`) |
| AC-60 | Slice 2's `MatchTest` and Slice 8's `AddTrackPresenterTest` — 0, 1, and N signed-in plugins (`zeroSignedInCounterpartPluginsLeavesNoRowsAndStillAddsThePick`, `oneCounterpartPluginIsSearchedByTheOriginalNameAndItsBestMatchPreSelected`, `twoCounterpartPluginsAreBothSearchedAndBestMatched`), match / no-match / ambiguous (`aNoMatchAnswerPreSelectsNothing`, `twoEqualCandidatesPreSelectNothing`), Confirm / Change / Skip (`confirmingThePreSelectedCounterpartLinksBothTrackers`, `confirmingADifferentCandidateMovesTheSelection`, `changeReSearchesThatPluginAloneAndThePickStillWins`, `skippingTheCounterpartLinksOnlyThePick`) |
| AC-61 | Slice 8's `AddTrackPresenterTest` — the 1-step save with its arguments (`addToCollectionSavesOneItemWithTheConfirmedLinksAndTheHydratedTotal`, `markFinishedSavesCompleted` at the facts' total, `markFinishedSavesTheSearchResultTotalWhenTheFactsCarryNone` at the search result's total when facts carry none) and the already-tracked repeat updating in place (`addingAnAlreadyTrackedItemUpdatesItInPlace`) — and Slice 4's `HakoRepositoryTest` — `anAddOwesTheInitialWriteWhenTheRemoteDiffersAndEnqueuesTheDrain` (rule 2's initial `OwedWrite` + the drain enqueued, and its one `LOCAL` activity row) and `aRepeatAddOnAnAlreadyTrackedItemUpdatesInPlace` (idempotent in-place update, no second row) |
| AC-62 | Slice 6's `make validate` plus `HomePresenterTest` — the desk lists only `CURRENT` items ordered by `updatedAt` descending (`theDeskListsOnlyCurrentItemsNewestEditFirst`) and the `+1` that re-stamps the order (`aPlusOneBumpsUpdatedAtAndReordersTheDesk`); `+1`, the keypad's page set and `Finish` log through the repository offline (`incrementLogsThroughTheRepository`, `keypadSetLogsThePageThroughTheRepository`, `finishCompletesAtTheKnownTotal`, `finishWithAnUnknownTotalKeepsTheProgress`); the snackbar `Undo` after `+1` and after `Finish` restores the prior item and outbox and deletes the transient `activity_log` row (`undoAfterAPlusOneRestoresThePriorState`, `undoAfterAFinishRestoresThePriorStatus`); one pull on app open, skipped when *sync on app open* is off, and one on pull-to-refresh (`appStartEnqueuesOnePull`, `syncOnOpenOffSkipsTheAppStartPull`, `pullToRefreshEnqueuesOnePull`) — and Robolectric `HomeUiTest`: the card's `+1` and `Finish` pills each logging with a snackbar whose `Undo` sends the undo (`tappingPlusOneLogsAndOffersUndo`, `finishingShowsItsSnackbarWithUndo`) and the keypad sheet setting an exact page (`theKeypadSetsAnExactPage`) |
| AC-63 | Slice 9's `make validate`, `ItemPresenterTest`, and Robolectric `ItemUiTest` (blurred hero, poster, multi-language titles, local controls, `Tracking` button, related works -> `Add & Track`, item activity slice) |
| AC-64 | Slice 9's `TrackingSheetPresenterTest` and Slice 2's `:core` `BindLinkTest` (bind-sync: merge or initial `OwedWrite`, anime offset owed recompute) and `SyncEngineRuleTest` (`rule11_*`), plus 1-tap retry clearing backoff (`BindLinkTest.ac37_*`, AC-37) |
| AC-65 | Slice 7's `make validate` plus `CollectionPresenterTest` — the counts narrowing live with the kind filter (`theTabsCountWhatTheKindFilterLetsThrough`), the opening tab from the store's `collectionTab` (`theShelfOpensOnTheStoredTab`), the three sorts (`sortByTitleOrdersAlphabetically`, `sortByProgressPutsTheFurthestAlongFirst`, `aPlusOneBumpsUpdatedAtAndFlipsTheLastUpdatedSort` — the +1 that carries `updatedAt` and flips the order even though both items share a `statusChangedAt`), the inline search matching the display title and every `Titles` language (`theSearchMatchesTheTitleAndEveryTitlesLanguage`), a tap opening the item screen (`openItemNavigatesToTheItemScreen`) and the inline status change logging (`aStatusChangeFromTheMenuLogsThroughTheRepository`) — and Robolectric `CollectionUiTest.thePillTabsCarryTheirLiveCountsAndSelect` |
| AC-66 | Slice 7's `CollectionPresenterTest.theViewModeRoundTripsThroughTheSettingsStore` (the toggle writes the store; a new store over the same file opens on it), Slice 4's `SettingsStoreTest` (`anEmptyFileReadsAsEveryDefault` holds `collectionViewMode` at the grid and `collectionTab` at `All`; `thePluginAndCollectionKeysSurviveANewStore` proves a written view survives a new store), and Robolectric `CollectionUiTest` (`theViewToggleSwitchesBetweenTheGridAndTheList` swaps the poster grid for the tonal list tiles; `noTextIsDrawnOverACoverInTheGrid` reads every text node's bounds against every cover's and finds no overlap) |
| AC-67 | Slice 2's `:core` `ActivityLogTest` and Slice 4's `:app` `ActivityLogTest` (`aPlusOneAppendsOneLocalRow`, `aPullAppendsARemoteRowOnlyWhereLocalStateAdvanced`, `aPullThatAdvancesStatusAppendsOneRemoteRow`, `aDownwardCorrectProgressAppendsACorrectionRow`, `anImportAppendsNothing`, `aDrainThatOnlyWritesAppendsNothing`, `removingAnItemKeepsItsHistoricalRows`): local `+1`, an added item and a remote-pull advance — of progress or of status — append rows; a downward *Correct progress* (`repository.log` with `exact = true`) appends its `CORRECTION` row with the negative delta; bulk `importItem` and a drain that only writes append 0 rows; removing an item preserves historical log rows. Slice 4b adds the reads and the Undo: `theLogReadsNewestFirstAndTheDetailSliceReadsOneItem` (`repository.activityLog()` newest first, `repository.itemActivity(itemId)` the Detail page's slice), and `anUndoAfterAPlusOneRestoresThePriorStateAndDeletesOnlyItsRow` / `anUndoAfterAFinishRestoresThePriorStatus` / `anUndoLeavesTheLogAloneOnceTheItemHasMovedOn` (one call restores the prior status and progress and the prior owed writes, deletes only the transient row, and answers `null` once a pull has moved the item on) |
| AC-68 | Slice 2's `:core` `AutoMergeTest`: one named test per guard (kind mismatch, plugin slot taken, ignored, conflicting ISBN or `total`, 1-to-many local or batch ambiguity), the happy decision (`rule14_allSixGuardsHoldAndTheEntryAutoLinks`), and its silent hydration (`ac68_theLinkDecisionHydratesThroughRules6To8FansOutAndLogsNothing`: `SyncEngine.hydrate` merges the Link decision through rules 6–8, fans out onto the other link, and appends zero activity rows), plus Slice 3's `BangumiTrackerTest.collectionCarriesTheCountRule14ReadsForABookWikiEntry` (the wiki entry's count feeds guard 4's compatible-`total`), and Slice 4b's pull wiring (`Rule14PullTest.aPullAutoLinksThePassingEntrySilentlyAndInboxesTheUnmatchedOne`: the passing entry links, adopts the tracker's ahead progress, fans out onto the item's other tracker and appends **zero** activity rows; `Rule14PullTest.anIgnoredEntryNeverAutoLinksOnALaterPull`: guard 3 through the wiring) |
| AC-69 | Slice 6's `TriageSheetPresenterTest` — the open entries carry their covers, names, pulled state and same-kind free-slot link targets (`theEntriesCarryTheirNamesStateAndTargets`), and `Link to…` (`linkInboxEntry`), `Add to Collection` (`newItemFromInbox`) and `Ignore` (`ignoreInboxEntry`) each act on the chosen entry and leave the open list (`linkActsOnTheChosenEntryAndLeavesTheOpenList`, `addToCollectionMakesTheEntryItsOwnItemAndLeavesTheOpenList`, `ignoreRemovesTheEntryFromTheOpenListAndTheNextPullLeavesItOut`) — and Robolectric `HomeUiTest` (0 open entries renders no banner node — `noOpenEntriesRendersNoBanner`; 1 open entry renders the banner and its `Review` opens `TriageSheet` with `Link to…`, `Add to Collection` and `Ignore` — `theBannerOpensTheTriageSheet`, `linkingWithOneTargetBindsItDirectly`), plus Slice 4b's storage half in `Rule14PullTest.aPullAutoLinksThePassingEntrySilentlyAndInboxesTheUnmatchedOne`: the unmatched entry persists in `inbox` with its `coverUrl` and `titles`, read back through the DAO. Slice 6 round 2 adds the read-model half, `InboxReadTest` (`anInboxRowWithACoverAndTitlesReadsBackWithBoth`, `anInboxRowWithNoDisplayDataReadsBackWithoutAnyNames`): what the pull stored reaches `repository.inbox()`, which is what TriageSheet's rows draw |
| AC-70 | Slice 2's `:core` `StatsAggregatorTest` (controllable clock, same-day `+1`/`-1` correction nets to `0`, older-item downward correction clamps day at `0`) and Slice 10's `StatsPresenterTest` — `theHeroReadsCompletedActiveAndThisMonthFromTheSeededLog` reads Completed with its per-kind counts, Active and the month's net units off seeded items and rows, and `theSeriesMatchTheAggregatorIncludingANettedAndClampedDay` reads the 14-day and 12-week series as `StatsAggregator.daily`'s output (a same-day correction nets that day to `0`, a corrected item-day clamps at `0`, and a three-week-old event reaches only the heatmap) |
| AC-71 | Slice 10's `StatsPresenterTest` — `theInProgressBreakdownCountsByKind` breaks the `CURRENT` items down by kind with the aggregate over known totals, `theRecentFeedIsNewestFirstWithTheBadgeItsSourceEarns` reads the feed newest first (each row named from its own snapshot, the `Local` / `via <Plugin>` badge per source, the linked item's confirmed cover), and `tappingAnEntryNavigatesToTheItemScreen` |
| AC-72 | Slice 2's `:core` `TrackerPluginTest` (the descriptor's kinds, the auth gate's public-search default — the gate itself is Slice 3's blank-token `MockEngine` tests and `TrackerPluginsTest.descriptorsStateTheirKindsAndWhetherSearchNeedsAuth` / `TrackerPluginsTest.theRegistryListsOneDescriptorPerTrackerAndEachKindAgreesWithCore`), Slice 4's `TrackerPluginRegistryTest` (`everyPluginStartsEnabledAndPinned`, `theRegistryListsOneDescriptorPerTracker`, `aDisabledPluginLeavesTheEnabledAndPinnedSetsUntilItIsEnabledAgain`) and `SettingsStoreTest` (`thePluginAndCollectionKeysSurviveANewStore`), plus Slice 11's `TrackersPresenterTest` (enable/disable pauses pull, drain, and search while preserving `Link` rows; pin toggles Global Search) |
| AC-73 | Slice 11's `make validate`, `SettingsPresenterTest`, and `CollectionSettingsPresenterTest` (top-bar Settings, 6 sections, `Collection` default tab including `All` and Grid/List persistence) |
| AC-74 | Slice 4's `Migration5To6Test.aV5DatabaseMigratesWithoutLosingARowAndBackfillsWhatTheOwnerHad` and `Migration5To6Test.theTitlesBackfillMergesFieldByFieldAcrossTheLinks` (the names merge field by field across the links in display order, the way v0.2's `Library.titles` read them — an empty `'|||'` blob does not shadow a real one) on a real SQLite v5 fixture (no row lost, `items` cover/titles/`updatedAt` backfilled, `inbox` cover/titles added, `activity_log` created empty, schema equal to `6.json`) and `LibrarySnapshotEmissionTest.aPlusOneEmitsOneConsistentSnapshotAndNeverAHalfAppliedOne` (one atomic emission, no pending+old-progress frame, `#1`) |
| AC-75 | Slice 2's `:core` `BackupCodecTest` (`v1 -> v3`, `v2 -> v3`, `v3` round-trip, `v4` refused) and Slice 4's `BackupLibraryTest` (`aV3RoundTripCarriesTheV6FieldsAndTheActivityLog`, `aV2FileStillRestores`, `restoringADocumentWritesEverySectionAndCapturesTheSameOneBack`; zero credentials). The v3 file also carries `items.isbn` and the confirmed entry's `isbn`/`total` (Rule 14's guard 4), optional with null defaults so a v1 or v2 file reads unchanged — v3 stays version 3, it has not shipped |
| AC-76 | Slice 4's `ThemePresetsTest` — `pureBlackKeepsSurfaceContainerLowDistinctFromTheBlackSurfaces` (`pureBlackScheme.surface == Color.Black`, `surfaceContainerLow == neutral.tone(10) != Color.Black` for every preset) and `withPureBlackSetsSurfaceToBlackAndKeepsSurfaceContainerLowDistinct` — plus Slice 5's zero-elevation shared components (`ui/components`; `ComponentsUiTest` reads the `surfaceContainerLow` container and `0.dp` elevation `TonalCard` applies, published as semantics — pixel rendering stays the owner's live check) and `make validate` |
| AC-77 | Slice 12's `make e2e` with `ANDROID_SERIAL` naming an API 35 emulator |
| AC-78 | The owner's live check below, extended by step 8 |

## Owner live check

Run by the owner on a real device with real accounts, after `make validate` and `make e2e` pass; agents cannot do this because it needs the owner's tokens.

1. Sign in to all three trackers; each shows the right account name.
2. Add one anime linked to Bangumi and AniList, +1 it, and see both websites show the new episode count.
3. Add one book linked to Bangumi and Hardcover, set pages and status, and see Hardcover's pages and Bangumi's status.
4. Change the anime's progress on Bangumi's website, pull in the app, and see AniList follow.
5. Turn on airplane mode, +1, turn it off, and see the owed writes drain.
6. For v0.2 (AC-43): walk the four tabs, open a detail page, and check that covers, per-tracker titles, the sync state and the retry look right on the phone, in both themes.
7. For the settings slices (AC-44 to AC-56): pick another preset and turn on Pure black, see the app change without a restart, restart it and see them kept; create a backup file, restore it, and check with a text editor that it holds no token, secret or account name; set a daily auto backup into a folder and see the files appear and the old ones drop off.
8. For v0.3 (AC-78): walk `Home`, `Collection` (Grid and List, inline search), and `Stats` on a physical phone in light, dark, and Pure Black themes (confirming tonal cards stay visibly raised on OLED); search unsigned-in and add a 0-tracker item; sign in, use Global Search `Mark Finished` and `Add to Collection`, open `TrackingSheet` to bind/retry/set offset, verify a pulled unmatched entry triggers the Home triage banner -> `TriageSheet`, and round-trip a Backup v3 file.

## Not covered by the gates

- Real API acceptance of each write (the live check covers it).
- Rate limits under real load.
- OEM background-work restrictions on the owner's devices.
- What each document provider does with a Storage Access Framework request (Google Drive, a USB stick, a download folder), and restoring a backup onto a second device; the live check covers the owner's usual provider only.
