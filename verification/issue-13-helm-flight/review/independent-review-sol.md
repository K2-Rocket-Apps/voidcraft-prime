# Independent review — Issue #13 server-authoritative Helm

Reviewed branch: `cursor/issue-13-helm-flight-29b2` at `13b463d`

Verdict: **BLOCKED.** The branch does not satisfy Issue #13's acceptance criteria or definition of
done. The live composition has no command ingress or replication path, control transfer can keep
executing the previous pilot's intent, lifecycle admission is wrong in both unload directions, and
R6 advances too late to protect the first P1 after an actuator change. Several tests advertised as
two-client, network-budget, or R1–R7 evidence are tautological or cannot exercise the claimed path.

## 1. BLOCKERS (must fix before merge)

### B1 — There is no runnable client-to-Helm or Helm-to-client slice

Files:

- `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java:82-92`
- `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java:129-131`
- `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java:143-161`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmCommands.java:103-114`
- `modules/voidcraft-replication/src/main/java/dev/voidcraft/replication/helm/HelmProjector.java:31-85`

`HelmSystem` is constructed as a local, but `HelmCommands` is never constructed or retained by the
runtime. There is no application command ingress, authenticated-session adapter, packet codec,
Fabric handler, grant/transfer trigger, or P3 call. The runtime can therefore never mint a control
token or admit non-idle intent. `FlightTickDriver.solve` runs, but every live ship has no token and
submits zero acceleration.

The other direction is equally absent. `HelmProjector` is not retained or called in P9, and no
bounded `durable-delta` or `high-rate-presentation` queue serializes its values. Static searches of
`voidcraft-adapter-fabric`, `voidcraft-adapter-fabric-client`, and `voidcraft-client` find no Helm
path.

This is not the final physical bridge console non-goal. It is the minimum authoritative command
and replication chain explicitly required by the issue. Unit tests call domain methods directly
and therefore bypass the missing integration.

Suggested fix: add an application-layer ingress that resolves actor identity from an authenticated
session, performs bounded latest-wins admission in P3, and calls `HelmCommands`. Wire holder-specific
token issuance and P9 observer dispatch through the approved contract/transport edges. Add actual
bounded stream queues and a client consumer. Then exercise that composition, rather than direct
domain calls.

### B2 — A real client cannot obtain the token required to steer

Files:

- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmCommands.java:103-110`
- `modules/voidcraft-contract/src/main/java/dev/voidcraft/contract/helm/ControlAuthorityProjection.java:28-37`
- `modules/voidcraft-replication/src/main/java/dev/voidcraft/replication/helm/HelmProjector.java:44-55`

`submitIntent` requires `tokenId`, but the only projection exposes `tokenHeld`, a boolean. It has no
observer identity and cannot distinguish the holder from another owner or ally. Its Javadoc says
the token id is included for the holder path, but the record has no such field. Tests obtain the
token by directly reading the server-side return from `commands.grant`, which a wire client cannot
do.

This repeats the exact class of server-internal-token defect ADR-0002 rejected for command
freshness: a test helper can read a value no client contract carries.

Suggested fix: define a holder-only issuance/transfer acknowledgement or projection carrying an
unforgeable token/session incarnation. Do not disclose it to allies. Drive a test only through the
wire/application contract, without reading `ControlToken` from the domain.

### B3 — Control transfer keeps executing the previous holder's intent

Files:

- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:134-142`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:245-265`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:319-324`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:536-542`

`grant` replaces only `session.token` and `session.status`. It does not clear the previous holder's
intent, heading lock, sequence watermark, or same-tick admission state. P6 sees the new token as
present and immediately turns the old holder's retained stick/assist state into acceleration.
The new holder can also have sequence `1` rejected as stale behind the old holder's watermark.

This is a direct authority failure: transfer changes who owns the token but not whose command the
ship executes.

Suggested fix: make grant/transfer an atomic control-state transition. Clear intent to idle,
heading capture, and the token-scoped sequence state before installing the new token. Decide and
test whether the per-ship same-tick rate budget survives transfer, but do not carry the old
holder's replay window or demand. Add transfer-before-solve and old-packet-after-transfer tests.

