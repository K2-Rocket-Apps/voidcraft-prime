# ADR-0100: ENGAGE ALL and a kept course hold the ship's role, not one console

- **Status:** **Accepted**
- **Decision date:** 2026-10-03
- **Owning issue:** #269 (the owner's combat requests), on the USS Cosco (#279). The owner's report: "i press engage
  all work on uss cosco you just cant turn it off", and, relatedly, "cosco cant fly rn".
- **Amends:**
  - [ADR-0087](0087-engage-all-ship-automation.md): who the automation yields to, and what the key orders.
  - [ADR-0091](0091-helm-courses-that-outlive-their-pilot.md): whose Helm console a kept course yields to.
  - [ADR-0096](0096-console-engage-all-weapons-free-and-screenless-server-seats.md) D5: where sitting down watches.
- **Verification:**
  - `EngageAllIntegrationTest`, the ten cases from `theEngageKeyAtAnotherTacticalConsoleTurnsItOff` on: a ship
    with two Tactical and two Helm consoles, driven through the console's own `PhysicalStationHost` and the
    station gateway. The host methods they call did not exist before this change, so the tests cannot be run
    against the old tree. They were run against the old *decisions* in a scratch copy (the host methods kept, the
    behaviour of each decision reverted): seven of the first eight failed, each for the reason its Context item
    gives, and reverting one decision at a time failed between two and four of them. Those scratch runs are not
    committed. `theEngageKeyAtItsOwnConsoleStillTurnsItOff` is the control that passes either way;
    `aSeatThatCannotHaveTheConsoleDoesNotStandItDown` and `aSeatOutOfReachOfItsConsoleDoesNotStandItDown` pin the two
    guards in D3, the second of which an independent review found missing and which fails on the code before its
    fix.
  - Not run live: `/voidcraftdev engage` was not run on a Cosco, and no console key was pressed in a real client.
  - The existing `EngageAllIntegrationTest` and `EngageAllClickOutTest` cases, unchanged, and `CourseKeeperIntegrationTest`.

## Context

ADR-0087, ADR-0091 and ADR-0096 were written, and tested, on the Endeavour: one Helm console and one Tactical
console. The USS Cosco has two bridges of seven consoles, so two of each. Nothing in those records said which of
two consoles the automation or the crew meant, because there was only ever one.

Reproducing the owner's report in process, on a hunter with a second Tactical and a second Helm console, found four
defects. All four are about consoles, not about ENGAGE ALL's fighting, which works on the Cosco as on the Endeavour
(`/voidcraftdev engage` is ordered from no seat, so the console rules below do not apply to ordering it; D5's
check of the flight token does).

1. **The key cannot turn it off from another bridge.** The Tactical console's key reads DISENGAGE whenever the *ship's*
   ENGAGE ALL is running, at every Tactical console, because its label is the ship's state. What the press *sent* was
   `EngageAllPayload(heldLease, ...)`: engage when the pressing seat held its console's lease. At the console the
   automation sits at, the seat has no lease (it handed it over, or sat down to watch), so the press disengaged. At any
   other Tactical console nothing holds the lease but the player, so the key labelled DISENGAGE ordered ENGAGE ALL
   *again*, and the automation answered `ordered again`. It could be turned off only from the exact console that
   ordered it.
2. **Sitting down and pressing controls only worked at the two consoles the automation sat at.** ADR-0096 D5's
   "sitting down watches, any control takes it back" was decided per station. At the other Tactical console the player
   was given a lease on sitting down, and no control they pressed stood the automation down. At the other Helm console
   it was worse: the Helm's flight token is one per ship while a lease is one per console, and `HelmLeaseBridge`
   deliberately leaves the token with the incumbent. The player held a lease and every Helm key was answered
   `NO_CONTROL_LEASE` (the token mismatch, translated), for as long as the automation flew. **That is "cosco cant
   fly rn".**
3. **A kept course did the same.** ADR-0091's course keeper holds the Helm token at the console its pilot stood up
   from. A pilot who sat at the other Helm console could not take it, and the course flew on under them.
4. **ENGAGE ALL could start without the stick.** It seats its Helm at the ship's lowest-numbered Helm console. With a
   pilot at another one, that lease was free, so it was granted, and the token stayed with the pilot: the engagement ran
   (it fires and designates through Tactical), and every autopilot order it sent was refused, silently, for as long as
   the pilot held the other console.

## Decision

### D1. The ENGAGE ALL key orders what the ship's state says

`PhysicalStationHost.pressEngageAll` orders ENGAGE ALL when it is not running and DISENGAGE when it is, read from the
same status the label reads (`BridgeStatusSource.engageStatus`) before the press can change it. It no longer follows
the pressing seat's lease. The label and the order agree at every Tactical console of the ship.

The server decides, as everything here is: the key sends the same button id it always did, and the label is a
projection of the state the server then reads again. A press that races a change is decided by the state when it
arrives.

A DISENGAGE press stands the automation down even from a seat that holds its own console's lease. That is the gunner
at the second Tactical console who sat down before ENGAGE ALL was ordered.

As a consequence, a key pressed after the automation has ended on its own (an All Stop, a lost lease) now engages on
the first press. It used to take the console with the first press, because the seat had no lease, and engage only on the
second.

### D2. The automation holds the ship's Helm and Tactical roles, at every console

`EngageAllAutomation.yieldStation` and `watchedOnSit` ask which *role of which ship* a station is, not whether it is
one of the two stations the automation seated at. At any Helm or Tactical console of a ship ENGAGE ALL flies:

- sitting down watches (ADR-0096 D5);
- a DISENGAGE press, or any other control a watching seat presses, takes the controls back and stands it down
  (`CREW_TOOK_HELM`, `CREW_TOOK_TACTICAL`, or `DISENGAGED`);
