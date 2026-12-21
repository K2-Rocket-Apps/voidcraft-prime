# ADR-0182. Ownership of destructive contacts

Proposed for #995 under #643. This records the experimental design. Released gameplay still follows [ADR-0180](0180-measured-collision-loads.md).

## Decision

Keep ordinary movement, gravity, propulsion, unloaded-body handling and unrelated contact pairs with Valkyrien Skies. A server physics callback may acquire exclusive responsibility for a destructive pair through the VS adapter. The acquisition unit is a whole engine body pair. The adapter must be able to solve **every** contact that disabling that pair suppresses.

A positive gap before first load, matching dimension, two live body identities, current geometry, authoritative material and defense data, write permissions and reserved journal capacity are prerequisites. Failure before ownership leaves the pair native. A false return from disableCollisionBetween does not grant ownership. Never enable somebody else's filter. Never deliver an ordinary resistance command, post-response damage pulse or second native reaction for an owned interval.

## Interval ownership in the step ring

The adapter can attach confirmed terrain and peer claims to each immutable
body sample. The default is empty. These claims describe the integration
interval **starting** at that sample. The game thread checks the earlier
sample when interpreting a measured change in velocity. It checks the latest
sample when forecasting resistance. An earlier native impact survives a
later acquisition, and the first sample after release cannot reissue damage
for the last owned interval. Ship handles include the incarnation. Either
endpoint can identify the pair, independent of traversal order. Claiming
the ground leaves ship contacts visible and vice versa.

The physics callback retires an older forecast on a confirmed claim
before testing the load, even for a frozen participant. A prepared
survey alone cannot suppress ordinary resistance. Each callback checks
the confirmed filters before submitting ordinary loads. If the native
path already submitted a load on this pair, the solver must skip
acquisition for this interval. Other loads enter the measured force
queues. A single isolated pair may be prepared at a time.

Acquisition and release take effect when the last force queue drains.
At that point the adapter attaches the new confirmed filter state to a
fresh copy of the original observations, including both ship epochs.
Reusing the list marked before applying resistance would leave a stale
claim on release and omit the first claim on acquisition. Publication
uses the original callback number, dimension step and producer. A failed
drain refuses the observation. Loss of an admitted dimension cancels
an outstanding window even if its clock no longer advances. A failed
owned contact retains its filter for recovery.

The adapter also checks existing pairs before calling the engine. Within
one dimension an engine ID can identify only one ship incarnation, each
ship key can have only one live incarnation and binding, and ground must
have one distinct ID. A new pair cannot exceed the ring body limit.
Refusing a contradictory claim only when the next sample reaches the
ring would leave the newly muted contact without a usable record.

### Applying a solved reaction

For an isolated owned pair the VS adapter can now submit an authorized
load to both live bodies. Positive impulse transfers momentum from the
canonical first ID to the second. Each moment is computed with the same
impulse about its own world mass centre. Before sending either force,
the adapter checks both bodies, finite rates and the angular balance
about the first centre. It submits equal and opposite centre forces and
the two signed torques. An immovable ground pair receives only the ship
response. The caller still owes the ground and ejecta ledger.

The angular check uses the same arm as the solver. For Classic with
20 semi-implicit substeps the final position includes 21/40 of the
velocity increment times the interval. Expanding the change of orbital
angular momentum leaves the initial arm plus 19/40 of the free drift.
Checking only the starting arm rejected the first load in dual66.
At 99.66 m/s the residual fell from 0.522 to below 1e-10 kg m²/s when
measured at the integrated arm. The rejection threshold stayed at 0.01.
A driven pair supplies both bodies' relative velocity including the
propulsion forecast.

When native mass changes lag, the adapter checks balance at the two
surviving centres first. It translates the physical changes of velocity
and spin to the older host masses and offsets. These equivalent forces
are a replacement for the physical response. They must never enter
the work ledger as a second load. The mapping accounts separately for
the model origin jumping as blocks disappear and the offset rotating
during the step. Omitting the latter on an unloaded step caused 0.0124
m/s of spurious velocity drift in the full-hull sweep. The mapping
requires the measured scalar tensor of Classic and cannot certify a
different integrator. Matching endpoint velocities still leaves a
small position error because VS integrates a constant force.

The per-body guard survives a filter transition until the next physics
callback. The independent path refuses a shared dynamic body. That case
requires a joint solve. Engine calls are sequential. Validation cannot
roll back a host exception between calls. No release build can rely on
this method alone for durable delivery or startup reconciliation.

## Physical interaction

