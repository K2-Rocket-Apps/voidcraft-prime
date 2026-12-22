# Voidcraft Prime — Collision, Hull Crushing & Structural Destruction

> **Status:** Proposed engineering design; no collision implementation authorized by this document.\
> **Source:** Master planning document, November 7, 2026; converted to Markdown November 10, 2026.\
> **Repository:** `K2-Rocket-Apps/voidcraft-prime`; implementation target `develop`.
> **Conventions:** `[BASELINE]` verified in source during planning; `[PLANNED]` previously discussed; `[PROPOSED]` candidate; `[OPEN]` unresolved.

> **Which direction applies now (2026-12-22).** This plan is kept unchanged as the record of the collision work done on
> Valkyrien Skies 2.4.11, which still moves every ship. What was built from it is in [`collisions.md`](../collisions.md).
> The owner has approved replacing Valkyrien Skies with Voidcraft's own ship engine, in which ships are meant to crush
> into each other and the ground instead of bouncing. Where this plan assumes Valkyrien Skies stays as the engine, that
> newer decision wins. Phase 1 is being built on other branches and changes no gameplay; its decision record arrives
> with it.

**Source of truth:** This document becomes the primary design reference when its documentation PR is merged into `develop`. Implementation issues must re-check live code, tests, and qualified Valkyrien Skies behavior; apparent physics formulas are not proof of available engine APIs.

---

Everything discussed for realistic ship-to-ship, ground, shield, polarization, armor, crew, environment, and capital-hull impacts — consolidated into a single build-ready planning reference.

*Version 1.0  |  7 November 2026  |  Proposed design / no implementation authorized*

> **Design principle:** Impacts damage the actual ship and its systems, not an abstract ship-wide HP bar.

| Document status | Meaning |
| --- | --- |
| Confirmed code baseline | Specific existing systems and data verified against voidcraft-prime develop in this planning discussion. |
| Agreed design direction | Recurring constraints and behaviors from our Nov 5–7 collision planning. |
| Proposed mechanics | New recommendations requiring tuning, verification, or explicit implementation work. |
| Open decisions | Not yet settled; defaults listed for planning and comparison. |

Scope includes both ships in a collision, terrain impacts, local energy accounting, actual block damage, live defensive layers, ship-system cascades, multiplayer synchronization, performance at Tempest/Cosco scale, and validation against real Valkyrien Skies behavior.

*This is a design specification, not a statement that these collision mechanics are already implemented.*

## Contents

01  Vision, decisions and boundaries

02  Confirmed codebase and ship baseline

03  Physical collision model

04  Contact detection, impact geometry and rotation

05  Two-sided impulse and energy accounting

06  Defensive layers: shields and kinetic interaction

07  Hull polarization and breach fields

08  Material resistance and crush-front algorithm

09  Structural integrity, deformation and fragmentation

10  Collision types and terrain

11  Systems, crew and environmental cascades

12  VFX, audio, HUD and control interfaces

13  Detailed Endeavour–Tempest examples

14  API contracts, pipeline and tick phases

15  Performance, replication, persistence and safety

16  Verification and acceptance matrix

17  Delivery phases and engineering difficulty

18  Risks, unresolved choices and recommendations

19  Final design checklist / definition of done

Appendix A  Equations and accounting ledger

Appendix B  Pseudocode and event schema

Appendix C  Sources, repository paths and glossary

Appendix D  Coding-agent handoff brief

*Reading convention: [BASELINE] means code verified, [PLANNED] means previously discussed goal, [PROPOSED] means candidate design, and [OPEN] marks unresolved decisions.*

## 01  Vision, decisions and boundaries

### 1.1  Product goal

Ships must behave like constructed physical objects. A collision converts relative motion and impulse into localized mechanical stress, pushes and rotates bodies, changes shield and polarization energy, crushes real blocks, and triggers already-existing power, atmosphere, propulsion, and damage-control consequences. Small hulls do not have capital-grade armor; a large capital vessel is not globally invulnerable. Every protection comes from specific powered and intact ship hardware.

### 1.2  Agreed design invariants

- No global ship HP substitution. Blocks, components, and remaining integrity are authoritative damage targets.

- Mass, relative velocity, collision normal, angle, contact point, rotation, local geometry, armor type, and effective protection all matter.

- Both colliding ships can be damaged; the effects must be consistent with the same shared contact event.

- Shields are outer interception; hull polarization is a distinct inner energy layer; then material layers and structure absorb damage.

- No hardcoded “Endeavour loses / Tempest wins” exception. Outcome follows actual materials, mass, ship fit and geometry.

- Ground collisions and ship collisions use shared math but separate target policies and contact resolution.

- Local repeated hits progressively weaken defenses; recharge and repairs are genuine systems, not instant HP resets.

- Keep gameplay server-authoritative, ship-local, permission-checked and bounded; ship geometry must never be swept in full every tick.

- High-speed impacts need reliable collision-time/first-contact information; “ships passed through each other” is not acceptable.

- Our conversation was planning only. No code or migration is authorized by this document.

### 1.3  Explicit non-goals of the initial build

- No fully realistic finite-element simulation, per-voxel stress-wave PDE, or plastic mesh deformation everywhere.

- No auto-splitting disconnected voxels into newly registered independently simulated VS ships in phase one.

- No replacement of existing projectile/weapon damage or existing shield-polarization order.

- No terrain destruction outside the owner's D-10 policy: crashes break terrain except protected claims, match arenas and unbreakable blocks, behind its own switch (ADR-0161 D5).

- No client-authoritative hit claims, energy edits, physics impulses, or block mutation.

- No guaranteed 1,000 m/s impact support before contact-detection and backend tests prove it.

## 02  Confirmed codebase and ship baseline

### 2.1  Existing engines and boundaries

[BASELINE] Minecraft 1.20.1, Fabric and Valkyrien Skies 2.4.11 form the repository’s qualified foundation. Valkyrien Skies owns rigid bodies, transforms, ordinary collisions and physics integration. Voidcraft owns the gameplay layer. The existing bridge publishes immutable physics observations to the game thread, and block changes pass through the Ship API rather than direct physics-thread mutation.

[BASELINE] ShipKinematics carries mass in kg, linear velocity in m/s, angular velocity in rad/s, inertia and frames. Physics runs approximately 60 Hz; Minecraft game ticks approximately 20 Hz. The pipeline fixes physics observations at P1; interactions resolve at P7; admitted block/component/shield-related changes commit at P8.

[BASELINE] DamageEngine already supports ray and blast damage, partial block integrity, authoritative, rollback-safe block/component mutation, shield accounting, polarization, secondary events and topology invalidations. The current DamageKind enum is RAY, BLAST and SECONDARY_BLAST. A contact patch/crush event is a new geometry and damage source, not a current first-class type.

### 2.2  Verified material and protection values

| Property | Light | Standard | Capital |
| --- | --- | --- | --- |
| Shield support per emitter (nominal, default EU) | 500 | 1,000 | 4,000 |
| Hull-field/polarization capacity (EU per emitter) | 600 | 1,800 | 6,000 |
| Polarization recharge (EU / game tick at full power) | 2 | 6 | 20 |
| Field coverage radius (ship-local blocks) | 16 | 32 | 64 |
| Emitter class general component health (HP) | 60 | 100 | 250 |
| Breach-field max contiguous hole (cells) | 6 | 24 | 96 |
| Breach-field integrity (EU) | 300 | 900 | 3,000 |

The shield figures are contributions of operational emitters to their supported region. A capital shield emitter weighs four standard emitters; a light emitter weighs one-half. These numbers are current gameplay energy units/watt-ticks, not joules. Region charge can be lower than nominal; power, trips and collapse matter. Hull-field emitter capacity is shared over coverage and capped; it is NOT added independently to every protected block.

| Material profile | Integrity / toughness / armor class | Current per-cell weapon damage destroy cost (EU) | Remnant |
| --- | --- | --- | --- |
| Hull plate | 12 / 5 / 12 | 72 | Air |
| Ablative plate | 4 / 6 / 24 | 48 | Slag |
| Belt armor | 40 / 12 / 40 | 520 | Air |
| Spall liner | 6 / 2 / 0 | 12 | Air |
| Structural rib | 20 / 4 / 8 | 88 | Air |
| Capital hull plate | 24 / 8 / 20 | 212 | Air |
| Capital armor | 96 / 24 / 64 | 2,368 | Slag |
| Slag | 2 / 3 / 4 | 10 | Air |
| Canopy glass | 6 / 3 / 6 | 24 | Air |
| Reactive plate | 1 / 1 / 32 | 33 | Air; later bounded secondary blast |

These existing material costs are for the weapon-damage pipeline; physical crushing must use independently tunable mechanical strength/work properties, potentially mapped from these profiles as an initial compatibility baseline. Repeated hits must respect stored remaining integrity. Destroying capital armor leaves slag that may still block further penetration.

### 2.3  Current ship facts and example caveat

- Our reference planning example uses Endeavour mass 2,499,300 kg and Tempest mass 251,000,000 kg; they are approximately 100.43× apart. These are scenario values, not guaranteed dynamic masses after a ship has taken damage.

- Tempest is documented at 243,709 blocks, 134×85×259 size, approximately 2.51×10^8 kg, and 49 shield emitters in the ship documentation. Those emitters are distributed among regions, not all assigned to the impact face.

- The November 3 hull-defense design initially fitted hull polarization, breach-field hardware and camouflage/cloak to Endeavour and Strake. It explicitly left Tempest and Cosco unchanged. “Fully polarized Tempest” is therefore a hypothetical refit, not an existing verified loadout.

- Existing shield and hull defense implement six local sectors: forward, aft, port, starboard, dorsal and ventral. Field performance depends on actual covered cells, class, power, heat and current charge.

