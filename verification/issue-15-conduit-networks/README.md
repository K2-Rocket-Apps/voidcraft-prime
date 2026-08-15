# Issue #15 — Conduits, capacity, routing, breakers, isolation, and dirty topology

Evidence for [Issue #15](https://github.com/CrazyMan28/voidcraft-prime/issues/15).
The governing decision record is
[ADR-0012](../../docs/decisions/0012-incremental-power-network-topology.md);
this issue implements its production consumer and changes no decision.

## What runs, and when

Every suite below runs on **every** `./gradlew build`. There is no separate
benchmark mode; convergence and idle-cost assertions are counter-based
(pumps, examined regions, visits), never wall clock, because ADR-0003 D1
reserves absolute phase budgets for the unregistered `ref-server`.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.power.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.power.*'
./gradlew :voidcraft-application:test --tests 'dev.voidcraft.application.power.*'
./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.power.*'
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.power.*'
./gradlew :voidcraft-diagnostics:test --tests 'dev.voidcraft.diagnostics.power.*'
./gradlew :voidcraft-adapter-fake:test --tests 'dev.voidcraft.adapter.fake.PowerNetworkIntegrationTest'
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
scripts/dedicated-server-smoke.sh
scripts/client-smoke.sh
```

## Acceptance criteria to evidence

| Criterion | Evidence |
|---|---|
| Physical placement forms capacity-bearing networks | `PowerNetworkSystemTest.adjacentComponentsFormOneNetwork`, `edgeCapacityIsMinOfEndpointRatings`; fake-adapter `PowerNetworkIntegrationTest.placedBlocksFormNetworks` |
| Add/remove/damage/repair and breaker toggles update only required regions and match the oracle | every `PowerNetworkSystemTest` scenario asserts checksum equality against a `FullRebuildOracle` system fed the same physical history; `PowerNetworkBurstTest.randomizedEditsMatchOracle` (300 randomized edits, checked every 25) |
| Splits, merges, isolation, alternate paths are stable and explainable | `damageSplitsRepairMerges` (isolation cause `DAMAGED_NODE`), `alternateRouteSurvivesCut`, `breakerTogglesIncidentEdges`, `PowerInspectorTest.damagedComponentIsExplained` |
| Unload/reload/restart and split/merge reconcile configuration and identity | `PowerNetworkIntegrationTest.unloadReloadPreservesTopology` (stable keys, equal partition checksum), `PowerPersistenceStoreTest.roundTripPreservesNodeIdsEdgesAndDamageFlags`, `PowerNetworkSystemTest.ownershipMigrationDropsCrossingEdges`, `reconcilingMarksUnsolvable` |
| Engineering commands validated, rate-limited, authoritative, causally logged | `PowerCommandsTest` — unauthorized actor, stale/replayed sequence, ninth-command rate limit, non-breaker and epoch refusals, `POWER_SWITCH` journal entry with exact toggle count |
| Diagnostics report reachability, bottlenecks, isolated segments, backlog | `PowerInspectorTest` — per-network bottleneck (min conducting edge capacity), isolation causes, dirty/backlog counters |
| Benchmarks within budget | tier budgets are pinned to ADR-0003 rows by the Issue #14 `PowerTopologySchedulerTest.tierBudgetsMatchAdr0003`; Issue #15 adds counter-based convergence bounds (`PowerNetworkBurstTest.damageBurstConverges` under 200 pumps for a 120-node 60-hit burst) and the idle assertions (`idlePumpsNothing`, integration idle drain) |

## Server authority and disclosure

- A switch command can only flip `enabled` flags on edges that physical
  conduits already back; `switchCannotCreateConnectivity` pins the edge count.
- `PowerReplicationTest` proves unauthorized observers receive an omitted
  projection and that no projection type has member/cell/route fields.
- `PowerCommands` refuses CLIENT origins that the server-owned
  `PowerSwitchAuthority` does not entitle, before any rate state is allocated.

## Honest gaps

- No in-game conduit block/item content exists yet; the five block ids and
  their discovery rules are registered and proved through the fake Ship API,
  which is the same posture Issues #12/#13/#20 took for their block content.
- `PowerCommands` and `PowerSwitchAuthority` are proved by tests but not
  composed in bootstrap: no engineering command ingress exists before Issues
  #18 (crew/stations) and #49 (networking), and composing the gate against
  nothing would be a placeholder. The journal is wired, so commands journal
  in production the day an ingress calls them.
- Live Valkyrien Skies split/merge still has no engine trigger (ADR-0005 O5);
  ownership migration is proved against registry transfer events.
- Absolute P4/P5 budgets remain blocked on the unregistered `ref-server`.

## Review

Independent review artifacts live in [`review/`](review/).
