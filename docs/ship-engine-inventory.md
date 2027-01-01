# Ship engine inventory

What happens to each piece of today's ship code when Voidcraft's own engine replaces Valkyrien Skies (VS). The decision
is [ADR-0183](decisions/0183-voidcraft-owns-its-ship-engine.md). Nothing listed as "drop" or "scrap" is removed before
Phase 8: the game still runs on VS, and those files are still what makes it work.

| List | What is in it | Rows |
|---|---|---|
| [`vs-patches.tsv`](ship-engine-inventory/vs-patches.tsv) | Every change VS 2.4.11 makes to Minecraft or to another mod | 342 |
| [`voidcraft-mixins.tsv`](ship-engine-inventory/voidcraft-mixins.tsv) | Every change Voidcraft itself makes, and whether VS is the reason | 114 |
| [`collision-sources.tsv`](ship-engine-inventory/collision-sources.tsv) | Every crash source file on `develop` and on pull request #996, and the files that use them, including the new engine | 186 |

The files are tab-separated, with one header line, and open in any spreadsheet. The totals on this page were counted
when the lists were made. Where the two differ, the lists are right.

The [Phase 3 method inventory](ship-engine-inventory/port-methods.md) lists the required behavior at the
server and client interfaces. The reflection test checks inherited methods and distinguishes overloads.

## When you add a mixin or a crash file

`ShipEngineInventoryTest` runs in `./gradlew build`. It fails when:

- a mixin named in one of our `*.mixins.json` files has no row, or a row names a mixin no file lists;
- a production source under `modules/` is in a `collision` package, or in the VS adapter's `contact` package, or has
  "Collision" in its name, or uses a type from one of those packages, by import or by its full name, and has no row;
- a row names a file that is gone, repeats another row, decides nothing, or gives no reason;
- a row holds a word its column does not have, a phase its decision does not allow, a side the mixin's own config does
  not give, or a `-` for a file that is on `develop`.

Add or remove the row in the same change. To run only this check:

```
./gradlew :voidcraft-build-tools:test --tests '*ShipEngineInventory*'
```

`VsPatchInventoryTest` compares the names and sides in the first list with the pinned VS jar itself, so a new VS version
cannot add a patch unnoticed.

**What no test sees:**

- A crash file that has none of those names and uses none of those packages. Pull request #996 has eight:
  `VsClientDelivery`, `RangeDigest`, `ShipWeather`, `TerrainSectionBounds`, `VsAirSample`, `VsSurvivor`,
  `SupportPartitions` and `SupportCut`. They were found by reading, and a new one like them has to be listed by hand.
- Whether a reason is true, and whether the `target` column names the right class.
- Line counts. They say how big a file was when the list was made.

## Changes VS makes to Minecraft and other mods

The plan said 168 changes to Minecraft and 175 for other mods. **Both counts are right, as entries in VS's two mixin
lists**, 343 in all. One class is listed twice (`mod_compat.create.client.MixinValueBox`), so there are 342 classes: 168
and 174.

"For other mods" is slightly off, though. Of those 174, four change Minecraft's own renderer, six are for Sodium, none
are for Iris, and 164 are for mods Voidcraft does not support, 112 of them for Create.

| | Classes | Keep, Phase 3 | Keep, Phase 4 | Keep, Phase 6 | Drop |
|---|---|---|---|---|---|
| Changes to Minecraft | 168 | 30 | 29 | 11 | 98 |
| In VS's folders for other mods | 174 | 4 | 0 | 0 | 170 |
| Total | 342 | 34 | 29 | 11 | 268 |

**Keep** means the game needs that behaviour, so we write our own version. It does not mean copying VS's code or
changing the same place in Minecraft. **Drop** means nothing takes the patch's place.

- Phase 3 keeps what flying, walking, clicking and drawing need. Phase 4 keeps the rest of life aboard: arrows, dust,
  beds, sound, blasts, leads, and mobs finding their way. Phase 6 keeps what the world does: water, weather and fire.
