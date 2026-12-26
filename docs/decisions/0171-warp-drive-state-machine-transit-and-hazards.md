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
`hasChunk` on the server thread waits for a scheduled chunk), up to 200 ticks, and says so if it goes anyway.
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
confirmation; a full field. ALIGN is not a state: the bubble turns her onto the lane at the corridor move.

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
names no coordinate. Since Amendment 7 it names the ship and says whether the player is aboard her.
`voidcraft:warp_event` (DEPART, ARRIVE, DROP_OUT; since Amendment 9 also the wait for each) goes to everyone else
within 16 km;
TURBULENCE goes to her crew only. `WarpCodec` is versioned, bounded and refuses trailing bytes. `NavMapView` (wire
version 2) gains the ships her crew's sensors hold, where their positions and IFF are disclosed.

### D9. Presentation follows the committed state

Everything the client draws or plays follows a received record or event; nothing predicts. The crew see the HUD strip,
the spin-up stretch, the tunnel in the sky pass (through every window, on the viewscreen's hull camera), a flash at
the jump and the drop-out, the turbulence shudder, the warp panel (Helm's NAV page, Engineering, the Captain's W), and
hear seven synthesised cues (`scripts/render-warp-sounds.py`). Observers see the bubble's flash, ring and streak
(replaced in Amendment 9).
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

## Amendment 7 (2026-12-22): who is aboard, and what a leaver is told

The owner's report: "if I call a warp on another ship and I'm on it, then I get off before it gets to warp, I still see
the animation." Three things made it so. The bubble's roster was taken at ENGAGE and counted as her crew through the
spin-up, so someone who had stepped off kept being sent ENGAGING. Nobody was ever told that they had stopped being
crew: records simply stopped. And a client kept drawing the last record for ten seconds. D8's record also named no
ship, while request numbers are counted per ship, so a record of one ship could be taken for, or refused against,
another's.

- **One rule for aboard (`WarpCrew`).** A player is aboard the ship whose bubble they are in. While her bubble is
  closed (a move being made, transit, dropping out, arriving) that is the roster her last move took, and anyone
  standing in her bubble; otherwise it is whoever is alive, in her dimension and inside her bubble: four blocks round
  her block extent and eight above it, in her own frame. That is what D1 always carried. Telling her crew by chat, the
  turbulence event and what is remembered of a player who disconnects used a second rule (the tightest hull within
  three blocks), and now use this one. A player lying dead in the bubble is not taken. `WarpHulls` allows for the tick
  or two by which a hull's published pose and her riders' positions can disagree: a quarter of a second of her own
  speed, and more by the player's own round trip up to ten ticks, is added to the box when her crew are told, never
  when they are carried.
- **A seat decides.** Whoever sits in a ship's seat is aboard that ship and no other. The bubble moves her hull alone,
  so the pilot of a shuttle parked in it stays behind with the shuttle, is not on the roster, and is shown nothing.
  Whoever rides anything else (a boat, a horse) in the bubble is stood up from it before she is moved, as a planet
  crossing does, because a rider cannot be placed while it rides: rider and vehicle then both go with her.
- **Of two bubbles, the nearer hull.** A player in two bubbles is told of one ship: the one whose roster or seat holds
  them, then one in warp whose bubble holds them with no allowance for speed, then the one whose block extent they are
  nearest, and only at the same distance the smaller. A shuttle parked on a deck does not take the crew round it.
- **What a logout remembers is a place aboard her.** Where the player is read, if that is in her bubble; else where her
  last move put them; else, at speed, the nearest point of her bubble. It is never a point she had already left.
- **The roster is taken only as she is moved.** ENGAGE counts who is aboard for the log and keeps nothing.
- **A ship that is gone holds nobody.** In transit she holds her crew by her roster, so a ship deleted there would go on
  telling them of her tunnel. When the engine has had no pose for her for five ticks and is not moving her, she is
  recovered as after a crash (`WARP-LOST`) and nobody is aboard her until she is found. If the engine no longer has
  her at all, her drive is QUARANTINED at once and whoever she left in the corridor is put out on her lane.
- **Leaving is a record (`WarpAudience`).** On the tick a player stops being aboard (they step off, are moved off,
  die, change dimension, fall out of the bubble, or she is lost) they are sent a record that names the ship and says
  they are not aboard her. It carries nothing else about her. Boarding a drive that is busy is told on the tick it
  happens too, and stepping from one warping ship to another is one record, about the new ship. `voidcraft:warp_state`
  is version 3: version 2, then the ship (the id the engine gives her, which her crew's clients already have for the
  hull they stand on) and the aboard flag. Versions 1 and 2 are still read, as records to someone aboard a ship they do
  not name.
- **The client ends at once.** The strip, the spin-up stretch, the reticle, the tunnel, the flash, the shudder and
  every sound of hers played to the viewer stop with that record, with no collapse, shockwave or drop-out sound:
  nothing dropped out round them. What is drawn at a place, the departure seen from outside among it, is not touched.
  A record about another ship starts afresh whatever its request number. A leaving record about a ship the client is no
  longer following changes nothing.
  Someone told within a second that they are aboard again does not hear the same step of the drive begin twice.
- **A silent server still ends it in ten seconds.** A busy drive's record is renewed every five server ticks (250 ms),
  counted in server ticks rather than the warp clock, which a developer timescale slows (ADR-0059). The limit is for a
  server that has stopped talking, and a leaver does not wait for it. This amendment first cut it to 2.5 s and review
  put it back: single ticks of 4.67 s (`verification/2026-11-23-lan-playtest/latest.log`, right after a departure) and
  4.75 s (`verification/warp-crew`) are on record round a warp, and the tunnel must not blink out round the people in
  it. The hum now ends with the tunnel, and a tunnel that ended in silence does not come back to collapse.
- **The pause menu is not silence.** A paused singleplayer game sends nothing, so the clock the display is drawn by
  (`WarpClock`, read through `WarpClient.now()`) leaves out the time it was paused.

Client and server must run the same build for the warp display: an older client refuses a version 3 record, and then
shows its crew nothing of the warp. A client logs that once a connection.

Deliberately unchanged: anyone in the bubble as she moves goes with her, so a player flying beside her within four
blocks sees the spin-up and is carried. Someone who steps through the bubble in transit has two seconds to step back
before they fall out, and sees the tunnel until they do. For ten seconds after a move the server puts back anyone it
placed whom it finds off her (Amendment 3).

Tests: `WarpAudienceTest`, `WarpCrewTest`, `WarpHullsTest`, `WarpLeavingTest`, `WarpClockTest`, `WarpCodecTest`. Live:
`verification/warp-crew/leave.py`, a dedicated server with two real clients: stepping off while she charges, in the
spin-up and in transit, entering warp in a boat, and the ship deleted in transit
(`verification/warp-crew/README.md` has the runs and what they showed).

## Amendment 8 (2026-12-22): Boreshot, the warp seen from inside her

The owner called the warp's look super bad and asked for all of it to be made again. Amendment 6's tunnel and screen
layer are gone (`WarpTunnel`, `WarpHud`, `WarpPalette`), and nothing of them is used again. In their place the drive
builds a gun barrel of big blocks of dark glass round the ship, its **bore**, and fires her down it. The prototype the
owner approved is `verification/warp-visuals/prototype/index.html`; the game is held to its numbers by
`verification/warp-visuals/boreshot`.

- **When it is shown has not changed.** `WarpVisuals` still turns the server's records into a stage and a time, and
  Amendment 7's rules hold: leaving her ends it at once. `WarpConductor` turns that stage and time into every number
  the picture, the room, the view and the sounds are made from. It is one object, asked once a frame by whoever comes
  first (`WarpClient.frame()`).
- **The bore is one full-screen pass** (`warp_sky`), drawn where the space sky is drawn, over the sky and before any
  block. So her own blocks cover it, and it is seen through glass, from outside on her hull, in third person and on
  every viewscreen with no work for any of them. A pixel's direction is turned into the bore's frame, and the walls are
  found by walking out through their blocks, which come from hashes of their own addresses: no texture and no geometry.
- **One step away from the prototype, on purpose.** Once she is out through the end of the bore, the prototype leaves a
  faint second wall over the stars behind her beam, with a hard edge. The game shows only real sky there.
- **It is fixed to the ship** (`BoreView`): ahead is her bow, up her deck's up, from the pose she is drawn with this
  frame. If she rolls, it rolls with her.
- **Its light comes into her rooms.** Two things, both only while it is shown. The light map, which space leaves fully
  lit, sinks (`LightTextureWarpMixin`, `WarpRoomLight`): in transit a little over a quarter of a room's own light is
  left, two fifths under a lamp, and what is always at full brightness (screens, what glows) stays there. Then one pass
  over the opaque blocks (`warp_room`, `WarpRoomPass`) adds the bore's two colours, the light ahead and the light abeam,
  where they get in. It makes a wall's own colours brighter and adds nothing else, so the seams between lit plates stay
  dark. Hull plates are nearly black themselves, so indoors a dark colour is made brighter by more than a light one, by
  up to about four times (`LIFT` and `DARK` in `warp_room.fsh`), or the light would hardly be seen on them. Only her
  walls are lit by it, and only they are drawn by the light map that sinks so far: `WarpLightMap` keeps two, and crew,
  the player's own hand, glass and seats are drawn by the other, which carries a little of the bore's two colours
  itself. The pass, and the sinking for it, come in together over ten ticks once it is known where the light gets to;
  until then her walls have that other map too. Where it gets to: `WindowLight` reads a box of 48 by 24 by 48 of her
  cells round the viewer a few floors a tick and spreads light in from outside through windows and open doors, and from
  a viewscreen that shows a picture as from a window ahead, which is how the Endeavour's bridge is lit. Nothing is
  written to any block or chunk. When the warp ends the light map is worked out as before, to the same numbers.
- **The jump and the drop-out are seen from her deck.** Both move the hull thousands of kilometres and turn her on to
  her lane. The hull and her crew reach a client by different ways, so for a tick or two it has the one at the new place
  and the other at the old. For those frames, two seconds at the most, `AcrossTheJump` takes whoever is aboard to stand
  where they stood in her own frame: the viewscreen keeps its picture, and an eye that artificial gravity held stays on
  her bridge. `WindowLight` passes those ticks over, or her rooms would go dark for a second or two. The server turns
  her crew, and everything else she carries, with her (`ShipCrewCarrier.Look`): whoever watched the viewscreen when she
  jumped still does. In the tick of the move her power is not worked out yet, and her gravity used to read as gone and
  let everyone go: now that is `FIELD_UNKNOWN`, whoever it held stays held (`CrewHoldDecision.placed`), and their client
  waits for the hull before it takes them back aboard. Two more things made her bridge blink there. A ship left behind is held by the client for a frame
  or more, and Valkyrien Skies moves the far plane out to her, where a float loses it and nothing is in view:
  `FarPlane` keeps it within 65,536 blocks, for whoever watches her go as well. Distant terrain
  ([`distant-terrain.md`](../distant-terrain.md)) moves the far plane too, after this, to 4 km or so and only when it
  reads a nearer one from the projection; it can read the capped one, and of an uncapped one it would have made its own.
  And a ship that has been moved has no power until the next solve: her viewer keeps the picture it had until then, a
  second at the most.
- **The view** is shaken and its field of view kicked through the path weapon shocks already use
  (`GameRendererFlakKickMixin`, `GameRendererFovMixin`), and never on a viewscreen's pass. The kick and the shake fade
  with the bore's own cover, so at the end the field of view is back where it was when the bore is gone.
- **The settings each have their own look**, all in the conductor. Reduced motion: no rush, no stretch, no roll, no
  shake and no kick; the bore is lit and built round her and fades away. Reduced flash: no flash at all; the picture
  comes up over 1.3 s. Colour-safe: blue and yellow, and an emergency is told by its shape too. Fast graphics, and
  every viewscreen: 18 wall steps in place of 46, one layer of light bars in place of three, no grain on the blocks.
- **With an Iris shader pack** a core shader of the mod's cannot be used, so the bore is drawn as plain quads
  (`BorePlain`), lit at every corner by the shader's own rules: dark glass with lit edges, grooves with their glow,
  collars, tracers, the ring, the square front and the light ahead. It has no ore, no cracks, no loose blocks and no
  grain. It goes to the pack as lightning, which a pack draws unlit; as plain sky a pack paints its own sky over it.
  The pack may still lay its own clouds or bloom on top. The room pass is left out there and with Fast graphics. The
  light map carries a little of the bore's two colours instead, the same all over her rooms; a shader pack may light
  them in its own way. Her viewscreens show the sky and the bore as the shader draws them, without ships or blocks
  (`ExteriorPicture`): their pictures are the mod's own, not the pack's. The world cannot be drawn into them under a
  pack, which is why they show their status when she is not at warp; until now it was drawn, and the whole screen went
  black while one was in view. Fabulous graphics are the same case, and show the same.
- **What it costs is bounded.** One full-screen pass, 46 wall steps a pixel at the most, 18 with Fast; the smoothing
  of slow slanted edges is a second pass of at most nine reads a pixel, only in transit, and not with Fast. The plain
  bore is at most 4,000 quads, worked out on the processor for each picture. The bore, the room
  pass and the hooks in the game make no object of their own per frame (`WarpFrameObjectsTest`). Buffers, the
  light volume and the targets are freed on a resource reload and on disconnect, and every OpenGL state a pass changes
  is put back. The bore's own picture is freed two seconds after its last use, between two frames: freeing one in the
  middle of a frame leaves the game drawing into no window. Nobody has measured it on a graphics card yet.
- **The strip keeps clear.** On a small window the strip at the top was printed over the ship's alerts. `WarpStripPlace`
  moves it left of them, and under them when the contact picture has the left side. The panel of an orbit entry
  ([ADR-0181](0181-physical-planetary-approach.md)), which is ordered while the drive still cools, stands under the strip.
- **The switches stay.** `-Dvoidcraft.warp.tunnel=off` turns the bore, its light, the shake and the kick off and leaves
  the strip and the sounds; `-Dvoidcraft.warp.visuals=off` turns off everything that is drawn.
  `-Dvoidcraft.warp.sky=plain` draws the shader-pack version without a pack, to look at it.

What still falls short, plainly. A `voidcraft:viewport_panel`, the window of most hulls, is an opaque block: the light
comes in at it and nobody sees out of it. From the bridge of such a ship the bore is seen on her main viewscreen. The
Halcyon's canopy, vanilla glass and an open door show it directly. People, seats and other entities in the room have
the bore's light evenly, from the light map, and not more of it at a window. A viewscreen's picture is made at the end
of the frame before the one it is seen in, so at the jump it shows the tunnel one frame after the windows do.

**Corrected 2026-12-23.** Two checkers played it and read it. What was wrong inside, each with a test that failed first:
every inside view ended with one frame without any blocks (its buffer was freed in the middle of that frame); the view
stayed 8 degrees wide until the bore was gone, then snapped back; the room light lay over the walls like fog; crew and
the player's hand were black shapes in the lit room; the bridge went nearly black until the room light was ready, then
came on in one frame; the main viewscreen still showed the dark before the shot after she had jumped (a new sky now has
every picture taken again in that frame, `ViewscreenPassScheduler.allDue`); and the bore's buffer stayed for good in
another dimension. A login in the middle of a warp could also lose and take back the crew's gravity every 1.2 seconds
(ADR-0079 Amendment 1). Tests: `WarpConductorTest`, `WarpLightMapTest`, `WarpLightOrderTest`, `WarpSkyBufferTest`,
`WarpSkyShaderResourceTest`, `WarpHooksTest`, `WarpFrameObjectsTest`, `ViewscreenPassSchedulerTest`,
`ViewscreenRenderTargetsTest`, `CrewGravityLoginTest`.

## Amendment 9 (2026-12-22): Boreshot, a warp seen from outside

The bubble, the ring and the streak an observer saw (`WarpEventEffects`) are gone. What they see now is the outside of
Amendment 8's gun: a cage of dark glass blocks comes together round the ship as her field fills, a square door opens
ahead of her, the cage draws in and goes dark, and she is fired through it as a bar of light. Two square fronts go out
from where she was, and the blocks fly off and cool. An arrival is the same the other way round: the door opens first,
the shot comes out of it, and she is there. The numbers are the approved prototype's (`src/outside.js` in
`verification/warp-visuals/prototype/index.html`), and `WarpOutsideConductorTest` holds the game to them.

