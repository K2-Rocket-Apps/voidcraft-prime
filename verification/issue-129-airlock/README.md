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

## Independent review

Two same-family reviewers ran concurrently against the implementation commits with deliberately
different briefs — one on correctness and simulation integrity, one on contracts, boundaries and
scope — as `AGENTS.md` requires. They found **disjoint** sets of real defects, which is the reason
the working agreement asks for different briefs at all. Everything below was fixed and re-verified
by execution; where a fix has a regression test, that test was run against the defect seeded back in
and observed to fail.

| Found | Severity | Fix | Re-verified by |
|---|---|---|---|
| The exterior entitlement gated only the *outward* half of a cycle, so an unentitled Damage-Control-domain role could open an evacuated lock's outer door (the interlock permits it — the lock is empty), let someone in, and cycle inward: two unentitled moves, one stranger aboard | High | Both directions need the entitlement, and `RESEALING` repressurises so a parked lock never leaves that first step standing open | `AirlockStationPathTest.theInwardCycleNeedsItAsWell`, `.theSameRoleStillWorksOrdinaryDoors`, `AirlockFakeShipIntegrationTest.aParkedLockIsNotAWayIn` |
| The per-ship budget counted controllers, not work: sixteen *parked* locks spent it entirely, and the seventeenth was never advanced — its request accepted and dropped, its restart recovery never run, a persisted `UNLOCKED` never resealed | High | Parked locks are free; the budget counts locks with work; a cursor rotates so a deferred lock waits a tick, not forever, and says `BUDGET_DEFERRED` | `AirlockSystemTest.parkedLocksDoNotSpendTheBudget`, `.anOverBudgetLockIsDeferredRatherThanDropped` — both fail with the roster budget seeded back |
| A refused P8 commit froze the machine: the `UNLOCKED` hold clock advances only through that write, so a controller taking damage on successive ticks held its door open for as long as the damage lasted | High | Retry once against a freshly read revision, re-reading health and operating state rather than re-asserting the P6 snapshot | `AirlockSystemTest.aContendedCommitDoesNotFreezeTheCycle` — fails with the retry removed |
| `AirlockShipView` published the phase the cycle *wanted*, so a lock whose write was refused could report `sealed()` while the registry said otherwise | Medium-high | Republish the affected rows from the persisted extension with `AirlockStall.COMMIT_CONFLICT`, as `DecompressionSystem` already does for a door | Covered by the same contended-commit test |
| A door cluster touching three rooms stranded the cycle: the pump closes a gap between two sides while the interlock judges all of them, so they never agree | Medium-high | The layout refuses it, as it already refused two doors to space | `AirlockLayoutTest.aThreeSidedDoorIsAmbiguous`, `.anExteriorDoorWithASecondRoomIsAmbiguous` |
| `AirlockStall.DOOR_REFUSED` was unreachable for three of the four reasons it names: `DoorCommandPort` answers whether the *intake* took the request, and unpowered/obstructed/damaged are decided a tick later | Medium | New `DoorOutcomePort` reads the door system's published outcome back, so a cycle waiting on a door that will never move says why | `AirlockSystemTest.anObstructedResealIsReportedAndRetried` now asserts the stall |
| The aperture index was rebuilt per cycling controller per tick — cycles × apertures, not cycles | Medium | Built once per solve and shared | `AirlockLayout.doorsByCompartment` is now a parameter; the budget tests exercise the shared path |
| Restart recovery was consumed by a solve that saw no controllers, and by a solve the budget truncated | Medium-low | `recovering` is cleared only after a pass that was not budget-exhausted, and never by the empty-ship path | `AirlockSystemTest.aRestartMidCycleRecoversToADefinedState` plus the budget tests |
| No stale-topology-version guard, unlike `DecompressionSystem` | Low | Added, for parity | — |
| `AirlockSystem` held the whole `DecompressionTuning` for one `double` | Low | Takes the rating | Compiles; the constructor still refuses a tuning that cannot reach it |
| `AirlockLayout.unresolved().resolved()` answered `true` | Low | `resolved()` asks the lock, not the stall | `AirlockLayoutTest.unresolvedIsNotResolved` |
| A hangar-width aperture reported `AMBIGUOUS_LAYOUT`, telling a builder to remove a second door they do not have | Medium | New `AirlockStall.APERTURE_TOO_WIDE` | `AirlockLayoutTest.aHangarDoorIsRefused` |
| The client HUD rendered `PRESSURE_INTERLOCK` as nominal — identical to a healthy closed bulkhead | Medium | Mapped to caution | `DecompressionHudPresentationTest.interlockedBulkheadIsNotNominal` |
| Nothing pinned `BulkheadOutcome`'s ordinal order or put the new value on the wire, though the enum is written by ordinal | Medium | Both added | `DecompressionStatePacketTest.bulkheadOutcomeOrderIsAppendOnly`, `.theInterlockOutcomeSurvivesTheWire` |
| `AirlockInspector` had no permissioned wrapper, unlike both of its neighbours | Medium | `PermissionedAirlockInspector` | Compiles alongside its siblings |
| The exterior refusal was journaled with `leaseId = 0` although the lease was already resolved | High | Passes the lease | — |
| An equalising tick that pumped nothing did not reserve, so the next one reported `UNPOWERED` on a healthy ship | — (found by the author) | Every equalising tick reserves | `AirlockSystemTest.everyEqualisingTickReservesItsWatts` — fails with the gap seeded back |