1. Gather swept pairs of occupied cells. Include rotational point velocity, oriented boxes and the full time of travel. A bounding sphere can reject a distant pair. Overlapping spheres alone cannot diagnose existing contact. Two stock hulls at the recorded approach have overlapping spheres by 11.74 m but positive voxel separation.
2. Iterate the changes to the two bodies' relative velocity and spin together with material deformation. For each candidate move, recompute pressure and work against the current exposed material. Apply a common force at the same world point. Opposing contact impulses and their moments preserve total linear and angular momentum. Shear opposes local slip. The material integral cannot exceed the remaining work of the solid. Repeated numerical trials do not commit damage.
3. Use the accepted impulse to calculate force and torque over the callback interval. The adapter submits them once. VS integrates position and rotation. Each subsequent solve begins at the measured poses. On the measured Classic configuration with twenty substeps, pose integration weights the velocity increment by 0.525. The kinetic work uses the mean velocity. Propulsion, gravity, moving mass and numerical residuals need separate ledger entries.
4. Reduced material shapes expose the next layers immediately. Only authorized, recoverable edits can become visible to the solver. An authoritative edit records the affected cells, reserved energy, defense payments, resulting motion and pending mass changes. The server verifies expected block states and reconciles actual receipts. The committed work of one failed cell cannot be reassigned on retry.
5. A cleared opening can permit passage. Classify exit from separated geometry and relative motion. Reversal of one velocity component is insufficient. Conversely, if the estimated reduced shapes separate but original engine cubes still overlap, retain ownership. A release also requires settled edits, correct mass and trustworthy native shape evidence. There is no timeout that makes overlapping solids safe.

## Numerical implementation

The VS adapter contains the swept contact solver shared by the full-hull test and the replay harness. Its survey takes explicit mechanical resistance and rejects a repeated location on the same body, which would charge the same material twice. The historical material fallback stays in verification. The solver can refuse a trial before changing material. A successful trial alone grants no authority over a native pair or the blocks in a world. Production acquisition remains disabled pending the ownership, commit, replication and release checks above.

## What the measurements permit

The [contact replays](../../verification/helm-impacts/contact-replay/README.md) cover the numerical model and its limitations. Live experimental filters in an isolated server did allow unrelated pairs to interact. Disabling a ship against the ground body also suppressed a second wall. A terrain owner therefore needs a complete conservative working set covering every possible ground contact, including support at the opposite end of the hull. Suppressing one mountain contact while leaving the same body's floor contact native is unavailable through this interface.

In a dedicated-server edit probe, mass changed by the second scan (23.52 ms). Rays still saw old geometry through the fourth scan. The first consistent reading was the fifth scan (70.83 ms). Neither delay provides a safe timeout. A single ray cannot certify a ship's entire collision shape.

The current adapter experiment directly edits disposable worlds with normal gates disabled. It cannot be enabled for gameplay. Unresolved cases include stale or disappearing bodies, prolonged interlocking, unloaded terrain, simultaneous contacts on a shared body, external impulses, emitter failure during a solve, changed permissions and restart before shape acknowledgement. A restart must reconcile durable ownership and block receipts before either body can resume integration. Independent pairs sharing a ship need a joint solve to prevent double spending its kinetic energy.

## Backend decision

Use Java 17 for the reference implementation. A native library cannot acquire narrower contacts through this API. The [benchmark](../../verification/helm-impacts/contact-replay/languages/compare.sh) compares the same one-dimensional loading curve using 50 iterations, including one JNI direct-buffer exchange per native batch. It checks the outputs before timing. The quiet four-CPU Linux run gave these p95 costs in milliseconds.

| Independent evaluations | Java | C++ | Rust |
|---|---:|---:|---:|
| 1 | 0.00113 | 0.00095 | 0.00153 |
| 64 | 0.0904 | 0.0426 | 0.1183 |
| 1,024 | 1.373 | 0.985 | 1.689 |
| 16,384 | 20.646 | 14.901 | 26.581 |

The fastest large batch already consumes most of a 60 Hz step before geometry, coupled rotation, edits or replication. The comparison does not benchmark a complete collision engine. Prioritize reducing the active set and sharing work across each connected group of bodies. If a full profile justifies a native kernel, use a single buffered call per group and test numerical parity and fallback on each OS and CPU architecture.

