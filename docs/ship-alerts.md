# Ship alerts and the combat HUD

Issue #161 gives the ship one way to tell its crew that something is happening. This page is the
operator's view: what the alerts are, who sees which, what the HUD and the console strip show, and
how to tell a routing decision from a bug. The design record is
[ADR-0056](decisions/0056-ship-alerts-aggregation-relevance-and-combat-hud.md); the screenshots are in
[`verification/issue-161-ship-alerts/`](../verification/issue-161-ship-alerts/README.md).

## Ship condition: one answer everywhere

"Ship condition" is one number, derived once on the server by `ShipConditionSystem`
([ADR-0068](decisions/0068-one-ship-condition-and-honest-damage-control.md)). Every surface shows
it: the Master Systems Display header, the Tactical, Engineering and Helm condition lines, the console
arrays and lights, the console borders, this strip's header and the combat HUD's. The condition is
the worst *held* condition below, so it follows state, not events.

A torpedo inbound, a lock lost or a shield hit is a row with its own severity and never moves the
condition. The severity policy:

| Level | When |
|---|---|
| CRITICAL | a whole capability is lost (every generator, weapon, sensor array, emitter, life-support unit or thruster), under 10% of demanded power served, the hull open to space (any durable breach), every raised face down, a collapsed face, active venting, a damaging reactor, a big fire |
| WARNING | part of a capability is lost (any component destroyed or inoperative), a destroyed block not yet rebuilt, supply under 75%, a raised face at 0% or unfed, intact equipment cut off from generation, coolant-path damage |
| CAUTION | impaired but working: a worn component, supply under 98%, a face under 25%, equipment shed for supply |

A ship with any destroyed component, destroyed block or breach is never NOMINAL. It returns to NOMINAL
once everything is rebuilt, repaired, sealed, fed and put out.

## The vocabulary

Typed alerts (`dev.voidcraft.model.alert.ShipAlertKind`), worst first within a severity.
Every one is a translation key (`voidcraft.ship_alert.<kind>`); nothing on the wire is text.

