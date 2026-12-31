# The command seat

A physical chair you sit in, whose holograms come on around you, and from which one player can run a whole small
ship. The decisions are recorded in:

- [ADR-0129](decisions/0129-command-seats-seat-entity-and-seated-lifecycle.md): the seat and getting in and out.
- [ADR-0130](decisions/0130-conn-role-and-seat-command-channel.md): the Conn role and the seat channel.
- [ADR-0131](decisions/0131-seat-hologram-rig-and-display-classes.md): the hologram rig.

The program they come from is the approved command-experience master plan. This page says what exists today, what
it shows, how to use it, and what is still to come.

## The chairs

| Block | Station | Where |
|---|---|---|
| `voidcraft:conn_seat` | CONN: every command domain, one seat flies the whole ship | The [Halcyon](halcyon.md)'s cockpit; placeable anywhere aboard a ship |
| `voidcraft:command_chair` | CAPTAIN: COMMAND and VIEWSCREEN, as the Captain's console | Placeable. Not yet fitted to the Endeavour, Strake, Tempest or Cosco, whose Captain keeps the console until #432 |

Both are two blocks tall: the seat, and a backrest placed over it. They face whoever placed them. Breaking either
half breaks the chair.

Their models are the owner's approved design ([ADR-0129](decisions/0129-command-seats-seat-entity-and-seated-lifecycle.md)
Amendment 1):

- an octagonal plinth with a lit floor ring and a swivel column;
- a bolstered, quilted seat and a tall tapered back with wings, a winged headrest and two emitter lenses;
- forward-swept arms: the Conn seat has a flight stick on the right and a throttle on the left; the command chair
  has a keypad and a small screen on each arm.

The lit trim follows the ship's alert level: cyan, amber at level 2, red at level 3.