Claims the reviewers showed the code did not support were corrected rather than defended: the
dev-command javadoc and `docs/dev-commands.md` said the suite bypassed "the lease and the
entitlement and nothing else" when it calls the subsystem directly and skips the whole pipeline
including the audit; `StationPermissions` and ADR-0049 D6 described an asymmetry that no longer
exists and a default narrower than the one that ships; and the interlock's station-visible fault is
`COMPONENT_UNAVAILABLE`, with the reason named in the outcome and the inspector rather than in the
fault code.

One finding was examined and deliberately not changed: `applyDoorDecision` permits opening a door
whose cluster the topology did not publish. A published cluster needs at least two sides, so one
that is absent is a door with air on one side and structure on the other — opening it moves no gas,
and failing closed would make such a door permanently unopenable for a safety it cannot buy. The
reasoning is now a comment at the branch rather than an accident.

## Known gaps

- Live dedicated-server and client verification of the placed block is **pending**, on the same
  locked LWJGL dependency graph that left Issue #128's pending. The walkthrough above is written and
  reviewed but has not been executed against a live client.
- No ADR-0003 tick budget is claimed, for the usual reason: `ref-server` is unregistered.
- The interlock now applies to every door, so a save whose crew were in the habit of opening a door
  onto a vented compartment will find it refused. That is the intended behaviour change, recorded in
  ADR-0049's consequences, and there is no migration for it because none is needed — the refusal is
  transient and clears when the pressures do. Reaching a *breached* compartment now needs the manual
  override, and so the entitlement; Damage Control holds it in the shipped table.
- **No player-reachable path submits an airlock command on a running server.** Neither airlock kind
  has a console button, exactly as Issue #100's door kind still has none, so the entitlement's
  evidence is the station-path tests and the dev suite is the only runtime issuer — and the dev
  suite calls the subsystem directly and is therefore not audited. That is inherited from #100's
  shape rather than introduced here, but this issue is what made the check load-bearing, so it is
  named rather than left implicit. A console surface for both kinds is follow-up work.
- The ADR-0018 audit record (`CausalOutcome.StationCommand`) carries the kind, status, reason,
  sequence and lease — not the session, the actor, or the target — for **every** command kind. The
  issue asks that a refusal name "which player, which door"; what is recorded is the lease, which
  resolves to a session and an actor through `StationProtocol`, and the ADR says so rather than
  claiming more.
- No benchmark run against Issue #27's harness for solve timing across a cycle. The bounded-work
  argument above is structural — parked locks cost a row, the aperture pass is once per solve, the
  budget counts work — and `CompartmentProductionBenchmarkTest` still passes unchanged, but neither
  is a measurement.
