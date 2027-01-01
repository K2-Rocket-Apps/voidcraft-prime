# Space content

What `voidcraft:space` holds, how an operator changes it, and how a player is told about it. The design is
[ADR-0109](decisions/0109-space-content-framework.md); this page is the practical side. It describes **all four slices**
of Issue #38. Content is *projected* to players (a starfield, Sol and its planets, asteroid regions as dust, individual
asteroids, stations and wrecks as you near them), and, since slice 2, **made real**: when a player or a hull comes near an
object it is built from blocks, kept loaded while something is near, remembered across restarts, and shown to clients as
`SIMULATED` so they stop drawing its sky glyph. Since slice 3 there are two things that are **not blocks**: a hidden
**ion current** that each player discovers for themselves by flying into it and that gently pushes a weightless player,
and **vessels**, ships that already exist, tracked and shown in the sky to anyone within 20 km who is not aboard them.

## Where content comes from

Two sources are laid over each other on every server start:

1. **The default pack**, inside the jar: Sol, its planets, the Cradle Field, eight belt segments, a landmark rock, a
   station, a wreck and, since slice 3, one ion current.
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
     "appearance": "rock_dark", "individual_range_m": 4000},
    {"id": "voidcraft:waystation", "class": "station", "min_radius_m": 28, "max_radius_m": 44,
     "appearance": "station_steel", "individual_range_m": 8000, "activation_range_m": 250},
    {"id": "voidcraft:ion_current", "class": "anomaly", "min_radius_m": 96, "max_radius_m": 96,
     "appearance": "ion_current", "individual_range_m": 8000}
  ],
  "regions": [{"id": "voidcraft:cradle", "centre": [150000, 0], "radius_m": 3000}],
  "distributions": [
    {"id": "voidcraft:cradle_rocks", "region": "voidcraft:cradle", "type": "voidcraft:rock",
     "density_milli": 500, "slots": 2, "salt": 11}
  ],
  "curated": [{"id": "voidcraft:first_rock", "type": "voidcraft:rock", "at": [150300, 128, -200], "radius_m": 24},
              {"id": "voidcraft:cradle_current", "type": "voidcraft:ion_current", "at": [150000, 128, 400],
               "radius_m": 96}],
  "vessels": [{"id": "voidcraft:harness", "appearance": "vessel_hull"}],
  "tuning": {"density_multiplier_permille": 1000, "disabled_types": []},
  "limits": {"max_addressable_objects": 100000, "projected_per_observer": 64,
             "planned_cell_cache": 8192, "cells_per_query": 4096,
             "max_active_objects": 32, "realization_blocks_per_tick": 2048, "activation_range_m": 192,
             "ticketed_chunks": 512, "durable_state_records": 65536,
             "max_vessels": 32, "naked_eye_range_m": 20000}
}
```

All numbers are plain integers: no fractions, no exponents, no `NaN`. Every `id` is `namespace:path`.

| Element | Field | Meaning and bounds |
|---|---|---|
| system | `origin`, `anchor_sector` | A system's origin in registry metres, and the sector whose centre it maps onto. |
| system | `metres_per_world_metre` | The scale: 100,000 makes an astronomical unit 1,496 km of world. 1 to 1,000,000,000. |
| body | `kind` | `star`, `planet`, `moon`, `station` or `waypoint`. **Never `asteroid` and never `field`**: asteroids are placed by distributions, and a field is a region (declare it under `regions`), not a registry body. |
| body | `position` **or** `orbit` | Exactly one. `orbit` has `parent`, `radius_m`, `period_ticks`, `phase_ticks`, and optionally `inclination_mrad` and `node_mrad`. |
| body | `appearance` | One of `default`, `star_yellow`, `rocky_grey`, `rocky_red`, `cloudy_pale`, `ocean_blue`, `gas_tan`, `ice_pale`, `rock_dark`, `dust_grey`. Unnamed bodies get their kind's default. A type and a vessel may also use `station_steel`, `derelict_rust`, `ion_current` and `vessel_hull`. |
| body | `visual_radius_m` | Optional (ADR-0126 D1). The radius the sky draws, in the same registry metres as `radius_m`, at **every** distance, so an approach grows the body by perspective alone. Presentation only: nothing collides with it and no surface exists inside it. A look whose drawn extent could ever reach another body, its parent or moon, a content region, a curated object or the match arena is dropped and named (`VISUAL_OVERLAP`), and the body is drawn at its true radius. The extent is the sphere a turning cube's corners sweep, √3 times the radius with its atmosphere, or a ring's outer edge if that is farther. `scripts/space-visual-scale.py` prints how big each default body looks from the Cradle, the arena and the belt. |
| body | `rotation` | Optional: `period_ticks` (0 for none, otherwise 4 to 16,777,215, about 233 hours: what the sky's wire carries; a longer period drops the body by name), `phase_ticks`, `tilt_mrad` (the spin axis's tilt from up, within a half turn). The server sends the turn as its angle at game tick zero and its rate, and every client turns the body by its own synced game time, so every observer sees the same face. |
| body | `look` | Optional: `category` (`terran`, `oceanic`, `desert`, `frozen`, `volcanic`, `barren`, `irradiated`, `gas_giant`, `stellar`), `clouds_permille`, `atmosphere` {`rgb` as `#RRGGBB`, `density_permille`, `thickness_permille` of the radius, up to 500}, `ring` {`inner_permille`, `outer_permille` (1000 to 5000 of the radius), `rgb`}, `day_night` {`night_light_permille`: the light the night side keeps, 0 to 375 in thousandths of daylight, default 75; the wire carries it in steps of 25 (Issue #40, [ADR-0168](decisions/0168-planet-category-visuals-lod-and-diagnostics.md))}. A misspelt key refuses the file; a bad value drops the body by name. The worked example is [`verification/issue-40-planets/showcase-pack.json`](../verification/issue-40-planets/showcase-pack.json): every category, a ring on two kinds, a moon that is **tidally locked** (for an orbit in the registry plane: a `rotation.period_ticks` equal to its `orbit.period_ticks`, a `tilt_mrad` of about 3132 so it turns the way it orbits, and a `phase_ticks` that puts its +X face toward the planet; an orbit with both an inclination and a node cannot be locked, since a spin axis is always tilted in the Y-Z plane), a retrograde spinner, a body on its side and one that does not turn. A resource pack may replace a body's generated map at `voidcraft:textures/space/body/<ns>/<path>.png` (a 3 x 2 atlas of square faces, ADR-0126 D4). |
| type | `class` | `asteroid`, `station`, `derelict` or `anomaly`. The first three are built from blocks when something comes near (see below); an **anomaly** is not blocks (see "The ion current"). **Never `vessel`**: a vessel is declared under `vessels`, and a type of that class is dropped and named. An anomaly can only be placed as a `curated` object, never by a distribution (`CLASS_NOT_DISTRIBUTABLE`). |
| type | `min_radius_m`, `max_radius_m` | 1 to 320 in a generation 2 world and 1 to 128 in a generation 1 world (one created before the dimension grew), so a block-built object always fits its world's band; the server refuses a type over its world's ceiling and names it. An anomaly's radius is its field's: the default pack's is 96 m, the approved size, and an operator may size another. A `station` or `derelict` needs a minimum of at least **16**: its ring, spokes and hub need the room. A type below that is dropped and named. |
| type | `activation_range_m` | Optional. How near a player must be to the object's edge to activate it, 1 to 512; without it the `limits.activation_range_m` default (192) applies. A hull's range is this plus 128 m. |
| type | `individual_range_m` | How near an observer must be to be told about one object of this type individually: 64 to 20,000. Beyond it, only the region's dust. |
| region | `centre`, `radius_m` | A flat disc: `[x, z]` in world metres, radius 1 to 200,000. It lies in the build slab's plane. |
| distribution | `id` | **At most 24 characters of path**, because the id prefixes every object it places and a replicable key is at most 64. |
| distribution | `density_milli`, `slots` | Expected objects per 512 m cell in thousandths (1 to 4,000), over 1 to 8 slots; a slot holds at most one object, so `density_milli` is at most `slots` times 1,000. |
| distribution | `salt` | Separates this distribution's pattern from every other's. |
| curated | `at`, `radius_m` | `[x, y, z]` in world metres, which must keep a block-built object inside the world's band (an anomaly is not blocks, so it is only kept inside the sector envelope; `y` from the band's minimum `+ radius + 4` up to the first `y` above the band `- radius - 4`, inclusive at both ends: generation 2 is `-384 + radius + 4` to `640 - radius - 4`, so a 1 m rock may sit at y 635 and not at 636, and generation 1 is `-64 + radius + 4` to `320 - radius - 4`; the refusal names the band); radius 1 to 320 (128 in generation 1), and at least 16 for a station or derelict (the catalog refuses a smaller one, `RADIUS_BELOW_CLASS_MINIMUM`). **Once an object has been built, its position cannot be changed by editing this file**: it stays where it was built (see "Honest gaps"). Remove it and add a new key. |
| vessel | `id`, `appearance`, `spawn` | **A declaration.** Without `spawn` it names a vessel an operator or a test harness may bind to a ship that already exists (see "Vessels"). With `spawn` it also asks for a ship to be **built** from a template, once (see "Spawning a vessel"). `appearance` is the look the sky draws it in (default `vessel_hull`). At most `max_vessels` of them, `max_spawned_vessels` of those with a `spawn`. |
| vessel `spawn` | `template`, `at`, `facing`, `revision` | `template` is a key (`namespace:path`); `at` is `[x, y, z]`, the block the template's plate centre is built on; `facing` is `north`, `east`, `south` (default) or `west`, the direction the template's bow points; `revision` is 1 to 9,999 (default 1). |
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
  region outside the ±6,500 km envelope, a curated object outside the world's band, a distribution that would take the
  expected object count past `max_addressable_objects`, a key with a control character in it, or a region or curated
  object whose `id` is already a body's, a region's, or has the shape reserved for generated objects,
  `<name>/g<n>/<cx>.<cz>.<slot>`: two things in the sky may not share a key). The log names each one with its reason.
  The expected count is each distribution's area in 512 m cells times `min(slots, density_milli x multiplier /
  1,000,000)`, because a slot holds at most one object however high the multiplier goes.
- **A limit or multiplier out of range** falls back to its default with a warning.

## Operational caps

All are configurable in `limits`, with safe defaults and hard ceilings. Issue #38's slice 4 **measured what they cost** on the
reference server and in a benchmark (ADR-0109, "Slice 4 as built"), and **changed one**: `max_spawned_vessels`, from 8 (ceiling 32)
to 4 (ceiling 8). No figure was raised to make a benchmark look better. A value past its ceiling falls back to its default.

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
| `max_active_objects` | 32 | 64 |
| `realization_blocks_per_tick` | 2,048 | 4,096 |
| `activation_range_m` | 192 | 512 |
| `ticketed_chunks` | 512 | 2,048 |
| `durable_state_records` | 65,536 | 262,144 (now shared by object state, discoveries and vessel bindings) |
| `max_vessels` | 32 | 256 |
| `max_spawned_vessels` | 4 | 8 |
| `max_vessel_blocks` | 25,000 | 25,000 |
| `vessel_blocks_per_tick` | 2,048 | 4,096 |
| `naked_eye_range_m` | 20,000 | 100,000 |

The invariants are not configurable: work is bounded and incremental, there is no all-block-per-tick scan,
identity is stable, and no coordinate ever reaches a client.

**What refuses at each new cap.** None of them clamps; each is a refusal you can see.

| Cap | At the cap | Where it shows |
|---|---|---|
| `max_active_objects` | A new activation is **deferred**, nearest first and then by key, with the cause `CAP_DEFERRED`; an object held only by hysteresis or grace may be evicted for it (`CAP_EVICTED`), and one a player or hull is at never is. | `space activity`, one `WARN` in the log per deferral episode (it ends when nothing is within the object's release range) |
| `ticketed_chunks` | The same, for an object whose footprint does not fit; if evicting every unprotected object still would not make room, nothing is evicted. | the deferral's detail names the chunks it needs |
| `realization_blocks_per_tick` | The placer writes no more in a tick and examines at most 8 times as many cells; objects wait their turn (`BUDGET_BACKLOG`). | `space placer: maxPerTick` against `budget` |
| `durable_state_records` | An object with no record **defers with `STATE_CAP`**; every object that has a record still activates. A file that already holds more is kept whole. **Discoveries and vessel bindings count against the same number**: a new discovery is then not recorded and not sent (the push still acts), and a bind is refused. | `space activity`, `space discoveries`, one `WARN` for each pair |
| `max_vessels` | A vessel declared past the cap is refused by the catalog (`REGISTRY_FULL`) and named. | the reload reply and the log |
| `max_spawned_vessels` | A vessel with a `spawn` past the cap is refused (`REGISTRY_FULL`) and named; it is not tracked either. At build time the ships the ledger holds as standing, **every revision of every vessel**, are counted too: a new ship waits (`RESIDENT_CAP`) until one is removed with `space vessels despawn <key> <revision>`. | the reload reply, the log and `space vessels status` |
| `max_vessel_blocks` | A template that places more is refused (`VESSEL_TOO_LARGE`), and so is every declaration that names it. | the reload reply and the log |
| `vessel_blocks_per_tick` | The build commits no more blocks than this in a tick (`BUDGET_BACKLOG`): plans are cut to the budget (whole 16-block sections where they fit), so even a low setting holds; a 25,000-block hull takes about 13 to 15 ticks at the default. A reload that lowers it applies from the next build. | `space vessels status` |
| `naked_eye_range_m` | A value past 100,000 falls back to 20,000 with a warning. | reload reply |
| `activation_range_m` | A value past 512 falls back to 192 with a warning in the reload reply and the log. | reload reply |

**What the caps cost.** Measured on the reference server (a shared 8 vCPU Xeon X5690 VM, one real client) and in a benchmark;
the numbers are one machine's, and ADR-0109's "Slice 4 as built" says how each was taken and what each does not show.
Read a tick from the `server whole tick` line of `space stats`: the `server:` line before it is vanilla's own tally, which ends
before Voidcraft's end-of-tick work.

| Cap | What it costs |
|---|---|
| `max_active_objects`, `ticketed_chunks` | Holding objects that are already built costs the space step 0.20 ms at p50 and 0.60 to 0.65 ms at p95 for 32 or for 50 objects, against 0.12 and 0.29 ms for the same dimension with nothing held. A rock of 24 m holds **16 chunks**: 32 of them are exactly the default 512, so an object larger than 24 m holds more than 16 and reaches the chunk cap before the object cap. `space activity` shows both counts; read them before raising either. |
| `realization_blocks_per_tick` | While the placer works, the space step costs **about 2.5 µs a block**: 1.4 ms at p50 at 512, 2.5 ms at 1,024, 5.1 ms at the default 2,048 and 9.6 ms at the ceiling 4,096 (p95 1.8, 3.2, 6.4 and 12.3 ms). The whole tick, vanilla's part included, had a p95 of 9.8, 10.4, 12.9 and 17.2 ms in the typical second of a build at those four values (27 ms in the first builds after boot); 2 to 5% of the ticks of a build went over 50 ms at every value alike, and a collector pause explains few of those seconds (ADR-0109). A rock of about 25 thousand blocks appears in 0.6 s at 2,048 and in 2.4 s at 512, and a ship at 100 m/s crosses the 192 m activation range in 1.9 s: lower the budget if the tick matters more than how soon objects appear. The first realization after boot was one tick of 144 ms at the default (not measured at the other values). |
| `durable_state_records` | 64 bytes of file and 176 bytes of heap a record: 4.0 MiB and 11 MiB at the default, 16 MiB and 44 MiB at the ceiling. While records are changing the tick pays a copy of the table once a second: 1.9 ms at the default, 21 ms at the ceiling. |
| Network | 1.39 KB/s a client at rest, 2.05 KB/s over a flight through the Cradle on the reference server (69 m/s in 100 m jumps), at most 2.9 KB in a tick there and 3.6 KB in the benchmark's densest belt at a true 100 m/s (ADR-0003's limits: 8 KiB/s and 16 KiB). |

A value past its ceiling, or below 1, falls back to its default with a warning and the file still loads. **A type's own
`activation_range_m` is different: it is not a limit, and does not fall back.** One outside 1 to 512 drops that whole type
from the file, with an error naming it (the reload reply and the log), and every distribution or curated object that
names the type is then refused for naming an unknown type.

## How placement works

Procedural objects are **never stored**. Each is a pure function of the world's pinned seed, the placement
generation, its distribution and a cell, so a restart, a second server and a reconnecting client all agree on every
one exactly.

- A **cell** is a 512 m column across the whole of the world's band. A distribution offers `slots` positions per cell.
- A slot holds an object if a hash of `(seed, generation, salt, cell, slot)` falls under
  `density / slots`. Its position, radius and seed come from **independent** hashes, so **raising density only
  adds objects and lowering it only removes them**: no surviving object moves or is renamed.
- An object's key is `<distribution>/g<generation>/<cx>.<cz>.<slot>`, for example
  `voidcraft:cradle_rocks/g1/292.-3.1`. A curated object's key is the author's.
- **Everything block-built lives in the world's band.** `voidcraft:space` is 1,024 m tall (y -384 to 639) although its
  sectors are 3-D, so a ship flying above or below the band meets sky and virtual content only. A world created after
  Issue #415 is pinned to generation 2 and places across all of it; a world created before stays on generation 1 for
  ever: its objects keep their keys and positions in the old 384 m band (y -64 to 319), which lies inside the taller
  dimension (ADR-0113).

## The generation pin

`<world>/voidcraft/space-objects.dat` records the world's **space seed** and the **placement generation** it is
pinned to, written once, when the world first runs content. It sits beside `space.dat` and is never part of it, so
a world from before this feature carries no new risk.

A world with no `space-objects.dat` is pinned to the newest generation (2); nothing ever re-pins a world. Deleting the
file of a world that was on generation 1 re-pins it to generation 2 (the seed is derived from the overworld's, so it comes back
the same), which renames and moves every procedural object and abandons every saved record of one: not supported. The server logs
`Voidcraft space band: generation=N y=a..b (H m) dimension y=c..d fits=true` at boot and refuses to realize an object
whose band the dimension does not hold (cause `BAND_NOT_IN_DIMENSION`), so an edited dimension type cannot drop blocks silently.

A newer build keeps using the pinned generation. Durable state is keyed by the whole object key, which embeds the
generation, so state saved against a `g1` object can never attach to a different object of another generation.

If the file cannot be read, was written by a newer build, or was written under another sector lattice, it is
**never overwritten**: procedural placement is off for the run, curated objects continue, and the log says why. A test and the live proof both check the bytes. **While that lasts nothing is
remembered**, so a curated object is rebuilt, air only, after every restart (a cell a player mined refills and a broken block
returns), and **no chest is placed**, because its loot would be new on every boot. Fix the file (or move it aside, which pins
a fresh world) and the next activation builds the object with a record and its loot.

### Schema 2: what is remembered

Since slice 2 the file also holds **one record per object the server has begun to build**, in key order: the object's whole
key (which embeds the generation), whether its blocks are all placed (`realized`), whether a player touched it (`modified`),
and the **radius, seed and centre block it was built with**. The file is written when the state changes, **off the server
thread, from an immutable snapshot, debounced** (2 s after the last change, or 10 s after the first unwritten one, so a busy
world is still written), atomically (a temporary file forced to the disk, then moved), and **synchronously on shutdown**. A
failed write is retried, never dropped; the log says so once with the error, then once a minute with a count while it keeps
failing, and once when it works again. Taking the snapshot costs the server thread about 2 ms at the default 65,536 records
(10 ms at the ceiling), in a second in which a record changed. A schema 1 file (a pin alone) reads as a pin with no records and is
rewritten as schema 2 the first time a record changes; a world nobody built anything in keeps its file byte for byte. A
record for a generation this build does not implement is kept and written back, never applied, and counted in
`space activity` as `unappliedGenerations`. At `durable_state_records` a new build defers (`STATE_CAP`) and nothing already
built is lost; there is no garbage collection.

### Schema 3: discoveries and vessel bindings

Slice 3 appends two more lists after the object state: **discoveries** (`(player, object)` pairs: which player has entered which
anomaly's field) and **vessel bindings** (`(vessel key, ship)` pairs), each sorted so two snapshots with the same content are the
same bytes. A schema 2 file reads as a file with none of either and is rewritten as schema 3 the first time anything changes;
a world nobody discovered anything in keeps its file byte for byte, which the live proof checks. A file from a **newer** build
(schema 4 and up) is, like a corrupt one, never overwritten. Every record is a durable record: **object state, discoveries and
bindings share the one `durable_state_records` cap** (65,536 by default), so a flood of one cannot be hidden behind the other.
A discovery or binding whose object or vessel is no longer declared is kept and written back, and counted as
`noLongerDeclared` in `space discoveries`, so an operator who removes a type and puts it back loses nothing.

## Near an object: activation and realization

An object nobody is near costs nothing: it is a sky glyph (and, from afar, a speck of its region's dust). When a **player**
is within the object's activation range of its **edge** (192 m, or the type's own `activation_range_m`, up to 512 m) or a
**hull's anchor** is within 128 m more than that, the object is **activated**; it is let go when nothing is within 64 m
beyond that range, and then only after a **grace of 10 seconds**, and coming back during either holds it again. One object
is one entry however many players are near it: one build, one set of tickets.

| State | Meaning |
|---|---|
| `DISTANT` | Nothing near. A glyph only. |
| `ACTIVATING` | Held, and its blocks are being placed (or an earlier run's blocks are being verified, or a touched object is being checked). |
| `ACTIVE` | Held, and built. |
| `RELEASING` | Nothing near; held for the grace. |
| `DEFERRED` | Wanted, not admitted: a cap said no, or it cannot be built (`ADMISSION_REFUSED`). It stays deferred until nothing is within its release range, so an observer at the edge of the range does not make a new deferral each time they cross it. |

Three causes are worth knowing when an object does not appear. **`BAND_NOT_IN_DIMENSION`**: the world is pinned to a generation whose band the dimension this server runs does not hold (a generation 2 world on a 384 m dimension, an edited dimension type), so nothing is built, no block is ever clamped or dropped, and the log says so once at boot (`Voidcraft space band: ... fits=false`, an error) and once per deferral (`Voidcraft space deferred <key>: BAND_NOT_IN_DIMENSION`); the fix is the dimension, not the world. **`ADMISSION_REFUSED`**: it cannot be built, and the detail says
why, usually that its recorded radius is below its class's minimum (a type was edited from `asteroid` to `station` after
rocks of 6 m were built), or that its build threw (`its build failed: ...`, in which case it is not tried again until a reload);
nothing is begun or evicted for it and no other object is affected. **`OCCUPIED`**: a player or a hull
is where blocks still have to be written (a cube of 3 blocks round a player, 7 across, and of 64 round a hull's anchor,
129 across; one that is already a block, a player standing on a built object, say, is not in the way of anything), so the
build goes round them, finishes everything else and waits for them to move off the cells it passed over (not for the space
between them: somebody floating where the object has nothing holds nothing up); it fills those cells afterwards. A hull
that stays parked within 64 m of cells still to write holds the object like this for as long as it stays. None of the three is a bug, and each is counted
and logged once (`OCCUPIED` once per build, however often a moving player makes it sweep again).

A transporter's destination is a cause too (**`TRANSPORT_DESTINATION`**, ADR-0152 Amendment 22): a station or derelict a
Transporter console has chosen is held realized, as a hull in range would hold it, for as long as it stays chosen, so
its landing sites are built and resident when the beam lands. Let go, it passes into its grace as any object does.

**Protection beats the cap.** An object a player or hull is within range of is *protected* and is never evicted. When the
cap is full a new demand is deferred. Only objects held by hysteresis or grace may be evicted to make room, the one
unprotected the longest first (the time counts from when it first lost its protection, even if it has since come back from
its grace into the hysteresis band) and then by key, and only if that actually makes room.

**Realization.** Admitting an object makes a durable record of the centre block, radius and seed it is built at, queues a
build through the **budgeted placer**, and renews a **timed chunk ticket** on each chunk of its footprint once a second; a
ticket lapses three seconds after its last renewal, so letting an object go is just ceasing to renew, nothing is persisted, and
a crash cannot leak a chunk. (Vanilla's forced chunks are not used, because they are saved.) The placer writes at most
`realization_blocks_per_tick` blocks a tick, in the world's own 16-block sections, never in a chunk that is not loaded, and
**only into air**: it never overwrites a block, so a player's work in the footprint is never erased, and running a finished
build again writes nothing; and it never places a block where a player or a hull is (see `OCCUPIED` above). When several objects
are waiting it serves the ones a player or hull is within range of first, then the nearer, then by key, so a small object
you have just come to is not kept waiting behind a huge one. A rock of radius 24 is about 23,000 blocks, about 12 ticks at
the default.

**What a client is told.** While the build is unfinished the object is still a glyph. When it is done, an observer within the
object's activation range of its edge is told `SIMULATED`, and its client draws **no glyph** for it, because the world draws
it. After a restart that is when the check of its blocks has finished, a few ticks to a few seconds after it is held. Beyond that range the glyph returns, because a realized object stays realized for ever and a client far away does not have
its blocks. The client's own loaded chunks (its render distance) decide what it actually sees; the defaults leave a 32 m band
where a client set to a render distance of 10 chunks sees neither.

**After a restart.** A realized object is not built again. The first time it is held after a boot, an object nobody has touched
is **verified**: the placer walks it again, air only, writing nothing if every block is there and refilling a hole a crash left
(vanilla regenerates a chunk a crash lost; a content flag would not). An object a player has touched cannot be verified like
that, because air only cannot tell a block a player mined from one a crash lost, but it is **checked chunk by chunk**: a chunk
of it in which the blueprint wants at least 32 blocks and **none** stands is a chunk a crash lost, and is refilled (air only,
no loot); a chunk with any block standing is the player's and is left exactly as it is, however much they mined. (A touch,
which opening a chest is, reaches the disk seconds before the chunks do, so a crash in between would otherwise lose a whole
station.) An interrupted build resumes from the radius, seed and centre it began with, so editing a type's radius range changes
neither a half-built nor a finished object, and a cell a player mined out of a half-built one is filled again.

**`modified`.** A player breaking a block in an object's footprint (its cube of radius plus one block), or using one, marks it
modified; a later issue will use the bit to de-realize objects nobody touched. An explosion, a piston or a command does not
set it. Once set it stops a derelict's chests being refilled, and it changes what a restart does (the chunk check above).
Marking an object modified sends no client anything: nothing in a sky changes.

## What an object is made of

Every block-built class is a pure function of its class, key, seed and radius (the *blueprint*), so a restart, a second server
and a resumed build agree on every block. All are inside the radius, and so inside the world's band.

- **An asteroid** is a lumpy ellipsoid of dark rock: stone, tuff and deepslate, mottled on its skin, with **iron and copper
  ore buried in it**: ore is chosen (1.4% iron, 0.8% copper) only among cells every one of whose neighbours within 3 blocks in
  every direction is rock, so the nearest open space is at least 4 blocks away and breaking the skin, or digging a few blocks
  in, never yields ore. A rock is therefore less ore than those figures say, and more the bigger it is: measured over six seeds,
  iron is about 0.16%, 0.5%, 0.8% and 1.0% of a rock's blocks at radius 12, 24, 40 and 64 m (copper about half that). A
  rock of 8 m radius or less has none; six rocks of 9 m had five ore cells between them (2 iron, 3 copper) and six of 10 m
  eight.
- **A station** is a hollow, sealed hub (a sphere of `max(5, radius / 6)`), a ring in the horizontal plane (a tube 7 blocks
  across with a walkway along its floor, lights in its ceiling and windows in its outer wall), 3 to 6 spokes that join hub to
  ring, and a vertical mast with a docking collar, in the mod's own hull blocks (`voidcraft:hull_plate`,
  `structural_rib`, `viewport_panel`, `light_strip`, `catwalk`). It has no atmosphere, power or crew yet.
- **A derelict** is the same station, wrecked: an arc of the ring gone, a spoke torn off, three to five blast holes, burnt and
  missing plates (`voidcraft:slag`), its windows gone and most lights dead, and **one to three chests of repair salvage**:
  2 to 4 stacks each of different items from `voidcraft:component_parts`, `console_parts`, `fire_suppressant`,
  `hull_plating`, `power_conduit`, `emergency_cable` and iron ingots. `space objects inspect` names every chest's position.

The ore and the loot are **gameplay values chosen in slice 2**, not rulings of the issue; they are one table and two
constants (and the clearance) in `LootTable` and `RockBlueprint`, and are meant to be tuned.

## The ion current: a hidden anomaly, a push and a glow

An **anomaly** is the one content class that is not blocks. The default pack has one type, `voidcraft:ion_current`, and one
instance of it, `voidcraft:cradle_current`: a field of radius **96 m** centred on `(150000.5, 128.5, 400.5)`, 400 m from the
Cradle Field's centre, so a player who has reached the Cradle by a teleport finds it a short flight away.

- **It is hidden.** The server does not tell a client an anomaly exists until **that player** has entered its field, decided from
  the server's own position for the player, before the sky is built. Another player's sky is the same as if the first never
  existed: a test asserts it on the encoded bytes of two observers, and the live proof asserts it with two real clients, one of
  which never held the key. A discovery is sent **at once** (it bypasses the 10-tick resend gap and the byte budget's gate, and is charged
  to the budget so the bound still holds), is recorded for ever for that player (it survives a restart, and a reconnect is sent it in the first sky) and does
  not depend on game mode.
- **It pushes.** A **weightless** player inside the field is accelerated at **0.3 m/s^2** in a horizontal direction fixed by the
  object's seed (`space objects inspect voidcraft:cradle_current` prints the direction). Weightless is ADR-0107's one rule,
  decided by the life-support hook and nowhere else: in the space dimension, held by no ship's gravity, not riding, swimming or
  gliding, and never a spectator, a creative player or a dead one. A player standing on the world's blocks or on a hull is not
  pushed, nor in the first second after they leave them (the hook is still taking their drift line). The push is applied on the
  server as a velocity the client is sent, so the anti-cheat drift check (three strikes in ten seconds rewinds a player who
  moves with nothing to push off) is told about it and does not mistake it for a cheat, and **speed the push gave a player buys no allowance** (the check's tolerance is 1 m/s plus a quarter of the player's *own* speed, so time spent in a field does not let a client thrust more than it could at rest); a player at rest waits up to about three
  seconds for the check to take their line, and a teleported one is pushed from the next tick. **Hulls are not pushed.**
- **It shows.** From outside its field a discovered anomaly is a translucent violet glow whose size is the field's apparent size,
  pulsing slowly (about every seven seconds) unless the player has asked for less motion or less flashing, and drawn in a
  colour-blind-safe pink when that palette is on. Inside the field the world is what shows it, so the client is told
  `SIMULATED` and draws no glyph. The first time a player enters, the action bar says "An ion current pulls at you".
- **It is capped.** A discovery is a durable record. At the cap it is **not recorded and not sent** to that player (the log says
  so once for each pair and connection), and **the push still acts**, because the effect is the server's and the record is a convenience.

## Vessels: ships that content tracks, and ships that content builds

A **vessel** is a name an operator declares (`vessels`). It becomes a ship in one of two ways: an operator **binds** it to a ship
that already exists (below), or the declaration carries a `spawn` and the server **builds** the ship once, from a template (the
next section). Either way the sky shows it and a sensor can find it by the same rules.

- `space vessels bind <key> <ship>` binds a declared vessel to the ship `ship list` prints; `space vessels unbind <key>` undoes it.
  A vessel must be declared, a ship must exist now, one ship is one vessel and one vessel is one ship (a refusal says which
  binding is in the way). Repeating a bind is harmless. The binding is a durable record and survives a restart, an unloaded ship
  and a destroyed one; **it resolves again when the ship does**.
- **Every fifth server tick** the runtime reads the bound ships through the Ship API only (`VesselPoses`): a ship that resolves in
  the space dimension gives a centre (the middle of its block extent, in world metres) and a radius (half the extent's diagonal);
  one that does not (unloaded, destroyed, in another dimension, or outside the sector envelope) simply is not in the answer. A
  tracked vessel is a declared vessel that is bound and whose ship resolved on the last pass.
- **Who is told.** An observer **within `naked_eye_range_m` of the vessel's centre (20,000 m by default, up to 100,000 m)** who is
  **not aboard it** is told its direction, apparent size and level of detail, like any other object, and **no coordinate**; the
  server decides per player before the sky is built, and the ship a player is aboard is never sent to them (so a crew never sees
  their own hull as a glyph). Within the activation range of its hull (192 m by default) the client is told `SIMULATED`, because
  the real ship is what draws it. Beyond the naked-eye range detection belongs to the sensor system (Issue #35).
- A bound ship **outside the sector envelope** is not tracked, like a hull outside it; `space vessels` counts them.

## Spawning a vessel (Issue #414)

A vessel declaration with a `spawn` asks the server to build a ship, once, from a **template**: a JSON file that is only
blocks. ([ADR-0111](decisions/0111-production-vessel-spawning-from-content.md) has the reasons and the rejected options.)

```json
{"vessels": [{"id": "voidcraft:cradle_skiff", "appearance": "vessel_hull",
              "spawn": {"template": "voidcraft:survey_skiff", "at": [150000, 128, 900], "facing": "west", "revision": 1}}]}
