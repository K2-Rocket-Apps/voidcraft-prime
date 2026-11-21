# Issue #40: planet visuals, level of detail, culling, day and night, and diagnostics

The contract is [ADR-0168](../../docs/decisions/0168-planet-category-visuals-lod-and-diagnostics.md). This directory holds
the worked example, the live harness and the record of what the live runs showed.

| File | What it is |
|---|---|
| [`showcase-pack.json`](showcase-pack.json) | The worked example and a test fixture: a second star system of one star, seven planets and a moon (nine bodies) carrying every surface category and every trait the issue names. Read by the real parser and judged by the real clearance code, beside the default pack, in `PlanetShowcasePackTest` |
| [`PlanetVisualsWitness.java.txt`](PlanetVisualsWitness.java.txt) | The client half of the live harness: makes a singleplayer world, aims, shoots, sends commands, reloads, switches camera, samples the frame rate, opens the world to LAN. Never part of the mod: the scripts copy it in for a run and remove it |
| [`../../scripts/planet-visuals-live.py`](../../scripts/planet-visuals-live.py) | One client, one world, PASS/FAIL per assertion from the client's own log. `--scenario cap-disc` and `cubes-off` run the settings; `--mods sodium` and `sodium-iris` the renderer variants |
| [`../../scripts/planet-two-clients-live.py`](../../scripts/planet-two-clients-live.py) | Two real clients in one world (A hosts over LAN, B joins) and a restart of B |
| [`live/windows-rtx4070/`](live/windows-rtx4070/) | The full scenario's frames, 960-pixel JPEGs: every category, the level-of-detail ladder, the occlusion, the external view, the frame after a resource reload |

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
for the two-client run), vsync off and `pauseOnLostFocus` off (a run that lost its window focus read a world standing
still). `runServer` cannot resolve its libraries on Windows from the committed lock state, so the harness uses the
client's integrated server: the same space runtime, the same content pack, the same sky packets.

## What the live runs decided

Each assertion is a regular expression over the client's own log, counted over its own lines (Minecraft logs each reply a
second time as chat). All runs are of the code this record is committed with.

### Full scenario: vanilla 39 assertions, with Sodium 40, with Sodium and Iris (shaders off) 40, all passing

| Assertion | Result |
|---|---|
| The GL renderer is a real GPU; a frame was measured for each of the nine bodies and the star | NVIDIA GeForce RTX 4070 Laptop GPU/PCIe/SSE2; 9 of 9, none blank |
| Every showcase body is in the client's sky to aim at; `/voidcraftsky` names every one of the nine surface categories | pass (the Gas Giant from near Jove only: the home sky presents its seven largest bodies and Jove is the farthest) |
| One body at three distances is simple, then full, and grows by perspective alone | Gaia: 44.6 px (`SIMPLE`), 133.5 px (`FULL`), 428.1 px (`FULL`) |
| A moon and a ringed gas giant close up are full cubes | Luna 170 px, Jove 251 px, both `FULL` and `CUBE` |
| Culling: looking straight up from the middle of the system | 6 bodies culled as off screen |
| Culling: standing 150 km from Gaia on the line from Glare | Glare `CULLED_OCCLUDED`, Gaia in front still `CUBE` (371.7 px) |
| The external (third-person) view | Gaia the same tier and outcome as first person (96.9 and 97.5 px), turned by the game time alone |
| The server's `space bodies` names the nine bodies and refuses no look | pass |
| A real resource reload, with a wrong-size map on the pack list | the reload completes; the map is named once per load (twice in all) and ignored; Gaia is a `CUBE` from its generated map after it |
| No space-sky warning or error but that one, no shader failure, no witness step failed | pass |

The same run on Sodium 0.5.13 and on Sodium 0.5.13 with Iris 1.7.6 and `enableShaders=false` (the repository's own renderer
claim, `scripts/space-renderer-matrix.sh`; no shader pack is claimed) passes every assertion, with the loader's mod list
asserted to hold the mods.

### Settings: `cap-disc` (11 assertions) and `cubes-off` (8)

- `-Dvoidcraft.space.bodyDetail=disc`: every planet and moon is the `DISC` tier and none is a cube; the ones in view are
  plain discs, and a body big enough to be more says `DISC_CAPPED` (the setting) rather than `DISC_SMALL` (too small); the
  star is always `FULL` and a `STAR`; **one** body map is held, the star's.
- `-Dvoidcraft.space.cubeBodies=off`: every body in view is `DISC_SETTING` and **no** map is held.

### Cost: what was measured, and what it does not say

