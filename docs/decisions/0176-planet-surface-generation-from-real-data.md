# ADR-0176: Planet surface generation from real data, Luna and Mars first

- **Status:** **Proposed**, 2026-11-28, for the owner's review in the pull request that implements its first slice.
- **Owner direction (2026-11-28):** "I want Sol to be like real Sol. I want Mars to really feel like Mars." Fictional
  planets "can be whatever". Gravity should differ per world. Mars and the Moon come first, and an Endeavour-size ship
  must be able to land on both.
- **Owning issue:** [#859](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/859) (PG1), in the Planets epic [#856](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/856); gravity is the Gravity epic [#863](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/863).
- **Builds on:** [ADR-0163](0163-planet-orbit-and-surface-transitions.md) (a surface world per planet, six face
  charts at one block per surface metre), [ADR-0170](0170-production-planet-handoff.md) (the production handoff),
  [ADR-0168](0168-planet-category-visuals-lod-and-diagnostics.md) (planet visuals), and ADR-0025 (the space
  dimension). Keeps ADR-0002: nothing here names a Valkyrien Skies type outside the adapter.
- **Plan:** the Survival progression plan's "Planet generation" section (owner-approved draft, 2026-11-28).

## Context

Only Earth is bound to a surface today, and Earth's surface is the existing Overworld. ADR-0163 says another planet
gets its own surface dimension under the same contract, but nothing generates one. Four facts shape the decision:

1. **Earth's binding fixes the scale.** Earth is drawn with a 145 km half-extent (ADR-0126) for a real radius of
   6,371 km: a factor of 43.94. A surface world is one block per surface metre on six `2R`-wide charts.
2. **The space pack does not draw the Moon or Mars at that scale.** `default-pack.json` gives Luna a visual radius of
   1.0 km and Mars 90 km. At Earth's factor they are 39.5 km and 77.1 km. A binding's `R` must equal the drawn
   half-extent, or a ship over a spot in space lands somewhere else.
3. **The flight bands are Earth's.** `PlanetApproach` uses fixed heights: capture 46,400 m, low orbit 23,200 m,
   surface below 512 m. Olympus Mons alone stands 482 m above the Mars datum at this scale, so the surface band must be
   per binding.
4. **Real data exists and is reachable.** NASA's Planetary Data System serves MOLA (Mars) and LOLA (Moon) laser
   altimetry. Checked from the development container on 2026-11-28:
   - MOLA MEGDR 32 px/° (one 132.7 MB file), 64 px/° (4 files, about 530 MB), 128 px/° (16 files, 2.08 GB);
   - LOLA LDEM 16 px/° (33.2 MB), 64 px/° (530.8 MB), 128 px/° (2.12 GB).

   PDS data carries no use restriction. USGS geologic maps of Mars and the Moon are public domain.

Valkyrien Skies 2.4.11 already reads gravity per dimension from `vs_dimension_parameters` data, which Voidcraft uses
for zero-gravity space (`DimensionGravity`). Minecraft 1.20.1 has no per-entity gravity attribute.

## Decision

### D1. One scale for every Sol body: Earth's

Every Sol body uses Earth's factor `k = 6,371,000 / 145,000` both horizontally and vertically:

| Body | Real radius | Binding `R` | Face width | Relief (blocks) | World `min_y` / height |
|---|---|---|---|---|---|
| Luna | 1,737.4 km | 39,542 m | 79.1 km | −208 to +246 | −256 / 640 |
| Mars | 3,389.5 km | 77,143 m | 154.3 km | −187 to +483 | −256 / 1,024 |

Each planet profile has a vertical exaggeration, default 1.0. The space pack's visual radii for Luna and Mars change
to `R` so space and surface agree. A real-scale Moon is drawn larger in the sky than today.

### D2. Body axes, latitude, longitude and a landmark rotation

Body +Y is the spin axis and points north. A body direction `d` has latitude `asin(d.y)` and body longitude
`atan2(−d.z, d.x)`, east positive, so the planet's own spin about +Y carries the surface east. Each profile adds a
fixed longitude offset, chosen so the most important places sit near face centres, where the cube mapping does not
stretch:

- **Mars** (offset 226.2°): +X is centred on Olympus Mons's meridian, so the volcano (18.65° N) sits a third of the
  way from the face centre to its north edge, where stretching is under 12%. The equatorial faces at 316.2°, 46.2° and
  136.2° hold Valles Marineris, the Jezero side and Gale. The polar faces hold the ice caps.
- **Luna** (offset 0°): one face centred on the near side, Earth-facing; −Y centred on the south pole and Shackleton.

A chart point `(face, u, v)` maps to the body direction `normalize(R·normal + u·U + v·V)`, using `CubeFace`'s bases.
This is the exact inverse of `PlanetTransforms.addressOf`. Terrain stretches by up to 1.3× near face edges and about
1.7× at corners; the landmark rotation keeps the places players come to see out of those areas.

### D3. Terrain data: built offline, read only by the server

`tools/planet-terrain/` builds a terrain set from a manifest that pins every source URL, its SHA-256, its licence and
its resolution. The tool reprojects the equirectangular grid onto the six faces with bilinear filtering and writes:

- `terrain.json`: body, datasets, face size, height unit, datum and longitude offset, and `terrain.properties`, the
  same header as flat `key=value` pairs, which the server reads (the plain-Java modules carry no JSON library);
- `heights/<face>.bin`: signed 16-bit metres above the body's reference surface, big-endian, row-major (rows along
  chart v, columns along chart u, sample centres at `(k + 0.5) / N`), each face `N × N` samples (4,096 by default);
