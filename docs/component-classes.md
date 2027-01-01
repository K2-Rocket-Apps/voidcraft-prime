# Component classes: light, standard, capital, supercapital and strategic

Issue #271 ([ADR-0070](decisions/0070-component-classes-and-capital-armour.md)) builds every ship
system in up to three size classes. A **light** component is small-hull equipment: less output,
fewer features, less durable. A **standard** component is exactly what every component was before
classes existed. A **capital** component has scaled-up output and much more durability.

[ADR-0174](decisions/0174-supercapital-and-strategic-component-classes.md) adds two classes above capital:
**supercapital** (`_supercapital`) and **strategic** (`_strategic`), for the largest hulls. They are appended after
capital, so every existing class, wire code and saved component keeps its meaning; their numbers are in
[Supercapital and strategic](#supercapital-and-strategic) below. Drones, drone bays and drone fabrication stay
three-class by the owner's decision.

Every block id that predates Issue #271 is standard and behaves byte for byte as it did. A class
variant is its own block, named by one rule: the standard block's path plus `_light` or `_capital`
(`voidcraft:thruster_light`, `voidcraft:reactor_core_capital`). The rule is
`GradedBlocks.variant` in the domain, and the Fabric `*Ids` constants follow it
(`ComponentClassAssetsTest` checks both directions).

## What a class is, and is not

A class is a record attribute, `ComponentRecord.grade()`, not a component type. A light beam mount
is still `voidcraft:weapon/beam_mount`: the same capabilities, the same extension, found by the same
capability query. Each system looks up its tuning by the record's class. A class is chosen once, at
registration, from the block that was placed; no update path can change it. Replacing a block with
another class in the same cell is a new component that takes the new class's health, exactly as a
rotation is a new component (a same-class rotation still keeps its damage, ADR-0046 D4).

A component type admits `{STANDARD}` unless its descriptor says otherwise
(`ComponentTypeDescriptor.withSupportedGrades`). Registering or restoring a class the type does not
support is refused with `UNSUPPORTED_GRADE`.

## The tuning table

Standard is today's numbers in every row. Health is the component's structural hit points when
freshly placed.

| Family (standard block) | Light | Standard | Capital |
|---|---|---|---|
| **Every component: health** | 60 | 100 | 250 |
| Beam mount (`beam_mount`) | shot 150, capacitor 600, charge 120 W, reach 96, cycle 20 | shot 250, capacitor 1,000, charge 200 W, reach 128, cycle 20 | shot 625, capacitor 2,500, charge 500 W, reach 192, cycle 24, arc 8° |
| Phaser array (`phaser_array`, [ADR-0071](decisions/0071-phaser-arrays-weapon-banks-and-own-hull-interlock.md)) | shot 120, capacitor 480, charge 96 W, reach 96, cycle 24, arc 30° | shot 200, capacitor 800, charge 160 W, reach 128, cycle 24, arc 45° | shot 500, capacitor 2,000, charge 400 W, reach 192, cycle 28, arc 60°, heat 70/shot, thresholds 150/240/330 |
| Flak cannon (`flak_cannon`, Issue #716) | shell 150 EU, burst 2, proximity 1 m, 12 m/tick, range 150, capacitor 300, charge 40 W, cycle 20, arc 70° | shell 300 EU, burst 3, proximity 2 m, 10 m/tick, range 200, capacitor 600, charge 60 W, cycle 40, arc 60° | shell 600 EU, burst 5, proximity 3 m, 8 m/tick, range 300, capacitor 1,800, charge 150 W, cycle 60, arc 55°, Barrage (3 shells: 1,800 EU, 4x heat, 2.5x cycle) |
| Spinal mount (`spinal_mount`) | — (too large for a light hull) | shot 4,000, charge 400 W, reach 256, cycle 100 | shot 12,000, charge 1,200 W, reach 320, cycle 140, heat thresholds 720/1,200/1,680 |
| Launcher (`launcher_mount`) | missile rack: missiles only, 120 W | torpedo 400 W or missile 200 W | heavy torpedo tube: heavy torpedoes only (3,200 energy, radius 6), 900 W |
| Magazine (`launcher_magazine`) | 2 torpedoes or 6 missiles | 4 torpedoes or 12 missiles | 6 torpedoes or 18 missiles, reload ×0.8 |
| Point defense (`pointdefense_mount`) | 60° field, 17-tick cycle, automatic only | 75° field, 10-tick cycle | 90° field, 6-tick cycle, cooling 4/tick |
| Maneuvering thruster (`thruster`) | 100 kN, 4 W | 250 kN, 8 W | 4 MN, 32 W |
| Main / lift engine (`main_engine`, `lift_engine`) | 1 MN, 4 W | 2.5 MN, 8 W | 40 MN, 64 W |
| Reactor core (`reactor_core`) | 384 W, coolable at 100% | 1,024 W (ADR-0017 warp-core profile; still #241) | 4,096 W, coolable at 100% |
| Power storage (`power_storage`) | 38,400 watt-ticks, out 384 W, in 38 W | 102,400 watt-ticks, out 1,024 W, in 102 W | 409,600 watt-ticks, out 4,096 W, in 410 W |
| Shield emitter (`shield_emitter`) | weight 0.5, cannot overcharge | weight 1 | weight 4 |
| Search / survey array | range ×0.6, targets ×0.5, best tier one shallower | as configured | range ×1.5, targets ×2 |
| Life support unit | gas moved and watts ×0.5 | as configured | gas moved and watts ×4 |
| Jammer array | strength ×0.5, noise only (no TARGETED) | as configured | strength ×2 (capped at full strength), draw ×3 |
| Decoy launcher | strength ×0.5 | as configured | strength ×2 (capped at full strength), draw ×3, launches twice as often |
| Artificial gravity generator (`gravity_generator`) | — (no light class) | 48-block field, 10 W (ADR-0079) | 96-block field, 40 W |
| Warp coil (`warp_coil`) | 50 W charge, 12 W sustain, top factor 3 (0.7x) | 100 W, 25 W, top factor 5 (1.0x) | 400 W, 100 W, top factor 7 (1.4x) |
| Transwarp / Riptide core (`transwarp_core`, `riptide_core`, [ADR-0185](decisions/0185-warp-drives-factors-and-cores.md)) | 60 W while its drive is in hand, top factor 3 | 60 W, top factor 5 | 60 W, top factor 7 |

Where the table says "as configured", the standard hardware is configured in the domain and the
class is a factor of it; every other number is absolute.

A battery holds 100 ticks of its class's reactor core, gives out at most that core's watts, and charges at a
thousandth of its size a tick. A fifth of it is held back for life support: nothing else may draw it. A battery
saved at an old size (16, 32, 1,024, 8,192 or 65,536 watt-ticks) is read at the new size and keeps its energy
([ADR-0016](decisions/0016-power-generation-storage-allocation.md) Amendment 1).

## Supercapital and strategic

ADR-0174's two classes. Every number is read from the shipped model tuning; the full rationale and the owner's
required values are in [the five-class plan](design/five-class-expansion-plan.md) §3.

| Family | Supercapital | Strategic |
|---|---|---|
| **Every component: health** | 600 | 1,500 |
| Valkyrien Skies block mass | 4,000 kg (4× default) | 12,000 kg (12× default) |
| Shield emitter | 32,000 EU nominal, 48,000 overcharged; recharge weight 16 (64 EU/t); thresholds ×17; trip/collapse recovery ×1.4 | 250,000 EU nominal, 375,000 overcharged; recharge weight 75 (300 EU/t); thresholds ×76; recovery ×1.8 |
| Hull field emitter | 48,000 EU, radius 96, 64 EU a cell, 120 EU/t, breach fields to 192 cells, integrity 12,000, tractor resistance 780‰ | 200,000 EU, radius 128, 320 EU a cell, 400 EU/t, breach fields to 384 cells, integrity 40,000, resistance 860‰ |
| Beam mount | shot 2,000, capacitor 8,000, 1,400 W, reach 560, cycle 28, arc 6° | shot 6,000, capacitor 24,000, 3,800 W, reach 640, cycle 34, arc 5° |
| Phaser array | shot 1,400, capacitor 5,600, 1,000 W, reach 560, cycle 30, arc 90°, heat 110 | shot 3,600, capacitor 14,400, 2,400 W, reach 640, cycle 32, arc 90°, heat 160 |
| Spinal mount | shot 36,000, 3,000 W, reach 960, cycle 180 | shot 96,000, 7,500 W, reach 1,120, cycle 240 |
| Flak cannon | shell 1,200, burst 6, proximity 4, 7 m/tick, range 400, arc 50°, Barrage | shell 2,000, burst 8, proximity 5, 6 m/tick, range 500, arc 45°, Barrage |
| Nullstar launcher | 175,000 EU, 1,900 W, cycle 320, reach 528, corridor 84 | 250,000 EU (the pre-ADR-0174 capital round, whole), 2,500 W, cycle 350, reach 576, corridor 96 |
| Launcher | siege torpedo tube: 8,000 EU, radius 8, 1,800 W | strategic torpedo tube: 20,000 EU, radius 10, 3,200 W |
| Magazine | 6 siege torpedoes, reload ×0.7 | 4 strategic torpedoes, reload ×0.6 |
| Point defense | 110° field, 5-tick cycle, cooling 6 | 130° field, 4-tick cycle, cooling 8 |
| Maneuvering thruster | 16 MN, 128 W | 64 MN, 512 W |
| Main / lift engine | 160 MN, 256 W | 640 MN, 1,024 W |
| Reactor core | 16,384 W, coolable at 90% | 65,536 W, coolable at 80% |
| Power storage | 1,638,400 watt-ticks, out 16,384 W, in 1,638 W | 6,553,600 watt-ticks, out 65,536 W, in 6,554 W |
| Power conduit | `power_conduit_supercapital`: 512 W a cell | `power_conduit_strategic`: 2,048 W a cell |
| Search / survey array | 3,600 m / 9,600 m, targets ×3, draw ×4 | 7,200 m / 19,200 m, targets ×4, draw ×10 |
| Jammer / decoy | reach ×2, draw ×6; decoys three times as often | reach ×3, draw ×12; decoys four times as often |
| Life support unit | ×12 | ×32 |
| Gravity generator | 160-block field, 120 W | 256-block field, 320 W |
| Tractor emitter | 60 MN, 224 m | 240 MN, 288 m |
| Warp coil | rating 1,600, 400 W, top factor 8 (1.7x) | rating 6,400, 1,600 W, top factor 9 (2.0x) |
| Transwarp / Riptide core | 240 W while its drive is in hand, top factor 8 | 600 W, top factor 9 |

The capital Nullstar round is **reduced** to 100,000 EU (reach 480, corridor 72) by the same ADR; the 250,000 EU round
it fired before is now the strategic round, inherited whole.

### What the new classes trade

- **Reactors run hot.** A supercapital or strategic core can be driven past its coolable line, but only as a sprint:
  above it the core gains heat and must be derated or flushed. `CombatSteps.capReactors` holds the scenario ships at
  their coolable line.
- **Shields recharge slower than they grow.** Capacity, recharge and thermal thresholds have separate weights, so a
  strategic face holds 250 times a standard emitter but takes about 42 s to fill, and a collapse costs it longer.
- **Mass.** Every supercapital and strategic block is several times heavier than the VS default, so fitting one to a
  small hull does not make it uncontrollably fast.
- **A graded trunk.** A ship with SC or ST plants needs graded conduit to carry their output; plain conduit is rated
  32 W a cell as before. The conduit has no capital class. A capital plant too big for its plain conduit takes the
  supercapital trunk where it needs one: Endeavour 2's deck trunk (ADR-0185) is the case.

### Drones

Drones stay light, standard and capital. A supercapital or strategic component counts as capital work for the drone
rule (`RepairMaterialCatalog.workGrade`), so a capital drone repairs and replaces it, at the component's own higher
material cost.

### Notes on the rows

- **Shields.** A region's capacity, recharge and cooling scale by the summed weight of its
  operational emitters divided by 1000, instead of by an emitter count. A standard emitter weighs
  exactly 1000, so every standard-only region produces the same integer it did before. A region
  held up by light emitters alone has no overcharge headroom however many there are.
- **Reactors.** Light and capital cores run their own profiles (`ReactorTuning.lightCore()` and
  `capitalCore()`), under which a whole declared output is coolable: `ReactorClassCoolingTest` runs
  each flat out for 10,000 ticks from the shipped tuning and never reaches warning heat. The standard
  core is deliberately unchanged, and still cannot shed its declared 1,024 W (#241); a test pins that
  too, so whichever issue fixes #241 for the standard class moves it deliberately.
- **Launchers and magazines.** A magazine feeds only a launcher of its own class. The association
  system runs its nearest-launcher rule over same-class launchers, and an existing association to a
  launcher of another class is not kept. A capital tube launches a heavy torpedo; a light rack
  refuses torpedoes with `MUNITION_UNSUPPORTED`, and a capital tube refuses missiles the same way.
- **Point defense and jammers.** A light mount refuses `MANUAL` with `MODE_UNSUPPORTED`; a light
  jammer refuses `TARGETED`. Both are refused by name before anything is spent.
- **Actuators.** Every operational actuator is a load on its network; a standard one draws the 8 W
  every actuator drew before classes.

## Capital armour and hull markings

Four component-free hull blocks, for a capital hull such as the USS Cosco's. None of them carries
a class band: they are hull, not components.

| Block | Material profile (integrity / toughness / armour class) | Destroy cost | Defeated cell leaves | Look |
|---|---|---|---|---|
| `voidcraft:capital_armor` | `voidcraft:capital_armor` 96 / 24 / 64 | 2,368 | `voidcraft:slag` | gunmetal `#6E757E`, heavy recessed plate seams in brick-bonded belts |
| `voidcraft:capital_hull_plate` | `voidcraft:capital_hull_plate` 24 / 8 / 20 | 212 | air | light Starfleet grey `#B8BEC6`, subtly darker aztec panel lines, faint bevels |
| `voidcraft:hull_marking` | `voidcraft:hull_plate` 12 / 5 / 12 | 72 | air | flat near-black paint `#1C2026`, for lettering on the light hull |
| `voidcraft:hull_marking_light` | `voidcraft:hull_plate` 12 / 5 / 12 | 72 | air | flat off-white paint `#E8ECEF`, for lettering on dark areas |

Against a fresh capital armour cell, no turret and no standard torpedo cuts through in one hit: a
standard beam (250) removes 7 of 96 integrity, a capital beam (625) 23, a standard torpedo (2,000)
80. A heavy torpedo (3,200) or a spinal shot (4,000) defeats it, and the slag it leaves must still
be cleared. A capital hull plate is cut by one standard beam shot with 38 energy to spare, but a
light beam needs two. `CapitalArmourMaterialTest` holds every one of these numbers, read from the
shipped weapon tuning.

`hull_marking_light` is a paint colour, not the light component class; no discovery rule reads
either marking.

## Where a player sees the class

- **The item tooltip.** Every graded block's tooltip names its class and its headline ratings, from
  the same model tuning the server runs (`ComponentClassStats`, in common code, so a dedicated
  server loads it without client classes).
- **The block itself.** A light variant's texture carries a two-pixel blue-grey band across its
  lower third; a capital variant a three-pixel amber band with dark notches and a darker frame; a
  supercapital variant two violet bands with corner chevrons; a strategic variant edge rails, a wide
  cyan band with a centre diamond and an emissive seam. The marks differ in count, width and shape as
  well as colour, so the classes stay distinguishable without colour.
- **`/voidcraftdev inspect component`.** A light or capital component's line carries
  ` class=LIGHT` or ` class=CAPITAL` after its type. A standard one carries nothing, so every line a
  smoke script already matches is unchanged. See [`dev-commands.md`](dev-commands.md).
- **`/voidcraftdev lint`.** `launcher.magazine_class_mismatch` and
  `launcher.magazine_class_unmatched` warn at a magazine that cannot feed any launcher aboard.

Since ADR-0174 the systems display's projection carries each component's class (`ShipSystemsCodec`
version 4 appends its wire code to every component row), and the weapons list names a non-standard
weapon's class ("Strategic Nullstar launcher · ready"). The Engineering, Science, Tactical and Damage
Control consoles read other projections and do not show it yet (#844). Large energies and powers
on consoles and tooltips go through one compact formatter, `EnergyFormat` (16.4 kW, 375 kEU, 1.5 GW).

## Persistence

`ComponentCodec` version 3 writes one class byte per record, after the origin byte, as the stable
wire code (STANDARD 0, LIGHT 1, CAPITAL 2, SUPERCAPITAL 3, STRATEGIC 4), not the enum ordinal; the two
ADR-0174 codes are appended, so the format stays version 3 and every earlier file reads unchanged. Version 1 and 2 files decode every
record as STANDARD (`ComponentCodecGradeTest` holds a golden file of each), and a class code no
build has written is corrupt data rather than a guess. A restored class the catalog does not
support is refused whole, by name.

## Adding a family, or a class to one

A family that is built in classes registers every variant with one call:

```java
GradedBlocks.register(catalog, PHASER_ARRAY_BLOCK, ComponentGrade.all(), PHASER_ARRAY, TOPICS,
        (sample, grade) -> discover(sample, grade));
```

The rule is told the class of the block it is discovering and must author that class (a rule that
authors another class throws). Then the family's descriptor declares
`withSupportedGrades(...)`, its system looks its tuning up by `record.grade()`, the Fabric side
registers the `*_LIGHT`/`*_CAPITAL` ids, and `scripts/render-component-class-textures.py` gets the
family in its `FAMILIES` table. The phaser array and tractor emitter are not part of Issue #271 and
plug in this way when they land. The flak cannon (Issue #716) draws its own textures with
`scripts/render-flak-cannon-textures.py` and its turret models are hand-authored JSON.

## Regenerating the assets

```
python3 scripts/render-component-class-textures.py
python3 scripts/render-five-class-textures.py
python3 scripts/render-five-class-weapons.py
python3 scripts/render-five-class-flak.py
python3 scripts/render-five-class-machines.py
```

All five are deterministic and standard-library only, and `--check` on each of the last four fails when a committed file
differs from it. The first derives the light and capital variants' textures, blockstates and models from the committed
standard assets, and draws the capital hull and marking textures (16×16, no class band). The second draws only the
supercapital and strategic plate and armour textures (`checkFiveClassTextures`, `testFiveClassTextures`): every graded
family of those two classes has a model of its own from the other three, which share `scripts/five_class_models.py`
(its materials, checks and previews; `testFiveClassModels`). `python3 scripts/five_class_models.py sheet DIR` draws
each family's five classes side by side.

The supercapital and strategic weapon and defence parts (beam and spinal mounts, phaser array, launchers, magazine,
point defence, Nullstar and decoy launchers, jammer, shield and hull field emitters, cloaking device) have
models of their own, drawn by `python3 scripts/render-five-class-weapons.py` to the rules in
[`design/five-class-model-look.md`](design/five-class-model-look.md). `--preview DIR` writes a picture of each and
changes nothing else. The tractor emitter is not among them: `TractorLook` draws all five of its classes from one
model, and its block is only the plate under it (`EmitterBlockModelTest`).
`./gradlew checkFiveClassWeapons testFiveClassWeapons` (part of `build`) fails when a committed file differs from the
script or a model breaks those rules.

The flak cannons of those two classes are drawn by `python3 scripts/render-five-class-flak.py`: the base as a block
model, and the turret as one mesh a class in `assets/voidcraft/turret/`, which `FlakCannonRenderer` draws in parts
(house, cradle, each barrel, tracking dish) so that it traverses, elevates and recoils. The item shows the same turret.
`--preview DIR` pictures them beside the three smaller classes, at rest, aimed up, recoiling and hot
(`checkFiveClassFlak`, `testFiveClassFlak`). Those three keep the boxes the renderer builds itself.
`verification/issue-716-flak-cannon/capture.sh` photographs all five in a real client; its pictures are in
`verification/issue-716-flak-cannon/five-class/`.

The machines of those two classes (reactor core, power storage and conduit, the three engines, warp coil, life support,
gravity generator, search and survey arrays, transporter core, inhibitor and pattern buffer, holographic projector) are
drawn by `python3 scripts/render-five-class-machines.py` in the same way (`checkFiveClassMachines`,
`testFiveClassMachines`). A model that shows a state (a coil's charge, a conduit's load, a transporter machine's
condition) is one shape with a texture for each state. A nozzle that stands out of its block has its reach in
`ThrusterFlameMaterial`, so its flame starts at its mouth; the test compares the two.
