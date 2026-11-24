# Issue #779, Stage 3: repair drone models, animations and animated drone bays

Epic #777, Stage 3 Part 1. ADR-0172 (repair drone system) and ADR-0173 (GeckoLib 4).
Part 1 covers the Light and Standard drones. Part 2 (the Capital drone and the animated bay mechanisms) is
[further down](#part-2-capital-drone-and-animated-bay-mechanisms).

The measurements and captures below document the original Stage 3 delivery at `44ea002fe`.
The installed-bay revisions, current geometry checks, source workflow and occupied clips are in
[Repair drone fit and animation](../repair-drone-fit/README.md).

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

# Part 2: Capital drone and animated bay mechanisms

Built the same way as Part 1: Blockbench 5.2.2 (`geckolib_model`) driven through the Blockbench MCP. Each model was
built in its own fresh `new_project`. Scripts are in [`blockbench-scripts/`](blockbench-scripts/), and every model
gets its own `<id>.js` (geometry), `<id>_tex.js` / `bay_tex.js` (painted atlas) and `<id>_cfg.js` / `bay_anim.js`
(animations). Asset paths are under `modules/voidcraft-client/src/main/resources/assets/voidcraft/`. All JSON is
written at a 2-space indent by `install.py`.

## Capital (`repair_drone_capital`)

| Item | Value |
|---|---|
| Source | `art/blockbench/repair_drone_capital/repair_drone_capital.bbmodel` |
| Geometry | `geo/entity/repair_drone_capital.geo.json`: **57 bones, 385 cubes** |
| Animations | `animations/entity/repair_drone_capital.animation.json`: the same 15 states as Light and Standard |
| Texture | `textures/entity/repair_drone_capital.png` (2048 px over 256 UV) and `_glowmask.png` |
| Stowed envelope (`docked_idle`, max over the loop) | **2.356 x 1.535 x 2.743 blocks** (37.7 x 24.6 x 43.9 units), inside the 2.8 x 2.6 x 2.8 limit for Endeavour 2's 3x3x3 bay. The z margin is only 0.9 units. |
| Deployed (rest pose) | 2.90 x 1.42 x 3.57 blocks; hover 2.90 x 1.53 x 2.83; welding 2.90 x 1.77 x 3.60 |
| `check_rig` | `ready_to_animate: true`. Advisories only (see below). |
| `analyze_animation` | `issue_count: 0` on all 15 animations |

The Capital is its own heavy industrial design, not a scaled-up Standard:

- **Hull and markings:** a gunmetal 22 x 11 x 28 armoured hull with crimson armour and gold trim. It carries three
  gold grade pips, a `C-3` plate on top, `C-3` on the side armour and a rear label.
- **Lower arms:** two heavy lower arms, each with shoulder, upper, fore, wrist and tool segments. The right arm has a
  heavy welder with an extending `arm_right_welder`. The left arm has a three-claw gripper (two fingers and a thumb).
- **Aux arms:** two upper aux arms that fold up over the back. The right one has a plasma cutter with a spinning coil.
  The left one has an advanced diagnostic array that unfolds.
- **Thrusters:** four fold-up vectored thruster nacelles on booms, plus twin main engines.
- **Sensors:** a rotating sensor turret with a pitching head and iris, plus a spinning sensor mast.
- **Docking and underside:** dock spine, antenna, belly hatches and folding skids.

**Docked pose:** the nacelles fold up 75 degrees, the lower arms tuck under the hull and the aux arms fold up over the
back. That is how the drone fits the bay.

**`check_rig` advisories:**

- Eight `origin_not_at_joint` notes on the lower arm segments. The arms lie horizontal and each pivot sits on its
  hinge axis. The tool's creature heuristic expects vertical limbs, so these are false positives.
- No legs.
- `unpaired_side`: the tools are asymmetric on purpose.

**`check_model`:** after `fix_z_fighting` (268 coplanar faces fixed, 0 left), only `texel_density_mismatch` (on tiny
faces) and the intentional asymmetry remain.

**Disclosure:** `anim_gen.js` gained a `densify()` pass for Part 2. In looping animations, any channel with fewer than
4 keys gets 5 loop-closed keys of servo micro-motion (at most 0.8 degrees, 0.03 units, 4% scale), so held parts
don't freeze dead. This is also what clears `analyze_animation`'s `too_few_keyframes` check on static holds. The
committed Light and Standard assets were generated before this change and were **not** regenerated. Re-running the
current `anim_gen.js` on them would add densify keys and the left-arm twist option.

Previews are in `/workspace/repair-drone/previews/stage3/capital/` on the box:

- Stills: front, side, three-quarter and rear three-quarter for rest, docked, tools deployed, weld repair,
  component repair, inspect scan and damaged limp.
- Clips (MP4 and GIF): `startup_launch`, `tools_repair`, `dock_clamp` and `emergency_damaged`.

## Animated drone bays (GeckoLib block-entity models)

| Bay | Id | Bones / cubes | Texture | Model envelope (closed / fully open) |
|---|---|---|---|---|
| Endeavour family 3x3 roof bay (E-DB1) | `drone_bay_endeavour` | 57 / 155 | 1024 px over 256 UV and `_glowmask` | 3.64 x 4.16 x 3.64 / 3.64 x 4.17 x 6.06 blocks |
| Endeavour 2 capital variant | (same geo and animations) | - | `drone_bay_endeavour_capital.png` and `_glowmask` | texture variant only, identical UV layout (checked) |
| Strake compact wing bay (S-DB1 / S-DB2) | `drone_bay_strake` | 44 / 165 | 1024 px over 256 UV and `_glowmask` | 3.64 x 4.16 x 3.64 / 6.06 x 4.17 x 3.64 blocks |
| Bastion 4x4 shaft bay | `drone_bay_bastion` | 62 / 183 | 1024 px over 512 UV and `_glowmask` | 4.62 x 10.19 x 4.62 / 8.04 x 10.19 x 4.62 blocks |

Files for each bay:

- `geo/block/<id>.geo.json`
- `animations/block/<id>.animation.json`
- `textures/block/<id>.png` and `_glowmask.png`
- `art/blockbench/<id>/<id>.bbmodel`

**Envelope notes:**

- Footprints are wider than the 3x3 or 4x4 cell because the coaming and corner beacons sit on the surrounding hull
  skin.
- Fully open, the door leaves slide out under the hull (Endeavour: fore and aft; Strake: inboard and outboard;
  Bastion: east and west). Doors are **visual only**. The server owns the physical seal and collision (Stage 5).

**Anchors:**

- Endeavour and Strake: the origin is the bottom centre of the cradle-deck cell. The compartment is model y 16..64
  and the door is y 64..80.
- Strake: +X is outboard. The starboard bay S-DB2 uses the same model turned 180 degrees about Y.
- Bastion: the origin is the centre of the 4x4 footprint, so the Stage 5 renderer must offset by half a block on X
  and Z. Heights: hall y 16..80, inner iris 80..96, shaft 96..160, outer door 160..176.

### Mechanisms

- **Endeavour:**
  - Three telescoping armoured slats per side (`door_{south,north}_seg_1..3`) slide 24.5 units with a stagger, plus
    seal strips and four retracting bolts.
  - A scissor-lift cradle (two scissor pairs) raises the platform 13 units.
  - Four skid clamps open 55 degrees.
  - Two capture guides have articulated jaws.
  - Lights: 12 chase guide lights, 4 pad lights, 4 rotating beacons and 2 status lamps.
- **Strake:**
  - Hull-matched outboard and inboard leaves slide 24.6 units under the wing skin (the inboard leaf trails by 0.15),
    with three bolts.
  - A parallelogram-link cradle swings from 12 to 60 degrees, so it moves up and aft.
  - Clamps and capture guides with jaws.
  - Lights: 12 guide lights, 4 pad lights, 2 beacons and fore/aft status lamps.
- **Bastion:**
  - A segmented two-leaf armoured outer door, each leaf in two segments, sliding 32.4 units, with bolts and a seal.
  - A four-petal inner iris hatch: the petals slide diagonally with a twist, with bolts and a seal.
  - A 106-unit lift platform runs up corner rails, with heavy clamps and capture guides.
  - Lights: rail chase lights, 8 rim lights, 4 beacons and status lamps on the rails.

### Animation states (all three bays)

The 11 states are named `animation.<id>.<state>`. `closed_idle`, `approach_lights` and `fault_emergency` loop. The
rest hold on their last frame.

| State | Endeavour / Strake | Bastion (airlock order) |
|---|---|---|
| `closed_idle` | sealed; slow status glow; clamp pressure check | same |
| `power_up` | lamps and beacons wake; cradle unlocks | same, plus the lift unlocks |
| `unlock` | door bolts retract and the seal drops | **iris** bolts retract and the iris unseals |
| `open` | doors slide open | **iris** opens |
| `cradle_raise` | cradle rises to the launch position | lift rises up the shaft, then the iris closes and seals below it |
| `cradle_release` | clamps release | outer door unbolts, unseals and opens, then the clamps release |
| `approach_lights` | guide-light chase toward the cradle; beacons spin | same (rail chase) |
| `cradle_capture` | capture guides and jaws close; cradle lowers | same at the top of the shaft |
| `clamp` | skid clamps close | same |
| `close` | doors close, bolt and seal | outer door closes and seals, iris opens, lift lowers, iris closes |
| `fault_emergency` | drives closed and sealed; beacons at 720 degrees/s; status lamps flash; bolts cycle | same, plus a lift shudder |

**How the states are keyed:**

- Each state keys the **whole** mechanism, so any state stands on its own. GeckoLib's controller transition blends
  between them.
- Lights are emissive cubes switched by scale and glow through the `_glowmask`.

### Bay checks

- **`fix_z_fighting`:** Endeavour 46 fixed, Strake 74 fixed, Bastion 58 fixed; 0 remaining on all three.
- **`check_model`:** only `floating_part` remains. These are hull-mounted islands such as the coaming, beacons, wall
  guide lights, status lamps and cradle base. They sit on hull blocks that are not part of the bay model. (Before
  the final build, pad-light lenses, beacon reflectors and a capture-guide ram were fixed so they are seated.)
- **`check_rig`:** "no rig detected". The tool only looks for creature rigs.
- **`analyze_animation`:** reports `issue_count: 1` (`no_visible_motion`) on all 33 bay animations. Its motion
  report is empty (`"motion": {}`) because it only tracks hand, foot, head and tail tips, and a mechanism has none.
  It reported no loop-closure, keyframe-count or interpolation issues.
- **Mechanism travel:** measured by `motion.js` instead. It samples world-space bone travel against the closed pose
  at 24 points per animation:

| Bay | `unlock` | `open` | `cradle_raise` / lift | `fault_emergency` | Lamp bones switching per state |
|---|---|---|---|---|---|
| Endeavour | bolts 2.6 | door stack 27.1 | cradle +13 (31 bones moving) | bolts cycle 1.6 | 18-24 |
| Strake | bolts 2.6 | leaves 27.3 | parallelogram swing (20 bones moving) | bolts cycle 1.6 | 18-22 |
| Bastion | iris bolts 2.4 | iris petals 45.8 | lift 106 (21 bones moving) | bolts 1.6, lift shudder 0.8 | 29-32 |

### Bay previews (Blockbench, box only)

Bay previews are in `/workspace/repair-drone/previews/stage3/bays/`:

- **Stills:** front, side and three-quarter for each bay in four states:
  - Endeavour and Strake: closed, open, open_raised, captured_clamped.
  - Bastion: closed, iris_open, raised_outer_open, captured_clamped.
- **Bastion detail shots:** the lift top and the hall iris.
- **Endeavour 2 capital variant:** two three-quarter stills.
- **Clips (MP4 and GIF) for each bay:**
  - `launch_cycle`: closed_idle, power_up, unlock, open, cradle_raise, cradle_release, approach_lights.
  - `recovery_cycle`: approach_lights, cradle_capture, clamp, close, closed_idle.
  - `fault_emergency`.

## Part 2 gaps and follow-ups

- **Clamp sizing:** clamp spans are sized for the Capital's skids. A Light or Standard drone in the same bay would
  not visually meet its clamp jaws. Stage 5/6 can add clamp-reach keys per class or a per-class bone offset.
- **Previews without the hull:** bays are previewed on their own. Door leaves that retract under the hull and the
  hull-mounted parts reported as `floating_part` only read correctly once they are placed in the ship hull.
- **Door side faces:** they use the hull-plating `tile` paint, so a door edge shows a cut tile pattern.
- **Endeavour 2 capital bay:** a texture variant only (same geometry). The block entity must pick the texture.
- **Strake starboard bay:** the port model turned 180 degrees about Y, not a mirrored mesh.
- **Light and Standard:** not regenerated with the Part 2 `densify()` / `twist` animation-generator changes.
- **Not checked in Minecraft:** no block entity, renderer or entity uses these models until Stages 5-6. No Minecraft
  client was started.