- `materials/<face>.bin`: one byte a sample, a profile's material class.

A server reads a terrain set from `<world>/voidcraft/terrain/<body>/`, then `config/voidcraft/terrain/<body>/`.
Players' clients never need it, because terrain arrives as chunks. **Without a terrain set the generator still runs**:
it uses the profile's procedural base, logs one line saying which file is missing, and stays deterministic. The jar
stays small, and tests and development worlds need no 500 MB download.

### D4. One data-driven chunk generator

`voidcraft:planet` is a chunk generator configured by a planet profile id. For each column:

1. The world `(x, z)` maps to `(face, u, v)` through the binding layout (home chart at `(0, 0)` for a generated
   world). Gutters and everything outside the atlas are empty.
2. Height = the terrain set sampled bicubically at the chart's body direction, in blocks, plus procedural detail:
   - small craters placed from a hashed grid with a power-law size distribution;
   - boulders, dunes and slope rubble scaled by local slope.

   Detail never moves a landmark: its amplitude is bounded below the data's own sample spacing.
3. Material layers come from the material class: regolith or dust over rock, ice where the class says so, bedrock at
   `min_y`.

The generator is pure over `(seed, profile, terrain set, x, z)`, so the same world always generates the same chunk.

### D5. Per-binding flight bands

The fixed Earth heights become a function of the binding:

- capture, low orbit and the insertion height scale with `R / 145,000`;
- the atmosphere band's top is the binding's drawn atmosphere, as for Earth (Mars: 30 per mille of `R`, 2,314 m);
- the surface band's top is `max(512, profile relief ceiling + 128)`.

| Body | `R` | Capture | Low orbit | Insertion | Atmosphere | Surface top |
|---|---|---|---|---|---|---|
| Earth | 145,000 | 46,400 | 23,200 | 44,000 | 5,800 | 512 |
| Mars | 77,143 | 24,686 | 12,343 | 23,409 | 2,314 | 611 |
| Luna | 39,542 | 12,653 | 6,327 | 11,999 | none | 512 |

Earth's bands are unchanged, and existing `PlanetApproachTest` goldens must still pass. An airless body (Luna) keeps
ADR-0163's three-band shape. Mars has a thin atmosphere, so it gets an atmosphere band.

### D5a. Luna is drawn smaller in space and mapped onto her full surface (owner decision: option 1)

Mars at 77,143 m fits its orbit and is drawn at exactly its binding's half-extent. Luna does not, and the space pack's
own clearance check (`VisualClearance`) proves it:

- **Too close to Earth:** within about 320 km of Earth's centre, a 1:44 Luna's 79 km cube (swept reach 68.5 km) meets
  Earth's drawn cube, whose corners reach 251 km. Earth's capture cube (191.4 km) also needs the Moon beyond about
  422 km in the worst orientation.
