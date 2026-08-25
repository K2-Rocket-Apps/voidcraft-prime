# Issue #30 — Decompression effects, leaks, and powered automatic bulkheads

Evidence for [Issue #30](https://github.com/CrazyMan28/voidcraft-prime/issues/30). The architecture
record is
[ADR-0035](../../docs/decisions/0035-decompression-effects-and-powered-automatic-bulkheads.md).

## Outcome

The logical server now derives localized decompression from exact aperture cells and the matching
authoritative pressure solve, applies one bounded ship-local velocity change per affected entity
through the Ship API adapter, and retains the complete causal result. Automatic blast doors are a
durable crew policy and can close only after the real power allocator serves their motor; manual
override, damage, obstruction, power loss, retry, and recovery all keep named outcomes. The same
retained view drives bridge severity and localized causes, damage-control hooks, permissioned
diagnostics, and a role-scoped change-only projection delivered by the real Fabric play channel.

## Commands

The authoring host is Windows 11 x86-64 with Temurin JDK 17.0.20+8. PowerShell invokes the wrapper
through `cmd.exe` because this checkout's wrapper is not directly executable on the host.

```powershell
$env:JAVA_HOME='C:\Users\kihi2024\AppData\Local\Temp\voidcraft-jdk17-issue24-20260820\jdk-17.0.20+8'
$env:PATH="$env:JAVA_HOME\bin;$env:PATH"
cmd.exe /d /c "gradlew.bat :voidcraft-domain:test :voidcraft-persistence:test :voidcraft-replication:test :voidcraft-diagnostics:test compileJava"
cmd.exe /d /c "gradlew.bat --dependency-verification=off :test"
cmd.exe /d /c "gradlew.bat checkFormat"
cmd.exe /d /c "gradlew.bat checkArchitectureSources"
cmd.exe /d /c "gradlew.bat checkArchitectureBytecode"
cmd.exe /d /c "gradlew.bat verifySelectedPins"
cmd.exe /d /c "gradlew.bat checkLifecycleEvidence"
cmd.exe /d /c "gradlew.bat checkForceEvidence"
cmd.exe /d /c "gradlew.bat build"
```

The Linux smoke and seeded-failure scripts are also run from the repository's supported shell
environment before merge:

```bash
scripts/dedicated-server-smoke.sh
scripts/client-smoke.sh
scripts/gate-failure-experiments.sh
```

The Windows-only root test invocation disables dependency verification because the committed
metadata deliberately pins Linux LWJGL natives for CI and has no Windows-native hashes. It does
not update metadata or resolution state. The ordinary Linux `build`/smoke gates keep verification
enabled. No dependency-refresh or lock/verification-writing flag is used.

## Acceptance map

| Acceptance criterion | Executed evidence |
|---|---|
| Breaches/leaks produce localized pressure-driven severity and direction with documented caps | `DecompressionSystemTest.breachEffectUsesGeometryAndFrame`, `multipleBreachesAggregateOnce`, `breachBurstWorkIsBounded`; `CompartmentTopologySystemTest` pins exact breach/door cells and physical bulkhead grading; ADR-0035 D1/D2 records the formula and defaults |
| Entities/items receive bounded server forces on moving/rotating ships | `DecompressionEffectMathTest` covers distance, mass, item/player category, obstruction, category configuration, per-source and aggregate caps, and no-effect edges; `breachEffectUsesGeometryAndFrame` proves rotation and `translatedFramePlacesTheWorldQuery` proves a translated live frame; `BoundedSpatialSelectionTest` proves the production adapter's abortable AABB path stops a 10,000-entity feed after 65 visits |
| Automatic bulkheads close only under valid power, policy, component, and topology state | `poweredAutomaticBulkheadCloses`, `automaticRequiresPhysicalBulkhead`, `dirtyTopologyFailsClosed`, and `CompartmentTopologySystemTest.blastDoorsAreBulkheadGraded` exercise the P3/P5/P6/P8 registry-to-one-cell topology path |
| Manual override, obstruction, damage, power loss, repeated triggers, race ordering, and recovery are safe | `manualOrderingAndOverride`, `finalCommandReturningToOriginalCancelsCommit`, `damageBetweenSolveAndCommitWinsTheRace`, `obstructionAndRecovery`, `damagedBulkheadFails`, and `poweredAutomaticBulkheadCloses`; requests are an `ACTION`, retain order, and P8 mutations carry the P6 component revision |
| Alerts/tasks identify real pressure path, aperture, bulkhead state, and cause | `DecompressionBridgeAlertTest`, `BridgeProjectorsTest.atmosphereAlertsRequireDamageControlPermission`, `DecompressionInspectorTest`, and the task assertions in `DecompressionSystemTest`; bridge and viewport status consume the resulting server alert level |
| Two clients see one server outcome without client-owned physics | `DecompressionReplicationCoordinatorTest` runs two distinct entitled observers through the P9 coordinator with an in-memory transport sink and proves equal projections, change-only delivery, role erase, reconnect, and unauthorized silence; `DecompressionStatePacketTest` proves deterministic encoding by encoding the same projection twice, round-trips the full contract, and `DecompressionClientStateTest` rejects duplicate/stale versions. Production invokes the coordinator after P8 and sends `voidcraft:decompression_state`; Minecraft separately carries only the server-mutated entity velocity |
| Density, burst, topology, and network work stays bounded | The committed instrument cases below assert the abort-after-65 adapter query, rotating 32-source admission, 32/64/64 projection caps, omission/exhaustion reporting, and a 4,335-byte maximum real packet. The existing compartment topology benchmark continues to assert one-cell door edits and zero idle scans |

## Required-test map

| Required scenario | Evidence |
|---|---|
| Single/multiple breach on stationary/moving/rotating ships | Pure math fixture, `breachEffectUsesGeometryAndFrame`, `translatedFramePlacesTheWorldQuery`, and `multipleBreachesAggregateOnce` |
| Entity/item distance, mass, category, obstruction, cap, no effect | `DecompressionEffectMathTest` plus the 200-entity density case |
| Auto/manual, power loss, damage, obstruction, race, repeat, recovery, topology update | The bulkhead cases in `DecompressionSystemTest`, `AtmosphereDoorHandlerTest`, the production blast-door topology test, and `AtmosphereFakeShipIntegrationTest.stationBusCommandsTheRealTopology`, which runs a seated lease through the bus, P3/P5/P6/P8, registry, and real fake-Ship-API compartment connection |
| Disconnect/reconnect, late join, unload/restart, stale breach/topology | `lifecycleFenceInvalidatesRequests`; `DoorControlPersistenceTest` and `DoorExtensionCodecTest` cover restart and v1 migration; coordinator/client-state tests cover reconnect/current delivery, permission erase, and stale rejection; `regressedTopologyVersionIsRefused` and `staleAtmosphereVersionIsRefused` cover stale server state and recovery |
| Accessibility/presentation truth and enemy interior secrecy | Structured alert levels plus localized cause keys do not rely on color, motion, or particles; `DecompressionBridgeAlertTest` derives them only from a real retained source; projector tests require Damage Control permission and prove an unauthorized observer gets no version, breach, count, connection, cell, task, or bulkhead oracle |
| Density and multi-breach performance/network | Work-bound instrument cases below; no absolute claim is made without ADR-0003's reference host |

## Instrument evidence

The tests print these host-local lines and assert the retained work:

```text
issue-30 entity-density candidates=64 applied=64 capped=true
issue-30 breach-burst input=80 retained=32 tasks=32 elapsedNs=644300
issue-30 network-projection input=80 sources=32 bulkheads=64 tasks=64 elapsedNs=186400
issue-30 network-wire maximumBytes=4335
```

Elapsed values vary by host and are not gates. The gates are the counts, exhaustion flags, and
omission counts and encoded byte ceiling. ADR-0003 registers no `ref-server`, so claiming that this
workstation meets absolute P6/P9, allocation, or sustained bandwidth percentiles would be false.
The two-observer coordinator, real encoder/decoder, production P9 caller, Fabric sender/receiver,
role erase, reconnect reset, and stale rejection are executed separately; no claim of a two-process
interactive Minecraft session is substituted for those deterministic transport tests.

## Review

The repository requires an independent separate-agent review that finds actionable defects, with
every accepted fix re-executed. The review brief, findings, dispositions, and post-fix commands are
stored in [`review/review-disposition.md`](review/review-disposition.md). The `review:cross-model`
label is a recommendation;
the repository working agreement explicitly accepts same-family independent review unless the
owner asks otherwise. This work is not relabeled cross-model.
