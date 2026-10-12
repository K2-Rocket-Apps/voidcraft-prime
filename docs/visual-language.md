# Voidcraft visual language

> **Status: interim, not the approved art direction.** This document describes the generated 16×16
> pass that Issue #139 put on the blocks while the Blockbench/Blender kits (#424–#427) are built. Its
> palette values, materials, 16×16 resolution, cube-by-default rule and model list bind only the
> interim assets that `scripts/render-visual-language.py` writes; they do not bind the 3D kits, which
> set their own geometry, materials, texture resolution and budgets, and the owner has not approved
> them as the final look. `ProductionVisualAssetsTest`'s texture and model assertions pin these
> interim assets and are to be replaced, not followed, when a kit replaces them; its `heat`/`load`
> blockstate check covers the state mechanism and must survive or be ported. What carries forward is
> not art: glow and other state-driven appearance derive from committed server state (AGENTS.md;
> "Emissive rules" below describes the shipped mechanism), and the colour-safe palette must still
> keep every semantic distinction apart. Measure any replacement's render cost with
> [`verification/block-render-audit/`](../verification/block-render-audit/README.md).

Issue #139. This records how the interim block assets were made, so they can be regenerated
consistently until the 3D kits replace them. Textures are generated. Do not hand-edit a PNG.

## Resolution

Every interim block texture is **16×16**, RGBA, no animation frames. For this pass that is the
atlas budget: a new block adds one 16×16 texture per face it actually uses, never a higher
resolution. The acceptable client-cost threshold for this pass, stated before measurement, is:

- block textures stay 16×16, so this pass adds no texels to textures that already existed at that
  size
- a dense interior and a dense exterior at fixture scale stay at or under a **50 ms** mean frame
  (20 fps) on a development machine, software rendering included
- custom models are only the shapes listed under "Where a cube fails"; hull plating stays a cube

`ProductionVisualAssetsTest` enforces the 16×16 rule and that plating is not a flat fill.
[`verification/block-render-audit/`](../verification/block-render-audit/README.md) is the client
capture that measures it.

`docs/visual-language-contact.png` is the generic painter's tile sheet, twelve columns of the
textures `paint()` would draw. It is not an in-world render, and it is not a dump of the files
the game loads: the class script redraws capital hull, markings, and phaser faces after the
sheet is written.

## Materials

Tell them apart at one block's distance by value and by how busy the surface is.

| Material | Look | Greeble |
| --- | --- | --- |
| Plating | Cool neutral grey `#8A929C`, one-pixel dark frame `#2A3038`, seam every fifth pixel, corner rivets | Low |
| Armour | Darker grey `#4E545C`, same frame, heavier seams | Low |
| Structure | Blue-grey bars `#5C646E` on a darker ground. Grates, catwalks, and ribs are open models | The model is the detail |
| Machinery | Warm brown-grey `#76604A`, frame, a role stripe through the middle | Medium |
| Glass | Pale `#BAD6E0` centre, near-black frame `#1C242C` | None inside the pane |

Plating and armour stay cool (blue at least the red channel). Machinery is warm. Glass is the only
pale centre with a black frame.

## Colour semantics

A stripe or a screen uses one role colour. Neutral structure has no stripe.

| Role | Default | Colour-safe | Text |
| --- | --- | --- | --- |
| Power, heat, generation | `#E8A317` | `#F0E442` | power |
| Coolant and life support | `#2E9ED6` | `#56B4E9` | coolant |
| Hazard, damage, weapons | `#D64545` | `#D55E00` | danger |
| Structure with no system meaning | `#8A929C` | `#0072B2` | neutral |

The default column is what block textures bake, and its roles already differ in relative
luminance so power does not collapse into danger. The colour-safe column is what
`AccessibilityConfig.colorSafePalette` selects for UI that paints the same roles.
`VisualPalette.label` is the text alternative and does not depend on colour.
`VisualPaletteTest` fails if a palette pair that must stay apart falls inside the luminance gap.

Which blocks take which role:

