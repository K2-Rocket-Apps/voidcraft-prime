# Planet Transition Prototype Implementation Plan

> **Current decision:** [ADR-0163](../../decisions/0163-planet-orbit-and-surface-transitions.md) records what Issue #39 built and accepted. This file is the October 2026 record recovered from PR #706; where they differ, ADR-0163 wins (it does not adopt the seamless handoff, normal-flight approach controller or per-system checkpoint participants, which are #41's or not needed).

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or
> superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax.

**Goal:** Complete Issue #39 with an accepted ADR, a recoverable two-client flight prototype, measured
evidence and a reviewed PR into `develop`.

**Architecture:** Six persistent surface charts bind each planet to its surface dimension. Ships in
the approach frame simulate locally in that dimension; canonical space observations follow the
body's current orbit/spin. A durable transfer coordinator owns every mutation, while a separately
qualified client handoff preserves presentation across the ownership boundary.

**Tech Stack:** Java 17, Minecraft 1.20.1, Fabric Loader 0.17.2, Fabric API 0.92.6+1.20.1,
Valkyrien Skies 2.4.11/core 1.1.0+cf208d8b56, Gradle 8.12, JUnit, Python evidence harnesses.

**Spec:** [Approved design](../specs/2026-10-15-planet-transitions-design.md).
**Execution status:** owner approved native execution with final independent review on 2026-10-16.
Task 1 is in progress; no task below is complete.
**Starting commit:** `04a20bb3`, based on `develop` `113c9649`; recheck before implementation and PR.

## Global constraints

- Earth uses the existing Overworld: six distinct 290,000 m face regions, `+Y` home at frozen,
  chunk-snapped spawn X/Z, texture face order and 64-block gutters. Do not rewrite terrain or borders.
- Other planets have distinct surface bindings. Only Earth needs the live round trip in this issue.
- Automatic orbital/spin handling; all-face deterministic addresses; return at the current orbital tick.
- Earth bands: upper orbit 23,200–46,400 m; low orbit 5,800–23,200 m; air 512–5,800 m;
  surface below 512 m. Capture at 46,400 m, release at 46,528 m; 128 m region hysteresis.
- One admitted transfer, at most 512 hull blocks, four occupied shipyard columns and 16 attached
  entities. At most 128 inspected cells and one newly requested destination chunk per server tick.
- At most 64 transfer-owned chunk tickets, a 1 MiB manifest/checkpoint bundle, two storage jobs,
  1,200-tick preparation/readiness deadlines and a 10-second monotonic storage deadline.
- At most 4,096 terminal receipts, seven-day retention and a durable expired-sequence watermark.
  Never prune unresolved intents; stop admission if durable recovery data cannot be retained.
- Preserve existing pins/locks and module boundaries. VS types/calls remain in VS adapters. Use
  existing Ship API value types and add narrowly scoped ports, not a second gameplay simulation.
- Prototype admission stays behind `voidcraft.devCommands` and permission level 4. Recovery guards
  remain active when that flag is off if a prior prototype left unresolved durable state.
- No final planet artwork/terrain, production altitude-triggered handoff, copied upstream code or
  new portal dependency. Uninterrupted flight remains required; a staged substitute needs the owner.
- Use the existing self-hosted concurrency group `voidcraft-prime-shared-runner`. Never alter normal
  game saves for testing; no concurrent Gradle work while a temporary evidence witness is installed.

## Review focus

1. A body moves through a ship or a fast ship crosses several altitude bands in one tick: swept,
   deterministic admission must not skip a stage or move an unrequested ship (Tasks 2 and 7).
2. A player changes inventory, dismounts or logs out between manifest capture and transfer: either
   the exact fenced roster/checkpoint remains valid or mutation is refused (Tasks 5 and 6).
3. A stale writer completes after timeout/restart and a newer request: it cannot reactivate a hull
   or overwrite newer state, even if the old bytes reached storage (Tasks 3 and 4).
4. A renderer reload, resize or disconnect occurs during handoff: release previews and retain one
   authoritative ship representation, without destination-data leakage (Tasks 1 and 8).
