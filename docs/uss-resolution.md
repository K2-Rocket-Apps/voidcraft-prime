# USS Resolution

The Endeavour's two-deck sister ship (PR #1065). She has the Endeavour's bridge, four blocks higher, over a lower
deck of engine rooms, an airlock and quarters. She is built from one design (`ResolutionHull`) and refitted to the
same grade ladder as the five Endeavours (`ResolutionRefit`, through `EndeavourRefit`). Axes are the Endeavour's:
`+Z` bow, `+X` port, `+Y` up, `y = 0` the plate layer. The lower deck's floor is `y = 1` and the main deck's is `y = 5`.

## Versions

| Spawn id | Name | Grade | Cores | Rated supply | Demand at full charge |
|---|---|---|---|---:|---:|
| `resolution` | Resolution | STANDARD, light where Endeavour 1 is light | 8 capital | 32,768 W | 4,296 W |
| `resolution2` | Resolution 2 | CAPITAL | 8 capital | 32,768 W | 10,758 W |
| `resolution3` | Resolution 3 | STANDARD | 8 capital | 32,768 W | 4,858 W |
| `resolution4` | Resolution 4 | SUPERCAPITAL | 8 supercapital | 131,072 W | 32,486 W |
| `resolution5` | Resolution 5 | STRATEGIC | 8 strategic | 524,288 W | 97,826 W |

Spawn one with `/voidcraftdev ship spawn resolution` (or `resolution2` to `resolution5`). She is also in the sandbox
ship picker (`scenario sandbox ship resolution`) and in the scenario cast catalog (`CastHull.RESOLUTION` to
`RESOLUTION_5`). Below supercapital her cores and her trunk under them, along `x = 0, z = -13..-4` in both decks'
floors (`y = 1` and `y = 5`), are fitted a class up (capital cores, a supercapital conduit). The setup engineer leaves
capital cores at their full rating and sets supercapital and strategic cores to the watts they can cool
(`CombatSteps.capReactors`).

The upper trunk was added on 2026-12-31. Once her survey instruments were really built, Resolution 2's guns, coils,
cores and scanners drew 11,566 W on the upper grid's plain trunk, rated 8,096 W, and about 18,300 W on the two grids
joined, rated 17,536 W. The joined grid stressed her tie until it tripped, and then the upper grid alone was over its
rating. Ten supercapital cells add 4,800 W to each grid's rating (`WarpPowerBudgetTest`, `ResolutionPowerTest`).

"Demand at full charge" is every gun charging at its full rate, each launcher and point defense engaging, life
support at full draw and the planned sensors below. Shields are not in it.

## Engines on her centre of mass

Supercapital and strategic plating is heavier than her engines, and most of her plating is in the engineering
hull, so Resolution 4 and 5 have their centre of mass further aft than 1 to 3 (`z = 0.93` and `0.58`, against
`1.51`). Their lift and dorsal engines are moved aft to it (`ResolutionRefit.design()`); 1 to 3 keep the design's.

| Versions | Aft lift rows at `y = 1` (`z`: `x` each side) | Dorsal engines at `x = +-1, y = 10` (`z`) |
|---|---|---|
| 1 to 3 | `-8`: 1, 3, 5; `-6`: 1 to 5 | 0, 2, 3 |
| 4 | `-9`: 1, 3, 5; `-8`: 1 to 5 | -1, 1, 3 |
| 5 | `-9`: 1 to 5; `-8`: 1, 3, 5 | -1, 1, 2 |

The forward rows (`z = 9` and `11`, `x` 1 to 4) and the buses do not move. Each moved engine swaps cells with the
block that was there, so every version has the same blocks in the same count. The lift nozzles under her keel and
the dorsal engines are the only cells that change.

## Two plants and one tie

She has two power grids. The upper one runs in the main deck's floor and the lower one in the lower deck's floor.
Each has four cores. One breaker, `ResolutionHull.BREAKER` at `(0, 3, -12)` in a pillar in the lower engine room,
is the only thing that joins them. With it open each grid feeds its own loads, and no fitting touches both grids.
If the lower plant dies behind an open tie, the bridge shows PROPULSION_OFFLINE, and the ship condition names every
lower lift engine (32).

## Reserved cells

Some cells are kept for blocks that other jobs will register. Until a block is registered, its cell is air or
plating. Once it is registered, the design's block stays and is refitted to the version's class with the rest of
the hull. The planned draw is per class, from PR #1064's sensor numbers. It is four times as much at supercapital
and ten times at strategic.

| Cell | Planned block | Until registered | Planned draw |
|---|---|---|---:|
| `(0, 9, 24)` | warp scanner (capital) | air | not known |
| `(12, 2, -4)` | Transwarp core (capital) | plating | not known |
| `(-12, 2, -13)` | Riptide core (capital) | plating | not known |
| `(-1, 9, 24)` | survey array (capital) | registered | its own |
| `(1, 9, 24)` | search array (capital) | registered | its own |
| `(-1, 3, 16)` | deep planet scanner (supercapital) | plating | 150 W |
| `(1, 3, 16)` | planet scanner (capital) | plating | 80 W |
| `(0, 2, 17)` | stellar scanner (supercapital) | plating | 100 W |
| `(0, 0, 13)` | long range array (supercapital) | plating | 200 W |
| `(0, 0, 11)` | space sensor (capital) | plating | 80 W |

The Riptide core's block id is still the plan's, `voidcraft:mix_core_capital`, until the warp job registers the block.

## Tests

- `ResolutionGeometryTest`: size, columns, grids, exhaust, weapon fronts, cameras and walking. It also checks:
  - sealed air on both decks (687 cells lower, 1,256 main) with every room mark in it;
  - somewhere to stand at every console;
  - every fitting on one grid with the tie open;
  - lift and dorsal thrust within 0.25 of her centre of mass on every version;
  - exhaust, cameras, walking and standing room on every version, and that 4 and 5 differ from the design only
    in their lift and dorsal engine cells (`eachVersionOnlyMovesItsEngines`).
- `ResolutionRefitCoverageTest`: every graded block is of its version's class, and the cores and trunk are as
  picked. The first Resolution matches Endeavour 1 family by family.
- `ResolutionPowerTest`: guns at full charge and the planned sensors served, each grid feeding its own loads with the
  tie open, and the lift-lost alert.
- `ShipBreakerPurposeTest` and `ShieldLabelTest` cover her with the other hulls.

## Known gaps

- Her shield emitters have no side names, so `ShieldLabelTest` cannot check their faces.
- The warp blocks' draw is not known, so the power test carries 0 W for them.