### B4 — Unload admission is wrong when no session exists, and reload never recovers an existing session

Files:

- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:125-142`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:222-238`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:487-505`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:521-533`
- `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/helm/HelmSystemTest.java:224-243`

The implementation tracks only the latest handle, not its lifecycle state. On a fence it marks a
session `UNLOADED` only if that session already exists. If a ship unloads before anybody used Helm,
`grant(successor, ...)` passes `requireLive`, creates a fresh default `IDLE` session, and mints a
token for the inactive ship. `submitIntent` on that path returns `NO_CONTROL_TOKEN`, not
`SHIP_UNLOADED`.

The reverse path is also broken. A used session becomes `UNLOADED` on the fence, but no transition
back to `ACTIVE` restores it to `IDLE`; later grants are refused forever. The test covers only
"grant, then unload" and misses both "unload before first grant" and "unload/reload/grant".

Old handles do correctly return `EPOCH_SUPERSEDED`; the defect is the matching new handle's state.

Suggested fix: track lifecycle state independently of optional Helm session state, or consult a
settled `ShipDirectory` during P3. Check epoch first, then return `SHIP_UNLOADED` for a matching
inactive incarnation. On legal activation, reset the Helm session to a controllable idle state.
Add tests for unload-before-first-use, old-vs-new handle ordering, and a full reload cycle.

### B5 — R6 advances after P1, so the first stale frame after actuator damage is accepted

Files:

- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/PhysicsResultIngestor.java:151-154`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/propulsion/PropulsionSystem.java:371-385`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/propulsion/PropulsionSystem.java:456-490`
- `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/helm/PhysicsResultIngestorTest.java:106-120`
- `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java:141-147`

A feasibility-changing component event only puts the ship in `dirtySets`. The actuator generation
does not advance until `samplesOf` rebuilds the cache during the next P6 solve. P1 runs before that.
Therefore, after a P8 damage/power change, P1 of the next tick still sees the old generation and
accepts an old-generation result. Only P6 advances the generation, one phase too late.

The R6 test hides the bug by explicitly calling `propulsion.solveOne` after damage and before
`ingest`. That is the opposite of the production P1-before-P6 order.

Suggested fix: publish the next actuator generation at the feasibility-changing event/commit
boundary, coalesced once per dirty set as necessary, so `generationOf` is current before the next
P1. Keep cache reconstruction bounded, but do not use a P6 cache read as the version publication
event. Add a phase-ordered test: old frame, P8 actuator change, next P1 rejects R6 without an
intervening solve.

### B6 — P1's accepted physics view is not the view Helm or propulsion binds

Files:

- `modules/voidcraft-application/src/main/java/dev/voidcraft/application/helm/FlightTickDriver.java:57-80`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:102-114`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/propulsion/PropulsionSystem.java:141-153`
- `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java:141-147`
- `modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/VsShipAdapter.java:1123-1176`

`ingestPhysics` validates result frames and stores the accepted value only in
`PhysicsResultIngestor.lastAccepted`; it copies that value to Helm presentation. Immediately
afterward, `bind` asks `ShipStatePort.kinematicsOf` again. The live VS adapter constructs that
answer directly from current `LoadedServerShip` getters and stamps it with the current server tick.
It is not the result frame P1 accepted, and the physics thread may update between drain and bind.

Thus R1–R7 protect the replicated sample but not the controller/allocator's supposedly P1-fixed
view. Calling ingest before bind in bootstrap is syntactically the right order but does not connect
the data.

Suggested fix: make P1 publish one immutable tick-local accepted view, and bind Helm, propulsion,
shields, and other P1 consumers from that view. Do not re-query live adapter kinematics after P1.
Test that a state-port value changed after the drain cannot change the P6 demand.

### B7 — The live path does not meter R1–R3 or R7; R7 is structurally dead

Files:

- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/PhysicsResultIngestor.java:155-173`
- `modules/voidcraft-model/src/main/java/dev/voidcraft/model/ship/ShipKinematics.java:69-85`
- `modules/voidcraft-model/src/main/java/dev/voidcraft/model/ship/InertiaTensor.java:33-39`
- `modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/VsShipAdapter.java:861-887`
- `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/helm/PhysicsResultIngestorTest.java:88-172`
- `modules/voidcraft-application/src/main/java/dev/voidcraft/application/helm/FlightTickDriver.java:61-67`
- `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java:164-173`
- `verification/issue-13-helm-flight/README.md:18-20`