```

The default pack ships one template, `voidcraft:survey_skiff` (299 blocks: a hull, a helm, a generator, an engine, two doors),
and **declares no vessel that uses it**, so no ship appears in a world unasked. `at` is the block the plate's centre is built
on, so the ship appears there; `facing` is where the template's bow (`+Z`) points.

**Where a template lives.** A template is filed under its key, `namespace:path` with `path` in `[a-z0-9_]+(/[a-z0-9_]+)*`
(nothing in a key can name a parent directory). The operator's copy is `<world>/voidcraft/vessels/<namespace>/<path>.json`
and wins over the jar's `data/<namespace>/space/vessels/<path>.json`. A template is read only if a declaration names it.

**The format (schema 1).** One object, read as strictly as every other space file (a duplicate key, a fraction, an exponent or
nesting past 16 is refused):

| Key | Meaning |
|---|---|
| `schema` | Must be `1`. |
| `id` | Must equal the key the file is filed under. |
| `title` | Optional, at most 64 characters. |
| `palette` | 1 to 64 named blocks, each `{"block": "namespace:path", "facing": "north" \| "south" \| "east" \| "west" \| "up" \| "down"}` (`facing` optional). A name is 1 to 16 characters of `a-z0-9_` and must be used. Air is refused: use `remove`. |
| `ops` | 1 to 4,096 operations applied in order, a later one replacing an earlier one at the same cell: `set` (`at`, `with`), `fill` (`from`, `to`, `with`) and `remove` (`from`, `to`). One operation may cover at most `max_vessel_blocks` cells. |

Coordinates are relative to the plate's centre block, `x` and `z` from -64 to 64 and `y` from -32 to 127. **The 7 by 7 stone
plate the engine's assembler needs stays** (49 blocks, `y` 0, part of every ship); a template that does not want a plate cell
says `remove`. A template holds blocks and nothing else: no chest contents, no power, no crew. Voidcraft's discovery finds the
consoles and conduits from the blocks, exactly as for a ship a player built, and a vessel is **cold and dark**.

**What the server does.**

1. A vessel with a `spawn` is built **eagerly**, once the world has settled (200 ticks after boot), whether or not anyone is near:
   it must exist before a player is within the 20 km naked-eye range. Builds go one at a time, at least 20 ticks apart, so
   eight vessels take seconds and never one tick.
2. It writes the **intent** to `<world>/voidcraft/space-vessels.dat` and waits for it to be durable, then checks the site (the
   chunks are loaded or are asked to stay, no block, ship or entity in the hull's volume), assembles the plate with the engine's own
   assembler, and sets the ship's **label** `vessel-<path>-r<revision>-<8 hex>` in the same call.
3. It commits the template's blocks at most `vessel_blocks_per_tick` a tick, saves the world, writes `STANDING` and binds the ship
   to the tracked vessel. From then on the sky shows it and `space vessels` tracks it.
4. A restart finds the ship **by its label** and binds it again; it builds nothing. A kill at any step ends with exactly one
   ship: an intent without a ship builds again, an intent with one adopts it.

**What it never does.** It never rebuilds, repairs, moves or reverts a vessel that stands, on a restart, a reload or an upgrade:
what a player did to it stays. A vessel that is destroyed, deleted or renamed is **not built again**: it reads `UNRESOLVED` with
the cause `NO_SHIP_WITH_LABEL`, because absence is not evidence (a renamed ship and a lost save look the same). To get a new one,
raise the declaration's `revision`: a new label, a new ledger record, a new ship, and the old record stays. A declaration whose
template, `at` or `facing` was edited while its ship stands reads `DRIFTED` and changes nothing; a declaration that is removed
reads `UNDECLARED` and its ship stays. A vessel is **unowned**: the unclaimed-ship policy (`-Dvoidcraft.damage.unclaimed`, default
`open`) decides who may shoot it, and an operator who wants it protected claims the `ship#` that `space vessels status` prints.

