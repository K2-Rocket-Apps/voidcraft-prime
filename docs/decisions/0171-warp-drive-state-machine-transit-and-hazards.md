# ADR-0171: The warp drive: state machine, subspace transit, abort, arrival and hazards

- Status: Accepted for Issue #43.
- Date: 2026-11-22.
- Owning issue: [#43](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/43).
- Plan: [`docs/superpowers/plans/2026-11-21-issue-43-warp-plan.md`](../superpowers/plans/2026-11-21-issue-43-warp-plan.md),
  approved by the owner on 2026-11-21 with these choices: transit is a subspace corridor; a player who falls out of the
  bubble is left in deep space at the lane point, with an alert; the Endeavours, the Bastion and the Strake carry warp
  coils (the Tempest, the Cosco and the Halcyon do not); planets and stars are targeted by look-to-pick and a richer
  star map.
- Builds on [ADR-0169](0169-navigation-destinations-routes-and-helm-map.md) (#42's routes and lanes, which say *where*;
  this record decides *how* a warp leg is flown) and [ADR-0163](0163-planet-orbit-and-surface-transitions.md)'s fenced
  native move. Keeps the Ship API boundary (ADR-0002 D1): no Valkyrien Skies type outside the two VS adapters.

## Context

Issue #42 plans routes whose interstellar legs say `warp=REQUIRED` and stops there. A lane between two systems is
millions of metres long in `voidcraft:space`; nothing can fly it, the server cannot load it, and the far system's
sector must not be streamed in a straight line. The drive must be server-authoritative, power-limited, refusable by
name at every step, survive a crash at any point without duplicating or losing a hull or a crew member, and be the
same command for a human crew, the ship computer and automation.

## Decision

### D1. A warp is two fenced native moves through a subspace corridor

A warp never streams the space between systems. On ENGAGE, after a spin-up, the hull is moved by one fenced
same-dimension native move (the planet transfer's own `beginFencedMove`, namespace `WARP_MOVE`) into a **corridor
slot**: one of 1,600 slots, 20 km apart, in an otherwise empty sector at (5,600,000, 128, 5,600,000), held still
(`setStatic`) for the transit. When the transit ends, a second move places her at the **lane point** her run reached:
the destination short by the arrival standoff, or where she dropped out. Both moves are the engine's own teleport of a
whole ship; a spike measured 0.5 to 11 ms for the Endeavour, the Strake and the Bastion with every component intact
(`verification/issue-43-warp/phase0/`). Her riders (every player and saved entity inside her bubble at ENGAGE, at
most 32 players and 64 entities) are placed at their own ship-local points after each move.

### D2. Destinations are prepared before she is put there

A drive that starts charging tickets its corridor slot's chunks; departure tickets the arrival's. Each is the hull's
own bounding radius plus one chunk, and, for an arrival, the track she coasts down in her first 4 s at her drop-out
velocity, at most 256 chunks; tickets are given back 16 a tick. Every ticketed chunk holds a halo of partly built
chunks about twelve chunks round it, and a `voidcraft:space` chunk is 64 sections: a wider preparation, given back in
one tick, had the server save thousands of fresh chunks on its own thread at once (live, 2026-11-22: 7,740 chunks
loaded at a jump against a baseline of a few hundred), and the watchdog stopped it. A move waits until every ticketed chunk is built (`getChunkNow`, which never blocks;
`hasChunk` on the server thread waits for a scheduled chunk), however long that takes (Amendment 13), and says so every 200 ticks.
Seen live: riders whose movement packets reached unbuilt chunks of the 64-section `voidcraft:space` stalled the server
thread for seconds. A rider is judged out of the bubble only after 40 consecutive ticks outside it.

**On the client** (`VsClientDragGuard`): Valkyrien Skies' entity dragger carried a player placed aboard a warped hull
by the whole 5,600 km jump a second time when the placement reached the client before the hull's new transform. Once a
client tick, before entities are dragged, the local player forgets a ship more than 2 km from them or that moved more
than 2 km in one tick; neither happens in flight. `module-rules.txt` extends ADR-0163's two exact drag classes
(`EntityDraggingInformation`, `IEntityDraggingInformationProvider`) to `voidcraft-adapter-vs-client` for it.

### D3. A pure state machine decides

`WarpMachine` (domain, no Minecraft or engine type) takes the committed record, an intent or a tick, and the facts
the runtime gathers, and returns the next record and the effects to carry out. States: IDLE, VALIDATING, CHARGING,
READY, ENGAGING, TRANSIT, DROPPING_OUT, ARRIVING, COOLDOWN, RECOVERING, QUARANTINED. Every refusal is a named
`Warp.Refusal` with its words and its fix. The checks before ARM and ENGAGE are: a confirmed, current route whose next
leg is a warp leg and starts here; coils fitted, intact and cool; the reactor producing, not overheated, cooling;
power; navigation; ship condition and combat status; no blocker (an open hatch, a docked craft) and no match policy
hold; in space, out of a gravity well, slow enough; the destination available; Engineering's (or the Captain's)
confirmation; a full field. ALIGN is not a state: the bubble turns her onto the lane at the corridor move
(since Amendment 7, the field turns her while it charges).

### D4. Orders are station commands

`voidcraft:warp.helm` (NAVIGATION), `voidcraft:warp.engineering` (POWER) and `voidcraft:warp.command` (COMMAND), all
actions, carry an intent (ARM, CONFIRM, ENGAGE, ABORT, RESUME, RETURN). The station pipeline decides who may (identity,
role, lease, replay, lifecycle); the warp runtime decides what the drive may do. The Helm may confirm only when nobody
holds an open session at Engineering or the Captain's console. While in warp, FLIGHT, WEAPONS, TRACTOR and TRANSPORTER
commands are refused (`WRONG_CONTEXT`) and the autopilot is let go (`AutopilotRelease.WARP`). Players order through the
warp panel's keys or `/warp <intent>` from the console they sit at; Lumen and automation submit the same envelope from
a server seat.

### D5. Coils, power and heat

Warp coils (light, standard, capital: `WarpCoilRatings`) are ship components (`voidcraft:warp/coil`), discovered from
placed `voidcraft:warp_coil*` blocks. Charging reserves the coils' charge watts at NORMAL priority (P3) and credits only
what was served; transit draws sustain watts; falling below half the sustain for 3 s drops her out (`POWER_LOST`).
`WarpDriveModel` sets the field energy ((6 s + 3 s a light-year) at rated watts, times a mass factor) and the transit
time (`seconds_per_light_year` over the coils' speed factor). Heat rises with served watts and cools at the coils'
rate; past the limit she drops out (`COIL_OVERHEAT`); a cooldown follows every transit. The coil blocks' `glow` and
`charge` states are projected from the committed state, bounded writes a ship a tick.

### D6. Saved, journalled and recovered by observation

`<world>/voidcraft/warp/warp.dat` (`VCWP`, schema 1) holds every ship's record, journal and the warp clock (the server
tick resets on a boot; the warp clock does not). The journal is written and acknowledged before each move
(CORRIDOR_INTENT, IN_CORRIDOR, PLACE_INTENT). On load every ship in warp is RECOVERING until `WarpRecovery` has
observed where her hull is (at the target, in her slot, elsewhere or gone) and chosen one action (resume transit,
cancel the engage, place again, complete, settle where she is, or quarantine); it never blindly repeats a move. A
newer or unreadable file is kept and warp is held off for the run.

### D7. Hazards, data-driven and bounded

`data/voidcraft/warp/hazards.json` (schema 1, strict) with an operator overlay `<world>/voidcraft/warp-hazards.json`
(an entry of the same id replaces, `"enabled": false` removes) names hazards by lane: TURBULENCE (coil heat),
DRAG (the rest of the transit lasts longer, her place kept), INTERDICTION (a forced drop-out) and DISCLOSE (the lane is
raised to surveyed on her charts, revealing its hidden features). A transit's plan is a pure function of its request
id, lane and the hazards, at most 8; each fires once as her run crosses it, and the crossing is recorded in the same
record as the effect, so a crash replays it from what was saved. Each shipped lane carries one hazard.
`/voidcraftdev warp <ship> hazard <kind> [magnitude]` fires one now.

### D8. Two strict wire forms

`voidcraft:warp_state` carries one ship's `Warp.Progress` to her own crew only (state, refusal, drop cause, the two
system names, field, coil heat, lane run, ETA, the arming checklist, heading), at most 4 a second and on change; it
names no coordinate and no ship. `voidcraft:warp_event` (DEPART, ARRIVE, DROP_OUT) goes to everyone else within 16 km;
TURBULENCE goes to her crew only. `WarpCodec` is versioned, bounded and refuses trailing bytes. `NavMapView` (wire
version 2) gains the ships her crew's sensors hold, where their positions and IFF are disclosed.

