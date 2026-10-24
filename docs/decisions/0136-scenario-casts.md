# ADR-0136: Scenario casts — choose which ship plays each part of tow, capture and dogfight

- **Status:** **Accepted**
- **Decision date:** 2026-10-24
- **Owning issue:** #523
- **Amends:** [ADR-0074](0074-scenario-ship-picker.md). Its single-ship picker stays for `sandbox` and
  `fleet`; this record adds roles.
- **Verification:**
  - `ScenarioDefaultCastSnapshotTest` (5), written before any scenario changed. It fingerprints every step's label,
    description, phase, watchdog and flags, and the arena, for tow, capture, dogfight, ambush and damage-control.
    The default casts match them exactly.
  - The existing scenario tests are unchanged and pass. Among them: `TractorScenarioIntegrationTest`,
    `TowOnTheGroundTest`, `CaptureScenarioIntegrationTest` (including quarter speed and a restart),
    `DogfightScenarioIntegrationTest`, ambush, damage-control, shield-stress, fleet, `ScenarioShipChoiceTest` and
    `ScenarioPickerSessionTest`.
  - `TowCastIntegrationTest` (6), `CaptureCastIntegrationTest` (4) and `DogfightCastIntegrationTest` (6) run in the
    on-the-ground world: every hull weighed as Valkyrien Skies weighs it, and held by a packed-ice pad's friction.
    `DogfightTempestCastTest` (2) is `@Tag("capital")`. Every option a role offers is in at least one of these
    casts, and each reaches COMPLETED.
  - `ScenarioCastChoiceTest` (5), `CastHullTest` (10), `ScenarioCastSessionTest` (7), `ScenarioCastArgumentsTest` (4)
    and `HoloDropdownLayoutTest` (4).
  - `checkFormat`, `checkArchitectureSources` and `checkArchitectureBytecode`.
  - `verification/scenario-cast-picker/capture.sh`, a real development client under Xvfb. See its README for the
    last run.

## Context

The owner wants to choose which ships take part in a scenario, and what each one does: the capturer and the
captured in `capture`, the ships that fight in `dogfight`, and the same in the tractor sim (`tow`). This is
developer tooling for finding and reproducing bugs before alpha, not a player feature. After a first pass across
every scenario, the owner narrowed it:

- `tow`, `capture` and `dogfight` get a picker with a dropdown per role.
- Every other scenario stays as it is.
- The USS Tempest is allowed. The USS Cosco is not.

Every scenario was written around its hulls. The tow lays its targets a set distance from the Tug's three emitter
cells. The capture refits the Endeavour's keel and tunes its throttles to her four engines. The dogfight's Raider is
laid on the Resolute's Deck 6 impact cell, and its beats depend on that hull's designed power run.

## Decision

**D1. A scenario declares roles; a start names a cast.**

- `ScenarioDefinition.roles()` lists `ScenarioRole(id, label, options)`. The first option is the default, the hull
  the scenario was written for. A scenario offers ADR-0074's `ships()` or `roles()`, never both, and
  `ScenarioRegistry` refuses a definition that offers both.
- `ScenarioStartRequest` carries a `cast` map from role id to ship id.
- `ScenarioManager` handles the cast:
  - It refuses an unknown role or ship by name ("choose endeavour or strake").
  - It gives every role left out its default.
  - It settles the full cast on the request.
  - It adds a `Cast:` line to the start reply and to `status`.
- `ship <id>` on a cast scenario is refused, and so is `cast` on a ship scenario.
- The gateway carries the cast in an 8-argument `scenarioStart` and a new `ScenarioRoleOption`.

**D2. One catalog of castable hulls, reusing the existing builds.** `CastHull` names every hull a role can offer:
Tug, Drone, Corvette, Bastion, Halcyon, Resolute, Raider, Endeavour, Strake and Tempest. For each it gives:

- the choice as the picker shows it;
- its name in a run, with " 2" added to a second copy of the same hull;
- its stock blocks and fitting;
- the cap its standard cores take (#241), or none for a hull without standard cores;
- how a run builds it: the sandbox's Endeavour and Strake builds (which now take a refit and can leave their pad
  to the scenario), the Halcyon's own build, or `ScenarioBuild.ship`.

Refits stay in the scenario that needs them. `unshielded` strips shield emitters, because a charged face refuses a
tractor beam.

**D3. The default cast is the scenario as written.** Each scenario's layout is derived from its cast:

- tow lays its targets from the tower's emitter cells at the written gaps;
- capture widens its lane only as far as a larger hull needs;
- dogfight uses the written arena for the written pair.

For the default cast these formulas give exactly the old constants, and `CastHullTest` asserts it. The snapshot test
holds every default step.

**D4. Tow.**

| Role | Ships |
|---|---|
| tower | **Tug**, Endeavour |
| towed | **Drone** |
| runner | **Corvette**, Endeavour |
| shielded | **Bastion**, Halcyon, Endeavour, Strake |

The Endeavour's tow refit adds three emitters at deck level: astern, ahead (fed by a two-cell conduit stub under her
nose) and to port. It also adds the capture refit's capital core. Her forward and port emitters are standard, as the
Tug's are. Her stern emitter is capital, because a standard beam's spring is tuned to a hull the Tug's mass: against
hers it degrades while reeling the Drone off the pad. A runner is built unshielded.

**D5. Capture.**

| Role | Ships |
|---|---|
| capturer | **Endeavour**, Strake |
| captured | **Corvette** |
| shielded | **Bastion**, Halcyon, Endeavour, Strake |

The Tender is not cast: she is the only hull whose bays are registered with `HangarService`.

The Strake's capture refit:

