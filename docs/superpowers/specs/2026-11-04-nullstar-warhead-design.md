# Nullstar Warhead — Detailed Design Spec (rev 2)

| Field | Value |
|---|---|
| Status | Owner-approved design, **rev 2** (EU cascade, punch-through, chunked shockwave); ready for implementation |
| Date | 2026-11-04 (America/Chicago) |
| Repo | `K2-Rocket-Apps/voidcraft-prime` |
| Branch | docs on `endeavour-2-capital`; code on a branch cut from `origin/develop` (`a37f62e13`) |
| Related | ADR-0002/0003/0020 (damage queue & budgets), ADR-0064 (shield boundary), ADR-0068 (ship condition), ADR-0148 (hull polarization / breach fields), ADR-0149 (unified energy-weapon damage & personnel), Endeavour 2 full-capital patch |
| Codebase researched | `origin/develop` @ `a37f62e13` (2026-11-04 16:26 CST) |

**Rev 2 changes:** §8 is replaced by a strict EU cascade (§8), directional punch-through (§9), radial shockwave with tick budgets (§10), conservation ledger (§11) and a timing model (§12). The old "budget walk" language (one ball, 512–2048 "attempts", hull/terrain in one ledger) is removed. Material costs in the old spec ("capital armour 20–64") were wrong and are corrected from `ProductionMaterialCatalog`.

**Amended 2026-11-17 by [ADR-0165](../../decisions/0165-nullstar-ship-impacts.md)** after a playtest showed a
capital round destroying ~460 cells of a ship: the ship splash (§10.1) walks its ball band by band (`BlastShell`)
instead of re-striking the nearest 1,024 cells, centres on the middle of the corridor's hole rather than its deepest
cell, ends when the ball is gutted (no 5% stall rule) and is capped at the grade's `maxWaveTicks` pulses; corridor and
splash pulses start inside the struck ship's shield bubble and come from outside it (§9.2); the detonation is kept in
the struck ship's own space; and the terrain wave sees ships through a real occupancy lookup (§10.2 step 6). Where this
spec and ADR-0165 differ, ADR-0165 wins.

---

## 1. One-sentence pitch

**Nullstar Warhead** is a guided ship-launched warhead that puts an enormous energy-unit (EU) budget through *everything* it hits — shields, hull polarization, armour and hull-block integrity, crew, then the ground — with every EU accounted for, ~20× a capital spinal's energy on the capital grade.

## 2. Problem / opportunity

The heaviest mount today is the capital spinal (**12,000 EU**, one ray). Voidcraft has no "gut a ship section / delete a hillside" weapon with light / standard / capital grades, guided flight plus ground free-fire, cinematic flash + shockwave, and destruction paid for by material cost rather than a hard radius. Owner wants that weapon, strong enough that a capital hit on soft ground clears **~1000+ soft blocks** (in practice far more; §6.2).

## 3. Goals

1. Highest *area* damage in Voidcraft (capital Nullstar ≫ capital spinal).
2. A hit on a ship affects **every defensive and structural layer** — shield, polarization/breach field, armour, hull-block integrity (and therefore ship condition), crew — through the **existing** damage engine, with strict EU conservation.
3. The same weapon craters **vanilla terrain**, EU-budgeted, without tanking TPS.
4. Three grades (light / standard / capital), spawnable/craftable mounts.
5. Fire UX like existing weapons: designate / lock / home; free-fire at the ground with no lock; keep firing after cooldown.
6. Presentation: fat glowing projectile + trail; impact flash core + expanding shockwave (~2–4 s); shake/boom by grade.
7. Loadout: **light** Nullstar on **Endeavour**; **capital** Nullstar on **Endeavour 2**.
8. Fit the architecture: append-only `WeaponKind`, `WeaponTuning`, fire gate, power/heat, `DamageEngine` queue/admission, ADR-0064/0148/0149 layers.

## 4. Non-goals (v1)

- Rebalancing beams, spinals, phaser arrays, torpedoes.
- Handheld / personal Nullstar; magazine ammo (capacitor-only v1).
- A separate "ship hit points" pool — Voidcraft has none; hull integrity *is* block integrity (ADR-0068 derives condition from it). We do not invent one.
- Deleting block entities (chests, furnaces, spawners) in terrain — held in v1 (§10.4).
- Implementing the Endeavour 2 refit inside this PR (separate patch).

