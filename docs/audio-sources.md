# Audio source recordings

Some combat cues are layered from recordings instead of being synthesised (see
[`docs/combat-audio.md`](combat-audio.md), "The recorded sound set"). This page is the record of where every
recording came from. All of them are CC0 (public domain dedication), which permits redistribution with the game
and needs no attribution. The recordings themselves are not committed; `scripts/render-recorded-sounds.py` reads
them from a directory you download them into and writes the cue files.

Licences were read from each pack's own page on 2026-11-17. Check the page again before adding a file from a pack:
a licence field can change, and a new pack must be CC0 to be used here.

| Directory the script expects | Pack | Author | Page | Licence shown |
|---|---|---|---|---|
| `oga-electricity/` | Electricity Game Sound Pack | faxcorp | https://opengameart.org/node/150369 | CC0 |
| `kenney-scifi/Audio/` | Sci-Fi Sounds 1.0 | Kenney | https://opengameart.org/content/sci-fi-sounds | CC0 (page, and `License.txt` in the zip) |
| `rd-bang/` | 25 CC0 bang / firework SFX | rubberduck | https://opengameart.org/content/25-cc0-bang-firework-sfx | CC0 |
| `rd-scifi/` | 50 CC0 Sci-Fi SFX | rubberduck | https://opengameart.org/content/50-cc0-sci-fi-sfx | CC0 |
| `rd-metal/` | 100 CC0 metal and wood SFX | rubberduck | https://opengameart.org/content/100-cc0-metal-and-wood-sfx | CC0 |
| `rd-loops/` | 30 CC0 SFX loops | rubberduck | https://opengameart.org/content/30-cc0-sfx-loops | CC0 |
| `oga-mechanical/` | Mechanical Sounds | see the page | https://opengameart.org/content/mechanical-sounds | CC0 |
| `rd-100/` | 100 CC0 SFX | rubberduck | https://opengameart.org/content/100-cc0-sfx | CC0 |

## Files used by each cue

| Cue file | Recordings |
|---|---|
| `flak_fire_light` | rd-bang `shot_01`, `bang_02`; kenney `lowFrequency_explosion_001` |
| `flak_fire_standard` | rd-bang `cannon_01`, `bang_03`, `shot_03`; oga-mechanical `lightclunk2` |
| `flak_fire_capital` | rd-bang `cannon_04`, `cannon_01`, `bang_03`; kenney `lowFrequency_explosion_000`; rd-scifi `explosion_01`; rd-metal `metal_slam_01`; oga-mechanical `clank1` |
| `flak_burst_light`, `flak_burst_standard` | rd-bang `bang_04`, `shot_02`; kenney `explosionCrunch_001` |
| `flak_burst_capital` | the standard burst, plus rd-bang `bang_03`; kenney `lowFrequency_explosion_000`, `explosionCrunch_002` |
| `phaser_fire` | kenney `laserLarge_001`, `laserSmall_002` |
| `beam_discharge` | kenney `laserLarge_002`, `spaceEngine_000`; oga-electricity `turbo`, `powerdown` |
| `spinal_discharge` | rd-bang `cannon_04`; kenney `laserLarge_000`, `lowFrequency_explosion_000`; rd-scifi `explosion_01`; oga-electricity `deathboom` |
| `nullstar_launch` | rd-metal `metal_slam_01`; rd-scifi `rocket_01`, `weird_04`; kenney `lowFrequency_explosion_000` |
| `nullstar_detonation` | rd-scifi `explosion_01`, `explosion_02`; oga-electricity `deathboom`; rd-bang `cannon_04`; kenney `lowFrequency_explosion_000`, `explosionCrunch_000`, `thrusterFire_001` |
| `nullstar_wave` | rd-scifi `explosion_02`; kenney `lowFrequency_explosion_000`, `explosionCrunch_002` |
| `hull_impact_light` | rd-metal `metal_hit_03`; kenney `impactMetal_000` |
| `hull_impact_heavy` | rd-metal `metal_slam_01`, `metal_sheet_06`; kenney `impactMetal_001`, `explosionCrunch_002` |
| `alert_caution` | rd-scifi `beep_02` |
| `alert_warning` | rd-loops `alarm_02` |
| `alert_critical` | rd-loops `alarm_01` |
| `turret_traverse_light` | rd-loops `machine_07` |
| `turret_traverse_standard` | rd-loops `machine_11`; rd-scifi `loop_machine_02` |
| `turret_traverse_capital` | rd-loops `machine_08`, `pump_01`; kenney `spaceEngineLow_000` |
| `turret_lock` | oga-mechanical `clank1`, `lightclunk2`, `rattle1` |
| `weapon_charge` | oga-electricity `charge`, `snaploop` |
| `weapon_charge_capital` | oga-electricity `charge`, `recharge`; kenney `spaceEngineLow_001` |
| `weapon_ready` | oga-mechanical `lightclunk1`; rd-scifi `terminal_04` |
| `weapon_vent` | rd-metal `metal_slam_01`, `metal_hit_03`; oga-mechanical `mechanical2`; kenney `thrusterFire_000` |
| `phaser_fire_light` | kenney `laserSmall_000`; rd-scifi `shoot_01` |
| `phaser_fire_capital` | kenney `laserLarge_000`, `laserLarge_001`, `lowFrequency_explosion_001`; oga-electricity `snaploop` |
| `beam_discharge_capital` | kenney `laserLarge_002`, `spaceEngine_000`, `lowFrequency_explosion_001`; oga-electricity `turbo`, `powerdown` |
| `nullstar_flight` | rd-scifi `loop_ambient_01`, `loop_ambient_weird` |
| `explosion` | rd-bang `bang_01`; rd-scifi `explosion_01`; rd-100 `explosion`; kenney `explosionCrunch_000`, `lowFrequency_explosion_000` |
| `internal_explosion`, `internal_explosion_muffled` | the explosion above, plus rd-scifi `explosion_02`; oga-electricity `deathboom`; kenney `thrusterFire_001` |
| `hull_penetration` | rd-scifi `explosion_02`; rd-metal `metal_sheet_03`, `metal_sheet_01`, `metal_falling_01`; kenney `impactMetal_001`; rd-loops `noise_02` |
| `structural_groan` | rd-metal `metal_sheet_06`, `metal_sheet_03`, `metal_sheet_02`; rd-loops `rolling` |
| `decompression` | rd-metal `metal_sheet_03`; kenney `impactMetal_002`; rd-loops `noise_01` |
| `reactor_hum` | rd-loops `ambient_01`; kenney `spaceEngineLow_000`; rd-scifi `loop_machine_02` |
| `machinery_loop` | rd-loops `pump_01`, `machine_06` |
| `vent_loop` | rd-loops `noise_03`, `pump_02` |
| `console_loop` | kenney `computerNoise_000` |
| `door_open`, `door_close` | kenney `doorOpen_000`, `doorClose_000`, `thrusterFire_000`; rd-loops `rolling`; oga-mechanical `lightclunk2`; rd-metal `metal_slam_01` |
| `airlock_pump` | rd-loops `pump_01`, `noise_02`; oga-mechanical `clank1` |
| `console_open` | rd-scifi `terminal_01`, `terminal_04` |
| `system_startup`, `system_shutdown` | oga-electricity `powerup`, `powerdown`; rd-loops `machine_08`; oga-mechanical `clank1`; kenney `spaceEngineLow_000`; rd-metal `metal_slam_01` |

Not reachable when this was built, so not used: freesound.org and pixabay.com (both refused the build environment).