Every spatial/tensor value needed to construct `ShipKinematics` already rejects non-finite
components. The live adapter catches that condition and returns without creating a result frame.
Consequently `PhysicsResultIngestor.nonFinite` cannot receive a legal frame that exercises R7, the
test suite has no R7 case, and the live path records no `NON_FINITE_VALUE` rejection. A backend NaN
looks like silence.

R1–R3 also exist as direct-ingestor branches without a live metered path. Shutdown calls
`beginQuiesce` and then tears down `runtime`, so no later P1 drain can report R1.
`FlightTickDriver` drains only `activeShips`, so it never calls the R2 branch for an inactive ship.
The bridge swaps to a new incarnation/ring on a fence and drains only the current handle, so an
old-epoch result is contained before the ingestor rather than counted as R3. Those are valid
containment mechanisms, but they are not the claimed P1 per-reason metrics; the unit test's
unrestricted queue can deliver combinations the production bridge cannot.

The issue README tellingly claims only R1–R6, while ADR-0015 claims R1–R7. "Applied by
construction" may keep invalid values out of domain state, but it does not satisfy Issue #2's
named, metered R7 rejection.

Suggested fix: carry either a validated raw primitive observation into P1 or an explicit rejected
result event/count from the adapter, then meter `NON_FINITE_VALUE` through the same summary. Add a
reachable test that fails if the R7 meter is removed. Also connect the per-reason counts to runtime
metrics.

### B8 — Manual roll and pitch are mapped to the wrong physical axes

Files:

- `modules/voidcraft-model/src/main/java/dev/voidcraft/model/helm/HelmIntent.java:16-19`
- `modules/voidcraft-model/src/main/java/dev/voidcraft/model/helm/FlightController.java:19-24`
- `modules/voidcraft-model/src/main/java/dev/voidcraft/model/helm/FlightController.java:57-62`
- `modules/voidcraft-model/src/test/java/dev/voidcraft/model/helm/FlightControllerTest.java:49-115`

The branch defines ship axes as `+X` starboard, `+Y` up, `+Z` forward, but says the incoming tuple
is `(roll, yaw, pitch)` on `(x, y, z)` and copies it component-for-component to angular
acceleration. With `+Z` forward, roll is rotation about `Z`; pitch is rotation about `X`.
The implementation therefore turns roll input into pitch torque and pitch input into roll torque.
Tests exercise translation and heading yaw only; no manual roll/pitch witness exists.

Suggested fix: either define rotation intent as physical axis components without roll/yaw/pitch
names, or map `(roll, yaw, pitch)` to angular `(pitch, yaw, roll)` on `(X, Y, Z)`. Add signed
goldens for all three controls and a non-identity frame.

### B9 — A valid client velocity target can overflow and throw from P6

Files:

- `modules/voidcraft-model/src/main/java/dev/voidcraft/model/helm/HelmIntent.java:51-63`
- `modules/voidcraft-model/src/main/java/dev/voidcraft/model/helm/FlightController.java:76-81`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/propulsion/PropulsionSystem.java:221-231`

`HelmIntent` validates heading magnitude but imposes no magnitude/rate bound on
`velocityTarget`. `WorldVector` only requires finite components, so a client may submit a target
near `Double.MAX_VALUE`. It survives construction and admission. The controller creates a huge
acceleration; multiplying it by ordinary ship mass in `demandedWrench` overflows, and the finite
vector/wrench constructor throws on the server tick instead of returning `INVALID_INTENT` or a
bounded saturated request.

The same general problem exists for unbounded finite assist gains, but the velocity target is
wire-controlled and therefore an immediate authority/availability defect.

Suggested fix: declare and enforce maximum target speed and controller-output acceleration before
admission. Use checked/clamped finite arithmetic and map a violation to `INVALID_INTENT`; do not
let client data reach a constructor exception in P6. Add maximum, just-over-maximum, and
overflow-magnitude tests.

### B10 — Dirty replication is global, so the first observer consumes every observer's update

Files:

- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:430-474`
- `modules/voidcraft-replication/src/main/java/dev/voidcraft/replication/helm/HelmProjector.java:39-55`
- `modules/voidcraft-replication/src/main/java/dev/voidcraft/replication/helm/HelmProjector.java:72-84`
- `modules/voidcraft-contract/src/main/java/dev/voidcraft/contract/helm/ControlAuthorityProjection.java:28-37`
- `modules/voidcraft-replication/src/test/java/dev/voidcraft/replication/helm/HelmReplicationTest.java:80-99`