## 5. Approved approach

**Approach A — new weapon family.** Append `WeaponKind.NULLSTAR` after `PHASER_ARRAY`; new mount family `nullstar_launcher` (light/standard/capital); fire spawns a guided projectile through the existing `ProjectileSystem`; detonation hands the budget to a new `NullstarDetonationSystem` that drives (a) punch-through ray pulses and ship splash through `DamageEngine`, and (b) a tick-budgeted terrain wave through a batched world-block port. Rejected: B (ammo on ADR-0049 launchers), C (spinal overcharge).

---

## 6. Locked balance numbers (unchanged from rev 1)

### 6.1 Energy & cadence

| Grade | Shot EU | Capacitor | Cooldown | Heat |
|---|---:|---:|---|---|
| Light | **20,000** | 20,000 | **120 ticks** (6 s) | one shot NOMINAL |
| Standard | **60,000** | 60,000 | **200 ticks** (10 s) | one shot NOMINAL |
| Capital | **250,000** | 250,000 | **350 ticks** (17.5 s; owner window 15–20 s) | one shot NOMINAL |

`MaterialProfile.MAX_ENERGY = 1<<24 = 16,777,216` so 250,000 fits every `int` request field. Capital spinal stays 12,000.

### 6.2 Real material destroy costs (`ProductionMaterialCatalog`, `MaterialProfile.destroyCost() = armorClass + toughness × integrity`)

| Material (examples) | integrity / toughness / armour | destroyCost EU |
|---|---|---:|
| soil (dirt, grass, sand, gravel, snow) | 1 / 2 / 0 | **2** |
| foliage, fragile (leaves, glass) | 1 / 1 / 0 | 1 |
| interior_trim (grate, catwalk, wall_panel) | 2 / 1 / 0 | 2 |
| wood planks / timber logs | 3/1/0 · 4/1/1 | 3 · 5 |
| masonry (stone, deepslate, bricks, concrete) | 5 / 2 / 2 | **12** |
| unknown block (`structural`) | 6 / 2 / 3 | 15 |
| canopy_glass | 6 / 3 / 6 | 24 |
| metal blocks | 8 / 3 / 6 | 30 |
| hull_plate / hull_plating / hull_slope | 12 / 5 / 12 | **72** |
| ablative_plate | 4 / 6 / 24 | 48 |
| capital_hull_plate | 24 / 8 / 20 | **212** |
| belt_armor | 40 / 12 / 40 | 520 |
| obsidian | 24 / 6 / 24 | 168 |
| capital_armor | 96 / 24 / 64 | **2,368** |

Theoretical ceilings (whole shot on one material): capital on dirt 125,000 cells; on hull plate ~3,472; on capital armour ~105. The **≥1000 soft cells** owner requirement is met by the capital terrain share alone (150,000 EU / 2 = 75,000 cells).

### 6.3 Comparison (unchanged)

| Mount | Shot EU | Shape |
|---|---:|---|
| Light / standard / capital beam | 150 / 250 / 625 | Ray |
| Light / standard / capital phaser array | 120 / 200 / 500 | Ray / arc |
| Standard / capital spinal | 4,000 / 12,000 | Ray |
| Torpedo / heavy torpedo (`WarheadSpec`) | 2,000 r4 / 3,200 r6 | Blast |
| **Light / standard / capital Nullstar** | **20,000 / 60,000 / 250,000** | Punch corridor + radial wave |

### 6.4 Power / heat
Capacitor capacity = shot EU; charge 2,500 EU/tick capital (100 ticks to fill, < cooldown so cooldown dominates), 400 light, 750 standard. Heat per shot below warning threshold (one shot NOMINAL); max-cadence spam climbs to WARNING/CRITICAL like spinals.

### 6.5 Flight
| Grade | Max range (cells) | Speed (m/tick) | Turn rate (°/tick) |
|---|---:|---:|---:|
| Light | 256 | 3.0 | 6 |
| Standard | 384 | 2.25 | 4 |
| Capital | 576 | 1.5 | 2.5 |

