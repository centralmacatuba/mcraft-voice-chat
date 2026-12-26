# Mcraft: Voice Chat

[![CI](https://github.com/centralmacatuba/mcraft-voice-chat/actions/workflows/ci.yml/badge.svg?branch=principal)](https://github.com/centralmacatuba/mcraft-voice-chat/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/centralmacatuba/mcraft-voice-chat?include_prereleases&label=release)](https://github.com/centralmacatuba/mcraft-voice-chat/releases)
[![License: MIT](https://img.shields.io/github/license/centralmacatuba/mcraft-voice-chat)](LICENSE)
[![Paper 1.21.11](https://img.shields.io/badge/Paper-1.21.11-blue)](https://papermc.io)
[![Java 21](https://img.shields.io/badge/Java-21-orange)](https://adoptium.net)

A public, reusable Paper plugin developed by **Desenvolvedor EE (DevEE)** as part of the independent [Central Macatuba](https://github.com/centralmacatuba) project. It implements the `minecraft-web-client:voice-chat` plugin-message protocol and connects Minecraft players to LiveKit.

[Leia em português brasileiro](README.pt.md).

This is an independent project and is not affiliated with or endorsed by the Prefeitura Municipal de Macatuba.

The plugin is intended for independent Minecraft servers. Server-specific infrastructure, credentials, room names, and moderation policies belong in each server installation, not in this repository.

> **Project status:** Experimental pre-release (`0.1.0`). Real bidirectional WebRTC audio and complete proximity behavior (suppression outside `hearingRange` and RTP restoration on return) have been validated end to end on Paper 1.21.11 with the upstream Minecraft Web Client (`zardoy/minecraft-web-client` at `a781948`, `customChannels: true`) and self-hosted LiveKit v1.14.0; see the evidence recorded in [issue #7](https://github.com/centralmacatuba/mcraft-voice-chat/issues/7). This is not yet a production-approved release.

### Known limitations of the experimental pre-release

- Not yet validated with live audio: mute/unmute on an active track, permission revocation and regrant with RTP restoration, reconnection with audio resumption, pending-token discard after disconnect or permission loss, a player without `mcraftvoice.use` in the integrated stack, and world isolation. LiveKit Cloud has not been tested; only self-hosted LiveKit v1.14.0 has.
- The plugin alone is not usable: the operator must run a trusted backend implementing at least the token-issuance endpoint of the [backend contract](docs/backend-contract.md), plus a LiveKit deployment. The moderation and access-control integrations are optional: without the moderation endpoint, moderation commands are unavailable; without the access-control endpoint, remote participant revocation is not guaranteed. No hosted backend is provided by this repository.
- Privacy: all voice participants share a single LiveKit room with `canSubscribe=true`. Proximity controls what the client subscribes to; it is not a privacy boundary against a modified client.
- Performance: on the test VM, 50 concurrent voice sessions stayed at 19.2–19.7 TPS in the stationary scenarios, while the 50-player moving workload degraded to 17.8 TPS; no support claim is made for 100/200 sessions (see [issue #8](https://github.com/centralmacatuba/mcraft-voice-chat/issues/8)).
- `mcraftvoice.use` defaults to everyone (`default: true`); restrict it in your permissions setup if that is not intended.

## Architecture

```text
Minecraft Web Client
  | minecraft-web-client:voice-chat (control/configuration only)
  v
Paper server + Mcraft: Voice Chat
  | HTTPS token and moderation requests
  v
Trusted voice backend
  | LiveKit server SDK / administrative API
  v
LiveKit room

Minecraft Web Client <====== WebRTC audio ======> LiveKit
```

Audio travels directly over WebRTC between the client and LiveKit. Minecraft plugin messages carry control/configuration data only.

## Implemented features

- Paper plugin for the existing `minecraft-web-client:voice-chat` channel.
- Protocol framing with two Minecraft `pstring` values: action and JSON payload.
- Per-player short-lived LiveKit token provisioning through an authenticated HTTPS backend.
- JWT claim checks for algorithm, participant UUID, room, grants, integer `exp`, and required integer `nbf`.
- The backend's persisted mute policy is authoritative; the local force-muted flag is deny-only, and the backend may restrict publishing even when the local mirror is stale.
- Server-side mute/unmute requests through a separate authenticated moderation endpoint.
- Persisted mute UUIDs, restored after reconnects and server restarts.
- Offline moderation for player identities already present in the server's offline-player cache.
- A local per-player moderation queue with durable monotonic revisions, operation IDs, and a `state.yml` outbox that retries uncertain mute/unmute operations with the same revision and idempotency key, including after restart. The external backend must enforce atomic compare-and-set and reject stale revisions before this ordering guarantee is effective; see [issue #4](https://github.com/centralmacatuba/mcraft-voice-chat/issues/4).
- Same-world proximity calculation using a horizontal spatial grid, with exact 3D distance checks and changed-payload suppression.
- Bounded proximity messages: at most the 128 nearest nearby identities per listener (with UUID tie-breaking), with payload-size checks and retry after failed encoding/delivery.
- Rate-limited malformed-packet warnings and bounded token-provider response parsing.
- `/mcraftvoice status`, `mute <player>`, and `unmute <player>` (alias: `/mwcvoice`).

## Client protocol

Channel: `minecraft-web-client:voice-chat`.

Each message contains two protocol strings:
1. `action`: UTF-8 `pstring` with a signed `i16` length prefix;
2. `json`: UTF-8 `pstring` with a signed `i16` length prefix.

The JSON value is an object. It is not raw JSON and must not use Java's modified-UTF `DataOutputStream.writeUTF` encoding.

Client → server: `enable`, `disable`.
Server → client: `available`, `config`, `nearby`.

## Backend integration

The backend is a separate service and is not included in this repository. The plugin never receives the LiveKit API secret. The public HTTP contract is implementation-neutral: server owners may use the private Central Macatuba backend or operate an independent third-party implementation. Any compatible backend can be used by configuring its endpoint URLs and a server-specific Bearer credential; no Central Macatuba account, hosted service, or private backend access is required.

See [Backend contract (English)](docs/backend-contract.md), [Manual integration test plan](docs/testing.md), and [Contrato do backend (Português)](docs/backend-contract.pt-BR.md).

The token endpoint must issue an HS256 LiveKit JWT with the exact player UUID in `sub`, the requested room in `video.room`, `roomJoin=true`, `canSubscribe=true`, and a short expiry. It must set `canPublish=false` whenever the persisted backend policy OR the local deny-only hint requires a mute. The plugin rejects a token that grants publishing when its local hint is muted, while accepting stricter backend restrictions.

The moderation endpoint must persist mute state and enforce it against connected LiveKit participants. The backend's stored policy is authoritative: a false `forceMuted` request hint must never clear a stored mute. The backend must order LiveKit side effects as well as database writes: an older in-flight LiveKit call must not complete last and leave stale permissions applied. It must serialize/fence effects per server/room/player and reconcile against the latest persisted revision after in-flight calls. A 2xx response is treated by the plugin as confirmation that enforcement is already effective: the requested revision (or a newer accepted revision) is reflected in LiveKit, and no older in-flight effect can later overwrite it. Persisting only an outbox event or accepting/scheduling an API call is not sufficient for 2xx. A client-side `forceMuted` hint is not server-side enforcement.

The plugin validates JWT claims, including integer `exp` and required integer `nbf` NumericDate values, but does not cryptographically verify the signature. Signing and signature trust remain with the backend and LiveKit. Keep token lifetime at 600 seconds or less. LiveKit refreshes access tokens for connected clients, so a client may hold a server-refreshed token after its original join token expires. LiveKit Cloud revokes tokens after permission changes/removal using `nbf`, with a default one-minute clock-skew buffer and a 10-minute revocation window. Self-hosted LiveKit updates permissions for connected participants (including unpublishing tracks when publishing is revoked) but does not invalidate already-issued or refreshed tokens for reconnects. A short initial TTL alone is not immediate revocation; enforce admission control in the backend.

## Configuration

Set `MCRAFT_VOICE_BACKEND_TOKEN` in the Paper server process environment. Do not place the secret in `config.yml` or source control.

```yaml
voice-chat:
  enabled: true
  token-provider:
    endpoint: "https://backend.example/v1/voice/token"
    bearer-token-env: "MCRAFT_VOICE_BACKEND_TOKEN"
    request-timeout-seconds: 10
    max-lifetime-seconds: 600
    allow-insecure-loopback: false
  session:
    server-id: "my-server"
    room: "minecraft-survival"
    hearing-range: 32.0
    moderated: true
  access-control:
    endpoint: "https://backend.example/v1/voice/access-control"
    permission-check-interval-ticks: 20
  moderation:
    endpoint: "https://backend.example/v1/voice/moderation"
  proximity:
    update-interval-ticks: 10
```

Runtime revisions, scoped mute mirrors, remote-access recovery markers, and pending moderation operations are stored separately in the plugin-managed `state.yml`; do not edit that file manually. Existing state in older `config.yml` files is migrated automatically on startup.

All configured backend endpoints must use HTTPS. The LiveKit URL returned to clients must use `wss://`. Insecure `ws://` is rejected by default; it can be enabled only through the explicit `voice-chat.token-provider.allow-insecure-loopback: true` setting, and only for loopback hosts during local testing. Keep this setting `false` in production.

The optional access-control endpoint must implement the source-specific, revisioned contract in `docs/backend-contract.md`. When configured, the plugin synchronizes `mcraftvoice.use` before requesting a token and sends a durable deny when permission is revoked or the player quits. The backend must serialize admission changes with token issuance and must not let this permission source override independent moderation/administrative denies. Permission checks run independently of proximity updates; the default is 20 ticks (1 second), clamped to 1..200 ticks. Without this endpoint, only local/pending state is invalidated and remote participant disconnection is not guaranteed.

If the moderation endpoint is not configured, moderation commands remain unavailable. This is intentional: a client-side `forceMuted` hint is not an enforcement boundary.

## Commands and permissions

- `/mcraftvoice status` — active voice sessions, moderation backend, and remote participant-revocation configuration.
- `/mcraftvoice mute <player>` — persist and enforce a participant mute through the backend.
- `/mcraftvoice unmute <player>` — remove the backend mute policy.
- Alias: `/mwcvoice`.

Offline moderation resolves players from Paper's cached offline-player identities. A player must have joined the server at least once; arbitrary unknown names are not resolved through a blocking network lookup.

Permissions: `mcraftvoice.use` (default everyone), `mcraftvoice.moderate` (default operators), and `mcraftvoice.status` (default operators; controls access to session counts and backend configuration status).

Revoking `mcraftvoice.use` causes the plugin to invalidate local active/pending session state on the next permission poll and, when the access-control endpoint is configured, send a revisioned remote admission denial on permission loss and player quit. The current upstream plugin-message protocol has no server-to-client disable action. Remote disconnection and prevention of token refresh/reconnect therefore depend on the backend implementing the documented access-control contract; without that endpoint, only local cleanup is guaranteed.

## Build and release

Requirements: Paper API 1.21.11, Java 21, and the checked-in Gradle Wrapper 9.9.2.

```bash
./gradlew --no-daemon clean test build
```

The plugin JAR is generated in `build/libs/`. Gradle verifies dependency and metadata SHA-256 checksums using `gradle/verification-metadata.xml`; update and review this file when intentionally changing dependencies. The `verifyGuavaResolution` check also ensures that Paper compile and test classpaths resolve Guava 33.8.0-jre. CI validates YAML/JSON metadata, lints GitHub Actions workflows with actionlint, runs unit tests and MockBukkit server-lifecycle integration tests, builds the JAR, and uploads it as a workflow artifact. MockBukkit verifies the plugin lifecycle and command registration against a simulated Paper server; it does not replace real Minecraft Web Client, backend, or LiveKit end-to-end tests.

Releases use [Conventional Commits](https://www.conventionalcommits.org/) and [Release Please](https://github.com/googleapis/release-please). On pushes to `principal`, Release Please opens or updates a release pull request with the version and changelog. Merging that PR creates the `vX.Y.Z` tag and GitHub Release; the tag-triggered workflow then tests/builds the plugin and attaches the JAR to that existing release. Configure the repository secret `RELEASE_PLEASE_TOKEN` as described in [CONTRIBUTING.md](CONTRIBUTING.md). The manifest currently tracks `0.1.0` as the unreleased baseline.

Publishing to Hangar and Modrinth is handled by `.github/workflows/publish-platforms.yml` after a GitHub Release is published. The workflow accepts only canonical stable SemVer tags (`vX.Y.Z`, without leading zeroes), confirms that the tag resolves to a commit reachable from the repository's default branch, records that exact commit SHA, builds and tests that SHA, and distributes the same tested JAR to both platforms. First-attempt automatic publishing is limited to the newest stable release. Each release tag has its own concurrency group, so an older out-of-order event cannot replace a newer release's pending run. The workflow retries the GitHub release-list lookup with bounded backoff to tolerate temporary API propagation delays. A failed-job rerun is an explicit recovery operation: it may finish publishing the original release even if a newer stable release exists, and only failed platform jobs are rerun. The original tested artifact is retained for 90 days; if it has expired or is unavailable, the failed platform job checks out the exact validated commit and rebuilds/retests it before publishing. Before uploading, each platform job checks whether that exact version already exists. A duplicate Modrinth version is accepted as already published only when its primary file SHA-512 matches the rebuilt/tested JAR; a mismatch stops the workflow instead of overwriting it. Hangar's version lookup is used to avoid duplicate version creation. Create the project listings first, then configure repository variables `HANGAR_PROJECT_SLUG` and `MODRINTH_PROJECT_ID`, plus repository secrets `HANGAR_TOKEN` (Hangar `create_version` permission) and `MODRINTH_TOKEN` (Modrinth `CREATE_VERSION` scope). The workflow fails early if any setting is missing and never publishes snapshots or ordinary branch builds. The Hangar listing must have a `Release` channel and declare Paper compatibility from `1.21.11`; Modrinth metadata is published as a server-side `paper` plugin for Minecraft `1.21.11` and Java 21. Hangar and Modrinth publish in separate jobs, so a failure on one platform does not prevent the other upload. To recover a partial publication, open Actions > the original release run > Re-run failed jobs; only failed jobs run again, and already-published versions are reconciled before upload. To intentionally recover a superseded release that was rejected before publication, use Re-run all jobs on that original run; this is an operator-initiated retry, and existing platform versions are checked before any upload. The workflow intentionally has no `workflow_dispatch` trigger, so repository publishing secrets are not exposed to a workflow definition selected from an arbitrary branch.

Velocity support and multi-server coordination are outside the initial scope.

## Contributing and security

See [CONTRIBUTING.md](CONTRIBUTING.md), [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md), and [SECURITY.md](SECURITY.md). Never publish LiveKit secrets, backend credentials, JWTs, player data, or production logs.

## License

MIT. See [LICENSE](LICENSE).
