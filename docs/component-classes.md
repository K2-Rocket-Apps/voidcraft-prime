# Component classes: light, standard and capital

Issue #271 ([ADR-0070](decisions/0070-component-classes-and-capital-armour.md)) builds every ship
system in up to three size classes. A **light** component is small-hull equipment: less output,
fewer features, less durable. A **standard** component is exactly what every component was before
classes existed. A **capital** component has scaled-up output and much more durability.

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
| Power storage (`power_storage`) | 16 watt-ticks | 32 watt-ticks | 1,024 watt-ticks |
| Shield emitter (`shield_emitter`) | weight 0.5, cannot overcharge | weight 1 | weight 4 |
| Search / survey array | range ×0.6, targets ×0.5, best tier one shallower | as configured | range ×1.5, targets ×2 |
| Life support unit | gas moved and watts ×0.5 | as configured | gas moved and watts ×4 |
| Jammer array | strength ×0.5, noise only (no TARGETED) | as configured | strength ×2 (capped at full strength), draw ×3 |
| Decoy launcher | strength ×0.5 | as configured | strength ×2 (capped at full strength), draw ×3, launches twice as often |
| Artificial gravity generator (`gravity_generator`) | — (no light class) | 48-block field, 10 W (ADR-0079) | 96-block field, 40 W |

Where the table says "as configured", the standard hardware is configured in the domain and the
class is a factor of it; every other number is absolute.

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
  lower third; a capital variant a three-pixel amber band with dark notches and a darker frame. The
  bands differ in width as well as colour, so the classes stay distinguishable without colour.
- **`/voidcraftdev inspect component`.** A light or capital component's line carries
  ` class=LIGHT` or ` class=CAPITAL` after its type. A standard one carries nothing, so every line a
  smoke script already matches is unchanged. See [`dev-commands.md`](dev-commands.md).
- **`/voidcraftdev lint`.** `launcher.magazine_class_mismatch` and
  `launcher.magazine_class_unmatched` warn at a magazine that cannot feed any launcher aboard.

The Engineering, Science and Tactical consoles do not show a component's class yet. Every one of
them reads a replicated projection whose wire format would need a new field; that is left to a
follow-up rather than widened here.

## Persistence

`ComponentCodec` version 3 writes one class byte per record, after the origin byte, as the stable
wire code (STANDARD 0, LIGHT 1, CAPITAL 2), not the enum ordinal. Version 1 and 2 files decode every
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
```

It is deterministic and standard-library only. It derives every class variant's textures,
blockstates and models from the committed standard assets, and draws the four capital hull and
marking textures procedurally (16×16, no class band).