Guidance: existing `GuidanceMode.LOCK_FOLLOWING` (ship lock) or `UNGUIDED` toward a designated world point. Arm: `WarheadSpec.armed` (20 ticks or 24 m). Fuse: `FuseKind.CONTACT`. Lifetime expiry: dud unless within 4 cells of a solid, then detonate (`NullstarTuning.EXPIRY_FUSE_CELLS = 4`).

---

## 7. Player-facing identity (unchanged)

Display name **Nullstar Warhead**; blocks "Nullstar Launcher (Light/Standard/Capital)", id `voidcraft:nullstar_launcher[_standard|_capital]` per existing grade-suffix convention; component type `voidcraft:weapon/nullstar_mount`; damage cause `nullstar:<projectileKey>` with damage type `voidcraft:nullstar`. Blurb: "Guided null-core warhead. One shot. Long charge. Erases what it hits."

Fire flow: sit fire control with a Nullstar in the bank → designate hostile ship **or** aim at a world point → fire when capacitor full + cool clear → warhead launches and homes → detonation (§8–§12) → wait cool; fire again.

---

## 8. Damage model overview — one detonation, two phases, one ledger

At detonation the warhead's budget `B` (= shot EU) is split by **contact type**:

| Contact | Phase P (directional punch-through) | Phase R (radial) |
|---|---|---|
| **Foreign ship cell** (lock or not) | `B × PUNCH_PERMILLE` as ray pulses through the struck ship | the rest: first as **ship splash** BLAST pulses on the struck ship, unspent remainder then as **terrain wave** if terrain is in reach |
| **World block** (ground fire) | none | 100 % as **terrain wave**; ships whose cells the wave touches get splash pulses from the wave budget |
| Lifetime expiry within 4 cells of solid | as the solid touched (ship or world) | as above |

**Split policy (locked; `NullstarTuning`)** — the same 40 / 60 permille split for every grade, so the numbers scale with the approved budgets:

| Grade | B | Punch 40 % | Radial 60 % | Terrain-only (ground fire) |
|---|---:|---:|---:|---:|
| Light | 20,000 | 8,000 | 12,000 | 20,000 |
| Standard | 60,000 | 24,000 | 36,000 | 60,000 |
| Capital | 250,000 | 100,000 | 150,000 | 250,000 |

`PUNCH_PERMILLE = 400`. Integer split: `punch = B * 400 / 1000`, `radial = B - punch` (no rounding loss).

Every EU in both phases goes through the **cascade** below, in this order, and lands in exactly one ledger bucket (§11):

| # | Layer | Existing system / API | Conversion |
|---|---|---|---|
| 1 | Shield | `ShieldSystem.resolveBoundary` → `ShieldPowerSystem.planImpact(ship, region, localImpact, energy, attackerFrequencyDeciGhz)` → `PlannedShieldImpact.outcome().absorbedEnergy()/bypassPermille()`; called by `DamageEngine` for every `DamageIngress.PRIMARY` request | **1 EU : 1 shield charge** (charge is stored in EU; frequency bypass per ADR-0063 is `EnergyAccount.afterShield`) |
| 2 | Hull polarization / breach field | `HullFieldSystem.planImpact(ship, localImpact, localOrigin, residual, tick)` → `PlannedFieldImpact.absorbed()`; `PolarizationMath.absorb(charge, incoming)` | **1 EU : 1 field charge** (`EnergyAccount.withField`) |
| 3 | Crew in the path | `DamageEngine.bodiesOnWalk` → `BodyInterception` (ADR-0149), **RAY requests only** | `PersonnelCombatTuning.HP_PER_EU = 0.6` HP per EU; a body takes ≤ its capacity (`energyFor(health)`); ≤16 bodies/shot |
| 4 | Armour + hull-block integrity | `DamagePipeline` → `PenetrationMath.strike(remaining, profile, remainingIntegrity)` → `CellStrike` (`armorSpent`, `toughnessSpent`, `stopped`, `integrityRemoved`) → `BlockIntegrityChange` / `BlockMutation` | `armorClass` EU once per cell, then `toughness` EU per integrity point; partial cells keep reduced integrity (ship condition, ADR-0068, derives from it) |
| 5 | Exit leftover | `EnergyAccount.leftoverExit` (ray left her / reached max travel) | rolled into Phase R (§9.4) |
| 6 | Terrain | new `WorldBlockImpactPort.breakCells` batch (§10) | full `destroyCost()` per block; terrain has no persistent integrity (as `PersonalWeaponSystem`): break or hold |
| 7 | Exposed bodies in the terrain wave | new `EntityImpactPort.bodiesWithin` (§10.6) | same `HP_PER_EU` mapping; **new Nullstar port** (codebase gap) |
| 8 | Dissipation | `NullstarLedger.dissipated*` buckets | unspendable energy (vacuum, radius/tick cap, held frontier, refused request) — counted, never applied |