- Valkyrien Skies cut tests observed loss of mass without a reliable split/merge identity event or immediate independent fragment physics. Ship fragmentation cannot be assumed to work automatically.

## 03  Physical collision model

### 3.1  Body motion at the actual contact point

[PLANNED] Ship mass alone is inadequate: contact speed can come from center-of-mass velocity, rotation, or both. Read coherent server-sampled position, velocity, angular velocity, center of mass, and inertia for each valid physics body. Calculate world-space contact positions and map them into each ship’s model coordinates.

```text
v_A_contact = v_A_linear + (omega_A x r_A)
v_B_contact = v_B_linear + (omega_B x r_B)
v_relative  = v_A_contact - v_B_contact
u_normal    = max(0, -dot(v_relative, normal_B_to_A))
```

r_A and r_B are contact offsets from their respective centers of mass. The normal points from B toward A. A closing A body moving into B produces a negative relative normal velocity, so the minus sign produces positive closing speed. Tangential velocity is handled separately for scraping and friction.

### 3.2  Reduced mass and effective contact mass

For centerline, translational, rigid contact with no rotational effect, reduced mass is μ = m_A m_B / (m_A + m_B). Impact-normal relative kinetic energy is E_n = ½ μ u². This is the example discussed on November 5. It is NOT automatically the mechanical work actually dissipated in an arbitrary glancing impact.

```text
mu = (m_A * m_B) / (m_A + m_B)
E_normal_available = 0.5 * mu * u_normal^2
```

For an off-center contact, a more accurate effective mass includes rotation and the world-space inverse inertia tensors:

```text
k = 1/m_A + 1/m_B
    + dot(cross(r_A,n), I_A_inverse * cross(r_A,n))
    + dot(cross(r_B,n), I_B_inverse * cross(r_B,n))
m_contact_effective = 1 / k
E_normal_available = 0.5 * m_contact_effective * u_normal^2
```

The body-kinematics convention, transform handedness, and inertia tensor orientation must be checked against the actual VS adapter. If the target is stable terrain, treat it as effectively infinite mass and inertia for this simplified calculation, rather than constructing a fake million-ton ship.

### 3.3  Impulse, rebound and energy dissipation

A conventional rigid-body normal impulse estimate is J_n = (1 + e) m_contact_effective u, where e is an effective coefficient of restitution. Relative normal kinetic energy lost to inelastic deformation is approximately ΔE = ½ m_contact_effective u² (1 − e²) for an isolated contact without external work. e=1 rebounds elastically; e=0 gives a perfectly inelastic normal collision. The shield and crush response may alter e during a contact, so an iterative solver or an actual measured pre/post energy delta may be preferable.

CRITICAL: The potential contact energy, the amount genuinely dissipated, the kinetic energy retained in post-impact motion, and energy stored/released by shields are not synonyms. A shield that bounces a ship back can generate a large impulse while dissipating little physical energy. It must not also award the entire pre-impact energy as structural damage.

### 3.4  Impact force, pressure and local damage

```text
Average normal force estimate: F_avg = J_normal / delta_t
Mean contact pressure estimate: P = F_avg / contact_area
Sliding work estimate: W_slide = integral(F_tangential . ds)
Yield if local stress > material yield criterion; crush if
mechanical work and deformation exceed available strength.
```

Average force/pressure is useful for deciding whether a material yields at all; mechanical work is useful for paying for the resulting deformation and lost integrity. Neither a global F/A threshold nor a global EU figure should single-handedly decide how many blocks fail. Contact area, duration, load-path geometry and evolving contact shape all matter.

### 3.5  Speed-squared behavior

| Closing speed | Head-on relative energy using reference μ | Approx. TNT energy equivalent |
| --- | --- | --- |
| 10 m/s | 0.1237 GJ | 0.030 tons |
| 30 m/s | 1.1136 GJ | 0.266 tons |
| 100 m/s | 12.373 GJ | 2.96 tons |
| 300 m/s | 111.36 GJ | 26.6 tons |
| 1,000 m/s | 1,237.33 GJ | 295.7 tons |

TNT equivalents are comparisons of energy magnitude only; physical ramming does not automatically create a TNT-style fireball. An impact at ten times the speed contains one hundred times the reference normal kinetic energy. Exact damage is further conditioned on protection, contact shape, rebound, and material properties.

## 04  Contact detection, impact geometry and rotation

### 4.1  Establishing real physical contacts

[PROPOSED] First investigate the qualified Valkyrien Skies API/backend for trustworthy narrow-phase contact manifolds, contact normals, impulses and pre/post contact kinematics. The repository currently exposes body kinematics but we have not verified an appropriate production contact-impulse callback. Do not build gameplay on an imagined public API.

If contact impulses are unavailable, build an adapter-only narrow contact witness using pre-/post-physics transforms and swept bounds, while letting VS remain sole owner of rigid-body integration. Validate against Jolt/other qualified backends as applicable. Avoid sampling mutable Minecraft block data from a physics thread.

### 4.2  Broad phase → narrow phase

- Broad phase: search candidate ship AABBs/OBBs or indexed spatial bounds in the same dimension, expanded by expected travel over the maximum observation gap; include nearby world-block collision bounds.

- Continuous/swept phase: estimate earliest time of impact rather than only current overlap; include rotational sweep and corner trajectories or conservative advancement with bounded refinement.

- Contact patch: derive world hit point(s), normal(s), penetration depth, relative normal/tangent speeds, face and a bounded set of ship-local occupied surface cells on both bodies.

- Coalesce manifold points belonging to one coherent event, but do not merge two separate contact zones hundreds of blocks apart.

- Deduplicate across physics substeps and game ticks with a stable pair/terrain key, contact episode, position tolerance and separation/re-impact hysteresis.

- When geometry/physics data are stale, nonresident, missing, non-finite or unsupported, safely defer or refuse damage; do not guess a huge impact from teleportation.

### 4.3  Tunneling at high speed

At 1,000 m/s, travel is approximately 16.67 meters in a 1/60-second physics step or 50 meters in a 1/20-second game tick. A thin hull or obstacle can be passed entirely between samples. A fast ship hitting a capital hull at the bow, an object clipping a nacelle tip, and two rapidly rotating bodies all require swept detection and real-client test evidence. Discrete last-position/current-position overlap alone is insufficient.

### 4.4  Contact classification

| Type | Evidence of real impact | Damage rules |
| --- | --- | --- |
| Normal compression | Positive closing normal speed; contact impulse | Shield / crush work from normal contact |
| Tangential scrape | Persistent friction/sliding along another surface | Surface abrasion, shear and sparks, not spherical blast |
| Rotational strike | Tip contact speed from ω × r | Localized strike + resulting torque |
| Resting contact | No closing velocity, stable load | No repeated collision damage; structural support may be checked |
| Docked / landing gear | Authorized soft contact + correct system state | Support loads, reduce damaging impulse only where hardware qualifies |
| Initial overlap / teleport | No validated approach trajectory | Recovery only, no invented crash energy |

### 4.5  Angle and sliding

If a ship approaches a surface at speed v with incidence angle θ relative to the surface normal, normal speed is v cosθ and idealized normal energy scales with cos²θ. At 0°, 30°, 60°, and 90° the normal fractions are 100%, 75%, 25%, and 0%. A 90° grazing pass may still grind plating off through tangential friction; “0% normal energy” must never be interpreted as “nothing happens.”

## 05  Two-sided impulse and energy accounting

### 5.1  Shared contact, separate damaged ships

[PLANNED] Both A and B must receive equal-and-opposite contact forces/impulses in the physics model, while their crushed blocks and absorbed protective energy can be very different. A weaker Endeavour can lose its bow while a heavier Tempest suffers only surface armor damage without contradicting the third law. Equal force does NOT mean equal structural damage.

A single collision episode must own a stable event ID and a contact-patch plan for each participating ship. Both plans derive from the same source geometry and energy reservoir. Avoid independent “A hit B” and “B hit A” producers that can duplicate damage.

### 5.2  TWO conservation ledgers, not one made-up conversion

Physical-energy ledger (joules): track pre-contact kinetic energy, post-contact kinetic energy, shield mechanical work / returned energy, permanent hull deformation, frictional heating and unresolved residual. Game-damage ledger (EU): track energy committed to shields, polarization, armor/integrity and leftover. Map Joules → EU by an explicit tunable collision-energy scale and contact-local factors; this calibration must not create extra physical energy or be mistaken for real units.

```text
PHYSICAL (conceptual, joules):
E_pre = E_post + E_stored + W_crush_A + W_crush_B
              + W_friction + W_other_dissipation + E_accounting_error

GAME DAMAGE PER TARGET (EU):
D_target = D_shield_absorbed + D_polarization_absorbed
         + D_armor_and_integrity_spent + D_stopped + D_exit

DO NOT ADD shield bypass as a new energy term: it is a route label.
DO NOT DAMAGE a hull with the full pre-contact kinetic budget after
an elastic shield rebound has already returned that energy.
```

The existing EnergyAccount is exact in integer EU and already records shield absorbed, polarization absorbed, armor, toughness, stopped/leftover and personnel hit energy. For the new collision type, preserve analogous exact identities plus a separate higher-precision mechanical ledger, using stable saturation bounds and explicit rounding rules.

### 5.3  How is work apportioned between the ships?

Do not choose a permanent 50/50 or 80/20 formula solely from mass. Work partition emerges from which side deforms under common contact force, the compliance and failure load of its local layered structures, and which cells are actually crushed. An 80/20 split can illustrate an example, but cannot be a global implementation constant. Stronger capital armor yields less, so the Endeavour can consume most deformation work without a special-case ship name.

