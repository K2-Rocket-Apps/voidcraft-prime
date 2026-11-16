# Issue #40: planet visuals, level of detail, culling, day and night, and diagnostics

The contract is [ADR-0164](../../docs/decisions/0164-planet-category-visuals-lod-and-diagnostics.md). This directory holds
the worked example, the live harness and the record of what the live runs showed.

| File | What it is |
|---|---|
| [`showcase-pack.json`](showcase-pack.json) | The worked example and a test fixture: a second star system of one star, seven planets and a moon (nine bodies) carrying every surface category and every trait the issue names. Read by the real parser and judged by the real clearance code in `PlanetShowcasePackTest` |
| [`PlanetVisualsWitness.java.txt`](PlanetVisualsWitness.java.txt) | The client half of the live harness: makes a singleplayer world, aims, shoots, sends commands, reloads, samples the frame rate, opens the world to LAN. Never part of the mod: the scripts copy it in for a run and remove it |
| [`../../scripts/planet-visuals-live.py`](../../scripts/planet-visuals-live.py) | One client, one world, PASS/FAIL per assertion from the client's own log. `--scenario cap-disc` and `cubes-off` run the settings; `--mods sodium` and `sodium-iris` the renderer variants |
| [`../../scripts/planet-two-clients-live.py`](../../scripts/planet-two-clients-live.py) | Two real clients in one world (A hosts over LAN, B joins) and a restart of B |
| [`live/windows-rtx4070/`](live/windows-rtx4070/) | The full scenario's frames, 960-pixel JPEGs: every category, the level-of-detail ladder, the occlusion, the frame after a resource reload |

```
python scripts/planet-visuals-live.py --tag windows-rtx4070 --keep
python scripts/planet-visuals-live.py --tag windows-rtx4070-cap-disc --scenario cap-disc
python scripts/planet-visuals-live.py --tag windows-rtx4070-cubes-off --scenario cubes-off
python scripts/planet-visuals-live.py --tag windows-rtx4070-sodium --mods sodium
python scripts/planet-visuals-live.py --tag windows-rtx4070-sodium-iris --mods sodium-iris
python scripts/planet-two-clients-live.py
```

## Where it ran

One machine: Windows, **NVIDIA GeForce RTX 4070 Laptop GPU** (the client's own `GL_RENDERER` string, recorded in every
run and asserted not to be a software rasteriser), Java 17, Minecraft 1.20.1 with Fabric, a 1600 x 900 window (1280 x 720
for the two-client run), vsync off so the frame rate measures headroom and not the monitor. `runServer` cannot resolve
its libraries on Windows from the committed lock state, so the harness uses the client's integrated server: the same
space runtime, the same content pack, the same sky packets.

## What the live runs decided

Each assertion is a regular expression over the client's own log. Every `FAIL` while this was built was a real difference
between what was assumed and what the log said, and each is named in "What the live runs found" below.

### Full scenario, vanilla, Sodium, and Sodium with Iris (shaders off): 35, 36 and 36 assertions

| Assertion | Result |
|---|---|
| The GL renderer is a real GPU | NVIDIA GeForce RTX 4070 Laptop GPU/PCIe/SSE2 |
| Every one of the nine bodies is in the client's sky to aim at, and its frame is not blank | pass, 9 frames |
| `/voidcraftsky` names every one of the nine surface categories | pass (the Gas Giant from near Jove only: the home sky presents its seven largest bodies and Jove is the farthest) |
| One body at three distances is simple, then full, and grows by perspective alone | Gaia: 44.6 px (`SIMPLE`), 133.5 px (`FULL`), 428.0 px (`FULL`) |
| A moon and a ringed gas giant close up are full cubes | Luna 195 px, Jove 251 px, both `FULL` and `CUBE` |
| Culling: looking straight up from the middle of the system | 12 body entries culled as off screen over the frame |
| Culling: standing 100 km from Gaia on the line from Dune | Dune `CULLED_OCCLUDED`, Gaia in front still `CUBE` |
| The server's `space bodies` names the nine bodies and refuses no look | pass |
| A real resource reload, with a wrong-size map on the pack list | the reload completes; the map is named once per load (twice in all) and ignored; Gaia is a `CUBE` from its generated map after it |
| No space-sky warning or error but that one, no shader failure | pass |

The same run on Sodium 0.5.13 and on Sodium 0.5.13 with Iris 1.7.6 and `enableShaders=false` (the repository's own renderer
claim, `scripts/space-renderer-matrix.sh`; no shader pack is claimed) passes every assertion, with the loader's mod list
asserted to hold the mods.

### Settings: `cap-disc` (9 assertions) and `cubes-off` (7)

- `-Dvoidcraft.space.bodyDetail=disc`: every planet and moon is the `DISC` tier and none is a cube; the ones in view are
  `DISC_SMALL`, the ones outside the view `CULLED_OFF_SCREEN`; the star is always `FULL` and a `STAR`; **one** body map is
  held, the star's.
- `-Dvoidcraft.space.cubeBodies=off`: every body in view is `DISC_SETTING` and **no** map is held.