**What is refused, by name** (the rest of the file still applies):

| Where | Refused |
|---|---|
| The template file | not valid JSON, over 1 MiB, an unknown key, a duplicate key, a fraction, `schema` not 1, `id` not the key, a palette entry unused or undeclared, air in the palette, a bad facing, a cell outside the bounds, an operation over the cap, no block left. The declarations that name it are dropped and named. |
| The declaration | a key with no colon, a revision outside 1 to 9,999, a `facing` that is not horizontal, a template that cannot be read, a repeated id. |
| The catalog | `VESSEL_TOO_LARGE` (more than `max_vessel_blocks`), `UNKNOWN_BLOCK` (a block the game does not have, which the engine would build as air without a word), `OUTSIDE_ENVELOPE`, `NOT_IN_SLAB` (the hull must be inside the world's band, with its margin), `SITE_OVERLAPS_CONTENT` (the hull and 8 m round it reach a curated object or another vessel), `REGISTRY_FULL`, `DUPLICATE_KEY`. |
| At run time | `SITE_OCCUPIED`, `CHUNKS_NOT_RESIDENT`, `BUDGET_BACKLOG`, `ENGINE_REFUSED`, `BUILD_STALLED` (no progress for 600 ticks; a ship with crew aboard is never deleted by this, and the cause becomes `STUCK`), `GAVE_UP` (three builds abandoned this run), `LEDGER_UNAVAILABLE`, `OTHER_VESSEL_BUILDING`, `SITE_OVERLAPS_PLANNED` (a procedural object the seed places reaches the hull and its margin, so nothing is built), `WORLD_NOT_SAVED` (the ship is whole but the world could not be saved, as with `save-off`; tried again every second, the ledger still saying `SPAWNING`), `RESIDENT_CAP` (as many ships built from content already stand as `max_spawned_vessels`, every revision counted), `LABEL_AMBIGUOUS`, `NO_SHIP_WITH_LABEL`, `LABEL_WITHOUT_RECORD` (the ledger has no record and a ship carries the label: a lost or older ledger; nothing is built), `LABEL_UNDISCOVERED`, `ADOPT_REFUSED` (an interrupted build's ship has crew aboard, or was built from a declaration since edited, or its plate is not where the declaration says: it is left exactly as it is), `BIND_REFUSED` (tried again every 200 ticks). Each shows in `space vessels status`, and each that means something is wrong is logged once at `WARN` when it first appears (the routine waits, `STARTUP_GRACE`, `OTHER_VESSEL_BUILDING`, `BUDGET_BACKLOG` and `CHUNKS_NOT_RESIDENT`, are not). |

An unreadable ledger disables spawning for the run and nothing else (the file is never overwritten, and the status says why).

**The commands** (developer commands on, permission level 4):

- `space vessels status`: one summary line, then a line per declared vessel (and per undeclared ledger record):

```
vessels: 2 declared with a spawn, 1 built this run, building none, ledger usable
  voidcraft:cradle_skiff r1 STANDING ship#1 at (150000.6, 130.6, 900.5), 337 blocks now, template 299 blocks
  voidcraft:cradle_skiff_b r1 STANDING ship#2 at (150300.5, 130.6, 900.4), 348 blocks now, template 299 blocks
```

The position is where the ship is now, not `at`, and `blocks now` is what the ship holds: 337 is the first vessel after a hit
took 11 blocks out, which stayed out across a restart.

- `space vessels despawn <namespace:path> [<revision>]`: deletes the ship that carries the vessel's label, writes `REMOVED` (after
  the delete succeeds) and unbinds it. The revision is the declared one unless you name another: raising a declaration's
  `revision` leaves the old ship standing, and this is how it is removed. It refuses with `VESSEL_UNKNOWN` (the ledger has no live
  record at that revision: none, or already removed), `VESSEL_OCCUPIED` (a player is aboard; use `/vs delete` if you mean it),
  `VESSEL_NOT_RESOLVED` (the label finds several ships, or one that is not discovered yet, or the engine declined to delete: a
  wrong key can never delete another ship) and `VESSEL_BUILDING`. When the label finds **no** ship (it was destroyed) there is
  nothing to delete and the record is closed, so that it stops counting against the cap. The declaration is not changed, so the
  next boot builds nothing; raise `revision` to bring it back.

**Caps** are `max_spawned_vessels`, `max_vessel_blocks` and `vessel_blocks_per_tick` (see "Operational caps"). **A standing vessel is
the most expensive thing content can put in a world.** No ship unloads (ADR-0005 O4) and the adapter keeps every chunk within nine
of a loaded ship's bound resident (ADR-0030 D2), so each one holds **2,775 chunks loaded and costs about 3 ms of every tick** on
the reference server (a larger hull cost little more: eight hulls of 23,040 blocks cost 4% more at p50 than eight skiffs of 299, in separate
runs, and held 1.6% more chunks; templates may be 129 m across, which was not measured). Measured there, with nobody near: 1 ship 8.7 ms at p50, 4 ships 17.9, **8 ships 31.1 (p95 35.8)**,
12 ships 47.5 (p95 52.7, a quarter of the ticks over 50 ms), 16 ships 48.9, 24 ships 63.7 (15 ticks a second) and **32 ships 89 ms (11 ticks a
second)**, against ADR-0003's whole-server targets of p50 40 ms and p95 50 ms for every tier (the S tier's own p50 target is 30 ms). That is
why the default is 4 and the ceiling 8. Two more things to know: **despawning many ships quickly was dangerous** (32, one a second,
ended a run in the watchdog: about 91,000 chunks lost their tickets in one tick). Since Issue #473 the shipyards of gone ships are let
go of in steps, 40 chunks a tick between them (ADR-0030's fourth amendment), and the engine never saves an excess in one tick, so 32
ships' chunks take two minutes or more to go. That run has not been repeated, so still take them away one at a time and watch the
tick; and every ship's first build saves the world, which stops the game thread for 0.3 to 1.3 s (0.3 to 0.4 s on a small world,
ADR-0111; 0.7 to 1.3 s once the world held 25,000 chunks or more, ADR-0109).

