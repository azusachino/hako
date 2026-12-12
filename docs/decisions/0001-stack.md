# 0001: Kotlin, Compose, Circuit and Metro, with plain Ktor clients

Status: accepted, 2026-12-12.
The owner asked for Android only and to try newer stacks than hana's.

## Decision

| Layer | Choice |
| --- | --- |
| Language and UI | Kotlin, Jetpack Compose, Material 3 |
| Screen architecture and navigation | Slack's Circuit (presenter plus UI per screen, `Navigator` and `NavigableCircuitContent`) |
| Dependency injection | Metro, with Circuit code generation in `metro` mode (KSP arg `circuit.codegen.mode=metro`) |
| HTTP | Ktor client with kotlinx-serialization |
| GraphQL (AniList, Hardcover) | Query strings over Ktor, parsed with kotlinx-serialization; no code generation |
| Storage | Room (KSP) |
| Background work | WorkManager |
| Tests | JUnit, kotlinx-coroutines-test, Ktor `MockEngine`, Robolectric for Room and Compose, an instrumented journey on an emulator |

Modules:

- `:core` is pure Kotlin/JVM: the domain model, status and unit mapping, the merge engine and the `Tracker` interface.
  It has no Android dependency, so every sync rule is a fast JVM test.
- `:trackers` is Kotlin/JVM: the Bangumi, AniList and Hardcover clients behind `Tracker`.
- `:app` is Android: Room, WorkManager, Metro graph, Circuit screens.

Versions follow the owner's standing rule: latest stable release, no pins held back without a reason beside them.
Slice 1 checks each library's current version and setup against its official documentation.

## Why

- Circuit carries its own navigation stack, so Jetpack Navigation 3 would be a second navigation model; it is not used.
- Circuit presenters are plain functions of state, testable without a device.
- Apollo Kotlin was considered for GraphQL and rejected for v0.1: it needs each API's schema, and Hardcover's schema needs an authenticated introspection, which would put the owner's token into the build.
  Hana shows hand-written query strings are enough for the few operations hako needs.

## Consequences

- A tracker added later implements `Tracker` in `:trackers` and needs no change to `:core`.
- Room and WorkManager are the only places that touch Android storage and scheduling, so the merge engine stays portable.
