# Issue #129 — Airlock: pressure interlock, cycle, exterior access, manual override

Evidence for [Issue #129](https://github.com/CrazyMan28/voidcraft-prime/issues/129).
The decision record is
[ADR-0049](../../docs/decisions/0049-pressure-interlock-airlock-cycle-and-exterior-access.md).

## What runs, and when

Everything below runs on an ordinary build. There is no separate live Minecraft matrix for this
issue: the whole path — placed blocks, discovered components, real topology, real gas, the real
ADR-0016 allocator, the real station bus — is exercised against the fake Ship API, and the
dedicated-server half is the documented manual walkthrough in
[`docs/dev-commands.md`](../../docs/dev-commands.md) ("Boarding a pressurised ship from vacuum").

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.atmosphere.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.atmosphere.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.station.*'
./gradlew :test --tests 'dev.voidcraft.bootstrap.atmosphere.*'
./gradlew :test --tests 'dev.voidcraft.bootstrap.assets.ClientAssetCompletenessTest'
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
./gradlew build
scripts/dedicated-server-smoke.sh
```

No ADR-0003 tick budget is claimed. The cycle's numbers — 2 mol·tick⁻¹, 48 W, a five-second hold —
are a first balance pass, and `ref-server` remains unregistered.

**No new Gradle gate was added, so `scripts/gate-failure-experiments.sh` gained no experiment.**
The new block is covered by the existing Issue #126 client-asset experiment, which seeds a missing
blockstate and requires `ClientAssetCompletenessTest` to fail for that reason; `AtmosphereIds` and
`AtmosphereRegistrations` were already in that test's `ID_CLASSES`/`REGISTRATION_CLASSES`, so
`voidcraft:airlock_controller` entered the gate by being registered rather than by being listed.

## Acceptance criteria, and what checks each one

| Criterion | Checked by |
|---|---|
| A `voidcraft:airlock_controller` block exists, authors a component, and has complete client assets | `AtmosphereDiscoveryRulesTest.airlockControllerDefaultsParked`, `AtmosphereBlockRegistrationTest.registrationOwnsEveryId` / `.everyIdHasClientAssets` / `.compositionRootWiresTheAirlockCycle`, `ClientAssetCompletenessTest` |
| Opening a door across a documented differential is refused with a typed fault that names the reason, visible at the station and in the dev inspector | `PressureInterlockTest` (the predicate), `DoorInterlockTest` (the aperture), `AirlockSystemTest.theInterlockRefusesTheInnerDoorOfAnEvacuatedLock` (the P3 fault), `AirlockFakeShipIntegrationTest.theStationCannotOpenTheHullDirectly` (the station acknowledgement), `AirlockInspector.describe` prints the verdict, differential, both sides and the rating |
| A full cycle works in both directions without venting the adjoining crewed compartment | `AirlockSystemTest.aFullOutwardCycleRunsAndReseals` / `.aFullInwardCycleRunsAndReseals`, and on a hull built from placed blocks `AirlockFakeShipIntegrationTest.aPlacedAirlockCyclesOutward` / `.aPlacedAirlockCyclesInward`, which assert the cabin's pressure directly |
| The cycle draws real power; starving it stalls the cycle in a defined, reported state rather than completing | `AirlockSystemTest.powerStarvationStallsTheCycle` — opens the supplying breaker, asserts `EQUALISING` + `UNPOWERED` + `0/48 W` + no movement, then closes it and asserts the same cycle resumes |
| The atmosphere ledger balances across a full cycle | `AirlockSystemTest.theLedgerBalancesAcrossAWholeCycle` asserts ADR-0034 D3's identity to 1e-6 mol over an outward *and* an inward cycle, and that the loss is the lock's residual rather than a room's worth; `.thePumpIsAConservedTransfer` and `.anOverPressurisedLockPumpsTheOtherWay` assert the transfer itself conserves |
| Exterior access is gated by a documented role or entitlement, enforced through ADR-0018's stages, and a player without it is refused | `AirlockStationPathTest.withoutTheEntitlementTheOutwardCycleIsRefused` (stage 6, `NO_PERMISSION`, nothing reached the subsystem), `.theSameRoleMayStillCycleInward`, `.everyOverrideNeedsTheEntitlement`, `.engineeringIsRefusedByDomain` (one stage earlier), `.aForgedSessionAllocatesNothing` (`bus.queueCount() == 0`), and `AirlockFakeShipIntegrationTest.aSecondClientInTheLockCommandsNothing` |
| The manual override opens a door on a dead ship, and its limits are documented | `AirlockSystemTest.theOverrideOpensWhatTheInterlockRefused` / `.theOverrideNeedsNoWatts` (opens with the breaker open), `AirlockFakeShipIntegrationTest.theOverrideOpensWhatTheInterlockRefused` (and the lock really vents), `.theOverrideNeedsTheEntitlement`; the limits are ADR-0049 D7 |
| Airlock state persists across unload/reload and across a restart mid-cycle | `AirlockExtensionCodecTest` (every phase, side and clock value round-trips; corrupt payloads are refused), `AirlockSystemTest.aRestartMidCycleRecoversToADefinedState` (a held-open door reseals rather than being held) and `.aRestartMidEqualisationResumes` |
| A dev inspector reports airlock state and the last interlock decision with its reason | `AirlockInspector`, reached by `/voidcraftdev inspect airlock <ship>`; `AirlockSystemTest.aCyclingLockReportsItsDecision` and `.aParkedLockDoesNoWork` pin what the rows carry |
| All boundary, format, and pin gates pass | `./gradlew build` (which runs `checkFormat`, both architecture gates, `verifySelectedPins`, `verifyClientOnlyPackaging`, `checkLifecycleEvidence`, `checkForceEvidence`) |

## Required tests, and where each one lives

| Required | Where |
|---|---|
| Unit: the interlock predicate across the threshold, at the threshold, and both sides vacuum | `PressureInterlockTest`, `DoorInterlockTest` |
| Unit: the cycle state machine, every refusal path and every interrupted transition | `AirlockSystemTest` (25 cases), `AirlockLayoutTest` (11 cases) |
| Integration: full cycle both directions against the merged atmosphere model, asserting ledger balance | `AirlockSystemTest`, `AirlockFakeShipIntegrationTest` |
| Integration: power starvation mid-cycle, the defined stalled state and its report | `AirlockSystemTest.powerStarvationStallsTheCycle` |
| Authority: refused at the correct stage with nothing allocated | `AirlockStationPathTest` |
| Persistence: restart mid-cycle, a defined recovered state | `AirlockExtensionCodecTest`, `AirlockSystemTest.aRestartMidCycleRecoversToADefinedState` |
| Two-client fake-adapter: one player cycles while another is inside the lock | `AirlockFakeShipIntegrationTest.aSecondClientInTheLockCommandsNothing` — two seated crew on a fake ship, the second standing in the lock's own air cell |
| Dedicated server: a documented manual walkthrough of boarding from vacuum | [`docs/dev-commands.md`](../../docs/dev-commands.md), "Boarding a pressurised ship from vacuum" |
| Seeded-defect run for any new gate | No new gate; see above |

## Performance

The issue's note asks about repeated topology invalidation from a door opening and closing, not
about the cycle itself. Two things bound it:

- **A parked lock does no work at all.** `AirlockSystem.solve` resolves no layout, reads no
  pressure and reserves no watts for a controller in `IDLE`; it costs one map lookup and one status
  row. Everything expensive runs only for a lock that is actually cycling.
- **A cycle moves each door twice.** `UNLOCKED` is held for `unlockedHoldTicks` (100 ticks in the
  shipped tuning), so the fastest a single lock can invalidate topology is two aperture changes per
  five seconds, against ADR-0003's 30 compartments for `ship-patrol` and 300 for `ship-capital`.
  The existing queue-regression suite covers the incremental path each of those changes takes.

Absolute figures are not claimed. `CompartmentProductionBenchmarkTest` and its neighbours still
pass unchanged, which is the bounded-work contract this work had to leave intact rather than a new
measurement.

## Known gaps

- Live dedicated-server and client verification of the placed block is **pending**, on the same
  locked LWJGL dependency graph that left Issue #128's pending. The walkthrough above is written and
  reviewed but has not been executed against a live client.
- No ADR-0003 tick budget is claimed, for the usual reason: `ref-server` is unregistered.
- The interlock now applies to every door, so a save whose crew were in the habit of opening a door
  onto a vented compartment will find it refused. That is the intended behaviour change, recorded in
  ADR-0049's consequences, and there is no migration for it because none is needed — the refusal is
  transient and clears when the pressures do.
