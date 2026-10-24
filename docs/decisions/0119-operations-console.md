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

## Amendment 1: master keys (October 2026)

The owner asked for a simpler way to work the beams: one Hold, Pull, Push, Tow, Dock or Release for every emitter,
with the ship deciding which emitters can take part, rather than a key per emitter across three pages.

**A1. One command for every emitter.** `tractor.set_mode_all` (TRACTOR domain, desired state) carries a
`TractorModePayload` and targets the seat's own ship (`CommandTarget.OnShip`). `TractorModeAllHandler` resolves the
seat's observer for a designated order, as `TractorModeHandler` does, and calls `TractorSystem.requestModeAll`.

**A2. The server picks the emitters.** Release ends every link. An engage changes the mode of a link already on the
order's target and leaves a link on another hull alone, since retargeting takes a release first. Every idle emitter
is given the pending engage its own key would give it, tagged with the order. In P7 an engage refused for where the
emitter is (out of range, out of arc, nothing on the line, occluded) stands by without recording a fault or a
`REFUSED` event; when the order's last engage is decided and none latched, those that stood by record their faults
after all, so an order nothing could carry out is never silent. Faults that are about the emitter or the target
(power, heat, link cap, shields, protection, dock point) are recorded as they always were. A designated order
resolves the designation once at P3 and is refused as a whole when it does not resolve.

**A3. The console.** Operations' **ALL EMITTERS** row, under the emitter pages, has the six keys (button ids 1 to 6,
`OperationsMasterButtons`). `TractorPresets.modeAll` builds the envelope; a ship with no emitter is refused locally
as `NO_TRACTOR_EMITTER`.

A full link cap (`LINK_CAP`) is treated as a stand-by too, since a hull with more emitters than links reaches it by
design once the others latch. An engage superseded or dropped before P7 decides it (its own key, a removed emitter,
a lifecycle change) settles its order as decided without a latch, so no order is left waiting. A stand-by reason
is looked up by emitter id when the order settles, and is not written onto an emitter that has since latched or been
given something else to do.

Verified by `TractorMasterOrderTest` (a real `TractorSystem` against fake hulls), `OperationsMasterButtonsTest`,
`TractorPresetsTest`, `TacticalTractorKeysAuthorityTest.masterKeysThroughThePipeline` (the production pipeline) and
`TacticalTractorPanelTest.theMasterRowFits`. An independent same-family review found the stale stand-by state, the
fault written onto a re-tasked emitter, the order left unsettled and the `LINK_CAP` noise; each was fixed and re-run. It has not been run in a real client yet.