There is **no Nullstar bypass** of shields or fields, and no layer is charged twice: `DamageEngine` already applies 1→2→3/4 in one `EnergyAccount` per request; Nullstar never pre-subtracts shield or field itself.

---

## 9. Phase P — directional punch-through

### 9.1 Geometry
A **corridor** of parallel rays along the warhead's final velocity `v̂` (or, if speed < 0.1 m/tick, the vector from launch muzzle to impact). The corridor cross-section is a square lattice of offsets in the plane ⟂ `v̂`, spacing **1 cell**:

| Grade | Lattice | Pulses K | Corridor width | Max depth `maxTravelCells` | EU per pulse |
|---|---|---:|---:|---:|---:|
| Light | plus (centre + 4 orthogonal) | 5 | 3 cells | **24** | 1,600 |
| Standard | 3 × 3 | 9 | 3 cells | **48** | 2,666 (+6 on pulse 0) |
| Capital | 5 × 5 | 25 | 5 cells | **96** | 4,000 |

`pulseEnergy(i) = punch / K + (i == 0 ? punch % K : 0)`.

Pulse order is a **centre-out spiral** (index 0 = centre, then ring 1 in N,E,S,W,NE,SE,SW,NW order, then ring 2 …) so the shield/field face is drained at the centre first and the core of the corridor goes deepest.

### 9.2 Delivery
One pulse per server tick, `DamageKind.RAY`, `DamageIngress.PRIMARY`, impact = contact point + lateral offset (projected back 0.5 cells along −`v̂` so it starts outside the hull face), `origin` = impact − 2·`v̂`, `incoming = v̂`, `maxTravelCells` from the table, `causeRef = "nullstar:" + key`, `attackerFrequencyDeciGhz` = launcher bank frequency (same field `WeaponSystem` passes). Because each pulse is a normal PRIMARY RAY, the engine re-reads shield and field state each tick: early pulses drain shield → polarization; once they are down later pulses bite hull blocks and crew. Depth and spend along the path are exactly `DamagePipeline`'s ray walk (`GridTraversal`) — no new walker.

Per-pulse units stay well inside `DamageBudget` (a 96-cell ray = ≤96 mutation units + component strikes; `maxSinglePlan` is 96/384/640/512 for S/L/M/FLEET). If a pulse is refused (`DamageResult.unavailable`), its energy is ledgered as `dissipatedRefused` and the corridor continues.

### 9.3 Durations
Light 5 ticks (0.25 s), standard 9 (0.45 s), capital 25 (1.25 s).

### 9.4 Leftover
Each pulse's `DamageOutcome.plan().energy().leftoverExit()` (energy that left the far side or reached max depth) is added to Phase R's budget. Outcomes arriving after Phase R has finished are ledgered as `dissipatedLate`.

---

## 10. Phase R — radial shockwave

### 10.1 Ship splash (ship contact only)
Radial budget first goes to the struck ship as **BLAST** pulses through `DamageEngine` (so shield/field again absorb first; ADR-0149 gives volumes no body interception — crew damage in volumes comes from §10.6):

| Grade | Splash pulse EU | Radius schedule (cells, capped by `DamageConfig.maxBlastRadiusCells`, default 16) | Max splash pulses |
|---|---:|---|---:|
| Light | 3,000 | 4, 6, 8 then 8 | 4 |
| Standard | 6,000 | 6, 9, 12 then 12 | 6 |
| Capital | 10,000 | 8, 12, 16 then 16 | 15 |

