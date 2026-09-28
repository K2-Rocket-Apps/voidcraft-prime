# ADR-0077: The Helm's throttle, autopilot, waypoint entry and navigation target

- **Status:** **Accepted**
- **Decision date:** 2026-09-28
- **Owning issue:** #283.
- **Amends:** [ADR-0051](0051-helm-console-instrument-redesign.md) (the console's layout, a Fault row
  instead of the status's parenthesised reason, SI-prefixed thrust, and a navigation indicator where
  ADR-0051 declared one absent); [ADR-0019](0019-bridge-stations-alerts-and-external-view.md) D5
  (the Helm gains a lever and an autopilot, both still discrete keys);
  [ADR-0064](0064-lift-engines-and-weight-support.md) (the throttle scales the stick and never weight
  support).
- **Verification:** `HelmThrottleTest`, `AutopilotGuidanceTest`, `WaypointGeometryTest`,
  `HelmAutopilotTest`, `HelmNavigationStationTest`, `EndeavourAutopilotTest`, `HelmConsolePanelTest`,
  `HelmConsolePresentationTest`, `HelmLangKeysTest`, `HelmNavKeysTest`, `HelmStatusWordsTest`,
  `BridgeReadoutPacketTest`, `DevMutationsTest`, every build. **Not** verified on a live dedicated
  server or client: see "What this record does not prove".

## Context

The owner flew the sandbox *Endeavour* by hand and reported five things. The Helm has one speed —
every key is a full deflection — so there is no way to creep up to a dock or a drone. There is no
autopilot: nothing holds her where she is, flies her somewhere, or keeps station on another ship.
There is no way to say *where*: no waypoint, no target. The thrust reading said `25410221 N Up`,
which nobody can read at a glance. And the Assists line was drawn over the achieved-thrust bar.

The Helm station already holds two command domains, FLIGHT and NAVIGATION
(`StationPermissions`), and only FLIGHT had a kind. Tactical's target designation is FIRE_CONTROL and
reads the SENSORS picture; the Helm holds neither.

## Decision D1 — Three command kinds, on the domains the Helm already holds

| Kind | Domain | Disposition | Payload |
|---|---|---|---|
| `voidcraft:helm.set_throttle` | FLIGHT | ACTION | `HelmThrottlePayload(permille, relative)` |
| `voidcraft:nav.set_autopilot` | NAVIGATION | DESIRED_STATE | `AutopilotPayload(AutopilotOrder)` |
| `voidcraft:nav.set_target` | NAVIGATION | DESIRED_STATE | `NavTargetPayload(OptionalLong contactToken)` |