### 5.4  Prevent duplicate damage and double impulses

- Source collision event IDs include pair identities, epochs, contact episode and monotonic sequence; retries are idempotent.

- A sustained contact consumes only newly delivered incremental work or sliding distance, not the original approach energy on every tick.

- Repeated hits after genuine separation are new episodes; tiny numerical jitter is not.

- Two-sided plans are coordinated. An admission failure must not silently leave one side committed and the other side duplicated when retried.

- Only the physics backend or an explicitly approved single adapter integration owns physical impulses. Do not apply a second gameplay impulse on top of a VS collision that already applied one.

## 06  Defensive layers: shields and kinetic interaction

### 6.1  Required order and spatial truth

```text
Contact / incoming mechanical work
    -> outer shield contact / impulse response, if active and intersected
    -> if physically permitted past shield: exterior hull contact
    -> local powered polarization, if truly covered
    -> ablative / hull / capital armor layers
    -> structure and interior systems
    -> ship system consequences and replicated effects
```

Ships can have zero, one, or multiple energized defenses depending on loadout. Collision evaluation must look up the actual regions and actual charge, not infer a shield from a ship class or treat the entire ship as one battery.

### 6.2  Capital vs standard shield strengths

[BASELINE] A standard operational shield emitter contributes 1,000 nominal EU, light contributes 500, and capital contributes 4,000 under current default tuning. The local sector’s usable shield bank is determined by all operational emitters supporting that sector, actual remaining charge, power state and thermal/collapse rules. A shield may overcharge according to the actual configuration; light-only support cannot overcharge.

### 6.3  Shield-bubble contact between two ships [OPEN]

We discussed the Star Trek-style possibility that two live bubbles should collide and consume shield energy while resisting entry, with some collisions producing localized penetration rather than immediately switching the whole shield off. This is a major NEW mechanic; existing weapon shield interception does not by itself provide a physically rigid collision surface for ships.

- Proposed local contact policy: determine first shell-to-shell or hull-to-shell time of impact using both fields’ true transformed geometry.

- If the field can resist the measured contact, apply or accept the corresponding actual physics impulse and drain the local shield region. Preserve movement/energy accounting.

- If the field is overpowered, locally collapse/overload or permit passage; do not force full-bank failure unless the existing shield logic calls for it.

- A shield may be penetrated without the ship running out of every emitter’s energy. Strength is local and time-dependent.

- For direct hull contact reached after penetration, apply polarization/armor damage normally; an attacker already inside the target bubble follows inside-origin weapon rules.

- Two bubbles colliding need interactions for BOTH banks. Two ships touching shields should not always deal hull damage.

- When a shield is truly returning kinetic energy, the hull damage budget must reflect only what is not returned. A protective repulsion can still accelerate crew.

### 6.4  Distinguish three different events

| Event | Shield bank | Physical hull |
| --- | --- | --- |
| Weapon from outside bubble | Existing external intercept, charge drain and bypass | Only residual penetrates |
| Ship shell touches bubble | New kinetic contact response required | No damage unless physical entry/contact or propagated shock |
| Weapon fired from within target bubble | Existing inside-boundary policy | May strike hull without needing to pierce outer shell |

[DECIDED 2026-11-14, D-13] A ship body is subject to ADR-0022's frequency match curve as a weapon is: the bypass share weakens the face's barrier and the rest still drains it (ADR-0161 D2). It is not part of the first ground-impact build. Cloak/camouflage must not secretly turn a hull non-collidable. Existing cloak sacrifices shields and weapons, and collision rules must honor the actual resulting defense state.

## 07  Hull polarization and breach fields

### 7.1  Current polarization mechanics to reuse

[BASELINE] Hull-field emitters are Light/Standard/Capital with coverage radii 16/32/64 blocks, energy capacities 600/1,800/6,000 EU, and full-power regeneration rates 2/6/20 EU per tick. Section capacity is distributed over covered exterior cells and subject to per-cell stacking ceilings (4/6/8 EU by grade in the current formula). Charge and recovery are scaled by actual served power, console level, Helm shields pip, heat, and the hit-related regeneration pause/half-speed window.

The six-section shape MUST NOT be approximated as a whole-ship pool. An exterior cell without coverage has no polarization protection; adding 20 emitters on one side does not guarantee coverage of a distant unprotected side. Lost/destroyed emitters immediately reduce future capacity and may expose new portions of a hull.

### 7.2  Collision → local polarization interaction

- Only AFTER the collision reaches the outside hull, identify the genuine local exterior cells, hull section, and charge available to absorb contact damage.

- Deduct a bounded absorbable collision portion from that section without exceeding actual current charge. Uncovered or unpowered cells have zero absorption.

- When charge falls, thermal load and regeneration pause follow the existing hull-field system; no new magical collision-specific refills.

- An interior collision or blast behind the exterior does not consume exterior polarization if it never crosses the hull boundary.

- If polarization absorbs a collision’s hull work, that is a damage-ledger transfer. Mechanical kinetic response must be handled consistently and separately.

- Visible hit ripples travel from the correct energized surface; don't spawn an emitter-to-every-block animation per collision.

### 7.3  Emergency breach fields

[BASELINE] Hull-defense design includes fields that project from emitters and seal eligible holes, temporarily keeping atmosphere inside, under power/heat/cluster/budget limits. They are replacement-friendly, and the amended design treats them as non-physical for collision geometry. They should NOT be treated like 3,000-EU capital armor or an indestructible solid wall when a ship hits the hole.

For a collision-created hole, wait for committed hull removals, trigger the existing field formation/projection, seal eligible areas first, and apply the normal collapse/recovery rules if later damage overwhelms the field. Distinguish pressure sealing from physical impact resistance. Repaired blocks replace fields and remove the corresponding outstanding breach.

### 7.4  Fitted-ship distinction

The current reference fit includes polarization/containment hardware on Endeavour and Strake. Tempest and Cosco are not documented as having that upgrade in the initial hull-defense design. A scenario where Tempest has capital hull-field emitters is a proposed refit / configurable sandbox test. Do not silently change its production ship plan to make a collision example come true.

## 08  Material resistance and crush-front algorithm

### 8.1  Weapon EU and crushing are different physical questions

The existing MaterialProfile has integrity, toughness and armor class. For weapon hits, destroyCost(EU) = armorClass + toughness × integrity. Capital armor therefore costs 64 + 24×96 = 2,368 EU; ordinary hull costs 12 + 5×12 = 72 EU. This rightly demonstrates the stronger capital-class material in combat, but should not be directly equated to a realistic joules-to-block-crushing conversion.

[PROPOSED] Add physical characteristics to a separate MechanicalMaterialProfile or compatible extension: yield stress/load threshold, crush work per cell, shear work, tensile/structural capacity, friction factor, impact heat factor, plastic-deformation appearance levels, and connection/support class. Defaults can be derived deterministically from the current material catalog until individually tuned. Keep weapon and collision damage consistent at the block-integrity level, not forced into the same energy scale.

### 8.2  Proposed mechanical values are NOT finalized

| Material | Illustrative crush work per cell | Purpose |
| --- | --- | --- |
| Standard hull plate | 200 MJ | Weak comparative baseline |
| Capital hull plate | 600 MJ | ~3× standard for example balancing |
| Capital armor | 6,600 MJ | ~33× standard for example balancing |

These are illustrative calibration figures from our previous planning, not material science facts or existing code settings. They should NOT be copied as shipping tunings without realistic-looking results, performance measurements, and a scaling decision. These standalone values would imply implausibly large work for some small hulls unless the entire simulation is tuned to them.

### 8.3  Contact-driven crush propagation

The implemented B2 planning contract is described in [normal contact crush](contact-crush-planner.md).

- Acquire the initial contact manifold and nearest occupied cells for each ship, mapped in ship-local coordinates.

- Seed a bounded priority frontier by earliest physical contact and load concentration, not by arbitrary file order or alphabetical block type.

- At each contact cell, compute local stress/impulse and whether it reaches material yield; below threshold, retain elastic response or no permanent damage.

- If yielding, debit a bounded amount of deformation work, update sparse partial integrity, and emit a damage proposal. If a cell is destroyed, use the existing material remnant (including slag).

- Advance the crush frontier through genuinely exposed or connected geometry; stronger backing structure redistributes load and may change the contact patch.

- Damage may spread to structural neighbors and along supports by a bounded stress/shock pass, not magically through arbitrary empty rooms.

- Plan both ships, and stage authoritative commits. An overloaded server processes more steps later but does not fabricate fresh collision energy or skip unprocessed regions.

- After committing removals, invalidate local topology, field shell coverage, components and collision shape; handle changed mass/inertia through the established physics integration.

### 8.4  Contact patch weighting

Avoid distributing all energy into a single center block. For a contact patch i=1…N, propose normalized weights from penetration depth/overlap, normal loading and local compliance: w_i ≥ 0 and Σw_i = 1; initial share D_i = D_patch × w_i. Recompute as layers fail or energy advances. This is a bounded approximation: first-contact geometry drives the plan, not a full ship-volume finite-element mesh.

### 8.5  Layered armor examples and remnants

```text
Example outside-in sequence (only where those blocks exist):
Ablative (48 EU to destroy) -> remnant slag (10 EU)
Hull plate (72 EU) -> air
Belt armor (520 EU) -> air
Spall liner (12 EU) -> air
Structural rib / components -> affected only if actually reached

Capital ship example:
Capital hull plate (212 EU) and/or capital armor (2,368 EU)
Capital armor -> slag, then more work must clear that slag
Actual order is sampled from the built ship, not hardcoded.
```

Strength is per block and per direction. A 3-block-deep capital armor belt can resist more than a 1-block exposed panel. Canopy glass, unsupported trim, nacelles and thin extremities naturally become weak points, while a solid keel and stiff ribs redistribute loads.