- **The server tells what can be seen, and to whom (`WarpOnlookers`).** Everyone in her dimension within 16 km who is
  not aboard her (Amendment 7's rule, but asked of the dead as of the living: her drive carries only the living, yet
  whoever died on her deck looks out from inside her cage until they respawn, and is told nothing while she is there),
  at most eight ships each, the nearest. `voidcraft:warp_event` is version 2. In place of a point, a radius and a
  heading it carries her box, how she lies and how she moves, a number for the picture, whether it is an emergency, and
  how far on it is; and it has four new kinds: `FORMING` (with how full her field is), `SPINNING_UP`, `OPENING` (three
  seconds before she comes out) and `OVER`. A wait is told again every five ticks. So
  someone who logs in, comes near or steps off her halfway sees the picture from where it has got to. The number is
  random and means nothing; no event names a ship. Version 1 is still read.
- **A hidden ship is never shown.** Nobody is told of a cloaked or camouflaged ship's cage, shot, door or arrival. If
  she hides while it is on, everyone who was watching is told `OVER` on that tick. The only thing left standing is the
  shot of a departure that was seen: where she was, once she has gone, is not a secret of hers.
- **It fits the ship.** `WarpOutsideConductor` scales the prototype's cage (made for a hull 86 m wide, 92 m high and
  300 m long) to her own box and turns it with her: a runabout gets a small cage, the Cosco a very large one, and a flat
  or a stubby hull keeps the shape. It goes with her while she moves. If she is gone before it is over (deleted, warp
  aborted, the server silent for two seconds) the blocks fade out where they are.