Both dirty flags live once per ship. Each projection call clears the flag immediately. A normal P9
loop that checks dirty before projecting will send to the first observer and skip the second.
The test calls the projector twice without checking dirty, so it cannot detect this loss.

The durable authority projection also discards the snapshot's tick and sequence, leaving a client
unable to order/coalesce deltas or reject a delayed older one. There is no observer-specific sent
version or actual queue.

Suggested fix: keep monotonic state versions in projections and track last-enqueued/delivered
version per observer/stream. Clear ship dirty state only after every currently relevant observer
has been considered, not inside a one-observer projector. Test two observers through the real
dispatch loop, including one slow observer and reversed delivery.

### B11 — A failed current solve can be reported as an old successful allocation

Files:

- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:312-329`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:544-567`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/propulsion/PropulsionSystem.java:213-236`

On a missing physics view, Helm sets `ALLOCATOR_FAILED`; propulsion also records a fault but leaves
the prior `solutions` entry intact. `commitAuthority` reads `solutionOf` without checking its tick
or handle. If a token and any old solution exist, `snapshotOf` overwrites the failure status with
the old solution's `ACHIEVED`/`SATURATED`/`INFEASIBLE` result and republishes stale residual and
counts.

This violates the explicit requirement that allocator failure fail safely with actionable status.
The existing test fails before any prior solution and never commits afterward, so it misses the
stale-success case.

Suggested fix: consume only a solution for the current tick and incarnation. On failure, clear or
supersede the old solution for authority purposes and commit `ALLOCATOR_FAILED` with no stale
allocation payload. Add success-then-view-failure and epoch-change tests.

### B12 — The implementation rejects same-tick superseding intent; it does not coalesce it

Files:

- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:239-250`
- `modules/voidcraft-model/src/main/java/dev/voidcraft/model/helm/HelmFaultCode.java:60-65`
- `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/helm/HelmSystemTest.java:140-170`

Issue #13's performance contract requires superseded input/status to coalesce. This implementation
admits the first packet and rejects every later distinct sequence in that tick as `RATE_LIMITED`.
The fault documentation refers to a hypothetical "later packet wins before admission" path, but
no ingress queue or pre-admission coalescer exists anywhere.

ADR-0015 instead says the second sequence fails closed. That is a silent contract change, not an
implementation of the issue's coalescing requirement.

Suggested fix: put a bounded latest-wins desired-state slot at authenticated application ingress,
before the one P3 domain admission, while preserving submission-time abuse and replay limits.
Return/record the required supersession outcome. Alternatively change the issue through an
explicit reviewed decision; do not claim coalescing when all superseding input is rejected.

### B13 — Idle fleets run the controller and allocator for every active ship every tick

Files:

- `modules/voidcraft-application/src/main/java/dev/voidcraft/application/helm/FlightTickDriver.java:89-93`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:287-295`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/propulsion/PropulsionSystem.java:188-195`
- `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java:150-161`

`FlightTickDriver.solve` traverses all active ships, and both Helm and propulsion then traverse
them again. A ship with no token still writes a zero request and runs feasibility/allocation over
its actuator cache. ADR-0002/0003 require a changed/command/pending working set, zero idle solves,
and only a bounded 100-tick cadence refresh.

This is not an all-block scan, but it still violates the issue's inherited scale contract and its
"approved rate" performance requirement. No idle-fleet or controller-tier benchmark covers it.

Suggested fix: maintain a bounded dirty/active-control working set and a rotating cadence refresh.
Do not run allocation merely because a ship is loaded. Add S/Fleet idle tests that count zero
solves outside refresh and a tier controller benchmark tied to P6.

