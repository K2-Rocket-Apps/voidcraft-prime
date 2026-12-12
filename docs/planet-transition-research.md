# Issue #39: planet transition feasibility and design inputs

> **Current decision:** [ADR-0163](decisions/0163-planet-orbit-and-surface-transitions.md) records what Issue #39 built and accepted. This file is the October 2026 record recovered from PR #706; where they differ, ADR-0163 wins (it does not adopt the seamless handoff, normal-flight approach controller or per-system checkpoint participants, which are #41's or not needed).

Status: **research in progress; not an accepted ADR or completed prototype**. This records the
2026-10-15 investigation for [Issue #39](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/39).
The implementation branch starts from `develop` at `113c9649dd2171109a66fa5affb5e22051b7aa39`.
It does not mark any issue acceptance criterion complete.

## Owner decisions

- Aim for uninterrupted flight from space to terrain. Investigate feasibility before accepting a
  visible transition. No loading-screen fallback has been approved.
- Support landing anywhere on any cube face, with a consistent surface location and return path.
  A small representative area is sufficient for the prototype, not for the eventual mapping contract.
- Earth connects to the server's existing Minecraft Overworld. Other planets have separate surfaces.
- Start from the latest `develop`, including ADR-0126's cube planets, visual radii and spin.
- Handle orbital motion automatically near a planet; the pilot controls approach and descent relative
  to it. The owner confirmed this on 2026-10-15.
- Earth's six faces name six distinct Overworld regions. Each is 290 km across, matching the visible
  cube at one surface block per metre. Anchor the home face around existing spawn. Terrain outside
  those six regions remains ordinary Overworld without a mapped space route for now.

The owner has answered the map, scale and approach questions. The
[written design proposal](superpowers/specs/2026-10-15-planet-transitions-design.md) carries these
decisions into an implementation scope for review.

## What the current representation permits

[ADR-0126](decisions/0126-space-visuals-presentation-and-cube-celestials.md) draws Earth as a rotating
cube with a 145 km half-extent, a 4% atmosphere and an orbital period of 24,000 ticks. Its world-space
orbital motion is about 7.8 km/s. Its visual radius differs deliberately from its registry radius.
The new transfer contract must use the drawn extent for an approach, not the old approximately 64 m
compressed physical radius. A cube corner lies farther out than the centre of a face.

The space dimension has a 1,024 m build band. A literal 290 km cube of stationary Minecraft terrain
does not fit it, cannot rotate as ordinary world blocks, and would not connect to existing Overworld
builds. Keeping those builds requires a coordinate/ownership boundary even if presentation eventually
hides that boundary with continuous rendering.

The existing `TransitionFrame` is a captured image under vanilla's loading text. It neither preloads
a second client world nor simulates uninterrupted travel. Removing its words or replacing them with
clouds would not establish uninterrupted flight.

## Pinned-engine experiment

The pinned Valkyrien Skies 2.4.11 command `/vs teleport` can move a real ship between dimensions.
The destination is taken from the command source's level. Current `VsTestShipFixture.turn()` already
uses this command inside the adapter. This is a useful investigation route; it is not a qualified
recoverable transfer API. Gameplay must still go through Voidcraft's Ship API.

Three disposable runs used one real client and its integrated server, a stopped 49-block fixture
plate with a chest added, and 13 diamonds. The command moved the plate to space and back. This is the
reverse of the eventual descent trip and deliberately does not exercise approach or landing.

| Variant | Outbound command | Return command | Observed outbound loading screen | Return loading screen |
|---|---:|---:|---:|---:|
| Player moved in the same tick | 214.480 ms | 205.612 ms | 821.726 ms | 199.470 ms |
| Player moved five ticks later | 185.909 ms | 197.109 ms | 855.658 ms | 212.411 ms |
| Partial destination warm-up, player five ticks later | 680.282 ms | 128.169 ms | 811.270 ms | 233.038 ms |

Every run observed the same engine ID and 13 diamonds at each destination, with no chest inventory
at the old shipyard location. The first also logged `Received ship create packet for already loaded
ship?!` on each crossing (four log occurrences, including repeated exception reporting). The two
delayed-player runs had no occurrence of that diagnostic. A five-tick delay is a probe variable, not
a reliable acknowledgement protocol or an approved gameplay solution.

The warm-up loaded a destination world chunk and **one** destination shipyard column. It did not
prove all required chunks were ready and is not evidence that comprehensive preloading cannot help.
It did not establish a performance improvement. Six command durations from three cold processes
are not a benchmark distribution. They include command parsing and any synchronous engine work,
exclude subsequent ticks and player transfer, and already exceed a 50 ms server tick. Loading-screen
durations are sampled at client ticks, not measured framebuffer freezes or network latency.

Hardware/runtime: Windows, Ryzen 7 8845HS (8 cores/16 threads), approximately 62 GiB reported RAM,
Temurin 17.0.20.1+1, one hidden real-client process with `-Xmx4G`, view distance 6 and maximum
30 FPS. Hidden windows can affect presentation timing. No reference-server, GPU frame-time,
allocation, network or save benchmark is claimed.

The source witness, line-numbered log excerpts, full local-log hashes and machine-readable values
are in [the feasibility evidence](../verification/issue-39-planets/feasibility/README.md).
The archived witness is throwaway investigation code, not code to ship or the issue's acceptance rig.

### What this establishes and leaves open

The native mechanism can move a small stopped hull and a chest without rebuilding that hull as a
new ship in these runs. Merely connecting the command to an altitude trigger does not meet the
owner's flight experience. The trial does not establish that a custom continuous handoff is
impossible, or that a different dependency version is needed.

Continuous presentation still needs an experiment that prepares destination terrain while the old
world remains usable, transfers client ship ownership without duplicate create/delete ordering,
preserves a moving camera and ship view, and measures what both crew and observers see. A frozen
frame or a concealed loading screen fails that experiment. Server ownership and client readiness
must be separate: a client's acknowledgement cannot authorize inventory or physics outcomes.

None of these trials proves durable Voidcraft `ShipKey`, nonzero kinematics, crew attachments,
component/power continuity, dedicated-server behavior, a two-client round trip, crash recovery,
large-hull limits, or a landing map. Those remain required by #39.

### Continuous dimension rendering is a separate engineering problem

Immersive Portals demonstrates a relevant technique: maintain multiple client worlds, gradually load
remote chunks, route packets by dimension, and switch the camera at a frame boundary. Its own
[implementation notes](https://qouteall.fun/immptl/wiki/Implementation-Details.html) describe changes
to world context, tracking and networking. This supports investigating continuous presentation;
it does not qualify the technique for Voidcraft's ships, lifecycle or recovery contract.

It is not a dependency recommendation. A Fabric 1.20.x
[upstream report](https://github.com/ValkyrienSkies/Valkyrien-Skies-2/issues/1525) describes broken
cross-portal block interaction with VS. That report does not specify Voidcraft's exact pinned pair
and is not proof that our pins fail every portal feature. No dependency was installed, no lock was
changed, and no upstream code was copied. A narrower Voidcraft-owned handoff must still demonstrate
real camera/ship continuity and correct authority rather than borrow a compatibility claim.

## Recovery audit, with executed reproductions

A separate same-family agent context reviewed the existing transaction and persistence paths.
This was a source/evidence review, not cross-model review. The parent then ran a disposable
`RecoveryProbe` against the compiled domain classes and reproduced the first three findings below.
These findings are still open; executing a reproduction is not fixing or re-verifying a fix.

| Finding | Evidence | Required consequence for the design |
|---|---|---|
| Engine moves before `COMMITTED` is recorded; restart trusts `PREPARED` and reports rollback | Executed: engine at destination plus durable `PREPARED` becomes `ROLLED_BACK` | Inspect engine ownership; a stale stage cannot prove rollback |
| Independently saved transaction and world can disagree in the other direction | Executed: engine at source plus durable `COMMITTED` becomes `SETTLED` | A transaction receipt cannot prove destination chunks were saved |
| Completed transactions are not restored and numbering starts at one | Executed: `transition#1` reused after clean restart | Persist request identity and terminal deduplication information |
| Dimension reconciliation only overwrites the record's dimension | Source: `VsShipAdapter.reconcileLifecycle`, `VsShipRecord.dimension` | Fence old commands/jobs/physics, bump epoch, rebuild indexes before reactivation |
| Space saving is periodic and catches failure without an acknowledgement | Source: `SpaceRuntime.saveIfChanged` | Durable intent needs an explicit write acknowledgement before mutation |
| Ship identity, domain state, engine chunks and players save separately | Source: adapter identity persistence and bootstrap store saves | Recovery must compare durable generations and actual ownership |

`SpaceTransitionPipeline` is a sector-transition hook whose production relocation port currently
refuses movement. These findings are blockers to using it for real cross-dimension transfer, not
evidence that today's unsupported port already duplicates ships in ordinary gameplay.

## Representation options to carry into the ADR

| Approach | Benefits | Costs and constraints | Current assessment |
|---|---|---|---|
| Physical cube terrain in the global space world | No dimension boundary while approaching | Build height, fixed gravity, rotating bodies, existing Overworld ownership, planet-size block storage | Reject for the current requirements |
| Planet surface worlds with explicit face charts and local orbit frames | Reuses existing Earth terrain; independent planets; small nearby coordinates; replaceable map projection | Needs a qualified transfer, deterministic face seams, orbital-frame handling and client handoff | Recommended architectural direction, using the owner's map/motion decisions |
| An isolated surface instance for each arrival | Simple small prototype region | Conflicting shared geography/builds; reconnect and instance ownership complexity; isolation is not the requested persistent planet | Reject as the permanent representation |

A surface-world approach does not prescribe a loading screen. Continuous presentation over a
dimension boundary and a visibly staged crossing are different techniques over the same ownership
model. The first remains the owner's target. The second requires an explicit owner decision.

## Recovery contract proposed for the written design

1. Admit one bounded transfer for a ship and immutable request identity. Validate body, chart revision,
   hull envelope, destination availability and passenger roster on the authoritative server thread.
2. Prepare destination chunks incrementally, with measured per-tick work and ticket caps. Refuse a hull
   beyond the qualified limit before engine mutation; do not hide an unbounded engine call inside a
   supposedly bounded wrapper.
3. Fence the ship's old epoch and hold mutating station/gameplay actions. Capture immutable manifest
   data and checkpoint generations under that fence. Preserve hull, cargo and domain identities.
4. Persist and acknowledge the intent and identity binding before any engine mutation. A write error
   keeps the source authoritative. Completion on a background thread returns to the server thread
   and is rejected if the request or epoch is stale.
5. Perform the qualified engine operation once. An exception, timeout or process stop after invocation
   means outcome unresolved. It never means the ship definitely stayed at the source.
6. Reconcile actual engine identity, dimension, geometry, source/destination storage and checkpoint
   generations before declaring one location authoritative. Preserve ambiguous data and quarantine
   the ship. Do not clone a hull, refund cargo, replay inventory or discard the intent to resolve doubt.
7. Rebind UUID-based passengers and offline reconnect records, rebuild indexes/interest, and reactivate
   only a proved outcome. Client presentation readiness has its own bounded timeout and status.
8. Persist a terminal receipt before releasing durable recovery ownership. Define a bounded retention
   policy that also refuses expired replay identities; deleting a receipt must not permit re-execution.

This contract can safely quarantine an outcome the engine cannot make atomic. It must also prevent
either copy from being used while ownership is uncertain. Merely writing `QUARANTINED` in a log is
not enough if ordinary chest interaction, physics, chunk loading or login can still expose both copies.

## Verification still needed

The written plan must cover all of #39, including a dedicated server, two real clients, a moving
multi-deck fixture with component/power state and inventories, observers left behind, and fault
injection on both sides of every durable/engine stage. It needs restart, disconnect/reconnect,
unload, unavailable destination, duplicate request and corrupt/newer-schema refusal cases.

Coordinate tests must cover all six faces, deterministic edge/corner ownership, inverse mapping,
surface coordinates preserved across restart, large coordinates, spin, orbital translation, relative
linear and angular velocity, and orientation. Returning must use the body's current orbital pose,
not a saved world-space point from departure.

Measurement must separate preparation, engine mutation, reconciliation, client readiness and durable
saving. Record full-server tick percentiles, transfer bytes per observer, save size/time, work caps
and admitted hull size. This investigation does not substitute for those measurements.

Baseline verification on this commit: `.\gradlew.bat build --console=plain` passed (83 actionable
tasks; 8m32s). Windows checkout CRLF bytes in generated asset inputs were restored to exact committed
LF bytes before that run; no content change or lock-file regeneration was needed. The log is local
at `build/issue39-baseline-build.log`. This is the unmodified baseline, not verification of a finished
planet implementation.
