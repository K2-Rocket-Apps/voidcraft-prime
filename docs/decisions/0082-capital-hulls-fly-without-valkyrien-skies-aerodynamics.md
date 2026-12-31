# ADR-0082: Capital hulls fly without Valkyrien Skies' aerodynamics

- **Status:** **Accepted**; the capital threshold was amended by Issue #337 (see "Amendment 1" below), and the
  event queue a disabled controller leaves behind was bounded by Issue #338 (see "Amendment 2")
- **Decision date:** 2026-09-29
- **Owning issue:** #279 (the USS Cosco), under #269; amended by #337 (the USS Tempest) and #338 (the event queue)
- **Verification:**
  - `VsCapitalAerodynamicsTest` (7 tests): the capital bound, the exact threshold, the shared constant,
    empty and overflowing bounds, and exactly the three switches thrown.
  - **Live, 2026-09-29.** `verification/uss-cosco/capture.sh` ran with Valkyrien Skies' default
    config:
    - the adapter logged "aerodynamics off for ship#1" while she streamed in;
    - the engine logged no "Too many game frames" warning in the whole run;
    - she was RUNNING 188 s after Launch;
    - the client drew her.

    The three runs before this fix had held the server at about one tick a second.

## Context

The USS Cosco (ADR-0069, 1,180,202 blocks) was built live three times in a real development client on
2026-09-29 (`verification/uss-cosco/`):
- **The build.** Every block streamed in, in 46 to 109 s.
- **What went wrong.** From then on the server ran at about one tick a second. Valkyrien Skies logged
  "Too many game frames in the game frame queue. Is the physics stage broken?" once a tick, and the
  client never received the ship at all.

**Thread dumps.** Nine `jcmd Thread.print` dumps were taken of the game JVM while it lagged, 20 s
apart, on the third run.
- **The physics thread**, in 8 of the 9, was inside Valkyrien Skies' own drag controller. That is `org.valkyrienskies.core.impl.shadow.Eh.physTick`, the implementation of
  `DragController` that `LoadedServerShip.getDragController()` returns. It walks `HashMap`s of the
  ship's blocks and their exposed faces on every physics step, three a game tick. (Amendment 2 refines this: a step
  with nothing queued and the hull at rest returns early; the work that scales with block changes is applying each
  queued event.)
- **The size of that work.** It is proportional to the hull. The Cosco is a ship of rooms and
  corridors, so she has a great many exposed faces.
- **The 1M-block probe hull** of ADR-0069 is a solid body. It showed no such warning.

**What turns it off.** The controller's bytecode (VS core 1.1.0) was read:
- `physTick` returns at once while the controller's drag flag is off.
- `disableDrag()` clears that flag.
- The config switch `enableDrag = false` in `vs-core-server.toml` does not reach it. A run with
  `enableDrag = false` and `enableLift = false` still showed the physics thread in `Eh.physTick` in
  every dump.

Voidcraft flies its own ships:
- the Helm, its stick and ALL STOP;
- the autopilot;
- lift engines for weight support (ADR-0064);
- the tractor spring (ADR-0072).

No Voidcraft system reads Valkyrien Skies' drag or lift.

## Decision

**D1. A capital hull's Valkyrien Skies aerodynamics are off.**
- The VS adapter checks each loaded ship once per lifecycle reconciliation: `VsShipAdapter`,
  `disableCapitalAerodynamics`, in `reconcileLifecycle`.
- When the ship's voxel bound (`getShipAABB`) holds at least `VsCapitalAerodynamics.CAPITAL_BOUND_CELLS`
  = 4,000,000 cells (about 160³; **2,000,000 since Amendment 1**), it calls `disableDrag()`, `disableLift()` and `disableRotDrag()` on
  that ship's drag controller. It does this once, and logs it.
- A hull that streams in is caught as its bound grows.
- The check reads a bound Valkyrien Skies already keeps. It never counts blocks.

**D2. It stays in the adapter.** This concerns how Valkyrien Skies simulates a body, not a Voidcraft
system. No port, domain type or gameplay code reads it, and the architecture rule (VS behind the
Ship API) holds. (Since Amendment 1 the number is a pure-Java constant in the model module,
`CapitalHullBound.CELLS`, so the adapter and the inventory test cannot disagree about it; only the adapter
acts on it.)

**D3. Hulls below the capital size are unchanged.** The Endeavour's bound is a few tens of thousands
of cells, so it and every smaller hull keep the aerodynamics they have always flown with. Every
existing live run therefore still measures what it measured before.

## Consequences

- **A capital hull coasts.** Nothing slows it but its own thrusters. The Helm's ALL STOP only
  centres the stick: her weight stays carried, but no damping is armed, so she keeps the velocity she
  had. The live Cosco tour found this when she coasted 1.1 km out of her arena between maneuvers.
  Emergency Stop and the autopilot's braking are what bring her to rest: Emergency Stop zeroes the
  stick and arms damping, or station-keeping when hover was armed (`HelmIntent.emergencyStopped`). The
  tour now brakes with it. Whether ALL STOP should arm damping on a drag-free hull is a Helm change this
  record does not make.