### B14 — Helm journaling is disabled in production and omits real transitions even when enabled

Files:

- `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java:80-86`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:87-94`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:344-361`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:487-500`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:597-620`
- `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:634-652`

Bootstrap uses the constructor with `Optional.empty()`, so no Helm causal entry is ever produced in
the live runtime. Even in the journalled test instance, allocator-derived transitions are assigned
inside `snapshotOf` without calling `journalTransition`; lifecycle fencing changes the status to
`UNLOADED` without journaling; transfer from one holder to another has the same journal key
`(UNDER_CONTROL, tokenHeld=true)` and is omitted; assist-mode changes under the same status are
also omitted.

The key correctly excludes packet sequence, but it is too weak to represent the transitions the
outcome claims to journal. The current test only proves repeated `UNDER_CONTROL` packets do not
append.

Suggested fix: wire the bounded shared journal in bootstrap. Define a material Helm transition key
that includes control-holder/token transition and assist/status class, but not stick packet
sequence. Journal lifecycle and committed allocator status transitions once, with truthful
before/after versions. Add grant-transfer, unload, saturation, power-starvation, assist-toggle, and
steady-packet witnesses.

### B15 — Required acceptance evidence is absent, so the Definition of Done is not met

Files:

- `docs/decisions/0015-server-authoritative-helm-assists-and-replication.md:98-108`
- `docs/decisions/0015-server-authoritative-helm-assists-and-replication.md:121-135`
- `verification/issue-13-helm-flight/README.md:25-30`
- `VISION.md:3`
- `VISION.md:10`
- `VISION.md:242-246`

The issue requires a dedicated server with two clients, control transfer, disconnect, replay,
late join, supported backend comparison, assist saturation/stability, cadence variation, packet
validation/rate/interpolation/reconciliation, and tier control/network benchmarks. The branch
explicitly says no live run happened. It also has no control-transfer test, no late-join test, no
assist-through-allocator saturation test, no cadence/backend comparison, no packet test, and no
real network or controller benchmark.

Documenting the live absence is honest, but it does not make the required experiment optional.
`VISION.md` defines a checked item as implemented, verified, and merged, then marks Issue #13
landed/complete on an unmerged branch with its Definition of Done unmet.

Suggested fix: leave the milestone unchecked and state the issue remains incomplete until the
required evidence exists. After the production defects are fixed, run the dedicated-server
two-client/backend scenarios and the required benchmarks with exact commands/artifacts.

## 2. MAJORS (should fix)

### M1 — An omitted authority projection can still carry hidden authority

File: `modules/voidcraft-contract/src/main/java/dev/voidcraft/contract/helm/ControlAuthorityProjection.java:39-51`

For `present=false`, the constructor checks only token-held, saturation, and counts. It permits a
non-idle status, non-empty outcome, nonzero residual, and armed assists. That contradicts the
contract's "omitted, not redacted" rule and makes accidental hidden-field serialization legal.

Suggested fix: require the complete canonical omitted value, or represent omission as a sealed
variant with no payload fields.

### M2 — Exact floating residual equality makes the low-rate authority stream high-rate

File: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:586-594`

The class comment says authority changes on residual class/material change, but
`materiallyChanged` compares the full floating `Wrench` exactly. Damping, heading, or a saturated
ship can change residual every physics sample, dirtying `durable-delta` every tick. No threshold,
quantization, class, or network measurement supports the "low-rate" claim.

Suggested fix: define a reviewed material threshold/quantization or replicate a bounded residual
class at low rate, with exact values on a separate justified path if needed. Test numerical jitter
and sustained saturation against packet counts.

### M3 — Reconciliation never corrects orientation-only drift

File: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/helm/PresentationReconciler.java:29-52`

The method snaps only on position error. A pose at the correct anchor with a completely wrong
orientation, angular velocity, or linear velocity is returned forever. That does not satisfy the
issue's orientation interpolation/reconciliation requirement.

Suggested fix: add bounded quaternion-angle and velocity error policies and tests, while keeping
all correction presentation-only.

