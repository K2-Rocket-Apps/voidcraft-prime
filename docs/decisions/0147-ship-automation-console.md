# ADR-0147: The Ship Automation Console — player rules over existing station commands

- **Status:** **Accepted**, 2026-11-02, by the owner (plan approved in the session that built it).
- **Decision date:** 2026-11-02
- **Issue:** [#546](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/546)
- **Owner's choices (2026-10-31 to 2026-11-02):**
  - anyone who can be seated at the console may edit the ship's rules (no new permission system);
  - a per-ship switch for the automations Voidcraft already had, and for Return Fire in particular: "let user have
    option in automation console in survival if on or not";
  - in Fleet Battle, "disable the auto fire back when you get shot, still have button engage all and helm": automation
    the crew did not trigger is off, everything the crew presses stays on; custom rules are suspended there too;
  - the console fitted on the Endeavour and the Strake.
- **Amends:**
  - [ADR-0106](0106-fire-at-everything-pursue-and-destroy-and-return-fire.md) line 190 ("on for every ship, with no off switch"): RETURN FIRE has a per-ship
    switch (on by default) and never answers for a ship a Fleet Battle holds.
  - [ADR-0091](0091-helm-courses-that-outlive-their-pilot.md): the course keeper has a per-ship switch (on by
    default); off, a course ends with its pilot as before ADR-0091.
  - [ADR-0112](0112-shared-crew-work-framework.md) D11's table of session and actor bands gains a row (D3 below).
  - [ADR-0120](0120-fleet-battle-alpha-match-model.md) / [ADR-0122](0122-production-match-runtime.md): in a match, RETURN
    FIRE and custom rules are off. ENGAGE ALL, the Helm and autopilot, the course keeper, point defense, doors, power
    and the damage-control crew are unchanged.
- **Keeps:** every existing automation's own logic. ENGAGE ALL, RETURN FIRE, the course keeper, the crew framework and
  Lumen decide exactly what they decided before; the switches only decide whether they start.

## Context

Voidcraft already automates a good deal: ENGAGE ALL fights every hostile (ADR-0087), RETURN FIRE answers whoever shoots
a ship (ADR-0106), the course keeper flies a course on after its pilot stands up (ADR-0091), point defense in AUTO
engages torpedoes, blast doors on AUTOMATIC shut on decompression, the damage-control crew repairs (ADR-0112), and
Lumen carries out spoken orders (ADR-0141). None of it was visible in one place, RETURN FIRE could not be turned off at
all, and its status line was never shown. A crew had no way to say "when the shields collapse, put the pips into
shields" without standing at the Helm themselves.

The owner asked for a physical console that shows and controls those automations and lets players build their own
rules, limited strictly to what the ship can already do: no new abilities, no bypassing permissions, power or
restrictions, no AI requirement, and no scripting system.

## Decision

### D1. A console and a role

`voidcraft:automation_console` is a bridge console like any other (`BridgeStationBlock`, its own block-entity type,
`AutomationConsoleMenu`), bound to its ship by ADR-0026's placed-block ownership. Its role, `voidcraft:automation`,
holds `CommandDomain.AUTOMATION` (appended last, because a domain's ordinal is on the wire and in saved knowledge) and
`VIEWSCREEN`. The single-seat Conn holds AUTOMATION too, as ADR-0130 asks a new domain to be granted it by a decision:
a one-seat ship's pilot holds every domain, though an edit still needs a seat at an Automation Console, because the
edit channel is taken only from one. It is shared: several crew may sit at it. Sitting there is the ordinary PHYSICAL seat: 4 m proximity, a
lease, and in a match only her crew.

### D2. Edits are station commands

A change to the rules or switches is `voidcraft:automation.request_edit` (ACTION, domain AUTOMATION), carrying a sealed
`AutomationEdit`: save, delete, move, enable, run a rule, run one action, or set a switch. It is submitted under the
seated player's own session through `StationGateway`, so stages 0 to 10 decide it as they decide a key press.
`AutomationEditHandler` applies it to `ShipAutomationBook`; a list edit names the revision the console showed and is
refused `SUPERSEDED` if the list moved on, which is how two crew editing at once are kept from overwriting each other.

The console talks over two channels, both strictly bounded and versioned (`AutomationCodec`):
`voidcraft:automation_edit` (serverbound, at most 4 KiB, 20 a second a player, decoded on the network thread and acted
on only on the server thread for a player whose open menu is that console) and `voidcraft:automation_view`
(clientbound, at most 12 KiB, to that seat only, at most once a second, or the tick after the seat's own edit, and not
again while nothing changed). The view names no other ship and no contact.

### D3. The rule engine is a crew without hands

`ShipAutomationRules` runs in P3 after the station drain, after every other automation and before the crew framework
(ADR-0112 D8). Every 10 ticks, staggered by ship, it reads one snapshot of each ship's own published state
(`AutomationReadings`), fires each enabled rule whose trigger edge is in the step from the last snapshot and whose
conditions hold, and queues its actions. An action is sent from a `StationAccessMode.SERVER` seat at the ship's
lowest-numbered console of the role the action needs, under the ship's own automation actor, through
`StationGateway.submit`. The station pipeline and the subsystem's handler decide it exactly as they decide a crew
member's press: power, readiness, arcs, interlocks, match crew and damage claims all still apply, and a refusal is
reported against the rule by name (the plain sentences of `LumenExplanations.of`, which needs no Lumen runtime).

It never takes a console from anyone. It seats itself only while no lease of anybody else's — a crew member's, a crew
actor's, ENGAGE ALL's, a kept course's, return fire's — stands at any console of that role and no claim holds the
role; otherwise the action waits, and gives up after 200 ticks. Two exceptions, both what the console's own keys do:
a rule's DISENGAGE claims Tactical as the Disengage key does, and a rule may take the Helm from the course keeper, which
hands a kept course to whoever takes the Helm and gets it back when the rule's seat stands up. It implements
`LeaseYield` and is last in the chain (`LeaseYield.first(engageAll, courseKeeper, returnFire, automationRules)`), so
any crew member who takes a console it sits at takes it at once. It closes each seat as soon as its commands are
answered; a seat at the Helm hands any course it set to the course keeper first, as a pilot standing up does.

Bounds: 32 rules a ship, 8 conditions and 6 actions a rule, a cooldown of at least one second, at most 4 submissions
per ship per tick, 48 queued commands per ship, 256 ships. A rule that fires more than 6 times in a minute is stopped
as a runaway until the crew edit it or switch it off and on. Timer rules fire at most every 10 seconds, so a timer
never trips that limit.

Ids: sessions from `Long.MAX_VALUE - 2^24`, slots below `2^23`, between the computer's band (`MAX - 2^25`) and the
crew's (`MAX - 2^23`); actors `9×10^18 + floorMod(ship, 2×10^17)`.

### D4. A closed vocabulary

Nothing in a rule is an expression. Every argument is a small integer in a closed range (`AutomationValue`).

- **Triggers (WHEN):** its conditions become true; an alert of a kind is raised; ship condition reaches a level; combat
  status becomes one; a shield face collapses; the ship is hit; the autopilot lets go; ENGAGE ALL ends; every N
  seconds (10 to 3,600); only when RUN is pressed. The first snapshot after a boot or an edit is a baseline and fires
  nothing.
- **Conditions (IF, ALL or ANY):** weakest shield face percent; a face down; shields raised; ship condition; an alert
  active; combat status; autopilot mode; ENGAGE ALL running; return fire answering; a compartment breached; lowest
  compartment pressure and oxygen; worst reactor alarm; throttle; hit in the last 10 seconds. Comparisons are a fixed
  set; an ordered one only for an ordered reading.
- **Actions (THEN):** throttle; ALL STOP; EMERGENCY STOP; power pips; autopilot off, hold or cruise; ENGAGE ALL
  (hostile or weapons free) or DISENGAGE; point defense mode; shields on or off; shield boost on one face or every face;
  a reactor command or AUTO output on one reactor or every reactor; a breaker, a door or an airlock at one ship-local
  cell; sensor mode; release every tractor beam; the main viewscreen. Each names its console roles and the command
  kinds it submits, and `AutomationRuleTest` proves every one is a registered kind a named role may send.
- **Left out on purpose:** the raw flight stick, single-mount fire and launch, target designation and tracks (choosing
  targets is ENGAGE ALL's job; doing it here would be new targeting logic), console claims, the airlock override (a
  safety bypass), hangar operations (developer-only, not a station command) and Lumen's announcements.

Rules read only the ship's own state. Contacts enter only through state her own systems already derive from them (the
TORPEDO INCOMING alert, being hit, ENGAGE ALL's own engagement), so no rule learns anything her sensors did not
disclose. A condition on raw disclosed contacts, which would need its own observer seat, is not built; it is a
possible follow-up.

### D5. The existing automations, and their switches

The console's Systems page shows one card per existing automation: ENGAGE ALL, RETURN FIRE, the course keeper, the
autopilot, point defense, reactor auto-scram, the damage-control crew, the ship computer, and the custom rules. Where a
control already exists it is offered: ENGAGE / STOP, autopilot HOLD / OFF and point defense AUTO / OFF are one-off
actions (`AutomationEdit.RunAction`) sent the way a rule's action is. `ShipAutomationSwitches` adds three per-ship
switches, all on by default so a ship nobody has touched behaves exactly as before:

- **RETURN FIRE:** off, `ReturnFireAutomation` does not seat itself for the ship (`Ports.barred`) and stands down an
  answer in progress; the hit is counted as answered, so switching back on answers the next hit, not an old one.
- **COURSE KEEPER:** off, `CourseKeeper.keep` leaves the course to end with its pilot.
- **CUSTOM RULES:** off, no rule of the ship runs.

Reactor auto-scram is shown but not switchable: it is a safety interlock set by the reactor type, and switching it off
would bypass a gameplay restriction.

### D6. Saved per ship

`<world>/voidcraft/automation/ship-<key>.dat`: a CRC32, the schema version, the ship key and the rule set, every enum by
name and every enum-valued argument by its label, so a constant added later cannot change what a saved file means.
Written atomically from P10 when changed and on a clean shutdown; a ship nobody has touched has no file; a retired
ship's file is deleted. A file that fails its checksum, ends early, names a constant this build lacks or comes from a
newer schema is renamed aside (`.unreadable`, `-2`, ...), never overwritten, and the ship starts with every switch on.
Run-time state (cooldowns, the journal) is not saved: after a restart every rule is armed afresh. `ship copy` copies
blocks only, so it does not copy rules.

### D7. Matches

On a ship a Fleet Battle holds, RETURN FIRE never answers and custom rules (and the console's one-off actions) are
suspended; the console says so. ENGAGE ALL, the Helm, the autopilot, the course keeper and everything else the crew
presses are unchanged: the owner's rule is that automation the crew did not trigger stays out of a match.

### D8. Fitting

The Endeavour carries the console at (-5, 2, 12), facing east, opposite her Computer Station; the Strake at (-4, 2, 29),
facing east. Each hull's fitted list names the AUTOMATION role. The Cosco, the Tempest, the Tender, the Halcyon and the
enemy hulls are not fitted in this change.

## Consequences

- A crew can see every automation on their ship in one place, switch RETURN FIRE and the course keeper off for their
  ship, and write rules that press the ship's own consoles for them, with every press still decided by the ship.
- Every refusal has a name the console shows. A rule waiting for a console somebody holds says who.
- Two automations never fight over a console: rules wait for every other automation and every crew member.
- The cost is bounded per ship and engine-wide, and idle ships cost one hash-set membership a tick.

## Alternatives rejected

- **Acting through Lumen's computer seat (ADR-0141):** it refuses whenever Lumen is off, and the owner did not want
  automation to need the AI.
- **A scripting language or expressions:** the owner ruled it out; a closed vocabulary can be proved to reach only
  existing commands.
- **Edits outside the station pipeline:** a side door would need its own session, proximity, crew and rate rules.

## Verification

`AutomationRuleTest` (vocabulary, bounds, summary, templates), `AutomationCodecTest` (round trips, a full ship's view
within its limit, hostile bytes), `AutomationPersisterTest` (byte-for-byte reload, unreadable files set aside),
`ShipAutomationIntegrationTest` on production systems (the Return Fire switch, a match ship that does not return fire
while her crew's ENGAGE ALL runs, a rule firing on a hit through the pipeline and its course kept, waiting for a pilot,
a missing console, a runaway, suspension, a stale edit), and `scripts/automation-console-smoke.sh` on a dedicated
server.
