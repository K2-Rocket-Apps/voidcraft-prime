# ADR-0082: Capital hulls fly without Valkyrien Skies' aerodynamics

- **Status:** **Accepted**
- **Decision date:** 2026-09-29
- **Owning issue:** #279 (the USS Cosco), under #269
- **Verification:**
  - `VsCapitalAerodynamicsTest` (5 tests): the capital bound, the exact threshold, empty and
    overflowing bounds, and exactly the three switches thrown.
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
  = 4,000,000 cells (about 160³), it calls `disableDrag()`, `disableLift()` and `disableRotDrag()` on
  that ship's drag controller. It does this once, and logs it.
- A hull that streams in is caught as its bound grows.
- The check reads a bound Valkyrien Skies already keeps. It never counts blocks.

**D2. It stays in the adapter.** This concerns how Valkyrien Skies simulates a body, not a Voidcraft
system. No port, domain type or gameplay code learns of it, and the architecture rule (VS behind the
Ship API) holds.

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
- **Stated limit: the event queue.** A disabled controller still queues an event for every block
  change on its ship, and it drains that queue only while enabled. The queue therefore holds about
  the whole hull once for a hull disabled as it streams in: the Cosco's 1.18 million events, tens of
  megabytes. After that it gains one event per block changed. The ship, and its queue, are deleted
  with the scenario that built her.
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
