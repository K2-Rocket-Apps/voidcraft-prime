# ADR-0165: Nullstar ship impacts — banded splash, ship-local detonation, shield-entering corridor, ship occupancy

- Status: Accepted.
- Date: 2026-11-17.
- Owning work: the owner's playtest report "a Nullstar devastates terrain but barely damages a ship"; implementing PR
  targets `develop`.
- Amends: the Nullstar warhead design ([`docs/superpowers/specs/2026-11-04-nullstar-warhead-design.md`](../superpowers/specs/2026-11-04-nullstar-warhead-design.md))
  §9.2, §10.1 and §10.2 step 6. ADR-0151 (the Nullstar's own record, reserved by its plan) is still unwritten; this
  record does not take its number.
- Precedents: ADR-0020 / ADR-0027 (one damage engine, bounded plans), ADR-0003 (mutation budgets), ADR-0064
  (shield boundary), ADR-0148 (hull fields), ADR-0006 D6 (a chunk claim is not occupancy).

## Context

A capital Nullstar (250,000 EU) fired into an unshielded 48 x 21 x 80 hull destroyed 460 cells. Its ledger booked
11,140 EU to the hull and 238,859 EU (95.5%) to `DISSIPATED_VACUUM`. The same round on dirt clears tens of
thousands of cells. Reproduced in process with the real damage engine
(`NullstarShipImpactIntegrationTest`), the causes were:

1. **Every splash pulse struck the same core.** A BLAST plan samples the `maxScanCellsPerHit` (1,024) cells of its
   ball nearest the centre: a radius of about 6, whatever the radius 8/12/16 schedule asked for. A radius-16 ball
   holds 17,077 cells. After a few pulses that core was hollow, two pulses in a row spent under 5%, the stall rule
   ended the splash, and the pool went to the terrain wave.
2. **The terrain wave could not see ships.** `FabricWorldBlockImpact` was built without a ship-occupancy lookup.
   A ship's blocks live in its shipyard, so the world cells it covers read as air. The hand-off wave crossed the
   struck hull as vacuum and dissipated the pool, and ground fire beside a ship never splashed it (design §10.2
   step 6 was dead code in production).
3. **The splash was centred one cell inside the contact.** On a hull that put half the ball outside the ship. On a
   shielded ship the contact is on the bubble, metres off the hull, so the centre was in empty space.
4. **The corridor bypassed shields.** The projectile's strike point is 0.5 m inside the bubble, and each corridor
   pulse started 0.5 m behind it: on the surface. On a curved bubble the lateral lines started outside it. The engine's
   boundary test (origin to impact) then found no crossing. 13 of the 25 capital corridor lines reached the hull
   past a face holding 300,000 charge.
5. **Geometry was fixed in the world.** The corridor (25 ticks) and the splash were placed from the world-space
   contact every tick. A moving or turning hull drifted out from under them.

The per-plan unit ceiling (tier S: 96) and the per-ship commit budget were not the fault. A pulse that reaches the
ceiling returns its leftover to the pool. Raising either limit would trade bounded ticks for a bigger hole per tick,
which is what ADR-0003 exists to prevent.

## Decision

### D1. A blast may name one band of its ball (`BlastShell`)

`DamageRequest` and `DamageHit` gain `Optional<BlastShell> blastShell`: squared distances `innerDistSq..outerDistSq`
inside the radius. The pipeline then samples only that band, nearest first, under the same scan cap. A band
never holds more than the scan cap, so the plan is complete or truncated for the same reasons as any other plan.
`ExplosionVolume.shells(radius, maxCells)` cuts a ball into such bands deterministically on whole squared distances.
Empty is the whole ball: every existing producer is unchanged. Queued requests persist the band (`DamageCodec`
version 6; version 5 files read as whole-ball requests).

Rejected: raising `maxScanCellsPerHit` or `maxSinglePlan` (unbounded per-tick work, and every weapon changes),
skipping air cells before they count against the scan (the scan cap bounds sampling cost, air included), and
moving the blast centre around the ship (pays for cells behind armour it never broke).

### D2. The ship splash walks its ball band by band

The struck ship's splash, and each ship the wave reaches, is a ball of the grade's last splash radius (capped by the
engine's `maxBlastRadiusCells`) worked through one pulse a tick. A band is left only when a pulse walked all of it
with energy to spare (`!truncated && leftoverExit > 0`) or found nothing to spend on. A pulse that ran dry,
that the shield or field took, or that stopped at the unit ceiling is followed by another over the same band.
Energy is spent nearest first, as in any blast. The stall heuristic (`SPLASH_STALL_PERMILLE`) is removed. The splash
ends when every band is walked, the pool is empty, the ship is gone, a pulse is refused, or the grade's pulse cap
is reached. `maxSplashPulses` is now 60/100/160: a ship splash lasts no longer than the terrain wave of its grade
(`maxWaveTicks`). Each pulse is still one bounded plan, so the per-ship damage cost per tick is unchanged (measured:
at most 96 mutation units a tick on a 96 x 32 x 160 capital hull). At most one pulse per ship is in flight. A
pulse the engine defers is waited for, up to `SPLASH_PENDING_TICKS` (20).

### D3. The splash centres on the middle of the corridor's hole

Design §10.1 said "the centre pulse's exit point or deepest cell". That puts half the ball outside any hull the
corridor crossed. The splash now centres on the middle of the span the corridor actually struck: from the first to
the deepest committed cell along the axis, over all punch pulses. On a thick hull that is deep inside her. On a thin
one it is her middle. With no committed cell (the shield took the corridor) it falls back to one cell inside the
contact. The system waits up to `PUNCH_SETTLE_TICKS` (4) for the corridor's last outcomes before choosing.

### D4. Every pulse comes from outside the field and starts inside it

The detonation reads the struck ship's `ShieldFieldLookup`. For each corridor line it finds where the line enters
her bubble. The walk starts no earlier than 0.5 m inside the bubble, and the request's origin is at least 1 m
outside it. Splash pulses go from the same outside origin to the first cell the corridor struck. The shield and hull
field are tested on that path, never from a point inside her field. There is no Nullstar shield bypass (design §8).

### D5. The detonation lives in the struck ship's own space

At contact the detonation converts the contact and axis through the engine's bound frame
(`DamageEngine.boundFrame`, `NullstarDamagePort.boundFrame`). Every later pulse is projected back through that tick's
frame. A port that cannot supply a frame keeps the old world-fixed behaviour.

A banded blast belongs to its target. `DamageEngine` keeps its centre in her own space (`QueuedDamage
.localBlastCentre`, persisted in codec version 6), and re-projects its origin and heading too, so a pulse the engine
defers to a later tick strikes the same cells of hers. A whole-ball blast (TNT, flak) keeps its world-fixed centre
and origin, as before. A struck ship with no bound frame at contact has her geometry held in world space until she
has one, and it is then re-expressed in her space before the first pulse.

### D6. The terrain wave sees ships through the Ship API

`NullstarShipOccupancy` (application) answers `FabricWorldBlockImpact.ShipOccupancy`. Once a tick per dimension it
takes the active ships' frames and block extents as world boxes. For a probed cell inside a box it converts the cell
into that ship's space and samples her block (`ShipBlockPort.sample`). A claim is never taken for occupancy, and no
Valkyrien Skies type is named. The wave scheduler keeps a wave open while a ship it reached is still being
splashed from its pool. The hand-off wave that starts inside the struck ship after her splash names her as its
conduit (`NullstarWaveRequest.conduit`). Her cells carry it on through her structure at no cost and are not splashed
again. Otherwise her own cells, now visible, would wall it in at its first cell and book the remainder to vacuum.

## Consequences

Measured in process (`NullstarShipImpactIntegrationTest`, `NullstarStrakeIntegrationTest`):

| Case | Before | After |
|---|---|---|
| Capital round, unshielded 48 x 21 x 80 hull | 460 cells; 11,140 EU on the hull; 238,859 EU vacuum | 3,986 cells; ~76,850 EU on the hull; the whole radius-16 ball (18 bands) gutted; the rest vacuum, with nothing left in reach |
| Capital round, faces holding 300,000 | 256 cells destroyed past a holding face | 0 cells; 250,000 EU to `SHIELD` |
| Capital round, real USS Strake (10,791 blocks), shields down | 822 cells; 100,944 EU on her; 149,056 EU dissipated | 1,898 cells; all 250,000 EU spent on her (armour, integrity, breach fields) |
| Ground fire beside a hull | hull untouched | hull splashed through the engine |

- The reach of a ship splash is the engine's `maxBlastRadiusCells` (16, the configuration ceiling). Energy left when
  the ball is gutted has nothing within reach and is booked to vacuum. A larger reach needs a decision about the
  radius ceiling, not a Nullstar change.
- Each splash pulse enumerates its ball's candidate cells (35,937 at radius 16) to pick its band, as a whole-ball
  blast already did.
- The light round's corridor offsets are one cell; the capital's diagonal offsets are 2.83 m. A bubble far smaller
  than that is still met at its entry by D4, because every line is placed on the bubble it actually crosses.
- A face that was collapsed when the round got through and recharges during the 60–160 tick splash absorbs later
  splash pulses, because each pulse is tested from outside the field. This is conservative: shields are never
  bypassed, though a recharging face can soak energy that physically detonated inside her bubble.
- A band advances when a pulse walks it with energy to spare. At a scan cap of a few hundred cells or fewer, one
  squared distance can hold more cells than the cap. That band then reads as truncated on every pulse and advances
  only when a pulse finds nothing to spend. It is bounded by the pool and the pulse cap, and cannot happen at the
  default 1,024.
- Reviewed by a separate same-family agent context. It found the deferred-pulse drift, the walled-in hand-off wave and
  the unbound-at-contact frame mix above; all three are fixed, and the first is covered by
  `NullstarShipImpactIntegrationTest.aDeferredBandedPulseFollowsTheShip`, which fails without the fix.
