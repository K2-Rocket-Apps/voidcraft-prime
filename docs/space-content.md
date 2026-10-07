# Space content

What `voidcraft:space` holds, how an operator changes it, and how a player is told about it. The design is
[ADR-0109](decisions/0109-space-content-framework.md); this page is the practical side. It describes **slice 1**
of Issue #38: content is *projected* to players (a starfield, Sol and its planets, asteroid regions as dust and
individual asteroids as you near them). Nothing is yet built from blocks or simulated; that is slice 2.

## Where content comes from

Two sources are laid over each other on every server start:

1. **The default pack**, inside the jar: Sol, its planets, the Cradle Field, eight belt segments and a landmark
   rock.
2. **The operator file**, `<world>/voidcraft/space-content.json`, which is optional. An entry in it replaces the
   default entry with the same key, in place, and a new key is added. A missing file is simply "no operator
   content".

The result is then laid over the registry the world saved in `space.dat`: **keys the content declares win, and
anything that exists only in the save is kept** and written back. So a world that saved its space data before
this feature gains the new content, and nothing an operator added is deleted by an upgrade.

> **There is no way to remove a body from an existing world by deleting it from a file.** A body removed from the
> default pack in a later release stays in worlds that already saved it. That is the price of never deleting an
> operator's content; a removal command is not part of this issue.

## The file format

A file is one JSON object. `schema` is required and must be `1`. Every other key is optional.

```json
{
  "schema": 1,
  "systems": [
    {"id": "voidcraft:sol", "origin": [0, 0, 0], "anchor_sector": [0, 0, 0], "metres_per_world_metre": 100000}
  ],
  "bodies": [
    {"id": "voidcraft:sol", "kind": "star", "system": "voidcraft:sol", "position": [0, 0, 0],
     "radius_m": 696000000, "appearance": "star_yellow"},
    {"id": "voidcraft:sol/earth", "kind": "planet", "system": "voidcraft:sol",
     "orbit": {"parent": "voidcraft:sol", "radius_m": 149597870700, "period_ticks": 24000, "phase_ticks": 0},
     "radius_m": 6371000, "appearance": "ocean_blue"}
  ],
  "types": [
    {"id": "voidcraft:rock", "class": "asteroid", "min_radius_m": 6, "max_radius_m": 40,
     "appearance": "rock_dark", "individual_range_m": 4000}
  ],
  "regions": [{"id": "voidcraft:cradle", "centre": [150000, 0], "radius_m": 3000}],
  "distributions": [
    {"id": "voidcraft:cradle_rocks", "region": "voidcraft:cradle", "type": "voidcraft:rock",
     "density_milli": 500, "slots": 2, "salt": 11}
  ],
  "curated": [{"id": "voidcraft:first_rock", "type": "voidcraft:rock", "at": [150300, 128, -200], "radius_m": 24}],
  "tuning": {"density_multiplier_permille": 1000, "disabled_types": []},
  "limits": {"max_addressable_objects": 100000, "projected_per_observer": 64,
             "planned_cell_cache": 8192, "cells_per_query": 4096}
}
```

All numbers are plain integers: no fractions, no exponents, no `NaN`. Every `id` is `namespace:path`.

