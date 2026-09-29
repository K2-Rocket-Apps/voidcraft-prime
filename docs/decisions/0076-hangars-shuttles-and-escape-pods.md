# ADR-0076: Hangars, shuttles and escape pods — a docked shell, a ship built at launch, and a bay the server re-checks

- **Status:** **Accepted** (live verification pending; see "What was not verified")
- **Decision date:** 2026-09-28
- **Owning issue:** #282 (USS Cosco program: shuttles and escape craft). The owner's brief: the
  Cosco's hangars carry shuttles and escape pods, and "shuttles do all".
- **Player guide:** [`docs/hangars-and-shuttles.md`](../hangars-and-shuttles.md)
- **Verification:**
  - `HangarServiceTest` (10 cases): `scenario hangar` built in-process over the fake adapter with every
    production system composed (`ScenarioHarness`), and both bays launched from, recovered into,
    refused and cleaned up through the real `HangarService`. `SERVER_LIMIT` is reached on a service
    built to allow one craft out.
  - [`verification/hangar-tour/`](../../verification/hangar-tour/README.md): the real-client live
    check of the whole procedure. **Live, 2026-09-28: PASS, all 40 checks.** It launched and boarded
    the shuttle, flew her back into the bay by autopilot to within 0.96 m, walked out through her
    hatch, recovered and relaunched her, refused NOT_IN_BAY and DOOR_CLOSED, launched the pod, and
    cleaned up.
  - `HangarPanelLayoutTest` (6 cases): the console's panel with no game running.
  - `ClientAssetCompletenessTest`, which now reads `HangarIds`/`HangarRegistrations`.
  - `checkFormat`, `checkArchitectureSources`, `checkArchitectureBytecode`, every `./gradlew build`.
  - A seeded-defect check: disabling the relative-speed refusal, or stowing only three shell blocks,
    fails `HangarServiceTest`.

## Context

Valkyrien Skies 2.4.11 cannot carry one ship inside another. A ship's blocks live in its own
shipyard, and there is no parenting, no attachment and no nested physics: a shuttle parked in a
carrier's bay as a ship of its own is two rigid bodies overlapping, and the first time the carrier
moves they collide. VS also publishes no ship-creation or deletion API (ADR-0024, ADR-0058 D5): the
scenario framework creates ships with the assembler item on a stone plate and deletes them with
`vs delete` by engine id.

So a craft cannot live in its bay as a ship. It can live there as blocks.

## Decision

**D1. A docked craft is a shell, not a ship.** While docked, a craft is an inert shell of blocks in
its carrier's bay: its hull's silhouette with every block that authors a component replaced by hull
plating (`HangarCraft.shell`). Plating, windows, lights and the pod's beacon stay as they are; a
console, thruster, reactor, conduit, door or life-support unit becomes plating. The shell is derived
from the hull, never drawn separately, so the two cannot drift. Nothing in it is a system: it cannot
draw power, bind a console, push the carrier or be flown. It is part of the carrier, so the carrier
moves it, and damage to it is damage to the carrier.

**D2. A launch stows the shell and builds a fresh ship outside the bay mouth.** `HangarService`:
1. removes the shell's blocks from the carrier, only where the shell's own block still stands;
2. assembles a plate with the stage's `spawnPlate` about **10 m** outside the mouth, level with the
   bay floor and centred on the mouth. A new VS ship is square to the world, so the craft is turned
   with its bow along the horizontal world direction nearest the mouth's outward direction through
   the carrier's live frame;
3. commits the full craft through `ScenarioBuild.ship` — the build every scenario ship takes — and,
   for a craft smaller than the plate, takes the plate's unused cells off (`HangarCraft.trimsPlate`);
4. waits for discovery to author what the craft promises (`HangarCraft.fitted`), and for every life
   support unit, gravity generator and engine aboard to sit on a published network that generated
   this tick, placed the way the allocator places an attached load (own cell or face neighbour).

Every launch is a fresh build, so **damage a craft took while out is not carried to the next launch**.

**D3. A recovery deletes the ship and commits the shell back.** The craft is deleted through the
stage's own `deleteShip` by the engine ticket its plate became (`ScenarioShip.ticket`) — the same
deletion a scenario stop releases a ship through — and then its run's resources (the ticket's hold,
its shipyard force-load) are released. Once Voidcraft has retired the ship, the shell is committed
back, only into cells that are empty.

