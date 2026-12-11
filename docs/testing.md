# Automated and manual integration test plan

## Automated Paper lifecycle integration tests

The Gradle test suite includes MockBukkit-based integration tests. They boot a simulated Paper server, load the actual plugin from its descriptor/resources, verify that the plugin remains enabled when optional backend configuration is absent, and dispatch both `/mcraftvoice status` and its `/mwcvoice` alias. These tests run in CI with `./gradlew test`.

MockBukkit is not a real Paper server and does not implement the Minecraft Web Client, a production token backend, or LiveKit/WebRTC. Passing these tests proves only the tested plugin lifecycle and command-registration behavior. Use the manual end-to-end plan below for interoperability validation.

## Automated HTTP provider contract tests

The token and moderation HTTP providers are tested through an injected JDK `HttpClient` boundary stub. These deterministic tests cover successful responses, authentication/request metadata, non-2xx responses, redirects being treated as failures (without a second request), connection failures, request timeouts, unexpected token rooms, and oversized token responses. They verify provider behavior without depending on external services.

The `ModerationRevisionContractTest` is a small in-memory model of the documented backend contract; it does not execute production backend code and must not be treated as evidence that a deployed backend enforces compare-and-set or LiveKit fencing. These are HTTP-client boundary tests, not TLS/socket interoperability tests. The providers still require HTTPS endpoints in production, and the real backend/LiveKit integration remains part of the manual end-to-end plan.

## Automated proximity correctness and scale checks

The spatial-index tests include deterministic sparse and dense workloads:

- 10,000 widely distributed positions verify that a sparse query inspects only the relevant grid neighborhood rather than the full population.
- 10,000 seeded random positions and 100 queries verify that every player within the horizontal hearing radius is present in the candidate set, including negative coordinates and cell boundaries.
- A 1,000-player dense cluster verifies that dense buckets retain all candidates for the caller's exact 3D distance filtering.

These are deterministic correctness and candidate-pruning regression tests, not wall-clock benchmarks. They do not establish a particular Paper TPS/MSPT or prove performance under a real server workload. Dense clusters can still require examining many candidates.

## Real-server performance profile

After the backend/client end-to-end path is available, profile a real Paper server with representative populations of 10, 50, 100, and 200 connected players. For each population, record both a spread-out world and a dense same-area cluster, plus players split across multiple worlds. Use Paper's available profiler/timing facilities (for example, Spark where installed) and record:

- Paper build, Java version, plugin commit, player count, and test duration.
- Server TPS and MSPT before and during the voice proximity workload.
- CPU and memory usage, plus the measured duration/frequency of the proximity task when the profiler exposes it.
- Number and encoded size of nearby updates, including the 128-player cap.
- Whether movement, world changes, joins, and quits cause stale or repeated updates.

Do not treat synthetic index tests as a substitute for this profile. Avoid production credentials and real player data in test evidence.

# Manual integration test plan

This checklist describes tests that require a real Paper server, a compatible Minecraft Web Client build, the trusted backend, and a non-production LiveKit room. Passing unit tests does not establish end-to-end compatibility.

## Test environment