`scripts/chair_design.py` is the design and `scripts/render-command-chairs.py` makes the block models from it. Change
the design there and re-run both that script and `python3 scripts/asset_pipeline.py export`; never edit the generated
Blockbench files by hand. The parts are static: nothing on the chair animates yet (#431).

## Sitting down and getting up

- **Sit:** right-click the seat (or its backrest).
  - You open the chair's station exactly as a console would. The same refusals apply: not crew, occupied, not aboard
    a ship.
  - You sit, facing over the chair's front.
  - You ride with the ship: the cockpit holds still while space turns outside.
- **Stand up:** in Direct Mouselook hold **\\** (Backslash, rebindable) for 0.6 s; in capital mode hold **Sneak**.
- **Release control without standing:** hold **Backspace** for 1 s. A tap of Backspace takes the station back.

**Getting out always works**, whatever state the ship is in:

- blackout, scram, empty storage, mission-killed or destroyed;
- vacuum, or no gravity;
- a lost lease, or an exhausted rate limit.

STAND and RELEASE are not ship commands, so nothing on the ship can refuse them. If the client's own seat layer has
failed, the server also honors two seconds of vanilla sneak state. Direct Mouselook maps its dedicated
exit binding onto that state; Shift is reserved and cannot eject the pilot. Capital mode keeps Sneak. A rider the seat service
has no record of (a stand that failed half way) gets vanilla's sneak dismount at once. You are put in the first clear
cell in front of the chair, beside it, behind it or on top of it. If none is clear you are still put on top of it,
even into a low ceiling: standing is never refused for want of room. Sitting gives no shelter: air and vacuum still
apply.

## Flying, fighting and running the ship from the Conn

The Halcyon's Conn defaults to **Direct Mouselook** controls. Captain chairs default to **capital** controls. Press **F10**
(rebindable) while seated to switch. The strip at the foot of the view shows the active profile and assist keys.
Fighter bindings are independent entries in **Controls → Voidcraft Direct Mouselook**; changing them does not change
walking controls. The camera key remains in **Voidcraft Helm**, and shared ship-system keys in **Voidcraft Command Seat**.

### Direct Mouselook controls

| What | Default | Behavior |
|---|---|---|
| Forward / reverse thrust | W / S | Held ship-local translation; releasing centers that axis |
| Port / starboard strafe | A / D | Held lateral translation |
| Up / down strafe | Space / C | Held vertical translation |
| Yaw / pitch | Mouse | Relative mouse movement becomes bounded analog demand each client tick |
| Roll left / right | Q / E | Held rotation |
| Brake | Hold Ctrl | Real thrusters oppose linear and angular velocity, even at zero throttle |
| Angular stabilization | Z | Toggle damping of angular velocity, independent of linear damping |
| Inertial dampeners | X | Toggle counterthrust against drift; off allows coasting |
| Free-look | Hold Alt | Camera only; release centers the view and discards look deltas |
| Chase / seat first-person | V | Camera only; the rider stays in the same chair |
| Chase zoom | Page Up / Page Down | 0.5×–2× distance, limited by render distance |
| Mouse sensitivity | [ / ] | 0.1–4.0 flight multiplier on Minecraft mouse sensitivity |
| Thrust limit | R / F or wheel | The existing server throttle; does not create forward thrust by itself |
| Fighter / capital profile | F10 | Centers the old input before switching |
| Exterior FPV | F4 | Moves the view beyond the bow while you remain seated; holograms stay visible |
| Exterior hologram angle | F12 | In FLIGHT: chase, bow, port, starboard and overhead |
| Exit chair | Hold Backslash | Works with the plant dead or control released |
| Future boost | Shift reserved | Documentation only; no boost implementation in this revision |

Stabilization and velocity damping default on. Both request physical counterthrust through Helm's allocator;
the ship still has inertia, and available thrust, damage and power determine how quickly she can turn or stop.
Fighter weight support does not level pitch/roll. Sensitivity and assist preferences persist in
`config/voidcraft-flight.properties`; transient input and camera angles do not. A one-time migration
updates the former untouched Ctrl-down/X-brake/C-damping trio. Custom layouts are preserved; the
Controls screen and HUD show the actual bindings.
When Minecraft runs several ticks between rendered frames, they share the same mouse sample. An empty
catch-up tick therefore cannot erase steering; the next frame without mouse movement centers it.
Mouse demand is normalized by the time between samples, so a given mouse speed has the same scale
at different frame rates. Stabilized fighter input requests up to 90°/s; the real engines determine
the achieved turn. Neutral mouse immediately requests zero angular rate; real counterthrust brakes
the remaining rotation without returning an inverted ship upright. The requested look scale is
Minecraft's 0.15° per sensitivity-adjusted mouse unit, before physical rate/acceleration limits.
The FLIGHT camera projection shares the existing viewscreen budget. Unsupported graphics or a blocked
camera show an explicit unavailable state; an obstructed main FPV falls back to the chair.

Opening a screen, losing focus or losing control clears steering. Release held movement keys before resuming
control after such a transition. A server deadman centers stale active fighter input after ten ticks without
its four-tick heartbeat. This does not bypass seat, lease, permission, proximity or rate-limit checks.

### Capital and shared controls

The table below retains the legacy capital layout. Weapons, targeting, power, shields, focus pages, seat exit
and control release use the same server capabilities in both profiles; the dedicated fighter exit
binding above replaces capital Sneak.

| What | Key | Becomes |
|---|---|---|
| Pitch: bow down / bow up | W / S (the movement keys: forward pushes the stick) | `helm.set_intent`, analog, at most once a tick |
| Yaw: to port / to starboard | A / D | `helm.set_intent` |
| Roll: to port / to starboard | Q / E (the drop and inventory keys) | `helm.set_intent` |
| Up / down | Jump / Sprint (Space / Ctrl) | `helm.set_intent` |
| Pitch, yaw, roll, as well | The Helm's arrow keys and roll keys (Z / C) | `helm.set_intent` |
| All stop | X | The Helm's all-stop |
| Look round the cockpit | The mouse, always | Client only: your head turns, within the seat's limits; the ship does not |
| Throttle | Mouse wheel (±2%), R / F (±10%) | `helm.set_throttle` |
| Fire the selected group | Left mouse | The Tactical console's bank keys (all bearing, phasers, each bank) |
| Cycle the fire group | B | Client only |
| Launch torpedoes | Right mouse | The Tactical console's torpedo salvo |
| Designate the contact nearest the reticle | Y | `targeting.select_target`, from your own picture: a positioned contact by its direction, a bearing-only one when the reticle is inside its sector |
| Next target / release target | U / J | The Tactical console's keys |
| Point defence on/off | O | The Tactical console's key |
| Power pips: engines, shields, weapons, balance | F6 / F7 / F8 / F9 | `helm.set_power_distribution` |
| Shield focus: fore, aft, port, starboard, dorsal, ventral | Numpad 8 / 2 / 4 / 6 / 9 / 3 | The Engineering console's keys |
| Focus mode: flight, combat, power, sensors, systems | 1–5 | Client only: the lower displays |
| Chase view on/off | The Helm flight view's key (V) | Client only: the camera behind and above the ship, as the Helm's flight view; the rig stands round the chair, as in third person ([ADR-0129 Amendment 2](decisions/0129-command-seats-seat-entity-and-seated-lifecycle.md#amendment-2-2026-10-14-a-seated-chase-view)) |

- **Suppressed while seated:** using or dropping items, opening the inventory, swapping hands, picking blocks,
  attacking and hotbar scrolling. Their keys fly the ship instead; standing up gives them back.
- **Capital mode retains its keyboard-attitude layout** from ADR-0130 Amendment 1. Fighter mode supplies held
  forward and lateral translation; the throttle limits demanded thrust in both modes.
- **Always available:** chat, Escape and the held Sneak exit. Avoid assigning flight actions to those keys.
- **Seat input pauses** whenever any screen is open: the stick is centred and the server told, so the ship
  does not go on accelerating or turning while chat or a menu is open. Seat keys pressed while standing are thrown
  away, not kept to fire when you sit.

Every press goes through the station pipeline under the seat's own session: the same stages, the same handlers, the
same refusals as at a console.

## Taking a console from the Captain's chair

Seated in `voidcraft:command_chair`, the Captain can **claim** a console's controls for the chair
([ADR-0132](decisions/0132-captain-console-claims.md)):

| Key | Takes |
|---|---|
| K | the Helm (FLIGHT and NAVIGATION), with the flight token |
| N | Tactical |
| M | Engineering |
| . | Science |
| , | hands every claim back |

- A claim is an ordinary station command (`command.claim_console`), audited and refused by name like any other.
- While it stands, the console it was taken from is refused `DOMAIN_CLAIMED` ("taken by the Captain"); its officer
  keeps the console and gets it back when the Captain hands back.
- Every claim ends with the chair's lease: standing up, releasing, logging out or dying hands everything back.
- The action bar names what the Captain holds whenever it changes.
- Claims are refused on a ship a match owns until ADR-0120 Amendment 1 (A5) is accepted.

## What the holograms show

In first person, your readouts are a crisp screen HUD over the view through the canopy (ADR-0131 Amendments 1 and 2).

| Band | What it shows |
|---|---|
| Top | Focus tabs, the target bar (relation, class, SHIELD and HULL gauges from what your sensors disclosed) and the first alert |
| Left | Your ship's hull hologram with her shield bubble and damage, plant, storage and weapons |
| Right | The target's hologram, its read-out, the lock and your contacts |
| Centre | Speed and throttle tapes and the layered look reticle with the lock forming on it; a cross where your bow points |
| Over the dash | Two cards for the focus mode: in COMBAT, WEAPON BANKS and TORPEDO LAUNCHER |
| Dash | Shield Status (a fan of your four side faces, dorsal and ventral named under it), a Tactical Map grid zoomed to the fight, and a Sensor Radar with the Sun and planets on its rim at their bearings |

- The hotbar and crosshair are hidden while you sit.
- The emitters and the boot beams stand in the cockpit itself; the radar globe on the dash is drawn for any camera
  behind the chair, and in first person the dash's map and radar take its place.
- The sheets and the miniature described below are what the chair projects for a camera behind it (F5).

A rig lights around you once the server has confirmed the seat:

1. the emitter lenses on the headrest glow;
2. a ring ripples out across the deck;
3. a scan line sweeps the glass;
4. each sheet draws its brackets, frame, glass and content, the content flickering in;
5. your ship's hologram rises from the deck up, and the radar globe draws its rings.

Standing up collapses the content to a line and the frames retract. Reduced motion turns all of that into one short
fade.

| Where | What | From |
|---|---|---|
| Left glass | Six shield faces, power served / demand / capacity, cores, hull losses and breaches, power pips, weapon banks | Your seat's `ship_systems`, `tactical_readiness` and Helm words |
| Below it | A miniature of your own ship, in her own attitude | The MSD's own hull mesh (ADR-0084) |
| Right glass | The target read-out every Tactical surface shows; the contact's own exterior outline once a classification scan has been sent its shell (ADR-0134), a class glyph sized by the disclosed size band until then; up to five contacts | Your seat's own sensor report, and the `voidcraft:hull_silhouette` shells it entitles you to |
| Top strip | Mode tabs; shields, power and cooling bars; NO POWER; the ship's alerts | Same feeds |
| Lower left and right | The focus mode's displays | Same feeds |
| Dash | A radar globe: positioned contacts at their positions with stalks, bearing-only contacts on the equator, your target ringed | Your seat's own sensor report |
| Over the view | The Tactical console's conformal overlay (brackets, lead pip, tags), the selected contact in the holographic console's reticle with its lock word (Issue #505), the nose cross, the flight-path marker, and the last fire result | Your seat's own sensor report and fire results |

- Each sheet says **LIVE**, or **NO FEED** when its report has not arrived. Nothing is shown as zero for want of a
  report.
- Decoys look exactly like contacts with the same disclosed fields.

**Other players see none of this yet.** The crew view of a chair's shared projections is plan Phase 2b, and it needs
an entitled crew-status projection first.

## Evidence

`verification/command-cockpit/capture.sh` photographs the Halcyon's cockpit, its HUD and a fight with the drone
from a real development client in `voidcraft:space`, and films it. `verification/command-seat/capture.sh` runs the
whole thing in a real development client. See its
[README](../verification/command-seat/README.md) for the beats, what each check decides, and the last run's result.

## Still to come

Each of these is a defined milestone of the master plan, not a gap papered over:

- **Scanning in space on a seat (ADR-0184):** the long-range array's contacts reach the seat like any array's, but
  the survey log and the solar system scanner's flare forecast have no hologram or console page yet; Lumen's
  `survey_log` and `/voidcraftdev inspect survey` read them meanwhile.

- **The real chair (#427/#432):**
  - modelled to the owner-approved concept;
  - animated emitter pods and grips;
  - fitted to the crewed bridges;
  - owner visual sign-off.
- **The crew's view of a chair (Phase 2b).**
- **The real 3D target hull (M-E):** done on the seat's target glass by [ADR-0134](decisions/0134-hull-silhouette-knowledge-field.md). Still missing: the Tactical console's and viewscreen's 3D viewport (P4b), orientation, and weak-point markers on the shell.
- **The Captain's chair on the crewed bridges:** claims work (above), but the Endeavour, Strake, Tempest and Cosco
  keep their Captain's console until #432 fits the chair.
- **Tactical targeting interface v3 on every ship (Phase 4b).** Slice 1 is built: the Tactical console's Target page
  draws the designated target as the same hologram as the seat's target glass (ADR-0135). The whole console has since
  been relaid as five hologram pages, `TacticalHoloScreen` (ADR-0135 Amendment 3). The other surfaces are still to come.
- **Solo Skirmish:** the ADR-0120 amendment, measured before any match code.
