# ADR-0070: Component classes (light, standard, capital) and capital armour

- **Status:** **Accepted**
- **Decision date:** 2026-09-28
- **Owning issue:** [Issue #271](https://github.com/CrazyMan28/voidcraft-prime/issues/271)
- **Extends:** [ADR-0054](0054-layered-hull-armour-doctrine.md) (two capital armour materials);
  [ADR-0017](0017-reactor-heat-coolant-overload.md)'s reactor profiles (a profile per class);
  [ADR-0046](0046-placed-thruster-orientation-and-discovery-refusal.md) D4 (what a re-authored
  component keeps).
- **Reference:** [`docs/component-classes.md`](../component-classes.md) holds the full tuning table.
- **Verification:** `ComponentGradeTest`, `ComponentClassTuningTest`, `ShieldEmitterWeightTest`,
  `ReactorClassCoolingTest` (model); `ComponentRegistryGradeTest`, `GradedBlocksTest`,
  `GradedDiscoveryParityTest`, `LauncherClassTest`, `CapitalArmourMaterialTest` (domain);
  `ComponentCodecGradeTest` (persistence); `ComponentClassPlacementIntegrationTest` (adapter-fake);
  `ComponentClassAssetsTest`, `ShipLintLauncherTest`, `DevInspectionsClassTest`, the widened
  `FleetScenarioIntegrationTest`, `ClientAssetCompletenessTest` (bootstrap); every `./gradlew build`.

## Context

Every ship system existed in one size. A corvette and a capital ship were built from the same
turret, the same reactor core and the same emitter, so neither could be told apart by what it was
fitted with, and a capital hull had no armour heavier than a belt one standard beam volley erodes.
Issue #271 asks for three classes of every system and a capital armour, without changing a single
existing block's behaviour.

## Decisions

### D1. A class is a record attribute, not a component type

`ComponentGrade { LIGHT, STANDARD, CAPITAL }` is the twelfth component of `ComponentRecord` and the
sixth of `DiscoveredComponent`. Both keep their old constructors, which mean STANDARD. A light beam
mount is still `voidcraft:weapon/beam_mount`: same capabilities, same extension, found by the same
capability query, so no system grows a second index and no query had to change. What the class
changes is the tuning each system looks up for the record (`WeaponTuning.forKind(kind, grade)`,
`ReactorTuning.profileFor(declared, grade)` and so on), and every one of those lookups returns
exactly the old tuning for STANDARD.

The alternative — a type per class (`weapon/beam_mount_light`) — would have tripled every
capability query, every `byCapability` consumer and every codec switch, and made "is this a beam
mount" a set-membership question everywhere. It was rejected.

### D2. A class is chosen once, from the block, and never changes

The class comes from the block that was placed, through the discovery rule, and is fixed at
registration: `ComponentRegistry.update` takes health, state and extension and nothing else, and
`relocate`, `transferOwnership`, `dropLiveState`/`restoreShip` and every event carry the class
through (`ComponentRegistryGradeTest` walks each path). A descriptor admits `{STANDARD}` unless it
declares more with `withSupportedGrades`, and registering or restoring a class it does not admit is
refused with a new, named `ComponentFaultCode.UNSUPPORTED_GRADE`; a restore is refused whole.

Discovery reconciliation matches type, placement **and class**. A different class in the same
cell, facing the same way, is a replacement, exactly as a rotation is. Only a same-class
predecessor lends its health and operating state to its re-authored successor (ADR-0046 D4): a
standard thruster at 40/100 swapped for a light one comes back at the light class's 60/60, because
carrying 40/100 onto a class rated 60 is a record that cannot exist, and carrying it onto a capital
one would read as damage nobody did.

### D3. One block id rule

A class variant is its own block: the standard path plus `_light` or `_capital`
(`GradedBlocks.variant`). A family registers every class's discovery rule with one call,
`GradedBlocks.register(catalog, standardBlock, grades, type, topics, rule)`, which tells the rule the
class it is discovering and throws if the rule authors another. The Fabric `*Ids`/`*Registrations`
follow the same names, `ComponentClassAssetsTest` checks the two sides agree in both directions,
and `ClientAssetCompletenessTest` that every id has its assets. Every variant is priced by the same
material profile as its standard block.

Sixteen families are graded; the spinal mount has no light class (too large for a light hull).
The phaser array and the tractor emitter are not part of this issue and plug in through the same
helper.

### D4. Per-class tuning, with STANDARD exactly today's

The full table is in [`docs/component-classes.md`](../component-classes.md). Three rows needed more
than a number:

- **Shields.** `ShieldPowerMath` scaled capacity, recharge and cooling by an operational-emitter
  count. It now scales them by `Σ weight / 1000`, where an emitter weighs 500 light, 1000 standard
  and 4000 capital (`ShieldEmitterSupport`). A standard-only region sums to `1000·n` and yields the
  same integers the count did, so every existing shield number is unchanged. Whether a region may
  overcharge is carried alongside the weight, because it is not a function of it: a region held up
  only by light emitters cannot overcharge however many there are.
- **Reactors.** Light and capital cores run their own `ReactorProfile`s under which the whole
  declared output (384 W and 4,096 W) is coolable; `ReactorClassCoolingTest` runs each flat out for
  10,000 ticks from the shipped tuning. The standard core keeps ADR-0017's warp-core profile and so
  still cannot shed its 1,024 W: #241 is **not** fixed for the standard class, and a test pins that
  so the issue that fixes it moves it on purpose.
- **Launchers.** A light launcher is a missile rack and a capital launcher a heavy torpedo tube; a
  capital tube's torpedo is `WarheadSpec.heavyTorpedoDefaults()` (3,200 energy, radius 6, inside
  every shipped damage ceiling). A munition the class cannot chamber is refused with
  `LauncherFaultCode.MUNITION_UNSUPPORTED`, appended last so every ordinal a readiness codec already
  carries keeps its meaning. A magazine feeds only a launcher of its own class; the association
  system's nearest-launcher rule runs over same-class launchers only, and the shipyard lint warns at
  a magazine that no launcher aboard can take.

