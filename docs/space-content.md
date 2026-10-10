# Space content

What `voidcraft:space` holds, how an operator changes it, and how a player is told about it. The design is
[ADR-0109](decisions/0109-space-content-framework.md); this page is the practical side. It describes **slices 1 and 2**
of Issue #38. Content is *projected* to players (a starfield, Sol and its planets, asteroid regions as dust, individual
asteroids, stations and wrecks as you near them), and, since slice 2, **made real**: when a player or a hull comes near an
object it is built from blocks, kept loaded while something is near, remembered across restarts, and shown to clients as
`SIMULATED` so they stop drawing its sky glyph. Anomalies, vessels and discovery are slice 3.

## Where content comes from

Two sources are laid over each other on every server start:

1. **The default pack**, inside the jar: Sol, its planets, the Cradle Field, eight belt segments, a landmark rock, a
   station and a wreck.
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
     "appearance": "station_steel", "individual_range_m": 8000, "activation_range_m": 250}
  ],
  "regions": [{"id": "voidcraft:cradle", "centre": [150000, 0], "radius_m": 3000}],
  "distributions": [
    {"id": "voidcraft:cradle_rocks", "region": "voidcraft:cradle", "type": "voidcraft:rock",
     "density_milli": 500, "slots": 2, "salt": 11}
  ],
  "curated": [{"id": "voidcraft:first_rock", "type": "voidcraft:rock", "at": [150300, 128, -200], "radius_m": 24}],
  "tuning": {"density_multiplier_permille": 1000, "disabled_types": []},
  "limits": {"max_addressable_objects": 100000, "projected_per_observer": 64,
             "planned_cell_cache": 8192, "cells_per_query": 4096,
             "max_active_objects": 32, "realization_blocks_per_tick": 2048, "activation_range_m": 192,
             "ticketed_chunks": 512, "durable_state_records": 65536}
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
| type | `class` | `asteroid`, `station` or `derelict`. All three are built from blocks when something comes near (see below). |
| type | `min_radius_m`, `max_radius_m` | 1 to 320 in a generation 2 world and 1 to 128 in a generation 1 world (one created before the dimension grew), so a block-built object always fits its world's band; the server refuses a type over its world's ceiling and names it. A `station` or `derelict` needs a minimum of at least **16**: its ring, spokes and hub need the room. A type below that is dropped and named. |
| type | `activation_range_m` | Optional. How near a player must be to the object's edge to activate it, 1 to 512; without it the `limits.activation_range_m` default (192) applies. A hull's range is this plus 128 m. |
| type | `individual_range_m` | How near an observer must be to be told about one object of this type individually: 64 to 20,000. Beyond it, only the region's dust. |
| region | `centre`, `radius_m` | A flat disc: `[x, z]` in world metres, radius 1 to 200,000. It lies in the build slab's plane. |
| distribution | `id` | **At most 24 characters of path**, because the id prefixes every object it places and a replicable key is at most 64. |
| distribution | `density_milli`, `slots` | Expected objects per 512 m cell in thousandths (1 to 4,000), over 1 to 8 slots; a slot holds at most one object, so `density_milli` is at most `slots` times 1,000. |
| distribution | `salt` | Separates this distribution's pattern from every other's. |
| curated | `at`, `radius_m` | `[x, y, z]` in world metres, which must keep the object inside the world's band (`y` from the band's minimum `+ radius + 4` up to the first `y` above the band `- radius - 4`, inclusive at both ends: generation 2 is `-384 + radius + 4` to `640 - radius - 4`, so a 1 m rock may sit at y 635 and not at 636, and generation 1 is `-64 + radius + 4` to `320 - radius - 4`; the refusal names the band); radius 1 to 320 (128 in generation 1), and at least 16 for a station or derelict (the catalog refuses a smaller one, `RADIUS_BELOW_CLASS_MINIMUM`). **Once an object has been built, its position cannot be changed by editing this file**: it stays where it was built (see "Honest gaps"). Remove it and add a new key. |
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
| `max_active_objects` | 32 | 64 |
| `realization_blocks_per_tick` | 2,048 | 4,096 |
| `activation_range_m` | 192 | 512 |
| `ticketed_chunks` | 512 | 2,048 |
| `durable_state_records` | 65,536 | 262,144 |

The invariants are not configurable: work is bounded and incremental, there is no all-block-per-tick scan,
identity is stable, and no coordinate ever reaches a client.

**What refuses at each new cap.** None of them clamps; each is a refusal you can see.

