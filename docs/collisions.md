# Collisions

This is the living reference for the collision and destruction work (epic #643, master plan
[`docs/design/collision-destruction-master-plan.md`](design/collision-destruction-master-plan.md), owner decisions
[`docs/design/collision-owner-decisions.md`](design/collision-owner-decisions.md), ADR-0161). It starts with what
Issue #660 (A7) built: the configuration and the one joule-to-EU boundary every later collision issue reads.
Later issues extend it with their own sections. Nothing here deals damage: **with the default settings no collision
changes gameplay.**

## Configuration (`CollisionConfig`, Issue #660)

`CollisionConfig` (module `voidcraft-model`, package `dev.voidcraft.model.collision`) is one immutable, validated
object. `CollisionConfigHolder` (bootstrap) reads `config/voidcraft-collision.properties` once at boot and again only
on `/voidcraftdev collision config reload`. It is server-only: no value is replicated to a client, and a client can
neither read nor set it.

### Fail closed

A missing file is the defaults. A file that is unreadable, not UTF-8, larger than 64 KiB, not a regular file, from a
newer version, holding an unknown key, a bad value, a value above a ceiling, or a gate turned on before its behaviour
exists is **refused whole**: collisions stay off, the boot line says why, and the server keeps running. Nothing is
clamped, nothing is partly applied, and nothing falls back to "on".

`-Dvoidcraft.collision=off` (also `false`, `0`, `no`) is the operator's kill switch: it overrides a valid file. Any
other value except `on`/`true`/`1`/`yes` is refused and leaves collisions off.

The boot line (logger `voidcraft/collision`) reads, for example:

```
Collisions: OFF; gates on: none; no calibration (conversion refuses); no voidcraft-collision.properties, defaults
Collisions: OFF; gates on: none; no calibration (conversion refuses); ./config/voidcraft-collision.properties was refused, collisions are off: collision config version '2' is not 1; it was written by a newer build
```

### Gates

Nine independent gates. Each is **off** until the issue that implements it lands and the owner enables it. Turning one
on before then is refused by name (`gate shipTerrainDamage cannot be turned on: its behaviour (B4 #651) is not in
this build`). `CollisionGate.IMPLEMENTED` is the single place an implementing issue records that its behaviour exists;
it is empty today.

| Key | Behaviour | Implemented by |
|---|---|---|
| `gate.shipTerrainDamage` | ship against world blocks, crush damage | B4 #651 |
| `gate.shipShipDamage` | ship against ship, coupled crush | C2 #669 |
| `gate.terrainDeformation` | the world's blocks removed by a crash | B9 #667 |
| `gate.kineticShields` | bodies against shield bubbles | C5 #672 |
| `gate.shieldOnShield` | bubble against bubble | C6 #673 |
| `gate.scrapeDamage` | scrapes and glancing blows | C9 #676 |
| `gate.structuralShock` | shock to components | D3 #679 |
| `gate.crewEffects` | acceleration effects on crew | D5 #681 |
| `gate.collisionVfx` | particles, sound, shake | E1 #683 |

Per-dimension enablement: `dimension.overworld` and `dimension.space` (default `true`; a gate acts only where its
dimension is on, and no other dimension ever has collisions). `CollisionConfig.allows(gate, dimension)` is the question
a collision issue asks.

