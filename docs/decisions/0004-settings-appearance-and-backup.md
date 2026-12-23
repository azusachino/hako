# 0004: Preset color schemes, settings in DataStore, and backups that carry no token

Status: accepted, 2026-12-12.
The four choices inside the owner's v0.2 settings decisions that ADR 0001's stack does not settle.

## Context

v0.2 gives hako a Settings tab, with the appearance, the library display, the sync schedule, the trackers, backup and restore, and about ([the criteria](../spec.md#v02-settings)).
ADR 0001 chose the stack for syncing and left the look at "Material 3 with dynamic color" (AC-35); it says nothing about where a preference lives, nothing about the shape of a file that leaves the device, and nothing about what a backup must leave out.
The owner settled the behavior on 2026-12-12; the questions below are the parts of that behavior a later slice would otherwise decide by accident.

## Decision

### The default look is one of the app's own presets, and dynamic color is one choice among them

Settings → Appearance offers at least six presets. Each preset is one seed color and the pair of Material 3 tonal palettes derived from it, light and dark, built with `lightColorScheme`/`darkColorScheme` over a seeded `ColorScheme`; the theme mode is Light, Dark or System, and a *Pure black* toggle replaces the dark surfaces' tones with `#000000`.
*Dynamic (wallpaper)* uses `dynamicLightColorScheme`/`dynamicDarkColorScheme` and is offered only on Android 12 and later (API 31).
The default is a hako preset, never Dynamic, with the mode at System, so a device in dark mode opens hako dark.
The choice reaches the running composition without a restart.

### Settings are DataStore preferences, not Room rows

Preferences live in a DataStore of their own, with a default declared beside each key and read as a `Flow` by the screens and by the Library.
Settings are not domain state: they are not synced, not sent to a tracker, and not written by the merge engine, so they stay out of Room's schema and out of the version migrations that Room's schema carries.
[DataStore](https://developer.android.com/topic/libraries/architecture/datastore) is the Android-recommended replacement for `SharedPreferences`: it is transactional, it exposes changes as a `Flow`, and it does not block the main thread on a write.

### The backup file is versioned JSON, and it carries no credential

A backup is one UTF-8 JSON document:

```text
{ "format": "hako-backup", "version": 1, "createdAt": "<UTC ISO 8601>",
  "data": { "items": [...], "links": [...], "outbox": [...], "inbox": [...], "settings": {...} } }
```

`format` names the document so a restore can refuse a file that is not hako's, `version` is the rule: a file newer than the app's is refused with a message and the library is left untouched, an older one is migrated forward on read, and the migration lives beside the format in `:core` so it is a JVM test.
`data` holds the library items, their links and statuses, their progress, the owed writes, the inbox and the settings.

The document never holds a token, a client secret, a refresh token or an account name: those are credentials and identity, they stay in the token store, and the store stays excluded from Android's backup (AC-4).
The two ways a secret could leak into a file are closed on purpose rather than by a serializer's default: the backup model has no field for a credential, and the settings it copies are the preferences, which hold none.

### Hardcover's token page is an assumption, not a finding

*(Superseded on 2026-12-23 by [ADR 0006](0006-hardcover-oauth.md): Hardcover's API documents OAuth 2.1 authorization code + PKCE, so Hardcover moves to browser sign-in.)*

hako's reading of Hardcover's API is that it issues personal tokens, with no OAuth flow to send the user to a browser page for.
That reading has not been confirmed against Hardcover's current documentation, so the spec records it as the assumption behind AC-40: Hardcover keeps "Get a token" plus a paste, while Bangumi's and AniList's token fields go away (AC-3).
If Hardcover's documentation turns out to describe an OAuth flow, Hardcover's sign-in moves to the browser and both criteria are amended; nothing else in the backup or settings design depends on it.

## Why

- A preset picker keeps the app recognizably hako on every device, which dynamic color cannot do: on Android 12 and later, wallpaper color makes two phones running the same build look unrelated, and before Android 12 the icon-palette fallback was a second, differently derived palette.
  Offering Dynamic as one choice keeps the feature for the owner who wants it without making it the identity.
- Presets are cheap to add and cheap to test: a seed color in, two color schemes out, asserted in a Robolectric test, so "at least six" is a list rather than six hand-tuned sheets.
- DataStore keeps the settings out of the sync contract. Room is where the merge engine's state lives, and every Room change is a schema version with a migration test; preferences have no such history, and putting them beside the library would make every settings key a migration.
- The version rule is what makes restore safe to offer at all. Without it, an older build reading a newer file silently drops fields, which is indistinguishable from data loss; refusing a newer file and migrating an older one makes the failure visible in the direction the app cannot repair.
- Leaving credentials out of the file is a boundary, not a filter: a backup is meant to be copied to a laptop, a cloud folder or another phone, which is exactly where a token must not go. The token store already has its own exclusion for Android's backup (AC-4), and the file follows the same rule.
- Recording the Hardcover assumption in an ADR, rather than stating it as fact in the spec, is what lets a later round correct it without re-deciding anything else.

## Consequences

- A seventh preset is one seed color and one name; the appearance slice's test list grows by one case, and nothing else changes.
- Theme mode, preset and Pure black are read before the first composition, so a cold start does not flash the default scheme.
- A restore replaces the local library and does not touch a tracker: the outbox travels in the file, so a restored device's owed writes drain on its next pull, and rule 11 still forbids deleting anything remotely.
- Restoring a backup onto a device signed in to different accounts leaves the links intact and their writes to the new accounts; the owner's confirm dialog is the only guard, which is accepted for a personal app.
- The auto backup worker keeps the last N files by name, so N is a retention bound rather than a schedule: a failed run keeps the older files instead of nothing.
- If Hardcover gains an OAuth flow, AC-3 and AC-40 are amended and the trackers list gains a browser sign-in for a third tracker; the backup format, the settings store and the theme picker are unaffected.
- A backup written by an older version is migrated on read, so every format change owes a migration test; `format` and `version` are the only fields a reader may rely on across versions.
