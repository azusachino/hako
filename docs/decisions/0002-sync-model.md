# 0002: The local log is the source of truth, synced through an outbox and a merging pull

Status: accepted, 2026-12-12.
The rules themselves live in [the spec](../spec.md#sync-rules); this record says why they are shaped this way.

## Context

The owner logs progress by hand for activity on platforms that track nothing, and still edits trackers' websites now and then.
So the app must push to several trackers and also pull changes back, without a server.

## Decision

- The app's own log is the source of truth, and each tracker gets copies through a per-link outbox, as in hana and kazumi.
- Progress merges by maximum and never lowers a tracker, except through an explicit *correct progress* action.
- Status merges by the later change: the remote entry's update time against the local `statusChangedAt`.
- A pulled change fans out to the other trackers; a per-link `confirmed` state stops echoes.
- Deletions do not propagate in v0.1.

## Trade-offs

- Maximum-wins progress cannot undo a mistaken +1 on its own; *correct progress* is the escape hatch, and it writes exact values deliberately.
- Comparing a remote update time with the device clock is wrong when the clock is far off; for one user on a phone with network time this is accepted, and a remote status equal to `confirmed` never counts as a change, which bounds the damage.
- Not propagating deletions avoids losing a list entry to a mistaken tap, at the cost of a *missing* marker the owner clears by hand.
