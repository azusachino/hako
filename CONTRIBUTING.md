# Contributing to hako

Thanks for looking. hako is an Android app; the domain and the tracker clients are
plain Kotlin/JVM modules, so most of it builds and tests without a device.

## Build

1. Install the pinned tools: `make setup` (runs `mise install`).

2. Put the Android SDK path in a `local.properties` at the repo root. That file is
   gitignored; the SDK path never goes into a tracked file.

   ```properties
   sdk.dir=/path/to/Android/sdk
   ```

3. `./gradlew :app:assembleDebug` builds the debug APK.

`make fmt` rewrites Markdown (`rumdl`) and Kotlin (ktfmt, Google style);
`make check` verifies formatting instead.

## Gates

| Target | Runs | When |
| --- | --- | --- |
| `make check` | Markdown and Kotlin formatting check, `:core` and `:trackers` tests, `:app` unit tests and screenshot verification | Every commit |
| `make screenshots` | Record Roborazzi screenshot baselines under `app/src/test/screenshots/` | After an intentional UI change |
| `make validate` | `check`, plus Android lint, debug APK, test APK, and release R8 assembly | Before a pull request |
| `make release` | Signed, R8-optimized release APK plus `apksigner verify` | Building a release APK |
| `make e2e` | The instrumented journey on a device named by `ANDROID_SERIAL` | When the journey changes |

A failing or unexecutable gate is a blocker: say so rather than substituting an
easier check.

## Screenshot tests

`make check` verifies the 14 Roborazzi baseline images in
`app/src/test/screenshots/` (Home, Collection grid and list, Explore, Search,
Detail and Stats, light and dark) and fails on any missing or changed image.
Diff images (`*_compare.png` and `*_actual.png`) are written to
`app/build/outputs/roborazzi/compare/`, never to a tracked directory.

When you intentionally change a main screen's appearance, re-record the
baselines and commit the updated PNGs in the same commit:

```sh
make screenshots
```

Baseline images are recorded and verified on macOS until another system is shown
to match pixel-for-pixel.

## Release build

Release builds enable R8 optimization and resource shrinking. A checkout without
a signing key still passes `make validate`, while `make release` requires a
signing keystore configured in `local.properties`.

1. Generate a keystore outside the repository and back it up safely:

   ```sh
   keytool -genkeypair -v \
     -keystore /path/to/hako-release.jks \
     -keyalg RSA -keysize 2048 -validity 10000 \
     -alias hako
   ```

2. Add the four signing properties to gitignored `local.properties`:

   ```properties
   hako.release.storeFile=/path/to/hako-release.jks
   hako.release.storePassword=change-me-store-password
   hako.release.keyAlias=hako
   hako.release.keyPassword=change-me-key-password
   ```

3. Build and verify the signed APK:

   ```sh
   make release
   ```

Keep the keystore and its passwords backed up outside the repository. Android
requires updates to an installed app to be signed by the same key; losing the
key means the app can only be updated by uninstalling it first (back up your
library in hako before uninstalling).

## The spec comes first

[docs/spec.md](docs/spec.md) holds the sync rules, and they are the contract. A
change to a rule changes the spec in the same commit, with the test that names it.
Read [docs/intent.md](docs/intent.md) and [docs/plan.md](docs/plan.md) before
changing anything.

## Commits

Conventional Commits, with the why in the message:

```text
<type>(<scope>): <why>
```

Keep one change per commit and keep the gate output honest.

## Tokens and personal data

hako signs in to trackers with credentials you own. No token, account name or
personal data goes into code, tests, fixtures, logs or an issue. When you report a
bug, describe the symptom and leave the token out; see [SECURITY.md](SECURITY.md)
for anything that might be exploitable.
