# Space visuals: in-game acceptance record (ADR-0126)

The owner ruled that this overhaul is judged by in-game pictures, not by shaders compiling and tests passing. This
directory holds the harness that takes those pictures from a real client, and the record of what they showed.

## The harness

`capture.sh` boots a dedicated server and one real development client under Xvfb (software GL, Mesa llvmpipe),
puts the client in spectator in `voidcraft:space`, stands it at named viewpoints and takes Minecraft's own
screenshots. `SpaceVisualsWitness.java.txt` is the client half (copied into the source tree for the run and removed
on exit, like every other evidence harness); `viewpoint.py` works out where each viewpoint is.

- **Aimed by the sky's own data.** The witness turns the camera to face a body by the direction the server sent,
  so a shot is aimed by what the sky is drawn from.
- **Tracked.** Earth moves about 7.8 km/s, a twentieth of its drawn radius each second. A camera stood once at a
  close viewpoint has drifted by the time the shot is taken: an early run put the air view inside the planet's cube
  and the 1.3 R view inside the Moon. The close views are therefore held by a small datapack whose tick function
  teleports the camera to the viewpoint's exact place for the current game tick (`viewpoint.py track`).
- **Checked, not judged, by script.** The script fails a frame that is blank (under 0.05% lit pixels) and records
  each sky the client held. Whether a picture is *good* is judged by looking at it, below.

```
verification/space-visuals/capture.sh
SPACE_VISUALS_PROPS="-Dvoidcraft.space.cubeBodies=off" SPACE_VISUALS_TAG=fallback verification/space-visuals/capture.sh
```

The first writes `captures/`, the second `captures-fallback/` (the plain-disc fallback). The run's log, every `SKY`
line and the per-frame statistics are in `build/reports/space-visuals/`.

## Viewpoints

| Shot | Where | What it is for |
|---|---|---|
| `cradle-earth`, `cradle-venus`, `cradle-sun`, `cradle-galaxy` | the Cradle, (150 km, 128, 0) | the home sky: bodies read as massive, the galaxy band |
| `arena-sun` | the match arena, (40 km, 128, 40 km) | the Sun close enough to fill the frame |
| `earth-10R`, `earth-4R`, `earth-2R`, `earth-1.3R` | 50° round from the Sun, k drawn radii from Earth's centre | an approach: no step, no pop, one size growing by perspective |
| `earth-crescent` | 3 R, 150° round from the Sun | a thin lit crescent, the lit limb of the air |
| `earth-air`, `earth-air-down`, `earth-air-sun` | 1.035 R over Earth's lit pole, inside the air | the horizon, the ground straight down, the Sun through the air |
| `hull-sunlit` | 3 R, a deck and tower built toward Earth | a hard terminator on blocks lit by the Sun |
| `eclipse`, `hull-eclipse` | 4 R directly behind Earth | the ring of fire, and the same kind of hull in Earth's shadow |

## Results

Software rendering, 1600 × 900, no frame times (see "What this does not show").

| Goal | Verdict | Evidence |
|---|---|---|
| Bodies read as massive from home | PASS | `cradle-earth`: Earth a lit cube with clouds, Venus and the Moon beside it, the galaxy band behind |
| An approach grows one body by perspective, with no step or pop | PASS | `earth-10R` → `4R` → `2R` → `1.3R`: one cube, one texture, one terminator; at 1.3 R the coast fills the frame |
| Sizes stay consistent | PASS | the `SKY` lines: Earth 53.1° across at 2 R (wanted 53.1°), 75.1° at 1.3 R (75.0°), 88.0° at 1.035 R |
| An atmosphere limb is visible | PASS | `earth-2R` and `earth-crescent`: a blue limb on the lit side, sunset orange at the terminator |
| A night side reads as a shape, not a hole | PASS after a fix | run 3's Moon was black; the ambient was raised and run 5's crescent shows dim continents |
| Hulls have a hard terminator | PASS | `hull-sunlit`: the tower's sunward and shadow faces differ sharply; `hull-eclipse`: the hull goes dark in Earth's shadow |
| An eclipse | PASS | `eclipse`: the Sun hidden behind Earth, the air lit round its edge |
| Inside the air | see run 6 below | run 5's haze hid the ground entirely; the haze now follows the ray's path through the air |

### Run history

| Run | What it found | What was done |
|---|---|---|
| 1 | billboards cut each other; clouds read as noise; the game-time query never reached the server; star glare too weak | depth test off for sky bodies; value-noise clouds; the query fixed; glare raised |
| 2 | the glare showed a square edge; the air view was inside the cube; the hull was out of frame; textures coarse at 1.3 R | glare fades to its square's edge; maps 128 texels a face, painted off the render thread; hull built toward Earth |
| 3 | the 1.3 R view was inside the Moon and the air view inside Earth: Earth had moved between the aim and the shot; the Moon's night side was black; gaps in the deck | the tracking datapack; the 1.3 R side chosen away from the Moon; the ambient raised; a gap-free deck |
| 4 | the server was killed for memory after the second `/reload` | three earlier runs' clients had never been stopped (Gradle forks them outside the process group); the script now stops them |
| 5 | every close view held to the tick; the air's haze hid the ground | haze from the air the ray crosses |

## Before

The same sky before this change is in [`../issue-38-space-content/pr1/`](../issue-38-space-content/pr1/): `far.png`,
`rim.png`, `inside.png` and `sun.png` are Issue #38's frames of the Cradle, with planets as flat 24-segment discs a
few pixels across, a blue-grey End sky and no backdrop.

## What this does not show

- **No frame time.** Mesa's software rasteriser is not a GPU; a shader driver on real hardware may differ. The GPU
  measurement belongs to `scripts/space-renderer-matrix.sh` on the reference machine and has not been run for this
  change.
- **No surface.** The air view is as close as the sky goes: below the cube's face the client draws an overcast fill
  and says once that there is no surface yet (Issues #39 and #41).
- **One viewpoint per goal.** The pictures show these places at these times; another orbital phase is covered by
  `scripts/space-visual-scale.py`'s sweep, not by a picture.
- **Shader packs.** None was loaded. With an active pack the cube bodies and the sunlight pass fall back, and no
  pack compatibility is claimed.