| Element | Field | Meaning and bounds |
|---|---|---|
| system | `origin`, `anchor_sector` | A system's origin in registry metres, and the sector whose centre it maps onto. |
| system | `metres_per_world_metre` | The scale: 100,000 makes an astronomical unit 1,496 km of world. 1 to 1,000,000,000. |
| body | `kind` | `star`, `planet`, `moon`, `station` or `waypoint`. **Never `asteroid` and never `field`**: asteroids are placed by distributions, and a field is a region (declare it under `regions`), not a registry body. |
| body | `position` **or** `orbit` | Exactly one. `orbit` has `parent`, `radius_m`, `period_ticks`, `phase_ticks`, and optionally `inclination_mrad` and `node_mrad`. |
| body | `appearance` | One of `default`, `star_yellow`, `rocky_grey`, `rocky_red`, `cloudy_pale`, `ocean_blue`, `gas_tan`, `ice_pale`, `rock_dark`, `dust_grey`. Unnamed bodies get their kind's default. |
| type | `class` | `asteroid`. |
| type | `min_radius_m`, `max_radius_m` | 1 to 128, so a block-built object always fits the 384 m slab. |
| type | `individual_range_m` | How near an observer must be to be told about one object of this type individually: 64 to 20,000. Beyond it, only the region's dust. |
| region | `centre`, `radius_m` | A flat disc: `[x, z]` in world metres, radius 1 to 200,000. It lies in the build slab's plane. |
| distribution | `id` | **At most 24 characters of path**, because the id prefixes every object it places and a replicable key is at most 64. |
| distribution | `density_milli`, `slots` | Expected objects per 512 m cell in thousandths (1 to 4,000), over 1 to 8 slots; a slot holds at most one object, so `density_milli` is at most `slots` times 1,000. |
| distribution | `salt` | Separates this distribution's pattern from every other's. |
| curated | `at`, `radius_m` | `[x, y, z]` in world metres, which must keep the object inside the slab (`y` from `-64 + radius + 4` to `320 - radius - 4`); radius 1 to 128. |
| tuning | `density_multiplier_permille` | Scales every density: 1000 leaves it alone, 2000 doubles it, 0 places nothing. 0 to 4,000. |
| tuning | `disabled_types` | Types switched off: nothing of them is placed or told to anyone. |

## What happens to a bad file

There are four outcomes, from worst to mildest, and the server stays up in all of them.

