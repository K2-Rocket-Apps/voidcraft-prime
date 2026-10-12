# ADR-0119: An Operations console for the tractor beams, and page tabs on Tactical

- **Status:** Proposed, pending the owner's review of the live screenshots
- **Decision date:** 2026-10-12
- **Owner:** the repository owner's request of 2026-10-12. No issue was filed for it.
- **Builds on:** [ADR-0072](0072-tractor-beam-simulation.md), [ADR-0073](0073-tractor-beam-presentation.md),
  [ADR-0081](0081-tractor-classes-tow-and-dock.md), [ADR-0071](0071-phaser-arrays-weapon-banks-and-own-hull-interlock.md),
  [ADR-0117](0117-physical-bridge-monitor-readouts.md)

## Context

The Tactical console carried four pages (sections, plot, weapon banks and tractor emitters) behind one view
selector key, which stepped through them in order. The owner found it hard to get to anything: the beams in
particular were three presses away, and the console held two crafts at once. They asked for the tractor beams
to move to a console of their own, and for the consoles to be navigable in one press.

## Decision

**D1. A new role and console.** `StationRoles.OPERATIONS` and the `voidcraft:operations_console` block
(`ControlSharing.SHARED`). It carries Tactical's old Tractor page as it was (`TacticalTractorPanel`,
`TacticalTractorControls`) on `OperationsConsoleScreen`, in an amber accent. It has its own physical monitor
(ADR-0117): a mesh exported from `art/blockbench/operations_console/` by the asset pipeline. The monitor's
public words are the ship's alert and how many tractor emitters she is fitted with (`BridgeMonitorWords.operations`).
What a beam holds is seat-scoped and never enters the monitor.

**D2. A TRACTOR command domain.** `tractor.set_mode`, `tractor.set_strength` and `tractor.set_length` move from
WEAPONS to a new `CommandDomain.TRACTOR`. OPERATIONS holds TRACTOR and VIEWSCREEN, and never WEAPONS. TACTICAL holds
TRACTOR as well, so the server seats that already work the beams through Tactical (the tow and capture scenarios,
`/voidcraftdev tractor`, the crew framework) are unchanged.

**D3. Operations designates for itself.** A tractor key aims at the pressing seat's own designation (ADR-0072 D8).
Designating was a WEAPONS command, so two TRACTOR-domain kinds are added: `tractor.select_target` and
`tractor.release_target`. They are applied by the same `TargetSelectionHandler` and `TargetReleaseHandler`,
constructed for those kinds, so the designation is the seat's own and is resolved against its own knowledge
exactly as Tactical's is. Operations' **Next target** and **Release** keys send them.

**D4. The readiness report for a TRACTOR-only seat.** `BridgeReadoutCoordinator.Observer` gains
`tractorPermitted`. `TacticalReadinessCoordinator` sends a seat that holds TRACTOR but not WEAPONS an *unarmed*
report (no weapon, launcher, point-defense or bank row) carrying only its tractor rows. A seat that holds WEAPONS is
sent what it was before.

**D5. Tactical's pages get tabs.** `TacticalPage` loses `TRACTOR`. The view selector key is replaced by one tab per
page (Combat, Plot, Banks) at the right end of the alert band, and the number keys 1 to 3 choose them. The alert
band's alerts stop short of the first tab. The Shields colour key reads `SHD BLUE ▸` (its tooltip unchanged) so the
title row keeps room for the ship's condition whole.

**D6. The Endeavour carries one.** Her bridge gains an Operations console beside the Captain's, opposite the
viewscreen console (`EndeavourHull.OPERATIONS`), and the sandbox's fitted roles include OPERATIONS.

## Consequences

- A gunner's console is weapons, shields and fire control only, and the beams have an operator of their own.
- An Operations seat holds a designation and so, like any seat, can hold a lock on it. It holds no WEAPONS, so it
  fires nothing.
- The engaged-beam cue Tactical's view selector carried (`TOW` on every page, ADR-0073) is gone with the selector.
  The Operations console shows the beams, and the Helm's Tow row is unchanged.

## Verification

`./gradlew :test` over the Tactical, tractor, console, lang, station, bridge, readiness, Endeavour, sandbox,
`ship spawn`, monitor and asset suites, plus `checkFormat`. `verification/holo-consoles/capture.sh` opens the
Operations console on a spawned Endeavour in a real client and presses Next target, and steps Tactical's tabs with
the number keys.