5. A receipt expires while engine saves remain uncertain, or the wall clock goes backward: retain
   unresolved evidence and refuse replays; never infer checkpoint completion from age (Tasks 3 and 9).

## File and interface map

Paths below use these exact source roots; append the listed relative file to its named root. Tests
use the same module's `src/test/java/dev/voidcraft/<package>/planet/` unless stated otherwise.

| Root | Path | Responsibility |
|---|---|---|
| Model | `modules/voidcraft-model/src/main/java/dev/voidcraft/model/planet/` | Immutable addresses, frames and transfer records |
| Domain | `modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/planet/` | Geometry, coordinator and engine-neutral ports |
| Persistence | `modules/voidcraft-persistence/src/main/java/dev/voidcraft/persistence/planet/` | Versioned durable stores and acknowledged writer |
| Contract | `modules/voidcraft-contract/src/main/java/dev/voidcraft/contract/planet/` | Bounded handoff wire format |
| Replication | `modules/voidcraft-replication/src/main/java/dev/voidcraft/replication/planet/` | Entitlement, scheduling and observer projection |
| Client | `modules/voidcraft-client/src/main/java/dev/voidcraft/client/planet/` | Pure presentation state machine |
| Fabric | `modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/planet/` | Chunks, entities, interactions, network transport |
| Fabric client | `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/planet/` | Client levels, render resources and transport |
| VS | `modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/` | Engine binding, transfer and lifecycle fence |
| VS client | `modules/voidcraft-adapter-vs-client/src/main/java/dev/voidcraft/adapter/vs/client/` | Qualified client ship handoff |
| Bootstrap | `modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/planet/` | Composition, tick phases and checkpoint participants |
| Evidence | `verification/issue-39-planets/` | Reproducible fixtures, witnesses, judgments and measurements |

Nested immutable records may stay with their owning `PlanetTransfer` or `PlanetFrames` type. Own all
arrays/collections defensively. A snapshot containing a mutable Minecraft/VS object is forbidden.

## Task 1: qualify continuous presentation and containment before building around them

**Files:** create `scripts/planet-handoff-probe.py`, `scripts/planet-handoff-judge.py`,
Evidence `handoff/PlanetHandoffWitness.java.txt`, `handoff/PlanetHandoffClient.java.txt`,
`handoff/launch.init.gradle`, `handoff/test_judge.py`, `handoff/README.md`;
use the existing feasibility archives as controls.
Temporary mixins belong only to generated witness outputs and are restored on exit.

**Interfaces:** launcher modes `--prepare`, `--run`, `--control`, `--out <fresh-directory>`;
judge accepts `--evidence <directory>` and exits nonzero for any missing/failed assertion.
Outputs are timestamped server/client JSONL events and framebuffer captures, never a product API.

- [ ] Write failing judge fixtures: same-tick duplicate-create, a frozen captured frame, a missing
  destination terrain frame, wrong-dimension packets and an acknowledged request with no real hull.
  Assert each fails; a fabricated all-green log missing one client's witness also fails.
- [ ] Run `python3 -m unittest discover -s verification/issue-39-planets/handoff -p 'test_*.py'`.
  Then run the native control and require the judge to reject its observed loading screen.
- [ ] Implement the narrow experiment: a dedicated server, two real clients, a moving small hull,
  prepared destination scene, tagged packet routing, client ownership acknowledgement and a render
  frame-boundary handoff. Keep the old scene usable until the new one is usable; a fixed tick delay
  or hidden loading screen is not the mechanism. Include a moving camera/input script throughout.
- [ ] Demonstrate an early boot guard before block/entity ticking or login can expose unresolved
  source/destination cargo. If selective containment cannot be proved, demonstrate refusing that
  test world's startup with the original files preserved. Do not rely on the late `SERVER_STARTED` hook.
- [ ] Run `python3 scripts/planet-handoff-probe.py --prepare`, then `--run`, and judge its output.
  Require both clients, one engine hull, visible moving camera/hull, ready destination terrain,
  no `ReceivingLevelScreen`, no duplicate create, and no lost input across both directions.
  Record transfer-frame intervals beside a same-scene moving control; no hardware-speed claim from Xvfb.
