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
  and the 1.3 R view inside the Moon (since removed). The close views are therefore held by a small datapack whose tick function
  teleports the camera to the viewpoint's exact place for the current game tick (`viewpoint.py track`).
- **Checked, not judged, by script.** The script fails a frame that is blank (under 0.05% lit pixels) and records
  each sky the client held. Whether a picture is *good* is judged by looking at it, below.

```
verification/space-visuals/capture.sh
SPACE_VISUALS_PROPS="-Dvoidcraft.space.cubeBodies=off" SPACE_VISUALS_TAG=fallback verification/space-visuals/capture.sh
```

The first writes `captures/`, the second `captures-fallback/` (the plain-disc fallback); neither is committed.
The run's log, every `SKY` line and the per-frame statistics are in `build/reports/space-visuals/`. The final run's
key frames are kept in [`frames/`](frames/), as 960-pixel JPEGs.

## Viewpoints

| Shot | Where | What it is for |
|---|---|---|
| `cradle-earth`, `cradle-venus`, `cradle-sun`, `cradle-galaxy` | the Cradle, (150 km, 128, 0) | the home sky: bodies read as massive, the galaxy band |
| `arena-sun` | the match arena, (40 km, 128, 40 km) | the Sun close enough to fill the frame |
| `earth-10R`, `earth-4R`, `earth-2R` | 50° round from the Sun, k drawn radii from Earth's centre | an approach: no step, no pop, one size growing by perspective |
| `earth-1.3R` | 1.3 R over Earth's lit pole | the last step of the approach. Closer than 1.9 R, a turning cube's corner (and its air) can sweep over a camera beside it; over a pole the camera stays over a face's centre |
| `earth-crescent` | 3 R, 150° round from the Sun | a thin lit crescent, the lit limb of the air |
| `earth-air`, `earth-air-sun` | 1.03 R over Earth's lit pole, inside the air (which reaches 1.04 R) | the horizon from inside the air, and toward the Sun |
| `hull-sunlit` | 3 R, a deck and tower built toward Earth | a hard terminator on blocks lit by the Sun |
| `eclipse`, `hull-eclipse` | 4 R directly behind Earth | the ring of fire, and the same kind of hull in Earth's shadow |

## Results

Run 13, the final run, on the final sizes (Earth 145 km, Venus 82 km, no moon): software rendering, 1600 × 900, no
frame times (see "What this does not show"). Every frame passed the blank-frame check.

| Goal | Verdict | Evidence |
|---|---|---|
| Bodies read as massive from home | PASS | [`cradle-earth`](frames/cradle-earth.jpg): Earth a lit cube with clouds and its air's rim, a rock of the Cradle Field beside it, the galaxy band behind; [`cradle-venus`](frames/cradle-venus.jpg): Venus a cloud-covered cube |
| An approach grows one body by perspective, with no step or pop | PASS | [`earth-10R`](frames/earth-10R.jpg) → [`4R`](frames/earth-4R.jpg) → [`2R`](frames/earth-2R.jpg) → [`1.3R`](frames/earth-1.3R.jpg): one cube, one texture, one terminator; at 2 R a continent under cloud fills the frame, and at 1.3 R the polar face's ice under a low Sun fills it |
| Sizes stay consistent | PASS | the `SKY` lines: Earth 53.08° across at 2 R (wanted 53.13°), 75.10° at 1.3 R (75.14°), 88.26° at 1.03 R (88.31°). |
| An atmosphere limb is visible | PASS | [`earth-2R`](frames/earth-2R.jpg) and [`earth-crescent`](frames/earth-crescent.jpg): a blue limb on the lit side, sunset orange at the terminator |
| A night side reads as a shape, not a hole | PASS after a fix | run 3's Moon was black; the ambient was raised, and [`earth-crescent`](frames/earth-crescent.jpg) shows dim continents |
| Hulls have a hard terminator | PASS | [`hull-sunlit`](frames/hull-sunlit.jpg): the tower's sunward and shadow faces differ sharply; [`hull-eclipse`](frames/hull-eclipse.jpg): the hull goes dark in Earth's shadow |
| An eclipse | PASS | [`eclipse`](frames/eclipse.jpg): the Sun hidden behind Earth, the air lit round its edge |
| Inside the air | PASS, with a limit | [`earth-air`](frames/earth-air.jpg): the polar cap overhead, the coast at the horizon under a blue rim of air, a dimmed starry sky with the Sun and planets in it. The camera is under the south pole, so the planet is above and the horizon tilted: Minecraft's camera cannot roll. The pole is ice under cloud by design; a noon view over the ground was tried and dropped (run 9 below) |

### Run history

| Run | What it found | What was done |
|---|---|---|
| 1 | billboards cut each other; clouds read as noise; the game-time query never reached the server; star glare too weak | depth test off for sky bodies; value-noise clouds; the query fixed; glare raised |
| 2 | the glare showed a square edge; the air view was inside the cube; the hull was out of frame; textures coarse at 1.3 R | glare fades to its square's edge; maps 128 texels a face, painted off the render thread; hull built toward Earth |
| 3 | the 1.3 R view was inside the Moon and the air view inside Earth: Earth had moved between the aim and the shot; the Moon's night side was black; gaps in the deck | the tracking datapack; the 1.3 R side chosen away from the Moon; the ambient raised; a gap-free deck |
| 4 | the server was killed for memory after the second `/reload` | three earlier runs' clients had never been stopped (Gradle forks them outside the process group); the script now stops them |
| 5 | every close view held to the tick; the air's haze hid the ground | haze from the air the ray crosses |
| 6 | straight down from the pole is the polar cloud deck, lit by a low Sun | a noon view over the equatorial face nearest the Sun, turning with Earth |
| 7, 8 | the noon view stood inside the cube; the witness's new spin log showed the client's Earth 22° behind its true turn, from a sky built 150 ticks before the client drew it | **a product fix**: a body's spin is now sent as its phase at game tick zero and the client turns it by its own synced game time (ADR-0126 D2), so a late sky turns nothing late |
| 9 | the spin now matched the server's to the tick, and the noon view still stood inside the cube | the noon view rides a face that turns 3° a second, so the *direction* to Earth the client drew was still that late sky's. Every other view holds its direction to Earth fixed. How late this software-rendered client takes its skies is the harness's limit, not the renderer's, so the noon view was dropped rather than chased. The run's 1.3 R view, at 50° round from the Sun, stood inside one of Earth's corners: a cube's corners reach √3 times its inscribed radius |
| 10 | (after the fix below) every frame as intended | **a product fix**: the clearance counts a turning cube's corners (`BodyLook.outerExtentMetres`). By corners the first sizes overlapped, so Earth is 145 km, Venus 82 km, and New Luna is gone (`docs/space-visuals-plan.md`, "Why the sizes came down"); the 1.3 R view is taken over the pole |
| 11 | after the second review's fixes, the camera died: over the south pole a tracked view stands far below the world, and once tracking stopped the void killed it; the hull shots photographed the death screen | the stop leaves a guard that parks the camera at the Cradle whenever it is below the world |
| 12 | the guard never matched: a volume selector without `dx` and `dz` is a column at the command's own position | the guard's box is put at the player with `at @s` |
| 13 | every frame as intended; the clouds' edges square | the frames in [`frames/`](frames/) |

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
