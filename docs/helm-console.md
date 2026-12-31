# The Helm console

Issue #166 redesigned this console, and
[ADR-0051](decisions/0051-helm-console-instrument-redesign.md) records its decisions. A pilot flies
the ship by these instruments: speed and heading, altitude, attitude, commanded-versus-achieved
thrust, named propulsion problems, and who holds the stick. Issue #283 added a throttle, an
autopilot, waypoint entry and a Helm target, and
[ADR-0077](decisions/0077-helm-throttle-autopilot-and-navigation-target.md) records those. The throttle
slider and the power distribution came with task #35, and
[ADR-0098](decisions/0098-helm-power-distribution-and-courses-handed-back.md) records the distribution. The
flight view (task #34) is [ADR-0099](decisions/0099-helm-flight-view.md).

## Layout

The panel is Tactical's 476×266 scaled pixels, which fits a 1080p screen at the default GUI scale, in
two columns: every reading on the left, the keys on the right.

```
┌ Helm                          [FLIGHT][ NAV ]                                           ┐
│ Control: HELD by Pilot                   │ [ Port  ] [Forward] [Starboard]              │
│ Status: SATURATED                        │ [ Yaw ← ] [ Back  ] [ Yaw → ]                │
│ Fault: —                                 │ [  Up   ] [All Stop] [ Down  ]               │
│ Speed 12.3 m/s  Forward                  │ [Pitch↑][Pitch↓][Roll ↺][Roll ↻]             │
│ Altitude Y 96.5 m  V/S -1.5 m/s          │                                              │
│ Attitude HDG 212°  PITCH -2°  ROLL 4°    │ Power                          [ Balance ]   │
│ Throttle: 35%          [██████|░░░░░░░░] │ ENG  ■ ■ ■ ■ ■ ■ □ □   ×1.50                 │
│ Thrust 25.4 MN  Up                       │ SHD  ■ ■ ■ ■ □ □ □ □   ×1.00                 │
│ Achieved: 60%          [█████████░░░░░░] │ WPN  ■ ■ □ □ □ □ □ □   ×0.50                 │
│ Assists: HOVER                           │                                              │
│ Excluded: 1 DESTROYED, 2 POWER STARVED   │                                              │
│ Degraded actuators: 1                    │                                              │
│ Ship condition: WARNING                  │                                              │
│                                          │                                              │
│ Autopilot: GO TO · EN ROUTE              │                                              │
│ Dest X 1200  Y 96  Z -3400               │                                              │
│ Route 1.52 km  BRG 212°  ETA 2 min       │ [ -10% ] [ -1% ] [ +1% ] [ +10% ]            │
│ Target: #7  840.0 m                      │ [          EMERGENCY STOP          ]         │
│ Tow: TOWING                              │                                              │
└──────────────────────────────────────────┴──────────────────────────────────────────────┘
```

The NAV page swaps the maneuver grid for the waypoint display and keypad, the autopilot modes and
the Helm target keys:

```
│ Waypoint (world)                                        │
│ > X  1200                                               │
│   Y  96                                                 │
│   Z  -3400                                              │
│ [ X ] [ Y ] [ Z ] [+/-] [DEL]                           │
│ [ 7 ] [ 8 ] [ 9 ] [ 0 ] [CLR]                           │
│ [ 4 ] [ 5 ] [ 6 ] [ MARK HERE ]                         │
│ [ 1 ] [ 2 ] [ 3 ] [   GO TO   ]                         │
│ [ HOLD ] [APPROACH] [FOLLOW] [AP OFF]                   │
│ [ NEXT CONTACT ] [ CLEAR TARGET ]                       │
│ T or / at the Helm: /helm goto x y z                    │
```

**Eighteen fixed rows.** Every reading is always drawn, in the same place, whether or not it has
anything to say — a console with nothing excluded still draws the Excluded row, reading `NONE`, and an
autopilot that is off still draws its Dest and Route rows, reading `—`. Nothing on this console moves
based on what arrives, the same rule Issue #162's Tactical console follows.

**Nothing overlaps.** The throttle and achieved-thrust bars sit on their own label's row, to its
right; under it, the achieved bar's lower edge met the next row and the Assists line read as drawn
over it. `HelmConsolePanelTest` audits the whole panel in the client's own font: no reading is cut in
any representative state, no two lines overlap, no bar touches text, no key overlaps another key or
text, and every key's label is drawn whole. Only an extreme row — all six exclusion reasons at once —
is cut, with an ellipsis, inside its column.

**Pages.** FLIGHT and NAV switch on the client, with no server round trip; the throttle row and the
emergency stop are on both.

**Commands.** The nine maneuver presets, the four attitude keys (pitch up and down about the ship's
`-X`/`+X`, roll to port and to starboard about `-Z`/`+Z`, right-handed like yaw) and the emergency stop
submit `HELM_SET_INTENT` through ADR-0018's pipeline. The throttle keys and the throttle slider submit
`helm.set_throttle`; the power pips and Balance submit `helm.set_power_distribution`; the autopilot keys and `/helm` submit `nav.set_autopilot`; the Helm target keys submit
`nav.set_target`. The keypad keys only type: the buffer is on the server, one per console.

## Throttle

The throttle is a lever on the ship's Helm, 0 to 100%, 100% by default. The ±10% and ±1% keys step it.
The throttle bar is also a slider: press on it and drag, or scroll over it, to set the lever in 5% steps.
While you drag, the bar and its reading (`→ 80%`) show where the release will set it, and they keep showing
that until the console reports the new setting. It
scales the **stick** — every maneuver, attitude and climb key — and nothing else: weight support, the
level-hold, damping and the emergency stop are what they are at 100%, so at 10% she still hovers,
holds her altitude, levels and stops. At 0% every key is a centred stick. It stays where the last
pilot left it; a restart puts it back at 100%.

10% asks for a tenth of what a full key asks for, which is not the same as a tenth of what she can
do: a full Forward key asks the Endeavour for 19.6 m/s² and her main engines give about 4, so on her
the lever bites below about 20%.

## Flight view

Press **V** at the Helm, or the **VIEW** tab beside FLIGHT and NAV, to put the panel away and fly her from
outside. V again brings the panel back; Esc leaves the console as always. You are still in the seat: the lease,
the course and every key are the panel's.

- **The camera** stands behind her and above, a little more than her length back (normally at most 400 m), and follows her
  heading. It does not roll or pitch with her, so the horizon stays level.
  Solid world blocks and other moving hulls shorten its boom, with room for the near plane; it returns smoothly
  when clear. The same checks apply to the seated chase view. If another hull covers even the exterior anchor,
  the normal deck/seat camera is used until an external position is safe (Issue #518).
- **The strip** at the top right shows the panel's readings:
  - speed, heading, pitch and roll;
  - altitude and vertical speed;
  - throttle and power split;
  - the autopilot and its route;
  - the Helm target and status.

  It also names the keys.
- **The plot** at the bottom right is heading-up: ahead is up and starboard is right.
  - It marks her and the destination the autopilot is flying to, on its bearing, with its distance.
  - It is scaled to the smallest ring that holds the destination, from 100 m to 25 km.
  - Contacts stay on the combat HUD's plot at the top left.
- **The keys** press the panel keys of the same name:

  | Keys (defaults) | Panel keys |
  |---|---|
  | your movement keys | Forward, Back, Port, Starboard |
  | Jump, Sneak | Up, Down |
  | ← → | yaw |
  | ↑ ↓ | pitch |
  | Z C | roll |
  | X | All Stop |
  | the scroll wheel | throttle ±5% |

  They are listed and rebound under Controls → Voidcraft Helm. As on the panel, a maneuver holds until you change
  it.

## Power distribution

The FLIGHT page divides her power between **engines**, **shields** and **weapons** in twelve pips. Each
system holds 2 to 8 pips, and four each is balanced: how every ship runs until someone touches it.
Click a pip to give that system that many pips (the first pip counts as two). The other two share what
is left, in proportion to what they had. **Balance** puts all three back to four. Each row shows its
pips lit, bright above four and amber below, and its factor: its pips over four, `×0.50` to `×2.00`.

- **Shields.** They recharge at the factor times their rate, as long as the reactors can serve it.
- **Weapons.** Energy weapons charge, and so refire, at the factor times their rate. Torpedo and missile
  launchers are unchanged.
- **Engines above four.** Every thruster and engine is rated for the factor times its thrust, and draws
  the factor times its watts. If her reactors cannot serve that, she is power-starved, and the Helm says so.
- **Engines below four.** Your stick, and the autopilot's, push at the factor times the throttle. Weight
  support, levelling, damping and the stops are not scaled, so taking power from her engines never lets
  her sink.

Like the throttle, the distribution stays where the last pilot left it, a restart puts it back to
balanced, and only the pilot holding the Helm can change it. `inspect flight` line 1a ends
`power=E4 S4 W4`.

## Autopilot

The autopilot flies her by moving the same stick the keys move, through the same throttle,
allocator and engines. It is **HOLD** (hold where she is), **CRUISE** (keep going ahead), **GO TO** (fly to the waypoint and stop
within 3 m and 0.5 m/s), **APPROACH** (close on the Helm target to 60 m, beside it at its height, and
stop), **FOLLOW** (keep that station as the target moves), or **OFF**.

- It plans its stop from what her working thrusters can actually push against her motion, measured
  every tick from the allocator, and plans on half of it. The Endeavour stops on two 250 kN bow
  thrusters, so she approaches a mark at about 3 m/s and takes half a minute over 60 m; a ship with
  proper retro thrust closes faster.
- GO TO turns her toward the waypoint while she is more than 20 m out; APPROACH and FOLLOW keep her
  facing the target.
- **Any maneuver or attitude key takes the stick back**, as do All Stop, Emergency Stop and AP OFF;
  the Autopilot row then reads why (`OFF (manual key)`).
- **ORBIT** (ADR-0093) circles the Helm target at a standoff, at the height she had when it engaged, as fast
  as her thrust can hold her on the circle (at most 30 m/s). It is what ENGAGE ALL flies; the console has no
  key for it, and `/voidcraftdev helm <ship> autopilot` does not take it yet.
  Round a hull the seat was shown a silhouette of (a `BETTER` or `DEEP` scan, ADR-0134), the circle clears that
  silhouette's plating at her height, not the hull's box. A capital hull's box is mostly empty space, and round it
  she circles out of her guns' reach (ADR-0095 Amendment 1). `-Dvoidcraft.helm.silhouetteStandoff=off` draws it
  round the box again.
- **CRUISE** keeps going: ahead on the heading she has when it engages, level at her height, at the
  throttle's share of cruising speed, until a key, All Stop or AP OFF stops it.
- **A course keeps flying when you leave** (ADR-0091). If the autopilot is flying anything when you
  close the console, walk away or log out, a server seat takes over the Helm and flies it on. That
  covers CRUISE, GO TO, HOLD, APPROACH and FOLLOW. For APPROACH and FOLLOW, the server seat finds the
  same target again from its own sensor picture.
  - The next person to sit at the Helm gets the controls and the course, still flying. An APPROACH or
    FOLLOW is re-aimed at the same target in their own sensor picture, which their Helm then shows as
    its target (ADR-0098 D4).
  - On a ship with two Helm consoles (the USS Cosco), a pilot who sits down at the *other* one after the course
    was kept takes the controls too, so their keys work, but the course ends: a lease cannot move between
    consoles (ADR-0100). A pilot who was already sitting at the other console, holding a lease without the flight
    token, is not freed by that: close the console and sit down again.
    The same goes for ENGAGE ALL: sitting down at either Helm console watches it, and a key takes the ship.
    ENGAGE ALL will not start while a pilot holds the flight token at either.
  - `/voidcraftdev inspect helm` reads `helm course kept …`.
  - With nothing set, she holds station where she is, as before.
  - A kept course is not saved: after a restart it is off.
- The Autopilot row reads `NO THRUST` with the lever at 0%, and `TARGET LOST` when the Helm target can
  no longer be navigated by — she holds where she was.

## Entering a waypoint

Waypoints are **world** coordinates, the ones the F3 screen shows. On the NAV page press X, Y or Z,
type the digits (+/- for the sign, DEL to delete one, CLR to clear all three), then GO TO. MARK HERE
enters the ship's own position. GO TO refuses, with a message, a waypoint with a blank axis or one past
the world border.

Or press **T** (chat) or **/** (command) at the console: a chat line opens over it, without closing
it, and returns to it when sent:

```
/helm goto <x> <y> <z>          # ~ is relative to you, as in every Minecraft command
/helm autopilot off|hold
/helm cruise                    # keep going ahead, level, until told otherwise
/helm autopilot approach [standoff]
/helm autopilot follow [standoff]   # standoff in metres, 10 to 2000, 60 by default
/helm orbit enter [<face> <u> <v>]  # Earth, the Moon or Mars: fly the interception into its upper orbit (ADR-0181)
/helm orbit leave                   # in a planet's upper orbit (23.2 km up on Earth): be released into space
/helm orbit cancel                  # withdraw the request, or cancel the crossing before it moves her
```

`/helm orbit` submits `voidcraft:nav.planet_transition` ([ADR-0170](decisions/0170-production-planet-handoff.md)).
The server decides which body: the one whose surface world she is in, or in space the one whose capture line she is
nearest. In space an accepted entry is not a teleport ([ADR-0181](decisions/0181-physical-planetary-approach.md)): the
server solves an interception onto the body's predicted track from her real thrust, mass, damage and power, engages
the autopilot in the new INTERCEPT mode, and re-solves it as the body moves. She crosses into upper orbit only when the
body's capture line physically reaches her, where she is, with her attitude and her own velocity. The panel under the
console (and in the flight view) shows the status (INTERCEPTING, HOLDING FOR BODY, MANUAL, CAPTURE IMMINENT, NO
SOLUTION), the distance to the capture line, the closing rate, her speed relative to the body, the ETA and the
acceleration counted on. A manual key takes the stick and keeps the approach; `/helm orbit enter` again hands it back;
`/helm orbit cancel` ends it. A hull whose thrusters cannot fly it is refused as INCAPABLE, one the body has passed as
out of range, and an approach that loses its thrust or its window ends by name. A warp to one of them asks for this
by itself on arrival (ADR-0170 A7), and a console still open when a warp moves the ship keeps its operator. A refusal (out of range, wrong region, an engaged autopilot or a tractor link, a
transport in flight, restyled blocks, too many aboard, another crossing in hand) is named in a panel at the top of
the screen, which also shows each stage of the crossing and its progress, and on the loading screen while the world
changes. Climbing past 46,528 m above a face releases her into space on its own.

`/helm` is not a developer command: any player may use it, but only while seated at a Helm console
and holding its lease, and it goes through the same station pipeline as the keys.

## The Helm target

**NEXT CONTACT** selects the next contact this seat can navigate by — one its own sensor picture has
plotted with a position — and **CLEAR TARGET** drops it. It is the Helm's own selection, separate from
Tactical's designation: the Helm holds FLIGHT and NAVIGATION, not fire control. The Target row reads
its token and believed range, or `LOST` once the seat can no longer navigate by it. APPROACH and FOLLOW
steer on what the seat believes about the contact, not on where it really is.

## Star map

**STAR MAP**, under the keypad on the NAV page, opens the ship's navigation charts over the console (Issue #42,
[ADR-0169](decisions/0169-navigation-destinations-routes-and-helm-map.md)): the galaxy down to a planet's orbits and
surface targets, what the ship knows of each, and the FASTEST and SAFEST routes to any charted place, leg by leg, with
distance, time, warp and energy. The seat and its lease are kept while the map is up. Only the seat holding the Helm can
**CONFIRM** a route, which the server plans again from the ship's own charts; the route is the ship's, so every Helm
sees it. **LIST** shows the whole map as text. See [`navigation.md`](navigation.md).

## Weight support: lifting off and holding altitude

Every key arms the **hover** assist (the Assists row reads `HOVER`). It asks the ship's actuators for
one gravity straight up in the world, on top of whatever the key asks for, so:

- **On the Endeavours, Up and Down climb and sink at full power** while held: her lift engines on the way up (less a
  15 % reserve so she can still hold herself level; tilted past 3° she stops asking for more than her weight until
  she levels), and on the way down a free fall. Releasing the key brakes a climb with gravity and her dorsal mains,
  and a sink with her full lift. The throttle scales it and sets her climb speed
  (500 m/s times the lever: 10 % is a 50 m/s climb). **Fine Hover** (FLIGHT page, beside Balance; the throttle
  readout says `FINE` while it is on) toggles the precise hover for landing and positioning: Up and Down at a steady
  10 m/s, times the throttle, exactly as before. Every other Helm starts in Fine Hover and flies as it always has; the Endeavours' fit-out
  switches theirs to full power, and any pilot can toggle either way. The mode, like the throttle, is not saved across
  a server restart. The autopilot always flies its vertical on the Fine Hover rate
  ([ADR-0064](decisions/0064-lift-engines-and-weight-support.md) Amendment 1). The old 10 m/s limit was there
  because a fast climb carried her pilot out of the Helm's reach; crew reach, gravity holds and block use are now
  measured in her own frame (ADR-0079 Amendment 1), and the live runs in `verification/moving-endeavour/` walk,
  place blocks and work every console while she climbs and sinks at speed.
  **In Fine Hover, in clear air, the 10 m/s rises** ([ADR-0170](decisions/0170-production-planet-handoff.md)
  Amendment 1, `ClearAirCorridor`): above the world's build height and 256 m (y 576 in the Overworld), where no block
  can stand, a held Up or Down flies `min(200, sqrt(10² + 2·B·h))` m/s at `h` metres above that floor, a braking curve
  that brings a descending hull back to 10 m/s exactly at the floor, so a descent from the capture line at 46 km
  takes about six minutes and lands at 10 m/s. `B` is at most 1 m/s² and never more than half the lift she has to
  spare (a hull with none keeps 10 m/s). Full power ignores it, the autopilot does not fly it, and space is unchanged.
  `inspect flight` line `1a nav:` ends `climbLimit=` with the limit where she is.
- **Up** from rest on a pad lifts her straight off — no forward speed needed — as long as she has
  something that pushes up (the Endeavour has twenty-four ventral lift engines in her keel,
  `voidcraft:lift_engine`, 60 MN against about 24.5 MN of weight).
- **All Stop** centres the stick and holds her altitude: with Up and Down released, hover damps her
  climb or sink rate out (live: without it one Up press left her climbing at 36 m/s through two
  thousand metres), braking a fast climb with gravity and her downward thrust together and a fast sink with
  her full lift. Horizontal speed still coasts. In Fine Hover **Down** eases her lift until she sinks at a steady
  10 m/s, then carries her whole weight on the way down; **Emergency Stop** damps her to rest in the air,
  level, still carrying her weight.
- **Yaw keys turn her at a steady rate** (about 14° a second) while held, rather than spinning her
  up for as long as the key is down (live: a held Yaw Left reached 42° a second and carried the pilot
  out of reach of the Helm).
- **Pitch and roll keys tilt her, to 20° at most**, and hold that tilt while the key is down; let go
  and she levels (live: a rate command held for two seconds put her at 59° nose-up and her pilot
  slid off the Helm).
- A pilot who stands up from the Helm leaves a flying ship **holding station** (stick centred,
  velocity damped, weight carried) instead of falling; a ship that never lifted off stays idle.
- **She keeps herself level.** In hover, every axis you are not pressing is held: pitch and roll are
  brought back to level (world-up), and yaw is damped. Hold Pitch Up and she pitches to 20°; let go and
  she levels. Without this a climb tipped over on the small torque left between the solve's centre of mass
  and the one Valkyrien Skies integrates about (live: 37° in a four-second climb, then over on her
  back). When the thrusters cannot give everything at once, attitude comes first, then weight
  support, then the maneuver you asked for.
- Weight support is not a maneuver: it is left out of the main engines' 15° alignment test, so
  Forward still uses the main engines while she hovers. A hull with nothing that pushes up is not
  asked for support at all, so ships without lift engines fly exactly as before.

A lift engine is a main engine's 2.5 MN with no alignment cone; place it nozzle-down (its facing is
where the exhaust goes) against a conduit. The orientation dialog (sneak + right-click the placed
block with an empty hand) turns any nozzle, mount or array to the side you want; see
[`orientation.md`](orientation.md). [ADR-0064](decisions/0064-lift-engines-and-weight-support.md)
records the decision.

## Flying in space

The Helm flies a ship one of two ways, and picks which from where she is: **ATMOSPHERE** in any
dimension with gravity, **SPACE** in `voidcraft:space`, where Valkyrien Skies applies none
(`FlightEnvironment`; `inspect flight` line `1a nav:` ends `env=ATMOSPHERE` or `env=SPACE`). Nothing
needs switching by hand.

In space there is no weight to carry and nothing that will ever slow her, so hover holds her **still**
instead of carrying her:

- **Up and Down** climb and sink at full power (or a steady 10 m/s in Fine Hover), and **letting go stops her where she is**,
  as in the overworld. With no gravity to bring a climb back, the hold brakes it with thrusters that
  push **down**.
- **All Stop** holds her at rest, not only at her altitude: with no translation key held, the hold damps
  her speed across the world too, because in space a hull let go at speed would otherwise drift for ever.
  While you hold Forward (or any key but Up and Down) she is yours: nothing is damped against it, so the
  main engines' alignment cone sees your key alone.
- **A hull needs thrust that pushes down to stop a climb in space.** Lift engines only push up. Before
  this, the Endeavour had nothing that pushed down: one Up press left her rising at 7.4 m/s through
  every All Stop and Down after it, and the levelling her one-way lift engines made pushed her on a
  little faster. She now carries four main engines in her spine nozzle **up**
  (`EndeavourHull.DORSAL_ENGINES`, 10 MN), and the Strake eight (`StrakeHull.DORSAL_ENGINES`, 20 MN, where
  her four dorsal thrusters gave 1 MN). A ship you build yourself needs the same: a main engine or a thruster
  nozzle-up near her centre of mass, against a conduit.
- **A main engine pointing the hold's way is used for it.** Main engines are admitted by their 15° cone
  against the maneuver you ask for, and the hold is not a maneuver, so dorsal main engines used to sit out
  every hold: the USS Tempest, whose only down thrust they are, was braked by one 4 MN thruster and climbed
  on at 9.8 m/s through All Stop and Down, live. In space a main engine whose cone admits the hold's own
  direction is used for it too (`PropulsionSystem.admittedForTheHold`, from 0.01 m/s² of hold, so a hull at
  rest does not flicker them). Under gravity nothing changes, and no hover maneuver comes within a dorsal
  engine's cone, so in the overworld a ship flies exactly as she did before she carried them.

`SpaceHoldIntegrationTest` flies the Endeavour and the Strake in space: Up, All Stop, Down, All Stop, and she
must stop and stay. `scripts/space-hold-smoke.sh` flies the same on a real server with a real client, and the
Tempest too with `SPACE_HOLD_TEMPEST=1`.

## Collision warning and impact (Issue #685)

Above the panel (and in the flight view) the Helm shows two lines from the server, in text so they read with colour and
motion turned off:

- the warning: `CAUTION`/`COLLISION` `CONTACT`/`TERRAIN`, the time to contact and the closing speed, or
  `TERRAIN NO DATA` when the ground ahead is not loaded. Contacts are only those her own sensors hold; a cloaked ship
  gives no warning. See [`collisions.md`](collisions.md) ("Crew alerts").
- the result of her last collision for ten seconds: `IMPACT: FWD HULL 12.4 m/s`, or `SCRAPE: ...` for a slide.

## Where every value comes from

| Row | Source |
|---|---|
| **Control** | `voidcraft:bridge_readout`'s `ControlLeaseProjection` for the station this seat is seated at: held, by whom (an already-resolved display name), and the sharing rule. Falls back to the physical console's own `tokenHeld` boolean until that channel has delivered a reading. |
| **Status** | `HelmStatus`, ten members, each a distinct word and severity. `POWER_STARVED` and `ALLOCATOR_FAILED` read as different words and the same severity — the fix differs, not how urgent it is. |
| **Fault** | When the status is `ALLOCATOR_FAILED`, why — `PropulsionFaultCode`, four members, each its own player-readable reason — and `—` otherwise. ADR-0051 put it in parentheses after the status; at 228 pixels the shortest reason ran past the column (ADR-0077). |
| **Speed** | The magnitude of `KinematicsSample.linearVelocityMetresPerSecond`, plus the dominant ship-local axis of the velocity vector, named the same as the maneuver buttons (Forward/Back/Up/Down/Port/Starboard). The sample is in world axes, so the server turns it onto the ship's own axes before publishing it; until ADR-0062 it did not, and a hull not facing world `+Z` named the wrong direction. |
| **Altitude** | The ship's world Y from the last kinematics sample, and its vertical speed, signed, in the Helm's status slots. |
| **Attitude** | This client's own reading of the ship's Valkyrien Skies render transform — never a new per-tick server cost. Reads `N/A` until this client has a loaded transform for the ship. Heading is clockwise from above, as a compass and Minecraft's own yaw are: a turn to starboard raises it. |
| **Throttle** | The ship's Helm throttle lever, in thousandths, as a percentage and a bar. |
| **Thrust** | The magnitude of the allocator's last requested (commanded) force, with an SI prefix to three significant figures (`840 N`, `8.40 kN`, `25.4 MN`), plus its dominant ship-local axis. |
| **Achieved** | How much of that requested magnitude the allocator actually delivered, as a percentage and a bar. The bar's fill is the achieved fraction; its colour bands by the *gap* — a small red bar reads as a real problem, not a coincidence. |
| **Assists** | Which of hover, damping, heading-hold, and velocity-match are currently armed on the held intent, or `NONE`. |
| **Excluded** | Every named `ActuatorExclusionReason` with at least one actuator this tick, in the allocator's own reduction order (destruction first, alignment last), or `NONE`. Never a per-actuator name — nothing in the propulsion model has one. |
| **Degraded actuators** | Actuators the component registry reports as not fully healthy, independent of whether the allocator itself excluded them this tick. |
| **Ship condition** | The ship's ambient alert level, the same four-word ramp every bridge console's border follows. |
| **Autopilot** | `AutopilotView`: the mode and status while engaged, or `OFF` and why it last let go. |
| **Dest** | The autopilot's destination in whole world blocks: the waypoint, the held point, or the stand-off point beside the target. |
| **Route** | Distance (m, or km from 1 000 m), compass bearing from the ship, and ETA at the current closing speed (`—` when she is not closing). |
| **Target** | The seat's own Helm target, on `voidcraft:bridge_readout` (`HelmStationProjection.navTarget`): its token and the seat's believed range, `LOST`, or `NONE`. |
| **Tow** | Whether the hull is towing another or held by one (Issue #276), on `voidcraft:bridge_readout` (`HelmStationProjection.tow`, one byte, FLIGHT seats only): `TOWING` when one of her own tractor beams holds a hull, `HELD` (a warning) when another hull's beam holds her, `TOWING · HELD` for both, and `—` for neither. It names neither the other hull nor the beam: Tactical's Tractor page and the alert band say the rest to the seats entitled to it. See [`tractor-beams.md`](tractor-beams.md). |

## UNKNOWN

Four rows are sourced independently of the console's own status array, and read a fixed
placeholder rather than a stale or zero value when they have not arrived yet:

- **Attitude** reads `N/A` until this client has a Valkyrien Skies render transform loaded for the
  ship.
- **Control** falls back to the plain `HELD`/`NONE` token state until `voidcraft:bridge_readout`
  has delivered a reading for this seat.
- **Target** reads `NONE` until `voidcraft:bridge_readout` has delivered this seat's selection.
- **Tow** reads `—` until `voidcraft:bridge_readout` has delivered this seat's Helm detail.

The Helm's wide readings — velocity, thrust, altitude, vertical speed, the autopilot's destination and
distance, the keypad — each travel in two 16-bit slots: a dedicated server sends every container slot
as a signed short, so a thrust of 25 MN in one slot could not have read correctly there (ADR-0077 D9).

Every other row is populated together, gated by the console's own presence: a console with no ship
at all reads `NO SIGNAL` and draws nothing else.

## Declared absent

- **Per-actuator identity.** No actuator has a display name anywhere in the propulsion model.
  Excluded actuators are counted by reason, never named individually. The diagnostic inspector
  (`/voidcraftdev inspect flight <ship>`) is where per-actuator detail lives.
- **Rotational (torque) commanded-versus-achieved.** The thrust gap is the force wrench only.
- **Navigation beyond the seat's own sensor picture.** The Helm target and the autopilot reach only
  contacts this seat already knows the position of, and waypoints typed in world coordinates. The galaxy
  map (#42, [`navigation.md`](navigation.md)) and warp (#43, [`warp.md`](warp.md)) are built beside them.
- **Path planning and collision avoidance.** GO TO flies a straight line.
- **A take-control button.** The station-lease takeover entitlement already exists
  (`StationPermissions.mayTakeOver`); this console shows who holds the stick, but has no flow for
  requesting or taking it.
- **Analog Helm control.** ADR-0019 D5's discrete-preset design is unchanged: the throttle scales
  those presets, it does not make them analog.

## Accessibility

The autopilot, MARK HERE, NEXT CONTACT and ±10% throttle keys, the throttle slider, the power pips and
Balance carry tooltips saying what they do. Each power row writes its factor beside its pips, so the
split never depends on telling bright from amber.
`AccessibilityConfig.colorSafePalette` adds the achieved-thrust bar's non-colour cue
(`ConsolePalette.cueKey`) after its percentage whenever the bar is not reading normal, the same rule
every other bridge console gauge follows. `flashReduced` steadies the panel's border pulse at
critical ship alert, as it already did before this issue.