- Paper 1.21.11 and Java 21.
- Plugin built with `./gradlew clean test build`.
- Use the upstream [zardoy/minecraft-web-client v2.3.0 release](https://github.com/zardoy/minecraft-web-client/releases/tag/v2.3.0), pinned to release commit `637b62f9086d8d33844e7562d1e23a4b5ca408bb`. This release includes the official LiveKit voice-chat integration introduced by commit `f1c8a0c0af55eff26febe9c577dbeb61f3a13811`. Do not use an unpinned `next` build for acceptance evidence.
- The client registers `minecraft-web-client:voice-chat` with two signed-i16 strings (`action`, `json`), sends `enable`/`disable`, and consumes `available`, `config`, and `nearby`. The plugin `config` payload must provide `url`, `room`, `token`, `identity`, `hearingRange`, and `moderated`; `nearby` must provide `players` and `forceMuted`. Verify these fields against the pinned client source before running the manual tests.
- Record both the release tag and full commit SHA in the evidence. A source review or protocol bot is not a substitute for running the released browser client and confirming microphone permission, LiveKit connection, and bidirectional WebRTC audio.
- A backend implementing [the token and moderation contract](backend-contract.md).
- A dedicated non-production LiveKit room.
- A test account with `mcraftvoice.use` and an operator account with `mcraftvoice.moderate`.

## Protocol and lifecycle

- Join the server and verify that `available` is sent after the client registers the channel.
- Enable voice chat and verify that `config` contains the expected WSS URL, room, player UUID, hearing range, and short-lived token.
- Verify that the client joins the expected LiveKit room and that audio travels over WebRTC, not Minecraft plugin messages.
- Disable voice chat and verify that the server removes the active session.
- Disconnect while token issuance is pending; verify that no late response creates an active session.
- Reconnect and verify that the player can request a fresh session.
- Remove `mcraftvoice.use` from a connected player while a voice session is active; verify that the server removes its local session on the next permission poll and no further `nearby` updates are sent for that player. The current upstream protocol has no server-to-client disable action; this does not by itself disconnect an already connected LiveKit participant.
- Remove `mcraftvoice.use` while token issuance is pending; verify that the pending request is invalidated and a late response cannot create a session.

## Proximity

- Two players in the same world and inside the configured hearing range appear in each other's `nearby.players`.
- Players outside the range or in different worlds do not appear.
- Moving across the range boundary updates the list.
- Leaving the server removes the player from subsequent proximity lists.
- Unchanged proximity data is not repeatedly transmitted.
- With more than 128 eligible nearby players, confirm the plugin sends a bounded deterministic subset and never exceeds the signed-i16 protocol string limit.
- Verify that a failed proximity encoding/send is retried on a later tick rather than being cached as successfully delivered.

## Access-control synchronization

These checks require the access-control endpoint described in the backend contract:

- Configure the access-control endpoint and verify the status command reports remote participant revocation as configured.
- Enable voice chat for a permitted player; verify the plugin sends `allowed=true` and does not request a token until the backend acknowledges the permission-source update.
- Disable voice chat or unregister the client channel; verify the plugin sends a higher-revision `allowed=false` with reason `client_disabled`, and a later enable sends a new higher-revision grant before requesting a token.
- Revoke `mcraftvoice.use` from an active player; verify local session/proximity state is invalidated on the next permission poll (default 20 ticks), then verify the backend receives a higher-revision `allowed=false` operation and disconnects the LiveKit participant.
- Revoke permission while both the permission grant and token request are pending. Delay the older grant response; verify the plugin never sends a token after local permission loss and the backend's revision/fencing logic leaves the latest deny effective.
- Quit the Paper server while voice chat is active; verify the plugin sends `allowed=false` so a stale LiveKit participant cannot reconnect after leaving the game server.
- Rejoin with `mcraftvoice.use`; verify the plugin synchronizes `allowed=true` before requesting a new token and that independent moderation/administrative denies remain effective.
- Reload or stop the Paper server while one or more participants have remote admission grants; verify the plugin attempts higher-revision denials, retains unacknowledged denials in its local outbox, and replays them on the next startup before issuing new tokens.
- Return non-2xx or time out the access-control request; verify no new token is requested after a failed grant synchronization. For failed revocation, verify local state remains invalidated, a warning is logged without secrets, and the backend retry occurs after the configured failure cooldown.
- Test token issuance racing with revocation on both LiveKit Cloud and self-hosted deployments; verify the backend prevents a token/participant created by an older in-flight request from restoring access.
- Leave the endpoint unconfigured and verify status clearly reports local-only cleanup rather than claiming remote revocation.

## Moderation

- Configure the moderation endpoint and verify that `/mcraftvoice status` reports it as configured.
- Mute a connected player. The backend must persist the policy, revoke publishing permission for the LiveKit participant, and stop existing published audio tracks.
- Verify that the muted UUID appears in other listeners' `nearby.forceMuted` lists.
- Verify that a token requested after mute has `video.canPublish=false`.
- Unmute and verify that the backend restores the intended publishing permission.
- Mute an offline player whose identity is cached by Paper (the player must have joined at least once); restart Paper and verify that the persisted policy is applied when the player reconnects.
- Submit mute then unmute (and unmute then mute) rapidly for the same UUID; verify each request carries a larger persisted revision and a unique operation ID. Simulate a timeout while the older request is still processing; the backend must atomically reject stale revisions, even when an older request arrives after a newer one. The local queue only serializes local dispatch.
- Delay an older LiveKit permission update until after a newer revision has been accepted and applied; when the old API call finally completes, verify the backend re-reads the latest desired state and reconciles LiveKit so the older effect cannot become the final state.
- Verify the backend does not acknowledge completed enforcement while a stale in-flight LiveKit operation can still overwrite the latest state.
- Replay an existing `operationId` after a newer revision has been accepted; ensure idempotency lookup does not return 2xx until the latest effective state has been reconciled, or returns non-2xx if it cannot confirm that state.
- Submit moderation requests for two different UUIDs; verify they are not unnecessarily serialized with each other.
- Change mute state while token issuance is pending; verify that the plugin discards credentials with stale publish permissions and requests a fresh token.
- Make the moderation endpoint return non-2xx or time out; verify that the plugin reports no success and keeps the conservative local deny in place. For a mute, the local deny remains active while the durable operation is retried; for an unmute, the existing deny remains until backend confirmation.

## Invalid responses and security

- Reject token responses with malformed JSON, an unexpected room, an unexpected UUID, an unsupported JWT algorithm, missing grants, expired tokens, or excessive lifetime.
- Reject tokens missing `nbf`, with fractional/non-integer `exp` or `nbf`, with `exp <= nbf`, with a total `exp - nbf` lifetime above the configured maximum, or with `nbf` more than 60 seconds in the future.
- Reject token backend bodies larger than 64 KiB by cancelling the body subscription. Simulate a body that stalls after headers; verify cancellation at the total request deadline and that no credentials are delivered after timeout.
- Simulate a mute/unmute request that commits remotely but times out locally; verify the pending operation remains in `state.yml` and is retried after backoff/restart with the same revision, operation ID, and payload. Verify the local mute mirror is cleared only after a confirmed unmute.
- Reject all `ws://` URLs by default; verify loopback `ws://` works only when `allow-insecure-loopback: true`, and remote `ws://` remains rejected even with that option enabled.
- Verify that backend redirects are not followed.
- Send malformed plugin messages repeatedly; verify warning logs are rate-limited per player.
- Send unknown actions containing control characters; verify they are sanitized before logging.
- Confirm that logs never contain the backend Bearer token, LiveKit API secret, or participant JWT.
- Verify that `VoiceCredentials.toString()` redacts the JWT.
- Keep a client connected long enough to receive a server-refreshed LiveKit token, then simulate a network interruption and reconnect; record whether the refreshed credential is used.
- On LiveKit Cloud, remove a participant/update permissions and verify the `nbf` revocation cutoff, one-minute default clock-skew buffer, and 10-minute revocation window. Test explicit `revoke_token_ts` if the backend uses it.
- On self-hosted LiveKit, verify that participant removal does not revoke already-issued/refreshed reconnect tokens; confirm that backend admission control blocks new token issuance and reconnection as required.

## Evidence to record

Record the Paper build, plugin commit, Minecraft Web Client commit/version, backend build, LiveKit deployment type, test room, test date, and pass/fail results. Do not attach real credentials, JWTs, player personal data, or production logs to public issues.
