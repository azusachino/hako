# 0003: Coil 3 loads covers, and the Bangumi OAuth client ships in the APK

Status: accepted, 2026-12-12.
Two v0.2 additions that ADR 0001's stack does not cover.

## Context

v0.2 shows a cover for every item ([the v0.2 scope](../intent.md#v02-scope)), and Bangumi's sign-in moves from a pasted token to the browser (AC-3, AC-39).
ADR 0001 chose a stack without an image loader, and Bangumi's [How to Auth](https://github.com/bangumi/api/blob/master/docs-raw/How-to-Auth.md) requires a client secret at the token exchange, which a phone app cannot keep.

## Decision

### Coil 3 loads cover images

A cover is a URL a tracker hands over with a search result or a collection entry; the app renders it with Coil 3's `AsyncImage`, with a placeholder until it loads and a content description for the title.
The version is the latest stable release at the time of writing (3.7.0); slice 9 re-checks it against [Coil's documentation](https://coil-kt.github.io/coil/) before adding it.
Coil 3 ships networking as a separate artifact, so the app adds `coil-compose` and one network artifact; the OkHttp one reuses the engine hako already brings in through Ktor.

### Bangumi's OAuth client id and secret are read from untracked build properties

Bangumi supports only the authorization code grant, and the code exchange requires `client_id` and `client_secret`; there is no public-client or PKCE-only variant.
So the secret is compiled into the app, read at build time from the untracked `local.properties` as `hako.bangumi.clientId` and `hako.bangumi.clientSecret`.
Neither value enters the repository, a test, a fixture or a log; a checkout without them still builds, and only Bangumi's sign-in needs them.
The registered redirect is `hako://bangumi-auth`.

A Bangumi access token expires after `expires_in` (one week in the documented response), so the store keeps the `refresh_token` beside it and renews on a 401 before reading rule 10's signed-out state.

## Why

- Coil 3 is Compose-first and needs only Kotlin, coroutines and Okio, which the app already has; it fits R8 shrinking, and its memory and disk caches spare the tracker APIs repeated cover requests.
  Glide and Picasso are the alternatives and are built around views rather than Compose; Coil 3 is also the current Coil release, so no migration is owed later.
- Keeping covers in the app leaves `:core` and `:trackers` returning URLs only, as ADR 0001 asks: `:core` stays free of Android, and a client test never decodes an image.
- The client secret has to ship because of how Bangumi's OAuth works, not because of a shortcut: putting it on a server would break the intent's "no server, no hosted component".

## Consequences

- Anyone who unpacks the APK can read the client id and secret and use them as the client. For a personal app whose only user is the owner this is accepted: the secret reaches nothing without the user's consent in Bangumi's browser page, and revoking the app in Bangumi's settings or rotating the secret limits the damage.
- Rotating the secret means rebuilding and reinstalling the APK, and the redirect `hako://bangumi-auth` must stay registered at <https://bgm.tv/dev/app>.
- GitHub's secret scanning and hako's own `git grep`-style checks would surface a committed secret; the build reads it only from `local.properties`, which `.gitignore` already excludes.
- OAuth tokens expire, which v0.1's long-lived personal access tokens never did: refresh is new code (AC-39), and a rejected refresh follows rule 10 and marks Bangumi signed out while its owed writes stay.
- Coil is a dependency ADR 0001 did not list; the stack table there gains an image-loading row rather than a second decision.
- Covers and titles stay display data: no image, title or relation is ever written to a tracker, so the sync contract is unchanged.
