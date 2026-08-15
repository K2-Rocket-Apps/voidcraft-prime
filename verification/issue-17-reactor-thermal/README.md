# Issue #17 — Reactor output, heat, coolant, overload, and recoverable cascades

Evidence for [Issue #17](https://github.com/CrazyMan28/voidcraft-prime/issues/17).
The governing decision record is
[ADR-0017](../../docs/decisions/0017-reactor-heat-coolant-overload.md).
It builds on ADR-0016's declared-capacity allocator: every generator node
becomes a reactor whose ramped ceiling bounds P5 generation, heat follows
utilized watts through an exact integer identity, and overload consequences
commit through the same authoritative paths Engineering commands use.

## What runs, and when

Every suite below runs on **every** `./gradlew build`. Conservation, queue,
and drift assertions are counter- and identity-based, never wall clock,
because ADR-0003 D1 reserves absolute phase budgets for the unregistered
`ref-server`.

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

## Acceptance criteria to evidence

| Criterion | Evidence |
|---|---|
| Reactor output, ramping, shutdown, restart, requested-vs-delivered are authoritative and configurable | `ReactorMathTest` ramp/scram/shutdown/restart cases; `ReactorThermalSystemTest.outputRampsTowardLoad`, `scramThenRestartRecovers`, `restartBlockedWhileHotOrRunning`; every threshold and rate comes from `ReactorTuning`, and tests run a custom tuning |
| Heat/coolant respond to output, transients, cooling capacity, damage, flushes, shutdown | `ReactorMathTest.heatIdentityHoldsOnRandomFixtures` (500 fixtures), cooling-damage/boil/flush cases; `ReactorThermalSystemTest.coolingLossOverheatsAndAutoScrams`, `flushRemovesHeatAndConsumesCoolant`, `flushWithoutCoolantIsRefused` |
| Over-capacity conduits/relays trip or degrade by documented rules and cascade only through real state | `OverloadMathTest` (permille stress rule, decay, trunkless exemption); `ReactorThermalSystemTest.overloadTripsBreakerAndCascadesThroughTopology` — the trip commits through `PowerNetworkSystem.setBreaker` and the next published view splits the network |
| Engineering can prioritize, shed, isolate, flush, shut down, recover with clear consequences | Priorities/breakers remain the Issue #15/#16 surfaces; `ReactorCommands` adds scram/shutdown/restart/target/flush under the same authority/sequence/rate gate — `ReactorThermalSystemTest.commandsDemandAuthoritySequenceAndBudget` |
| Alarms/diagnostics identify source, path, thermal state, protections, cause, interventions | `ReactorMathTest.alarmLevelsAndCauses`; `ReactorInspectorTest.inspectionExplainsReactorAndNetworkState`; journal entries carry `ReactorThermal` and `PowerOverload` outcomes with per-tick heat flows on every `ReactorStatus` |
| Fault injection is recoverable with correct crew action, catastrophic only from defined conditions | Cooling damage is SERVER-origin injection; warning precedes critical precedes damage (`coolingLossOverheatsAndAutoScrams` asserts the warning stage); the only component-damage paths are sustained DAMAGING heat and the unprotected-trunk deadline (`unprotectedOverloadDamagesConduit`) |
| Bounded cascades | `ReactorThermalSystemTest.cascadeTripsAreBudgeted` (budget 2, four stressed breakers, two commits); `trunklessNetworkIsExempt` |
| Persistence during hot/tripped/shutdown/recovery states | `ReactorThermalSystemTest.persistenceRoundTripPreservesHotState` (scrammed reactor restores with a zero ceiling); `ReactorPersistenceTest` — round trip, corrupt checksum, truncation, newer schema, foreign magic all refused with the file left in place |
| Conservation / tolerance / long-run stability | `ReactorThermalSystemTest.longRunConservesAndStaysBounded` — 2,000 ticks, the heat identity asserted every tick, trip queue bounded, no drift past the damage threshold |
| Network authority and status replication | CLIENT commands need engineering authority, strictly increasing sequences, and the eight-command budget; `injectCoolingDamage` refuses CLIENT origins outright; `ReactorReplicationTest` — owner aggregates, unauthorized omitted, no field names a node/cell/route |
| Tier benchmarks / performance | The thermal step is `O(reactors + networks)` per active ship against the published view; no per-tick scan was added. Absolute budgets remain blocked on `ref-server` (same posture as Issues #12–#16) |

## Server authority and disclosure

- Reactor state, heat, coolant, stress, trips, and damage live only in
  `ReactorThermalSystem` on the server. Clients cannot fake cooling, output,
  or recovery: every CLIENT command passes the Issue #15 authority check, a
  strictly increasing sequence, and the per-tick budget.
- Trips and damage commit in P8 through `PowerNetworkSystem.setBreaker` and
  the component registry — the same paths Engineering and damage use — so
  protection cannot create state a command could not.
- `ReactorProjector` sends ship-level aggregates to owners/allies and an
  omitted projection to everyone else.

## Honest gaps

- No reactor/coolant block or item content; every generator node is a
  reactor under uniform `ReactorTuning` profiles selected by declared
  capacity.
- Cooling-path damage is a SERVER fault-injection surface until block-level
  cooling exists.
- Network carrying ratings are uniform per conduit/breaker count, not summed
  per-edge ratings.
- `ReactorCommands` is proved by tests but not composed into a crew console;
  command ingress remains Issues #18 and #49.
- Weapons and shields still do not call `reserveTransient`; transient
  fixtures emulate them.
- Absolute P5 budgets remain blocked on the unregistered `ref-server`.
- Live Valkyrien Skies two-client reactor control is a documented absence,
  the same honesty Issues #12–#16 used.

## Review

Independent review artifacts live in [`review/`](review/).
