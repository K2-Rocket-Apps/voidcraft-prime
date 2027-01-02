# ADR-0148: Hull polarization, emergency breach fields, camouflage and the cloak

- **Status:** **Proposed**, 2026-11-03, for the owner's review in the pull request that implements it.
- **Decision date:** 2026-11-03
- **Issue:** [#548](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/548)
- **Owner's choices (2026-11-02 to 2026-11-03):**
  - a **new, dedicated Defense Console** for these controls, not an Engineering page;
  - fit **only the Endeavour and the USS Strake**; the Tempest and the Cosco are left as they are;
  - Sodium and Iris supported through real Valkyrien Skies integration points and checked in a real client;
  - who is aboard decided by the server from where the player's body is, never from a bounding box;
  - camouflage partially visible and animated, the cloak invisible;
  - breach fields that clean themselves up, with no stuck, duplicated or exploitable case, and that are always up while
    the ship has power, going down only when they lose power or are shot down (no switch);
  - a breach animation that travels from the responsible emitter over the hull to the hole and then spreads across it;
  - real Minecraft evidence (screenshots and video) and, at the end, server performance measured.
- **Open question for the owner:** whether a Fleet Battle match should allow the cloak. The match hulls are the same
  Endeavour and Strake, so as built they carry the hardware; nothing here switches it off in a match.
- **Amends:**
  - [ADR-0001](0001-toolchain-vs-physics-baseline.md)'s Valkyrien Skies surface list: the Valkyrien
    Skies client adapter may name `org.valkyrienskies.mod.common.hooks.VSGameEvents` and the emitter class its getters
    return (D12), recorded in `module-rules.txt`.
  - [ADR-0060](0060-client-presentation-pipeline.md) D9 (no mixin into Sodium or Iris, renderer support by baseline): one
    reflective read of the Sodium render-section manager Valkyrien Skies' own mixin already shadows (D12).
  - [ADR-0064](0064-generalized-shield-damage-boundary.md)'s damage order gains a stage between the shield and the
    blocks (D3); `EnergyAccount` gains `fieldAbsorbed`, so incoming = shield + bypassed + field + residual.
- **Amendment 1 (2026-11-03, the owner's playtest):** polarization is drawn on her outside only, breach fields seal
  the fewest cells that hold the air in first and then patch the whole hole, and a breach field is no longer a
  physical block (no collision, no outline). See [Amendment 1](#amendment-1-outside-only-seal-first-not-physical).
- **Keeps:** shields, damage, atmosphere, repair, sensors, tractors, power and the station pipeline decide what they
  decided before for every ship without this hardware.

## Context

The owner asked for four capabilities that work together: a regenerating energy layer on the hull that takes damage
after the shields and before the blocks (polarization); force fields that seal the holes destroyed hull blocks leave
(emergency breach fields); a mode that makes a ship hard to see while it can still fight (camouflage); and a mode that
makes it invisible to everyone outside it at the price of its shields and its guns (the cloak). Each must cost power and
heat, must be decided by the server, and must look the part: the polarization spreading from its emitters over the hull,
impact flares and ripples, a breach field visibly projected to the hole and spreading across it, and a ship that
vanishes from outsiders while her own crew still see everything around them.

## Decision

### D1. Hardware

Two component families, each in the three classes of ADR-0070 (`GradedBlocks.variant`):

- **Hull field emitter** (`voidcraft:hull_field_emitter`, `_light`, `_capital`): polarization, breach containment and
  tractor resistance.
- **Cloaking device** (`voidcraft:cloaking_device`, `_light`, `_capital`): camouflage and the cloak.

One function per component type is the repository's convention (a shield emitter is not a jammer), and a separate
device is something an enemy's deep scan can name and shoot. Both are discovered from their blocks by
`HullFieldDiscoveryRules`, priced as ship equipment (`ProductionMaterialCatalog`), and are transient power loads
(`PowerAllocationSystem`), as tractors and shields are.

| | Light | Standard | Capital |
|---|---|---|---|
| Emitter reach over the hull (blocks) | 16 | 32 | 64 |
| Emitter energy capacity | 600 | 1,800 | 6,000 |
| Per-cell ceiling (stacking cap) | 4 | 6 | 8 |
| Restored a tick at full power | 2 | 6 | 20 |
| Pause after a hit / half rate after | 40 / 40 ticks | 40 / 40 | 30 / 30 |
| Hold / restore draw (W) | 4 / 24 | 10 / 64 | 40 / 240 |
| Largest hole one field spans (cells) | 6 | 24 | 96 |
| Field integrity | 300 | 900 | 3,000 |
| Containment draw a field (W; three times while forming) | 8 | 16 | 48 |
| Field recovery delay (ticks) | 200 | 160 | 120 |
| Most fields a ship holds (her best class) | 4 | 8 | 16 |
| Largest share of a tractor's force resisted | 0.25 | 0.45 | 0.65 |
| Cloaking device: engine thrust it stays stable under | 1.5 MN | 6 MN | 40 MN |
| Device draw, camouflage / cloak (W) | 30 / 60 | 80 / 160 | 300 / 600 |
| Concealment at no load, camouflage / cloak (‰) | 600 / 900 | 650 / 930 | 700 / 960 |

`HullFieldTuningTest` pins every row's order (light < standard < capital). The reach is larger than the plan's first
draft (12/24/48): with it, the Strake's three standard emitters cover every exterior cell of her hull and the
Endeavour's two cover hers, which `HullDefenseIntegrationTest` asserts. The Endeavour carries standard emitters and a
standard device rather than light ones for the same reason; she is small, but light emitters left her nose and nacelle
tails bare.

**Heat.** Drawing full power never heats a component by itself (its draw heats it by at most what it sheds). What heats
an emitter is power level 4 while it restores charge (an overcharge, 3 a tick), the energy its plating absorbs (one point
of heat for each 20), and the tractor force it resists; what heats a cloaking device is engine load above 40% of its
rating. Trip at 700 (emitters) or 800 (devices), reset under 400 or 500.

### D2. Polarization: six sections, coverage, stacking

The hull's exterior is found by `ExteriorShellService`: a budgeted flood fill of the outside air over the ship's box
(`ShipBlockPort.readSection`, 32 sections a tick shared across ships, rescanned no sooner than 40 ticks after a change),
whose solid neighbours are her exterior cells. A breach field's cells count as occupied and not exterior. Each exterior
cell belongs to one of the six sections shields use (`ShieldClassifier.classifyLocalPoint` on her fitted field), so the
crew read the same Fore, Aft, Port, Starboard, Dorsal and Ventral they read for shields, and turning a fresh side to the
enemy works.

An emitter covers the exterior cells within its reach. A section's capacity is the sum, over the emitters covering it,
of each emitter's capacity times its share of the section's cells, **capped by the section's covered cells times the
per-cell ceiling**: several emitters stack, but not without limit. Losing an emitter removes only its cells and its
share. Capacity and restoration scale with the power level (1 to 4, factor 0.55 to 1.0; 3 by default) and the Helm's
SHIELDS pip (ADR-0098), and restoration pauses after a hit, then runs at half rate.

### D3. Damage order: shield, then polarization, then blocks

`DamageEngine.resolveOne` plans the shield's share first (unchanged), then asks `HullFieldSystem.planImpact` with what is
left: a hit on a breach field's cells drains that field's integrity; a hit on a covered exterior cell of a polarized
section drains that section; anything else is untouched. The plan's `DamageHit.fieldAbsorbCap` carries the share, and
`DamagePipeline` takes it after the shield and before the hull walk (`EnergyAccount.withField`), so the ledger stays
exact: incoming = shield absorbed + bypassed + field absorbed + residual. The field share is a third transaction beside
the shield's two: validated before the commit (a stale plan is deferred), applied after the shield's, rolled back with
them if the block commit fails, and published after them. Internal secondary blasts skip it, and so does any hit whose
point lies in her enclosed air (`ExteriorShell.isInterior`: air the scan's flood from open space never reached), so a
charge set off in one of her rooms passes her exterior layers by, as TNT inside a shield's bubble passes its charge.

### D4. Breach fields are real blocks, owned by one ledger

When a damage commit removes exterior cells inside coverage (`DamageCommitObserver`), the cells are grouped
(6-connected) into clusters no larger than the best emitter's class allows (since Amendment 1, every cell the hit
removed is grouped, and only the hole's seal counts against that limit), a **responsible emitter** is chosen (the
covering emitter with the most containment headroom), and the cells are filled with `voidcraft:breach_field` through the
Ship API at P8, within 32 block writes a tick across all ships. A field forms over a **projection** time (the surface
path from the emitter to the hole at 2 blocks a tick, at most 12) and a **spread** time (6 to 14 ticks by size), during
which its blocks are `phase=forming` (no collision, no faces); then they are `stable` (sealing, the animated
honeycomb), and `unstable` once its integrity is under 35%. A hit drains integrity; at zero the field **collapses**, its
blocks are removed, the excess goes on into the hull, and after its recovery delay it re-forms if the hole is still there
and it is still powered.

The block is unbreakable in survival, has no item and no drops, gives nothing to pick-block, cannot be pushed, and is
**replaceable**: placing a block that closes a field cell repairs it, the cluster gives it up, and the last cell ends
the cluster. A block that lets air past (a chest, a fence, a torch: `ProductionSealCatalog.closes`) repairs nothing. It
is left standing, the room vents past it, no hit is stopped there, the Defense Console names it, and the cluster keeps
the cell and fills it again once that block is gone.
Water, lava and fire in a hole do not count as a block (`OpenCells`): a flooded hole is sealed as an empty
one is, and a field takes back a cell that water got into. Water does not flow into a field's cell
(`BreachFieldBlock.canPlaceLiquid`). Atmosphere treats a field cell as sealing while keeping its breach identity
(`SealCatalog.retainsBreach`),
so the room holds pressure while the field stands and vents when it falls; the repair system treats it as vacant, so
the destroyed block is still owed; component discovery leaves a destroyed component's record in place under a field
(`IncrementalComponentDiscovery.useVacantFillers`) and still while the field is down or being taken away, since a
collapsed or cleared field keeps its cells in the ledger (`useVacantCells`, `HullFieldSystem.ownsHole`), so the ship
still knows what she lost; a ship copy carries none.

**Every hole, bounded.** A hole no field can take when it opens (before her first shell scan, with no emitter working,
an emitter too hot, the field limit reached, out of reach, too large) is remembered and tried again every 20 ticks, 256
cells at a time and at most 4,096 cells a ship, until a field takes it or it is repaired. The ledger holds at most twice
the best emitter's field limit, standing or collapsed (never more than the 64 a ship file stores); a collapsed field
re-forms only while fewer than that limit stand, and the oldest cleared or collapsed field is evicted when a new hole
needs room. A block write that does not land is queued again (given up after 40 tries), and the 32 writes a tick are
shared: every ship with writes waiting gets a fair share first, starting from a different ship each tick. One ship whose
state cannot be stored never costs another its save (`HullFieldPersister.drainFailures`).

**Self-cleaning.** The ledger is the only owner. Every field block re-checks its owner on a scheduled block tick every
100 ticks (`BreachFieldAuthority`): a block on a ship whose ledger does not hold it is queued for removal through the
Ship API; a block on no ship at all is removed directly; a block on a ship still loading waits. On load, the ledger's
cells are validated against the world (a missing stable cell is re-placed, a stray block removed, an interrupted
formation restarted with a fresh nonce). A missing or corrupt hull-field file is set aside as `.unreadable`; nothing in
it is trusted, every block it would have owned removes itself, and holes inside coverage are sealed again from
atmosphere's durable breach cells. A field also ends, its blocks removed, when its emitter is destroyed (handed to
another covering emitter when one has headroom), when it has been unpowered for 40 ticks, and when the ship is
retired.

**Always up with power (the owner's ruling, 2026-11-03).** Containment has no switch: "always up if power, only down if
it loses power or gets shot down". A field is formed for every hole inside coverage, stays up while its emitter is
served, goes down only on losing power (unserved, emitter destroyed or tripped on heat) or when shot down, and re-forms
by itself after its recovery delay while there is power. There is no command, key or saved setting to turn it off; an
operator's `fields clear` (D7) is the one exception, for recovery: it takes every field down and parks it, never to
re-form, its holes still its own until repaired or evicted.

### D5. Camouflage and the cloak

`StealthPhase`: OFF, SHIELDS_DROPPING (the field lowers her shields and waits until none is raised), ENGAGING (60 ticks),
ACTIVE, DISENGAGING (40), RECOVERY (100: weapons refused, a shield raise queued), OFF. Camouflage caps polarization at
50% and lets her fire, each shot exposing her (a concealment dip and a visible shimmer at the muzzle); the cloak takes
polarization off and refuses every weapon, launcher and point-defense mount (`FireGate`: `CLOAKED`, then
`STEALTH_RECOVERY`). The two are exclusive; breach fields stay up in both.

**Stability.** Load is her committed engine thrust over her devices' summed rating. Clean to 40%; detectability rises
with load; above 100% for 40 ticks, or above 125% at once, the field breaks into a forced DISENGAGING and RECOVERY. There
is no flat speed limit: a ship with more devices may move faster under a cloak.

**Shields.** Ordering shields ON at Tactical during stealth is a controlled decloak (`ShieldRaiseGate`); the shields
come up when recovery ends.

**Fleet Battle (the owner's ruling, 2026-11-03).** A Fleet Battle allows neither camouflage nor the cloak; survival allows
both. A ship with a match side (`MatchSideRegistry.sideOf`) is refused both by name (`MATCH_FORBIDS`), and a ship that
gains a side while stealthed drops her field at once (`HullFieldSystem.forbidStealthWhere`). Polarization and breach
fields stay in matches.

### D6. Sensors and tractors

A stealthed ship's concealment attenuates every sensor's signal for her (`StealthSensorEnvironment`, compounding with
the environment's own attenuation), and her emission profile gains terms for polarization and recent fire, so a
polarized ship is louder and a camouflaged ship that fires is briefly obvious. A tractor's force on a polarized hull is
reduced by `resistance = class maximum × section charge fraction × power level`, never 1, and resisting drains the
section and heats its emitters.

### D7. The DEFENSE domain and the Defense Console

`CommandDomain.DEFENSE` (appended), role `voidcraft:defense`, held by the Defense Console and the single-seat Conn.
Three station commands, all desired state: `defense.set_polarization`, `defense.set_polarization_power` (1 to 4) and
`defense.set_stealth` (OFF, CAMOUFLAGE, CLOAK). `voidcraft:defense_console` is a bridge
console like any other, exclusive like Tactical, and looks like one: the Operations console's monitor-on-a-stand mesh,
recoloured blue (`scripts/render-hull-defense-assets.py`, which also writes `hull_defense_index.json` so the mesh loader
loads it), with ADR-0117's live monitor readout drawn on its screen from nine public words (`BridgeMonitorWords
.DEFENSE_*`: alert level, polarized, lowest section charge, stealth mode and phase, fields standing, emitters working
and fitted). Its nine keys are ordinary menu buttons (ids 60 to 65 and 68 to 70) decided by the
station pipeline against the seat's lease; its screen (`DefenseConsoleScreen`, `HoloChrome`) shows each section's charge
ring, the emitters and fields, the stealth field's phase, load, stability and concealment, power and warnings, from the
report the server sends that seat only (`voidcraft:defense_view`, at most 16 KiB, every 5 ticks while it changes).

### D8. Persistence

`<world>/voidcraft/hull-fields/`, one checksummed, versioned file a ship (`HullFieldFileCodec`, magic `VCHF`): settings,
section charges, heat, stealth phase and timers, and the field ledger (there is no containment setting to save). Written every 20 ticks for ships that changed,
atomically; an unreadable file is set aside (D4).

### D9. Who is aboard is the server's decision

`ShipOccupancy`: a player is aboard a ship when they ride a seat on her, or when any cell their body overlaps (the eye
and the box's corners, the probe ADR-0107's life support breathes from) is one of her **interior compartments**, or lies
beside one (a body wholly inside a doorway: a pressure door, an open hatch, a hole). Compartments are enclosed air, so
irregular hulls, turning ships, airlocks and breached rooms are decided by ADR-0033's tested topology, and a player
standing on her plating, pressed against her side, or inside her bounding box in the open air above her deck is not
aboard. Until her rooms are classified only seats count. Boarding needs a room, but staying aboard does not: a player
already counted aboard stays aboard (`KEPT`) while the Ship API still says she carries them and a cell of their body is
inside her block extent, because a hull block broken by hand from inside turns the room into exterior air, and a room
being re-read after any block change answers nothing for a moment; without this a cloaked ship vanished around the
player who broke a block of her. A new answer must hold 4 ticks to put a player aboard and 10 to
take them off. A player who was aboard in the last ten minutes (anyone at one of her consoles is aboard) may see her field's outline
from outside; the permission lapses with the window, and the player is told again whenever their set changes. The answer is sent only to the player it is about (`voidcraft:ship_occupancy`), and is judged every tick
for players in a dimension where a ship is stealthed.

### D10. Replication and what is withheld

`HullFieldReplicationHook` decides who is told what, every server tick ahead of the slow-motion gate:

- `voidcraft:stealth_list`: every stealthed ship of a dimension (engine id, mode, phase), sent to the whole dimension
  when it changes and to one player **when they join, arrive from another dimension or respawn**, so their client knows
  a ship is hidden before Valkyrien Skies sends it that ship;
- `voidcraft:hull_field_state`: a ship's sections, emitters and fields within 512 m, on change and every 40 ticks. A
  player not aboard a stealthed ship is told only her mode and phase;
- `voidcraft:hull_field_event`: impacts, field hits and collapses, repaired cells, emitter failures, camouflage fire,
  within 192 m. A player not aboard a stealthed ship is told only what the field itself shows: the cloaked-hit ripple,
  and under camouflage the shimmer at a muzzle when she fires.

Every payload is strictly decoded with a byte ceiling (`HullFieldWire`). Thruster plumes, tractor beams and hull impact
sparks of a stealthed ship are withheld from players not aboard her at the server (`ExteriorVisibility`); plumes and
beams are sent as her empty set, so a client cuts what it already holds the moment she is hidden. A ship's presentation
is built at most once a tick and version, and `hidingMode` answers the per-player, per-plume question without it.

### D11. Drawing

`CloakVisibility` decides, per ship and per player, NORMAL, GHOST (camouflage) or HIDDEN (cloak), from the stealth list
and the server's occupancy answer only; an occupant always sees her as she is. The hull drops behind the engaging
sweep at 75% of the phase and returns at 50% of the disengaging phase.

`HullFieldRenderer` draws on her **exterior skin** (`HullSkin`: a flood fill of the outside air over a block snapshot
copied a slice a frame on the render thread and built on a worker thread, with each face's surface distance from every
emitter), through Valkyrien Skies' frame-interpolated render transform, so every effect stays on a moving, turning hull:
the polarization spreading outward from each emitter at the server's rate with a bright front, each section by its band,
impacts where they struck (what these look like is below); the breach projection (a pulse from the
emitter to the rim with a launch flare), the spread across the hole cell by cell at the server's delays, hit flashes and
collapse flares; the camouflage ghost (each face's block colour washed toward the sky, translucent, with moving bands
and brighter grazing edges); the cloak's sweeps and its hit ripple; and the outline. The polarization is drawn within 96 m, the moments within 192 m. A camouflaged ship's **ghost is drawn
whole or not at all**, at any distance her hull would be drawn, ahead of every other effect in the 90,000-face budget;
her real hull is kept out of the frame only while her whole ghost stands in for it (`HullFieldRenderer.ghostReady`), so
camouflage never reads as a cloak: far off, while her skin is still building or her chunks still arriving, or past the
budget, she is drawn as she is. A skin is snapshotted only once her chunks have all arrived, within one snapshot budget a
frame shared by every ship, and every skin is dropped on leaving a world.

**Charged armour** (the polarization's look, `HullArmour`, `hull_armour.fsh`; look only, no rule changed). Where it lies
is still what the server counts reached, face by face, the same arithmetic as `HullSkinLook` (`HullArmourShaderTest`
holds the two together). Each ship is drawn twice from her one mesh. First the metal: what is there is turned to broad
six-sided plates of tempered steel, lit as it was, with a worked edge and brushed grain. Then the light, into the shared
`LightLayer`: blue square on, through violet to gold along the hull, with bars of light that move with the eye, and
current in the seams. Behind the white front the metal is a mosaic that snaps into line. A section's band is how many
of its plates hold; filling up is cold, worn down by hits is hot (a client knows only that the band fell), failing is
ember. A hit cracks the plating, white to gold to dull red, sends a shock out through the seams and throws sparks, its
size by the energy it brought and what the section had left. Switched off, plate after plate lets go. Less flashing and
less motion are kept. Without the programs, without a copy of the depth, or under a shader pack the CPU path draws the
plain skin. The power level is not shown: only the crew's console is told it (D9).

### D12. Hiding a ship on the supported renderers

A hidden or ghosted ship's own blocks are kept out of the frame through Valkyrien Skies' render path (`VsShipHide`):

- **Vanilla renderer**: `VSGameEvents.renderShip` is emitted with the ship's chunk-section list just before it is drawn,
  for every layer of every frame; a hidden ship's list is emptied. When she is shown again, `LevelRenderer.needsUpdate`
  refills it.
- **Sodium (with Iris over it)**: `VSGameEvents.shipsStartRenderingSodium` is emitted before Valkyrien Skies walks its
  map of each ship's Sodium render lists; a hidden ship's entry is removed, which drops her terrain and the block
  entities drawn from the same map. The map and the manager are reached by reflection (the private field
  `SodiumWorldRenderer.renderSectionManager`, which Valkyrien Skies' own mixin shadows, and its duck's
  `vs_getShipRenderLists` by name), so nothing needs Sodium or Iris to compile; if either cannot be found the path says
  so once in the log and the renderer-independent guards still apply.

Renderer-independent guards: block entities (`BlockEntityRenderDispatcher.render`), entities and nametags inside her
(`EntityRenderDispatcher.shouldRender`, which Iris's shadow pass also asks), break and crack particles and every other
particle spawned on or in her (`ParticleEngine.add`), her ambient particle pass, the selection outline on her blocks, the
crack overlay of a block being mined and the break effect (`LevelRenderer.destroyBlockProgress`, `levelEvent` 2001),
every positioned sound that starts on or in her (`SoundEngine.play`), and Voidcraft's own plumes, wakes, tractor beams
and engine and tractor loops. Each asks first whether any ship is hidden at all, so nothing is looked up while none is. `VsShipHideContractTest` pins the events and the duck against the
2.4.11 jar.

## Amendment 1: outside only, seal first, not physical

2026-11-03, from the owner's playtest of the merged work: "animations good for hull polarisation but I wanted only on
outside blocks; on inside [there] are animations around it, which looks bad"; "for hull breaches it should try to patch
all blocks, I mean allow it to, but it should first patch the bare minimum to seal off from space"; "I don't want them
physical blocks, I want them like a force field".

**Polarization on her outside only.** The client's `HullSkin` counted a breach field's cells as open air for its flood
fill, where the server's shell (D2) counts them as hull. So the moment a hole was sealed, the client's "outside" ran
through the field into the room behind it, and every wall, floor and ceiling of that room was drawn with the
polarization skin. A field cell is now a `Snapshot.sealed` cell: it stops the fill as hull does, as the server counts
it, and is not skin itself. An unsealed hole still exposes the room behind it, on the client as on the server, which
polarizes those walls too.

**The seal first, then the whole hole.** Before, only the removed cells that had been exterior hull were sealed, and a
hole whose exterior cells were more than the class's containment (D4) was refused outright, so a blast that went two
plates deep left its inner cells open and a wide crater was not sealed at all. Now every cell a hit removed is grouped
into face-connected holes (a hole that took none of her exterior is damage inside her and is left alone), and each hole
is planned by `BreachSealPlan`:

- the **seal** is a minimum vertex cut of the hole's own cells between the cells touching open space and the cells
  touching one of her rooms (the shell's enclosed air), found by unit-capacity max-flow (Edmonds-Karp, at most one
  augmenting path a cell, over holes up to 1,024 cells; a larger hole takes its space-facing cells as the seal); among
  cuts of one size the one nearest space is taken;
- the **fill** is every other cell, ordered outward from the seal. A hole that reaches no room (a crater) is all fill.

Only the seal counts against an emitter's containment (`breachCellsPerCluster`); a field may hold, seal and fill
together, up to four times that, never more than the 96 cells a client is sent (`BreachFieldMath.cellLimit`: light 24,
standard 96, capital 96). The seal is written first, spreads first, and the field holds (`stable`, sealing)
as soon as it has; the fill then spreads outward from it over a second spread (`sealThenFillDelays`), which the client
draws from the same delays. A fill larger than the limit is patched as far as the limit allows; the rest stays open,
inside the seal or in the crater outside it. The seal count is not stored: a field restored from disk re-forms over all
its cells at once, as before, and its containment is checked against its whole size only through the cell limit.

**A field, not a physical block.** The owner kept the honeycomb and its formation animation ("I liked the animation
from before for hull seals, just make it not a physical block"). `voidcraft:breach_field` stays a real block for what
needs one (the atmosphere seal by its type, the ledger and its self-cleaning, D4, and its model), but no phase has a
collision or interaction shape any more: crew and entities pass through it, nothing stands on it, it draws no outline
and cannot be clicked or targeted. Weapons never found it by its shape (a hit on a field is the ledger's,
`planImpact`, and damage passes through its cells), so fire is unchanged. A hole is repaired by placing plating against
its rim into the field's cell, which the block still allows (`canBeReplaced`). The field's state now presents every
cell it holds (seal first) with its delay, rather than only the cells of its last formation schedule.

Verified by `BreachSealPlanTest` (the cut on a one-plate hole, a bowl over a one-cell throat, a four-plate tunnel, a
crater, an L-shaped wound, with a path check that space never reaches a room past the seal), `BreachFieldMathTest`
(`sealThenFill`, `cellLimit`), `HullSkinTest.aSealedHoleKeepsTheRoomOut`, and
`HullDefenseIntegrationTest.aDeepBreachIsSealedFirstAndThenPatchedWhole`: on a spawned Strake a radius-2 blast takes 14
cells, deeper than her skin; with this amendment every one holds a field, and without it (the previous
`HullFieldSystem`) 5 of the 14 stay open. Walking through a field and the outside-only skin have not been checked in a
real client yet.

## Consequences

- A cloaked ship cannot be seen by an outsider on vanilla, Sodium or Sodium with Iris (shaders off), and her crew see
  her as she is. A **modified client** could still draw her: Valkyrien Skies sends every nearby client her blocks and
  transform, and withholding them would break collision and movement for that client. Voidcraft's own channels withhold
  everything of hers they carry.
- **Iris with a shader pack** is covered by the same hooks (her terrain is drawn from the same map, her block entities
  and entities through the vanilla dispatchers its shadow pass uses) but ADR-0060 D9 allows only an observation; the
  translucent skins use the vanilla fallback under a pack.
- **OptiFine and Valkyrien Skies' Flywheel renderer** are not Voidcraft baselines and draw ships on other paths; hiding
  is not guaranteed there.
- Destroyed hull stays destroyed until repaired: a breach field is a seal, not a repair.

## Review

Two independent same-family review agents read the whole change statically, with deliberately different briefs: one on
server authority, damage and energy ordering, the breach-field lifecycle, persistence, occupancy and withholding; one on
client rendering, every way a hidden ship could reach an unmodified outsider's client, Sodium and Iris, and render cost.
No cross-model review was asked for. What they found, and what was done (each fix re-run):

| Finding | Fix | Re-verified by |
|---|---|---|
| A field restored from disk had no arrival cell; its first presentation threw, which stopped replication for every player and could throw out of the server tick | `adopt` and the emitter hand-over set it; the presentation never passes null | `aBreachFieldRestoredFromDiskIsPresentedOnItsFirstTick` (fails with the reviewer's `NullPointerException` without the fix); the two-client run's restart boot |
| Unbounded field ledger; a ship over 64 fields made every save in the batch fail | bounded ledger, eviction, capped snapshot; one unwritable ship costs no other its save | `HullFieldPersisterTest.oneUnwritableShipBlocksNothing` |
| A hole no field could take when it opened was never sealed | remembered and retried every 20 ticks | `aHoleThatCouldNotBeSealedWhenItOpenedIsSealedOnceAFieldCanTakeIt` |
| A blast inside a room was taken by the exterior polarization | `ExteriorShell.isInterior`, skipped in `planImpact` | `aBlastInsideOneOfHerRoomsIsNotTakenByHerPolarization` (fails, `fieldAbsorbed=400`, without the fix) |
| A collapsed or cleared field's removal let discovery drop a destroyed component's record | collapsed and cleared fields keep their cells; `useVacantCells` | the breach lifecycle test and the build |
| A cloaked ship's tractor beam (and its hum) reached every outsider; plumes, engine loop and wake outlived the hull for up to 3 s and 8 s | beams and plumes sent to hidden players as an empty set; renderers and loops skip a hidden ship | the live runs (no plume or beam on a hidden ship's frames) |
| The camouflage fire shimmer never reached outsiders | `visibleThroughStealth` | `HullFieldReplicationHookTest` |
| The outline permission never expired on the client; the console rule had no caller | resent when a player's set changes; the console rule removed (a player at a console is aboard) | `ShipOccupancyTest.outline` |
| Failed field writes were dropped; one busy ship could starve others' writes | re-queued (40 tries); a fair share each tick | the breach lifecycle tests |
| Respawning into another dimension did not resend the stealth list | `AFTER_RESPAWN` | the two-client run |
| Camouflage turned into full invisibility past 192 m, while a skin was building, or past the face budget | the ghost is drawn whole or not at all, at any distance; her hull stays visible until it is | the live tours' camouflage frames |
| Crack overlays, break effects, sounds and crew particles on a hidden ship reached outsiders | `LevelRendererHideMixin`, `SoundEngineHideMixin`, `ParticleEngine.add` | the live runs and `checkArchitectureSources` |
| Per-entity ship lookups every frame with nothing hidden; per-ship snapshot budgets; skins kept after leaving a world | an "anything hidden" test first; one shared budget; `HullFieldRenderer.reset` | the live runs |

## Verification

- In process on every build: the model's math and tuning (`HullFieldTuningTest`, `PolarizationMathTest`,
  `BreachFieldMathTest`, `StealthMathTest`), the shell scan (`ExteriorShellServiceTest`), the codec
  (`HullFieldWireTest`), persistence (`HullFieldPersisterTest`), occupancy (`ShipOccupancyTest`), the client's
  visibility rule and store (`CloakVisibilityTest`), the skin (`HullSkinTest`), the Valkyrien Skies contract
  (`VsShipHideContractTest`), and the whole chain on a spawned USS Strake (`HullDefenseIntegrationTest`: polarization
  covering every exterior cell, shield then polarization then plating to the unit, a breach sealed, held, collapsed,
  re-formed and repaired away with the ledger and the world agreeing, the cloak dropping her shields and locking her guns
  and a shield order decloaking her first, and her polarized hull resisting a tractor by her class's share, never all
  of it, draining and heating as it does), with `TractorResistanceMathTest` for the share itself.
- Live, on 2026-11-03 (`verification/hull-defense/README.md` has every number and what is not shown):
  `verification/hull-defense/capture.sh` (one real client, filmed, judged by `judge.py` from the server's own
  `inspect defense` replies and from fixed-camera frames) passed 29/29 on vanilla, on Sodium 0.5.13 and on Sodium with
  Iris 1.7.6 (shaders off); `scripts/hull-defense-multiplayer-smoke.sh` (a dedicated server, one client aboard and one
  outside, walk-outs, a late join, a breach while cloaked) passed 46/46 with 43.5 payload bytes per client per second;
  `scripts/hull-defense-server-perf.sh 2` on this container put every steady window's p95 between 11.0 and 26.3 ms
  against a 12.5 ms baseline, with no tick over a second (decided only on the R710).
