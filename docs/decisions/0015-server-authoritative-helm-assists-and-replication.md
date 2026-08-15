# ADR-0015: Server-authoritative Helm, assists, and replication

- **Status:** **Proposed** — validated intent, token/sequence/rate admission
  with same-tick latest-wins coalesce, assists through the Issue #12 allocator,
  P1 R1–R7 ingest including R6 at the feasibility event, presentation
  interpolation/reconciliation, fake-adapter motion and asymmetric-damage
  tests, and serialized compact kinematics budget checks run on every build.
  Live dedicated-server two-client Helm motion is a documented absence.
- **Decision date:** 2026-08-15
- **Owner:** [Issue #13](https://github.com/CrazyMan28/voidcraft-prime/issues/13)
- **Prerequisites:** [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0014](0014-placement-aware-propulsion-and-control-allocation.md)
- **Verification harness:** `HelmValueTest`, `FlightControllerTest`,
  `KinematicsInterpolatorTest`, `HelmNetworkBudgetTest`, `HelmSystemTest`,
  `PhysicsResultIngestorTest`, `FlightTickDriverTest`, `HelmReplicationTest`,
  `HelmInspectorTest`, and `HelmFlightIntegrationTest` on every
  `./gradlew build`

## Context

ADR-0014 gave the server a bounded allocator and honest residuals. Players
still needed a way to steer that did not invent force when thrusters, power,
or torque authority were gone, and two clients needed the same presented
motion without writing prediction back into kinematics. This record is that
session surface: validated Helm intent, a temporary control token, assists
that add to the same ask, P1 ingest that finally consumes actuator
generation, and two replication streams.

The physical bridge console, orbit, warp, autopilot, and the power network
are explicitly not here. The control token is an explicit placeholder for
Issue #18, not a station lease and not a bypass. Client packet ingress and
bounded observer queues are Issue #49.

## Decision D1 — Helm sends intent, never force

A client may submit translation, rotation, throttle, optional unit heading,
optional world velocity, assist flags, and emergency stop. Axes are
ship-local stick in `[-1, 1]`; throttle is `[0, 1]` and scales translation
only. Construction refuses out-of-range or non-unit values;
`HelmIntent.parse` maps those refusals to `INVALID_INTENT`. A world-velocity
target longer than `500` m/s is `INVALID_INTENT`. The session admits the
intent; `FlightController` turns it into one `AccelerationRequest`, clamped
to `50` m/s² and `8` rad/s²; `PropulsionCommands.requestAcceleration(SERVER, …)`
is the only path into the allocator. A CLIENT origin on that path is still
refused. Assists never scale a demand up because actuators were lost.

## Decision D2 — Temporary server-owned control token

`ControlToken` is minted by the server, names one ship and one actor, and is
the admission key for intent. A client cannot grant, revoke, or disconnect.
Wrong id, wrong holder, stale sequence, and replayed sequence fail closed.
Same-tick later sequences coalesce: the later packet wins, up to eight
distinct sequences per tick. The ninth is `RATE_LIMITED` — an abuse cap, not
the first extra packet. Grant and transfer clear the previous holder's
intent, heading lock, and sequence before installing the new token.
Disconnect and a lifecycle fence drop the token and refuse later steer.
Lifecycle is tracked independently of optional session state: grant after
unload, including unload before any session, is `SHIP_UNLOADED`, not a
remint. Returning to `ACTIVE` restores `IDLE`. This was the Issue #18
placeholder: enough protocol to refuse spoofed or orphaned stick, not a
permission graph. The token id is not on the authority projection; holder
issuance is Issue #18.

**Superseded in part by
[ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md)
D7.** Helm no longer mints the id: a control lease at a helm station is what
grants flight control, and the token id is the lease id. Every rule above —
CLIENT cannot grant or revoke, wrong id and wrong holder fail closed,
same-tick coalescing to an eight-packet cap, grant and transfer clearing the
previous holder's state, disconnect and the fence dropping control — still
holds and is still tested; only the source of the id changed.

## Decision D3 — Assists add to the same ask

Damping, heading hold, and velocity match are configurable gains that add
linear and angular acceleration on ship axes. Emergency stop ignores stick
and damps toward rest. Heading hold captures the current bow direction when
armed without a target. Ship `+Z` is forward. Rotation stick `(x, y, z)` is
angular demand about those same ship axes: pitch, yaw, and roll. Heading
hold's derivative projects out roll about `+Z` so a pure roll rate is not
anti-rolled by heading hold alone. A heading the remaining thrusters cannot
meet saturates the same way a hard stick would. Status after commit is the
allocator outcome, or `POWER_STARVED` when that exclusion is why the ask
failed. A failed current solve does not republish a prior `ACHIEVED`
solution.

## Decision D4 — P1 ingest consumes R1–R7, including ADR-0014 D6's R6

`PhysicsResultIngestor` drains one ship's result ring and applies the same
constants as the Issue #2 executable model: `MAX_PHYS_TICK_JUMP = 4096`,
`MAX_PLAUSIBLE_PHYS_TICK_INDEX = 1L << 40`, `OUT_OF_ORDER_RESET_THRESHOLD = 8`.
Those literals are pinned by test. R6 compares `PropulsionSystem.generationOf`
to the echoed generation; a stale actuator set never becomes presented
kinematics. Generation advances at the feasibility-changing event, coalesced
once per dirty period, so P1 can reject R6 before the next P6 cache rebuild.
Eight strictly increasing out-of-order rejects reset a poisoned watermark.
R7 is applied by construction of Ship API spatial types, which refuse NaN at
construction; the ingestor still meters `NON_FINITE_VALUE` if a future field
or adapter path bypasses that. Live metered R7 from a Valkyrien Skies NaN is
a documented absence — adapters refuse those frames before a
`ShipKinematics` exists. Shutdown sets quiesce (R1). A lifecycle fence
clears the watermark. Bind of Helm and propulsion prefers the P1-accepted
kinematics snapshot over a live adapter re-query.

This is the consumer ADR-0014 D6 named as absent.

## Decision D5 — Two streams, dirty only when material

Kinematics samples travel on ADR-0003 `high-rate-presentation` (unreliable,
timestamped, DROP_OLDEST, spatial). DROP_OLDEST is not COALESCE. Authority
snapshots travel on `durable-delta` (COALESCE). A held stick does not
republish authority; residual dirty uses a `1 N` / `1 N·m` class, not exact
wrench equality. A sample is recorded only when P1 accepted a new frame.
Unauthorized observers receive `ControlAuthorityProjection.omitted()`, not
redacted rows — an omitted projection cannot carry status, outcome,
residual, or assists. Any spatial observer receives the same pose, so two
clients interpolate identically from the same sample pair. `HelmProjector`
does not clear dirty flags; the first observer must not consume the update.
Issue #49 owns per-observer queues and the mark-projected dispatcher.

A compact kinematics layout serializes to 128 bytes; a full patrol queue of
16 samples is 2 KiB. That is a payload-size check, not a live packet
capture.

## Decision D6 — Interpolation is presentation-only

Position and velocity lerp. Orientation nlerps on the short arc and
renormalises through `Rotation.normalized`. That is not a Ship API
composition operator and is never written back into authoritative
kinematics. Reconciliation snaps presentation when position error exceeds
`2 m`, orientation error exceeds `~0.5 rad`, or linear-velocity error
exceeds `8 m/s`; it does not touch authority, allocation, or actuator
availability.

## Decision D7 — Fake-adapter evidence; live VS two-client is a documented absence

`FakeShipWorld.integratePublishedWrenches` plus a hand-driven
bind/solve/commit/publish loop proves stick → allocator → observed velocity,
asymmetric yaw after one flank is destroyed, and named `POWER_STARVED`
status. The fake-adapter test does not import `FlightTickDriver` or
`HelmProjector`, so it stays inside approved module edges.

**No live Valkyrien Skies dedicated-server two-client motion run happened in
this change.** The Issue #11 harness remains the tool. Claiming that run
would be a faked success. This is the same documented-absence shape Issue
#12 used; it does not make a live run optional, and it does not relabel the
absence as a pass.

## Rejected options

- **Client-predicted forces or actuator availability.** Prohibited by the
  issue; prediction may interpolate pose, not invent authority.
- **Assists that invent unavailable torque.** They add to the ask; the
  residual reports what was lost.
- **`Rotation.compose` for interpolation.** ADR-0014 kept compose off the
  Ship API; presentation nlerp is not that consumer.
- **A finished station-lease protocol.** That is Issue #18. A server-minted
  token is the smallest contract that refuses spoofed stick.
- **A client packet codec, authenticated ingress, or per-observer queue.**
  That is Issue #49. This slice admits already-authenticated commands at P3
  and projects values; it does not invent a transport.
- **Idle-fleet skip of the allocator.** Inherited from Issue #12: every
  active ship is solved. A dirty working set is a measured follow-up, not
  this issue silently shrinking ADR-0003.

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.helm.*"
./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.helm.*"
./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.propulsion.PropulsionSystemTest"
./gradlew :voidcraft-application:test --tests "dev.voidcraft.application.helm.*"
./gradlew :voidcraft-replication:test --tests "dev.voidcraft.replication.helm.*"
./gradlew :voidcraft-diagnostics:test --tests "dev.voidcraft.diagnostics.helm.*"
./gradlew :voidcraft-adapter-fake:test --tests "dev.voidcraft.adapter.fake.HelmFlightIntegrationTest"
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
./gradlew build
```

Live two-client / backend-matrix flight is a documented absence, not a
skipped checkbox relabelled as done.
