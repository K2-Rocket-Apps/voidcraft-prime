# ADR-0093: ENGAGE ALL fires at every hostile at once, and circles its target

- **Status:** **Accepted**
- **Decision date:** 2026-09-30
- **Owning issue:** #269 (the owner's combat requests)
- **Amends:** [ADR-0087](0087-engage-all-ship-automation.md):
  - D4, firing: every hostile, not only the target;
  - D5, maneuver: ORBIT, not FOLLOW.
- **Verification:**
  - `WeaponBankPlannerTest`, three `EVERY_HOSTILE` cases:
    - the leftover mounts and a whole strip fire at the second target, once each;
    - a tube stays on the designation, and a mount that cannot fire is not retried;
    - every target shares one fan-out.
  - `WeaponBankFireHandlerAuthorityTest`.
  - `EndeavourAutopilotTest.sheOrbitsTheDrone`: the sandbox Endeavour circles the drone, measured at 96°
    a minute at 5.1 m/s, 1.6 m off the circle, with the target held.
  - `EngageAllIntegrationTest`: ENGAGE ALL now flies ORBIT.
  - `CourseKeeperIntegrationTest`, `FleetScenarioIntegrationTest` and the Helm suites, unchanged.

> **Amended by [ADR-0106](0106-fire-at-everything-pursue-and-destroy-and-return-fire.md) (2026-10-05).** D1's
> designation-first rule focus-fired: every mount that bore on the designation fired at it. A spread press now shares
> its guns evenly over every target in reach, names up to seven beside the designation, and ENGAGE ALL presses the
> new `TRACKED` mode over every contact its rules allow, each locked, its tubes launching at locked targets too.

## Context

The owner ran ENGAGE ALL on the Endeavour against a corvette fleet and said: "it needs to fly around it fast
and shoot with everything, auto-target … fire all at the same time". Two things fell short of that:

- **One target at a time.** ENGAGE ALL designated one hostile and pressed each energy family's bank key at
  that designation. Every mount that did not bear on it was refused NOT BEARING, however many other hostiles
  it did bear on. A capital ship with arrays on every face fired one face at a time.
- **Holding station.** It ordered the autopilot to FOLLOW the target at the doctrine's range and aspect, which
  holds one point off the target: a still target for everyone else.

## Decision

### D1. `AimMode.EVERY_HOSTILE`: the designation first, then every other hostile

- **Wire.** The value is appended to `AimMode`, so every earlier mode keeps its ordinal on the wire.
- **The first target.** An `EVERY_HOSTILE` press plans the mounts at the pressing seat's designation, exactly
  as `DESIGNATION` does (`WeaponBankPlanner.planAtEach`).
- **The rest.** Every energy mount, and every whole phaser strip, that was refused *only* because it did not
  bear on the designation is then planned at the next hostile, and so on down the list. A mount fires at most
  once, at the first target it bears on.
- **Tubes** fire only at the designation: a round steers by the seat's own lock.
- **The other hostiles.** They come from the pressing seat's own knowledge, and the seat names none of them:
  - `TargetSolutionService.hostileContacts` lists the contacts that seat holds and has been told are HOSTILE,
    nearest first;
  - `SeatAim.hostiles` solves at most three of them exactly as a designation is solved, the believed position
    with its uncertainty.

  A contact the seat has not classified, or rates anything but hostile, is never fired on unless it is
  designated.
- **Bounded.** Every target shares the one `MAXIMUM_FAN_OUT` of 96 own-hull traces, so a press still traces
  at most that many lines.
- **ENGAGE ALL** now presses each energy family with `EVERY_HOSTILE`. Its torpedo salvo stays lock-gated at
  the designation.

### D2. `AutopilotMode.ORBIT`: circle the target

- **Wire.** `ORBIT` is appended to `AutopilotMode`. It needs a target, a standoff and an aspect, like
  FOLLOW.
- **The flight law.** Each tick, `AutopilotRun` aims for the nearest point of the circle round the target's
  believed position, at the standoff.
  - Its destination velocity is the target's own plus the circle's tangent at the orbit speed, so she arrives
    on the circle already going round it, and never stops.
  - Which way round is chosen once: the way she is already moving.
  - The target is held at the order's aspect, so her weapons keep bearing.
- **The height.** She flies the circle at the height she had when it engaged. A contact's believed height is
  the coarsest thing a seat knows; the first version flew toward a guess 500 m underground.
- **The speed.** `v = √(a·r/2)`, capped at 30 m/s, where `a` is what her own thrusters can pull her toward the
  centre (the allocator's last answer). The stick's nominal figure alone flung a hull with weak side thrust
  463 m off the circle.
- **The doctrine sets the pace.** A ship that fights bow-on circles on its side thrusters, so the Endeavour's
  bow-on orbit is slow (1.3 m/s measured). Broadside, her main engines carry her round (5.1 m/s). ENGAGE ALL
  keeps ADR-0087's doctrine aspect, which is chosen by where her weapons bear. It now orders ORBIT at that
  standoff and aspect instead of FOLLOW.

## Consequences

- **Scope of D1.** `EVERY_HOSTILE` is ENGAGE ALL's. The console's own keys still fire at the designation or
  along the boresight, as a crew member chose.
- **A fake-world switch.** `FakeShipWorld.anchor` holds one hull still in a world with gravity: the sandbox
  drone rests on real ground live, and the fake has none, so without it the drone fell out of her sensors'
  reach and the test measured nothing.
- **What this machine cannot show.** How fast a capital hull circles depends on her side thrust. The Cosco's
  is small against her mass, so she circles slowly; that is her thrust, not the law.