`blastCentre` = centre-pulse exit point if it exited, else the deepest cell it reached. One pulse per tick after Phase P ends. Each BLAST plan is clipped by the existing `maxScanCellsPerHit` (1024) and `maxSinglePlan`; what a pulse could not spend is its `leftoverExit` and returns to the radial pool. Splash stops when the pool is empty, the max pulse count is reached, or two consecutive pulses spend < 5 % of their energy (ship section gutted / out of reach). Remaining pool → terrain wave.

### 10.2 Terrain wave — algorithm (`NullstarFrontier`, pure model)
A **distance-ordered occluded flood**, not a solid ball, so the wave cannot tunnel through stone it could not afford and cannot flood the sky:

1. Seed: the detonation cell. Priority queue keyed by `(distSq, x, y, z)` (same deterministic rank as `ExplosionVolume`).
2. Pop nearest. Skip if visited or `distSq > safetyRadius²`.
3. **Air / fluid / pass-through** (`MaterialCatalog.passesThrough`): cost 0; push 6 neighbours with `airRun + 1`; drop if `airRun > AIR_RUN_CELLS (3)` — the wave hugs surfaces and crosses rooms/gaps ≤3 cells but never floods open sky.
4. **Solid, breakable, no block entity, `destroyCost ≤ pool`**: break, `pool -= cost`, push 6 neighbours with `airRun = 0`.
5. **Solid but unaffordable / unbreakable (bedrock) / block entity**: **held** (0 EU); not expanded. The wave keeps working other frontier cells.
6. **Ship cell** (`ShipLocator.shipManagingChunkAt` claims it): not broken by the world path; the ship is queued for one splash BLAST pulse (§10.1 sizes) per tick from the pool, centred on the first touched cell. Max 4 ships per wave.
7. Stop when: pool cannot afford the cheapest held-or-pending cell (`pool < 1` or queue empty), safety radius exhausted, or `maxWaveTicks` reached. Remaining pool → `dissipated*` bucket by reason.

Ground fire therefore produces a hemispheric-ish crater (air above is mostly skipped); a buried hit produces a sphere; a hit against a stone face scoops soil around it.

### 10.3 Tick budget and duration (locked)

| Grade | Safety radius | World breaks / tick | Frontier pops / tick (4×) | Max wave ticks | Dirt-only duration (no contention) |
|---|---:|---:|---:|---:|---|
| Light | 48 | 512 | 2,048 | 60 (3 s) | 20,000/2/512 ≈ **20 ticks (1.0 s)** ground fire |
| Standard | 96 | 1,024 | 4,096 | 100 (5 s) | 30,000/1,024 ≈ **30 ticks (1.5 s)** |
| Capital | 160 | 2,048 | 8,192 | 160 (8 s) | 125,000/2,048 ≈ **62 ticks (3.1 s)** |

Ship-contact capital (150,000 EU radial after 25-tick punch + ≤15-tick splash) on soft ground: worst case 75,000 cells ≈ 37 ticks → whole detonation ≈ 25 + 15 + 37 = **77 ticks (3.9 s)**.

**Global server guard (`NullstarWaveScheduler`, application layer):**
- ≤ **4,096** world breaks and ≤ **16,384** pops per server tick across all active waves, round-robin by wave id (oldest first).
- Adaptive: if the server's average tick time > **40 ms** (`MinecraftServer.getAverageTickTime()` via a `TickHealthPort`), all per-wave caps halve (floor 128 breaks); restored when < 30 ms. Capital worst case under halving: 124 ticks < 160 max.
- Pure-model planning (`NullstarFrontier.step(budget)`) runs in P7 like other resolves; world mutations apply in the commit phase via the port.

### 10.4 World mutation (Fabric)
`FabricWorldBlockImpact.breakCells(dimension, List<BlockCell>, provenance)`: groups cells by chunk section, skips unloaded chunks (returns them as `unloaded`), sets `AIR` with flags `Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS` (2|16|32 = 50): no drops, no neighbour shape cascade, no item-entity flood. Lighting is the vanilla threaded light engine. Fire/gravity side effects of neighbours are not triggered (known-shape). Block entities are held (no item loss; v1).