- [ ] Exercise resize/reload/disconnect and record exact pinned integration hooks and ownership order.
  Commit the evidence and qualification result. **Stop dependent implementation if continuity or
  containment remains unproved; report the concrete blocker, without accepting a staged fallback.**

## Task 2: persistent charts, exact frames and explicit orbital assistance

**Files:** Model `CubeFace.java`, `PlanetBinding.java`, `PlanetAddress.java`, `PlanetFrames.java`,
`PlanetRegion.java`; Domain `PlanetTransforms.java`, `PlanetApproach.java`;
tests `PlanetTransformsTest.java`, `PlanetApproachTest.java` in Domain.

**Interfaces:** `PlanetBinding(CelestialKey body, int revision, DimensionKey surface,
double radiusMetres, double atmosphereMetres, long homeX, long homeZ)`;
`PlanetAddress(CelestialKey body, int revision, CubeFace face, double u, double v)`.
`PlanetFrames` owns `BodyFrame` (tick, centre, proper orthonormal body axes, linear/angular velocity),
`Motion` (ShipFrame and linear/angular world velocities) and `SurfaceMotion` (address, height,
ship-to-surface rotation and linear/angular surface velocities).

`PlanetTransforms.toSurface(binding, bodyFrame, motion)` returns `SurfaceMotion`;
`toSpace(binding, bodyFrame, surfaceMotion)` returns `Motion`.
`PlanetApproach.advance(previousState, sample, tick)` returns immutable state plus requested events;
`captureAssisted(...)` / `releaseAssisted(...)` are separate from mathematical transforms.

- [ ] Write golden tests before implementation: centres, all edges/corners, atlas gutters, negative
  spawn snapping, world-border refusal, nonfinite values, current-time return, determinant +1,
  inverse pose/velocity and a point near x/z=29,999,000. Use 1e-6 m/velocity tolerance and quaternion
  equivalence up to sign. Test the zero body-centre singularity as a refusal.
- [ ] Run `./gradlew :voidcraft-domain:test --tests '*PlanetTransformsTest' --tests '*PlanetApproachTest'`;
  confirm the new tests fail for missing behavior.
- [ ] Implement radial cube projection: body point `b`, `m=max(abs(b))`, `h=m-R`, face coordinates
  from `R*b/m`; invert with `b=(1+h/R)*(R*n+u*U+v*V)`. Destination is chart centre plus `(u,64+h,v)`.
  Include the projection Jacobian in velocity conversion; never apply it to hull dimensions.
  Proper bases `(U,n,V)` are `(+Z,+X,+Y)`, `(+Z,-X,-Y)`, `(+X,+Y,+Z)`,
  `(+X,-Y,-Z)`, `(+X,+Z,-Y)`, `(+X,-Z,+Y)` in texture face order. Texture flips are separate.
- [ ] Derive orbit velocity analytically from the existing elements and parent motion; use the same
  position/spin clock as the registry, without differentiating metre-rounded positions. Use the
  declared X/Y/Z tie order; canonical addresses stay within their face. Preparation may hold a
  selected face until another axis dominates by 1 m, then cancel the old preparation.
- [ ] Implement assisted capture/release as preserving pilot-relative speed through the proper basis
  rotation, excluding orbital/spin carry from the chosen relative velocity. Pure transforms still
  add/subtract carry correctly. Test duplicate capture, swept multi-band crossing, exact 128 m
  region hysteresis and no capture of a ship without an admitted prototype approach request.
- [ ] Rerun the targeted tests and commit the geometry/approach contract with its passing cases.

## Task 3: acknowledged journal, mapping persistence and replay protection

**Files:** Model `PlanetTransfer.java` (nested Id, Request, Manifest, Stage, Record, Receipt,
Checkpoint, JournalState, Fault, Outcome); Domain `PlanetJournal.java`;
Persistence `PlanetBindingStore.java`, `PlanetJournalCodec.java`, `FilePlanetJournal.java`,
`AsyncPlanetJournal.java`; tests `PlanetJournalTest.java`, `PlanetBindingStoreTest.java`.

