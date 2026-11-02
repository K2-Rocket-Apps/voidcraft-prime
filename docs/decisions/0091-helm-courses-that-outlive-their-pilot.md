# ADR-0091: Helm courses that outlive their pilot, and CRUISE

- **Status:** **Accepted**
- **Amended by:** [ADR-0146](0146-ship-automation-console.md): each ship's Automation Console has a course-keeper
  switch (on by default); off, a course ends with its pilot as it did before this record.
- **Decision date:** 2026-09-30
- **Owning issue:** #283 (the Helm), under #269
- **Related:**
  - ADR-0018: stations, sessions and leases.
  - ADR-0077: the Helm's throttle, autopilot and navigation target.
  - ADR-0087: ENGAGE ALL, whose server seat and `LeaseYield` this reuses.
- **Verification:**
  - `CourseKeeperIntegrationTest`: the sandbox Endeavour, in process, through the station pipeline.
    - CRUISE flies on after the pilot stands up, and is handed back to a relief pilot.
    - GO TO arrives after the pilot logs out.
    - A Helm with nothing set is not kept.
    - FOLLOW finds its target again from the keeper's own seat.
  - `HelmNavKeysTest`: the CRUISE key.

> **Amended by [ADR-0100](0100-engage-all-and-kept-courses-hold-the-ships-role.md) (2026-10-03).** A kept course yields
> to a crew seat at any Helm console of the ship. At the console it holds, the course is handed over as below; at
> another, the course ends with the keeper's seat, because a lease cannot move between consoles.

## Context

The owner asked for the Helm to "turn autopilot or set course or just go forward, keep going while I'm clocked
out".

Before this change, the autopilot flew on the Helm's control lease. A lease ends when its seat closes: when the
pilot closes the console, walks away or logs out. When the lease ended, the Helm revoked the stick and the
autopilot, and she held station where she was. `docs/helm-console.md` said so: "Stay at the console."

There was also no order that meant "keep going". GO TO stops at its waypoint, and a held Forward key is a stick,
not an order: it goes with the lease.

## Decision

### D1. CRUISE: keep going ahead

`AutopilotMode.CRUISE` is appended, so every earlier mode keeps its ordinal on the wire.

- **What it flies.** When CRUISE engages, it latches her bow's horizontal heading and her height. Each tick it
  flies toward a point 400 m ahead of her along that heading, at that height. That point never arrives, so she
  never stops.
- **Speed.** The throttle lever scales it, as it scales every autopilot mode.
- **What stops it.** The same things that release every mode: a manual key, All Stop, E-STOP or AP OFF.
- **How to engage it.** It is a Helm NAV key (`CRUISE`, id 48), `/helm cruise`, and
  `/voidcraftdev helm <ship> autopilot cruise`.

### D2. A handover carries the autopilot

`HelmLeaseBridge` tells the Helm why a lease ended. A lease **transferred** to another seat at the same console
is `HelmSystem.handOver`, not `revoke`: the run is set aside for one tick. The successor's grant in that same
tick adopts it, with its latched points and state intact. Every other end still revokes, exactly as before.

### D3. The course keeper

`CourseKeeper` (application) keeps a course when its pilot leaves.

- **When it acts.** A Helm console's close path asks it first (`BridgeStationBlockEntity.onMenuClosed`). So
  does the player disconnect hook, for every Helm seat the player held (`keepAll`), before the disconnect closes
  them.
- **What it does.** If her autopilot is flying an order, it opens a server seat at the same console, and the
  pilot's lease is transferred to that seat. By D2, the course flies on.
- **Whose seat it is.** The seat sits under a synthetic actor of its own, one per ship. A pilot who logs out
  does not take the course with them.
- **What it waives.** Only what every server seat waives: proximity.
- **APPROACH and FOLLOW.** These fly relative to the pilot's own navigation target, and that seat has gone.
  The keeper's own seat selects the same ship from its own knowledge, then gives the order again. Until it can,
  she holds where she lost it. After 400 ticks it stops trying.
- **Yielding to the crew.** It yields through `LeaseYield`, composed after ENGAGE ALL's with
  `LeaseYield.first`. A crew member who sits down at the Helm is handed the lease. The course comes with it and
  flies on under them until they change it.
- **Standing down.** It stands down when the autopilot lets go (All Stop, a manual key, a lost target it could
  not re-find), when the ship leaves the active set, or when its lease ends any other way.
- **Where to see it.** `/voidcraftdev inspect helm` reports what it is doing, or why it stopped.

### D4. What it does not do

- **Not saved.** A kept course is not persisted. After a restart the autopilot is off, as before.
- **No new capability.** The keeper flies only the order the pilot gave, through the same pipeline.
- **Nothing kept if nothing was set.** A pilot who leaves with nothing set leaves her holding station, and the
  Helm is free.

## Consequences

- **Cost.** Per kept course per tick: one seat renewal, one lease read and one autopilot read. A course waiting
  to re-find its target also reads its own seat's knowledge of one ship. No scan. At most 256 courses are kept.
- **The documentation changes.** `docs/helm-console.md` no longer says "stay at the console".
- **The server keeps flying her.** A ship flying a kept course keeps flying while nobody is aboard. She is loaded
  only while Valkyrien Skies keeps her chunks loaded. A ship that unloads leaves the active set, and the keeper
  stands down.