### 10.5 Budget exhausted / interrupted mid-walk
- **Pool exhausted**: wave ends next tick; ring/FX get `WaveEnd`.
- **Unaffordable everywhere on frontier**: ends; the pool remainder is `dissipatedHeld`.
- **Chunk unloaded**: those cells are dropped from the frontier (not visited); energy stays in the pool. If the whole frontier is unloaded, wave ends → `dissipatedUnloaded`.
- **Tick cap reached**: remainder → `dissipatedTickCap`. **Radius cap**: `dissipatedRadius`.
- **Server stop mid-wave**: waves are not persisted (v1); blocks already broken stay broken; ledger logged at shutdown.
- **Vacuum** (ship contact, no terrain within safety radius after splash): `dissipatedVacuum`.

### 10.6 Crew in the radial wave (new port — codebase gap)
`DamageEngine` gives volume (BLAST) requests no body interception, and there is no sphere body query. Nullstar adds `EntityImpactPort.bodiesWithin(dimension, centre, radiusMetres, effect, provenance)` (Fabric: `level.getEntitiesOfClass(LivingEntity, AABB)` filtered by sphere and `PersonnelHarmPolicy`). Every **4 ticks** the wave queries bodies within its current frontier radius (excluding bodies already struck by this detonation), ≤ `MAX_BODIES_PER_SHOT` (16) per query; each body takes `min(pool, capacity)` EU via `EntityImpactPort.strike(..., PersonnelEffect.HARM ...)`; `pool` drops by that amount → `personnelRadial`. Friendly-fire rules (`DamageOwnershipPolicy` / Fleet Battle sides) apply exactly as for ship beams.

---

## 11. Strict EU conservation — `NullstarLedger`

One ledger per detonation (`model/weapon/NullstarLedger.java`, immutable record + builder), keyed by projectile key. Buckets (all `long`, non-negative):

| Bucket | Filled from |
|---|---|
| `shieldAbsorbed` | Σ `EnergyAccount.shieldAbsorbed` of punch + splash outcomes |
| `fieldAbsorbed` | Σ `EnergyAccount.fieldAbsorbed` (polarization / breach) |
| `armorSpent` | Σ `EnergyAccount.armorSpent` |
| `integritySpent` | Σ `EnergyAccount.toughnessSpent` |
| `integrityStopped` | Σ `EnergyAccount.stopped` (energy that bit a cell without removing a whole integrity point) |
| `personnelPath` | Σ `EnergyAccount.personnelAbsorbed` (punch rays) |
| `personnelRadial` | §10.6 |
| `terrainDestroyed` | Σ `destroyCost` of world cells actually broken (port-confirmed) |
| `dissipatedVacuum/Held/Radius/TickCap/Unloaded/Refused/Late` | §9.2, §9.4, §10.5 |
| `inFlight` | energy submitted to `DamageEngine` whose outcome has not been observed yet (must be 0 at `close()`) |

Rules:
- **Invariant:** `sum(all buckets) == B` at every step (assert in tests; logged + counted fault in production, never thrown on the tick loop).
- Shield **bypass** energy is not a bucket — it is still in `residual` and therefore lands in a later layer.
- Leftover energy is never double-counted: `leftoverExit` moves `inFlight → radial pool`, not into a bucket.
- A port-reported failed break (`breakCells` returns it as not broken) refunds its cost to the pool.
- `close()` happens at `WaveEnd` + 40 ticks; anything still `inFlight` moves to `dissipatedLate`.
- Ledger is exposed via `/voidcraft dev nullstar ledger <key>` and the projectile impact event for verification.

---

## 12. Timing — server vs client FX

