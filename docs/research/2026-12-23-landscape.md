# Landscape, December 2026: Android, trackers and comparable apps

Researched 2026-12-23 against `main` at `300b18f`, to feed [the v0.5 plan](../plan.md#v05).
Each finding is **sourced** (a first-party page or release), **read** (from hako's code) or **inferred**.
Nothing here was run or measured on a phone.

## What matters most

1. **A pull spends far more requests than it needs, and does not stop at a 429.** This matters more than any new library.
2. **Hardcover now has OAuth.** The assumption in [ADR 0004](../decisions/0004-settings-appearance-and-backup.md) no longer holds, and AC-3 and AC-40 already say what follows.
3. **Material 3 1.5 made the expressive components stable**, but it needs Android SDK 37.1, which hako does not compile against.
4. **hako's libraries are current and widely used.** No replacement is worth making.

## Tracker APIs

### AniList

- **Sourced:** the normal limit is 90 requests a minute, but the API is "in a degraded state and is limited to 30 requests per minute". Going over costs a one-minute timeout. Clients that "persistently ignore" 429s and `Retry-After` "may be automatically blocked" ([rate limiting](https://github.com/AniList/docs/blob/HEAD/docs/guide/rate-limiting.md)).
- **Read:** `SyncDriver.readAll` calls `Tracker.read` once for every link. `HakoRepository.rule14` then reads each tracker's whole `collection` in the same pull.
- **Read:** `readAll` handles only `Unauthorized`. After a `RateLimited` answer it goes straight on to the next link, and that link keeps no reading for this pull.
- **Read:** AniList's collection query asks for the same fields as its single-entry query, so the second download already holds what the first one asked for.
- **Inferred:** 575 linked titles at 30 requests a minute is about 19 minutes for AniList alone, against roughly one request per media type for the collection. How many of the owner's 575 items link to AniList is not known.

### Hardcover

- **Sourced:** OAuth uses the authorization code flow with PKCE (`S256`), which is required for every client. A mobile app is a *public* client: it has no secret and may use a custom URI scheme as its redirect ([OAuth](https://github.com/hardcoverapp/hardcover-docs/blob/HEAD/src/content/docs/api/OAuth.mdx)).
- **Sourced:** access tokens last one week and refresh tokens six months. A refresh token **rotates on every use**, and using one twice revokes the whole chain and forces a new sign-in (same page).
- **Sourced:** the docs say to "never ask a user to paste a PAT into your app", which is what hako does today ([getting started](https://github.com/hardcoverapp/hardcover-docs/blob/HEAD/src/content/docs/api/Getting-Started.mdx)).
- **Sourced:** tokens have had scopes since August 2026. The free plan allows 60 requests a minute, a burst of 10 and 5,000 a day. The API is in beta and may reset tokens without notice (same page).
- **Sourced:** the Device Authorization Grant is pre-checked for native apps. The docs advise turning it off when unused, because anyone holding the public client id could start a sign-in in the app's name.

### Bangumi

- **Sourced:** the public API repository shows only dependency bumps and automated changes since January 2026 ([commits](https://github.com/bangumi/api/commits)).
- **Sourced:** the third-party client czy0729/Bangumi reported logins failing after 2026-11-26, and an outage of the official backup API domain ([releases](https://github.com/czy0729/Bangumi/releases)). That client signs in differently from hako, so this is a reason to test hako's sign-in, not evidence that it is broken.

## Android and Jetpack

| Topic | Finding | For hako |
| --- | --- | --- |
| Compose 1.13.1, Material 3 1.5.0 | Stable `ButtonGroup`, expressive list items, slot-based `SearchBar`, wavy progress. `LoadingIndicator` is still experimental ([Material 3](https://developer.android.com/jetpack/androidx/releases/compose-material3)) | **Adopt.** `ButtonGroup` can replace the hand-drawn `ConnectedButtonGroup`, which is design §14 slice 6 |
| SDK 37.1 | Compose 1.13 targets it ([Foundation](https://developer.android.com/jetpack/androidx/releases/compose-foundation)), and Coil 3.7.0's AAR metadata requires it | **Adopt.** It is what holds back both version pins |
| Text fields | 1.13 deprecates the `value`/`onValueChange` overloads of `BasicTextField` in favor of `TextFieldState` (same page) | **Later.** Move a field when it is next touched |
| R8 | From AGP 9.3, `optimization { enable = true }` turns on code and resource shrinking ([guide](https://developer.android.com/topic/performance/app-optimization/enable-app-optimization)) | **Adopt.** hako has no release configuration at all |
| Splash screen | The system draws it from the theme's window background ([guide](https://developer.android.com/develop/ui/views/launch/splash-screen)) | **Adopt.** hako's launch theme is fixed to light |
| Auth Tab | A browser tab that returns the OAuth redirect through a callback. It supports custom schemes, needs Chrome 137 and falls back to a Custom Tab ([guide](https://developer.chrome.com/docs/android/custom-tabs/guide-auth-tab)) | **Adopt** together with Hardcover's OAuth |
| Glance 1.2.0 | Stable since 2026-08-26, with generated widget previews ([releases](https://developer.android.com/jetpack/androidx/releases/glance)). Its AAR needs only compileSdk 35 | **Skip.** The owner decided against a widget on 2026-12-23 |
| Android 17 | Handoff, Live Update semantic colors, `JobDebugInfo` ([features](https://developer.android.com/about/versions/17/features)) | **Skip.** hako has no ongoing activity to show, and one phone |

## Libraries hako already uses

- **Circuit 0.40.0** is the latest release. Its docs say `remember` keeps a value across recompositions only, while `rememberRetained` also keeps it across the back stack and configuration changes ([presenter docs](https://slackhq.github.io/circuit/docs/presenter/)).
  **Read:** `SearchPresenter` holds the query and results in `remember`, and hako never uses `rememberRetained`. **Inferred:** going back from a result loses the search.
- **Circuit extras:** `circuit-sharedelements` fits design §14 slice 5. `circuitx-adaptive` (new, experimental) shows list and detail side by side on wide screens, so it waits until a tablet matters ([0.40.0](https://github.com/slackhq/circuit/releases/tag/0.40.0)).
- **Behind latest stable:** Ktor 3.6.2 (3.6.3), activity-compose 1.13.0 (1.13.1), Coil 3.6.3 (3.7.0) and Compose BOM 2026.09.00 (2026.12.00). Only the last two wait for SDK 37.1.
- **Roborazzi 1.82.0** (2026-12-13) takes screenshots on the Robolectric setup hako already has ([README](https://github.com/takahirom/roborazzi)). Its support for AGP 9.5 was not confirmed.

## Comparable apps

| App | Stars | Recent direction (sourced from releases) | Idea for hako |
| --- | --- | --- | --- |
| [Kazumi](https://github.com/Predidit/Kazumi/releases) | 46.8k | 2.5.0 shows the user's own rating first on the tracking page | Scores: the most visible field hako leaves out |
| [Mihon](https://github.com/mihonapp/mihon/releases) | 26.5k | Faster backup and restore with less memory; login tokens redacted from logs | hako already keeps tokens out of logs and backups |
| [Aniyomi](https://github.com/aniyomiorg/aniyomi/releases) | 7.9k | Added related entries | hako has these; franchise grouping is the next step |
| [czy0729/Bangumi](https://github.com/czy0729/Bangumi/releases) | 6.4k | Better airing-calendar filters; a failed save keeps the dialog open to retry | Mark tracked titles that air today |
| [Komikku](https://github.com/komikku-app/komikku/releases) | 5.2k | Enabled R8; renews MangaDex sign-in without the browser; reads AniList's error bodies for downtime | Same direction as the release build and Hardcover refresh |

Stars were read on 2026-12-23.

## Considered and not recommended

- **Apollo Kotlin or Navigation 3:** [ADR 0001](../decisions/0001-stack.md)'s reasons still hold.
- **Paging:** the library is hundreds of rows read from Room.
- **Crash reporting or analytics:** there is one user, who can read logcat.
- **MyAnimeList, Kitsu, Trakt:** the plugin registry makes them possible, but the owner has not asked for one.

## Not verified

- Whether search really loses its state on Back. Slice 2 of the plan starts with the failing test.
- How long a pull takes on the phone today, and which build the phone runs.
- Hardcover's OAuth against a registered app.
- The score formats of the three trackers.