### 8.6  Grazing, abrasion, shear, and stress waves

Sliding contacts should spend the tangential-work budget along cells encountered in order. High friction can grind surface plates, spark and heat the surface; glancing impacts should not cut a spherical hole. The shock-wave approximation propagates some explicitly allocated mechanical work via an indexed structural graph or bounded neighborhood. Do NOT add an independent unbounded “shock damage bonus”: it must draw from the same physical/converted event budget and respect damping, distance, supports and material differences.

## 09  Structural integrity, deformation and fragmentation

### 9.1  Permanent deformation before destruction

[PROPOSED] Distinguish: intact / strained (no persistent damage) / dented (partial integrity) / critically crushed / removed or remnant. Visual dent stages can be client-only overlays or block-state/texture variants keyed to authoritative damage; do not require geometry-mesh deformation for the first version. When a block survives, its recorded partial integrity persists until properly repaired.

### 9.2  Local structural support and load paths

Use structural rib, keel, bulkhead and framework roles to decide how contact load is shared through a bounded local adjacency graph. An unsupported nacelle strut is much easier to shear off than a reinforced hull core, even if the exterior block is the same type. Support/attachment topology should influence where failure propagates, while avoiding a whole-capital-hull graph solve during every collision.

### 9.3  Structural break-off versus true independent fragments

[BASELINE] Current VS observations do not guarantee that deleting joining blocks generates new independent ship IDs. Phase one should break the blocks and compute disconnected status as a bounded observation; disconnected solids might remain associated with their original physics body until specifically handled. The game must not promise physically free-flying debris by default.

[ADVANCED / OPEN] True fragmentation needs partition selection, block ownership migration, new physics body creation, mass/inertia calculation, preserved component/crew state, collision shapes, server/client identities, save/reload behavior, spawn limits, repair/salvage ownership, and exact multi-ship transactions. Detaching a 100,000-block segment is a major standalone subsystem. A temporary cosmetic fragment VFX is acceptable only if it cannot mislead gameplay collision or repairs.

### 9.4  Momentum feedback when blocks disappear

After damage, the body’s mass and center of mass may change. The existing adapter must be the sole source of truth for new mass/inertia. Recomputing mid-physics-step from mutable blocks risks discontinuity; apply through a verified tick boundary. Ensure a disappearing bow does not artificially inject forward speed, teleport the ship or repeat its original collision work.

## 10  Collision types and terrain

### 10.1  Ship against terrain

[PLANNED] Ground impact uses the same collision-normal speed and material solver, but terrain is normally a stationary body. Endeavour reference mass 2,499,300 kg at vertical speeds 5, 10, 30, 100 and 1,000 m/s gives 31.2 MJ, 125.0 MJ, 1.125 GJ, 12.4965 GJ and 1.24965 TJ respectively before rebound/damping. These are energetic upper-context values for a stationary ground collision, not guaranteed block damage.

| Vertical speed | Reference impact KE | Target gameplay feel |
| --- | --- | --- |
| 5 m/s | 31.24 MJ | Normal supported landing or small bump |
| 10 m/s | 124.97 MJ | Hard landing; gear/stress dependent |
| 30 m/s | 1.125 GJ | Possible support/landing-gear failure |
| 100 m/s | 12.50 GJ | Major localized crushing likely without protection |
| 1,000 m/s | 1.250 TJ | Potentially catastrophic; CCD, cap and persistence stress |

### 10.2  Landing gear, rest, and docking

- Landing gear must have a real load/contact qualification: built, placed, powered if needed, in correct pose, and rated for the force. It redistributes contact rather than making the entire ship invulnerable.

- A ship at rest on a pad does not repeatedly consume its full gravity/speed budget as crash damage each tick.

- Docking fixtures and correctly established ship attachments get controlled-contact tolerance and collision filtering where required; malicious high-speed dock engagement is not an invulnerability exploit.

- Hard landings that overwhelm gear can crush the gear before structural hull cells. Add warnings, alarms and damaged-gear repair obligations.

- Unloading/loading the chunk beneath a docked hull must never be interpreted as a fresh crash or a new contact episode.

### 10.3  Ship vs ship, ship vs station, and chain reactions

Handle moving/moving, moving/anchored, head-on, offset, rotating, parallel scrape, stern impacts, station/drydock fixtures and contacts involving three ships. A falling wreck may strike another ship, but chain effects consume each new verified contact’s available energy and remain rate-limited.

### 10.4  Asteroids, debris, and environment

[PROPOSED] Extend the contact witness contract to asteroids, rigid debris, ordinary world blocks and stations. Environmental material hardness and protected-region policy determine whether world terrain can break. Do not destroy Bedrock/claimed blocks or bypass server protection just because the ship carries huge energy. The world collision should remain physical even when damage to a protected target is denied.

### 10.5  Atmosphere, fluids, buoyancy and gravity

A ground or underwater impact can open compartments, change local atmosphere/pressure and possibly admit water if corresponding systems exist. Environmental drag and buoyancy remain physics-backend responsibilities; collision damage should not invent a second independent gravity or drag model. Artificial gravity and crew inertia should react to ship motion and power state through their own systems.

## 11  Systems, crew and environmental cascades

### 11.1  Every consequence must be causally connected

[PLANNED] A collision should change other systems via the actual committed physical results. The already-existing damage fan-out updates component discovery, power, atmosphere, shields, sensors, propulsion and station displays from exact changed regions. Extend this mechanism rather than writing collision-specific side paths that can get out of sync.

| Consequence | Trigger | Required behavior |
| --- | --- | --- |
| Power outage | Committed conduit/relay/generator destruction | Recompute affected powered networks; actual loss of power |
| Loss of shields | Emitter/relay destruction, collapse or power loss | Recalculate supported local shield banks |
| Loss of polarization | Hull-field emitter damage, coverage loss, power/heat | Recompute exterior coverage/capacity and visual state |
| Propulsion degradation | Broken main engine, thruster, attachment or supply | Change available thrust/torque; do not guess a velocity cut |
| Atmosphere breach | Boundary hull cells genuinely removed | Open affected compartment to surroundings; pressure flow |
| Emergency containment | Eligible exposed hole with working emitter | Project and form bounded breach field; consume power |
| Fire/reactor/coolant | Destroyed relevant hardware or real stress threshold | Follow existing heat/reactor/fire consequences; no scripted explosion |
| Sensors/comms/helm | Destroyed equipment, supply or supporting topology | Reduce or lose actual capability |
| Repair work | Committed damaged blocks/systems | Generate accurate tasks for surviving state |
| Crew effects | Verified acceleration, local structural shock or exposure | Evaluate dampeners/protection and crew state |

### 11.2  Inertial dampeners and crew injuries [PROPOSED]

A major new idea in the discussion: crew can suffer even if armor is not pierced. A shield might physically decelerate or rebound an entire ship, leading to acceleration that is transmitted to the crew. Inertial dampeners (if implemented) should reduce effective experienced acceleration based on their real power, grade, integrity, placement and available output. We have not confirmed a finished inertial-dampener simulation in this repo; treat as an integration requirement and independent feature if absent.

Use a time-window/impulse-based response rather than direct “1000 m/s means crew dies.” Check occupant world-to-ship motion, effective acceleration/jerk, restraint or seated state, compartment shock, and exposure; tune thresholds for playable results. A captain in a chair, an unrestrained standing player and a floating person should not necessarily get identical effects. Each player’s damage is server-authoritative and should not be applied twice from the same collision episode.

### 11.3  Structural shock without breach [PROPOSED]

Shock can damage vulnerable mounted equipment even if all armor blocks remain present. Allocate a real portion of collision work to a bounded propagating structural-shock model, with attenuation by distance, connection strength and compartment isolation. A hit to a nacelle pylon can damage attached systems before the ship’s outer core is penetrated. Shield-induced deceleration may cause some ship-wide inertia but not free unlimited hull damage.

### 11.4  Emergency damage-control and operational chain reaction

Example causal sequence: forward shield overloaded → covered hull polarization drained → exposed ablative/structural ribs damaged → conduit severed → emitters lose power → polarization weakens further → interior breach vents atmosphere → powered containment field seals the exposed gap → damaged crew/equipment requires repair. Every arrow is conditional on existing committed component and topology evidence. A breach field may preserve pressure while the missing plating still requires rebuilding.

### 11.5  Crew, pressure, fire and secondary impacts

- Local player injuries and knockback must follow actual world/ship acceleration and server-approved body response; avoid teleports or unexplained positional snaps.

- Reactors, volatile materials and fuel systems can propose secondaries only when destroyed or destabilized by an existing rule; a collision is not automatically a massive explosion.

- Pressure changes and decompression should be calculated by existing atmosphere systems after hull removal, with fields correctly sealing eligible cells.

- Pieces flying off should not generate infinite collision chains. Debris must be real bounded entities or visual-only, never ambiguous hybrids.

- Crew-facing UI should distinguish “shield impact,” “polarization depleted,” “external hull crushed,” “internal breach,” and “support disconnected.”

## 12  VFX, audio, HUD and control interfaces

### 12.1  Make it visually obvious which layer is taking the hit

Prioritize contact clarity: shields flare at the actual interception location; polarization ripples across the covered hull, not every interior block; damaged armor shows dents and scorching; actual destroyed blocks reveal a hole with sparks, debris and pressure loss. The spectacle should be synchronized to authoritative event state and never require spawning a particle effect for every affected block.

### 12.2  Effect taxonomy