| Alert | Severity | Relevant to | Names | Also shown to | Raised by |
|---|---|---|---|---|---|
| SHIP DESTROYED | critical | Helm, Tactical, Engineering, Damage Control | nothing | everyone aboard | her combat status DESTROYED: every generator lost, or the hull broken past its structural threshold; terminal ([ADR-0121](decisions/0121-authoritative-ship-combat-status.md)) |
| OUT OF THE FIGHT | critical | Helm, Tactical, Engineering, Damage Control | each lost core component (nothing when only power is lost) | everyone aboard | her combat status MISSION_KILLED: her weapons, propulsion or power lost; clears the moment she can fight again ([ADR-0121](decisions/0121-authoritative-ship-combat-status.md)) |
| HULL BREACH | critical | Damage Control | the cell | everyone aboard | a committed damage plan that removed a block, and held while a durable breach cell remains |
| TORPEDO INCOMING | critical | Tactical, Helm | nothing | — | a launch at this hull, once a seat aboard holds a contact on the shooter |
| SHIELDS COLLAPSED | critical | Tactical, Engineering | the region | everyone aboard | a collapse, and while the region stays down |
| DECOMPRESSION | caution–critical | Damage Control | the pressure path | its level, via the lights | an active decompression source |
| REACTOR WARNING | caution–critical | Engineering | the reactor | its level, via the lights | a reactor heat alarm |
| COOLANT LOW | caution–critical | Engineering | the reactor | its level, via the lights | coolant exhausted or cooling degraded |
| FIRE ABOARD | caution–critical | Damage Control | the cell | its level, via the lights | a retained fire hazard |
| PROPULSION OFFLINE | warning–critical | Helm, Engineering | the actuator | — | a destroyed, inoperative, heat-locked or starved actuator (idle ones included); critical with none left |
| POWER SUPPLY LOW | caution–critical | Engineering, Damage Control | nothing | its level, via the lights | served power short of demand |
| POWER / WEAPONS / SHIELD EMITTERS / SENSORS / LIFE SUPPORT DAMAGED | caution–critical | the system's station, Damage Control | the component | its level, via the lights | a component of that family below full health; critical when every core piece is gone |
| HULL DAMAGED | caution–warning | Damage Control | the cell | its level, via the lights | a destroyed block still owed a rebuild |
| SYSTEMS DAMAGED | caution–warning | Damage Control | the component | its level, via the lights | any other damaged component, or a worn thruster |
| SYSTEMS UNPOWERED | caution–warning | Engineering, Damage Control | the component | its level, via the lights | intact equipment the allocation did not feed — offline because of damage elsewhere |
| POWER OVERLOAD | warning | Engineering | the network | its level, via the lights | an overloaded conduit network |
| SHIELD FAULT | caution–critical | Tactical, Engineering | the region | its level, via the lights | a tripped or otherwise alarmed region |
| WEAPON OVERHEATED | warning | Tactical | the mount | — | a mount at tripping heat |
| JAMMING DETECTED | caution–warning | Science, Tactical | nothing | — | interference against this hull's own suite |
| TARGET LOCK LOST | warning | Tactical | nothing | — | a held lock breaking |
| TRACTOR BEAM LOST | warning | Tactical | the emitter | — | one of this hull's tractor beams breaking on a fault — never a crew release or a completed push ([ADR-0072](decisions/0072-tractor-beam-simulation.md)) |
| HELD BY TRACTOR BEAM | caution–warning | Helm, Tactical, Shields | nothing — never who holds it | everyone aboard | another hull's beam holding this one, held while it does; warning once the hardest-pulling beam passes half its strain limit |
| REACTOR OFFLINE | caution | Engineering | the reactor | its level, via the lights | a reactor not producing |
| SHIELDS HIT | caution | Tactical | the region | everyone aboard | a committed shield impact (not a fully bypassed one) |
| POINT DEFENSE ENGAGING | caution | Tactical | nothing | everyone aboard | a point-defense volley |
| HULL CRUSHED | caution–warning | Helm, Damage Control | the first cell the slice changed | everyone aboard | a committed collision slice (a crash with the ground or another ship): warning when it crushed a block away, caution when it only dented the hull; one alert per crash that updates, never a HULL BREACH event (Issue #685) |

"Relevant to" is what the standard `StationPermissions` table routes it to, via each kind's command
domains; a server that changes the table changes the routing.

## Who sees what

| Where you are | Scope | You see |
|---|---|---|
| Seated at a station | STATION | the alerts relevant to your role, with what they name; the "everyone aboard" alerts without |
| Seated at the Captain's console | OVERVIEW | every alert; what it names only where your role is also relevant |
| Standing aboard, not seated | HUD | only the "everyone aboard" alerts and their counts, never what they name, and the level the console lights show |
| Not aboard | — | nothing |

An alert never names another ship, a target, a shooter or an emitter, to anyone. Everyone aboard,
seated or not, is shown the same ship condition the console lights show. A passenger learns the level,
never what is behind it.

## What the surfaces show

- **Combat HUD** (top right, when the ship is not nominal): `SHIP CONDITION: <level>`, then up to
  four alerts worst first as `[LEVEL] ALERT ×count — subject`, then `+n more`.
- **Console alert strip** (under every station console, or above it when there is more room there;
  never over it): the same frame, up to three rows — fewer on a small GUI, the rest in `+n more` — and
  at least 280 px wide where the screen allows.
- A row too long for its surface loses what it names first, then shortens the alert's name; the
  severity word and the `×count` are never cut.
- Repeated events are one row with a count. Event alerts expire a few seconds after the last
  occurrence (shield hit 3 s, point defense 2 s, lock lost and collapse 5 s, breach and torpedo 10 s);
  condition alerts stay exactly while the condition is true.

Accessibility (`voidcraft-accessibility.json`): `colorSafePalette` swaps the colour ramp,
`flashReduced` holds the critical header steady, `motionReduced` stops new rows sliding in, and
`textAlternatives` (on by default) spells each row's severity as a word.

## Reading an unexpected result

- **An alert is on the Captain's console but not on mine.** Your role is not relevant to it — that is
  the permission table, not a fault.
- **The HUD says CRITICAL but lists nothing critical.** The level is the ship's condition, and the
  reason is behind a seat — a reactor, a fire, lost weapons. Take a console.
- **A CRITICAL row under a WARNING header.** That row is an event (a torpedo inbound, a breach just
  blown). The header is the ship's condition, which only held conditions set.
- **The HUD says SHIELDS HIT ×40 with no region.** Hits landed on more than one region; the subject
  is kept only while every hit named the same one.
- **An alert vanished early after a lag spike.** The client counts an event alert down from the
  lifetime it was last sent; the next delivery restores anything still live.
- **No TORPEDO INCOMING although a torpedo is inbound.** Nobody aboard has the ship that fired it on
  a sensor contact yet; the warning is a sensor answer.
- **Nothing at all.** The server sends alerts only to a player on the hull (within 3 m of its blocks,
  in the ship's own frame) or seated at one of its stations; `-Dvoidcraft.bridgeDiagnostics=true`
  shows whether a seat is actually open.

## The Damage Control console

The Damage Control console reads the same derivation
([ADR-0068](decisions/0068-one-ship-condition-and-honest-damage-control.md)):

- **Open Tasks** — every fire, every repair work order and every seal or bulkhead task, in one list.
  Repair work orders cover damage from any source: hits, reactor heat, emitter overload, weapon
  overheat and fire. A block rebuilt by hand, or a component healed, drops its task.
- **Hull Breaches** — every durable breach, marked *venting* or *open to space*, until it is sealed.
- **Bulkheads** — the last doors decompression decided about, with whether each is open now.
- **Offline: Damage Elsewhere** — intact equipment the power allocation did not feed, and why
  (*cut off from generation*, *supply exhausted*, *cable saturated*). These are not work orders; the
  repair they wait on is upstream.
