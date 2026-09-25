# ADR-0054: Layered hull armour is material data

- **Status:** Proposed for Issue #134
- **Decision date:** 2026-09-24
- **Owner:** [Issue #134](https://github.com/CrazyMan28/voidcraft-prime/issues/134)
- **Prerequisites:** ADR-0027 damage, ADR-0033 sealing, Issues #25/#26 weapons, Issue #33 repair, Issue #126 client assets

## Context

The production damage catalog priced vanilla obsidian but had no Voidcraft armour family. The
layered test fixture used invented material ids a player could not place. Issue #33 registered
`voidcraft:hull_plating` for repair, but damage priced it through the generic structural fallback.

`PenetrationMath` pays armour class once per occupied cell. An energy at or below that class
bounces for zero integrity loss. A cell that survives consumes the whole residual; only destruction
passes energy to the next cell. Hull depth and the order of materials therefore matter.

## Decision

### D1 — The warship stack is skin, plate, belt, liner

Outside in: `ablative_plate` → `hull_plate` → `belt_armor` → `spall_liner`. Profiles are immutable
domain data; the Fabric block registry only makes those ids placeable. The table uses integers so
`incoming = armourSpent + toughnessSpent + leftover + stopped` stays exact.

| Block/profile | Integrity | Toughness | Armour | Destroy cost | Remnant | Role |
|---|---:|---:|---:|---:|---|---|
| `ablative_plate` | 4 | 6 | 24 | 48 | `slag` | outer, consumable bounce skin |
| `slag` | 2 | 3 | 4 | 10 | air | solid remnant that costs the next hit energy |
| `hull_plate` | 12 | 5 | 12 | 72 | air | workhorse hull; `hull_plating` shares this profile |
| `belt_armor` | 40 | 12 | 40 | 520 | air | surviving energy sponge |
| `spall_liner` | 6 | 2 | 0 | 12 | air | weak-leak catch behind the belt |
| `structural_rib` | 20 | 4 | 8 | 88 | air | internal frame and secondary obstacle |
| `reactive_plate` | 1 | 1 | 32 | 33 | air | bounce through 32; defeat proposes radius-1, energy-40 secondary |
| `grate`, `catwalk`, `wall_panel`, `light_strip` | 2 | 1 | 0 | 2 | air | interior detail, deliberately not armour |

The old `hull_plating` id remains valid for Issue #33 inventories, saves, and repair recipes. It
now resolves to the same `hull_plate` profile; no item migration or recipe change is needed. The
three sealing ids `bulkhead_plating`, `viewport_panel`, and `atmosphere_vent` were already
registered by Issue #128. ADR-0033's seal table still decides their behavior: bulkhead-grade
solid, ordinary solid, and permanently conducting vent respectively. Unregistered new hull and
interior blocks use the existing solid-block sealing default. None authors a component.

### D2 — Anchoring to merged weapon tuning

The issue's 204-energy beam, 32-energy light hit, and 22-energy point-defense hit are committed
verification scenarios, **not** the current production weapon tunings. `WeaponTuning.beamDefaults()`
submits **250** energy, `spinalDefaults()` **4,000**. `WarheadSpec.torpedoDefaults()` submits **2,000**
over radius 4, and `missileDefaults()` **800** over radius 2. Point defense intercepts projectiles;
its 22-energy example is a boundary probe, not a current hull-damage request. The material table
does not change: it preserves the intended bounce bands and a single beam stopping in the belt.
The golden suite retains the 204/32/22 issue cases and adds the live 250-energy beam.

At 204, ablative pays 24 armour + 24 toughness and leaves **156**, hull pays 12 + 60 and leaves
**84**, belt pays 40 + 36, loses 3/40 integrity, and stops **8**. At 250, the same steps leave
**202** and **130**; belt pays 40 + 84, loses 7/40, and stops **6**. A 32-energy hit removes one
skin integrity and stops 2; 22 bounces with zero damage. A single obsidian cell at 204 dies and
leaves 36, so a wall of four obsidian cells takes 2 integrity from its second cell; four plain
`hull_plate` cells reach the third and take 9/12 there. The canonical stack reaches the belt, its
third cell, but takes only 3/40 there. Equal depth is compared as four whole blocks, not four
profiles sampled without a physical layer.

A single 204-energy hit stops in all three four-cell walls, so repeat fire is the decisive
equal-depth comparison. Four hits at the same cell exit the canonical stack with energies
**0, 0, 0, 8**; four obsidian cells exit **0, 0, 0, 72**. Four plain `hull_plate` cells already
leak **105** on hit two. These figures retain surviving cell integrity and the slag remnant
between hits; they are not a comparison of fresh profiles on every shot.

The spinal and torpedo energies can cut through these four cells when the shield does not absorb
them. This stack is tuned to resist beam and lighter fire, not to promise immunity to the merged
heavy weapons. Blast distribution, radius, and shield bypass remain the existing engine's rules.
Repricing the older `hull_plating` id also changes the Issue #31 cascade fixture's real torpedo
outcome: its removed breach cells drop from 45 to 25, Deck 5 remains sealed, and Deck 6 alone
vents. The cascade's crew placement and late active-set assertion now exercise that outcome
explicitly instead of assuming the former structural-default plating.

### D3 — Bound reactive and remnant work through the existing engine

`ablative_plate` → `slag` → air is acyclic. Each destruction authors **one** block mutation unit:
`SetBlock(slag)` substitutes for `RemoveBlock(air)`, so the first remnant is one write and one
ADR-0027 mutation unit, just as clearing a cell would be. The second shot spends another unit to
remove slag. `reactive_plate` proposes a next-tick secondary only after its own plan commits. The
proposal's radius 1 stays below `DamageConfig.RADIUS_CEILING` 16, and the follow-up cannot propose
another secondary. A dense volley is stopped at the same per-plan, per-tick, server-wide, and
queue budgets as other damage; the 96-unit tier-S maximum remains binding even for 128 reactive
cells. The production lookup is `MaterialCatalog`'s hash-backed `Map` keyed by `BlockTypeId`, so
adding eleven profiles does not add a linear table walk per struck cell.

### D4 — Placement and inspection

The existing placed-block Ship API boundary identifies the owning moving ship; ADR-0026 does
not define a player build permission policy. Vanilla/Fabric placement checks still decide whether
a player may edit a block. This change grants no new placement privilege, but armour substitution
remains a grief surface wherever those checks allow an edit: replacing a belt with a visually
similar liner sharply changes survival. No new client-trusted damage or mass rule is added.
`DamagePlan` already records material identities for committed hits, but there is no permissioned
per-hull armour layout inspector. A future inspector would require an explicit role/disclosure
policy and a bounded spatial query; adding one here would expose ship interior structure outside
this issue's scope.

## Verification

`ProductionHullMaterialTest` pins values, bounce bands, randomized conservation, the three issue
examples, the live beam, and equal-depth comparison. `ProductionHullDamagePipelineTest` exercises
P7/P8 through the production catalog, including remnant commit, second-shot removal, reactive
neighbour damage, non-recursion, and the dense-volley unit cap. `HullPaletteContractTest` checks
the three existing seal classes and absence from all production discovery rules. Issue #33 repair
regressions and the client asset completeness gate remain mandatory. Performance and screenshot
evidence is recorded under `verification/issue-134-layered-hull/`. The revised Issue #31 cascade
tests guard the behavioral effect of the `hull_plating` reprice.