| Cap | At the cap | Where it shows |
|---|---|---|
| `max_active_objects` | A new activation is **deferred**, nearest first and then by key, with the cause `CAP_DEFERRED`; an object held only by hysteresis or grace may be evicted for it (`CAP_EVICTED`), and one a player or hull is at never is. | `space activity`, one `WARN` in the log per deferral episode (it ends when nothing is within the object's release range) |
| `ticketed_chunks` | The same, for an object whose footprint does not fit; if evicting every unprotected object still would not make room, nothing is evicted. | the deferral's detail names the chunks it needs |
| `realization_blocks_per_tick` | The placer writes no more in a tick and examines at most 8 times as many cells; objects wait their turn (`BUDGET_BACKLOG`). | `space placer: maxPerTick` against `budget` |
| `durable_state_records` | An object with no record **defers with `STATE_CAP`**; every object that has a record still activates. A file that already holds more is kept whole. | `space activity`, one `WARN` |
| `activation_range_m` | A value past 512 falls back to 192 with a warning in the reload reply and the log. | reload reply |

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
space content: types=3 regions=9 distributions=10 curated=3 addressable=21023 generation=2 procedural=on fingerprint=706fe679eb99de9d revision=1
Voidcraft space band: generation=2 y=-384..639 (1024 m) dimension y=-384..639 fits=true
space content cache: cells=0/8192 hits=0 misses=0 hitRate=0.000 lastCellsVisited=0 cellCapHits=0
operator file: voidcraft-space-content/voidcraft/space-content.json (none)

> /voidcraftdev space objects near 4000 500
51 object(s) within 4000 m of (150000.5, 128.5, 0.5), nearest first, at most 500
voidcraft:cradle_rocks/g2/292.0.1 asteroid 333.9 m 0.038918 rad lod=NEAR_FIELD told to this observer
voidcraft:first_rock asteroid 360.6 m 0.066466 rad lod=NEAR_FIELD curated; told to this observer
voidcraft:cradle_rocks/g2/292.0.0 asteroid 419.2 m 0.073819 rad lod=NEAR_FIELD told to this observer
voidcraft:cradle_wreck derelict 472.2 m 0.046556 rad lod=NEAR_FIELD curated; told to this observer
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
space causes: PLAYER_RANGE=5 HULL_RANGE=0 GRACE=4 HYSTERESIS=1 CAP_DEFERRED=0 CAP_EVICTED=0 BUDGET_BACKLOG=0 CHUNKS_NOT_RESIDENT=23 STATE_CAP=0 RESTORED_FROM_SAVE=0 ADMISSION_REFUSED=0 OCCUPIED=0 BAND_NOT_IN_DIMENSION=0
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

## The default pack, and why its coordinates are where they are

- **Sol and four planets** at the real orbital radii, compressed 1:100,000, with Kepler-scaled periods against
  Earth's 24,000 ticks. Jupiter and beyond lie outside the 6,500 km envelope at that scale and are omitted.
- **The Cradle Field**: a 3 km disc at `(150000, 0)`, about 53 rocks, about two wrecks (`voidcraft:cradle_wrecks`, a
  `voidcraft:wreck` distribution of density 0.02), the landmark `voidcraft:first_rock`, a station
  `voidcraft:cradle_station` (radius 40, at `(150700, 140, 150)`) and a wreck `voidcraft:cradle_wreck` (radius 22, at
  `(149600, 150, 250)`). They are examples of the three block-built classes, not a claim about the game's eventual density.
  150 km is chosen because the Sun's projected disc has a world radius of 6,960 m at the origin, so content near
  the origin lies inside or against it, and because the Issue #37 live run's "near Sol" rung used 100 to 200 km, so
  this keeps the same geometry as that evidence. **It is a ship-scale distance and is not reachable by a player
  drifting at 3 m/s** (about 13.9 hours). An Endeavour's main engines give about 4 m/s^2, which makes it minutes of
  flight in principle, but no cruise speed over that distance has been measured here, so none is claimed. The live proofs
  reach it by a dev teleport. **Slice 2 adds no nearer test field**: nothing in the pack is reachable on foot, so a nearer
  field would test nothing the teleport does not.
- **Eight belt segments**, 25 km discs 3,600 km from the origin at 45 degree steps, about 2,621 rocks each.

## Honest gaps

- **The ion-current anomaly, vessels, discovery and per-player visibility are slice 3.** A realized object is
  not yet discovered by anyone.
- **Planets are placeholders** (a lit disc), not the detailed planets of Issue #40.
- **A region's dust is a thin sheet, though its rocks fill the band.** The wire carries a direction and an angle and
  deliberately no radius or distance, so the client cannot derive a thickness: seen from beside the slab, the dust is
  a line and the rocks scatter a few degrees above and below it (`verification/issue-38-space-content/pr1/rim.png`).
  Giving the sheet the slab's thickness would need a deliberate disclosure decision.
- **One change of the dimension's height is guarded, not prevented.** Rolling the dimension type back to 384 m loses every
  block outside y -64 to 319 (a ship built after the change survives it, because growth was symmetric about y 128 and a ship's shipyard is centred there; ADR-0113 D2 and D6), and a test fails if a change would silently misread saved
  heightmaps (D5). A region's dust sheet stays one flat sheet at y 128 while generation 2's rocks fill 1,024 m.
- **Vessels cannot be spawned in production**, only tracked; spawning is a follow-up.
- **A body cannot be removed from an existing world** by editing a file (see above).
- **A small body can be drawn over a larger one it is not in front of.** The wire carries no distance, so the
  client draws bodies largest first and a distant small planet in line with the Sun is painted over its disc. Sending
  the order from the server would disclose a rank, and that is a disclosure decision for a later slice.
- **A client and a server on different versions of the mod cannot read each other's sky** (the wire is version 3).
  The client logs one line per connection saying so and draws only its own stars.
- **The resend timings, the object-count caps and every activation value are provisional** until slice 4's measurements:
  192 m, 256 m, the 10 s grace, 320 m, 32 active objects, 2,048 blocks a tick, 512 ticketed chunks and 65,536 records.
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