**Interfaces:** `PlanetJournal.snapshot()` returns immutable `JournalState`;
`submit(JournalState next, long expectedGeneration)` returns a write token or a named refusal;
`drain()` returns immutable `WriteCompletion(token, generation, durable, fault)` records.
`Manifest` holds the spec's identity/epochs, poses, body revision, opaque adapter binding,
passenger UUID roster and bounded typed checkpoint records. Bytes are owned, not exposed arrays.

- [ ] Write tests for missing versus unreadable files, bad checksum/length/version, mutable input,
  queue capacity 2, failed force/rename/directory sync, interrupted compaction, late acknowledgements,
  sequence exhaustion, 4,097 receipts, seven-day expiry and a backward wall clock.
  Assert `engineCalls==0` until a durable success; unreadable input stays byte-for-byte intact.
- [ ] Run `./gradlew :voidcraft-persistence:test --tests '*PlanetJournalTest' --tests '*PlanetBindingStoreTest'`
  and confirm the expected failures.
- [ ] Implement schema 1 binding/journal files under the world's `voidcraft/planets/` directory.
  Freeze admitted mappings on first explicit creation; a later changed spawn/look never rewrites
  them. Reject overlapping bindings, border conflicts and a stale mapping revision.
  Validate lengths/counts before allocation. Keep compact receipts separate from the 1 MiB active bundle.
- [ ] Implement one bounded writer, forced durable writes and explicit completion. Unlike
  `FileVesselLedgerStore.syncDirectory`, do not silently accept failed durability: return
  `DURABILITY_UNAVAILABLE` where the required guarantee cannot be supplied. Tests use an injected
  storage backend; live qualification uses a filesystem on which the guarantee was verified.
- [ ] Persist allocation before returning a usable request ID; gaps are safe. Compact receipts in
  sequence order with the watermark durable before deletion. Retain every unresolved engine-save
  obligation regardless of age/count; a terminal gameplay outcome alone does not discharge it.
  Bound decode/drain work and refuse new admission at capacity. Never reset the sequence on restart.
- [ ] Rerun the tests, including each failed-write boundary and source-array mutation; commit.

## Task 4: engine-neutral transfer coordinator and failure matrix

**Files:** Domain `PlanetTransferCoordinator.java`, `PlanetTransferPorts.java`, `PlanetRecovery.java`;
tests `PlanetTransferCoordinatorTest.java`, `PlanetRecoveryTest.java`.

**Interfaces:** ports define `prepare(Request, WorkBudget)`, `fence(Manifest)`, `checkpoint(Manifest)`,
`moveOnce(Manifest)`, `observe(Manifest)`, `placeCrew(Manifest)`, `reactivate(Manifest)` and
`contain(Manifest)`. Every result is a typed immutable outcome with a progress cursor or named fault.
`OwnershipEvidence` distinguishes proved source, proved destination, partial/both, absent and unknown;
it records evidence generations. No unavailable result means "nothing moved" after invocation.
Coordinator methods: `submit(Request)`, `advance(TickStamp,long monotonicNanos)`,
`cancel(Id)`, `status(Id)`, `recover(JournalState)`; all are server-thread owned.

- [ ] Write a parametrized crash/failure matrix on both sides of every stage and acknowledgement.
  Maintain independent fake engine state and disk state. Pin the three reproduced defects:
  destination+PREPARED cannot blindly roll back, source+COMMITTED cannot blindly settle, and a
  completed request cannot execute again after restart. Cover payload changes under the same ID.
- [ ] Run `./gradlew :voidcraft-domain:test --tests '*PlanetTransferCoordinatorTest' --tests '*PlanetRecoveryTest'`.
- [ ] Implement the approved state machine with one admitted transfer; use durable completion
  tokens and expected epochs. Persist invocation intent before calling the engine; thereafter
  always inspect ownership before deciding to resume, roll back or contain. Never retry blindly.
- [ ] Require successful containment before reporting safe quarantine; a containment failure emits
  a fatal-world outcome for the platform boot/tick guard. Do not release unresolved ownership tickets
  just because a timeout fired. Cancellation before mutation releases only this request's resources.
- [ ] Test exact work caps, immutability, delayed/duplicated completions, frame staleness, unavailable
  destinations and expiry. Assert inventory mutation count is never increased by recovery.