| Tick (capital, ship contact) | Server | Client |
|---|---|---|
| t−flight | projectile ticks / homes | mesh + trail |
| 0 | detonate; ledger opened; `NullstarDetonatePacket(key, grade, point, v̂)` | flash core (6 ticks), boom, shake start, ring spawn |
| 0–24 | punch pulses (1/tick) | shield impact ripples via existing `ShieldImpactPacket`; hull impact FX via `HullImpactPacket` |
| 25–39 | splash pulses | ring keeps expanding on its visual schedule |
| 40–~77 | terrain wave; `NullstarWaveProgressPacket(key, frontierRadius, brokenSinceLast, sampledCells≤64)` every 2 ticks | ring radius eases toward `max(visual(t), serverRadius)`; break particles only at sampled server-confirmed cells |
| end | `NullstarWaveEndPacket(key, finalRadius)` | ring fades over 10 ticks; shake decays |

**Visual schedule (locked, satisfies "~2–4 s"):** ring visual duration light 40 ticks (2 s), standard 60 (3 s), capital 80 (4 s). FX may complete **before** server clearing: if the server is still breaking at the visual deadline, the ring holds as a faint band at the server frontier until `WaveEnd`. If the server finishes first, the ring continues to `finalRadius × 1.15` and fades on its own deadline. Particles: ≤ 64 break bursts per progress packet (server-sampled, deterministic stride); capital ring is a mesh, not per-block particles. Client never breaks blocks or predicts terrain.

---

## 13. Guidance & projectile behaviour

| Mode | Input | Behaviour |
|---|---|---|
| Ship lock | existing designation / lock on hostile ship | `LOCK_FOLLOWING` toward target hull aim point, turn-rate-limited (§6.5) |
| Ground / free | aim direction or designated world block | `UNGUIDED` toward the world point; contact detonates |
| Lost lock | target destroyed / cloaked | continues to last pursuit point; contact or 4-cell expiry fuse |

Detonation: contact with world block or foreign ship cell (existing `ProjectileSystem` collision); own ship never targetable (`OwnHullInterlock` / fire gate). One projectile in flight per launcher.

## 14. Systems architecture & files

| Layer | Type | Path (under `modules/`) |
|---|---|---|
| model | `WeaponKind.NULLSTAR` (append) | `voidcraft-model/.../model/weapon/WeaponKind.java` |
| model | `WeaponTuning.lightNullstar/nullstarDefaults/capitalNullstar` + `forKind` | `.../model/weapon/WeaponTuning.java` |
| model | `NullstarTuning` (all §8–§12 constants by grade) | `.../model/weapon/NullstarTuning.java` (new) |
| model | `NullstarSplit`, `NullstarCorridor` (pulse offsets/energy) | `.../model/weapon/NullstarCorridor.java` (new) |
| model | `NullstarLedger` | `.../model/weapon/NullstarLedger.java` (new) |
| model | `NullstarFrontier` (pure wave planner) + `TerrainProbe` | `.../model/weapon/NullstarFrontier.java` (new) |
| model | `WorldBlockImpactPort.sample/breakCells` (default methods) | `.../model/weapon/WorldBlockImpactPort.java` |
| model | `EntityImpactPort.bodiesWithin` (default empty) | `.../model/weapon/EntityImpactPort.java` |
| model | `ProjectileTuning.nullstar(grade)`, `MunitionKind.NULLSTAR` (append) | `.../model/projectile/` |
| domain | mount registration | `voidcraft-domain/.../domain/weapon/WeaponTypes.java`, `WeaponExtensionCodec.java` |
| domain | fire → launch | `.../domain/weapon/WeaponSystem.java`, `.../domain/projectile/ProjectileSystem.java` |
| domain | `NullstarDetonationSystem` (punch + splash + ledger via `DamageOutcomeObserver`) | `.../domain/weapon/NullstarDetonationSystem.java` (new) |
| application | `NullstarWaveScheduler` (global caps, adaptive, ticking) | `voidcraft-application/.../application/weapon/NullstarWaveScheduler.java` (new) |
| fabric | blocks/items/entity/damage type, `breakCells`, `bodiesWithin`, packets | `voidcraft-adapter-fabric/...` |
| client | renderer, flash, ring, sounds | `voidcraft-adapter-fabric-client/...` |
| bootstrap | Endeavour light, Endeavour 2 capital | `voidcraft-bootstrap/.../scenario/EndeavourHull.java`, `EndeavourTwoHull.java` |

## 15. Audio (unchanged)
`nullstar_launch`, `nullstar_flight_loop`, `nullstar_impact_flash`, `nullstar_shockwave`; existing rate limiter + accessibility volume.

