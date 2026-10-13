# ADR-0096: The console's ENGAGE ALL fights every contact it can, and a server seat has no screen

- **Status:** **Accepted**
- **Amended by:** [ADR-0121](0121-authoritative-ship-combat-status.md) D9: a target the seat's sensors show out of
  the fight is dropped and never come back for; D2's "comes back when nothing armed is left" no longer reaches a wreck.
- **Decision date:** 2026-10-01
- **Owning issue:** #269 (the owner's combat requests: task #53, "ENGAGE ALL text flashes and glitches in and
  out, and it doesn't fly to the target; I want to click it on, click it off; it auto targets, flies and
  destroys anything it can lock onto and keeps going until there's nothing in sight")
- **Amends:** [ADR-0087](0087-engage-all-ship-automation.md): its rules for the console key, when it leaves a
  target, and what sitting down at a console it holds does.
- **Verification:**
  - `ServerSeatDeliveryTest`: the firing line, the ship alerts and decompression skip a server seat in a
    player's name.
  - `BridgeReadoutEntitlementsTest.serverSeatsAreNotObservers`: the bridge readout does too.
  - `SensorObserverSyncTest.serverSeatsAreObserversWithNoScreen`: a server seat is still an observer, and
    says it is a server seat.
  - `EngageAllIntegrationTest.setsADisarmedTargetAsideForAnArmedOneThenComesBackForIt`: D2 in process.
  - `EngageAllIntegrationTest.clickingOutLeavesItFightingAndSittingBackDownWatchesUntilDisengage`: D5 in process.
  - `EngageAllClickOutTest`: D6 on the Endeavour, ENGAGING on every tick for 30 s after the player clicks out.
    Without D6 it fails at tick 119.
  - `ConditionHysteresisTest.aCyclingOverheatHoldsThroughTheCycle`: D4.
  - `verification/engage-console/capture.sh`: the owner's report in a real development client. It was run
    before and after the change; [its README](../../verification/engage-console/README.md) has both runs.

> **Amended by [ADR-0100](0100-engage-all-and-kept-courses-hold-the-ships-role.md) (2026-10-03).** D5's rules (sitting
> down watches; DISENGAGE or any other control takes it back) hold at every Helm and Tactical console of the ship,
> not only the two ENGAGE ALL's seats sit at, and the key's order follows the ship's ENGAGE ALL state rather than the
> pressing seat's lease. Both were found on the USS Cosco, which has two of each.

> **Amended by [ADR-0106](0106-fire-at-everything-pursue-and-destroy-and-return-fire.md) (2026-10-05).** D1's WEAPONS
> FREE now reaches the spread too: ENGAGE ALL tracks and locks every non-friendly contact and fires at all of them at
> once. The PURSUE key orders it under `PURSUIT` rules against one designated ship.

## Context

The owner sat at the Endeavour's Tactical console with the sandbox drone locked and pressed ENGAGE ALL.
Two things went wrong. The console's text "flashes and glitches in and out", in the View and on the panel.
And she did not fly to the target.

`verification/engage-console/` reproduced both live, from a real client pressing the console's own keys.

- **The flicker.** Once ENGAGE ALL was on, what the console drew changed 264 times in 41 s.
  - The designated target flipped between `#1` and `none` several times a second.
  - The View's read-out jumped between four lines and two, and the alert strip moved with it.
  - The report shown alternated between knowledge version 48 and version 9: two different seats' reports.
- **No flight.** ENGAGE ALL went straight to `COMPLETE under HOSTILE rules ... holding station`. She did not
  move, and fired nothing.

**Why it flickered.** ENGAGE ALL seats its crew as two server seats, at the ship's own Tactical and Helm
consoles. It does this in the name of the crew member who ordered it (ADR-0087), so its fire is
attributable to them. Every per-seat channel delivers by actor:

- the Science report;
- the firing line;
- the bridge readout and the target it aims at;
- the ship alerts.

So every tick the player who ordered it was sent up to three reports, one per seat in their name, and their
console showed whichever arrived last. The automation's Helm seat holds no SENSORS domain, so its report
carries no target. That is the `#1`/`none` flip.

**Why she did not fly.** The console key ordered HOSTILE rules (ADR-0087 D2). Only a contact that has hit
her, or holds a lock on her, reads HOSTILE. The drone the owner had locked had never fired, so it read
NEUTRAL, and ENGAGE ALL found nothing to fight.

