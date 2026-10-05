# ADR-0106: Fire at everything at once, PURSUE & DESTROY one ship, and return fire

- **Status:** **Accepted**
- **Decision date:** 2026-10-05
- **Owning issue:** #269 (the owner's combat requests). The owner's report, from the USS Cosco against five
  Endeavours: "it just flies around and fires at 1 ship where their phaser can reach all … I need it to lock on to
  everything and fire at everything at once, not just keep firing at 1 and leave the rest until that 1 is
  destroyed … and not just for Cosco, all ships"; "let me target the ship and press a button, follow and destroy";
  torpedoes "must lock onto all, and torpedo from each side of the ship"; and "if a ship fires at my ship, it should
  fire until the ship is not firing anymore … Cosco just chilling, Endeavour shows up and shoots, Cosco should
  automatically get a lock and shoot until the Endeavour is no longer shooting or has fallen out of the air".
- **Amends:**
  - [ADR-0093](0093-engage-all-fights-every-hostile-on-the-move.md) D1: how a press's mounts are shared between its
    targets, how many targets it names, and which ships tubes launch at.
  - [ADR-0087](0087-engage-all-ship-automation.md) D4 and [ADR-0096](0096-console-engage-all-weapons-free-and-screenless-server-seats.md)
    D1: what ENGAGE ALL fires at beside its target.
- **Verification:**
  - `WeaponBankPlannerTest`, the five `ADR-0106` cases:
    - two guns that bear on two targets fire one at each;
    - fifteen guns over five targets put three on each;
    - a gun with one choice takes it first;
    - each side's tube launches at the locked target on its side, and not at an unlocked one;
    - tubes spread over the locked targets.
    The `EVERY_HOSTILE` cases from ADR-0093 are unchanged and still pass.
  - `LockSystemTest$Tracks`: a tracked contact is locked without being designated, an untracked one's lock breaks,
    tracking the designation holds one lock, and the list is bounded.
  - `WeaponBankFireHandlerAuthorityTest.aTrackedPressFiresAtEveryTrackedContact`.
  - `EngageAllIntegrationTest`, in process on production systems, with a three-array, two-tube gunship:
    - `firesAtEveryHostileInReachAtOnceNotOneAtATime`: three hostiles tracked, locked and losing blocks at once.
      With the planner's choice put back to designation-first, it fails.
    - `launchesTorpedoesAtMoreThanOneLockedHostile`: rounds in flight at both hostiles.
    - `pursuesTheDesignatedShipFiringOnlyAtItThenHoldsWhenItIsDestroyed`: refused with nothing designated; only
      the designated ship loses blocks; `TARGET_DESTROYED` when its hull goes.
    - `returnsFireOnAShipThatShootsHerUntilItStopsThenStandsDown`: an uncrewed ship answers only the ship hitting
      her, does not fly, and stands down once it has been quiet.
    - `aCrewMemberSittingAtTacticalTakesTheConsoleFromReturnFire`.
    - The seventeen earlier cases unchanged: their hunter has one array and one tube, so a spread press is a
      designation press for her.
  - `TacticalConsolePanelTest`: the PURSUE key fits, and overlaps nothing.
  - Not run live: no real client pressed PURSUE, and no live Cosco fought a fleet with this change.

## Context

ADR-0093 meant ENGAGE ALL to fire "at every hostile at once". In practice it focus-fired, for four reasons found in
the code:

1. **Designation first.** `WeaponBankPlanner.planAtEachAim` planned every mount at the designation. Only a mount
   refused `NOT BEARING` or `OUT OF RANGE` there was offered the next hostile. A capital hull's arrays all bear on
   a ship off her bow, so every one of them fired at it, and nothing fired at the four ships beside it.
2. **HOSTILE only.** The other targets were `TargetSolutionService.hostileContacts`, which admits only
   `IffRelation.HOSTILE`. The console's key fights WEAPONS FREE (ADR-0096 D1), so a neutral or suspect ship it
   was allowed to fight was never spread to.
3. **Four at most.** `SeatAim.MAX_OTHER_HOSTILES` was 3.
4. **One torpedo target.** Tubes launched only at the designation, and the salvo waited on the designation's lock.
   A seat held a lock only on its designation, though the lock registry already held up to
   `LockTuning.maxLocksPerObserver` per seat.

There was no way to fight one chosen ship only, and an uncrewed ship that was shot at did nothing.

## Decision

### D1. A spread press shares its guns evenly over every target it names

`WeaponBankPlanner.planSpread` plans `EVERY_HOSTILE`, and the new `TRACKED`, presses:

- **Guns.** A gun is a lone energy mount, a whole phaser strip, or a tube. Each fires at most once.
- **Choices.** A gun's choices are the targets it bears on and reaches with a ready segment. A tube's are the targets
  it bears on that are offered to the tubes.
- **Fewest choices first.** The guns with the fewest choices are given a target first, so a gun that reaches only one
  ship takes it and leaves the guns that reach everything to cover the rest.
- **Fewest guns on it.** Each gun takes, of its choices, the target with the fewest guns of its kind (energy or
  tube) on it so far, the earlier-listed on a tie. A line through its own hull tries its next choice.
