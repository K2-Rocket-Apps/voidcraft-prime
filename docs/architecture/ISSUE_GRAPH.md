# Voidcraft dependency-ordered issue graph

**Status:** the 2026-10-03 planning filing created 166 new architecture issues across four K2-Rocket-Apps repositories: the initial 46, then 25 mod, 30 Laravel, 24 gateway, and 22 infrastructure expansion issues, followed by 9 more Survival, 9 more commerce, and 1 private-administration issue. Existing mod issue #333 remains the VC-23 owner. IDs VC-01…VC-38, VC-M01…VC-M34, VCW-01…VCW-39, GW-01…GW-24, and INF-01…INF-23 are planning IDs, not GitHub issue numbers. Filing does not approve implementation or supersede the mod repository's approved-issue rule. [Architecture proposal](VOIDCRAFT_ARCHITECTURE_PROPOSAL.md). The actual issue URLs are indexed below.

**Engine note (2026-12-22):** the owner has approved replacing Valkyrien Skies with Voidcraft's own ship engine. The Valkyrien Skies audit and ship-handoff issues below were written for the engine in use today.

**VC-01 decision:** [ADR-0102](../decisions/0102-cluster-topology-and-repository-authority.md) accepted the repository boundary, one initial gateway, and #335-first sequencing on 2026-10-04. Other proposed ADRs and filed implementation issues retain their own approval gates.

**GitHub reconciliation:** The mod's existing [#37 space architecture](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/37), [#331 profiles](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/331), [#332 economy](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/332), [#333 concurrent Battle topology](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/333), [#334 persistent sector](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/334), [#335 alpha tracker](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/335), [#313 match runtime](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/313), [#315 arena/reset](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/315), [#322 lobby](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/322), [#324 operator kit](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/324), [#326 match baseline](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/326), [#329 soak](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/329), and [#330 runbook](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/330) retain their acceptance criteria. We commented on #332, #333, #334 and #335 to align the new plan without replacing their work. The confirmed Laravel repo has 15 initial and 39 expanded planning issues. Gateway and infrastructure issues were filed only after their repositories were created, and their expansion indices are below.

### Dependency spine

