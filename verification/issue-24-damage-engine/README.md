# Issue #24 — authoritative production damage evidence

## Contract coverage

| Requirement | Executable evidence |
|---|---|
| Real shield → material → penetration → block/component consequence | `DamageEngineIntegrationTest.committedHitDrainsTheRealShieldAndMutatesBlockComponentAndExactTopology`, `DamagePipelineGoldenTest`, `PenetrationMathTest` |
| Per-plan, per-tick, fleet, queue, integrity-state, chunk, protection, and replay bounds | `DamageBudgetBurstTest`, `DamageStateTest`, `DamageEngineIntegrationTest`, `DamageProtectionPoliciesTest` |
| Exact component/power/atmosphere dirty region, no ship scan | `DamageEngineIntegrationTest`, `DamageFanOutTest`; `LiveDamageHull.occupiedCount()` deliberately returns `-1` instead of enumerating |
| Unload, epoch/frame change, split-safe deferral, and full shield/block/component/integrity rollback | `DamageEngineIntegrationTest.interruptedP8RestoresTheShipApiBatchAndFreshResolutionCommitsOnce`, `DamageLifecycleTest`, `DamageOwnershipMigrationIntegrationTest` |
| Complete bounded stage/material/fault/queue diagnostics | `DamageEngineIntegrationTest`, `DamageInspectorTest`, `DamageEngineInspector` |
| Queued restart converges once | `DamagePersistenceTest.restartRetainsTheHeadUntilOneCommitAndRetainsReplayWatermarksAfterward` |
| Bounded game-thread capture and serialized off-thread writes | `AsyncDamagePersistenceTest` |
| Explosion cap, later-tick convergence, no recursion, and explicit queue refusal | `DamageEngineIntegrationTest.volatileMaterialSchedulesOneLaterTickInternalBlastAndNeverRecurses`, `DamageEngineIntegrationTest.secondaryQueueCapRefusalIsBoundedAndExplicitAfterTheParentCommit`, `ExplosionVolumeTest`, `DamageBudgetBurstTest` |
| Authority, two-observer disclosure, and change coalescing | `DamageThreatTest`, `DamageReplicationTest.twoClientChangeOnlyProjection` |
| Canonical/pathological structural budgets and checksum | `DamagePipelineBenchmarkTest` |

The live-path integration uses `LiveDamageHull` over `FakeShipWorld`'s real
`ShipDirectory`, `ShipStatePort`, and `ShipBlockPort`, plus the real component,
shield, power, invalidation, and causal systems. This is not the in-memory
`DamageHull` prototype. The Valkyrien Skies adapter's transaction rollback is
compiled and architecture-gated; a qualified live client/server run remains
environment evidence, not something a pure JVM test can pretend to be.
Damage block batches use the Ship API's notification-suppressed transaction
primitive; the integration test proves a later component failure restores the
shield bank, hit/impact views, block, component, and integrity state without a
structure-listener event. The exact damage invalidation is published only after
the retry commits the complete outcome.

## Commands executed

The implementation run used the portable Eclipse Temurin 17.0.20+8 JDK at
`C:\Users\kihi2024\AppData\Local\Temp\voidcraft-jdk17-issue24-20260820\jdk-17.0.20+8`.

```text
gradlew.bat :voidcraft-model:test :voidcraft-contract:test :voidcraft-domain:test \
  :voidcraft-application:test :voidcraft-persistence:test :voidcraft-replication:test \
  :voidcraft-diagnostics:test :voidcraft-adapter-fake:test testClasses --rerun-tasks
gradlew.bat checkFormat checkArchitectureSources checkArchitectureBytecode \
  verifySelectedPins checkLifecycleEvidence checkForceEvidence --rerun-tasks
gradlew.bat :voidcraft-domain:test \
  --tests dev.voidcraft.domain.damage.DamagePipelineBenchmarkTest \
  :voidcraft-adapter-fake:test \
  --tests dev.voidcraft.adapter.fake.DamageEngineIntegrationTest.livePipelineReportsBoundedSamplesZeroChunkLoadsAndTiming \
  --rerun-tasks --info
gradlew.bat build
scripts/gate-failure-experiments.sh
```