### M4 — Heading hold applies derivative damping to roll, which does not change heading

File: `modules/voidcraft-model/src/main/java/dev/voidcraft/model/helm/FlightController.java:84-104`

The heading proportional term rotates the bow toward the target, but the derivative term subtracts
the complete angular-velocity vector. Angular velocity about forward `+Z` is roll and does not
change bow heading, yet heading hold alone commands anti-roll acceleration. This silently turns
heading hold into partial attitude/roll hold.

Suggested fix: project angular velocity onto the plane that changes the forward vector, or define
and name a full attitude-hold target. Add a pure-roll heading-hold test.

### M5 — P1 metrics retain only the last ship's summary

File: `modules/voidcraft-application/src/main/java/dev/voidcraft/application/helm/FlightTickDriver.java:57-68`

The driver overwrites `last` for every ship and returns only the highest-key ship's counts.
Rejections and ring drops from every earlier ship are lost to any caller. Bootstrap ignores even
that final summary, so the mandatory per-reason runtime metrics are not connected.

Suggested fix: aggregate counts across ships or return a bounded per-ship map to the metrics sink.
Test two ships with disjoint rejection reasons.

### M6 — Lifecycle fencing erases state without emitting a clear/tombstone

File: `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/helm/HelmSystem.java:492-500`

The fence clears `lastSample` and `authority` immediately but does not publish an unload authority
delta, reset dirty flags coherently, or journal the transition. A client that held the previous
authority can retain it until some separate lifecycle baseline repairs it; no such Issue #13
runtime path is wired.

Suggested fix: emit/version a terminal clear tied to the lifecycle snapshot, then release retained
projection state after all relevant observers are handled.

### M7 — R4/R5 regression coverage does not pin the required constants or reset safety

File: `modules/voidcraft-domain/src/test/java/dev/voidcraft/domain/helm/PhysicsResultIngestorTest.java:126-157`

There is no `MAX_PHYS_TICK_JUMP` boundary test. The ceiling test reads the production constant, so
changing `1L << 40` in both the comparison and test input still passes. The reset test does not
cover duplicate/alternating replay runs, the clamp against values older than the run, or recovery
after those attacks—regressions that ADR-0002 records as previously real.

Suggested fix: assert the literal contract values and exercise 4096/4097, `(1L << 40)-1`/`1L << 40`,
duplicate and alternating runs, the clamp, and subsequent healthy delivery.

## 3. MINORS

1. `modules/voidcraft-model/src/main/java/dev/voidcraft/model/helm/KinematicsSample.java:13-15`
   says a `DROP_OLDEST` stream also "coalesces superseded"; those are distinct ADR-0003 policies.
2. `modules/voidcraft-contract/src/main/java/dev/voidcraft/contract/helm/ControlAuthorityProjection.java:13-16`
   claims a holder receives token id, but the only token field is a boolean.
3. Presentation-only interpolation/reconciliation lives in `voidcraft-model`
   (`KinematicsInterpolator.java`, `PresentationReconciler.java`) even though ADR-0002 assigns
   interpolation to `voidcraft-client`. This does not break the dependency gate, but it puts
   client policy in the innermost server/shared module.
4. `PhysicsIngestSummary.delivered` is documented as frames that reached presentation, but P1
   records only one newest sample even if several frames passed validation. Name it accepted or
   report the actual projected count.

## 4. VACUOUS / HONESTY PROBLEMS

1. `HelmFlightIntegrationTest.java:176-179` compares
   `KinematicsInterpolator.hold(sample)` to the same expression over the same object. It cannot
   establish two observers, replication, ordering, or consistency.
2. `KinematicsInterpolatorTest.java:30-38` calls the same pure function twice with identical
   arguments and labels that "two clients". It proves deterministic arithmetic only.
3. `HelmReplicationTest.java:80-99` directly projects the same retained object twice and never
   checks `authorityDirty`/`kinematicsDirty`, an observer queue, ordering, coalescing, or delivery.
   It therefore cannot fail on the first-observer-consumes-dirty defect.