A third gap showed in the live duel (ADR-0095). ENGAGE ALL stays on a target until its sensors lose it.
The Cosco circled a disarmed Endeavour for twelve minutes, because the wreck stayed on her plot. Every other
ship she held waited.

## Decision

### D1. The console key orders WEAPONS FREE

One press of ENGAGE ALL fights every contact her Tactical seat has classified that is not FRIENDLY, one after
another. That is what the owner asked the key to do: "anything it can lock onto".

- **What is unchanged.** A contact the seat has not classified is still never chosen, and a friendly one
  never is.
- **What it amends.** ADR-0087 said "a crew never gets it from one key press".
- **The developer command.** `/voidcraftdev engage <ship> on [hostile|all]` keeps both rules. `hostile` stays
  its default.

### D2. A target that shows no weapon is set aside while another still does

Every evaluation, while she is on a target, she checks two things:

1. her Tactical seat's sensors could disclose the target's weapons (`WEAPON_PRESENCE`), and show none;
2. another contact the rules allow still shows a weapon.

When both hold, the target is counted done (`#N shows no weapon after S s under fire: set aside for #M,
which does`), and she takes the armed one.

- **Coming back.** She comes back to a disarmed target when nothing armed is left, so everything her sensors
  hold is fought in the end.
- **Finishing.** ENGAGEMENT COMPLETE still means her sensors hold nothing the rules allow.

The test reads only the seat's own disclosure. Destroying a mount's block removes its component, so a
disarmed hull's scan shows no `WEAPON_PRESENCE`. That is the same evidence the score's threat term already
uses. A target she is on that still shows a weapon is never switched away from, so two armed targets cannot
make her flip between them.

### D3. A server seat has no screen

`StationSession.serverSeat()` is true for `StationAccessMode.SERVER`. That covers:

- ENGAGE ALL's crew;
- a course kept for a pilot who left (ADR-0091);
- a scripted scenario crew;
- a developer command's seat.

Such a seat has no body, so nothing it knows, or is answered, is delivered to a player, even one who shares
its actor. Each channel skips it:

- **Science reports.** The observer sync knows which observers are server seats
  (`SensorObserverSync.serverSeat`). Their reports are still built, because the main viewscreen shows its
  Tactical seat's picture, but they are sent to nobody. They no longer keep their actor "active": a player
  who stands up while a seat in their name fights on is sent the vacant report, as any player who stands up
  is.
- **Firing line.** `FireResultCoordinator.seatsOf`.
- **Bridge readout.** `BridgeReadoutEntitlements.observersOf`. The readout's seat target
  (`BridgeReadoutReplicationHook.targetOf`) and the Helm's navigation target (`BridgeReadoutProjector`) look up
  the observer's own seat, never a server seat at the same station.
- **Ship alerts and decompression.** `ShipAlertEntitlements.frame` and `DecompressionEntitlements.observersOf`.
- **Hull-impact feedback.** `HullImpactBroadcastHook.damageControlEntitled`.

The crew roster still lists a server seat. The console's "TAC MANNED" is true, and it is what tells the crew
the automation has the console.

### D4. A weapon's overheat warning holds through its fire cycle

With D1–D3 in place, the live run still showed one thing changing on the View about once a second: the
alert strip jumped 11 pixels.

- **What the samples named.** The harness's samples named the row: `WEAPON_OVERHEATED`. ENGAGE ALL fires the
  beam as fast as it will fire. It trips its heat, cools below it, fires and trips again. The warning was on
  for about 32 ticks and off for 10, on every cycle.
