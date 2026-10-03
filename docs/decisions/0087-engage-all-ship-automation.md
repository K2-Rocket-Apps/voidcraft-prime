# ADR-0087: ENGAGE ALL — a ship that fights every hostile it holds, through its own stations

- **Status:** **Accepted**
- **Decision date:** 2026-09-29
- **Owner:** the owner's request for an "all out kill mode" (the coordinator's lane #42): "auto flies,
  targets, destroys all ships in sensor range … keeps firing until sensors don't see it … I don't want 1
  target any more, I want the ship to be smarter."
- **Prerequisites:** [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md) (the
  station pipeline), [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md) and
  [ADR-0053](0053-iff-relation-from-observed-conduct-and-fire-control-lead.md) (what a seat knows, and who it believes hostile),
  [ADR-0040](0040-target-locks-guidance-quality-ewar-and-bounded-spoofing.md) (locks),
  [ADR-0054](0054-placed-sensor-arrays-and-directional-sensing.md) (arrays),
  [ADR-0058](0058-one-command-combat-scenarios.md) (server seats),
  [ADR-0067](0067-fire-result-channel.md) (fire results),
  [ADR-0071](0071-phaser-arrays-weapon-banks-and-own-hull-interlock.md) (bank fire and the own-hull
  interlock), [ADR-0077](0077-helm-throttle-autopilot-and-navigation-target.md) (the autopilot and the
  Helm's navigation target).
- **Amends:** ADR-0077 D5 (an APPROACH or FOLLOW order may hold its target off her bow; see D6).
- **Verification:** `EngagementRulesTest` (model); `WaypointGeometryTest`, `HelmAutopilotTest` (the
  aspect); `EngageAllIntegrationTest` (bootstrap, in process on production systems: five tests, one of
  which destroys two targets with her own fire and then holds station); `TacticalConsolePanelTest` (the
  key and the line); every
  `./gradlew build`. **Not** run on a live server or client: see *What this record does not prove*.

## Context

A Tactical crew could designate one contact, lock it and fire at it, and a Helm crew could fly the
autopilot relative to one navigation target. Nothing chose the next target when the first was gone, and
nothing flew and fought at once. The owner asked for one switch that does all of it, for every hostile
in sensor range, one after another, until nothing is left.

`AGENTS.md` sets the terms: automation uses the same ship capabilities and commands as a crew, and there
is no AI-only rule set. Enemy AI (#46, #47) is not this record's; this is the player's own ship's
automation, and the same class is what those issues can seat on an enemy hull.

> **Amended by [ADR-0093](0093-engage-all-fights-every-hostile-on-the-move.md) (2026-09-30).** It fires each energy
> family at the target *and* at every other hostile its seat holds, the mounts that do not bear on the target
> taking the next hostile they bear on. It flies ORBIT, circling the target at the doctrine's standoff and
> aspect, instead of FOLLOW.

> **Amended by [ADR-0100](0100-engage-all-and-kept-courses-hold-the-ships-role.md) (2026-10-03).** Wherever this
> record says the crew take "the console" back, it is the ship's Helm or Tactical *role*, at any of her consoles of it:
> the key orders what the ship's state says rather than what the pressing seat's lease says, and it will not start
> while a pilot holds the flight token at another Helm console.

## Decision D1 — ENGAGE ALL is a crew of two server seats

`EngageAllAutomation` (`voidcraft-application`) seats two sessions with `StationAccessMode.SERVER` — which
waives only the proximity check a body-less seat cannot answer, as ADR-0058's scripted crews do — at the
ship's own Tactical and Helm consoles, in the name of the actor who ordered it, and holds both control
leases. Everything it does is an ordinary `CommandEnvelope` through `StationGateway.submit`, decided by the
pipeline's stages and the shipped handlers:

| What | Command | Station |
|---|---|---|
| Point defense to automatic on every mount, once | `pointdefense.set_mode_all` AUTO | Tactical |
| Designate the chosen contact (the lock follows it, ADR-0040) | `targeting.select_target` | Tactical |
| Fire every energy mount that bears | `weapon.request_bank_fire` Family(PHASER / BEAM / SPINAL), DESIGNATION, one press per family she carries | Tactical |
| Launch every tube that bears, while the lock is good | `weapon.request_bank_fire` LAUNCHER family, DESIGNATION | Tactical |
| Make the target the Helm's navigation target | `nav.set_target` | Helm |
| Close to range and hold her best side on it | `nav.set_autopilot` FOLLOW (standoff, aspect) | Helm |
| Nothing left: hold station, let the designation go | `nav.set_autopilot` HOLD, `targeting.release` | both |

So readiness, arcs, the own-hull interlock ("never fire through its own hull": bank fire always traces,
ADR-0071 D4), guidance quality, damage protection and the fire-result channel apply to it exactly as to a
person's press. Its seats' damage carries the ordering actor's name, so a scenario's claims treat its
shots as that player's. It reads only what its own two seats' sensors disclosed: its Tactical seat's
knowledge ledger, its lock, its designation; its Helm seat's navigable contacts.

## Decision D2 — Ordering it, and taking it back

- **The key.** The Tactical console's **ENGAGE ALL** key (button id `108`) submits
  `voidcraft:weapon.set_engage_all` (WEAPONS, desired state, `CommandTarget.OnShip` naming the seat's
  own ship). Stage 1 refuses a seat on another ship, stage 6 a role without WEAPONS (every role but
  Tactical) and a seat without the console's lease, and `EngageAllHandler` refuses an envelope whose
  `OnShip` names any ship but the seat's own (`TARGET_UNAVAILABLE`). The handler only records the order in
  `EngagementOrders`; the automation acts on it in P3, straight after the drain that applied it.
- **Handing over.** The seat that pressed it hands Tactical's lease to the automation's seat
  (`StationGateway.transfer`); that seat stays open, watching. The automation takes the Helm's lease with
  an ordinary acquire and **refuses to start** — `STATION_CREWED` — when another crew member holds either
  console: it flies only an empty Helm.
- **Taking it back.** `StationGateway.acquire` asks a `LeaseYield` when the protocol refuses a seat
  `NO_CONTROL_LEASE`: the automation stands down and the crew seat gets the lease. So sitting down at the
  Helm (`CREW_TOOK_HELM`) or Tactical (`CREW_TOOK_TACTICAL`), or pressing any control but the main
  viewer's at the console it took over, ends it; the same key, now reading **DISENGAGE**, ends it as
  `DISENGAGED` (`StationGateway.reclaim` with `Claim.DISENGAGE`). All Stop, Emergency Stop and a manual
  maneuver key end it by name (`ALL_STOP`, `EMERGENCY_STOP`, `MANUAL_HELM`) because the autopilot it
  engaged lets go for that reason (ADR-0077 D3); a lease lost any other way is `CONTROL_LOST`, and the
  ship leaving the active set `SHIP_UNLOADED`. Every end is kept, with a bounded decision log.
- **Developer command.** `/voidcraftdev engage <ship> on|off [hostile|all]` records the same order from
  no seat, behind the suite's flag and permission level 4; `/voidcraftdev inspect combat <ship>` reads
  the automation.

## Decision D3 — Who it may choose, and the score

**Hostility is modelled, so it is reused.** A contact is a candidate only when the Tactical seat's own
sensors hold it — `ACQUIRING`, `TRACKED` or `DEGRADED`; a `STALE` or `LOST` contact is not seen — and its
`IFF_RELATION` has been **disclosed to that seat** (ADR-0053: a ship that hit hers within the attack
memory, or holds a guiding lock on her, reads `HOSTILE`), and its position is disclosed. The rules
(`EngagementRules`): `HOSTILE`, the key's, takes only hostiles; `WEAPONS_FREE`, only from the developer
command, takes every classified contact that is not friendly. A contact that turns `FRIENDLY` while
engaged is released at once.

**The score** (`TargetScore`), from that seat's disclosed fields only:

| Term | Points |
|---|---|
| Threat | 400 hostile (250 suspect, 100 neutral under weapons free); +100 if seen to carry weapons; +20 per weapon class resolved, at most 4 |
| Range | 300 × (1 − min(range, 1 000 m) / 1 000 m): the nearest is the most urgent |
| Damage | 150 when its shields are seen down; else 150 × the share of its shield strength band that is gone |
| Bearing | 100 × (1 − the angle between it and the side her weapons want on it / 180°) |

The highest total wins; a tie goes to the lower contact number.

**One target at a time.** Once chosen, a target is not re-scored. The automation stays on it until its
Tactical seat's sensors **no longer hold it** — it left sensor range, it was out of sight long enough to go
stale, or it is gone (Valkyrien Skies deletes a hull whose last block is destroyed) — and only then scores
again and takes the next. With none left it orders HOLD, releases its designation and reads
**ENGAGEMENT COMPLETE**, still watching; a new hostile is engaged the same way. A contact the pipeline
refuses to let it designate is passed over for ten seconds rather than pressed forever.

**Not yet complete.** For its first ten seconds (`FIRST_LOOK_TICKS`) its new seat's picture is still
filling, and a contact the seat holds whose relation is not yet disclosed (detection tier, no
`IFF_RELATION`) may still turn out hostile: either one keeps it `SEARCHING` rather than complete, logged as
"classifying N new contact(s)". While it searches with no target the autopilot holds where it lost the
last one (ADR-0077's lost-target hold). A contact that stays at detection tier for good keeps it searching
for good; that is deliberate — it will not call a sky clear that it cannot classify.

## Decision D4 — Firing

An energy volley every 10 ticks and the torpedo salvo every 40, both at the seat's designation. The volley
is one `weapon.request_bank_fire` press per energy family she carries (phasers, beams, spinal mounts),
not the console's Fire All Bearing: it names the families so that what Fire All Bearing covers can
change (tubes that bear, for one) without letting torpedoes past the lock and arming gate below, and it
relies only on the bank-fire contract — the planner decides which mounts bear, whatever their arcs. A press
between shots is answered by the bank-fire handler with `COMPONENT_UNAVAILABLE` when no mount could fire
(cycling, not bearing); the automation counts those rather than logging them, and the fire-result ledger
counts every mount's reason per bank as it does for a person. The salvo is pressed only while the seat's
lock on the target **guides at 500‰ or better**, and only when the target lies beyond a standard torpedo's
arming run plus 10 m (`EngagementDoctrine.torpedoMinimumMetres`): nearer, a launch is a dud. Since
ADR-0090 a round arms once it has flown 24 m, so that gate is 34 m.

## Decision D5 — Maneuver: the doctrine of her weapon mix

`EngagementDoctrine` reads her banks (ADR-0071's index, kept from commit events) and the reach of her
energy mounts, which it reads again only when the bank counts change:

- **Which side.** Each of her four horizontal faces is weighed: an array or beam counts one, a spinal
  mount two, a tube one; arrays count 1.25 times as much on a beam, and spinal mounts and tubes 1.25 times
  as much on the bow, so a tie goes to the broadside for arrays and to the bow for torpedoes and spinal
  mounts. The heaviest face is held on the target; a remaining tie goes bow, port, starboard, stern.
  Dorsal and ventral mounts bear either way and do not vote.
- **How close.** 0.6 of the shortest energy reach (so every energy mount reaches with margin); with tubes
  alone, the torpedo minimum plus 30 m; never inside 25 m.

It orders the Helm's autopilot to FOLLOW the target at that standoff and aspect. The autopilot's own
guidance (ADR-0077 D4) flies it, through `FlightController`, the allocator and P10: nothing here writes a
force, a velocity or a pose.

## Decision D6 — The one Helm hook: an aspect on an autopilot order

`AutopilotOrder` gains `aspectDegrees` — where APPROACH and FOLLOW hold the target off her bow, positive to
port (ADR-0062), 0 for every other mode and for every existing order and key. `AutopilotRun` keeps her bow
on `WaypointGeometry.facePointForAspect(frame, target, aspect)`: the offset to the target turned about her
own up axis on her own axes and carried back through her frame. The three-argument constructor and every
factory are unchanged. This is a separate commit so the Helm's other owner can review it on its own.

## Decision D7 — Cost

Per engagement per tick: two seat renewals, two lease reads, one autopilot read and one contact lookup.
Every 20 ticks, one pass over the Tactical seat's own contact set, which its knowledge budget bounds and
the automation caps again at 64. Bank counts every 100 ticks; energy reach only when they change. At most
64 ships engaged at once, 256 ended engagements remembered, 12 decisions kept per ship. No component scan,
no flood fill, nothing whole-ship.

## Decision D8 — What the consoles show

The Tactical console's status words carry the automation's state (`EngageAllWords`: phase, last end,
targets fought, hostiles held, range to target, rules; every word a signed short). The console draws it
at the head of its alert band — `ENGAGE ALL: engaging at 62 m, 1 done, 2 held`, `ENGAGE ALL: complete, 2
done, holding station`, `ENGAGE ALL ended: a crew member took the Helm` — and the key beside the shield
colour control reads **ENGAGE ALL** or **DISENGAGE**. A player who sits down at the Helm or Tactical console
and so stands it down is told so on the action bar. Nothing on the console names the automation's target:
its contact number is its own seat's, which means nothing to the crew; the range does.

The optional Captain's console control was **not** added: ADR-0019 D3 keeps the Captain's console
presence and severity, not authority (`CommandDomain.COMMAND` has no command kind), and giving it its
first command is the owner's decision to make, not this record's.

## What this record does not prove

- **No live run.** Nothing here was run on a dedicated server or a client. The console key, the alert-band
  line and the action-bar notice are laid out and audited in the client's own font by the panel tests, not
  photographed. See *What to watch live*.
- **What is destroyed in process, and what is deleted.**
  `destroysTwoHostilesWithItsOwnFireOneAfterTheOtherThenHoldsStation` is the destruction proof: two one-block
  hostiles at 25 and 31 m, and nothing deleted by hand. Her phaser array destroys each hull's last block,
  and the harness then deletes the emptied hull, as Valkyrien Skies does. Her sensors lose it and she takes
  the next. With none left she reads ENGAGEMENT COMPLETE, holds station and stops firing.
  `fightsEachHostileUntilItsSensorsLoseItThenTheNextThenHoldsStation` covers what that one cannot. Its
  targets are 3-block cubes, one of them 185 m off, and it checks four things. The near one loses blocks to
  her fire. No torpedo is launched inside the arming run. A salvo goes at the far one on a good lock. A
  neutral her sensors hold is never engaged. That test **deletes** each target by hand once the point is
  made, rather than waiting for it to be worn away. Fire control aims at her sensors' estimate (about ±2 m
  from a search array; `inspect combat` prints it), so a small target is hit only when that error falls
  across the line of fire. Beams also tunnel (below), so wearing a 27-block cube away, or hitting one block
  48 m off, did not happen in test time. That the automation wears a real ship down to deletion on a live
  server, and that Valkyrien Skies 2.4.11 deletes the emptied hull, was not checked here.
- **A large hull is not "destroyed" quickly.** Beams and arrays strike the first solid cell on the line to
  the believed centre, so they tunnel: after a hole is bored through a target, later shots along the same
  line pass through it. The automation keeps firing until the sensors lose the target, as the owner asked,
  so against a large armoured hull it keeps firing for a long time and may keep missing through its own
  hole. Moving to a new firing angle when shots stop landing is a follow-up.
- **An unclassifiable contact keeps it searching** (D3): a detection-tier contact at the edge of her
  sensors holds ENGAGEMENT COMPLETE back for as long as it stays unclassified.
- **Its hull must be able to fly.** The in-process hunter has no engines; the autopilot orders are checked,
  the flight is ADR-0077's and was not re-proved here.

## What to watch live

Run the server with `-Dvoidcraft.bridgeDiagnostics=true` (fire results and station decisions at INFO).

**Hostiles that shoot back.** `scenario fleet 3`, `scenario fleet start`, then sit at the Endeavour's
Tactical console and press **ENGAGE ALL** (or `/voidcraftdev engage <her id> on` with nobody seated):

1. The key reads DISENGAGE and the alert band `ENGAGE ALL: taking station`, `searching, N hostile held`,
   then `engaging at … m, 0 done, N held`. `/voidcraftdev inspect combat <id>` shows the target (contact and
   ship id), its score terms, the doctrine (which face, what standoff) and `lease held` on both seats. A
   corvette is a candidate only once it has fired on her or holds a guiding lock on her (ADR-0053); before
   that the line reads `searching, 0 hostile held`.
2. The Helm console's autopilot line reads FOLLOW; she turns the doctrine's face onto the target and closes
   to its standoff.
3. `voidcraft/fire-result` salvo lines from the automation's seat (`FIRED`, `HIT`, `NOT BEARING`,
   `COOLING`). Torpedoes launch only when the lock reads LOCKED at 500‰ or better and the target is past
   ~34 m (ADR-0090; it was ~165 m before a round armed by distance); closer, `inspect combat` counts no
   salvo presses. Against a small hull, many `MISS` answers with a good lock mean the estimate
   (`inspect combat`'s `estimate ±… m`) is wider than the target.
4. When a corvette's hull is gone, or leaves her sensors, `inspect combat` logs "no longer held by her
   sensors" within a few seconds and names the next. After the last, the band reads `complete, N done,
   holding station`, the autopilot HOLD, and fire-result lines stop. If it reads `searching` instead,
   `inspect combat` says how many contacts it is still classifying (D3).
5. Sit down at the Helm: the action bar says ENGAGE ALL stood down; the Tactical band reads `ENGAGE ALL ended: a
   crew member took the Helm`. Press ENGAGE ALL again, then DISENGAGE: `ended: disengaged`. Press it again
   and All Stop at the Helm: `ended: All Stop at the Helm`.

**Targets taken one after another, on demand.** `ship spawn endeavour`, then `ship spawn drone` two or three
times at points around her (`ship spawn drone <x> <y> <z>`), then `/voidcraftdev engage <her id> on all`
(weapons free: a drone never fires, so it is never HOSTILE and the key's rules leave it alone — check that
first with `engage <id> on`, which should complete with `0 done` once her sensors have classified them). With `all`, she takes the best-scored
drone; `ship despawn <its number>` removes it, and within a few seconds she names the next. After the last
despawn: ENGAGEMENT COMPLETE and HOLD.

## Consequences

- One press fights every hostile the ship's sensors hold, one after another, and hands the ship back the
  moment anybody at her Helm or Tactical console touches a control.
- The automation has no rule a crew does not: what a crew cannot know, it cannot choose; what the pipeline
  refuses a crew, it refuses the automation.
- A target is fought until it is gone from the sensors, not until it is disabled.
