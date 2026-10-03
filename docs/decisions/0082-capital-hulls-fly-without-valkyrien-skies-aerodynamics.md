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
  ship's blocks and their exposed faces on every physics step, three a game tick.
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
  per block changed, for as long as the ship lives (measured in Amendment 2: exactly one, 72 bytes each), and
  holds besides whatever part of the hull streamed in after the controller was disabled and was not already
  taken by a physics step in flight. This record first expected that to be the whole hull once ("the Cosco's
  1.18 million events, tens of megabytes"); the runs in Amendment 2 found none of it on the Cosco and 7,000 to
  21,000 events on the Tempest, and found where it went instead. The limit was acceptable only because every
  capital hull was deleted with the scenario that built her. Amendment 2 empties the queue a tick at a time, so
  a hull that lives for days no longer grows it.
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

The USS Tempest (Issue #337, `docs/uss-tempest.md`) is the Cosco's sister at 242,485 blocks, with a voxel bound of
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

## Amendment 2 (Issue #338): the disabled controller's queue is drained, a tick at a time

Amendment 1 left one limit standing: a capital hull's disabled controller keeps a queue of block changes that nothing
empties, so a hull that lives for days and is damaged and repaired grows it without bound. Every capital hull was
ephemeral, so that was acceptable. A persistent flagship is not ephemeral. This amendment removes the limit, and
records what it cost to do so, including the one rule it breaks.

### What the pinned jar does

Read from the bytecode of Valkyrien Skies core `1.1.0+cf208d8b56`, the release ADR-0001 pins (the same read that
found `physTick` in D1):

- **The queue is filled unconditionally.** The engine's world adds one event (a position, a block state, a flag)
  to the controller's queue for every block set on a loaded ship, and for every solid block of a chunk the ship
  loads. Nothing asks whether the controller is enabled.
- **It is emptied in one place: `physTick`, after the check that drag is on.** `disableDrag()` therefore leaves the
  queue growing for the life of the ship. Nothing in the engine calls `enableDrag()` again.
- **Emptying and computing are one step.** The drain applies each event to the controller's block and exposed-face
  maps, scanning the face sets as it goes, and the same `physTick` then computes drag and lift from those maps.
- **The controller cannot be swapped.** The world casts `getDragController()` to the controller's class, which is
  final, with no fallback on the path that adds events; `LoadedServerShip` has a getter for it and no setter,
  only the generic `setAttachment`.

### Options, against that

| Option | Verdict | Why |
|---|---|---|
| **Periodic re-enable** (`enableDrag()`, wait, `disableDrag()`), the one option that needs no implementation class | **Rejected, measured in process** | The drain is the expensive part, and the physics thread pays it. In an in-process harness around the real controller and the Tempest's 243,707 blocks (`verification/issue-338-drag-queue/`; a stub physics body, every block a full cube, one thread, two runs): re-enabling with the 74,416 events a hull disabled at 69% of its stream-in holds is **one physics step of 160 to 168 s**; a backlog of 1,000 events on the finished hull is a step of 3.9 to 4.4 s, 3,456 of 4.7 to 5.7 s and 10,000 of 8.4 to 11.7 s; and every step after it, with nothing queued and the ship at 10 m/s, is 7.0 to 8.5 ms on average and 28.7 to 31.4 ms at worst, three a tick. Those are an order-of-magnitude argument, not live figures; the direction is the engine's own (`docs/uss-tempest.md`: setup of 160.7 s with the aerodynamics on against 43 to 125 s off, and the physics thread at 24.2% of a core against 9.2 to 9.9%). A periodic re-enable would pay, every cycle, the cost D1 removed, and the invariant "a capital hull never pays the aerodynamic walk" would not hold. |
| **Replace the controller** | Rejected | It is a final class the world casts to, so the only replacement is another instance of that same class set as the ship's attachment: the same implementation coupling as draining, plus a mutation of a running ship's attachments. |
| **A patch of the pinned jar** (a mixin on the controller's add method, skipping it while drag is off) | Not taken | It stops the growth, but not the hull-sized flood queued before the controller is disabled; it names the same obfuscated members; and a mixin whose target moved fails the game's start (`required: true`), where a drain that cannot find its queue fails soft. |
| **An upstream change** (gate the add on the flag, or a supported way to empty the queue) | The right long-term fix; **not filed** | Neither is in 2.4.11, which ADR-0001 pins. It would let `VsDisabledDragQueue` go. |
| **Drain the queue the controller keeps, leaving it disabled** | **Taken** | Below. |

### Decision

**D4. The VS adapter empties the disabled controller's queue each tick.** `VsCapitalDragState` (one per ship, in
the adapter) turns the aerodynamics off once, as D1 says, and from then on `VsDisabledDragQueue` removes events
from the controller's queue on the server thread during phase P0: up to 32,768 events and 2 ms a tick. The
controller stays disabled, so no aerodynamic term is ever computed, which is the invariant. Nothing in Voidcraft
reads the queue, so no Voidcraft semantics move to Valkyrien Skies; no flight, drag or damping is emulated; the
capital threshold is unchanged. A hull below it keeps its controller on and the engine empties its queue, as
always.

**D5. The queue is found by shape, on the live controller, not by name.** The adapter's code names no Valkyrien
Skies implementation class and no obfuscated member. It takes the controller's one non-static
`ConcurrentLinkedQueue` field whose element is a plain class (the other, of wind impulses, has a parameterized
element). A controller without exactly one such field is reported unavailable, with the reason, in a `WARN`, and
nothing is removed from anything: the failure is the behaviour before this amendment, not a crash and not a guess.

**D6. This breaks one rule, deliberately and narrowly.** ADR-0001 and `module-rules.txt` prohibit Valkyrien Skies
implementation packages everywhere, adapters included ("not permission for gameplay or adapter source to call their
symbols"). Reading a private field of an implementation class by reflection is that, whether or not the class is
named. The exception is recorded here, with its containment:
- the supported surface cannot do the job (the table), and the job is not cosmetic: it is a leak that grows with
  every block a persistent flagship loses and regains;
- it reads one field of one object and removes elements from a thread-safe queue that nothing reads once the
  controller is off (a physics step that was already running when it was switched off still does, and shares the
  queue safely);
- it is inside `adapter-vs` and package-private (`VsDisabledDragQueue`, `VsCapitalDragState`), and no type crosses
  the Ship API;
- it fails soft and says so;
- `VsCapitalDragRealControllerTest` builds the pinned release's real controller and proves, in a build, that the
  queue the shape finds is the one the engine's own add method fills. That one test names the controller's class;
  `module-rules.txt` permits that class for `voidcraft-adapter-vs` and nothing else (the longest prefix wins), and
  the source gate fails without the line (checked: `VS_IMPLEMENTATION_PACKAGE`, `STRING_LITERAL`);
- `verifySelectedPins` holds the release the test was written against: a pin change reruns the test.

**D7. A pass is bounded by time as well as count.** The first live run (the Tempest) removed 75,541 events in five
passes, 29 ms in all, the longest pass 10.8 ms: 385 ns an event, because the queue's nodes are old and scattered,
against 130 to 170 ns when they are fresh. A count alone would have let one tick pay several milliseconds to some
tens for a hull-sized flood, so a pass also stops after 2 ms (the clock is read once in 256 removals) and the next
tick resumes.

`-Dvoidcraft.capitalDragQueue=off` leaves the queue alone, which is the behaviour before this amendment. It is
for measuring one build with and without the drain; a server has no reason to set it.

### The ceiling

The queue holds at most the events added since the last pass plus whatever one pass could not remove. A pass
removes 32,768 events or 2 ms, whichever comes first. With fresh events (130 to 170 ns each) the time is the
tighter bound, 12,000 to 15,000 events, which is four times a soak cycle's 3,456 changes and most of the 16,384 a
tick the streamed scenario build can make; with old ones (385 ns each and up) it is about 5,000. A burst larger
than that is taken over several ticks (the Cosco's 855,693-event flood took 52 passes), and the queue grows only
if block changes outrun the drain tick after tick, and then by the difference. It does not grow with the age of
the ship or the number of cycles.

### Measured

`scripts/capital-hull-server-compare.sh` with `CAPITAL_SOAK_CYCLES` on a dedicated server (4 CPUs, 15 GB, JDK 17,
JFR on): after the ship idles, the console places and breaks a 12-cell cube of hull plating in the empty corner of her
voxel bound, 1,728 block changes each way, with the drain on and with it off (`-Dvoidcraft.capitalDragQueue=off`).
`docs/uss-tempest.md` ("The disabled controller's queue") has the tables, the method and the limits.

| | Drain off | Drain on |
|---|---|---|
| **Tempest**, 829,440 block changes, `-Xmx4G`, two runs each: events queued at the end | 850,701 and 836,843 (58.4 and 57.5 MB) | 0 and 0, at every one of seven samples |
| Events added per block changed | 1.000, in every 40-cycle segment | |
| Live set after a full collection, first to last sample | 489 to 560 MB and 488 to 537 MB | 483 to 497 MB and 476 to 478 MB |
| Young-collection time over the soak | 1.84 s and 1.83 s | 0.29 s and 0.35 s |
| Physics thread: CPU over the soak; samples inside the drag controller's `physTick` | 13.4 and 12.6 %; 758 and 685 | 13.2 and 12.6 %; 726 and 631 (another ship's controller: the sandbox drone's) |
| Server tick in the 40-cycle windows, p50 / p95 / p99 | 13.5–23.0 / 24.6–49.4 / 34.8–73.3 ms | 13.3–16.7 / 24.4–39.5 / 32.0–63.3 ms |
| **Cosco**, 276,480 block changes, `-Xmx6G`, one run each: events queued at the end | 276,480 (19.0 MB) | 0 |
| Cosco: the physics thread inside `physTick`, from 30 s before the controller was disabled to the end of the idle window | 53.0 s; one "Too many game frames" | 8.9 s; none |

- **What the leak is:** one queued event per block changed, exactly, 72 bytes each. It is the heap difference
  (57 and 47 MB of live set against a 58 MB queue) and five to six times the young-collection time. It is not
  physics-thread time on the Tempest, and not server-tick time at all within the run-to-run spread (idle p50
  swung 14.6 to 17.5 ms between runs); I claim no tick effect either way.
- **What the first expectation got wrong.** This record said a hull disabled as it streams in holds about the
  whole hull once. After the build the queue held 21,261 and 7,403 events on the Tempest and **none** on the
  Cosco. A physics step that had already begun when the controller was disabled has no further check of the drag
  flag, and drains until the queue is empty; on the Cosco it kept the physics thread inside it, in every sample the
  thread gave, for about 80 s (5,114 samples, 51 s of running Java; the table's 53 s adds the drone's; one "Too many
  game frames"), took the whole flood as the stream filled it, and ended when the queue was empty, which it stayed. With the drain on, the server thread's drain takes that flood (855,693 events in the
  first minute, 52 passes of 2.1 ms on average) and the physics thread spends 8.9 s in the controller over that
  window against 53 s. So on the Cosco the drain also takes most of the stall at the disable out of the physics
  thread. One pair of runs; I would quote the direction, not the ratio. On the Tempest the four runs spent 5.9 to
  8.9 s there with or without the drain (her in-flight step presumably ended while her stream still had events to
  come, which would be why 7,403 and 21,261 events were left; I did not look at when).
- **What the drain costs:** passes of 1,728 events at 0.22 to 0.29 ms (130 to 170 ns an event), about 58 a minute,
  0.02 to 0.03 % of the server thread; the flood after the disable at up to 32,768 events or 2 ms a tick, the
  longest pass 6.8 ms.

### What this does not do

- **The maps the controller built while it was on stay.** A hull that streams in is under the capital size at
  first, so its controller is on, and builds its block and face maps, until the bound reaches the cutoff. Those
  maps stay in the heap, as large as the part of the hull that had streamed in. They are bounded by the hull, they
  do not grow afterwards, and clearing them from the server thread while a physics step may be inside them is not
  safe, so they are left alone. They are the `Vector3i` the soak's table counts beyond the queue's.
- **The wind-impulse queue** (`applyWindImpulse`) has the same shape and is not drained; only a weather mod adds to it.
- **Persistence of ships** is #269's. This bounds a persistent capital hull's memory while she is loaded; it does
  not make her persistent.
- **It is not a fix in Valkyrien Skies.** The queue would not exist if the engine did not fill it for a controller
  that is off. When the pin moves, the first question is whether it still does.

### Verification

- `VsDisabledDragQueueTest` (8 tests): the queue is found by shape, and not the wind queue or a static one; a pass
  removes at most its budget and its time slice, oldest first; an ambiguous or queueless controller is reported
  unavailable with its reason and left untouched; a producer on another thread loses nothing.
- `VsCapitalDragStateTest` (6): below the capital size nothing is done and the controller is never asked for; at it
  the three switches are thrown once and every later tick only drains; the pass that disables also drains; with the
  drain off the queue is left to grow; an unfindable queue still leaves the aerodynamics off; repeated damage and
  repair keep the queue at one tick's changes.
- `VsCapitalDragRealControllerTest` (5), against the pinned controller itself: the shape finds the queue the
  engine's add method fills; a disabled controller leaves its queue to grow; 200 cycles of 2,000 blocks broken and
  2,000 placed leave the queue empty at the end of every tick, **and the same sequence with the drain off ends with
  800,000 entries, so the test is a test of the drain**; a 250,000-event flood is taken in eight passes.
- The soak and the in-process drain cost, above and in `docs/uss-tempest.md`.