Features a class gives up are refused by name, never silently: a light point-defense mount refuses
`MANUAL` (`PointDefenseFaultCode.MODE_UNSUPPORTED`), a light jammer refuses `TARGETED`.

### D5. Persistence: codec version 3, one byte

`ComponentCodec` goes from version 2 to 3 and writes one class byte per record after the origin
byte, as the stable wire code (STANDARD 0, LIGHT 1, CAPITAL 2), never the enum ordinal —
declaration order is size order. STANDARD is 0 so an absent byte and an explicit standard byte mean
the same thing. Version 1 and 2 files decode as STANDARD (golden files of each in
`ComponentCodecGradeTest`), and are re-saved at version 3. An unknown class code is corrupt data.
An older writer refuses a non-standard record rather than dropping its class. The measured cost is
exactly one byte a record: the 150-component benchmark ship goes from 15,924 to 16,074 bytes.

### D6. Capital armour and hull markings

Two new materials in `ProductionMaterialCatalog`, extending ADR-0054's layered doctrine:
`capital_armor` 96/24/64 (destroy cost 2,368, leaves slag) and `capital_hull_plate` 24/8/20
(destroy cost 212, leaves air). No turret and no standard torpedo cuts a fresh capital armour cell
in one hit; a heavy torpedo or a spinal shot does. Two dressing blocks, `hull_marking` and
`hull_marking_light`, are flat paint (near-black and off-white) priced as `hull_plate`, with no
component. All four are drawn procedurally by `scripts/render-component-class-textures.py` as a
light Starfleet-grey aztec skin, gunmetal armour belts and two flat paints, for the USS Cosco, and
carry no class band.

### D7. Where a class is visible

The item tooltip (from the model tuning the server runs, in common code), a texture band (blue-grey
two pixels for light, amber three pixels for capital, so width distinguishes them without colour),
`inspect component`'s ` class=` suffix on non-standard lines only (every existing line is standard
and unchanged), and the shipyard lint. The bridge consoles do not show the class: each reads a
replicated projection whose wire format would need a field, which is left to a follow-up.

### D8. The fleet scenario's corvettes are light hulls

`ScenarioHulls.corvette` builds its two cores, turret and emitter from the light class. Its cores
are coolable flat out, so `FleetScenario` no longer caps them against #241. A torpedo boat's tube,
magazine and search array stay standard. Every other scenario hull stays standard. The
`FleetScenarioIntegrationTest` outcome did not move — the player still puts Corvette 1 out, and the
others still fight — so it is not re-baselined; it gains assertions that the corvettes' components
are light and the torpedo boat's launcher and magazine standard.

## Consequences

- Every existing block, save and scenario behaves as before; the only existing-test changes are the
  codec size pins (one byte a record), the fault-code count (one new code), and two scenario
  geometry tests that located the corvette's turret by the standard block id.
- A new family, or a new class of an existing one, is one `GradedBlocks.register` call, a descriptor
  declaration, a tuning lookup, the Fabric ids and a `FAMILIES` entry in the texture script.
- #241 remains open for the standard reactor core.
