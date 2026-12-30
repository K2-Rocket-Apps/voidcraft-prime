# AX-07 Annihilator

Use the same Voidcraft Prime Fabric build on Minecraft 1.20.1 on the server and both clients. The item is restricted to permission level 2 or higher. Enable cheats in a disposable superflat world.

```mcfunction
/give @s voidcraft:annihilator
/function voidcraft:ax07_range
```

The second command builds a fixed test lane near the origin, teleports you to (0.5, 96, 0.5) facing south and summons three stationary golems. It places blocks in air and replaces selected polished basalt with lamps. Shooting can destroy targets and terrain through normal game rules. Run `/function voidcraft:ax07_targets` from the lane to refill the centerline and replace nearby tagged dummies. Rebuild the full range if needed.

Use Attack to fire, hold Use to aim, and sneak + Use to open the operator panel. Choose a preset, cycle the mode or adjust the sliders and press **Apply to held AX-07**. The server checks operator permission, active item, state and bounds. A switch locks for eight ticks and input during a shot or transition is ignored. No command can set a client hit location.

Use a separate test save with backups. On ships even the Light preset can cause real and persistent damage. Rebind **Next Phaser Setting / AX-07 Mode** (apostrophe), **Previous Phaser Setting** (semicolon) and the power pack swap (grave accent) in Controls. The rifle power pack is `voidcraft:phaser_power_pack`. The operator crafting layout is a netherite ingot above and below a command block, a phaser rifle on the left and a power pack on the right.

| Mode | Profile in PersonalWeaponTuning | Presentation |
| --- | --- | --- |
| 01 Penetrator | Rifle maximum | Blue bolt, first body contact and terminal strike |
| 02 Scatter | Rifle standard divided into pistol low shots | Orange claw flare, five rays, one discharge |
| 03 Heavy Beam | Three separately paid rifle low pulses at the rifle's cadence | Violet charge, continuous beam between pulses, cooling vents |
| 04 Super Torpedo | Rifle maximum split into successive spatial sweeps | Green moving warhead, ring and debris |

The server samples aim when discharging. Existing personal combat resolution controls penetration, target energy absorption, block damage, shields and range. A body that absorbs the available energy can stop a Penetrator round. The test's forward golem is intentionally weakened. Torpedoes use an expanding, banded blast on ship contact. Strikes on terrain and characters stay on the existing personal weapon path. The flash, heating and colored illumination affect visible surfaces through the scene depth buffer. They do not place light blocks or change spawning.

## Ship stress testing

Unconfigured stacks use one shot, except for a 25-tick Heavy Beam. The panel can schedule up to 120 ticks of fire. Charge 0 means native timing. A paid pulse buys the existing profile and cooldown. Additional ship-only samples during the interval follow server aim. They cannot break terrain or damage bodies. The ship multiplier applies only to remaining energy on contact. Scatter uses five independent sweeps. Heavy Beam samples the center and an opposing pair of points spiraling through the configured diameter. Under server load it drops peripheral probes and reduces sweep frequency. Diameter is an envelope, not guaranteed excavation.

The scheduler uses the existing ship and field sweeps, primary damage ingress, frame checks, P8 commit, material, shield, component and topology processing. It admits at most eight jobs per tick with limits per ship and per shooter. The proposed 500, 2,000 and 5,000 cells/s are scheduling ceilings at 20 TPS. The 16-block engine radius bounds even a solid torpedo volume below 20,000 candidate cells. Each band waits for the preceding outcome. A band larger than the operator budget borrows subsequent ticks. Work expires, can be refused or truncated and never bypasses engine limits. No rollback is provided.

AXMETRIC logs windowed P8 integrity changes, block removals per wall second, shield and field energy, armor spend, component strikes, maximum damaged distance, disconnection verdicts, server tick cost, sampled queue peak and outgoing event payload bytes before framing or compression. These are counts of events, not unique components, fragments or every downstream secondary failure. The current VS adapter does not expose native physical splits. Visible chips are cosmetic. A disconnection cannot be counted as a detached ship.

## Assets and playback

The unchanged AX-07 rig, attachment nodes, two mesh levels and trim sheet live under `assets/voidcraft/models/mesh/ax07` and `textures/phaser/annihilator.png`. First person uses the full level. Third person and the inventory use the reduced level. The playhead samples the existing animation clips using server action timing. The luminous material uses the pale atlas swatch with per-instance tint. The world pass in `shaders/core/ax07` processes up to 16 overlapping lights or marks. The depth pass lights visible surfaces, including entities, with no off-screen bounce. Thermal tint and shimmer use the synchronized stack and normal lazy cooling. The hand pass bypasses the vanilla equip transform, camera lag and bob only for the AX. A fixed-tick spring filter tracks each holder. Hand placement, barrel sockets and recoil share the interpolated pose. Seeded fragments are rendered locally. Identical cues within four ticks are coalesced. To regenerate the 20 mono Vorbis cues, run `python verification/ax07/synthesize.py` with NumPy and imageio-ffmpeg installed.

## Reproduce the two-client check

Use a graphical Windows session, JDK 17, configured Loom assets and Python with NumPy, Pillow and imageio-ffmpeg. From the repository root run these commands in order.

```powershell
python verification/ax07/assets_test.py
.\gradlew.bat --offline --max-workers=4 -I verification/ax07/launch.gradle axClasspath
python verification/ax07/live.py
python verification/ax07/encode.py <printed-run-directory> <output-directory>
```

The harness adds a temporary client entry point only in the copied development resources, creates a new world under build, and connects a second development client on 127.0.0.1. No external listener is opened. It uses the bound mode key and normal attack handler. The checks include actual movement with bob enabled, server payments and impacts, penetration, a cell swap and observer cue reception. After the recorded section the harness tries to configure and fire as a non-operator, then authorizes the second local test player for simultaneous beam fire. It preheats an item to 99, checks a real thermal trip and recovery, opens the settings panel and launches a longer-range torpedo. None of the test entry points ship in the mod. Only one capture should run at a time. Allow around 13 GB for raw frames. The encoder uses actual framebuffer images stamped with client tick and partial tick. It retains the final first-person movement trial, resamples by nearest frame at 60 fps and mixes the mod's Ogg files at the logged cue times. Game playback is muted in the capture profiles. The output contains no desktop audio or music.

## Ship harness

After axClasspath run each hull separately. Requires a working Fabric development environment and sufficient memory for the 9 GB client heap.

```powershell
python verification/ax07/ships.py drone 3
python verification/ax07/ships.py strake 3
python verification/ax07/ships.py endeavour 3
python verification/ax07/ships.py aeternum 3
python verification/ax07/report.py <run-directory> <another-run-directory>
```

Each test creates a fresh flat world, enables development commands, sets voidcraft.environment=off to isolate the ship from ambient heating, teleports to the space dimension, spawns one ship and waits for assembly. It positions the player using the server ship frame. Each trigger uses a fresh item, a 30-tick duration and the selected preset. The four modes fire in sequence into the same ship. Zero outcomes means no P8 hit was recorded. Windows include charge and recovery so they are not measures of peak capacity. FPS is the Minecraft sample at window end. The drone harness seeks a surviving column of hull for the torpedo. On larger ships it searches a small local volume once after timing, then tries an interior shot if it finds a clear deck under a roof. This last shot is excluded from the table. Screenshots are in the test client's screenshots folder.
