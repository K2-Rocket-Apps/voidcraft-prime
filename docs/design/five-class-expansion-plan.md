# Five-class expansion: Supercapital and Strategic components, four new ships

- **Status:** `[PROPOSED]`. This is the owner's planning baseline for the five-class epic. Nothing in it ships until a
  child issue's acceptance passes. [ADR-0174](../decisions/0174-supercapital-and-strategic-component-classes.md)
  records the architectural decisions.
- **Date:** 2026-11-27.
- **Extends:** [ADR-0070](../decisions/0070-component-classes-and-capital-armour.md) (component classes),
  [ADR-0148](../decisions/0148-hull-polarization-breach-fields-and-cloaking.md) (hull fields),
  [ADR-0165](../decisions/0165-nullstar-ship-impacts.md) (Nullstar), and ADR-0013/0048 (shields).
- **Coordinates with:** the collision epic #643, especially B1 #648 (mechanical materials), C5 #672 (kinetic shields),
  C7 #674 (polarization under impact), D6 #682 (damper capacity) and F5 #690 (capital scale), and the repair drone epic #777 (drones themselves stay three-class).
- **Markers:** as in the collision plan. `[BASELINE]` is code on `develop` today. `[PLANNED]` is decided here and owned by
  an issue. `[PROPOSED]` is a starting value an issue must confirm by measurement. `[OPEN]` is an owner decision.

The goal is to grow `ComponentGrade` from three classes to five:

| Class | Name | Wire code | Block suffix |
|---|---|---|---|
| 1 | LIGHT | 1 | `_light` |
| 2 | STANDARD | 0 | (none) |
| 3 | CAPITAL | 2 | `_capital` |
| 4 | SUPERCAPITAL | **3** (new) | `_supercapital` (new) |
| 5 | STRATEGIC | **4** (new) | `_strategic` (new) |

It also adds the USS Endeavour 4 (all Supercapital) and Endeavour 5 (all Strategic), and two original ships. The aim
throughout is to extend the existing architecture, not build beside it.

---

## 1. Audit: what the three-class system is today

### 1.1 The grade itself `[BASELINE]`

- `ComponentGrade` (`voidcraft-model/.../component/ComponentGrade.java`) has three constants. Declaration order is size
  order. Each constant carries a wire code (STANDARD 0, LIGHT 1, CAPITAL 2), a fresh health (60/100/250) and a block
  suffix. `scale(standard, permille, min)` is the shared factor helper.
- `ComponentRecord.grade()` is a record attribute, not a type (ADR-0070 D1). It is fixed at registration (D2). The block
  id rule is `GradedBlocks.variant` (D3). Persistence is one wire-code byte in `ComponentCodec` v3 (D5).
- `ComponentGradeTest:29` asserts that codes **3 and 4 are unknown**. Making them known is a deliberate change.

### 1.2 Graded families `[BASELINE]`