| Run (same home view, same window) | Mean frame rate | Frame time |
|---|---|---|
| Full detail, vanilla | 443.1 fps | 2.257 ms |
| `bodyDetail=disc` | 398.4 fps | 2.510 ms |
| `cubeBodies=off` | 435.6 fps | 2.296 ms |
| Full detail with Sodium | 417.7 fps | 2.394 ms |
| Full detail with Sodium and Iris | 477.4 fps | 2.095 ms |

**These do not show that the cube planets cost anything measurable.** An earlier batch on the same machine, before the
review fixes, read 500.6, 690.0 and 727.1 fps for the first three rows, which would have said the cubes cost 0.6 ms; this
batch reads the disc cap *slower* than full detail. Run to run, the same row moves by 10 to 50%, because the machine was
doing other work (a second Gradle build) and the figure is `Minecraft.getFps`, a one-second average, sampled for 8
seconds with no GPU timer query. The honest reading is that the frame is about 2 ms with or without the cubes, and a
cost under the noise has not been resolved. Nothing here claims a saving from the level of detail; what is measured
is that it does what it says (the outcomes above) and that the pass is cheap on the CPU: the celestial pass took a
**median of 0.11 to 0.15 ms and at most 0.29 ms** over all the full runs (the render thread's own `nanoTime` across the
pass, printed by `/voidcraftsky`).

Memory: nine maps held are **3.38 MiB** (`/voidcraftsky` prints it; the cap of 48 maps is 18 MiB). Network: the showcase's
nine-body sky is **543 bytes, 271.5 B/s** at the two-second refresh, 5.5% of ADR-0003's 4,915.2 B/s
(`PlanetShowcasePackTest.wireBudget`). The plan for a frame of seven bodies took **11.3 microseconds**
(`PlanetVisualsTest`, 100,000 frames after 20,000 of warm-up).

### Two clients and a reconnect (`planet-two-clients-live.py`, 15 assertions)

A hosts its world over LAN, B joins it. Each client's `/voidcraftsky` "turned" value for Gaia is compared with
`2π((T mod 2400) + partial)/2400` at the game time `T` its own frame was drawn at, to the three decimals it prints, and
must agree to 0.001 rad: **client A off by 0.0005 rad and client B by 0.0000, at game times 93 ticks apart** (2165 and
2258), so no client's own clock is in it. At one point both see Gaia as the same surface and depth rank and 76.3 and 76.5 px
across. B is then killed and started again from nothing and rejoins: it agrees with the formula (off by 0.0001) and with A,
which stayed (81.3 and 81.6 px, A off by 0.0005). Both clients log no space-sky warning or error; the rejoined client's
first sky held ten entries, the nine bodies and the default pack's `belt_a` dust field in the next sector.

## Review polish, on Linux with a software renderer (2026-11-21)

The owner asked for every visual weakness of the frames above to be fixed (ADR-0168 D9) and for new frames.
[`live/linux-llvmpipe-polish/`](live/linux-llvmpipe-polish/) is the same scripted run of the code with those fixes,
in a Linux container with **no GPU**: Mesa's `llvmpipe` under Xvfb, 1600 x 900.

```
LIBGL_ALWAYS_SOFTWARE=1 xvfb-run -n 77 -s "-screen 0 1600x900x24" \
    python3 scripts/planet-visuals-live.py --tag linux-llvmpipe-polish --keep
```

**37 of 39 assertions pass.** The two that fail are the two a software renderer must fail: "the renderer is a real GPU"
and "the home view holds a playable frame rate" (24.3 fps on the CPU). Every other check passed as on the RTX 4070:
every category named, the level-of-detail ladder, both kinds of culling, the server's `space bodies`, the reload with
a wrong-size map, the third-person view, and no space-sky warning or shader failure, so both new shaders compile and
run on Mesa. The celestial pass took a median of 0.23 ms on the render thread.

These frames are **not a GPU's** and are not compared pixel for pixel with the RTX 4070's (another machine, another
game time). They show what changed; whether it looks better is the owner's to judge on a real GPU. The first polish run
also found that the black dots on planets were not unlit discs but stars, planets and moons the sky did not present,
drawn after every cube; they are now drawn behind the presented bodies (`SpaceVisualsTest.unpresentedBehind`).

## What the live runs and the reviews found

Each of these was a wrong assumption or a defect that something other than the author's expectation showed, and each is
fixed:

