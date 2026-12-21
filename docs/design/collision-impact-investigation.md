# Why the Endeavour loses its nose fittings and keeps flying

Investigation against `develop` at `2b3aef32e50e5af8c5310711d639b42d26adb317`.
[Range measurements and reproduction](../../verification/endeavour-collisions/README.md) ·
[Epic #643](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/643) ·
[Master plan](collision-destruction-master-plan.md) · [Decisions](collision-owner-decisions.md)

## Finding

**The crush model runs out of geometry long before it runs out of work.** The server reproduced
the problem with two stock Endeavours, each 2,516,200 kg, shields down and polarization off. From
5 through 300 m/s closing, each lost the same two components and no structure behind them. The bow
narrows to a forward camera and a mount at local z=26. Each costs 1.6 MJ. The collision took exactly
one layer and emergency containment replaced both openings. A forward helm command still achieved
10 MN per ship. No global conversion factor can extend a list of two cells.

At ±15 m/s the selected normal solve authorized 566,052,250 J. P7 quoted 3,200,000 J per ship and
reported “A passed through”. P8 committed those shares in one slice. At separation 559,652,250 J
remained pending, zero reserved, zero released, zero accounting error. The two hulls together consumed only 1.13%.
At ±30 m/s there was 2.264 GJ. At ±150 m/s there was 56.605 GJ. Both pairs spent the same
6.4 MJ. The existing 30 m/s Endeavour into stationary Strake control also passed its judge with
two cells each and 913,648,687 J retained. It checks that both sides commit. A flat curve passes.

Against 16 m of stone in the overworld the 30 m/s launch hit at 29.418 m/s normal and 5.798 m/s
tangential. The normal solve gave 1,069,328,553 J and slide added 17,012,333 J. Of 24,819,050 J
spent, only 3.2 MJ opened cells. Shock spent 21,619,050 J on five power conduits and a shield emitter,
costing them 33 health points in total. The ship rebounded at −8.74 m/s along the approach axis.
At 287.177 m/s, 2.080 GJ was released at the cap and 99.959 GJ remained pending. The ship lost
the same tip. Even at **exactly** 300 m/s into stone in space, 113.193 GJ produced only 3.2 MJ of
cell loss and 37.333 MJ of shock. Only two components reached zero. This isolates the limit from
drag and gravity. These are scripted launches in live Minecraft against controlled solid faces.
A natural mountain, manual piloting, two simultaneous modded views and subjective feel remain to be tested.

### Where the curve goes flat

1. **The server saw the approach.** The adapter publishes immutable physics steps. P1 drains them and P3
   sweeps resident occupied shapes. [`CollisionWitnessTracker.admit`][CollisionWitnessTracker] uses the swept pre-contact point
   velocity including spin, then checks the response separately. In the 30 m/s pair trace, ship A's
   axial speed at pre-step 422 was +15, still +15 at pre-response step 423, then −4.477 at step 424.
   The solver used 30 m/s closing. Substituting a later game-tick velocity would make it worse.
   The response already occurred before P7. The bare crash drivers never command the rigid-body bounce.
2. **The detector's evidence is richer than the damage input.** A group can have 128 patches. The episode
   keeps up to eight anchors and selects the largest authorized solve, avoiding a sum of independent
   whole-body energies. Each driver then measures just that witness. [`GroundContactColumns`][GroundContactColumns] and
   [`ShipContactColumns`][ShipContactColumns] test a fixed 3×3 plane, at most one clipped piece per seed, translating by one
   1/60 s step. At 30 m/s that's 0.5 m. [`ContactFootprint.measure`][ContactFootprint] returns the chord to the exit of
   **one opposing box** at the translated plane. This is neither accumulated compression nor an estimate
   of how far a backed load will propagate. At 100 and 300 m/s the translation spans 1.67 and 5 m.
   The two point probes can land on a different cell or in air. A contact may then have no usable footprint.
3. **Only that short chord can fail.** [`ContactPatch.trace`][ContactPatch] clips its walk to the supplied depth.
   [`ContactCrushPlanner`][ContactCrushPlanner] can pay for multiple layers, partial integrity and remnants in constructed
   patches, but live axial columns usually contain one layer. The pressure estimate is effective mass
   times normal speed divided by step time and sampled area, capped at 2 GPa. The clean 30 m/s pair
   measured 1.822 m² and 1.243 GPa. The 30 m/s cliff sampled just 1.15 × 10⁻⁸ m² and hit the cap.
   The wall in space sampled 0.732 m². All three removed the same cells. A tiny intersection can
   raise pressure to the ceiling while restricting which cells can receive work.
   Even the strongest standard materials yield at far lower pressures. [`LocalSupport`][LocalSupport] reads up to three
   backing and four lateral cells and can multiply yield by up to four. It cannot grow the patch.
4. **The two drivers strand work differently.** [`ShipCrashDriver.start`][ShipCrashDriver] quotes up to eight layers once.
   [`CoupledCrushFront.split`][CoupledCrushFront] ends when either list runs out. A passed-through quote means the list
   ended, even when the actual bows are dozens of metres long. The driver marks the episode finished
   after the quoted shares end. [`GroundCrashDriver`][GroundCrashDriver] starts with the pending balance less the shock
   reserve but finishes a terminal front as well. The normal quote and shock can draw from total pending,
   including slide credit. The scrape path checks both remaining slide and total pending. The balance
   closes, but spending on the wrong mode is possible. Separate the two before expanding the front.
   No background job turns leftover normal work into a wider front.
   [`ContactEpisodeBook`][ContactEpisodeBook] releases idle pending work as EXPIRED after 1,200 ticks without progress, or cancels it on retirement. Retained in the log does
   **not** mean VS gave that energy back to the ship. It also does not prove all that energy was
   dissipated and available to spend.
5. **A second limit would appear after extending the geometry.** The surface index sees a silent
   damage mutation through a commit observer and publishes its revision later. `Cursor.afterCommit`
   requires exactly the next revision after a block edit. The ground driver can wait for publication.
   The pair driver's `adopt` removes the cursor on a missing revision or an exception. A stale pair
   restarts by remeasuring the original, potentially absent, exterior. Both drivers can finish on a zero-spend
   nonterminal plan. Air-only advances and nonresident reads need explicit handling. This is a code-path
   risk, distinct from the measured one-slice saturation.
6. **The test range also had a blind spot.** `LiveDamageHull` commits silently until the transaction
   succeeds. `VsCollisionBodies` used only ordinary structure events for its whole-hull census. The first
   measurement showed an unchanged 2,436 blocks even as VS mass fell from 2,516,200 to 2,514,202 kg
   and P8 reported two removals. The instrumented range now invalidates those cells from the successful
   damage observer and records component strikes, depth and work separately. The count **still** read 2,436.
   The defense inspector showed the shell shrink from 1,722 to 1,720 cells and a stable two-cell
   containment field at 900/900 using 16 W. Component records remained at 375 with two health values
   falling from 100 to zero. Neither count alone measures destruction.

## Energy and safety boundaries

* [`ContactMath`][ContactMath] calculates normal energy as half the effective normal mass times squared closing speed.
  Effective mass includes inverse mass and rotational compliance at the contact lever arms. Glancing slip
  belongs to shear. The live witness overload supplies a derived impulse for checking, **no**
  `ContactObservation`, and the book calls it with restitution zero. The traces say IDEAL_ONLY.
  The general solver's measured-loss ceiling does not run on that path. The reaction test detects
  contact, it does not measure the available deformation work. [ADR-0166](../decisions/0166-engine-contact-feasibility.md)
  documents unknown engine drag and the failures at extreme speeds. Never apply the ideal impulse again.
  The clean 30 m/s pair went from 566.145 MJ to 50.436 MJ of translational energy across the
  witness window. Post-impact angular speed was 0.0648 rad/s per craft. Assigning the entire ideal
  566.052 MJ to crushing would exceed even that translational loss. Full attribution needs inertia
  and external work for this same interval.
* [`MechanicalWork`][MechanicalWork] debits intact fractions in whole joules after dynamic yield. The production table
  prices machinery at 1.6 MJ, a plate at 4 MJ, a rib at 6.5 MJ, belt armor at 20 MJ and capital armor
  at 80 MJ plus the remnant. At 566 MJ even an ideal all-plate allocation could pay for only 141
  pristine plates across both hulls. This is an upper bound, never a destruction target.
  [ADR-0175](../decisions/0175-mechanical-hull-materials.md) gives game balance values, not industrial
  measurements. The mechanical plan already fixes integrity when [`MechanicalToGameEnergy`][MechanicalToGameEnergy] converts
  the **spent** work at 1 EU/1,000 J by default. In the reproduction that was 3,200 EU per hull.
  Changing this rate would affect shield economics without fixing the missing geometry. A zero-EU
  remainder from integer rounding is distinct from unused mechanical work.
* The 100 GJ episode ceiling cannot explain 566 MJ. It can matter at 300 m/s against a wall.
  Exceeding it releases EPISODE_CAP. Full pending slots (8 per ship, 64 server default) release
  BACKPRESSURE. Neither is a time slice. At most four episodes per driver are planned per tick,
  with 256 scans and 64 mutation units per side per slice, and at most 256 traced cells per patch
  by default. Support, setup quotes, revalidation, shock, topology and journal IO add costs outside
  those counters. The first failing pair did not hit a slice limit. `ContactSliceCoordinator` reserves
  both sides under one cause. A rollback can retry. After one side commits a refused peer cannot replay it.
  Persistent ledgers and journal receipts alone do not store the transient diagnostic witness, split or
  cursor required to resume a partially crushed bow after reboot.
  In the first 416-tick window containing the 300 m/s pair, the collision timer reported p95 1.4595 ms
  and maximum 101.8761 ms. This includes startup. It does not isolate the impact tick or measure
  total server time. Four mutation units per side at impact says little about catastrophic throughput.
* The witness admits closing speed up to 300 m/s for pairs and axial terrain with two full backing
  cells, otherwise terrain is limited to 30 m/s. Unavailable, unsupported, stale and contradictory
  evidence must remain visible. A missed witness is different from a witnessed crash that cost zero.
  The 0.35 m/s response floor and authorized contacts matter. Spawn/pad and clamp support has a
  10 m/s tolerance, aligned docking has 5 m/s and transient recovery 12 m/s, each with its own scope
  and expiry. These are not a general safe landing policy. Ground classification by itself grants
  no material protection. The space wall removed both fittings at 2 m/s with negligible slip.
  The 2 m/s pair cost 1.24 MJ per hull without opening a cell. D-08 explicitly calls for a safe
  touchdown threshold, raised by rated gear. A bare wall strike is a useful check on vulnerable
  fittings and cannot qualify a landing.
* With kinetic shields enabled, `VoidcraftBootstrap` checks a held ship pair, while terrain bypasses
  the bubble. With that feature disabled, [`DamageEngine.contactDefenseUp`][DamageEngine] can block on any charged
  face. Any positive hull polarization still gates a hull globally, and the pair driver stops both
  participants on either veto. There is no local field debit in these CONTACT plans. The bare pair
  committed, ruling out a defense veto in that run. Shock currently reserves 2% by default only for
  ground, travels through occupied neighbors (eight steps, 256 cells, eight strikes) and cannot kill
  a component outright. Direct removal can. Test actual power allocation after each crash.
* [`CollisionCueBook`][CollisionCueBook] uses spent work per slice. Bands start at 0, 1, 10 and 100 MJ. The first pair
  reached MODERATE on both hulls even at 100 m/s. Cues carry local anchors, use a bounded queue
  and packets, and share the spark budget. [`CollisionSoundPlan`][CollisionSoundPlan] chooses metal hits, groans, thuds and
  scrapes by band and listener. Private shake follows the post-damper crew jolt and accessibility settings.
  The alert feed coalesces HULL_CRUSHED. The collisionVfx enum is absent from IMPLEMENTED despite
  the cue path being wired. The batch with the cliff runs offered and drained 13 cues
  with no queue drops.
  The protocol player had no mod channel and received zero. The old inspector said “no landed collision
  consumer” even after successful commits. It now shows generated impact and slide work separately.
  In the [client repeat](../../verification/endeavour-collisions/client.log.txt), 5 and 100 m/s
  ship impacts both yielded one MODERATE sound per ship and eight particles per bow. At 30 m/s the
  wall selected HEAVY with a landing thud even on a vertical face in space. The audio log says ARMOR
  for the tip. `CollisionAudioClient.material` guesses from client-side blocks at or behind the anchor
  after impact. Carry the original surface material and ground classification through the bounded cue
  instead. Keep the explicit landing sound for a real touchdown.
  [Prior audio evidence](../../verification/collision-audio/README.md) checks sound submissions with
  null output. It cannot establish what someone on the bridge hears.

## Epic review and implementation sequence

The epic body is a historical dependency map. At review, #644–651, #658–664, #666, #669,
#672, #676, #679 and #681–684 were closed. Closing comments on #651 and #669 explicitly say
there was no further live Minecraft run. Their prerequisites include open work. #668 has a real
journal and #670 has policy code despite both being open. #677 has local support and #685 has alerts,
both partial. Remaining open work includes #665 gear, #667 terrain, #671 simultaneous contacts,
#673–675 defenses, #678 disconnected sections, #680 cascades, #686–691 acceptance and #737 controls.
The [owner register](collision-owner-decisions.md) governs. D-12 requires durable multi-tick work,
D-15 requires topology before downstream effects, D-11 excludes independent fragment bodies.
The [collision reference](../collisions.md) describes the deployed one-step algorithm. Its pass-through
condition needs revision. Keep the server, VS adapter, material model, single coordinator, receipts and
replication boundary. Extend the work limit and patch lifecycle first. Recalibrate material values last.

Proposed next issue under #643 — **Bound deformation work from the witnessed velocity change**.
Start in shadow mode. Save the observed ceiling beside the ideal one in the inspector and reproduce
the matrix with unchanged block hashes. For every unmeasurable window emit the missing input or
ambiguity, without silently promoting estimates to measured work. This is the prerequisite for
turning on wider crushing. Develop the load-path and persistence work against small deterministic
fixtures in parallel with measurement. Keep the live geometry switch off until both are ready.

### 1. Establish the acceptance range first (#659, #662, #688)

Keep both real Endeavours, the raised start, actual default gates and explicit shield stand-down.
Archive the raw pre-step, pre-response and post-step, selected witness and refusal reason, real
contact time, per-side mutations and strikes, queue drain time, final field coverage, power graph and
commanded/achieved thrust. Track air, remnant, temporary seal and lost component separately. Check
both relative speed and per-craft speed. Reject a run that first hit the pad, clipped a launch freeze,
dropped observations or never achieved the requested approach. Keep failed cases as diagnostics.
Add a filmed bridge and external pass, piloted launches and a natural mountain route once the
reproducible flat-face comparison is established. Run stock, thin and backed walls with the same aim.

### 2. Constrain usable work before enlarging any footprint (#646, #647, #666, #671)

* Capture pre/post translational and rotational kinetic energy for the same participants and time
  window. Transform model inertia consistently. Carry applied wrench, gravity and one-shot impulse
  work with the witness. Reuse the existing observed solver path when the window is attributable.
  Track unmeasured losses explicitly. Retain ideal energy for comparison. Do not infer lost energy
  from an impulse magnitude alone, a later mass reduction, a launch discontinuity or a solver spike.
* Cap assigned normal plus shear work by the nonnegative observed loss after accounting for external
  work and already paid defenses. Cap normal independently by the effective normal energy. Avoid
  debiting a shield twice if the pre-step already includes its response. For an ambiguous pile-up,
  constrain all patch/partner shares by the common participants' loss, never sum per-point solves.
  Check Galilean invariance, off-axis spin, equal masses, a fixed wall, rebound, acceleration during
  impact and unavailable observations. Require exact integer ledger closure on every tick.
* Keep separation and the no-new-work-on-recontact rule. Add a small-load elastic regime before
  permanent wear with stable supports and valid docking grants taking precedence. Fit it from
  touchdown and nudge trials, normal speed, supported contact area and gear capacity. Verify a
  2 m/s contact separately from a 5 m/s bare impact and an authorized 5 m/s dock. Never use total
  velocity for a glancing encounter.

### 3. Replace the single chord with an evolving interface (#649, #651, #669, #677)

* Retain bounded co-temporal, co-facing occupied seeds in local coordinates on both bodies. Deduplicate
  cell pairs, union clipped areas, partition by local connected region, and keep a deterministic cursor
  over overflow. Preserve the original anchor through later surface revisions. Sample swept intervals
  through occupied backing instead of two endpoints. Do not increase the 3×3 radius blindly.
* Separate actual intrusion from transmitted structural loading in an ADR amendment to the
  [B2 contract](contact-crush-planner.md). Use the shape intersections to establish initial contact.
  Estimate compression using shared residual work and local force–displacement curves, with per-layer
  yield and integrated crush work from the real materials. As a layer fails, test newly exposed
  inward cells against the opposing profile, and transfer loads along face-connected backing and
  lateral supports. Widen on the actual taper. The Endeavour goes from a narrow tip at local z=26
  to nine cells across by z=20. A fixed axial ray misses those shoulders. A rib can spread or divert
  load. An air gap transmits no structural stress. Only measured occupied intrusion can cross a void.
* Recompute common force, loaded area and the two resistance quotes after each paid wave. Allocate a
  single integer budget by compliance, keeping protective barriers rigid. A finite lookahead ending
  requests the next page. Only verified exit from material, a resisting front, exhausted work or
  explicit refusal ends propagation. Pay for surviving integrity and slag before cells behind them.
  Test hollow and solid bows, slopes, thin appendages, mixed armor, asymmetric mass, impulse reversal
  and rotated contacts. Validate against a deterministic unbounded reference in small fixtures.

### 4. Make deferred work executable and recoverable (#647, #668, #687, #690)

* Persist the two local fronts, the current wave's allocations and index, visited ownership, residual
  normal and slide shares, pending shock, profile/calibration version and last acknowledged cause.
  Keep the journal's P7 reservation and P8 settlement. Publish the next frontier only on acknowledgement.
  Advance scan-only cursors without charging a slice. On delayed surface publication wait, then rebind
  or recheck occlusion against a newer revision. Quarantine unknown epochs. Ensure rollback, partial
  peer refusal, repair, unload, restart and disabled gates never replay damage.
* Round-robin active episodes across per-ship and global limits. Charge quote reads, support neighbors,
  empty spans, topology, revalidation, journal writes and replication as well as mutations. Page large
  work rather than dropping it, and distinguish physical residual, policy release, resource refusal
  and unserviceable work in diagnostics. Do not expire progressing or deliberately queued work.
  Compare 2-unit and ordinary slices through final block hashes, strikes and joules. Fault-inject
  before/after each side's commit, persistence and restart. Profile p50/p95/p99/max whole ticks,
  collision phase, IO, heap, network and drain latency on Endeavour, capital and fleet runs. The
  50 ms server tick includes all other simulation. Container timing cannot qualify the R710.

### 5. Calibrate and verify the consequences (#667, #672–676, #679–685)

Use the existing material ratios as the starting hypothesis. Sweep measured profiles only after the
flat curve is gone. Compare paired identical ships, a heavier backed ship, armor substitutions,
shield overload and partial coverage, and identical oblique approaches. Spend local charged face,
then powered polarization, then armor and machinery. Keep the terrain sink explicit until protected
world deformation is implemented. Pay both ships' connected shock from their respective shares.
Follow real component discovery, isolation, atmosphere, lift, propulsion, crew and repair through
settled topology. Verify a missing forward component cannot function just because its record persists.

Coalesce impact onset per episode for sound and visual severity, then emit bounded spatial updates
for later failures. Retain private damper-based shake and accessibility, stealth and observer limits.
Compare two clients, late join and reconnect, including sound counts, jitter, visibility and saved
holes. If substantial crushing still looks like a bounce, measure backend response separately before
considering any adapter intervention. The initial fix should never add a second stopping impulse.

### Release criteria

Require repeatable safe rest, landings and docking. At 30 m/s bare head-on, expect visible local
penetration beyond the two fittings, meaningful damage to the nose behind them and consistent
paired work. At 50–100 m/s expect broader and deeper failures on the same geometry until material
runs out. At the supported high end require a section-scale loss or a quantified physical explanation
for retained functionality. A 300 m/s run without a verified hit is a failed scenario. Compare speed
series by energy partition, penetration maps, functional tests and film, never by class-specific quotas.
Require multiplayer consistency, restart equivalence, budget invariance and owner playtest before
#691 sign-off. Each stage needs its own review, tests and rollback switch under the existing gates.

[CollisionWitnessTracker]: ../../modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/collision/CollisionWitnessTracker.java
[GroundContactColumns]: ../../modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/collision/GroundContactColumns.java
[ShipContactColumns]: ../../modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/collision/ShipContactColumns.java
[ContactFootprint]: ../../modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/collision/ContactFootprint.java
[ContactPatch]: ../../modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/collision/ContactPatch.java
[ContactCrushPlanner]: ../../modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/collision/ContactCrushPlanner.java
[ShipCrashDriver]: ../../modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/collision/ShipCrashDriver.java
[CoupledCrushFront]: ../../modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/collision/CoupledCrushFront.java
[GroundCrashDriver]: ../../modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/collision/GroundCrashDriver.java
[ContactEpisodeBook]: ../../modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/collision/ContactEpisodeBook.java
[ContactMath]: ../../modules/voidcraft-model/src/main/java/dev/voidcraft/model/collision/ContactMath.java
[MechanicalWork]: ../../modules/voidcraft-model/src/main/java/dev/voidcraft/model/collision/MechanicalWork.java
[DamageEngine]: ../../modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/damage/DamageEngine.java
[CollisionCueBook]: ../../modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/collision/CollisionCueBook.java
[CollisionSoundPlan]: ../../modules/voidcraft-client/src/main/java/dev/voidcraft/client/collision/CollisionSoundPlan.java
[LocalSupport]: ../../modules/voidcraft-domain/src/main/java/dev/voidcraft/domain/collision/LocalSupport.java
[MechanicalToGameEnergy]: ../../modules/voidcraft-model/src/main/java/dev/voidcraft/model/collision/MechanicalToGameEnergy.java
