# Hangars, shuttles and escape pods

A carrier's hangar bay holds one craft: a **shuttle** you can launch, board, fly and bring back, or an
**escape pod** you can launch once. You work a bay from the **Hangar Console** (`voidcraft:hangar_console`)
beside it. Design and authority rules are in
[ADR-0076](decisions/0076-hangars-shuttles-and-escape-pods.md).

Hangars are developer tooling for now. They run only on a server started with
`-Dvoidcraft.devCommands=true`, for players with permission level 4. Elsewhere a hangar console says
"Hangar control is offline".

## Trying it: `scenario hangar`

```
/voidcraftdev scenario hangar     build the Tender beside you
/voidcraftdev hangar status       every bay, its state and what it offers
/voidcraftdev scenario stop       delete the Tender and every craft she has out
```

The scenario surveys an empty arena beside you, lays packed-ice pads, and builds the *Tender*, a
small carrier with no engines. Her **shuttle bay** is open astern, with a shuttle docked in it and a
Hangar Console against its forward wall. Her **pod bay** is through a doorway to starboard, with an
escape pod docked facing its launch hatch, and a second Hangar Console and a Damage Control console
against its forward wall. The ship computer's core ([ADR-0136](decisions/0136-lumen-ship-computer.md),
[`lumen.md`](lumen.md)) is set into the pod bay's deck between the hatch and the pod, on the pod bay reactor's
conduit; she has no bridge, so no Computer Station, and the crew at her consoles talk to the computer from them.
Ice aprons run astern and to starboard, where launched craft come down. You
are switched to Creative where you stand, and nothing is guarded: the bays are yours. Chat gives the
consoles' coordinates and the hatch's door ids.

## The console

Right-click a Hangar Console within reach (4.5 m). The panel shows:

- the bay's name, and its state, live: **DOCKED**, **LAUNCHING**, **OUT** or **RECOVERING**;
- the carrier's speed, the exterior door, where the craft is, and how many craft the server has out;
- a button for each action the bay offers. A shuttle bay offers **Launch**, **Launch & Board** and
  **Recover**. A pod bay offers **Launch Pod**.

A press only asks. The server checks everything again. Its answer appears above the hotbar, and the
launch or recovery reports in chat as it goes, tagged `[HANGAR]`.

## Launching

**Launch** takes the docked shell out of the bay and builds the craft about **10 m outside the bay
mouth**, bow out, level with the bay floor. The *Tender* stands on her pad, so the craft lands on the
ice apron. It takes a few seconds: the ship is assembled, fitted, discovered and powered, and chat
says when she is out.

A launch needs:
- the carrier moving under **1 m/s**;
- the bay's exterior door open, if it has one. The shuttle bay has no door. The pod bay's hatch is
  closed when the *Tender* is built; open both leaves with
  `/voidcraftdev door <carrier> <door> open`, using the ids chat gives;
- a clear launch site: nothing built or standing where the craft goes, and no other ship there;
- the craft **docked**. A bay holds one craft, so a second launch is refused while she is out;
- fewer than 8 craft out on the server.

**Launch & Board** launches, then moves you to the shuttle's cockpit behind her Helm once she is
ready, facing her bow. You must still be near the console, within 16 m. If you wandered off, chat says
so and you board through her hatch instead.

## The shuttle

A light-class craft, seven wide and nine long:
- **Helm** at the bow. Any Helm key arms hover, so her eight lift engines hold her up.
- Thrusters on every axis: two main engines astern, reverse thrusters at the bow corners, side
  thrusters fore and aft, and two down-thrusters in the roof.
- A light reactor core and storage in the belly, and the ship computer's core beside them (ADR-0136): one belly
  cell for one, on the spine and the midships conduit, so her shell in the bay is the same. She carries no
  Computer Station: her one console is the Helm, and her pilot talks to the computer from it.
- A light life-support unit, and an artificial gravity generator.
- A one-cell **rear airlock**. Walk up to the inner hatch from the cabin, or to the outer hatch from
  outside, and it cycles for you: "[HANGAR] Shuttle hatch: cycling to the exterior for you". It does
  this for the players who used that bay's console.

She is fitted fresh at every launch. Damage she takes while out is not carried to her next launch.

## Recovering

Fly her back into the bay, bring her to rest, leave her Helm and walk out through her hatch. Then
press **Recover** at the bay's console. The shuttle ship is deleted and her shell is put back in the
bay: **DOCKED** again, ready to launch.

A recovery needs:
- her whole hull inside the bay, within 1 m;
- her moving under **0.5 m/s** relative to the carrier;
- nobody at her Helm;
- nobody aboard her, or standing where her shell goes;
- nothing built where her shell goes.