1. **Jove's look was refused in the live server and not in the unit test.** `VISUAL_OVERLAP: its drawn extent of 79800 m
   could reach region voidcraft:belt_a`. The test judged the showcase alone; the real server judges it beside the default
   pack's regions. Jove was drawn at 699 m, a speck, which is also why the gas giant never appeared. The pack's orbits
   were re-spaced and `PlanetShowcasePackTest` now judges it with the default pack's system, regions, curated objects and
   an arena; with the old orbit it fails with that exact refusal.
2. **My "no space-sky warning" check was vacuous.** It matched `[WARN]`; the log writes `Render thread/WARN]`. A positive
   check beside it (the bad map must be named) showed it. Re-judged with the right pattern, the full run has exactly the
   two asked-for warnings and every other run none.
3. **An independent review found a planet the camera is inside was culled once the camera looked away from its centre,**
   which the ADR said could not happen, and that the square that draws a body did not hold a large turning cube's corner.
   Both are fixed (`insideIsNeverCulled`, `cullReachHoldsTheDrawing`). The fix made culling correctly more conservative,
   and the live occlusion check, which had stood 100 km from Gaia with Dune behind it, then failed honestly: Dune's drawing
   no longer fit behind Gaia's disc with the margin the planets' motion needs. The live pair is now Glare behind Gaia from
   150 km, where Gaia's disc is about 15 degrees and Glare's drawn corner about 7.
4. **The same review found small far bodies were drawn on top of nearer cubes** (fallback discs were deferred until after
   every cube), tier hysteresis shared between the main view and the viewscreen's pass, and a night side that also
   brightened the day. All fixed in place.
5. **A second review found four tests that could not fail** (two compared a call with itself, two passed a stub's output
   to itself) and wrote them against the real `SkySmoother`, `BodySpin` and `SkyScene`; and that my "looking up" count was
   doubled by Minecraft's chat echo of the client's own log (12 "entries" were 6 bodies).
6. **A run lost its window focus and measured a paused world** (game time stuck); `pauseOnLostFocus` is now off.
7. **A presented body is never tiny while a larger one is not.** A sky presents the seven largest, so the disc tier by
   distance cannot be reached in a system of eight or more bodies; it is checked through the real setting instead. (In a
   system of seven or fewer it can occur, which is why a fallback disc is now drawn in order.)
8. **A later review found culling read only the projection's two scales,** so a body at the edge of a stretched or
   tilted view (vanilla's nausea effect, the hurt tilt) could be culled while on screen. The cone is now built from the
   four corners unprojected through the whole projection, plus a degree (`ViewCone.containing`,
   `PlanetVisualsTest.unprojectedStretched`). The same review found `/voidcraftsky` called a disc held small by the
   tier's hysteresis `DISC_CAPPED`; only a disc cap makes it that now (`SkyDiagnostics.discOutcome`). Neither was run
   live after the fix.
9. **The dev commands need permission 4** and an integrated host has 2; the witness runs them as the player with 4. The
   first run also stopped at Minecraft's narrator welcome screen on a fresh game directory; the witness skips it.

## What this record does not show

- **Pictures judged by a person.** The frames are kept for that, as the owner ruled for ADR-0126, but nobody has looked at
  them in this record; its assertions are numbers from the client's own log, and "convincing" is not one of them.
- **A cost for the cube planets.** See above: not resolved under this machine's noise, and no GPU timer was read.
- **One GPU, one driver, one operating system.** The Linux real-GPU matrix script was not run, and Iris with a shader pack
  is not claimed (the custom programs are off under one, `DISC_SETTING`).
- **The viewscreen's nested pass was not run live**, and no ship with a viewscreen was built. `/voidcraftsky` reports the
  viewscreen pass and the main view separately; `PlanetVisualsTest.samePlaceInEveryView` runs both passes, each with its own
  glide, over one sky and pins that they judge one body at one place and differ only in detail; the third-person view,
  which is the same pass from another camera, was run live. Whether the nested pass's pixel scale matches its picture
  (it uses the render target's height) was not checked.
- **A moon behind its planet was not run live**, only a planet behind a planet (a moon is one of the smallest bodies and
  loses its presentation from across a system, which is the per-sky cap working). The same `BodyCulling` handles both and
  `PlanetVisualsTest.moonOcclusion` runs the moon case.
- **A shader that fails to load, and a map that fails to paint**, were not forced (`DISC_NO_SHADER`,
  `DISC_MAP_FAILED`); the same record that was checked for the other outcomes reports them by name.
- **A reconnect inside one session.** The rejoin kills and restarts the whole client process, which proves a client with no
  state agrees at once, not that an in-game disconnect and rejoin resets the sky's state (`PlanetVisualsTest.reconnect`
  covers the smoother; the rest is `forget()` in the networking class, not run).
- **No server benchmark.** The server's only new work is `space bodies`, on demand, and the sky's size, which is measured.
- **The coordinates were x = 5,060,000,** sectors from the origin, not the dimension's edge; the server-side
  large-coordinate suite (`SpaceLargeCoordinateIntegrationTest`) covers that.