## Reloading

`/voidcraftdev space content reload` re-reads the operator file. It builds the new catalog, the planner and a trial
registry load first, and changes nothing live unless they validate. A file refused whole, or one that declares
something and admits none of it, leaves the previous content in place. "Declares" counts an element the parser
dropped, so a file whose every element has a typo (an id with no namespace, a radius of zero) is a mistake and
changes nothing, where a file with nothing in it at all is an empty file and returns to the default pack. The reply
lists what the parser dropped and what the catalog refused, the first 20 of each, and the log has every one.

## What a ship's sensors read (ADR-0184)

Space content is also read by ships. Every ship keeps a **survey log** (`SpaceSurveyLog`): every space object her
instruments have read, at the deepest reading she has (`DETECTED` or `SURVEYED`), with only what was read: a position
banded by its uncertainty, a radius, whether a station or derelict is built and shows life signs, and an anomaly's
strength and edge. Vessels are never in it (they are ships; the ship sweep reads them).

- A **search or survey array** detects objects ahead of it, at its own arc and range.
- A **space sensor** (`voidcraft:space_sensor`, five classes) reads all round: LIGHT detects within 5 km and finds
  anomalies within 500 m; STANDARD surveys exactly (10 km); CAPITAL reads structure signs (built, life signs) on
  stations and derelicts (20 km); SUPERCAPITAL an anomaly's strength (50 km); STRATEGIC its edge (100 km, anomalies 10 km).