- [ ] Rerun the matrix, commit, and retain it as the regression suite for the independent audit findings.

## Task 5: qualify the Ship API transfer adapter and lifecycle fence

**Files:** Domain `ship/ShipTransferPort.java` (under the existing domain ship package);
VS `VsShipTransfer.java`; modify VS `VsShipAdapter.java`, `VsShipRecord.java`;
tests in `modules/voidcraft-adapter-vs/src/test/java/dev/voidcraft/adapter/vs/`:
`VsShipTransferTest.java`, `VsDimensionLifecycleTest.java`; extend the dedicated witness from Task 1.

**Interfaces:** `ShipTransferPort.fence(ShipHandle,Id,TickStamp)` returns a new fenced handle;
`inspect(ShipHandle)` returns `OwnershipEvidence`; `moveOnce(Manifest)` returns an invocation
outcome; `resume(ShipHandle,DimensionKey)` requests reactivation through the index publication gate.
`VsShipAdapter.transfers()` exposes this engine-neutral port. Lifecycle control is P0; engine
mutation is P8; ordinary `ShipStatePort` remains a P1-fixed observation for its declared phases.

- [ ] Write tests proving dimension change enters RECONCILING, bumps epoch, fences old physics frames
  and commands, rebuilds interest/indexes, and cannot become ACTIVE merely because a setter ran.
  Test unexpected external dimension changes as well as coordinator-owned ones.
- [ ] Run `./gradlew :test --tests '*VsShipTransferTest' --tests '*VsDimensionLifecycleTest'`.
- [ ] Implement the qualified Task 1 command/engine route inside the adapter, preserving model anchor,
  orientation, linear/angular velocity and stable identity. Use the new fence before mutation and
  `LifecycleReason.DIMENSION_CHANGED` during reconciliation. Hold explicit transfer ownership so the
  normal reconcile loop cannot reactivate the hull midway through recovery.
- [ ] Validate occupied columns and cached hull bounds; reject >512 blocks, >4 columns, scaled hulls,
  unsupported constraints or a stale incarnation before invocation. Inspect real results regardless
  of command return text. Unexpected partial movement is unresolved, not a safe refusal.
- [ ] Run the dedicated adapter witness with nonzero translation/rotation/velocities, 512/513-block
  and 4/5-column cases; capture command duration and exact state. Assert rejected cases invoke no
  engine transfer. No engine type enters another module's public API.
- [ ] Rerun tests plus `./gradlew checkArchitectureSources checkArchitectureBytecode`; commit.

## Task 6: scoped checkpoints, entity ownership and enforceable recovery isolation

**Files:** Bootstrap `PlanetCheckpoints.java`, `PlanetRecoveryGuard.java`;
Fabric `PlanetTransferWorld.java`, `PlanetPassengers.java`, `PlanetInteractionGuard.java`;
new guard mixins registered in `modules/voidcraft-bootstrap/src/main/resources/voidcraft.planet.mixins.json`
and `fabric.mod.json`; tests `PlanetCheckpointTest.java`, `PlanetRecoveryGuardTest.java` in
`modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/planet/`, and
`PlanetPassengersTest.java` in
`modules/voidcraft-adapter-fabric/src/test/java/dev/voidcraft/adapter/fabric/planet/`.

**Interfaces:** `PlanetCheckpoints.capture(ShipHandle,int cellBudget)` returns bounded checkpoint
progress; `verify(Manifest)` returns generation/provenance evidence. It implements Task 4's
checkpoint port using the existing component/power and other admitted participant snapshots.
`PlanetPassengers.capture(ShipHandle)` returns a UUID/attachment roster; `place(Manifest)` is
idempotent. `PlanetRecoveryGuard.allowWorldStart(JournalState)` returns a typed startup decision;
`PlanetInteractionGuard.allowInteraction(DimensionKey,BlockCell,UUID)` returns a boolean from
the server-owned containment index, using `model.space.BlockCell` for world block coordinates.
Neither method interprets unreadable state as an empty journal.

