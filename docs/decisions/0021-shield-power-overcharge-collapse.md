# ADR-0021: Shield allocation, recharge, emitters, heat, overcharge, collapse, and failure

- **Status:** **Proposed** — each of the six ADR-0013 regions is an independent power-backed
  simulation: recharge demand rides the ADR-0016 allocator as same-tick transient reservations on
  the region's operational emitters, delivered watts split into base charge and commanded
  overcharge under exact integer identities, heat and a deterministic overcharge-stress stock
  drive trips, collapse, recovery, and bounded emitter/relay/console damage intents, and
  Engineering/Tactical command the allocation band and the overcharge ceiling through the
  ADR-0018 station pipeline. Proved by unit, system, station, persistence, replication,
  inspector, fake-adapter, and benchmark tests on every `./gradlew build`.
- **Decision date:** 2026-08-16
- **Owner:** [Issue #21](https://github.com/CrazyMan28/voidcraft-prime/issues/21)
- **Prerequisites:** [ADR-0010](0010-incremental-component-discovery-causal-topology.md),
  [ADR-0013](0013-six-region-shield-classification.md),
  [ADR-0016](0016-power-generation-storage-allocation.md),
  [ADR-0017](0017-reactor-heat-coolant-overload.md),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md)
- **Verification harness:** `ShieldPowerMathTest`, `ShieldPowerBenchmarkTest`,
  `ShieldPowerSystemTest`, `ShieldStationHandlersTest`, `ShieldPersistenceTest`,
  `ShieldPowerReplicationTest`, `ShieldPowerInspectorTest`, and
  `ShieldPowerIntegrationTest` on every `./gradlew build`

## Context

ADR-0013 left each region a static base state: capacity and charge existed but nothing moved
them, `ShieldSystem.DEFAULT_CAPACITY` was a placeholder "until Issue #21 allocates real
generation", and ADR-0016's transient-reservation surface documented shields as its intended
caller. Issue #21 needs each quadrant to demand real watts over real conduit topology, to hold
risky short-term overcharge under a configurable ceiling, and to fail locally and explainably —
without a second power solver, per-tick scans, or a random explosion.