- **Stated limit: the event queue (bounded by Amendment 2).** A disabled controller still queues an event for
  every block change on its ship, and removes events only while enabled. Left alone, its queue gains one event
  per block changed, for as long as the ship is loaded (measured in Amendment 2: exactly one, 72 bytes each), and
  holds besides whatever part of the hull streamed in after the controller was disabled and the step in flight did
  not take. This record first expected that to be the whole hull once ("the Cosco's 1.18 million events, tens of
  megabytes"); the runs in Amendment 2 found none of it on the Cosco and none to 63,928 events on the Tempest, and
  found where it went instead. The limit was acceptable only because every capital hull was deleted with the
  scenario that built her. Amendment 2 empties the queue a tick at a time once the step in flight has returned, so
  that a hull that is damaged and repaired for as long as she is loaded no longer grows it: bounded by argument,
  and measured over 829,440 block changes (about eleven minutes), not over days.
- **Not solved here.** Valkyrien Skies' physics thread was one cost, and the server thread had
  others. The dumps also show:
  - Voidcraft's P5 power allocation re-solving the Cosco's single 49,508-node network every tick
    (`PowerAllocator.solve`). Since then it solves against an index built once per published
    topology (`PowerAllocator.Index`), and reactor thermal, weapons and point defense stopped walking
    or rewriting her whole grid every tick. `CoscoTickCostTest` measures an idle, RUNNING Cosco
    in-process at 6.5 ms p50 and 14.2 ms p95 for the whole Voidcraft tick, down from 27.8 ms and
    71.7 ms (see `docs/uss-cosco.md`);
  - compartment snapshots;
  - vanilla chunk ticking over the scenario's roughly 880 force-loaded arena chunks, through Valkyrien
    Skies' `anyPlayerCloseEnoughForSpawning` mixin.

  Each is its own change.
- **Hardware.** The live runs were on a 4-core VM with software rendering, where the client's own
  drawing competes with the server for the CPU. A desktop with a GPU has more headroom, but the drag
  walk grows with the hull on any machine.

## Amendment 1 (Issue #337): the cutoff is 2,000,000 cells, and it is global

The USS Tempest (Issue #337, `docs/uss-tempest.md`) is the Cosco's sister at 243,707 blocks, with a voxel bound of
134 × 85 × 259 = 2.95 million cells. Under the original 4,000,000-cell cutoff she would have kept Valkyrien
Skies' aerodynamics, whose cost grows with a hull's blocks and exposed faces, not with its bound. The cutoff
therefore moves to **2,000,000 cells (about 126³)**.

**It is a performance cutoff, applied to every hull alike.** It is not a Tempest exception and not a gameplay
class: nothing in Voidcraft reads it. The value is `CapitalHullBound.CELLS`, a pure-Java constant in the model
module; `VsCapitalAerodynamics` (the only place it takes effect) and the inventory test read the same number, so
they cannot drift.

**What the move changes, from the inventory.** `CapitalHullInventoryTest` computes the voxel bound of every hull
the generators make and checks the class of each before and after:

| Hull | Bound (cells) | Class before | Class now |
|---|---:|---|---|
| Endeavour (and the Capture scenario's copy) | 12,960 | VS aerodynamics | VS aerodynamics |
| Raider, warship, bastion, Tender, gunboat, corvettes, torpedo boat, drone, shuttle, pod, tug, fixtures | 18 to 6,720 | VS aerodynamics | VS aerodynamics |
| Scale probe, 25k / 50k / 100k blocks | 0.72M / 1.00M / 1.93M | VS aerodynamics | VS aerodynamics |
| **Scale probe, 150k blocks (length 261)** | 3.22M | VS aerodynamics | **capital** |
| Scale probe, 200k blocks and up | 4.18M and up | capital | capital |
| **USS Tempest** (256 long) | 2.95M | VS aerodynamics | **capital** |
| USS Cosco | 21.7M | capital | capital |

The gap the value was chosen from: the largest hull the gameplay scenarios build below the class is the Endeavour
at 12,960 cells, and the smallest capital hull is the Tempest at 2.95 million, a factor of 228. Any value in that
gap leaves every shipped hull's behaviour identical, so the choice was made at the edges that exist: it must sit
under the Tempest with room (she is 47% above it), and it should leave the scale probe's 100k hull on Valkyrien
Skies' aerodynamics (it is 3.4% under). Two hulls change class: the Tempest, by intent, and the scale probe. The probe is a measuring tool, not a
gameplay hull, and it takes any size from 25 to 1,500 thousand blocks (`scenario scaleprobe`), so every size whose
bound falls between 2 and 4 million cells moves, which by interpolation between the 100k (1.93M) and 150k (3.22M)
rows and the 200k (4.18M) row is roughly 104,000 to 195,000 blocks; the inventory test lists nine sizes, not all
of them. Results taken at those sizes are now without aerodynamics, as its 200k and larger results already were.
ADR-0069's probe table is not re-taken.

**Hulls below the cutoff are unchanged** (D3): the Endeavour and every smaller hull keep the aerodynamics they fly
with, and their live runs still measure what they measured.

**Verification.** `CapitalHullBoundTest` (inclusive boundary on every axis order, empty and overflowing extents),
`VsCapitalAerodynamicsTest` (the boundary through the adapter, the Tempest, the Endeavour, the 100k and 150k probe
hulls, and that the adapter reads the shared constant), `CapitalHullInventoryTest` (every generated hull; only the
Tempest and probe hulls may change class; the largest hull below the class is at least ten times under the cutoff;
both capital hulls clear it by a quarter or more).

**The stated limit is unchanged here, and Amendment 2 bounds it.** A disabled controller still queues one event per
block change and removes events only while enabled. That holds for the Tempest as it did for the Cosco, and was
acceptable only while every capital hull was ephemeral. A persistent capital ship needed its own answer: Issue
#338, below.

## Amendment 2 (Issue #338): the disabled controller's queue is drained, a tick at a time, once the engine's own step cannot be taking it

Amendment 1 left one limit standing: a capital hull's disabled controller keeps a queue of block changes that nothing
empties, so a hull that is damaged and repaired grows it for as long as she is loaded. Every capital hull was
ephemeral, so that was acceptable. A persistent flagship is not ephemeral. This amendment bounds the limit, and
records what it cost to do so, including the one rule it breaks and the crash its first design had.

### What the pinned jar does

Read from the bytecode of Valkyrien Skies core `1.1.0+cf208d8b56`, the release ADR-0001 pins (the same read that
found `physTick` in D1):

- **The queue is filled unconditionally.** The engine's world adds one event (a position, a block state, a flag)
  to the controller's queue for every block set on a loaded ship, and for every solid block of a chunk the ship
  loads. Nothing asks whether the controller is enabled.
- **It is emptied in one place: `physTick`, after the check that drag is on.** The flag is read once, when the step
  begins. `disableDrag()` therefore leaves the queue growing for the life of the ship. Nothing in the engine, or in
  the pinned jars of Valkyrien Skies, calls `enableDrag()` again; a mod that did is D10's case.
- **Emptying and computing are one step, and D1's sentence is incomplete.** D1 says the controller "walks `HashMap`s
  of the ship's blocks and their exposed faces on every physics step". What `physTick` does is: apply each queued
  event to the controller's block and exposed-face maps, scanning the face sets as it goes, then compute drag and lift
  from those maps. With drag on and nothing queued, a step at rest in still air returns early; a step with the hull
  moving at 10 m/s is 7 to 8.5 ms over the Tempest's blocks (in-process harness, below). The cost that scales with
  block changes is the per-event application, which is why a queue that is emptied by re-enabling the controller is
  expensive and why this amendment empties it without enabling the controller.
- **A step that began with the controller on empties the queue with no further check, and no null test.** The loop
  is `while (!queue.isEmpty()) { event = queue.poll(); event.position ... }`. A second consumer that takes the last
  event between those two calls makes `poll()` return null, and the step throws a `NullPointerException`. The engine
  logs "VS PHYSICS THREAD CRASHED" and its physics pipeline ends: every ship in the level stops. That is the hazard
  of this whole amendment, and D8 is what holds it off.
- **The engine's step order.** One thread runs the physics steps one after another. Each step fires the physics
  callback of each level first (the event the adapter's `onPhysicsTick` listens to), then runs every ship's physics
  listeners, a ship's drag controller among them.
- **The controller cannot be swapped by Voidcraft, but the engine can give a ship a new one.** The world casts
  `getDragController()` to the controller's class, which is final, with no fallback on the path that adds events;
  `LoadedServerShip` has a getter for it and no setter, only the generic `setAttachment`. The engine builds a new
  controller, enabled and with an empty queue, whenever it makes a new ship object, which it does for a ship that
  left the loaded set and came back (D9).

### Options, against that

| Option | Verdict | Why |
|---|---|---|
| **Periodic re-enable** (`enableDrag()`, wait, `disableDrag()`), the one option that needs no implementation class | **Rejected, measured in process** | The drain is the expensive part, and the physics thread pays it. In an in-process harness around the real controller and the Tempest's 243,707 blocks (`verification/issue-338-drag-queue/`; a stub physics body, every block a full cube, one thread, two runs): re-enabling with the 74,416 events a hull disabled at 69% of its stream-in holds is **one physics step of 160 to 168 s**; a backlog of 1,000 events on the finished hull is a step of 3.9 to 4.4 s, 3,456 of 4.7 to 5.7 s and 10,000 of 8.4 to 11.7 s; and every step after it, with nothing queued and the ship at 10 m/s, is 7.0 to 8.5 ms on average and 28.7 to 31.4 ms at worst, three a tick. Those are an order-of-magnitude argument, not live figures; the direction is the engine's own (`docs/uss-tempest.md`: setup of 160.7 s with the aerodynamics on against 43 to 125 s off, and the physics thread at 24.2% of a core against 9.2 to 9.9%). A periodic re-enable would pay, every cycle, the cost D1 removed, and the invariant "a capital hull never pays the aerodynamic walk" would not hold. |
| **Replace the controller** | Rejected | It is a final class the world casts to, so the only replacement is another instance of that same class set as the ship's attachment: the same implementation coupling as draining, plus a mutation of a running ship's attachments. |
| **A patch of the pinned jar** (a mixin on the controller's add method, skipping it while drag is off) | Not taken | It stops the growth, but not the hull-sized flood queued before the controller is disabled; it names the same obfuscated members; and a mixin whose target moved fails the game's start (`required: true`), where a drain that cannot find its queue fails soft. |
| **An upstream change** (gate the add on the flag, or a supported way to empty the queue) | The right long-term fix; **not filed** | Neither is in 2.4.11, which ADR-0001 pins. It would let `VsDisabledDragQueue` go. |
| **Drain on the engine's physics thread**, from the adapter's own physics callback, which runs before any ship's `physTick` in the same step | Not taken | It is the only place the drain could never meet the engine's own step. But it puts the work on the one thread every ship's physics shares, and a throw there ends the pipeline for every ship (the hazard above, for any bug in our code); and it would still need the shape lookup's reflection on that thread. The server thread, where a failure is one ship's skipped drain and a log line, is the better place for code that cannot be proven against an obfuscated engine. |
| **Drain on the server thread, every tick** (the first design, in commit `fcf64c8`) | **Rejected: it crashes the physics thread** | Two independent reviewers of the first design found it, and a harness around the real controller reproduced it: with a step in flight, the server thread's drain takes the last event between `isEmpty()` and `poll()` in 33 of 200, 9 of 100 and 12 of 200 trials. A hull that streams in while the step that was running when the controller was disabled is still draining is the case where the window is open for longest. |
| **Drain on the server thread, once the engine's step cannot be taking the queue** | **Taken** | D8. |

### Decision

**D4. The VS adapter empties the disabled controller's queue each tick, per ship, within a bound.**
`VsCapitalDragState` (one per ship, in the adapter) turns the aerodynamics off, as D1 says, and from then on
`VsDisabledDragQueue` removes events from the controller's queue on the server thread during phase P0, in
`reconcileLifecycle`: up to 32,768 events and 2 ms a tick, per ship. The budget is per ship, not global: N capital
hulls flooding at once can spend N times 2 ms in one tick, and nothing here caps the sum. The measured scenarios hold
one capital hull; a fleet of them is not measured. Because P0 runs only on the ticks `/voidcraftdev timescale`
(ADR-0059) admits, a drain at 0.1 runs on one server tick in ten; the gate (D8) counts the engine's physics steps, which
that timescale does not slow, so it opens on schedule. The controller stays disabled, so no aerodynamic term is ever
computed, which is the invariant. Nothing in Voidcraft reads the queue, so no Voidcraft semantics move to Valkyrien
Skies; no flight, drag or damping is emulated; the capital threshold is unchanged. A hull below it keeps its
controller on and the engine empties its queue, as always.

**D5. The queue is found by shape, on the live controller, not by name.** The adapter's code names no Valkyrien
Skies implementation class and no obfuscated member. It takes the controller's one non-static
`ConcurrentLinkedQueue` field whose element is a plain class holding a `Vector3ic` and a `boolean` (the other queue,
of wind impulses, has a parameterized element, and a queue of plain elements that lack either is not taken for it). A
controller without exactly one such field, or one whose fields cannot be inspected, is reported unavailable with the
reason, in a `WARN`, and nothing is removed from anything: the failure is the behaviour before this amendment, not a
crash and not a guess. `attach` never throws: it catches `ReflectiveOperationException`, `RuntimeException` and
`LinkageError`, so a controller built differently by a later pin cannot take the lifecycle reconciliation, which also
runs every other ship's per-tick work, down with it.

**D6. This breaks one rule, deliberately and narrowly.** ADR-0001 and `module-rules.txt` prohibit Valkyrien Skies
implementation packages everywhere, adapters included ("not permission for gameplay or adapter source to call their
symbols"). Reading a private field of an implementation class by reflection is that, whether or not the class is
named. The exception is recorded here, with its containment, and the requester confirmed it for Issue #390 (ADR-0001
and ADR-0002 each carry a note that points here):
- the supported surface cannot do the job (the table), and the job is not cosmetic: it is a leak that grows with
  every block a persistent flagship loses and regains;
- it reads one field of one object and removes elements from a thread-safe queue. That nothing else reads the queue
  once the controller is off is true only of steps that begin after the switch-off; a step already running does,
  which is why the drain waits for it (D8). An earlier version of this record said the queue was shared "safely";
  it was not, and that is the crash above;
- it is inside `adapter-vs` and package-private (`VsDisabledDragQueue`, `VsCapitalDragState`), and no type crosses
  the Ship API;
- it fails soft and says so;
- `VsCapitalDragRealControllerTest` builds the pinned release's real controller and proves, in a build, that the
  queue the shape finds is the one the engine's own add method fills, that a disabled controller's `physTick` leaves
  the queue alone, and that a step in flight is not raced. That one test names the controller's class;
  `module-rules.txt` carries one `permit-test voidcraft-adapter-vs org.valkyrienskies.core.impl.shadow.Eh`. The
  longest prefix still permits only that class and nothing around it. The permit applies only to test source; a
  production class that names the controller fails both `checkArchitectureSources` and
  `checkArchitectureBytecode`. Issue #390 added regression tests for that scope after the requester confirmed
  the narrow reflection exception;
- `verifySelectedPins` holds the release the test was written against: a pin change reruns the test.

**D7. A pass is bounded by time as well as count.** A count alone would let one tick pay some tens of milliseconds
for a hull-sized flood, so a pass stops after 32,768 events or 2 ms, whichever comes first (the clock is read once in
256 removals, so a pass can overrun its slice by that many removals and by a collector pause inside it), and the next
tick resumes. An event cost 126 to 154 ns in the steady passes of the final runs and 172 to 180 ns in the one flood
they took (`docs/uss-tempest.md`); the first design's runs saw 130 to 385 ns, a spread I have no cause for. At that
cost 2 ms is 11,000 to 15,900 events, so the time is the tighter bound (the ceiling, below).

**D8. The drain waits for the engine's own step to have returned.** No drain runs until the adapter's physics
callback has fired four times since the controller was switched off, counted from a reading taken after
`disableDrag()` returned (`VsCapitalDragState.PHYSICS_FIRINGS_BEFORE_DRAIN`, `VsShipAdapter.onPhysicsTick` increments
the count first thing). The argument: steps run on one thread, and a step fires its callback before any ship's
`physTick`. Every firing of the step that was in flight when the flag was written is therefore already in the reading
(it fired before that step's `physTick` began, which is before the write the reading follows); a step whose
`physTick` began after the write reads the flag, finds it off and does not drain. So one firing after the reading
belongs to a later step, which started after the in-flight `physTick` returned, and the in-flight step is done. That
holds for any number of physics levels, and the other three are margin (VS runs three physics steps to a game tick, so four firings are about 67 ms). The flag is
`volatile`, so the physics thread reads the write on its next step. What the gate does not do is drain the flood
the in-flight step leaves: that step empties the queue itself (it did for all of the Cosco's, below) and the drain
meets a queue that is already empty. The gate closes again, with the same count, whenever a ship's controller is
replaced.
  - **Why a count of firings and not a wait of some milliseconds:** a stalled physics thread would let a timer expire
    while the step was still inside its loop. The count moves only when the engine has actually started a later
    step.
  - **If the callback stops firing** (a level with no physics, an engine that stops stepping), the gate stays shut
    and the queue is not drained; a warning is logged after 1,200 gated ticks. That is the behaviour before this
    amendment, not a crash.
  - **Held by tests:** `VsCapitalDragStateTest.anEngineStepInFlightIsNeverRaced` (a double that stops between
    `isEmpty()` and `poll()`) and `VsCapitalDragRealControllerTest.aStepInFlightWhenTheControllerIsDisabledIsNeverRaced`
    (the pinned controller on a physics thread, 40 trials); the mutations that bypass or shorten the gate fail them
    (Verification).

**D9. The controller is looked up every tick and compared with the one that was switched off.** The engine gives a
ship a new controller, enabled, with an empty queue, when it makes a new ship object. For a capital hull that is a
dimension change or a return from the unloaded set. Without the comparison the new controller would keep its
aerodynamics, build the maps and cost a physics thread what D1 removed, and its queue would be drained by nobody.
When the controller is not the one switched off, it is switched off again, its queue is attached, and its gate is shut
again, with a `WARN` that names the cause. The lookup is one call a tick per capital ship.

**D10. A controller that is turned back on after a drain has stale maps.** The drain removes events without applying
them to the controller's block and exposed-face maps, so the maps stop describing the hull from the moment the
controller is disabled. Nothing in the adapter, or in the pinned Valkyrien Skies jars, re-enables a controller. A mod
that calls `enableDrag()` on a capital ship would get a controller whose maps are the ones it built before the
switch-off, drawing drag from blocks that are no longer the ship's, with nothing queued to correct them; I did not
check the addon mods that ship with the game. This is the price of D4, and it is why the invariant in D1
(a capital hull is drag-free) is the thing to hold, not the controller's state.

**D11. `-Dvoidcraft.capitalDragQueue=off` leaves the queue alone**, which is the behaviour before this amendment. It
is for measuring one build with and without the drain; a server has no reason to set it. `off` and `false` switch it
off, `on`, `true` and an empty value leave it on, case and surrounding space are ignored, and any other value is
logged as a warning and leaves it on, because a typo should not silently turn a safety off.

### The ceiling

The queue holds at most the events added since the last pass plus whatever one pass could not remove. A pass removes
32,768 events or 2 ms, whichever comes first. At the 126 to 180 ns an event the live runs measured, 2 ms is 11,000 to
15,900 events (the 32,768 would bind only below 61 ns), so the time is the tighter bound: three to four times a soak
cycle's 3,456 changes. A burst larger than that is taken over several ticks, and the queue grows only if block
changes outrun the drain tick after tick, and then by the difference. By this argument it does not grow with the age
of the ship or the number of cycles. The argument was checked over 829,440 block changes in about eleven minutes (the
most any pass removed in the soak was 1,728 events, and the queue was empty at every sample); it was not checked over
days. A pass can overrun its slice by the 256 removals between two clock reads and by a collector pause inside it,
and the budget is per ship (D4).

### Measured

Re-measured after the review, on the final adapter code. `scripts/capital-hull-server-compare.sh` with
`CAPITAL_SOAK_CYCLES` on a dedicated server (a 4-CPU, 15 GB VM that other work shared, JDK 17, JFR on, every run under
the shared lock): after the ship idles, the console places and breaks a 12-cell cube of hull plating in the empty
corner of her voxel bound, 1,728 block changes each way, with the drain on and with it off
(`-Dvoidcraft.capitalDragQueue=off`). The raw outputs of every run are in
`verification/issue-338-drag-queue/evidence/soak/`; `docs/uss-tempest.md` ("The disabled controller's queue") has the
tables, the method, the load each run saw, and the limits.

| | Drain off | Drain on |
|---|---|---|
| **Tempest**, 829,440 block changes, `-Xmx4G`, two runs each: events queued at the end | 893,368 and 846,946 (61.3 and 58.2 MB) | 0 and 0, at every one of seven samples |
| Events added per block changed | 1.000, in every 40-cycle segment | |
| Young-collection time over the soak (jstat `YGCT`, first to last read) | 1.595 s and 1.630 s | 0.305 s and 0.305 s |
| Physics thread: CPU over the soak | 12.9 and 12.7 % | 12.4 and 12.4 % |
| Server tick in the 40-cycle windows, p50 / p95 | 14.0–22.6 / 25.6–48.6 ms and 15.4–16.2 / 26.9–29.3 ms | 12.7–14.6 / 23.2–29.7 ms and 14.0–14.3 / 25.4–27.0 ms |
| **Cosco**, 276,480 block changes, `-Xmx6G`, one run each: events queued at the end | 276,480 (19.0 MB) | 0 |

- **What the leak is:** one queued event per block changed, exactly: the undrained queue held the events of the
  829,440 changes plus what the build left (63,928 and 17,506). The histogram counts the event object itself at 24
  bytes; its queue node and its position are 24 bytes each by object layout, which is the 72 bytes an event I use for
  the sizes above (not measured separately). It is also young-collection time: 5.2 to 5.3 times as much over the
  soak, and I did not profile the collector to say why. It is not a heap claim I can make from the live set: the
  live set after a full collection moved 499 → 541 and 505 → 542 MB undrained against 492 → 516 and 483 → 471 MB
  drained, inside the run-to-run noise on a 450 to 550 MB live set. It is not server-tick time or physics-thread CPU
  either: the idle windows, which come before the soak and are the same in both arms, ran p50 15.0 to 17.7 ms
  between runs, as wide as any difference in the soak windows, so I claim no tick effect in either direction.
- **What the drain costs:** passes of 1,728 events at 217 to 266 µs (126 to 154 ns an event), 48 to 60 a minute,
  about 13 ms of server-thread time a minute (0.02 %), the longest steady pass 0.85 ms. The one flood the final code
  was seen taking live (a Tempest run that left 47,707 events after her build): six passes, four stopped by the 2 ms
  slice, the most in one tick 11,776 events, the longest pass 2.03 ms (180 ns an event on average).
- **What the first expectation got wrong.** This record said a hull disabled as it streams in holds about the whole
  hull once. After her build the queue held none (Cosco, both arms; the Tempest's five drained runs) or 17,506 to
  63,928 events (the two undrained Tempest runs that were not stalled, below). The step that was running when the
  controller was disabled takes what it finds.

### The step already running when the controller is switched off (a finding, not caused by this amendment)

`physTick` reads the drag flag once, so a step that began with the controller enabled keeps applying queued events
after the adapter has switched it off, until it sees an empty queue. While the hull is still streaming in, the
queue is refilled as fast as the step empties it, and in 8 of 11 runs of this branch the step went on until the stream
ended (and in 2 of 3 runs of `b4de350`, the code this branch is based on, with no part of this change: the Tempest
for 162.6 s once and 2.0 s once, the Cosco for 52.4 s; `evidence/soak/base-*`):

| | Runs | The physics thread stayed inside the controller's `physTick` | "Too many game frames" | Setup (command to the ship being the player's) |
|---|---|---|---|---|
| The step went on after the disable | 8 (Tempest: 4 drained, 1 undrained with no soak, 1 smoke; Cosco: 1 each way) | 53.7 to 121.2 s after the disable (Cosco 53.8 and 118.3) | 0 to 84 | 76.5 to 233.2 s |
| The step ended within two seconds of it | 3 (Tempest: 2 undrained, 1 drained) | 0.2, 0.6 and 1.6 s | 0 | 46.3 to 47.3 s |

Both arms did this, by construction (the gate means the adapter touches nothing during it), and the control run with
no soak and the drain off did it for 121 s. It is the part of D1's invariant that does not hold: "a capital hull
never pays the aerodynamic walk" is true from the moment the step in flight returns, not from the moment the
controller is switched off. The Tempest's setup times line up with it (46 to 47 s in the three runs where it did not
go on, 76 to 175 s in the six where it did, which is the spread `docs/uss-tempest.md`'s 43 to 125 s also shows), and
both Cosco runs had it. This amendment does not shorten it and does not claim to; the drain cannot run during it (D8).
The fix is to switch the controller off before the hull streams in, which needs the builder to say a ship is
capital before she exists, and that is a Ship API change; I propose it as a follow-up and have not made it. The first
version of this record reported the opposite, that its drain removed the stall (53.0 s against 8.9 s on the Cosco); a
drain that raced the engine's own step could shorten it, and could also end the physics pipeline, which is why
that measurement does not stand.

### What this does not do

- **The maps the controller built while it was on stay.** A hull that streams in is under the capital size at
  first, so its controller is on, and builds its block and face maps, until the bound reaches the cutoff. Those
  maps stay in the heap, as large as the part of the hull that had streamed in. They are bounded by the hull, they
  do not grow afterwards, and clearing them from the server thread while a physics step may be inside them is not
  safe, so they are left alone. They are the `Vector3i` the soak's table counts beyond the queue's (53,934 to
  163,876 at the end of a run, 900,496 and 946,894 with the queue's own). After the drain they are also stale (D10).
- **It does not shorten the step in flight** (above), and cannot while the drain waits for it (D8).
- **The wind-impulse queue** (`applyWindImpulse`) has the same shape and is not drained; only a weather mod adds to it.
- **The budget is per ship** (D4). A fleet of capital hulls each taking a flood at once is not measured.
- **Persistence of ships** is #269's. This bounds a persistent capital hull's memory while she is loaded; it does
  not make her persistent. Nothing here ran for days: the bound is an argument, checked over 829,440 block changes
  in one eleven-minute run.
- **It is not a fix in Valkyrien Skies.** The queue would not exist if the engine did not fill it for a controller
  that is off. When the pin moves, the first question is whether it still does.
- **Addon mods are unchecked** for anything that calls `enableDrag()` on a capital ship (D10).

### Review of this amendment

Two same-family reviewers with different briefs read the first version of this amendment (commit `fcf64c8`) and
found, between them, what its author had not: the threading race below, mutations the tests let survive, and
figures and wording the evidence did not support. Their findings, and what was done, are in the pull request
([#343](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/343)); the ones that changed this record are:

- **A drain on the server thread could race the engine's own step and end the physics pipeline** (the blocker): D8
  and the options table. The first version's claim that the queue was shared "safely" was wrong, and the
  measurement it was built on (the server thread's drain taking the Cosco's early flood) did not survive the fix.
- The controller was only ever checked once (D9); the shape lookup could throw into the lifecycle (D5); the
  `permit` line was described as a test's exception and was module-wide (D6; Issue #390 narrowed it to `permit-test`); the switch accepted only `off` (D11).
- Several mutations of the drain survived the first tests (the slice, the budget, the property, the wiring); each now
  has a test that fails without the code (Verification).
- The first measurements were rewritten from new runs rather than amended: `docs/uss-tempest.md` says which of the
  first figures it no longer stands behind.

This is a same-family review. AGENTS.md's review bar is met when the reviewers found issues and those were fixed
and re-verified by execution: they did, and the re-runs are in Verification below. ADR-0002 D8's text still asks for
a cross-model review, which was not made. The requester confirmed the D6 exception while landing Issue #390, and
the architecture rule was tightened to test source only.

### Verification

- `VsDisabledDragQueueTest` (13 tests): the queue is found by shape, and neither the wind queue nor a static one is
  taken for it, nor a queue whose element has a position but no flag, nor one whose position and flag are statics; a
  pass removes at most its budget and its time slice, oldest first, and says when more may remain; an ambiguous or
  queueless controller, or one whose types cannot be loaded, is reported unavailable with its reason, untouched, and
  nothing throws; a producer on another thread loses nothing.
- `VsCapitalDragStateTest` (18): below the capital size nothing is done and the controller is never asked for; at it
  the three switches are thrown once; the gate holds the drain back until the physics callback has fired four times
  after the switch-off, counted from a reading taken after it, and a double that stops between `isEmpty()` and
  `poll()` is never raced; a replaced controller is switched off again with its gate shut; with the drain off the
  queue is left to grow; an unfindable queue still leaves the aerodynamics off; repeated damage and repair keep the
  queue at one tick's changes; a second flood is announced again; the production slice (2 ms) and budget (32,768),
  `forShip`'s reading of the property, and a typo that must not mean `off`, are held by name.
- `VsShipAdapterCapitalDragWiringTest` (3): the adapter's own `disableCapitalAerodynamics` switches a capital hull off
  through its record and drains once the gate opens, leaves a small hull alone, and switches a replaced controller
  off again.
- `VsCapitalDragRealControllerTest` (7), against the pinned controller itself: the shape finds the queue the
  engine's add method fills; a disabled controller's `physTick` leaves its queue alone and an enabled one's empties it
  (the premise of the whole amendment, through stubs for the physics body and level); a disabled controller leaves its
  queue to grow; 200 cycles of 2,000 blocks broken and 2,000 placed leave the queue empty at the end of every tick,
  **and the same sequence with the drain off ends with 800,000 entries, so the test is a test of the drain**; a
  250,000-event flood is taken in eight passes; a physics step already running when the controller is disabled is never
  raced (40 trials, a second thread running the real `physTick`).
- **Mutations.** Thirty-three mutations of the drain, the gate, the property, the shape detector and the adapter's
  wiring, each run against the package's tests: 31 are killed by them, and the two that need a running server (the
  adapter never counts a physics firing; its lifecycle never reconciles) are killed by the soak script's own checks,
  run live. The gate bypassed, shortened, read before the flag is written, or left open for a replaced controller
  each fails a named test. One more mutation was an unreachable check, which was removed. Every mutation, and the
  tests that failed for it, is in `verification/issue-338-drag-queue/evidence/mutations.txt`.
- **The race.** `verification/issue-338-drag-queue/drain-race.sh` runs the pinned controller's real `physTick` on a
  second thread against the first design's drain and against `VsCapitalDragState`: the first design threw in 33 of
  200, 9 of 100 and 12 of 200 trials, the gated drain in 0 of 200, 0 of 100 and 0 of 200
  (`evidence/drain-race.txt`).
- The soak and the in-process drain cost, above and in `docs/uss-tempest.md`.

## Amendment 3 (PR #805): compact capital workloads and protection before first physics publication

The repair-drone acceptance run exposed a gap in the bound-only proxy. In CI967 at
`60e19d1499bad7a2d1b2eaf1d8d828b004fc4388`, the current Bastion completed the Overworld repair cycle:
all six drones deployed, all twelve jobs settled, and all six physically returned. After the same carrier moved
to `voidcraft:space`, the engine's new drag controller began rebuilding its surfaces. At the watchdog report,
the physics thread was in the pinned controller's face-set iteration and the server was throttled by
`FQ.postTickGame`'s game-frame backlog. All six drone bays were still making real, conserved pressure-transfer
progress; no drone had become adrift or run out of charge in that phase. The complete vacuum repair cycle was
not verified by that failed run.

The original inventory had retained `ScenarioHulls.bastion()`, a 1,598-block fixture. The production
`BastionHull.blueprint()` has 203,379 occupied blocks inside an 80×40×190 bound: 608,000 cells, well below the
2,000,000-cell guard. (It had 203,415 until PR #1065 moved twenty batteries onto protected feeds and rerouted
their conduits; the counts below are the current hull's.) The guard never ran for it. This was the wrong proxy for the cost Amendment 2 had already
identified: processing queued block changes against the exposed-face sets. Moreover, disabling a replacement
controller at the next P0 cannot stop a reconstruction step that has already entered its loop.

### Decision and boundaries

1. **Retain the bound fallback and add a known workload criterion.** `CapitalHullBound.WORKLOAD_BLOCKS` is
   150,000 occupied blocks; either that workload or the existing 2,000,000 bounding cells qualifies. This is
   the same performance rule for every hull, independent of its name, scenario, dimension or gameplay class.
   The actual generator inventory pins the resulting classifications:

   | Hull | Occupied blocks | Bounding cells | Result |
   |---|---:|---:|---|
   | Endeavour | 2,388 | 12,960 | Unchanged, aerodynamics retained |
   | USS Strake | 10,729 | 57,400 | Unchanged, aerodynamics retained |
   | Scale probe 25k | 43,842 | 717,794 | Unchanged, aerodynamics retained |
   | Scale probe 50k | 57,410 | 996,800 | Unchanged, aerodynamics retained |
   | Scale probe 100k | 103,688 | 1,931,770 | Unchanged, aerodynamics retained |
   | Scale probe 150k | 157,369 | 3,219,750 | Already guarded by its bound |
   | Production USS Bastion | 203,379 | 608,000 | Newly guarded by workload |

   The production Bastion is the only generated hull that changes relative to the previous 2M-bound rule.
   The smaller probes remain useful measurements of the enabled controller.

2. **Announce an already materialized construction workload before streaming.** The engine-neutral
   `ShipBlockPort.prepareConstruction(handle, occupiedBlocks)` is an advisory for backend preparation.
   It writes no block, performs no admission, and grants no mutation permission. `ScenarioBuild.streamedShip`
   supplies its full `HullSource.blockCount()` before committing the first section. Refusal retries retain
   the same materialized source and origin, with no section committed until acceptance. Repeated advisories
   are not summed: a workload is a whole hull, not a count of repeated reads or writes.

3. **Protect new/replacement controllers at the supported load boundary.** In the pinned VS core, the
   synchronous public `ShipLoadEvent` fires after creation and insertion of the new loaded ship, after its
   initial changes have been queued, but before its first physics frame is published. The adapter checks
   both the server thread and exact object identity in this server's loaded collection, then calls
   `VsCapitalDragState.protect`. It never drains in that callback. The normal P0 reconciliation retains
   Amendment 2's four-physics-firing gate, event budget, time slice, and replacement-controller gate reset.
   The world-owned load and tick-end subscriptions are unregistered with the physics listener on server
   shutdown, so an integrated server that closes leaves no captured adapter behind.

4. **Retain known qualification across restart.** A supported plain-data attachment, `VsCapitalHull`, is
   registered before world loading under the stable key `voidcraft:capital_hull` with the supported Jackson
   serializer strategy. Its schema 1 JSON object contains only `schema` and `knownBlocks`; a bounded reader
   also accepts the former 12-byte schema/workload record transported as 16-character base64 JSON text.
   It has no physics callback and no world, chunk or
   controller reference. Its presence records prior qualification; zero workload records a qualification
   from the bound without inventing an occupied count. The new loaded controller reads that marker before
   first publication, even if its current bound or chunks are unavailable. The serializer refuses truncated,
   negative and unsupported-version payloads; it does not reinterpret them as a small hull. The format does
   not depend on obfuscated Java class/member names.

5. **Support existing saves with bounded resident evidence.** An unmarked hull uses the same resident-section
   counting primitive as `occupiedBlockCountOf`, capped at 512 sections, with clipped edge sections. The
   exact Ship API query still refuses incomplete residency. The capital qualifier may use a sufficient
   nonair lower bound: missing chunks cannot erase 150,000 blocks that have already been observed. An
   incomplete result below the cutoff remains unknown and retryable. A complete small-hull result is cached
   until structure or bounds change; an incomplete result is retried when resident chunk identities change,
   including the public tick-end boundary before a later frame is published. Unchanged missing chunks do
   not cause a whole-hull count every tick. Observation references are released on unload and immediately
   upon permanent qualification, without dropping the workload or capital latch.

No aerodynamic flag is temporarily disabled and later restored. No queue consumer is added before the safe
gate, no threshold in the acceptance witness is relaxed, and no new private-engine architecture exception is
introduced.

### Verification and stated limit

`CapitalHullInventoryTest` now includes the real production Bastion and separately names the old fixture;
the published bound-only policy fails the production Bastion regression, and the amended inventory passes.
`VsOccupiedBlockCountTest` uses the production generator's 174 occupied section counts (203,379 blocks) for
complete legacy-load and partial-residency lower-bound/retry cases. It also checks the 512-section ceiling,
unknown-vs-complete semantics and cache invalidation. `VsCapitalHullTest` checks the supported JSON format,
legacy marker decoding and actual mapper roundtrips through JSON bytes, restart
without bounds/chunks, bound-only qualification without a fabricated count, and observation release without
loss of qualification. `ScenarioConstructionPreparationTest` drives the real streamed scenario steps through
repeated refusal and acceptance: one materialized Bastion, one origin, the same 203,379-block advisory, and no
section commit until acceptance.

`VsCapitalDragRealControllerTest` queues 203,379 events on the actual pinned controller. Protection before its
first step makes that step leave the queue untouched, the protect-only callback itself never drains even
after the gate would have opened, and ordinary reconciliation then takes exactly its bounded pass. A new
controller repeats the test with a fresh four-firing gate. The existing in-flight race tests remain in place.

**Partial legacy loads still have a timing limit.** A previously unmarked hull may first appear with fewer
than 150,000 resident blocks. Later chunk ingestion queues changes directly to an already-published enabled
controller; its physics thread can start consuming them before the later tick-end qualification. A later
disable cannot undo that already-entered step. The bounded retry does not claim to close this concurrent
window. Complete legacy Bastion loads, prepared construction, marked restarts, and latched dimension
replacements are protected before the new controller's first frame. This amendment does not add a speculative
pre-enqueue mixin or a temporary disable/re-enable path for unknown small hulls. Real-server vacuum-cycle
acceptance remains required after publication; in-process controller checks alone do not claim it.
