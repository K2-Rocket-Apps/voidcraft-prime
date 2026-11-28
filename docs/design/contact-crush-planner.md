# B2 normal contact crush

This is the planning contract for [#649](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/649).
See the [master plan](collision-destruction-master-plan.md#08--material-resistance-and-crush-front-algorithm)
and [owner decision D-16](collision-owner-decisions.md#d-16).

## Geometry and pressure

The game-thread caller starts with A2's validated opening witness and A4's admitted patch anchor. The witness
supplies the target incarnation, inward normal, closing velocity, angular contribution to each body's contact-point
velocity, and first-contact ship frame. The caller supplies a measured compression pose, resident collision shape
pieces and a normal pressure in Pa from the mechanics layer. A point witness alone does not establish a contact
area, normal pressure or permissible penetration depth.

Use A2's occupied-section broad phase to choose local candidates. `ContactFootprint.measure` clips each
candidate contact plane against both oriented collision boxes. It returns the area and centroid of their
intersection and the length of occupied intruder geometry along the normal through that centroid. The producer
partitions the manifold into disjoint columns before capture. A candidate outside the local envelope, a duplicate
voxel path, or a footprint above the configured A7 cell cap is refused at capture. The caller can partition an
oversized manifold and keep the same episode work available for later admission.

`ContactPatch.capture` maps the footprint back into the first-contact frame and traces each column only as far
as the measured intrusion. The representative chord is a voxel-scale approximation of how the patch compresses.
At each cell the chord must overlap an actual resident collision shape. An uncovered cell or a hollow stretch can
be crossed only within that measured chord and only after the prior barrier leaves an opening.
Collisionless fittings contribute no mechanical work. Shape contributions outside a block's own voxel are clipped
at the voxel boundary by this planner.

The A8 index confirms exterior seeds and current local occupancy. A revision stamp is constant-time and changes on
structural edits and index reincarnation. Every examined cell consumes a scan unit, including air. The resident
material port returns bounded native collision boxes and refuses missing data. A protection verdict is required
from the server caller for each sampled cell. Stale, protected, unreadable and wrong-incarnation slices propose
zero changes and leave all the slice's work available.

## Work and layer ordering

One wave examines the current head of every eligible column. Rank is first contact fraction, descending
load weight, then ship-local x, y and z. Weight is contact area times measured compression depth times the
support multiplier supplied by D1. The default multiplier is one. Integer cumulative shares apportion the complete
wave pool exactly, with rounding error below one joule per allocation before integrity quantization. The contact
pressure for a cell is the measured patch pressure applied over its column's area. A capped slice preserves the
wave allocation and position, so smaller slices produce the same result as a wide wave with equivalent commits.

B1's `MechanicalCellDamage` applies yield and permanent work to the live integrity point count. Unaffordable
points remain intact and a yielded, damaged survivor receives its exact partial integrity. A rigid or below-yield
head holds its column. The next wave reapportions any unspent work among eligible heads. A remnant keeps its
column at the same cell until the next slice samples and pays for that remnant. Weapon EU values supply no prices
to this calculation. Normal work and tangential work are reported independently and B2 leaves tangential work
available for C9.

The frontier uses the same hold-and-confirm rule as `NullstarFrontier`. That frontier's radius, air flood,
weapon EU, terrain semantics and confirmation data differ from contact columns. B2 shares the existing durable
episode ledger, damage tier budgets, material integrity and remnant types, component strike rules and cause
references. It has its own geometry and allocation. An opened support is available to the future topology
observer as a cell change. Fragment creation and structural shock are separate systems.

## B5 and B4 handoff

1. Create one cursor per active patch from a current episode and A8 revision. Pass the assigned normal and
   tangential joules, whose sum must fit pending work. The tick planner ranks eligible patches and bounds
   aggregate scans, mutations and resolves using current server and ship headroom.
2. Each plan carries the exact `collision:<episode>:<slice>` cause, target incarnation, witness frame and structure
   revision. Apply its ordered cells as one preflighted batch. The plan carries expected block materials and
   collision shape, old and new integrity, remnant or removal, exact component strikes, dirty region and work
   spent. Run `revalidate` on the game thread under the same fixed view used to admit the transaction.
3. Reserve exactly `spent` for the target side with `ContactEpisodeBook.reserve`. Settle the receipt through A4
   and use `afterCommit` with the settled episode. Publish one surface revision for the atomic structural change.
   Read-only advances use the same revision and sequence. A fully rolled-back slice retries its prior cursor
   with the sequence from the rollback acknowledgment. A changed revision requires an explicit reconciliation
   from the exterior with the remaining work, so a refilled gap is checked and a weapon-cleared cell is free.
4. On a cap, keep `pending` and the checkpoint. At a terminal stop, `unspentAtStop` is still on A4's ledger.
   Route it to another authorized patch or let the ledger record its release at the episode's pending horizon.
   As long as the caller keeps the checkpoint and the same episode assignment, another tick creates zero new
   work. Restart persistence of the measured footprint and checkpoint belongs to the runtime integration.

Use ordinary ship damage block replacement for containers. The existing adapter sets the block state and lets its
replacement callback handle contents, so the proposal adds no extra loot or inventory operations. The plan lists
crushed cells for future occupant effects and opened cells for future connectivity observation. The caller owns
paired coordination, shields, polarization, secondary consequences and P8 mutation. Plans and checkpoints stay
server-side, with no network or player command ingress.

## Evidence in the suite

`ContactCrushPlannerTest` covers 1, 4, 20 and 100 cells, rotated geometry, clipped shapes, exact material costs,
slag, a hollow corridor, stale revisions, profile changes, component units, and a 4,000-cell patch in twenty
200-unit slices. Randomized layered hulls compare the entire ordered proposal stream and final state between
wide and small slices. The sparse cost fixture records visited-cell p50, p95 and maximum, dirty-region count,
planned mutations and budget stops across 100 patch sizes. The fake Ship API fixture uses a hull with an extent
over one million cells and asserts that local contact sampling performs no section reads.
