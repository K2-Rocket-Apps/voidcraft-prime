# Phaser meshes in a real client (ADR-0149)

`capture.sh` installs `PhaserMeshTour.java.txt` into the client for one run, starts the development client
(under `xvfb-run` when there is no display), and has Minecraft photograph the Blender-modelled phaser pistol and
rifle that `PhaserMeshRenderer` draws: each in first person with the HUD, the rifle aimed (the use key held, so the
real aiming pose runs), both at midnight (the emissive parts against the dark), from the front in third person, and
both dropped on the ground. It exits non-zero unless the harness reported `DONE`, the client logged no phaser-mesh
load failure, and every shot exists. Run it with nothing else using Gradle's build outputs.

    verification/phaser-meshes/capture.sh [output-dir]

## Last run (2026-11-03, software rendering under Xvfb, 1600x900, GUI scale 3)

All ten shots were taken, with no mesh load failure. `captures/` keeps six of them:

| Shot | What it shows |
|---|---|
| `fp-rifle.png` | The rifle in first person: scope, rail, vented receiver, lit conduit, pack meter. The hotbar draws the reduced meshes. The phaser panel sits left of the hotbar, off the weapon. |
| `fp-rifle-aim.png` | Aimed: the scope comes up onto the crosshair. |
| `fp-pistol.png` | The pistol in first person. |
| `fp-pistol-night.png` | At midnight the lit conduit, vents and rear coupling keep full brightness while the body takes the night's light. |
| `ground.png` | Both weapons dropped on the ground, reduced meshes. |
| `tp-rifle.png` | Third person, from the front, at the low ready. |

What it does not show: a hardware GPU (frame time is not measured here), Sodium or Iris, the left hand, or a
side-on third-person view.