The throttle is an ACTION because its keys are relative steps: two presses in a tick are two steps,
and coalescing them as a desired state would drop one. The other two are the last order wins. All
three go through ADR-0018's pipeline unchanged: its permission stage grants them to the Helm and
refuses every other role (`NO_PERMISSION`), and its lease check needs the Helm's own control lease
(`NO_CONTROL_LEASE` for a second Helm console's seat). The handlers call `HelmCommands`, whose `setThrottle` and
`orderAutopilot` refuse `CLIENT` origin as `submitIntent` does; the lease id is the token id
(ADR-0019), so a seat that lost the token is refused by `HelmSystem` too.

## Decision D2 — The throttle is a lever on the ship's Helm, and it scales the stick only

`HelmSystem` keeps one `HelmThrottle` per ship, in thousandths, 1000 by default. It is the lever's
position, so it stays where the last pilot left it through a relief, a takeover or a developer grant.
It is not persisted: a restart puts it back at 100%.

`FlightController.demand(…, stickScale)` multiplies the **stick** by it — translation, rotation and
the hover climb-rate key — and nothing else. Weight support, the hover level-hold, damping, heading
hold, velocity match and the emergency stop are unscaled, so a hull at 10% hovers, holds altitude,
levels and stops exactly as she does at 100%, and a closed throttle is a centred stick, not a fall.

**Consequence, stated rather than hidden.** 10% asks for a tenth of what a full key asks for — the
issue's acceptance, and `HelmThrottleTest` pins it — not a tenth of what the ship can do. A full
Forward key asks the Endeavour for 19.6 m/s² and her main engines give about 4, so on her the lever
bites only below about 20%. Scaling against measured capability instead is a follow-up, not this
record.

## Decision D3 — The autopilot moves the stick, inside `HelmSystem`, and nothing else

An engaged autopilot (`AutopilotRun`, one per ship) computes a `HelmIntent` each P6 solve from the
tick's bound kinematics and hands it to `FlightController` exactly as a key's intent is handed — same
throttle, same allocator, same P10. It writes no velocity, force or pose. A human at the console, the
`/helm` command, a scripted scenario crew, the developer suite and a future NPC crew (#46, #47) all
engage it through the same command, so there is one set of ship rules.

It flies on the authority of the token it was engaged under. It lets go:

| Why | `AutopilotRelease` |
|---|---|
| OFF was ordered | `COMMANDED_OFF` (the stick is left centred, hover armed) |
| Any maneuver or attitude key was pressed | `MANUAL_INPUT` (the key's intent is flown) |
| All Stop | `ALL_STOP` |
| Emergency Stop | `EMERGENCY_STOP` |
| The token ended — the pilot stood up, the lease lapsed, another seat took over | `CONTROL_LOST` (the ship holds station as `clearControl` leaves any flying ship) |
| The ship unloaded | `SHIP_UNLOADED` |

**Not persisted.** An engaged autopilot does not survive a restart or an unload; the ship comes back
with it off. A pilot who closes the console releases it, because closing the console ends the lease
(ADR-0019 D9) — which is why `/helm` is typed over the console without closing it (D8).

## Decision D4 — The guidance law: a braking curve from measured deceleration

`AutopilotGuidance.steer` is a velocity command chased on the stick:

- **Horizontal.** Command `min(40 m/s, √(2·a·d), 0.3·d)` toward the destination, plus the
  destination's own velocity; put `1.2·(v_cmd − v)` on the stick, on the ship's own axes, as a
  fraction of the stick's authority times the throttle. `a` is half of the lesser of that authority
  and her **measured braking capacity**: the push of every actuator the allocator last found feasible,
  projected against her motion (`achievableAcceleration`), over her mass — so a thruster shot away,
  starved or heat-locked stops counting the tick it stops being able to push. Planning on half keeps
  margin for the torque a lopsided set must balance, which the projection ignores.
- **Vertical.** The same curve on the hover climb rate Up and Down command, braking at 2 m/s².
- **Heading.** Toward the destination while more than 20 m out (GO TO), or toward the target (APPROACH,
  FOLLOW), as a turn-rate command; hover keeps her level.
- **Arrival.** Within 3 m and 0.5 m/s reads `ARRIVED`, and she holds the point; drifting beyond 6 m
  reads her as en route again.

Why measured: the Endeavour's main engines push her forward at about 4 m/s², but only two 250 kN bow
thrusters can stop her, about 0.2 m/s². Planned from the stick's authority she would have run tens of
metres past the mark (`AutopilotGuidanceTest`'s weak hull did, 27 m, before this). Measured, she
plans 0.099 m/s²: in `EndeavourAutopilotTest`, weighed and turned by her own blocks under gravity, a
Go To 60 m ahead arrives after 1 761 ticks (29.4 s) at a peak of 3.2 m/s, never runs past the mark,
and holds within 1.19 m.

## Decision D5 — Modes

| Mode | Destination | Faces |
|---|---|---|
| OFF | — | — |
| HOLD | where she was when it engaged, latched | — |
| GO TO | a world waypoint, inside the world border (±30 000 000 horizontally, ±20 000 vertically) | the course, beyond 20 m |
| APPROACH | a stand-off point (default 60 m, 10 to 2 000) on her side of the Helm target, at its height; latched once she arrives | the target |
| FOLLOW | the same stand-off point, re-taken every tick, matching the target's velocity | the target |

`AutopilotStatus` names what it is doing: `HOLDING`, `EN_ROUTE`, `ARRIVED`, `TRACKING`,
`TARGET_LOST` (the seat can no longer navigate by the contact: she holds where she was), or
`NO_THRUST` (the lever is closed).

## Decision D6 — The Helm target is a NAVIGATION selection per seat, not Tactical's designation

The Helm seat selects a navigation target with **Next contact** (the server picks the next contact the
seat can navigate by, in its own token order, wrapping, exactly as Tactical's designate-next does) or
**Clear**. The selection lives in `NavTargetRegistry`, keyed by the seat's `ObserverId`, and is cleared
when the seat's observer retires.

A contact is **navigable** when it is plotted in the seat's own knowledge ledger and its
`ESTIMATED_POSITION` is disclosed at the seat's grants (`DisclosureMatrix`): the Helm cannot select, or
steer toward, anything its seat does not already know the position of, and a forged token is
`TARGET_UNAVAILABLE`. APPROACH and FOLLOW steer on the seat's **belief** — the contact's estimate, not
the other ship's true pose — with no extrapolation of their own.

Why not Tactical's designation: it is FIRE_CONTROL, and the Helm holds neither FIRE_CONTROL nor
SENSORS. Granting either to the Helm to reuse it would let a pilot steer fire control. A
NAVIGATION-scoped selection is the smallest contract that lets the Helm fly relative to a contact
without widening any permission.

## Decision D7 — Waypoint entry: a keypad buffered on the server, per console

The NAV page's keypad (axis X/Y/Z, digits, +/-, DEL, CLR, MARK HERE, GO TO) types into a
`HelmKeypad` held by the console's block entity on the server. The client sends only button ids;
`MARK HERE` enters the ship's own position (rounded); `GO TO` submits the buffered waypoint as a
`nav.set_autopilot` order, refused locally with a message when an axis is blank or the point is past
the border. The buffer is one per console, not persisted, and replicated to the screen in the
console's status slots.

Button ids are signed bytes (`ServerboundContainerButtonClickPacket`), so every Helm id is ≤ 127:

| Ids | Keys |
|---|---|
| 10–18, 19, 80–83 | maneuvers, emergency stop, attitude (unchanged) |
| 20–23 | throttle −10%, −1%, +1%, +10% |
| 24–28 | autopilot OFF, HOLD, GO TO, APPROACH, FOLLOW |
| 29–30 | Helm target NEXT CONTACT, CLEAR TARGET |
| 31–33 | keypad axis X, Y, Z |
| 34–37 | keypad +/-, CLR, DEL, MARK HERE |
| 38–47 | keypad digits 0–9 |

Waypoints are **world** coordinates, the ones Minecraft's F3 screen and every command show a player.
`WaypointGeometry` is the one named boundary that turns them into the ship's position, offsets on her
own axes, compass bearings and turns (`WaypointGeometryTest`).

## Decision D8 — `/helm`: a chat command for a seated pilot, not a developer command

`/helm goto <x> <y> <z>` (Minecraft's own position argument, so `~` is relative to the player) and
`/helm autopilot off|hold|approach [standoff]|follow [standoff]` are registered for every player. They
work only for a player whose open screen is a Helm console and who holds its lease, and they submit
the same `nav.set_autopilot` envelope a key does, under the seat's own session and station, so the
pipeline decides them as it decides a key.

The Helm screen opens a chat line over itself on the chat or command key (`HelmCommandScreen`)
without closing the menu, so the seat and lease survive typing. Vanilla chat cannot open over a
container, and opening it in the container's place would end the lease the command is checked
against.

## Decision D9 — Wide Helm readings travel in two words

Vanilla sends each `ContainerData` slot as a **signed short** on a dedicated server; an integrated
server hands the client the int unencoded. The Helm's thrust was one slot of newtons — which is how
`25410221 N` read correctly in single player and could not have read correctly on a dedicated
server. Every wide Helm reading (velocity, thrust, altitude, vertical speed, the autopilot's
destination and distance, the keypad) is now split across two 16-bit slots (`HelmStatusWords`,
`HelmStatusWordsTest`). The Helm status array grew from 23 to 55 slots.

## Decision D10 — The readouts, and a layout that is audited

The Helm target travels on the bridge readout (`HelmStationProjection.navTarget`: the seat's token
and believed range in whole metres, or `UNRESOLVED`), because it is per seat; everything else is in
the console's status slots. The widest readout still fits `BridgeReadoutPacket`'s 12 KiB ceiling
(`BridgeReadoutPacketTest`).

The console is Tactical's 476×266 footprint in two columns. The left column is every reading, always
in the same place: Control, Status, **Fault** (why the solve could not run — in ADR-0051's
parentheses after the status, the shortest reason already ran past the column), Speed, **Altitude**
(world Y and vertical speed), Attitude, **Throttle** with its bar, Thrust (`25.4 MN  Up`: SI prefix,
three significant figures), Achieved with its bar, Assists, Excluded, Degraded, Ship condition, then
**Autopilot**, **Dest**, **Route** (distance, bearing, ETA) and **Target**. Both bars sit on their
own label's row, to its right, so no bar can touch the next row's text — the Assists report. The right
column holds the keys on two pages, FLIGHT (the maneuver grid) and NAV (keypad, autopilot modes, Helm
target), over a throttle row and the emergency stop that are on both.

`HelmConsolePanelTest` audits the layout with the client's own font widths (`VanillaFontWidths`) and
the shipped English: in every representative state, on both pages and palettes, no reading is cut; at
its fullest every line stays inside its column; no two lines overlap; no bar touches text; no key
overlaps another key, a tab, a line or the panel's edge; every key's label is drawn whole; and every
Helm key is placed exactly once with a byte id.

## Decision D11 — Developer tooling

`/voidcraftdev helm <ship> throttle <0-100>` and `/voidcraftdev helm <ship> autopilot
<off|hold|goto x y z|approach|follow>` take the stick with the same server-origin grant as
`/voidcraftdev helm <ship> <maneuver>` and bypass the station lease and nothing else. A server grant
has no seat, so `approach` and `follow` use the target a seat at the ship's Helm console has selected,
and are refused when none has. `/voidcraftdev inspect flight` gains line `1a nav:` (the lever and the
autopilot's mode, status, destination, distance, bearing, ETA, target, planned braking and last
release), and `inspect helm` the same line.

## What this record does not prove

- **No live run.** Nothing here was run on a real dedicated server or client: live checks on this
  machine are serialized by the coordinator. The dedicated-server short truncation (D9) is reasoned
  from vanilla's packet and pinned by `HelmStatusWordsTest`, not observed. The chat overlay (D8), the
  page tabs and the keypad have not been pressed by a real client; the layout is audited in the real
  font, not photographed. `verification/issue-166-helm-console/HelmConsolePreview.java.txt` still draws
  the Issue #166 panel and was not updated.
- **Flight on a real Valkyrien Skies hull.** `EndeavourAutopilotTest` flies the fake engine, weighed
  and turned by her own blocks; Valkyrien Skies' own integration was not in the loop.

## Consequences

- The throttle's reach depends on how far a full key over-asks the ship (D2).
- An autopilot is gone after a restart, and closing the console releases it (D3).
- No path planning or collision avoidance: GO TO flies a straight line and will fly into terrain.
- The approach and follow keys use the default 60 m stand-off; `/helm` takes any from 10 to 2 000 m.
- Navigation beyond sensor range (#42) and warp (#43) remain open.