- **Bounded.** Every target still shares one `MAXIMUM_FAN_OUT` of 96 traces.
- **Unchanged.** A press with one target, or none, is a designation press, as before. A gun with no choice is
  answered as a designation press at the first target answers it.

Each `Shot` carries the index of the target it was laid on.

### D2. A seat tracks a list of contacts, and every one is locked

- **The list.** `TargetDesignationRegistry` holds, beside each seat's one designation, a track list of at most
  eight contacts, the seat's own tokens. It is replaced, never accumulated, and cleared with the seat.
- **Setting it.** It is set through a new station command, `voidcraft:targeting.set_tracks` (WEAPONS, desired
  state, `TargetTracksHandler`), so automation sets it as a crew would.
- **Locking.** `LockSystem` feeds every tracked contact a lock as it feeds the designation. A tracked contact never
  evicts a lock to make room; the designation still may. `LockTuning.DEFAULT.maxLocksPerObserver` is raised from 4
  to 8.
- **The `TRACKED` press.** `AimMode.TRACKED` (appended, so earlier ordinals keep their meaning on the wire) is a
  spread press over the designation and the seat's track list (`SeatAim.tracked`). A tube is offered a tracked ship
  when the seat's own lock on it guides (`SeatAim.guiding`), and its round steers to the ship it was laid on.
  Tubes face where they are mounted, so port tubes take the ships to port and starboard tubes those to starboard.
- **`EVERY_HOSTILE`** keeps its own targets (the seat's hostiles), now spread, and up to seven beside the
  designation.

### D3. ENGAGE ALL tracks everything its rules allow and fires TRACKED

- **Tracks.** Every evaluation sets its Tactical seat's track list to the contacts its rules allow, nearest first:
  every non-friendly contact under WEAPONS FREE.
- **Energy.** Each energy family is pressed `TRACKED`.
- **Torpedoes.** The salvo goes whenever any lock the seat holds guides at 500‰ or better, pressed `TRACKED`.
- **Unchanged.** It still chooses one target to designate, fly round and count, exactly as before.

This is the same code for every ship ENGAGE ALL fights on: player-ordered, a developer's order, or both sides of
the duel.

### D4. PURSUE & DESTROY: `EngagementRules.PURSUIT`

- **The order.** A new Tactical key, **PURSUE** (button id 123, beside ENGAGE ALL), orders ENGAGE ALL under the
  appended `PURSUIT` rules. The ship it chases is the pressing seat's own designation, read when the order drains.
  `/voidcraftdev engage <ship> on pursue-<id>` names one. With nothing designated it refuses as `NO_TARGET`.
- **Fighting.** The automation is ENGAGE ALL's, with its seats, lease rules, click-out and ORBIT. But it chooses
  only that ship, never sets it aside, tracks nothing else, and fires `DESIGNATION`.
- **The end.** When the ship no longer exists, or her sensors have not held it for `PURSUIT_LOST_TICKS` (10 s), it
  ends as `TARGET_DESTROYED`. Its Helm lease ends with it, so the autopilot lets go and she holds station.
- **The label.** The key reads DISENGAGE while a pursuit runs. Pressed while ENGAGE ALL fights everything, it
  takes the console back and orders the pursuit instead.

### D5. Return fire: `ReturnFireAutomation`

- **What starts it.** Every 20 ticks it reads the IFF assessor's attack memory (`IffAssessor.attacksSince`): which
  ship hit which in the last `CEASE_TICKS` (10 s).
- **When she answers.** A ship that was hit answers when ENGAGE ALL is not running on her, she carries a weapon, and
  her lowest-numbered Tactical console is free.
- **How.** It opens one server seat there (`StationAccessMode.SERVER`, so it shows no screen) under its own actor
  band. It designates the nearest attacker, tracks every attacker that is not friendly and that her sensors hold,
  and presses `TRACKED` energy volleys and torpedo salvos, as ENGAGE ALL does. It never touches the Helm.
- **When she stops.** An attacker that has not hit her for `CEASE_TICKS`, is destroyed, or is gone from her sensors
  is dropped. With none left, the seat stands down.
- **The crew outranks it.** It is a `LeaseYield`, asked after ENGAGE ALL and the course keeper. A crew member who
  sits down at that console or presses one of its controls takes it. ENGAGE ALL's own acquisition takes it too,
  and it stands down on any ship ENGAGE ALL is running on.

## Consequences

- **A one-gun ship is unchanged.** With one gun and several targets, the tie goes to the designation.
- **The Cosco's fire is spread over a fleet.** Each target gets fewer guns than the whole broadside, so each dies
  more slowly, and all are under fire at once. That is what the owner asked for.
- **A wider lock budget.** Eight locks per seat at most, and the developer lock inspection's per-read cap is
  raised from 32 to 64 to match.
- **Return fire is on for every ship, with no off switch.** A toggle is a possible follow-up.
- **Scenario corvettes** are scripted key-pressers (ADR-0058) and keep their scripted fire. Their gunners fight one
  ship, the player's, so a spread changes nothing for them, and return fire does not take a console their scripted
  crew holds.