- **Too far from Earth:** beyond about 199 km, Luna's sweep reaches Venus's orbit (Earth's 1,496 km orbit, Venus's
  1,082 km, Venus's own 146 km reach).

No orbit satisfies both. The three choices were: (1) draw Luna smaller in space than on her surface and map a landing
proportionally; (2) move Venus inward, breaking real distances; (3) draw Earth smaller. **The owner chose option 1.**

- The space pack keeps Luna's 1 km half-extent and her orbit. Her surface world is generated at the full 1:44 scale,
  39,542 m, from LOLA data.
- A planet profile names its drawn half-extent (`drawnRadiusMetres`, 0 meaning its surface half-extent). Its binding
  keeps the surface half-extent, so the charts, bands, insertion height and rendezvous range are all the surface's.
- `PlanetTransforms` multiplies every space offset from the body's centre by the surface scale, surface over drawn
  (39.542 for Luna, exactly 1 for every other body) as it projects, and divides by it as it unprojects. A point 50 m
  above Luna's drawn face is 1,977 m above her surface face, and lands over the same point of the chart. A pilot keeps
  her own speed through an assisted capture; only positions and the coordinate derivative are rescaled.
- Autobind checks a body's drawn half-extent against its profile's `drawnRadius()`, not its surface half-extent.
- The space registry used to give a body a frame only when its orbit's parent was anchored. A moon's frame now adds
  its parent's analytic orbital velocity, recursively down to an anchored body, so Luna follows Earth.

The cost is honest: in space, Luna looks 1 km across and her bands are compressed 39.5 times, so a ship crosses her
upper-orbit band in seconds. Once in her world, everything is the real Moon at Earth's scale.

### D5b. Air

A planet profile names its open-air pressure: Luna 0 Pa, Mars about 610 Pa of carbon dioxide. Neither is breathable,
so the vacuum breathing rules that applied only in `voidcraft:space` (breathe only from a ship's compartments, no air
refill) apply on both surfaces, and a ship's vacuum-facing doors there see the profile's pressure. Players are not
weightless on a surface; only breathing changes. Suits and hazards beyond this are the Hazards epic's.

### D6. Gravity per world from one table

A planet profile names its surface gravity as a factor of Earth's (Luna 0.165, Mars 0.379). That one table produces
three things:

- the `vs_dimension_parameters` entry Valkyrien Skies reads for ships (factor × VS's 10 m/s²; a test checks the
  files against the table);
- `DimensionGravity`, so Helm weight support cancels the same gravity;
- the factor a living-entity mixin applies to Minecraft's 0.08 blocks/tick² on the server and on the client.

**Everything else that falls (2026-12-22).** Only living entities read the factor at first, so a dropped item, an arrow
or a boat fell on Luna as on Earth. Minecraft has no one place that applies gravity: each kind of entity takes its own
number off its own speed. Each of those numbers is now scaled by `PlanetEntityGravity.factor` (items, experience, TNT,
falling blocks, arrows, thrown things, boats, minecarts, fishing hooks and the rest), on both sides, so a client draws
the arc the server decides. The factor is 1 in every other world, `voidcraft:space` included.
`PlanetEntityGravityCoverageTest` reads the pinned game's classes and fails when a method that makes something fall
has no mixin.

Players get two caps:

- jump height is capped at 3 blocks on Luna and 2 blocks on Mars, by scaling jump speed until Minecraft's own
  per-tick integration (move, then subtract gravity, then multiply by 0.98) peaks at the cap; unscaled, a Luna jump
  would reach over 7 blocks;
- fall damage scales with gravity.

The client applies the same factor from the same bundled profile, so its movement prediction matches the server.

### D7. What this record does not decide

Seamless crossing between faces (plan PG7) is not decided here. Version 1 is a soft border. Also out of scope:

- day-length patches;
- sky effects beyond biome colours and Amendment 1 (blue sunsets, Phobos, Deimos, Earth's phases);
- weather of a planet's own, such as dust storms (Amendment 1 only keeps Earth's away);
- hazards;
- the outer moons.

Each has its own issue in the Planets, Sol and Hazards epics.

## Consequences

- A Luna or Mars world exists the first time the server starts with this build. It is generated on demand, chunk by
  chunk, and is identical on every server with the same seed and terrain set.
- Changing a terrain set or a profile after players have explored changes only chunks not yet generated. The binding
  is frozen (ADR-0163), so saved landing sites never move.
- Tall worlds cost more chunk sections than the Overworld. PG14 measures generation time and memory on the R710 before
  the worlds are opened to players.
- The data licences are recorded per dataset in the tool's manifest. A dataset with restrictive terms (some ESA
  products) is not used unless its terms are recorded and allow it.

## Alternatives considered

- **Procedural-only Sol.** Rejected: the owner asked for the real Sol, and real data costs one offline step.
- **Data inside the mod jar.** Rejected: 500 MB per planet in every player's download, when only the server needs it.
- **Spherical voxel planets.** Rejected by D-008 and ADR-0163.
- **Each planet at its own scale.** Rejected: sizes would stop comparing correctly, and Earth's binding already fixes
  one scale.

## Amendment 1 (2026-12-22): Earth's weather and sky stay on Earth

The owner saw it snow in space. Minecraft keeps one weather for the whole server and gives it to every world, at every
height, and Luna and Mars used the Overworld's sky effects. Each of these was a separate way for Earth's weather or sky
to show up elsewhere, and each was seen on a real server and client before it was changed
(`scripts/world-weather-smoke.sh`, [`verification/world-weather/`](../../verification/world-weather/README.md)).