- When a ship's log first holds a hidden ion current, every player aboard her then **discovers** it as if they had flown
  in (the R6 change to ADR-0109). `sensors.anomaly_detection=false` turns that off.

The pass runs every 20 ticks over at most 64 ships and 64 nearest objects a ship. The log is capped at 512 rows a ship
and 131,072 in all (a row past a cap is refused and counted, never evicting), and saved in
`<world>/voidcraft/navigation/space-survey.dat`: a newer schema is kept byte for byte with saves refused that run, a
corrupt file is set aside as `.unreadable`. No sensor reads into or out of the warp corridor; a ship in warp only
surveys the end of her lane from the charts, and the file (schema 2) keeps those finds and that survey too
([ADR-0193](decisions/0193-surveying-the-destination-during-warp.md)). `/voidcraftdev inspect
survey <ship>` prints the log (see [`dev-commands.md`](dev-commands.md)); Lumen reads it with `survey_log`.

`config/voidcraft-sensors.properties` holds the operator's switches: `sensors.anomaly_detection`,
`sensors.survey_from_afar` and `sensors.cross_system` (`true` or `false`; all on when the file is missing; a bad file
turns scanning in space off and says why at boot). `-Dvoidcraft.sensors.space=off` turns it all off.

## What a player is told

A client is told, for each object, a **unit direction, an apparent size, a level of detail, a kind and an
appearance** and nothing else. There is no coordinate in the packet and no channel for a client to ask for one. **What each
player is told is decided on the server, per player, before the sky is built** (slice 3): a hidden anomaly only to a player who
has discovered it, a vessel only within the naked-eye range and never to the crew aboard it.