- **She is gone at the shot.** The engine takes a hull off a client some time after the server moved the ship, 3.4 s for
  the Bastion here, and she would be seen whole in the middle of her own shot. `ShotAwayHulls` finds the hull that
  stands where the event says one was fired from, by its place and its box, and `VsShipHide` (ADR-0148) keeps it out of
  the picture until the engine has taken it, or until the picture is over. The event still names no ship.
- **One buffer, moved on the graphics card.** The cage is 1,792 blocks in one static buffer whose only data is each
  corner and the number of its block; `warp_cubes` works out where each block is from that number and the clock, and
  nothing is made or uploaded per frame. Seen from so far that a block is under three pixels, on a viewscreen
  and with Fast graphics it is 804 blocks. The door, the fronts, the bar of light and the glare are at most eight shapes
  a ship (`warp_cards`). `warp_shine` adds the shot's light to the hulls near it, of a ship that comes and of one that
  goes, for at most two ships at once, only while it is bright; not on viewscreens and not with Fast graphics. (The
  prototype has no other hull beside a departure, so its numbers do not say this; without it a ship parked beside one
  stayed black next to the flash.)
- **It is part of the world.** Drawn after blocks and entities and before glass, with the depth test: a hull in front of
  it hides it, and it can be seen through a window, from the cage itself and on every viewscreen. A big ship's door is
  kilometres ahead; what lies past half of what the game draws is drawn nearer at the same place on the screen, so
  nothing is cut off. The engine moves the game's far plane out to the furthest ship it holds, and for a frame or two
  after a shot that is the one in the corridor, millions of blocks off, where a depth buffer tells nothing apart. So
  the far plane is believed up to 8,192 m and no further.
