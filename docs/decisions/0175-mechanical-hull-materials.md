# ADR-0175 Mechanical hull materials and durable cell wear

- **Status** Proposed for owner review in [Issue #648](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/648)
- **Extends** [ADR-0027](0027-authoritative-production-damage-engine.md) and
  [ADR-0161](0161-collision-owner-decisions.md)
- **Consumers** Crush planning #649, live hull damage #651, terrain #667, tangential work #676 and deformation #677

## Decisions

### Yield and retained work

Each material has a static compressive yield, a dynamic compressive yield, and a tangential shear yield, all in Pa.
The contact solver supplies the force magnitude in N apportioned to a real occupied cell and its loaded area in m².
Yield begins at `force >= yield × area`. A static overload can report yield with zero wear. Retained wear requires
above-threshold dynamic loading and independently authorized, dissipated work in whole joules. A resting ship can
support weight indefinitely. The load solver owns support, force distribution, normal direction, patch geometry,
and the classification of a settling or sliding contact. It may use the gear rating to inform a later landing gate.
The profile carries a dimensionless friction coefficient for the tangential solver. That solver owns its combination
across material pairs. Rebound stays with the contact solver.

For maximum shared block integrity `M` and current integrity `r`, a mode prices the intact fraction at
`floor(W * r / M)` J, where `W` is that mode's work for unit deformation of one occupied cell. Spending the
difference between two such prices buys only the whole integrity points covered by the ledger. The least affordable
remaining integrity is solved directly, and unused joules return to the caller. A surviving cell stays occupied even
when its budget cannot buy its next point. The work minimum guarantees a positive cost for every point. Same-mode
work telescopes across impacts, and compression and shear share the retained points while pricing their own work.
All purchased points are permanent until a valid physical replacement. The 25% and 60% loss thresholds mark future
dent and crush stages. A drop to zero is a separate physical failure outcome.

Slopes, inverted slopes and canopy slopes inherit their full block's material. Their actual loaded area comes from
the shape and contact solver. Holding work per occupied cell constant avoids giving generic geometry queries a
second way to scale the work. Hull markings use the same row as hull plate. Appearance overrides leave the actual
block identity in place. Air, the breach field and cells with empty collision shapes have no material. Protected
and unbreakable occupiers are rigid barriers. Unknown or unavailable eligibility at admission must be resolved
before a caller accepts a mutation. A sampling fault leaves the contact unresolved.

### Shared state and commit

`MechanicalCellDamage` proposes ordinary `BlockIntegrityChange` and `BlockMutation` values for one ship-local cell.
It reads the scale and remnant from the existing damage catalog by exact block type. It uses no EU prices. The pilot
and clients supply no material inputs. The VS adapter samples actual resident blocks in the ship's claim or on
terrain. A native shape query may read immediate neighbors already resident in the same level. A wider or
unavailable query refuses the sample. Each caller supplies the admission protection decision and keeps the patch within its
[configured caps](../collisions.md#configuration-collisionconfig-issue-660).

The `DamageState` sparse entry is the one remaining cell integrity value for both damage paths. Older saves already
store the same type, maximum and remaining points. They load as-is through the existing codec, so no schema/version
bump or conversion pass is needed. An older entry for a different block identity or maximum reads as pristine. A
mechanical table upgrade changes future work prices and uses the already retained integrity, with no retroactive
repricing of spent work. The planner must fence its admitted material version through commit with the episode and
recheck sample identity, eligibility and expected state before accepting a proposal.

Successful authored type transitions synchronously clear wear at the exact changed cell, including a break followed
by replacement with the original type. A successful ordinary Ship API block commit, including physical repair,
does the same for each cell in its mutation plan. State-only updates, such as facing, paint and door openness,
retain wear. Silent damage-transaction writes use their own integrity changes and undo log. A future collision
commit must account for multi-cell blocks in its plan. Repairing only a component's health affects that component.
A destroyed cell replaced with slag starts with pristine slag integrity. A follow-up evaluation still has to pay
slag's yield and work before it can advance through the cell.

Ship machinery, including graded equipment, inherits the machinery row through its physical discovery rule. Seats
and storage fittings are included. A crushed emitter or conduit pays a single block work bill. An occupant loses
the removed integrity points or all health if the occupied block fails, the rule used by weapon strikes. Component
health still owns operating condition. A future P7/P8 writer applies the integrity, blocks, and component effects
as one transaction. Reactive plates propose no secondary in this model. Actual destruction may produce a secondary
only through the damage engine's bounded post-commit path. The episode ledger remains responsible for reserving
and acknowledging work across P7/P8. `MechanicalToGameEnergy` remains the sole boundary if another damage layer
requires calibrated EU.

## Balance table, version 1

The entries are proposed gameplay values. Pressures below are kPa. Work is kJ per occupied cell. The 4 MJ
standard-plate baseline allows a small patch to deform under the master plan's 125 MJ approach example when
contact and the work ledger allow it. This proposes 3× standard work for capital hull plating and 20× for
capital armor under D-07. The latter leaves room for the newer supercapital and strategic grades. The fixture
compares identical patches and loads. The higher tier must withstand both greater pressure and additional work.

| Profile | Static compression | Dynamic compression | Shear | Crush work | Shear work | Friction | Failure remnant |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| Hull plate, aliases, paint and slopes | 750 | 500 | 180 | 4,000 | 1,600 | 0.45 | Air |
| Ablative plate | 400 | 280 | 95 | 1,800 | 500 | 0.60 | Slag |
| Belt armor | 2,000 | 1,500 | 500 | 20,000 | 8,000 | 0.50 | Air |
| Spall liner | 250 | 170 | 90 | 950 | 450 | 0.60 | Air |
| Structural rib and bulkhead plating | 1,500 | 850 | 260 | 6,500 | 2,300 | 0.50 | Air |
| Canopy glass, canopy slope and viewports | 180 | 120 | 55 | 850 | 240 | 0.25 | Air |
| Reactive plate | 380 | 270 | 105 | 1,700 | 550 | 0.50 | Air |
| Slag | 140 | 100 | 55 | 720 | 300 | 0.70 | Air |
| Interior trim | 160 | 100 | 45 | 550 | 180 | 0.45 | Air |
| Capital hull plate | 1,800 | 1,100 | 390 | 12,000 | 4,600 | 0.45 | Air |
| Capital armor | 9,000 | 6,500 | 2,300 | 80,000 | 32,000 | 0.50 | Slag |
| Supercapital hull plate | 3,000 | 2,000 | 700 | 24,000 | 9,000 | 0.45 | Air |
| Supercapital armor | 14,000 | 10,000 | 3,500 | 160,000 | 64,000 | 0.50 | Slag |
| Strategic hull plate | 5,000 | 3,500 | 1,200 | 48,000 | 18,000 | 0.45 | Air |
| Strategic armor | 22,000 | 16,000 | 5,600 | 320,000 | 128,000 | 0.50 | Slag |
| Machinery | 450 | 320 | 125 | 1,600 | 600 | 0.50 | Inherited from actual block |
| Landing gear reserved for #665 | 7,000 | 4,000 | 200 | 800 | 350 | 0.85 | Air |

The gear row has high compressive yield and low work after yield. Ribs carry stronger static loads than ordinary
skins. Ablation and liners offer low crush and shear work. Slag costs less than the armor it replaced but still
obstructs contact. The game does not currently register `voidcraft:landing_gear`. The profile is keyed to that
prospective block so #665 can consume or revise it.

For occupied vanilla or modded construction blocks outside the table, D-19 uses
`s = round(1000 * (clamp(hardness, 0, 50) + clamp(blastResistance, 0, 1200) / 100))`.
Missing or non-finite readings use hardness 2 and resistance 6. A finite negative mining hardness is unbreakable.
Fallback pressures are `100000 + 16s`, `75000 + 12s`, and `30000 + 4s` Pa, respectively. Fallback work is
`100000 + 100s` and `40000 + 30s` J, with friction 0.55. This gives crush work from 0.1 to 6.3 MJ. Terrain and ship construction share
this resolver until terrain adds its own mapping. Modded block entities follow the same rules as other blocks
unless a discovery rule or explicit machinery row applies.

Owners can tune the named rows in `MechanicalMaterialCatalog` and increment its version alongside the golden
fixtures. Schema limits are 1 to 1,000,000,000 Pa, 1,024 to 1,000,000,000,000 J per voxel, a coefficient from 0
to 2 with four decimal places, and two increasing thresholds from 1% to 99%. The allowed range bounds exact
multiplication by the maximum 1,024 integrity points.

## Verification

The PR adds golden material and weapon rows, relative-strength and two-stack fixtures, native fallback samples,
conservation and boundary cases, and a legacy-save round trip. The existing weapon golden and integration suites
remain in the build. B1 introduces no live collision writer or enabled collision gate.
