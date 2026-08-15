# Issue #16 — Generation, storage, consumers, priorities, and allocation

Evidence for [Issue #16](https://github.com/CrazyMan28/voidcraft-prime/issues/16).
The governing decision record is
[ADR-0016](../../docs/decisions/0016-power-generation-storage-allocation.md).
It implements ADR-0012 D6's declared-capacity contract against the published
view Issue #15 already produces.

## What runs, and when

Every suite below runs on **every** `./gradlew build`. There is no separate
benchmark mode; conservation and idle-cost assertions are counter- and
identity-based, never wall clock, because ADR-0003 D1 reserves absolute phase
budgets for the unregistered `ref-server`.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.power.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.power.*'
./gradlew :voidcraft-application:test --tests 'dev.voidcraft.application.power.*'
./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.power.*'
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.power.*'
./gradlew :voidcraft-diagnostics:test --tests 'dev.voidcraft.diagnostics.power.*'
./gradlew :voidcraft-adapter-fake:test --tests 'dev.voidcraft.adapter.fake.PowerAllocationIntegrationTest'
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
scripts/dedicated-server-smoke.sh
scripts/client-smoke.sh
```

## Acceptance criteria to evidence

| Criterion | Evidence |
|---|---|
| Generation, storage, and consumers allocate real watts | `PowerAllocatorTest.surplusChargesStorage`, `deficitDischargesStorage`, `exactMatchLeavesStorageIdle`; `PowerAllocationSystemTest.generatorFeedsConsumerAndChargesStorage` |
| Priorities shed lower bands first | `PowerAllocatorTest.lowerPriorityShedsFirst`; `PowerAllocationSystemTest.priorityCommandShedsLowerBand` |
| Isolated loads receive nothing and do not share supply | `PowerAllocatorTest.isolatedConsumersAreUnserved`, `networksDoNotShareSupply`, `disconnectedActuatorIsStarved` |
| Dirty / ownership-invalid views degrade | `PowerAllocatorTest.dirtyViewDegrades`, `ownershipInvalidViewDegrades`; `PowerAllocationSystemTest.dirtyViewDegrades`; a missing published view starves actuators (`missingPublishedViewStarvesActuators`) rather than leaving a stale fraction |
| Published view cannot double-count a node | `PowerValueTest.publishedViewRefusesDuplicateMembership`; conducting flows refuse a non-zero isolated term |
| Transient same-tick extra demand | `PowerAllocatorTest.transientDemandShedsLowerPriority`; `PowerAllocationSystemTest.transientShedsThenExpires`; CLIENT origin `clientTransientIsRefused` |
| Attached actuators join by adjacency | `PowerAllocatorTest.attachedActuatorJoinsByAdjacency`; fake-adapter `PowerAllocationIntegrationTest.adjacentThrusterIsPoweredAndGappedThrusterIsStarved` |
| Conservation and determinism | `PowerAllocatorTest.randomizedFixturesConserveAndRepeat` (250 fixtures); every solve asserts `conserves()` |
| Commands validated, rate-limited, authoritative | `PowerAllocationSystemTest` — unauthorized actor, stale/replayed sequence, ninth-command rate limit, doomed-command budget, `NOT_A_CONSUMER`; a refused command may be corrected at the same sequence (Issue #15 policy) |
| Persistence round-trip; corrupt or newer bytes refused | `PowerAllocationPersistenceTest` — stored energy skips first-charge on restore, priority shedding survives, checksum, newer schema, retirement delete |
| Replication stays aggregate-only | `PowerReplicationTest.allocatedWattsAreProjected`, `projectionCarriesNoRouteData`, unauthorized omitted |
| Diagnostics explain served watts | `PowerInspectorTest.allocatedWattsAreAppended` |
| P5 reads the published view, not the live graph | `PowerTickDriverTest.solvePowerReadsPublishedView`; bootstrap order is P4 → P5 → P6 |

## Server authority and disclosure

- Allocation never runs on the client. `PowerAllocationCommands` refuses
  CLIENT transients and unauthorized priority commands before any rate state
  is allocated.
- `PowerProjector` still omits unauthorized observers entirely and never
  names members, cells, or routes.
- P5 writes actuator power fractions; P6 feasibility reads them. A client
  cannot set the fraction.

## Honest gaps

- No in-game generator/storage/consumer block/item content exists yet; the
  five power block ids remain Issue #15's discovery rules, and thrusters are
  still registered rather than discovered. Same posture as Issues #12/#13/#15.
- `PowerAllocationCommands` is proved by tests but not composed in bootstrap:
  no engineering command ingress exists before Issues #18 and #49.
- Weapons and shields do not yet call `reserveTransient`.
- Heat, coolant, overload, and reactor cascades are Issue #17.
- Absolute P5 budgets remain blocked on the unregistered `ref-server`.
- Live Valkyrien Skies two-client power is a documented absence.

## Review

Independent review artifacts live in [`review/`](review/).