| Effect | When | Optimization |
| --- | --- | --- |
| Large shield flare | Bubble contact with energy transfer | One event seed; scaled dome/ripple |
| Hull-field shimmer | Polarized exterior section absorbs | Section-level GPU effect, emitter-linked animation |
| Scrape sparks | Tangential friction and surface damage | Sample along bounded contact path |
| Armor dents/cracks | Persisting partial integrity damage | Material-specific decal or state bands |
| Holes, smoke, sparks | Committed block/component damage | Chunk-batched VFX and limited emitters |
| Bridge shake/audio | Experienced acceleration and local impact | Client distance/crew weighting; accessibility sliders |
| Debris | Real removed blocks / approved fragment event | Capped visual particles; no unbounded physics entities |
| Breach-field sweep | Actual containment event | Emitter-to-hole animation and spread; one cluster state |

### 12.3  Station/HUD diagnostics

- Captain/helm: collision warning, closing speed, impact side, shields, maneuvering loss, estimated structural condition. Do not show tactical sensor knowledge the station does not have.

- Engineering: actual damaged power paths, emitters, engines, heat and structural components. Loss-of-power warnings follow real topology.

- Damage Control: location-accurate hull breaches, partial integrity, compartment pressure, containment coverage, prioritized repair tasks.

- Tactical: local shield and armor status and target reports only within existing authorized scan/disclosure rules.

- Master Systems Display hologram: server-informed damage regions and broken components, without requiring every block to be streamed each frame.

- Logs/diagnostics: collision ID, two ship IDs, contact normal, relative speed, dissipated energy, shield field spend, block changes, partition findings and latency.

### 12.4  Sound, feel and accessibility

Audio should respond to contact intensity and material: low structural groan for slow load, grinding scrape for side rub, shield crackle for energy interception, major metal-impact transients for heavy crushing, and sealed-room muffling. Screen shake should be proportional to actual crew experienced impulse, configurable, and not interpreted as proof of damage. No VFX should trigger on rolled-back or protected/no-op plans except a clearly non-destructive contact cue.

### 12.5  Client rendering performance

The existing hull polarization animation has previously been observed to suffer severe FPS drops and incomplete coverage on larger hulls (including Tempest/Bastion-scale tests). The collision VFX must not amplify this problem. Use one event seed per spatial cluster, GPU-friendly interpolation, render-distance budgets, pooled particles, and bounded per-frame reconstruction; rendering should not be proportional to every block on a capital hull.

## 13  Detailed Endeavour–Tempest examples

### 13.1  Shared input

| Quantity | Reference value |
| --- | --- |
| Endeavour mass m_E | 2,499,300 kg |
| Tempest mass m_T | 251,000,000 kg |
| Mass ratio m_T / m_E | 100.4281 |
| Endeavour initial speed | 1,000 m/s toward Tempest |
| Tempest initial speed | 0 m/s |
| Relative speed | 1,000 m/s |
| Reduced mass μ | 2,474,658.904 kg |
| Ideal normal kinetic energy | 1,237,329,452,192 J ≈ 1.2373 TJ |
| TNT energy comparison | 295.7 tons of TNT energy equivalent |

The formula above assumes head-on contact with negligible rotation and does not specify restitution or how much work shields/hull actually consume. The ships’ in-game material state and charge cannot be inferred from the mass alone.

### 13.2  End-state example: perfectly inelastic head-on contact

```text
v_f = (m_E * 1000 + m_T * 0) / (m_E + m_T)
v_f ≈ 9.8592 m/s
```

This is the shared final velocity if the two bodies somehow remain together in a perfectly inelastic centerline impact. It illustrates the mass imbalance; real VS ships should react, separate/rotate, deform or rebound. It must NOT be used as a literal flight controller command or an automatic final speed.

### 13.3  Head-on crash with different defenses

| Victim setup | Expected qualitative result | What must be sampled |
| --- | --- | --- |
| Endeavour standard hull, shields down, polarization down | Bow crushes much more readily; interior threatened | Actual standard plates/ribs and loss of charge |
| Endeavour shields/field charged | Potential early mitigation, still limited by local capacity | Local face charge, field coverage, true kinetic resistance |
| Tempest capital armor, shields down | Localized heavy armor resists, may dent, slag and fail under extreme work | Actual armor layers and support |
| Tempest charged capital-grade shield region | Very substantial local outer interception potential | Operational emitter grades / face charge / collapse |
| Hypothetically polarized Tempest refit | Adds another real exterior layer before armor | Explicit hardware placement, field coverage and per-cell limits |

A catastrophic 1,000 m/s crash is energetic enough to justify catastrophic destruction of the much smaller ship in a plausible calibrated model, but “the Endeavour is completely gone” or “Tempest only loses 37 armor blocks” is NOT a physical prediction without a validated mechanics model and ship geometry. Do not hardcode those counts.

### 13.4  Illustrative 80/20 work split — not an algorithm

If an arbitrary example allocates 80% of the 1.2373 TJ relative energy to Endeavour deformation and 20% to Tempest: Endeavour ≈ 989.9 GJ and Tempest ≈ 247.5 GJ. This makes the intended asymmetry easy to visualize. The model must instead derive both sides’ deformation from material compliance, contact geometry and the actual physics response. Those values are illustrative only and the split does not follow directly from the mass ratio.

### 13.5  Shield/polarization/armor 8,000-EU game example

```text
Illustrative collision-derived EU hit budget = 8,000
Shield face actually absorbs               - 2,000
Covered hull polarization actually absorbs - 1,200
Energy budget reaching actual hull         = 4,800 EU
```

If a simplistic single contact patch divides 4,800 EU evenly over 20 capital armor cells, each cell receives 240 EU. In the current combat material calculation, 64 EU is armor class and 24 EU removes one integrity point, so floor((240−64)/24) = 7 integrity points removed out of 96 per fresh armor block (assuming the engine applies the full amount per cell). No one cell is destroyed. For ordinary 72-EU hull plate, the same 240-EU per-cell input can defeat a fresh block and spend energy on whatever actually lies behind it. The final collision crushing geometry needs its own mechanical profile; this is merely an energy-accounting illustration.

### 13.6  Impact angles and nacelle strikes

At the same 1,000 m/s centerline closing speed, 60° off the surface normal leaves 500 m/s normal speed and one-quarter of the head-on normal energy if contact effective mass is unchanged. But 866 m/s tangential speed may cause long scrape damage. A spinning Tempest nacelle can strike a stationary Endeavour because local velocity includes ω×r. A damage solver that samples only mass and linear speed would miss both phenomena.

### 13.7  Ground-speed reference for Endeavour

At 30 m/s vertical speed, m_E × v²/2 = 1.1247 GJ, while at 100 m/s it is 12.4965 GJ and at 1,000 m/s it is 1.24965 TJ. Actual crushing depends on normal deformation work, surface stiffness, stance, landing gear, restitution, and current defenses. A full-speed deep-space collision and a downward crash onto Bedrock must not produce identical terrain mutation.

## 14  API contracts, pipeline and tick phases

### 14.1  New boundaries, existing engine

[PROPOSED] Introduce collision-domain records (CollisionWitness, CollisionEpisode, ImpactPhysicsLedger, ContactPatch, CrushPlan, CollisionOutcome) in model/domain modules, an adapter-owned physics witness provider, and a new contact-geometry damage entry point. Avoid importing Valkyrien Skies directly into gameplay-domain code. Reuse live ShipStatePort snapshots, spatial ship/world contact indexes, and the existing DamageEngine and ShipBlockPort atomic commit path.

```text
Physics adapter / VS (physics thread only)
    | immutable collision witness / bounded snapshots
    v
P1 ingest -> validate frames, identity and contact episode
    v
P7 collision solver -> shield contact -> field -> crush fronts
    |    -> coordinated bounded per-ship damage plan
    v
P8 authoritative commit -> rollback-safe block/component/field state
    |    -> topology, power, atmosphere and repair invalidation
    v
P10 publish/persist/replicate -> client VFX, alerts and inspect logs
```

### 14.2  Proposed records

```text
CollisionWitness(
  dimension, bodyA, bodyB_or_world, physicsStep, sourceTimestamp,
  frameA, frameB, contactManifold, normal, preContactVelocities,
  angularVelocities, optionalBackendImpulse, confidence)
CollisionEpisode(
  stableId, participants, firstContact, lastContact,
  separationState, workAlreadyAccounted, impactFrameBindings)
ContactPatch(
  ship, localCells[], worldCentroid, normal, patchArea,
  crushFrontier, remainingMechanicalWork, remainingDamageEU)
CollisionOutcome(
  episodeId, impulseDisposition, physicalEnergyLedger,
  perShipDamageLedger, committedRegions, pendingWork,
  shieldEvents, fieldEvents, consequences, diagnostics)
```

### 14.3  Source-of-truth and admission rules

- Only game-thread P7 can plan damage from immutable physics witness and authoritative live ship state. Clients never send “impact energy” as truth.

- Validate ship identity/epoch, dimension, frames, non-finite numeric input, origin, protection, and hit ownership before modifying blocks.

- Compute local shield and polarization interactions from current state. Commit after revalidating revisions, not stale cache values.

- All block changes use admitted BlockMutationPlan / ShipBlockPort in legal commit phase; never call Minecraft setBlock from an arbitrary callback.

- Use a causeRef/collision ID and monotonic sequence to dedupe/retry; persistence must not replay the crash after restart.

- Transform first-contact geometry to target ship-local space. If a commit is deferred and the ship moves, the crash must not suddenly strike an unrelated world coordinate.

- Shields, fields, blocks and components must not leak partially committed results if a later step fails. Two-ship coordination must be designed explicitly.

### 14.4  How to coordinate both participants