Frequency bypass (Issue #22), weapons and charge reduction by damage (Issue #24), fires, final
Tactical UI, and shield rendering/audio remain out of scope. Emitter block content and a
discovery rule for placeable emitter blocks also remain later content, exactly as reactor and
coolant blocks did in ADR-0017.

## Decision D1 — Emitters are attached loads; demand is a same-tick transient reservation

A shield emitter (`voidcraft:shield/emitter`, ADR-0013 D5) is not a power-graph node. It joins a
conducting published network by ADR-0016 D5's adjacency rule — same cell or face neighbour,
ties to the smaller network id — as a `PowerAttachedLoad` whose base demand is zero. Each tick,
P3 computes every region's recharge and overcharge need with `ShieldPowerMath.demand` and
reserves it on the region's operational emitters through the ADR-0016 D7 transient surface,
split evenly with the remainder to the earlier emitters in association order. An idle emitter is
therefore not a load at all, an idle fleet reserves nothing, and **no quadrant is granted energy
without a powered, reachable emitter path**: an emitter with no adjacent conducting node sheds
`ISOLATED`, and rerouting is nothing but the next published view.

Emitters default to the `NORMAL` band. `shield.set_allocation` ranks a region by commanding
every associated emitter through `PowerAllocationSystem.setPriority`, so the band persists with
the ADR-0016 D8 allocation state and the allocator itself stays shield-ignorant.

## Decision D2 — Nominal capacity is emitter-derived; charge moves by whole watt-ticks

A region's nominal capacity is `perEmitterCapacityWattTicks × operational emitters`. Losing an
emitter sheds the charge it supported (vented, on the ledger); losing the last one makes the
region inoperable — overcharge vents at once, the region keeps its last-known capacity, and its
charge decays by `unsupportedDecayPerTick` until emitters return or it reaches zero. Retaining
the capacity is what makes the decay gradual: clamping to the zero nominal would vent the whole
charge in one tick and make the decay rate dead data. Association is disjoint across the bank —
one emitter may feed one region — because the step reads each emitter's served watts once per
associated region, and a shared emitter would let one delivered watt charge two quadrants.
Charge and capacity remain the ADR-0013 doubles for schema continuity, but Issue #21 only ever
moves them by whole watt-ticks, so every value is an exact integer and the energy identity is
exact. Every balance field carries an ADR-0020 D3-style range bound (`ShieldTuning`,
`ShieldRegionState.MAX_CAPACITY`, `MAX_EMITTERS`) so that no legal tuning can overflow the
integer arithmetic; an out-of-range tuning is refused at construction, never truncated at run
time:

```text
floor(charge) + overcharge + delivered == floor(charge') + overcharge' + vented
```

`vented` — capacity clamps, unsupported decay, protective venting — is a named term, never a
silent loss. The heat identity is ADR-0017 D3's shape: `heat + heatIn == heat' + heatRemoved`,
with `heatIn` from recharge work plus holding overcharge, and removal from a passive term plus
per-emitter cooling.

## Decision D3 — Overcharge is bounded by data and risk is a deterministic stress stock

`shield.set_overcharge` commands a ceiling in permille of nominal capacity. The server's
maximum is `ShieldTuning.maxOverchargePermille` — balance data, not architecture — and a
command past it is refused `OVERCHARGE_LIMIT`. Delivered watts fill base charge first, then
overcharge up to the commanded ceiling. While overcharge is held, an integer stress stock grows
with the permille above nominal and a bonus while heat is at or above warning; it decays only
when no overcharge is held. There is no randomness anywhere: risk follows real delivered power,
heat, duration, and emitter state, so every failure names its cause.

## Decision D4 — Ordered thresholds, protective trips, collapse, and recovery

Heat thresholds are ordered `warning < trip < collapse`; stress thresholds `trip < collapse`.
With `autoTripEnabled`, protection trips the region at either trip threshold: overcharge vents,
stress resets, and the region refuses power for `tripCooldownTicks`. Crossing a collapse
threshold — reachable by ignoring both alarm stages, or by disabling protection — vents
everything, sets the ADR-0013 `collapsed` flag (independent of `enabled`, as that record
requires), and starts `collapseRecoveryTicks`. A collapsed region recovers only after the
countdown **and** once heat is below warning, discharged. While heat is at or above the
collapse threshold, each tick queues emitter damage intents.

## Decision D5 — Consequences stage in P5 and commit in P8, bounded and causal

The P5 step reads only the last allocation view and the bank; it mutates nothing and repeats in
the same tick return the staged picture unchanged rather than advancing twice from one
delivery. Staged region states commit in P8 through one batched `ShieldSystem.replaceRegions`
call — one revision bump per ship per tick, only when something changed, so an idle full
quadrant never churns revisions or dirty bits. Damage intents commit through the component
registry's ordinary damage path, bounded by `damageIntentBudgetPerTick`, in deterministic
region-then-association order, and **one component takes at most one intent per tick**: a
relay conduit adjacent to every emitter of a collapsing region is damaged once, not once per
emitter. Intents queue as: emitters on damaging ticks; on an overcharge-driven collapse, each
distinct relay (the conducting node an emitter attaches through, found by the same D1
adjacency rule against a per-collapse cell index) and a component at the commanding console's
cell, the station recorded when the overcharge was commanded. A stale bank revision skips the
whole commit — the next tick recomputes rather than committing stale mutations — and the
published per-tick view advances only on commit, so observers are never shown a trip or
collapse that did not become authoritative. Journal entries append on transitions of alarm,
trip, and collapse state only (`CausalKind.SHIELD_POWER`, topic `SHIELD_STATE`); power
starvation rides on those entries and on the projection but is deliberately not itself a
transition key, so oscillating delivery cannot flood the shared bounded journal.
`ShieldFailureEffectHook` receives committed trips, collapses, recoveries, and damage so the
fires/sparks issues can subscribe to authoritative outcomes.

## Decision D6 — Commands ride the station pipeline; the origin gate stays

`shield.set_allocation` (POWER domain — Engineering) and `shield.set_overcharge` (SHIELDS
domain — Tactical) are DESIRED_STATE kinds targeting a new `CommandTarget.OnRegion`, so two
regions coalesce independently on `(kind, target)`. Role, lease, rate, and context are the
pipeline's ten stages (ADR-0018); resource and current state are the handler's: over-limit is
`INSUFFICIENT_RESOURCE`, a collapsed/tripped/emitterless quadrant is `COMPONENT_UNAVAILABLE`,
and standing down to 1000 is always allowed. `ShieldPowerSystem` refuses every CLIENT origin
before reading state, keeping ADR-0013 D6's rule; there is no second client ingress and no
second sequence space. Heat injection is SERVER-origin fault injection, not a gameplay command.

## Decision D7 — One store; version 2 appends the power stocks

The per-quadrant stocks — heat, overcharge, stress, trip and recovery countdowns, commanded
ceiling — live on `ShieldRegionState` and persist in the existing ADR-0013 shield store at
schema version 2. A version-1 file loads with cold stocks: the first migration in that store's
chain. One file owns the energy, so a restart cannot duplicate it; derived per-tick flows are
never persisted. Dirty-only writes and retirement deletion are unchanged.

## Decision D8 — Role-scoped detail, relation-scoped aggregate, revision-coalesced deltas

`ShieldPowerProjector` produces per-quadrant gauges (permille of thresholds), demand, delivery,
shed reason, and flags for observers whose seated role holds SHIELDS or POWER — the same table
that admits the commands, so display and command entitlement cannot drift. Everyone else gets
`omitted()`, never redacted rows; the ADR-0013 owner/ally aggregate is untouched, and opponents
still receive nothing here. The projection carries the bank revision, and a matching
acknowledged revision returns no rows, which is the delta-coalescing surface.

## Rejected options

| Option | Reason rejected |
|---|---|
| Shield regions as power-graph CONSUMER nodes | Emitters already exist as ADR-0013 components without extensions; attached-load adjacency is the smaller contract and ADR-0016 D7 named this caller |
| A ship-wide shield energy pool | Issue invariant: quadrants are independent; summaries are derived views |
| Random overcharge failure | The repository's standing rule: outcomes follow real state; stress is deterministic |
| Hard-coding the overcharge maximum | Issue non-goal: balance numbers are `ShieldTuning` data |
| A second shield persistence store | Two files owning one energy stock is how a restart duplicates it |
| Integer-typed charge fields (schema break) | Doubles holding exact integers keep every ADR-0013 consumer and file readable; the identity tests compare exactly |
| Committing region states in P5 | Bank mutations are P8; staging keeps the solve read-only |
| A separate client command gate with its own sequences | ADR-0018 D7 records the double-gating defect; the pipeline is the one ingress |

## Honest gaps

- No emitter block or item content, and no discovery rule for placeable emitters; emitters are
  registered components, associated through the ADR-0013 surface, matching ADR-0017's
  no-block-content posture.
- Weapon absorption still does not reduce charge; ADR-0020's stand-in cap remains until Issue
  #24 consumes the real quadrant stocks.
- Console damage attribution is runtime state: a restart or a lifecycle fence between the
  overcharge command and a collapse forgets which console asked, and the collapse then damages
  emitters and relay only. The recorded cell is resolved to a component at collapse time, so a
  console broken and replaced by another component in between consequences whatever occupies
  the cell.
- `injectHeat` is the SERVER-origin fault-injection surface and has no production caller; its
  server-only nature is enforced by the absence of any ingress, the same posture as
  ADR-0017's cooling-damage injection.
- The fires/sparks hook has no production subscriber yet; it exists for the issues that own
  those effects.
- Live Valkyrien Skies two-client shield command contention on a dedicated server is a
  documented absence, the same posture as Issues #15–#18; two-client authority is proved at the
  station-protocol and fake-adapter layers.
- Absolute P5 budgets remain blocked on the unregistered `ref-server`; the benchmark asserts
  exact conservation and an instrument-mode ceiling, never wall-clock budgets.

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.shield.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.shield.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.station.ShieldStationHandlersTest'
./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.shield.*'
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.shield.*'
./gradlew :voidcraft-diagnostics:test --tests 'dev.voidcraft.diagnostics.shield.*'
./gradlew :voidcraft-adapter-fake:test --tests 'dev.voidcraft.adapter.fake.ShieldPowerIntegrationTest'
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
./gradlew checkLifecycleEvidence checkForceEvidence
scripts/dedicated-server-smoke.sh
scripts/client-smoke.sh
```