- [ ] Write tests for concurrent inventory edit, hopper/item movement, dismount, logout, seated crew,
  dropped items, unsupported attachments, and a passenger already at its destination after restart.
  Assert one UUID/one inventory owner, no copied consumables and no checkpoint overwrite by stale writers.
- [ ] Run `./gradlew :test --tests '*PlanetCheckpointTest' --tests '*PlanetPassengersTest' --tests '*PlanetRecoveryGuardTest'`.
- [ ] Implement the fenced checkpoint participants for identity, components and power first; include
  every other nonempty persisted participant of an admitted hull or refuse it by name before mutation.
  A snapshot hash without retained state/provenance is not a restorable checkpoint. Coordinate with
  existing persisters so an older asynchronous save cannot overwrite the acknowledged generation.
- [ ] Implement passenger capture and mutation fences, bounded collision/clearance inspection and
  chunk tickets. Unloaded chunks remain unknown. Release only transfer-owned tickets. Reconnect uses
  the durable roster and ownership evidence before normal play, even with dev commands disabled.
- [ ] Install the early Task 1 boot guard. Inspect only manifest-named shipyard regions and native
  identities, within bounded work. Any ambiguous/partial storage is contained before access; if it
  cannot be isolated selectively, refuse that test world's startup without rewriting its files.
  Do not use `save-all`/whole-world save as the checkpoint or claim independent stores are atomic.
- [ ] Kill/restart at checkpoint, engine invocation and passenger placement. Attempt chest access,
  automation, entity ticks and login against every quarantined location. Rerun tests and commit.

## Task 7: runtime, local approach simulation and committed observer projection

**Files:** Bootstrap `PlanetRuntime.java`; Fabric `PlanetDevCommands.java`;
Replication `PlanetObserverProjection.java`; modify
`modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/VoidcraftBootstrap.java`,
`modules/voidcraft-bootstrap/src/main/java/dev/voidcraft/bootstrap/space/SpaceRuntime.java`,
`modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/devcommand/DevCommands.java`;
tests `PlanetRuntimeTest.java`, `PlanetObserverProjectionTest.java` in their owning modules.

**Interfaces:** runtime `beginTick(TickStamp)`, `commit()`, `persistAndPublish()`, `close()` compose
Tasks 2–6 at P0, P8 and P10. `beginApproach(ShipKey,CelestialKey)` explicitly admits the prototype;
`PlanetObserverProjection.canonicalPose(ShipKey,TickStamp)` supplies a committed virtual space pose.
Commands: `/voidcraftdev planet bind-earth`, `approach <ship> <body>`, `status`, `cancel <id>`.

- [ ] Write tests for default-off/permission refusal, one active request, all region transitions,
  high-speed swept crossings, moving body versus stationary unrequested ship, blocked landing,
  airless body, and return under a new orbital phase. Assert no terrain/border edits.
- [ ] Run `./gradlew :voidcraft-replication:test --tests '*PlanetObserverProjectionTest' :test --tests '*PlanetRuntimeTest'`.
- [ ] Wire the coordinator through the composition root; keep VS calls out of the runtime. Move to
  the surface's local approach frame once at capture, not by teleporting a hull every orbital tick.
  Use the current ephemeris for canonical observations while local Helm flight remains ordinary
  ship physics. At release apply the explicit assistance policy from Task 2.
- [ ] Publish region and transfer status from committed state. Source/destination observers see one
  epoch/identity; a canonical distant glyph is a projection, never a second collidable ship. Preserve
  existing disclosure rules and suppress a crew member's own vessel glyph. A new mapping revision
  cannot silently replace a saved address.
- [ ] Rerun tests and a dedicated boot without client classes or the developer flag; commit.

## Task 8: bounded handoff protocol and continuous client presentation

**Files:** Contract `PlanetHandoffMessage.java`, `PlanetHandoffCodec.java`;
Replication `PlanetHandoffPublisher.java`; Client `PlanetHandoffState.java`;
Fabric `PlanetTransferNetworking.java`; Fabric client `PlanetHandoffClient.java`, `PlanetPreviewScene.java`;
VS client `VsClientTransfer.java`; update `VoidcraftClientBootstrap.java`,
`ClientPacketListenerTransitionMixin.java` in their existing Fabric client locations and the applicable
client-only mixin lists. Tests: `PlanetHandoffCodecTest`, `PlanetHandoffPublisherTest`, `PlanetHandoffStateTest`.