- A **region is one entry** while you are outside it. Every point of a horizontal disc is
  `normalize(u + tan(a) * r * (cos t, 0, sin t))`, with `u` the direction to its centre and `a` its angular radius,
  so the client draws the dust from those two numbers and the region's key alone. Inside the disc it is replaced by
  its individual objects.
- **Individual objects** are told about within their type's `individual_range_m`, nearest cells first (ring by
  ring, across every distribution at once, so no distribution is starved by another), and the list is cut to
  `projected_per_observer`, largest apparent size first, with the count dropped disclosed.
- A new sky is sent when the registry or content changes, when the refresh interval (2 s) passes, and when you
  have moved 32 m since the last one. **A discovery is sent at once**, because each player has a visibility version in the
  resend key, and a ship you step aboard or off drops or restores its entry within the 10-tick gap. A vessel becoming tracked or
  untracked changes the content revision for every observer, so each is sent one extra sky then, however far they are. **These timings were measured in slice 4** against
  ADR-0003's network budget (8 KiB/s mean, 16 KiB per tick) and stay: a client flying through the Cradle was sent 2.05 KB/s
  on the reference server (69 m/s in 100 m jumps) and 3.3 KB/s in the benchmark at a true 100 m/s (3.98 KB/s through the densest belt
  the format allows), and at most 2.9 KB in a tick on the server and 3.6 KB in the benchmark.
- Each player also has a **byte budget** for their sky, about 4.9 KB/s with a burst of one full sky, which is what
  keeps a fast ship in a dense field inside that mean. A resend the budget cannot pay for waits (up to about 3.5
  seconds at the very worst) and is retried; a small sky never notices it. Stepping out of the dimension and back
  does not refill it; only a disconnect does.

## Diagnostics

All behind `-Dvoidcraft.devCommands=true` and permission level 4; see [`dev-commands.md`](dev-commands.md). Slice 3 adds
`space discoveries [player]` (who has discovered what, what the shared durable cap has refused and how full it is) and
`space vessels [bind <key> <ship> | unbind <key>]` (each declared vessel, its binding and whether its ship resolves; each bound
key that is no longer declared; the counts). Their lines are fixed shapes that the live proof's oracle parses and a test pins.

```
> /voidcraftdev space content status
space content: types=4 regions=9 distributions=10 curated=4 addressable=21023 generation=2 procedural=on fingerprint=ec0edee47170d418 revision=1
Voidcraft space band: generation=2 y=-384..639 (1024 m) dimension y=-384..639 fits=true
space content cache: cells=0/8192 hits=0 misses=0 hitRate=0.000 lastCellsVisited=0 cellCapHits=0
operator file: voidcraft-space-content/voidcraft/space-content.json (none)

> /voidcraftdev space objects near 4000 500
65 object(s) within 4000 m of (150000.5, 128.5, 0.5), nearest first, at most 500
voidcraft:first_rock asteroid 360.6 m 0.066466 rad lod=NEAR_FIELD curated; told to this observer
voidcraft:cradle_current anomaly 400.0 m 0.235545 rad lod=NEAR_FIELD curated; hidden: told only to a player who has entered its field
voidcraft:cradle_wreck derelict 472.2 m 0.046556 rad lod=NEAR_FIELD curated; told to this observer
voidcraft:cradle_rocks/g2/293.0.1 asteroid 474.2 m 0.056880 rad lod=NEAR_FIELD told to this observer
...
```

