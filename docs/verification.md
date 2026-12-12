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
| AC-1 to AC-4 | Client tests on `MockEngine` for each viewer endpoint (accepted, rejected); presenter tests for the sign-in screens; a test that the token store is excluded from backup (`dataExtractionRules`) and that the HTTP logger redacts `Authorization` |
| AC-5 to AC-8 | Client search tests on recorded JSON fixtures; presenter tests for the add-and-link flow, including skip and re-search |
| AC-9 to AC-12 | Presenter and Room tests: +1 offline, owed writes per link, completion at total, sync state per link |
| AC-13, AC-15 to AC-18 | `:core` merge-engine tests, one named test per sync rule, on fake trackers with a controllable clock |
| AC-14 | WorkManager test (`work-testing`) that the periodic pull is enqueued with a network constraint, plus presenter tests for start and refresh |
| AC-19 to AC-22 | Import and inbox tests on fake trackers: counts, idempotence, nothing linked without confirmation |
| AC-23 | `make validate` exit 0 |
| AC-24 | `make e2e` exit 0 on an API 35 emulator |
| AC-25 | The owner's live check below |

Fixtures are recorded by hand from each API's documentation or from a real response with every account-identifying value replaced; no token ever enters the repository.

## v0.2 criterion to evidence

The gates and the gate list above do not change; each v0.2 criterion is proved by the *done when* of the slice that builds it, numbered as in the [v0.2 plan](plan.md#v02).

| Criteria | Evidence |
| --- | --- |
| AC-26 | Slice 2's `make check` for the model's defaults, then `MockEngine` tests on recorded fixtures in slices 3, 4 and 5: `./gradlew :trackers:test --tests '*Bangumi*'`, `./gradlew :trackers:test --tests '*AniList*'`, `./gradlew :trackers:test --tests '*Hardcover*'` |
| AC-27 | Slice 6's `make check`, with a `MockEngine` test on a recorded subject relation response |
| AC-28 | Slice 10's `make validate` plus a shell presenter test |
| AC-29 | Slice 7's Room and repository tests, slice 11's filter and refresh presenter tests, slice 12's `make validate` |
| AC-30 | Slice 11's `make check` with the filter presenter tests, and slice 12's `make validate` |
| AC-31 | Slice 13's `make validate` plus an `ItemPresenter` test |
| AC-32 | Slice 14's `make validate` plus a related-works presenter test |
| AC-33 | Slice 22's `make check`: anime, manga and novel entries of one franchise grouped, and no relation means no group |
| AC-34 | Slice 15's `make validate` plus a search presenter test |
| AC-35 | Slice 8's `make validate` |
| AC-36 | Slice 16's `make check` with a match, a no-match and an ambiguous case |
| AC-37 | Slice 17's `make check`: the retry ignores backoff, and a 401 stays signed out |
| AC-38 | Slice 11's refresh presenter test and slice 12's `make validate` |
| AC-39 | Slice 19's `MockEngine` tests, exchange, refresh and a rejected code, and slice 20's `make validate` with placeholder credentials; the owner confirms a live sign-in |
| AC-40 | Slice 18's `make check` with a presenter test against a fake clipboard |
| AC-41 | Nothing yet: slice 21 starts with a repro test that must fail, and the criterion is written when the owner describes the problem. The fix is proved by that test passing and by `make check` |
| AC-42 | Slice 23's `make e2e` with `ANDROID_SERIAL` naming an API 35 emulator |
| AC-43 | The owner's live check below, extended by step 6 |

## Owner live check

Run by the owner on a real device with real accounts, after `make validate` and `make e2e` pass; agents cannot do this because it needs the owner's tokens.

1. Sign in to all three trackers; each shows the right account name.
2. Add one anime linked to Bangumi and AniList, +1 it, and see both websites show the new episode count.
3. Add one book linked to Bangumi and Hardcover, set pages and status, and see Hardcover's pages and Bangumi's status.
4. Change the anime's progress on Bangumi's website, pull in the app, and see AniList follow.
5. Turn on airplane mode, +1, turn it off, and see the owed writes drain.
6. For v0.2 (AC-43): walk the four tabs, open a detail page, and check that covers, per-tracker titles, the sync state and the retry look right on the phone, in both themes.

## Not covered by the gates

- Real API acceptance of each write (the live check covers it).
- Rate limits under real load.
- OEM background-work restrictions on the owner's devices.