- **A shot near by shakes the view**, a third of a degree at the most, less with distance, through the same hook as
  weapon shocks. Not with reduced motion or reduced shake. The hook (`GameRendererFlakKickMixin`) used to stand on the
  last line of `GameRenderer.bobHurt`, which the game reaches only for a player who is being hurt: nobody else ever
  felt this shake, nor the crew's (Amendment 8), nor a flak cannon's kick, nor a crash (Issue #684). It now runs on
  every way out of that method, once each time (the game calls it for the view and again for the hand), and
  `ViewShakeHookTest` holds it to the game's own code. So those two older shakes, which follow the same settings, are
  felt for the first time too.
- **The settings.** Reduced motion: no shot, no bar and no fronts; she and her cage fade into the light and out of it.
  Reduced flash: no flash and no glare, and the light comes up slowly. Colour-safe: blue and yellow, and an emergency
  keeps its broken, crooked blocks. With an Iris shader pack the blocks and the light are plain coloured faces
  (`OutsidePlain`, at most 6,000), through a shader of the game's own. They have the same places, colours and motion as
  the blocks of `warp_cubes`, drawn out by the shot and tumbling after it, but no bright cut edges; a front is a soft
  ring with 60 squares of light in it instead of many hundreds, and the bar and the door are flat boxes without a glow
  that reaches round them. They go to the pack as lightning, as Amendment 8's bore does: a pack lights plain colours and
  may give a whole face one corner's colour. The blocks write no depth there, because a pack lays its fog over whatever
  does, and past the view distance that is all fog (with Complementary Reimagined the cage at the shot was dark blue);
  so they are drawn with the farthest first (`FarFirst`, whose room is made once). The price is that light behind a
  block shines through it.
- **Sound.** Only a shot that has just happened is heard (`WarpClient`): someone who comes to see it late, or a wait
  that is told again, plays nothing.

Lumen has no tool for this: it is only a picture, and no console shows or controls it. `-Dvoidcraft.warp.visuals=off`
turns it off; `-Dvoidcraft.warp.sky=plain` draws the shader-pack version without a pack.

**Open, for the owner: a charged ship gives her place away.** From the moment her field begins to fill until she goes,
however long she waits, everyone within 16 km who is not aboard is sent her exact place, box and motion four times a
second, whatever their sensors hold. That is five times as far as a survey array reaches (3,200 m, and 4,800 m for a
capital one) and more than a hundred times as far as the engine sends her hull. It follows from the rule above: a cage
cannot be drawn without saying where it is, and a changed client can read what is drawn. Only a cloak or camouflage
hides it. It could be cut without touching the shot, for example by telling of the wait only as far as sensors reach.
Until that is decided the rule stands. The client's own log no longer helps: it names the event and not the place,
unless it runs with `-Dvoidcraft.bridgeDiagnostics=true`.

What still falls short, plainly.

- Valkyrien Skies sends a ship to a client only within `shipLoadDistance` (128 m unless the operator raises it). Farther
  off the cage, the shot and the fronts are seen, but not the ship in them. After an arrival her hull comes in as fast
  as its chunks are sent and built, a piece at a time, after the flash: on the slow machine of the pictures the Halcyon
  was whole after about a second, and of the Bastion only the first pieces stood after three. So she is not lit gold by
  her own shot, as in the prototype.
- The side of a hull that is turned from the star is nearly black, as it is everywhere in space. Only the shot itself
  lights it.
- The shot's light on hulls throws no shadows. A planet does not hide a ship behind it: planets are drawn as sky.
- A shader pack draws its own clouds across space, in front of a warp too, and only Complementary Reimagined was tried.
- Nobody has measured it on a graphics card yet.

**Corrected 2026-12-23.** The same two checkers, outside: no shot shook the view of a player who was not being hurt;
whoever died on her deck was shown her cage and door from outside; and the client's log wrote down where a ship charged.
Each is as said above now, with a test that failed first (`ViewShakeHookTest`, `WarpOnlookersTest`,
`WarpOutsideConductorTest`). Three rules that held but had no test have one: a hull longer than an event can say is told
as the longest it can, a hull is known by its beam as well as its height and length, and the blocks are drawn with an
alpha of 0 unless a shader pack is on, so that the sun does not light them twice.

## Amendment 10 (2026-12-26): one mover at a time, and who her gravity holds

A warp and a planet crossing both move the whole ship, and neither knew of the other. Engage pressed in the last
seconds before Earth's capture line quarantined the world three times out of three.

- **A crossing in hand refuses ENGAGE** (`BLOCKED`, "planet crossing", `WarpBlockers`), from the moment it is armed
  until she is handed back.
- **An engaged drive refuses a crossing** (`warp`, a `TransferCompatibility` participant), and an orbit entry still on
  its way to the planet ends as `CANCELLED` by name when she engages.
- **A spin-up that space ends for vents.** An ordinary warp did not look where she was once she had engaged. If she is
  no longer in open space during the three seconds, the field is vented (`NOT_IN_SPACE`) as in a gravity well, and
  nothing sends her to the corridor from a planet's sky.

Artificial gravity ([ADR-0079](0079-artificial-gravity-and-inertial-dampers.md) Amendment 6) now places held crew by
their feet on her deck, on both sides, and a warp jumps her 7,900 km between two ticks:

- The client keeps a held player where they stand until its own copy of her has made the jump too. It carried them back
  to where she had been.
- Who logs in aboard is remembered through a jump that comes before their client is ready. The jump's own re-seating
  had forgotten them.
- The roster of a jump, and the place of who logs out aboard, are taken by their feet too (`WarpCrew.Person.feetIn`):
  the eye, then its height down her own up. They were taken by the player's position. Those are one point on a level
  hull, but a planet lets a ship go tilted in space, and there her next jump put a rider 2.6 blocks from where they
  stood.
- Whom her gravity holds stands where it holds them (`WarpRuntime.useFootings`). A player's position is up to five ticks
  behind a ship in flight, so who logged out of her at speed was remembered at the nearest point of her bubble to it,
  up to four metres outside her hull, and was put there if she had warped before they came back. A jump itself was not
  touched by this: a spin-up holds her still.
- Who logged out aboard and comes back after she has warped is put aboard in the world she is in by then
  (`WarpRuntime.placeRejoined`). The warp always took space for it, so after a warp and an entry into a planet they were
  put in space at the numbers of her place over the ground, a moment after the planet runtime had put them aboard. They
  are then kept there until their client is ready, as ADR-0079 Amendment 6 has it for every login under way.

## Consequences

- A warp costs two native moves and the chunks prepared for her; the space between systems is never loaded.
- Falling out of the bubble leaves a player at the lane point, between the stars, by design. Her crew are raised
  `MAN_OVERBOARD` (critical, announced) and told who and where, and the star map marks the point on the lane
  (`NavMapView` markers, at most 8).
- The Conn seat does not open the star map yet (it has no console menu).
- A server watchdog kill shortly after an arrival was seen in several real-client captures before D2's preparation
  was narrowed and its release spread out; whether that removes it is for the live runs to show, and the pull request
  says what they found.

## Evidence

- Unit: `WarpMachineTest`, `WarpDriveModelTest`, `WarpRecoveryTest`, `WarpCommandHandlerTest`, `WarpStoreTest`,
  `WarpCodecTest`, `WarpVisualsTest`, `WarpCuesTest`, `WarpCoilFittingTest`, `WarpPreparationTest`,
  `WarpHazardHookTest`, `WarpHazardCatalogTest`, `NavMapCodecTest`, `CelestialSightingTest`, `WarpEmergencyTest`,
  Amendment 7's `WarpAudienceTest`, `WarpCrewTest`, `WarpHullsTest` and `WarpLeavingTest`, and Amendment 8's
  `WarpConductorTest`, `BoreViewTest`, `WarpSkyLookTest`, `BorePlainTest`, `WindowLightTest`, `WarpRoomLightTest`,
  `AcrossTheJumpTest`, `FarPlaneTest`, `ViewscreenLifecycleIntegrationTest`, `ShipCrewCarrierTest`,
  `WarpStripPlaceTest`, `ExteriorPictureTest`, `CrewHoldDecisionTest`, `CrewGravityTest`,
  `GravityGeneratorPowerIntegrationTest`, `WarpSkyShaderResourceTest` and `WarpRoomPassTest`.
- Unit, Amendment 9: `WarpOnlookersTest`, `WarpCodecTest`, `WarpOutsideConductorTest`, `OutsideCubesTest`,
  `OutsideViewTest`, `OutsidePlainTest`, `FarFirstTest`, `ShotAwayHullsTest`, `ViewShakeHookTest` and
  `WarpOutsideShaderResourceTest`. Live: `verification/warp-visuals/outside.py`.
  Run of 2026-12-23 with a client that logs as a player's does (`--as-played`): seen by a player's own eyes 112 m off,
  the shot of a departure and that of an arrival turn the view by up to 0.38 degrees, a player who was never hurt; with
  reduced shake and with reduced motion by nothing. A crew member who died as she spun up was told nothing from outside
  for the three seconds until she went. None of the six events in the client's log says where.
- Live: `verification/issue-43-warp/live/warp_live.py` (a dedicated server, the Endeavour, Sol to Alpha Centauri) and
  `verification/warp-visuals/capture.sh` (a real client under Xvfb; `WARP_VISUALS_UI=1` gives every order through the
  panels' keys).
- Not yet run live for Amendment 5: the emergency override needs a run of the first of the two live checks above.
- The live runs build their ships 40 km from the middle of Sol, where a hull and her crew burn since
  [ADR-0180](0180-environmental-simulation-engine.md). They all start their server with `-Dvoidcraft.environment=off`,
  and `WarpRigsBesideSolTest` holds them to it.
- Amendment 8's look is judged from `verification/warp-visuals/capture.sh`'s pictures beside the prototype's: see
  `verification/warp-visuals/README.md`. The same run counts, frame by frame over the jump and the drop-out, how often
  the pilot's eyes were off her deck, turned, or before a blank viewscreen: none of 162 and none of 285.
