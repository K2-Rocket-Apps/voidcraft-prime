# AX-07 Annihilator

Use the same Voidcraft Prime Fabric build on Minecraft 1.20.1 on the server and both clients.

## Player AX-07

Open **Creative inventory → Voidcraft → AX-07 Annihilator** or look in **Combat**. This is `voidcraft:annihilator_player`. A Survival player can use it without operator permissions once issued. There is no player recipe yet.

Attack fires, Use aims and Sneak + Use cycles modes. Apostrophe and semicolon select the next and previous modes. Press the grave accent key to swap in a fuller **Phaser Rifle Power Pack**. Rebind these under Controls. Watch the capacitor, pack and heat on the HUD.

| Mode | Energy per press | Minimum interval at 20 TPS | Unarmored direct damage | Result |
| --- | ---: | ---: | ---: | --- |
| Penetrator | 30 EU | 1.2 s | 18 HP | One 96 m ray |
| Scatter | 30 EU | 0.9 s | 3.6 HP per ray | Five diverging 48 m rays, up to 18 HP combined |
| Heavy Beam | 24 EU | 0.7 s | 4.8 HP per pulse | Tracks aim at ticks 0, 4 and 8, up to 14.4 HP at 96 m |
| Super Torpedo | 44 EU | 2 s | 26.4 HP | Traveling round at 96 m with a three-block ship blast radius |

The server spends the full burst cost on trigger and transfers 1 EU per tick from the 300 EU rifle pack into
the 60 EU capacitor. Switching modes or putting the gun away interrupts any remaining pulses. The firing
interval carries across mode changes, and the normal heat lockout still applies. Shield absorption, material
resistance and armor reduce damage. The player item always uses 1× ship energy, even in operator hands.
Copied developer settings have no effect. The torpedo blast radius applies to ships. Personnel take direct hits.

## Developer AX-07

Run `/voidcraft annihilator` as a level 4 operator with an empty inventory slot. This grants the existing `voidcraft:annihilator` to the caller. It remains restricted to permission level 2 or higher for use, and is excluded from both creative tabs. Enable cheats in a disposable superflat world.

```mcfunction
/voidcraft annihilator
/function voidcraft:ax07_range
```

The second command builds a fixed test lane near the origin, teleports you to (0.5, 96, 0.5) facing south and summons three stationary golems. It places blocks in air and replaces selected polished basalt with lamps. Shooting can destroy targets and terrain through normal game rules. Run `/function voidcraft:ax07_targets` from the lane to refill the centerline and replace nearby tagged dummies. Rebuild the full range if needed.

Attack fires immediately. Each new press restarts a sweep or launches another round, even during the previous vent animation. The server coalesces duplicate inputs in the same simulation tick. Use aims and sneak + Use opens the operator panel. Rebind **Next Phaser Setting / AX-07 Mode** (apostrophe) and **Previous Phaser Setting** (semicolon) in Controls. The crafting layout has a netherite ingot above and below a command block, a phaser rifle on the left and a nether star on the right.

**Starts at maximum ship strength.** There is no power pack, capacitor, charge delay, thermal lockout or weapon cooldown by default. The server still records real pulse heat and integrates normal cooling for the vents and instrument panel. A pack-swap request is ignored. Ordinary phasers keep their energy and thermal rules. The operator can explicitly add a charge delay in ticks for a timed test. All four presets start at zero delay. Use Light before firing near anything you want to keep.

| Mode | Native ray profile | Unconfigured operation |
| --- | --- | --- |
| 01 Penetrator | Rifle maximum | 20-tick blue penetration sweep, up to 25 candidate cells/tick |
| 02 Scatter | Five pistol low rays | 20-tick orange fan, up to 100 candidate cells/tick |
| 03 Heavy Beam | Rifle low | 25-tick purple sweep through a 5-block diameter, up to 250 candidate cells/tick |
| 04 Super Torpedo | Rifle maximum | Green projectile at 1.35 blocks per server tick with a banded ship blast |

[Live firing measurements and limitations](BREACH.md) cover the USS Cosco, Aeternum, Endeavour, Strake, four fresh drones and an unshielded stone fixture.