- **power** — `power_*`, `reactor_*`, engineering, captain, and hangar consoles
- **coolant** — `coolant_*`, `life_support_unit`, `atmosphere_vent`, helm, science, and viewscreen consoles
- **danger** — slag, emergency cable, fire equipment, tactical and damage-control consoles
- **neutral** — hull, plate, wall panel, ablative, reactive, spall, markings

## Emissive rules

Glow is block light, 0, 5, 10, or 15, from `EmissiveAppearance`. A client cannot pass a band of
its own. The server writes the property; chunk replication is the only delivery, and it is the
delivery the observer already receives for that block. No new packet is added. If a read would
need state the chunk does not already hold, the visual is not added.

| Source | Committed input | Band |
| --- | --- | --- |
| Reactor core | `ThermalAlarmLevel` and stored heat | 0 cold, 1 warm but nominal, 2 warning, 3 critical or damaging |
| Power conduit | network `loadWatts` against `ratingWatts` | 0 idle or unrated, 1 below 250 permille, 2 below 750, 3 at or above 750 |
| Bridge console | `AlertLevel` | the existing 0/5/10/15 light, now `EmissiveAppearance.alertLight` |

Reactor cores use block state `heat`. Power conduits use `load`. Both are presentation. The power
solver does not read them. `EmissiveStateProjection` applies at most 32 block updates per ship
per simulation tick, and only cells whose band changed or whose placed block no longer matches
that band. One unloaded chunk is skipped so the cells behind it are still written. An unloaded
chunk stays pending.

A conduit on the outside of a hull can be seen by anyone who already has that chunk. The glow
does not reveal a ship the client was not already sent the blocks for.

## Where a cube fails

Hull, armour, plating, and most machinery stay `cube` or `orientable`. These do not:

| Block | Why a cube fails | Model |
| --- | --- | --- |
| `grate` | A floor you can see through | Three bars each way. The block does not occlude. Collision stays the full cube |
| `catwalk` | A deck and posts, not a room fill | Deck at the top plus four posts. Does not occlude. Collision stays the full cube |
| `structural_rib` | A beam, not a wall | Three crossing beams. Does not occlude. Collision stays the full cube |
| `power_conduit`, `coolant_conduit` | A pipe, not a duct the size of a room | Three axis-aligned runs. Neither occludes. Collision stays the full cube |
| `thruster`, `main_engine`, `lift_engine` | The nozzle is not a painted face on a box | A body and a forward nozzle section, still filling the block |
| Consoles | The screen is a face, not the whole cube | A body plus a forward screen slab, filling the block |

Collision is unchanged on purpose. This issue does not change damage, movement, or simulation.

## Regenerating an interim block

New block families belong to the #424–#427 kits. Until a kit replaces a block, keep its interim
asset consistent this way:

1. Pick the material and, if the block is a system, the role, from the tables above.
2. Add the name to the classifier in `scripts/render-visual-language.py` if the substring rules
   do not already catch it.
3. If a cube fails for the same reason as a row above, add a model in that script. Otherwise
   leave it a cube and spend the effort on the texture.
4. Run:

```
python3 scripts/render-visual-language.py
```

That rewrites standard block textures, the open and nozzle models, the reactor `heat` and
conduit `load` blockstates, `docs/visual-language-contact.png`, and then
`scripts/render-component-class-textures.py`, which rebuilds `_light` and `_capital` from the
standard textures. Do not paint a class variant by hand.

5. `./gradlew :voidcraft-model:test --tests dev.voidcraft.model.presentation.*` and
   `./gradlew test --tests dev.voidcraft.client.presentation.VisualPaletteTest --tests dev.voidcraft.bootstrap.assets.ProductionVisualAssetsTest --tests dev.voidcraft.bootstrap.assets.ClientAssetCompletenessTest`.

An interim block made only from this document, without looking at another texture, uses 16×16,
the material's base and frame, a role stripe only when it has a role, rivets at the inner corners,
and a cube unless it is one of the shapes in the table.