The forced module suite completed successfully in 5m 08s with 39 tasks
executed. The forced format, source/bytecode architecture, selected-pin,
lifecycle-evidence, and force-evidence gates completed successfully in 1m 53s
with 19 tasks executed. The forced benchmark run completed successfully in
1m 54s. The local root `build` reached `remapJar`, then correctly refused 21
uncommitted Windows-only LWJGL native hashes; no dependency lock or verification
metadata was rewritten. The qualified Linux build and dedicated-server smoke
are enforced by CI on the pushed `main` commit.

The seeded gate-failure suite was run twice from Git Bash. After supplying the
desktop runtime's Python as `python3`, every runnable formatting, lint, unit,
source/bytecode architecture, Ship API, dependency-verification, lifecycle,
identity-restart, and force-evidence control failed for its expected seeded
reason. Two of the 16 top-level experiments could not reach their seed on this
Windows JVM: client packaging and dependency-pin failure both reached
`remapJar` first and were refused on the same 21 uncommitted Windows LWJGL
native hashes. The suite therefore truthfully exited nonzero with two
environment-blocked experiments; the qualified CI build supplies the Linux
packaging, pin, and runtime result.

## Benchmark evidence

Fixture construction is outside the clock. Each fixture uses 200 warmups and
2,000 measured P7 resolves on Windows 11 amd64, OpenJDK 17.0.20, with 16
processors reported to the JVM. Timing is reported, never asserted.

| Fixture | Units | Dirty | Split visits | Samples | Truncated | Checksum | p50 | p95 | alloc p50 | alloc p95 |
|---|---:|---:|---:|---:|---|---|---:|---:|---:|---:|
| ray-8 | 8 | 8 | 0 | 1,058 | yes | `56aece6d1c9275f4` | 93 µs | 180 µs | 88,752 B | 88,776 B |
| blast-r3 | 96 | 96 | 155 | 303 | yes | `47ec1f9bd0ea15f9` | 183 µs | 468 µs | 123,048 B | 126,912 B |
| blast-r16-dense | 96 | 96 | 246 | 343 | yes | `47ec1f9bd0ea15f9` | 1,706 µs | 2,537 µs | 979,864 B | 980,000 B |
| bar-cut-600 | 1 | 1 | 256 | 1,278 | no | `bf73d68b7e426753` | 144 µs | 310 µs | 125,216 B | 125,248 B |

Every checksum is reproduced from a separately built fixture inside the test.
The radius-16 case stays at tier-S's 96-unit plan limit, the 1,024-cell hit-walk
limit, and the 256-cell split-visit limit. Total hull reads are independently
bounded by the hit walk plus at most seven occupancy probes per partition visit.
Allocation is measured around the same resolve-only clock. Network traffic is
outside it and no performance improvement is claimed.

The live fake-Ship-API composition used 50 warmups and 500 measured complete
submit/resolve/commit cycles. It reported p50 522 µs, p95 1,170 µs, allocation
p50 23,904 B, p95 24,192 B, at most 17 Ship API samples, and zero chunk loads.

`ref-server` is still not registered, so ADR-0003 forbids turning these local
times into an absolute acceptance gate. The structural bounds are portable and
are asserted on every run.

## Environmental truth

- Sensor/contact interest remains Issue #34. This issue proves authority,
  owner/ally aggregates, unauthorized omission, and acknowledged-sequence
  coalescing without inventing sensor discovery.
- No authoritative server claim/protection provider is registered. Production
  therefore fails closed as `PROTECTION_UNCONFIGURED`; `ALLOW_ALL` appears only
  in explicit test fixtures. `DamageProtectionPoliciesTest` pins that bootstrap
  choice.
- Windows is not a qualified runtime platform in the repository. The full
  `build` reaches `remapJar` but dependency verification refuses uncommitted
  Windows LWJGL native artifacts. The lock/verification metadata was not
  rewritten.
- Dedicated-server and client smoke scripts require the repository's qualified
  Linux/Xvfb environment. Any unavailable run is reported as unavailable, not
  passed.

## Independent review

The separate same-family review found five defects rather than returning an
empty approval: a production protection bypass, a non-atomic shield/hull P8
boundary, phantom structure events on rollback, an unbounded sparse-integrity
table, and premature project-state claims. All five were fixed and their
targeted regressions were force-executed successfully. The complete findings,
dispositions, and exact command are in
[`review/independent-review.md`](review/independent-review.md). Cross-model
review did not happen and was not requested by the repository owner.