**Interfaces:** messages carry protocol version, transfer ID, ship epoch, mapping revision,
source/destination dimensions, bounded sequence/chunk metadata and a content digest. Variants are
PREPARE, CHUNK, READY, COMMIT, CANCEL, FAULT. READY is presentation evidence, never gameplay authority.
`PlanetHandoffState.accept(message)` returns bounded effects; `beforeRender(frameTime)` commits a
qualified scene swap. The Task 1 hooks become the adapter implementation of those effects.

- [ ] Write tests for wrong dimensions, oversized/truncated payloads, duplicate/out-of-order chunks,
  digest mismatch, spoofed/non-crew READY, stale epoch, cancel/reload/resize and reconnect. Assert
  rejected data never reaches a live client level and pending state cannot retain mutable buffers.
- [ ] Run `./gradlew :voidcraft-contract:test --tests '*PlanetHandoffCodecTest'` and
  `./gradlew :voidcraft-replication:test --tests '*PlanetHandoffPublisherTest'`, then
  `./gradlew :test --tests '*PlanetHandoffStateTest'`. The client module uses the root test source set.
- [ ] Implement one pending destination per admitted crew client, at most four occupied ship columns
  plus a bounded 3-by-3 arrival-terrain preview, capped at 16 MiB decoded storage per client. Refuse
  preparation before mutation when the cap cannot hold the required scene; do not silently drop hull geometry.
  Schedule at most one 8 KiB snapshot fragment per observer per tick through the lifecycle/snapshot
  budget, deferring to the remaining ADR-0003 aggregate budget. Raw vanilla chunk bytes are not
  exempt if this feature sends them as Voidcraft preview traffic.
- [ ] Use the qualified scene/ship ownership handoff. Keep moving camera/hull presentation until
  verified destination data can replace it. Never replay untagged destination packets in the source
  world or conceal a frozen screenshot. Existing unrelated dimension transitions keep their normal path.
- [ ] Re-run Task 1's two-client oracle against these product adapters, including induced latency,
  packet replay and observer phases. Require real rendering, no loading screen, no ownership duplication,
  correct input/camera motion and cleanup on failures. Commit only after those assertions pass.

## Task 9: complete live round trip, crash matrix and measurements

**Files:** create `scripts/planet-transition-smoke.py`, `scripts/planet-transition-judge.py`,
Evidence `runtime/PlanetServerWitness.java.txt`, `runtime/PlanetClientWitness.java.txt`,
`runtime/fixture.json`, `runtime/test_judge.py`, `runtime/analyze.py`, `runtime/README.md`;
extend `.github/workflows/ci.yml` within the existing serial live-test chain.

**Interfaces:** smoke modes `--prepare`, `--round-trip`, `--fault-matrix`, `--measure`, `--out <fresh-dir>`.
Fault points are named before/after every stage/write/engine/crew boundary, not inferred from sleep.
The judge consumes server plus both clients' JSONL and captured frames, and fails on missing evidence.

- [ ] Write seeded-defect judge tests: duplicate/missing hull or item, wrong identity/velocity, a skipped
  client, stale observation, missing stage, false quarantine, oversized work and a frozen/blank frame.
  Run `python3 -m unittest discover -s verification/issue-39-planets/runtime -p 'test_*.py'`.
- [ ] Build a fixed two-deck hull under 512 blocks/four columns, with placed component/power blocks,
  nonzero motion, a ship chest and two crew inventories. Count every block/component/item independently;
  check stored energy as well as graph topology. Keep unrelated unsupported systems absent explicitly.
- [ ] Run both clients through space, upper/low orbit, atmosphere, actual surface contact and return.
  Add phases leaving one client behind in space and on the surface. Verify UI mode, canonical targets,
  every sent/received relevant snapshot, scene ownership and normal post-transfer controls.