## 16. Ship integration
| Ship | Grade | Notes |
|---|---|---|
| Endeavour | **Light** | additive; nothing else changes |
| Endeavour 2 | **Capital** | additive to the full-capital refit |
| Others | later | — |

## 17. Edge cases

| Case | Behaviour |
|---|---|
| Empty capacitor / cooldown / CRITICAL heat / own-ship lock | refuse via existing fault paths |
| Shield up on target | punch pulses 0..n drain it 1:1 first (§8 layer 1) |
| Polarized section | field absorbs after shield, before blocks (ADR-0148) |
| Fired from inside a room | N/A (ship-launched only); splash is a volume so interior-origin rules don't apply |
| Pulse refused by engine | `dissipatedRefused`, corridor continues |
| Target ship destroyed/split mid-corridor | remaining pulses re-target the same world line; no ship claimed → their energy joins the radial pool |
| Chunk unload / server stop | §10.5 |
| Two waves overlap | global caps; visited sets are per wave; a cell broken by wave A is air to wave B (free) |
| Friendly side | `DamageOwnershipPolicy` / Fleet Battle side rules as for ship beams; terrain respects existing world protection (`DamageProtectionPolicies`) |

## 18. Testing plan

Unit (model): tunings = §6.1; split = §8 table; corridor offsets/energies = §9.1 and sum exactly to punch; frontier dirt capital ground ≥ 1000 broken (expect 75,000 for 150k), per-step caps honoured, occlusion (stone shell not tunnelled), air-run cap, held cells cost 0, radius/tick caps → correct dissipation bucket; ledger invariant under random sequences (property test, 1,000 seeds).

Domain: fire spawns projectile with budget; punch issues K RAY requests 1/tick with §9 energies; with fake shield of 10,000 EU and fake field 5,000 EU, ledger shows exactly those then hull; leftover moves to radial; splash pulses sized/scheduled; full ledger sums to B with `inFlight == 0` after close.

Application: scheduler global caps (two capital waves ⇒ ≤4,096 breaks/tick), adaptive halving at 41 ms, restore at 29 ms.

Fabric: `breakCells` flags = 50, unloaded cells returned, block entities held; registries/asset completeness.

Live (real client + dedicated server): §20 checklist with MSPT capture.

## 19. Open risks
1. Shield/field plan per pulse assumes `ShieldPowerSystem` commits drain between ticks (true for PRIMARY requests today; verify in Task 5 test with two pulses in consecutive ticks).
2. 2,048 setBlock/tick on capital may still cost ~10–20 ms on weak hosts — adaptive guard is the mitigation; live MSPT evidence required.
3. `bodiesWithin` and `breakCells` are new ports (no existing equivalents).
4. Block entities held may leave floating chests — accepted for v1.
5. ADR-0149 volume-no-bodies rule means crew in a gutted section only die from the corridor or the radial sweep — by design, documented.

## 20. Definition of done (v1)
- [ ] Three grades with §6.1 EU, cooldowns, capacitors
- [ ] Guided lock + ground free-fire
- [ ] Ship hit drains shield → polarization → armour/integrity → crew via the engine; ledger sums to B exactly in tests and in live dev-command output
- [ ] Punch corridor per §9; splash + terrain wave per §10; capital ground hit breaks ≥1000 soft blocks (expect tens of thousands)
- [ ] Server MSPT stays < 50 ms during a capital ground wave on the reference box (evidence)
- [ ] Flash + ring FX per §12
- [ ] Endeavour light, Endeavour 2 capital launchers
- [ ] Tests green; verification evidence; ADR

## 21. Approval log
Rev 1 locks (unchanged): fantasy world-breaker; EU budget not radius; three grades; hulls + ground; flash + shockwave; one shot long cool; lock/home + ground; name Nullstar Warhead; Approach A; capital 250k / 15–20 s; light 20k; standard 60k; Endeavour light / Endeavour 2 capital.
Rev 2 (2026-11-04, owner): "affect everything — hull polarization, shield, hull, block integrity, everything", strict EU conservation, chunked performant shockwave, directional punch-through vs radial.

*End of spec.*