- **Emitters.** Light, capital and capital emitters hang a cell under her keel, at `(1,-1,{-2,4,10})`, looking down.
  Each is fed through the keel cell above it, turned to conduit. They hang below rather than sit in the keel because
  her keel is solid plating: a beam leaving it at a tether's shallow angle would meet the next cell. They are six
  metres apart, so both capital tethers are about the same length.
- **Power.** A capital core in her deck.
- **Throttles.** Her turn, carry and step throttles give the Endeavour's forces (3, 6 and 1 MN) from her eight
  engines (`throttleFor`).
- **Tolerance.** Her tether may stray 20 %, where the Endeavour's may stray 15 %. Through the same turn and carry, at
  the same forces, her tether ran from 60.2 to 69.4 m.

The approach re-aims, pressing Go To again from where she rests, a capturer that comes to rest off her target having
turned on the way. The default Endeavour never does, so her run is unchanged.

**D6. Dogfight.**

| Role | Ships |
|---|---|
| fighter | **Resolute**, Endeavour, Strake, USS Tempest |
| opponent | **Raider**, Resolute, Endeavour, Strake |

Placement:

- **Endeavour or Strake fighter.** She is built bow west, along the line the Resolute's spinal fires down.
- **The opponent** is laid on the muzzle of the mount her gunner fires (`CrewedShip.weapon`).
- **A hand-built opponent** is turned so that its own weapon looks back along that line.
- **Tempest fighter.** She is streamed as the sandbox streams her (`CoscoSandbox.build`). She is built facing south
  and cannot be turned, so her opponent is laid dead ahead, level with her mount, on a pad in the air, as the fleet
  lays corvettes on a capital rim.
- **Standoff.** 190 m where both primaries are spinal mounts or capital. Otherwise 150 m, where torpedoes arrive
  armed and a beam's 128 m does not reach, which the shot's beat says.

Scripted Fire now presses the slot of the mount whose readiness it checked. On every hull with one weapon that is
W1, as before. On the Endeavour, W1 was not her beam.

**D7. Any cast but the written one is held to the engagement, not to its hulls' design.** The dogfight was designed
for the Resolute and the Raider: their return fire must cut the Resolute's Deck 6 run, and seven volleys must leave
the Raider dark. In every other cast:

- A beat its hulls cannot give is told and fought on. Examples: an array a torpedo destroyed, a mount gone, a Helm
  burn the pad's friction holds. The beat is told whether the step refused it or its watchdog ran out a tick early,
  and told at once if its ship is dark.
- Three salvos without a subsystem consequence send the fighter on to her volleys.
- Volleys that run out, or a dark opponent never shown unable to fight, end the run COMPLETED with
  `DOGFIGHT UNDECIDED:` and what each side still has.

The written cast keeps every beat as it was written.

**D8. The cast picker.** For a scenario that casts its ships, a player's bare `/voidcraftdev scenario <name>` opens
`ScenarioCastMenu` (`voidcraft:scenario_cast`) instead of starting:

- **Screen.** `ScenarioCastScreen` shows one row per role, with a `HoloDropdown` of its ships (the default marked),
  a card describing the ship last chosen, and Cancel and Launch.
- **Dropdown.** `HoloDropdown` is a console key with a chevron. Its list is drawn over the screen's other widgets
  and offered clicks before them. Up and Down step the choice, Enter and Space open it, and Escape closes an open
  list before it closes the picker. `HoloDropdownLayout` places the list under its key, or over it near the bottom
  of the screen.
- **Authority, as ADR-0074's D3.**
  - A choice is a vanilla button id, `role × 16 + option` (0–95); Cancel is 100 and Launch is 101. No channel is
    added.
  - The server keeps each role's ship in data slots that vanilla syncs back to the screen.
  - It re-checks developer mode, permission level 4 and the one-minute expiry at every press.
  - At Launch it starts the cast it holds, through the same gateway call as the typed command.
  - At most 6 roles of 16 ships each.
- **Typed form.** `/voidcraftdev scenario <name> cast [<role>=<ship> ...] [at <x> <y> <z>]` names the cast and skips
  the picker, with tab completion. A bare `cast` is every default. The console must give `at`.
- **Harnesses.** Scripts and harnesses that typed a bare `scenario tow`, `capture` or `dogfight` now type `cast`:
  `scripts/combat-scenarios-live.sh`, `verification/tow-tour` and `verification/enemy-gallery`.

## Named omissions

Each is something tested and left out, or not offered for a stated reason.

- **The USS Cosco** is cast in nothing, per the owner. The **Tempest** is cast only as the dogfight's fighter.
  Refitting her streamed plan for a tractor role is a follow-up.
- **Strake as tow tower.** Her capital stern beam stalls a metre short of the standoff against the Drone's
  friction (13.0 m on a 12.0 m reel).
- **Strake as runner.** Her Helm alone does not move her off a pad's friction.
- **Corvette as towed.** At about 220 t against the Drone's 167 t, the standard stern emitter heats past its
  rating reeling it in.
- **Capture's captured role** is the Corvette only. The script is tuned to its engine and friction against a capital
  beam's force cap.
- **Halcyon.** She has one Conn seat, so she is cast in no crewed role; she is offered as a shielded target.
- **Torpedo boat and gunship corvette.** They have no Helm and no survey array.
- **Every other scenario** casts nothing: ambush, damage-control, shield-stress, sandbox, fleet, scaleprobe, solo
  and hangar.

## Consequences

- A cast that a scenario's hulls were not designed for is a test of the systems, not of the script. The tow and the
  capture finish with every option they offer. Most non-default dogfights end UNDECIDED, with the reason named.
  That is what the tool is for: reproducing what happens.
- Adding a castable hull to a role means adding it to `CastHull` (its build and facts), giving the scenario
  whatever refit the role needs, and adding a cast test that completes.
