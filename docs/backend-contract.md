# Voice backend contract

This document defines the normative, implementation-neutral server-to-server contract consumed by the public Paper plugin. The backend is a separate service and is not implemented or hosted by this repository. The private Central Macatuba backend is one possible implementation, not a required provider. Independent operators and third-party developers may implement compatible backends without access to that private repository. Compatibility is determined by this document's HTTP routes, authentication rules, payloads, response semantics, ordering guarantees, and security requirements—not by a vendor identity or a Central Macatuba account.

## Security requirements

- Expose all backend API endpoints over HTTPS.
- Authenticate the Paper server with the configured Bearer token. Use a distinct, high-entropy credential per server installation.
- Bind each credential to its authorized `serverId` and allowed rooms. The token, access-control, and moderation endpoints must validate every requested server/room pair against the authenticated credential; never trust payload fields alone.
- Never return the LiveKit API secret.
- Do not trust public clients to choose arbitrary participant identities, rooms, or server IDs.
- Apply rate limits and audit administrative moderation changes.
- Never log Authorization headers, JWTs, or full response bodies. Audit access denials with the authenticated Paper server identity, player UUID, room, revision, operation ID, and validated `reason` field; do not use the client-supplied reason as a substitute for the authenticated server identity.
- Do not redirect requests to another host.
- Require LiveKit URLs to use WSS. Insecure WS is disabled by default and may only be opted into for loopback local testing with `voice-chat.token-provider.allow-insecure-loopback: true`.

## HTTP route mapping

When using the `centralmacatuba/mcraft` backend, configure the complete endpoint URLs as follows:

| Plugin setting | Backend route |
| --- | --- |
| `voice-chat.token-provider.endpoint` | `POST /v1/voice/token` |
| `voice-chat.access-control.endpoint` | `POST /v1/voice/access-control` |
| `voice-chat.moderation.endpoint` | `POST /v1/voice/moderation` |

The plugin sends requests to the configured URL as-is; it does not append route suffixes.

## Token endpoint

**Request:** `POST <token-provider.endpoint>`

Headers: `Authorization: Bearer <server credential>`, `Content-Type: application/json`, `Accept: application/json`.

Body:

```json
{
  "playerUuid": "00000000-0000-0000-0000-000000000000",
  "username": "Player",
  "serverId": "mcraft",
  "room": "minecraft-survival",
  "forceMuted": false
}
```

Successful response:

```json
{
  "url": "wss://livekit.example.net",
  "room": "minecraft-survival",
  "token": "<short-lived LiveKit participant JWT>"
}
```

The request's `forceMuted` field is a deny-only hint from Paper. The backend must consult its own persisted moderation state and must never let `forceMuted=false` override a stored mute. Compute the effective mute as the persisted policy OR the request hint. The backend may therefore return `canPublish=false` even when the local hint is false. The plugin rejects a token that grants publishing when the local hint is true, but does not reject a stricter backend decision.

The JWT must use HS256; set `sub` to the exact Minecraft UUID and `video.room` to the requested room; grant `video.roomJoin=true` and `video.canSubscribe=true`; set `video.canPublish=true` only when the effective mute policy allows publishing; and expire within `max-lifetime-seconds` (keep this at 600 seconds or less). The `exp` claim must be an integer NumericDate. `nbf` is required for LiveKit token-revocation compatibility. It must be an integer NumericDate and must not be more than 60 seconds in the future to account for clock skew. Require `exp > nbf`, and ensure `exp - nbf` does not exceed `max-lifetime-seconds`; checking only the remaining lifetime from the current clock is insufficient.

