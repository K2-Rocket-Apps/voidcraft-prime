# AX-07 Annihilator

Use the same Voidcraft Prime Fabric build on Minecraft 1.20.1 on the server and both clients. The item is restricted to permission level 2 or higher. Enable cheats in a disposable superflat world.

```mcfunction
/give @s voidcraft:annihilator
/function voidcraft:ax07_range
```

The second command builds a fixed test lane near the origin, teleports you to (0.5, 96, 0.5) facing south and summons three stationary golems. It places blocks in air and replaces selected polished basalt with lamps. Shooting can destroy targets and terrain through normal game rules. Run `/function voidcraft:ax07_targets` from the lane to refill the centerline and replace nearby tagged dummies. Rebuild the full range if needed.

Use Attack to fire. Rebind **Next Phaser Setting / AX-07 Mode** (apostrophe), **Previous Phaser Setting** (semicolon) and the power pack swap (grave accent) in Controls. The rifle power pack is `voidcraft:phaser_power_pack`. The operator crafting layout is a netherite ingot above and below a command block, a phaser rifle on the left and a power pack on the right.

| Mode | Profile in PersonalWeaponTuning | Presentation |
| --- | --- | --- |
| 01 Penetrator | Rifle maximum | Blue bolt, first body contact and terminal strike |
| 02 Scatter | Rifle standard divided into pistol low shots | Orange claw flare, five rays, one discharge |
| 03 Heavy Beam | Three separately paid rifle low pulses at the rifle's cadence | Violet charge, continuous beam between pulses, cooling vents |
| 04 Super Torpedo | Rifle maximum split into successive spatial sweeps | Green moving warhead, ring and debris |

The server samples aim when discharging. Existing personal combat resolution controls penetration, target energy absorption, block damage, shields and range. A body that absorbs the available energy can stop a Penetrator round. The test's forward golem is intentionally weakened. The torpedo burst adds no independent area damage. The flash, heating and colored illumination affect visible surfaces through the scene depth buffer. They do not place light blocks or change spawning.

## Assets and playback

The unchanged AX-07 rig, attachment nodes, two mesh levels and trim sheet live under `assets/voidcraft/models/mesh/ax07` and `textures/phaser/annihilator.png`. First person uses the full level. Third person and the inventory use the reduced level. The playhead samples the existing animation clips using server action timing. The luminous material uses the pale atlas swatch with per-instance tint. The world pass in `shaders/core/ax07` processes up to 16 overlapping lights or marks. Seeded fragments are rendered locally. Identical cues within four ticks are coalesced. To regenerate the 16 mono Vorbis cues, run `python verification/ax07/synthesize.py` with NumPy and imageio-ffmpeg installed.

## Reproduce the two-client check

Use a graphical Windows session, JDK 17, configured Loom assets and Python with NumPy, Pillow and imageio-ffmpeg. From the repository root run these commands in order.

```powershell
python verification/ax07/assets_test.py
.\gradlew.bat --offline --max-workers=4 -I verification/ax07/launch.gradle axClasspath
python verification/ax07/live.py
python verification/ax07/encode.py <printed-run-directory> <output-directory>
```

The harness adds a temporary client entry point only in the copied development resources, creates a new world under build, and connects a second development client on 127.0.0.1. No external listener is opened. It uses the bound mode key and normal attack handler. It checks server payments and impacts, penetration, and observer cue reception. Only one capture should run at a time. Allow around 3 GB for raw frames. The encoder samples actual framebuffer images on client ticks and mixes the mod's Ogg files at the logged cue times. Game playback is muted in the capture profiles. The output contains no desktop audio or music.
