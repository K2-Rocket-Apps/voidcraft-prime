# The Automation Console

`voidcraft:automation_console` ([ADR-0147](decisions/0147-ship-automation-console.md), Issue #546) is where a crew sees
every automation on their ship, switches the ones that can be switched, and writes their own rules. It is fitted on all
five Endeavours (starboard bridge wall, opposite the Computer Station), the Strake (starboard bridge wall, behind
Operations), the five Resolutions, the Horizon, the Bastion, the Thessaly, the Concordance and the Aeternum, and can be placed on any ship
like any other console.

Right-click it to sit down. Its four pages are chosen by their tabs or the keys **1** to **4**.

## 1 Systems

One card per automation the ship already has, with its live state and why:

| Card | What it shows | Control |
|---|---|---|
| ENGAGE ALL | fighting or not, the rules, how many contacts are engaged and held, or why it last stopped | ENGAGE (weapons free) / STOP |
| RETURN FIRE | answering, ready, switched off, or **off in Fleet Battle** | ON / OFF switch, saved with the ship |
| COURSE KEEPER | keeping a course after its pilot stood up, ready, or switched off | ON / OFF switch, saved with the ship |
| PURSUE WARP FOLLOW | following a pursued ship through warp, ready, switched off, or **held in Fleet Battle**, with the follow's own words | ON / OFF switch, **on** by default |
| ENGAGE ALL WARP FOLLOW | the same for ENGAGE ALL's target | ON / OFF switch, **off** by default |
| AUTOPILOT | mode and status, or why it last let go | HOLD / OFF |
| POINT DEFENSE | how many mounts are AUTO, MANUAL, OFF | AUTO / OFF for every mount |
| REACTOR AUTO-SCRAM | how many reactors scram at critical heat | none: it is a safety interlock, not switchable |
| DAMAGE CONTROL CREW | enlisted crew and their tasks | none |
| SHIP COMPUTER | whether Lumen is running; automation never needs it | none |
| CUSTOM RULES | how many of the ship's rules are on | ON / OFF switch for all of them |

ENGAGE / STOP, HOLD / OFF and AUTO / OFF are pressed the way a rule presses them: from the console of the role they
need, and only while nobody else holds that console. The Log page says what happened.

## 2 Rules

The ship's rules in order, each with its state, its sentence, when it last fired, and why it stands where it stands:

| State | Meaning |
|---|---|
| ARMED | watching for its trigger |
| ACTIVE | fired; carrying out or cooling down from its actions |
| WAITING | a crew member or another automation holds the console it needs; it waits up to 10 seconds |
| BLOCKED | the ship refused it, with the ship's own reason ("Not enough power...", "This station does not hold control..."), or it fired more than 6 times in a minute and was stopped |
| DISABLED | switched off, or the ship's custom rules are switched off |
| SUSPENDED | a Fleet Battle holds the ship |

Each row has **ON/OFF**, **RUN** (its actions once now, if its conditions hold), **EDIT**, **^ / v** (reorder) and
**DEL** (press twice within three seconds). **+ NEW** starts a rule; the starter list and **ADD** add a template rule,
switched off, to read and switch on. The group selector shows one group's rules.

## 3 Editor

The rule's parts are listed on the left: **WHEN** (its trigger), each **IF** condition, each **THEN** action and its
**SETTINGS** (name, group, enabled, match all or any, cooldown). Choose a part to edit it on the right; **+ IF** and
**+ THEN** add one. The rule is written out as one sentence at the foot; **SAVE** is lit only when the rule is complete.

- **WHEN:** its conditions become true; an alert of a kind is raised; ship condition reaches a level; combat status
  becomes one; a shield face collapses; the ship is hit; the autopilot lets go; ENGAGE ALL ends; every 10 to 3,600
  seconds; only when RUN is pressed.
- **IF:** weakest shield face, a face down, shields raised, ship condition, an alert active, combat status, autopilot
  mode, ENGAGE ALL running, return fire answering, a compartment breached, lowest pressure and oxygen, worst reactor
  alarm, throttle, hit in the last 10 seconds. Up to 8, all or any.
- **THEN:** throttle, ALL STOP, EMERGENCY STOP, power pips, autopilot off/hold/cruise, ENGAGE ALL or DISENGAGE, point
  defense mode, shields on/off, shield boost, a reactor command, a breaker, a door, an airlock, sensor mode, release
  tractor beams, the main viewscreen. Up to 6, in order. Each says which console it is pressed at.

## 4 Log

The ship's last 16 firings, presses and refusals, newest last.

## What a rule can and cannot do

A rule presses only what a crew member at the ship's own consoles could press, and the ship decides every press:
power, cooldowns, arcs, interlocks, match crew and damage claims all apply. It never takes a console from anyone: while
a crew member or another automation holds the console an action needs, it waits. A crew member who takes a console a
rule is using takes it at once. A course a rule sets at the Helm is handed to the course keeper when the rule's seat
stands up, as a pilot's is.

It cannot fly the stick, fire one mount, choose a target (ENGAGE ALL chooses), claim consoles, override an airlock,
work a hangar, or announce. A rule knows only the ship's own state: nothing her sensors did not disclose.

A pursuit is the crew's own order to chase one ship, so following her into warp is on unless they switch it off.
ENGAGE ALL fights whatever is here, and warping after one target takes the ship from the rest of the fight, so it is
off until they switch it on. See [`warp.md`](warp.md) ("PURSUE and ENGAGE ALL through warp") and
[ADR-0187 D18](decisions/0187-slipstream-chase.md).

## Fleet Battle

On a ship a Fleet Battle holds, neither follows a target through warp, RETURN FIRE never answers, and custom rules and the console's quick controls are
suspended. ENGAGE ALL, the Helm and everything else the crew presses at the consoles work as always.

## Saved with the ship

Rules and switches are saved per ship in `<world>/voidcraft/automation/` and come back after a restart (rules armed
afresh, the journal empty). Only switches changed from their defaults are written, so a file from before the warp
follow switches reads as before. A copied ship (`ship copy`) does not carry rules.

## For developers

`/voidcraftdev automation <ship> list|add <template>|enable|disable|run|delete <rule>|switch <return_fire|course_keeper|custom_rules|warp_follow_pursuit|warp_follow_engage> <on|off>`
and `/voidcraftdev inspect automation <ship>`; see [`dev-commands.md`](dev-commands.md) ("Ship automation").
`scripts/automation-console-smoke.sh` is the dedicated-server check.