C++ supports [Jolt](https://github.com/jrouwe/JoltPhysics/blob/master/LICENSE) (MIT) and [Bullet](https://github.com/bulletphysics/bullet3/blob/master/LICENSE.txt) (zlib with exceptions). Rust supports [Parry](https://github.com/dimforge/parry/blob/master/LICENSE) and [Rapier](https://github.com/dimforge/rapier/blob/master/LICENSE) (Apache 2.0). A query library might reduce bespoke geometry code. Running another rigid-body world would require synchronizing mass, constraints, stepping and every third-body interaction. Neither native approach eliminates the need for a server journal, cross-platform build and loading tests, or a supported filter. No new native runtime dependency is selected.

## Filter lifetime in the adapter experiment

`VsContactFilters` records successful changes to the engine filter for
a dimension and an unordered pair of body IDs. It retains each participating
ship incarnation. A different ship incarnation cannot release or reacquire
a filter that still belongs to an earlier binding. Ground is represented
by the actual ground body ID and no second ship handle. A rejected disable
leaves no record. A rejected enable leaves the record intact. This table
does not own engine objects, decide eligibility, or certify geometry.
The normal callback can dispatch an explicitly prepared Classic pair.
Only the isolated live harness supplies this authorization. The game
still needs a server admission and recovery policy before automatic use.

In the filter44 integrated test the first acquisition succeeded at
4.181 m positive clearance. Release succeeded at 0.208 m, followed by a
distinct ground acquisition. The save confirmed 1,508 upper ship losses
plus 244 during the fall and 91 lower ship losses. At first outward
movement the physics callback had observed only 212 of 1,419 then reported
cells on the server. The ground audit also failed the measured linear
response check at step 30368 (0.00348 m/s). Successful filter calls do
not qualify this for gameplay. Session teardown and recovery after a
missing body still require an explicit ownership protocol.

### Measured external loads before native integration (issue #995)

The public level callback precedes the ship listeners and wing forces.
Sampling there omitted real loads in the underside and falling-ship
traces. An impulse inferred from next-step motion would also count any
unobserved propulsion or aerodynamic load as damage.

The Classic 2.4.11 Java implementation drains the queues for each moving
body before native integration. The adapter has a narrow ADR-0002
exception for `PhysShipImpl` as the mixin target. The public interface
does not expose this drain. No gameplay module or collision kernel needs
the type. The mixin leaves the original drain intact. It reads the
queues only when the server physics thread has armed a body. Unarmed
ships allocate no slot. The contract test checks the field descriptors
and read sequence in the mod jar. The observed force path needs live
requalification on a pin change.

One window covers one isolated pair or one ship against terrain.
Original forces are copied before draining. Both drains must complete
on the physics thread before the callback can run. Identity, generation,
step, coverage and defense validity belong in the owner's validation.
Unsupported rotating forces, missing pairs of arm and force, repeated
samples, stale bindings or extra queued loads must reject the trial.
Detach the slots before submitting a response. Only the new reaction
is flushed. The host continues to integrate propulsion and gravity.
The owner must cancel any incomplete window before the next step.

Flight 131 used Java queue snapshots on two full ships and a separate
observer at the wrapper for comparison. All 9,410 force and torque
comparisons matched. The two ships remained caught with 622 intersecting
native cubes after 1,393 removals. The measured endpoint error stayed
below 3e-9 m/s over 2,606 measured intervals. Flight 133 exercised the
per-body slots and exposed an inline server executor during shutdown.
An advisory edit wake may only drain on the binding thread. Skipping
a wake does not confirm a receipt. Recovery of undelivered work on
shutdown remains a separate requirement.

The registered hook alone arms no bodies. The adapter schedules a
prepared survey from the level callback. The live qualification harness
supplies the survey, edit permission and independent wrapper observer. None of the wrapper instrumentation, obfuscated dispatch hook
or experimental world editor is required by the queue mixin. A normal
server cannot enable this path until it has the authorization, recovery
and release protocol described above.

### Scope of the trial dispatch

In the instrumented adapter, an isolated dispatch uses the step for
its dimension. In flight 136 a check against the global physics firing
counter rejected an otherwise current queue drain before takeoff.
In 137 the overworld callback fired at 2264 and the global counter was
already 2268 at drain. The overworld step had not changed. The global
ID still identifies the response and the evidence. The per-dimension
step bounds its lifetime. A second callback in that same dimension
invalidates the dispatch.

VsContactDispatch checks both VS object references, ids, dimension,
active ship handles including their epochs and the step before arming
and again after both drains. Closing it at the batch boundary disarms
any incomplete pair. The live experiment uses an independent observer at
that boundary. Normal gameplay still requires admission, geometry and
defense authorization, guaranteed cleanup on incomplete dispatch and
durable delivery before ownership can be enabled.

### Server survey mass source (issue #995)

A removed voxel changes both the moving mass and its moment about the
surviving hull. The public ship inertia gives a total. The public block
registration event can register collision shapes but cannot query the
resolved weight of an existing block. A private copy of the mass data
packs would miss other providers and server configuration changes.

Allow one adapter-only ADR-0002 exception for the pinned VS 2.4.11
`BlockStateInfo.get(BlockState)` lookup. Read only the first component
on the server thread. The second component is an internal shape handle
and must never leave VS. `VsHullSurveyTest` checks that the host still
uses the first component for both states in its block-change path.
Requalify this contract and the measured hull totals on a pin change.

A survey spans server budgets. Check both handles, dimensions, extents
and motion generations before and after each slice. A missing chunk,
unknown weight or unsupported shape invalidates both sides. Discard
any observations from a failed survey. Recheck after worker completion
and compare each total against the host before admission. Configuration
reloads, permissions and defense changes still need owner invalidation.
Preparing a survey alone confers no authority to claim a contact.
