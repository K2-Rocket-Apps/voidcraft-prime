# Target Locks, Guidance Quality, EWAR Degradation, and Bounded Spoofing — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: use `superpowers:subagent-driven-development` or
> `superpowers:executing-plans` to implement this plan task by task. Steps use checkbox syntax.

**Goal:** Implement Issue #36 — authoritative target locks with acquisition, maintenance and break;
guidance and point defense that respond to real lock quality; electronic-warfare components that
degrade scans, interfere with locks, and disrupt guidance under real power/heat/health constraints;
and bounded spoof projections that alter observer belief only.

**Spec:** GitHub Issue #36. Prerequisites #26 (ADR-0036) and #35 (ADR-0039) are both merged.

## What the repository looks like before this issue

Read from source, not inferred:

- **A "lock" is not state.** `TargetSolutionService.solve` computes a quality on demand from the
  observer's `ContactRecord`, so a target becomes lockable and unlockable in the same tick its
  confidence crosses a threshold. Acquisition costs nothing but having looked.
- **Guidance consumes `LockQuality` as a boolean.** `ProjectileSystem.tickOne` stores the permille
  on the round and the only reader is `LockQuality.isLost()`, i.e. `== 0`. A lock at 1/1000 steers
  exactly as well as one at 1000/1000.
- **Guidance steers by truth, not by belief.** `ProjectileSystem.leadPredictedPoint` takes
  `kinematics.frame().worldAnchor()` and `linearVelocityMetresPerSecond()` — raw physics truth. The
  sensor layer decides *whether* a round may steer and has no say in *where* it steers.
- **Point defense hardcodes `LockQuality.FULL`** into `PointDefenseEngagementMath.resolveIntercept`,
  so `baseInterceptChancePermille` is the sole determinant of an intercept. ADR-0036 Decision 2
  recorded that as deliberate for Issue #26 and named sensors as out of scope.
- **`SpoofOverlay` exists and is wired but inert.** `SensorSweep` line 305 calls `spoof.distort(...)`
  on every observation; nothing in the live bootstrap ever installs a `SpoofEffect`, so the map is
  always empty. ADR-0031 Decision D15 built the mechanism and named this issue as its driver.
- **No gameplay component type has a Minecraft block.** Weapons, launchers, point defense, shields,
  thrusters and sensors are all registered component types installed through the `/voidcraftdev`
  fixture rig. Blocks are the open #127–#133 epic. EWAR follows the same convention here; adding
  blocks would be that epic's scope, not this one's.

## Global constraints

- ADR-0002 module edges, enforced by `checkArchitectureSources`/`checkArchitectureBytecode`.
  `voidcraft-domain` may name only `dev.voidcraft.model`, itself, `java.*`, `javax.*`, `org.junit`.
  `voidcraft-contract` may name only `voidcraft-model` — which is what keeps `TargetSolution`,
  `LockRecord` and every EWAR type off the wire by construction rather than by review.
- `voidcraft-adapter-fabric` may not name `voidcraft-domain`.
- Server authoritative. EWAR modifies observer knowledge, lock quality and command feasibility, and
  never `ShipTruth`, a `ShipFrame`, or a component record belonging to the target.
- Bounded work only: locks exist per standing designation, EWAR pairs come from a capability index,
  spoof projections are capped per observer and per emitter, and every store has a retirement hook.
- Max 120 columns; javadoc on every public type and method; `Objects.requireNonNull(x, "x")`.
- Commit style: short imperative sentence, no conventional-commit prefix.

## Design decisions

### D1 — A lock is server state with a published state machine

`LockState` × `LockCause` through `LockLifecycle`, a total deterministic table on the
`ContactLifecycle` pattern. `LOCKED` is reachable only from `ACQUIRING` via `ACQUIRED`, so
"a lock takes time" is a property of the table rather than of whichever caller remembered a timer.
`LockProgression` is the pure arithmetic: it picks the cause, the table picks the destination, so
the two cannot disagree.

Hysteresis is structural: `acquireThreshold >= holdThreshold >= breakThreshold` is a constructor
invariant of `LockTuning`, which is what stops a target sitting on one threshold from flapping and
handing the shooter a timing oracle on the target's own manoeuvring.

