# ADR-0030: Ship shipyard-chunk residency keep-alive

- **Status:** **Accepted** — `VsShipAdapter` renews a forced-chunk ticket every tick for every
  loaded ship's own block-region bound, padded by nine chunks, in the ship's shipyard dimension.
  Fixes `REGION_NOT_RESIDENT` at `WEAPON_PROJECTILE`, the one disclosed gap Issue #25 (PR #94) left
  open: live block destruction by a beam/spinal weapon is now proven against a real Valkyrien Skies
  ship, not merely resolved to `APPLIED` at the station command bus.
- **Decision date:** 2026-08-22
- **Owner:** [Issue #95](https://github.com/CrazyMan28/voidcraft-prime/issues/95), follow-up to
  [Issue #25](https://github.com/CrazyMan28/voidcraft-prime/issues/25)
- **Prerequisites:** [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md) (the
  `REGION_NOT_RESIDENT` fault and the shipyard/world coordinate split),
  [ADR-0007](0007-ship-api-adapters-bridge-and-conformance.md) (`VsShipAdapter` itself),
  [ADR-0028](0028-beam-spinal-weapon-power-heat-and-fire-resolution.md) (`DamagePipeline
  .resolveOccupied`, the caller this fixes)
- **Verification harness:** `VsShipAdapterChunkResidencyTest` (pure footprint arithmetic, every
  build) and `verification/issue-25-weapon-combat/scripts/run-weapon-combat-verification.sh` (live
  dedicated-server proof; see that harness's README, "Three real bugs this harness found" and
  "Result")

## Context

PR #94 closed Issue #25's other two deferred criteria — client presentation and the dedicated-
server verification harness itself — but disclosed one remaining gap rather than silently dropping
it: every live run resolved a legitimate fire's `DamageEngine` trace to
`terminalFault=REGION_NOT_RESIDENT` at the `WEAPON_PROJECTILE` stage, even though the fire itself
reached `APPLIED` through the real station command bus. `ShipBlockPort.sample` — the same call
`DamagePipeline.resolveOccupied` makes — answered a manual `vcweapon sample` for the identical cell
moments earlier, and the frame `DamageEngine.beginTick()` bound was bit-identical to the one
`WeaponSystem.resolveFire` read, ruling out the two most likely causes (a stale binding, a
live-vs-cached frame race) without identifying the real one. Issue #95 filed that diagnosis as its
own follow-up.

The real cause, found by instrumenting the live path rather than reasoning about it further:
Valkyrien Skies does not keep a ship's shipyard chunks resident on its own. A shipyard chunk is an
ordinary Minecraft chunk in a hidden dimension nothing ever stands in — a player only ever sees the
ship rendered at its world transform, via Valkyrien Skies' own rendering — so the player-proximity
chunk loading that keeps a normal chunk around never reaches it. This repository's own smoke tests
had already worked around the identical symptom by hand: `scripts/station-binding-smoke.sh` runs a
manual `forceload add` because "a shipyard chunk with nobody standing in it is not a loaded chunk as
far as `/setblock` is concerned," and `scripts/helm-flight-smoke.sh`/`docs/dev-commands.md` force-load
the shipyard column before measuring physics for the same reason. Nothing in production code did the
equivalent for an ordinary `ShipBlockPort` read.

## Decision D1 — `VsShipAdapter` renews its own forced-chunk ticket every tick, not vanilla's `TicketType.FORCED`

`VsShipAdapter.reconcileLifecycle()` already iterates every `LoadedServerShip` the engine reports
loaded, once per tick, to reconcile lifecycle state and republish physics views. `keepBlockRegionResident`
joins that same loop: for each ship, it resolves the ship's shipyard `ServerLevel`, reads
`ship.getShipAABB()` (the same call `BlockAccess#extentOf` already treats as the ship's authoritative
block bound), and calls `ServerChunkCache#addRegionTicket` with a ticket centred on that bound.

The ticket type is this adapter's own — `TicketType.create("voidcraft_ship_block_residency",
Comparator.comparingLong(ChunkPos::toLong), 100)` — not vanilla's shared, persisted `TicketType.FORCED`
(the type `/forceload` uses). Two reasons:

- **Vanilla `FORCED` persists into the level's saved forced-chunk state** (`ForcedChunksSavedData`)
  and has no reference counting: any caller's `setChunkForced(x, z, false)` clears it for every other
  caller too. A ship that stops appearing in the loaded set — retired, or the server killed mid-tick —
  would leave its chunks force-loaded forever with nothing left to release them, silently growing the
  save file the same way Issue #8's identity mapping would have without a retention window.
- **This adapter's ticket type carries a 100-tick (five second) timeout instead**, the third
  constructor argument `TicketType.create` accepts for exactly this shape: a ticket that decays on its
  own if nothing renews it. `reconcileLifecycle()` renews every loaded ship's ticket every tick it is
  still seen loaded — before this class's own lifecycle-state gating runs, since a still-`DISCOVERED`
  ship's index build needs resident chunks too, not only an `ACTIVE` one's weapon fire — so in practice
  it never lapses while the ship is in play, and lapses within five
  seconds of the ship actually leaving the loaded set — with no unload path (`quarantine`, `sweepStaleRecords`,
  retirement, `SERVER_STOPPING`) needing to remember to release it explicitly. This is deliberately the
  same shape vanilla's own `TicketType.PLAYER` and `TicketType.PORTAL` use: a ticket renewed by
  something's continued presence, not by an explicit lifecycle callback.

`chunkTicketFootprintFor` — the pure arithmetic that turns a ship's `AABBic` into one `ChunkPos`
centre and one radius — is pulled out as its own package-private static method specifically so
`VsShipAdapterChunkResidencyTest` can hold it to the property that matters (every chunk the ship's
own bound touches sits within the returned radius of the returned centre) without needing a live
`ServerLevel` or engine ship to do it.

## Decision D2 — the padding margin is nine chunks, sized from a live-measured miss, not from the ship's own bound

A first attempt at this fix used a padding margin of two chunks — matching vanilla `TicketType
.FORCED`'s own `/forceload` radius, the same loading strength `station-binding-smoke.sh` already
leaned on by hand. A live re-run still resolved `REGION_NOT_RESIDENT`. Added logging (temporary;
see the commit history on this branch, not the shipped code) caught the exact failure: `resident()`
refused chunk `(-1791868, 768127)` on a ship whose own bound (`BlockAccess#extentOf`'s live-measured
7×7×1 fixture, `[-28669955,128,12290044]`–`[-28669948,129,12290051]`) produced a ticket centred at
`(-1791872, 768127)` with radius 3 — a Chebyshev distance of 4, one chunk short — and the refusal
repeated on every tick a `WeaponSystem` arc/line-of-sight check ran, not only at the instant of
firing.