- the seat then holds its own console's lease, and the Helm's flight token binds to it.

A seat that already holds its own console's lease when ENGAGE ALL is ordered (the gunner above) keeps it, and
its non-DISENGAGE controls do not stand the automation down. Only a seat that sat down *after* the automation took
the role is a watcher; this keeps the rule one the crew can predict from what they did, and changes nothing at a
ship with one console of each role.

**The Helm is where that bites.** A pilot who holds a Helm lease *without* the flight token (a second pilot at the
other console, whose lease `HelmLeaseBridge` granted without the token) is not a watcher either, so when the
automation or a kept course takes the Helm their keys are still answered `NO_CONTROL_LEASE`, and nothing here frees
them. They have to close the console and sit down again. A pilot who sits down after the automation took the Helm is
the case this ADR fixes. A fix needs the lease-holder's own token binding to be redone, which is the two-pilot
rule under "Not changed", so it is left.

### D3. A crew claim is asked of the yielding seat before the lease is taken

`StationGateway.reclaim` asks the yielding owners first and then acquires. It used to acquire first and ask only
when the protocol answered `NO_CONTROL_LEASE`, which a second console never does. The order matters because
`HelmLeaseBridge` binds the flight token at the moment a lease is granted, and ignores a grant while another lease holds it.
A claim that took its lease first would find the token still held. Asked first, the incumbent releases, the token is
revoked, and the claimant's lease is granted with it. At the same station the two orders reach the same lease: the
protocol would have refused and the yield been asked then.

They are not the same for a seat that is out of context. `acquire` runs stage 7 (the session is open, the ship is
live, the player is within reach of the console) before it looks at who holds the lease, so a seat whose player had
walked away was refused before anything yielded. Asking first lost that. An independent review found it:
a key pressed from a seat out of reach stood ENGAGE ALL down (`CREW_TOOK_TACTICAL`) and ended a kept course, and was
then refused its lease. `reclaim` now asks `StationProtocol.requireContext` first
(`aSeatOutOfReachOfItsConsoleDoesNotStandItDown`).

The yield is asked only when the claimant could then have the console: when its session is open and in context,
and no live lease on the console is held by anyone but the claimant and the yielding seats (`LeaseYield.ownsSession`). A claim at a console another crew member holds
is refused as the protocol refuses it, and stands nothing down; and a seat there is not left to "watch" either
(`StationGateway.watchedOnSit` says no, so `PhysicalStationHost.seat` acquires, and is refused as it always was).
Without this, asking first would let a seat that cannot have a console end the automation by trying.

### D4. A kept course ends at another Helm console

`CourseKeeper.yieldStation` takes the same role-level reading: a crew seat at any Helm console of the ship takes
the Helm from it. At the console it holds, the lease and the course are handed over as before. At another console the course
ends with the keeper's seat, because a lease cannot move between stations (`StationProtocol.transfer` requires one
station). It is the smallest honest behaviour: the pilot's keys work, and the ship holds station as it does when any
course is released. `inspect helm` says so: `released to the crew at another Helm console … a course cannot move between consoles`.

### D5. ENGAGE ALL refuses to start without the flight token

After its Helm seat is granted its lease, `EngageAllAutomation.start` checks that the ship's flight token is that lease's.
If it is not, a pilot holds the stick at another Helm console: it releases its seats and refuses `STATION_CREWED`,
as it already did for a pilot at its own console. "Stand the pilot down first" now covers every Helm console.

### D6. The "ENGAGE ALL has the controls" message is for Helm and Tactical consoles only

`BridgeStationBlockEntity.onUse` showed it, and `engage_stood_down`, at any console of a ship whose ENGAGE ALL
was running, Engineering's included. It is now restricted to the two roles that can hold something for the player to take back.

## Not changed

- **Two pilots, two Helm consoles, no automation.** The second pilot's lease is granted and its keys are refused,
  because `HelmLeaseBridge` leaves the token with the first. That is its documented rule ("displacing a holder is the
  protocol's decision — takeover and transfer — and not a side effect of sitting down at a spare console"). It is a
  rule about two people, and the owner did not ask for it.
- **The automation's seats carry the ordering player's actor.** When the player who ordered ENGAGE ALL logs out,
  `CourseKeeper.keepAll(actor)` visits every session of that actor, the automation's Helm seat among them, and
  takes its lease for a kept course; `StationProtocol.disconnect` then closes the automation's seats. By reading the
  code ENGAGE ALL ends `CONTROL_LOST` and the ship flies on a kept course with her weapons silent until a crew
  member sits at a Helm console. That predates this ADR and is neither tested nor changed here. (An earlier draft
  said the same of the player dying; `suspendForDeath` has no production caller, so that case cannot arise.)
- **No weapon, armour or shield balance.** Nothing in this record touches a number.

## Consequences

- **What the owner will see.** On the Cosco, DISENGAGE turns it off from either bridge's Tactical console. Sitting
  down at the other bridge's Helm or Tactical console watches it, with the action-bar line; pressing a Helm key
  there takes the ship and flies it.
- **Where it is proved.** `BridgeStationBlockEntity.handleButton` still needs a `ServerLevel` and cannot be run
  in process. The decisions it made inline for these keys now live in `PhysicalStationHost` (`takeControls`,
  `pressEngageAll`), the application module that ADR-0026 moved the console's decisions into, and the block entity calls
  them. The in-process tests exercise those methods. The block entity's own delegation to them, and the console screens,
  have been run by no test; `scripts/station-binding-smoke.sh` and a live client are where they would be seen.
- **Cost.** `reclaim` reads the claimant's station, the leases on it and the station's descriptor on every acquire,
  which is a console sitting down or a lease-less key press: a few map lookups and one small list copy. Nothing runs
  per tick.
