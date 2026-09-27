# The Helm console

Issue #166 redesigned this console, and
[ADR-0051](decisions/0051-helm-console-instrument-redesign.md) records its decisions. A pilot flies
the ship by these instruments: speed and heading, attitude, commanded-versus-achieved thrust, named
propulsion problems, and who holds the stick.

## Layout

The panel is 216×222 scaled pixels, the maneuver grid unchanged below it.

```
┌ Helm                                     Condition ! WARNING ┐
│ Control HELD by Pilot                                         │
│ Status ! SATURATED                                             │
│ Speed 12.3 m/s  Forward                                       │
│ Attitude HDG 87°  PITCH -2°  ROLL 4°                           │
│ Thrust 8400 N  Forward                                         │
│ Achieved 62%   [███████████░░░░░░░]                            │
│ Assists DAMP HDG-HOLD                                          │
│ Excluded 2 POWER STARVED, 1 HEAT LOCKED                        │
│ Degraded actuators 1                                            │
│ Ship condition WARNING                                          │
│                                                                  │
│   [Port] [Forward] [Starboard]     [Yaw←] [ ] [Yaw→]            │
│   [Up]   [All Stop][Down]                                      │
│   [Pitch↑][Pitch↓][Roll↺][Roll↻]                               │
│   [        Emergency Stop         ]                            │
└──────────────────────────────────────────────────────────────┘
```

**Ten fixed rows.** Every row is always drawn, in the same place, whether or not it has anything
to say — a console with nothing excluded still draws the Excluded row, reading `NONE`. Nothing on
this console moves based on what arrives, the same rule Issue #162's Tactical console follows.

**No table.** Unlike Tactical, Helm never lists a variable number of contacts or mounts, so there is
no overflow count and nothing is ever cut short with an ellipsis.

**Commands.** The nine maneuver presets, the four attitude keys (pitch up and down about the ship's
`-X`/`+X`, roll to port and to starboard about `-Z`/`+Z`, right-handed like yaw) and the emergency stop
submit `HELM_SET_INTENT` through ADR-0018's pipeline. No new command kind was added.

## Weight support: lifting off and holding altitude

Every key arms the **hover** assist (the Assists row reads `HOVER`). It asks the ship's actuators for
one gravity straight up in the world, on top of whatever the key asks for, so:

- **Up and Down climb and sink at a steady 10 m/s** while held (live: without a limit Up reached
  51 m/s, and Down fell at 50 m/s until her pilot was out of the Helm's reach and she hit the ground).
- **Up** from rest on a pad lifts her straight off — no forward speed needed — as long as she has
  something that pushes up (the Endeavour has twenty-four ventral lift engines in her keel,
  `voidcraft:lift_engine`, 60 MN against about 24.5 MN of weight).
- **All Stop** centres the stick and holds her altitude: with Up and Down released, hover damps her
  climb or sink rate out (live: without it one Up press left her climbing at 36 m/s through two
  thousand metres). Horizontal speed still coasts. **Down** eases her lift until she sinks at a steady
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

## Where every value comes from

| Row | Source |
|---|---|
| **Control** | `voidcraft:bridge_readout`'s `ControlLeaseProjection` for the station this seat is seated at: held, by whom (an already-resolved display name), and the sharing rule. Falls back to the physical console's own `tokenHeld` boolean until that channel has delivered a reading. |
| **Status** | `HelmStatus`, ten members, each a distinct word and severity. `POWER_STARVED` and `ALLOCATOR_FAILED` read as different words and the same severity — the fix differs, not how urgent it is. When the status is `ALLOCATOR_FAILED`, the row also names why in parentheses — `PropulsionFaultCode`, four members, each its own player-readable reason. |
| **Speed** | The magnitude of `KinematicsSample.linearVelocityMetresPerSecond`, plus the dominant ship-local axis of the velocity vector, named the same as the maneuver buttons (Forward/Back/Up/Down/Port/Starboard). The sample is in world axes, so the server turns it onto the ship's own axes before publishing it; until ADR-0062 it did not, and a hull not facing world `+Z` named the wrong direction. |
| **Attitude** | This client's own reading of the ship's Valkyrien Skies render transform — never a new per-tick server cost. Reads `N/A` until this client has a loaded transform for the ship. Heading is clockwise from above, as a compass and Minecraft's own yaw are: a turn to starboard raises it. |
| **Thrust** | The magnitude of the allocator's last requested (commanded) force, plus its dominant ship-local axis. |
| **Achieved** | How much of that requested magnitude the allocator actually delivered, as a percentage and a bar. The bar's fill is the achieved fraction; its colour bands by the *gap* — a small red bar reads as a real problem, not a coincidence. |
| **Assists** | Which of hover, damping, heading-hold, and velocity-match are currently armed on the held intent, or `NONE`. |
| **Excluded** | Every named `ActuatorExclusionReason` with at least one actuator this tick, in the allocator's own reduction order (destruction first, alignment last), or `NONE`. Never a per-actuator name — nothing in the propulsion model has one. |
| **Degraded actuators** | Actuators the component registry reports as not fully healthy, independent of whether the allocator itself excluded them this tick. |
| **Ship condition** | The ship's ambient alert level, the same four-word ramp every bridge console's border follows. |

## UNKNOWN

Two rows are sourced independently of the console's own status array, and read a fixed placeholder
rather than a stale or zero value when they have not arrived yet:

- **Attitude** reads `N/A` until this client has a Valkyrien Skies render transform loaded for the
  ship.
- **Control** falls back to the plain `HELD`/`NONE` token state until `voidcraft:bridge_readout`
  has delivered a reading for this seat.

Every other row is populated together, gated by the console's own presence: a console with no ship
at all reads `NO SIGNAL` and draws nothing else.

## Declared absent

- **Per-actuator identity.** No actuator has a display name anywhere in the propulsion model.
  Excluded actuators are counted by reason, never named individually. The diagnostic inspector
  (`/voidcraftdev inspect flight <ship>`) is where per-actuator detail lives.
- **Rotational (torque) commanded-versus-achieved.** The thrust gap is the force wrench only.
- **A target or navigation indicator.** Helm holds `FLIGHT` and `NAVIGATION`, never `SENSORS`;
  nothing on a Helm-entitled path carries contact or target data today. This is **#42** (navigation
  / galaxy map, open) and **#43** (warp, open) territory, not filled in with a placeholder here.
- **A take-control button.** The station-lease takeover entitlement already exists
  (`StationPermissions.mayTakeOver`); this console shows who holds the stick, but has no flow for
  requesting or taking it.
- **Analog Helm control.** ADR-0019 D5's discrete-preset design is unchanged; this issue is display
  only.

## Accessibility

`AccessibilityConfig.colorSafePalette` adds the achieved-thrust bar's non-colour cue
(`ConsolePalette.cueKey`) in front of its label whenever the bar is not reading normal, the same
rule every other bridge console gauge follows. `flashReduced` steadies the panel's border pulse at
critical ship alert, as it already did before this issue.
