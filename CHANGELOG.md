# Changelog

Notable changes to Mcraft Voice Chat are documented here.

The format is based on Keep a Changelog and the project follows Semantic Versioning.

## [Unreleased]

## [0.1.0] - Experimental pre-release (unreleased)

First experimental pre-release. Real bidirectional WebRTC audio and complete proximity behavior were validated end to end on Paper 1.21.11 with the upstream Minecraft Web Client (`zardoy/minecraft-web-client` at `a781948`, `customChannels: true`) and self-hosted LiveKit v1.14.0 (evidence in issue #7). Not production-approved: mute/unmute on an active track, revocation/regrant with RTP restoration, reconnection with audio, pending-token discard, world isolation, and LiveKit Cloud remain unvalidated; a contract-compatible backend operated by the server owner is required (token issuance at minimum; moderation and access control are optional integrations); the single shared LiveKit room (`canSubscribe=true`) makes proximity a client-side subscription control, not a privacy boundary; performance on the test VM stayed at 19.2–19.7 TPS with 50 concurrent voice sessions in stationary scenarios and degraded to 17.8 TPS under the 50-player moving workload, with no 100/200-session support claim (issue #8).

### Added
- Configurable HTTPS access-control provider for revisioned Paper permission-source synchronization and remote participant revocation requests.
- Durable per-player access-control revisions and denial outbox; token provisioning waits for permission grants to be acknowledged, while permission loss, player quit, plugin shutdown, or restart recovery sends higher-revision remote denials.
- Independent permission polling (default 20 ticks, clamped to 1..200) so revocation detection is not tied to proximity update frequency.
- Automated access-control HTTP contract and permission-race tests.
- Deterministic spatial-index scale and correctness regression tests for 10,000 sparse/random positions and a 1,000-player dense cluster.
- CI coverage for incremental plugin descriptor version changes without a clean build.
- Manual end-to-end integration test plans in English and Brazilian Portuguese.
- Gradle 9.9.2 Wrapper with pinned distribution checksum and CI verification.
- Backend-enforced mute integration contract and HTTP moderation provider.
- Revisioned, idempotent moderation mutations with durable local revision counters and backend compare-and-set requirements.
- Bounded token response subscriber with total-deadline cancellation for stalled HTTP bodies.
- Persistent local mute policy, restored across player reconnects and server restarts.
- CI build artifacts and tag-based GitHub releases.
- Contribution guidelines, code of conduct, and backend contract documentation.
- Runtime permission revalidation that invalidates local active and pending sessions when access is revoked.
- Spatial-grid proximity candidate lookup with exact distance checks and deterministic bounded updates (maximum 128 nearby identities per listener).
- Atomic config replacement for durable moderation revision counters and the local mute mirror.
- Explicit contract and integration tests for ordered LiveKit side effects, including stale in-flight API calls.
- A Gradle verification task that enforces patched Guava 33.8.0-jre on Paper compile and test classpaths.

### Changed
- Default and maximum token lifetime reduced to 600 seconds.
- Gson is compile-only for the plugin artifact and explicitly available to tests.
- Token requests include a deny-only force-muted hint; the backend's persisted policy may impose stricter restrictions.
- JWT claim validation requires HS256 and validates integer exp and required nbf NumericDate claims.
- Plugin-message strings use strict UTF-8 handling.
- Gradle dependency verification with SHA-256 checksums and actionlint validation for GitHub Actions workflows.
- Voice status distinguishes local configuration from backend connectivity, which is checked only when requests are made.
- Proximity update intervals are clamped to 1..1200 ticks; oversized proximity lists are bounded and failed payloads are not cached as delivered.
- Moderation success is not reported as locally persisted if the atomic local mirror write fails; the remote backend confirmation is reported separately.
- CI runs on pushes to principal, pull requests targeting principal, and manual dispatch.

### Security
- JWTs are redacted from credential diagnostic output and malformed backend responses are not included in exception causes.
- HTTP clients do not follow redirects, preventing bearer credentials from being forwarded to redirect targets.
- Cleartext LiveKit WebSocket transport is rejected by default; loopback-only use requires an explicit local-testing opt-in.
- Active and pending sessions are invalidated when the player loses mcraftvoice.use.