The acquisition threshold (420 permille) sits above `TargetSolutionTuning.DEFAULT`'s basic ceiling
(400), so **a contact nobody has classified can never be locked**, at any range or confidence. That
is Issue #35's claim moved up one level: scanning buys the lock, not merely the accuracy.

### D2 — Interference degrades and stalls; it never severs

`LockLifecycle` gives `INTERFERENCE` a destination of `DEGRADED` from `LOCKED` and `ACQUIRING` from
`ACQUIRING`. Only the grace clock (`GRACE_EXPIRED`) turns sustained jamming into a lost lock. A
jammer that could sever a lock in one tick is an off switch, not a countermeasure.

`LockProgression` attributes a fall to interference with exactly one comparison: the raw quality
would have cleared the threshold and the interfered quality does not. **A jammer that changes no
outcome is reported as the reason for nothing.** A genuinely collapsed signal still emits
`SIGNAL_LOST` even while jamming runs, so interference cannot launder a real loss.

### D3 — Guidance steers by belief, and degrades proportionally

Two changes to `ProjectileSystem`, and they are the two that make the sensor layer actually matter:

1. `LockQualityView` carries the **believed** aim point and velocity taken from the lock's own
   `TargetSolution`. Guidance uses that instead of `ShipStatePort.kinematicsOf`. A decoy that moves
   where a target *appears* to be now drags a missile off, with no new noise model, because
   `SpoofOverlay.falseEstimate` already moves the belief. Detonation still resolves against real
   ship volumes through `ShipBlockPort.sample`, so a round steered at a decoy simply misses — the
   non-goal "no damage to nonexistent server targets" is enforced by the type of the target
   reference, not by a check.
2. `ProjectileMotionMath.integrate` takes the quality and scales the round's turn rate by it, so a
   degraded lock is a round that cannot hold a turn rather than a round that stops guiding. The
   binary cliff at zero stays: `hasLostGuidance` still coasts.

### D4 — Point defense gets the quality argument it already had

`PointDefenseEngagementMath.resolveIntercept` has taken a `LockQuality` since Issue #26 and has been
handed `FULL` unconditionally. This issue supplies the defending ship's own track quality — its
sensor suite's quality, reduced by whatever electronic warfare is being run against it — so a jammed
ship shoots down fewer torpedoes. ADR-0036 Decision 2 is superseded explicitly and with reasoning;
the asymmetry it defended (a direct engagement is not a guided munition tracking over many ticks)
survives as the reason point defense reads a *suite* quality rather than a per-contact lock.

### D5 — Two EWAR component types, modes rather than more types

`voidcraft:ewar/jammer_array` (capability `voidcraft:ewar/emitter`) and
`voidcraft:ewar/decoy_launcher` (capability `voidcraft:ewar/decoy`), on `LauncherTypes`' two-
capability pattern because the power allocator and the station handler treat them differently.

`EwarMode` trades within the installed emitter — `STANDBY`, `BARRAGE`, `TARGETED` — as a table of
permille multipliers over strength, arc, range and heat, exactly as `SensorMode` does. Retuning is a
table edit, not a code edit. The commanded mode persists in the extension; live heat and duty
counters live in an `EwarEmitterRuntime` side table, because persisting per-tick heat would dirty
every hull twenty times a second.

Cooling is tuned against the **hottest** mode, not the nominal one, and a test asserts the duty
cycle closes for every mode of every shipped type — the defect `SensorTypes` documents, which reads
as a balance choice and is not one.

### D6 — Spoofing alters belief, and cannot name a ship that is not there

Two mechanisms, layered:

- **Degradation** installs `SpoofEffect`s into the existing `SpoofOverlay` at the
  `SensorSweep` → `KnowledgeLedger.observe` seam: a tier cap, a confidence cap, suppressed fields.
  This is ADR-0031 D15 finally driven by hardware.
- **Decoys** are `SpoofProjection`s in a per-observer bounded store with their own `ContactToken`,
  a capped tier of `BASIC` (a decoy never survives an analysis), a capped confidence, a bounded
  lifetime, and a provenance that imitates a genuine return. They are merged into the observer's
  Science projection like any other contact.