**D-18 (owner, 2026-11-14; ADR-0161 D3):** collision damage is meant to be on for survival and off in Fleet Battle.
Every gate here is off until its own issue has passed its live acceptance (the register's recommendation); each
implementing issue then flips its default as part of landing, and the owner's survival-on decision applies from that
point. A match or scenario may **narrow** what the server allows and never widen it: `CollisionConfig.narrowedTo(set)`
keeps only gates that are on and permitted, and `forFleetBattle()` is the empty narrowing. `MatchRuntime` has no
collision consumer yet, so nothing is wired to it.

### Caps

Read by later issues. Each has a hard ceiling in code; a value above its ceiling refuses the whole file. The defaults
are placeholders, not tuning.

| Key | Default | Ceiling |
|---|---|---|
| `caps.max_joules_per_episode` | 100,000,000,000 J | 1,000,000,000,000,000 J |
| `caps.max_cells_per_patch` | 256 | 4,096 |
| `caps.max_pending_per_ship` | 8 | 256 |
| `caps.max_pending_server` | 64 (at least the per-ship cap) | 4,096 |
| `caps.max_impact_speed` | 100 m/s | 300 m/s (the fastest speed the A6 range measured; A1 #644 and F3 #688 raise it only with evidence) |

### Calibration and the joule-to-EU boundary

There are two ledgers (plan section 5.2): mechanical **joules** and game **EU**. `Joules` is its own type and never
shares a variable or field with EU. `MechanicalToGameEnergy` is the only place one becomes the other.

* One configurable rate, separate from weapons and never 1:1 (owner decision D-06): `calibration.eu_per_rate` EU for
  every `calibration.joules_per_rate` J, each at most 2^31, and a rate whose two numbers are equal is refused.
  `calibration.version` (1 or more) is required with them; `calibration.max_eu` (default 1,000,000,000, ceiling 2^53)
  is the most one conversion may grant. The value of the rate is **deferred** to B1 #648: the file ships with none.
* **Uncalibrated means refused.** With no calibration `MechanicalToGameEnergy.REFUSING` answers every conversion with
  `Refused`, so an uncalibrated server deals no collision damage rather than wrong damage.
* **Rounding.** EU is `floor(joules * eu_per_rate / joules_per_rate)`, capped at `max_eu`: round toward less damage.
  `consumed` is the fewest joules that grant that EU, and `remaining = authorized - consumed` stays on the joule
  ledger. So `consumed + remaining == authorized` exactly, for every input, and nothing disappears or is counted twice.
  The conversion is deterministic, monotonic and saturating; the kernel is primitive arithmetic that cannot overflow.
* **Versioning.** Every `Converted` carries the `calibrationVersion` it used. A4 stores the converted amount with that
  version, so a reload with a new calibration never rewrites an episode's stored conversion.

Converting for B1/B4: call `config.energy().convert(new Joules(work), CollisionLayerKind.SHIELD|HULL_FIELD|MATERIAL)`,
hold the returned `MechanicalToGameEnergy` between reloads, and store the whole `Converted`.

### File format (version 1)

```properties
version=1
gate.shipTerrainDamage=false
dimension.overworld=true
dimension.space=true
caps.max_cells_per_patch=256
calibration.version=1
calibration.eu_per_rate=1
calibration.joules_per_rate=1000
calibration.max_eu=1000000000
```

Every key is optional. An unknown key refuses the file. A calibration is all of `version`, `eu_per_rate` and
`joules_per_rate` (with `max_eu` optional) or none.

## Inspecting it

`/voidcraftdev collision config` prints the effective values, each with its origin (`default`, `file`, or the
override) and its ceiling; `/voidcraftdev collision config reload` reads the file again first. It needs
`-Dvoidcraft.devCommands=true` and permission level 4 like the rest of the suite.

## Verification

* Unit and property tests: `MechanicalToGameEnergyTest` (reconciliation over 10,000 random inputs against an exact
  `BigInteger` reference, monotonic, saturating, extremes, a primitive-only kernel), `CollisionConfigTest`
  (defaults, premature gates, ceilings against a hostile file, calibration, narrowing, origins),
  `JouleEuSeparationTest` and `CollisionConfigHolderTest` (missing, corrupt, oversized, newer, premature, kill switch,
  reload).
* `scripts/collision-config-smoke.sh` boots a real dedicated server five times (missing, corrupt, newer-version,
  premature-gate files, and the kill switch) and checks the boot line each time. `scripts/dedicated-server-smoke.sh`
  also requires the line in every boot.

## Engine contacts (Issue #644, A1)

[ADR-0166](decisions/0166-engine-contact-feasibility.md) records what the pinned engine reports about contacts,
measured on the A6 range ([`verification/collision-feasibility/`](../verification/collision-feasibility/README.md)):

* Valkyrien Skies has public but `@VsBeta` collision start/persist/end events with a point, a normal, a separation and
  a relative velocity. **None carries an impulse.** On the default backend, `KRUNCH_CLASSIC`, they never fire; on
  Jolt and PhysX they do, with the limits the ADR lists.
* The body states either side of each physics step are observable and bracket the response, so an impulse can be
  derived from the change of momentum (minus the step's known impulses).
* The measured envelope (D-03): detection is supported to 300 m/s closing speed against a 3-block wall or a hull,
  30 m/s against a 1-block wall; at 1,000 m/s every backend embeds, fuses, tunnels, caps or loses momentum, and a
  witness refuses. This matches
  `caps.max_impact_speed`'s 300 m/s ceiling above.
* A2's witness (#645) is built from Voidcraft's own body states and swept geometry, with engine contacts as optional
  corroboration: ADR-0166 D2 is its schema and D3 its refusals. The owner answered D-02 with
  this (2026-11-17), so A2 can start.
* Damage-on-contact stays blocked while #599 is open (ADR-0166 D5).

## Collision witnesses (Issue #645, A2)

The server collects a complete physics callback's body states in a bounded ring. P1 drains the ring after lifecycle
reconciliation. P3 checks the incarnation, actuator generation, motion generation, frame version, dimension and
step continuity before reading any geometry. Geometry reads use resident world chunks and the A8 hull surface index.
During a skipped simulation tick the ring keeps recording. A full ring discards that drain and its continuity
history. The next complete batch establishes a new baseline.

The broad phase compares swept transformed occupied bounds within one dimension and skips empty terrain sections.
It uses the occupied hull index wherever the index has current coverage. The narrow phase queries exterior cells
within the overlap and computes the first contact of two oriented one-metre boxes. Fixed-orientation motion uses
the overlap interval along the separating axes. For rotation, conservative advancement bounds each voxel's
displacement by its distance from the measured centre of mass and the angular step. The estimate supports at most
0.12 rad per body per step and refuses steps it cannot resolve within 48 advances. Partial collision shapes such
as slabs, fences and hull slopes are deferred. Breach fields have no collision geometry.

A witness carries the contact point and unit B-to-A normal in world and model coordinates, the actual inertia
about the ship's model-space centre of mass, the pre-contact point velocity, the bracketing frames and velocities,
and the body response after subtracting gravity and Voidcraft's applied force. The resulting impulse describes
the net step and is shared evidence across patches. The pinned engine reports no impulse per contact. Classic can
deliver its response one physics step after geometric entry. In that case the witness keeps the original
first-contact geometry and identifies the separate response window. One missing step or a change to either hull
invalidates that association.

The detector publishes validated witnesses, uncertainty with a reason, near misses, non-damaging rest and
unavailable results. A geometric hit with no agreeing velocity response cannot become a validated witness.
World blocks and other ships are distinct targets. Shield-shell contact belongs to the later kinetic shield work.
The engine configuration in a witness records the configured backend at launch. ADR-0001 describes the limits of
inferring the active native backend from the configuration.

The initial speed limits in ADR-0166 apply before any contact leaves the tracker. The maximum is 300 m/s at a
three-cell axial wall or against another ship, and 30 m/s at a one-cell wall. The server may set a lower cap.
The tracker makes no block, shield, force or network changes. The damage gate in ADR-0166 D5 remains in force
while #599 is open.

### Work bounds

The ring holds 32 complete dimension callbacks with up to 128 bodies per callback. Each game tick can inspect
2,048 nearby bounds, process 128 candidate pairs, test 16,384 voxel sweeps and read at most 32,768 candidate cells.
The coarse terrain query inspects up to 8,192 sections per pair.
A pair preserves up to 128 simultaneous patches. An exhausted budget produces an explicit refusal. The tracker
builds no whole-hull contact list, and the world queries take no chunk tickets.

The [verification record](../verification/collision-witness/README.md) contains the measured speed matrix,
raw traces and local-query costs for the named hulls.