### D9. Presentation follows the committed state

Everything the client draws or plays follows a received record or event; nothing predicts. The crew see the HUD strip,
the spin-up stretch, the tunnel in the sky pass (through every window, on the viewscreen's hull camera), a flash at
the jump and the drop-out, the turbulence shudder, the warp panel (Helm's NAV page, Engineering, the Captain's W), and
hear seven synthesised cues (`scripts/render-warp-sounds.py`). Observers see the bubble's flash, ring and streak.
Look-to-pick (the Sight key, Right Shift by default) brackets the body in view and opens the Helm's star map on it; the map shows her contacts, a selected
body's painted cube turning, and GO THERE. `-Dvoidcraft.warp.visuals=off` and `-Dvoidcraft.warp.tunnel=off` turn the
visuals off for a frame-time comparison; reduced motion, reduced flash and the colour-safe palette are honoured.

### D10. Operator switches and diagnostics

`config/voidcraft-warp.properties`: `enabled`, `seconds_per_light_year` (30), `arrival_standoff_metres` (120,000),
`arrival_speed` (120 m/s); `-Dvoidcraft.warp=off`. `/voidcraftdev warp status | <ship> inspect|arm|confirm|engage|abort|
resume|return|hazard` and `/voidcraftdev ship jump <ship> x y z`. Log lines: `WARP-COMMAND`, `WARP-ENGAGE`,
`WARP-MOVE`, `WARP-DEPART`, `WARP-ARRIVE`, `WARP-HAZARD`, `WARP-PLACE`, `WARP-OVERBOARD`, `WARP-PREPARE`; the client
logs `WARP-CLIENT` (and, with `-Dvoidcraft.bridgeDiagnostics=true`, each ship's transforms beside the player).

## Amendment 1 (2026-11-22): the independent review's findings

One independent review (a separate agent, read-only) of the merged change found seven defects in the runtime and
several smaller ones. Each fix below is in the follow-up pull request:

- **The bubble is who is aboard at each move.** The roster is taken again, from who stands inside her bubble and where,
  as each of the two moves is made, not once at ENGAGE: a rider who walked aft in transit was put back on the bridge,
  one who stepped off in the spin-up was carried into the corridor, and after a restart or a rejoin in transit the lane
  move carried nobody. A rider put back aboard on rejoining joins the bubble.
- **A spin-up aborted lets the hull go.** ABORT before the bubble forms released the drive but left the hull held still
  for good.
- **Destinations are prepared where she actually goes.** A preparation is keyed by its centre chunk: a drop-out short of
  the lane's end, or an arrival stepped clear of another hull, gives the old tickets back and builds the new place.
- **Tickets are counted.** The chunk system does not count region tickets, so the runtime does: a chunk held by two
  purposes or two ships is given back when the last lets it go, and a queued release no longer removes a ticket taken
  again since (ARM, ABORT, ARM; two ships bound for one system).
- **She is never left in the corridor.** A lane move with no published pose is tried again each tick; one whose lane can
  no longer be worked out (its systems gone from the charts) puts her back where she left normal space, or at the space
  dimension's default arrival. The machine names the corridor move on every tick from the end of the spin-up until she
  departs (queued once), and a journal entry not acknowledged on disk after 100 ticks is saved again.
- **Every ending lets go.** Recovery's endings, a failed engage and a ship no longer active release her tickets, roster
  and pending move; a ship that is no longer active while arming stands down and gives her slot back, and an idle one is
  forgotten.
- **An accepted command keeps the coils' power.** Only the drive's own tick replaces its power demand.
- A rider who died or left the dimension is dropped from the bubble, not counted overboard; the overboard marker is
  measured from the system the warp left (it was mirrored on a lane flown against the catalog's direction); MAN
  OVERBOARD is told once; at most 32 players ride a bubble, as D1 says.

The star map's contacts merge every observer seat's picture, as `CrewSensorPicture` already does. Overboard markers
are not saved: they are gone after a restart.

## Amendment 2 (2026-11-22): the owner's rulings on the review's open questions

- Anyone a ship carries is told her warp progress and the drive's messages, as built.
- **A cloaked ship cannot go to warp.** A cloak that is engaging, up or disengaging is a warp blocker (`cloak engaged`),
  so ARM and ENGAGE are refused and a charging drive holds while it stands. A ship in warp cannot raise her cloak: the
  request is refused `IN_WARP` (`HullFieldSystem.refuseStealthWhere`). Camouflage is not covered by the ruling and is
  unchanged. With no cloaked warp, a departure's flash never gives a cloaked ship away.

## Amendment 3 (2026-11-22): a crewed hull drops out at rest

The owner's playtest: after an emergency drop-out and after an arrival, the player was put aboard and the hull flew on
without them. Root cause: the second move rebuilt her body at the lane's velocity (40 m/s on a drop-out, 120 m/s on
arrival), and the riders were placed at her settled pose with their drag state forgotten for
`ShipCrewCarrier.SETTLE_TICKS`. Nothing carries a weightless player in that gap, so she was metres away the next tick
and gone in seconds. ADR-0170 Amendment 1 found the same of a planet crossing. Now a hull whose roster holds anyone is
put at her lane point at rest (`WarpRuntime.laneMotion`, `WarpLaneMotionTest`); an empty hull keeps the lane's
velocity, as D2 says. `WARP-MOVE` logs the velocity she was given and how many riders she carried.

The live check (`verification/warp-crew/capture.sh`, a real client in survival on the Endeavour's bridge) then showed a
second way off her. A second after an arrival, the client had lost her transform (`TRANSFORM_MISSING`), dragged its
player 85 km back along the lane, and the server took that position. It came right by itself within seconds, but it
is a player off his ship. So for `PLACEMENT_WATCH_TICKS` (200) after each move, the server watches the players it
placed. One it finds outside her hull is put back where they stood (`WARP-REPLACE`), at most 5 times, 10 ticks
apart. A player who steps off on purpose in that time is pulled back up to 5 times before the bubble lets them go.

A second run showed why the client went off: the player was flung 12,000 km to the world border. While a field holds a
player, `CrewGravityClient.place` carries them with her hull each tick and sets their velocity to the tick's step.
At the arrival her client transform moved 10,500 km in one tick, so the step became their velocity. The hold then let
them go (`TRANSFORM_MISSING`) with no transform to read a velocity from, and kept it. Weightless in space, nothing
slowed them. A step over `MAX_CARRIED_PER_TICK` (20 blocks, 400 m/s) is now a teleport, not motion: it is not kept as
velocity, and a release with no transform drops any such velocity.

## Amendment 4 (2026-11-23): warp to a planet of her own system, and on into its orbit

The owner's request: from the Helm's star map, pick a planet, press GO THERE · WARP, warp, drop out and go on into the
planet; and warp between planets, not only between stars. Root cause of "it cannot be done": warp legs existed only
on charted lanes between system roots (ADR-0169 D5), so a planet of her own system was a sublight leg (Earth to Mars
is 3,590 km, about five hours at 200 m/s), and a lane's arrival is 120 km short of the far *star*, never at a planet
(Tessaly is 400 km from Alpha Centauri's root). And GO THERE only confirmed a route that began with an orbit entry: it
never asked for it.

- **A new leg mode, `SYSTEM_WARP`** (appended to `LegMode`): a jump from where she is (or from a body, or a system's
  root after a lane) to a charted body of the same system more than `RoutePlanner.SYSTEM_WARP_MIN_METRES` (50 km)
  beyond its arrival radius. No lane; world metres for the map; costed as the drive's warp over the jump's length in
  celestial metres (the system's `metresPerWorldMetre`) plus its spool and a 5 s tunnel floor. A body jumped to is
  not a waypoint for another jump, as a body flown to is not one for more sublight. Routes such as Sol → Earth's home
  chart are now `SYSTEM_WARP, ORBIT_INSERTION, DESCENT`, and Sol → Tessaly is `WARP, SYSTEM_WARP`.
- **The drive flies it as an ordinary leg** on `WarpLeg.IN_SYSTEM_LANE`: the same arm, confirm, engage, corridor,
  journal and recovery. Its start is where she left normal space (`departedFrom`), else the body or system she armed
  at; it drops out `SYSTEM_ARRIVAL_SHARE` (0.9) of the body's arrival radius from its centre, *ahead* of it on its
  orbit (`WarpRuntime.systemArrival`): the body moves several km/s (ADR-0170 A4), so it comes to her and she is in
  its rendezvous range for longest (about 80 s at Earth at the clock of the time; about 13 minutes since ADR-0126 Amendment 1). An in-system jump may start inside a body's approach (the
  gravity-well guard holds interstellar departures only), and the machine keeps its charge when only its start
  changes (she drifts out of the approach of the body she left while charging); a different destination still
  supersedes it.
- **On into the planet.** Ten ticks after such an arrival, when her confirmed route goes on with an orbit insertion
  into that body, `WarpPlanetEntry` asks for `nav.planet_transition` ENTER_ORBIT (at the chart site the route descends
  to, if any) under the seated Helm pilot's own session and lease, exactly as a typed `/helm orbit enter`; with no
  pilot at a Helm console it asks nothing and tells the crew how. On the star map, a route whose first leg is an
  orbit insertion is GO THERE · ENTER ORBIT (`/helm orbit enter`), and one that starts with an ascent is GO THERE ·
  LEAVE ORBIT (`/helm orbit leave`). Only bound bodies (today, Earth) have a surface world; another is refused
  `NOT_BOUND` by name.

Tests: `DefaultChartsTest.inSystemWarp`, `RoutePlannerTest.fromTheSurface`, `WarpSystemJumpTest`,
`WarpMachineTest.anInSystemJumpKeepsItsChargeAsSheDriftsOutOfTheBodySheLeft`.

## Amendment 5 (2026-12-11): the emergency warp override

The crew could not leave a fight they were losing: a critical ship, damaged coils, a reactor running hot or an
Engineering console nobody was at each held the drive, so the condition that most needed a warp forbade it. The
override lets the crew escape without Engineering's confirmation while every physical limit still holds.

- **One state machine.** `Warp.Intent.EMERGENCY` (appended) is an order on the existing machine; `WarpRecord` carries
  `emergency` for one attempt. From IDLE or COOLDOWN it arms the confirmed route's leg in emergency mode; from
  VALIDATING, CHARGING or READY it switches the attempt where it stands, keeping its field. The lifecycle is the
  ordinary one: authorise, validate, charge, engage, a 3 s spin-up, the corridor, arrival or drop-out. Nothing picks a
  destination, and nothing is random.
- **Every restriction is classified** by `Warp.Refusal.overridable()`, an exhaustive switch. Overridable (procedure,
  margins, sign-off): `NOT_CONFIRMED`, `UNSAFE_CONDITION`, `MISSION_KILLED` (appended; ADR-0121's mission kill, which
  `WarpFacts.missionKilledOnly` now tells apart from destruction), `COIL_DAMAGED`, `CORE_OVERHEATED`, `COOLING_FAILED`
  and `COOLDOWN` (its threshold, not the coils' heat limit). Everything else is mandatory, including `DESTROYED`,
  `NO_FUNCTIONAL_COIL` (appended), `CORE_OFFLINE`, `INSUFFICIENT_POWER`, `NAVIGATION_LOST`, the route and destination,
  `IN_GRAVITY_WELL`, `BLOCKED` (tractors, transports, a kept course, a cloak), `BUBBLE_FULL`, `TOO_FAST`,
  `COIL_OVERHEATED`, `POLICY`, `DISABLED` and `NOT_IN_SPACE`. `Progress` and its codec carry the classification
  (`emergencyBlock` is never overridable, every `overridden` entry is).
- **Coils.** Damaged coils are coils (an ordinary warp is held for them) but draw, charge and carry nothing; an emergency
  warp counts `DriveFacts.functional()`. A drive with no working coil, or whose coils draw nothing, is refused
  `NO_FUNCTIONAL_COIL` before any field is counted, so `max(1, ...)` minimums cannot make a drive out of nothing. In
  emergency transit the last working coil lost is `COIL_LOST`.
- **Authority.** EMERGENCY is the Captain's (`warp.command`), or the Helm's (`warp.helm`) when no player sits at a
  Captain's station (`WarpMachine.Authority.helmCommands`); never Engineering's. The Helm, or the Captain who
  authorised it, engages it. Every order is a station command through the existing pipeline: leases, ownership,
  validation and replay protection are unchanged.
- **Still vulnerable.** In an emergency spin-up the machine re-checks, every tick until the corridor move is named, that
  she can still leave (`spinUpLoss`: destroyed, out of space, policy, no working coil, the reactor scrammed or dark,
  coils past their limit); a failure vents the spent field. Damage that is only procedural does not cancel the
  authorisation.
- **Power.** An emergency field served under half its draw for 3 s is named `INSUFFICIENT_POWER` and keeps charging
  with what it gets; validation, spin-up and transit failures for power raise `EMERGENCY_WARP_POWER_FAILED`.
- **Alerts** (`ShipAlertKind`, appended): `EMERGENCY_WARP_AUTHORIZED`, `ENGINEERING_CONFIRMATION_OVERRIDDEN`
  (seated), `EMERGENCY_WARP_CHARGING`, `EMERGENCY_WARP_ENGAGING`, `EMERGENCY_WARP_FAILED` and
  `EMERGENCY_WARP_POWER_FAILED`, raised through `WarpEffect.Alarm` and the ship alert book.
- **Wire and save.** The crew record is `WarpCodec` state version 2 (version 1 still read, with no override); events
  stay version 1. `warp.dat` is schema 2 (schema 1 read as ordinary warps). A recovered drive settles with the
  authorisation cleared. Enum values are appended only.
- **UI and Lumen.** The warp panel shows the override's state, working coils, what it overrides and what blocks it, and
  the Captain's and Helm's panels carry an EMERGENCY WARP key held for 2 s. `/warp emergency`,
  `/voidcraftdev warp <ship> emergency`, and Lumen's `warp_emergency` (from the speaker's own seat, Captain or Helm)
  give the same order; `ship_system_status system=warp` reports it.

Tests: `WarpEmergencyTest` (26), `WarpCodecTest`, `WarpStoreTest`, `WarpVisualsTest`, `CrewCodecTest` (pin moved for
the appended intent), `ShipAlertProjectorTest` (the five announced kinds roll up).

## Amendment 6 (2026-12-11): the warp effects overhaul

D9's tunnel was one pass of flat streaks. It is now layered, still additive POSITION_COLOR geometry in the sky pass's
camera-rotation frame and still a pure function of the last record and the clock (`WarpTunnel`): a corridor of
spiralling subspace ribbons with flowing energy pulses, plasma along the walls, energy rings rushing past, three depths
of streaks with a glow pass, a bloomed vanishing point with a starburst and an anamorphic flare, the destination
swelling, spin-up resonance rings and blue-shifted star stretch, and an exit shockwave as the tunnel collapses
(`WarpVisuals.exitShock`). A screen layer (`WarpHud`) adds a vignette, radial speed lines, a charge reticle through the
spin-up, a flash with a shock ring, and a red rim for turbulence or an emergency field. Palettes are `WarpPalette`
(ordinary, emergency, colour-safe); reduced motion and reduced flash are honoured as before, and
`-Dvoidcraft.warp.tunnel=off` turns off the tunnel and the screen layer. The look is prototyped line for line in
`verification/warp-visuals/prototype/index.html`, which runs in a browser.

## Consequences

- A warp costs two native moves and the chunks prepared for her; the space between systems is never loaded.
- Falling out of the bubble leaves a player at the lane point, between the stars, by design. Her crew are raised
  `MAN_OVERBOARD` (critical, announced) and told who and where, and the star map marks the point on the lane
  (`NavMapView` markers, at most 8).
- The Conn seat does not open the star map yet (it has no console menu).
- A server watchdog kill shortly after an arrival was seen in several real-client captures before D2's preparation
  was narrowed and its release spread out; whether that removes it is for the live runs to show, and the pull request
  says what they found.

## Amendment 7 (2026-12-27): she comes about while she charges, and the Movie's look

- **The turn is flown, not cut.** The bubble used to turn her onto the lane at the corridor move, in one tick. Now the
  warp field turns her while it charges (`WarpTurn`): a smooth curve with a lean, flown as a pure torque through the
  ordinary force path, so it needs no thrusters and moves her crew as any turn does. ALIGN is still not a state: being
  lined up (within a degree, and still) is one of the facts READY waits for (`WarpFacts.linedUp`). The heading is checked
  again at ENGAGE, and an emergency warp turns hard inside its spin-up. The corridor move still sets the exact heading.
- **The Helm is held while the field turns her** (`HelmSystem.holdHeadingForWarp`) and given back when the warp is called
  off, once she has stopped turning. A hull that cannot be turned is not kept from going: one that has neither turned
  nor been on her lane for 5 s is turned by the engine as she engages (`WarpTurnAnswer`).
- **NOT_LINED_UP** is a new `Warp.Refusal`, last on the wire: the panel says she is still coming about, where a full
  field used to read as a power fault.
- **A rolled or pitched hull is brought level over the whole turn**, not thrown upright as it begins. An in-system jump
  turns her onto the line from where she is, not from the middle of the body or system she is near.
- **CANCEL** is a new `Warp.EventKind`, last on the wire: a spin-up called off is announced, so that watchers and crew see
  it unwind instead of stopping dead. Client and server must both have it.
- **ARRIVE and DROP_OUT are announced as she is sent**, not when she has settled, so the picture and the sound start with
  her.
- **The look** is the bridge demo Movie's, in shaders written for the warp ([`warp.md`](../warp.md)).
  `-Dvoidcraft.warp.look=classic` keeps Amendment 6's.
- Rejected: turning her with her own thrusters (slow or impossible for a damaged or heavy hull, and it would make the
  charge depend on propulsion); a render-only turn (her crew would stand on a deck that is not where it is drawn).

## Amendment 8 (2026-12-28): a warp ends for everyone it was told to, however it ends

The owner's playtest of 2026-12-28 found warps that never ended for some players, two ships' warps mixed, players put
back aboard after digging out, a scenario that jumped again by itself, and a dark, slow load after a scenario stop.

- **Ending is an event, not a poll.** A ship Voidcraft retires (ADR-0002's RETIRED, published while her engine id is
  still known) ends her warp from any state, mid-move, mid-settle or in recovery (`WarpRuntime.end`). Recovery that
  finds her GONE ends it the same way instead of quarantining it. A backstop retires a busy ship the engine no longer
  holds after ten looks a second apart (`WarpLostShips`), for a deletion Voidcraft did not make. Recovery ends a warp
  only when the engine has no ship of her saved id at all (`provenGone`); a GONE that is only a load timeout is still
  quarantined, since she may yet load.
- **Who was told is remembered** (`WarpAudience`): per ship, the engine id and every player sent her record. Whoever
  stops being sent it (left her crew for 40 ticks, or her warp ended) is sent a release (`WarpPackets.CrewRecord`'s
  `released` flag; the wire grew a boolean), so a deleted ship's id no longer has to be live to tell anyone anything.
  The client follows one ship at a time (`WarpFollow`): another ship's record takes over only when the player is aboard
  her, or when theirs is at rest and hers is not, and a lease of 8 of the server's seconds (counted in its time-of-day
  packets, `ClientPacketListenerWarpLeaseMixin`, so that a stalled or paused server lapses nothing) ends a busy follow
  nobody renews.
- **The stranded are put on the lane**, between the stars at the share of the leg she had reached, and told: her crew
  and anyone within 1 km of her corridor slot; an offline crew member when they rejoin; a player who logs in in an
  empty slot. A rejoin waits at most 1,200 ticks for her to load.
- **Leaving her is the player's**: a rider more than 1 km from her slot leaves her roster; only one the jump threw off
  (the first 20 ticks after her move, or more than 2 km outside her hull box) is put back. (Amendment 9: by distance
  alone.)
- **One start of `scenario warp` is one jump** (`WarpAutopilot`): no turn round; a warp called off stays off; a refused
  order is given at most ten times of each kind in her leg (not reset when the drive flaps between states), READY is
  told once; chat says she is the player's and how to go again.
- **The Warp camera's angle keys are bindings of their own** (0 and -), not the raw arrows that the Helm flight view and
  the seated pilot yaw with.
- **Keeping her chunks with those who watched her go** (`VsDepartureWatchMixin`, from the draft) holds the unwatch tasks
  of `ChunkManagement.tickChunkLoading` for a few seconds. javap on the 2.4.11 jar showed that a task held back is not
  reported done (`setExecutedChunkWatchTasks` takes the list after the mixin's point) and is made again next tick, so
  nothing is lost. It names four implementation classes, recorded in `module-rules.txt` and pinned by
  `VsDepartureWatchContractTest`; the fourth, `VsiChunkWatchTasks`, owns the call the mixin is injected at.
- **The dark, slow load** is not proven. The logs fit `scenario stop` returning the player across dimensions from the
  corridor, under the held frame of ADR-0126 D8, while vanilla waits for the chunk at their feet. `SCENARIO-BOARD` and
  `SCENARIO-RETURN` (the dimensions and places), `TRANSITION-FRAME kept` and `LOADSCREEN open` / `closed after N ms` are
  logged so that a live run can show it.
- Tests: `WarpLifetimeTest` (the audience ledger, `thrownOff`, `outside`, `slotNear`, `provenGone`), `WarpFollowTest`,
  `WarpCuesTest`, `WarpAutopilotTest`, `WarpScenarioLegTest`, `VsDepartureWatchContractTest`. Each was seen to fail
  with its rule put back. `WarpRuntime` itself (the RETIRED listener's wiring, `end`, stranding, `lookAtJoined`, the
  1 km roster drop) runs only in a server and has no in-process test: that wiring is unproven until it is played. An
  independent same-family review (Opus 5.5) found the lease, recovery and retry-count risks this amendment fixes.

## Amendment 9 (2026-12-28): a teleport drags nobody, and the server's own moves leave the placement watch

Opus 5.6 replayed the owner's playtest in a real client. Two faults remained.

- **Whoever stepped off her just before a move was carried with her** (live finding 3: a player 24 m over her, 0.69 s
  before the jump, came out at the same place over her in the corridor; one who left 2.3 s before stayed). Proven
  from the 2.4.11 bytecode: Valkyrien Skies' `EntityDragger` moves every entity that stood on a ship in the last
  `TICKS_TO_DRAG_ENTITIES` (25) ticks by her change between `prevTickTransform` and her transform, on the server
  (`MixinMinecraftServer.postTick`, after `postTickGame`) and on each client (`MixinMinecraft.postTick`, right after
  the client ship world's `postTick` set her previous transform from her current one and put the network one in
  place, which `ShipTeleportInterpolationMixin` makes the whole jump). The warp client's guard ran at the next
  tick's start, after that drag, so its "not dragged" line was logged in the control run too. While dragged, a client
  also reports its position in her frame (`PacketPlayerShipMotion`, made with the transform it holds), and the
  server's handler puts the player where her current transform takes that point; Valkyrien Skies switches the
  server's movement checks off (`enableMovementChecks = false`), so the server follows the client and nothing caught
  either. Fixed at the two places themselves, for every move of every ship (jump, drop-out, arrival, emergency,
  `ship jump`, planet transfer), on foot or flying:
  - `VsTeleportDragMixin`, at the head of `dragEntitiesWithShips` (both sides): an entity whose ship has moved more
    than 2,000 m since her previous tick (`VsEntityDragging.TELEPORT_METRES`, the client guard's figure) forgets her.
    Whoever her move carries is placed by the server (`ShipCrewCarrier`), as before.
  - `VsShipReportFrameMixin`, on the handler's one ship lookup: a report that would move a player more than that far
    was made in another of her frames; the lookup answers "not found", which the handler already treats as "move
    nobody", and the player forgets her. That also covers a rider placed before their client heard of her move.
  - A player in a vehicle (`PacketEntityShipMotion`) is not covered; nobody rides one aboard in a warp.
- **The server's own overboard move was read as the jump's throw** (live finding 1): the corridor's placement watch
  kept a rider who had climbed out, fell out of the bubble onto her lane 8,490 km away and was put back aboard the
  next tick. `WarpPlacementWatch` now holds the watch, and every move of the server's that takes a rider off her
  (overboard, stranded, taken more than 1 km, died or left the dimension, joined in an empty slot) goes through
  `putOff`, which leaves every watch before the move is made.
- **Distance alone decides a throw** (live finding 2): the first-20-ticks rule put back a player who had climbed 14 m
  off her inside the first second. Vanilla ignores a client's movement until it accepts the server's placement, and
  the throw this watch exists for is thousands of kilometres, so only more than 2 km outside her hull (the client drag
  guard's teleport distance) is the jump's. It was 96 m until the final review: a player who dug out after the drop-out
  and flew off covered that inside the 200-tick watch and was put back aboard.
- **Gravity, finding 4, is as designed.** A held player who is not flying keeps the 16-block reach so that a jump on a
  moving or turning deck does not drop them (the owner: "I FELL OFF because I jumped then ship got out and kept
  spinning"); a flying one is let go past 3, and one flying in is caught within 1 (the owner: "pick you up 2 to 3
  blocks above hull"). The run's 22-block climb was a `/tp`, past the 16-block reach: the second's fall before the
  release was `CrewHoldDecision`'s bounded grace for a ship-frame report that disagrees with a teleported position.
  Its release line was hidden because the refused report had just used the player's log slot; releases now have a
  slot of their own.
- **Vehicles.** Nobody Voidcraft seats is ever dragged: a chair's seat rides in her shipyard, the engine marks its
  rider mounted, and its dragger asks for an entity's vehicle before anything else (`VsTeleportDragContractTest`), so
  the seat and its rider go with her and the warp places only riders who are not passengers. The Helm and every other
  console are screens, not vehicles. A vanilla vehicle on her deck (a boat, a minecart) is dragged as an entity of its
  own: the dragger's hook forgets it at her teleport like anyone else, and its driver's client reports its position in
  her frame in a packet of its own (`PacketEntityShipMotion`), whose handler `VsShipReportFrameMixin` now refuses in the
  same way when it would move the vehicle a jump (`VS-REPORT ... moved=vehicle <type>`).
- **Her hull went dark for about 0.2 s after stepping off** (live finding 5, filmed in all three warps): the moment a
  player leaves her bubble her crew's light is no longer theirs, and her outside picture began only after a wait of 5
  ticks. The wait is for when the client does not know where her jump put her; when she still lies where she spun up
  and the player is near that place, they walked, flew or dug off her and step off on their first tick out
  (`WarpStepOff`), so her outside picture starts the tick her crew's ends (`WARP-CLIENT stepped off ... ticksOut=1`).
  A jump that has parted them by more than 2 km keeps them aboard by itself, as before.
- **The final review's fixes (2026-12-28).**
  - `scenario warp`'s autopilot no longer arms her while her own checklist shows what passes by itself (a reactor
    still cooling at the start, a hot coil; `Orders.readiness`, the drive's assessed checklist). It waits quietly, at
    most half a minute. That alone did not keep a normal start from printing a refusal: see the live run below. A
    refused order's own echo (IDLE, VALIDATING, IDLE) no longer resets its 60-tick wait, so ten tries last the half
    minute they were meant to.
  - Stepping off on the first tick is for one clearly off her, more than 1.5 m past her bubble; at its edge the old
    five ticks out without a break apply, so drifting in and out of it does not flip the view (`WarpStepOff`).
  - An engine that cannot be asked (no ship world) is unknown, never "holds no ship": the deletion backstop deletes
    nobody and recovery ends no warp while it is so (`WarpRuntime.held`, `provenGone`).
  - Those who watched her go keep her hull 5 s from when her going is announced, in every checkout and every way she
    goes (`VsDepartureWatch`, `VsDepartureWatchTest`).
  - The report frame's log map is concurrent, though ADR-0080 already hands Valkyrien Skies' packets to the server
    thread.
  - `WarpPutOffWiringTest` reads `WarpRuntime`'s compiled code: stranded, overboard, taken, left and joined each hand
    their move to `putOff` and move nobody themselves. `WarpSeveralPlayersTest` drives `WarpAudience`,
    `WarpPlacementWatch` and each client's `WarpFollow` for several players, a disconnect and a rejoin. Neither is a
    second real client: no two-client live run has been made.
  - Transwarp and Riptide: the way her crew chose outlives her unloading and a restart (`WarpRuntime.forgetIdle`);
    space opens at the far end only once no hazard ahead can slow her or bring her out elsewhere
    (`changesHerComingOutAhead`); a released client forgets the way of the trip that is over (`WarpVisuals`); Lumen's
    `warp_order` sets the way the panel's keys set, `normal` or `transwarp` (Riptide has no key, so it is not offered).
- **The live run of 2026-12-28 (`bugs8.log`).**
  - Every start still printed one refusal ("Warp drive cannot arm: a reactor is overheating") and armed again 3 s
    later. Her first look was not blind: it read her cores, and one stood just under its warning line (2,496 of 2,500)
    and was still heating, because her engineer's cap (`CombatSteps.capReactors`, 450 W) had been ordered but had not
    taken hold. A core starts at its whole rating and ramps down to its cap 64 W a tick, so it crossed the line on the
    next tick, at the drive's own check at VALIDATING. The step is now done only once every cap has taken hold: each
    capped core running, its ceiling at its line, and none at its warning heat. Every scenario that caps her cores
    waits the same few ticks. In a running fight (the dogfight's raider is capped after it begins) the step waits for
    heat 200 ticks at most, then says which core is still hot and goes on, so a hot or damaged core does not fail the
    fight on the step's watchdog. A core whose cooling is destroyed runs to critical and scrams; that scram, and the
    restart after it, are its heat's doing and count toward the 200 ticks (`CombatSteps.heldByHeat`), where before they
    began the wait again and the fight failed at 1,200 ticks (final review 3). A core scrammed or shut down while cool
    is not called hot; a setup still waits, and its watchdog names each core's ceiling, alarm, heat and cooling damage
    (`CombatSteps.capReactors`, `CapReactorsHotCoreTest`). `WarpScenarioStartTest` runs the scenario's own build with
    her real cores and a drive that judges an arm as `WarpRuntime` does; it failed with the old step (armed at ticks 10
    and 69, the first refused) and passes now. `WarpScenarioLegTest`'s stand-in showed the core over its line from the
    first look, which is not what a start looks like; it now says so, and a second case has a core that crosses its line
    after a passing look.
  - A player she held who hopped on her roof as she jumped was let go and drifted off her: ADR-0079 Amendment 7.
- **Her whole hull vanished while another ship was away in warp space** (filmed in all three warps, two ships at once).
  Valkyrien Skies widens `GameRenderer.getDepthFar` to the farthest ship the client has loaded. A ship that has just
  gone is kept for those who watched her go, and once her departure picture ends she is drawn where she is, millions
  of blocks away. With the near plane at 0.05 and the far plane past 2^20 (about 1.05 million) blocks, where
  `far + 0.05` rounds to `far` in single precision, the projection's depth term is exactly -1, the frustum's far plane
  becomes NaN, and every box fails the test:
  no block of anything is drawn until she is unloaded. `GameRendererFarPlaneMixin` (priority 1100, after the engine's
  own change) keeps the distance within `FarPlane.LIMIT`, 100,000 blocks, far past anything drawn as blocks.
  `FarPlaneTest` looks through the real projection and frustum in every direction: every block ahead is seen with the
  limit and none without it.
- **One who flew off her in a Transwarp or Riptide spin-up saw her go by normal warp's bubble and net** (filmed in
  `bugs9`, right in `bugs7`). `WarpClient.stepOff` reset the client's warp visuals, which since the final review's fix
  also forgets the trip's way, and only then read the way for her departure picture. Ending a trip and handing back
  what it was are now one call: `WarpVisuals.end(now)` returns the trip as it stood (`Ended`: its request, way, clock
  and heading) and only then forgets it, and nothing else can forget a trip, so no teardown can read the visuals after
  the reset. `WarpTripEndSourceTest` reads `WarpClient`'s source and fails if anything of the visuals is read after a
  trip is ended, in the same block or through what it calls; `WarpVisualsTest` steps off in each way's spin-up and
  sees her go by her own way. The log line now names the way: `WARP-CLIENT stepped off ... way=transwarp`.
- Log lines for a live run: `VS-DRAG side=server|client player=... jump=... ticksSinceOnHer=...: not carried by her
  teleport`, `VS-REPORT player=... refused=...` (both `voidcraft/drag`), `WARP-LEFT-BEHIND ship=... player=...
  at=(...)` at each move, `WARP-UNWATCH rider=... why=overboard|stranded|taken|left|...`, and `WARP-REPLACE` now says
  how far outside her hull the rider was, and `WARP-CLIENT stepped off request=... clock=... ticksOut=... way=...`
  the way of the trip she went by.
- Tests: `VsTeleportDragContractTest` pins the order of the engine's calls above and both hooks' targets against
  2.4.11; `VsEntityDraggingTest` runs the decision on the engine's own drag record, in that order;
  `WarpLifetimeTest` runs the watch in the order of a tick's real calls (overboard, then the watch); `WarpStepOffTest`
  runs a walk-off, a jump the client has not heard of and a placement ahead of her transform tick by tick.

## Amendment 10 (2026-12-28): drives that need cores, and warp factors 1 to 9

[ADR-0185](0185-warp-drives-factors-and-cores.md) gives the three ways to go hardware and speeds:

- Transwarp and Riptide each need a working core of their own (`voidcraft:transwarp_core`, `voidcraft:riptide_core`,
  five classes each). Choosing one without its core is refused `NO_DRIVE_CORE`; choosing is `BUSY` from VALIDATING to
  READY. A core lost while she prepares stands the drive down, and one lost in transit drops her out
  (`DRIVE_CORE_LOST`). An emergency warp goes by the chosen drive if its core works, else by Warp.
- The crew set a warp factor, 1 to 9 (`/warp factor <n>`), held to the top of her lowest coil class and her core's
  class. At her top factor she flies as fast as D2's coils did; `transwarp_speed` and `riptide_speed` are no longer
  read.
- Warp charges in half the time; Transwarp in twice the time at half the heat a tick, and flies x1.5 over 3 ly and x2
  over 10 ly of lane.
- `warp.dat` is schema 4 (a factor and the core at arm appended); the crew's warp state is `WarpCodec` version 5.
  Schema 3 files load as the top factor and no recorded core, so a warp in flight in an old save carries on.

## Amendment 11 (2026-12-29): warp scanners, wakes and INTERCEPT

[ADR-0186](0186-warp-scanners-wakes-and-intercept.md) lets a crew see another ship's warp:

- A warp scanner (`voidcraft:warp_scanner`, five classes, 5 to 60 km) reads forming fields, reduced to its class, on
  `voidcraft:warp_scan`, never a ship her stealth hides from that crew. A ship that cloaks after her spin-up is sent to
  those she is now hidden from as a cancelled spin-up, and her `DEPART` is withheld from them.
- A ship leaves a wake where she goes to warp and comes out, read from supercapital up; wakes are not saved.
- A forming field adds to her emission signature, the fuller the louder.
- The Helm's INTERCEPT (`voidcraft:nav.intercept`) arms her for the end of a read field's lane through the ordinary
  `ARM`; it adds four refusals (`NO_WARP_READING`, `LANE_NOT_READ`, `ALREADY_THERE`, `NO_INTERCEPT_ROUTE`), none
  overridable. `warp.dat` and `WarpCodec` are unchanged.

## Amendment 12 (2026-12-30): a move that changes no block keeps what was built from her blocks

Seen in play (2026-12-29): the USS Cosco (1.18 million blocks,
41,293 components) froze for seconds at ENGAGE, at the corridor jump and at the arrival. Each of a warp's three moves
(the turn onto her lane at ENGAGE, the jump into the corridor, the drop-out) fences her through the transfer's
fence (`LifecycleReason.DIMENSION_CHANGED`) and resumes her, and on each resume her power topology rebuilt every
network from nothing (39% of the turn's tick in `PowerTopologyScheduler.pumpP4`; the new network ids then remade the
emissive plan, 10% more) and her compartments queued every cell of her to be classified again.

- **She is still a new incarnation.** The fence and its new epoch stay: a station command, a physics frame, a power or
  compartment mutation or a damage plan stamped with the handle from before the move is still refused
  (`EPOCH_MISMATCH`, stale structure events dropped), and nothing is solvable for her while she is fenced. Doing
  without the new incarnation would let a frame computed for her old pose act on the new one, which is the hazard
  ADR-0002 D4 and ADR-0003 fence against.
- **What depends only on her blocks is carried across the fence when the fence changed none of them.** Her power
  index is carried when it was whole for her graph's version as the fence fell and the graph is at that version when
  she is resumed (`AbstractConnectivityEngine.markOwnershipValid`); her published power view is then hers again with
  the same network ids (`PowerTopologyScheduler.markOwnershipValid`), so allocation, the emissive plan and every
  consumer of the ids see what they saw before. A mutation during the fence, a rebuild the fence cut short or a
  re-attach rebuilds as before. Her compartment mirror is carried when the fence was a transfer's and dropped no
  queued work (`CompartmentTopologySystem`): a transfer moves her with every block where it was in her own frame. A
  structure event or damage plan refused as stale during the fence, queued work the fence dropped, or any other
  reconciliation still queues the whole ship.
- **Sameness is tested, not assumed.** `PowerFenceCarryTest` compares the carried view with a fresh rebuild of the same
  graph (networks, isolation, contributions and aggregates) in both engines, and shows the old handle refused;
  `CompartmentFenceCarryTest` checks the carried mirror against the world and the flood oracle, and that dropped work,
  a change during the fence and a change under the old handle are each classified.
- Components were already carried: their discovery only marks ownership on the fence.

## Amendment 13 (2026-12-30): her chunks are asked for over ticks, and she waits for them before the snap

Seen in the windowless Cosco run (`snapshots/evidence/cosco-warp2`): the corridor jump took a 4.4 s tick and the
arrival 2.6 s, about two thirds of each in the chunk system (`ChunkHolder.updateFutures`, `ChunkMap.schedule`). The
warp had ticketed at most 256 chunks round each place (a radius capped at 8 chunks; the Cosco reaches about 21), so
her physics residency (`VsShipAdapter.keepPhysicsResident`, her whole footprint at once) asked for the other 1,600 or
so in the tick she was put there.

- **Her whole footprint is prepared.** `WarpFootprint` gives every chunk her hull can stand in at a place, whatever
  her heading: her furthest corner from her anchor plus the bubble's margin, ring by ring from the middle, along a
  drop-out's coast, capped at 4,096 (the residency's own cap). `WarpFootprintTest` checks that what her residency asks
  for at every heading is among them.
- **Asked for over ticks, early.** `ChunkTicketMeter` puts at most `PLACES_PER_TICK` (32) warp tickets down a tick and
  gives back `RELEASES_PER_TICK` (16), counting holders so a shared chunk is ticketed once. The corridor place is held
  from ARM, the arrival from DEPART; the Cosco's 1,849 take 58 ticks.
- **What waits, waits before the snap.** A move whose chunks are not all ticketed and built is not made, however long
  that takes (it says so every `CHUNK_WAIT_TICKS`); before, it went ahead after 200 ticks. She never arrives on ground
  that is not there.

## Amendment 14 (2026-12-30): a turn in place is a teleport, and a placed player is not swept through her hull

Seen in play (2026-12-29, `snapshots/evidence/cosco-play15`): right after ENGAGE the server thread was not heard from
for about 8 s (20:16:12 to 20:16:20). His game was singleplayer and its render thread drew on at 25 to 30 ms a frame,
and the Issue #599 frame versions either side are consecutive (v23755, v23756), so the server thread itself stalled;
there was no pause. ENGAGE's turn onto her lane (`alignForEngage`, 88 degrees) is a warp move that changes only her
rotation, and the server put her pilot back on her turned deck, 239.6 m from where he had stood, in the ENGAGE tick.
His client heard of the placement before her turned transform: Valkyrien Skies sends that at the tick's end. The last
lines the server thread logged before it went silent were Valkyrien Skies packets from him, and it logged his feet
239.5 m from where it held them (`DISAGREES`).

Two paths make that doubled position, and nothing on either counted a turn as a teleport:

- **Valkyrien Skies' report in her frame.** While a client counts its player as on a ship it sends
  `PacketPlayerShipMotion`, its position in her frame, worked out with the transform it holds. The server puts the
  player at that point through its own (`VSGamePackets`: `setPos(ship.shipToWorld(relative))`, at once or at the tail
  of the next `handleMovePlayer`, with no sweep). With the placement received and her old transform still held, that
  is the placement carried round her by the turn a second time.
- **The client's dragger.** Every client guard (`VsEntityDragging`, `VsClientDragGuard`,
  `ShipTeleportInterpolationMixin`) looked only at her position, so when her turned transform came the dragger carried
  him round by the turn too.

Either way the next vanilla movement packet moves the player between the placement and the doubled spot.
Valkyrien Skies 2.4.11 switches vanilla's movement checks off (`enableMovementChecks=false` skips "moved too quickly"
and "moved wrongly" in `handleMovePlayer`), so that 240 m is moved by `Entity.move`, and its ship collision
(`EntityShipCollisionUtils.adjustEntityMovementForShipCollisions`) sweeps the player's body through the Cosco's blocks.
That sweep is the likeliest cause of the 8 s. **It is not reproduced and its cost is not measured.** Headless runs of
`snapshots/cosco-hang.sh` (a protocol participant aboard, the 70 to 90 degree turn, reports of 127.2 m and 148.0 m sent
with the guard off) never reach it: the participant sends no `PacketChangeKnownShips`, so Valkyrien Skies counts it
colliding with a ship it does not know (`isCollidingWithUnloadedShips`), logs "moved while colliding with unloaded
ships!" and sends it back before any sweep. Those runs' JFR show no sample in `handleMovePlayer` and no server-thread
gap over 1.3 s after boot.

- **The client counts a turn too.** A change of more than `VsEntityDragging.TELEPORT_DEGREES` (30) in one tick is a
  teleport: no ship turns faster than the Halcyon's 4.5 degrees a tick, and a client five ticks behind sees 22.5 at
  once. The network interpolation snaps such a turn, so the dragger sees it whole in one tick and forgets the drag, as
  it already did for a jump. A turn onto her lane of under 30 degrees is still eased and can still carry a player
  partly round; the server guard below is what bounds that.
- **The server does not sweep a settling player far.** For `PlacementSettle.SETTLE_NANOS` (3 s) from the end of the
  tick that placed a player (`ShipCrewCarrier.place`, which records where), a report more than `MAX_METRES` (8) from
  where the server holds them is answered as vanilla answers a move too quick, by a teleport and no move
  (`ServerGamePacketListenerPlacementMixin`). The teleport goes to whichever end is nearer the placement: the server's
  place when the client was carried round, the report when Valkyrien Skies' report in her frame moved the server's
  player first. Cancelling the packet also skips Valkyrien Skies' tail application of a queued report for it.
  `-Dvoidcraft.placementSettle=off` leaves it to Valkyrien Skies, for the before half of a measured run.
- Neither half has been run in a game window: the owner was playing, and a headless participant cannot reach the
  sweep. `PlacementSettleTest` (both ends, the window, the 8 m bound) and `VsEntityDraggingTest` (the turn) are their
  tests. Whether the 8 s is gone needs a play run of an emergency Cosco warp with the `=` camera, judged by the
  server's tick log and `PLACE-SETTLE` lines.

## Amendment 15 (2026-12-30): she is not swung through the ships around her

The live run of 2026-12-30 (02:08) refused the Cosco's ENGAGE as `TOO_FAST` while she was READY and nobody flew her.
Amendment 7 swings a ship in place onto her lane while she charges, and Amendment 14 turns her in place as she engages.
The circle a 523 m by 266 m hull sweeps about her centre is 293 m across the half-diagonal; the fleet scenario lays its
corvettes 58 to 150 m from her. On the headless fleet warp her swing began at 09:25:56 (`WARP-TURN turn=-135
ticks=260`); the flight trace has corvette 5 (58 m off her beam) taking a 58.4 m/s residual at 09:26:10 and the Cosco
one of 45.07 m/s at 09:26:14, and her pose went to 40.6 m/s and then coasted at 13.5 m/s (a capital hull has no drag).
Over 40 m/s is a `TOO_FAST` refusal; under it, the engage is taken with her still drifting. With one busy process per
core the same swing put 24.8 m/s into corvette 5 and threw it off at 52 m/s.

- Before she is swung, and again before either hard turn or turn in place at engage, `WarpRuntime.crowding` asks the
  ship locator which hulls stand in that circle (`WarpTurnRoom`: a level disc of her horizontal half-diagonal with
  margin, at the heights she spans; a hull counts when its box's nearest point is inside it). A ship there leaves her
  unturned: the swing is marked as one the field does not turn, so no torque is published and she is held still at
  engage, and `WARP-TURN ... not swung: N other ship(s) in her turning circle` or `WARP-ALIGN ... not turned in place`
  is logged. The crew are told when the lane is more than the align tolerance off. The corridor move already carries
  the lane's heading and places her riders turned with her, so she still comes out bow first.
- What it does not do: a ship that comes into the circle after the swing has begun is not seen until engage; world
  blocks (an asteroid, a station) in the circle are not looked for; and she leaves the place she charged in on her old
  heading rather than turned, which only a player watching her go can see.
- The circle's box is asked for in tiles (`WarpTurnRoom.queries`) no larger than the locator answers for, and a tile it
  does not answer counts as crowded. The first run with the check in asked for the Cosco's 594 m box whole; the Valkyrien
  Skies locator refuses any edge over 256 m (`REQUEST_TOO_LARGE`), the refusal was read as nobody there, and she was
  swung again (`WARP-TURN turn=-135 ticks=260`, then `WARP-ALIGN turn=-55`). `clearArrival` reads the same refusal the
  same way for a hull that large, so a capital ship's arrival is never stepped clear of another; that is older than
  this amendment and is not changed here.
- `WarpTurnRoomTest` (nine cases: her circle, the corvette off her beam, a ship far off, in the corner of the box but
  outside the circle, above and below, another dimension, the query box, her tiles, a tall hull's tiles) was red as a
  compile error before each method existed.
- After, on the same headless fleet warp: `WARP-TURN ship=ship#1 request=1 turn=-135 not swung: 2 other ship(s) in her
  turning circle` at ARM, `WARP-ALIGN ... not turned in place` at engage, every flight-trace summary of the Cosco and
  the five corvettes `max_speed=0.000 max_residual=0.0000` from ARM to the corridor, ENGAGE taken at READY, both moves
  with `riders=1`, and her arrival on her lane at heading -135.0 and at rest. No chunk of hers was forgotten by the
  participant; from ARM to the end no tick reached 1 s (worst 888 ms, the autosave) at 20.0 ticks a second.

## Evidence

- Unit: `WarpMachineTest`, `WarpDriveModelTest`, `WarpRecoveryTest`, `WarpCommandHandlerTest`, `WarpStoreTest`,
  `WarpCodecTest`, `WarpVisualsTest`, `WarpCuesTest`, `WarpCoilFittingTest`, `WarpPreparationTest`,
  `WarpHazardHookTest`, `WarpHazardCatalogTest`, `NavMapCodecTest`, `CelestialSightingTest`, `WarpEmergencyTest`,
  `WarpPaletteTest`.
- Live: `verification/issue-43-warp/live/warp_live.py` (a dedicated server, the Endeavour, Sol to Alpha Centauri) and
  `verification/warp-visuals/capture.sh` (a real client under Xvfb; `WARP_VISUALS_UI=1` gives every order through the
  panels' keys).
- Not yet run live for Amendments 5 and 6: the emergency override and the new tunnel need a run of the two live
  checks above. The tunnel's look was reviewed in `verification/warp-visuals/prototype/index.html`.

## Amendment (ADR-0184, 2026-12-27)

No sensor reads into or out of the subspace corridor ([ADR-0184](0184-scanning-in-space-survey-instruments-and-the-long-range-array.md) D7). Surveying the destination during a transit (rule change R10, plan question 13) is not built.
