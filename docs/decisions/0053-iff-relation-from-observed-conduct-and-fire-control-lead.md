# ADR-0053: `IFF_RELATION` from observed conduct and allegiance, and the lead pip from fire control

- **Status:** **Proposed**. It adds no wire field, no precision, no packet and no command. It gives the
  existing `IFF_RELATION` field its first server producer, and gives the Tactical view's lead pip the round
  speed of the mount its fire control already commands. Proved by `IffAssessorTest`, `TruthReductionTest`,
  `DecoyContactMergeTest`, `WeaponSystemFireTest`, `IffOverlayPipelineTest`, `LeadSolutionTest`,
  `FireControlMountTest` and `TacticalOverlayTest` on every `./gradlew build`.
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
| `HOSTILE` | The target's crew fired on the observer's ship within the attack memory, or holds a lock on it that is `ACQUIRING`, `LOCKED` or `DEGRADED` | The crew was on the receiving end. A painting lock is what a radar-warning receiver hears |
| `SUSPECT` | The target's crew has the observer's ship designated | Its sensors and weapons are aimed at the observer's hull without painting it yet |
| `NEUTRAL` | None of the above | |

Where each fact comes from:

- **An attack.** A hull is attacked when `DamageEngine.submit` *accepts* a request whose provenance names
  the target as the source. This is a new `DamageSubmitObserver` hook, notified after the enqueue. It is
  not `DamageCommitObserver`, because a round a shield absorbed never commits a plan, yet the crew it hit
  knows perfectly well it was fired on. A refused request (client origin, superseded frame, invalid
  geometry) attacked nobody and is not reported. A request with no provenance, or a hull hitting itself,
  is not remembered.
- **Locks.** A `BROKEN` lock is retained only for a cheaper reacquisition and paints nothing, so it does not
  count. Nor do `RELEASED` or `UNLOCKED`, which hold no record.
- **Allegiance.** A ship's allegiance is the set of teams of the seated observers on it. So an uncrewed
  ship has none and is judged on conduct alone. `ActorTeams` is the port; the composition root's
  `ScoreboardActorTeams` walks the online players, because only an online player can hold a seat.

## Decision D3: bounded state, refreshed once a tick before the sweep

- **Refresh.** `IffAssessor.refresh` runs in P7, immediately before the sensor sweep. It rebuilds the lock,
  designation and allegiance views from `LockRegistry`, `TargetDesignationRegistry` and the ledger's seated
  observers, so nothing accumulates in them. That is O(observers + locks) a tick, and a pair assessment is a
  handful of hash lookups.
- **Attack memory.** This is the one state kept between ticks. It is capped by
  `IffTuning.maxRememberedAttacks`: 4096 attacker-and-victim pairs, and the stalest is forgotten first,
  since a renewed attack moves to the young end. It expires after `IffTuning.attackMemoryTicks`: 1200 ticks,
  one minute.
- **One tick of lag.** A lock or designation made this tick is heard on the next tick's refresh, and a hit
  on the next tick's sweep. That is well inside a sweep's revisit interval.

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
- **Where the pip goes.** It is the disclosed position carried forward by the disclosed velocity over the
  contact's own age (`LeadSolution.extrapolated`), then led by the intercept. For a hitscan weapon that is
  the whole lead, and it needs no relative velocity, so a view whose own velocity is unknown still gets
  the pip. A finite round is solved from the carried-forward position too.
- **The bracket stays put.** It remains on the disclosed position. Only the pip moves on.
- **When #211 lands.** Mount selection will replace slot 1 with the selected mount, through the same
  function. A future kinetic mount supplies its own finite speed there.

## Consequences

- **What a crew sees.** A classified contact is drawn hostile, suspect, neutral or friendly on the overlay.
  The plot's `IFF n/4` legend now shows a real bucket.
- **Nothing new on the wire.** There is no new packet, field or precision, and the per-observer bandwidth
  delta under ADR-0003 is zero. A modified client learns nothing new: IFF was already a disclosed field.
- **Beliefs can differ.** They are observer-relative. The shooter's victim is neutral to the shooter until
  it does something.
- **Not done:**
  - IFF spoofing.
  - Sharing a relation between allied crews (`ObserverContext.alliance` stays 0).
  - A faction system beyond scoreboard teams.
  - Mount selection (#211).