~~~mermaid
flowchart LR
  A[01 boundaries] --> B[02 contracts]
  A --> C[03 space supplement]
  A --> D[04 voice lab]
  A --> E[05 VS API audit]
  B --> F[06 Laravel bootstrap]
  D --> G[07 AWS/WG skeleton]
  G --> H[08 Velocity gateway]
  H --> I[09 network slice]
  I --> J[10 registry]
  J --> K[11 leases]
  K --> L[12 backend fence]
  L --> M[13 ownership slice]
  B --> N[14 player/realm design]
  N --> O[15 transfer journal]
  O --> P[16 player adapters]
  P --> Q[17 player slice]
  E --> R[18 ship snapshot design]
  V --> VK[35 Survival economy after #332]
  Q --> S[19 ship prototype]
  R --> S
  S --> T[20 ship handoff if feasible]
  T --> U[21 ship failure gate]
  Q --> V[22 Survival integration]
  J --> W[23 Battle topology]
  W --> X[24 Node Agent]
  X --> Y[25 Battle instance]
  Y --> Z[26 Battle slice]
  F --> AA[27 account link]
  F --> AB[28 commerce design]
  AB --> AC[29 payment core]
  AC --> AD[30 connectors]
  AD --> AE[31 commerce slice]
  AE --> AF[32 SaaS/store]
  AA --> WS[36 public website]
  AE --> WS
  M --> AG[33 pregen]
  I --> AH[34 performance harness]
  AH --> AI[37 failure/performance campaign]
  AI --> AJ[38 production gate]
~~~

Independent branches can run in parallel once their listed prerequisites are met. VC-20 and VC-21 **do not exist as implementation approvals** if VC-19 concludes the VS contract is unavailable; that outcome instead produces a blocker ADR and a revised product scope.

## First ten filed issues

### VC-01 — ARCHITECTURE — Accept cluster scope and repository boundary (voidcraft-prime; Architecture and contracts)

- **Decision:** [ADR-0102](../decisions/0102-cluster-topology-and-repository-authority.md) accepted the bounded scope; #333's A/B topology choice remains open.
- **Context:** The mod is mature; the website's `main` was CI-only at inspection, while `develop` held an unverified Laravel scaffold; [#335](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/335) and [#333](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/333) already own parts of Battle planning.
- **Goal:** One owner-approved decision on cluster scope, repo homes, initial single-gateway design, and relation to the existing public-alpha track.
- **Scope:** Record alternatives (single JVM, multi-arena, modular multi-JVM), selection, staged limitations, owner decisions and cross-repo issue links.
- **Non-goals:** Code, cloud resources, new product promises, or rewriting existing issue acceptance.
- **Prerequisites:** Owner reviews architecture proposal; read mod AGENTS/VISION/architecture/technology/ADR-0025 in full.
- **Invariants:** Mod and Laravel remain separate; Ship API, server authority, issue gating, no unsupported VS claim.
- **Acceptance criteria:** ADR names runtime authority, network boundary, cost/complexity trade-off, missing evidence, repo owners and decision dates; owner accepts or requests changes.
- **Tests:** Document consistency review against source, ADRs and GitHub issue bodies; no executable code test.
- **Performance considerations:** Explicitly defer capacity claims to measured R710/reference-host evidence.
- **Multiplayer/authority considerations:** Name the authoritative system for connection, shard, ship, player and match.
- **Security considerations:** Public edge vs private management and backend surfaces drawn and reviewed.
- **Documentation requirements:** New cluster ADR plus links from architecture index and #335/#333 as approved.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh; independent architecture reviewer.
- **Definition of done:** Owner-approved ADR, reviewed issue alignment and no contradicted existing acceptance criterion.

### VC-02 — ARCHITECTURE — Versioned cross-repository contracts and data authority (website; Architecture and contracts)

- **Context:** The inspected default branch had no app or API, and the later `develop` scaffold had not passed CI or been integrated into `main`; contracts could otherwise drift across languages and releases.
- **Goal:** Define v1 DTO schemas and one authority for each durable entity.
- **Scope:** Gateway/control, backend/control, backend/gateway, agent/control, connector/Laravel and provider/Laravel operations; auth, IDs, epochs, errors, compatibility fixtures.
- **Non-goals:** Database schema exposed as API, payment implementation or live service.
- **Prerequisites:** VC-01; Laravel repository identity confirmed by owner on 2026-10-03.
- **Invariants:** Server owns gameplay; Laravel owns commerce/cluster metadata; provider owns settlement; no shared application table access.
- **Acceptance criteria:** Each contract names owner, caller, version, request/response, idempotency, authorization, retry/permanent errors and migration window.
- **Tests:** Schema examples validate and incompatible/unknown versions fail as specified in contract fixtures.
- **Performance considerations:** No per-tick control-plane call; bounded payload and retry budgets.
- **Multiplayer/authority considerations:** Realm, ShardId, BackendId and epoch present wherever routing or mutations depend on them.
- **Security considerations:** Private service scopes separated from tenant connector credentials; rotation and replay handling specified.
- **Documentation requirements:** Contract catalog and compatibility matrix in platform repo, referenced from mod/gateway issue plans.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh; independent security/contracts review.
- **Definition of done:** Owner-approved v1 contract documents and CI-checkable fixtures; no unnamed shared state.

### VC-03 — ARCHITECTURE — Supplement ADR-0025 for cluster address and reconcile tick hooks (voidcraft-prime; Architecture and contracts)

- **Context:** ADR-0025 is Proposed single-process space; current bootstrap uses START and END hooks despite ADR-0002 prose.
- **Goal:** Define UniverseAddress/shard mapping without discarding the local lattice; resolve tick/identity review contradictions before adapters attach.
- **Scope:** Local vs cluster coordinates, owner epoch envelope, per-shard world generation, ADR-0002 D2/D8 and ADR-0008 corruption-policy review.
- **Non-goals:** Relocation or rewriting celestial math.
- **Prerequisites:** VC-01, VC-02; use #37/#334 evidence.
- **Invariants:** Exact long celestial coordinates, named spaces, no two writable worlds, no claim that ShipRelocationPort works.
- **Acceptance criteria:** New ADR distinguishes local sector transition from cross-process handoff and records source/ADR drift resolution with owner approval.
- **Tests:** Architecture fixture checks address round-trip, wrong realm/epoch rejection and coordinate bounds; review actual START/END call sites.
- **Performance considerations:** Routing lookup is O(1)/indexed and absent from every active tick.
- **Multiplayer/authority considerations:** Shard and ship authority remain separate from render coordinate projection.
- **Security considerations:** Caller cannot choose celestial origin, destination owner or epoch.
- **Documentation requirements:** ADR-0025 supplement, ADR-0002/0008 corrections or explicit supersession, VISION status note only after accepted change.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh.
- **Definition of done:** Accepted architectural record and executable address fixture; every conflict explicitly resolved or tracked as a blocker.

### VC-04 — RESEARCH — Prove Velocity/Fabric/SVC compatibility on pinned versions (voidcraft-gateway, or temporary infra lab before repo exists; Gateway)

- **Context:** Official SVC supports one public UDP proxy port but renegotiates a bridge on backend switch; jar-pair compatibility is unverified.
- **Goal:** Determine exact supported versions and observed player/voice behavior on two private backends.
- **Scope:** Velocity modern forwarding, FabricProxy-Lite/CrossStitch as needed, SVC proxy/backend jars, private per-backend voice ports and connection-switch log.
- **Non-goals:** Dynamic registry, durability, or zero-gap audio promise.
- **Prerequisites:** VC-01; pinned mod/Minecraft versions.
- **Invariants:** Backends private/offline-mode only behind authenticated forwarding and firewall.
- **Acceptance criteria:** Version matrix, successful/failed connection cases, one public voice port, switch/reconnect audio observations and blockers recorded.
- **Tests:** Two real clients; switch A->B->A, disconnect/reconnect, kill backend, capture TCP/UDP and SVC proxy ping where supported.
- **Performance considerations:** Record RTT, voice gap, bandwidth and proxy CPU, without extrapolating capacity.
- **Multiplayer/authority considerations:** UUID forwarding and destination selection verified; gateway never decides game outcomes.
- **Security considerations:** Verify direct backend access refused and wrong forwarding secret rejected.
- **Documentation requirements:** Reproducible lab config, exact jar hashes, packet/log evidence and version-compatibility ADR input.
- **Recommended model/reasoning:** GPT-6 Sol, high; network reviewer.
- **Definition of done:** Reproducible report that supports or blocks the chosen proxy/voice combination.

### VC-05 — RESEARCH — Audit supported VS cross-process ship export/import (voidcraft-prime; Ship handoff research)

- **Context:** Qualified VS 2.4.11 has no approved relocation/create/export contract; ADR-0025 D7 binds unsupported().
- **Goal:** Establish a falsifiable feasibility boundary before production transfer design depends on it.
- **Scope:** Public API inventory; minimal throwaway two-JVM hull extraction/import trial only if a supported surface is found; fidelity checklist.
- **Non-goals:** Production use of VS internal classes, artifact upgrade, or labeling an in-process teleport cross-process support.
- **Prerequisites:** VC-01 and an approved research issue; ADR-0001/0005/0006/0008/0025 and exact pinned jars. No Laravel contract dependency.
- **Invariants:** VS stays behind Ship API; failed/unsupported capability is a valid research outcome.
- **Acceptance criteria:** Supported API citations or explicit absence; test evidence for blocks, block entities, inventories, identity, physics and passengers where possible; stop/go recommendation.
- **Tests:** Compile probe against public API, small hull round-trip/restart if possible; record exact failure stage.
- **Performance considerations:** Measure extraction/import time and bytes if possible; do not project capital-hull performance from a small ship.
- **Multiplayer/authority considerations:** Destination remains inert while source authoritative; no dual writer.
- **Security considerations:** Reject untrusted snapshot schema/checksum; no arbitrary NBT/class deserialization.
- **Documentation requirements:** Research ADR with source references, runnable probe, honest blocker list.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh.
- **Definition of done:** Owner-reviewed support/no-support finding; no production promise beyond evidence.

### VC-06 — IMPLEMENTATION — Bootstrap the separate Laravel platform (voidcraft-prime-website; Platform foundation)

- **Context:** The initially inspected default branch contained only three reusable CI workflows. A later branch audit found a Laravel scaffold on `develop` at commit `2d7ecb5`; its tests were failing and it was not yet merged to CI-only `main`. Bootstrap work must bring that scaffold to green and align branches before adding cluster or commerce features.
- **Goal:** Bring the existing Laravel scaffold to a tested, deployable baseline on aligned `main` and `develop` branches before control or commerce code.
- **Scope:** Audit and reuse the `develop` scaffold, repair failing tests, verify health endpoint, PostgreSQL migrations/test setup and auth baseline, then align environment/secrets documentation and branch/CI wiring. Fill actual gaps rather than regenerate existing code.
- **Non-goals:** Checkout, Minecraft simulation or speculative SaaS UI.
- **Prerequisites:** VC-02; repository identity confirmed; protected default branch and bootstrap policy remain to be chosen.
- **Invariants:** Separate repo, no secrets committed, auth/tenant boundary designed before data access.
- **Acceptance criteria:** Fresh checkout installs/builds, health endpoint responds, migrations up/down, tests/lint/security jobs run on actual protected branches.
- **Tests:** php artisan test, migration rollback, lint, security audit, HTTP health smoke in CI.
- **Performance considerations:** Health path bounded; queue and database capacity measured later.
- **Multiplayer/authority considerations:** Platform cannot mint gameplay outcomes; no tick-path API introduced.
- **Security considerations:** Secure session defaults, secret rotation hooks, private control routes disabled until authenticated.
- **Documentation requirements:** README/runbook, supported PHP/Laravel versions, env example without credentials, CI status.
- **Recommended model/reasoning:** GPT-6 Sol, high; independent Laravel review.
- **Definition of done:** All real branch checks pass and an isolated deploy/rollback smoke succeeds.

### VC-07 — IMPLEMENTATION — AWS edge, WireGuard, and two private backend skeleton (voidcraft-infrastructure; Gateway/network foundation)

- **Context:** First network test must resemble production with AWS public edge and R710 compute.
- **Goal:** Reproducibly establish one gateway host, tunnel and two isolated Minecraft JVM slots.
- **Scope:** IaC/host config, DNS-only play record plan, firewall, WireGuard, private ports, systemd services, artifact manifests and telemetry.
- **Non-goals:** Public resource creation before approval, dynamic orchestration, cross-server state transfer.
- **Prerequisites:** VC-01 and VC-04; AWS account/region/DNS/R710 access owner decisions.
- **Invariants:** No public backend or management ports; no shared writable world directory.
- **Acceptance criteria:** Plan review shows allowed public TCP/UDP only; two private backends boot independently and report build/config IDs; tunnel survives restart.
- **Tests:** IaC validation, port scan from internet/private network, tunnel reconnect, one backend stop/start and log collection.
- **Performance considerations:** Record tunnel RTT/jitter/throughput and per-JVM CPU/heap, without player-limit claims.
- **Multiplayer/authority considerations:** Skeleton has no durable player handoff; only backend switching.
- **Security considerations:** Narrow security groups, host firewall, least-privilege IAM, WireGuard key rotation and no public MCP.
- **Documentation requirements:** Network diagram, exact deploy/teardown/rollback commands and secret-handling runbook.
- **Recommended model/reasoning:** GPT-6 Sol, high; independent infrastructure/security review.
- **Definition of done:** Reproducible private two-backend environment with verified exposure scan.

### VC-08 — IMPLEMENTATION — Minimal Velocity gateway routing and health (voidcraft-gateway; Gateway/network foundation)

- **Context:** Static two-backend routing must precede control-plane discovery.
- **Goal:** Public TCP entry, realm/backend selection, health/drain and reconnect route for two backends.
- **Scope:** Velocity plugin/config, modern forwarding, SVC proxy integration, explicit BackendId/config revision and correlation IDs.
- **Non-goals:** Payment, simulation, full shard registry or physical ship transfer.
- **Prerequisites:** VC-02, VC-04, VC-07.
- **Invariants:** Gateway is connection authority only; never invents player/ship state; private backends.
- **Acceptance criteria:** Both backends reachable only via gateway; drain blocks new joins, existing connection handled predictably; stale/unhealthy destination refused; route trace by UUID.
- **Tests:** Integration suite with two backends, wrong secret/version, backend crash, reconnect and SVC voice switch.
- **Performance considerations:** Record proxy CPU, p95 switch latency and packet/byte counts; bounded routing cache.
- **Multiplayer/authority considerations:** Backend remains authoritative for gameplay; gateway switch carries no inventory truth.
- **Security considerations:** Authenticated forwarding, DDoS/connection rate controls, no backend IP leak in public error.
- **Documentation requirements:** Gateway config/schema, operations and SVC port map.
- **Recommended model/reasoning:** GPT-6 Sol, high; protocol/security review.
- **Definition of done:** Reproducible two-backend route/drain/health behavior and compatibility evidence.

### VC-09 — VERIFICATION — First production-shaped network vertical slice (voidcraft-infrastructure; Gateway/network foundation)

- **Context:** VC-07/08 claims must be tested from the public internet to the R710, not only on a laptop.
- **Goal:** Demonstrate connection, switch, reconnect, drain, kill detection, private backend and voice behavior.
- **Scope:** Real clients, Internet->AWS->Velocity->WireGuard->R710, measured logs and fault run.
- **Non-goals:** Durable player inventory or physical ship transfer.
- **Prerequisites:** VC-07, VC-08.
- **Invariants:** One public address; private backend/agent/DB ports; exact artifact versions.
- **Acceptance criteria:** Every required scenario has timestamped trace/correlation IDs and pass/fail; backend exposure scan negative; unsupported voice continuity stated.
- **Tests:** Two-player manual/automated sequence, A->B, disconnect/reconnect, drain A, kill B, wrong route and tunnel interruption.
- **Performance considerations:** Record p50/p95 latency, UDP loss/gap, bandwidth, CPU and tick times on actual hardware.
- **Multiplayer/authority considerations:** Confirm no overlap of active player sessions at proxy/backend switch.
- **Security considerations:** External port scan and attempted direct backend login; management path private.
- **Documentation requirements:** Evidence bundle, runbook, exact commands/versions and unresolved findings.
- **Recommended model/reasoning:** GPT-6 Astra, high; independent verification reviewer.
- **Definition of done:** First vertical-slice evidence reviewed; failures become linked issues.

### VC-10 — IMPLEMENTATION — Backend/node identity and durable cluster registry (voidcraft-prime-website; Cluster foundation)

- **Context:** Dynamic discovery and future leases need stable identities; Laravel app is not present yet.
- **Goal:** Durable NodeId/BackendId/build/desired-state registry with private authenticated APIs.
- **Scope:** Migrations, service credentials, register/heartbeat/version endpoints, backend status/placement, operator inspect API and audit.
- **Non-goals:** Shard lease, arbitrary process control or billing.
- **Prerequisites:** VC-02, VC-06, VC-09.
- **Invariants:** Backend self-report is observed state, not an owner grant; exact artifact/build compatibility recorded.
- **Acceptance criteria:** Duplicate ID/nonce rejected; stale heartbeat marks unhealthy; operator sees node, backend, artifact and last observation; gateway consumes versioned read DTO.
- **Tests:** Migrations, API auth/scope, duplicate/replay, expired heartbeat, version mismatch and outage/recovery.
- **Performance considerations:** Heartbeats bounded/batched; no per-tick DB query or unbounded status rows.
- **Multiplayer/authority considerations:** Registry does not allow two owners by itself; lease issue follows.
- **Security considerations:** Private routes, rotating service credentials, least privilege and audit.
- **Documentation requirements:** DTO/schema, migration/rollback, operator lookup and compatibility matrix.
- **Recommended model/reasoning:** GPT-6 Sol, high; independent Laravel/security review.
- **Definition of done:** Authenticated registry API and migration tests pass; gateway can inspect without table access.

## Remaining dependency-ordered issues

### VC-11 — IMPLEMENTATION — Transactional shard lease and fencing epoch (voidcraft-prime-website; Shard ownership)

- **Context:** Registry identity alone cannot guarantee one owner.
- **Goal:** One durable owner per ShardId with monotonic epoch.
- **Scope:** Acquire, renew, release, drain, expiry, override and audit transactions.
- **Non-goals:** World file transfer or gameplay commands.
- **Prerequisites:** VC-10, VC-03.
- **Invariants:** Database CAS/time decides; Redis never grants authority.
- **Acceptance criteria:** Concurrent acquire yields one winner; stale epoch cannot renew/release/write; override increments epoch and records actor.
- **Tests:** Concurrency, DB outage, clock skew, restart and stale-owner replay.
- **Performance considerations:** Bounded renewal interval; no tick-path query.
- **Multiplayer/authority considerations:** Lease token scopes one realm/shard/backend/world generation.
- **Security considerations:** Scoped credentials, operator override authorization and audit.
- **Documentation requirements:** Lease ADR, state diagram, recovery runbook.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh.
- **Definition of done:** Transactional tests and fault injection prove exclusivity.

### VC-12 — IMPLEMENTATION — Backend fence and sealed world generation adapter (voidcraft-prime; Shard ownership)

- **Context:** A PostgreSQL lease is insufficient if an old JVM continues gameplay or writes its world.
- **Goal:** Bind server command admission, save/outbox and world generation to the current epoch.
- **Scope:** Cluster adapter at approved Ship API/bootstrap boundary, lease-loss quarantine, start-up manifest validation and controlled checkpoint.
- **Non-goals:** Ship transfer or shared world mount.
- **Prerequisites:** VC-03, VC-11; approved mod issue.
- **Invariants:** No VS calls outside adapter; no two active owners; server-thread mutation only.
- **Acceptance criteria:** Old epoch rejects commands and durable writes, disconnects/routes players, and cannot reopen old world after new epoch.
- **Tests:** Two JVM contention, partition, expired lease, restart and forced process kill.
- **Performance considerations:** Renewal outside tick; constant-time cached fence on command/save boundary.
- **Multiplayer/authority considerations:** Game authority only while lease valid; gateway state alone cannot override.
- **Security considerations:** Reject forged epoch/token and direct backend login.
- **Documentation requirements:** ADR/source gate changes, world-generation recovery and exact test evidence.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh.
- **Definition of done:** Dedicated-server failure test and architecture gates pass; independent review.

### VC-13 — VERIFICATION — Two-shard ownership vertical slice (voidcraft-infrastructure; Shard ownership)

- **Context:** VC-11/12 need end-to-end proof across independent JVMs.
- **Goal:** Prove acquire/renew/drain/reassign/stale refusal with persistent ownership records.
- **Scope:** Two shards, restart, kill, operator inspect and forced stale reconnect.
- **Non-goals:** Player inventory or ship crossing.
- **Prerequisites:** VC-11, VC-12.
- **Invariants:** Only one authoritative writer; no shared world folder.
- **Acceptance criteria:** Exactly one owner and epoch at every durable commit; stale backend never accepts gameplay after reassignment.
- **Tests:** Fault injection at lease expiry, DB outage, checkpoint and restore.
- **Performance considerations:** Record renewal load, downtime and restart time.
- **Multiplayer/authority considerations:** Route follows current owner, not heartbeat cache.
- **Security considerations:** Override authorization and private port scan.
- **Documentation requirements:** Trace bundle and recovery table.
- **Recommended model/reasoning:** GPT-6 Astra, high.
- **Definition of done:** Independent verification signs off all failure cases.

### VC-14 — ARCHITECTURE — Realm separation and player state handoff contract (voidcraft-prime; Player handoff)

- **Context:** Proxy switching is not inventory-safe state transfer; [#331](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/331) plans profiles.
- **Goal:** Specify Survival/Battle state boundaries and player snapshot/authority semantics.
- **Scope:** TransferId, state machine, reconnect rule, inventory/XP/location scope, realm policies and a v1 bounded PostgreSQL snapshot staging contract (8 MiB provisional cap, schema, digest, retention).
- **Non-goals:** Ship migration or copying Survival items to Battle.
- **Prerequisites:** VC-02, VC-03, VC-13; coordinate with #331.
- **Invariants:** One active player authority; no Survival duplication.
- **Acceptance criteria:** Field-level state ownership and every crash-stage recovery defined; destination validates staged bytes before route CAS, while oversized/corrupt bytes leave source authoritative.
- **Tests:** Model tests for retry/late reconnect/realm switch; schema compatibility fixture.
- **Performance considerations:** Snapshot size and switch latency budgets stated as provisional targets.
- **Multiplayer/authority considerations:** Destination cannot activate before route CAS; source cannot mutate after commit.
- **Security considerations:** Transfer request bound to UUID/session/realm and rate limited.
- **Documentation requirements:** Player-handoff and realm ADRs.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh.
- **Definition of done:** Owner-approved ADRs and fault-state table.

### VC-15 — IMPLEMENTATION — Player transfer journal and reservation API (voidcraft-prime-website; Player handoff)

- **Context:** A durable decision point is needed through gateway/backend crashes.
- **Goal:** Persist TransferId, reservation, snapshot pointer and route CAS.
- **Scope:** Migrations/API/outbox/expiry, versioned bytea snapshot staging, SHA-256/length/UUID/realm/epoch metadata, seven-day terminal retention and operator inspect.
- **Non-goals:** Serializing Minecraft player state.
- **Prerequisites:** VC-10, VC-14.
- **Invariants:** Commit is one DB CAS and retries are idempotent.
- **Acceptance criteria:** Duplicate request returns same transition; destination READY requires matching staged snapshot digest; missing/corrupt/oversized bytes refuse commit; precommit rollback and postcommit roll-forward deterministic.
- **Tests:** Concurrent duplicate, DB outage at each state, stale route and migration rollback.
- **Performance considerations:** Bounded journal growth and cleanup after retention.
- **Multiplayer/authority considerations:** One current backend per UUID/realm.
- **Security considerations:** Service scopes and transfer replay protection.
- **Documentation requirements:** API/state machine and operator stuck-transfer query.
- **Recommended model/reasoning:** GPT-6 Sol, high.
- **Definition of done:** State-machine/transaction tests green and reviewed.

### VC-16 — IMPLEMENTATION — Backend player snapshot and gateway handoff adapters (voidcraft-prime plus linked gateway issue; Player handoff)

- **Context:** Journal cannot move actual Minecraft state by itself; repo changes must be separate approved issues.
- **Goal:** Freeze, persist, validate at destination, reserve, switch, activate and retire a player safely.
- **Scope:** Mod-owned state codec/server-thread hooks; gateway consumes committed route; file separate gateway child issue.
- **Non-goals:** Ship passenger movement.
- **Prerequisites:** VC-08, VC-12, VC-15.
- **Invariants:** Versioned player data, epoch fence and realm separation.
- **Acceptance criteria:** Destination reads exact staged bytes and validates schema/checksum/UUID/realm before READY; disconnect, reconnect, kill and repeated TransferId preserve one inventory and one active session.
- **Tests:** Dedicated-server two-JVM tests with crash points before/after CAS and exact inventory counts.
- **Performance considerations:** Measure snapshot bytes/freeze time/p95 switch and bound transfer concurrency.
- **Multiplayer/authority considerations:** Source frozen before durable snapshot, destination inert until commit.
- **Security considerations:** Server-signed transfer, no client-provided inventory or target epoch.
- **Documentation requirements:** Codec migration, gateway/mod API fixtures and failure runbook.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh.
- **Definition of done:** Separate mod/gateway PRs, both independently reviewed and integrated.

### VC-17 — VERIFICATION — Cross-shard player transfer vertical slice (voidcraft-infrastructure; Player handoff)

- **Context:** VC-16's unit tests cannot prove network/crash behavior.
- **Goal:** Demonstrate request/reserve/switch/persist/reconnect with exactly one authority.
- **Scope:** Two private backends, gateway restart and crash injection.
- **Non-goals:** Physical ship migration.
- **Prerequisites:** VC-16.
- **Invariants:** TransferId end-to-end, durable journal, realm inventory isolation.
- **Acceptance criteria:** Every failure stage names truth, recovery, player message and operator trace.
- **Tests:** Repeated requests, source/destination/gateway kill, stale route, DB interruption.
- **Performance considerations:** Publish real p50/p95 handoff and payload size.
- **Multiplayer/authority considerations:** Two clients/one UUID concurrency attempt denied.
- **Security considerations:** Forged request and stale epoch refused.
- **Documentation requirements:** Evidence bundle and revised runbooks.
- **Recommended model/reasoning:** GPT-6 Astra, high.
- **Definition of done:** Independent replay of fault matrix passes.

### VC-18 — ARCHITECTURE — Cluster ship identity and canonical snapshot format (voidcraft-prime; Ship handoff research)

- **Context:** ADR-0008 maps world-local identity and may continue EMPTY after corruption; no canonical cross-process snapshot exists.
- **Goal:** Define durable global ShipKey, snapshot contents, recomputation and fail-closed restore.
- **Scope:** Schema/version/checksum/chunks, metadata-vs-blob split, passenger policy and migration.
- **Non-goals:** Claiming VS import support.
- **Prerequisites:** VC-03, VC-05; #37/#334 evidence.
- **Invariants:** No identity remint on corrupt global mapping; VS behind Ship API.
- **Acceptance criteria:** Field matrix marks canonical/recomputed/excluded, specifically excluding/revalidating transient kept courses, autopilot and Helm power/throttle per ADR-0091/0098/0100; format upgrade and unknown-version refusal specified.
- **Tests:** Golden codec fixtures, corruption and restart model; million-block size estimate labeled unproven.
- **Performance considerations:** Explicit size/freeze-time thresholds and streaming limits.
- **Multiplayer/authority considerations:** One ship authority epoch and inert staged destination.
- **Security considerations:** Validate checksums, sizes, NBT limits and content allowlist.
- **Documentation requirements:** New ADR supplementing/superseding ADR-0008 as needed.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh.
- **Definition of done:** Owner-approved schema/identity record and blocker list.

### VC-19 — RESEARCH — Cross-process physical ship prototype (voidcraft-prime; Ship handoff research)

- **Context:** Full migration is the largest unknown and is explicitly absent on VS 2.4.11.
- **Goal:** Prove or disprove supported extraction/import and fidelity in two JVMs.
- **Scope:** Small hull, blocks/entities/inventory/components/velocity/passengers, restart and checksum under a single-writer throwaway harness.
- **Non-goals:** Production workaround through unsupported internals.
- **Prerequisites:** VC-17, VC-18; proceed only if VC-05 finds a supported path, otherwise publish the blocker without a production transfer prototype.
- **Invariants:** One authority; no state loss masked by test fixture shortcuts.
- **Acceptance criteria:** Per-field pass/fail evidence and stop/go ADR; if unsupported, stop implementation branch. Full distributed journal/fencing claims belong to VC-20/21.
- **Tests:** Small hull export/import into a fresh JVM, restart and compare canonical state/world blocks; record unsupported API failure.
- **Performance considerations:** Measure small-hull bytes/time; separately estimate/test capital hull.
- **Multiplayer/authority considerations:** Keep source as sole owner throughout the throwaway import; staged destination never accepts players.
- **Security considerations:** Corrupt/oversize/malicious snapshot rejected.
- **Documentation requirements:** Prototype logs/artifact versions and honest blocker ADR.
- **Recommended model/reasoning:** GPT-6 Astra, ultra.
- **Definition of done:** Independently reproducible proof or explicit unsupported conclusion.

### VC-20 — IMPLEMENTATION — Distributed ship handoff, conditional on VC-19 (mod plus linked platform issue; Ship handoff)

- **Context:** Only a successful supported prototype justifies production code.
- **Goal:** Durable freeze/snapshot/stage/CAS/retire protocol with idempotent recovery.
- **Scope:** Mod Ship API adapter and separate platform journal/authority transaction issue.
- **Non-goals:** Unsupported VS internals or seamless visual transition guarantee.
- **Prerequisites:** VC-19 successful, VC-12, VC-15, accepted distributed-handoff ADR.
- **Invariants:** No two authoritative copies, no lost inventory/cargo, monotonic ship epoch.
- **Acceptance criteria:** Every state transition idempotent; operator can inspect/repair stuck transfer; source cannot reactivate postcommit. No-loss claim is scoped to process crash with intact committed durable data; disk-loss RPO is explicit.
- **Tests:** Dedicated-server two-JVM process-crash matrix with intact disk and save/restart/codec migration; separate host/disk-loss restore drill measures RPO.
- **Performance considerations:** Bound snapshot concurrency, bytes and freeze time by measured hull tier.
- **Multiplayer/authority considerations:** Player/passenger routing only after ship authority commit.
- **Security considerations:** Checksummed authenticated blobs, private storage and epoch checks.
- **Documentation requirements:** ADR, API fixtures, restore/recovery runbook.
- **Recommended model/reasoning:** GPT-6 Astra, ultra.
- **Definition of done:** Independent review plus complete failure matrix passes on qualified VS build.

### VC-21 — VERIFICATION — Ship transfer fault and capital snapshot campaign, conditional (infrastructure/mod linked issues; Ship handoff)

- **Context:** A small successful transfer does not prove crash safety or capital-scale viability.
- **Goal:** Validate state fidelity and no duplicate/loss under failures and large hulls.
- **Scope:** Every source/destination/DB/object-store crash point, Cosco/Tempest scale and restore.
- **Non-goals:** New gameplay capability.
- **Prerequisites:** VC-20, #270/#309 measurement fixtures.
- **Invariants:** ShipKey and epoch resolve one authoritative world generation.
- **Acceptance criteria:** Process-crash cases deterministic; checksum/size/time distributions published; host/disk-loss RPO and recovery behavior measured; unresolved case blocks rollout.
- **Tests:** Repeat fault matrix with kill/restart/partition and two clients.
- **Performance considerations:** p50/p95/p99 freeze/import, bytes, CPU/disk and gameplay tick impact.
- **Multiplayer/authority considerations:** Passenger session and cargo counts exact.
- **Security considerations:** Unauthorized blob/epoch replay fails.
- **Documentation requirements:** Evidence, restore drill and production gate decision.
- **Recommended model/reasoning:** GPT-6 Astra, ultra.
- **Definition of done:** Independent reviewer verifies evidence and rollout decision.

### VC-22 — IMPLEMENTATION — Two-shard Survival integration with ship home shard (voidcraft-prime; Survival Alpha)

- **Context:** [#334](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/334) is broad persistent-sector research whose dependency chain includes Battle #333; a narrower two-shard experiment can use VC-03/13/17 without claiming #334 complete.
- **Goal:** Two owned shard worlds with safe player visits and persistent ship home location.
- **Scope:** Consume approved narrow cluster/shard ADR, player handoff, shard-local world save and read-only ship directory projection keyed by (ShardId, world-local ShipKey).
- **Non-goals:** Global ShipKey claims, physical ship crossing, credits/economy, territory or claiming #334 acceptance; VC-35 owns gameplay economy after #332.
- **Prerequisites:** VC-03, VC-13, VC-17; owner-approved narrow Survival slice issue linked to #334 without bypassing its existing criteria.
- **Invariants:** One authority per player/ship/shard; ship remains on home shard; Battle state isolated.
- **Acceptance criteria:** Two independent shard worlds, persistent player return and composite-key ship lookup; attempted ship crossing refuses with a clear message until VC-21.
- **Tests:** Two-player shard crossing, restart, stale epoch, ship home lookup and cross-realm inventory duplication.
- **Performance considerations:** Measure active ship/tick and route lookup cost; no whole-world scan.
- **Multiplayer/authority considerations:** Player handoff uses VC-17; ship simulation remains at home owner.
- **Security considerations:** No client-supplied shard owner or ship location change.
- **Documentation requirements:** Narrow Survival slice ADR/issue link to #334 and migration/restore limits.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh.
- **Definition of done:** Real two-shard player slice passes; ship pinning is explicit and independently reviewed.

### VC-23 — RESEARCH — Reconcile Battle topology with existing #333 (voidcraft-prime; Battle Alpha)

- **Context:** [#333](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/333) requires comparing two arenas in one JVM with separate battle JVMs after specified alpha prerequisites; user now prefers separate instances.
- **Goal:** Complete or explicitly amend #333 with owner approval, then choose a measured topology.
- **Scope:** Measure A and prototype B per #333, or record owner-approved change to its criteria; define one match per disposable backend if evidence supports it.
- **Non-goals:** Quietly closing #333 or replacing [#313–#329](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/335) single-server alpha work.
- **Prerequisites:** VC-09, VC-10; existing #313, #315, #322, #326, #329, #331 unless owner formally changes #333.
- **Invariants:** Same Voidcraft combat simulation; no fake match outcomes.
- **Acceptance criteria:** Two topology measurements and lobby->two battle backend round-trip, or explicit revised #333 acceptance; accepted ADR.
- **Tests:** Real clients, two concurrent matches, backend kill, result return and resource reset.
- **Performance considerations:** Compare MSPT percentiles, chunk/VS cost, instance startup and host CPU.
- **Multiplayer/authority considerations:** Each match backend owns simulation/result; allocator owns placement only.
- **Security considerations:** Match token, signed result and isolated disposable world.
- **Documentation requirements:** ADR, #333/#335 dependency updates and cost comparison.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh.
- **Definition of done:** Owner-approved topology decision satisfying or formally revising existing issue.

### VC-24 — IMPLEMENTATION — Private allowlisted Node Agent (voidcraft-infrastructure; Battle Alpha)

- **Context:** Multi-host placement and disposable matches need process lifecycle without public shell access.
- **Goal:** Start/stop/drain exact signed backend artifacts on an assigned host and report observed state.
- **Scope:** Node registration, capacity, ports, isolated dirs, systemd lifecycle, health/build/log/metric reports.
- **Non-goals:** General remote shell, public MCP or tenant code execution.
- **Prerequisites:** VC-07, VC-10, VC-23.
- **Invariants:** Control plane desired state; agent observes/executes; persistent shard world fencing still required.
- **Acceptance criteria:** Duplicate command idempotent, wrong artifact refused, crash observed, disposable match swept, no public listener.
- **Tests:** Service auth, port collision, orphan process, power-loss restart, artifact rollback and resource exhaustion.
- **Performance considerations:** Measure cold start, disk/CPU reservation and heartbeat overhead.
- **Multiplayer/authority considerations:** Agent does not award match outcomes or shard leases.
- **Security considerations:** Allowlisted operation enum, signed artifact hash, least-privilege service user and private endpoint.
- **Documentation requirements:** Agent API, host runbook, privilege review and repo-split decision.
- **Recommended model/reasoning:** GPT-6 Astra, high.
- **Definition of done:** Two-host simulation/one real host lifecycle drill reviewed, with no shell path.

### VC-25 — IMPLEMENTATION — Allocated Battle match backend and result path (website plus linked mod/gateway issues; Battle Alpha)

- **Context:** Existing [#313](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/313), [#315](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/315), [#319](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/319), [#322](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/322) cover the single-server match, result and lobby behaviors.
- **Goal:** Allocate one disposable backend, route queued players, ingest committed result and reset/stop.
- **Scope:** Platform allocator/MatchId/instance epoch, linked gateway route and mod match-runtime integration.
- **Non-goals:** Separate combat rules or Survival inventory import.
- **Prerequisites:** VC-08, VC-10, VC-23, VC-24 and the applicable existing alpha issues.
- **Invariants:** Battle backend decides combat; results idempotent; realm data separate.
- **Acceptance criteria:** Lobby->match->results->lobby loop, reconnect to live match, crash marked failed, world reset verified.
- **Tests:** Duplicate allocation/result, host kill, gateway reconnect, two consecutive matches and stale instance token.
- **Performance considerations:** Measure startup, cleanup, p95 tick and queue wait.
- **Multiplayer/authority considerations:** One match owner epoch and server-signed final result.
- **Security considerations:** Reject fabricated results, stale tokens and cross-match player joins.
- **Documentation requirements:** Match API, instance template, failure/retry states and operator trace.
- **Recommended model/reasoning:** GPT-6 Astra, high.
- **Definition of done:** Separate approved cross-repo PRs integrate and match loop passes with real clients.

### VC-26 — VERIFICATION — Battle vertical slice and soak (voidcraft-infrastructure; Battle Alpha)

- **Context:** VC-25 must prove disposable lifecycle beyond one happy path.
- **Goal:** Verify repeated real matches, reconnect, crash containment and zero leftover world/ships.
- **Scope:** One lobby, allocator, disposable match backend, results and reset; reuse #320/#326/#329 evidence where applicable.
- **Non-goals:** New modes or balance.
- **Prerequisites:** VC-25.
- **Invariants:** No Survival state crosses realm; match result from committed backend event.
- **Acceptance criteria:** Multiple consecutive matches and crash cases reconcile MatchId/instance/results with no stale process or world.
- **Tests:** Real-client loop, bot crew, backend crash, gateway restart, duplicate result and restore.
- **Performance considerations:** Record startup/reset distributions, tick budget, CPU/heap and player bandwidth.
- **Multiplayer/authority considerations:** Reconnect goes to exactly one live match or explicit failed outcome.
- **Security considerations:** Expired match token and forged result rejected.
- **Documentation requirements:** Evidence bundle, capacity conditions and operator runbook.
- **Recommended model/reasoning:** GPT-6 Astra, high.
- **Definition of done:** Independent review of measured slice and failure report.

### VC-27 — IMPLEMENTATION — Website account and Minecraft UUID linking (voidcraft-prime-website plus linked mod issue; Platform foundation)

- **Context:** Players need a web identity, but Microsoft OAuth is not required for first link.
- **Goal:** One-time code binds authenticated website user to verified Minecraft UUID.
- **Scope:** Laravel code issuance/expiry/claim/audit; mod command calls authenticated API in separate approved issue.
- **Non-goals:** Payment or transferring gameplay state.
- **Prerequisites:** VC-06, VC-10; v1 link DTO from VC-02.
- **Invariants:** One code use, one authoritative UUID link policy and independent realm state.
- **Acceptance criteria:** Expired/used/guessed code refused; correct code and backend credential link once; unlink/relink policy explicit.
- **Tests:** Rate-limit, replay, concurrent claims, UUID collision, server credential rotation and audit.
- **Performance considerations:** Bounded code table and rate limiter; no join tick dependency on web API.
- **Multiplayer/authority considerations:** Backend supplies server-observed UUID, never a client-supplied UUID.
- **Security considerations:** Random short-lived code, hashed at rest if feasible, private claim endpoint and abuse throttle.
- **Documentation requirements:** User flow, API/credential runbook and privacy handling.
- **Recommended model/reasoning:** GPT-6 Sol, high.
- **Definition of done:** End-to-end real server link demo and independent security review.

### VC-28 — ARCHITECTURE — Commerce/payment/fulfillment and policy ADR (voidcraft-prime-website; Commerce Core)

- **Context:** Store must own business flow but never raw card data; current Minecraft commercial rules must gate catalog.
- **Goal:** Select provider interface, tenant isolation, entitlement and delivery semantics, refund/reconciliation policy.
- **Scope:** Provider abstraction, payment-state machine, verified webhook event ledger, outbox, connector effect rules and Official tenant 1.
- **Non-goals:** Provider implementation or unrestricted sellable-item catalog.
- **Prerequisites:** VC-02, VC-06; owner provider/merchant choice and current [Usage Guidelines](https://www.minecraft.net/en-us/usage-guidelines) review.
- **Invariants:** Redirect is UI only; provider-side verified state authorizes paid order; tenant row isolation.
- **Acceptance criteria:** Every duplicate/out-of-order/offline/refund/dispute state and unsafe command-product limitation specified.
- **Tests:** Model fixtures for event order, idempotency, refund and tenant escape.
- **Performance considerations:** Queue/backoff bounds, no unbounded webhook replay storage.
- **Multiplayer/authority considerations:** Payment never directly changes ship/power/credits; backend interprets entitlement.
- **Security considerations:** Signature/raw-body verification, credential scope/rotation, audit and no card storage.
- **Documentation requirements:** ADR, product policy matrix and data retention/privacy notes.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh.
- **Definition of done:** Owner-approved ADR and provider/catalog gate before coding.

### VC-29 — IMPLEMENTATION — Tenant-scoped commerce core and provider sandbox (voidcraft-prime-website; Commerce Core)

- **Context:** No Laravel commerce schema or service exists.
- **Goal:** Verified sandbox checkout -> paid order -> entitlement/outbox exactly once.
- **Scope:** Tenant/product/price/order/payment/refund/webhook models, provider adapter, transactions and audit.
- **Non-goals:** Raw card processing, Minecraft console commands or public merchant onboarding.
- **Prerequisites:** VC-06, VC-28.
- **Invariants:** Verified provider truth; unique event/payment id; Official tenant uses generic flow.
- **Acceptance criteria:** Duplicate/out-of-order webhook cannot double-pay; abandoned redirect does not fulfill; refund updates entitlement policy.
- **Tests:** Migration, tenant authorization, signature/replay, five duplicate webhooks, provider outage and queue retry.
- **Performance considerations:** Index by tenant/provider IDs and bounded outbox batches.
- **Multiplayer/authority considerations:** No gameplay mutation inside Laravel.
- **Security considerations:** Webhook authenticity, secrets, least-privilege queues and audit.
- **Documentation requirements:** Provider sandbox setup, migration/rollback and reconciliation runbook.
- **Recommended model/reasoning:** GPT-6 Astra, high.
- **Definition of done:** Sandbox integration tests and independent payment/security review pass.

### VC-30 — IMPLEMENTATION — Outbound Minecraft connector and idempotent delivery (mod official connector plus later generic repo; Commerce Core)

- **Context:** Paid entitlements need offline-safe delivery without inbound server ports.
- **Goal:** Outbound authenticated delivery/ACK with durable applied-DeliveryId protection.
- **Scope:** Official Fabric interpreter in mod; linked Laravel batch/ACK API issue; generic Paper/Fabric connector only after separate repo decision.
- **Non-goals:** Payment provider code in mod or arbitrary host shell.
- **Prerequisites:** VC-27, VC-29; connector contract VC-02.
- **Invariants:** Laravel owns entitlement/delivery, backend owns reward effect, duplicate DeliveryId cannot duplicate effect.
- **Acceptance criteria:** Offline pending, reconnect retry, lost ACK, five duplicate sends and refund path behave as ADR states.
- **Tests:** Dedicated-server reward ledger/restart, API auth, duplicate/lost-ACK, tenant isolation and irreversible command rejection.
- **Performance considerations:** Bounded polling/batch/backoff and main-thread application budget.
- **Multiplayer/authority considerations:** Reward applies only to verified UUID/realm and server-authoritative inventory.
- **Security considerations:** Tenant/server-scoped rotating key; no inbound port/OS shell; product allowlist.
- **Documentation requirements:** Connector installation, effect/ACK semantics, recovery and refund policy.
- **Recommended model/reasoning:** GPT-6 Astra, high.
- **Definition of done:** Separate approved mod/platform PRs plus duplicate/offline/restart test evidence.

### VC-31 — VERIFICATION — Commerce sandbox vertical slice (website; Commerce Core)

- **Context:** Unit tests cannot prove provider webhook and offline Minecraft flow together.
- **Goal:** Prove checkout -> verified paid order -> entitlement -> delivery -> durable ACK/refund.
- **Scope:** Official tenant sandbox, one product with safe reversible effect, disconnected/reconnected server.
- **Non-goals:** Live charges or third-party onboarding.
- **Prerequisites:** VC-29, VC-30.
- **Invariants:** Browser redirect never payment truth; one entitlement and one effect.
- **Acceptance criteria:** Duplicate webhook, offline, lost ACK, refund and credential rotation each have exact observed result.
- **Tests:** End-to-end sandbox run with repeated event/delivery injection and audit checks.
- **Performance considerations:** Publish webhook-to-delivery latency and retry load.
- **Multiplayer/authority considerations:** Correct UUID/realm receives effect once.
- **Security considerations:** Spoofed webhook/connector forbidden, no card data logged.
- **Documentation requirements:** Evidence bundle, support/operator trace by OrderId/DeliveryId.
- **Recommended model/reasoning:** GPT-6 Astra, high.
- **Definition of done:** Independent review of sandbox trace and failure cases.

### VC-32 — IMPLEMENTATION — Official Store and third-party SaaS onboarding (website plus later generic connectors; Commerce SaaS/Official Store)

- **Context:** Official tenant should dogfood generic commerce; external tenants require structural isolation.
- **Goal:** Merchant dashboard, server credentials and Official storefront on the same domain model.
- **Scope:** Tenant-scoped CRUD, onboarding, key rotation, catalog policy, purchase history, support/refund views, SaaS billing/subscriptions if approved, and generic connector packaging.
- **Non-goals:** Selling unreviewed gameplay advantages or separate Voidcraft payment stack.
- **Prerequisites:** VC-31; current commercial-policy and provider-onboarding owner decisions.
- **Invariants:** Tenant cannot read/mutate another tenant; Official is ordinary tenant with privileged branding only.
- **Acceptance criteria:** Two tenants cannot cross data; Official store uses same checkout/delivery APIs; customer can inspect purchase history.
- **Tests:** Exhaustive tenant-scope, credential compromise/rotation, refund and connector offline scenarios.
- **Performance considerations:** Per-tenant rate/queue quotas and query indexes.
- **Multiplayer/authority considerations:** External server connector cannot invoke Voidcraft gameplay APIs.
- **Security considerations:** Merchant authorization, audit, credential isolation and abuse controls.
- **Documentation requirements:** Merchant onboarding, catalog policy, support and operational runbooks.
- **Recommended model/reasoning:** GPT-6 Astra, high.
- **Definition of done:** Tenant isolation independently reviewed; policy-approved Official and sample third-party sandbox run.

### VC-33 — IMPLEMENTATION — Resumable Voidcraft pregen (voidcraft-prime; Pregen/world preparation)

- **Context:** Planet terrain and meaningful space need different generation strategies.
- **Goal:** Bounded live/offline pregen with persistent checkpoint, fingerprint and verify.
- **Scope:** Planet radius chunks by dimension/body; meaningful space registry/stations/asteroids/encounter regions/structures; planet/sector/status/pause/resume/verify commands, bounded live mode and maximum-speed offline mode.
- **Non-goals:** Generating giant empty space regions or a new world generator beyond approved #38–#43 scope.
- **Prerequisites:** VC-03, VC-13 and the relevant accepted space/planet issues.
- **Invariants:** One shard owner writes its world; deterministic content version; no per-tick whole-world scan.
- **Acceptance criteria:** Kill/restart resumes without duplicate content; wrong content version refuses/needs migration; verification reports gaps. Planet and sector selection work, status exposes progress estimate, chunks/sec and failures, and live/offline modes meet their declared bounds.
- **Tests:** Small planet/sector golden seed, kill during checkpoint, pause/resume and shard-epoch rejection.
- **Performance considerations:** Chunks/sec, CPU/IO, TPS impact and disk budget in both modes.
- **Multiplayer/authority considerations:** Live pregen obeys server tick budget and owner epoch.
- **Security considerations:** Operator-only commands, bounded radius and path validation.
- **Documentation requirements:** Commands, storage sizing, content migration and backup/restore.
- **Recommended model/reasoning:** GPT-6 Sol, high.
- **Definition of done:** Reproducible restart/verify evidence and benchmark report.

### VC-34 — IMPLEMENTATION — Deterministic gameplay and real-client load harnesses (voidcraft-prime with infra companion; Performance)

- **Context:** Fake player count does not model Helm, engineering, combat or network login load.
- **Goal:** Reproducible behavior-profile server scenarios plus a separate real/headless-client protocol harness.
- **Scope:** Seeds, profile mix, ramping, exact build/hardware metadata, MSPT/CPU/GC/VS/subsystem/network reports.
- **Non-goals:** Claiming optimization without comparison or fake AI-only simulation.
- **Prerequisites:** VC-09; #234/#326/#270 fixtures reused where relevant.
- **Invariants:** Bots use same ship capabilities; measurements distinguish reference host, R710 and local VM.
- **Acceptance criteria:** Explorer/miner/trader/pilot/crew/fleet/Cosco scenarios and client login/switch/voice profile are repeatable.
- **Tests:** Golden seed determinism, report completeness, bounded runner shutdown and metric sanity.
- **Performance considerations:** Percentiles and phase costs, allocation, worst tick and network saturation recorded.
- **Multiplayer/authority considerations:** Simulated actors never bypass normal authoritative command admission.
- **Security considerations:** Load endpoints operator-only and cannot target arbitrary public hosts.
- **Documentation requirements:** Scenario catalog, exact commands/config, machine-readable result schema.
- **Recommended model/reasoning:** GPT-6 Astra, high.
- **Definition of done:** Two reproducible runs with comparable metadata and independent measurement review.

### VC-35 — IMPLEMENTATION — Survival economy and persistent ship ownership after #332 (voidcraft-prime; Survival progression)

- **Context:** Existing [#332](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/332) designs credits/owned ships and depends on #331; its match-earned-credit premise must be reconciled with separate Survival credits and Battle state.
- **Goal:** Add an auditable gameplay credit ledger and persistent ownership under an accepted economy ADR.
- **Scope:** Approved ledger transactions, ownership, repair costs/sinks and fleet permissions as separately reviewable child deliverables linked to this planning item.
- **Non-goals:** Paid currency conversion, arbitrary kill-score minting, Laravel payment logic or closing #332 before its full criteria.
- **Prerequisites:** VC-22, accepted #331/#332 and owner decision on cross-realm rewards; VC-21 only if owned ships may physically cross shards.
- **Invariants:** Voidcraft owns gameplay rules; one durable balance/ship owner; Survival/Battle state separate; physical components/materials matter.
- **Acceptance criteria:** The accepted #332 ADR reconciles realm policy first; approved implementation issues prove one spend/earn per transaction, ownership after restart and repair cost from physical damage.
- **Tests:** Concurrent spend, duplicate event, restart, rollback, fleet treasury authorization and cross-realm isolation.
- **Performance considerations:** Indexed ledger, bounded audit retention and measured transaction latency under shard load.
- **Multiplayer/authority considerations:** One transaction authority; clients request actions and never send balances.
- **Security considerations:** Prevent farming/alt abuse, unauthorized fleet withdrawal and replay.
- **Documentation requirements:** Economy sources/sinks, ownership migration, audit and operator reconciliation.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh.
- **Definition of done:** Every linked approved implementation issue passes independent review and economy tests; #332 remains governed by its own acceptance criteria.

### VC-36 — IMPLEMENTATION — Public Voidcraft website and status/profile surface (voidcraft-prime-website; Website)

- **Context:** The platform repository's `main` was CI-only at inspection, and the unverified `develop` scaffold did not yet establish a public site beyond account linking and store.
- **Goal:** Launch the public information and player account surface with truthful server status.
- **Scope:** Landing/info, screenshots/video, downloads, server details/status, docs/support/Discord links, login/profile, purchase and entitlement views.
- **Non-goals:** New payment engine, fabricated live status, or gameplay simulation in Laravel.
- **Prerequisites:** VC-06, VC-10, VC-27, VC-31; approved brand/content and download/distribution decision #321.
- **Invariants:** Status is a projection of observed backend state; profile data respects account/realm/tenant boundaries.
- **Acceptance criteria:** Every brief-listed page/flow exists or has an owner-approved explicit deferral; status shows freshness/unavailable state; downloads match pinned client build.
- **Tests:** HTTP/auth/accessibility smoke, status stale/offline, private profile leakage, broken links and purchase-history authorization.
- **Performance considerations:** Cache public status with freshness stamp; measure page latency and media size.
- **Multiplayer/authority considerations:** Site does not decide match, ship or shard truth.
- **Security considerations:** Web auth, content upload/media safety, privacy and download integrity.
- **Documentation requirements:** Site content map, status-source API, support and deployment runbook.
- **Recommended model/reasoning:** GPT-6 Sol, high.
- **Definition of done:** Public pages and account views pass real-browser/CI review with accurate source-backed status.

### VC-37 — VERIFICATION — Full failure, performance and restore campaign (infrastructure; Performance/Production deployment)

- **Context:** Cluster, Battle, commerce and backups remain unproven until fault and restore evidence.
- **Goal:** Establish operating limits and recovery truth on real hardware.
- **Scope:** Source/destination/gateway/DB crashes, Redis/blob outages if deployed, stale epochs, Battle crash, payment duplicates, restore of world/DB/blob/config.
- **Non-goals:** New feature development or unsupported capacity claims.
- **Prerequisites:** VC-13, VC-17, VC-22, VC-26, VC-31, VC-32, VC-33, VC-34, VC-35, VC-36; VC-21 only if ship transfer is approved.
- **Invariants:** Every case states authority, recovery, user outcome and operator diagnostics; no silent data loss.
- **Acceptance criteria:** RPO/RTO measured, restore checksums/epoch pass, R710 p95/p99 and capacity conditions published; unresolved critical case blocks deployment.
- **Tests:** Automated fault matrix and isolated restore drill, multiple client profiles and longer soak.
- **Performance considerations:** Exact hardware/JVM/commit/VS/config, percentiles and bottleneck attribution.
- **Multiplayer/authority considerations:** No duplicate ship/player/inventory/match authority after any fault.
- **Security considerations:** External exposure scan, service-token rotation and compromised connector test.
- **Documentation requirements:** Incident playbooks, benchmark reports and backup proof.
- **Recommended model/reasoning:** GPT-6 Astra, ultra.
- **Definition of done:** Independent operations/security review accepts every required gate or records deployment blocker.

### VC-38 — DEPLOYMENT — Public launch gate and reversible rollout (infrastructure with per-repo release issues; Production deployment)

- **Context:** Public access must follow verified artifacts, policy and recovery.
- **Goal:** Deploy exact versions with drain/rollback and an operator-visible release record.
- **Scope:** Immutable gateway/mod/platform/agent manifests, maintenance routing, backups, health checks, phased traffic and rollback.
- **Non-goals:** New gameplay feature or unapproved live payments.
- **Prerequisites:** VC-37, [#321 licensing/distribution](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/321), [#328 public hardening](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/328), [#330 runbook](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/330), product-policy review, owner go/no-go.
- **Invariants:** No live shard update without drain/checkpoint; no exposed backend/MCP/agent; no payment success from redirect.
- **Acceptance criteria:** Deployment and rollback each demonstrated; public DNS/game/voice/web status and build identity visible; restore drill current.
- **Tests:** Canary client, backend drain, gateway restart, webhook sandbox before live provider key and rollback rehearsal.
- **Performance considerations:** Launch thresholds derived from VC-37, with alarms on tick, queue, voice and payment delivery.
- **Multiplayer/authority considerations:** Routes pin compatible backend build and current epoch during rollout.
- **Security considerations:** Final threat review, secret rotation, least privilege and exposure scan.
- **Documentation requirements:** Release checklist, version manifest, incident contacts and user support status.
- **Recommended model/reasoning:** GPT-6 Astra, xhigh.
- **Definition of done:** Owner approves go/no-go against evidence; release/rollback record is complete.

## Milestone-to-issue map

| Milestone | Proposed IDs | Existing GitHub issues to align |
|---|---|---|
| Architecture and contracts | 01–03, 05, 14, 18, 23, 28 | #37, #333, #334 |
| Gateway/network foundation | 04, 07–09 | #324, #325, #330 |
| Shard ownership | 10–13 | #334 |
| Player handoff | 14–17 | #331 |
| Ship handoff research | 05, 18–19; conditional 20–21 | #37, #136, #334 |
| Survival Alpha | 22; 35 later for economy | #334 stays broad research; #332 gates economy |
| Battle Alpha | 23–26 | #311–#330, #333, #335 |
| Platform/Commerce Core | 06, 27–31 | Website planning issues filed |
| Commerce SaaS/Official Store | 32 | Website planning issues filed; generic connector repository decision remains open |
| Website | 36 | #321 distribution decision |
| Pregen/world preparation | 33 | #38–#43 |
| Performance and production | 34, 37–38 | #234, #270, #309, #326, #328–#330 |

**Cross-repo issue filing:** VC-16, VC-20, VC-21, VC-25, VC-27, VC-30, VC-32 and VC-34 were split into linked issues with one repository owner and one independently testable deliverable each. GitHub blocked-by links represent build-order gates. VC-20/21 also carry an external `blocked` label for the unsupported VS capability/owner decision; they are not implementation approvals. Generic connector code awaits the VC-32 repository and package decision.

<!-- filed-index-start -->

## Filed GitHub issue index

| Planning ID | GitHub issue | Owning repository | Filing note |
|---|---|---|---|
| VC-01 | [#345](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/345) | `voidcraft-prime` | New issue |
| VC-02 | [#1](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/1) | `voidcraft-prime-website` | New issue |
| VC-03 | [#346](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/346) | `voidcraft-prime` | New issue |
| VC-04 | [#2](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/2) | `voidcraft-gateway` | New issue |
| VC-05 | [#347](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/347) | `voidcraft-prime` | New issue |
| VC-06 | [#2](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/2) | `voidcraft-prime-website` | New issue |
| VC-07 | [#2](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/2) | `voidcraft-infrastructure` | New issue |
| VC-08 | [#3](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/3) | `voidcraft-gateway` | New issue |
| VC-09 | [#3](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/3) | `voidcraft-infrastructure` | New issue |
| VC-10 | [#3](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/3) | `voidcraft-prime-website` | New issue |
| VC-11 | [#4](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/4) | `voidcraft-prime-website` | New issue |
| VC-12 | [#348](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/348) | `voidcraft-prime` | New issue |
| VC-13 | [#4](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/4) | `voidcraft-infrastructure` | New issue |
| VC-14 | [#349](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/349) | `voidcraft-prime` | New issue |
| VC-15 | [#5](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/5) | `voidcraft-prime-website` | New issue |
| VC-16:gateway | [#4](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/4) | `voidcraft-gateway` | New issue |
| VC-16:mod | [#350](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/350) | `voidcraft-prime` | New issue |
| VC-17 | [#5](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/5) | `voidcraft-infrastructure` | New issue |
| VC-18 | [#351](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/351) | `voidcraft-prime` | New issue |
| VC-19 | [#352](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/352) | `voidcraft-prime` | New issue |
| VC-20:mod | [#353](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/353) | `voidcraft-prime` | Conditional VS research gate |
| VC-20:website | [#6](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/6) | `voidcraft-prime-website` | Conditional VS research gate |
| VC-21:infra | [#6](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/6) | `voidcraft-infrastructure` | Conditional VS research gate |
| VC-21:mod | [#354](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/354) | `voidcraft-prime` | Conditional VS research gate |
| VC-22 | [#355](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/355) | `voidcraft-prime` | New issue |
| VC-23 | [#333](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/333) | `voidcraft-prime` | Existing issue reused; original criteria remain |
| VC-24 | [#7](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/7) | `voidcraft-infrastructure` | New issue |
| VC-25:gateway | [#5](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/5) | `voidcraft-gateway` | New issue |
| VC-25:mod | [#356](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/356) | `voidcraft-prime` | New issue |
| VC-25:website | [#7](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/7) | `voidcraft-prime-website` | New issue |
| VC-26 | [#8](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/8) | `voidcraft-infrastructure` | New issue |
| VC-27:mod | [#357](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/357) | `voidcraft-prime` | New issue |
| VC-27:website | [#8](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/8) | `voidcraft-prime-website` | New issue |
| VC-28 | [#9](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/9) | `voidcraft-prime-website` | New issue |
| VC-29 | [#10](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/10) | `voidcraft-prime-website` | New issue |
| VC-30:mod | [#358](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/358) | `voidcraft-prime` | New issue |
| VC-30:website | [#11](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/11) | `voidcraft-prime-website` | New issue |
| VC-31 | [#12](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/12) | `voidcraft-prime-website` | New issue |
| VC-32:connector-plan | [#13](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/13) | `voidcraft-prime-website` | New issue |
| VC-32:website | [#14](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/14) | `voidcraft-prime-website` | New issue |
| VC-33 | [#359](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/359) | `voidcraft-prime` | New issue |
| VC-34:infra | [#9](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/9) | `voidcraft-infrastructure` | New issue |
| VC-34:mod | [#360](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/360) | `voidcraft-prime` | New issue |
| VC-35 | [#361](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/361) | `voidcraft-prime` | New issue |
| VC-36 | [#15](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/15) | `voidcraft-prime-website` | New issue |
| VC-37 | [#10](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/10) | `voidcraft-infrastructure` | New issue |
| VC-38 | [#11](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/11) | `voidcraft-infrastructure` | New issue |

<!-- filed-index-end -->

## Mod implementation and verification expansion

The 25 issues below split large mod roll-ups into independently reviewable contracts, adapters and live gates. Their native parent links and 65 native prerequisite links are recorded in GitHub. The original VC-01…VC-38 outcomes and existing issue criteria remain in force. VC-M23…VC-M25 require a **positive** supported-API result from [VC-19](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/352); closure with an unsupported finding stops those implementation paths.

| Expansion ID | Mod issue | Parent roll-up | Milestone |
|---|---|---|---|
| VC-M01 | [#363 — UniverseAddressV1 value types and strict coordinate codec](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/363) | [#348](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/348) | Shard ownership |
| VC-M02 | [#364 — Backend artifact and content compatibility admission](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/364) | [#348](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/348) | Shard ownership |
| VC-M03 | [#365 — Seal and verify shard world generations at boot and drain](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/365) | [#348](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/348) | Shard ownership |
| VC-M04 | [#366 — Enforce shard epoch at command and world-mutation ingress](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/366) | [#348](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/348) | Shard ownership |
| VC-M05 | [#367 — Fence save, snapshot and outbound side-effect commits](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/367) | [#348](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/348) | Shard ownership |
| VC-M06 | [#368 — Two-backend stale-owner and world-recovery mod fault suite](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/368) | [#348](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/348) | Shard ownership |
| VC-M07 | [#369 — Realm-scoped player snapshot schema and deterministic codec](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/369) | [#350](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/350) | Player handoff |
| VC-M08 | [#370 — Player freeze, destination activation and source retirement lifecycle](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/370) | [#350](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/350) | Player handoff |
| VC-M09 | [#371 — Player-handoff two-JVM mod acceptance and diagnostics](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/371) | [#350](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/350) | Player handoff |
| VC-M10 | [#372 — Shard-home ship directory projection and refusal of physical crossing](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/372) | [#355](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/355) | Survival Alpha |
| VC-M11 | [#373 — Two-client Survival shard crossing and ship-home verification](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/373) | [#355](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/355) | Survival Alpha |
| VC-M12 | [#374 — Battle backend match-context grant and join admission](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/374) | [#356](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/356) | Battle Alpha |
| VC-M13 | [#375 — Submit signed, idempotent authoritative Battle results](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/375) | [#356](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/356) | Battle Alpha |
| VC-M14 | [#376 — Disposable Battle instance cleanup and clean-template reset proof](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/376) | [#356](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/356) | Battle Alpha |
| VC-M15 | [#377 — Real-client lobby to disposable Battle match and return gate](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/377) | [#356](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/356) | Battle Alpha |
| VC-M16 | [#378 — Minecraft-side UUID link claim with single-use proof](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/378) | [#357](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/357) | Platform foundation |
| VC-M17 | [#379 — Official Fabric entitlement applied-delivery ledger](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/379) | [#358](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/358) | Commerce Core |
| VC-M18 | [#380 — Refund, revocation and delivery reconciliation in official connector](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/380) | [#358](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/358) | Commerce Core |
| VC-M19 | [#381 — Idempotent Survival credit transaction ledger](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/381) | [#361](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/361) | Survival progression |
| VC-M20 | [#382 — Persistent ship ownership and repair-cost transaction](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/382) | [#361](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/361) | Survival progression |
| VC-M21 | [#383 — Checkpointed planet and space pregen job execution](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/383) | [#359](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/359) | Pregen/world preparation |
| VC-M22 | [#384 — Deterministic multi-JVM gameplay load fixture and telemetry export](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/384) | [#360](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/360) | Performance |
| VC-M23 | [#385 — Conditional cluster-global ShipKey migration and quarantine](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/385) | [#353](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/353) | Ship handoff research |
| VC-M24 | [#386 — Conditional canonical ship snapshot codec and field matrix](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/386) | [#353](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/353) | Ship handoff |
| VC-M25 | [#387 — Conditional inert destination import and epoch-committed ship activation](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/387) | [#353](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/353) | Ship handoff |


<!-- cross-repo-expansion-start -->

## Companion repository delivery expansion

The initial VC issues remain integration/research gates. Each issue below has its own 13-section agent-ready body, milestone, labels, hard-prerequisite prose and native blocked-by links. Parent links group streams but do not turn a parent into a hard blocker. The [dependency audit](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/345) covers the filed graph; conditional ship work remains research-gated.

### Laravel platform — 30 additional issues

| ID | Issue | Milestone |
|---|---|---|
| VCW-01 | [#17 — Publish v1 schema artifacts and consumer compatibility CI](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/17) | Architecture and contracts |
| VCW-02 | [#18 — Isolate cluster, account and commerce PostgreSQL roles and migrations](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/18) | Platform foundation |
| VCW-03 | [#19 — Implement scoped private service authentication and key rotation](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/19) | Platform foundation |
| VCW-04 | [#20 — Serve epoch-aware backend directory and truthful health projection](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/20) | Cluster foundation |
| VCW-05 | [#21 — Coordinate fenced shard recovery from sealed world generations](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/21) | Shard ownership |
| VCW-06 | [#22 — Stage bounded realm-scoped player snapshots with digest and retention](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/22) | Player handoff |
| VCW-07 | [#23 — Commit player route authority with one CAS and reconnect query](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/23) | Player handoff |
| VCW-08 | [#24 — Reconcile stuck player transfers and expose operator diagnosis](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/24) | Player handoff |
| VCW-09 | [#25 — Reserve Battle match instances with roster and queue policy](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/25) | Battle Alpha |
| VCW-10 | [#26 — Validate and persist idempotent server-authenticated Battle results](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/26) | Battle Alpha |
| VCW-11 | [#27 — Handle Battle instance crash, timeout and reusable template cleanup](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/27) | Battle Alpha |
| VCW-12 | [#28 — Issue one-use web account link codes with abuse controls](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/28) | Platform foundation |
| VCW-13 | [#29 — Claim account link from server-observed UUID with atomic collision policy](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/29) | Platform foundation |
| VCW-14 | [#30 — Enforce tenant-scoped commerce schema and authorization policies](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/30) | Commerce Core |
| VCW-15 | [#31 — Verify raw provider webhooks and deduplicate event ledger](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/31) | Commerce Core |
| VCW-16 | [#32 — Reconcile payment state and out-of-order provider events](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/32) | Commerce Core |
| VCW-17 | [#33 — Create entitlement and delivery outbox atomically on verified payment](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/33) | Commerce Core |
| VCW-18 | [#34 — Issue and rotate tenant-server connector credentials](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/34) | Commerce Core |
| VCW-19 | [#35 — Serve bounded delivery batches and idempotent applied ACK](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/35) | Commerce Core |
| VCW-20 | [#36 — Process refunds, revocations and irreversible reward exceptions](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/36) | Commerce Core |
| VCW-21 | [#37 — Build Official tenant catalog and hosted-checkout storefront](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/37) | Commerce SaaS/Official Store |
| VCW-22 | [#38 — Build merchant onboarding and tenant purchase-support views](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/38) | Commerce SaaS/Official Store |
| VCW-23 | [#39 — Project backend status with freshness and unavailable states](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/39) | Website |
| VCW-24 | [#40 — Build private player profile, purchase and entitlement views](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/40) | Website |
| VCW-25 | [#41 — Publish downloads and information pages with pinned build integrity](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/41) | Website |
| VCW-26 | [#42 — Correlate cluster, transfer, match and commerce operations for operators](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/42) | Production deployment |
| VCW-27 | [#43 — Restore isolated platform PostgreSQL state and reconcile outboxes](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/43) | Production deployment |
| VCW-28 | [#44 — Automate Official commerce sandbox end-to-end failure matrix](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/44) | Commerce Core |
| VCW-29 | [#45 — Canary and roll back Laravel platform release without losing authority](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/45) | Production deployment |
| VCW-30 | [#47 — Assign durable first-join realm route before player handoff](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/47) | Platform foundation |

### Velocity gateway — 24 additional issues

| ID | Issue |
|---|---|
| GW-01 | [#7 — Pin gateway build and protocol compatibility fixture](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/7) |
| GW-02 | [#8 — Authenticate and rotate Velocity-to-Fabric forwarded identity](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/8) |
| GW-03 | [#9 — Validate gateway configuration and immutable backend identities at startup](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/9) |
| GW-04 | [#10 — Consume authenticated BackendDirectoryV1 with revisioned bounded cache](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/10) |
| GW-05 | [#11 — Implement backend health and drain state machine](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/11) |
| GW-06 | [#12 — Resolve Survival realm and shard routes without gameplay authority](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/12) |
| GW-07 | [#13 — Integrate Simple Voice Chat proxy and measure backend switches](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/13) |
| GW-08 | [#14 — Reject incompatible backend builds and content generations at admission](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/14) |
| GW-09 | [#15 — Bound control-plane retries and route cache failure behavior](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/15) |
| GW-10 | [#16 — Guard public connection ingress against abuse and identity confusion](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/16) |
| GW-11 | [#17 — Publish gateway contract and security conformance test suite](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/17) |
| GW-12 | [#18 — Validate staged player connection readiness before route commit](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/18) |
| GW-13 | [#19 — Switch and reconnect only to journal-committed player route](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/19) |
| GW-14 | [#20 — Fault-test player handoff across gateway and voice restarts](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/20) |
| GW-15 | [#21 — Validate Battle roster ticket and instance generation at gateway](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/21) |
| GW-16 | [#22 — Gate Battle joins on backend readiness and drain lifecycle](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/22) |
| GW-17 | [#23 — Recover Battle reconnect and terminal return to lobby](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/23) |
| GW-18 | [#24 — Trace routes, health, switches and voice with bounded metrics](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/24) |
| GW-19 | [#25 — Define maintenance, drain and player-safe failure UX](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/25) |
| GW-20 | [#26 — Rehearse gateway artifact rollout, restart and rollback](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/26) |
| GW-21 | [#27 — Run real-client gateway switch and voice performance profile](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/27) |
| GW-22 | [#28 — Verify gateway protocol and private-boundary security before launch](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/28) |
| GW-23 | [#29 — Research multi-edge TCP and UDP voice affinity before gateway scaling](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/29) |
| GW-24 | [#30 — Prove portable backend directory when adding a second compute host](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/30) |

### Infrastructure — 22 additional issues

| ID | Issue | Milestone |
|---|---|---|
| INF-01 | [#13 — Define IaC modules, environment inputs, and remote-state isolation](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/13) | Gateway/network foundation |
| INF-02 | [#14 — Constrain public edge ingress and DNS-to-gateway exposure](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/14) | Gateway/network foundation |
| INF-03 | [#15 — Provision WireGuard peers and stable private address plan](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/15) | Gateway/network foundation |
| INF-04 | [#16 — Isolate R710 backend JVMs, ports, and world directories](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/16) | Gateway/network foundation |
| INF-05 | [#17 — Pin artifact manifests and verify backend/gateway provenance](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/17) | Gateway/network foundation |
| INF-06 | [#18 — Inventory gateway, tunnel, and agent secrets with rotation contracts](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/18) | Gateway/network foundation |
| INF-07 | [#19 — Make external port exposure an automated regression gate](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/19) | Gateway/network foundation |
| INF-08 | [#20 — Rotate WireGuard peers and recover from tunnel partitions](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/20) | Gateway/network foundation |
| INF-09 | [#21 — Specify and test Node Agent privilege confinement](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/21) | Battle Alpha |
| INF-10 | [#22 — Allocate Node Agent ports, directories, and process generations safely](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/22) | Battle Alpha |
| INF-11 | [#23 — Standardize private telemetry and cross-component correlation](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/23) | Performance |
| INF-12 | [#24 — Define actionable alerts and incident runbooks](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/24) | Performance |
| INF-13 | [#25 — Approve consistency barriers and measured recovery objectives](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/25) | Production deployment |
| INF-14 | [#26 — Implement PostgreSQL point-in-time backup and isolated restore](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/26) | Production deployment |
| INF-15 | [#27 — Back up and restore sealed world generations with fencing proof](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/27) | Production deployment |
| INF-16 | [#28 — Verify optional object/blob backups against metadata manifests](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/28) | Production deployment |
| INF-17 | [#29 — Build deterministic infrastructure fault-injection scenarios](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/29) | Performance |
| INF-18 | [#30 — Measure R710 capacity envelope and placement limits](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/30) | Performance |
| INF-19 | [#31 — Prove second-host backend placement without changing game contracts](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/31) | Performance |
| INF-20 | [#32 — Promote immutable artifacts through a reversible release pipeline](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/32) | Production deployment |
| INF-21 | [#33 — Rehearse host maintenance, safe drain, and patch/reboot recovery](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/33) | Production deployment |
| INF-22 | [#34 — Run a public-launch rehearsal and collect go/no-go evidence](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/34) | Production deployment |

<!-- cross-repo-expansion-end -->

## Longer-horizon delivery issues

These issues keep the far-horizon Survival and commerce product goals reviewable as separate work. They are proposed, carry their own 13-section bodies and native prerequisites, and do not pre-approve implementation. Subscription and billing work remains conditional on the decision issue.

### Survival progression — 9 additional mod issues

| ID | Issue | Milestone |
|---|---|---|
| VC-M26 | [#395 — Authoritative Survival mining and material extraction](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/395) | Survival progression |
| VC-M27 | [#396 — Power-bound refining and manufacturing with material conservation](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/396) | Survival progression |
| VC-M28 | [#397 — Persist wreck salvage claims and recoverable material yields](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/397) | Survival progression |
| VC-M29 | [#398 — Board and capture disabled ships through explicit authority transfer](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/398) | Survival progression |
| VC-M30 | [#399 — Build shipyard fabrication and new, used, and bare-hull sales](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/399) | Survival progression |
| VC-M31 | [#400 — Station markets, cargo trade, and bounded supply-demand pricing](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/400) | Survival progression |
| VC-M32 | [#401 — Faction membership and reputation with realm-scoped permissions](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/401) | Survival progression |
| VC-M33 | [#402 — Survival contracts and bounties with verifiable completion](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/402) | Survival progression |
| VC-M34 | [#403 — NPC miners, traders, convoys, smugglers, and salvagers in the shared ship simulation](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/403) | Survival progression |

### Commerce and SaaS — 9 additional Laravel issues

| ID | Issue | Milestone |
|---|---|---|
| VCW-31 | [#51 — Apply tenant-scoped coupons with atomic redemption and price snapshots](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/51) | Commerce Core |
| VCW-32 | [#52 — Publish immutable customer receipts and adjustment history](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/52) | Commerce Core |
| VCW-33 | [#53 — Build tenant-safe commerce analytics from reconciled events](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/53) | Commerce SaaS/Official Store |
| VCW-34 | [#54 — Onboard merchant payment-provider accounts with scoped capability states](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/54) | Commerce SaaS/Official Store |
| VCW-35 | [#55 — Quarantine checkout after provider disconnect or tenant disablement](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/55) | Commerce SaaS/Official Store |
| VCW-36 | [#56 — Reconcile disputes, chargebacks and partial reversals without duplicate fulfillment](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/56) | Commerce Core |
| VCW-37 | [#57 — Decide SaaS billing plans, metering authority and optional subscriptions](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/57) | Commerce SaaS/Official Store |
| VCW-38 | [#58 — Implement tenant SaaS usage metering and invoice reconciliation conditionally](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/58) | Commerce SaaS/Official Store |
| VCW-39 | [#59 — Add optional recurring customer products with period-bound entitlements](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/59) | Commerce SaaS/Official Store |

### Private administration — 1 additional infrastructure issue

| ID | Issue | Milestone |
|---|---|---|
| INF-23 | [#35 — Gate private MCP and AI administration with scoped access and audit](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/35) | Production deployment |

### Separate CI integrity follow-ups

These targeted CI issues are outside the 166 architecture issue count: [Fabric/Gradle Java security gate #394](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/394), [org CI autowire stack guard #82](https://github.com/K2-Rocket-Apps/ci-workflows/issues/82), and [fail-closed npm audit gate #83](https://github.com/K2-Rocket-Apps/ci-workflows/issues/83).
