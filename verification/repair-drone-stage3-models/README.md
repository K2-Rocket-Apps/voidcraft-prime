# Issue #779, Stage 3 Part 1: Light and Standard repair drone models and animations

Epic #777, Stage 3 Part 1. ADR-0172 (repair drone system) and ADR-0173 (GeckoLib 4).
Part 2 (Capital drone and the animated bay doors, cradles and clamps) is still to do.

## How the models were authored

Both drones were built in Blockbench 5.2.2 (GeckoLib Models & Animations plugin, `geckolib_model` format) through
the Blockbench MCP on the box. The scripts in [`blockbench-scripts/`](blockbench-scripts/) ran inside Blockbench
through the MCP `execute_script` tool. They create real Blockbench groups, cubes, per-face UVs, the painted
texture and keyframed `Animation` objects. Other MCP tools did the rest of the work: `new_project`, `fix_z_fighting`
(coplanar faces), `check_rig` (rig audit), `screenshot_views` (review) and the bedrock/GeckoLib codec export. No
Blender or Python modelling was used. `install.py` only re-indents the exported JSON to two spaces.

| Asset | Light (`repair_drone_light`) | Standard (`repair_drone_standard`) |
|---|---|---|
| Source | `art/blockbench/repair_drone_light/repair_drone_light.bbmodel` | `art/blockbench/repair_drone_standard/repair_drone_standard.bbmodel` |
| Geometry | `geo/entity/repair_drone_light.geo.json` (31 bones, 176 cubes) | `geo/entity/repair_drone_standard.geo.json` (42 bones, 264 cubes) |
| Animations | `animations/entity/repair_drone_light.animation.json` (15) | `animations/entity/repair_drone_standard.animation.json` (15) |
| Texture | `textures/entity/repair_drone_light.png` (1024 px over 128 UV) and `_glowmask.png` | `textures/entity/repair_drone_standard.png` (1024 px over 128 UV) and `_glowmask.png` |
| Span (rest) | 16.6 x 10.2 units (about 1.0 block wide) | 20.2 x 11.3 units (about 1.26 blocks wide) |
| `check_rig` | `ready_to_animate: true` (advisory only: no legs) | `ready_to_animate: true` (advisory only: no legs; tool heads are asymmetric on purpose) |

Asset paths are under `modules/voidcraft-client/src/main/resources/assets/voidcraft/`.

### Light: compact scout-maintenance pod

Low, stepped and chamfered pearl hull with a cyan Light-class livery (one grade pip, `L-1` side plates). It has a
large octagonal optical eye on a `sensor_head` bone. Two lightweight vectored ducted thrusters sit on fold-up pylons,
with a rear booster. Two compact 3-segment arms carry a micro welder (right) and a diagnostic scanner (left). It also
has belly tool-bay doors, fold-away skids, a dock latch and an antenna.

### Standard: production industrial drone, evolved from the approved PoC

Armoured white and industrial-orange chassis (two grade pips, `S-2` side armour) with:

- a detailed nose band;
- a rotating `sensor_turret` with a pitching `sensor_head`;
- four independent vectored thruster assemblies, each on its own fold-up boom with a gimbal ring, intake, nozzle and
  amber exhaust core;
- two 3-segment arms with armour, pistons and hydraulic lines;
- a right tool changer with a sliding welder (`arm_right_welder`) and a spinning cutter disc (`arm_right_cutter`);
- a left gripper (`arm_left_finger_upper` and `arm_left_finger_lower`) with a sliding diagnostic probe
  (`arm_left_probe`);
- belly arm-bay doors, skids, a dock spine with lugs;
- a rear material pod with an opening `cargo_hatch` for material handling.

### Animation states (both classes)

`docked_idle`, `startup`, `launch`, `flight_hover`, `flight_forward`, `inspect_scan`, `tool_deploy`,
`weld_repair`, `component_repair`, `tool_retract`, `dock_approach`, `dock_clamp`, `emergency_recall`,
`damaged_limp` and `shutdown`. They are named `animation.<id>.<state>`.

- Looping states: idle, hover, forward flight, scan, weld, component repair, emergency recall and limp.
- One-shot transitions hold on their last frame (`hold_on_last_frame`), so server-driven state changes blend from a
  stable pose.

Animations move local bones only. All world motion (launch path, flight, docking position) stays server-owned, as
ADR-0172 requires.

## Previews (Blockbench, box only)

Preview media lives outside the repo, on the box under `/workspace/repair-drone/previews/stage3/`. Each class has a
`light/` or `standard/` folder with:

- front, side, three-quarter and rear three-quarter views;
- a tools-deployed and a docked three-quarter view (Standard adds a component-repair view);
- MP4 and GIF clips.

Every image and clip is a Blockbench viewport capture, not Minecraft.

## Checks

- `./gradlew checkFormat`: `CLEAN: no formatting findings.`
- Not yet checked in a real Minecraft client: these models get no entity or renderer until Stage 6. The GeckoLib
  runtime path was proven in Stage 2 (`verification/repair-drone-geckolib-poc/`).