## Max-power breaches

The default and the Max stress preset use 65,536× ship energy. At that multiplier only, the AX-07 uses the catalog's cobblestone strike cost and air remnant for solid ship cells. Actual material identity, stored health scale, component locations, secondary proposals, protection, shields and hull fields stay intact. Select a lower multiplier to test the real armor values. The server applies this rule to AX-07 primary hits, leaving other weapons and secondary explosions on their usual rules.

Once an initial beam has removed hull material, its unspent exit energy opens a breach centered on the first damaged cell. Penetrator uses radius 4. Scatter uses radius 5 per successful initial ray. Heavy Beam uses radius 10 at its default diameter, scaling with the width control. Additional sweep probes stay narrow. A torpedo uses the selected blast radius up to 16. These are distances in blocks, not guaranteed removals. All volumes use the native damage engine. A single click schedules the whole event, so give it time to finish before evaluating the hole.

## Ship stress testing

Only authorized level 2 operators can fire or apply settings. Select Light, Subsystem, Catastrophic or Max stress, then adjust mode, multiplier, diameter, depth, fan angle, radius, optional charge, duration, effects, particles, cells per tick or shake. Press **Apply to held AX-07**. Each sweep follows server aim. Native range, body interception and terrain protection still apply. The first shot follows personal combat. Extra samples never multiply damage to characters or terrain. The developer multiplier applies only to remaining energy on ship contact. A body can stop a shot. Scatter resolves each direction independently. Heavy Beam sweeps the center and an opposing pair of points spiraling through the configured diameter. Diameter is an envelope. Hits on world terrain do not create ship-scale explosions.

The scheduler uses existing hull and field sweeps, primary damage ingress, ship-frame checks, P8 commit, materials, shields, components and topology processing. It staggers a cold ship's initial fan until the first real outcome. It admits at most eight jobs per tick with limits per ship and shooter, drops secondary probes under load and delays queued blast bands after long ticks. The proposed 500, 2,000 and 5,000 cells/s are scheduling ceilings at 20 TPS. The engine limits a sphere of radius 16 to 17,077 candidates, below 20,000. After the first confirmed blast band, a 250-cell budget permits two interleaved sequences of disjoint bands. Each sequence waits for its own previous result. Both draw from the original energy and the same work budget. A band larger than the operator budget borrows subsequent ticks. Work expires, can be refused or truncated and never bypasses engine limits. No rollback is provided.

AXMETRIC logs windowed P8 integrity changes, block removals per wall second, shield and field energy, armor spend, component strikes, maximum damaged distance, disconnection verdicts, server tick cost, sampled queue peak and outgoing event payload bytes before framing or compression. The figures count events. Multiple hits can strike one component. The VS adapter does not expose physical splits. The visible chips are cosmetic and a disconnection cannot be counted as a detached ship.

## Assets and playback

The unchanged AX-07 rig, attachment nodes, two mesh levels and trim sheet live under `assets/voidcraft/models/mesh/ax07` and `textures/phaser/annihilator.png`. First person uses the full level. Third person and the inventory use the reduced level. The playhead samples the existing animation clips using server action timing. The luminous material uses the pale atlas swatch with per-instance tint. The world pass in `shaders/core/ax07` processes up to 16 overlapping lights or marks. The depth pass lights visible surfaces, including entities, with no off-screen bounce. Thermal tint and shimmer use the synchronized stack and normal lazy cooling. The hand pass bypasses the vanilla equip transform, camera lag and bob, as it does for every held gun. `WeaponMotion` moves it (ADR-0149 Amendment 4). Hand placement, barrel sockets and recoil share its pose. A clip takes over from the frame the last one showed. Seeded fragments are rendered locally. Identical cues within four ticks are coalesced. To regenerate the 20 mono Vorbis cues, run `python verification/ax07/synthesize.py` with NumPy and imageio-ffmpeg installed. The four original Sound effects in `foley` supply the discharge, latch, plasma and blast layers. Run `python verification/ax07/audio_test.py` to check decoded headroom and spectral balance.

## Reproduce the two-client check

