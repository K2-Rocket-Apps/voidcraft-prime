# ADR-0144: Block-state properties across the Ship API, and what a ship copy carries

- **Status:** Proposed, 2026-10-27, for the owner's review with the pull request that adds `/voidcraftdev ship copy`.
- **Decision date:** 2026-10-27
- **Issue:** none. The owner asked for the developer command directly; there is no approved issue to link, and the
  pull request says so.
- **Builds on:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md) (the Ship API is the only way into Valkyrien Skies),
  [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md) D5 and Issue #130 (a cell's type, solidity and facing, "and nothing more"),
  [ADR-0069](0069-streamed-capital-hulls-and-the-cosco-size.md) (whole-section reads and streamed builds) and
  [ADR-0058](0058-one-command-combat-scenarios.md) (what a developer scenario may substitute).
- **Leaves to others:** copying a block entity's contents (inventories, a console's settings kept outside its block
  state), a player-facing "ship blueprint" (a save format, ownership, cost), and copying a ship's runtime state.

## Context

`/voidcraftdev ship copy` builds a second ship from the blocks another ship holds now. A block read from a ship is
`type + facing` (`BlockSection.Entry`, `BlockSample`) and a block written to one is `type + facing`
(`BlockMutation.SetBlock`). Everything else a Minecraft block state carries is invisible to the Ship API, so a copy built
on that alone would put every stair back bottom-half and straight, every log on its Y axis, every vanilla trapdoor shut,
and every pilot's chair back to its default flight style: not an identical ship. The chair is Voidcraft's own case:
`CommandSeatBlock.FLIGHT_STYLE` and `FLIGHT_COMPARISON` are configuration a builder sets and the simulation reads.

At the same time some Voidcraft blocks wear a property that is only a *presentation of runtime state*, written by a
server tick from what a component last committed: `PowerBreakerBlock.OPEN`, `AtmosphereDoorBlock.OPEN`,
`ReactorCoreBlock.HEAT`, `PowerConduitBlock.LOAD` and `BridgeStationBlock.ALERT_LEVEL`. Each is documented in its class
as a projection. Copying one would paint another ship's reactor heat on a cold reactor.

## Decision

### D1. The Ship API carries the other state properties, opaquely, on the whole-structure paths

`BlockProperties` (model) is an immutable, name-sorted map of property name to value, in the platform's own spelling. It
is carried by `BlockSection.Entry` and `BlockMutation.SetBlock` as a new last component. The old constructors remain and
mean "none", so nothing that builds either record changes, and a plan that names no properties places the type's default
state as before. The domain does not branch on a name; only a transfer of a whole structure uses them.

### D2. They ride the section read, not the per-cell sample

`BlockSample` is what the discovery rules read on every change and none of them wants a property, so it is unchanged
(`BlockSection.sample` still answers exactly what `sampleRegion` would). `readSection` fills `Entry.properties` once per
distinct block state of a section, not per cell, so the read costs one map per palette entry.

### D3. The adapter reads every declared property and writes by name, ignoring what it cannot place

`VsBlockProperties` reads any block's properties other than its facing (found by name, as `VsBlockFacings` finds the
facing) and, on a commit, applies each property the block type declares with the platform's own parser. A name the block
does not declare, or a value it refuses, is ignored, never refused, which is the rule `SetBlock` already states for a
facing. The facing property is never touched: it has its own field. `VsBlockPropertiesTest` checks the round trip against
real Minecraft block states.

The commit's check that a write "took" is relaxed by the same rule, and only for a plan that named properties: some
blocks rewrite their own state as they are placed (a hopper resets `enabled`, redstone dust takes its `power`), and
refusing that would abort a whole plan, and so a whole copy, over one block's own bookkeeping.
`VsBlockProperties.settledAs` accepts a result of the same block and facing that differs only in properties; any other
difference, and any difference at all for a plan that named none, still throws as before.

### D4. A ship copy carries built state and drops the simulation's own

`CopiedBlockState` says which properties a copy places. In Voidcraft's namespace it drops `open`, `heat`, `load` and
`alert_level`; every other property, and every property of every other namespace, is carried. The new ship's components
are discovered from her blocks and project their own state. `CopiedBlockStateTest` scans every Voidcraft `Block` class
for the properties it declares and fails when one is in neither `RUNTIME_PROJECTIONS` nor `CONFIGURATION`, or when a
classified name no block declares, so a new property is classified by whoever adds it.

## Consequences

- Nothing existing changes behaviour: no existing caller supplies properties, `BlockSample` is untouched, and the damage
  rollback that restores a block with its facing restores it with the type's other properties in their defaults, as
  before. A block restored after damage is not made "more exact" by this decision; extending the rollback is a separate
  choice.
- `BlockSection.Entry` equality now includes the properties, so a palette can hold two entries for one type and facing.
  The palette is built from distinct block states already, so a section's palette does not grow.
- A property is a string. A platform whose spelling changes between versions would change what a saved copy means; a copy
  is never saved, so nothing persists them.
- Block entity data (a console's configuration kept in its block entity, a chest's contents) is not a block-state
  property and does not cross. The copy's consoles bind afresh from their blocks; their settings are defaults.

## Alternatives considered

- **Facing only.** Rejected: it copies a stair, a log and a chair wrongly and says nothing about it.
- **A property allowlist in the adapter.** Rejected: it would name Voidcraft and vanilla blocks in the module that must
  name neither, and miss every block another mod adds.
- **Properties on `BlockSample`.** Rejected: it taxes every per-cell read the discovery rules make for a field none of
  them reads, and widens the contract the rules are written against.
- **Reading and writing blocks through the engine directly.** Rejected by ADR-0002: a developer tool is not an exception
  to the Ship API.