The next three commands are the slice 2 ones, captured verbatim from `scripts/space-realization-smoke.sh` runs on a
generation 2 world: the `space activity` block from the Issue #415 run, with a client standing 230 m from the station after
visiting the station, a rock on the way, the landmark rock and the wreck (the station is held by hysteresis only, and the
others have been let go or are being), and `verify` and `inspect` from slice 2's run:

```
> /voidcraftdev space activity
space activity: tick=2000 held=2/32 deferred=0 chunks=52/512 records=4/65536 realized=4 modified=0 unappliedGenerations=0
space placer: backlog=0 budget=2048 maxPerTick=2048 placed=87121 examined=603407 renewalSets=123
space causes: PLAYER_RANGE=5 HULL_RANGE=0 GRACE=4 HYSTERESIS=1 CAP_DEFERRED=0 CAP_EVICTED=0 BUDGET_BACKLOG=0 CHUNKS_NOT_RESIDENT=23 STATE_CAP=0 RESTORED_FROM_SAVE=0 ADMISSION_REFUSED=0 OCCUPIED=0 BAND_NOT_IN_DIMENSION=0 TRANSPORT_DESTINATION=0
  voidcraft:cradle_station station ACTIVE HYSTERESIS since=1861 chunks=36 resident=36 realized=true modified=false job=- : already verified this run
  voidcraft:cradle_wreck derelict RELEASING GRACE since=1861 chunks=16 resident=16 realized=true modified=false job=- : nothing within the release range
space events: 16 recent
  601 voidcraft:cradle_station DISTANT->ACTIVATING PLAYER_RANGE realizing
  620 voidcraft:cradle_station ACTIVATING->ACTIVE PLAYER_RANGE its blocks are in the world
  921 voidcraft:cradle_rocks/g2/294.0.0 DISTANT->ACTIVATING PLAYER_RANGE realizing
  948 voidcraft:cradle_rocks/g2/294.0.0 ACTIVATING->ACTIVE PLAYER_RANGE its blocks are in the world
  1161 voidcraft:cradle_rocks/g2/294.0.0 ACTIVE->RELEASING GRACE nothing within the release range
  1161 voidcraft:cradle_station ACTIVE->RELEASING GRACE nothing within the release range
  1161 voidcraft:first_rock DISTANT->ACTIVATING PLAYER_RANGE realizing
  1181 voidcraft:first_rock ACTIVATING->ACTIVE PLAYER_RANGE its blocks are in the world
  1361 voidcraft:cradle_rocks/g2/294.0.0 RELEASING->DISTANT GRACE the grace ended
  1361 voidcraft:cradle_station RELEASING->DISTANT GRACE the grace ended
  1481 voidcraft:first_rock ACTIVE->RELEASING GRACE nothing within the release range
  1481 voidcraft:cradle_wreck DISTANT->ACTIVATING PLAYER_RANGE realizing
  1495 voidcraft:cradle_wreck ACTIVATING->ACTIVE PLAYER_RANGE its blocks are in the world
  1681 voidcraft:first_rock RELEASING->DISTANT GRACE the grace ended
  1861 voidcraft:cradle_wreck ACTIVE->RELEASING GRACE nothing within the release range
  1861 voidcraft:cradle_station DISTANT->ACTIVE PLAYER_RANGE already verified this run

> /voidcraftdev space objects verify voidcraft:cradle_station
space verify voidcraft:cradle_station: expected=9016 present=9016 missing=0 unloaded=0 realized=true modified=false

> /voidcraftdev space objects inspect voidcraft:cradle_wreck
object voidcraft:cradle_wreck: derelict of type voidcraft:wreck, curated, centre (149600.5, 150.5, 250.5), radius 22 m, seed -7920296612331263011, sector sector(0,0,0)
  from you: 149600.9 m away, 0.000147 rad, level of detail IMPOSTOR, individual range 6000 m
  activation: ACTIVE (PLAYER_RANGE) since tick 1383, 16 chunks: its blocks are in the world
  chest at (149617, 149, 252): 4 stacks: 8 x voidcraft:emergency_cable, 9 x voidcraft:hull_plating, 1 x voidcraft:component_parts, 2 x voidcraft:fire_suppressant
  chest at (149606, 149, 234): 3 stacks: 1 x voidcraft:fire_suppressant, 1 x voidcraft:console_parts, 4 x voidcraft:component_parts
  record: realized, built at radius 22 m, seed -7920296612331263011, centre block (149600, 150, 250)
```