Existing damage admission/commit is strongly transactional per target but not automatically atomic across two separate ships. Consider: (A) transactionally preflight both ships and commit under one global collision coordinator, with full rollback where safe; or (B) durable collision-saga state with exact once-per-ship consumption, committed acknowledgments, and deterministic reconciliation on restart. A naive “submit A, then submit B” call is insufficient for an exact shared energy ledger. Choose one after tests establish concurrency and lifecycle behavior.

### 14.5  Avoid contradictory shell mechanics

Existing DamageRequest and shield-boundary ingress are designed for weapons and blasts; a ship-body collision is not just a long ray from the ship’s center. Add a distinct collision producer/geometry without weakening protection rules. For shield-to-shield contact, use actual shield bounds, not hull AABBs with a fixed margin. Treat projectile/TNT boundary rules as compatible yet separate from rigid ship-body contact physics.

### 14.6  Recovery from wrong or missing physics states

Do not treat a teleported ship, a clock discontinuity, a sleeping/waking backend, an unloaded physics view, a transient solid overlap, or an intentional ship assembly as a kinetic ram. These cases need explicit classifications and bounded recovery. During server initialization/rehydration, reconstruct past episode IDs before enabling new authoritative collision damage.

## 15  Performance, replication, persistence and safety

### 15.1  The actual scale problem

Tempest is approximately 243,709 blocks; the larger Cosco-class hull is documented around 1.18 million blocks. Their bounding boxes contain far more air cells than occupied blocks. Full hull/volume scans during a crash or each frame are unacceptable. A contact at a tiny nacelle tip must cost roughly the occupied geometry in and around that tip, not the full bounding-box volume.

### 15.2  Existing work budgets to honor

[BASELINE] The damage budget has per-tier commit and single-plan limits. Current DamageBudget: S 64/96 mutation units, L 192/384, M 320/640, FLEET 256/512. Default DamageConfig scans up to 1,024 cells per hit, maximum scan ceiling 20,000, and defaults to eight resolves per ship per tick, with server-level caps. A catastrophic impact cannot demand 10,000 changed blocks in one synchronous plan without redesigning the budget path.

| Performance feature | Plan |
| --- | --- |
| Broad phase | Spatial ship index + terrain occupancy; no full ship pair product |
| Surface cache | Maintain chunk/section-level hull occupancy and exterior surfaces via incremental invalidations |
| Contact manifold | Bounded patch sampling; coalesce duplicate close contact points |
| Crush work queue | Deterministic priority frontier, incremental tokens, explicit exhaustion/defer |
| Persistence | Durably hold remaining collision work and last consumed episode watermark |
| Rendering | Cluster events; cap particles, hull-field waves and debris |
| Network | Send authoritative deltas and compact event seeds, not entire hull snapshots |
| Profiling | Track p50/p95/p99 costs and 20-TPS health on real Tempest and Cosco fixtures |

### 15.3  Incremental work without free energy

If a single impact has 4,000 potential affected cells but the per-tick budget processes 200, store the unspent work and deterministically schedule later slices. The already-debited shield charge and initial momentum must NOT be charged again on the next tick. A pending contact frontier remains anchored to original ship-local geometry and must be reconciled if newly damaged structure changes before it is processed. Cancellation on ship removal/unload needs an explicit terminal state and never silently mints excess energy.

### 15.4  Multiplayer

- One server-authoritative event produces the committed ship-block and shield/polarization deltas; clients only interpolate effects.

- Different clients with varying FPS and rendering distance must arrive at identical physical and damage state.

- An outside viewer sees only permitted shield/hull information, while crew consoles receive appropriately scoped diagnostics.

- Client VFX seed carries event ID, local anchor, orientation, grade/intensity and timing. Rendering failure must not alter gameplay.

- Cross-dimension contacts are rejected. Joining late must reconstruct current damaged cells and live containment status, without re-playing old impact blasts as fresh damage.

- Networking must cap per-packet payloads and prioritize gameplay state over decorative debris.

### 15.5  Security and gameplay safety

- All world damage still passes permission/protection and anti-grief policy; an impact source must not bypass zone restrictions.

- Player-crafted structures and foreign modded blocks use safe catalog fallback. Protected cells cannot be removed through a secondary physical path.

- No exploits through per-frame repeated contact, client-supplied hit energy, forged body IDs, infinite field recharge, docking invulnerability, or block replacement races.

- No new chunk loading just to resolve a distant crash; residency refusal is explicit and durable, not treated as air.

- No cross-thread block access or mutation from physics callbacks; use immutable, bounded handoff.

- Safe handling for server shutdown during P7/P8, duplicate deliveries, reordered physics samples and disappearing participants.

- Configurable block/terrain-destruction policy separate from ship-vs-ship damage policy.

### 15.6  Operational observability

Add counters for: candidate pairs, CCD sweeps, contact patches, episodes started/ended, rejected invalid witnesses, impulse duplicate attempts, physical/EU ledger mismatch, per-layer absorbed energy, consumed/pending crush work, sampled/mutated cells, topology invalidations, queued incident depth, time spent per phase, TPS, tick budget deferrals, renderer event count, and replay/idempotency outcomes. An inspector should link each collision ID to its committed results on both ships.

## 16  Verification and acceptance matrix

### 16.1  Pure calculation golden tests

| Test | Minimum pass condition |
| --- | --- |
| Reduced mass, 1,000 m/s | μ ≈ 2,474,658.904 kg; E ≈ 1.23732945×10^12 J |
| Momentum example | Perfectly inelastic centerline model ≈ 9.8592 m/s |
| Speed squared | 10× speed = 100× normal kinetic energy with same contact mass |
| Angles | 0/30/60/90° normal fractions 1/.75/.25/0 |
| Off-center rotation | Stationary COM with nonzero ω×r can cause valid local impact |
| Conservation ledger | Every exact EU/joule term reconciles without double counting bypass |
| Full vs partial material integrity | Correct spend, persistence, remnant and follow-up |
| Shared event deduplication | Multiple observations of same contact do not multiply energy |

### 16.2  Gameplay and backend witness cases

- Endeavour at 0, 5, 10, 30, 100, 300 and 1,000 m/s into flat terrain; controlled landing gear versus unprotected hull.

- Endeavour into Tempest bow, starboard, dorsal, nacelle, and narrow pylon; stationary and moving-away Tempest.

- Head-on both moving; tangent/grazing; rotating tip strike; off-center torque; two simultaneous contact patches.

- Active shield / empty shield / overcharged shield / failed emitter / power loss; section-specific bubble contact; inside-bubble weapons.

- Polarization full / half / zero / uncovered exterior / overheated / destroyed emitter / stacking cap / hull section edge.

- Standard hull, capital hull, heavy capital armor, layered belt, slag remnant, canopy glass, structural rib and unsupported trim.

- Initial overlap, join/rejoin, teleport, load/unload, stale physics frame, dimension mismatch, client prediction disagreement.

- Buffered burst: 1, 10, 100 parallel contacts; three-ship chain; sustained scraping vs second impact after separation.

- One collision that damages 10,000 blocks in stages; no main-thread scan of the entire Tempest or infinite queue.

- Crash/restart/replay during P7, partial P8 refusal, A-ship commit before B-ship fault, save/load damaged topology.

- Actual atmosphere breach and repair, projected field formed, power conduit lost, engine disabled, component health updated.

- Crew seated/standing/unrestrained; effective dampener power variations; no repeated crew damage while resting.

### 16.3  Qualitative player-experience acceptance

- Small ship is visibly easier to crush than a heavily armored capital ship under controlled comparable conditions.

- Fully shielded vs depleted shield and polarized vs unpolarized runs visibly differ, with local charge amounts matching server reads.

- Glancing impacts scrape; head-on rams compress; landing gear protects a genuinely safe touchdown; resting ships remain stable.

- If an actual breach opens, the correct compartment loses air unless a functioning field seals it.

- If a reactor or conduit fails, its associated subsystem changes as expected; no cosmetic “damage” without gameplay state.

- After a severe impact, the damage-control hologram and repair tasks agree with actual broken blocks.

- High-speed hits do not pass through without first-contact analysis, and slow collisions do not generate spurious nuclear-scale damage.

- With collision VFX enabled, large-hull FPS remains within an empirically set regression budget compared with the same collision with VFX off.

### 16.4  Benchmarks and proof artifacts

Collect reproducible dedicated-server evidence: versioned build/commit/backend, JVM flags, scenario seed, ship placements, all relevant loads/charge states, per-step collision witnesses, damage ledger, block-diff checksum, performance profile, client recording and test results. Keep separate data for server TPS and client FPS. Verify at least Endeavour, Strake, Tempest and Cosco-sized fixtures before any “capital ready” claim.

## 17  Delivery phases and engineering difficulty

### 17.1  Staged implementation plan

| Phase | Deliverable | Difficulty | Exit gate |
| --- | --- | --- | --- |
| P0 — physics research | Verified VS backend contact witness and CCD feasibility | 8/10 | Real test fixture proves normal/time/contact info |
| P1 — pure model | Rigid-body math, energy ledger, material schema and golden tests | 5/10 | All reference numbers and invariants pass |
| P2 — ground impact MVP | Stationary terrain crash → bounded, real block damage | 7/10 | Ground speeds, landing and rest regression pass |
| P3 — ship pair impacts | Paired event identity, contact geometry, two-sided crush | 9/10 | Two-ship atomic/replay and multiplayer tests pass |
| P4 — defensive surfaces | Localized kinetic shields + polarization + armor | 9/10 | Actual charge and geometry drive outcomes |
| P5 — ship cascades | Crew/shock, structural damage, breaches, repair/alerts | 8/10 | Component and environmental effects match commits |
| P6 — presentation | Visual damage, shield/polarization ripple, sound, hologram | 7/10 | Clear feedback without big-ship FPS regressions |
| P7 — scale hardening | High-speed CCD, fleet bursts, persistence, security | 9/10 | Tempest/Cosco stress evidence, no duplication |
| Future — fragmentation | Real detached independent moving hull pieces | 10/10 | Separate architecture and ownership test program |

