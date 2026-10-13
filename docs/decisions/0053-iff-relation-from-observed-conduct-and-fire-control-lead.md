# ADR-0053: `IFF_RELATION` from observed conduct and allegiance, and the lead pip from fire control

- **Status:** **Proposed**. It adds no wire field, no precision, no packet and no command. It gives the
  existing `IFF_RELATION` field its first server producer, and gives the Tactical view's lead pip the round
  speed of the mount its fire control already commands. Proved by `IffAssessorTest`, `TruthReductionTest`,
  `DecoyContactMergeTest`, `WeaponSystemFireTest`, `ProjectileSystemTest`, `IffOverlayPipelineTest`,
  `IffBootstrapWiringTest`, `LeadSolutionTest`, `FireControlMountTest` and `TacticalOverlayTest` on every
  `./gradlew build`.
- **Amended by:** [ADR-0123](0123-match-sides-crew-gated-consoles-and-side-claims.md) D2 (Issue #314): when a match
  owns either ship of a pair, the match side is the allegiance, not the scoreboard. Two ships of one side are
  `FRIENDLY` with nobody seated, and a hit between them is not remembered as an attack. Outside a match, D2 is
  unchanged.
- **Decision date:** 2026-09-23
- **Owner:** [Issue #224](https://github.com/CrazyMan28/voidcraft-prime/issues/224), the follow-up to #216
- **Prerequisites:** [ADR-0028](0028-beam-spinal-weapon-power-heat-and-fire-resolution.md),
  [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md),
  [ADR-0040](0040-target-locks-guidance-quality-ewar-and-bounded-spoofing.md),
  [ADR-0041](0041-decoys-in-the-contact-stream-and-per-observer-jamming.md),
  [ADR-0050](0050-tactical-console-information-design-and-readiness-channel.md),
  [ADR-0052](0052-conformal-tactical-overlay-and-iff-bucket-meaning.md)

## Context

Issue #216 shipped the conformal tactical overlay with two stated limits:

- **No relation.** ADR-0052 named the four `IFF_RELATION` buckets, but nothing on the server produced the
  field. `TruthReduction` reduced it from ship truth scalars nobody declares, so every contact on every
  surface read UNKNOWN.
- **No pip.** The overlay solved its lead pip for a selected mount's round speed. Mount selection is #211,
  which is still open, so the Tactical view passed none and never drew a pip.

The repository owner asked for both to be closed. There is no faction system, and inventing one is out of
scope.

## Decision D1: a relation is a fact about a pair, carried on `ObservationGeometry`

Two observers looking at one hull can rightly disagree about it. So the relation cannot be a scalar on the
target's `ShipTruth`, which is one object for every observer. It is the same kind of fact as bearing and
range.

- **How it travels.** `ObservationGeometry` gains `Optional<IffRelation> relation`. A `RelationSource`
  supplies it, and the sweep and the decoy merge ask it once per observation.
- **How it is disclosed.** `TruthReduction` discloses it as `IffRelation.bucket()`, at exactly the tiers
  `DisclosureMatrix` already grants `IFF_RELATION`: coarse at `BETTER` and `DEEP`, absent below. A relation
  computed for a merely detected contact is withheld, as any classified field is.
- **When nothing assessed the pair.** The reduction falls back to whatever the truth declares. In
  production that is nothing, so an unassessed relation stays unknown rather than defaulting to a side.

## Decision D2: the relation is decided from conduct and scoreboard allegiance, per observer ship

`dev.voidcraft.domain.iff.IffAssessor` is the producer. It answers per observer *ship*, not per seat, so two
officers on one bridge never disagree about who is shooting at them. The rules, in precedence order:

| Relation | When | Why the observer's ship may know it |
|---|---|---|
| `FRIENDLY` | A player crewing the target is on the same scoreboard team as a player crewing the observer's ship | A scoreboard team is the one allegiance Minecraft already has. Like a transponder code it outranks conduct, so a stray friendly round does not flip a wingman |
| `HOSTILE` | The target's crew hit the observer's ship within the attack memory, or holds a lock on it that can guide (`LOCKED` or `DEGRADED`) | The crew was on the receiving end, or is being painted by fire control |
| `SUSPECT` | The target's crew has the observer's ship designated, and can still see it, or is `ACQUIRING` a lock on it | Aimed at the observer's hull without yet being able to guide anything onto it |
| `NEUTRAL` | None of the above | |

Where each fact comes from:

- **An attack.** A hull is attacked when `DamageEngine.submit` *accepts* a request whose provenance names
  the target as the source.
  - **The hook.** This is a new `DamageSubmitObserver`, notified after the enqueue. It is not
    `DamageCommitObserver`, because a round a shield absorbed never commits a plan, yet the crew it hit
    knows perfectly well it was fired on.
  - **An observer that throws** is counted, and the request stays queued.
  - **Not reported:** a request with no provenance, a hull hitting itself, and a refused request. That last
    covers client origin, a superseded frame and invalid geometry.
  - **Two further refusals are not attacks here either**, and both are existing damage behaviour this
    issue does not change:
    - `STALE_SEQUENCE`: a genuine replay of an already-accepted request. When this was written the
      per-victim watermark also refused a second attacker's lower sequence
      ([#225](https://github.com/CrazyMan28/voidcraft-prime/issues/225)); since ADR-0055 D5 the
      pipeline mints every request's sequence against the struck ship, so it no longer does.
    - `RATE_LIMITED`.
  - **Which weapons produce an attack.** Launched rounds, and — since
    [#226](https://github.com/CrazyMan28/voidcraft-prime/issues/226) — beam and spinal shots, which
    now strike the first solid cell on their path on any ship (ADR-0028 D3, amended) and submit
    against the struck hull with the shooter's provenance.
- **Locks.** A lock that can guide is hostile. One still acquiring is suspect, like a designation, because
  `LockSystem` opens an acquisition as soon as a designated contact is plotted. So "designated" and
  "acquiring" are one state to the target, and hostile is reserved for fire control that could land a
  weapon. A `BROKEN` lock is retained only for a cheaper reacquisition and paints nothing, so it does not
  count. Nor do `RELEASED` or `UNLOCKED`, which hold no record.
- **Designations.** Only a designation the designating crew can still see counts, meaning its contact is
  plotted. One resolved against a lost track aims at nothing.
- **Allegiance.** A ship's allegiance is the set of teams of the seated observers on it. So an uncrewed
  ship has none and is judged on conduct alone. `ActorTeams` is the port; the composition root's
  `ScoreboardActorTeams` walks the online players, because only an online player can hold a seat.
  Because friendly outranks conduct, one player of team X seated on any ship makes it friendly to every
  X-crewed ship while it fires on them. Teams are operator-controlled, which is why this is acceptable.

**This is a deliberate new disclosure.** A lock and a designation are another crew's fire-control state,
and nothing in the sensor model emits them: `ShipEmissionSource` has no lock term. Telling the targeted
ship about them is a game rule, a fire-control warning receiver, and it is the one thing this record
adds to what a crew is told. It is bounded:

- It reaches only the targeted ship.
- It is one of four coarse buckets.
- It arrives only once that ship has classified the contact.

It never names the designating seat or what it designated.

## Decision D3: bounded state, refreshed once a tick before the sweep

- **Refresh.** `IffAssessor.refresh` runs in P7, immediately before the sensor sweep. It rebuilds the lock,
  designation and allegiance views from `LockRegistry`, `TargetDesignationRegistry` and the ledger's seated
  observers, so nothing accumulates in them.
- **Cost.** A tick costs O(online players + observers + locks + expired attacks). The players term is the
  scoreboard walk. Expiry stops at the first attack still remembered, since attacks are held in attack
  order. A pair assessment is a handful of hash lookups.
- **Attack memory.** This is the one state kept between ticks. It is capped by
  `IffTuning.maxRememberedAttacks`: 4096 attacker-and-victim pairs, and the stalest is forgotten first,
  since a renewed attack moves to the young end. It expires after `IffTuning.attackMemoryTicks`: 1200 ticks,
  one minute.
- **Lag.** Each fact reaches the contact with a small, bounded delay:
  - **Designation:** heard the same tick. It is made by a station command in P3, before the refresh.
  - **Lock:** heard on the next tick's refresh, because `locks().tick` runs after it.
  - **Hit:** reaches the next tick's sweep.
  - **Seats:** the observer set is the one the previous tick's sync left.
  - **Overall:** a real contact then carries the new relation from its next applied observation, at the
    array's revisit interval.
- **The skipped-look refresh.** `SensorSweep` skips a return shallower than the reading it already holds,
  which keeps a deep reading. On that path it refreshes the relation in place: the one field the look can
  still vouch for. It does so only where the held record already carries the field, so a tier that
  withholds the relation still withholds it. Without this, a contact held at `DEEP` and seen only by a
  shallower array kept its old relation until its tier decayed, up to five seconds.
- **The cadence tell.** A decoy is merged every tick, so its relation changes on the tick after the
  launcher's lock does. The launcher's real contact changes at its array's revisit, 10 to 30 ticks later.
  This is the same cadence difference that already sets decoys apart by age, filed as #220, and it is
  fixed with that rather than here.

## Decision D4: a decoy reads as its launcher does

`DecoyContactMerge` asks the relation of the projection's `emittingShip`, not of the phantom key.

- **Why the launcher.** A decoy imitates its launcher's return. Any other answer would be a field a real
  contact at that tier never carries, and so a tell: no relation, a fixed one, or one computed for a key
  nobody has ever locked or fired from.
- **The effect on a crew.** A crew that has been fired on sees the decoy as hostile too, which is what it
  exists to achieve.
- **What the test covers.** `DecoyContactMergeTest` asks with a relation source that answers differently
  for the launcher and for anything else, so a merge that asked about the phantom would fail.

## Decision D5: the lead pip leads for the fire-control mount, which is hitscan

- **Which mount.** `TacticalReadinessProjection` already names slot 1 as "the mount the console's fire
  control commands". `FireControlMount.roundSpeed` reads it from the seat's own readiness report.
- **Its round speed.** Both energy-weapon kinds resolve as a raycast in the tick they fire (ADR-0028), so
  the speed is `LeadSolution.HITSCAN` (+∞) and the intercept time is zero. No report, or nothing in slot 1,
  gives NaN, and so no pip. A muzzle speed is never guessed.
- **An inoperative mount** fires nothing, so it has no round speed. A charging or cooling mount is still
  the mount being aimed, and keeps its pip.
- **Where the pip goes.** It is the disclosed position carried forward by the disclosed velocity, then led
  by the intercept.
  - **How far forward.** Over the contact's age when the report was built, plus the client ticks the
    report has since been held (`ScienceClientState.ticksSinceReport`). The held part is capped at
    `TacticalOverlay.MAXIMUM_REPORT_HOLD_TICKS` (40), because the server holds back a report that changed
    only by age for up to 20 ticks, and a stalled stream should not lead the crew into the dark.
  - **Hitscan.** For a hitscan weapon the carried-forward position is the whole lead. It needs no
    relative velocity, so a view whose own velocity is unknown still gets the pip.
  - **Finite rounds** are solved from the carried-forward position too.
- **No pip on a failing track.** A degraded or stale track gets no pip. The server has said its estimate is
  going bad, and carrying it forward seconds at its last velocity would put a confident diamond far from a
  dashed bracket.
- **The bracket stays put.** It remains on the disclosed position, as do the range and closing-rate tag.
  Only the pip moves on.
- **When #211 lands.** Mount selection will replace slot 1 with the selected mount, through the same
  function. A future kinetic mount supplies its own finite speed there.

## Consequences

- **What a crew sees.** A classified contact is drawn hostile, suspect, neutral or friendly on the overlay.
  The plot's `IFF n/4` legend now shows a real bucket.
- **Nothing new on the wire.** There is no new packet, field or precision, and the per-observer bandwidth
  delta under ADR-0003 is zero. A modified client learns nothing new: IFF was already a disclosed field.
- **Beliefs can differ.** They are observer-relative. The shooter's victim is neutral to the shooter until
  it does something.
- **Attack memory is not persisted.** After a restart, a restored contact keeps its saved bucket until its
  next applied observation re-derives it.
- **Not done:**
  - IFF spoofing.
  - Sharing a relation between allied crews (`ObserverContext.alliance` stays 0).
  - A faction system beyond scoreboard teams.
  - Mount selection (#211).