4. `HelmNetworkBudgetTest.java:23-51` hardcodes 128 bytes, recomputes 128 from hardcoded primitive
   widths, multiplies by a hardcoded queue cap, and compares it with hardcoded 2048/4096. It
   serializes nothing, omits packet/envelope overhead, and does not inspect a real queue or byte
   counter. The actual authority projection is not budget-tested at all.
5. `HelmValueTest.java:21-32` says every fault code is reachable but merely loops over the enum and
   constructs a `HelmFault`. It proves no operation can return each code.
6. No test can construct a legal non-finite `ShipKinematics`, so R7 has no failure witness. The
   verification README quietly says R1–R6 while ADR-0015 advertises R1–R7.
7. The R6 test reorders P6 before P1 after damage, masking the production phase bug.
8. The fake integration sets every assist gain to zero and sends only `AssistFlags.NONE`.
   It provides no assist integration or assist saturation evidence. The suite has no scenario in
   which damping, heading hold, velocity match, or emergency stop reaches the allocator and
   visibly saturates.
9. The asymmetric test proves only that one remaining off-centre thruster creates nonzero angular
   speed. It does not assert yaw sign, allocator residual, compensating behavior, or assist
   saturation.
10. `verification/issue-13-helm-flight/README.md:18-23` overstates pure/direct-domain tests as
    "two-client", "network budget", and full P1 evidence. These tests are useful unit checks, but
    those labels claim layers they do not execute.
11. ADR-0015 D2's
    `docs/decisions/0015-server-authoritative-helm-assists-and-replication.md:50-52` claim that grant after unload is
    `SHIP_UNLOADED`; that is false for unload-before-first-session. D4's R1–R7 claim is false for
    metered R7. D5's dirty/two-client claim ignores global dirty consumption.
12. `VISION.md:10` and `VISION.md:246` mark Issue #13 landed/complete while the issue remains open,
    the branch is unmerged, the live experiment did not happen, and multiple required experiments
    do not exist. This contradicts `VISION.md:3`'s own definition of a checked item.
13. The documents are honest on one important point: they do **not** claim a live VS two-client
    run happened. The problem is treating that required run as compatible with completion.

## 5. What was verified by reading vs what still needs execution

### Verified by reading/static search

- Issue #13's complete contract, non-goals, required tests, and Definition of Done.
- ADR-0002 R1–R7, phase ordering, journal, authority, module, and dirty-replication contracts;
  ADR-0003 budgets/streams; ADR-0014 generation/allocation contract; ADR-0015's claims.
- All requested Helm implementation and test files, bootstrap wiring, contract projections,
  diagnostics, and the fake integration test.
- The exact required constants are present in production:
  `MAX_PHYS_TICK_JUMP=4096`, `MAX_PLAUSIBLE_PHYS_TICK_INDEX=1L<<40`, and
  `OUT_OF_ORDER_RESET_THRESHOLD=8`.
- `FlightTickDriver` now records kinematics only when `delivered > 0`; the empty-drain regression
  identified in the review brief is fixed and has a direct test.
- The Helm journal key does not include stick sequence; the remaining journal defects are missing
  material transitions and absent production wiring.
- Bootstrap calls ingest before bind, but the accepted P1 value is not what bind consumes.
- Direct `CLIENT` calls to `PropulsionCommands.requestAcceleration` are refused, while validated
  Helm demand reaches it with `SERVER` origin.
- No Helm source imports Valkyrien Skies or scans blocks. The fake integration imports neither
  `FlightTickDriver` nor `HelmProjector`. No `Rotation.compose` call exists.
- No live VS two-client success is claimed in ADR-0015 or the Issue #13 verification README.

### Needs execution after fixes

- Reproduction tests for B3–B11, particularly phase-ordered R6 and P1 view pinning.
- The focused Helm Gradle suites and full `./gradlew build`, including 120-column,
  `-Werror`, source-boundary, and bytecode-boundary gates.
- A real packet/queue test with two independently identified observers, loss/reorder/late join,
  control transfer, disconnect/reconnect, and holder-only token delivery.
- The issue-required dedicated-server two-client flight run on all supported backends.
- Assist saturation/stability and timestep/cadence variation.
- Tier controller and serialized network measurements against ADR-0003. Absolute budget claims
  remain blocked until the declared reference server exists.
