# Quick Combat Scenarios

Start a server with `-Dvoidcraft.devCommands=true`, stand somewhere with open sky, and type one
command. The scenario surveys an empty arena beside you, builds the ships, seats scripted crews at
their consoles, puts you in spectator mode where you can see the fight, and runs the engagement to
an outcome it reads from committed server state. Nothing else needs typing, pasting or scripting.

```
/voidcraftdev scenario list             what is on offer
/voidcraftdev scenario dogfight         the flagship: two ships, one fight, one disabled
/voidcraftdev scenario ambush           three ships: two raiders ambush a patrol ship
/voidcraftdev scenario damage-control   a hull cascade, the repair, and the comeback
/voidcraftdev scenario status           name, elapsed time, phase, the step it is waiting on, crews, cost
/voidcraftdev scenario stop             ends it and removes everything it built
/voidcraftdev scenario <name> <x> <y> <z>   from the server console: stage it beside a position
```

The suite needs permission level 4 (`/op`). One scenario runs at a time. A finished or failed
scenario leaves its battlefield standing so you can look at it with the rest of `/voidcraftdev` —
`inspect shield`, `inspect power`, `inspect component <ship> <type>` all work on its ships, whose
ids `status` prints. `stop` removes the ships, the ice pads and the force-loads, closes the crews'
seats, revokes the damage claims it granted, and puts you back where you were, in the game mode you
were in. You can start again straight away; no restart is needed.

Everything a ship does in these scenarios is decided by the production systems: the scenario
decides only *when* a crew member presses a button. Sensors find the contact, the lock registry
locks it, the weapon and launcher handlers fire, the shield bank absorbs or collapses, the damage
engine commits what breaks, the power graph starves what lost its feed, and `RepairSystem` rebuilds
it. The outcome is read from those systems, never from a health number. What is substituted, and
why, is listed at the end of this page and in
[ADR-0058](decisions/0058-one-command-combat-scenarios.md).

These are **scripted demonstrations, not enemy AI**. The raiders do not decide anything: a script
tells their gunner when to press Fire. Enemy decision-making is Issues #46 and #47; nothing here
pre-empts them, and nothing here is a parallel ship simulation for them to reuse.

## Dogfight

`/voidcraftdev scenario dogfight` — about seventy seconds from the command to the outcome.