- **The file is refused whole**, every reason listed in the log: it is not valid JSON, is over 1 MiB, has an
  **unknown key** anywhere (an `orbit`'s included, whatever else is wrong with the same body), a **duplicate key**, a
  number that is not a plain integer, nesting more than 16 levels deep (the document itself counts as one), or a
  value of the wrong shape. A typo that silently does nothing is worse than a refusal. At boot the default pack
  alone then applies; on a reload the previous content stays.
- **An element is dropped and named**: the file is well formed but one element cannot be built (a radius of
  zero, a key with no colon, an unknown `appearance`, a body of kind `asteroid`, or an `id` already used earlier in
  the same array: the first one is kept and the log names the repeat). The rest of the file applies.
- **An element is refused by the catalog**: it is well formed but cannot be admitted (a missing region or type, a
  region outside the ±6,500 km envelope, a curated object outside the slab, a distribution that would take the
  expected object count past `max_addressable_objects`, a key with a control character in it, or a region or curated
  object whose `id` is already a body's, a region's, or has the shape reserved for generated objects,
  `<name>/g<n>/<cx>.<cz>.<slot>`: two things in the sky may not share a key). The log names each one with its reason.
  The expected count is each distribution's area in 512 m cells times `min(slots, density_milli x multiplier /
  1,000,000)`, because a slot holds at most one object however high the multiplier goes.
- **A limit or multiplier out of range** falls back to its default with a warning.

## Operational caps

All are configurable in `limits`, with safe defaults and hard ceilings. They are **provisional** (ADR-0109 D12):
the defaults are test budgets that slice 4 measures, and none was raised to make a benchmark look better. A value
past its ceiling falls back to its default.

| `limits` key | Default | Ceiling |
|---|---|---|
| `max_types` | 256 | 1,024 |
| `max_regions` | 1,024 | 4,096 |
| `max_distributions` | 2,048 | 8,192 |
| `max_curated` | 4,096 | 16,384 |
| `max_addressable_objects` | 100,000 | 250,000 |
| `projected_per_observer` | 64 | 64 (what the level-of-detail policy lets one observer be told) |
| `planned_cell_cache` | 8,192 | 65,536 |
| `cells_per_query` | 4,096 | 16,384 |

The invariants are not configurable: work is bounded and incremental, there is no all-block-per-tick scan,
identity is stable, and no coordinate ever reaches a client.

## How placement works

Procedural objects are **never stored**. Each is a pure function of the world's pinned seed, the placement
generation, its distribution and a cell, so a restart, a second server and a reconnecting client all agree on every
one exactly.

- A **cell** is a 512 m column across the whole 384 m slab. A distribution offers `slots` positions per cell.
- A slot holds an object if a hash of `(seed, generation, salt, cell, slot)` falls under
  `density / slots`. Its position, radius and seed come from **independent** hashes, so **raising density only
  adds objects and lowering it only removes them**: no surviving object moves or is renamed.
- An object's key is `<distribution>/g<generation>/<cx>.<cz>.<slot>`, for example
  `voidcraft:cradle_rocks/g1/292.-3.1`. A curated object's key is the author's.
- **Everything block-built lives in the slab.** `voidcraft:space` is 384 m tall (y -64 to 319) although its
  sectors are 3-D, so a ship flying above or below the slab meets sky and virtual content only.

## The generation pin

`<world>/voidcraft/space-objects.dat` records the world's **space seed** and the **placement generation** it is
pinned to, written once, when the world first runs content. It sits beside `space.dat` and is never part of it, so
a world from before this feature carries no new risk.

A newer build keeps using the pinned generation. Durable state is keyed by the whole object key, which embeds the
generation, so state saved against a `g1` object can never attach to a different object of another generation.

If the file cannot be read, was written by a newer build, or was written under another sector lattice, it is
**never overwritten**: procedural placement is off for the run, curated objects continue, and the log says why.

## Reloading

`/voidcraftdev space content reload` re-reads the operator file. It builds the new catalog, the planner and a trial
registry load first, and changes nothing live unless they validate. A file refused whole, or one that declares
something and admits none of it, leaves the previous content in place. "Declares" counts an element the parser
dropped, so a file whose every element has a typo (an id with no namespace, a radius of zero) is a mistake and
changes nothing, where a file with nothing in it at all is an empty file and returns to the default pack. The reply
lists what the parser dropped and what the catalog refused, the first 20 of each, and the log has every one.

## What a player is told

A client is told, for each object, a **unit direction, an apparent size, a level of detail, a kind and an
appearance** and nothing else. There is no coordinate in the packet and no channel for a client to ask for one.

- A **region is one entry** while you are outside it. Every point of a horizontal disc is
  `normalize(u + tan(a) * r * (cos t, 0, sin t))`, with `u` the direction to its centre and `a` its angular radius,
  so the client draws the dust from those two numbers and the region's key alone. Inside the disc it is replaced by
  its individual objects.
- **Individual objects** are told about within their type's `individual_range_m`, nearest cells first (ring by
  ring, across every distribution at once, so no distribution is starved by another), and the list is cut to
  `projected_per_observer`, largest apparent size first, with the count dropped disclosed.
- A new sky is sent when the registry or content changes, when the refresh interval (2 s) passes, and when you
  have moved 32 m since the last one. **These timings are provisional** until slice 4 measures them against
  ADR-0003's network budget (8 KiB/s mean, 16 KiB per tick).
- Each player also has a **byte budget** for their sky, about 4.9 KB/s with a burst of one full sky, which is what
  keeps a fast ship in a dense field inside that mean. A resend the budget cannot pay for waits (up to about 3.5
  seconds at the very worst) and is retried; a small sky never notices it. Stepping out of the dimension and back
  does not refill it; only a disconnect does.

## Diagnostics

All behind `-Dvoidcraft.devCommands=true` and permission level 4; see [`dev-commands.md`](dev-commands.md).

```
> /voidcraftdev space content status
space content: types=1 regions=9 distributions=9 curated=1 addressable=21021 generation=1 procedural=on fingerprint=67a1638ec04c4a2b revision=1
space content cache: cells=0/8192 hits=0 misses=0 hitRate=0.000 lastCellsVisited=0 cellCapHits=0
operator file: voidcraft-space-content/voidcraft/space-content.json (none)