### Docking her on the bay's beam

Or let the carrier bring her in. The Tender's shuttle bay has a capital tractor emitter
(`voidcraft:tractor_emitter_capital`) on its deck against the forward wall, looking aft down the bay and
out of its mouth, fed by a capital reactor core in the deck beneath it, and a Tactical console beside
it. With the shuttle out and nobody at her Helm, press **Dock** on that console's Tractor page (or `/voidcraftdev tractor <carrier> <emitter> dock`). The beam
latches her, lifts her over the bay's lip, leads her in at 1 m/s, turns her to the bay, and holds her
at her dock cell; the page then reads `DOCKED` (within 0.5 m, 3° and 0.2 m/s), and **Recover** stows
her while the beam still holds her. The beam lets go `TARGET_GONE` as her ship is deleted.

A dock point is the bay itself: the beam leads its own bay's craft to the bay's dock cell, so it is
refused `NO_DOCK_POINT` on a ship with no bay and `DOCK_UNFIT` for any hull that is not the craft of one
of the carrier's bays, or whose bay is busy. The tractor side is
[ADR-0081](decisions/0081-tractor-classes-tow-and-dock.md) D3 and
[`tractor-beams.md`](tractor-beams.md).

## Escape pods

**Launch Pod** builds the pod about 10 m outside its hatch. It is a small capsule with a light
reactor core, life support and a beacon on its roof. It has no engines, no Helm and no hatch, and no ship
computer: nobody crews it, so it carries neither a core nor a Computer Station. It
drifts, and where there is gravity it falls to whatever is below. A pod is not recovered: its bay
stays **OUT** until the scenario is stopped.

## When a press is refused

| Message | What to do |
|---|---|
| Hangars run only with developer commands switched on | Start the server with `-Dvoidcraft.devCommands=true`. |
| You may not use developer hangars (permission level 4) | `/op` the player. |
| This hangar console is out of service | The console is damaged, or not discovered yet: wait a moment, or replace it. |
| Stand at the hangar console to use it | Come within 4.5 m. |
| No hangar bay is registered near this console | Hangars are registered by the scenario that built the carrier; a console serves the bay nearest it, within 12 blocks. |
| The carrier is moving too fast to launch | Stop her: under 1 m/s. |
| The bay's exterior door is closed | Open every leaf of the door. |
| Something is in the way outside the bay | Clear the launch site: the message says what and where. |
| The launch site is not loaded | Come closer, so the chunks load. |
| The bay's craft is not docked / not out | One craft per bay: recover her, or launch her first. |
| The bay is busy | A launch or recovery is running; the panel's state follows it. |
| The craft is not inside the bay | Fly her fully in; the message says how far outside she reaches. |
| The craft is moving too fast to recover | Bring her to rest relative to the carrier. |
| Someone holds the craft's Helm | Leave her Helm, or ask whoever is at it to. |
| Someone is aboard or standing where the shell goes | Everybody out of her and off her shell's footprint. |
| Something stands where the shell goes | Break whatever was built in the bay where she docks. |

## For hull builders

A carrier offers a bay with a `HangarSite`: a name, the craft (`HangarCraft.SHUTTLE` or
`HangarCraft.ESCAPE_POD`), the bay's volume, a cell on the mouth and which way it opens, the exterior
door's leaf cells (none for an open bay), and the dock cell where the craft's origin sits.
`placeShell` puts the docked shell into the carrier's blueprint. `at(origin)` moves the site to the
ship-local cells the hull was committed at. `HangarService.register` registers it under a scenario
scope, and the scope's stop releases it. Put a Hangar Console within 12 blocks of the bay; it needs
no other wiring. `TenderHull` is the worked example.

## Live check

`verification/hangar-tour/capture.sh` runs this whole procedure in a real development client, as a
player would. It boards the shuttle with Launch & Board, flies her back in with `/helm goto`, walks
out through her hatch and recovers her. It then launches her again, is refused a recovery while she
is outside, and launches the pod once its hatch is open. Its README lists what it asserts. It has not
been run yet.

## Limits

- The shuttle bay has no door: a hangar door block is follow-up work.
- A shuttle launched from a flying carrier falls until her hover is armed. **Launch & Board** puts you
  at her Helm, where any key arms it.
- A carrier turned off the world axes launches her craft with its bow on the nearest world axis.
- Stopping the scenario deletes every craft wherever it is. Anybody aboard is left standing there, in
  Creative.
- Ships are created with the Valkyrien Skies assembler item and deleted with `vs delete`, because
  2.4.11 has no API for either (ADR-0058).
