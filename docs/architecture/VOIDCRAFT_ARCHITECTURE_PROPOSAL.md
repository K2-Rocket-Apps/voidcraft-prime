# Voidcraft cluster and platform architecture proposal

**Status:** filed proposal, 2026-10-03. [ADR-0102](../decisions/0102-cluster-topology-and-repository-authority.md) accepted the bounded repository/authority decision on 2026-10-04; the later contracts and implementation stages here remain proposed. Owner confirmed that voidcraft-prime-website is the Laravel platform repository and moved the mod to K2-Rocket-Apps. At inspection its `main` was CI-only, while `develop` held an unverified Laravel scaffold. The gateway and infrastructure planning repositories now exist. This document describes target contracts and gates; it does not claim they are implemented. Companion: [dependency-ordered issue graph](ISSUE_GRAPH.md). No AWS resource, feature implementation, or production system was changed.

**Engine note (2026-12-22).** This proposal describes the repository as inspected on 2026-10-03, with Valkyrien Skies as the ship engine. It still is, but the owner has since approved replacing it with Voidcraft's own ship engine ([ADR-0183](../decisions/0183-voidcraft-owns-its-ship-engine.md)). Moving a ship between servers is planned for Phase 10 of that work, after Valkyrien Skies has left the build. That phase is not built.

## 1. Decision in one page

Use one public AWS game gateway running Velocity and the official Simple Voice Chat proxy plugin, with one WireGuard-connected backend host at first. Run separate Minecraft JVMs for Survival shards, the Battle lobby, and disposable Battle matches. Give every persistent Survival shard one authoritative backend lease and fencing epoch. Keep gameplay simulation and world data in Voidcraft Prime. Put durable cluster metadata, web accounts, commerce, payments, entitlements, and desired deployment state in the separate Laravel platform. Use PostgreSQL for durable coordination, optional Redis only for caches/queues, and object storage only after snapshot or backup size justifies it. Use versioned, authenticated APIs, never shared application tables.

This is a **logical design**, with two staged realities:

1. The first AWS/Velocity/WireGuard/two-backend experiment proves networking, route changes, voice renegotiation, privacy, health and drain. It does not transfer physical ships or durable player inventory.
2. Multi-server Survival and physical ship handoff require new persistence and Valkyrien Skies evidence. Until those gates pass, ships stay on their authoritative backend. A player can visit another shard without silently moving the ship.

Do not make Kubernetes, a consensus service, an event bus, or a generic microservice fleet a first-deployment dependency.

## 2. Evidence and current state

