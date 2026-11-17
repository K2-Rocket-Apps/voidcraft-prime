# ADR-0164: The hull surface index — sectioned air pockets for contact sampling on every hull

- Status: Accepted.
- Date: 2026-11-17.
- Owning issue: [#661](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/661) (collision epic #643, code A8).
- Implementing PR: targeting `develop`.
- Precedents: ADR-0134 (hull silhouettes, demand-driven section reads), ADR-0148 D2 (the hull field's exterior shell).
  Consumers: A2 (#645, contact detection), B2 (#649, the crush planner), C7.
- Does not change what the hull field (ADR-0148) or the silhouette (ADR-0134) read.

## Context

Contact detection and the crush planner need "which occupied cells of this ship are near this point, and which of
them are exterior?" for any ship, at any time, without scanning the hull, and must know when the answer is not
known. `ExteriorShellService` (ADR-0148 D2) floods outside air over a hull's whole padded bounding box. It is held
only for hulls carrying an emitter, rescans the whole hull 40 ticks after any change, and above 8,000,000 padded
cells it calls every block exterior (`ExteriorShell#coarse()`). The Cosco's padded box is 22,230,600 cells.

Measured on the generated hulls (`HullSurfaceIndexCapitalTest.againstTheExteriorShell`, 4-core Intel Xeon @ 2.10 GHz,
OpenJDK 17.0.21, `capitalScenarioTest`'s 4 GB heap, sections pre-built so the port costs a hash lookup):

| Hull | Service | Usable after | Worst tick | Exterior cells | Held |
|---|---|---|---|---|---|
| Tempest (243,709 blocks, 3,088,152 padded) | `ExteriorShellService` | 45 ticks, whole hull | 23.1 ms | 58,641 (exact) | padded bitsets |
| Tempest | hull surface index | 2 to 5 ticks at a box; 32 whole | 5.9 ms | 58,641 (exact) | 1.4 MiB |
| Cosco (1,180,244 blocks, 22,230,600 padded) | `ExteriorShellService` | 186 ticks, whole hull | 88.1 ms | 1,180,244 (coarse: 5.4x the true 219,014) | 4.0 MiB |
| Cosco | hull surface index | 7 to 12 ticks at a box; 186 whole | 2.8 ms | 219,014 (exact) | 6.5 MiB |

Generalizing `ExteriorShellService` would mean replacing its algorithm for the hull field too, which the issue rules
out unless proven identical, and its whole-hull flood cannot answer before every section is read.

## Decision

### D1. A sibling service sharing the fold and the work queue, not a fork

`HullSurfaceIndex` (`voidcraft-domain`, `dev.voidcraft.domain.ship.surface`) is a sibling. The per-section fold
(`SectionMasks`: palette to a 4,096-bit mask, "non-air and solid" is hull) and the flood work queue (`IntQueue`) are
shared: `ExteriorShellService` now folds and floods through them, unchanged in output (its tests are untouched and
green). The flood algorithms differ by design (D2), so neither is a copy of the other.

### D2. Air pockets per section, joined by an exact union-find

Each section read is folded and its air labelled into pockets by one bounded flood of at most 4,096 cells
(`SurfaceSection`). For each pair of neighbouring read sections, the distinct pocket pairs that meet across their
shared face are stored once. A union-find over every pocket joins them. Each set carries two facts: whether it is
**proven outside** (a pocket touches the section box's boundary, where air is outside by construction, because the
box holds every block), and how many pocket faces still touch an **unread** section. A set that is neither outside
nor open is **proven enclosed**.

This is an exact connected-components computation of the hull's air, decomposed by section: every air path crosses a
section face only through a stored pair. A cell is `EXTERIOR` when an air neighbour is proven outside (or lies beyond
the box), `INTERIOR` when every air neighbour is proven enclosed, and `OCCUPIED_EXPOSURE_UNKNOWN` otherwise. **The
error bound is zero cells** at cell resolution, on every hull, the Cosco included, once a cell's neighbourhood is
proven. Until then the answer says so. It does not overestimate, and it does not use a coarse mode. Being outside is
monotone as sections are read, so a cell proven exterior stays exterior until a committed change.

### D3. The query and its labels

`query(ship, box, now)` answers a ship-local box of at most 32,768 cells (`REQUEST_TOO_LARGE` above) from what is
held. It reads no section. Each cell is one of `EMPTY`, `EXTERIOR`, `INTERIOR`, `OCCUPIED_EXPOSURE_UNKNOWN` or
`UNKNOWN`. A cell in an unread or non-resident section is `UNKNOWN`, never air. The answer carries a freshness and
two revisions:

- `CURRENT`: every cell is known and the index has read every committed change it was told of. This is the only
  freshness a consumer may act on.
- `STALE`: a committed change is still waiting to be re-read.
- `PARTIAL`: some cells, or their exposure, are unknown.
- `UNKNOWN`: nothing is known (not held, another incarnation, not read).

`revision` is the count of committed changes the answer was built against, and `observedRevision` is the count it
has been told of. Consumers defer on anything but `CURRENT`.

### D4. Incremental updates from committed changes, by the next P7

A `ShipStructureListener` event marks the sections its region touches dirty. A damage plan commits through
`commitWithoutStructureNotification` and publishes no structure event, so the index is also a
`DamageCommitObserver` and marks the section of every mutated cell. Dirty sections are re-read first in the next
`tick` (P3, composed beside the hull field's scan). That makes a removal committed in P8 visible by the next P7.
Up to 64 re-reads happen per tick. Past that, the answer stays `STALE` and is labelled.

A re-read whose new occupancy is a subset of the old one (a block removed) can only join air. When every neighbour
is read, it grows the graph in place (`reopens`): new pockets are added, joined to their neighbours, and joined to
the old pockets they swallowed. The old nodes stay as aliases until the next rebuild compacts them. Any other re-read
(a placement can split air, or a section stops being resident) rebuilds the hull's air graph once that tick. A
rebuild walks the section box's slots and every pocket and face pair, never a cell: O(box sections + pockets +
pairs). At most four hulls rebuild in one tick (`REBUILDS_PER_TICK`). A hull past them answers `STALE`, with
occupied cells `OCCUPIED_EXPOSURE_UNKNOWN`, until its rebuild runs the next tick (`deferredRebuilds`). Measured warm (index alone, the port's time subtracted), one crushed cell on the
Cosco costs 0.16 ms (p50), and a placement's rebuild costs 1.0 ms (p50, 1.35 ms max). Each reads one section. A
whole-hull rescan never happens.

### D5. Demand, memory and caps

A hull is held while somebody calls `demand(ship, now)` or `demand(ship, focus, now)`, and forgotten 600 ticks after
the last demand. A2's broad phase demands a ship while a body or terrain is within its margin, and A4 demands one
while an episode is open. A focus box puts its sections, one section of margin and then their neighbours outward
first in the read order, so the nearest region is proven first. That gives the Cosco's bow, outboard tip and keel a
usable answer in 7, 10 and 12 ticks, against 186 for the whole hull. First reads are 32 sections per tick across
every hull, shared evenly. Nothing is read for a hull nobody demands, and a settled hull costs no reads.

Memory per hull is about 1.1 KiB per section read (mask, labels only when a section has more than one pocket, edges)
plus 13 bytes per pocket. Measured: Endeavour 31 KiB, Strake 65 KiB, Tempest 1.4 MiB, Cosco 6.5 MiB. The server caps
are 128 hulls and about 256 MiB. These replace the hull field's 64. A fleet scene of eight Cosco-class hulls is about
52 MiB. Past either cap, the hull demanded longest ago is evicted. When every held hull was demanded in the current
tick, the newcomer is refused (`refusals`) rather than evicting an open episode.

### D6. Coarse bounds for the broad phase

`bounds(ship)` gives the tight ship-local box round every occupied cell read and one tight box per occupied section.
Under the ship's transform, the box is her oriented bounding box. The section boxes keep a nacelle tip down to the few
boxes round the nacelle, not the whole hull's box (`HullSurfaceIndexTest.coarseBounds`: a thin boom's four section
boxes hold 64 cells, not its 52,480-cell AABB). Bounds walk the section box once per change and are kept in every state until the next read, drop or committed
change, so a broad phase asking each tick does not pay the walk again. A hull whose ship is now another incarnation
has no bounds until it is read afresh.

### D7. Partial blocks: full-cell occupancy

The index stores full-cell occupancy, never shape. Production reports every non-air block solid, so a `hull_slope`,
a `canopy_slope`, a player's slab, a pane or a torch occupies its whole cell, both for contact and as a wall to the
air flood. Contact code may assume an `EMPTY` cell holds nothing. It may also assume an occupied cell holds a block
whose real collision shape lies inside that cell and may be smaller or empty. A narrow phase that needs a shape reads
that one cell's block through `ShipBlockPort#sample`. Breach-field blocks are occupied, as they are for the hull
field's air flood.

### D8. Authority and observability

The index runs on the server thread only. It reads through `ShipBlockPort` only, never from the physics thread, and
never loads a chunk: a non-resident section is `UNKNOWN` and is retried after 20 ticks. A held hull whose ship comes
back as another incarnation (an unload and reload bumps the epoch) is due on the next tick and read afresh. Until
then every answer about her is `UNKNOWN`. It is interior layout and is
never replicated. `/voidcraftdev inspect surface <ship>` (behind the developer flag and permission level 4) prints
coverage, staleness, memory, air pockets, last and worst tick, rebuilds and in-place updates, and bounds, as counts,
never cells. `/voidcraftdev surface <ship> demand [x y z]` and `... query x y z` hold a hull and ask about a 16-cube
box.

## Consequences

- A2 and B2 have a labelled, bounded answer for every hull from the first tick they demand it. Until A2 exists,
  nothing demands a hull outside the developer command, so an ordinary server pays nothing.
- `ExteriorShellService` also had an unbounded tick, measured on the Cosco at 88 to 92 ms. Its coarse path (above
  8,000,000 padded cells) copied every occupied bit in one call, and its shell's constructor then classified every
  exterior cell into a shield section in one go. Both now advance within `FLOOD_CELLS_PER_TICK`: a `COARSE` stage and
  a `COUNT` stage, and the shell takes the counts and the bitsets without a copy. The Cosco's worst tick fell from 92 ms to 25 ms
  (195 ticks instead of 190), which is the exact path's own cost at that budget on the Tempest (20 ms). Its output is unchanged
  (`ExteriorShellServiceTest`, with a new coarse-hull case). Its breach-field cells are hull whether or not a port
  reports them solid, as before the shared fold.
- The index trusts `ShipBlockPort#extentOf` once a change outside its box has been re-checked, as `ExteriorShellService`
  does. If Valkyrien Skies reported a grown hull's box late, cells beyond the old box would read `EMPTY` for that
  tick.
- Query cost (16-cube, 4,096 cells, warm) is p50 33 to 92 µs and p95 81 to 185 µs across the four hulls and runs.

## Evidence

- `HullSurfaceIndexTest` (`voidcraft-adapter-fake`): a hollow multi-section hull, twelve random hulls with rooms,
  checkerboard pockets and holes across section faces, and sixty random removals and placements are each checked
  cell for cell against an independent hash-set flood oracle. A removal re-reads one section. A damage plan is read.
  Non-resident and unread sections are `UNKNOWN`. Bow cells are proven before the hull is read through. Budgets,
  caps, forgetting, bounds and reincarnation are covered.
- `HullSurfaceIndexHullsTest` (every build): the Endeavour, the Strake and the Tempest. `HullSurfaceIndexCapitalTest`
  (`./gradlew capitalScenarioTest`): the Tempest and the Cosco. Each checks 16-cube boxes at bow, outboard tip and
  keel cell for cell against a brute-force flood of the whole padded hull, cold and read through. It then crushes one
  exterior cell with an enclosed cell behind it: the cell behind reads `EXTERIOR` on the next query, with one section
  read (counted by the port). The whole Cosco and Tempest are compared exterior cell for exterior cell. Each run prints
  its `SURFACE` lines.
- `DevSurfaceTest`: the inspector and the command.
