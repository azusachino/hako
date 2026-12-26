# 0006: Hardcover signs in with OAuth 2.1 authorization code + PKCE

Status: accepted, 2026-12-23.
Corrects the assumption recorded in [ADR 0004](0004-settings-appearance-and-backup.md#hardcovers-token-page-is-an-assumption-not-a-finding).

## Context

ADR 0004 kept a pasted personal access token for Hardcover (AC-40) because hako had not yet checked whether Hardcover offered OAuth.
Hardcover's official [OAuth documentation](https://github.com/hardcoverapp/hardcover-docs/blob/HEAD/src/content/docs/api/OAuth.mdx) documents a standard OAuth 2.1 authorization code flow with mandatory PKCE S256 for public native clients, with no client secret:

- Authorize endpoint: `https://hardcover.app/oauth2/authorize`
- Token endpoint: `https://api.hardcover.app/oauth2/token`
- Revoke endpoint: `https://api.hardcover.app/oauth2/revoke`
- Issuer (`iss` parameter, RFC 9207): `https://api.hardcover.app`
- Access tokens last one week; refresh tokens last six months and **rotate on every use**, with replay detection that revokes the entire token chain if a refresh token is spent twice.

The owner registered hako as a public native Hardcover OAuth app (*Mobile, desktop, or CLI*, Device Authorization Grant disabled) with redirect `hako://hardcover-auth` and scopes `read:me:content read:catalog read:library write:library offline_access` (v0.5 D3).

## Decision

### Hardcover uses authorization code with PKCE S256 and no client secret

hako reads the public `client_id` from gitignored `local.properties` as `hako.hardcover.clientId` via `BuildConfig`, the same way AniList's client id is wired.
No client secret exists or is sent.
Each sign-in attempt generates a fresh `SecureRandom` PKCE `code_verifier` (43–128 characters, S256-hashed to `code_challenge`) and `state`, both scoped to that single attempt and dropped as soon as a redirect is read.
On redirect to `hako://hardcover-auth`, hako requires a pending attempt, an exact `state` match, `iss == "https://api.hardcover.app"`, and a non-blank `code` before calling the token endpoint; malformed percent-encoding in any redirect query or fragment reads as `Missing` rather than throwing.
As for Bangumi (AC-39), `viewer` must accept the returned access token before anything is written to `TokenStore`, and sign-in validation asks Hardcover's `viewer` directly with that exact candidate token once (never refreshing or substituting an already stored token).
Saving a new Hardcover sign-in replaces the stored access token and grant (or deletes any older grant for a pasted token) atomically under a short-lived store lock before `repository.signIn` enqueues any drain.

### Serialized refresh, durable write order, and non-cancellable completion

Because Hardcover revokes the whole token chain on refresh-token reuse, refresh in `HardcoverSession` enforces three invariants:

1. **Single-flight serialization:** one refresh at a time across every caller (UI reads, background pull, outbox drain) behind a `Mutex`. A caller that waited re-reads the store and uses the pair the first caller saved.
2. **Store before use & stale-refresh drop:** the rotated refresh token and expiry reach disk (`TokenStore.saveGrant`) **before** the new access token is written and used for any API request. A short-lived store lock (never held across network I/O) tracks a generation counter bumped on every sign-in and sign-out: if sign-out or a newer sign-in occurred while a refresh was in flight, the refresh drops its stale answer without writing to disk and revokes the newly rotated refresh token best-effort.
3. **Non-cancellable receive and store:** receiving the token endpoint's response and writing the rotated pair to disk run under `NonCancellable`, so a WorkManager worker stopped mid-refresh never drops a rotated token that Hardcover already issued.

### Transient refresh failures retry later instead of signing out immediately

`docs/plan.md`'s v0.5 risk note originally suggested never retrying a refresh whose answer may have been lost, to avoid triggering replay revocation.
This ADR replaces that note with a simpler rule: on a transient refresh failure (offline, 5xx, 429), hako **changes nothing**, keeps using the current access token while it still works, and tries refreshing again later.

The reasoning is symmetric:

- If the request never reached Hardcover (the common case when offline or timed out), the stored refresh token is still valid and the next attempt succeeds seamlessly without interrupting the owner.
- If the answer was lost *after* Hardcover rotated the token, the next attempt is rejected by Hardcover's replay detection, deletes the grant, and marks Hardcover signed out under rule 10 with owed writes preserved — which asks the owner to sign in again, no worse than forcing an immediate sign-out on the first transient error.

### Rejected refresh, sign-out revocation, and pasted-token transition

- A refresh rejected by Hardcover (401 or 4xx) deletes the stored grant and surfaces `Unauthorized`, so rule 10 marks Hardcover signed out while keeping its owed writes.
- Signing out deletes the local access token and grant first under `NonCancellable` (without waiting on any in-flight refresh), then calls `POST https://api.hardcover.app/oauth2/revoke` best-effort with a bounded timeout so the session leaves Hardcover's Authorized Apps list without stalling or blocking local sign-out when offline or when the user leaves the screen.
- An already pasted personal access token has no stored grant, so nothing tries to refresh it and it keeps working until it expires. Browser sign-in is the primary action; pasting stays as a secondary action until the owner's live check confirms OAuth against the live service, after which AC-40's paste fallback is removed.

### 2026-12-26: Bangumi shares these guarantees

Bangumi's sign-in had four of the races this ADR closes for Hardcover ([hako#82](https://github.com/azusachino/hako/issues/82)).
The tracker-neutral half of `HardcoverSession` is now `RotatingGrant`, which both sessions use, so the three invariants above, the generation-checked sign-in and sign-out, the exact-candidate `viewer` check and the transient-failure rule hold for Bangumi too.
One difference: Bangumi documents no revoke endpoint, so a signed-out or dropped Bangumi token is only forgotten, never revoked.
One Bangumi behaviour changes: after a 401, a transient refresh failure now surfaces the transient failure instead of the 401, so it no longer signs the owner out.

## Why

- PKCE S256 with a public client requires no secret in the APK, avoiding the compromise ADR 0003 had to accept for Bangumi.
- Checking `iss` alongside `state` closes OAuth mix-up attacks (RFC 9207) at negligible cost.
- Reusing `TokenStore`'s existing backup-excluded `tokens/` directory (`hardcover` and `hardcover.grant`) keeps refresh tokens out of Android backups without new storage plumbing.
- Letting transient refresh failures retry later avoids spuriously signing the owner out on every flaky mobile connection while degrading cleanly to a normal re-sign-in if a rotation response was genuinely lost in flight.

## Consequences

- AC-3 and AC-40 are amended and AC-83 specifies Hardcover's OAuth sign-in, refresh, and revocation contract.
- A checkout without `hako.hardcover.clientId` still builds and passes `make validate`; the browser sign-in button is disabled and names the missing property.
- After the owner confirms live OAuth sign-in on a phone, the secondary paste action in AC-40 is retired so all three trackers sign in through the browser only.