**One rule, `WorldWeather`.** `voidcraft:space` and every planet surface with a profile have no weather. Every other
world keeps its own.

| Where | Change |
|---|---|
| `ServerLevelWeatherMixin` | A world with no weather starts dry and its weather cycle does not run. Before, Luna and Mars stormed with Earth, and a server started while it rained left space raining for good, so snow blocks formed there |
| `ServerLevelWeatherMixin` | Rain starting or stopping is sent to the players in that world, not to every player on the server |
| `LevelRendererWeatherMixin` | Rain, snow, their splashes and their sound thin out from 20 m below a world's build top to 80 m above it: y 300 to y 400 over Earth |
| `ServerLevelWeatherHeightMixin` | A ship above that gathers no snow layers and fills no cauldrons |
| `LevelRainHeightMixin` | Nothing above that is rained on either: a burning player burns on, and fires and campfires are not put out. Added on 2026-12-23: until then rain that nobody saw or heard still did all of it |

Space's biome is not changed: with no weather there, whether it is cold enough for snow no longer matters.

**The sky of a surface.** Luna and Mars have dimension effects of their own (`PlanetSurfaceEffects`, named in their
dimension types): no clouds and no orange fan at sunrise and sunset. `PlanetSky` draws no Earth moon over them, and the
Sun at two thirds of its size over Mars, which is 1.524 times as far from it. The sky, fog and light colours were
already each biome's own and stay as they are, so Mars keeps its tan dust haze. A new planet profile gets all of this
when its dimension type names its own effects, which `PlanetDataTest` checks.

Not changed: snow layers already in a saved world stay until someone clears them, and Earth is not drawn in Luna's sky.

## Amendment 2 (2026-12-30): a ship's weather waits for no chunk

The Cosco crash (live, 2026-12-30 02:08 to 02:10): during her emergency warp's turn the server fell 41, then 210 ticks
behind, stalled for 0.3 to 12.2 s at a time from 02:09:09, and the watchdog ended it at 02:10:07. Its last stack was
`tickChunk` -> Valkyrien Skies' `occlude` -> `getHeightmapPos` -> `getChunk` waiting in `managedBlock`.

**Why it waited.** For a ticked chunk of a ship, Valkyrien Skies' snow and ice check
(`feature/world_weather/MixinServerLevel.occlude`) reads the height of the world column under the block that weather
would fall on. `Level.getHeight` asks `hasChunk` before it reads, and on a server `ServerChunkCache.hasChunk` means "has
a ticket to be whole", not "is loaded"; it then calls `getChunk`, which loads and waits. The world chunks under her are
ticketed by her own physics residency the tick she reaches them (`VsShipAdapter.keepPhysicsResident`), and a 523 m hull
swung 135 degrees reaches many. So the server thread waited on their loads, one read after another, about 35 reads a
tick for the Cosco's 561 ticking shipyard chunks (2,209 before ADR-0030 Amendment 5, which cut how many there are but
not whether one waits). On a machine at 98 to 100% CPU each wait took seconds.

**Change.** While a `tickChunk`'s weather read runs (`ServerLevelWeatherHeightMixin` marks that call), a world column
whose chunk is not loaded *now* answers as covered, at the build limit (`LevelWeatherColumnMixin`, `VsWeatherColumns`):
Valkyrien Skies then returns its own "nothing falls here" position, so no snow or ice forms on that block that tick.
Every loaded column is read as before; a ship above the build limit is still rained on, as the real read would answer.
Each such answer is counted and told at most once a minute on `voidcraft/weather` (`WEATHER-COLUMNS`). Nothing else
calls `getHeight` inside the mark, and on any other thread or call it is vanilla's.

Proof: `WeatherMixinRegistrationTest.aShipsWeatherWaitsForNoChunk` ticks a shipyard chunk of a ship over a world chunk
that is ticketed and not loaded; before the change the world's column was read once (`expected <0> but was <1>`), after
it is not read until it has loaded. On the headless Cosco fleet warp (dedicated server, a protocol participant
aboard, five corvettes) `WEATHER-COLUMNS` answered 16,147 such reads in two minutes without waiting, and from ARM to
the end no tick reached 1 s (worst 777 ms) at 20.0 ticks a second; with one busy process per core besides (the
machine at 100% for all 410 s sampled) 1,006 reads were answered in three minutes, the worst tick was 844 ms (the first after
boot) and none reached 1 s, at 20.1 ticks a second from ARM to the end. The live run this answers had stalls of 0.3 to
12.2 s and was ended by the watchdog in the same `getChunk`.
