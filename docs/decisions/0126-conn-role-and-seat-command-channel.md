# ADR-0126: The Conn role and the seat command channel

- **Status:** **Proposed**, 2026-10-14, for the owner to accept with the command-experience pull request.
- **Decision date:** 2026-10-14
- **Owner's direction:** the approved command-experience master plan (Revision 2), decisions D5 and D6.
- **Owning issue:** a new "single-seat command: CONN role and seat command channel" issue. #436 (Captain whole-ship
  command) adopts D7 of the plan separately, and this record does not decide it.
- **Amends:**
  - [ADR-0019](0019-bridge-stations-alerts-and-external-view.md) Decision D5, **for seats only**. D5 chose vanilla
    container buttons and discrete Helm presets, and no custom channel. Consoles keep that. Seats get the channel
    below.
  - [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md)'s role table, and its exterior-access
    entitlement ([ADR-0049](0049-pressure-interlock-airlock-cycle-and-exterior-access.md)), which now holds for CONN as well as Damage Control.
  - [ADR-0099](0099-helm-flight-view.md)'s note that an analog stick is "a separate decision". This is that decision,
    scoped to seats. #308's non-goal, no mouse-steered flight in the Helm console's flight view, is unchanged.
- **Builds on:**
  - [ADR-0015](0015-server-authoritative-helm-assists-and-replication.md)'s analog `HelmIntent`, which needed no model change.
  - [ADR-0066](0066-bridge-tactical-picture-on-the-main-viewscreen.md) D2, the ship's picture.
  - [ADR-0087](0087-engage-all-ship-automation.md), ENGAGE ALL.

## Context

A single-seat craft has one seat, and one player in it has to fly, fight, run power and shields, and work the airlock.
No role could do all of that. CAPTAIN holds only COMMAND and VIEWSCREEN, and COMMAND has no command kinds. A player
could hold one physical session at a time, so one console.

The only serverbound input any console had was vanilla's `clickMenuButton`: one signed byte, and only while a menu is
open. A seated player has no menu, and the byte space is nearly used up, with overlapping ids per role.

## Decision

### D1. `voidcraft:conn`, a role with every domain

`StationRoles.CONN` is a built-in role. `StationPermissions.standard()` maps it to these domains:

- FLIGHT
- NAVIGATION
- WEAPONS
- SHIELDS
- TRACTOR
- POWER
- SENSORS
- DAMAGE_CONTROL
- VIEWSCREEN
- COMMAND

It also has exterior access, so its seat can cycle an airlock (`AirlockCycleHandler`, `AirlockOverrideHandler`). A
CONN station is EXCLUSIVE.

A CONN seat is one session, one lease and **one observer**, so the pilot has one contact picture with one set of
designations. Every command still traverses stages 0 to 10:

- Stage 6 checks role against domain, and checks the lease on that station.
- Stage 7 checks crew membership and proximity.
- The existing handlers decide every outcome.

No handler is called directly and no server seat is involved.

What else changed to make that true:

- **The flight token** goes to the first lease of any role in `HelmLeaseBridge.PILOT_ROLES`, which is HELM and CONN.
  Helm handlers still accept only the token holder's lease. The in-process harness uses the same constant as
  production.
- **The ship's tactical picture** (`TacticalPictures.sources`) is taken from a Tactical seat first, and from a CONN
  seat when no Tactical seat is held. A CONN ship's viewscreens are therefore not UNMANNED.
- **Crew planning** (`CrewRolePolicies`) knows CONN, so #336's NPCs can plan at one.
- **What the seat's own sensors earn.** A CONN seat earns the DEEP sensor fields its own scans reach (shield
  frequency, subsystems), exactly as a Science seat does. Disclosure is decided by the SENSORS domain, not by the
  role's name. `SensorPayloadSecrecyTest` states the rule by domain: a seat whose role holds SENSORS earns the
  frequency, and no other seat receives it.
- **Automation at a lone Conn is refused by name.** ENGAGE ALL needs a Tactical station and a Helm station and takes
  both leases. At one CONN station it would take the pilot's only lease, and with it everything else. It answers
  NO_STATIONS with "she is flown from a single-seat Conn, which ENGAGE ALL cannot hold beside its pilot". A later ADR
  may add automation that holds a CONN station. This one does not.
- **A Conn seat on a crewed hull is allowed, and it is just another pilot.** Nothing limits `conn_seat` to a
  single-seat craft outside a match; inside one, `MatchBlockGuard` stops anyone placing blocks on match ships, and no
  match hull carries one. On a hull that also has a Helm console, the Conn competes for the flight token exactly as a
  second Helm console does: the first pilot lease holds it, and the other pilot's flight commands are refused at apply
  until it is handed over. ENGAGE ALL on such a hull takes its Tactical and Helm consoles as it does on any hull; if the
  Conn holds the token, the automation's Helm seat flies nothing, and its flight commands are refused by the Helm
  handlers. Nothing is admitted that a second Helm console would not be admitted. The balance bound below assumes a
  small hull, so any match use of a Conn needs the ADR-0120 amendment's data first. A binding rule (a Conn only on a
  hull with no Helm or Tactical station) was considered and left out: it would forbid builders a layout that grants no
  more authority than one they already have.

### D2. `voidcraft:seat_command`, serverbound, seats only