| Family | Grades today | Tuning lookup |
|---|---|---|
| Beam mount, phaser array, flak cannon, Nullstar launcher | L S C | `WeaponTuning.forKind`, `FlakTuning`, `NullstarTuning` |
| Spinal mount | S C | `WeaponTuning` (`supports` refuses SPINAL+LIGHT) |
| Launcher mount, magazine | L S C | `LauncherTuning`, `MagazineTuning`, `ProjectileTuning` |
| Point defense | L S C | `PointDefenseTuning` |
| Maneuvering thruster, main engine, lift engine | L S C | `ThrusterRatings` (absolute newtons and watts) |
| Reactor core, power storage | L S C | `PowerBlockRatings`, `ReactorTuning.profileFor` |
| Shield emitter | L S C | `ShieldEmitterSupport` weight 500/1000/4000 |
| Search array, survey array | L S C | `SensorArrayTuning.inClass` (permille) |
| Life support | L S C | `LifeSupportMath` |
| Jammer, decoy launcher | L S C | `EwarEmitterTuning`, `SpoofTuning` |
| Warp coil | L S C | `WarpCoilRatings` |
| Tractor emitter | L S C | `TractorTuning` |
| Hull field emitter (polarization and breach fields), cloaking device | L S C | `HullFieldTuning`, `CloakTuning` |
| Transporter core, inhibitor | L S C | `TransporterTuning`, `InhibitorRatings` |
| Pattern buffer, holo projector | S C | `PatternBufferRatings`, `ProjectorRatings` |
| Artificial gravity generator (also the inertial damper) | S C | `GravityFieldRatings` |
| Repair drones, drone bays | L S C (drone class and the bay's largest class) | `DroneClass`, `DroneEnvelope`, `RepairMaterialCatalog` |

These are registered through `GradedBlocks` but standard-only: transporter pad, beacon, brig receiver and emitter;
armory rack; and computer core.

These are not graded: power conduit, breaker, consumer and emergency cable; ordinary generator; doors, airlock
controller, bay leaf, turbolift, hull camera, hangar console and every console. No coolant or radiator component exists:
coolant lives inside the reactor profile.

Capital armour and plate are materials, not components: `capital_armor` (96/24/64, destroy cost 2,368) and
`capital_hull_plate` (24/8/20, cost 212). They are listed in `ProductionMaterialCatalog`.

### 1.3 Where three classes are assumed (the risk register)

Each item is a defect the new classes would trigger, and each is owned by an issue in §7.

| # | Where | What breaks with five classes | Severity |
|---|---|---|---|
| R1 | `ComponentGrade.all()` is `EnumSet.allOf`; 15 domain `GRADES` constants use it | Adding constants **silently widens every family**. Discovery rules get registered for blocks that do not exist, and `ComponentClassAssetsTest` fails. | Blocker |
| R2 | About 45 main files have exhaustive `switch (grade)` blocks | They fail to compile. This is good, because the compiler lists them, but every arm needs a real decision. | High |
| R3 | `==CAPITAL ? … : STANDARD`-style ternaries: `PatternBufferRatings:33`, `EwarEmitterTuning:88,113`, `SpoofTuning:78`, `FlakTuning:213`, `ProjectileTuning:44`, `ShieldEmitterSupport:120`, `PointDefenseTuning:132`, `LifeSupportMath:150`, `TransportOperations:2602,3124,3726`, `LauncherDiscoveryRules:120`, `EwarTypes:143`, `RepairDroneSystem:252`, `ThrusterTypes:146`, `ComponentClassStats` (9 sites), `RepairDroneEntity:383`, `RepairDroneModel:114`, `RepairDroneRenderer:161`, `CombatAudio:108-112,370,373`, `TacticalBanksPresentation:170`, `NullstarWaveScheduler:195`, `TransporterConsoleSource:239`, `EndeavourThreeHull:110`, `CombatSteps:213`, `DevInspections:387` | A new class **silently behaves as STANDARD or as CAPITAL**. This is the dangerous class of defect, because it compiles. | Blocker |
| R4 | `WeaponFireClientNetworking:138` parses the class from the block-path suffix | `_supercapital` and `_strategic` both read as STANDARD on the client. | High |
| R5 | `TacticalReadinessCodec` v4 packs the class into **2 bits** (mount byte, bank byte, tractor byte); the tractor byte has no spare bit | Ordinal 4 (STRATEGIC) does not fit. Needs a codec v5. | Blocker |
| R6 | `FlakCameraKick:19-25`, `FlakImpactPlan:117-123` are **length-3 arrays indexed by ordinal**; `FlakBurstPlan`/`FlakImpactPlan` do arithmetic on the ordinal | `ArrayIndexOutOfBoundsException` on the client, and runaway scaling. | High |
| R7 | Ordinal-as-byte wire formats: `ShipSystemsCodec:347,357,405,416`, `HullFieldWire`, `TransporterShipStatus`, `TransporterConsoleView`, `FlakTurretPackets` | They are safe only because new constants are **appended**. A golden test must pin that. | Medium |
| R8 | `TransporterConsoleScreen:821` uses `grade().name().charAt(0)` | STANDARD, SUPERCAPITAL and STRATEGIC all show as "S". | Medium |
| R9 | `TacticalReadinessProjector:473` and `DroneConsoleScreen:114` take size order from the ordinal | They are correct only while declaration order stays size order. Pin it. | Low |
| R10 | Shield heat thresholds (60/120/200) are **absolute**, while overcharge heat grows with summed weight | A stacked Supercapital or Strategic face would trip within ticks of overcharging. This already affects capital stacks. | High |
| R11 | Shield impact absorbs `min(hit, floor(charge))`; overcharge is not absorbable and vents on collapse | "Maximum overcharged capacity" is held headroom, not absorbable charge, in every class. See §3.1. | Note |
| R12 | `HullFieldTuning` per-cell ceiling 4/6/8 EU caps a section at `coveredCells × ceiling` | A 200,000 EU emitter would need 25,000 covered cells at ceiling 8, so most of its capacity would be dead. | Blocker |
| R13 | Hull-field coverage uses `ExteriorShell.within`, a sphere scan costing O(r³) per emitter rebuild; `ExteriorShellService` treats every block as exterior above 2,000,000 padded cells | A radius-128 emitter would cost about 8.8 M cells per rebuild. Coverage must move to `HullSurfaceIndex` (A8, ADR-0164). | Blocker |
| R14 | Hull-field impact heat is `absorbed / 20`, against trip 700 for every class | One Strategic absorption would put 10,000 heat on the emitters. | High |
| R15 | `HullFieldStateProjection` wire caps: 16 fields and 96 breach cells, and **capital is already at both** | New breach capacity cannot be replicated. Needs a `HullFieldWire` version bump. | High |
| R16 | `DamageConfig.RADIUS_CEILING = 16`, `SCAN_CEILING = 20,000` | ADR-0165 measured a capital Nullstar on an unshielded 48×21×80 hull: about 76,850 of 250,000 EU reached the hull and the rest vented to vacuum, "with nothing left in reach". Higher classes cannot spend their energy. | Blocker for Nullstar |
| R17 | `MaterialProfile.MAX_ENERGY = 2^24` per hit, `integrity ≤ 1024`, `toughness ≤ 4096` | Fine for the proposed values (§3.6). Pin by test. The collision epic's `EU_CEILING 2^53` is a pre-existing mismatch owned by #643. | Note |
| R18 | `OverloadMath` rates a network at conduits×32 W + breakers×64 W | A 131 kW Endeavour 5 plant would need about 4,100 conduit cells. Needs graded power trunk hardware. | Blocker for the ships |
| R19 | Sensor class scaling (`SensorArrayTuning.inClass`) changes range and targets but **not power, heat or cooling** | A capital array gets 1.5× range for free. The new classes must pay. Capital is left as it is unless the owner asks (§8). | Note |
| R20 | `ProjectileTuning:101-110` identifies a Nullstar or torpedo class by a unique (propulsion, warhead) pair | New classes need distinct pairs. A test must pin uniqueness. | Medium |
| R21 | `LauncherSystem.magazineFeeding` uses the first magazine and faults `MAGAZINE_EMPTY` without falling through (ADR-0150 B3) | Multi-magazine Strategic tubes lose sustained fire. This is pre-existing and is owned by the launcher issue. | Medium |
| R22 | The asset scripts assume three classes: `render-component-class-textures.py:219` gives any non-light class the capital band; `render-visual-language.py:271,288` skips only `_light` and `_capital`; the flak, warp, hull-defense and transporter scripts each have their own class tables | New classes would be drawn with capital bands, or repainted. | High |
| R23 | `ComponentClassAssetsTest:153,211` filters with `endsWith("_light"|"_capital")` | It does not see `_strategic` variants. | Medium |
| R24 | `EndeavourTwoHull.capitalRefit` maps every graded variant to CAPITAL by family; `EndeavourThreeHull` maps to STANDARD | This is the right template for E4 and E5. Generalise it rather than copying it. | Note |

### 1.4 Pre-existing defects found by the audit (recorded, not fixed silently)

These are not part of the five-class scope. Each is named so a follow-up can own it. The owner decides in §8.

1. **E2's refit table omits the transporter and EWAR families.** E2's transporter core stays LIGHT and her EWAR stays
   standard. **E3's table omits the flak cannon**, so E3's flak stays LIGHT. `EndeavourThreeHullTest` checks only keys
   that are in the table, so it misses this.
2. **Capital sensor arrays get range for free** (R19).
3. **Capital shield stacks trip early on overcharge** (R10).
4. `docs/component-classes.md` says no console shows the class. Tactical, Defense, the MSD schematic, Engineering,
   Transporter and Drone consoles do. `docs/dev-commands.md:162` lists five spawn kinds where there are more.
5. Sensor emissions are not modelled anywhere in the domain. No consumer exists to scale (§8, OD-6).

### 1.5 What does not need class variants

Ordinary consoles, doors, airlocks, turbolifts, hull cameras, hangar consoles, bay leaves, hull markings, decorative and
lighting blocks, the plain `power_generator`, and the transporter pad, beacon and brig receiver. Those are
infrastructure whose rating comes from the core they serve. The power **trunk** is the exception (R18, §3.3).

---

## 2. Architecture decisions (summary of ADR-0174)

1. **Append, never reorder.** SUPERCAPITAL is wire code 3 and STRATEGIC is wire code 4. They are declared after CAPITAL,
   so declaration order stays size order and every ordinal-as-byte format keeps its meaning (R7, R9). `ComponentCodec`
   stays at **version 3**: the byte already holds 0..255, and the only change is that codes 3 and 4 become known.
   An older build refuses a code-3 or code-4 file as corrupt rather than guessing, which is today's behaviour.
2. **`all()` stops meaning "every family's set".** A new `ComponentGrade.throughCapital()` (`{L,S,C}`) replaces every
   family `GRADES = all()` in the foundation PR, so nothing widens silently (R1). Each family opts in to
   `{…, SUPERCAPITAL, STRATEGIC}` in its own issue, together with its tuning, blocks, assets and tests. `all()` keeps
   its literal meaning, and its only users are loops that must see every class.
3. **No silent defaults.** Every R3 ternary becomes an exhaustive switch, or an explicit `rank()` comparison on a new
   `ComponentGrade.sizeRank()` (1..5). A new arm whose family has not opted in throws
   `UnsupportedGrade(grade, family)`. That throw is unreachable because the descriptor refuses the grade with the
   existing `ComponentFaultCode.UNSUPPORTED_GRADE`, and a test pins that it is unreachable.
4. **Class parsing from block ids goes through `GradedBlocks.gradeOf(BlockTypeId)`.** It is one exact table, never a
   suffix test (R4, R23).
5. **Tuning stays per family and per class.** Every family's Supercapital and Strategic numbers are written as absolute
   values in its own tuning table (§3), not as a global multiplier. Shields, hull fields and reactors gain separate
   capacity, recharge, thermal and recovery terms so that regeneration is not the capacity multiple.
6. **`TacticalReadinessCodec` v5** widens the class to 3 bits. The tractor row gets a seventh byte for its packed state.
   v4 is refused by name on decode, exactly as each earlier bump did (R5). `HullFieldWire` v3 raises
   `MAX_FIELDS` to 32 and `MAX_FIELD_CELLS` to 384 (R15).
7. **Power trunk hardware is graded** (R18). `power_conduit` and `power_breaker` gain `_supercapital` and `_strategic`
   variants that carry more per cell, counted by `OverloadMath` by class. There are no light or capital conduit
   variants, because nothing needs them. This is a single-block change: no multiblock.
8. **New-class mass is real.** New-class blocks declare VS mass in `data/valkyrienskies/vs_mass/`. Existing blocks keep
   VS's default mass, so no existing ship changes.
9. **The Nullstar splash reach is an engine change behind measurement** (R16). Higher-class rounds deliver their radial
   energy as a bounded sequence of radius-≤16 **wave nodes** stepped outward along the corridor, never as one larger
   ball. That keeps the per-hit enumeration of ADR-0003/0020 (at most 35,937 candidates) and the global break and pop
   budgets. A research gate (N0) measures it first.
10. **Endeavour refits use one parameterised refit**: `EndeavourRefit.refit(blueprint, grade)` generalises E2's
    table. E2 and E3 keep their own outputs, pinned by digest (§1.4 item 1 is left for the owner).

---

## 3. Five-class balance specification

Conventions: the Light, Standard and Capital columns are `[BASELINE]` today's shipped numbers. Supercapital and
Strategic are `[PROPOSED]` starting values, except where the owner specified them; those are marked **(req)** and are
requirements, not proposals. "W" is the power network's watts. "EU" is damage and shield energy. "t" is server ticks
(20 a second). Each family's issue owns its row and must confirm it by the named measurement before it is merged.

### 3.0 Every component

| | L | S | C | SC | ST |
|---|---|---|---|---|---|
| Fresh health | 60 | 100 | 250 | 600 | 1,500 |
| VS block mass | VS default | VS default | VS default | ×4 default `[PROPOSED]` | ×12 default `[PROPOSED]` |
| Repair parts (destroyed / in place) | 1 / 1 | 2 / 1 | 4 / 2 | 8 / 4 | 16 / 8 |
| Repair conduit (destroyed) | 1 | 1 | 2 | 3 | 4 |
| Repairable by drone class | ≥ L | ≥ S | ≥ C | ≥ C (drones stay three-class, ADR-0174 D4) | ≥ C |

Health travels as permille on every console wire (`writeShort`), so a larger maximum changes no payload.

### 3.1 Shield emitters

Capacity comes from the summed **capacity weight** (EU per emitter at the default 1,000/emitter tuning). Recharge and
cooling come from a separate **recharge weight**, so regeneration is not the capacity multiple. Thresholds scale by a
**thermal weight** contributed only by the new classes, which keeps every L/S/C face's numbers byte for byte (R10).

| | L | S | C | SC | ST |
|---|---|---|---|---|---|
| Nominal capacity per emitter **(req)** | 500 | 1,000 | 4,000 | 32,000 | 250,000 |
| Max overcharged per emitter **(req)** | 500 (no overcharge) | 1,500 | 6,000 | 48,000 | 375,000 |
| Recharge weight (EU/t at 4 per 1,000) | 500 (2/t) | 1,000 (4/t) | 4,000 (16/t) | 16,000 (64/t) | 75,000 (300/t) |
| Empty to full | 250 t (12.5 s) | 250 t | 250 t | 500 t (25 s) | 833 t (41.7 s) |
| Recharge draw while charging | 2 W | 4 W | 16 W | 64 W | 300 W |
| Emitter cooling weight | = recharge weight | = | = | = | = |
| Thermal weight (threshold multiplier) | 0 (legacy) | 0 | 0 | 16,000 | 75,000 |
| Trip cooldown / collapse recovery | 100 / 200 t | 100 / 200 | 100 / 200 | 140 / 300 | 180 / 400 |

- **Regional rules unchanged:** six regions, inverse-cube face assignment, frequency, reinforcement, localized impacts
  and per-region accounting are all as they are. A face's recovery time is the longest recovery of the classes present.
- **Overcharge semantics (R11):** "maximum overcharged capacity" keeps today's meaning, which is the
  `maxOverchargePermille` 1,500 headroom. It raises stress and heat and vents on collapse. Whether overcharge should be
  absorbable is owner decision OD-1, and it is not changed silently.
- **Thresholds:** warning, trip and collapse are multiplied by `1 + Σthermal/1000`. A pure Strategic face therefore
  reaches warning in about the same number of ticks of full overcharge as a single standard emitter (`ShieldHeatScalingTest`
  must show this within ±20% for 1, 4, 16 and 40 emitters).
- **Integer limits (measured from `ShieldTuning`/`ShieldRegionState`):** the region cap is 2^30 nominal and 4,096
  emitters a region. 4,096 Strategic emitters reach 1.024 × 10^9 nominal, which is below 2^30. At 1,500‰ the total is
  1.536 × 10^9, which is below 2^31−1. `EXACT_WEIGHT_PERMILLE_BOUND` becomes an enforced bound of 2^30, and
  `ShieldOverflowTest` covers 4,096 Strategic emitters in one region. `SystemsShieldFace` carries `int` capacity and
  0–255 emitters per face, so the wire needs no change.

### 3.2 Hull polarization, breach fields and tractor resistance

Capacity per emitter is a requirement. The per-cell ceilings are raised so that an Endeavour-sized hull can actually
hold it (R12): section capacity is `min(Σ capacity × share, covered cells × ceiling)`.

| | L | S | C | SC | ST |
|---|---|---|---|---|---|
| Base polarization capacity **(req)** | 600 | 1,800 | 6,000 | 48,000 | 200,000 |
| Coverage radius (blocks) | 16 | 32 | 64 | 96 | 128 |
| Per-cell ceiling (EU) | 4 | 6 | 8 | 64 | 320 |
| Cells to deliver one emitter in full | 150 | 300 | 750 | 750 | 625 |
| Regeneration (EU/t) | 2 | 6 | 20 | 120 | 400 |
| Empty to full | 300 t | 300 t | 300 t | 400 t (20 s) | 500 t (25 s) |
| Pause / half-rate after a hit (t) | 40 / 40 | 40 / 40 | 30 / 30 | 40 / 40 | 60 / 60 |
| Hold / regen draw (W) | 4 / 24 | 10 / 64 | 40 / 240 | 160 / 1,200 | 600 / 4,000 |
| Heat (per t at full draw, cooling, warning, trip, ceiling) | 8,6,400,700,1000 | same | same | 24,30,3200,5600,8000 | 60,120,12800,22400,32000 |
| Impact heat divisor (absorbed / n) | 20 | 20 | 20 | 40 | 80 |
| Largest breach field (cells) | 6 | 24 | 96 | 192 | 384 |
| Field integrity | 300 | 900 | 3,000 | 12,000 | 40,000 |
| Containment draw (W) | 8 | 16 | 48 | 120 | 320 |
| Field recovery (t) | 200 | 160 | 120 | 100 | 80 |
| Max simultaneous fields | 4 | 8 | 16 | 24 | 32 |
| Tractor resistance (‰, hard cap 900) | 250 | 450 | 650 | 780 | 860 |

- **Coverage (R13):** Supercapital and Strategic emitters take their coverage from `HullSurfaceIndex` (`CURRENT`
  answers only) within the radius, bounded per tick. This replaces `ExteriorShell.within`. L/S/C keep their existing
  path until the hull-field issue proves the index gives identical cells for them, which `HullFieldCoverageParityTest`
  checks on the Endeavour, Strake and Bastion.
- **Breach formation:** `BLOCK_OPS_PER_TICK = 32` is kept, so a 384-cell field forms over 12 ticks. That is the stated
  trade-off. `MAX_STORED_FIELDS` 64 is unchanged.
- **Damage order** stays shields, then polarization, then material, then hull (`DamageEngine.resolveOne` →
  `hullFields.planImpact` → `DamagePipeline.resolveOccupied`). Nothing new bypasses it. Polarization under impact is C7
  #674's work. This issue gives C7 class rows to read, and changes nothing in collision code.

### 3.3 Power: reactors, storage, trunk

| | L | S | C | SC | ST |
|---|---|---|---|---|---|
| Reactor core declared output | 384 W | 1,024 W | 4,096 W | 16,384 W | 65,536 W |
| Coolable continuous output | 100% | below 100% (#241, unchanged) | 100% | **90%** (14,746 W) | **80%** (52,429 W) |
| Ramp up / down (W/t) | 16 / 32 | 32 / 64 | 128 / 256 | 384 / 768 | 1,024 / 2,048 |
| Restart (t) | 60 | 100 | 200 | 300 | 400 |
| Power storage (watt-ticks) | 16 | 32 | 1,024 | 8,192 | 65,536 |
| Graded conduit, per cell | 32 W (plain) | 32 W | 32 W | 512 W (`power_conduit_supercapital`) | 2,048 W (`_strategic`) |
| Graded breaker, per block | 64 W (plain) | 64 W | 64 W | 1,024 W | 4,096 W |

- **Trade-off:** above its coolable line, a Supercapital or Strategic core gains heat, boils coolant above warning and
  must be flushed or derated. Sustained 100% is a finite sprint (`ReactorClassCoolingTest` gains both classes: at the
  coolable line for 10,000 t it never reaches warning; at 100% it reaches warning within a measured, asserted window).
- The full `ReactorProfile` for each new class (heat per 100 W, coolant, flush, thresholds) is set by the reactor issue
  from that test, starting from the capital profile scaled by output.
- Network ratings stay `int` (about 2.1 GW), and consoles format W/kW/MW (`SystemsDisplayPresentation.watts`). Lumen's
  `reactor_set_output` cap of 100,000,000 W is above any planned plant.

### 3.4 Weapons (each family keeps its role)

| Family (role) | L | S | C | SC `[PROPOSED]` | ST `[PROPOSED]` |
|---|---|---|---|---|---|
| Beam mount (precise direct fire) | shot 150, cap 600, 120 W, reach 96, cycle 20 | 250, 1,000, 200 W, 128, 20 | 625, 2,500, 500 W, 192, 24, arc 8° | 2,000, 8,000, 1,400 W, 256, 28, arc 6° | 6,000, 24,000, 3,800 W, 320, 34, arc 5° |
| Phaser array (wide-arc sustained bank fire) | 120, 480, 96 W, 96, 24, 30° | 200, 800, 160 W, 128, 24, 45° | 500, 2,000, 400 W, 192, 28, 60°, heat 70 | 1,400, 5,600, 1,000 W, 240, 30, 75°, heat 110 | 3,600, 14,400, 2,400 W, 288, 32, 90°, heat 160 |
| Spinal mount (fixed-axis siege) | — | 4,000, 400 W, 256, 100 | 12,000, 1,200 W, 320, 140 | 36,000, 3,000 W, 400, 180 | 96,000, 7,500 W, 480, 240 |
| Flak cannon (area denial) | shell 150, burst 2, prox 1, 12 m/t, 150 m | 300, 3, 2, 10, 200 | 600, 5, 3, 8, 300, Barrage | 1,200, 6, 4, 7, 400, Barrage | 2,000, 8, 5, 6, 500, Barrage |
| Launcher (guided ordnance) | missile rack, 120 W | torpedo 400 W / missile 200 W | heavy torpedo 3,200 r6, 900 W | siege torpedo 8,000 r8, 1,800 W, cool 140 | strategic torpedo 20,000 r10, 3,200 W, cool 200 |
| Magazine | 2 T / 6 M | 4 T / 12 M | 6 heavy, reload ×0.8 | 6 siege, reload ×0.7 | 4 strategic, reload ×0.6 |
| Point defense (interception) | 60°, 17 t, auto only | 75°, 10 t | 90°, 6 t, cool 4 | 110°, 5 t, cool 6, range ×1.5 | 130°, 4 t, cool 8, range ×2 |

- Higher classes trade traverse arc, cycle time, power and heat for energy. No family becomes a copy of another: beams
  narrow, phasers widen, spinals stay axial, and flak stays area-denial.
- Every shot stays below `MaterialProfile.MAX_ENERGY` (2^24) and every warhead radius stays ≤ 16 (R16, R17).
- Flak capacitor and charge numbers are set by the flak issue from `FlakTuning`'s duty-cycle tests. Barrage is retained.

### 3.5 Nullstar (explicit rebalance)

| | L | S | C (**reduced**) | SC | ST |
|---|---|---|---|---|---|
| Shot energy **(req)** | 20,000 | 60,000 | **100,000** (was 250,000) | 175,000 | 250,000 |
| Capacitor | 20,000 | 60,000 | 100,000 | 175,000 | 250,000 |
| Charge (W) / time to full | 400 / 50 t | 750 / 80 t | 1,200 / 84 t | 1,900 / 93 t | 2,500 / 100 t |
| Cooldown (t) | 120 | 200 | 280 | 320 | 350 |
| Heat per shot / cooling / thresholds | 200 / 4 / 300·500·700 | 250 / 4 / 400·650·900 | 330 / 6 / 450·725·1000 | 370 / 7 / 480·770·1060 | 400 / 8 / 500·800·1100 |
| Range (cells) / turn (mdeg/t) | 256 / 5,000 | 384 / 3,000 | 480 / 2,000 | 528 / 2,000 | 576 / 2,000 |
| Punch share / pulses / half-width / depth | 40% / 5 / 1 / 24 | 40% / 9 / 1 / 48 | 40% / 25 / 2 / 72 | 40% / 25 / 2 / 84 | 40% / 25 / 2 / 96 |
| Splash pool per tick / max radius | 3,000 / 8 | 6,000 / 12 | 7,000 / 16 | 9,000 / 16 | 10,000 / 16 |
| Wave / ring ticks | 60 / 40 | 100 / 60 | 130 / 70 | 150 / 75 | 160 / 80 |
| Sprite / sound scale | 4 / 1 | 7 / 2 | 10 / 3 | 14 / 5 | 18 / 6 |

- **ST inherits today's capital round whole** (`IMPLEMENTED`): 250,000 EU with its capacitor, charge, cooldown, heat,
  576-cell reach, 96-cell corridor, 10,000 splash pool and wave budgets, which ADR-0165 already measured. **Capital is
  deliberately reduced** to 100,000 with a 480-cell reach and a 72-cell corridor, and SC sits between the two. Light and
  Standard are unchanged. The Nullstar integration tests that measured the 250,000 round (Strake, ship impact, wave
  scheduler, detonation) now fire the STRATEGIC round, so their pinned numbers did not move.
- **Splash reach (R16), deferred.** Every class keeps the 16-cell splash ball, so no new round reaches farther than the
  measured capital round did. Wave nodes (radius-≤16 sub-detonations along the corridor exit, drawn from the same
  ledger and the same `GLOBAL_BREAKS_PER_TICK`/`GLOBAL_POPS` budgets, SC 3 and ST 5) remain the proposal for the N0
  research issue, which must first measure the 16-cell ball against the Thessaly and Concordance and hold server p99
  tick ≤ 50 ms on the R710. They are not implemented in this change.
- **Existing worlds:** a capital Nullstar in flight across the upgrade keeps the budget its ledger locked
  (`min(budget, tuning.budget())` is already per round). New launches use 100,000.

### 3.6 Structural materials

| Material | Integrity / toughness / armour | Destroy cost | Remnant | Mass |
|---|---|---|---|---|
| `capital_hull_plate` `[BASELINE]` | 24 / 8 / 20 | 212 | air | VS default |
| `capital_armor` `[BASELINE]` | 96 / 24 / 64 | 2,368 | slag | VS default |
| `supercapital_hull_plate` | 48 / 16 / 48 | 816 | air | ×2 default |
| `supercapital_armor` | 192 / 48 / 160 | 9,376 | slag | ×4 default |
| `strategic_hull_plate` | 96 / 32 / 120 | 3,192 | air | ×3 default |
| `strategic_armor` | 384 / 96 / 400 | 37,264 | slag | ×6 default |

- All are within `integrity ≤ 1024`, `toughness ≤ 4096` and `destroyCost ≤ 2^24` (R17).
- Against fresh `strategic_armor`, an ST beam (6,000) removes about 16% of a cell. An ST spinal (96,000) defeats
  about two cells in line. An ST Nullstar punch pulse (4,000) erodes it. `StrategicArmourMaterialTest` holds these,
  read from the shipped tuning.
- **These are weapon-energy values, not joules.** Mechanical yield, crush, shear and load-path properties belong to
  B1 #648's separate `MechanicalMaterialProfile`. This plan only adds the four materials to B1's calibration list and
  asks B1 to rank them above capital. Nothing here converts joules to EU (`MechanicalToGameEnergy` remains the only
  boundary).

### 3.7 Propulsion

| | L | S | C | SC | ST |
|---|---|---|---|---|---|
| Maneuvering thruster | 100 kN, 4 W | 250 kN, 8 W | 4 MN, 32 W | 16 MN, 128 W | 64 MN, 512 W |
| Main / lift engine | 1 MN, 4 W | 2.5 MN, 8 W | 40 MN, 64 W | 160 MN, 256 W | 640 MN, 1,024 W |
| Spool to full thrust | — | — | — | 20 t `[PROPOSED]` | 40 t `[PROPOSED]` |

Small ships do not become uncontrollably fast: the new mass (§3.0) and the power and spool costs are the hardware
trade-off. The Helm's own demanded-acceleration limits are the flight trade-off, and the propulsion issue must
**measure** them. A Halcyon and a Strake fitted with one SC main engine each must stay inside today's Helm envelope, and
if the measurement shows otherwise the issue stops and raises OD-4 rather than inventing a limiter.

### 3.8 Sensors and electronic warfare

| | L | S | C | SC | ST |
|---|---|---|---|---|---|
| Search array range **(req)** | 720 m | 1,200 m | 1,800 m | 3,600 m | 7,200 m |
| Survey array range **(req)** | 1,920 m | 3,200 m | 4,800 m | 9,600 m | 19,200 m |
| Range factor | ×0.6 | ×1 | ×1.5 | ×3 | ×6 |
| Targets per array | ×0.5 | ×1 | ×2 | ×3 | ×4 |
| Best tier | one shallower | as configured | as configured | as configured | as configured |
| Power draw | ×1 | ×1 | ×1 (R19) | ×4 | ×10 |
| Heat per sweep / cooling | ×1 | ×1 | ×1 | ×2 / ×2 | ×3 / ×3 |
| Jammer / decoy reach / hulls affected / draw | ×0.5 str | as configured | ×2 str, ×3 draw | reach ×2, hulls ×2, draw ×6 | reach ×3, hulls ×3, draw ×12 |
| Cloak stable thrust / cloak W / concealment | 1.5 MN / 60 / 900‰ | 6 MN / 160 / 930‰ | 40 MN / 600 / 960‰ | 240 MN / 2,000 / 970‰ | 1.2 GN / 6,000 / 980‰ |

- Arcs stay 240° for Search and 70° for Survey, so wide-area against narrow-and-deep is preserved.
- **Bounded scanning:** a sweep asks `SensorWorldView.candidatesNear(ship, anchor, range, candidatesPerShip)`, a ship
  directory query capped per ship by `SensorSweepBudget`, never a world block scan. The sensor issue must show
  `ShipDirectorySensorWorldView` is spatially indexed and not linear in loaded ships at 19.2 km. It runs the sweep
  benchmark with 64 hulls in range and asserts per-tick cost and candidate counts.
- Duty cycles must close for every mode of every class (`SensorSweepTest`'s existing rule).

### 3.9 Ship support systems

| Family | L | S | C | SC `[PROPOSED]` | ST `[PROPOSED]` |
|---|---|---|---|---|---|
| Life support (gas moved and W) | ×0.5 | ×1 | ×4 | ×12 | ×32 |
| Gravity generator and damper (field, W) | — | 48 blocks, 10 W | 96, 40 W | 160, 120 W | 256, 320 W |
| Tractor emitter (force, range, draw ‰) | 0.5 MN, 64 m, 500 | 1.5 MN, 96 m, 1,000 | 12 MN, 160 m, 6,000 | 60 MN, 224 m, 20,000 | 240 MN, 288 m, 60,000 |
| Transporter core (pads, range) | 1, 256 m | 2, 1,024 m | 4, 4,096 m | 6, 8,192 m | 8, 16,384 m |
| Transport inhibitor (radius, level) | 60, 0 | 150, 1 | 400, 2 | 800, 3 | 1,600, 4 |
| Pattern buffer / holo projector | — | as configured | capital | SC row | ST row |
| Warp coil (rating, W, factor) | 50, 12, 0.7 | 100, 25, 1.0 | 400, 100, 1.4 | 1,600, 400, 1.7 | 6,400, 1,600, 2.0 |
| Computer core | — | as today | — | **OD-5** | **OD-5** |

- The gravity field must stay bounded by occupants, not volume. The gravity issue checks that a 256-block field adds
  no per-tick volume work. Damper capacity is D6 #682's.
- Transporter range above 4,096 m must still respect inhibitors, shields and claims (`TransportOperations` refusals).
- **Drones are not expanded** (owner, 2026-11-27; ADR-0174 D4). Drones, bays and drone fabrication stay L/S/C. Work on
  an SC or ST component ranks as capital work for the drone rule, so a capital drone repairs and replaces it at the
  component's own (higher) material cost.

### 3.10 Construction cost

Every SC and ST block costs more than its capital counterpart in survival, through the existing material profiles and
the repair catalog in §3.0. New intermediates `supercapital_component_parts` and `strategic_component_parts` are made
from capital parts plus the new plate and armour. They are priced by the fabrication issue against
`docs/design/survival-shipyards-fabrication-and-hangars.md`. Creative and the developer `ship spawn` command are free,
as today.

---

## 4. Presentation

- **Class markings that do not rely on colour (ADR-0070 D7 extended):**

  | Class | Band | Colour |
  |---|---|---|
  | Light | 2-pixel band | blue-grey |
  | Standard | none | — |
  | Capital | 3-pixel band with hazard notches | amber |
  | **Supercapital** | **two** 2-pixel bands with a 1-pixel gap and corner chevrons | violet-white |
  | **Strategic** | a 4-pixel band with a centre diamond notch, edge rails, and an emissive core seam | cyan-white |

  Band count, width and shape differ, so the classes read in greyscale. `ComponentClassBandContrastTest` renders each
  class in greyscale and requires a pairwise silhouette difference.
- **Assets:** `render-component-class-textures.py` becomes table-driven by class (R22). The flak, warp, hull-defense
  and transporter scripts gain SC and ST rows, and the Nullstar launcher's hand-authored assets get SC and ST variants.
  Every new block gets a blockstate, model, item model, lang name, tooltip, creative-tab entry and an emissive layer
  where its family has one. `ClientAssetCompletenessTest` and the fixed `ComponentClassAssetsTest` (R23) must pass with
  no placeholder texture (the test compares each variant against its source and requires a difference).
- **Sounds:** per-class cue rows in `CombatAudio` and the recorded and flak sound scripts. Every `CombatCue` keeps its
  registered sound, subtitle and mono Ogg (`ClientAssetCompletenessTest`).
- **Consoles:** the MSD, Engineering, Tactical, Science, Defense, Damage Control, Helm, Automation, Lumen and
  `inspect` read class and statistics from the replicated projections and the model tuning, never a UI literal.
  - `SystemsComponentRow` gains a class field (`ShipSystemsCodec` v4).
  - The transporter glyph uses the class lang key (R8).
  - Large values go through one shared compact formatter, `EnergyFormat` (EU, kEU, MEU; W, kW, MW). Bars are fed
    permille, as every bar is today.
  - `LargeValueDisplayTest` renders 375,000 EU, 10,000,000 EU faces and 1.5 GW networks without truncation.

---

## 5. The four ships

### 5.1 USS Endeavour 4 (Supercapital refit) and USS Endeavour 5 (Strategic refit)

- **Generation:** `EndeavourRefit.refit(EndeavourHull.blueprint(), SUPERCAPITAL | STRATEGIC)`. This is the E2 approach:
  cell for cell, every facing kept, every graded family mapped to the target class, and the skin mapped to
  `supercapital_hull_plate` or `strategic_hull_plate`. Armour belts get the new armour.
- **Families E2 missed:** the refit covers transporter, EWAR, flak, hull field, cloak, tractor, gravity and
  warp. `EndeavourRefitCoverageTest` walks every graded family in the catalog and fails on any graded block left
  below the target class. This test, not a hand-kept list, is what makes the refit "every applicable component".
- **Layout:** she is the same 2,388-block hull, so she stays inside the planet-crossing limit (4,096 blocks, 16 columns,
  ADR-0170 A1). The bridge, interior and silhouette are preserved. Allowed changes are the trunk becoming graded conduit
  and any **measured** need for an extra reactor or storage cell, each listed in her doc with the reason.
- **Engineering budget (E5, starting estimate; the issue measures it):**
  - 2 Strategic cores give 131 kW declared and about 105 kW coolable.
  - Loads:

    | Load | Draw |
    |---|---|
    | 6 shield emitters recharging | 1.8 kW |
    | Nullstar charging | 2.5 kW |
    | Beam | 3.8 kW |
    | 2 phasers | 4.8 kW |
    | Flak | about 0.6 kW |
    | 2 hull fields regenerating | 8 kW |
    | 32 engines and 18 thrusters at full | about 42 kW |
    | Sensors, life support, gravity, tractor, transporter idle | about 6 kW |

  - Peak is about 70 kW, below the coolable line. The trunk is rated by Strategic conduit.
  - E4 is the same with 2 × 16,384 W (about 29 kW coolable) against an estimated peak of about 24 kW. The issue
    measures both on a live server, and may add a core if the measured peak exceeds 90% of the coolable line.
- **Ids:** `endeavour4` and `endeavour5` in `CommandShips`, `ShipSpawnService.Kind`, the sandbox picker (7 options
  become 9 of 16), `PresetDroneBays` (capital bays), `EndeavourPlanetLimitsTest`, `EndeavourFullPowerVerticalTest`, and
  `scripts/endeavour-planet-smoke.py`. They are added to the match, fleet and dogfight rosters only if the owner asks
  (OD-3).
- **Unchanged:** E1, E2, E3, Cosco, Tempest, Bastion and Strake (digest-pinned by `CoscoOutputPinTest` and new E1–E3
  blueprint digests).

### 5.2 Original Supercapital ship: USS Thessaly (NCC-2210), line-breaker battlecruiser

- **Purpose:** the fleet's line-breaker. She leads an attack into a defended formation, takes the first volley on
  heavy forward faces, and opens a hole for lighter ships with axial siege fire.
- **Silhouette:** a long **split twin-hull ("tuning fork")**. Two armoured prow blades join aft into a single
  engineering block. A spinal channel runs open between the blades, a raised command keel bridges them amidships, and
  stacked dorsal and ventral fin radiators sit at the stern. None of the existing ships is twin-hulled.
- **Scale target `[PROPOSED]`:** about 180 m long, 35,000 to 55,000 blocks, streamed (`HullSource` +
  `ScenarioBuild.streamedShip`, as Bastion is), below `CapitalHullBound.CELLS` so she is not capital-cut.
- **Fit (all SC):**

  | System | Fit |
  |---|---|
  | Spinal mounts | 2, one per blade |
  | Nullstar launchers | 4 |
  | Beam turrets | 8 |
  | Phaser arrays | 16 |
  | Siege torpedo tubes | 6, with 12 magazines |
  | Point defense | 12 |
  | Flak | 8 |
  | Shield emitters | 18, weighted forward (F6/A3/P3/S3/D2/V1) |
  | Hull field emitters | 10 |
  | Cloak | 1 |
  | Tractors | 2 |
  | Transporter | core and room |
  | Reactors | 6 cores in **three separated plants** |
  | Storage | 2 banks |
  | Propulsion | distributed mains, lift engines and thrusters sized from measured mass |
  | Sensors | 2 search, 2 survey |
  | Jammer and decoys | yes |
  | Gravity | 4 generators |
  | Life support | 6 |
  | Repair | drone bay with capital drones |
  | Computer core | yes |
  | Escape pods | yes |
  | Hangar | for a shuttle |

- **Interior:** a bridge in the command keel, three engineering spaces, a shield generator room per side, a weapons
  deck, crew quarters, a mess, medbay, transporter room, hangar, maintenance crawlways, and blast-doored compartments
  along both blades.
- **Engineering:** two independent power buses with breaker cross-ties per zone. A single-point-of-failure sweep
  (`CapitalSinglePointOfFailureTest` pattern) passes. Mass, centre of mass, thrust, torque, braking and lift are computed
  and documented, and lift-off from her pad is measured.

### 5.3 Original Strategic ship: USS Concordance (NCC-2401), strategic fleet flagship

- **Purpose:** a mobile fleet command. She carries the fleet's sensor picture, fields the heaviest shields in the game,
  projects transporter and tractor reach, and holds the line as a fortress. Her role is command and endurance, where
  the Thessaly's is the breakthrough.
- **Silhouette:** an **annular flagship**. A vertical command spindle runs through a full ring hull. Six propulsion
  pods sit on short pylons around the ring, and sensor masts rise above and below the spindle. Her plan view is a
  wheel, which no existing hull shares.
- **Scale target `[PROPOSED]`:** about 220 m across the ring, 70,000 to 110,000 blocks, streamed, below
  `CapitalHullBound.CELLS`. The final size comes from the measured R710 cost (F5 #690's harness), not from block count.
- **Fit (all ST):**

  | System | Fit |
  |---|---|
  | Nullstar launchers | 6, around the ring for all-round coverage |
  | Spinal mount | 1, through the spindle |
  | Beam turrets | 12 |
  | Phaser arrays | 24 |
  | Strategic torpedo tubes | 6 |
  | Point defense | 24 |
  | Flak | 12 |
  | Shield emitters | 30 (5 a face) |
  | Hull field emitters | 16 |
  | Cloaks | 2 |
  | Tractors | 4 |
  | Transporter | 2 cores |
  | Inhibitors | 2 |
  | Reactors | 8 cores in **four plants**, a plant at a quadrant of the ring, each able to carry the ship's essential load alone |
  | Storage | 4 banks |
  | Propulsion | distributed across the six pods, so the loss of any one pod leaves controlled flight |
  | Sensors | 3 search, 3 survey |
  | EWAR | full suite |
  | Gravity | 8 generators |
  | Life support | 12 |
  | Repair | 2 drone bays with capital drones |
  | Computer core | redundant cores (OD-5) |
  | Hangar | 2 bays |

- **Interior:** a flag bridge and a battle bridge in the spindle, four engineering plants, a shield control room, a
  fleet operations centre (Science and Tactical), ring corridors with radial spokes and turbolifts, quarters, an arboretum
  and mess, medbay, brig, armoury, hangars and maintenance rings, with blast doors at every spoke.
- **Engineering:** four buses in a ring with cross-ties. The loss of any one plant, pod or spoke is not a single point
  of failure. Mass properties, torque authority around all three axes, and atmospheric lift are measured.

Both original ships follow the Bastion and Cosco pattern: code-generated from tables (`voidcraft/<ship>/*.csv`),
streamed in 16-cell sections, a doc in `docs/uss-<name>.md`, a `@Tag("capital")` spawn test, a single-point-of-failure
test, and `capital-hull-server-compare.sh` measurements. They learn from Cosco and Tempest's engineering and share none
of their shapes.

---

## 6. Verification strategy

| Layer | What | Examples |
|---|---|---|
| Unit | Every tuning row, overflow bounds, integer limits, class parsing, ranks | `ComponentGradeTest` (codes 3 and 4 known, 5 unknown, order equals size), `ShieldOverflowTest`, `NullstarLedgerTest` with the new budgets |
| Contract | Wire formats, old-code refusal, ordinals pinned | `TacticalReadinessCodec` v5 golden files, `HullFieldWire` v3, `ShipSystemsCodec` v4, `ComponentCodecGradeTest` with codes 3 and 4 |
| Registry and assets | Every SC/ST block registered with its assets | `ComponentClassAssetsTest`, `ClientAssetCompletenessTest`, `GradedDiscoveryParityTest`, `ComponentClassBandContrastTest` |
| Integration | Each family placed, powered, fired or used, damaged, destroyed and repaired | `ComponentClassPlacementIntegrationTest` widened, a per-family `*ClassIntegrationTest`, `RepairDroneSystem` SC/ST repairs |
| Capital tag | Ships built, fitted, boarded and SPOF-swept | `SpawnEndeavourFourTest`, `SpawnEndeavourFiveTest`, `SpawnThessalyTest`, `SpawnConcordanceTest` |
| Live | Real dedicated server and real clients | A new `scripts/five-class-live.py`: E4 and E5 flight, combat against each other, sustained fire, shield and polarization regeneration, a reactor scram, component destruction and drone repair, two-client sync, restart. Ship smokes for the Thessaly and Concordance. |
| Performance | R710 numbers | TPS, MSPT p50/p95/p99, heap and network per scenario, compared with Bastion and Tempest: 40 Strategic emitters on one face, 6 ST Nullstars in a salvo, sensor sweeps at 19.2 km with 64 hulls |

No merge happens on synthetic tests alone where the issue requires live evidence (#643's rule, AGENTS.md).

---

## 7. Milestones and issues

Codes are used across the issues. Dependencies are native GitHub dependencies.

| Milestone | Code | Issue scope | Needs |
|---|---|---|---|
| **M0 Plan** | P0 | This plan and ADR-0174 (docs only) | — |
| **M1 Foundation** | G1 | `ComponentGrade` SUPERCAPITAL/STRATEGIC appended; `throughCapital()`; `sizeRank()`; `GradedBlocks.gradeOf`; every R3 ternary made exhaustive; codec codes 3 and 4; golden ordinal pins. No family opts in. | P0 |
| | G2 | Wire widening: `TacticalReadinessCodec` v5, `ShipSystemsCodec` v4 with a class field, transporter glyph, client suffix parse, flak ordinal arrays (R4–R9) | G1 |
| | G3 | Asset pipeline: class-table-driven texture scripts, SC/ST bands, contrast test, `ComponentClassAssetsTest` fixes (R22, R23) | G1 |
| | G4 | `EnergyFormat` and large-value display across consoles; MSD/Engineering class columns | G2 |
| **M2 Power** | W1 | Reactor core and power storage SC/ST, reactor profiles, cooling tests | G1, G3 |
| | W2 | Graded power trunk (conduit and breaker SC/ST), `OverloadMath` by class | G1, G3 |
| **M3 Defense** | D1 | Shield emitters SC/ST: separate weights, thermal scaling, overflow bounds (R10) | G1, G3, W1 |
| | D2 | Hull field emitters SC/ST: ceilings, surface-index coverage, heat, breach caps, `HullFieldWire` v3 (R12–R15) | G1, G2, G3, W1, A8 #661 |
| | D3 | Cloaking device SC/ST | D2 |
| | D4 | Supercapital and Strategic armour and plate materials, mass, B1 #648 hand-off | G1, G3 |
| **M4 Weapons** | N0 | Nullstar research gate: splash reach, wave nodes, measurement (R16) | G1 |
| | N1 | Nullstar rebalance (capital to 100,000) and SC/ST launchers | N0, W1, G3 |
| | X1 | Beam mount and spinal mount SC/ST | G1, G3, W1 |
| | X2 | Phaser array SC/ST | G1, G3, W1 |
| | X3 | Launchers, magazines and ordnance SC/ST (siege and strategic torpedoes, R20, R21) | G1, G3, W1 |
| | X4 | Point defense and flak SC/ST | G1, G2, G3, W1 |
| **M5 Propulsion** | P1 | Thrusters, main and lift engines SC/ST, spool, mass, Helm envelope measurement | G1, G3, W1 |
| | P2 | Warp coils SC/ST | P1 |
| **M6 Sensors and EW** | S1 | Search and survey arrays SC/ST with power and heat, bounded-sweep benchmark | G1, G3, W1 |
| | S2 | Jammer and decoy launcher SC/ST | S1 |
| **M7 Support** | U1 | Life support and gravity generators SC/ST | G1, G3, W1 |
| | U2 | Tractor emitters SC/ST | G1, G2, G3, W1 |
| | U3 | Transporter core, inhibitor, pattern buffer, projector SC/ST | G1, G2, G3, W1 |
| | U4 | Repair catalog and survival cost for SC/ST components (drones themselves unchanged) | G1, G3, D4 |
| | U5 | Computer core classes (after OD-5) | G1, OD-5 |
| **M8 Integration** | I1 | Console, Lumen, automation, inspect and lint integration and audit | G4 and the family issues |
| | B0 | Five-class balance table finalised from measurements (`docs/component-classes.md`) | every family issue |
| **M9 Endeavour 4/5** | E4 | USS Endeavour 4 | every family issue, W2, I1 |
| | E5 | USS Endeavour 5 | E4 |
| **M10 USS Thessaly** | T1 | Design: plan, mount tables, mass and power calculations, owner review | P0 |
| | T2 | Build: generator, interior, systems, tests | T1 and the SC families |
| | T3 | Live acceptance and R710 performance | T2 |
| **M11 USS Concordance** | C1 | Design | P0 |
| | C2 | Build | C1 and the ST families |
| | C3 | Live acceptance and R710 performance | C2 |
| **M12 Acceptance** | F1 | Live five-class acceptance: E4 against E5 combat, two clients, restart, performance, docs, README and VISION, owner sign-off | E5, T3, C3, B0 |

### Order of work

1. P0 (this). Then G1. Then G2, G3, N0, T1 and C1 in parallel. The ship design work can start immediately; it is
   documents and tables.
2. W1 and W2, then the family issues in parallel, each independently mergeable because a family opts in alone.
3. I1 and B0, then E4 and E5. T2 and C2 as their families land.
4. T3, C3 and F1.

---

## 8. Owner decisions (`[OPEN]`)

| ID | Question | Default if unanswered |
|---|---|---|
| OD-1 | Should overcharge become absorbable charge (a change for every class)? | No. Keep today's headroom semantics; the table's "max overcharged" is the 1,500‰ headroom. |
| OD-2 | Fix the pre-existing gaps in §1.4 item 1 (E2 transporter and EWAR, E3 flak) in their own issue? | Yes, a separate small issue, not part of E4/E5. |
| OD-3 | Offer E4, E5, Thessaly and Concordance in match, fleet and dogfight rosters? | Sandbox picker and `ship spawn` only. |
| OD-4 | If an SC main engine lets a small hull exceed the Helm envelope, add a class-based acceleration limiter? | Stop and ask with measurements. |
| OD-5 | Grade the computer core (what a class buys: automation rule slots, Lumen tool budget, diagnostic depth)? | Grade it L/S/C/SC/ST in U5 with those three effects. |
| OD-6 | Add a sensor emission model (a new mechanic) so emissions can scale? | Out of scope. A follow-up issue is proposed. |
| OD-7 | Capital sensor arrays pay power and heat (a balance change)? | No change to capital. |
| OD-8 | Ship names and registries (Thessaly NCC-2210, Concordance NCC-2401)? | As proposed. |