Use a graphical Windows session, JDK 17, configured Loom assets and Python with NumPy, Pillow and imageio-ffmpeg. From the repository root run these commands in order.

```powershell
python verification/ax07/assets_test.py
.\gradlew.bat --offline --max-workers=4 -I verification/ax07/launch.gradle axClasspath
python verification/ax07/live.py --player
python verification/ax07/live.py
python verification/ax07/encode.py <printed-run-directory> <output-directory>
```

The `--player` run checks both creative tabs, the operator grant and discharge, refusal of a transferred developer item, a Survival peer firing all modes with a copied developer profile, repeated triggers during cooldown, energy consumption and a power pack swap. It saves menu and beam screenshots in the respective test clients, then captures both phasers at rest, firing, aimed and from the side. Add `--film` to capture the first-person phaser sequences as raw RGB frames. The plain run records the developer test.

The harness adds a temporary client entry point only in the copied development resources, creates a new world under build, and connects a second development client on 127.0.0.1. No external listener is opened. It uses the bound mode key and normal attack handler. The checks include actual movement with bob enabled, server discharges and impacts, penetration, a rejected cell swap and observer cue reception. After the recorded section the harness tries to configure and fire as a non-operator, then authorizes the second local test player for simultaneous beam fire. It sets an empty legacy item to 99 heat with both lockouts set, checks consecutive discharges at maximum heat, waits for thermal recovery, opens the settings panel, launches a longer-range torpedo and tests opt-in delay. None of the test entry points ship in the mod. Only one capture should run at a time. Allow around 13 GB for raw frames. The encoder uses actual framebuffer images stamped with client tick and partial tick. It retains the final first-person movement trial, resamples by nearest frame at 60 fps and mixes the mod's Ogg files at the logged cue times. Game playback is muted in the capture profiles. The output contains no desktop audio or music.

## Ship harness

After axClasspath run each hull separately. Requires a working Fabric development environment and sufficient memory for the 9 GB client heap.

```powershell
python verification/ax07/ships.py slab 3
python verification/ax07/ships.py drone 3
python verification/ax07/ships.py strake 3
python verification/ax07/ships.py endeavour 3
python verification/ax07/ships.py aeternum 3 --profile
python verification/ax07/ships.py cosco 3
python verification/ax07/report.py <run-directory> <another-run-directory>
```

The optional slab test creates a native VS plate, then uses the existing block commit API to add a 35 × 35 × 36 unshielded stone target in batches of 240. It leaves a narrow entrance for the torpedo to reach the interior. Its first three tests sweep across the material. No test harness removes any ship block. Measurements count only engine outcomes. Peak rates and payload include AXMETRIC windows ending within each observation interval. Window boundaries may cross a trigger, so these are sampled rates and payload estimates.

The hidden Cosco test runs the overworld sandbox with longer VS load distances. It waits for the bridge briefing and fires once per mode from above different saucer locations, using the default developer durations. To set up a manual run, start a disposable flat Creative save with cheats, developer commands enabled and `shipLoadDistance = 640.0` and `shipUnloadDistance = 720.0` in the instance's VS server configuration. Run `/voidcraftdev scenario sandbox ship cosco` and wait for the bridge briefing before shooting. Shots during construction can destroy components the scenario is waiting to discover.

Each other ship test creates a fresh flat world, enables development commands, sets voidcraft.environment=off to isolate the ship from ambient heating, teleports to the space dimension, spawns one ship and waits for assembly. It positions the player using the server ship frame. Each trigger uses a fresh item, a 30-tick duration and the selected preset. The four modes fire in sequence into the same ship except on the small drone fixture. Timing waits for completed server ticks, including stalls. The optional --profile flag saves ship.jfr under the test client directory. Zero outcomes means no P8 hit was recorded. Windows include charge and recovery so they are not measures of peak capacity. FPS is the Minecraft sample at window end. A single shot can destroy the small drone. The harness spawns a fresh one for each trigger and aims at a loaded hull column. On larger ships it searches a small local volume once after timing, then tries an interior shot if it finds a clear deck under a roof. This last shot is excluded from the table. Screenshots are in the test client's screenshots folder.