(`from you` is measured from the console's own position, the origin, which is why it reads 149,600 m.)

How to read it. `chunks` is how many chunks the object keeps loaded and `resident` how many of them were loaded when
its tickets were last renewed (a held object reading `resident` below `chunks` for longer than a second is one the
tickets are not keeping, and `CHUNKS_NOT_RESIDENT` counts the ticks a build waited for that: 23 here, while the four
objects were built one after another). `maxPerTick` is the most blocks the placer wrote in any one tick and is never
above `budget`. `since` is the server tick the object entered its current state, so the station's `since=1861` is when
it was re-admitted, and its cause changed from `PLAYER_RANGE` to `HYSTERESIS` without leaving `ACTIVE`; it was
`already verified this run`, so no job ran. `expected` in `verify` is the number of blocks the blueprint places,
`present` how many of them stand where they should, and `unloaded` how many were in a chunk nobody holds (so nothing
could be said of them): run `verify` while a player is near, or the count is the whole object.

That `status` and `near` output was captured from a real dedicated server by `scripts/space-content-smoke.sh` (see
[`verification/issue-38-space-content/`](../verification/issue-38-space-content/README.md)). The rocks and their keys
depend on the world's random seed: a fresh world places them differently, but the same world places them identically
after every restart, which that run asserts. The cache line reads zero here, after the `objects near` above, because
asking a diagnostic is not a query: `cells`, `hits` and `misses` move when players' skies are built, not when you
look.

The slice 3 commands, captured verbatim from `scripts/space-discovery-smoke.sh`'s fresh-world stage with two real clients
(A has entered the ion current's field and B has not yet; later the operator's `vessels` declaration is bound to a fixture
ship built in the space dimension). Player numbers are the actor keys the server derives from a player's UUID:

```
> /voidcraftdev space objects inspect voidcraft:cradle_current
object voidcraft:cradle_current: anomaly of type voidcraft:ion_current, curated, centre (150000.5, 128.5, 400.5), radius 96 m, seed 3183913463945255327, sector sector(0,0,0)
  from you: 150001.2 m away, 0.000640 rad, level of detail IMPOSTOR, individual range 8000 m
  field: radius 96 m, pushes weightless players at 0.30 m/s^2 along (0.976, 0, 0.217), a pure function of its seed
  hidden until a player enters its field; discovered by 0 player(s)

> /voidcraftdev space objects near 1000 50        (from an observer 400 m from the field's centre, who has discovered nothing)
5 object(s) within 1000 m of (150000.5, 128.5, 800.5), nearest first, at most 50
voidcraft:cradle_current anomaly 400.0 m 0.235545 rad lod=NEAR_FIELD curated; hidden: told only to a player who has entered its field
...

> /voidcraftdev space discoveries
space discoveries: records=2 players=2 noLongerDeclared=0 refusedAtCap=0 durable=3/65536
  SpaceWitnessB (actor#2701918933873917070): 1 discovered
  SpaceWitnessA (actor#3876428605296036982): 1 discovered

> /voidcraftdev space discoveries SpaceWitnessA
space discoveries: records=1 players=1 noLongerDeclared=0 refusedAtCap=0 durable=1/65536
  SpaceWitnessA (actor#3876428605296036982) discovered voidcraft:cradle_current

> /voidcraftdev space vessels bind voidcraft:harness_vessel 1
bound voidcraft:harness_vessel to ship#1

> /voidcraftdev space vessels
space vessels: declared=1 bound=1 tracked=1 outsideEnvelope=0 nakedEyeRange=20000
  voidcraft:harness_vessel declared ship#1 resolves at (1000000.5, 128.5, 1000000.5) extent radius 5.0 m
```

How to read it. `durable=3/65536` is the shared cap in use: two discoveries and one vessel binding (the second call printed
`durable=1/65536`, taken when only one discovery existed). Players are listed in actor-key order. A discovery names the object
whether or not its player is online; a name is shown for an online player only. `extent radius` is half the diagonal of the
ship's block extent (a 7 by 1 by 7 plate is 5.0 m), and the position is the middle of that extent, in world metres.

## The default pack, and why its coordinates are where they are

- **Sol and four planets** at the real orbital radii, compressed 1:100,000, with Kepler-scaled periods against
  Earth's 240,000 ticks (ten Minecraft days; Earth turns once a Minecraft day, ADR-0126 Amendment 1). Jupiter and beyond lie outside the 6,500 km envelope at that scale and are omitted.
- **The Cradle Field**: a 3 km disc at `(150000, 0)`, about 53 rocks, about two wrecks (`voidcraft:cradle_wrecks`, a
  `voidcraft:wreck` distribution of density 0.02), the landmark `voidcraft:first_rock`, a station
  `voidcraft:cradle_station` (radius 40, at `(150700, 140, 150)`), a wreck `voidcraft:cradle_wreck` (radius 22, at
  `(149600, 150, 250)`) and, since slice 3, the ion current `voidcraft:cradle_current` (radius 96, at `(150000, 128, 400)`).
  They are examples of the three block-built classes and of an anomaly, not a claim about the game's eventual density.
  150 km is chosen because the Sun's projected disc has a world radius of 6,960 m at the origin, so content near
  the origin lies inside or against it, and because the Issue #37 live run's "near Sol" rung used 100 to 200 km, so
  this keeps the same geometry as that evidence. **It is a ship-scale distance and is not reachable by a player
  drifting at 3 m/s** (about 13.9 hours). An Endeavour's main engines give about 4 m/s^2, which makes it minutes of
  flight in principle, but no cruise speed over that distance has been measured here, so none is claimed. The live proofs
  reach it by a dev teleport (`/execute in voidcraft:space run tp @s 150000.5 128.5 520.5` lands a player 120 m from the ion
  current's centre, outside its field). **Slices 2 and 3 add no nearer test field**: nothing in the pack is reachable on foot,
  so a nearer field would test nothing the teleport does not.
- **Eight belt segments**, 25 km discs 3,600 km from the origin at 45 degree steps, about 2,621 rocks each.

## Honest gaps

- **The ion current pushes players only.** A hull is not affected (hull forces go through the Ship API, and no issue has asked).
  There is one anomaly class, one effect and one instance; a second effect is a new class.
- **A discovery is entering the field, nothing more.** There is no scan, no map and no way to tell another player.
  Discovery does not depend on game mode, so an operator who flies a spectator through the field has discovered it.
- **A vessel's binding to a ship that already exists is made by an operator command or a harness**; a spawned vessel binds
  itself. `space vessels bind` takes the key as a resource location (a colon and `[a-z0-9_./-]` only), so a declared
  vessel key outside that set can be tracked but not bound by command.
- **The push of a player at rest starts about three seconds after they let go**, because the drift check takes a player's line
  only when they have moved for a full 20-tick window (ADR-0107's own rule). A teleported player is pushed at once.
- **Each tracked-set change resends every observer's sky once**, near or far, because the content revision is global.
- **Planets have no surface** (ADR-0126). They are drawn as cubes with surfaces, clouds, atmospheres and rings at a visual
  radius, but flying into one lands nowhere: the client says so once, and the server knows nothing of it (#39, #41). Close
  orbit is a chase at today's orbital clock (Earth's orbit is about 0.78 km/s in world terms).
- **A region's dust is a thin sheet, though its rocks fill the band.** The wire carries a direction and an angle and
  deliberately no radius or distance, so the client cannot derive a thickness: seen from beside the slab, the dust is
  a line and the rocks scatter a few degrees above and below it (`verification/issue-38-space-content/pr1/rim.png`).
  Giving the sheet the slab's thickness would need a deliberate disclosure decision.
- **One change of the dimension's height is guarded, not prevented.** Rolling the dimension type back to 384 m loses every
  block outside y -64 to 319 (a ship built after the change survives it, because growth was symmetric about y 128 and a ship's shipyard is centred there; ADR-0113 D2 and D6), and a test fails if a change would silently misread saved
  heightmaps (D5). A region's dust sheet stays one flat sheet at y 128 while generation 2's rocks fill 1,024 m.
- **A spawned vessel is a hull and nothing else.** It has no crew, no power, no cargo and no initial velocity, and `facing` is a
  quarter turn about the vertical; a capital hull (over 25,000 blocks) is a build of its own.
- **Despawn is a developer command**, like every space operation today; a production verb is a follow-up if the owner wants one.
- **A body cannot be removed from an existing world** by editing a file (see above).
- **A small body can be drawn over a larger one it is not in front of.** The wire carries no distance, so the
  client draws bodies largest first and a distant small planet in line with the Sun is painted over its disc. Sending
  the order from the server would disclose a rank, and that is a disclosure decision for a later slice.
- **A client and a server on different versions of the mod cannot read each other's sky** (the wire is version 4).
  The client logs one line per connection saying so and draws only its own stars.
- **What slice 4 measured, and what it did not** (ADR-0109, "Slice 4 as built"). Measured, and kept: the resend timings, 32 active
  objects, 2,048 blocks a tick, 512 ticketed chunks, 65,536 records, the activation range and grace's release, and the cell cache.
  Measured, and changed: the spawned-vessel cap. **Not measured, and so only as approved**: the ion current's 0.3 m/s^2 and 96 m
  (fixed for the default instance), the 20,000 m naked-eye range with an observer in range of 32 vessels, the vessel pose pass every 5 ticks, the
  glow's look, and the vessel build's own cost per block. What the measurement leaves open is listed there as owner questions:
  **a rock of 24 m holds 16 chunks, so 32 of them are exactly the 512 ticketed chunks, and a larger object meets the chunk cap
  first**; and while the placer works the space step costs 5.1 ms at p50 and 6.4 ms at p95 a tick at 2,048 blocks a tick (about
  2.5 µs a block), over the 2 ms that holds at rest.
- **Two objects can overlap.** Procedural objects are placed independently; building is air only, so which block is where
  in the overlap depends on which was built first.
- **A client's render distance is not known to the server's sky.** The glyph is hidden within the activation range, so a
  client whose render distance is below it (its own and the server's view distance both count) sees neither the glyph nor
  the blocks in the band between.
- **A built object's position cannot be edited.** Its record is authoritative: changing a curated object's `at` leaves it
  where it was built, as blocks nothing offers any more. A change of height from an edited radius range is followed.
- **A reload does not change an object that is already held.** A changed `activation_range_m` applies to the objects
  admitted after it, and an object keeps its type's class for as long as it is held. Changing a type's `class` after
  objects of it were built is not supported: an object recorded at a radius below the new class's minimum is refused
  visibly (`ADMISSION_REFUSED`, the others carry on), but one whose radius is still valid is built to the new class's
  blueprint, air only, around what stands, because the record holds no class; retire the type and add a new one.
- **Only a player's break or use of a block sets `modified`.** An explosion, a piston or a command does not.
- **A crash can still cost a touched object some blocks.** A chunk in which the object has fewer than 32 blocks is never
  judged lost, so a sliver a crash loses stays lost; a chunk with any block of the object standing is never refilled, so a
  chunk the autosave wrote half refilled (an object still being built when it ran, then touched, then a crash) is taken for the
  player's work, and so is one left half refilled by a clean stop in the middle of a repair (a release inside one run is
  remembered and finished). An untouched object is verified and rebuilt whole at its next activation. A player who
  deliberately mines out every block of an object that lies in one chunk (of 32 or more) gets that chunk back after a
  restart.
- **A hull's size is not known to the server**, so no block is placed within an assumed 64 m cube round its anchor (a 40 m
  half-extent plus 24 m for a hull moving at 24 m/s), and a hull's anchor is read once a second, so it is up to 1 s old.
  A player's position is the current tick's, for every player in the dimension.
- **A hull parked near an object that still has blocks to write holds it unfinished.** The cube is 129 blocks across
  (about 2.1 million cells; a player's is 7 across): while the hull stays within 64 m of such a block the object stays
  `ACTIVATING` with cause `OCCUPIED`, the glyph is drawn beside the blocks that stand, and those blocks wait until the
  hull leaves. It happens to an object the hull arrived at while it was still being built, and to blocks an explosion
  took (explosions do not mark an object touched) that the check after a restart finds. An object that is built is not
  held.
- **A hull's trigger is proved by in-process tests, not live**, because a hull cannot be spawned in production.
- **The dimension is dark** (ambient light 0): realized objects are readable against the stars but dim, and only lit panels
  and windows glow.
- **Frame times from a software rasteriser mean nothing for a player's hardware**, and are labelled as such
  wherever they appear.