**D4. The server decides every action, twice.** A console press arrives with a client packet,
outside the tick; the work runs in the tick. So every request is checked when it arrives, and a
launch or recovery checks its preconditions again in its first step. Nothing a client sends names a
bay, a craft or a place: the console's own cell resolves the ship (`shipOwningPlacedBlock`), and a
button is an index into the actions the server listed.

| Check | Refusal (`HangarFault`) |
|---|---|
| `-Dvoidcraft.devCommands=true` | `DEV_TOOLS_DISABLED` |
| The player has permission level 4 | `NOT_PERMITTED` |
| The block is an in-service hangar console of an active ship | `NOT_A_CONSOLE` |
| The player is within 4.5 m of it, by the ship's proximity verdict | `OUT_OF_REACH` |
| A bay of that ship is registered within 12 cells of it | `NO_BAY` |
| The action is one the bay's craft kind offers | `NOT_OFFERED` |
| The carrier is `ACTIVE` | `CARRIER_UNAVAILABLE` |
| The bay is not launching or recovering | `BAY_BUSY` |
| Launch: the bay is `DOCKED` | `NOT_DOCKED` |
| Launch: fewer than 8 craft are out, launching or recovering on the server | `SERVER_LIMIT` |
| Launch: the carrier moves under 1 m/s | `CARRIER_MOVING` |
| Launch: every leaf of the bay's exterior door is open (a leaf blown out is a hole, so open) | `DOOR_CLOSED` |
| Launch: the site's chunks are loaded | `SITE_NOT_LOADED` |
| Launch: the heightmap under the site is below the plate, nobody stands in it, and no ship but the carrier reaches into it | `SITE_OBSTRUCTED` |
| Recover: the bay is `OUT` | `NOT_OUT` |
| Recover: the craft is `ACTIVE` and both ships' motion can be read | `CRAFT_UNAVAILABLE` |
| Recover: every corner of the craft's hull, carried through her frame into the carrier's, lies inside the bay volume (1 m tolerance) | `NOT_IN_BAY` |
| Recover: the craft moves under 0.5 m/s relative to the carrier's hull where she is (`v + ω × r`) | `CRAFT_MOVING` |
| Recover: nobody holds an unexpired lease on her Helm | `HELM_HELD` |
| Recover: nobody stands inside her hull's or the shell's world bounds | `OCCUPIED` |
| Recover: every shell cell in the carrier is empty or already shell | `BAY_OBSTRUCTED` |

A refusal changes nothing. Each has its own message, with the numbers behind it.

**D5. The work is scenario steps, with watchdogs.** A launch or recovery is a short `ScenarioRun` of
`ScenarioStep`s (stow the shell, assemble, fit, trim, discovered, powered, board, report; or check,
delete, retired, commit the shell, report), advanced once a tick by `HangarService.tick` in P3 after
the scenario manager, at most 16 steps a tick. Each waiting step has its own timeout and diagnosis.
`ScenarioDefinition.keepsBattlefield` lets these runs end without announcing a battlefield. A failed
launch deletes whatever it created and puts the shell back; a recovery that fails before deleting
leaves the craft out; one that fails after deleting leaves the bay docked. Hangar runs are numbered
from 1,000,000 so their plan ids and seats never meet a scenario's.

**D6. Launch & Board moves the one player who asked, when the craft is ready.** Like a turbolift
ride (ADR-0075), it is player-initiated: the stage's `boardPlayer` puts that player's feet on the
shuttle's cockpit cell through her live frame, facing her bow, once she is built and powered — and
only if they are still within 16 m of the console they pressed it at. A player who wandered off is
told to board through the hatch instead.

The shuttle's rear hatch is a one-cell airlock. A pressure door has no handle, so the service keeps
it the way the sandbox keeps the Endeavour's lock: for up to four crew who used that bay's console,
every 5 ticks, it reads where each stands and presses `airlock.request_cycle` as they walk up to it
from inside or outside. The pump, the interlock and the doors are the production airlock's.

**D7. `HangarSite` is the whole contract a carrier offers.** A bay is a name, a craft
(`HangarCraft.SHUTTLE`/`ESCAPE_POD`), the bay's volume, a mouth cell, the mouth's outward direction,
the exterior door's leaf cells (empty for an open bay), and the dock cell the craft's origin sits at.
The site validates itself: the docked shell fits inside the volume, and no door leaf is inside it.
`placeShell` adds the shell to a carrier blueprint, so a carrier is built docked; `at(origin)` moves a
site to the ship-local cells its hull was committed at; `HangarService.register(scope, carrier, site)`
registers it. A console needs no binding: it serves the registered bay of its own ship nearest it,
within 12 cells. A Cosco generator lane places bays and consoles in her hull the same way.

