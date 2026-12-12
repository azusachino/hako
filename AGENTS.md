# hako agent instructions

Android-only tracker-sync app in Kotlin.
Read [docs/intent.md](docs/intent.md), [docs/spec.md](docs/spec.md) and [docs/plan.md](docs/plan.md) before changing anything.

## Layout

- `:core`: pure Kotlin/JVM domain, mappings and the merge engine; no Android, no network.
- `:trackers`: Kotlin/JVM Bangumi, AniList and Hardcover clients on Ktor.
- `:app`: Android app (Compose, Circuit, Metro, Room, WorkManager).
- Stack and why: [ADR 0001](docs/decisions/0001-stack.md); sync model: [ADR 0002](docs/decisions/0002-sync-model.md).

Kotlin and Gradle scripts are formatted by ktfmt (the `com.ncorti.ktfmt.gradle`
plugin, **Google style**): `make fmt` rewrites, `make check` verifies.

## Gates

- `make check` before every commit; `make validate` before a PR; `make e2e` when the journey changes (needs `ANDROID_SERIAL`).
- A failing or unexecutable gate is a blocker, never a reason to run an easier check.
- The Android SDK path goes in gitignored `local.properties` (`sdk.dir=...`), never in tracked files.

## Rules

- The spec's sync rules are the contract: a change to one changes `docs/spec.md` in the same commit, with its named test.
- Read each tracker's official API documentation before adding an operation; it, not another client's code, is the source.
- No tokens, account names or personal data in code, tests, fixtures or logs.
- Commits: `<type>(<scope>): <why>`, Conventional Commit types.
- Latest stable dependency versions; a held-back version carries its reason beside it.
