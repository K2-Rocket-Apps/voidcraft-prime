# Atmosphere block palette

Issue #128 registers the placeable blocks that connect the merged atmosphere topology, gas,
decompression, and station-command paths to a hand-built hull.

| Block | Authoritative meaning | Topology classification |
|---|---|---|
| `voidcraft:pressure_door` | One `atmosphere/door` component, initially closed | One-cell closed door |
| `voidcraft:blast_door` | One `atmosphere/door` component, initially closed | One-cell closed bulkhead door |
| `voidcraft:life_support_unit` | One enabled `atmosphere/life_support` component | Solid occupied cell |
| `voidcraft:bulkhead_plating` | No mutable component | Bulkhead-grade seal |
| `voidcraft:viewport_panel` | No mutable component | Solid seal |
| `voidcraft:atmosphere_vent` | No mutable component | Solid cell with a permanent gas connection |

## Door shape and authority

Doors are deliberately single-block apertures. A door's topology area is one cell, matching the
existing `CompartmentTopologySystem` connector geometry. A two-block-tall doorway can be built as
two adjacent single-block doors; each block then authors its own component and one-cell aperture.
There is no hidden multiblock registration or second block entity to reconcile.

The `open` blockstate is presentation only. Discovery creates a closed `DoorExtension`, the
Damage Control station path from Issue #100 changes that component on the authoritative server, and
`AtmosphereDoorStateProjection` mirrors the committed value to the blockstate. The projection's
state write is excluded from authored-structure observation; the component event already invalidates
the atmosphere topology. A client cannot open a door by changing its local blockstate.

## Hand-built verification

On a development server with the developer command flag enabled:

1. Assemble a ship with `/voidcraftdev ship spawnfixture` or build a hull and assemble it through
   the normal Valkyrien Skies workflow.
2. Place a sealed room using `bulkhead_plating`, `viewport_panel`, or ordinary registered hull
   plating. Place a `pressure_door` or `blast_door` in the dividing wall and a
   `life_support_unit` inside the room.
3. Run `/voidcraftdev inspect component <ship>` and confirm the door is `CLOSED` and life support
   is enabled.
4. Run `/voidcraftdev inspect atmosphere <ship>` and confirm the room volume, boundary faces,
   one-cell door aperture, pressure, oxygen, and life-support row. With no powered source the row
   reports `STARVED`; once the ship's power path is restored it serves the room.
5. Use the physical Damage Control station to open and close the door. The component report,
   aperture state, and rendered blockstate must change together. Issue #100's station command path
   is merged as PR #201; Issue #128 adds the blocks it commands.
6. Break a sealing block and inspect again. The room must become a vacuum/decompression path and
   the atmosphere ledger must account for the gas loss. Replacing the block and allowing the bounded
   topology job to settle restores the sealed classification.

The fixture-backed tests and the hand-built path use the same discovery rules, seal catalog,
component registry, topology mirror, gas solver, and persistence boundary. No fixture component is
installed by the block-registration path.

## Bounded-work evidence

The door presentation path is event-driven: an ordinary component update queues only its old and
new cells, while a full door-record scan happens once when a lifecycle incarnation is admitted.
The queue regression suite covers relocation, removal, ownership transfer, stale-epoch clearing,
and the no-full-scan ordinary-update path.

The atmosphere scale evidence is exercised with:

```text
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.atmosphere.CompartmentProductionBenchmarkTest' --tests 'dev.voidcraft.domain.atmosphere.CompartmentProductionStormTest' --tests 'dev.voidcraft.domain.atmosphere.CompartmentReviewRegressionTest' --tests 'dev.voidcraft.domain.atmosphere.AtmosphereDiscoveryRulesTest'
```

That suite verifies the existing production topology contract: admission walks a bounded extent,
idle ticks sample no cells, localized edits remain local, and storm/review fixtures preserve the
published result. It passed on the development host during Issue #128 work. It is not a claim of
an ADR-0003 server tick budget; that still requires the repository's registered `ref-server`.