- One folder has a misleading name. VS applies `optifine_vanilla` whenever Sodium is absent, with OptiFine or without.
  It draws the chests, consoles and doors aboard, so it is kept.
- Most dropped Minecraft changes exist because VS stores hulls in far away chunks. They load, send, sort, light and save
  those chunks, or correct a distance measured to them. Our hulls have no chunks.
- A dropped patch is not always a dropped behaviour. Chests, redstone and growing blocks aboard keep working, because
  the engine gives them a level view of the ship ([rule 1](ship-engine-rules.md#1-where-hull-blocks-live-e1)).
- Three things players could notice are dropped on purpose: villagers and bees no longer use beds, workstations and
  hives that are part of a hull, a sculk sensor built into a hull no longer hears, and passing ships no longer change
  pitch. The first two come back if the Phase 6 world table asks for them.

VS also widens access to 20 Minecraft members and switches off one Lithium option (`mixin.ai.poi`). Both go with it.
Five more mixin classes in VS's source are in neither list, so they never run and are not counted.

## Changes Voidcraft makes

| Is VS the reason? | Mixins | Keep | Drop |
|---|---|---|---|
| Yes | 26 | 1 | 25 |
| Partly | 21 | 21 | 0 |
| No | 65 | 65 | 0 |
| Total | 112 | 87 | 25 |

- The 25 that go repair or watch VS: its packets and threads, what it sends about a ship, its player identity, its
  particle pass, its mounted camera, its assembler, its move between worlds, the clean-up of a deleted ship's
  chunks, its snow check's wait for the world below a ship, and the spawning check's detour through its shipyard.
- The 21 "partly" ones keep their purpose and lose a VS half, such as how a cloaked ship's crew stay hidden.
- One looks like a VS repair and is not. `ExplosionFinalizeMixin` keeps a match arena safe from blasts and is how a
  creeper or TNT reaches shields and hulls. Only the part that takes hull blocks out of Minecraft's list goes.
- A `-` in the phase column means no phase has to build anything for that row.
- Pull request #996 adds three more. They are in the crash list below, and all three are scrapped with the code they
  serve.

## Crash code

**Keep**: works on the new engine as it is, or with only its input changed. **Rework**: the idea and part of the code
carry over. **Scrap**: not carried over.

Only files whose job is crashes are counted here. Another 22 files use crash code (`uses` in the list), such as
the damage engine, and five have "collision" in their name but are about cameras, walking or block shapes (`other`).
Their decision is about the crash part alone: warp and planets are not crash code, and each only loses a call.

| | Files | Lines | Keep | Rework | Scrap |
|---|---|---|---|---|---|
| `develop` | 108 | 20,040 | 4,313 (22%) | 3,884 (19%) | 11,843 (59%) |
| Pull request #996 | 159 | 32,424 | 4,563 (14%) | 5,170 (16%) | 22,691 (70%) |

An earlier audit estimated 29% keep, 12% rework and 59% scrap of about 32,800 lines in 149 files. **The size was right.
For pull request #996 the split was not: about half as much can be kept.** The 59% fits `develop` alone. The files the
pull request adds are almost all tied to one physics backend's step, so most of them are scrap.

- **Keep** (43 files): everything the player sees, hears and feels, the packets for it, the Helm's collision warning,
  who is to blame for a ram, the exchange rate from joules to game energy, and the range's commands and test ground.
- **Rework** (31 files): the material table, the shield barrier, shock to nearby components, polarized plating, crash
  settings and limits, the crash range, finding loose pieces, and the all-or-nothing damage plan.
- **Scrap** (85 files): finding a contact from two poses a step later, the energy ledger and its saved files, crushing
  worked out after the bounce, the two-ship commit between two saves, and #996's solver, which has to imitate the old
  backend.

Scrapped code is still useful for its **tests**. The crash cases, the measured recordings and the exact worked examples
describe what a crash should do, and Phase 2 should run the same cases.

The reasons come from reading each file's purpose, its public methods and what calls it. They are judgements, and Phase
2 may move a file between lists when it meets the code. Pull request #996 was read at commit `6f1706ed8c26` and not
changed.
