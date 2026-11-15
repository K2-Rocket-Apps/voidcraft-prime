# Issue #39: planet frames and recoverable flight prototype

> **Current decision:** [ADR-0163](../../decisions/0163-planet-orbit-and-surface-transitions.md) records what Issue #39 built and accepted. This file is the October 2026 record recovered from PR #706; where they differ, ADR-0163 wins (it does not adopt the seamless handoff, normal-flight approach controller or per-system checkpoint participants, which are #41's or not needed).

**Status: design approved 2026-10-15; plan and native execution approved 2026-10-16.**

Issue: [#39](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/39).
Base: `develop` at `113c9649dd2171109a66fa5affb5e22051b7aa39`.
Research, native-transfer timings and recovery reproductions:
[`planet-transition-research.md`](../../planet-transition-research.md).

## Intended outcome and agreed product decisions

Deliver an ADR and a working, recoverable space-to-surface-and-back prototype for #40/#41, with one
real ship and two real clients. A PR targets `develop`. This issue does not enable production planet
travel, create final terrain or visuals, or replace Valkyrien Skies physics.

The owner chose uninterrupted flight as the target, landing anywhere on all six cube faces,
automatic handling of orbital motion during approach, Earth connected to the existing Overworld,
and other planets with separate surfaces. Earth's six faces map to six distinct 290 km-wide
Overworld regions at one block per surface metre. Existing spawn is on the home face. Outside those
regions, the Overworld remains usable but has no mapped space route yet.

The native command probe moves a small stopped hull and inventory but visibly loads a new client
world. It also exposed protocol ordering and recovery problems. **A frozen frame, loading text,
cloud cover over a pause, or simply suppressing a screen does not satisfy the chosen experience.**
If continuous handoff cannot be demonstrated within the pinned stack, report the measured blocker
and return to the owner before accepting a staged substitute. Do not close #39 on that substitute.

## Representation and ownership

Use the celestial registry's stable body identity. A versioned planet binding adds the visual extent,
surface dimension, six face charts, atmosphere limits and mapping revision. It does not create a
second authoritative orbit simulation. Evaluate position and spin from the existing server clock
and celestial data. A save freezes the surface mapping; changing a texture, spawn or data pack cannot
silently move a player's landing location.

Earth's home face is `+Y`. Freeze its chart centre at the existing Overworld spawn X/Z, snapped to a
chunk boundary when the mapping is first created. Lay the six chart regions out in the same 3-by-2
face order as the cube texture: `+X, -X, +Y` then `-Y, +Z, -Z`. Use a 64-block unmapped gutter between
regions so exact face-boundary points never ambiguously belong to two Overworld regions. This
arranges coordinates only: it does not generate, clear, move or overwrite existing terrain/builds.
Reject a layout outside the configured world border; never move the border automatically.

The mapping covers the geometric 290,000 m extent of each face. Preserve sub-block positions and
define endpoint ownership explicitly in golden tests. Texture coordinates and a physical surface
basis are separate: a mirrored texture face must not reflect a ship or turn a quaternion into a
left-handed transform. Use proper rotations for hulls and named texture flips for presentation.

Other planets use a distinct surface dimension per body and the same mapping contract. Only Earth's
existing Overworld is required as the live prototype destination. Validate a second body's distinct
binding in tests; do not build a new production terrain generator for this issue.

Every position names its frame: global space, body frame at a tick, face surface chart, destination
Minecraft world, or ship-local coordinates. Units are metres/blocks, seconds, metres per second and
radians per second at public physics boundaries. Convert Minecraft ticks explicitly at adapters.

Upper orbit, low orbit, atmosphere and surface are server-authored regions of one approach. They do
not each require a new dimension. Atmosphere extent comes from the existing authoritative look
configuration, before wire quantisation; Earth is 5,800 m above the nominal face. Derive region tests
from the cube's Chebyshev distance in its rotating body frame, not a sphere or the old compressed
registry radius. For Earth, use these prototype bands above the nominal face: upper orbit from
23,200 to 46,400 m, low orbit from 5,800 to 23,200 m, atmosphere from 512 to 5,800 m, and the surface
region below 512 m. Actual touchdown still requires terrain contact, not crossing a height threshold.
Capture the local approach frame at 46,400 m; release it outward at 46,528 m. Use 128 m hysteresis
at other region boundaries, too. These are prototype tuning values, not additional worlds or a
requirement that an airless planet have an atmosphere. An airless binding omits the atmosphere stage.

## Flight, location and return policy

The approach controller automatically carries an admitted ship with the body's orbital motion and
spin. Helm input controls motion relative to the planet. Show that mode explicitly to the pilot.
Do not require matching Earth's approximately 7.8 km/s global speed. This is a navigation/frame
abstraction, not a claim that engines supplied the orbital kinetic energy.

Distinguish that assistance from coordinate conversion. Mathematical transforms subtract/add the
body's translational velocity and rotational contribution, rotate angular velocity and orientation,
and include any chart projection's Jacobian. Assistance is an explicit authoritative policy that
chooses the relative flight state at capture/release; it must not be hidden in a conversion helper.
Tests must prevent a repeated capture or retry from adding orbital speed twice.

A target is `(body key, mapping revision, face, surface coordinates)`, never a random landing point.
The inverse maps the destination coordinate back to that face. Return uses the body's pose at the
**return tick**, preserving the documented relative speed/orientation instead of jumping to a
stale departure position. No hull blocks, inventory counts or dimensions of the ship are scaled.

Face selection has a stable tie order (`X`, then `Y`, then `Z`) at cube edges/corners. A held chart
uses bounded hysteresis rather than flapping between faces. Test every face and shared edge even
though the real flight fixture exercises one representative face. Automatic surface travel across
atlas gutters is not introduced: ordinary ground travel remains ordinary Overworld travel. The
coordinate contract records which face a later departure belongs to.

Never clear a landing site to fit the hull. Prepare the destination incrementally, inspect the
whole admitted hull's envelope against terrain/obstructions, and remain in the source approach
until a destination is proved usable. An unloaded region is unknown, not empty. The prototype may
use a surveyed clear area of a fresh test Overworld; production builds are untouched.

## Transfer contract

Implement a planet-specific transfer coordinator over engine-neutral ports. Do not wire raw native
teleport into `SpaceTransitionPipeline`: its recovery trusts a stage that can disagree with engine
storage. Keep the old unsupported production sector relocation path unsupported unless the new
contract actually qualifies that use.

The immutable request and manifest identify the transfer, stable `ShipKey`, expected epoch, adapter
binding, both dimensions, both poses, relative and world kinematics, body/chart revision, component
and power checkpoint generations, and UUID-based passenger/attachment roster. Cargo remains in its
own authoritative inventory; the manifest records verification provenance, not a second redeemable
copy. Retries with the same identity and a different payload are refused.

| Stage | Authoritative behavior | Interruption policy |
|---|---|---|
| Admitted / preparing | Source owns the ship; bounded destination work and tickets | Cancel work and release only this request's temporary resources |
| Fenced / checkpointing | New epoch rejects stale commands, jobs and physics; collect immutable checkpoints | Source may resume only after its complete state is proved |
| Intent durable | Explicit write acknowledgement covers the manifest and identity binding | Reconcile engine and storage; a stage alone proves neither location |
| Engine operation begun | One qualified adapter operation, never automatic blind retry | Exception, timeout or crash means unresolved outcome |
| Reconciling | Inspect actual engine identity, dimension, saved hull ownership and checkpoint generations | Prove source, prove destination, or quarantine ambiguity |
| Destination ready | Rebind crew, rebuild indexes/interest, verify stored outcome | Reconnect follows authoritative ownership, not the player's stale dimension |
| Terminal receipt durable | Retain deduplication proof and then release transfer resources | Retry returns the recorded result; an expired identity is refused, not re-executed |
| Quarantined | Preserve evidence and fence all access to ambiguous ownership | No cloning, refunds, inventory replay, silent deletion or automatic unquarantine |

Minecraft/VS storage and Voidcraft stores are not an atomic database. The new coordinator must not
claim otherwise. Recovery reconciles their independently durable facts before resuming simulation.
Unknown/newer-schema/corrupt journals remain byte-for-byte intact and disable transfer admission.

Quarantine must actually prevent interaction with ambiguous cargo, passenger login attachment and
ship simulation. Hold or deny access before loading affected shipyard chunks into usable gameplay;
refusing station commands alone is insufficient. If that cannot be enforced, the safe outcome is
refusing to bring the affected world online, with a specific diagnostic and preserved data.

Disconnected players are roster UUIDs with pending authoritative placement, not duplicated entities.
Inventory moves once under normal entity ownership. Mobs, dropped items and seated attachments are
included or cause a named pre-mutation refusal when unsupported. Connected ships/constraints that
the prototype cannot move as one ownership unit are refused before mutation, never split silently.

## Bounded work and thread ownership

Admit only one transfer at a time in the prototype, for a surveyed multi-deck hull of at most 512
blocks in four occupied shipyard columns and at most 16 attached entities, including two players.
These are prototype limits, not a production capital-ship claim. Admission uses cached topology and
bounded verification. A larger hull is refused before calling an unbounded native transfer.

Limit manifest validation to 128 block cells and destination preparation to one requested chunk per
server tick. An asynchronous request is not proof that its completion is cheap: measure completion
and mutation work too. Immutable snapshots go to a single-writer queue of at most two jobs; no background thread
reads mutable world/engine objects. Persistence acknowledgements, cancelled work and stale results
return through the authoritative server-thread coordinator and expected epoch.

Do not call a whole-world save as a per-transfer checkpoint. Persist scoped immutable checkpoint
data and acknowledge durable storage explicitly. Cap one encoded manifest/checkpoint bundle at
1 MiB and transfer-owned tickets at 64 across both dimensions. Exceeding either cap refuses admission
before engine mutation. Give preparation/client readiness at most 1,200 server ticks; a storage job
has a 10-second monotonic deadline. A timeout after intent or mutation triggers reconciliation, never
a blind retry. Network scheduling must stay within the existing ADR-0003 per-client budgets.

Use a durable server-allocated increasing request sequence, not a counter reconstructed from pending
records. Retain at most 4,096 terminal receipts for at most seven days, plus every unresolved intent.
Before removing an old receipt, durably advance an expired-sequence watermark; an unretained request
at or below that watermark returns `EXPIRED` without mutation. Never evict unresolved recovery data
to make room; stop new admission if the bounded store cannot retain it. Sequence exhaustion refuses
admission. The implementation plan must test compaction/write failures and stale acknowledgements.

An opaque native call does not become incremental by being placed after incremental
preparation. Measure its blocking time and refuse unsupported scale rather than calling it bounded.

## Client handoff experiment and presentation

Keep the pinned Minecraft/Fabric/VS dependencies. Prototype a narrow destination-preview and
client-world handoff inside the existing Fabric/VS adapter boundaries. Keep the source scene usable
while destination data is prepared; tag all pending data with request, epoch and dimension. Do not
feed destination packets into the wrong client level or assume a five-tick delay is readiness.

At the ownership change, preserve the moving ship/camera presentation and swap to verified destination
data at a frame boundary. Temporary visual representations are read-only and cannot decide hits,
movement validation or inventory. Bound their lifetime and memory and invalidate them on reconnect,
cancel, resource reload, stale epoch or superseding transfer. Do not fake a successful destination
while the server has quarantined the hull.

Use simple body/atmosphere/terrain proxies. Record frame-by-frame evidence of camera motion, ship
visibility, loading screens, missing terrain and input continuity. A rendering failure is reported
honestly and cannot pass the uninterrupted-flight gate. No new portal dependency, copied upstream
code, shader pack guarantee or final planetary artwork is part of this proposal.

Observers in the source and destination see one authoritative lifecycle/identity. A transferred hull
loses the source simulation representation exactly once and gains the destination representation
only at a valid epoch. Distant celestial/ship LOD derives from committed state. Crew-only preview
data must not disclose hidden content or ship details to observers without interest.

## Verification and delivery

The acceptance rig is a dedicated server with two real clients, a two-deck equipped ship, nonzero
linear/angular kinematics, component identities, power state, ship inventory and crew inventories.
Both clients travel for a complete round trip; additional observer phases leave one behind in each
dimension. Drive the representative space, upper-orbit, low-orbit, atmosphere, surface and return
states through the same server-authoritative coordinator the contract exposes.

Run fault injection before and after each stage, durable acknowledgement and engine call, including
hard process termination. Cover both save-order disagreements reproduced during research. Count
engine hulls, stable Voidcraft identity, items, passengers and stored records independently. A
quarantined result passes only if neither possible copy is usable and all evidence remains retained.

Required cases also include duplicate/reordered requests and acknowledgements, disconnect/reconnect,
unload, unavailable/obstructed destination, stale epoch, cancellation, corrupt/newer-schema saves,
and receipt expiry. Golden coordinate tests cover all faces, corners, inverse transforms, current
orbital phase, orientation handedness, velocity Jacobians and large world coordinates.

Measure preparation, engine mutation, reconciliation, persistence and client readiness separately.
Report whole-server tick distributions, allocations where relevant, per-client network bytes and
bursts, save sizes/times, actual work-cap observations and hardware/runtime. Repeat enough transfers
to make percentile reporting meaningful; do not relabel the three research runs as a benchmark.

Run the repository's build and gates, plus relevant dedicated/client regressions and the new live
acceptance rig. Use the shared runner concurrency group for any self-hosted CI. Record exact
commands, raw evidence and independent review findings with executed re-verification after fixes.
The earlier source review is not final independent review of this implementation.

Update the architecture and technology references with the accepted ADR and boundaries. Keep
`VISION.md` unchanged until merged work changes project status. Open the PR into `develop` only
after local implementation verification and independent review; retain all unresolved acceptance
items explicitly. Do not close #39 or call it complete while the seamless target, live round trip,
fault matrix or required measurements remain unproved.