These are relative engineering-complexity assessments, not promises of elapsed time or claims that the feature is currently implemented. The critical path is real contact data and energy/impulse correctness. A ground-impact MVP is possible before genuine shield-shell collisions or full fragmentation.

### 17.2  Development rules for a coding agent

- Inspect actual code in the repository branch rather than trusting spec assumptions or inventing APIs.

- Start with a short implementation proposal showing exact files/interfaces to change, dependencies, known unknowns and verification commands.

- Write failing physics/material/energy accounting tests before implementation; preserve existing weapons and shields.

- Implement one phase at a time; never combine backend contact hooks, global refactors and a new renderer in one unreviewed change.

- Run complete relevant gradle checks and reproducible live-server collision tests; capture server and client evidence.

- Refuse unsupported “quick fix” hacks: raw setBlock, fake new VS ship split events, whole-hull scanning, arbitrary 80/20 damage, or energy that can be spent twice.

- Use the named code and ADR references in Appendix C as starting points. If a code contract differs, report it with the tested actual behavior.

### 17.3  Dependencies

The system depends on working ship residency/frame transforms, physics bridge, DamageEngine, material catalog, ShipBlockPort mutations, shield/interception, hull field and shell coverage, component/topology, power, atmosphere, repair and replication. Shield-to-shield kinetic interaction and inertial dampeners may require new domain subsystems. Fragmentation absolutely requires an independent design and proof of supported VS ownership semantics.

## 18  Risks, unresolved choices and recommendations