| Area | Verified in repository or GitHub | Planning consequence |
|---|---|---|
| Mod checkout | [voidcraft-prime](../../) at analysis commit f38287dd (main later advanced to d993183e), 14 ADR-0002 modules, thousands of Java files and extensive tests/verification. [AGENTS.md](../../AGENTS.md#L1) enforces Ship API, server authority, coordinate types, bounded work and approved issues. [VISION.md](../../VISION.md#L1) reports live gameplay through Phase 11. | Preserve the existing simulation and its architecture gates. This is not a new mod. |
| Live game systems | Production tick composition and live evidence cover Helm, thrust, power, shields, weapons, damage, atmosphere, sensors, stations, tractor and capital ship systems; [tracking issue #335](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/335) summarizes the verified baseline and single-client limit. | Battle uses the same simulation. New cluster features must be narrow adapters/contracts around it. |
| Space | [ADR-0025](../../docs/decisions/0025-space-dimension-sectors-celestial-registry-and-transitions.md#L1) is **Proposed**, not Accepted. It has sector/registry/persistence/prototype tests but no live production composition, no supported VS relocation, no real moving-hull/two-client proof, no chunk tickets, and no measured bandwidth (its Honest gaps). [Issues #37](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/37) and [#38](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/38) remain open. | Treat cluster sharding as a supplement to the space model, and ship movement as research. |
| Existing game roadmap | [#335](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/335) plans a single-server first public Fleet Battle alpha. [#333](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/333) already requires a measured comparison of multiple arenas vs separate Battle backends and an ADR. [#334](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/334) owns broad persistent-sector research. [#331](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/331) and [#332](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/332) cover profiles and economy design. All are open. | The new issue graph links to these issues and comments align #332–#335; their existing acceptance criteria remain intact. The cluster track can run beside the single-server alpha track. |
| Platform checkout | [voidcraft-prime-website](https://github.com/K2-Rocket-Apps/voidcraft-prime-website) is a separate private repo. The initially inspected default branch at b2776ad held only [lint](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/blob/k2-ensure-ci/autowire/.github/workflows/lint.yml#L1), [security](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/blob/k2-ensure-ci/autowire/.github/workflows/security.yml#L1), and [tests](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/blob/k2-ensure-ci/autowire/.github/workflows/tests.yml#L1) reusable workflows. A later branch audit found [Laravel scaffold commit `2d7ecb5`](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/commit/2d7ecb5) on `develop`, with failing tests and pending integration into CI-only `main`. Fifteen planning issues were filed after the initial source analysis. | Owner confirmed this is the Laravel platform repository. The scaffold on `develop` is an implementation starting point, not evidence of a verified or merged control plane, accounts, commerce or API. VC-06 must repair its tests and align `main`/`develop` before dependent work. |
| Documentation drift | [PERFORMANCE_TARGETS.md](../../docs/PERFORMANCE_TARGETS.md#L11) still says no Voidcraft implementation; [ARCHITECTURE_PLAN.md](../../docs/ARCHITECTURE_PLAN.md#L123) and ADR-0002 D2 describe a single END tick hook, while [VoidcraftBootstrap.java](../../modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java#L484) registers START and END hooks. README status lags the implementation per #335. | Reconcile docs/ADRs with source before attaching cluster hooks. Do not infer runtime state from README. |
| Performance | [ADR-0003](../../docs/decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md#L106) restricts absolute budget assertions to registered reference hardware. [#234](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/234), [#326](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/326), [#270](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/270), and [#309](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/309) remain open. | No R710 player-capacity promise until real workload measurement and restore/failure tests. |

In short: **implemented** is deep single-backend gameplay, a tested but uncomposed space prototype, and an initial Laravel scaffold on `develop` at inspection; **accepted as architecture** is ADR-0102's repository and authority boundary; **proposed** are ADR-0025 and the later cluster/platform contracts and runtime stages; **missing** are the Laravel control-plane and commerce capabilities, gateway, leases, player/ship transfer, and Node Agent; **stale** are selected architecture/performance/README statements above.

The latest qualified mod pins are Minecraft 1.20.1, Fabric Loader 0.17.2, Fabric API 0.92.6+1.20.1, VS 2.4.11, and VS Core 1.1.0+cf208d8b56 ([gradle.properties](../../gradle.properties#L1)). Newer upstream code is not automatically qualified.

## 3. Repository boundary decision

| Repository | Recommendation and responsibility | Why this boundary exists |
|---|---|---|
| K2-Rocket-Apps/voidcraft-prime | **Keep.** Ship API/VS adapter, simulation, local world and ship persistence, gameplay economy rules/credit ledger client, Survival/Battle backend integrations, account-link command, official entitlement interpreter, pregen and performance harness. No checkout, provider webhook, storefront or tenant admin code. | Minecraft/Fabric/VS toolchain and simulation authority. |
| K2-Rocket-Apps/voidcraft-prime-website | **Keep and bring the `develop` scaffold to a verified `main` baseline.** Laravel website and private control-plane API; accounts/UUID links, tenants, products, checkout, orders, verified payments, entitlements, deliveries, audit; durable backend/shard/transfer/match metadata. Separate cluster and commerce modules, DB roles, API scopes and queues even if one deployable app. No Minecraft simulation. | Web/commerce trust and release lifecycle. At inspection `main` was CI-only, while `develop` had an unverified scaffold. |
| [voidcraft-gateway](https://github.com/K2-Rocket-Apps/voidcraft-gateway) | **Planning repository created; implementation remains gated by approved issues.** Velocity plugin, forwarding/version checks, backend discovery, route/health/drain/reconnect behavior, SVC plugin configuration and gateway metrics. No durable truth or gameplay rules. | Internet-facing Java plugin with independent patch cadence and attack surface. |
| [voidcraft-infrastructure](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure) | **Planning repository created; AWS work remains gated by approved issues.** IaC, AWS/WireGuard/firewall/DNS, immutable deployment manifests, systemd/Ansible, backup/restore drills, telemetry config and operational runbooks. First two-backend experiment may use explicit systemd units and scripts here. | Environment secrets, host lifecycle and deploy cadence differ from both apps. |
| voidcraft-node-agent | **Defer separate repo until a real privileged daemon is justified.** Define the API now. Initially keep a small allowlisted agent/service implementation with infrastructure, then split when multi-host orchestration and independent releases appear. It cannot expose shell or public management. | Avoid a repository for a conceptual box; split at the privilege/release boundary once code exists. |
| voidcraft-commerce-connectors | **Defer.** The official Fabric connector stays in the mod. Extract generic Fabric/Paper/Velocity connectors into a separately versioned, tenant-distributed repo when third-party SaaS onboarding begins. | External reuse, untrusted tenant configuration and platform-specific compatibility. |

Each new repository needs its own approved bootstrap issue. Shared contracts are published as versioned schemas and compatibility fixtures, with one owning repository per schema; consumers pin releases. Do not create a shared source-code monolith.

## 4. Topology and runtime design

### Overall network and host topology

~~~mermaid
flowchart TB
  P[Players] -->|TCP Minecraft| DNS[play.voidcraft.com DNS-only]
  P -->|UDP voice| DNS
  DNS --> E[AWS game edge: one Velocity + SVC proxy target]
  W[Web users] --> CF[Cloudflare HTTPS DNS/protection] --> L[Laravel web/API]
  E -->|private WireGuard| WG[WireGuard tunnel]
  WG --> A[Compute A: R710]
  WG --> B[Compute B: later]
  A --> S1[Survival shard A JVM]
  A --> S2[Survival shard B JVM]
  A --> BL[Battle lobby JVM]
  A --> BM[Battle match JVM]
  B --> SN[Later shard or match JVMs]
  L --> PG[(PostgreSQL: separate cluster, game-ledger, commerce schemas/roles)]
  L --> OBJ[(Snapshot/backup object storage when justified)]
  E -. versioned private API .-> L
  A -. node-agent private API .-> L
  B -. node-agent private API .-> L
~~~

Initially use one AWS game edge with a stable IP and explicit TCP/UDP security-group rules (*amended 2026-10-19, [#502](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/502): the owner accepted [infrastructure ADR-0004](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/blob/develop/docs/decisions/0004-eks-gateway-edge.md), so this edge runs as one gateway pod on Amazon EKS behind a Network Load Balancer with one Elastic IP, instead of an EC2 host. It is still a single Velocity target, and the R710 keeps the backend JVMs*). Host Laravel on a separate AWS web/app tier behind HTTPS ingress; place PostgreSQL in a private AWS subnet (managed RDS is the recommended default, subject to the owner cost decision). Expose control-plane service routes only on private VPC/WireGuard ingress with distinct service auth from public web routes. Redis is optional and can be omitted at launch. Only Velocity Minecraft TCP and the SVC public UDP port are internet reachable. Backend game, private voice, agent, database and management ports are reachable only over private network with host firewall rules. Cloudflare's ordinary DNS proxy does not carry this traffic; use DNS-only for play. A later multi-gateway edge needs proven TCP/UDP co-location or shared SVC routing state: an AWS NLB does not promise that separate TCP and UDP flows land on the same target ([AWS NLB routing](https://docs.aws.amazon.com/elasticloadbalancing/latest/network/introduction.html), [SVC bridge state](https://github.com/henkelmax/simple-voice-chat/blob/26.3/common-proxy/src/main/java/de/maxhenkel/voicechat/network/VoiceProxyBridgeManager.java)).

Velocity modern forwarding authenticates forwarded identity but does not protect an exposed backend. Use the shared secret, FabricProxy-Lite, mod compatibility checks (CrossStitch if required), firewall and WireGuard together ([Velocity compatibility](https://docs.papermc.io/velocity/server-compatibility/), [security](https://docs.papermc.io/velocity/security/)). Official SVC proxy support uses one public UDP port and a distinct private UDP port per backend; changing backends tears down and renegotiates the bridge, so audio interruption and group behavior require a live test ([SVC setup](https://modrepo.de/minecraft/voicechat/wiki/proxy_setup), [switch handler](https://github.com/henkelmax/simple-voice-chat/blob/26.3/velocity/src/main/java/de/maxhenkel/voicechat/SimpleVoiceChatVelocity.java)).

### Survival shards and global address

~~~mermaid
flowchart LR
  G[Gateway route] --> D[(Cluster directory: ShardId -> BackendId, epoch)]
  D --> A[Backend A owns sol/inner at epoch 41]
  D --> B[Backend B owns sol/outer at epoch 76]
  A --> WA[(World generation A: single writer)]
  B --> WB[(World generation B: single writer)]
  A -. player handoff .-> B
  A -. physical ship handoff: research gate .-> B
~~~

The celestial registry/content manifest is versioned and deployed consistently to every shard; one backend cannot invent an alternate body or projection. The cluster address is a versioned tuple: UniverseId, RealmId, SystemId, SectorId, optional Body/DimensionId, and **local** position. Routing envelopes add OwnerEpoch and BackendId. The epoch travels with every resolved address but is kept outside the stable location tuple so ownership reassignment does not rename a place or a ship; it is never part of a ship's durable identity. ADR-0025's exact celestial long coordinates, per-system scale, local sector lattice, named coordinate spaces and bounds remain the per-world geometry. Do not encode astronomical distance in Minecraft world coordinates. Different backend worlds may reuse local coordinates because ShardId disambiguates them. Before VC-18 and its migration implementation, ship lookup must use (ShardId, world-local ShipKey); a globally unique ShipKey is not yet available. Each shard has a separate world generation and one writer. No world folder is mounted writable by two JVMs.

The Laravel cluster module owns the durable ShardId-to-backend lease record in PostgreSQL. Acquire/renew/release is a transaction using database time and compare-and-swap; every new grant increments a signed PostgreSQL `BIGINT` epoch in the range `1..2^63-1`; exhaustion refuses new grants and requires an explicit migration, never wrapping or reusing an epoch. Shard control states are UNASSIGNED, STARTING, ACTIVE, DRAINING, MAINTENANCE and RECOVERY_REQUIRED. Graceful drain blocks new routes, waits for a consistent checkpoint, releases the lease and reassigns from a sealed world generation. Boot recovery validates artifact/content/world versions and the current epoch. Operator override is audited, increments the epoch and cannot bypass a failed consistency check. Every route, transfer, durable outbox record and side effect carries the epoch. Backend admission fails closed when its lease is lost or cannot be renewed before expiry; the gateway stops routing to it. A renewal safety margin and monotonic local deadline account for bounded clock skew; if that bound is unknown, automatic reassignment pauses. Every shared durable sink validates the current database epoch independently, so a partitioned JVM cannot commit stale writes even if it still displays an old local view. Node Agent kills or quarantines the stale process and never promotes an unsealed local world copy. Epoch validation must exist at every durable commit boundary, not merely in a health dashboard. If a host dies before a consistent world checkpoint, recovery remains unavailable until the snapshot/journal consistency policy is proven; an automatic split-brain failover claim would be false. The no-loss target assumes the last committed world generation, journal and blob are durably recoverable. Loss outside the chosen RPO must surface as a recovery incident.

### Battle mode and Node Agent

~~~mermaid
flowchart LR
  G[Gateway] --> LB[Battle lobby]
  LB --> Q[Queue / match allocation API]
  Q --> C[(Control plane: desired match/instance state)]
  C --> N[Node Agent on private host]
  N --> I[Disposable Battle JVM from immutable artifact + template]
  I --> R[Real Voidcraft simulation + committed result]
  R --> C
  C --> LB
  N -. observed state, logs, metrics .-> C
~~~

The initial single-server alpha issues [#311–#330](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/335) stay valid. The cluster Battle slice starts with one disposable match JVM, and [#333](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/333) must retain its A-vs-B measurement requirement unless an owner-approved ADR revises it. Node Agent receives desired artifacts/instance specs through a private authenticated API, checks an allowlisted manifest, allocates a private port and isolated world directory, starts/drains/stops a systemd-managed JVM, and reports observed state. It cannot run arbitrary commands from a web product or public game packet. Reconnect uses MatchId/Player UUID and current instance epoch; a crashed instance yields an explicit failed/abandoned result, not a fabricated win.

### Laravel, payment, and entitlement delivery

~~~mermaid
flowchart LR
  U[Player / merchant] --> WEB[Laravel website + tenant storefronts]
  WEB --> PAY[Payment provider hosted checkout]
  PAY -->|signed webhook| WH[Laravel verify + deduplicate]
  WH --> ORD[(Tenant-scoped order/payment ledger)]
  ORD --> ENT[(Entitlement)]
  ENT --> JOB[(Delivery job + retries)]
  CON[Official Fabric or third-party connector] -->|initiates outbound TLS poll/stream| JOB
  JOB -->|delivery batch response| CON
  CON --> LOC[(Durable applied DeliveryId ledger)]
  CON -->|ACK DeliveryId| JOB
  WEB --> ACC[(Accounts + UUID links)]
  WEB --> CP[(Separate cluster-control schema and service auth)]
~~~

The payment provider owns card details and external settlement. Laravel creates provider checkout but only verified provider-side events or reconciliation mark an order paid. Browser redirects show status and never authorize fulfillment. Within a database transaction, deduplicated provider event processing creates the paid transition, entitlement and delivery outbox once. Connector delivery is **at least once**; the connector durably records DeliveryId atomically with, or before a recoverable application protocol for, the Minecraft reward, then ACKs. A console command whose effect and ledger write cannot be made atomic is not automatically exactly-once: restrict such products or define a product-specific reconciliation/compensation procedure. Refunds revoke future access and schedule reversible compensation when supported; irreversible rewards need explicit operator handling. Offline servers retain pending jobs. Third-party credentials are tenant scoped and outbound only. Official Voidcraft is tenant 1, using the same order/entitlement/delivery path as customers, with a Voidcraft-specific interpreter at the mod boundary.

A one-time short-lived link code is issued by Laravel; an authenticated backend claims it with the verified Minecraft UUID. Rate limit and audit both sides. Website profile/commerce identity is shared across realms; Survival ships, items, cargo and credits stay in Survival; Battle loadout/rating/match state are separate. No inventory is copied by realm switch. Before publishing paid products, review the current [Minecraft Usage Guidelines](https://www.minecraft.net/en-us/usage-guidelines) for every product category and storefront disclosure.

## 5. Transfers, failure recovery, and storage

### Player handoff: the first durable distributed transaction

~~~mermaid
sequenceDiagram
  participant A as Source backend
  participant C as Control plane journal
  participant B as Destination backend
  participant G as Velocity
  A->>C: Request TransferId, source epoch, target ShardId
  C->>B: Reserve player and expected schema/version
  B-->>C: READY or reject
  A->>C: Freeze and persist bounded realm-scoped snapshot
  B->>C: Read staged bytes; validate schema, checksum, UUID, realm
  B-->>C: READY with matching snapshot digest
  C->>C: CAS route/player authority to destination epoch
  C->>G: Route Player UUID to destination
  G->>B: Connect player with TransferId
  B->>C: Activate and ACK
  C->>A: Retire source session
~~~

States: REQUESTED, DESTINATION_RESERVED, SOURCE_FROZEN, SNAPSHOT_DURABLE, DESTINATION_READY, COMMITTED, DESTINATION_ACTIVE, FINALIZED (plus ABORTED before commit). For v1, the source writes a versioned realm-scoped player snapshot to a PostgreSQL bytea staging row through the control API, with UUID, source/destination epochs, byte length, SHA-256 digest and TransferId. The provisional maximum is 8 MiB; an oversized or corrupt snapshot refuses handoff and keeps the player at the source. Destination reads and validates the exact staged bytes and returns READY with the digest before route CAS. Terminal snapshot bytes are retained for seven days (or longer while recovery is open), then purged; journal/audit metadata follows the longer operations retention policy. A later object-store pointer needs a versioned contract/migration. PostgreSQL journal/route CAS is the durable decision. Duplicate TransferId is idempotent. Before COMMITTED, reconnect returns to source if its lease is valid; after COMMITTED, reconnect routes to destination even if the gateway died. Destination unavailable before commit causes rollback/unfreeze; after commit it waits for recovery or another fenced destination. Player-visible outcome and operator query by TransferId are required for every state. Gateway switching alone, in the first network slice, is not this feature.

### Physical ship handoff: research contract only

The current [ADR-0025 D7](../../docs/decisions/0025-space-dimension-sectors-celestial-registry-and-transitions.md#L286) prepare/commit/settle is an **in-process sector-transition** transaction that calls ShipRelocationPort. Its unsupported production binding remains unsupported. A distributed transfer must wrap or supplement it with a separate durable journal and authority CAS, not rename its commit or assume a VS cross-process API. The currently qualified [VS 2.4.11](https://github.com/ValkyrienSkies/Valkyrien-Skies-2/releases/tag/release/2.4.11) has no supported export/import contract; an in-process command uses internal Core types ([source](https://github.com/ValkyrienSkies/Valkyrien-Skies-2/blob/release/2.4.11/common/src/main/kotlin/org/valkyrienskies/mod/common/command/commands/TeleportCommand.kt)).

Target journal: REQUESTED -> SOURCE_FROZEN -> SNAPSHOT_DURABLE -> DESTINATION_RESERVED -> DESTINATION_READY -> COMMITTED -> SOURCE_RETIRED -> FINALIZED. Before commit, source remains the sole authority and destination is inert; after a PostgreSQL CAS of ShipKey authority/epoch/snapshot pointer, only destination may activate and source can only retire. Player transfer follows commit. Recovery reads stage, epoch, snapshot checksum and world-generation manifest; every action is idempotent. Source crash before a durable snapshot must recover from its authoritative world generation or fail closed. Destination crash after ready but before commit must discard/rebuild staging. Source crash after commit must not resurrect from an old world. This is a **target guarantee for process crashes and restarts with intact durable source storage**, contingent on working import, durable freeze, snapshots and fencing. A host/disk loss before the snapshot has only the tested backup/journal RPO; until that RPO is chosen and a restore drill passes, the system must show RECOVERY_REQUIRED and never fabricate a new ship or claim zero loss.

~~~mermaid
sequenceDiagram
  participant S as Source ship backend
  participant J as Durable transfer journal/directory
  participant B as Destination ship backend
  participant G as Gateway
  S->>J: Freeze commands; write versioned snapshot + checksum
  J->>B: Reserve destination; load staged snapshot
  B-->>J: READY after fidelity/schema validation; still inert
  J->>J: CAS ShipKey owner epoch and blob pointer
  J-->>S: Retire source; stale epoch refused
  J-->>B: Activate destination under new epoch
  J-->>G: Player/passenger routes may now change
  B->>J: Finalize; retain audit and cleanup staging
~~~

The proposed **canonical** snapshot is a versioned, checksummed manifest plus bounded chunks. This field policy is a research target, subject to VC-18 and the VS prototype:

| Category | Canonical bytes to preserve | Recompute or refuse |
|---|---|---|
| Identity/content | Globally allocated ShipKey after migration, ship class, source/target ShardId, owner epoch, schema/content versions and checksum | VS runtime ship ID is destination-local, never durable identity. |
| Physical hull | Block positions/palette/states, supported block entities and inventories, structural damage and ownership/faction if implemented | Rebuild VS body, block indexes, mass/center of mass/inertia and chunk tickets; refuse unsupported block entities. |
| Systems | Persistent component keys/health; power priorities and stored energy; reactor heat/coolant; shields/tuning; weapon mounts/magazines/stored torpedoes; atmosphere/compartment/door state; cargo | Rebuild power topology, sensor indexes, transient caches and per-observer knowledge. In-flight projectiles follow [the current guided-weapons non-persistence semantics](../../docs/decisions/0036-guided-weapons-lock-contract-and-point-defense.md#L249) and must be settled/transfer refused rather than silently copied. |
| Motion/crew | Orientation, local pose mapped into target address, linear/angular velocity, passenger UUID and ship-relative offsets | Recreate physics-thread objects. Revalidate passenger state with committed player handoff; revoke station/control leases. |
| Orders/external links | No automatic kept-course/autopilot or Helm power/throttle continuation in v1, matching current restart behavior | Active tow/dock/hangar operations and unsettled external interactions block transfer until safely released; no implicit cross-shard tether. |

The blob manifest records byte length per chunk, SHA-256, source artifact/world generation and compatibility range. Metadata, authority epoch, checksum, state and blob URI live in PostgreSQL; bytes live in private object storage or sealed shared storage during prototype. Capital-hull size, fidelity and VS import remain unproven. The current world-local ShipKey/VS-id mapping ([ADR-0008](../../docs/decisions/0008-ship-identity-persistence-and-migration.md#L34)) needs a cluster-global identity/fail-closed recovery ADR.

### Storage and recovery matrix

| State | Durable authority | Cache/projection | Restore/fence rule |
|---|---|---|---|
| Worlds and local ship/component state | Owning Survival backend's sealed world generation and Voidcraft versioned files | None as authority | One writer; checkpoint/restore with matching epoch, artifact and content versions. |
| Shard/player route, leases and transfer journals; global ship route only after identity migration | Cluster schema in PostgreSQL through Laravel control plane | Gateway/Redis short TTL | DB CAS/epoch wins; cache invalidation is a hint. |
| Game credits and inventory | Voidcraft gameplay ledger/state in a separate PostgreSQL role or fenced shard save, per approved economy ADR | Web read projection | Do not let Laravel commerce mutate game balance. Require transaction/idempotency before multi-shard spending. |
| Accounts, orders, payment status, entitlements, deliveries, audit | Laravel commerce/account schemas in PostgreSQL | Redis queues/presence | Verified event ledger and durable outbox; restore with provider reconciliation. |
| Ship blobs, battle templates, backups | Private versioned blob/object store when size warrants | Local download cache | Checksum, schema and matching metadata manifest; restore drill. |
| Ephemeral presence, routing hints, matchmaking queue | Reconstructible Redis or in-process state | N/A | Loss does not erase purchase, ownership or transfer truth. |

Back up world plus Voidcraft files at a consistent barrier, PostgreSQL with point-in-time capability, object blobs and manifest, Laravel uploads, and deployment configuration. Run restore drills into isolated networks, compare checksums and logical authority, and document RPO/RTO from measurement. A failed restore blocks production. A PostgreSQL outage freezes new ownership/transfer/payment fulfillment decisions; existing simulation may continue only until its valid lease deadline and only within its fenced local shard. A Redis outage degrades queues/presence without rewriting durable truth.

### Failure outcomes and operator visibility

| Failure | Durable authority and recovery | Player/operator outcome |
|---|---|---|
| Gateway dies during player handoff | PostgreSQL transfer journal/route CAS decides; restarted gateway reads committed destination or valid source. | Player reconnects to decided backend or receives a retryable unavailable message; TransferId shows last stage. |
| Source dies before ship snapshot | Old authoritative sealed world generation remains recovery source; no destination commit. | Ship travel pauses; operator sees SOURCE_FROZEN or prior stage and recovery prerequisite. |
| Destination dies after ship READY | If not committed, source remains authority and staged destination is discarded/rebuilt. If committed, only new owner may recover from the durable blob. | No second active ship; operator sees ShipKey, TransferId, epoch and checksum. |
| PostgreSQL unavailable | No new leases, route CAS, match allocation or payment transition; current lease expires and backend fails closed. | Maintenance/unavailable message; alarms identify database dependency and last valid epoch. |
| Redis unavailable | Rebuild presence/queue/cache from durable records or pause ephemeral matchmaking. | Existing paid/ownership/transfer truth survives; operator sees cache outage, not an invented payment failure. |
| Verified webhook repeated or connector ACK lost | Unique provider event and DeliveryId ledgers return prior result; connector reconciles local effect. | Purchase history reflects one order/effect; OrderId, PaymentId and DeliveryId trace the attempt. |

Logs, traces and the operator API carry Player UUID, ShipKey, TransferId, OrderId, PaymentId, DeliveryId, MatchId, ShardId, BackendId and NodeId as applicable, plus epoch, artifact commit and correlation ID. The control plane provides indexed lookups for “where is player/ship,” “who owns shard,” “which node/build runs backend,” “why is transfer stuck,” “was order paid/delivered,” and “why did match fail.” Sensitive commerce and player data are scope filtered. Telemetry/alerts cover lease expiry, stale-owner refusal, route failures, tick/GC, voice route loss, journal age, delivery age and restore age. Retention and access rules are set in the observability ADR; operators should not have to correlate unrelated raw logs manually.

## 6. Single-authority data map

| Entity or fact | System that decides it | Durable store / other views |
|---|---|---|
| Web account, password/session | Laravel account module | Account DB; gateway sees signed/verified identity only. |
| Minecraft UUID link | Laravel account module after backend proof | Account DB; backend sees link status. |
| Authenticated Minecraft connection and current backend | Velocity gateway at connection time, constrained by control-plane route epoch | Gateway memory; route decision journal in cluster DB for reconnect. |
| Realm membership and entitlements | Laravel account/commerce | Account/commerce DB; backend caches scoped claims. |
| Survival shard owner, BackendId, NodeId, lease epoch | Laravel cluster coordinator | Cluster DB; agents/gateway observe. |
| Node capacity and process health | Node Agent observes; cluster coordinator decides assignment | Telemetry plus desired/observed records; no self-reported owner grant. |
| UniverseAddress and celestial registry | Voidcraft space model/content authority | Versioned world/content registry; cluster directory maps ShardId to backend. |
| ShipKey and authoritative shard location | For v1, owning backend identifies a ship by (ShardId, local ShipKey); after a global-ID migration ADR, cluster ship directory decides global ShipKey location/epoch | Initial shard-local world; later cluster DB directory. Backend always owns local pose and world state. |
| Ship physical blocks, systems, kinematics, passengers | One fenced Voidcraft backend | Its world and Voidcraft files; snapshot only during transfer. |
| Survival inventory, cargo, credits, faction reputation | Voidcraft Survival domain | Fenced world/ledger; Laravel has read projection if needed. |
| Battle loadout, rating and match history | Voidcraft Battle rules decide; cluster/Battle results module persists accepted events | Separate Battle schema, not Survival inventory. |
| Match allocation and instance lifecycle | Laravel cluster coordinator decides; Node Agent executes | Cluster DB and agent observed state. |
| Damage, winner and gameplay match result | Authoritative Battle backend for the current instance | Authenticated/idempotent result to durable Battle ledger only with current MatchId, instance generation and epoch; stale instance refused; no gateway calculation. |
| Administrative failed/abandoned match status | Laravel cluster coordinator from fenced instance lifecycle | Durable Battle ledger records the failure; it cannot invent a gameplay winner. |
| Tenant, storefront, product, price, coupon | Laravel commerce | Tenant-scoped commerce DB. |
| Checkout, order, payment/refund/dispute record | Laravel commerce from verified provider state | Commerce DB; provider owns external settlement. |
| Entitlement and delivery state | Laravel commerce | Commerce DB/outbox; connector owns local applied-DeliveryId ledger. |
| Physical reward effect | Minecraft connector/backend under game rules | Local durable effect ledger, ACK projected to Laravel. |

## 7. Versioned API and compatibility contracts

| Boundary | Versioned operations / DTOs | Authentication and failure semantics |
|---|---|---|
| Gateway <-> control plane | BackendDirectoryV1, ResolveRouteV1, DrainNoticeV1, RouteCommitV1; BackendId, ShardId, RealmId, epoch, version set, health revision | Private mTLS or rotated service token with gateway scope; stale epoch refused; last-good cache only while lease valid. |
| Backend <-> control plane | RegisterBuildV1, Acquire/Renew/ReleaseShardV1, PlayerTransferV1, ShipTransferJournalV1, LinkCodeClaimV1, MatchResultV1 | Backend identity tied to NodeId/artifact; epoch and idempotency key required for mutation; fail closed on expired lease. |
| Backend <-> gateway | ReserveConnectV1, ConnectReadyV1, Drain/HealthV1; player UUID, TransferId, destination epoch | Private authenticated channel; gateway never asserts gameplay snapshot validity. |
| Node Agent <-> control plane | DesiredInstanceV1, ObservedInstanceV1, Start/Stop/DrainV1, ArtifactManifestV1 | Agent-scoped credential, private-only, allowlisted operations, generation and command idempotency; no shell strings. |
| Connector <-> Laravel | DeliveryBatchV1, DeliveryAckV1, EntitlementRevocationV1; TenantId, ServerId, DeliveryId, schema | Outbound TLS with tenant/server scoped key, replay protection and durable local dedupe. |
| Provider <-> Laravel | Provider adapter create/capture/refund/reconcile plus provider-specific verified webhook envelope | Verify signature against raw request, store unique provider event ID, handle out-of-order events, reconcile before money-state changes. |

Every DTO has schema version, stable IDs, correlation ID, idempotency key for commands, explicit retryable/permanent errors, and compatible version ranges. Additive fields may be ignored by older consumers only when default behavior is safe. Removal or changed meaning requires a new major version and dual-running migration. Backend registration reports Voidcraft commit, mod/Minecraft/Fabric/VS versions, config and world/content versions; routing refuses incompatible pairs before player movement. Contract fixtures live with the owner schema and run in each consuming repository's CI. No consumer reads another repository's tables.

## 8. ADR and invariant map

| Existing record/invariant | Status and treatment in this proposal |
|---|---|
| [ADR-0001 toolchain/VS baseline](../../docs/decisions/0001-toolchain-vs-physics-baseline.md), [ADR-0005 runtime qualification](../../docs/decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md) | Keep pins/upgrade gate and missing public teleport/create/export boundary. Supplement with a separately qualified cross-process spike. |
| [ADR-0002 boundaries, authority, tick, thread, journal](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md) | Keep Ship API, server authority, per-observer disclosure, P-phase ownership and causality. Supplement with cluster adapter and distributed fences. Reconcile D2 single-END-hook prose with source START+END composition before implementation. D8 cross-model review wording conflicts with [AGENTS.md](../../AGENTS.md#L66); resolve by explicit superseding ADR, not implication. |
| [ADR-0003 budgets/replication](../../docs/decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md), [ADR-0031 observer disclosure](../../docs/decisions/0031-per-observer-sensor-knowledge-and-disclosure.md) | Keep; add gateway/voice/client handoff budgets and cluster load fixtures. No absolute claim without reference host. |
| [ADR-0006 Ship API/coordinates](../../docs/decisions/0006-ship-api-coordinate-lifecycle-and-error-model.md), [ADR-0007 VS adapter conformance](../../docs/decisions/0007-ship-api-adapters-bridge-and-conformance.md), [ADR-0011 force/torque](../../docs/decisions/0011-force-torque-cadence-and-backend-policy.md), [ADR-0062 ship handedness](../../docs/decisions/0062-ship-handedness-port-is-plus-x.md) | Keep. Distributed address wraps, never replaces, named local/world/physics/render coordinates; import must preserve transform/velocity and conformance. ADR-0062 supersedes older +X-starboard wording. |
| [ADR-0008 identity/persistence/migration](../../docs/decisions/0008-ship-identity-persistence-and-migration.md) | Superseding distributed identity/restore ADR needed: current mapping is world-local; reject corrupt/newer identity fail closed rather than reminting an old globally owned ship. Document its heading/body mismatch on corruption handling. |
| [ADR-0009 component registry](../../docs/decisions/0009-component-registry.md), [ADR-0010 incremental discovery](../../docs/decisions/0010-incremental-component-discovery-causal-topology.md), [ADR-0012 power topology](../../docs/decisions/0012-incremental-power-network-topology.md), [ADR-0014 propulsion allocation](../../docs/decisions/0014-placement-aware-propulsion-and-control-allocation.md), [ADR-0016 power allocation](../../docs/decisions/0016-power-generation-storage-allocation.md), [ADR-0017 reactor](../../docs/decisions/0017-reactor-heat-coolant-overload.md) | Keep gameplay behavior. Snapshot only canonical persisted state, then rebuild incremental indexes and derived topology. |
| [ADR-0013 shield regions](../../docs/decisions/0013-six-region-shield-classification.md), [ADR-0020 damage](../../docs/decisions/0020-authoritative-damage-pipeline.md), [ADR-0021 shield power](../../docs/decisions/0021-shield-power-overcharge-collapse.md), [ADR-0022 frequency](../../docs/decisions/0022-shield-frequency-warfare-and-impact-feedback.md), [ADR-0027 production damage](../../docs/decisions/0027-authoritative-production-damage-engine.md) | Keep committed server outcomes and state; neither gateway nor Laravel resolves combat. |
| [ADR-0015 Helm](../../docs/decisions/0015-server-authoritative-helm-assists-and-replication.md), [ADR-0018 station leases](../../docs/decisions/0018-station-sessions-leases-and-the-shared-command-surface.md), [ADR-0019 bridge](../../docs/decisions/0019-bridge-stations-alerts-and-external-view.md), [ADR-0039 sensors](../../docs/decisions/0039-physical-sensors-scan-progression-and-subsystem-targeting.md), [ADR-0040 locks/EWAR](../../docs/decisions/0040-target-locks-guidance-quality-ewar-and-bounded-spoofing.md) | Keep commands/permissions/disclosure. Revoke/revalidate live sessions and control leases across a player or ship transfer. |
| [ADR-0025 space/sector/transition](../../docs/decisions/0025-space-dimension-sectors-celestial-registry-and-transitions.md) | Proposed; keep D1–D6 local-space lattice and exact celestial registry, and D8 versioning principle. Add cluster-level address/shard owner as new ADR. Keep D7 in-process prepare/commit/settle; a separate distributed transaction is needed, and production relocation remains unsupported. |
| [ADR-0026 placed-block ownership](../../docs/decisions/0026-placed-block-ship-ownership.md), [ADR-0030 chunk residency](../../docs/decisions/0030-ship-shipyard-chunk-residency-keep-alive.md), [ADR-0032–0036 atmosphere/fire](../../docs/decisions/0034-compartment-atmosphere-pressure-oxygen-and-life-support.md), [ADR-0037 cascade](../../docs/decisions/0037-end-to-end-cascade-vertical-slice.md), [ADR-0038 repair](../../docs/decisions/0038-physical-repair-and-emergency-cabling.md) | Keep physical causality and residency rules. Ship import must prove blocks, compartments and damage survive, not just the VS body. |
| [ADR-0004 licensing](../../docs/decisions/0004-licensing-and-contribution-terms.md), [ADR-0024 test ship creation](../../docs/decisions/0024-developer-test-ship-creation.md), [ADR-0059 simulation timescale](../../docs/decisions/0059-developer-simulation-timescale.md) | Keep distribution/license decision and approved VS assembler test path. Developer timescale is not cluster lease time; leases use database time. Public client distribution remains gated by existing #321. |
| [ADR-0060 client presentation](../../docs/decisions/0060-client-presentation-pipeline.md), [ADR-0067 fire result channel](../../docs/decisions/0067-fire-result-channel.md), [ADR-0068 ship condition](../../docs/decisions/0068-one-ship-condition-and-honest-damage-control.md), [ADR-0070 component classes](../../docs/decisions/0070-component-classes-and-capital-armour.md) | Keep outcome-derived presentation, honest ship condition and versioned component classes. Transfer recomputes client presentation from committed destination state. |
| [ADR-0077 Helm navigation](../../docs/decisions/0077-helm-throttle-autopilot-and-navigation-target.md), [ADR-0079 artificial gravity](../../docs/decisions/0079-artificial-gravity-and-inertial-dampers.md), [ADR-0082 capital flight](../../docs/decisions/0082-capital-hulls-fly-without-valkyrien-skies-aerodynamics.md), [ADR-0087 Engage All](../../docs/decisions/0087-engage-all-ship-automation.md), [ADR-0091 kept courses](../../docs/decisions/0091-helm-courses-that-outlive-their-pilot.md), [ADR-0098 Helm reset](../../docs/decisions/0098-helm-power-distribution-and-courses-handed-back.md), [ADR-0100 multi-console automation](../../docs/decisions/0100-engage-all-and-kept-courses-hold-the-ships-role.md), [ADR-0106 spread fire, pursuit and return fire](../../docs/decisions/0106-fire-at-everything-pursue-and-destroy-and-return-fire.md), [ADR-0097 arena residency](../../docs/decisions/0097-capital-fleet-arenas-hold-their-ground-and-their-ship.md) | Keep live flight, gravity, automation and arena rules. First ship import follows existing restart policy: no saved kept course/autopilot and reset Helm power/throttle; Battle instance reset must sweep forced chunks and ships. |
| [ADR-0069 capital hulls](../../docs/decisions/0069-streamed-capital-hulls-and-the-cosco-size.md), [ADR-0071 banks](../../docs/decisions/0071-phaser-arrays-weapon-banks-and-own-hull-interlock.md), [ADR-0072 tractor](../../docs/decisions/0072-tractor-beam-simulation.md), [ADR-0076 hangars](../../docs/decisions/0076-hangars-shuttles-and-escape-pods.md), [ADR-0080 VS packets](../../docs/decisions/0080-valkyrien-skies-packets-on-the-server-thread.md), [ADR-0081 tow/dock](../../docs/decisions/0081-tractor-classes-tow-and-dock.md), [ADR-0089 tick cost](../../docs/decisions/0089-server-tick-cost-of-a-capital-hulls-setup.md) | Keep; capital snapshot/restore, active hull cost and physics/thread behavior are explicit ship-handoff and R710 capacity gates. |

Several existing filenames share numeric ADR IDs (for example 0036, 0046, 0047, 0049, 0054, 0064); new records must cite **full filename/title**, and new IDs must be allocated from the repository's actual current registry rather than guessed.

**Proposed ADR inventory** (four mod records are drafted in this branch; other titles remain issue-scoped proposals): Cluster Topology and Universe Address; Backend Identity and Artifact Compatibility; Gateway and Voice Routing; Shard Ownership, Leases, Fencing and World Generations; Distributed Player Handoff; Distributed Ship Handoff and Canonical Snapshot (research-gated); Survival/Battle Realm Separation; Node Agent Privilege and Desired/Observed State; Commerce and Gameplay Economy Boundary; Provider Verification, Entitlements and Fulfillment; Cross-Repository API Versioning; Cluster Observability and Correlation; Failure Recovery, Backup and Restore; Distributed Ship Identity and Fail-Closed Recovery; and ADR-0002 Tick-Hook/Review-Policy Reconciliation. No new ADR is marked Accepted by this proposal.

## 9. Milestones and vertical slices

| Milestone | Exit evidence | Existing work to reuse |
|---|---|---|
| Architecture and contracts | Owner-approved ADRs, repository ownership and v1 DTO fixtures | #37, #333, #334, AGENTS.md |
| Gateway/network foundation | AWS -> Velocity/SVC -> WireGuard -> R710 with two JVMs; private backend, switch, reconnect, drain/kill, logs/latency/bandwidth/voice observations | #324, #325, #330 |
| Shard ownership | Two shard IDs, exclusive owner, incrementing epochs, restart/stale-owner refusal and inspect command | #334 broad research linked, not a prerequisite for narrow slice |
| Player handoff | Durable state transfer, reconnect/crash/idempotent retry | #331 |
| Ship handoff research | Supported VS surface or explicit blocker; canonical snapshot fidelity and restart result | #37, #334, #136 |
| Survival Alpha | Two independently owned shards, player crossing and explicit ship home shard; economy/ownership follows #332, while #334 remains broad research | #332, #334 linked, neither silently closed by the narrow slice |
| Battle Alpha | Existing single-server M1–M3 first; then lobby -> disposable match backend -> result -> reset with reconnect/failure | #311–#330, #333, #335 |
| Platform and Commerce Core | Laravel bootstrap; account link; sandbox verified webhook -> entitlement -> pending delivery -> ACK/refund | website planning issues filed |
| Public website | Landing/info, media, downloads, truthful server status, docs/support, login/profile and purchase views | website planning issues filed; #321 gates downloads |
| Commerce SaaS and Official Store | Tenant isolation and credentials, generic connector, Official tenant 1, policy-reviewed catalog | later issues |
| Pregen and world preparation | Checkpointed planet terrain jobs and bounded meaningful-space precompute; restart/verification | #38–#43 |
| Performance and failure campaign | R710 and real-client profile, capital snapshot, protocol/voice, failure matrix, restore drill | #234, #270, #309, #326, #329 |
| Production deployment | Immutable artifacts, drain/rollback, private management, security review, documented RPO/RTO and public runbook | #328, #330, #335 |

The detailed [issue graph](ISSUE_GRAPH.md) lists all 38 original planning outcomes and the mod implementation expansion, with dependencies, acceptance/tests/security/performance/authority/docs and recommended reasoning per issue. Proposed issue IDs are planning IDs, **not GitHub issue numbers**.

## 10. Known unproven things

1. VS 2.4.11 cross-process ship extraction/import, block entities, inventories, passengers, physics continuity, and supported public APIs; in-process teleport command is not that proof.
2. Canonical snapshot size/time for a million-block capital hull, its stable format and viable object-store threshold.
3. Whether current world-local ShipKey/identity files can be migrated safely to cluster-global authority without reminting or collision.
4. Voice audio gap, group state and per-player route recovery across Velocity backend switch, gateway crash and future multiple edges.
5. FabricProxy-Lite/CrossStitch and exact mod/voice jar compatibility on the pinned Minecraft/VS stack.
6. R710 tick/CPU, storage, GC and network capacity under real gameplay, especially capital ships and several JVMs; RAM alone is not a capacity argument.
7. Cross-shard player latency, persistent state size, crash recovery and gateway route convergence.
8. Single-writer world generation sealing, restore RPO/RTO and split-brain rejection in a network partition.
9. Battle instance cold-start/reset time, crash handling and result durability.
10. Pregen throughput/content fingerprints and planet/space storage footprint.
11. Third-party connector exactly-once *effects* for arbitrary Minecraft console commands, refund compensation and tenant abuse isolation.
12. AWS edge DDoS/voice capacity and multi-edge TCP/UDP affinity.
13. Mojang policy applicability to each proposed paid product and any provider onboarding/merchant model.

## 11. Risk register and experiment order

Scores are 1 (low/cheap) to 5 (high/expensive); discovery cost is effort to learn, not deployment cost.

| Rank | Risk | Impact | Likelihood | Discovery cost | First falsifiable probe |
|---|---|---:|---:|---:|---|
| 1 | VS cannot reconstruct a physical ship in another JVM with supported APIs | 5 | 4 | 3 | Timeboxed API audit plus two-server small-hull import spike; stop on unsupported internals. |
| 2 | Stale backend can emit durable writes or reactivate an old world | 5 | 3 | 4 | Two-backend epoch/fence kill-and-reconnect fault test with sealed world generations. |
| 3 | World/ship snapshot is too large or too slow for capital hulls | 5 | 4 | 4 | Measure Cosco/Tempest snapshot bytes, freeze time, restart and checksum. |
| 4 | R710 misses tick targets under multiple JVMs | 4 | 4 | 2 | Pinned workload on actual host, CPU/thread/GC/MSPT percentiles. |
| 5 | Player handoff duplicates or loses inventory on crash | 5 | 3 | 3 | State-machine fault injection before/after route CAS and reconnect. |
| 6 | SVC route/state fails at backend switch or multi-edge | 3 | 3 | 1 | First AWS/Velocity/WireGuard slice with voice capture; multi-edge later. |
| 7 | Battle instance startup/reset is too slow or leaks world/ships | 4 | 3 | 2 | One match JVM loop, repeated reset and crash sweep. |
| 8 | Commerce duplicate fulfillment/refund inconsistency | 5 | 3 | 2 | Sandbox duplicate webhook, offline connector and lost-ACK test. |
| 9 | Tenant credential escape or cross-tenant data exposure | 5 | 2 | 3 | Adversarial authorization/row-scope tests and compromised connector test. |
| 10 | Pregen fills storage or cannot resume safely | 3 | 3 | 2 | Bounded planet/space job, kill/restart/checksum. |

**First execution experiment after approval:** the production-shaped AWS/Velocity/SVC/WireGuard/R710/two-backend slice. Start with a protocol/version and voice lab, then one private tunnel and one gateway target. Record route/voice behavior and network/CPU/TPS measurements, not a player limit. In parallel, do the cheap VS API feasibility audit before building any ship-transfer dependent gameplay; the full physical-ship prototype remains gated behind player handoff and a new approved issue.

## 12. Owner decisions before implementation

1. K2-Rocket-Apps/voidcraft-prime-website is **confirmed** as the Laravel platform home. Bring the existing `develop` scaffold to green, align `main` and `develop`, and choose the protected-branch policy before dependent app work.
2. **Resolved by [ADR-0102](../decisions/0102-cluster-topology-and-repository-authority.md):** the existing [single-server Public Alpha roadmap #335](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/335) remains first. Cluster architecture and compatibility experiments can run outside its critical path. Existing [#333](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/333) still requires both topology experiments after its prerequisites; no Battle topology winner is selected here.
3. **Resolved for the first slice by ADR-0102:** the four-repository split and K2-Rocket-Apps ownership of gateway and infrastructure are accepted. The privileged Node Agent begins as an allowlisted infrastructure component; a separate repository requires a later release/trust-boundary decision.
4. Choose the first AWS account/region, DNS control and R710 access/network constraints for the network experiment. These are needed for deployment, not for the architecture decision itself.
5. Approve the initial payment provider/merchant-of-record and catalog policy before paid products. Product-specific Minecraft Usage Guidelines review is a release gate.
6. Set acceptable Survival shard recovery RPO/RTO and whether a stranded ship/player waits for operator recovery rather than risking an unsafe automatic failover.
7. Resolve ADR-0002 review-policy conflict and ADR-0008 corrupt identity recovery as explicit ADR work; do not silently pick one sentence.
8. Decide how existing [#332](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/332) match-earned credits relate to the brief’s separate Survival credits and Battle rating. Recommendation: keep Battle rewards separate unless a specific audited conversion rule is approved.

The planning IDs in the issue graph are filed as GitHub issues. Filing and these Proposed ADRs do not approve implementation; each repository still requires its issue prerequisites and review gates.