**D8. An escape pod is the same path with one action.** A pod bay offers `LAUNCH_POD` only. The pod is
a capsule with a light reactor core, a light life-support unit and a beacon, and nothing else: no
engines, no Helm, no hatch. It drifts, and in a dimension with gravity it falls onto whatever is below.
A pod is not recovered: it cannot fly back into its bay, and `RECOVER` is not offered.

**D9. Cleanup.** Bays belong to the scenario scope that registered them. A scenario stop releases
them before its carrier (`unregisterScope`): an in-progress launch or recovery is cancelled and its
resources released, and every craft out is deleted. A server stop does the same for every bay
(`HangarService.shutdown`). Every 20 ticks the service checks what is out: a carrier that is gone
takes its bays with it, and a craft that is gone (an operator's `vs delete`, or retirement) leaves its
bay docked with a fresh shell, so it can launch again.

**D10. Developer tooling only, and honest about it.** The service is composed only behind
`-Dvoidcraft.devCommands=true`, like the scenario manager, and every request also re-checks that flag
and the player's permission. Ship creation is the assembler-item substitute (ADR-0058 D5). The live
permission check is `ServerPlayer.hasPermissions(4)`, supplied by the composition root.
`/voidcraftdev hangar status|launch|board|recover|pod <bay>` drives the same checks from the command
line, the command's own permission standing in for a console's reach.

**D11. Valkyrien Skies stays behind the Ship API.** The service reads ships through `ShipDirectory`,
`ShipStatePort`, `ShipBlockPort`, `ShipLocatorPort` and `ShipProximityPort`, and creates and deletes
them through `ScenarioStage`. Its Fabric side names no domain type: the console reaches the
application-level `HangarControl`, which the composition root's service implements. No VS type
appears outside the adapters.

## Consequences

- `/voidcraftdev scenario hangar` builds the *Tender* (`TenderHull`): a shuttle bay open astern and a
  pod bay behind a two-leaf pressure-door hatch, a hangar console in each, a Damage Control console
  and a light reactor for the hatch. Both bays are unpressurised on purpose, so the hatch opens with
  no pressure interlock. She has no engines: she proves the bays, not flight.
- **Stated limits:**
  - The shuttle bay has no door. A door across a mouth a shuttle flies through is dozens of one-cell
    leaves, each its own Damage Control press; a hangar door block is follow-up work. The door
    precondition is exercised by the pod bay's hatch.
  - A shuttle launched from a flying carrier falls until her hover is armed; any Helm key arms it, and
    Launch & Board is what puts a pilot there. The scenario's carrier stands on her pad, so her craft
    land on ice.
  - A yawed carrier launches with the craft's bow on the nearest world axis, not exactly along the
    mouth.
  - The occupancy checks use world-axis bounds, so a player beside a rotated hull can be counted as
    in the way. That includes the player pressing RECOVER, if they stand that close.
  - A stop deletes a craft wherever it is. Anybody aboard is left standing where it was; a scenario's
    player is in Creative.
  - The hatch keeper serves the crew who used that bay's console, not every player.
  - The docked shell's cabin is a sealed room inside the carrier. It gets a nominal fill, like any new
    room.
  - The hangar console draws no power, for the turbolift's reason (ADR-0075 D4).

## Independent review

None yet. This record was written with the change, and the change has had no review by a separate
agent context. The seeded-defect check above was run by the author.

## What was not verified

- The live run is a single-player client, not a dedicated server with a separate client. The
  hangar's paths run on the integrated server's thread exactly as on a dedicated one, but no
  dedicated-server run has launched a shuttle.
- The shuttle's hover and flight have not been measured. Eight light lift engines give 8 MN, but no
  in-process flight test weighs her.
- Her lift estimate uses a hull of about 200 blocks. Valkyrien Skies weighed the Endeavour at
  1,055 kg a block, so the lift engines should carry her at about four times her weight.
- Eight craft out has not been reached. Two bays cannot reach it, so `HangarServiceTest` reaches
  `SERVER_LIMIT` on a service built to allow one craft out, through a package-private constructor.
