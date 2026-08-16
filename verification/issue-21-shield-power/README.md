# Issue #21 — Shield allocation, recharge, emitters, heat, overcharge, collapse

Owner: [Issue #21](https://github.com/CrazyMan28/voidcraft-prime/issues/21).
Decision record: [ADR-0021](../../docs/decisions/0021-shield-power-overcharge-collapse.md).

Per-quadrant allocation of delivered watts to charge and commanded overcharge,
emitter-adjacency power delivery, heat and deterministic overcharge stress,
protective trips, collapse and recovery, bounded emitter/relay/console damage
intents, Engineering/Tactical station commands, schema-2 persistence with a
version-1 migration, role-scoped revision-coalesced replication, and the
six-quadrant combat-rate benchmark are unit-, system-, and integration-tested
on every `./gradlew build`. Both tick identities — energy and heat — are exact
integer equalities asserted per tick. Independent review disposition is in
[`review/review-disposition.md`](review/review-disposition.md).

Documented absences, per ADR-0021: no emitter block content or discovery rule;
weapon absorption still does not reduce charge (Issue #24); live dedicated-server
two-client shield contention is not run here, matching the Issues #15–#18
posture — two-client authority is proved at the station-protocol layer by
`ShieldStationHandlersTest` and at the fake-adapter layer by
`ShieldPowerIntegrationTest`.

## Gate-failure observation

`scripts/gate-failure-experiments.sh` reported 15/16 experiments behaving as
required in this change. Experiment 11 (`client-only-packaging`) reported the
seeded defect passing the gate. The identical seeded defect — deleting every
client-module source file and running `verifyClientOnlyPackaging` — also
exits 0 on an untouched `origin/main` worktree in the same environment, so
the misbehaviour predates this change and is not introduced by it. It is
reported here rather than silently absorbed; fixing that gate is not Issue
#21 work.

## Commands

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
scripts/gate-failure-experiments.sh
```