- **Why it blinked.** `ConditionHysteresis` (task #31) holds a CAUTION cause through flicker, but shows and
  clears a WARNING on the tick it is derived, so the row came and went with every cool-down.
- **The change.** A WARNING of a kind a working ship cycles through by itself (`ConditionHysteresis.CYCLING`:
  `WEAPON_OVERHEATED`) is held through its release, as a caution is. It still shows the tick it is first
  derived, and clears `RELEASE_TICKS` (5 s) after the last trip.
- **What is unchanged.** Damage, breaches and a supply a quarter short still clear the moment they are
  repaired.

`ConditionHysteresisTest.aCyclingOverheatHoldsThroughTheCycle` fires a beam hot for a quarter of each 30-tick
cycle for a minute: its row never leaves, and it clears five seconds after the last trip.

### D5. Clicking out leaves it fighting; sitting back down watches

The owner asked: "can I click out and it will still destroy, fly, do it all, when I press ENGAGE ALL?"

- **Clicking out.** It always did keep fighting: closing the console closes only the player's own seat, and
  ENGAGE ALL holds the Helm and Tactical through its own.
- **Coming back.** Coming back stopped it. Opening either console acquired its lease, and ADR-0087 had the
  automation yield to any crew member who sat down (`CREW_TOOK_TACTICAL`). A player who clicked back in to see
  how the fight was going stood it down before they could see anything.
- **The change.** `LeaseYield.watchedOnSit` lets a yielding seat say a station is one a crew member who merely
  sits down should watch. ENGAGE ALL says it of both its consoles, and `PhysicalStationHost.seat` then opens
  the player's session without the lease. The console tells them: `ENGAGE ALL has the controls: press
  DISENGAGE, or any control, to take them back`.
- **Taking it back.** DISENGAGE stands it down as `DISENGAGED`. Any other control on either console stands it
  down as ADR-0087 says, and the press then applies; the console's own View, Panel and zoom keys are the
  client's and send nothing.
- **A kept course.** It does not say it, so a pilot who comes back to the Helm takes their course back by
  sitting down, as ADR-0091 has it.

`EngageAllIntegrationTest.clickingOutLeavesItFightingAndSittingBackDownWatchesUntilDisengage` plays it in
process, through the console's own `PhysicalStationHost`:

1. The player presses ENGAGE ALL and closes the console.
2. The ship keeps firing and flying ORBIT.
3. The player sits back down: seated, with no lease, and ENGAGE ALL still engaging.
4. DISENGAGE ends it and hands them the console.

### D6. A crewmate's analysis nobody refreshes gives way to the seat's own look

The first live run of D5 found ENGAGE ALL dropping its target for about 7 s when the player clicked out.
`EngageAllClickOutTest` reproduced it on the Endeavour in process: 119 ticks after the player's seat closed,
the drone went `STALE` and ENGAGE ALL read COMPLETE, though her sensors still saw it.

**What happened.**

1. While the player sat at Tactical, their seat's survey array analysed the drone to DEEP. That analysis was
   shared, as `CREW_SHARED`, with the automation's Tactical seat.
2. That seat's own looks come from the search array, at BETTER. The sweep skips a shallower look at a contact
   held more deeply (Issue #224), so it never refreshed the copy.
3. Once the sharer left, nothing did. A track goes stale 120 ticks after its last refresh, and DEEP takes 100
   ticks to shed to BETTER. The copy went stale first.

**The change.** `SensorSweep` now skips a shallower look only over the seat's own deeper reading, or over a
shared one refreshed within `staleAfterTicks - degradeAfterTicks` (80 ticks).

- **After that,** the seat's own look is applied. The track stays alive, at the cost of the depth it can no
  longer vouch for.
- **Never overwritten by a share.** The record is then the seat's own, and the share step never overwrites
  an observer's own record.
- **Issue #224's case is unchanged.** A seat's own analysis surviving its search array's faster looks is the
  same as before.

With it, `EngageAllClickOutTest` holds ENGAGING on every one of the 600 ticks after the player leaves.

## Consequences

- **What the console shows.** The console ENGAGE ALL was pressed at shows the player's own seat's picture,
  and only that. Their seat keeps its own designation and lock.
- **The status line.** ENGAGE ALL's state is on the console's status words (ADR-0087), which are per ship,
  not per seat. They are unchanged.
- **What a player loses.** A player standing aboard, not seated, used to see ENGAGE ALL's picture on their
  combat HUD whenever it ran in their name; the duel videos (ADR-0095) show it. They no longer do: the HUD
  is a seat's, and they hold none.
- **Logs.** The `voidcraft/fire-result` log lines are written per delivery, so ENGAGE ALL's presses no longer
  appear there. `inspect combat` names each family's last answer (ADR-0095 D5), and the harnesses that check
  ENGAGE ALL already read it.
- **A wreck that keeps a weapon.** D2's evidence is the mounts her sensors are shown. A mount the component
  registry still holds shows as a weapon whatever its health, so a target whose mount block survives is
  fought until her sensors lose it, as before D2.