The margin was too small because it was solving the wrong problem: bounding the ticket to the
ship's own *solid blocks* assumes a read only ever touches a cell the ship has built on. It does
not. `DamagePipeline.resolveOccupied` walks up to a mount's configured range — 128 ship-local cells
for a beam, `WeaponTuning.beamDefaults().maxRangeCells()` — past whatever it first strikes,
regardless of remaining energy, straight through shipyard space nothing has necessarily placed a
block in. A margin has to cover that reach, not just the hull.

`BLOCK_RESIDENCY_TICKET_RADIUS_MARGIN` is now nine chunks (144 m) — comfortably past a beam's 128 m
reach, with room left for a mount that is not centred on the ship's own measured bound. `VsShipAdapter`
does not import `WeaponTuning` to compute this exactly: the Ship API is meant to stay weapon-agnostic
(usable by sensors, damage, or any future ship-interacting system), so nine chunks is sized to the
same order of magnitude `ShipLocatorPort.maxIntersectionEdgeMetres()` already commits this port to
answering a query across (256 m), not derived from one caller's tuning constant. `VsShipAdapterChunkResidencyTest
.theProductionMarginCoversTheExactLiveGapTheFirstFixAttemptLeftOpen` pins the live-measured gap down
as a permanent regression case, independent of whichever weapon or feature next needs a reach this
port has to keep resident.

## Consequences and disclosed absences

- `station-binding-smoke.sh`'s and `helm-flight-smoke.sh`'s manual `/forceload` workarounds are very
  likely now redundant — this fix keeps any loaded ship's block region resident unconditionally, not
  only while a weapon is involved — but neither script was touched by this issue. Removing a
  workaround from another issue's already-accepted verification script is that issue's call, not a
  silent side effect of this one.
- The nine-chunk margin is sized to a beam's 128-cell range plus slack, not derived from a formal
  per-weapon-type maximum. A future weapon or interaction with a longer reach than
  `ShipLocatorPort.maxIntersectionEdgeMetres()`'s own 256 m commitment would need this margin
  revisited; nothing enforces that automatically today.
- `run-weapon-combat-verification.sh`'s destruction check reads a follow-up `vcweapon sample` from
  the server log and is not fed into the committed JSONL evidence `checkWeaponCombatEvidence`
  re-judges on every build, unlike the `APPLIED`/`REJECTED`/disconnect claims. Re-proving live block
  destruction after a future change needs another live run of that script, not just `./gradlew build`.

## Amendment (Issue #279, 2026-09-29) — tickets the physics world counts

The block-residency ticket above keeps a ship's shipyard chunks loaded for Voidcraft's own reads. It
is one region ticket at the centre chunk, and that is not what Valkyrien Skies' physics counts. The
live USS Cosco tour found the difference: 1.1 km from where she was built, with a spectator camera
about 330 m away, she froze in place while the server kept publishing and applying her wrench, and
`inspect flight` showed her velocity held at 22.8 m/s and her pose unchanged.

What 2.4.11 does, read from its code rather than run:

- `MixinServerLevel.postTick` adds a chunk to the physics world only while the chunk holds a ticket
  **at its own position** (`DistanceManager.getTickets().containsKey(pos)`) and its ticking future is
  present, and deletes a known chunk that has gone a hundred ticks without both. A region ticket's
  propagated level does not count; only the chunk it is registered at does.
- A ship whose own voxel chunks are not all present is not "fully loaded"
  (`ShipData.areVoxelsFullyLoaded`), and the engine holds such a ship — and every ship jointed to it
  — where it is for `shipLoadFreezeSeconds`, renewed while it stays so. Its velocity is kept and forces
  are still applied; it simply is not integrated. That is the logged symptom exactly.
- The engine tickets a ship's shipyard chunks one by one (`ChunkManagement`, vanilla `FORCED`) only
  while a player is within `shipLoadDistance` of the ship's position, and releases them past
  `shipUnloadDistance` (128 m and 196 m by default). The distance is to the ship's position, her
  centre of mass: on a 523 m hull a player in her nacelles is already past it.
- World terrain follows the same per-position rule, and the physics voxel shapes distinguish unloaded
  chunks from air (`Voxel.definedArea`: "considered air by default, rather than unloaded"; the mod
  sends an explicit empty update for every all-air section it loads). What the native solver does with
  a body over unloaded terrain is not visible from the Java side.

**Decision.** `VsShipAdapter.keepPhysicsResident` adds its own timed ticket,
`voidcraft_ship_physics_residency` (level 32, sixty-tick lifespan), at the chunk's own position:

1. at every shipyard chunk in the ship's active chunk set, always; and
2. at every world chunk under her world bound, stretched three seconds along her horizontal velocity
   and padded by one chunk, up to 4,096 chunks, whether she is moving or at rest (see the second
   amendment below; this first said "while the ship is moving"). A larger footprint is refused with one
   warning, not truncated.

Each chunk is renewed once every twenty ticks, spread over the period by its position, and at once
when it is new to the set, so a thousand-chunk footprint costs about fifty renewals a tick.
`-Dvoidcraft.vs.worldResidency=false` turns the world half off and keeps the shipyard half, so a live
run can tell the two apart. The arithmetic is `ShipPhysicsResidency` and `ShipPhysicsResidencyTest`;
what the tickets do inside the engine is a live question, left to a live run.

**Consequences.** A Voidcraft ship keeps simulating in Valkyrien Skies with no player near her, as she
already did in Voidcraft's own systems; the two no longer disagree about whether she is flying. A
moving hull loads, and if never generated generates, the terrain under and ahead of her, as a player
flying her would. Whether the world half is needed at all — whether the native solver freezes a body
over unloaded terrain — is the one question this amendment could not settle from source, which is why
it can be switched off.

## Second amendment (Issue #279, 2026-09-29) — the world half holds at rest too

Live run 6 of the USS Cosco tour (at 3cb5136, which carries the tickets above) answered the open
question the hard way. She flew normally outside the arena's force-loaded chunks: at the port hold's
midpoint, `inspect flight` showed her body neither static nor asleep and her speed rising from 9.17 to
9.20 m/s across the step. Emergency Stop then braked her to rest at x ≈ 227.6, 0.0071 m/s. From then
on, starboard, both yaws (400 ticks each), both pitches, roll, down and forward each moved her 0.00 m
and 0.00°. At the Yaw Left hold's midpoint the chain was whole: the allocator saturated at T.y =
1.55 × 10¹¹ N·m, and the physics thread consumed and applied that wrench. But her speed stayed at
0.0071 m/s across the step and her pose did not change. That is the load-freeze signature. The camera
was a spectator about 380 m from her centre of mass, with simulation distance 8, so no player ticket
held those chunks at a ticking level.

The world half above held only while she moved. At rest it lapsed, the chunks under her beam lost
their last ticking ticket, and the engine stopped integrating her. A hull that is not integrated never
counts as moving again, so the tickets never came back. The shipyard half was ticketed throughout, so
the terrain half is what the engine needed. That answers, from a live run and not from source, the
question the first amendment left open.

**Decision.** The world half is ticketed whenever the ship is in the engine's loaded set, moving or
not: her world bound padded by one chunk, plus the three-second lookahead along her velocity (nothing,
at rest). It keeps the same 4,096-chunk cap and warning, and the same spread renewal. A ship that leaves
the loaded set — deleted, or unloaded — has her last world footprint's tickets removed that tick. So
does one whose footprint outgrows the cap. The sixty-tick lifespan is the backstop. The motion
threshold is gone. `-Dvoidcraft.vs.worldResidency=false` still turns the world half off, for a live A/B.

**Consequences.** Every loaded Voidcraft ship keeps the terrain under her ticking. The Cosco at rest
holds about 650 chunks (her 266 × 523 m bound, padded), and small hulls hold nine. That is vanilla
chunk ticking the server pays for as long as she is loaded, the same kind of cost as the scenario's
force-loaded arena. The in-process fake adapter has no physics world, so nothing in-process can
reproduce the freeze. `ShipPhysicsResidencyTest` holds only the arithmetic: a hull at rest keeps the
whole padded footprint under her. The engine's side needs the live re-run.

## Third amendment (Issue #513, 2026-11-17) — over the cap, shorten the look-ahead, never drop her

The second amendment kept the cap's old behaviour: a footprint over 4,096 world chunks was refused whole, and every
world ticket the ship held was given back, including the chunks under her own hull. The USS Cosco on a diagonal
reaches the cap. Turned 45 degrees, her 523 m length spans about 476 m on each axis, and three seconds of look-ahead
at 250 m/s adds 530 m to each: about 4,200 chunks. She would lose the terrain she was flying over at the moment she
was fastest.

**Decision.** `ShipPhysicsResidency.fittedFootprint` always keeps the chunks under her bound, padded by one chunk.
It then gives her the longest look-ahead, up to three seconds, that keeps the whole footprint within the cap, found
by bisection to a sixty-fourth of the full look-ahead. A hull whose own padded bound is over the cap is given that
bound and no look-ahead. What she stands in is required, and its size is bounded by her own. Crossing the cap is
logged once per crossing (`Issue #513: ... look-ahead shortened`) and counted on her record, and
`/voidcraftdev residency` prints each ship's ticketed chunks, look-ahead and over-budget count.
`ShipPhysicsResidencyBudgetTest` holds the arithmetic, including the Cosco case. Whether a shortened look-ahead keeps
the engine's terrain ready ahead of a capital hull at that speed is for a live capital run. No backpressure or flight
degradation is applied when the chunks ahead are not ready.
