# ADR-0011: Force units, torque mapping, cadence, and physics-backend policy

- **Status:** **Proposed** — measured on a dedicated server with two clients against
  Valkyrien Skies 2.4.11, all three Krunch backends, and re-judged on every
  build by `checkForceEvidence`. Independent cross-model review found mapping
  and gate blockers that were fixed and re-verified by execution; see Review.
- **Decision date:** 2026-08-14
- **Owner:** [Issue #11](https://github.com/CrazyMan28/voidcraft-prime/issues/11)
- **Prerequisites:** [ADR-0005](0005-vs-runtime-lifecycle-and-backend-support-policy.md)
  ([Issue #5](https://github.com/CrazyMan28/voidcraft-prime/issues/5)),
  [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md)
  ([Issue #6](https://github.com/CrazyMan28/voidcraft-prime/issues/6)),
  [ADR-0007](0007-ship-api-adapters-bridge-and-conformance.md)
  ([Issue #7](https://github.com/CrazyMan28/voidcraft-prime/issues/7)),
  [ADR-0009](0009-component-registry.md)
  ([Issue #9](https://github.com/CrazyMan28/voidcraft-prime/issues/9))
- **Verification harness:** golden tests in `voidcraft-model` (`ForceTorqueGoldenTest`,
  `ForceExperimentAnalysisTest`, `CoordinateGoldenTest`); the live three-backend
  run under [`verification/issue-11-force-backends`](../../verification/issue-11-force-backends/README.md),
  re-judged on every build by `checkForceEvidence`

## Context

ADR-0006 Decision D7 specified one net `Wrench` per ship per tick, in ship axes,
delivered as `applyModelForce` at the centre of mass plus `applyModelTorque`.
That mapping is correct only if the engine takes a force's torque about the
centre of mass rather than the body origin; a ship that yaws when asked to
translate is what a wrong answer looks like. ADR-0001 proved the eight force
method signatures, not their units. ADR-0005 measured that `PhysTickEvent.delta`
is seconds despite a milliseconds docstring, observed ~60 Hz physics against a
20 Hz tick, and left cadence semantics, force units, off-centre torque, changing
centre of mass, sleep/wake, and the backend comparison to this issue.

This record is that measurement. It is not thrusters, Helm, allocation, or
balance. Gameplay still composes one wrench on the game thread; this issue
checked that the adapter's delivery of that wrench does what D7 said.

## Fixture and method

A 7×3 stone plate with a 3×3 pad on world +X (30 blocks, 52 500 kg) assembled
at `(2000, −45, 2000)` through a player using the ship assembler — the only
supported path. Two clients observed; neither commanded force. Each backend ran
on one four-vCPU KVM host, JDK 17.0.19, Linux x86-64.

Forces go through `ShipPhysicsPort.publish`, not through Valkyrien Skies types
in the probe. A diagnostic overlay on `VsShipAdapter` applies `applyModelForce`
at a point *in addition to* the held wrench so a lift wrench can keep the body
airborne while the mapping is compared. Horizontal sliding on the ground
produced no measurable Δv (first Classic run, ratio ≈ 0); twelve times mass
upward plus two times mass along world +X, the same lift calibration ADR-0005
used, is what made units and torque visible. Clients are sampled *before* the
suite: a 10¹² N burst at the end launches the ship out of client range.

The evidence gate rejects a run that passed by doing nothing: no force, no
centre-of-mass shift, no result-ring overflow, a missing backend, or a client
that supplied a force outcome.

## Decision D1 — The wrench is in newtons and newton-metres, and the engine's
`PhysTickEvent` delta is seconds at 60 Hz

| Quantity | Classic | PhysX | Jolt |
|---|---:|---:|---:|
| Physics ticks per server tick | 2.89 | 2.81 | 2.87 |
| Mean `PhysTickEvent` delta (s) | 0.016667 | 0.016667 | 0.016667 |
| Commanded world +X (N) | 105 000 | 105 000 | 105 000 |
| Mass (kg) | 52 500 | 52 500 | 52 500 |
| Implied/commanded force ratio | 0.911 | 0.859 | 0.744 |

A Minecraft tick is 50 ms. Three physics steps per tick at `1/60` s is the
cadence ADR-0005 observed; these windows sit at 2.8–2.9 because they are
counted from drained kinematics indexes, not from an independent clock. The
delta is exactly `1/60` on every backend.

The units ratio is commanded horizontal force versus `m Δv_x / Δt` while the
body is held off the ground by a world-+Y lift of twelve times mass. Gravity
does not enter the horizontal axis. A ratio of 1 would mean no drag; 0.74–0.91 is
damping and the residual of holding a world-fixed force in ship axes for a
tick, which D7 already named. A kilonewton-versus-newton error would have
been a factor of a thousand. **The `Wrench` field names are the measured
units.**

The held wrench is applied on every physics step until the next P10 publish
replaces it. That is replace-per-step of the *command*, accumulated impulse
over the tick, which is the only reading a latest-wins mailbox allows.

## Decision D2 — The engine takes a force's torque about the centre of mass;
`applyModelForce` at a point agrees with `Wrench.fromForceAt`

| Quantity | Classic | PhysX | Jolt |
|---|---:|---:|---:|
| Through-CoM linear peak (m/s) | 17.05 | 17.03 | 14.63 |
| Through-CoM \|ω\| growth (rad/s) | 0.120 | 0.110 | 0.120 |
| Through-CoM signed Δω_y (rad/s) | −0.002 | 0.004 | ~0 |
| Off-centre peak \|ω\| (rad/s) | 1.19 | 1.15 | 1.18 |
| Off-centre \|ω\| growth (rad/s) | 1.16 | 1.11 | 1.07 |
| Off-centre yaw sign vs expected τ_y | agrees | agrees | agrees |
| Diagnostic vs wrench signed ω_y | 2.36 / 3.28 | 2.07 / 2.63 | 2.10 / 2.62 |
| Mapping agreement (factor-of-two, same sign) | yes | yes | yes |
| CoM shift after removing the +X pad (m) | 1.50 | 1.50 | 1.50 |
| Post-trim live yaw (rad/s) / sign | 9.09 / + | 7.41 / + | 6.95 / + |

A force through the centre of mass still carries leftover spin from lifting an
asymmetric hull off the ground. The gate therefore measures **growth of \|ω\|
and the signed change in ship-axes ω_y**. Growth of magnitude alone cannot see
yaw that turns leftover spin around. An off-centre force at CoM + (4, 0, 0) m
with F = (0, 0, −20 000) N produced τ_y = 80 000 N·m and a yaw whose sign
matched `r × F`. Removing the pad shifted the game-thread centre of mass by
1.50 m and changed the lever arm of the same application point from 4 m to
5.5 m (τ_y 80 000 → 110 000). The suite then reapplies that force at the same
point and records the live yaw; arithmetic identity is not the lever-arm test.

`applyModelForce(F, at)` and `applyModelForce(F, CoM)` plus
`applyModelTorque((at − CoM) × F)` are compared on **signed** ship-axes ω_y,
with an idle-with-lift window between them so carried spin cannot make the
second peak. Both must exceed 0.05 rad/s, match in sign, and lie within a
factor of two. The evidence gate recomputes that agreement from the numeric
fields; it does not trust a boolean the probe wrote. The diagnostic is an
overlay, not a replacement, and is armed only when
`-Dvoidcraft.force.diagnostic=true`.

On the undamaged fixture, `PhysShip.centerOfMass` (experimental) and
`positionInModel` (body origin) agreed within 5 cm. After the pad was removed
they need not; the wrench is always composed about the game-thread centre of
mass D7 specified, and that value moved.

## Decision D3 — All three backends remain supported; none is canonical

Jolt's horizontal units ratio is ~15 % lower than Classic/PhysX (0.74 vs
~0.86–0.91) and its through-CoM peak linear speed is lower (14.6 vs ~17 m/s).
That is the same direction ADR-0005 recorded on an upward force burst (Jolt
peak ~8.22 m/s vs ~9.20). Cadence, torque sign, CoM shift, overflow, and
mapping agreement match. **Nothing here selects a default.** Classic stays the
effective default because it is upstream's, as ADR-0005 D2 already said.

A backend is still chosen before the JVM starts. There is no hot switch.

## Decision D4 — Invalid wrenches are refused in Voidcraft; excessive finite
forces stay finite; the result ring drops under overflow

NaN and infinity cannot be constructed into a `ModelVector` or a `Wrench`; the
probe observed both refusals. A 10¹² N finite force left kinematics finite on
every backend. Pausing the P1 drain for 80 ticks against a ring of capacity 8
dropped 195–226 superseded frames; that is the overflow ADR-0002 requires to
be visible rather than silent.

Composing 64 `Wrench.fromForceAt` calls on the game thread took 0.32–3.3 ms
on this host; publishing one frame was tens to hundreds of microseconds; a
drain was 9–20 ms and is the number Issue #12 should treat as the per-tick
budget item, not composition. One net wrench remains the only batching the
bridge needs.

## Documented absences, not faked successes

- **Server unload.** ADR-0005 O4: the dedicated server does not unload a ship
  when players walk away. This issue did not invent a trigger. The
  `unload-absent` record exists so the gate cannot pass a run that never
  mentioned the gap.
- **Split events.** ADR-0005 O5: Valkyrien Skies 2.4.11 emits no split event
  when a ship's mass changes. The CoM experiment removed nine connected
  blocks; mass and CoM moved; no split was claimed.
- **Sleep/wake.** `PhysShip.isSleeping` stayed false across ~15 s idle on the
  ground on every backend. Either this fixture does not sleep or the
  experimental flag does not report it. The gate fails only if the body *was*
  sleeping and a force did not wake it; never-slept is recorded, not dressed
  up as a successful wake.

The inertia tensor is recorded on `PhysicsForceSnapshot` (trace 5.404×10⁵ kg·m²
on this fixture, identical across backends). It is not on `MassProperties`.
Which point the tensor is taken about, for control allocation, is Issue #12's
to consume; this issue landed the numbers and refused to invent a consumer.

## Consequences

- Gameplay composes wrenches in newtons about the game-thread centre of mass.
- Thrusters that must work on the ground still have to lift or accept
  collision; a horizontal wrench into a landed hull is not a units test.
- A world-fixed assist still rotates with the ship across the hold (D7's
  residual). Horizontal units were measured with a per-tick reconversion so
  that residual did not dominate F = ma.
- Issue #12 may compose many actuators into one wrench; composition is cheap
  relative to a drain.

## What this does not prove

- Sleep actually occurring, or a wake from a sleeping body.
- Server-side unload or a VS split/merge event.
- Scaled ships, fluids, joints, or Windows/macOS/AArch64.
- Gameplay-scale CPU comparison between backends.
- The inertia tensor's exact reference point for a solver.

## Review

Two independent reviews with different briefs, as Issue #6 showed is where the
value comes from. The issue is labelled `review:cross-model`.

- [GPT-5.6 Sol, physics/vacuous-pass brief](../../verification/issue-11-force-backends/review/independent-review-sol.md)
- [Grok, harness/gate/boundary brief](../../verification/issue-11-force-backends/review/independent-review-grok.md)
- [Disposition](../../verification/issue-11-force-backends/review/review-disposition.md)

Both found real blockers. The mapping comparison, CoM lever-arm live yaw,
vacuous-pass holes, invented-wake hole, and diagnostic production side-channel
were fixed and re-verified by `./gradlew :voidcraft-model:test`,
`:voidcraft-build-tools:test`, `checkForceEvidence`, and a fresh three-backend
matrix. Sleep remains a documented absence: this fixture never reported
`isSleeping==true`.

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests dev.voidcraft.model.physics.*
./gradlew :voidcraft-build-tools:test --tests dev.voidcraft.buildtools.smoke.ForceEvidence*
./gradlew checkForceEvidence
cd verification/issue-11-force-backends && bash scripts/run-force-matrix.sh
```

A seeded `angularGrowth = 1.5` on the Classic translate record fails
`checkForceEvidence` with `TRANSLATE_YAWED` (gate-failure experiment 16).
