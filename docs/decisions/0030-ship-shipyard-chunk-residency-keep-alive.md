# ADR-0030: Ship shipyard-chunk residency keep-alive

- **Status:** **Accepted** — `VsShipAdapter` renews a forced-chunk ticket every tick for every
  loaded ship's own block-region bound, padded by two chunks, in the ship's shipyard dimension. Since the
  [fourth amendment](#fourth-amendment-issue-473-2026-12-22--a-region-is-taken-on-and-let-go-in-steps) a gone ship's
  chunks are let go of in steps instead of lapsing together. Since the
  [fifth](#fifth-amendment-2026-12-29--two-chunks-round-her-in-squares-as-wide-as-she-is) the padding is two chunks, not
  nine, and a long hull is held by a row of squares as wide as her narrow side.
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

## Fourth amendment (Issue #473, 2026-12-22) — a region is taken on and let go in steps

D1's ticket was all or nothing. A ship's whole region, margin and all, was ticketed in the tick she was first seen, and
when she was gone her ticket lapsed whole 100 ticks later. Each could stall the server for more than a second.
`scripts/match-loop-smoke.sh`, which gives every staging tick 1,000 ms, failed in 16 of 26 CI runs.

What the engine does with a ticket, read from its code and then seen in a flight recording of the server thread:

- A region ticket of radius `r` holds whole chunks out to `r` and partly made ones out to `r + 12`. One Endeavour's
  region is 2,025 chunks as a bare plate and 2,209 once she is built. The dimension's distance manager makes a holder
  for every new one, and asks for its generation, in the tick the ticket appears.
- Chunks nobody holds are saved and dropped in whatever time a tick has left, until more than 2,000 are waiting. The
  excess is then saved in that tick, however long it takes. Two Endeavours deleted together leave 4,418, so 2,418 were
  saved in one tick.

In the recording, the tick after a plate's assembly spent nearly all its samples in the first of these, and the tick 100
ticks after a reset spent nearly all of its in the second. The numbers are in the table at the end.

**Decision.** `ShipBlockResidency` decides which regions are held and how wide. The adapter tells it where every loaded
ship is and gives it the engine's tickets to work with. The budgets below are for the whole server, and averages: a ring of
chunks is taken whole, and the ticks after it pay for it.

1. **At once:** a ship's own chunks and two more on every side, on the tick she is seen or grows. The engine ticks
   entities only from two chunks inside a region's edge, and a crew seat is an entity in the shipyard. A ship whose middle
   moves, because she lost or gained her outermost chunks, also keeps at once whatever is held round the new one already.
2. **In steps:** the rest of D2's nine-chunk margin, a ring at a time, narrowest ship first, 160 chunks a tick. One
   Endeavour has it all in seven ticks. In a tick that starts late, and in the two after one that put blocks into any ship
   or took some out, it is 8, put by until it pays for a whole ring. Those ticks are long already.
3. **Kept for a grace:** a gone ship's region stays whole for 100 ticks, which is how long her ticket used to outlive her,
   so a ship that is back within five seconds has lost nothing.
4. **Let go of in steps:** then a ring at a time, 40 chunks a tick, however many ships went together. Two Endeavours take
   about 110 ticks. In a tick that starts late it is one in 200 of what gone ships still hold, no less than 4 and no more
   than 40, so that a server that is always late still lets them go, and faster the more there is. Even then one tick takes
   one ring at most, 184 chunks for an Endeavour's widest, and the ticks before it have put by for all of it.
5. **Saved steadily:** this one is for every chunk of every dimension, not only for shipyards. `ChunkMapUnloadPaceMixin`
   has the engine ask `ChunkUnloadPace` how many chunks that nobody holds it takes up to be saved, and how many it saves
   whatever the time.
   - It takes up only as many as there is room for below its 2,000. The others stay loaded where they are. Against that
     room count the saves that are ready when the tick starts, and what the tick takes up. A chunk that was taken up while
     it was still being made has no save yet. After that tick it counts for nothing, so it never keeps a finished one waiting.
   - Every tick, late or not, saves at least one in 200 of all that wait.
   - They are taken up first come, first served. The engine keeps them in a set without an order, and the mixin puts a
     linked one in its place.
   - Only a level's tick has a pace. A flush, as at a stop or by `/save-all flush`, takes up and saves all that waits, as
     the engine does. It first runs the saves that are ready. A flush waits for chunks that are still being made, and a
     chunk that is wanted back meanwhile has then been saved already.
   - An autosave, and a `/save-all` without `flush`, saves everything else that is loaded in one tick, and leaves the chunks
     that wait to be taken up to the steps above. The engine alone leaves out those it has taken up. During `/save-off`
     nothing is taken up, so a `/save-all` then saves them too.
   - If another mod has replaced `ChunkMap.processUnloads`, that mod has its way: the pace is off, and one line of
     `voidcraft/chunk-unload` in the log names the mixin that did it. The mixin is in a config of its own,
     `voidcraft.unload-pace.mixins.json`, which is not required, so that the game also starts if Mixin refuses to apply it.
     Mixin's own warning is then the line in the log.

What point 5 does not promise:

- **The queue can still pass 2,000,** and the next tick then saves the excess at once, as the engine alone would. It takes
  many chunks that were taken up while they were still being made and are then finished together, or finished during
  `/save-off`, when the engine runs none of this. In one check of play with `/save-off` it reached 3,409, and the first tick
  after `/save-on` took 216 ms.
- **What waits has no limit.** On a server that is always late it settles near 200 times what is let go of in a tick, all of
  it still loaded: 7,013 chunks with four players on normal terrain and 12,205 with ten on a flat world, against 2,641 and
  4,609 with the engine alone. It drained once the players stood still.
- **A flush on a late server takes longer than with the engine alone.** It has to save in one tick all that the pace put
  off: in the runs at the end 10,447 to 11,871 chunks where the engine alone had 4,176 left. In five pairs of runs that was
  1.5 to 2.4 times the processor time. The engine alone had saved the others in earlier ticks. This is the tick of a
  `/save-all flush`, or the stop.
- **A flush can still miss a chunk that is being made.** If it is taken up before it is finished, and wanted back while the
  flush runs, there is nothing to save yet. The engine alone misses such a chunk too, and far more often others that were
  ready. The next flush has it. At a stop no player is left to want a chunk back, and no stop missed anything in any run.
- **A crash can cost more.** What waits is saved in its turn, some 200 late ticks after it was let go of, and up to about
  1,000 when many thousands wait. An autosave no longer cuts that short. After a crash those chunks are as they were last
  saved.

The 100-tick lifespan of the ticket type stays, now only as the backstop D1 wanted: if the reconciliation stops running,
nothing is renewed and everything lapses.

The first version had only steps 1 to 4, with no smaller share for growing in long ticks. On a slow machine that was not
enough. The margin grew in the very ticks that placed and discovered a hull, and the engine saves chunks only until a tick
is due to end, so in late ticks it saved next to none. Its queue stood at 2,000 through most of the next match, each ring let
go of was saved in the tick it went (11 LIVE ticks of 165 to 569 ms), and a reset on top of that took 1,573 ms.

**What a reader sees.** While a new ship's margin is still growing, a read out in it answers `REGION_NOT_RESIDENT`, as a
read beyond the margin always has. Every reader of `ShipBlockPort` was looked at for this:

- Reads inside a ship's own extent, which are nearly all of them, are never affected. Discovery, compartments, hull
  scans, copies, damage commits and the scenario and vessel builds are all of this kind, and the builds also retry.
- Walks that leave the hull, which are what D2 sized the margin for, take an unread cell outside the ship's own extent as
  open space ([ADR-0057](0057-first-playable-combat-scenario-and-its-live-rig.md) D4): weapon rays, occupancy, projectile
  sweeps, flak and tractor lines. `CrossHullBeamIntegrationTest` holds that with nothing but the hull resident.
- Reads a block or two outside the hull (repairs, breach fields, landing sites, crew standing on her) are inside the two
  chunks held at once.

A deleted match's shipyard files are purged once none of her chunks is loaded, so that comes some seconds later, and later
still on a slow machine.

**What this does not change.**

- A standing ship holds as many chunks as before. This is about when they come and go, not how many there are.
- Ships first seen in the same tick each still take about 1,089 chunks in it (a hull 33 chunks long about 3,700), which
  is half of what they took before. Several together, or a capital hull loaded whole, can still make a long tick. A match
  builds its ships one after another.
- A ship's world footprint (second amendment) is still given back in the tick she goes. With the match arena's own chunks
  that came to 1,350 at each reset with one ship a side, and 1,837 with two. They now wait for room like all others.
- The steps and the grace count simulation ticks, so `/voidcraftdev timescale` stretches them.
- The plate assembly itself is one engine call ([ADR-0122](0122-production-match-runtime.md)).

`ShipBlockResidencyTest` runs the plan against a model of the engine's tickets: the first tick, the steps, ships that come
or go together, a ship back within the grace or half way through the release, one deleted while her region still grows, a
hull that grows or shrinks, 24 ships whose middles move together, a move to another world, a neighbour, and a server that is
always late, also with eight gone ships. `ChunkUnloadPaceTest` runs a whole match of late ticks and a reset against a model
of the engine's queue, and 2,000 chunks still being made with finished ones behind them. `ChunkMapUnloadPaceContractTest`
fails if the engine's method is no longer the one this was written for. It also starts Fabric's loader in the test
(`InTheGame`) and runs the engine's own `ChunkMap` with every mixin in it: chunks still being made, the order, a late tick, a
flush, chunks wanted back during a flush, an autosave, a `/save-all` during `/save-off`, and two mods that replace
`processUnloads`.

**Measured** with `scripts/match-loop-smoke.sh`, one Endeavour a side and two matches a run, on a shared four-core machine.
Each row is one run. Wall time shows how busy the machine was, so the processor time of the server thread in the same tick
is given with it.

The first version, with a Java Flight Recording of the server and one line logged for every tick:

| Run | Machine load at the start | The tick after a plate's assembly, worst: wall / processor | Worst staging tick, match 1 / match 2 | Worst tick after the second reset: wall / processor | Most chunks waiting to be saved |
|---|---|---|---|---|---|
| Before, 1 | 12.7 | 1,765 / 314 ms | 1,765 / 1,975 ms | 1,098 / 934 ms | 2,000 |
| Before, 2 | 8.7 | 627 / 257 ms | 627 / 572 ms | 1,117 / 1,000 ms | 2,000 |
| Before, 3 | 4.3 | 407 / 280 ms | 512 / 492 ms | 1,202 / 1,024 ms | 2,000 |
| First version, 1 | 3.6 | 119 / 110 ms | 476 / 288 ms | 77 / 42 ms | 1,331 |
| First version, 2 | 2.8 | 158 / 151 ms | 456 / 262 ms | 76 / 48 ms | 1,339 |
| Before, on two processors | 3.0 | 1,615 / 423 ms | 1,133 / 1,777 ms | 2,111 / 1,200 ms | 2,000 |
| First version, on two processors | 8.6 | 290 / 80 ms | 774 / 451 ms | 111 / 27 ms | 1,349 |

On two processors that nothing else kept busy the first version passed the smoke where the old code failed it. With other
work on the same two it failed in four runs of four, for the reasons under the decision above. As decided here it passed
three of three at that speed, with 1,989 to 1,998 saves waiting at most, so none was forced by the limit, and it passed
unslowed. Those runs, before and after, are in [ADR-0122](0122-production-match-runtime.md)'s "Measured cost", with what else
a match's staging now spreads and what a slow machine still shows.

**What a check of points 4 and 5 found (2026-12-23).** The first form of point 5 counted every chunk that was taken up and
not saved against the room, and those still being made are such chunks too. It took from the engine's own set, flushes had
the pace as well, and the mixin was required. In point 4 a late tick let go of 4 chunks, however many were held. The loads
below are far harder than play: ten made-up players at some 50 m/s over a flat world on a server that is made late, and 138
small ships built and deleted in 1,500 ticks. Each number is from one run on the shared four-core machine, before and after
at different times. The check's own server harness is not in the repository.

| Run | Before | As decided here |
|---|---|---|
| Ten fast players for 2,700 late ticks, then a server on time | Unloading stopped: 2,000 chunks still being made took all the room. 1,200 ticks after the last late one about 139,000 waited, and none went | Up to 10,515 were still being made and unloading went on. Nothing waited any more 290 ticks after the last late one |
| The same, processor time of the server thread a tick, mean | 23.1 ms | 16.2 ms |
| 138 ships in 1,500 ticks, shipyard chunks held at tick 1,600 / 2,500 / 3,360 | 112,879 / 107,453 / 102,121 | 74,536 / 30,454 / 0 |
| 3,969 marked chunks let go of on a late server, some taken back, a stop | All right on disk, worst late tick 460 ms | All right on disk, worst late tick 353 ms |
| The same beside a mod with its own `processUnloads` | Did not start, by a test | Started, one line in the log, all right on disk, and the engine's own numbers: 4,000 waiting at most |

With the engine alone the worst late tick of the fourth row was 1,570 ms.

**What a second check found (2026-12-23).** An autosave also saved the chunks that waited to be taken up, thousands in one
tick, where the engine alone has next to none of those. And a flush missed chunks that were taken up and wanted back while
it ran. The engine alone does that too, but the pace keeps more chunks taken up. The first four rows ran in the same half
hour, two servers at a time, one run each: a server made late, a flat world, six fast players, ships built and deleted all
the while, and a `/save-off` of 250 ticks shortly before the autosave. Each time is wall / processor. The last row is from
other runs of the same kind, with a flush every 150 ticks.

| Run | Before | As decided here | The engine alone |
|---|---|---|---|
| Autosave, first seed | 3,211 / 1,915 ms, 4,977 chunks | 2,399 / 1,321 ms, 3,337 chunks | 3,264 / 1,318 ms, 3,018 chunks |
| Autosave, second seed | 2,961 / 1,913 ms, 4,127 chunks | 2,170 / 1,349 ms, 2,712 chunks | Not run beside these |
| `/save-all flush`, first seed | 7,494 / 3,377 ms, 11,871 chunks | 7,447 / 2,745 ms, 11,586 chunks | 6,013 / 1,867 ms, 4,176 chunks |
| `/save-all flush`, second seed | 6,577 / 3,657 ms, 11,197 chunks | 5,896 / 3,608 ms, 10,447 chunks | Not run beside these |
| Marked chunks that 20 flushes missed | 131 of 26,270 (an earlier run) | 4 of 20,037, all still being made when they were taken up | 214 of 26,241 |

An autosave still saves all that is held in one tick, as the engine means it to. With four fast players on normal terrain
that tick took 2,072 / 937 ms with the pace and 1,058 / 726 ms with the engine alone, with some 1,900 chunks waiting that it
left out. The two runs had made different amounts of the world by then, so this pair does not say what the pace adds there.

## Fifth amendment (2026-12-29) — two chunks round her, in squares as wide as she is

With the USS Cosco (1,180,244 blocks, 33 x 17 chunks) and a second large hull standing in `voidcraft:space` and nobody
connected, the server's whole tick ran 51.8 ms median and 85.9 ms p95 on the shared test machine, with 14,057 chunks
loaded in that dimension. A flight recording put two thirds of the tick in the level's own tick: vanilla's chunk tick over
every ticking chunk (25%, nearly all of it random ticks: Valkyrien Skies has every ticking shipyard chunk of a loaded ship
random-ticked with no player near), and Valkyrien Skies' own post-tick pass over every chunk holder (18%).

Most of those chunks were this ADR's. The Cosco's ticket was one square as wide as her long side plus D2's nine chunks:
radius 25, so 75 x 75 = 5,625 chunks held (the rim included), 51 x 51 whole and 47 x 47 = 2,209 ticking, against her own
561.

**Decision.**

1. **The margin is two chunks** (`BLOCK_RESIDENCY_TICKET_RADIUS_MARGIN`), held on the tick she is seen. Two is what the
   fourth amendment already held at once: the engine ticks entities only from two chunks in from a ticket's edge, a crew
   seat is an entity in the shipyard, and a read a block or two beside the hull is inside them. D2's other seven chunks
   were for walks that leave the hull, and every such walk already takes an unread cell beyond the ship's own extent as
   the open space it is ([ADR-0057](0057-first-playable-combat-scenario-and-its-live-rig.md) D4, `LiveDamageHull`,
   `WeaponRaycast`). Nothing but her own blocks is ever in her shipyard, so no read answers differently.
   `FakeShipWorld.residentOnlyWithinHull` has long modelled the stricter case of nothing beyond her extent resident.
   **Writes do answer differently**, and the review of this amendment found where: a vessel template reaches 64 cells
   from its plate (ADR-0111's "Why 64" counted on the nine chunks), and its far sections were refused as
   `REGION_NOT_RESIDENT` until the build stalled and gave up. A writer that puts blocks where she has none yet now holds
   that place first: `ShipBlockPort.holdResident(ship, region)`, renewed every tick it is wanted, lapsing
   `RESIDENCY_HOLD_TICKS` (40) after the last call, and reaching at most `RESIDENCY_HOLD_REACH` (128) cells beyond her
   bound. The adapter tiles her bound and the held region together (`VsShipAdapter.heldBound`), so the hold costs
   chunks only while it is wanted. `VesselSpawner` holds its template's footprint while it builds
   (`VesselSpawnerTest.aLongKeelIsHeldResidentAndStands`, on `FakeShipWorld.residentWithinHullPlus(ship, 32)`, which
   models this amendment's margin for reads and writes alike). `RepairSystem` holds the cells of a ship's open block
   repairs the same way, every tick: once the rest of a shot-away boom is gone her bound shrinks, and its destroyed end
   was refused as not resident (`RepairRestorationIntegrationTest.theEndOfAShotAwayBoomIsRepaired`).
2. **A long hull is held by a row of squares** (`VsShipAdapter.chunkTicketTilesFor`), each as wide as her narrow side
   (one chunk wider when that is even), as few as cover her long side, the last pulled back to her end. Their union is
   her own chunks exactly, or one row more for an even narrow side. Each square is a region of `ShipBlockResidency`
   like any other, so the grace and the stepped release apply to each.
3. **The stepped widening of the fourth amendment's point 2 is gone**, with its budgets and the build-tick hold-back:
   with the margin held at once there is nothing left to widen. The grace (point 3) and the stepped release (point 4)
   are unchanged.

For the Cosco that is two squares of radius 10: 61 x 45 = 2,745 chunks held, 37 x 21 = 777 whole and 33 x 17 = 561
ticking, exactly her own (`VsShipAdapterChunkResidencyTest.aCapitalHullIsHeldByTilesNotOneSquare`). An Endeavour holds
33 x 33 = 1,089, where she held 2,209 (`ShipBlockResidencyTest.aNewShipsWholeRegionIsHeldAtOnce`).

**What this does not change.** The physics residency of the first three amendments (her world footprint and the
radius-1 tickets at her shipyard chunks) is untouched: the engine needs it. A ship's own chunks are held, whole and
ticking, as before, so her crops grow, her block entities tick and her changed chunks are saved as before. A taken-on
region still costs its chunks in the tick she is first seen; that is now 1,089 for an Endeavour, not 1,089 then 1,120 more
in steps.

**Measured** with `snapshots/biglag.sh` (the Cosco spawned with `/voidcraftdev ship spawn cosco`, then the second hull,
nobody connected), before and after this amendment and the two changes beside it (a streamed hull's forced shipyard
narrowed to her own chunks, ADR-0097; the emissive fingerprint's power layout kept per published view):


| Both ships out, nobody connected | Before | After |
|---|---|---|
| Whole server tick p50 / p95 / max | 51.8 / 85.9 / 513 ms | 23.3 / 38.1 / 254 ms |
| Whole ticks over 50 ms (of ~700–800 sampled) | 459 | 13 |
| Vanilla mspt p50 / p95 | 41.9 / 87.0 ms | 17.3 / 18.7 ms |
| Chunks loaded in `voidcraft:space` | 14,057 | 9,622 |
| Heap used | 1,860 MiB | 2,464 MiB |

Two more changes went with them: the collision witness reads a terrain column only up to its highest block (and no
heightmap at all where every section is air), and the Helm readout counts degraded thrusters without copying them into
a list. The whole tick still includes vanilla's unload-and-save walk over every loaded chunk, which runs only while the
tick has time to spare, so it pads the measured tick without holding the next one back. What is left is mostly
proportional to the chunks still loaded (Valkyrien Skies' post-tick lookup of every chunk holder, the random ticks of
her own chunks), and the power solve; the Cosco's build still falls up to 8 s behind, because it is paced by block
count, not by time.

## Sixth amendment (2026-12-31) — the spawning check's shortcut names Valkyrien Skies' two handlers

The chunks this ADR holds round a big hull are each asked, every tick, whether a player is close enough for spawning,
and Valkyrien Skies wraps that check so that every one of them converts its position through the ship lookup. The
shortcut beside the fifth amendment (`ChunkMapSpawnCheckMixin`, `SpawnCheckShortcut`, `-Dvoidcraft.spawnCheck`,
[`docs/dev-commands.md`](../dev-commands.md)) answers the two cases that conversion cannot change without it. Because it
answers at the head of the method, it is right only while no handler acts on the check but its own and Valkyrien
Skies' two, so on the first chunk asked it reads every mixin applied to `ChunkMap` and stays off for the run if any
other handler is there.

**Decision.** `SpawnCheckShortcut` names Valkyrien Skies' two handlers by class and method:
`org.valkyrienskies.mod.mixin.feature.tick_ship_chunks.MixinChunkMap#noPlayersCloseForSpawning` and
`org.valkyrienskies.mod.mixin.server.world.MixinChunkMap#onHasPlayersNearby`. They are text it compares with what the
mixin system reports, never types it loads or calls. The architecture rules (ADR-0002) permit exactly these two
classes in `voidcraft-adapter-vs`, and nothing else of either package; the bytecode gate reads every text constant, so
without the permit it refuses them.

**Pinned** against Valkyrien Skies 2.4.11 by `SpawnCheckShortcutContractTest`
(`valkyrienSkiesChangesOnlyTheYesOrNo`, `valkyrienSkiesAndTheShortcutLeaveNoOtherHandler`), which reads both handlers
from the jar's own mixin configs, and `SpawnCheckOtherHandlersTest`, which proves a new or renamed Valkyrien Skies
handler turns the shortcut off. A pin change that moves either handler fails them first.

**Goes with Valkyrien Skies** ([ADR-0183](0183-voidcraft-owns-its-ship-engine.md)): with no shipyard conversion there is
nothing to skip, so the shortcut, its invoker and both permits are dropped together
([`docs/ship-engine-inventory.md`](../ship-engine-inventory.md)).
