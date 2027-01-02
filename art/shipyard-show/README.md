# The shipyard show

The whole Voidcraft shipyard from epic #812, built and animated in Blender for the owner to judge before anything goes
into the game. **Nothing here is wired into Minecraft.** No game code, rule or asset outside this folder was changed.

The ship is a real one: the Endeavour, read block by block from the repository's own hull data, cut into 86 pieces of
real blocks. Every block lands exactly once, and `scripts/schedule.py` fails if one does not.

## What is in here

| Path | What it is |
| --- | --- |
| `renders/shipyard-show-720p.mp4` | The full show with sound, small copy |
| `renders/stills/` | Cycles stills of the outside, the gallery, the bay and the flight |
| `blend/shipyard.blend` | Yard, arms and camera with keyed motion and a marker a step. The ship is left out because her blocks use Minecraft's own textures |
| `game/meshes/*.vmesh` | Game-ready meshes, three levels of detail each |
| `game/textures/*.png` | One baked 1024 px texture a family |
| `game/rigs/*.json` | 30 fps animation clips, in the layout of the AX-07's `rig.json` |
| `audio/cues/*.ogg` | 45 mono sound cues. `audio/SOURCES.md` names every recording in each |
| `timeline.json` | The one timing table that picture, clips and sound all read |
| `scripts/` | Everything that builds the above |

The 1080p videos (one a step and the full show) and a `.blend` with the ship in it are written to `local/`, which is
not committed.

## The steps

Film and game clips read the same table, so the lengths are the same in both.

| Step | Part | Issue | Seconds | What happens |
| --- | --- | --- | --- | --- |
| `outside` | SY1 | #814 | 14 | Cliff hangar at night: roof strip, split doors, sign with the queue, lit wall slits |
| `gallery` | SY8 | #831 | 8 | Side door opens, then the view down into the bay through the glass |
| `dim` | SY7 | #829 | 4 | Bay lights dim |
| `hologram` | SY7 | #829 | 7 | Blue wireframe of the ship rises over the pad |
| `arms_in` | SY7 | #829 | 7 | Gantries slide out, six big arms swing in |
| `frame` | SY7 | #829 | 18 | 30 frame beams with welding sparks |
| `plates` | SY7 | #829 | 36 | Conveyors feed 60 hull pieces; arms grab, spin and fit them |
| `systems` | SY7 | #829 | 14 | Small arms fit 20 systems, big arms the last 6 hull pieces; panel lights blink on |
| `cough` | SY7 | #829 | 6 | One blue engine test cough |
| `finished` | SY7 | #829 | 6 | Hologram fades, arms park, lights come back |
| `clamp` | SY9 | #833 | 4 | Carrier clamps the ship |
| `roll` | SY9 | #833 | 10 | Carrier rolls her to Bay 06. The film cuts 13.5 s out; the real roll is about 23.5 s |
| `ready` | SY4 | #822 | 4 | Sign flashes Ready, Bay 06 |
| `doors` | SY6 | #828 | 8 | Bay doors open |
| `fly_out` | SY6 | #828 | 10 | Lift and flight out. The film cuts 5 s out |
| `shield` | SY6 | #828 | 6 | Shield shimmer with the 120 s protection countdown |

Total 162 s.

## Wiring plan

None of this is done. It says what each piece is for and what the game would still need.

| Piece | Files | How it would hook in |
| --- | --- | --- |
| Build arms, gantries, masts | `rigs/build_arms.json`, clips `arms_in`, `frame`, `plates_a`, `plates_b`, `systems`, `arms_out` | A block entity renderer on the pad. The server sends the step and its start tick (#829); the client picks the clip and the frame |
| Conveyor | `rigs/conveyor.json`, clip `run` (loops) | Same renderer, three a side |
| Carrier and cradle | `rigs/carrier.json` clip `clamp`, `rigs/cradle.json` clip `lower` | The roll is not a clip: #833 moves the real ship, and the carrier is drawn under her |
| Bay and chamber doors | `rigs/bay_doors.json`, `rigs/chamber_doors.json`, clip `open` | Opened by the server for the ship's pilot (#828). Collision has to come from real blocks |
| Side door | `rigs/side_door.json`, clip `open` | #831 |
| Hologram | `show.py`, `hologram()` | Drawn from the hull's own blocks as lines. Each line knows when its piece lands, so staged placement (#829) clears it |
| Sparks, weld flash, flame, shield | `show.py`, `effects()` | The particles, engine flame and shield effects the game already has |
| Walls, floor, sign, cliff | `yard.py` | Real blocks in the yard's structure (#814), not one big model |
| Sound | `audio/cues/*.ogg` | `sounds.json` events with subtitles. Names ending in `_loop` loop |

Things to know before wiring:

- The game has no reader that takes these rigs as they are. `AnnihilatorRig` reads this layout but insists on the
  AX-07's own part names, so a general reader is needed. The meshes load in `PhaserMesh` unchanged.
- That reader refuses a mesh over 4 blocks, a movement over 8 and a clip over 600 frames. So meshes are stored small and
  scaled up by the rig, and the 36 s `plates` step is two clips. `yard_position` in each rig says where it stands.
- The arm clips are for the Endeavour. Another ship needs its own: run `schedule.py` and `export_game.py` on her hull.
- The clips hold the arms only. Which piece is in which claw, and when it lands, comes from the build plan.
- The bounced light of a Cycles render does not carry over. Glow and reflections need a shader pack, and the yard's
  fixed lights can be baked into its textures.

## Known gaps

- The video is an Eevee preview, made to judge the arms, timing and layout. The stills are Cycles. A full Cycles film is
  one command (`--traced`) once the show is approved.
- The drone bay's roof hatch is modelled by hand, because the game draws those nine blocks in code. The overhead shots
  were rendered again with it; the side views were not.
- Small arms make their system modules appear in the claw. There is no parts rack yet.
- The 30 frame beams are only for looks. They are not ship blocks, and they vanish when the hull is closed.

## Running it

Blender 5.3, and Python with numpy, scipy, Pillow and soundfile. `<hull>` is a block dump made by `HullBlockDump`,
`<work>` is any folder outside the repository.

```sh
python scripts/ship_blocks.py <hull> <repo> <minecraft client jar> <cache> <work>/endeavour
python scripts/schedule.py <work>/endeavour.json <work>/plan.json
blender -b --factory-startup -P scripts/show.py -- <work>/endeavour <work>/plan.json <frames>
blender -b --factory-startup -P scripts/show.py -- <work>/endeavour <work>/plan.json <stills> --traced 128 --at 5
blender -b --factory-startup -P scripts/export_game.py -- <work>/endeavour <work>/plan.json game
blender -b --factory-startup -P scripts/save_blend.py -- <work>/endeavour <work>/plan.json blend local
python scripts/sound.py <CC0 packs> <repo> <work>/plan.json audio
python scripts/encode.py <frames> audio/show.wav local renders/shipyard-show-720p.mp4
python scripts/timeline.py && python scripts/check_game.py game
```