LiveKit refreshes access tokens for connected clients, so an active client may hold a server-refreshed token rather than the original join token. On LiveKit Cloud, permission updates and participant removal revoke tokens using the `nbf` timestamp; the default cutoff includes a one-minute clock-skew buffer, and revocation remains effective for 10 minutes. On self-hosted LiveKit, permission updates affect connected participants and revoke publishing (which unpublishes existing tracks), but do not invalidate already-issued or refreshed tokens for future reconnects. A short initial TTL alone is therefore not an immediate-revocation guarantee. Enforce admission policy in the backend and do not issue new tokens after access is revoked. See the [LiveKit token and grant documentation](https://docs.livekit.io/frontends/reference/tokens-grants/) and [participant management documentation](https://docs.livekit.io/intro/basics/rooms-participants-tracks/participants/).

The plugin decodes and validates claims but does not cryptographically verify the JWT signature. Signing and signature trust remain the responsibility of the trusted backend and LiveKit.

## Proximity and subscription privacy

The `nearby` list sent by the Paper plugin is client-side presentation guidance, not an authorization or privacy boundary. A modified or malicious client can ignore the list and attempt to subscribe to any participant in the same LiveKit room when its token grants `canSubscribe=true`. Do not treat proximity filtering in this plugin as protection against eavesdropping. If participant-to-participant audio privacy is required, the backend/LiveKit integration must enforce per-participant track subscription permissions server-side and test that unauthorized subscriptions are rejected. That enforcement is outside this plugin repository's current scope.

## Access-control endpoint

**Request:** `POST <voice-chat.access-control.endpoint>`

Use the same server authentication and content headers as the token endpoint.

Body:

```json
{
  "playerUuid": "00000000-0000-0000-0000-000000000000",
  "serverId": "mcraft",
  "room": "minecraft-survival",
  "source": "paper-permission",
  "allowed": false,
  "reason": "permission-revoked",
  "revision": 7,
  "operationId": "22222222-2222-4222-8222-222222222222"
}
```

The plugin also sends `Idempotency-Key: <operationId>`. The `reason` field is a bounded audit value supplied by the Paper plugin (for example `permission-granted`, `permission-revoked`, `permission-missing`, `player-quit`, `startup-recovery`, `shutdown-recovery`, `permission-sync-retry`). Internal recovery markers for legacy state are never sent as-is: they are re-issued as `startup-recovery` or `shutdown-recovery` with a higher revision. The backend must validate and persist this reason with the operation, the authenticated Paper server identity, the player UUID, the room, and the revision; it must not trust `serverId` in the payload as the authenticated identity. The `paper-permission` source represents the player's current eligibility to use voice chat: the player is online on this Paper server and has `mcraftvoice.use`. The plugin sends `allowed=false` both when that permission is revoked and when the player quits, and sends `allowed=true` before provisioning a token after a permitted player enables voice chat. The backend must keep this source separate from moderation, account, and administrative policies: `allowed=true` clears only this source's denial and must never override another active deny.

The backend must authenticate the Paper server and apply an atomic, monotonic revision check scoped by `(authenticatedServerId, room, playerUuid, source)`. Look up an existing operation ID before stale-revision rejection. If the operation is already complete and still represents the latest effective state, return its stored result. If it was recorded but reconciliation is still pending, resume/retry that reconciliation without creating another logical mutation, and return 2xx only after the latest effective state is confirmed. Reuse with a different payload is rejected with `409 Conflict`, as is a stale revision that is not an identical replay of the latest operation; the plugin treats `409` (like other permanent `4xx`) as non-retryable, keeps the durable operation pending, and blocks admission until an operator resolves it. Persist the permission-source state and accepted revision durably before returning success. A stale revision must not overwrite a newer permission state.

For `allowed=false`, the backend must persist the admission denial, disconnect/revoke the currently connected LiveKit participant, and prevent token issuance and reconnection while this source remains denied. Return 2xx only after the denial is durable and the LiveKit revocation/disconnect has been accepted and reconciled. If the backend cannot confirm this, return non-2xx. For `allowed=true`, return 2xx only after the source-specific allow state is durable; the token endpoint must still evaluate all other policy sources before issuing a token.

**Access changes and token issuance must share one admission-control authority and be serialized or fenced per server/room/player.** If a revocation wins, a token request that starts later must be denied. If token issuance is already in flight when revocation wins, the backend must ensure that its result cannot restore access: revoke/disconnect any resulting participant and reconcile the latest denied state before acknowledging the revocation. This requirement applies to LiveKit Cloud and self-hosted deployments; their token-refresh/reconnect semantics differ, so self-hosted deployments must enforce the persisted admission denial even when an already-issued JWT remains cryptographically valid.

The plugin sends `allowed=true` and waits for its 2xx acknowledgement before requesting a voice token. On permission loss, it invalidates pending local token requests and sends `allowed=false` with a higher durably persisted revision. A late acknowledgement for an older grant is ignored locally, but the backend revision/fencing contract remains the authority for remote ordering.

The plugin polls permission changes independently from proximity updates. For backend HTTP failures, automatic retries are limited to transport/unknown-outcome failures (including non-HTTP failures, which the plugin cannot classify) and HTTP `408`, `425`, `429`, or `500`-`599`; `1xx`, redirects (`3xx`), other `4xx` (including `409`), and statuses above `599` are treated as permanent and are not retried automatically. The durable operation remains pending and voice admission remains blocked until an operator resolves the backend response. Automatic retries are capped at eight retries after the initial dispatch, per operation counter and process (live permission sync and recovered denials count separately; counters reset on restart), with the durable pending record retained for later recovery. A failed live grant sync is retried as a new denial (`allowed=false`, reason `permission-sync-retry`) with a new revision and operation ID, not as a replay of the original grant; a recovered denial is first re-issued with a higher revision, a new operation ID, and reason `startup-recovery`/`shutdown-recovery`, and its subsequent retries preserve that revision, operation ID, and reason. The same retry taxonomy applies to the moderation endpoint: permanent failures keep the pending operation durable and admission blocked until an operator resolves them or a newer operation supersedes them. `voice-chat.access-control.permission-check-interval-ticks` defaults to 20 ticks and is clamped to 1..200 ticks; the observed revocation delay can therefore be up to this interval plus backend processing time. If the access-control endpoint is not configured, only local/pending plugin state is invalidated and remote participant revocation is **not guaranteed**.

The plugin stores this revision counter in its durable local state file (`state.yml` in the plugin data folder), not in `config.yml`. It also keeps a durable local list of possibly granted participants and a pending-denial outbox: a grant is recorded before dispatch, a denial remains queued until a 2xx acknowledgement, and startup replays outstanding denials before new sessions are provisioned. On plugin shutdown/reload, known grants are queued and denial requests are attempted; if the process exits before acknowledgement, startup reconciliation retries them with a higher revision. This is best-effort remote cleanup backed by durable retry, not a guarantee that the backend is reachable during shutdown. As with moderation, one active writer per `serverId` is assumed; multiple active instances sharing a server ID require a shared revision allocator.

## Moderation endpoint

**Request:** `POST <voice-chat.moderation.endpoint>`

Use the same authentication and content headers as the token endpoint.

Body:

```json
{
  "playerUuid": "00000000-0000-0000-0000-000000000000",
  "serverId": "mcraft",
  "room": "minecraft-survival",
  "muted": true,
  "revision": 42,
  "operationId": "11111111-1111-4111-8111-111111111111"
}
```

The plugin also sends `Idempotency-Key: <operationId>`. The revision is allocated monotonically and persisted locally before dispatch. A skipped revision is harmless; a revision must never be reused for a different operation.

Return a 2xx status **only after effective enforcement is confirmed**: the mute policy is durably stored, the LiveKit permission reflects the requested revision (or a newer accepted revision), and all older in-flight effects have completed and been reconciled so none can later overwrite that state. Persisting an outbox event or merely accepting/scheduling a LiveKit request is not enough for 2xx. If the backend cannot confirm effective enforcement, return a non-2xx response; the plugin treats every 2xx as completed enforcement and updates its local mirror, while it leaves the mirror unchanged on every non-2xx response. Return `409 Conflict` for a stale revision (or an operation-ID/revision reuse with a different payload).

The backend must first look up an existing `operationId` in its idempotency record. For an identical payload, return the stored result only when the operation is complete and still reflects the latest effective state; if reconciliation is pending, resume it without creating another logical mutation and return 2xx only after confirmation. Only a previously unseen operation proceeds to the revision comparison. Reuse with a different payload is rejected. It must implement an atomic compare-and-set per `(authenticatedServerId, room, playerUuid)`:
1. validate that the authenticated server may manage the supplied server ID and room;
2. persist the policy by server, room, and participant UUID together with the highest accepted revision and operation ID;
3. accept a mutation only when its revision is strictly greater than the stored revision, then atomically persist the revision, operation ID, and desired mute state before applying LiveKit effects;
4. reject a lower revision without changing the stored policy or LiveKit permissions, even if that HTTP request arrives after a newer mutation;
5. if the same operation ID and revision are received again with the identical payload, return the original operation result without applying a second logical mutation; however, do not return 2xx until the latest accepted revision/state is effectively reconciled in LiveKit. Reject reuse with a different payload;
6. update connected participants so `canPublish=false` when muted and restore the intended permission when unmuted;
7. apply persisted policy to future tokens, including after reconnects.

The revision check and policy write must be one atomic database transaction or equivalent compare-and-set operation. Do not implement the check as a separate read followed by an unconditional write.

**Ordering the LiveKit side effects is a separate requirement from ordering database writes.** A stale LiveKit API call can finish after a newer mutation and leave the participant in the wrong effective state even when the database contains the newest revision. The backend must therefore:
- serialize LiveKit mutations per `(authenticatedServerId, room, playerUuid)`, or use an equivalent fencing/reconciliation design;
- persist the desired state and revision before scheduling the external effect;
- before applying a queued effect, compare it with the latest accepted revision and skip obsolete work;
- account for an already in-flight older LiveKit request: after it completes, re-read the latest persisted revision/state and reconcile LiveKit to that state before the per-participant worker is considered caught up;
- never allow completion of an older operation to become the final effective LiveKit state after a newer revision has been accepted;
- test deliberately delayed/out-of-order LiveKit API completions, not only out-of-order HTTP arrival or database writes.

A database transaction plus an asynchronous outbox alone is not sufficient unless the worker also provides per-participant serialization/fencing and reconciliation after in-flight calls. For this plugin contract, every 2xx response **MUST** mean that the effective LiveKit state has been reconciled to the requested revision or a newer accepted revision, and that no older in-flight operation can still overwrite it. The plugin does not parse a separate pending/accepted status; it treats any 2xx as completed enforcement. A response that confirms only outbox persistence must be non-2xx under this contract. Supporting a weaker asynchronous acknowledgement would require a separate API response contract and corresponding plugin changes.

The current plugin stores its revision counter in its durable local state file (`state.yml` in the plugin data folder), so each `serverId` must identify one installation with a single active writer. If multiple active instances share one `serverId`, they must use a shared revision allocator; independent local counters are not sufficient.

### Timeout and unknown outcomes

A client timeout does not prove that the backend rejected or rolled back a mutation. Before dispatch, the plugin persists the pending moderation operation in `state.yml`; after a timeout, uncertain response, local persistence failure, or process restart, it retries the *same logical operation* with the exact same operation ID, revision, and payload, using bounded exponential backoff. A newer command allocates a larger, durably stored revision and a new operation ID, superseding the older pending operation. If the older request is still running or arrives late, the backend must reject it after a higher revision has been accepted. If the older request actually committed first, the later higher revision supersedes it. Never retry an operation with a new operation ID at the same revision.

The per-player queue in the plugin only serializes local dispatch. The backend compare-and-set is the authority that prevents stale remote writes across timeouts, retries, and reconnects.

A client-side `forceMuted` hint is not enforcement. The LiveKit participant permission is the enforcement boundary. If the participant is offline, persist the policy and ensure the next token has publishing disabled.

When `mcraftvoice.use` is revoked or the player quits, the plugin immediately invalidates local active/pending session state. If `voice-chat.access-control.endpoint` is configured, it also sends a revisioned `allowed=false` update to request remote admission revocation. The actual LiveKit disconnect and reconnect denial are guaranteed only when the backend implements the ordering, fencing, and reconciliation requirements above; the plugin cannot independently prove that remote enforcement has completed. Without the endpoint, revocation is local only. The upstream protocol still has no server-to-client disable action, so do not describe local cleanup alone as immediate remote revocation.

## Operations

Use one backend credential per Paper server, keep LiveKit API credentials only in the backend secret store, restrict administrative capability to required rooms, and test token issuance, mute, unmute, reconnect, and restart against a non-production room before deployment.