> /voidcraftdev space objects near 4000 500
52 object(s) within 4000 m of (150000.5, 128.5, 0.5), nearest first, at most 500
voidcraft:cradle_rocks/g1/293.-1.1 asteroid 321.2 m 0.096215 rad lod=NEAR_FIELD told to this observer
voidcraft:first_rock asteroid 360.6 m 0.066466 rad lod=NEAR_FIELD curated; told to this observer
voidcraft:cradle_rocks/g1/292.1.1 asteroid 580.2 m 0.012064 rad lod=SHELL told to this observer
voidcraft:cradle_rocks/g1/294.0.0 asteroid 664.7 m 0.052603 rad lod=NEAR_FIELD told to this observer
...
```

That output was captured from a real dedicated server by `scripts/space-content-smoke.sh` (see
[`verification/issue-38-space-content/`](../verification/issue-38-space-content/README.md)). The rocks and their keys
depend on the world's random seed: a fresh world places them differently, but the same world places them identically
after every restart, which that run asserts. The cache line reads zero here, after the `objects near` above, because
asking a diagnostic is not a query: `cells`, `hits` and `misses` move when players' skies are built, not when you
look.

## The default pack, and why its coordinates are where they are

- **Sol and four planets** at the real orbital radii, compressed 1:100,000, with Kepler-scaled periods against
  Earth's 24,000 ticks. Jupiter and beyond lie outside the 6,500 km envelope at that scale and are omitted.
- **The Cradle Field**: a 3 km disc at `(150000, 0)`, about 53 rocks, and the landmark `voidcraft:first_rock`.
  150 km is chosen because the Sun's projected disc has a world radius of 6,960 m at the origin, so content near
  the origin lies inside or against it, and because the Issue #37 live run's "near Sol" rung used 100 to 200 km, so
  this keeps the same geometry as that evidence. **It is a ship-scale distance and is not reachable by a player
  drifting at 3 m/s** (about 13.9 hours). An Endeavour's main engines give about 4 m/s^2, which makes it minutes of
  flight in principle, but no cruise speed over that distance has been measured here, so none is claimed. Slice 1's
  live proof reaches it by a dev teleport. Whether slice 2 needs a nearer test field is decided there.
- **Eight belt segments**, 25 km discs 3,600 km from the origin at 45 degree steps, about 2,621 rocks each.

## Honest gaps in this slice

- **Nothing is built from blocks or simulated yet.** An asteroid is a direction and a size; mining it, stations,
  derelicts, the ion-current anomaly and vessels are slices 2 and 3.
- **Planets are placeholders** (a lit disc), not the detailed planets of Issue #40.
- **A region's dust is a thin sheet, though its rocks fill the slab.** The wire carries a direction and an angle and
  deliberately no radius or distance, so the client cannot derive a thickness: seen from beside the slab, the dust is
  a line and the rocks scatter a few degrees above and below it (`verification/issue-38-space-content/pr1/rim.png`).
  Giving the sheet the slab's thickness would need a deliberate disclosure decision.
- **Block-built content can only exist in the 384 m build slab.** A taller dimension affects saved worlds and is a
  follow-up.
- **Vessels cannot be spawned in production**, only tracked; spawning is a follow-up.
- **A body cannot be removed from an existing world** by editing a file (see above).
- **A small body can be drawn over a larger one it is not in front of.** The wire carries no distance, so the
  client draws bodies largest first and a distant small planet in line with the Sun is painted over its disc. Sending
  the order from the server would disclose a rank, and that is a disclosure decision for a later slice.
- **A client and a server on different versions of the mod cannot read each other's sky** (the wire is version 2).
  The client logs one line per connection saying so and draws only its own stars.
- **The resend timings and the object-count caps are provisional** until slice 4's measurements.
- **Frame times from a software rasteriser mean nothing for a player's hardware**, and are labelled as such
  wherever they appear.