### Cost, one home view, same position and same window, three ways

| | Frame rate | Frame time |
|---|---|---|
| Full detail (cube planets, clouds, rings, atmosphere) | 500.6 fps | 1.998 ms |
| `bodyDetail=disc` (plain discs, no maps painted) | 690.0 fps | 1.449 ms |
| `cubeBodies=off` | 727.1 fps | 1.375 ms |

So drawing every planet as a full cube costs about **0.6 ms a frame** over drawing none, at 1600 x 900 on this GPU, and
the detail tiers are what a player on a slower one turns down. These are whole-frame figures (`Minecraft.getFps`, a
second's average, over 8 seconds), not GPU timer queries: they say the cost is small and where it goes, not what the
GPU alone spent. On the CPU, the celestial pass took a **median of 0.094 ms and at most 0.148 ms** (the render thread's
own `nanoTime` across the pass, printed by `/voidcraftsky`).

Memory: nine maps held are **3.38 MiB** (`/voidcraftsky` prints it; the cap of 48 maps is 18 MiB). Network: the showcase's
nine-body sky is **543 bytes, 271.5 B/s** at the two-second refresh, 5.5% of ADR-0003's 4,915.2 B/s
(`PlanetShowcasePackTest.wireBudget`). The plan for a frame of seven bodies took **11.3 microseconds**
(`PlanetVisualsTest`, 100,000 frames after 20,000 of warm-up).

### Two clients and a reconnect (`planet-two-clients-live.py`)

A hosts its world over LAN, B joins it. Each client's `/voidcraftsky` "turned" value for Gaia is compared with
`2π((T mod 2400) + partial)/2400` at the game time `T` its own frame was drawn at, to the three decimals it prints:
**client A off by 0.0001 rad and client B by 0.0004, at game times 93 ticks apart** (1787 and 1880), so no client's own
clock is in it. At one point both see Gaia as the same surface and depth rank and 75.8 and 75.9 px across. B is then killed
and started again from nothing and rejoins: it agrees with the formula (off by 0.0001) and with A, which stayed (82.7 and
83.0 px, A off by 0.0004). Both clients log no space-sky warning or error; the rejoined client's first sky held ten entries,
the nine bodies and the default pack's `belt_a` dust field in the next sector.

## What the live runs found

Each of these was a wrong assumption the log corrected, and each is fixed:

1. **Jove's look was refused in the live server and not in the unit test.** `VISUAL_OVERLAP: its drawn extent of 79800 m
   could reach region voidcraft:belt_a`. The test judged the showcase alone; the real server judges it beside the default
   pack's regions. Jove was drawn at 699 m, a speck, which is also why the gas giant never appeared. The pack's orbits
   were re-spaced and `PlanetShowcasePackTest` now judges it with the default pack's system, regions, curated objects and
   an arena; with the old orbit it fails with that exact refusal.
2. **My "no space-sky warning" check was vacuous.** It matched `[WARN]`; the log writes `Render thread/WARN]`. A positive
   check beside it (the bad map must be named) is what showed it. Re-judged with the right pattern, the full run has
   exactly the two asked-for warnings and every other run none.
3. **A presented body is never tiny while a larger one is not.** A sky presents the seven largest, so a body below 10 px
   is never presented and is a plain disc already; the disc tier is therefore checked through the real setting, not by
   waiting for a body to be small.
4. **The dev commands need permission 4** and an integrated host has 2; the witness runs them as the player with 4.
5. **The first run stopped at Minecraft's narrator welcome screen** on a fresh game directory; the witness now skips it.

## What this record does not show

- **Pictures judged by a person.** The frames are kept for that, as the owner ruled for ADR-0126, but nobody has looked at
  them in this record; its assertions are numbers from the client's own log, and "convincing" is not one of them.
- **One GPU, one driver, one operating system.** The Linux real-GPU matrix script was not run, and Iris with a shader pack
  is not claimed (the custom programs are off under one, `DISC_SETTING`).
- **The viewscreen's nested pass and a third-person view were not run live.** `/voidcraftsky` reports the viewscreen pass
  and the main view separately; `PlanetVisualsTest.samePlaceInEveryView` pins that both plan one body at one place and
  turn and differ only in detail, and the code path is one class. No ship with a viewscreen was built in these runs.
- **A moon behind its planet was not run live**, only a planet behind a planet (a moon is one of the smallest bodies and
  loses its presentation from across a system, which is the per-sky cap working). The same `BodyCulling` handles both and
  `PlanetVisualsTest.moonOcclusion` runs the moon case.
- **A shader that fails to load, and a map that fails to paint**, were not forced (`DISC_NO_SHADER`,
  `DISC_MAP_FAILED`); the cause is reported by name by the same record that was checked for the other outcomes.
- **No server benchmark.** The server's only new work is `space bodies`, on demand, and the sky's size, which is measured.
- **The coordinates were x = 5,060,000,** sectors from the origin, not the dimension's edge; the server-side
  large-coordinate suite (`SpaceLargeCoordinateIntegrationTest`) covers that.