The safety property is structural. A `TargetRef` names a `ShipKey`; a spoof projection has none. So
a decoy can be seen, plotted and even designated, and it can never become a `TargetSolution`,
therefore never a lock, therefore never a missile's target. Firing at one refuses with the same
`TARGET_UNAVAILABLE` every other unavailable target produces — the operator learns their solution
failed, not that the contact was fake.

Counter-detection is a policy, not a flag: an observer whose suite quality clears a configured
discrimination threshold stops accepting new projections from that emitter, and the ones they hold
expire. Nothing on the wire ever says "this contact is a decoy", because that is the answer the
whole subsystem exists to withhold.

### D7 — What a crew may know about being jammed

Degradation shows up as shallower contacts, worse confidence and failing locks — never as a named
countermeasure. But a crew does get one honest self-observation: an `InterferenceBand` (`NONE`,
`LIGHT`, `MODERATE`, `SEVERE`) derived from their **own** suite's measured shortfall, disclosed on
the Science report and as the `INTERFERENCE` lock cause on Tactical's.

That is a fact about the observer's own hardware, not about the emitter. It carries no bearing, no
range, no identity, no strength in absolute terms and no count of sources. A real electronic-warfare
suite knows it is being jammed; what it must not learn is by whom, from where, and how hard.

### D8 — Scheduling by active relationship

Locks exist only for standing designations, so the per-tick lock work is bounded by seats, not by
ships or contacts. The EWAR field is rebuilt from a capability index over emitters (few per hull)
against the ships the sweep budget already visits. Spoof projections are capped per observer and per
emitter and coalesced. `LockRegistry`, `SpoofProjectionStore` and `EwarEmitterRuntime` each get a
retirement hook, because a per-observer store that outlives its observer is a store a player grows
without bound by sitting down and standing up.

## Task list

- [x] **T1 — `voidcraft-model/lock`: the state machine.** `LockState`, `LockCause`,
      `LockLifecycle`, `LockTuning`, `LockCycle`, `LockStep`, `LockProgression`.
      Tests: `LockLifecycleTest`, `LockProgressionTest`, `LockTuningTest`.
- [x] **T2 — `voidcraft-model/lock`: the guidance contract.** Extend `LockQualityView` with the
      believed aim point, aim velocity and lock state. Extend `ProjectileMotionMath.integrate` to
      scale turn rate by quality. Tests: `LockQualityTest`, `ProjectileMotionMathTest`.
- [x] **T3 — `voidcraft-model/ewar`: emitter vocabulary.** `EwarMode`, `EwarEmitterTuning`,
      `EwarExtension`, `EwarMath`, `InterferenceBand`, `SpoofTuning`.
      Tests: `EwarMathTest`, `EwarModeTest`, `InterferenceBandTest`.
- [x] **T4 — `voidcraft-domain/lock`: the lock registry and system.** `LockRecord`, `LockRegistry`,
      `LockSystem`, `LockEventHook`. Tests: `LockRegistryTest`, `LockSystemTest`.
- [x] **T5 — `voidcraft-domain/ewar`: components, field, runtime.** `EwarTypes`,
      `EwarExtensionCodec`, `EwarEmitterRuntime`, `EwarSystem`, `EwarField`, `EwarPowerPort`,
      `SpoofProjectionStore`, `SpoofProjection`. Append `SubsystemClass.EWAR` (at the end — the
      ordinal is a wire format) and map both capabilities in `SubsystemCatalog`.
      Tests: `EwarExtensionCodecTest`, `EwarSystemTest`, `EwarFieldTest`, `SpoofProjectionStoreTest`.
- [x] **T6 — Guidance, point defense, and the provider.** `KnowledgeLockQualityProvider` reads the
      lock registry; `ProjectileSystem` steers by belief and degrades proportionally;
      `PointDefenseSystem` passes a real track quality. Tests: `KnowledgeLockQualityProviderTest`,
      `ProjectileSystemTest`, `PointDefenseSystemTest`.
- [x] **T7 — Station commands.** `voidcraft:ewar.set_mode` (SENSORS) and
      `voidcraft:targeting.set_lock` (WEAPONS), both `DESIRED_STATE`, with handlers. Register in
      `StationCommandKinds.registered()`, in `VoidcraftBootstrap`, and in the six domain station
      test files whose bus would otherwise fail `start()`.
      Tests: `EwarStationHandlersTest`, `LockCommandHandlerTest`.
