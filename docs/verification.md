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

## Owner live check

Run by the owner on a real device with real accounts, after `make validate` and `make e2e` pass; agents cannot do this because it needs the owner's tokens.

1. Sign in to all three trackers; each shows the right account name.
2. Add one anime linked to Bangumi and AniList, +1 it, and see both websites show the new episode count.
3. Add one book linked to Bangumi and Hardcover, set pages and status, and see Hardcover's pages and Bangumi's status.
4. Change the anime's progress on Bangumi's website, pull in the app, and see AniList follow.
5. Turn on airplane mode, +1, turn it off, and see the owed writes drain.

## Not covered by the gates

- Real API acceptance of each write (the live check covers it).
- Rate limits under real load.
- OEM background-work restrictions on the owner's devices.
