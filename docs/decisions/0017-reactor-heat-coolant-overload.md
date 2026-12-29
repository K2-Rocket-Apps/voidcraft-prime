# ADR-0017: Reactor output, heat, coolant, overload, and recoverable cascades

- **Status:** **Proposed** — every generator node carries a server-owned
  reactor state machine whose ramped output ceiling bounds P5 generation; heat
  follows utilized watts through an exact integer identity; coolant loops,
  flushes, and injected cooling damage change removal capacity; over-capacity
  networks stress their breakers until a bounded, budgeted trip queue opens
  them through the same authoritative switch path Engineering uses; and every
  material transition preserves its cause in the journal. Proved by unit,
  system, fault-injection, persistence, projection, inspector, and
  fake-adapter tests on every `./gradlew build`.
- **Decision date:** 2026-08-15
- **Owner:** [Issue #17](https://github.com/CrazyMan28/voidcraft-prime/issues/17)
- **Prerequisites:** [ADR-0012](0012-incremental-power-network-topology.md),
  [ADR-0016](0016-power-generation-storage-allocation.md)
- **Verification harness:** `ReactorMathTest`, `OverloadMathTest`,
  `PowerGenerationCeilingTest`, `ReactorThermalSystemTest`,
  `ReactorPersistenceTest`, `ReactorReplicationTest`, `ReactorInspectorTest`,
  `PowerTickDriverTest`, and `ReactorThermalIntegrationTest` on every
  `./gradlew build`

## Context

ADR-0016's allocator treats declared generator capacity as instantly and
permanently available, so transient loads carry no physical risk and failure
has no cause. Issue #17 needs generation to lag demand, waste heat to
accumulate against real cooling capacity, over-capacity conduction to trip
protective devices, and every one of those outcomes to be recoverable by crew
action and explainable after the fact — without a per-edge current solver,
per-tick whole-ship scans, or a random global explosion.

This issue does not place reactor/coolant block content, author the crew
Engineering console UI, implement the final repair loop, or integrate weapons
and shields. Those remain later issues.

## Decision D1 — Every generator node is a reactor with a ramped ceiling

`ReactorThermalSystem` owns one `ReactorState` per GENERATOR node: a mode
(`RUNNING`, `SHUTTING_DOWN`, `SHUTDOWN`, `SCRAMMED`, `RESTARTING`), an output
ceiling in watts, stored heat, coolant, cooling damage, decay heat, restart
countdown, and a commanded target. The ceiling moves toward the target by at
most `rampUpWattsPerTick` / `rampDownWattsPerTick` per tick and is zero in
`SHUTDOWN`, `SCRAMMED`, and `RESTARTING`. The default target is **AUTO**:
last tick's utilized output plus `autoHeadroomWatts`, clamped to declared
capacity, so an idle reactor idles down instead of venting heat forever.
Classes are balance data, not architecture: a node whose declared capacity is
at least `warpCoreThresholdWatts` uses the warp-core tuning profile, anything
smaller the auxiliary profile, both fields of `ReactorTuning`.

## Decision D2 — The allocator takes a generation ceiling, not a new solver

`PowerAllocator.allocate` gains a per-node generation-ceiling map; a
generator contributes `min(declaredCapacity, ceiling)` and a missing entry
means the declared capacity, so ADR-0016 callers and tests are unchanged.
The conservation identity is untouched. Per-reactor utilized watts are the
deterministic merit-order fill (node-id order) of the network's utilized
generation (`generation - unused`), replayed from the flow totals rather
than carried through the allocator.

**Amendment 1 (PR #1065): every core is filled to its coolable line first.** The fill now runs in two passes in
node-id order: each generator first takes load up to `min(its ceiling, its coolable line)`, and only what none can take
within its line is filled above, again in node-id order (`ReactorMath.meritOrderUtilized(ceilings, coolable, total)`).
The line is the one its cooling holds that tick, `ReactorMath.coolableWatts(state, profile)`: what `tick` will remove
(damaged cooling and exhausted coolant lower it) less its idle and decay heat, so a core with half its cooling gone is
not filled to the line of an intact one while an intact one idles. It equals the profile's `coolableWatts()` for an
intact core with coolant and no decay heat. The hull's shared heat is not counted in it. A plain node-id fill put a whole plant's load on its
first core: a Strake staged on a slow server ran core 1 at 960 W against a 528 W line while its other cores idled,
and scrammed it on heat before her `-cores` step capped her; each first core of the Aeternum's four buses gathered
about 4.5 million units of heat before her cap, which a core held at exactly its line never sheds. The total each network uses
is unchanged, so the allocator, the conservation identity and every flow are untouched; only which core makes the
watts moves. `ReactorMathTest.meritOrderFillsEveryCoreToItsCoolableLineFirst`,
`ReactorMathTest.coolableLineFollowsTheCoolingTheCoreStillHas`,
`ReactorThermalSystemTest.damagedCoolingLowersTheLineTheFillStopsAt`, `MatchStagingPaceIntegrationTest` and
`AeternumSpawnTest` hold it. What heat a core still gathers is ramp-up spill: while some of a network's cores still
ramp from their 2,048 W idle headroom at 1,024 W a tick, a load step larger than they can take goes above the lines of
the cores that have ramped, in node-id order. Spawned alone, the Aeternum's 18-core bus put 2,048 W over the lines of
its lowest five cores for one tick and 1,364 W over the first for one more (1,024 + 682 = 1,706 units on core 1), and
a second step three ticks long left 5,632 on three others, before her cap set every core's target to its line. That is
under 0.12% of the strategic warning heat; a core held exactly at its line keeps it.

## Decision D3 — Heat is an exact integer stock per reactor

Each tick, per reactor:

```text
heatIn  = utilized * heatPerHundredWatts / 100  (floor)
        + idleHeatPerTick (RUNNING or SHUTTING_DOWN)
        + decayHeat       (SCRAMMED aftermath, declining linearly to zero)
removal = coolant > 0
        ? coolingRemovalPerTick * (1000 - coolingDamagePermille) / 1000
        : passiveRemovalPerTick
heatOut = min(heat + heatIn, removal)  [+ flushHeatRemoval on a flush]
heat'   = heat + heatIn - heatOut
```

`heatBefore + heatIn == heatAfter + heatOut + flushed` holds exactly. Coolant
regenerates by `coolantRegenPerTick` up to `coolantMax`, boils off by
`coolantBoilPerTickAboveWarning` while heat is at or above `warningHeat`, and
a flush consumes `flushCoolantCost` at once. Cooling damage is injected by a
SERVER-origin fault call and repaired the same way; it stands in for damaged
cooling paths until block content exists.

## Decision D4 — Thresholds, protection, and the only catastrophic path

`warningHeat < criticalHeat < damageHeat` per tuning profile. At or above
`criticalHeat` a reactor with `autoScramEnabled` SCRAMs through the same
internal transition the Engineering command uses. At or above `damageHeat`
the reactor's component loses `healthDamagePerDamagingTick` health per tick;
health reaching zero sets the component INOPERATIVE, which ADR-0012 already
maps to a damaged, non-conducting node. That is the only catastrophic path,
it is entered only by ignoring two alarm stages, and every damaging tick is
journaled with its thermal cause.

## Decision D5 — Overload stresses breakers; trips are budgeted and causal

A published network's carrying rating is
`conduitCount * conduitRatingWatts + breakerCount * breakerRatingWatts` —
counts the published aggregates already carry, uniform ratings matching the
no-block-content posture (a summed per-edge rating is future work once edge
ratings differ). While network load (`consumption + storageCharge`) exceeds
the rating, every breaker in that network accumulates stress by the overload
permille per tick; below the rating, stress decays by `stressDecayPerTick`.
A breaker whose stress reaches `breakerTripStress` is queued to trip; at most
`cascadeTripBudgetPerTick` trips per ship commit per tick, highest stress
first, then smallest node id. Trips commit in P8 through
`PowerNetworkSystem.setBreaker` — the same authoritative path Engineering
uses — so a cascade propagates only through real topology changes and the
next published view. Reclosing a tripped breaker is always allowed; if the
overload persists the breaker re-trips within a tick, still under the
budget. An overloaded network with **no** breaker degrades instead: after
`unprotectedOverloadTicksToDamage` consecutive overloaded ticks its
smallest-id conduit component takes overload damage, the defined
consequence of building an unprotected trunk.

## Decision D6 — Commands share the ADR-0016 gate; fault injection is SERVER-only

`ReactorCommands` fronts scram, orderly shutdown, restart, target-output,
and coolant-flush commands with the identical CLIENT discipline breakers and
priorities use: engineering authority, strictly increasing sequence, eight
distinct commands per actor per tick, refusals named by `PowerFaultCode`.
Restart is refused (`RESTART_BLOCKED`) while heat is at or above
`warningHeat` or before `restartTicks` have elapsed. Cooling-damage
injection and forced heat are SERVER-origin only: they are the fault-injection
surface, not gameplay commands.

## Decision D7 — Journal on transitions, view every tick

`ReactorThermalSystem.step` produces a `ReactorThermalView` per ship per
tick: per-reactor mode, ceiling, utilized, requested, heat, coolant, alarm
level and cause; per-network load, rating, and max breaker stress; queued
trips. Journal entries append only on transitions — mode changes, alarm-level
changes, trips, unprotected damage — as `CausalOutcome.ReactorThermal` and
`CausalOutcome.PowerOverload` under `CausalKind.REACTOR_THERMAL` /
`POWER_OVERLOAD` and `InvalidationTopic.THERMAL_STATE`, so an idle fleet
appends nothing and every failure names its cause.

## Decision D8 — Persist reactor stocks and breaker stress dirty-only

Schema `VCRT` version 1 writes, per ship: each reactor's node id, mode,
ceiling, target, heat, coolant, cooling damage, decay heat, and restart
countdown; each stressed breaker's node id and stress; and the unprotected
overload counters. Derived views rebuild. The frame matches the ADR-0016
store: CRC-32, schema version, body; foreign magic, unsupported versions,
truncation, and checksum mismatches are refused with the file left in place.
Files live under `voidcraft/reactor`. Retirement deletes the file.

## Decision D9 — Aggregate-only replication, owner/ally-gated

`ReactorProjector` produces a per-ship aggregate: reactor count, summed
output and ceiling, worst alarm level, hottest heat permille, lowest coolant
permille, overloaded network count, and tripped-breaker count. Unauthorized
observers receive an omitted projection. No node ids, cells, members, or
routes are on the wire.

## Rejected options

| Option | Reason rejected |
|---|---|
| Per-edge current solver for overload | ADR-0012 D6; the pool contract has no edge flows |
| Random overload roulette or a global explosion timer | Issue non-goal; outcomes must follow real state |
| Instant trip on first over-rating tick | Transients must be survivable; stress integration gives crew time |
| Refusing reclose while stress is high | Re-trip within a tick is equivalent, without touching the Issue #15 command surface |
| Heat as floating point | Exact conservation tests and persistence want integers |
| Per-coolant-voxel simulation | Issue non-goal without a measured requirement |
| A second "AI reactor" model | One authoritative state machine serves crew and automation |

## Honest gaps

- No reactor/coolant block or item content; every generator node is a
  reactor under uniform tuning profiles selected by declared capacity.
- Cooling damage is a SERVER fault-injection surface, not yet block damage.
- Network carrying ratings are per-count uniform, not summed edge ratings.
- `ReactorCommands` is proved by tests but not composed into a crew console;
  command ingress remains Issues #18 and #49.
- Weapons/shields still do not call `reserveTransient`; transient fixtures
  emulate them.
- Absolute P5 budgets remain blocked on the unregistered `ref-server`; the
  long-run test asserts counters and queue bounds, never wall clock.
- Live Valkyrien Skies two-client reactor control is a documented absence,
  the same posture as Issues #12–#16.

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.power.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.power.*'
./gradlew :voidcraft-application:test --tests 'dev.voidcraft.application.power.*'
./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.power.*'
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.power.*'
./gradlew :voidcraft-diagnostics:test --tests 'dev.voidcraft.diagnostics.power.*'
./gradlew :voidcraft-adapter-fake:test --tests 'dev.voidcraft.adapter.fake.ReactorThermalIntegrationTest'
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
scripts/dedicated-server-smoke.sh
scripts/client-smoke.sh
```
