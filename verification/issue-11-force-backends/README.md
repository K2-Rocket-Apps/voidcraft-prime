# Issue #11 — Force, torque, cadence, and physics backends

Evidence for [Issue #11](https://github.com/CrazyMan28/voidcraft-prime/issues/11).
The decision record is
[ADR-0011](../../docs/decisions/0011-force-torque-cadence-and-backend-policy.md).

## What runs, and when

Golden force/torque arithmetic and the evidence-gate checker run on **every
build**. The live three-backend scenario cannot: it needs a display, two
Minecraft clients, and about ten minutes per backend.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests dev.voidcraft.model.physics.*
./gradlew :voidcraft-build-tools:test --tests dev.voidcraft.buildtools.smoke.ForceEvidence*
./gradlew checkForceEvidence
```

The live harness is a separate Gradle build. It compiles the repository's own
module sources — including `voidcraft-persistence`, which `VsShipAdapter` needs
since Issue #8 — and drives wrenches through `ShipPhysicsPort` on a real
assembled ship.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
cd verification/issue-11-force-backends
./gradlew verifyRootPinsMatch verifyNoInternalApiImports
bash scripts/run-force-matrix.sh
```

`./gradlew checkForceEvidence` (from the repository root) re-judges `evidence/`
on every build. Most of its findings exist to reject a run that **passed by
doing nothing**: no force, no centre-of-mass change, no result-ring overflow, a
missing backend, or a client that supplied a force outcome.

## The fixture

A 7×3 stone plate with a 3×3 pad on world +X, assembled at
`(2000, -45, 2000)`. Thirty blocks, 52 500 kg. The pad is what the CoM-change
experiment removes through `ShipBlockPort.commit`. There is no hatch: this
issue does not test claim-versus-occupancy.

Two clients observe. Neither commands force. Clients are sampled **before**
`/vcforce start-suite`: a 10¹² N burst at the end launches the ship out of
client range on Classic and Jolt.

Horizontal force into a landed hull produced no measurable Δv (collision
friction). The suite holds the body airborne with a world-+Y lift of twelve
times mass, then applies two times mass along world +X. The diagnostic
`applyModelForce` at a point is an **overlay** on that lift wrench, not a
replacement.

## Experiments the probe records

The server probe runs a tick-driven suite (`/vcforce start-suite`) so the
shell is not the thing deciding when a centre of mass has moved. Each backend
run must produce `experiment-result` records named:

`cadence`, `units`, `translate-no-yaw`, `off-center`, `com-change`,
`sleep-wake`, `invalid`, `excessive`, `overflow`, `inertia`, `timing`,
`diagnostic-force-at`, `unload-absent`, `split-absent`.

Unload and split are documented absences (ADR-0005 O4 and O5), not faked
successes. Sleep was not observed (`wasSleeping: false`); the gate fails only
if the body *was* sleeping and a force did not wake it.

Through-CoM translation is judged on **angular growth** in the window, not
absolute peak \|ω\|. Lifting an asymmetric hull leaves leftover spin; that
must not be reported as yaw the force added.

## Committed matrix (2026-08-14)

Host: Linux 4 vCPU KVM, JDK 17.0.19. Inertia trace 5.404×10⁵ kg·m² on every
backend. Mean `PhysTickEvent` delta 0.016667 s.

| Quantity | Classic | PhysX | Jolt |
|---|---:|---:|---:|
| Physics ticks per server tick | 2.89 | 2.81 | 2.87 |
| Units ratio (implied / commanded F_x) | 0.911 | 0.859 | 0.744 |
| Through-CoM peak \|v\| (m/s) | 17.05 | 17.03 | 14.63 |
| Through-CoM \|ω\| growth (rad/s) | 0.120 | 0.110 | 0.120 |
| Through-CoM signed Δω_y (rad/s) | −0.002 | 0.004 | ~0 |
| Off-centre peak \|ω\| (rad/s) | 1.19 | 1.15 | 1.18 |
| Diagnostic vs wrench signed ω_y | 2.36 / 3.28 | 2.07 / 2.63 | 2.10 / 2.62 |
| CoM shift after pad removal (m) | 1.50 | 1.50 | 1.50 |
| Post-trim live yaw (rad/s) | 9.09 | 7.41 | 6.95 |
| Overflow dropped (ring capacity 8) | 195 | 226 | 226 |
| Clients saw the ship before the suite | yes | yes | yes |

Policy: all three backends remain supported; none is canonical; Classic stays
the effective default because it is upstream's.

## Producing a committed matrix

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
bash scripts/run-force-experiment.sh --backend KRUNCH_CLASSIC
bash scripts/run-force-experiment.sh --backend KRUNCH_PHYSX
bash scripts/run-force-experiment.sh --backend KRUNCH_JOLT
```

Each run copies JSONL, `run-environment.txt`, and `driver.log` into
`evidence/<label>/`. Labels default to `conservative-krunch-classic`,
`conservative-krunch-physx`, and `conservative-krunch-jolt`.