The packet carries one `SeatCommand` from the closed set in `contract/seat`, in a strict codec (`SeatCodec`, version
1, at most 10 bytes). Anything else is refused as malformed: an unknown kind, trailing bytes, a non-finite or
out-of-range value, or a zero token. A page the seat does not work is not malformed: the codec cannot know the seat, and
the server ignores such a press (`SeatPages.works`).

The handler resolves the **sender's own seated session**. A packet never names a station, a session or a ship.

| Command | What the server does |
|---|---|
| `Stand`, `Release` | Seat lifecycle (ADR-0125 D6): handled first, outside the rate limit, never refused |
| `Take` | Re-acquires the seat's lease if it was released. An occupant who still holds it is left alone, so a stray Take cannot end the lease and drop the flight token and autopilot |
| `Claim(page, take)` | A Captain's console claim (ADR-0128), `command.claim_console` |
| `Button(page, id)` | The console's own button handling for that page, under the seat's session. A Conn seat's pages are HELM, TACTICAL, ENGINEERING, SCIENCE, OPERATIONS and VIEWSCREEN (`SeatPages`), so a key means exactly what the same key means on that console |
| `Stick(6 axes)` | A `helm.set_intent` with analog axes, coalesced to the latest of a tick and submitted as a desired state |
| `Throttle(permille)` | `helm.set_throttle` |
| `Designate(token)` | `targeting.select_target`, with a token from the seat's own picture |

The channel is limited to 40 commands a second per seat; STAND and RELEASE do not count against that. The bus's own
per-tick admission still applies behind it.

### D3. `voidcraft:seat_status`, clientbound, the occupant's console words

A seated client has no container menu, so it receives the status words each of its pages' consoles would write into
its menu (`SeatStatusProjection`, at most 96 words a page). They are sent only when they change, at most every 4
ticks, and only to the occupant who holds the chair's session: a rider who released it is sent no words. This is how the seat reads its own throttle, power pips, autopilot and flight token
without widening `HelmStationProjection`.

## Consequences

- One player can operate a whole small ship through the same pipeline a crew uses. No handler can tell a CONN seat's
  command from a console's, apart from the role it carries.
- Solo balance (one player holding every domain) is bounded by light components, physical repair (the pilot has to
  stand up), one observer and the scan cadence. It is measured by #323's method before any match use (ADR-0120
  amendment, Proposed).
- **Tests:**
  - `ConnRoleTest`: permissions, the flight token and exterior access.
  - `TacticalPicturesTest`: CONN as a picture source.
  - `AirlockStationPathTest`
  - `SeatCodecTest`: round trip, malformed input, a 20,000-input fuzz, and status.
  - `SoloScenarioIntegrationTest`: from the Conn **station** (a scenario server seat pressing the Helm's presets), every
    Helm manoeuvre carries the hull's weight, and the station designates and fires with no other station aboard. It
    does not use the seat channel.
  - `SeatCommandIntentTest`: the analog stick becomes the Helm intent the seat submits, and the seat's rate limits.
  - The seat channel itself (`SeatService`, page routing, `submitFromSeat`, release and retake) is exercised live by
    `verification/command-seat/capture.sh`. Death, disconnect, dimension change and unload have no automated check
    yet.

## Alternatives considered

- **REMOTE sessions at each console of a solo craft.** One player would hold several observers, so several pictures
  and several designations: no single coherent HUD.
- **Widening the signed-byte button space.** It works only with a menu open, and the ids already overlap.
- **Calling handlers directly from the seat.** That bypasses stages 0 to 10 and the audit trail. It is rejected by
  the architecture rules.

## Amendment 1 (2026-10-16): the keys fly, the mouse looks

The owner flew the Halcyon in a real client and did not want the mouse to steer her: they want the mouse to look round
the cockpit, and the keys to fly. So:

- **Removed:** mouse flight (the virtual stick, its Caps Lock toggle, the stick ring on the canopy and the
  `EntityTurnSeatMixin` that took the mouse from the head) and free look (Left Alt), which only existed to get the head
  back from mouse flight.
- **The layout** (`StickComposer.Keys.seat`, pinned by `SeatInputTest.seatLayout`): W pushes the stick, so the bow goes
  down, and S pulls it; A and D yaw; Q and E roll; Space and Ctrl lift and lower her. The Helm's arrows and roll keys
  still work beside them. `SeatAttitudeAgreesWithHelmTest` now drives the seat's own keys: S turns her the way the
  Helm's PITCH_UP does.
- **No forward or sideways thrust on keys.** The throttle (the wheel, R, and F in place of G) is forward thrust.
- **Keys borrowed from vanilla.** Q, E and F are vanilla's drop, inventory and swap-hands bindings, which the seat
  already consumed or now consumes while seated. Minecraft gives one key to one mapping, so a seat mapping of its own
  on those keys would take them from vanilla everywhere; the seat reads vanilla's bindings instead, as it always has
  for W/S/A/D, Space and Ctrl. Rebinding them in vanilla's Controls rebinds the seat.
- **Sitting.** A chair's outline (what the crosshair picks) is now most of each cell, so a right-click anywhere on
  either half sits the player down; collision keeps the chair's silhouette (`SeatShapesTest`).
- **Unchanged:** the seat channel, its codec, rate limits and every server-side decision. Y still designates the
  contact nearest where the pilot looks, and a designation opens a lock (ADR-0040), so looking at a ship and pressing Y
  is look-to-lock.

ADR-0099's and #308's non-goal (no mouse-steered flight in the Helm console's flight view) is unaffected.

