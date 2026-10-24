# ADR-0074: The scenario ship picker — the player chooses the ship they command, the server starts it

- **Status:** **Accepted**
- **Decision date:** 2026-09-28
- **Owning issue:** #280 (USS Cosco program: choose your ship before a sim starts)
- **Amended by:** [ADR-0136](0136-scenario-casts.md) — `tow`, `capture` and `dogfight` cast their ships in roles
  instead: a bare command opens the cast picker, and `cast <role>=<ship> ...` names them. `sandbox` and `fleet` keep
  this picker.
- **Verification:**
  - `ScenarioPickerSessionTest` (6): expiry, cancel, refusal without permission, an index out of
    range, and a start with the chosen ship.
  - `ScenarioShipChoiceTest` (4): a named ship is checked against the scenario's list, an unnamed
    start gets the default, and the start line names the ship.
  - `SandboxScenarioIntegrationTest`, `FleetScenarioIntegrationTest` and `ScenarioFrameworkTest`.
  - `ClientAssetCompletenessTest`, and both architecture gates.
  - **Live, 2026-09-28** — `verification/cosco-program-tour/capture.sh`. In a real development
    client, the bare `/voidcraftdev scenario sandbox` opened the picker with the Endeavour
    selected, and Launch started the sandbox with "Your ship: Endeavour".

## Context

The owner asked for a picker: "when I start a sim, before the sim starts, a GUI should come up
asking me what ship I want". The USS Cosco becomes the default command ship when her generator
lands, and the Endeavour stays as a choice. "Your ship" means the crewless ship the sim builds for
the player, not account ownership.

Scenarios are started by a typed command (`/voidcraftdev scenario sandbox`) and by scripts that
type it. A picker must not break those scripts, and it must not let a client decide anything the
typed command's permission check guards.

## Decision

**D1. Scenarios declare their ships.**
- `ScenarioDefinition.ships()` lists the `ShipOption`s a scenario can build: an id
  (`[a-z][a-z0-9_]*`), a name and a one-line description. The default comes first.
- `sandbox` offers the USS Cosco (the default), the USS Tempest (Issue #337,
  [ADR-0110](0110-capital-hull-profiles-and-the-uss-tempest.md)) and the Endeavour, in that order. `fleet`
  offers the Endeavour (its default), the Cosco and the Tempest. Every other scenario offers none. (When
  this was written both offered `CommandShips.ENDEAVOUR` alone.)
- `ScenarioStartRequest` carries an optional ship. `ScenarioManager` refuses an id the scenario does
  not offer, gives an unnamed start the default, and names the ship in its start line ("Your ship:
  <name> - <description>").

**D2. A player's bare command opens the picker; a named ship skips it.**
- `/voidcraftdev scenario <name>` from a player, for a scenario that offers ships, opens
  `ScenarioPickerMenu` instead of starting.
- `/voidcraftdev scenario <name> ship <id> [count | x y z [count]]` starts at once. Scripts and
  harnesses name the ship.
- The server console always gets the default.

**D3. The server holds the question; the client picks an index.**
- The menu keeps a `ScenarioPickerSession`: the scenario, its size, where the player stood and
  faced, the dimension, the ships offered, and the tick it opened.
- The client sends only a vanilla button id, an index into the offered ships or Cancel (100). No
  new packet exists.
- At the press the server checks again: developer commands are on, the player has permission
  level 4, the index is in range, and the request is younger than 1,200 ticks (a minute).
- It then starts through the same `DevCommandGateway.scenarioStart` call the typed command makes.
- At most 16 ships are offered, because a button id is a signed byte.

**D4. The architecture boundaries hold.** `adapter-fabric-client` may not see `application`, so
the menu's opening data carries its own `ScenarioPickerMenu.Option` record rather than the
gateway's `ScenarioShipOption`. The screen (`ScenarioPickerScreen`) shows one card per ship
(name, description), with the default selected, plus Launch and Cancel.

## Consequences

- A player chooses their ship before anything is built. Scripts that name one run exactly as
  before, and the harnesses and live scripts now pass `ship endeavour`.
- Adding a ship to the picker means adding a `ShipOption` to the scenarios that can build her.
  The Cosco's arrival makes her the first option, and so the default.
- **Stated limits:**
  - One pending picker per player. Opening another replaces it.
  - The picker offers only ships a scenario can build. It is not a shipyard or a saved-ship
    browser.