- [x] **T8 — Contract and replication.** `LockProjection`, `EwarExposureProjection`; extend
      `ScienceProjection` and `ScienceProjectionCodec` (version bump); `LockProjector`.
      Tests: `LockProjectionTest`, `ScienceProjectionCodecTest`, `LockProjectorTest`.
- [x] **T9 — Client presentation.** Extend `ScienceHudPresentation`/`ScienceHud` with the lock line
      and the interference band, with `voidcraft.lock.*` translatable keys.
      Tests: `ScienceHudPresentationTest`.
- [x] **T10 — Diagnostics.** `/voidcraftdev inspect lock <ship>` and `inspect ewar <ship>`, bounded
      and permission-gated on the existing `PermissionedKnowledgeInspector` pattern.
      Tests: `LockInspectionTest`.
- [x] **T11 — Composition root.** Wire everything in `VoidcraftBootstrap`: component types, systems,
      tick phases, retirement hooks, fixture rig. Tests: `EwarBootstrapWiringTest`,
      `LockTickPipelineWiringTest`.
- [x] **T12 — Threat and scale suites.** `LockEwarSecrecyTest` (payload sweep for lock, EWAR and
      spoof secrets, on `SensorPayloadSecrecyTest`'s method), `SpoofTruthSeparationTest`,
      `LockEwarScaleTest` (contacts × locks × projectiles).
- [x] **T13 — Evidence and records.** ADR-0040, `verification/issue-36-locks-ewar/README.md`,
      register that README in `gradle/format.gradle` `scannedPaths`, update `VISION.md` only where
      merged work changes a milestone.

## Coverage map — every acceptance criterion to its proof

| Criterion | Where |
|---|---|
| Lock acquire/maintain/loss deterministic and configurable from knowledge and conditions | T1, T4 — `LockLifecycleTest`, `LockProgressionTest`, `LockSystemTest` |
| Guidance and point defense respond to real quality and disruption | T2, T6 — `ProjectileMotionMathTest`, `ProjectileSystemTest`, `PointDefenseSystemTest` |
| EWAR actions validate station, component, power, heat, range/geometry, rate, knowledge | T5, T7 — `EwarSystemTest`, `EwarStationHandlersTest` |
| Degradation affects confidence/update/lock quality without leaking countermeasure state | T5, T12 — `EwarSystemTest`, `LockEwarSecrecyTest` |
| Spoof hooks bounded, cannot mutate truth, cannot bypass hit validation | T5, T12 — `SpoofProjectionStoreTest`, `SpoofTruthSeparationTest` |
| Science/Tactical diagnostics explain known factors without revealing hidden truth | T8, T9, T10 — `LockProjectorTest`, `ScienceHudPresentationTest`, `LockInspectionTest` |
| Multi-observer secrecy, combat-density performance, network tests | T12 — `LockEwarSecrecyTest`, `LockEwarScaleTest` |

## What changed against this plan during implementation

Recorded because a plan nobody corrects is a plan that lies about what was built.

- **T8's `EwarExposureProjection` does not exist.** ADR-0040 D7 describes a band, not a projection,
  so the EWAR half of the Science report is one `InterferenceBand` field. A richer exposure
  projection would have carried more than the band, which is the thing D7 exists to prevent.
- **T12 became `LockPayloadSecrecyTest` plus assertions inside the suites that own each subject**,
  rather than a single `LockEwarSecrecyTest` re-implementing the same sentinel sweep in a second
  place.
- **T7 shipped one new SENSORS kind and one new WEAPONS kind**, not the two the plan sketched: the
  lock is the standing designation's own lifecycle, so an explicit engage command would have
  duplicated it. What was genuinely missing was a way to let go, which is what shipped.
- **T10's `/voidcraftdev inspect ewar` was not built.** Only `inspect lock`. The emitter state a
  developer would want is already visible through `inspect component`.
- **T11 grew two integration gaps the plan did not anticipate**, both found by review and both
  closed: the power allocator needed an emitter branch, and nothing created a decoy.
- **The decoy read path was not built.** See ADR-0040 D3's closing note and the evidence file: a
  decoy is created, bounded, counter-detected and stored, and nothing shows it to anybody.
