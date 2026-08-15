# ADR-0014: Placement-aware actuators and bounded control allocation

- **Status:** **Proposed** — golden solver fixtures, feasibility-reduction and
  alignment-cone tests, a 250-case property suite, codec round-trips, the
  propulsion system against the real registry, fake-adapter motion
  verification, and instrument-mode allocator benchmarks at 24/120/400
  actuators run on every build.
- **Decision date:** 2026-08-15
- **Owner:** [Issue #12](https://github.com/CrazyMan28/voidcraft-prime/issues/12)
- **Prerequisites:** [ADR-0009](0009-component-registry.md),
  [ADR-0010](0010-incremental-component-discovery-causal-topology.md),
  [ADR-0011](0011-force-torque-cadence-and-backend-policy.md)
- **Verification harness:** `ControlAllocatorTest`, `ActuatorFeasibilityTest`,
  `ControlAllocatorPropertyTest`, `WrenchDemandGoldenTest`,
  `ControlAllocatorBenchmarkTest`, `PropulsionValueTest`,
  `ThrusterExtensionCodecTest`, `PropulsionSystemTest`,
  `PropulsionInspectorTest`, and `PropulsionIntegrationTest` on every
  `./gradlew build`

## Context

A ship must handle according to where its actuators physically are, which way
they point, what condition they are in, and how much power they have. ADR-0011
measured everything this issue needed to stand on: wrenches are newtons about
the game-thread centre of mass, `applyModelForce` at a point agrees with
`Wrench.fromForceAt`, composition is cheap relative to a drain, and the
inertia tensor is recorded but deliberately unconsumed. This record is the
consumer: actuator components, feasibility reduction, and a deterministic
bounded allocator from demanded acceleration to per-actuator commands. Helm
consoles, assists, replication to clients, power networks, fuel, heat
generation, particles, and warp are explicitly not here.

## Decision D1 — Two component types, one capability, extension-required

`voidcraft:thruster/maneuvering` and `voidcraft:thruster/main_engine` register
through the ADR-0009 catalog with the single capability
`voidcraft:propulsion/actuator`, so the allocator finds both families through
one indexed capability query and reduces them by one rule set — the issue's
"share one model" requirement expressed as registry data. Placement and
orientation live on `ComponentPlacement` (the occupied cell is the application
point, the forward axis is the thrust direction — the direction of force *on
the ship*, not the exhaust); health lives on `ComponentHealth`. The extension
carries what the component system does not own: rated max thrust in newtons,
control state (`ENABLED`/`DISABLED`/`HEAT_LOCKED`), available power fraction,
the last committed demand throttle, and an optional alignment constraint.
Both types require the extension: a thruster without a rating would contribute
an undefined force, and the registry refuses it at registration.

Persistence is the existing per-ship component store with a versioned codec
(`ThrusterExtensionCodec`, schema 1, stable state codes rather than ordinals).
No separate propulsion store exists.

## Decision D2 — The physics view carries the inertia tensor about the centre of mass

`ShipKinematics` gains `momentOfInertia`, filled by the live adapter from
`BodyInertia.getInertiaTensor` on the game thread and `PhysShip.getMomentOfInertia`
on the physics thread — both on the Issue #1 approved surface — and by the fake
from a settable fixture value. `MassProperties` still deliberately does not
carry it: that record also names ships in persistence and fixture paths that
have no physics view, and a tensor invented there is the placeholder ADR-0011
refused to create.

The reference point is the one ADR-0011 left open, and this record decides it
by inference rather than pretending it was measured: ADR-0011 D2 measured that
the engine takes a force's torque about the centre of mass, and an integrator
that does that divides those torques by an inertia about the same point.
The consumption is therefore **about the centre of mass, on model axes,
row-major** (`InertiaTensor.times`, pinned by a golden test that a transposed
tensor fails). The falsifying live experiment is cheap when the next dedicated
server run happens: command a pure `τ = I·α` yaw on the Issue #11 fixture and
compare observed `ω̇` — a wrong reference point misses by the parallel-axis
term. Until then the exposure is bounded: the tensor only sizes the *demand*;
feasibility and every per-actuator command remain exact `r × F` physics, so a
mis-referenced tensor mis-sizes the ask, never the authority of what answers
it.

## Decision D3 — Health, power, and alignment reduce the set first, each removal named

`ActuatorFeasibility.reduce` runs in a documented order — destroyed,
inoperative, disabled, heat-locked, power-starved, alignment-excluded — and
the first failing check names the exclusion (`ActuatorExclusionReason`, every
constant reachable and pinned). Survivors are scaled, not dropped: effective
limit = rated × health fraction × power fraction. The solver never learns an
infeasible actuator existed, so no submitted force can trace to one; the
diagnostics still can, which is the difference between reducing authority and
hiding it.

`HEAT_LOCKED` exists now with a reachable exclusion and tests; the heat system
that will set it (Issue #17's family) changes who writes the value, not the
feasibility contract. Power fraction is a server-side input until Issue #16
allocates real generation.

## Decision D4 — Spinal alignment is a data-driven admission cone

An `AlignmentConstraint` is a unit axis and a half-angle carried on the
actuator's persisted extension — data, not code. A constrained actuator is
admitted only when the demanded linear force lies inside the cone; a demand
outside it — including a pure-torque demand, which has no direction at all —
excludes the actuator before the solve. This is what stops an unconstrained
optimiser from firing a spinal engine differentially to trim yaw. The cone
boundary is tested from both sides at one degree of separation.

## Decision D5 — Bounded deterministic cyclic projected coordinate descent

Each feasible actuator contributes `u × T × (d, r × d)` for a throttle
`u ∈ [0, 1]`; the solver minimises the scaled squared residual against the
demanded wrench over the box. Sweeps visit actuators in `ComponentKey` order,
each coordinate step is the clamped one-dimensional optimum, and the sweep cap
(16, hard ceiling 64) is the bound: cost is `O(sweeps × n)` with no
allocation in the loop and no dependence on how unreachable the demand is.
Nonnegative control is the box's lower edge. Force and torque residuals are
made commensurable by per-ship characteristic scales derived deterministically
from the feasible set (`AllocationSettings.scaledTo`).

The result is exact accounting: `requested = achieved + residual`, achieved is
bit-identically the sum of per-actuator `Wrench.fromForceAt` contributions,
and the outcome is classified `ACHIEVED`, `SATURATED` (residual with a pinned
throttle), or `INFEASIBLE` (residual with none). Determinism is fixed visit
order, fixed evaluation order, no randomness, no time; the property suite
replays 250 randomized cases and requires bit-identical repetition. The issue
explicitly does not require an optimal solver when a measured bounded one
meets it; an active-set method would cost what the demand makes it cost,
which is the unbounded behaviour phase P6's budget forbids.

Asymmetry is not modelled anywhere: a lopsided layout's columns simply contain
the torques its geometry produces, so losing one flank changes the achievable
envelope — and the reported residual — with no debuff path to hide behind.

## Decision D6 — Shield-shaped tick; one wrench per ship; honest generation labels

Intent (`AccelerationRequest`, acceleration rather than force so the caller
does not know the ship's mass) arrives in P3 through `PropulsionCommands`,
where a CLIENT origin is refused before any authoritative path.
`bindActiveShips` captures `kinematicsOf` at the start of the tick — the same
place shields bind `frameOf`, and for the same reason: the live adapter reads
engine state at call time, so an unbound late read would not be the P1-fixed
view it claimed to be (an independent review caught the first revision doing
exactly that). `solve` runs in P6 against the bound view only. Materially changed demand
throttles (≥ 1e-3) are committed back to extensions in P8, so a steady cruise
re-dirties nothing. `publish` delivers exactly one `ActuatorFrame` per active
ship in P10 — a ship with nothing to ask publishes a zero wrench, making the
`ShipKinematics` sourcing promise true for the first time in production.

The per-ship actuator sample cache is dirty-driven off `ComponentListener`
events; an unchanged ship reuses its samples with no scan. A rebuild that
changes feasibility inputs advances `ActuatorGeneration` — the label ADR-0002
R6's stale rejection is specified against. **Nothing consumes that label
yet**: `PhysicsResultRejection.ACTUATOR_GENERATION_STALE` has no production
reference, because the application-layer P1 ingestion driver that compares an
echoed generation to the current one has not been built — it belongs to Issue
#13's tick driver, and this record names the absence rather than implying the
gate exists. The P8 demand write-back deliberately never advances the
generation, because a generation that advanced every tick would mark every
physics result stale the moment that consumer lands.
Allocator columns are rebuilt per solve rather than cached across ticks: the
benchmark shows a full 400-actuator worst-case solve is microseconds against
a 5.2 ms P6 budget, and a version-keyed matrix cache is the recorded
escalation path if a measured regression ever demands one.

Journaling is bounded by construction: an entry appends only when the outcome
class or the generation changes, so an idle or steadily cruising fleet appends
nothing.

The write-back has a measured steady-state cost worth naming: a ship that is
actively maneuvering moves its throttles more than the 1e-3 epsilon most
ticks, which dirties the ship and makes the asynchronous component
persistence re-serialize that ship's component set on its next capture —
bounded per tick by the existing capture budget, but a per-ship-file rewrite
rate, not a per-record one. Per-record dirty granularity in the component
store is the escalation path if a measured fleet regression ever demands it.
An actuator excluded from a solve has its persisted demand zeroed through the
same thresholded path, so a destroyed thruster does not carry its last live
throttle across a restart.

## Decision D7 — Diagnostics explain the answer; the fake integrates motion

`PropulsionSolution` retains, per ship, the request, the demanded wrench, the
feasibility (with every named exclusion), every command, the achieved and
residual wrench, and the outcome. `PropulsionInspector` renders that as
bounded phrases — requested versus achieved versus residual, per-actuator
contributions capped at a limit with counts always whole. Nothing recomputes
authoritative state to explain it.

`FakeShipWorld` gains opt-in deterministic integration
(`integratePublishedWrenches`): each simulated physics tick applies the held
frame's wrench over ADR-0011's measured `1/60` s step — `F = m·a` through the
frame rotation, `ω̇ = I⁻¹τ` through the model-axes tensor, position through
the updated velocity; orientation is held because `Rotation` deliberately has
no composition operation and the angular-velocity change is the observable
that proves a torque was real. Off by default so every pre-existing consumer
keeps the echo-only fake it was written against. The echo path now reflects a
held frame's version and generation, as the live adapter does.

**Live VS motion verification is a documented absence in this change, not a
faked success.** No dedicated-server run happened here; the Issue #11 harness
(`verification/issue-11-force-backends`) remains the tool, its 64-actuator
composition timing already measured the batch this issue relies on, and the
D2 falsification experiment above is the first thing the next live run should
add. Issue #13's helm slice is the natural vehicle.

## Rejected options

- **A pseudo-inverse or active-set optimal allocator.** Optimality buys
  nothing the acceptance criteria name, and both cost what the demand makes
  them cost. Rejected for the bounded fixed-point method; revisit only with a
  measured saturation-quality problem.
- **The tensor on `MassProperties`.** Forces every fake, scenario, and
  persistence fixture to invent a tensor nobody observes; rejected for the
  physics view, where every value is observed.
- **A per-actuator physics command queue.** ADR-0007 already made one net
  wrench the only cross-thread batching; per-actuator commands would reopen a
  bound that structurally does not exist.
- **Generic handling debuffs for damage.** Prohibited by the issue; damage
  reduces the feasible set and the residual reports what was lost.
- **A config-file format for alignment policy.** No config system exists in
  this repository; the established idiom is typed policy values persisted with
  their owner, and inventing a file format for one cone would be scaffolding.

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.propulsion.*"
./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.propulsion.*"
./gradlew :voidcraft-diagnostics:test --tests "dev.voidcraft.diagnostics.propulsion.*"
./gradlew :voidcraft-adapter-fake:test --tests "dev.voidcraft.adapter.fake.PropulsionIntegrationTest"
./gradlew build
```

The benchmark prints `issue-12 allocator actuators=… nsPerSolve=…` lines at
24, 120, and 400 actuators under a deliberately saturating demand, which
maximises the nonzero command count; on the CI host the 400-actuator worst
case measured ≈97 µs per solve against phase P6's 5.2 ms mega budget, and the
sweep cap is asserted however the demand behaves. Absolute ADR-0003
millisecond gates remain blocked on the reference server, as every benchmark
in this repository records.
