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
| `make check` | Markdown and Kotlin formatting check, `:core` and `:trackers` tests, `:app` unit tests | Every commit |
| `make validate` | `check`, plus Android lint and debug APK and test APK assembly | Before a pull request |
| `make e2e` | The instrumented journey on a device named by `ANDROID_SERIAL` | When the journey changes |

A failing or unexecutable gate is a blocker: say so rather than substituting an
easier check.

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