Owner answers of 2026-11-14 (issue #658). The owner's exact words, the evidence each row waits on and the issues it blocks are in the [decision register](collision-owner-decisions.md); contract changes are [ADR-0161](../decisions/0161-collision-owner-decisions.md). Where this table and the register differ, the register wins.

| ID | Decision / risk | Original planning default | Owner's answer |
| --- | --- | --- | --- |
| [D-01](collision-owner-decisions.md#d-01) | Model fidelity: actual stress analysis vs practical voxel model | Bounded energy/work + local load paths, not FEM | ANSWERED: energy budget, not FEM |
| [D-02](collision-owner-decisions.md#d-02) | Physics source: VS real contact impulses available? | Verify in P0; no guessing | ANSWERED: own sweep checked by the measured response, engine contacts optional (ADR-0166) |
| [D-03](collision-owner-decisions.md#d-03) | CCD for 1,000 m/s hulls | Swept contact witness; fail safe until proven | ANSWERED: promise only what is measured |
| [D-04](collision-owner-decisions.md#d-04) | Shield bubble contact behavior | Local repulsion/overload/penetration; still OPEN | ANSWERED: barrier until overload, at all speeds (ADR-0161 D1) |
| [D-05](collision-owner-decisions.md#d-05) | Two-body transaction consistency | Stable shared episode ID, explicit coordinator | ANSWERED: one explicit coordinator (ADR-0161 D7) |
| [D-06](collision-owner-decisions.md#d-06) | Joules-to-EU collision scaling | Separate configurable calibration, not 1:1 | ANSWERED: one configurable rate, separate from weapons, never 1:1; value DEFERRED to A7 #660 / B1 #648 |
| [D-07](collision-owner-decisions.md#d-07) | Armor crush-work data | Separate mechanical profiles; examples non-shipping | DEFERRED to B1 #648's profiles |
| [D-08](collision-owner-decisions.md#d-08) | Resting/docking safe thresholds | Stable load is non-damaging; gear qualification | ANSWERED: both gear rating and speed |
| [D-09](collision-owner-decisions.md#d-09) | Crew inertial dampeners | Propose actual power-limited mitigation; confirm existing support | ANSWERED: crew feel what powered dampers cannot absorb (ADR-0161 D6) |
| [D-10](collision-owner-decisions.md#d-10) | World terrain destruction and claims | Disabled or protected by explicit world policy initially | ANSWERED: terrain breaks everywhere except protected claims, match arenas and unbreakable blocks (ADR-0161 D5) |
| [D-11](collision-owner-decisions.md#d-11) | True independent hull fragments | Out of initial build; later subsystem | ANSWERED: out of this epic |
| [D-12](collision-owner-decisions.md#d-12) | Massive queued crash vs changing body geometry | Durable incremental local frontier + per-episode work ledger | ANSWERED: keep working over ticks, durably, within one budget |
| [D-13](collision-owner-decisions.md#d-13) | Shields for frequency matching kinetic bodies | No frequency-based penetration initially; undecided | ANSWERED: partial, on ADR-0022's weapon curve (ADR-0161 D2) |
| [D-14](collision-owner-decisions.md#d-14) | Tempest hull field fitting | Do not install by assumption; hypothetical refit only | ANSWERED: no, sandbox refit only |
| [D-15](collision-owner-decisions.md#d-15) | Collision consequence priority | Committed block loss → topology → existing systems | ANSWERED: yes |
| [D-16](collision-owner-decisions.md#d-16) | Nullstar/weapon overlap | Share defenses and event infrastructure; separate source geometry | ANSWERED: share infrastructure, own geometry |
| [D-17](collision-owner-decisions.md#d-17) | Ramming attribution, claims, sides and ownership | (not in the original plan) | ANSWERED: survival rams damage what a weapon could, credited to the rammer; protection respected (ADR-0161 D4) |
| [D-18](collision-owner-decisions.md#d-18) | Collision damage default for servers, dimensions, matches | (not in the original plan; epic said off by default) | ANSWERED: on for survival, off in Fleet Battle (ADR-0161 D3) |
| [D-19](collision-owner-decisions.md#d-19) | Vanilla blocks built into a hull | (not in the original plan) | ANSWERED: crush by vanilla hardness |

### 18.1  Recommended minimum satisfying first milestone

A verified server-side ground-impact contact witness, normal-speed/effective-mass math, dynamic material-specific damage to a small real surface patch, committed block changes and no resting-contact damage. It must pass deterministic tests and basic protected-world/security gates. Do not mark the entire crash system “done” until two-sided shielding, polarization, high-speed tunneling, and capital-hull performance have been validated.

### 18.2  Highest-impact open choice

Should two energized ship shield bubbles act as physical force barriers that prevent ship bodies from approaching until local overload or collapse? We discussed the concept positively, but it remains a design decision because it changes VS collision integration, impulse accounting, multiplayer prediction, and whether ships can fly through a shield at low/high speeds. The spec proposes this behavior but does not treat it as already built or finalized.

**Answered 2026-11-14 (D-04):** yes. Energized bubbles resist ship bodies at all speeds until the face overloads or collapses, and a matched frequency weakens the barrier on ADR-0022's curve (D-13). Both are design direction, not built; see ADR-0161 D1 and D2.

## 19  Final design checklist / definition of done

- ☐ A real contact event is detected reliably for ship/world, ship/ship and fast rotating contacts.

- ☐ Both bodies’ pre-contact kinematics, mass and inertia are sampled coherently, with zero/invalid states handled.

- ☐ Normal impulse, normal dissipative work, sliding work and final motion are accounted without double-charging.

- ☐ Shield interception is based on the correct bubble and local charged section, never a guessed universal shield.

- ☐ Polarization absorbs only where actual powered coverage exists; stacking/capacity/heat and regeneration persist.

- ☐ Existing block materials and partial integrity are respected, and capital armor retains its relative resilience.

- ☐ Layered crush fronts remove/replace the real blocks, with correct remnant and downstream topology updates.

- ☐ Damaged components, power, propulsion, pressure, containment and repair state remain internally consistent.

- ☐ Collision-induced crew effects and inertial mitigation are tied to actual acceleration/shock, not simply ship speed.

- ☐ Scraping, grounding, docking and resting cases have appropriately distinct behavior.

- ☐ High-speed CCD avoids tunneling and prevents teleport/overlap from becoming phantom impacts.

- ☐ All work remains bounded with no scan of every block and no unlimited particles or physics debris.

- ☐ Retries, rollback, load/restart, pair coordination and same-contact deduplication preserve exact results.

- ☐ Clients render committed effects and correct hologram feedback; server remains sole gameplay authority.

- ☐ Independent moving fragmentation is explicitly absent until a verified separate design is implemented.

- ☐ Dedicated server and real client provide recorded Tempest/Cosco stress benchmarks and multiplayer evidence.

> **Design principle:** Definition of complete: a collision changes motion, layered defenses and the actual ship in a causally correct, deterministic, multiplayer-safe, performant manner — never by subtracting arbitrary global HP.

## Appendix A  Equations and accounting ledger

| Symbol | Meaning / units |
| --- | --- |
| m_A, m_B | Body mass, kg |
| v_A, v_B | World center-of-mass velocity, m/s |
| ω_A, ω_B | World angular velocity, rad/s |
| r_A, r_B | Contact offset from center of mass, m |
| n | Unit contact normal (B → A) |
| u | Positive closing normal speed, m/s |
| μ | Reduced translational mass, kg |
| m_eff | Effective contact mass incl. rotational inertia, kg |
| E_n | Potential relative normal kinetic energy, J |
| J_n | Normal impulse, N·s |
| e | Effective restitution coefficient, dimensionless |
| W_crush | Mechanical deformation work, J |
| EU | Voidcraft abstract game energy; NOT joules |
| A_s / A_p | Shield / polarization absorbed EU |

```text
vA_contact = vA + omegaA x rA
vB_contact = vB + omegaB x rB
u  = max(0, -(vA_contact - vB_contact) . n)
mu = mA*mB/(mA+mB)
1/m_eff = 1/mA + 1/mB
        + (rA x n) . I_A^-1 (rA x n)
        + (rB x n) . I_B^-1 (rB x n)
E_n = 0.5 * m_eff * u^2
J_n_ideal = (1 + e) * m_eff * u
Delta_E_normal_ideal = 0.5 * m_eff * u^2 * (1 - e^2)
F_avg ~= J/dt;  P_avg ~= F_avg / A_patch
E_normal(theta) ~= E_head_on * cos(theta)^2
MaterialDestroyEU = ArmorClass + Integrity * Toughness

Collision-game hit (EU):
D_original = D_shield_absorbed + D_field_absorbed + D_hull
D_hull = D_armorSpent + D_toughnessSpent
       + D_stopped + D_exit + D_otherValidAbsorption
BypassedEU is an annotation of where energy traveled, not an extra addend.
Each participant has one target-specific EU ledger;
one SHARED physics event controls total real mechanical work.
```

The idealized formulas assume rigid contact, a single normal and stable bodies. Multiple simultaneous patches, physical shielding, plastic deformation, friction, continuing forces and damping require an actual consistent solver. No formula alone predicts an exact block destruction count without calibration and current ship geometry.

## Appendix B  Pseudocode and event schema

Illustrative design pseudocode only. Do not treat this as compilable Java or a bypass of the existing damage-protection, tick-phase, and component registries.

```text
onPhysicsResult(immutableWitness):
  if invalidEpochOrDimension(witness): reject
  episode = identifyOrContinueEpisode(witness)
  if noNewWorkSinceLastStep(episode): return
  contact = validateSweptFirstContact(witness)
  if missingOrUntrusted(contact): safeDeferOrRefuse()

P7_resolve(episode):
  motion = computeContactKinematics(contact)
  work = deriveWorkFromActualBackendMotionOrApprovedSolver(motion)
  if work <= threshold: emitNonDamageContactOnly(); return
  for localContactPatch in contact.patches:
      shieldPlan = planLocalKineticShieldResponse(patch, work)
      if shieldPlan.preventsHullContact: continue
      polarPlan = planFieldIfHullReached(patch, remainingWork)
      crushA, crushB = planCoupledMaterialWork(patch, remainingWork)
      boundAndPersistRemainingWork(episode, crushA, crushB)
  pairPlan = preflightCoordinatedDamageTransaction(episode)

P8_commit(pairPlan):
  validateParticipantsAndRevisions()
  commitOrReconcileShieldFieldBlockComponentChanges(pairPlan)
  advanceEpisodeWatermarkExactlyOnce()
  publishExactDirtyRegionsForExistingSystems()

P10_publish():
  persistPendingWorkAndOutcome()
  replicateCompactVfxAndDamageDeltas()
  updateCrewFacingStationsAndDiagnostics()
```

### Appendix B.1  Failure and recovery states

| State | Interpretation | Allowed action |
| --- | --- | --- |
| OBSERVED | Physics indicates a possible contact | Gather coherent witness; no damage yet |
| VALIDATED | Real contact/approach is established | Calculate work and local geometry |
| PLANNED | Defense/crush work reserved, revisions bound | Stage for commit; no client “final” yet |
| PARTIALLY_PENDING | Bounded queue has unspent work | Persist and continue; never recharge original work |
| COMMITTED | This slice of real changes is durable | Fan-out topology and publish VFX |
| DEFERRED | Residency/budget/revision prevents safe commit | Preserve episode, revalidate |
| CANCELLED | Participant retired or invalid identity | Explicit terminal accounting; no phantom damage |
| CLOSED | Bodies separated, all work resolved | Dedup within closing horizon; allow new future collision |

## Appendix C  Sources, repository paths and glossary

### C.1  Primary reference material

The values, constraints and designs were compiled from the user’s November 5–7, 2026 Voidcraft collision planning and confirmed portions of the connected private repository K2-Rocket-Apps/voidcraft-prime, develop branch. Source paths are listed to support a coding agent. The exact repository HEAD may change after this document; always recheck before implementing.

*Ship physics observations: modules/voidcraft-model/src/main/java/dev/voidcraft/model/ship/ShipKinematics.java*

*Ship physics bridge: modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/ship/ShipPhysicsPort.java*

*Ship state interface: modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/ship/ShipStatePort.java*

*Authoritative block mutations: modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/ship/ShipBlockPort.java*

*Damage ingress geometry: modules/voidcraft-model/src/main/java/dev/voidcraft/model/damage/DamageRequest.java*

*Damage kinds: modules/voidcraft-model/src/main/java/dev/voidcraft/model/damage/DamageKind.java*

*Authoritative damage engine: modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/damage/DamageEngine.java*

*Materials, armor, hull: modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/damage/ProductionMaterialCatalog.java*

*Material calculation: modules/voidcraft-model/src/main/java/dev/voidcraft/model/damage/MaterialProfile.java*

*Energy conservation: modules/voidcraft-model/src/main/java/dev/voidcraft/model/damage/EnergyAccount.java*

*Shield tuning: modules/voidcraft-model/src/main/java/dev/voidcraft/model/shield/ShieldTuning.java*

*Graded shield emitters: modules/voidcraft-model/src/main/java/dev/voidcraft/model/shield/ShieldEmitterSupport.java*

*Hull-field tuning: modules/voidcraft-model/src/main/java/dev/voidcraft/model/hullfield/HullFieldTuning.java*

*Polarization math: modules/voidcraft-model/src/main/java/dev/voidcraft/model/hullfield/PolarizationMath.java*

*Damage config/budgets: modules/voidcraft-model/src/main/java/dev/voidcraft/model/damage/DamageConfig.java*

*Damage mutation tier caps: modules/voidcraft-model/src/main/java/dev/voidcraft/model/damage/DamageBudget.java*

*Kinetic/backend baseline: docs/decisions/0001-toolchain-vs-physics-baseline.md*

*VS lifecycle and split observations: docs/decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md*

*Physics cadence: docs/decisions/0011-force-torque-cadence-and-backend-policy.md*

*Damage pipeline/partition visits: docs/decisions/0020-authoritative-damage-pipeline.md*

*Transactional damage: docs/decisions/0027-authoritative-production-damage-engine.md*

*Shield boundary: docs/decisions/0064-generalized-shield-damage-boundary.md*

*Bubble/TNT and world contact: docs/decisions/0108-shield-contact-and-world-block-impacts.md*

*Hull polarization, breach fields and cloak: docs/decisions/0148-hull-polarization-breach-fields-and-cloaking.md*

*Hull defense user-facing behavior: docs/hull-defense.md*

*Component grade system: docs/component-classes.md*

*Tempest capital ship specs: docs/uss-tempest.md*

*For the private GitHub repository, inspect the corresponding path at https://github.com/K2-Rocket-Apps/voidcraft-prime/tree/develop . This reference is source provenance, not a claim that a public reader can access the private code.*

### C.2  Short glossary

| Term | Definition |
| --- | --- |
| Contact episode | One sustained physical collision from validated approach to separation |
| Contact patch | Localized surface region where a collision exerts stress/work |
| CCD | Continuous collision detection to avoid tunneling between discrete samples |
| Crush frontier | Bounded set of geometry cells where impact penetration is advancing |
| EU | Voidcraft abstract damage/shield energy unit, not a joule |
| Local sector | Forward, aft, port, starboard, dorsal or ventral protection region |
| Partial integrity | Persisted damage of a block that has not yet been destroyed |
| Topology invalidation | Exact changed-region event notifying interconnected ship systems |
| P1 / P7 / P8 | Physics ingestion / interaction resolution / atomic gameplay commit |
| Reduced mass | Mass of equivalent two-body centerline relative motion |
| Effective mass | Contact-direction equivalent inertia including rotation |
| Restitution | Degree of rebound in a simplified collision response |
| VS | Valkyrien Skies, the existing rigid-body physics engine |

## Appendix D  Coding-agent handoff brief

> **Design principle:** START WITH PLANNING/RESEARCH. DO NOT IMPLEMENT THE ENTIRE SYSTEM FROM THIS BRIEF IN ONE CHANGE.

You are working in K2-Rocket-Apps/voidcraft-prime (develop). Read this master collision design document in full. Independently verify actual VS APIs and existing damage/defense code. The goal is authoritative physics-based localized hull damage for ground and ship collisions, respecting mass, relative contact velocity, rotation, angle, contact patch, operational shield regions, true hull-field coverage/charge, distinct mechanical armor properties, block remnants, topology, and downstream gameplay systems. Never implement a global HP surrogate, arbitrary damage multiplier, whole-hull scan per tick, fake independent VS fragmentation, or client-trusted hit energy.

Your FIRST deliverable is a short engineering assessment, not code: (1) current contact-event APIs and actual backend behavior, (2) minimal compatible collision witness interface, (3) two-body physics/EU conservation accounting, (4) proposed mechanical material schema, (5) protected authoritative paired-damage transaction strategy, (6) test fixture outline for Endeavour/Tempest and ground impacts, (7) effects on existing shield/hull-field pipeline, (8) performance constraints and phase-scoped implementation plan. Explicitly distinguish confirmed existing behavior from features that do not exist and from owner decisions not yet made.

The first implementation candidate, only when explicitly approved: physics instrumentation + deterministic pure collision model + ground crash MVP. Preserve and verify every existing weapon, shield, polarization, atmosphere, power, repair, station, and multiplayer behavior. Use exact bounded causal dirty regions and existing block mutation interfaces, and supply proof from real game/runtime testing.

---

**Review note:** Physics/contact API feasibility, kinetic-shield impulses, crush-work calibration, and cross-ship transaction semantics remain open until verified by dedicated development issues. Do not implement those assumptions as established behavior.