- [ ] Run hard termination before/after every stage and acknowledgement, plus logout/rejoin, unload,
  blocked/unavailable destination, stale/duplicate requests, corrupt/newer schema and receipt expiry.
  Check native hulls, all inventories and durable state independently after each boot. Quarantine
  must deny interaction/ticking/login or refuse world startup, and preserve evidence byte-for-byte.
- [ ] Run `python3 scripts/planet-transition-smoke.py --prepare`, `--round-trip`, `--fault-matrix`,
  then `--measure`. Measure 30 round trips after three disclosed warm-up trips, with separate cold
  boots. Report p50/p95/p99/max, sample counts, whole-server and individual-stage durations, heap/GC,
  per-observer traffic/bursts, checkpoint size/time, actual work caps and render continuity evidence.
  Compare to ADR-0003; only its registered idle reference server can support an absolute budget claim.
- [ ] Judge all phases and rerun seeded defects. Archive concise raw evidence and the analyzer output;
  no screenshots or percentile summaries may stand in for the crash/ownership assertions. Commit.

## Task 10: independent review, full verification and PR into develop

**Files:** create the next free ADR under `docs/decisions/` (reserve its number after fetching current
`develop`); update `docs/ARCHITECTURE_PLAN.md`, `docs/TECHNOLOGY.md`, `docs/dev-commands.md`,
`CONTRIBUTING.md`, `AGENTS.md` verification table and Evidence `README.md`, `REVIEW.md`.

- [ ] Write the ADR with actual qualified hooks, frames, assistance, stages, dimensional ownership,
  limitations and measurements. Compare shared-region, surface-dimension and per-arrival instance
  options against every #39 concern. Link the issue; add the PR link after creation. Keep VISION unchanged.
- [ ] Run `./gradlew build`, which includes format, both architecture gates, selected pins, lifecycle/
  force evidence and asset gates. Run the new live rig, `scripts/dedicated-server-smoke.sh`,
  `scripts/client-smoke.sh`, `scripts/helm-flight-smoke.sh` and `scripts/space-content-smoke.sh` for
  affected paths. Use the platform-equivalent Gradle wrapper on Windows and record exact invocations.
- [ ] Obtain fresh independent whole-branch review against approved spec, crash safety, authority,
  rendering and budgets. Record actual model/context and findings; do not call same-family review
  cross-model. Fix actionable findings and execute the affected checks again. A failed reviewer
  invocation is not review evidence. Respect AGENTS.md's bar rather than invent findings.
- [ ] Fetch latest develop, integrate any new changes, and rerun checks affected by integration.
  Confirm every issue acceptance/test requirement against an evidence index. Keep any genuine blocker
  explicit; neither a green build nor an open PR means the issue is complete.
- [ ] Push `codex/issue-39-planets-transitions`, create the PR with `--base develop`, attach it with
  the app's pull-request attachment tool, and inspect all CI checks until complete. Fix failures.
  Report the PR and exact verification. The requested delivery is a PR into develop; do not silently
  merge it or close #39 before the owner authorizes integration and all issue requirements are met.

## Coverage and execution handoff

| Issue #39 acceptance | Tasks |
|---|---|
| ADR: frames, units, identity, ownership, stages | 2–7, 10 |
| Options: engine, state, entities, chunks, rendering, saves, reconnect, future evolution | 1, 5–6, 8, 10 |
| Real ship/two-client round trip and kinematics/state | 5–9 |
| Interruption recovery/rollback/containment without duplication | 1, 3–6, 9 |
| Landing map and current-time return policy | 2, 7, 9 |
| LOD/atmosphere/visual handoff | 1–2, 7–9 |
| Performance/network/save measurements and rejected options | 1, 3, 8–10 |

Self-review: every approved-spec section maps to tasks above; the five review-focus cases have
explicit tests. Capability qualification comes first, all engine/platform code stays behind adapters,
and no task treats the native command as proof of bounded, durable or continuous behavior.

Recommended execution: **native in this session**, because the coordinator, engine fence, scoped
checkpoints and client protocol share tightly coupled ownership rules. Use a fresh independent
whole-branch reviewer before push. The alternative is subagent-driven execution with a fresh
implementer and reviewer for each task. Owner selection and plan approval are still required.
