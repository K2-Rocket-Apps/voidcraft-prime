# Atmosphere block palette

Issue #128 registers the placeable blocks that connect the merged atmosphere topology, gas,
decompression, and station-command paths to a hand-built hull. Issue #129 adds the seventh, the
airlock controller, which is what makes a hull with doors in it a hull you can get inside.

| Block | Authoritative meaning | Topology classification |
|---|---|---|
| `voidcraft:pressure_door` | One `atmosphere/door` component, initially closed | One-cell closed door |
| `voidcraft:blast_door` | One `atmosphere/door` component, initially closed | One-cell closed bulkhead door |
| `voidcraft:life_support_unit` | One enabled `atmosphere/life_support` component | Solid occupied cell |
| `voidcraft:bulkhead_plating` | No mutable component | Bulkhead-grade seal |
| `voidcraft:viewport_panel` | No mutable component | Solid seal |
| `voidcraft:atmosphere_vent` | No mutable component | Solid cell with a permanent gas connection |
| `voidcraft:airlock_controller` | One parked `atmosphere/airlock_controller` component | Solid occupied cell |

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

## Doors for people

Players work doors too, through the same server path ([ADR-0049 D8](decisions/0049-pressure-interlock-airlock-cycle-and-exterior-access.md#decision-d8--doors-for-people-issue-279-amendment-2026-09-29)).
A door on its automatic policy opens when somebody walks to within 2 m of its doorway, and shuts once
they have gone. Adjacent door blocks count as one doorway, so a two-block-tall door opens and shuts
as one. Right-clicking a door holds it open, or holds it shut. Sneak-right-click with an empty hand
puts a blast door back on automatic. The block decides none of it. The server queues the hand for its
next tick and checks, from its own record of the player, that they are within 4.5 m of the door. It
then asks the same door intake Damage Control's key reaches, so the pressure interlock, the motor's
watts and a closing leaf with somebody in it decide as they would for a console. A door that would
not open says why on the player's action bar, and a door onto space is never a hand's to open: that
is the airlock controller's cycle, below.

## The airlock controller

The controller carries the cycle's own state — its phase, which side it is working toward, and how
long it has been there — because two closed doors are the same world state whether a lock is parked
between them or halfway through pumping down, and that difference has to survive a reload.

It has no facing and no blockstate property. **Which room it serves is decided by where it is**: a
controller serves the compartment it is bolted to, and that compartment is an airlock when it has one
door to vacuum and one door to somewhere else. Nothing is paired by hand. A controller in an ordinary
corridor reports `NOT_AN_AIRLOCK`, and a room with two doors to space is refused as
`AMBIGUOUS_LAYOUT` rather than resolved by id order — a cycle that silently chose one of them would
open the other one's side of the hull.

A freshly placed controller is **parked**, for the same reason a freshly placed door is closed.

Cycling it draws real watts through the ADR-0016 allocator, so the controller needs the same power
trunk the doors' motors do; `docs/dev-commands.md`'s "Boarding a pressurised ship from vacuum" has
the block list and the walkthrough, and
[ADR-0049](decisions/0049-pressure-interlock-airlock-cycle-and-exterior-access.md) has the rest.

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