1. **Setup.** The *Resolute* — Issue #31's six-deck cascade hull, fitted with a weapon pod, main
   engines and a bridge — is assembled on a packed-ice pad beside you. Discovery authors its 137
   components from the placed blocks. Its crew take the Helm, Tactical, Engineering and Damage
   Control consoles, and the engineer caps every warp core at 450 W through the Engineering station
   (#241).
2. **Helm.** The pilot presses Forward and then All Stop; the ship slides a dozen metres on the ice
   under its own thrusters, and the scenario waits until it is at rest.
3. **The raider.** A raider — a twelve-layer armoured wall with two warp cores, a spinal mount, a
   torpedo launcher and a survey array — is assembled 190 m off the Resolute's port beam, with its
   spinal mount on the line to her Deck 6. Its gunner and engineer take their consoles.
4. **Sensors and lock.** The Resolute's array finds the raider (BASIC), deepens the contact to
   DEEP, her gunner presses Next Target and the lock settles.
5. **First volley.** Spinal mount, then a torpedo. The raider's starboard shield collapses and
   armour, conduit and plating are destroyed.
6. **Return fire.** The raider finds, designates and locks the Resolute and returns fire with beam
   and torpedo until one of its hits costs the Resolute a real subsystem: conduits destroyed, the
   aft power run cut off, thrusters `POWER_STARVED`, `PROPULSION_OFFLINE` on her alert strip.
7. **Damage control.** Her damage controller works the repair orders the damage commit raised —
   conduits and components first — through `RepairSystem`. Discovery re-authors what was rebuilt,
   the power graph rejoins and the thrusters are fed again.
8. **The finish.** The Resolute fires volleys until the raider's plant is gone.
9. **Outcome.** `Raider DISABLED`, once all three hold: its weapons and array are served 0 W, its
   contact on the Resolute has aged out, and its gunner's Launch press is refused at the console
   for want of a designation. Loss of power alone is not enough (#239).

## Ambush

`/voidcraftdev scenario ambush` — three ships.

The *Warden* (the same fitted hull) is on patrol. *Raider A* stands 190 m off her port beam with
its spinal mount on her Deck 6; *Raider B* stands 190 m out, 28 degrees round toward her bow, where
its guided rounds have to turn in. Her array plots both contacts. Both raiders lock her and open
fire together — two torpedoes and a beam in the air at once, from two bearings. She answers Raider
A with beam and torpedo, repairs whatever the ambush cut, then her gunner presses Next Target until
the designation moves to Raider B (**TARGET CHANGE**), locks it, and fires salvo after salvo while
both raiders keep launching as long as they have power. The outcome is `Raider B DISABLED`, read
the same way as the dogfight's.

What it proves beyond the dogfight: two contacts in one seat's knowledge, a designation cycled
between them with the console's own Next Target, two attackers' hits committed against one hull on
different shield regions, and several rounds in flight at once.

## Damage Control

`/voidcraftdev scenario damage-control` — the internal cascade and the comeback.

The Resolute is at stations when a raider opens fire from her port beam. Its spinal mount collapses
her port shield and walks through the Deck 6 armour toward the one conduit that feeds Deck 6 port
(Issue #31's cascade, designed into this hull), and its torpedo follows. Deck 6 decompresses, the
aft power run splits off with no generation, and the port thrusters and life support are starved;
her alert strip says `HULL_BREACH`, `DECOMPRESSION`, `PROPULSION_OFFLINE`. Her damage controller
works the conduit, component and hull-seal orders through `RepairSystem`, the power graph rejoins,
the pilot presses Forward to prove the repaired thrusters actually take throttle, and her gunner
locks the raider and returns fire. The outcome is `Resolute RECOVERED`, which requires no actuator
starved and the return fire's hull damage on the raider.

## What you see

You are switched to spectator mode and moved to a vantage point. The camera cuts to whichever ship
is about to act or be hit, and back to a wide shot for exchanges. Every cut keeps every ship within
120 m of you, because the client only receives ships within Valkyrien Skies' default 128 m load
distance and a beam is drawn from its mount on a ship the client must have. Progress arrives as
chat lines tagged with the scenario, one per event that matters — a shield collapsing, a conduit
destroyed, an alert raised or cleared, a repair finished — never one per tick.

## If it will not start

The command refuses, with the reason, rather than build anywhere unsafe:

- **no safe arena near you** — it tries in front of you, to your left, to your right and behind
  you, each about 24 m away, and refuses each one that touches Valkyrien Skies shipyard space,
  would reach the build limit, or has an entity standing in it. The arena is built on top of the
  highest surface in its footprint, so it never replaces anything you built, but it needs roughly
  230 × 115 blocks (330 × 170 for the ambush) of open sky. Move somewhere flatter or higher.
- **another scenario holds the battlefield** — `stop` it first.
- **from the console** — the console has no position; give one: `scenario dogfight 0 -60 0`.

If a step waits too long, the run fails with that step's own diagnosis (for example the array's
served watts, or the lock's state and cause) and leaves the battlefield standing for inspection.

## What is real, and what is substituted

| Real — the production path | Substituted — dev-only, and why |
|---|---|
| Every button press: `StationGateway` sessions, control leases, `CommandEnvelope`s, the station bus drain, the shipped handlers | Crew are sessions opened with `StationAccessMode.SERVER`, which waives only the proximity check a body-less seat cannot answer. They are **not NPCs** |
| Helm maneuvers through `HelmManeuvers`, `FlightController`, `ControlAllocator`, P10 thrust on the Valkyrien Skies body | — |
| Contacts, deepening and aging from the sensor sweep and knowledge ledger; locks from the lock registry; designations from Next Target | — |
| Beams, torpedoes, magazines, arming, guidance, shield absorption and collapse, damage commit, conduit and component loss, power topology, decompression, alerts | — |
| Repairs through `RepairSystem`: its work orders, hazard gate, durations, revision-fenced commit and material consume/refund | The damage controller has no body, so `ScenarioCrewRoster` admits scenario crew without the tool-in-hand, reach and permission checks, only for the ship they crew, and supplies their material from a locker instead of an inventory |
| Discovery authors every component from placed blocks | Hull blocks are committed with `ShipBlockPort.commit` (the path `fixture cascade` uses), not placed by a player |
| The damage protection policy judges every hit | Scenario ships are claimed in memory (`ScopedDamageClaims`) for the run instead of in the operator's `damage-claims.txt`, which a scenario must not rewrite; the file still speaks first and a scoped claim never covers a ship the file names |
| The warp cores' own thermal model | The engineer caps each core at 450 W through the Engineering station, because a placed core cannot shed its declared 1024 W (#241) |
| — | Ships are created with the Valkyrien Skies assembler item on a stone plate and deleted with `vs delete` by slug, because 2.4.11 publishes no creation or deletion API. Ships are placed once when they are created and never moved by the scenario afterwards |
| — | You are moved in spectator mode; nothing about you is used by the fight |
