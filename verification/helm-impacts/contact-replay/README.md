# Endeavour contact replay

Run `bash run.sh` using a JDK 17 installation and JOML 1.10.5. The script uses the Gradle cache or an explicit JOML_JAR path. The harness has no Minecraft runtime dependency.

The script compiles the [VS adapter contact solver](../../../modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/contact) directly. Set `COAST=true` to include the extended unpowered sweeps. From the repository root, `./gradlew :test --tests '*FullShipContactTest'` checks two full Endeavour hulls against recorded material quotes and rejects duplicate positions on either hull. This checks an isolated solver. A replay cannot establish safe acquisition or handoff in Minecraft.

Each .real.frame.gz snapshot holds a refused physics step, the input states of both ships and 4,872 stock cell records. The initial hulls each contained 2,436 cells. The original solver replayed prior callbacks against the recorded input velocities, angular velocities, inertia and poses to reconstruct remaining material and local deformation. Each cell stores its body index, local coordinates, block identity, remaining joules, three dimensions and three centroid offsets. These snapshots include failed cells for provenance.

* lift100 met at 100.941 m/s and stopped at step 31811. The helm applied upward thrust after contact.
* arm100 met at 101.073 m/s and stopped at step 31247. Most of the applied force during approach was forward.
* stable100 met at 100.874 m/s and stopped at step 31385. A separating edge previously dropped the entire active portion of a contact.
* slide100 met at 101.073 m/s and stopped at step 31139. Nearly parallel rotating faces had an unstable load point.
* press100 met at 101.073 m/s and stopped at step 36155, well after all 1,839 planned edits were applied. The deeply compressed layers could jump to full resistance at arbitrarily small approach speeds.
* lane100 met at 101.073 m/s and stopped at step 39533. The native integration weight had also been used for the velocity in the work equation.

The checks first force exhaustion of a one-pass budget and verify no net committed change. A 32-pass solve must transfer positive work, balance energy and momentum, and leave zero intersections of the compressed shapes. Full Minecraft cubes must still intersect, making immediate return to native rigid contact unsafe.

This is an isolated test of six specific difficult states. The replay uses the domain material catalog with fallback work for incomplete samples, and assumes a 60 Hz outer step with 20 native substeps. It does not apply edits to any world, perform shield checks or prove live release, frame times, repeatability, or multiplayer safety. The single-step duration includes JVM warmup and is diagnostic only.

## What a replay decides

The two body rows store side, position, effective linear and angular velocities including the drive forecast, quaternion (x, y, z, w), local origin, mass and the nine model inertia entries in JOML order. The first field of the header is the live physics step. Five legacy placeholders follow. The lane100 header then appends the original linear velocities, angular velocities, centers of mass and drive offsets for both ships, grouped by quantity. Only the historical fixtures can use the frozen trial catalog in ReplayMaterials to reconstruct work in joules. The adapter requires a resistance quote for each cell. This is essential for replaying the original trial. Production would need live material identities, shape and defense data for each versioned cell.

The experiment uses a swept separating axis test with interpolated projections and a clipped interval of contact. Each trial begins from the last accepted dimensions, translates into the pair frame and computes a shared impulse and two moments. The normal and shear work determine the impulse magnitude through the displacement at the common load point. A nine-component iterative solve feeds the impulse back into the predicted trajectory. Only a converged trial can update the local remaining material and body velocities. The 0.525 integration weight is the mean of 1/20 through 20/20 for the tested native stepping scheme. Position still uses 0.525. The kinetic work of an impulse is its dot product with the mean of the initial and final velocity. Using 0.525 here instead of 0.5 left energy outside the material ledger and destabilized low-speed contacts. The coasting and single-step checks require the entire change in kinetic energy to match material work.

The checks allow 0.001 J for kinetic and material ledgers, 0.001 kg m/s for net linear momentum, and 0.01 kg m²/s for angular momentum about the world origin during this frozen-mass callback. The rejection check compares each body's pose and velocities plus every cell's work, dimensions and centroid. Separate regressions cover common rotation, a grazing edge that leaves halfway through a step, and a nearly parallel face. On a uniformly loaded one-meter square with a small linear approach gradient, integrating pressure gives a centroid displacement of gradient divided by twelve times the mean approach speed. Choosing the leading corner instead destabilized torque in slide100.

## Limits

The broad phase has a bounded dense grid for the second hull. Interpolating projected gaps is an approximation for large rotations. The pressure calculation uses the smaller projected second moment of the two boxes as a face approximation. The energy checks exclude subsequent mass changes and the integration of external forces by Minecraft. Zero intersections of reduced cells does not authorize release while uncompressed cubes could still collide. No release timeout, fallback impulse or extra block erasure is part of these tests.

## Locked wrecks and replay provenance

Run `COAST=true bash run.sh` to include 720 unpowered, fixed-mass steps each from the two approach poses. These reuse the intact stock coordinates and identities in slide100. The first attempted reload fix shortened the whole load curve and stalled at step 26 of the faster approach. The regression checks each intermediate solve and ledger. Native intersections are reported even when a run succeeds. An entangled pair may stay entangled without a separating force. The test cannot authorize restoring native contact.

The first five refused states use model inertia recorded at the relevant mass change in HELMNATIVE. Earlier versions reconstructed inertia from the diagonal of an already rotated tensor. That introduced rounding error large enough to hide a later failure. Replaying each original trial with model inertia reproduced identical double values for impulse and material work across 1,177 accepted callbacks before the five stops. These are reconstructions of compressed material at the refusal, independent of Minecraft's delayed block removals.

For press100, 1,564 blocks were already removed at the first outward step. The final saved losses were 730 and 1,109 including 176 buried cells. The last accepted step still had 646 native cube intersections. The separate native motion reconstruction reached 0.01294 J maximum discrepancy, above its 0.01 J check. These facts preclude declaring the live flight accepted.

## Stale pose during sustained contact

`stalled.txt` contains both body rows at physics steps 33137 and 33143 of reload100. These are the effective inputs, with external drive forecast. Both callbacks have the same forecast on ship 2. Its last measured speed was about 49 m/s, but its position, orientation and velocity repeated exactly. Ship 1 moved roughly 0.84 m. The second row pair must fail the continuity check before attempted compression. Treating the intervening travel as sudden plastic failure would charge kinetic work for a missing integration step. The guard distinguishes this case from rest and actual rotation. This test covers detection only. Recovery while the pair is still filtered remains open.

At the first outward callback, 0.90 s after load began at 101.073 m/s, all 1,914 predicted failures had been applied. Final saved losses were 749 and 1,165. At 33137 there were still 590 intersecting full cubes. Release would have been unsafe.

## Rotational transport during sustained contact

The rotation regression reads 1,772 updates from press100. Each group in spin.txt.gz stores a line of step, zero-based side, starting spin, lever, force scaled by step duration divided by scalar inertia, applied angular velocity change and collision-induced angular velocity change. Then come the effective input body and next measured quaternion. The force remains world-oriented while the application point and model torque rotate. The solver uses the 20-step Classic prediction when a drive sample is present. Without drive data the five historical states retain the original mean-spin integration.

A single exponential using average spin missed the next pose by up to 3.01 × 10⁻⁷ rad. Predicting each normalized substep reduced the maximum to 4.42 × 10⁻¹² rad or less. This regression is specific to the measured Classic configuration and isotropic input inertia. The error check uses the small-angle approximation twice the norm of the relative quaternion's vector part.

The first live test of this predictor, spin100, entered 375 accepted callbacks with zero reduced-geometry intersections. At first outward motion after 1.05 s the server had applied all 2,018 edits. The saved hulls lost 827 and 1,191 cells including 160 buried ones. At 33491 the pilot repeated its exact pose while its partner advanced, producing 45 initial intersections and invalidating the flight. The prior frozen-body diagnostic also applies here.

## Preloaded corridor control

The lane100 test added a server-side chunk loading command for x from −48 to 47 and z from 128 to 767 during setup. All 1,355 accepted callbacks and the refused one started with zero overlapping reduced cells. No moving hull repeated a frozen pose. This single run cannot establish the cause of the two prior freezes.

At first outward motion the server had applied 1,370 of 1,980 modeled failures. There were 1,981 removals on disk at shutdown. The independent reconstruction of the historical trial including its original integration term had a peak 0.00199 J residual. The material-only regression initially failed at step 39533, with no convergence in 32 passes. After separating the pose and work weights the same state converges in 13 passes. Its 524 intersecting full cubes still preclude handing the pair back to native contact.

## Cost and repeated sweeps

The first time a cell pair enters the sweep, its entry time fixes its order for this single callback. Subsequent iterations reuse the sort key. Every work pass still sweeps against current clipped geometry before charging any work. A regression rejects a redundant ordering sweep. On the four arm100, stable100, slide100 and press100 snapshots, alternating baseline and optimized JVMs yielded median solver times in ms of 2.58 → 2.42, 9.69 → 8.28, 8.78 → 7.70 and 6.93 → 6.54 (60 timed samples each, excluding ten warmups per JVM). The arm100 p95 increased from 3.91 to 3.94 ms. These measurements exclude Minecraft.

The first live midpoint trial, mean100, ran the full observation window with the same preloaded corridor, upward helm input after contact and no rejected steps. At 101.074 m/s, the server had applied 1,727 of 1,736 failures by initial outward motion at 0.717 s. Saved losses were 652 + 1,084 including 107 buried cells. The reconstructed ledger closed to 0.00790 J or better for each of the 1,338 intervals with a following observation. Replaying the 1,339 callbacks with and without the ordering optimization reproduced measured work and the impulse vector exactly. Both also agreed on iterations and failure counts.

This flight still fails safe release and performance. At shutdown, 656 uncompressed cube pairs intersected. The solver and geometry audit took 29.8 ms median, 72.8 ms p95 and 123.5 ms maximum during compression. The test adapter directly removes stock blocks and omits defense gates. This is experimental feasibility evidence only.

## Surveyed terrain and the Endeavour 5 (#1008)

The same script runs two finite terrain replays after the pair tests. The ship input is all 2,436 placements in hull.txt.gz. terrain.tsv.gz contains the Flight 17 mountain survey, 75,997 rows of x, y, z and block key (Minecraft namespace). The test takes a bounded window from the survey, ignores grass, lichen and water, and approximates remaining shapes as cubes. Both start with zero overlaps. The first attempt to begin at callback 41120 found 60 intersections, so both use the earlier starting state in HELMSTEP 40946. The velocity there is 133.818 m/s along +Z. The model origin and representative isotropic inertia follow the earlier Flight 17 reconstruction.

* The first replay starts from the measured pose and coasts for 33 steps. It grazes the ridge, losing six ship cells and 45 terrain cells. Forward speed ends at 133.77 m/s.
* The lower control starts at y=132 and z=−2713 with the same rotation and velocity. After 50 steps, it has 107 hull and 2,248 terrain failures including rock. Forward speed ends at 83.47 m/s. The same window and trajectory with no terrain inertia had only nine hull failures, 3,183 terrain failures and 133.08 m/s remaining. Each comparison runs for the same time. The ship travels farther in the control without inertia.

The ground is a stationary foundation. If terrain takes fraction f of the closure and the resistance direction projects local speed to v, ejecta carry momentum dm × f × v along that direction. The additional force in the face balance is mass per unit cut depth × (f × v)². The solver divides the associated work between kinetic energy of ejected matter and inelastic losses. It separately books the work of breaking each solid. The lower replay displaced 4.826 million kg. Its 39.010 GJ of kinetic energy loss divides into 14.628 GJ of moving debris, 23.204 GJ of inelastic losses and 1.178 GJ of material work. The regression compares remaining terrain mass to swept mass and compares the two linear and angular reaction budgets with the ship's motion after every step.

These are sensitivity tests. The trial densities and material catalog are estimates. Neither path integrates external forces, changes ship mass, spawns debris, checks permissions or mutates the game world. No contact beyond the surveyed volume can be inferred. This does not qualify the actual mountain crash or replace the normal helm and dedicated-server requirements.

## Sparse geometry index (#995)

Each captured pair step also runs with a second copy of the target's 2,436 cells far outside the contact. This varies the geometry index while preserving the measured inertia. The former dense volume limit rejected all six extended scenes. The new index uses occupied 8³ tiles outside the compact range and shares the immutable cell catalog between axis calculations. Sparse and compact cases must agree exactly on both body states, solver passes, work, every local cell and the number of native overlaps. Remote cells must remain unchanged.

The first tiled run still rejected lane100. The convergence test was measuring a tiny angular defect at the distant end of the index. It now measures the largest lever within the padded candidate set, retaining the whole-body bound for invalidating that set. Both 720-step controls and the ridge checks still pass. This removes a volume limit. It does not bound the cost of iterating every cell of a capital ship.

## Short approach before the pair filter (#995, #1006)

The measured 30 m/s starting pose has zero intersections and less than a metre of clearance. The two circumscribed spheres overlap by 11.74 m. Even a projection of both hulls onto the line between their centres reports 4.32 m of overlap. The hulls can fit past one another on different decks. To certify separation at close range, Envelope checks each nearby original cube pair on the 15 oriented box axes. It uses the spatial index to exclude cubes further away than the current bound and caps the reported lower bound at one metre. It includes failed cells because the native engine may still see them. The regression rotates both hulls into three orientations, advances one into actual overlap, then exhausts all material without changing the native shape.

A separate live test applied that fallback to acquisition only. On the short approach, sphere clearance was already negative when helm speed reached 5.002 m/s. The server claimed the pair at least 0.9999999 m before overlap. First load occurred at 5.315 m/s. Six blocks (2 + 4) were removed by the first outward movement. The pilot pressed Up at watch 144. The interval totaled 22.126 MJ of material work including powered motion. The sphere test for release passed at 0.0091 m with all edits complete. The next ten samples showed linear velocity mismatch below 3.3e-10 m/s and the independent 416-interval energy check peaked at 0.000045 J. This flight used the experimental adapter without the ordinary gates and cannot qualify gentle docking.

## Cost of remote terrain (#995)

A regression that poisons the untouched target transform failed because the old search placed every target in every broad-phase rebuild. Sweeps now prepare just the cells encountered by the incoming path and commit only the final candidate set. The rotation bound still encloses the entire target. A local A/B run of the lower ridge replay (two JVMs per version in ABBA order, eight passes each, last five measured) produced identical trajectories and ledgers. The median solver step decreased from 5.48 to 1.52 ms and p95 from 70.0 to 60.9 ms across 500 samples per version. The peak remained 254 ms. Concurrent game and build load introduces noise. These figures exclude the rest of the tick. The incoming hull scan and the optional independent overlap checks still scale with ship size.

## Underside pass-through (#1006)

Flight 35 recorded an Endeavour 5 hitting a stock Endeavour from below. The production trace failed the admission and timing criteria. The first small native response appeared at 23294, before the largest change at 23300. below.txt uses the two pre-response poses, velocities, spins and masses from HELMSTEP 23294. below.cells.gz holds revision 2 of each hull from the initial plate and recorded HELMCHANGE transactions, sorted by ship and local cell. The model centres and isotropic inertias use the reconstructed stock values for each variant.

The replay verifies that the upper hull begins failing while the ships are still closing, that its damage progresses through multiple steps, and that the lower ship exits above the upper ship with both bodies in motion. It checks material receipts, energy, linear and angular momentum, and reduced hull intersections at every step. An earlier check incorrectly assumed the vertical velocities had to reverse order. The heavier ship can pass through. The new test requires positive clearance even for the original cubes, then ten more steps with no work, reaction or native overlap.

At 87.89 m/s initial upward speed the replay registered four upper losses on the first step, then 16 upper and seven lower after two steps. Eventually 1,684 upper and 91 lower cells failed with 5.374 GJ absorbed. Upper spin reached 2.14 rad/s. Clearance was certified at step 62 (zero based). These are predictions with fixed mass, constant inertia, estimated material data and no propulsion, gravity or defenses during the solve. This does not prove live helm admission, actual edits, post-fracture dynamics or the subsequent fall.

## Surface unloading during the applied underside trial (#1006)

The first experimental Overworld helm flight (belly1) stopped after 324 removals. Comparing the saved world to the original block showed that a strategic conduit had changed from load 0 to 1 at the same position. The experimental edit guard accepted this transition only for ordinary conduits. Separately, the solver refused callback 26210 with two surviving overlaps. The replay in underside.real.frame.gz uses the recorded poses, input velocities, masses, inertia, actuator data and deformed cells. Replaying every preceding step reproduced the logged work, impulse and failure count exactly. This reproduces a rejected solve, not a successful flight.

The upper surface at that callback was separating from two lower cells. Their overlaps decreased from 1.258 and 1.155 mm to 0.771 and 0.660 mm. The original check rejected the whole solve, including unrelated work. Keep the raw intersections. Classify an individual contact as unloading only if the same candidate pair participates in the final solve, its motion opens on the original separating axis, that axis stays aligned without a sign change, both depths decrease and the initial compression fits the two cells' reload intervals. The test still requires two reported intersections and forbids returning the filter. It also checks stationary, approaching, passing through the opposite face, unrelated and deep contacts. Opening does not authorize additional work.

The second flight passed the conduit guard and stopped at a geometry check after 371 removals. In these tests the Overworld aerodynamic controller supplies the preceding force before the configured multipliers. The next sample with the configured gains reconstructs linear velocity within 1.86e-10 m/s. The remaining angular discrepancy reached 0.00877 rad/s. A retrospective measurement cannot predict every change in loading before the next callback. Neither run passes live acceptance.

## Contact ordering cost

The first Flight 35 profile exposed repeated construction of the contact list within a single callback. When the padded candidate set is still valid, retain its ordered entries, retest previously missed candidates, and sort again only after a new entry. Equal entry times follow the original hull and lattice traversal order. The work pass continues to sweep every scheduled pair against current deformed geometry. A broad-phase rebuild discards the schedule.

The test that observes repeated scheduling failed on the previous implementation. A single JVM then alternated both implementations for 16 Flight 35 replays each. Candidate counts, passes and recorded outputs matched throughout. For the first ten steps of the last ten replays per implementation, the median decreased from 22.31 to 17.91 ms and p95 from 56.05 to 51.33 ms under concurrent game testing. The measured tail still exceeds one physics period. These are solver-only samples.

### Transaction boundary on an invalid pose

The underside retry control shifts the lower vessel 0.1 m up at the recorded
callback, keeping the same spin, drive and material state. This perturbation
is synthetic. Before the guard the impulse converged in ten passes, counted
27,573,770.85 J and failed four cells despite 70 unresolved intersections.
The existing one-pass refusal also exposed nonzero impulse outputs.

The solver now tests the proposed poses and remaining shapes before changing
either ship or its material. The audit visits surviving source cells and
looks up nearby target cells independently of the swept candidate cache.
It preserves the existing opening-contact check. Both rejection paths must
return no impulse or debris outputs. Retrying the recorded pose on the same
solver must still agree with the independent replay with remote geometry.
This protects a single replay step. A live owner still needs a recovery path
for a rejected step while native shapes are interlocked.

### Local terrain index

The rock6 integrated ridge flight sampled 170.6 MB of the contact path's
227.4 MB of allocated objects in the terrain tile lookup. These are JFR
sample weights during the contact window. The default replay now also
queries the 88 × 92 × 240 survey extent with spaced occupied targets,
empty tiles, partial tiles and known misses. The fixture tests the address
calculation. It does not estimate Minecraft tick time. The old lookup
allocated 16,711,704 bytes per 1,048,576 queries on the measured JVM.
The regional directory allocated zero during the measured loop and returned
the same 8,634 hits. The directory uses at most the existing dense index's
reference budget and retains the sparse path for widely separated targets.
On JVMs without per-thread allocation accounting the address checks still
run and the harness reports the unavailable measurement.

The lower ridge replay also counts allocations inside the pressure loop,
including retries. With OpenJDK 17 and escape analysis disabled, the same
43,525 evaluations went from 12,097,984 to 1,651,984 allocated bytes when
the solver reused three private scratch vectors. On JVMs with allocation
accounting, the regression allows 128 bytes per evaluation averaged over
the run. This limit detects temporary vector churn. It has no effect on
the contact count, transferred impulse, failure work or edit budget.

## Crew exposure while rock edits are pending (#1018)

The integrated rock9 flight recorded the standing Survival pilot's bounding
box in solid terrain that had already failed in the solver. The overlap
detector expands the box by 4 cm. Replay the observed server throughput
with ReceiptReplay. The gzip fixture starts with edit ID, side (1 for
terrain), and original voxel coordinates. Tick rows hold the server tick,
pilot feet position, estimated hull point velocity, published ID limit,
number of successful edits and observed count of pending rock cells in
the expanded player box. Velocity uses the input of the first physics step
with that published count, including angular velocity about the ship centre.

The original FIFO replay touched 2, 6 and 6 pending cells on ticks 864,
866 and 867. Projecting the pilot path without the first tick of vanilla
fall left four cells on tick 866. Including that allowance cleared the
three recorded exposures while keeping every tick's edit count. The test
also checks rejection, duplicate requests, negative coordinates, future
IDs and exactly-once confirmation. Timing and live player response require
separate tests. This replay cannot grant permission, guarantee future
server throughput, or establish that a client has rendered the terrain.

PairIndex exercises the contact cache through growth, reuse after a shorter
callback and collisions between keys with common low bits. The measured
20,000 entry times and 6,667 sliding planes allocated 3,893,208 bytes with
boxed hash maps and zero after warmup with the shared primitive table
(OpenJDK 17, escape analysis disabled). The table preserves a first hit
only for ordering. The solver still sweeps each candidate at its current
dimensions before computing resistance and work.

The fixed-ground pressure solve skips updates to the three identity
columns associated with ground rotation. The three corresponding rows
still receive the reaction moment. Compliance compares every coefficient
to the full nine-column rank-one update after each of 200 loads, both
for two finite ships and for immovable terrain. Ship pairs continue to
use all nine columns.

### Survey coverage near a ridge edge

The edge fixture is the full 2,436-cell Endeavour 5 from rock12, physics
callback 59240. Its first line gives the centre, linear velocity, spin,
shipyard origin and quaternion. The test projects one more 60 Hz interval
west from that measurement. The previous enclosing sphere extended about
3 cm beyond the west survey limit with the measured 0.414 m motion pad.
The minimum margin using circumscribed spheres for the individual cubes
was 8.55 m. Survey rounds the travel allowance up to 0.45 m and checks
that a wider sweep or a crossing still fails even after every cell is
marked failed. This is a coverage check only. Release still requires
settled edits and a separate positive native clearance check.

### Falling after an underside strike

`Fall` starts from the upper Endeavour in the belly4 integrated flight.
`fall.txt` combines the last approach at HELMSTEP 30002 (vertical speed
−39.507 m/s) with the 1,061,400 kg mass, inertia and local centre measured
after the first impact. `fall.cells.gz` contains the 1,062 surviving blocks
from the saved world. This isolated replay holds those mass properties fixed
and starts surviving cells without prior partial strain. It does not verify
the live transfer of damage between the two contacts.

The same gravity-driven approach is run onto protected grass and onto
bedrock with ordinary excavation enabled. Across ten loaded callbacks the
test checks work against hull deformation, reaction impulse and moment
against changes to ship momentum, and zero displaced soil or debris energy.
It checks continued crushing and deceleration, without prescribing a block
count. Return to native physics and the eventual resting pose still need
live verification.

The separate `Underside` coast test rebuilds contact with a new partner
after clearance, feeding surviving blocks back in reverse order. Check
each local voxel's offset, dimensions and remaining work against the
original before new work is charged. Reconstructing full cubes instead
would erase 33.87 MJ of partial deformation in this fixture. A changed
cell, duplicate or missing survivor invalidates the reconstruction.

For compact surveys, the target index also stores a bit per lattice position,
rounded to 64-bit rows. Set bits are visited in ascending Z order. A confirmed
failure clears the bit only after a successful solve. The full-cube index
remains intact for clearance checks. Larger, sparse spans fall back to the
previous bounded lookup. On the grazing Ridge run 848,413 of 849,493 swept
cell queries previously found no intact material. The index kept all 1,080
occupied queries in that run. These counts measure lookup work only.

### Weight at rest

The drop5 integrated flight lost another 99 blocks on hitting the test floor.
`rest.cells.gz` contains the 598 upper-ship survivors reconstructed from
the recorded deformed material at separation and the subsequent input
stream up to callback 30416. Each accepted interval reproduced the recorded
work within 0.01 J and the same cumulative failure count. `rest.txt` holds
that next input. Rest sets velocity and spin to zero to isolate static
gravity. Only actual supporting points can exert a compressive reaction.
The resultant has to carry the load and balance both overturning moments
within the reload capacity. A failed equilibrium test requires a dynamic
solve. This test does not establish the transition from sliding to rest,
native filter release or behavior on arbitrary terrain.

`corner.txt` contains the drop6 LAND INPUT row at callback 31268.
`corner.cells.gz` contains the reconstructed deformed blocks after 77
ground removals. Replaying the earlier recorded inputs checked work within
0.01 J and cumulative failures before capturing this geometry. Although
the centre was rising, rotation drove a corner into the floor. At one
trial point the estimated normal speed was negative while the corner
was closing. Charging normal work through vanishing slip made the impulse
iteration diverge. For a protected floor the solver now projects the
leading corner onto the contact region and moves the pressure point
toward it only as far as required by the measured rate of closure. Rest
checks energy, deformation, linear impulse and the reaction moment for
this frame independently of the static equilibrium test.

For the same footprint the full measured braking demand at 30416
requires an overturning moment outside the available support. The test
also checks a quarter of the velocity change, while carrying all gravity
and measured actuator load. The feasibility check resolves horizontal
force and yaw about the centre of pressure, checks each contact's shear
capacity, and rejects tension, excess yaw and lateral overload. It does
not apply an arbitrary fraction of the demand to a flying ship.

The interlocked vertical flight (drop7, callback 27872) recorded all
4,872 material states at a rejected solve. The phaser array and strategic
plate centres approached by 1.210 micrometres along the closest axis.
Rotation nevertheless reduced the overlap of the same corner from 2.402
to 0.547 micrometres. For a face normal this opening is admissible only
when all local support signs on the opposite box remain unchanged, in
addition to the depth, reload, alignment and side checks above. A changing
corner, deeper penetration and untracked overlap are negative controls.
The original cubes still had 604 intersections, so release is forbidden.

The candidate arrest calculation also requires the motion over the host
interval to fit the reload range. Its impulse and moment must cancel the
external and incoming momenta. The test accounts separately for physical
work and the discrete integration bias of 20 equal velocity-first substeps.
For an interval ending at zero that bias is 5% of the incoming kinetic
energy. This is a prediction, pending confirmation by the next host sample.

The peeling case (drop8, callback 27974) has two separating craft that
still carry local load. A sliver of upper hull closes at its leading
edge while most of its face is unloading. The replay tries the leading
features on both shapes and the direction of increasing normal speed,
projected back into the pair. For a linear ramp of approach speeds starting
at zero the midpoint gives the mean under uniform pressure. This trial
model matters when the initial point is slower than that mean. Each
iteration recomputes the work and impulse. The full recorded input
converges in 29 iterations, retains 111 native intersections and has no
unresolved intersection of the surviving material. No release is allowed.

Drop10 reached ground after both ships separated. It recorded 234 more
upper failures before a rejection at LAND INPUT 32240. `roll.txt` and
`roll.cells.gz` replay the 801 survivors at that callback. The initial
corner and the one supporting the end of a rotating face can differ.
Choosing only the final corner resolved this callback but broke the
earlier fall replay. Instead, integrate a linearly increasing pressure
over both parts of the interval. On an unbroken, uniform, protected plane
the support can cross an internal tile seam. Preserve the departure time
limit at the survey edge and for interrupted or mixed surfaces. This
resolves the recorded step in 18 iterations. Keep the unchanged corner
in drop6 and both earlier ten-load fall series as regressions.

Drop11 used the intermediate final-corner approach. After pair release
it removed two more blocks on the ground before rejecting callback
30626. Replay the 917 remaining blocks from `plunge.cells.gz` against
`plunge.txt`. The old selection still rejects that frame. The integrated
pressure gives 15.092 MJ in six iterations on the recorded input.
As for drop6, both cases were reconstructed by replaying each previous
ground callback with its original solver, checking work to 0.01 J and
cumulative failure counts. A successful isolated step does not establish
a stable landing, permission to release the collision filter, or agreement
with the next live host velocity.

Drop12 lost 1,756 upper blocks on the lower ship and a further 116 on
the floor. The brake at 31892 could oppose the incoming motion. During
that same interval the hull moved far enough that all 47 remaining feet
lay on one side of the centre of mass at 31898. No nonnegative pressure
distribution could hold it there. Reconstruct both poses with the same
564 survivors in `brake.cells.gz`. Reject an arrest if the predicted
endpoint cannot support the continuing load. In this case the dynamic
solve can continue and accounts for another 1,719.59 J at 31892.
The predicted pose uses the mean post-substep velocity for uniform
deceleration. The actual next pose still has to be checked in the host.

In drop13 the pair rejected callback 26876 after 1,658 confirmed hull
edits. The nearest separating axis was the cross product of the first
hull's X axis and the other hull's Z axis. Projected centre separation
decreased, but the overlap of the two supporting edges decreased from
0.180 mm to 0.045 mm. For this case we require the same two edges to
support the projection throughout the interpolated sweep. The cubic
test rejects an intermediate switch even if endpoint signs agree. The
`turn` replay resolves in nine passes with 353.584 kJ spent across the
whole manifold. One opening material contact and 77 native intersections
remain. Returning the pair to the native solver is still prohibited.

In drop14 the pair stayed engaged through 695 loaded callbacks. Step
30152 failed with 1,600 edits applied. The straight-line estimate for
one inherited contact reached 3.24 mm while an adjacent separating axis
showed under 0.10 mm and opening in the same failed iteration. Dividing
the resulting work by a nearly zero approach speed destabilized the
impulse iteration. The two deformable hulls now also use the projected
overlap on adjacent axes. Below full bearing pressure, interpolate between
the shared edge stroke and the full face stroke using the fraction of
the two layers' combined reload interval. This is a constitutive
approximation. It retains the previous fully loaded face calculation and
does not change the fixed foundation law. Clipping every contact to the
smallest projection broke the earlier peeling replay. Keep both tests.
The recorded `grazing` step converges in 11 passes, spends 36.783 kJ,
and retains 88 native intersections with no unresolved material contact.

Drop16 failed at 29018 after 1,612 blocks were removed. For the
1960/4244 contact the sign of the difference between the secant speed
and the speed at the contact changed across passes. Additional
projection iterations moved the application point by 57 mm even as the
requested shift approached zero. Bound the projected shift by the
original pressure moment. The `pressure` replay now uses 10 passes,
accounts for 24.762 kJ and retains 74 native intersections. The earlier
pass counts and work totals describe the implementations at the time of
the respective tests. In particular plunge now takes five passes.

Drop17 failed at step 26522. The local cut on a shield emitter was
orthogonal to a competing separation direction. A scalar projection
of the normal overstated clearance by 0.306 mm. Limit that estimate
by the projection of *each* possible cut. The `oblique` replay now
spends 439.549 kJ over eight passes and retains 146 native intersections
with no unresolved material contact. Its body header includes the two
air readings so their forces do not also act at the drive lever. One
block line was interrupted in the log by an edit message. Its exact
suffix followed on the next line and was rejoined for this replay.

`Burst` uses the two original hulls from the same flight and carries
material changes over seven consecutive recorded inputs, 24986 to
25022 inclusive. It checks cumulative failures (11 through 745),
recorded work and local energy closure within 0.001 J, including the
slowest step. It resets motion from the host at each input. This is a
material replay, not a free flight. Step 25028 diverged by about 201 J
in a longer replay and is outside this verified prefix. Run
`BURST=20 bash run.sh` to compare cold and warmed solver calls. The
timer excludes the audit and Minecraft. In the live instrumented
flight, callback 25022 took 260.61 ms including 247.92 ms inside the
solver (87.94 ms thread CPU). These measurements fail the live budget.

The pair in drop18 rejected 26564 after 1,802 committed losses. At
one contact the initial overlap was 0.434 mm. A few micrometres of
new approach could switch the full prior overlap from free unloading to
fresh damage in a single iteration. The revised reload law is continuous.
Within the lesser of the inherited strain and the remaining reload
range, the residual decreases with the square of one minus the square
root of fractional travel. This gives finite initial resistance with
quadratic work, and joins full loading at zero residual slope. This is a
model for partial reload in two compliant hulls. It is not a general
elastic restitution model.

The `reload` step takes 14 passes and 9.453 kJ. Nine shallow material
intersections and 148 native overlaps remain. Only the same pair in the
same iteration can use the smaller residual computed before trimming.
Removing those records makes four intersections fail the contact guard.
The prior underside case still runs with its historical two contacts
and now also with four under the revised law. None permits release.
Burst retains the historical 0.001 J comparison, then runs the current
model with unchanged failure counts and local closure tolerances.
Comparisons of the revised response to the historical recording also
allow one part per billion for the change of law. Observed differences
were below 0.09 J per callback.

In drop19 the same problem occurred on a newly arriving contact. At
26762 the unconverged trial attempted to assign about 4 kJ to an
almost stationary sliding point. No impulses from that trial were
published. Apply the adjacent-axis bearing calculation from the time
of entry, with the actual remaining duration. The `slip` replay now
resolves in 10 passes with 375.853 kJ across the manifold. The host
ended the failed flight with 1,197 of 1,703 previous receipts applied.
This is a shutdown failure of the test rig. The replay cannot correct
the missing 506 world edits.

Burst now checks the original and reload-only models separately from
the new entry law. The latter changes the path of deformation, with
749 failures compared to 745 at the last recorded input. The revised
values freeze the new model's behavior for future comparisons. They
are not measured live outcomes. All three paths must close local
energy and momentum and leave zero unresolved intersections.

### Space flight at 101.07 m/s

The two original Endeavours each contained 2,436 cells. The helm applied upward thrust after first contact. At first radial reversal the solver had issued 1,843 failures and the world had acknowledged 1,842. The space region save eventually contained 3,028 cells, with 755 missing from the stationary ship and 1,089 missing from the incoming ship. Normal damage was disabled during this trial.

At 35345, cancellation in an interpolated separation changed the result between zero and about −1.08 × 10⁻¹⁹ m. This alternately admitted and omitted an edge constraint and prevented convergence. The sky100 replay includes the actual drive and zero gravity. It must clear surviving geometry while retaining the native overlap guard. The measured run failed before release. The replay covers a single interval.

Use `python3 ../pair_balance.py PATH_TO_LOG` for the two-sided ledger of a recording ending with one additional measured input after the final accepted step. Each row describes one body. Sum both rows to distinguish internal transfer from total work. A positive contact value removes kinetic energy. Mass change includes the change of rotational inertia and records energy leaving the represented body separately. It does not establish the fate of debris. Unknown work is the measured motion left over after applying the recorded loads. Never credit it to hull failure.

The repeat at 101.07 m/s reached callback 46097 after 2,530 accepted intervals. Its first reversal followed 1,742 acknowledged failures. The saved loss was 666 cells on the target and 1,083 on the attacker. At the disputed step two candidate points about 13 cm apart had almost identical normal travel. Picking a single fastest point alternated the torque. The bearing100 replay tests pressure sharing at the sweep resolution with all 602 original overlaps still blocking release.


## How material work reaches the contact

The standalone build compiles the project's domain and model material types from source.
Each newly surveyed cell carries an immutable crush cost in joules and a limit on
tangential traction. The limit is the smaller of the friction coefficient and the
shear-to-crush work ratio for a unit stroke. The solve uses those numbers directly.
Changing either invalidates transfer of a deformed cell, even with identical block text.
No Minecraft state lookup is required on the physics thread.

For an authoritative survey, resolve a loaded sample with the populated component
catalog and protection policy first. Only a deformable result can produce a
Resistance. A missing or rigid result cannot authorize excavation. The standalone
state-only constructor has no hardness, blast resistance, protection context or
discovery rules for dynamically registered equipment. It uses the original terrain
estimates and machinery fallback for those records. Never use this fallback to
authorize an edit. A block with a partial shape still needs its actual geometry.

The recordedCell reader preserves the viewport alias price and tangential law
used when collecting the historical traces. The seven-frame work comparison and
refused-step replays keep their original assertions. Fresh coast runs rebuild all
4,872 cells using current materials. MaterialTransfer checks the price, traction
limit and total work of a complete cut for armor grades, hull, trim, glass and
landing gear. It also rejects air and breach fields.

## Lateral miss and validation work

A space test requested the second Endeavour too close to the first spawn pad.
The spawner moved the pad 40 m sideways. At callback 24155 the two enclosing
spheres were less than 5 m apart and approaching at 15.77 m/s. The flight rig
disabled normal pair contact, found zero work, and released at 24815.
This was a miss, so it provides no low-speed impact measurement.

The two transforms in miss.txt are the measured inputs at 24155. OverlapScan
advances the relative position at constant velocity across the encounter.
The swept box check uses the projections of both original hull bounds onto
common axes. Each axis must admit contact within the same time window.
Rotation adds an arc length allowance about each body's current mass centre,
capped by the diameter. Flight callers supply prediction duration and a margin
for host acceleration and filter lead. Passing this check only admits a candidate.
The current velocity forecast cannot bound an unforeseen thrust or teleport.

The combined audit counts both raw overlaps and those still requiring resolution
in the same pass. The test compares its output and lattice probes with separate
scans at 40 poses of two full ships. A separate native cube scan remains necessary
because deformed cells can be clear while unmodified host colliders still intersect.

## First material failure during a shared stroke

The gentle5 flight surveyed 4,872 cells using the live server registry and material
catalog. Each row of endeavour-materials.txt contains the block identifier, profile,
crush joules, traction limit and number of collision boxes. The full hull solver
still uses bounding cubes. Exact partial-block geometry remains open.

With COAST=true, Severity uses these quotes with the two full Endeavours from
slide100 and the initial transforms from approach100. Only the second ship's axial
speed changes. Each control runs for 240 physics steps. The bodies retain their
mass and inertia. No active thrust, native filter, defense or world edit is present.
The check requires the impulse, torque, kinetic energy loss and material work to
balance on each step. It rejects unresolved contact, dry reversal and a flat
damage response up to 100 m/s. Faster impacts can carry kinetic energy through
the other hull, so the block count need not rise after perforation.

At 300 m/s the earlier solve oscillated on step 9 after 2,291 failures. On one
iteration a 550 kJ panel yielded completely, which reset deformation on the
opposing hull plate. On another the panel retained a sliver and the plate
absorbed about 75 kJ. That discontinuity changed which later cells met.
The two moving faces now follow the common force up to the first failure.
Invert the surviving face's force curve at that load, including its reload
ramp, and keep the corresponding displacement and work. The terrain branch
has a different momentum flux law and is unchanged.

Burst retains the previous seven-frame measurements as controls and separately
checks the shared-force solution. Its last frame has 730 failures. The recorded
underside frame still has four geometric overlaps under the new law. They open
without consuming reload credit. The old control still requires the credit on
one pair. Both controls reject unresolved overlap before publishing.

## Moving doors during ownership

On the speed130 flight the server refused edit 1163. The initial pressure door
at (-28665860, 130, 12290051) was closed but both halves were open in the save.
The server stopped at 395 and 768 removals against 3,039 modeled failures.
The pressure door's OPEN property changes its collision shape. An exact match
failure must not be bypassed by accepting any block of the same type.

DoorImpact uses those coordinates on both full hulls. One server writer
publishes the projection of a known door by side, shipyard position and exact
door type. The physics reader takes a snapshot at the step boundary. An open
door leaves contact without spending work or losing its prior deformation.
A change during an iteration rejects that trial. A retry uses only the passes
remaining in the same budget. The test forces the race and checks rollback
when the retry would exceed the limit. This experiment does not authorize
a world edit if the target has since changed or been replaced. It also does
not yet handle a hull surveyed with no block record at the door position.

## Mass carried away during contact

The mass100 flight recorded 4,872 calls to the VS block mass lookup at assembly.
`endeavour-weights.txt` contains the unique type and kg pairs. Both original
censuses reproduce the measured 2,516,200 kg per body and its model centre.
These values belong to this survey only. Other packs can change the weights.

`COAST=true bash run.sh` also runs Erosion. After each accepted interval, ShedMass
subtracts newly failed cells once, translates the origin to the surviving centre
without moving any voxel and reduces the scalar moment using the parallel-axis
theorem. The control keeps the host's measured starting inertia, then uses the
mean diagonal moment of the removed unit cubes. The angular flux accounts for
the lost moment and the orbital contribution at the actual exit positions.
The model retains body velocity and spin on a membership change. This scalar
approximation does not establish the trajectory of independent debris or the
exact VS inertia after native rebuilds. Never apply this correction on top of
a native mass update.

The pre-fix 101 m/s replay still weighed 2,516,200 kg with only 2,514,200 kg
of surviving cells. The sweep now checks per-body census, total energy,
linear and angular momentum and duplicate updates independently. The fixed
mass sweep remains a control. Both runs coast without thrust. In live mass100
at 101.074 m/s, 557 and 1,376 saved blocks were lost. Of those 1,933 changes,
only 1,606 were visible to the game at the last full failure. The ships
remained interlocked with 530 surviving full-cube overlaps in the prediction
at 39695. No safe return to the host was demonstrated.

The 2 m/s control reaches contact with zero full-cell failures. It still
accumulates partial compression. This does not certify gentle docking in game.
At 5 m/s a consumer reading only the final active cells missed two earlier
losses. The ordered failure list now records each newly failed cell exactly
once at commit. A delayed consumer reconstructs mass, centre and inertia from
the complete list. Its membership must match the per-step reconstruction.
Only that per-step reconstruction drives the next interval. This in-memory
list is scoped to one solve episode and supplies no restart durability.

## Vertical spin after the underside strike

The drop23 flight used both stock builds and two successive helm lift inputs.
The Endeavour weighed 2,516,200 kg and the Endeavour 5 weighed 7,265,200 kg.
Relative vertical speed at first load was 83.350 m/s. Centre-line closure
was 59.288 m/s. Damage persisted on 1,723 upper and 102 lower cells. At
26402 the response failed before the lower ship's brake or the subsequent
ground strike. This is a failed gameplay run.

The keel23 snapshot keeps the live catalog's crush and shear values after
the 12 original fields on every cell. The last trial converged in nine passes
but failed validation. One pair of already crushed edges started with
4.446 mm overlap and withdrew to 3.691 mm. Their separating motion alone
recovered the excess above the 4.000 mm reload interval. The new check
requires both surfaces to have previously yielded, stable supporting edges
throughout the sweep, increasing projected centre separation sufficient to
recover the excess and a final overlap inside the interval. Removing either
surface's damage history or removing the separating motion must fail.
The residual stays visible to the overlap audit and blocks native release.

## Forecast check on the vertical approach

The VS drag controller is game-thread-only. In the isolated drop23 flight the
last reported force was stale and omitted torque. Each keel-forces row gives
the callback, zero-based body, kg, scalar moment, sampled aerodynamic velocity
change, then the errors of the linear and angular predictions at the next
measurement. The error excludes the logged gravity, drive and contact loads.
For the check, expose these errors only *after* predicting the interval.

Store the residual in impulse units at the prior mass and inertia. Extrapolate
only the component of a trend present in both previous differences. This
lowers the 95th percentile velocity error from 0.08150 to 0.01169 m/s and
the spin error from 0.01544 to 0.000865 rad/s in the recording. This is a
predictor for a fixed timestep and an isolated pair. Other contacts, missing
samples or a changed owner invalidate the history. It is not evidence of a
measured air load and cannot authorize an impulse or any extra damage.

## Tilted wreck crossing a protected floor seam

After the underside fix, drop24 separated the two hulls at 30860. The upper
ship had lost 1,572 cells and the lower ship 92. The upper wreck reached
the flat protected floor at 41.26 m/s downward. The server applied another
198 losses, then the response failed at 34394. The tumble snapshot contains
all 666 survivors after replaying the 69 accepted terrain intervals. Its
last two columns give the actual catalog crush work and shear ratio.

One support corner crossed the boundary from one floor tile to another.
Clipping pressure to the first tile incorrectly sampled a point moving away
from the ground. Work divided by vanishing travel produced an unstable trial
impulse. Within a uniform protected layer, calculate closure once against
the common top plane and follow the leading support of the rotating fragment.
Both ends of the sweep need room for the complete cube inside the survey.
Excavation, a broken layer and outlying cells keep their local contact tests.
Rest replays the original pose plus three lateral shifts across tile boundaries.
It requires the same outgoing translation and spin, verifies energy, reaction
and moment, and rejects remaining intersections. The measured interval now
costs 476,859 J in six iterations. This replay does not prove a stable landing.

## Load sharing as the wreck settles

Drop25 completed 1,078 terrain steps without the earlier rejection. Its
1,494 upper and 91 lower initial losses were followed by 291 more from
the upper ship on the ground, all confirmed by the save. Incoming vertical
speed was 46.663 m/s down. The final velocity still crept down at 0.0109 m/s.
There was no successful terrain release. At 35516 a weak contact was asked
to carry 561 kN against its 301 kN limit, although the 28 contacts together
could balance the force and moment. The berth snapshot uses the actual
35108 shape and replays the next 68 accepted intervals with the recorded loads.

Keep a feasible pressure distribution. When that fails, retry from the full
set using inverse bearing capacity to weight squared normal force. Both
distributions must satisfy nonnegative reactions, per-foot capacity, traction
and all six wrench components. Discard any partial spring limits before
retrying. The test checks braking energy, impulse, moment and an excessive
load that must still be rejected. A feasible instantaneous equilibrium does
not demonstrate lasting support under live load changes.

The independent drop26 flight used the original equal distribution. Its
826 survivors were still creeping downward at 36404 and the next solve
failed. The earlier raw pose at 34886 is captured directly in keelrest
with no extrapolation. One of 37 feet would receive 210.66 kN against a
104.04 kN limit. Replaying this pose rejects the original distribution
and accepts the weighted retry with the same conservation checks as berth.
The later rejection at 36410 is a different frame and remains unverified.

### Reusing the occupancy index during overlap checks

After convergence, visit only occupied positions in the target Z row.
Retire a position only when the failure commits. The separate native
clearance proof in Envelope still visits the original cubes. Compare the
combined scan against two exhaustive scans for each of 40 measured-approach
poses with added rotation. All paths found 38,703 intersections. The combined
scan took 249,691 lattice lookups before indexing and 52,103 afterwards.
Alternating the two combined scans in one JVM gave median thread CPU times
of 0.486 and 0.478 ms per pose over 24 batches each. This small difference
does not establish a live server improvement.

### Re-entry after release while the mass centre is rising

In tow28 the upper ship lost 1,668 cells during the underside impact and
145 on the protected floor. After 120 stable support intervals a separate
test force lifted the wreck at the mass centre. This was an external load
of 20 N/kg for 58 intervals. It was not engine thrust. The filter returned
at 31304 with 53.34 mm clearance. There was no paid crushing during lift.

The one-shot adapter stopped watching. At 31532 the original cube envelope
crossed the plane again while the centre was still rising at 0.221 m/s.
The descent fixture uses the 768 pre-ground cells, including the 145 whose
native removal cannot be assumed. Its 39 successive poses are the ends of
the HELMSTEP records for ship 1, using the unchanged post-failure origin,
622,400 kg and the recorded isotropic inertia. They stop at the first
envelope crossing. This does not prove a material intersection at 31532.

Reentry checks a three-callback window with a 20 m/s² allowance for loads,
plus the rotational curvature bound. At 31514 the forecast warns of the
possible return. The original speed check misses it. The identical upward
trajectory with spin removed must be clear at 31520. This only schedules
a fresh contact test on a previously surveyed horizontal floor. The
allowance belongs to this test, not to an arbitrary ship or propulsion
system. No force, work or terrain edits follow from the forecast alone.

### Pressure at the end of an interlocked underside impact

The tow30 helm flight reached callback 31262 with all 1,257 ordered
removals acknowledged. The rotating hulls were still in contact. The
recorded state in `lock30.real.frame.gz` failed the 32-pass solve, even
with no edits waiting. In trials 27 and 28 the fastest projected corner
of cells 2433 and 4825 went from 4.59e-8 m/s faster than the existing
pressure point to 1.14e-8 m/s slower. The lever switched by about 0.30 m
despite less than a nanometre of additional normal travel.

Scale the available shift continuously over the existing sweep resolution.
A resolved edge keeps its full travel. The captured step now takes 14
passes and accounts for 6,720.399 J with no unresolved deformed contact.
The 400 nominal cube intersections still preclude a native handoff.
Repeat with remote geometry and require identical results. The old Burst
controls retain their original corner choice and work tolerances. This
replay establishes convergence on one step, not separation of the wrecks.

### Tighter bounds before sweeping

The target grid rotates between the ends of a callback. Use the projections
of two uncut unit cubes along the three initial target axes, including the
change of basis over the search volume. Keep the prior 1.75 m margin as an
upper bound and preserve the extra 0.12 m for trial reuse. Every surviving
cuboid stays inside its original cell.

OverlapScan compares 40 rotating and crossing poses from the two full hulls.
The original scan took 1,391,085 lattice probes and the revised one 861,156.
The ordered 482,317 near pairs and 264,469 sweep entries agree exactly,
including the entry times. An alternating thread CPU measurement over eight
warm batches per variant gave medians of 11.20 and 10.44 ms per pose for
candidate collection. This excludes the nonlinear solve and world edits.

### A face competing with an edge during continued rotation

The next underside flight, tow31, delivered 1,548 removals. At step 30188
cells 303 and 2625 changed their limiting projection between the target
face and a cross axis on successive trials. The implied normals differed by
about 6.4 degrees. The force residual repeated every four iterations. Merely
halving the later corrections failed. Applying a shared normal on every
contact changed the pressure door trajectory and caused an earlier failure.

If an entire nine-dimensional correction history makes no progress, discard
the old inverse approximation once. On that retry, resolve competing entry
directions within the same pair of loaded faces while pressure is rising.
The unresolved travel interval follows from the quadratic work in trim.
Keep actual entry and departure, recheck motion and work, and charge every
pass against the same budget. The lock31 capture takes 24 passes, pays
14,097.757 J and retains 583 nominal cube overlaps. Using the last two
iterations as a new impulse without convergence would violate the ledger.

### Continued floor loading after a fall

The tow32 helm strike approached at 76.783 m/s vertically. Native collision
returned at 26816 with 57.8 mm clearance. The upper wreck lost 1,449 cells
to the other ship and carried 257.44 MJ of partial damage into a protected
ground strike at 42.747 m/s downward. The ground took another 233 cells.
There was no lift or completed static hold. At 38162 the rolling wreck
rejected the step with no unacknowledged cuts.

The lean fixture starts at that rejection. Reconstruct the 754 cells by
advancing the live survey at 37190 with the next 162 recorded inputs through
38156. Rebuild the inertia in world axes on every callback. The scalar
inertia in column 35 of lean.txt reproduces all 163 measured Ixx samples.
Columns 36 through 41 are the previous measured impulse and first-body
angular impulse. The cold solve exhausts all 32 passes. After a full basis
of unsuccessful corrections, restart from those loads once. Invalidate the
candidate cache and old secants. Work and both impulses still come from
the final trial. This step now spends 975.883 J in 31 passes, without
increasing the budget or releasing a partially crushed wreck.

The bank fixture begins at callback 29930 of tow33. The wreck has 896
surviving cells. Its loaded corner crosses the seam between two protected
ground tiles while lifting. Compression falls from 0.354 mm to 0.151 mm with partial face pressure.
The new tile has no pair history. On this continuous floor only, allow
withdrawal up to the smaller of the measured face loss and the yield
ramp. Require strict separation progress with no fresh cut to that cell.
The replay rejects the remaining overlap again if its withdrawal record
is erased. This does not license releasing native collision inside a cube.

### Applying impulses while the host still carries failed cells

Erosion keeps both native hulls intact as a worst-case control. After each
loaded interval, reconstruct each surviving mass, centre and scalar inertia
from the failed cells. HostResponse maps the physical impulse and moment
to one force and one torque at the old centre. The spin increment crossed
with the offset supplies the change in velocity there. Account separately
for rotation of that offset during the interval. A zero reaction sends no
correction. The equivalent host commands are numerical substitutes and
must never be counted again as physical work or applied on top of native
contact.

In the 2 to 300 m/s sweep, omitting the rotating offset correction left up
to 0.01245 m/s of endpoint error. Check linear and angular speeds to 1e-10
and bound the single-step centre error below 1% of the 2 mm yield ramp.
Peak error was 6.19 micrometres at 200 m/s. This control excludes host
forces, delayed origin changes during integration and debris trajectories.
It does not establish accuracy during a live flight.

### Lateral contact at a nearly severed plate

In cargo130 the Endeavours closed at 130.289 m/s along the flight axis.
The world retained 302 and 445 losses at rejection 32897. An intermittent
edit log split a glass cell's size in the dump. Rejoining the two adjacent
fragments around the edit rows restores all 4,872 records.

During the stalled solve, plate 2279 alternated between sliding on 4697
and transmitting 1.28 MJ through its remaining 2.57 micrometres of
thickness. Lateral projection 6 began 1.90 micrometres inside the face
before actual contact. Allow that closing shear plane on the retry only
within the quadratic yield resolution. Recompute the entry and the final
overlap checks. The step spends 341.128 MJ in 18 passes. There are 354
nominal cube intersections, so handing back native collision here would
still be unsafe.

The heel fixture records tow34 after a 76.820 m/s vertical strike and
47.546 m/s descent. This left 756 surviving cells after 395 further
failures on the ground. At callback 36140 the cold solve was improving
but still exhausted the 32-pass budget. On the continuous protected floor
start from the last measured reaction if that force opposes descent
without predicting lift. Keep zero load as the alternative in that case.
This is a starting estimate only. Resolve all contacts and test work and
momentum again. Heel now converges in 12 passes, lean in 10, bank in 10.

The two rows of callbacks in offset.txt come from the active130 trace at
33155 and 33161. The native centre on side 0 moved 1.026 m without a
further change in surviving mass. Rotation of the change in model origins
explains 0.443255 m/s of drift. Rebase from the previous relative offset
to the current one in the **same** orientation, otherwise the interval
rotation is counted twice. The measured residual of this isolated check
is 1.4e-7 m/s. This correction is specific to the velocity-retention
convention. It is not resistance or added collision work.

The pivot fixture records tow35 at step 33428 after a second vertical
strike and ground impact. With 790 surviving cells the previous support
estimate still exhausted the budget. A fixed world's moment about an
arbitrary origin cannot affect the trial motion. Leave those three terms
out of both the residual norm and the inverse update when the foundation
has zero inverse inertia and infinite mass. Still sum and verify its
reaction torque. The measured step spends 1,509.618 J in 25 passes.

### Recontact after separation

Underside resamples the two full-sized damaged ships after separation,
with both the ship order and survey order reversed. Rebuilding just the
first hull preserved 186.491 MJ of paid work on surviving cells. Both
hulls carry 231.046 MJ. Restore the local dimensions, offsets and
remaining work on each side separately. Reject an incomplete survey
on either side before publishing. Do not alias the old mutable geometry
or transfer the first episode's impulses or outstanding cuts. The caller
must identify each ship and drain the original receipts before transfer.

The fall37 underside strike reached 77.530 m/s vertically. At 25904,
after 1,191 upper and 86 lower failures, one edge alternated between
a 0.39 mm slide and a 44.82 mm face cut. In the stalled retry accept
a shallow closing cross axis as a shear candidate when its initial gap
is below the quadratic work resolution and it stays inside the yield
ramp. Do not change first-touch time. Averaging approach rates from the
last entry discarded closure on the earlier axis of another contact.
That left a measured 0.58 micrometre intersection, which the survivor
check rejected. Average actual depths at departure instead. Replaying
the two full hulls now charges 10.635 MJ in 23 passes with no unresolved
survivor overlap. The 651 nominal intersections still prevent release.

## Server delivery during the first compression

The seated space trial recorded 1,657 paid failures and 1,657 server edits
at the first outward callback in prepared100. The next 100 m/s approach
recorded 1,663 and 1,479 at that boundary, even though all 1,670 eventual
failures reached the save. The latter fails the timing check in delivery.py.
Both still had nominal cube intersections at shutdown. Centre distance
increasing for one sample does not imply separation of the material.

EditWindow shares a single elapsed-time allowance between server-thread
drains. Call beginTick once. A drain enters before examining the published
prefix, checks permits before each new edit, then leaves in a finally block
after the normal neighbour updates and receipts. Elapsed time between drains
is outside the charge. One non-interruptible update can still overrun.
Neither exhaustion nor the tick boundary cancels a paid edit, grants
permission to re-enable native contacts or authorizes a physics-thread
world mutation. ReceiptReplay checks the shared allowance and clock wrap.

## When a thin edge leaves during compression

The 100.151 m/s window100 helm flight rejected step 30293 with 608 paid
failures. The save contained 245 and 363 losses. This frame includes all
4,872 cells. After the header placeholders, the initial velocities, spins
and positions refer to the remaining ship material. The final four entries
give the two host masses and scalar moments used for propulsion while VS
was processing edits. The host origins were unchanged from step 30287.
The measured positions of the remaining material differ from the host
centres by more than a metre. Replaying the host centres as the remaining
hulls would change the incoming contact.

At one edge, the plates were down to about 5 and 35 micrometres. They
ceased to overlap sideways very close to first touch. Charging a full
cross section for that sliver alternated between exhausting it and leaving
it to bear a different plate. The work oscillated by about 2 MJ.

On the existing stalled retry, bound the stroke by the mean fraction
of the narrower projected face that remains in contact as a transverse
face departs. Integrate the full-width part and the taper separately.
Do not shorten contact for a face still intersecting at the end. Check
the same state with distant geometry, a one-pass refusal, all survivor
intersections and the energy and momentum ledgers. Step 30293 now spends
223.902 MJ in 25 passes. The 352 nominal cube intersections forbid release.

Applying this from the first pass reduced the replay to six passes but
broke the 100 m/s severity sweep at interval 31. Restricting the early
change to two thin layers reduced it to seven passes but failed at 300 m/s
at interval 7. Both optimizations were discarded. The validated retry is
too expensive to count as a real-time performance pass.

### Corner unloading during rollover

The `wreck` fixture preserves the 528 surviving cells at recorder step
34400 of air41. The target had lost 1,348 cells in the underside hit and
560 on the protected floor. For this diagnostic only, aerodynamic forces
were disabled on the target after ship separation. This isolates ground
contact and cannot qualify normal flight.

The loaded corner disappeared in a trial pose. Using that unloaded trial
to estimate contact stiffness made the next trial cross the edge again.
The replay now bisects toward the last loaded pose after losing support.
A free initial trial can still lift off. The recorded case settles in 15
of the same 32 passes, spending 61.30 J without material intersection.

The control also isolates a spin prediction error. At 30854, adding
angular impulse directly differed from the next measured rate by
1.27e-5 rad/s. Predicting the end rate with the same twenty normalized
rotation increments as the pose reduced that difference below 1e-9 rad/s.
This corrects the forecast only. It adds no impulse or material work.

### Two loaded faces during the underside hit

The spin42 pair failed at 26570 after 1,526 failures, before the upper
ship could transfer to the separate ground test. Cells 574 and 2988
alternated between a face normal and an edge cross axis. The starting
gaps differed by under two nanometres in the last two iterations.
The single stalled retry now compares closing projections of those same
two faces within the existing reload resolution. The shallowest terminal
cut wins. The original maximum gap bounds the comparison. This cannot
admit a missing contact or change which side of a plate is struck.

Both full and remote-extension replays close the step at 747,565.47 J
in 29 passes, with no remaining material intersections. There are still
150 overlapping nominal cube pairs. This is a test of a single step
under exclusive control, not permission to release native collisions.

### Reload above the elastic ramp

At 31343 of cpu100 the hulls were separating at 0.0103 m/s after 1,648
failures. A 2.91 micrometre layer and a wall panel started the trial with
141.76 micrometres of inherited compression and only 138.78 micrometres
of reload travel. The former upper bound on the reload calculation meant
that even an infinitesimal further approach could bill the old stroke.
Dividing this finite work by the vanishing speed produced a large impulse.

On the stalled retry only, already damaged faces above that limit now
use the existing reload law over one inherited stroke of new closure.
This preserves zero work at zero approach and recovers the full stroke
once the added closure reaches the original compression. Any residual
must be inside the actual elastic allowance on this step. The regression
deletes the specific pair's evidence and verifies that the overlap then
fails validation. The recorded interval spends 77.19 J over 20 passes.
Eleven raw geometric intersections remain, all accounted for by
unloading or recorded reload. Native contact is still unsafe.

### Crew delivery under terrain pressure

The lower seed 659 pass (peak47) reached first material work at
135.095 m/s. The save verified 191 hull losses and 18,461 terrain
losses, including 13,977 stone. The input ledger spans continued powered
motion and a turn. Its 70.374 GJ of work over 601 loaded intervals
must not be read as a single pre-impact kinetic energy.

At tick 911 only one removal fit. The projected path visited dirt at
(-2176,129,-2608) before the snow at y=130. The pilot's inflated box
overlapped the still-pending snow on the next tick. ReceiptReplay
retains that ordering failure. Within a half-step of the sweep we
now prioritize the middle of the body. That cannot prevent exposure
when the server lacks time for the whole volume. An additional end
drain may consume the remainder of the same tick's time budget.
The independent receipt audit checks each publication in sequence,
including a first impact between the two drains.

Peak47 is a failed control. The peak backlog was 4,281 and the turn
left survey coverage at step 52778 with 79 edits still pending.
No filter return was confirmed. There is no gameplay opt-in here.

### Ridge admission after a change in altitude

The west50 helm pass reached 133.24 m/s on approach. Its coordinate
trigger refused ownership at 48212 with no edits. The regression stores
15 pre-step poses, the full 2,436-block Endeavour 5 survey and saved
terrain near the bow. It uses the measured undeformed model centre
of the same stock variant from peak47, excluding grass and single snow
layers. It checks nominal collision geometry only.

The replay finds 0.717 m of separation at 48182, then 0.102 m and
a 0.067 m intersection. The new query compares the separating lower
bound with the caller's travel bound. The original one-metre native
release query remains unchanged. No positive clearance is certified
for invalid inputs or sweeps beyond the six-metre test envelope.
This still requires a complete terrain survey and a conservative
motion bound supplied by the adapter before it can own a ground pair.

The approach and return queries skip empty Z runs with a separate
immutable copy of the surveyed occupancy bits. Retiring a simulated
cell must not remove an obstacle from the native clearance query.
The extra storage is bounded by the existing 131,072-word index limit.
An unindexed sparse region still takes the exhaustive path.

On west50, three alternating CPU runs of 48 measured passes following
48 warmups each (-Xbatch, one active processor) produced the same sum
of separations. Median CPU time for 576 queries fell from 1,000 ms to
232 ms. The individual runs varied from 968 to 1,323 ms before and
227 to 416 ms after. These are isolated query costs, excluding world
sampling, solving, editing and replication.

### Looking up a pending terrain edit

In step53 the server observed pending terrain in the pilot box on
four ticks. On the first it had to search 6,727 published failures
for three occupied positions. The old diagnostic could consume edit
time just by walking the backlog. A committed cell now stores a
write-once receipt number. The game-thread lookup uses the immutable
terrain directory and the acquired batch limit. It must never hit the
mutable physics-thread tile cache or use a later batch to authorize
an earlier removal. No world mutation, permission or retry occurs in
this query.

The ridge replays verify lookup at every terrain failure against
the ordered solver log, both before and after its publication. The
lower run produced 107 ship and 2,248 terrain losses. Constant lookup
cost cannot ensure that world edits fit the available time.

### Compression against a failing terrain layer

On the lower Ridge replay, the old solve assigned zero hull travel
when a rock face failed after 0.279534 m of a 1.263494 m closure.
The hull was carrying the same load and should already have shortened.
Solving past first failure can also charge ejecta against travel through
the next layer. Find the first failure from the force at both stroke
limits, then solve for the surviving face at that load. The stationary
mass flux uses the square of the terrain share of the stroke to that
instant. The protected floor keeps its non-yielding contact law.

MaterialTransfer exercises both directions and the reload ramp. Ridge
checks every trial failure on the two 2,436-cell hull replays, including
equality of force, a positive stroke on each side, both capacity limits
and the total displacement bound. The lower 50-step control finishes
at 75.57 m/s with 95 hull losses and 2,100 terrain losses. Of 43.337 GJ
transferred, 1.251 GJ went into material, 20.391 GJ into moving earth
and 21.694 GJ into inelastic losses. The counts are observations.

### Terrain coverage during delivery

Direct55 hit at 135.08 m/s and still carried 52.74 m/s along world Z
when the next step left the surveyed region. Only 3,583 of 4,086
receipts were acknowledged. Survey reproduces the refusal using the
last complete input projected one step, then checks one second of
coasting with the additional seven loaded chunk rows. This is a
bounded experiment. The general case requires moving, revision-checked
coverage even while the server is behind. Restoring native collisions
inside an unacknowledged cut remains unsafe.

### Replaying reach57

The stock Endeavour 5 reached the lower mountain at 132.393 m/s.
The wider survey included 1,789,159 colliding terrain cells. Release
succeeded with 0.863 m clearance. The independent save check matched
230 hull and 23,359 terrain edits. There were 8,598 pending edits at
peak and pilot obstruction on 24 ticks. Loaded callback p95 was 39.94 ms.
None of these measurements satisfies the overall live gate.

ReceiptReplay recreates the fifteen edit opportunities on tick 941.
On tick 942 the pilot reached cells 1209 and 1343 at boot height.
Six cells in the lower fall allowance had taken precedence. Within
each sweep segment the server now visits heights by increasing
distance to the torso. Every edit still needs a published receipt.

The profile of mate56 showed repeated evaluation of the same reload
curve for one face within a single cut. Reuse the unprojected ramp
and stress only for the current cut. All fourteen executions of the
50-step Ridge control on each build gave identical physical output.
Over the last eight, median thread CPU time was 201.44 ms before and
197.89 ms after. The ranges overlap. This does not resolve long frames.

The 779 rows of ridge-load.txt.gz come from reach57. Fields are callback,
mass, measured XYZ velocity, game-thread air force estimate, effective
unmodelled force from the next host measurement, and velocity after drive,
gravity and contact alone. ForecastCheck only reveals the effective force
for scoring after predicting each step. GroundPrediction uses previous
motion and clears its history at handoff or a callback gap. The p95 linear
error in this replay fell from 0.002169 to 0.000143 m/s. Neither estimate
is an extra force or a new source of work. The experiment assumes an
isolated pair, and does not distinguish other contact from air load.

### A turning Endeavour 5 against rock

In auto58 the server applied 196 ship and 8,207 terrain removals at
135.14 m/s initial load. The real adapter ownership snapshot was used
before resistance and observation. The experimental solve then refused
step 53528 with 136 original cell overlaps. The prior 207 intervals were
reconstructed from the full hull, observed materials, saved terrain plus
removed cells, and recorded host inputs. All work values agreed within
0.01 J and all failure counts matched. The rejection reproduced.

The reconstruction also exposed a separate density error. Step 52346
diverged by 40.14 MJ without a grass block's state suffix. The text
`snowy=false` matched the snow category even on bare ground. The
reference solver now classifies by the registry path before properties.
This changes future trajectories. The turn fixture preserves the
original flight's accumulated compression.

The first row of ridge-turn.txt.gz contains the last LAND INPUT. Rows
after it contain side, x, y, z, state, crush work, slip limit, remaining
work, three widths and three offsets. It retains the full ship and a
neighborhood of unbroken terrain for that one step. Two edge axes
alternated as the latest entry on the same hull and rock pair. Each
iteration therefore cut a different face with a different mass flux.
For a tie within the reload resolution, use the shorter cut after the
last entry. This leaves the swept time unchanged. RidgeTurn checks both
32 and 48 passes, material plus ejecta and inelastic work, swept mass,
linear momentum and angular momentum. Both runs converged on pass six
and transferred 2.473 MJ. No iteration budget was raised.

### Pressure doors on the moving hull (#1008)

The corner60 helm flight stopped at edit 6357. The proposed failure at
(-28669956,130,12290051) described a closed pressure door. The game
thread found the same door open. Treating this as a successful removal
would charge work for empty space. DoorImpact now binds all six moving
doors in the 2,436-cell Endeavour 5 survey and checks that stone in the
open aperture costs no work, occupies no solid pair and issues no edit.

The flight harness reads the mapped door states before publishing its
solver. It then projects changes from the server door listener through
the existing copy-on-write snapshot. This covers transitions before
the contact step. It does not authorize changes between issuing an edit
and its acknowledgement. Identity and state checks still apply there.

### Server edit opportunities between ticks (#1008)

The two obstructing receipts in door61 arrived after the last observed
drain and before the next player sample. Polling only at the two tick
boundaries can waste some of the edit allowance. The experimental
EditWindow.Signal posts one server task after a physics publication,
coalescing bursts. It must use the same EditWindow as both tick hooks.
The server reads the latest published batch. The physics thread never
reads Minecraft blocks. ReceiptReplay tests a publication during a
drain, exhausted budget, queue coalescing and shutdown. Regular tick
polling remains necessary if a notification cannot run.

The light62 measurements also exercise FlightSectionsTest. In the last
frame before ownership, normal light polling ran 31 of 315 jobs. This
was faster than the estimated new arrivals but too slow to clear old
jobs before impact. The FIFO experiment now also estimates how many
jobs must run within half the view distance, leaving the rest for
compilation. The one millisecond admission budget is unchanged. Only
seven of 60 sampled sections were compiled during light62. The physics
run later left its surveyed volume after 17,112 edits. Every removal
was present in the save audit, but there was no safe handoff.

### Descent below the mountain survey (#1008)

Survey.descent starts from the last measured orientation before light62
step 54182 and advances spin once to the refusal position. Even with
zero pending edits the whole original hull must stay inside the survey.
The previous lower bound of 98 fails immediately. A survey down to 86
also covers a second of continuing gravity and rotation with the measured
initial velocity. This is a replay of the coverage guard only.

For paged surveys, keep the target material, remaining work, committed
shape, index and receipt from the beginning. Allocate the four trial
vectors only on first sweep. In a 176,000-cell stone prism (80 by 22
by 100) the third construction under Java 17 allocated 73,731,864
bytes before this change and 45,571,880 after, measured on the calling
thread after preparing the source list. This shifts allocation for the
touched subset into sweeping. TerrainIndex checks that position queries
still work without the vectors. RidgeTurn still converged in six passes.

### Waterlogged cave contact (#1008)

The react65 flight reached a waterlogged pointed dripstone at
(-2203,99,-2610). Server edit 17011 was refused even though its block
state still matched. The state-only veto in FabricTerrainFracture
disallows fluid-bearing cells. The solver had already admitted an
excavation. The survey can now mark this cell as protected before
solving. Protected cells carry load without an excavation receipt,
ground material loss or ejecta. A positive eligibility check still
requires live position, access, identity and break-event checks.

Fall exercises the actual 1,062-cell surviving hull from belly4 on
protected dripstone with excavation globally on and off. Previously
the former charged excavation. Both now lose 194 additional hull cells
over ten loaded steps, with 686.001 MJ paid by the hull. The surface is
a full voxel envelope. This does not verify partial dripstone geometry
or the interrupted mountain flight.

### Forward-only interlock after the first reversal

The straight81 seated helm run held forward thrust without the extra Up
input used by earlier response probes. Both 2,436-cell Endeavours were
unshielded, in space, with the ordinary damage path disabled. At 100.15 m/s
the saved ships lost 482 and 1,183 blocks. Only 492 edits had reached the
server by the first reversal. The host then refused step 32027. This is a
failed flight, including an incomplete host energy audit.

`straight100.real.frame.gz` preserves both poses, drives, inertias, resistance
quotes and 4,872 cell states entering that step. During the failed solve the
residual oscillated between bearing planes. One improved trial postponed
the single restart until pass 22, too late to settle within 32 passes.
For two moving hulls the solver now checks after a full correction history
whether the most recent half has made any progress. If stalled it restarts
once using the existing tie resolution. Foundation support keeps its own
restart criterion. Neither the budget nor the acceptance tolerances change.

The replay takes 25 passes and charges about 13.57 J of further material
work without repeating any of the 1,665 prior failures. Offsetting one ship
laterally by plus or minus one micrometre also has to converge and conserve
momentum and work. The 389 original box intersections still prevent return
to native physics. Resolving this one step does not certify safe handoff,
timely client delivery or gameplay performance.

### Rechecking empty gaps

In the straight100 interlock, 323 candidate pairs required 7,811 full
ordering sweeps in the final solve. A pending pair now remembers the axis
that last separated its boxes. On retry it recomputes the projections
and supports at both endpoints using the current axes. If that single
axis no longer rules out the contact, the complete sweep runs again.
The check does not replace a scheduled contact's work calculation.

Across straight100, cpu100, press100, slide100, lock30, bearing100 and
window100, including their remote geometry variants and refusal probes,
the instrumented full ordering sweep count fell from 105,019 to 32,010.
All 67,086 work sweeps remained. The 14 final step results matched exactly.
Replay independently repeats a full sweep behind each successful shortcut
and fails if a hit was omitted. Counts exclude those verification calls.
This measures work in the search, not end-to-end server tick time.

### Mass admission before host submission

The scalar mass ledger now lives alongside the VS contact solver. For
a two-survivor response, `ShedMass.check` runs inside the read-only cut
decision. It checks both histories, the exact surveyed cell identities,
the frozen per-cell masses and the remaining scalar inertia of both
bodies before either side can commit. A partial compression carries
material work but does not export a whole voxel's mass. The update uses
the same parallel-axis calculation after commit. The replay verifies
that an invalid mass on the second ship leaves both bodies, their work
and the published failure prefix unchanged.

This route needs two dynamic survivors. A terminal hull with no remaining
body needs a separate final transfer before normal gameplay can use this
path. The full-ship sweep checks the surviving mass, centre, impulse,
angular momentum and energy after each accepted interval.

### Loss of the last voxel against a fixed foundation

The 300 m/s vertical control in Erosion uses the full Endeavour census
and a protected bedrock surface. A tiny rotation of a flat face used to
switch its entire reaction between opposite corners. The first interval
exhausted all 32 passes. For a fully engaged rectangle the pressure point
now follows the first moment of a linear distribution across both face
tangents. For partial support see the flight 200 result below. The
rotating bank regression checks the withdrawal residual and unchanged material.

The first three 60 Hz steps produced cumulative counts of 0, 1,141 and
2,436 failures. Of the initial 113.229 GJ, 7.552859 GJ went into material
work and 105.676141 GJ left the surviving hull with the failed material.
These numbers are measurements. No failure count is prescribed per step.
The check balances work, linear momentum and angular momentum after
every step. Foundation preflight requires complete membership and exact
remaining mass for retirement. The final export uses the remaining body's
energy and momentum exactly once and produces no zero-mass rigid body.

This is a solver control. It does not simulate subsequent debris strikes,
retire a live VS entity or certify a Minecraft mountain impact.

### Native uptake after a two-sided cut

A server edit acknowledgement alone cannot release a pair with new
failure receipts. In the regression, both hulls have failed cells and are
separated by 200 metres. The second host sample retains its original
mass even though every edit is acknowledged and its origin is correct.
Returning control then used to succeed. Both mass ledgers now have to
belong to this solver and side, cover the full receipt prefix, and agree
with the observed masses and local mass centres. Even the accepted
round-off in those centres is included in the swept clearance margin.
Original-cube clearance still guards delayed shape rebuilds. This check
does not certify the host's inertia tensor or replace a native rebuild
notification.

### Stalled host observations

A frozen ship can still gain velocity from thrust. The recorded
stalled.txt pair now includes a replay that perturbs the reported
velocity of the frozen ship by 0.1 m/s without advancing its pose.
The original velocity equality check admitted this as new travel.
The detector compares physical pose, treating opposite quaternion signs
as equivalent. With surveyed bounds, the two-centimetre travel test
includes rotation about the mass centre. This is a conservative guard,
not a measurement of contact work. It cannot make a missing pose valid.

For a failed flight, owned_receipts.audit_drain reconciles the issued
prefix with timed server drains and independently counted saved losses.
The input must still fail the normal handoff audit. A 298.46 m/s flight
stalled after 2,604 issued failures. The interrupted save held losses
of 670 and 370, so that flight fails both checks.

### Ordered edit handoff

Issued uses both full surveys at 100 m/s. It stops the producer after
multiple advances and just one server confirmation. Retained cells
must match the solver's receipt list by identity and order. A cell
is unreadable until its accepted interval is published. Replaying a
range, acknowledging the wrong cell, or publishing after the stop
is an error. The bound is the size of the survey. This in-memory
transfer does not itself persist data across a restart.

### Stale samples after a through pass

At 287.21 m/s, the last two moving samples before a host stall
had no intersecting native cubes. The last moving centres were
80.61 m apart. At the fault only 928 of 2,607 issued failures were
acknowledged. The stopped server drain then completed all 2,607
edits. The saved hull surveys independently counted 1,449 and 1,158
missing cells. First to last delivery took 3.492 seconds. This fails
real-time delivery and the flight aborted without a native handoff.

Paused uses both stock surveys and the measured terminal spacing and
speeds to exercise a conservative exclusion check. It rejects a
crossing between disjoint endpoints and common fast motion where one
body can stop. Only an already owned, unloaded, separating pair may
use this bound while waiting for fresh host data. It must keep its
filter and continue to service already issued edits. A caller must
supply a bound on additional travel including mass-centre changes.
No pose is advanced and no additional contact work is authorized.

The 296.94 m/s diagnostic recorded ten server wakeups with no
confirmed progress. The window-bound signal checks the remaining
allowance both at publication and on the server thread. Exhaustion
can suppress a wake, never a receipt. Polling at the next server tick
is still required. ReceiptReplay exhausts the allowance while a task
is queued, then checks 1,000 subsequent requests and the next tick.

### Inertia of the remaining hull on the Classic host

The initial reference and three final censuses in `rebuilt.txt.gz` are from
ridge102, ridge105 and ridge100. The first line is the physics body's initial
mass, scalar moment and model centre (XYZ). The next 2,436 lines are the shipyard
coordinates and kg of the Endeavour 5 blocks, using the recorded block keys,
the VS weights and the strategic overrides in voidcraft_five_class.json.
For each run a line with the run name and final observed properties precedes
the zero-based indices of saved hull removals in server delivery order.

RebuiltInertia replays only membership changes. The old mean diagonal
subtraction missed the first wreck by 100,689.59 kg m². Keeping all six
independent tensor components, subtracting the departing cells and applying
the parallel-axis correction before taking the mean column length reproduced
all three final moments within 0.26 kg m². This held for both individual edits
and one batch. The intrinsic moment per kg is inferred from the measured
intact ship. The model is empirical and specific to these isotropic Classic
measurements. It does not imply access to the native implementation.

Use `COAST=true bash run.sh` in this directory. Erosion also checks that
the native body cannot resume with the right mass and centre but the old
moment of inertia. The projected tensor is used for the scalar response and
rotational energy export. Applying it to an anisotropic host, incomplete
census or a different voxel scale would require separate measurement.

### Underside impact with both mass centres changing (#995)

In the isolated integrated run keel112, both stock full-size ships took off
under helm input. The Endeavour 5 struck the Endeavour from underneath at
55.43 m/s closing speed. All 1,127 paid losses matched the saved world.
The flight **failed** before the fall. The first unresolved step was 26120.

Run `java -ea -cp "build:$jar" dev.voidcraft.adapter.vs.contact.Replay keel112`
after compiling with run.sh. The recording includes both native masses and
moments plus six extra components of survivor velocity before the drive
and gravity. This separates native linear motion from the velocity at the
remaining hull centre when reconstructing the moving thrust lever.

The contact solve converged in 11 iterations. The final geometry check
rejected an already damaged hull plate withdrawing from strategic plating.
Penetration along the limiting face decreased from 4.101 to 2.570 mm.
The two centres opened by 10.538 mm. The old withdrawal check required
an edge pair whenever initial compression exceeded the 3.995 mm ramp.
For a face, require the same supporting corner throughout the swept
interpolation, both plates previously damaged, the excess recovered by
centre motion and the final separation deficit within the ramp. Keep
the raw intersections for release. No extra impulse drives them apart.
The replay accounts for 27.311 MJ and 18 new failures. Ten residual
overlaps have unloading evidence. The 995 intersections of full cubes
still prohibit returning the pair to native collision.

### Two-ship callback and publication boundary

PairBridge uses both 2,436-cell ship surveys and the measured 100 m/s
approach. It exercises the adapter's ShipContact with gravity. The first
427.65 kJ interval deforms the surfaces without removing a cell. The
following interval fails two cells. During both intervals the host first
rejects the proposed reaction, then a permission check refuses the local
work. Retrying with both permissions reproduces the impulse and the
uninterrupted solve's work. The test also rejects reusing a submitted
step and checks the server receives exactly the original cell identities.

ShipContact is an isolated pair boundary. The caller must acquire and
retain native exclusion, supply current loads and permissions, confirm
server edits, and arrange a safe release or recovery. Adding the boundary
does not activate it for normal worlds.

### Rolling after the second impact (#995)

Keel113 completed 67 loaded pair intervals and returned native ship
collision with all 1,444 removals applied. The upper wreck fell at
42.46 m/s and lost another 323 blocks. At physics step 31856, the solver
ran out of iterations while rolling. The floor113 fixture carries the
758 remaining cells, gravity, measured loads, scalar inertia and last
support impulse. The legacy grass estimate gave a false pass at 828.74 J.
Reconstructing the grass quote from hardness and blast resistance of
0.6 each reproduces the live failure. The previous bearing force and a
full first correction alternate between a high load and no contact.
Bisect only that first trial correction on the loaded support path.
The converged reaction delivers 814.07 J of partial work in 20 passes,
with no unaccounted overlap or new failure. The 32-pass cap is unchanged.

### Ongoing contact between two damaged plates (#995)

Keel114 recorded a different outcome at 64.64 m/s. The upper and lower
ships lost 1,427 and 128 cells. They were still touching after 1,838 loaded
steps. At callback 38600, one hull plate and one strategic plate carried
1.929 mm of inherited compression into a 2.064 mm elastic range. Tiny
changes in closure could switch a large impulse on or off. Restarting
from the last reaction or damping the search did not resolve the recording.

Retire the same inherited allowance over the same displacement interval
with a cubic transition. The incremental stroke now has unit slope at
both ends. This eliminates the square-root singularity at initial loading,
without charging an opening surface or changing intact material prices.
The recorded step converges in 19 passes, with 3.262 kJ of work, no new
failure and two certified residuals. Removing the plate-specific evidence
makes the step unsafe again. The older reload fixture now retains ten
raw intersections, five requiring explicit evidence instead of four.
All full-cube intersections remain relevant to native release. This one
interval provides no evidence that the ships ultimately disengage.

### A rotating contact can change its limiting axis (#995)

The first live run with continuous reload (keel115) stopped at 26276.
On the fifth interval of the older seven-step burst the same error
occurred after the impulse converged. Both recordings now require the
specific reloading plate pair to retain its proof. Removing the proof
must fail the final geometry check. The allowance is the projected
bearing depth less the stroke actually charged on the new limiting axis.
It must be smaller than the inherited compression, and the remaining
material must independently fit that allowance in the final geometry.
A larger original-face estimate cannot be used as an exemption.

The live run stopped after 373 paid edits. Its replay adds 192 failures
and 556.519 MJ in the next interval. Those are offline results. Burst
preserves the previous 730-failure regression with its original law
alongside the new 729-failure trajectory. Linear and angular momentum,
kinetic work, receipts and geometry remain checked at every interval.

### Floor 119 and the launch pads

The isolated, seated Endeavour pair in keel119 lost 1350 and 102 cells
at 60.295 m/s. The upper hull fell at 41.09 m/s at the first loaded ground
step and lost a further 328. The two claims accounted for 4.489 GJ and
1.002 GJ of irreversible work. The final save contained 3092 cells.

At recorder step 43928 the remaining 758 cells were moving slowly but
could not support the required moment. Rest uses the captured pose, previous
reaction and surviving geometry on a uniform protected grass plane. Static
arrest must fail. The earlier dynamic solve exhausted 32 passes. Bisecting
a strongly reversed residual before adding it to the secant history closes
this step in 24 passes at 829.345 J. The work and both momentum checks
remain unchanged.

This isolates one failure mode. The flight also had two temporary launch
pads above the grass. The 19690 surveyed cells included 3306 extra cells,
exactly two 29 by 57 pads. The saved floor after scenario cleanup contained
only 16384 grass and dirt cells. The control cannot certify that mixed
surface. Eight ownership observations also failed on the live recording.

The second floor119 control adds both launch pads in the measured
128 by 128 window following the stock scenario geometry. It uses
grass throughout below the pads. The saved world had a mixture of
dirt and grass at that elevation. Starting the search from zero on
this stepped surface ran out of iterations. Reusing the last bearing
estimate for protected terrain closes the new case in 15 passes at
855.362 J. The local contact calculation still treats the individual
sides, corners and materials separately.

### Keel 121

At step 25496 the initial projected compression of cells 2295 and
4709 was 4.00145 mm. The closing pair reached 4.01372 mm with only
3.99194 mm of projected elastic travel. The former reload law charged
12.38 micrometres of stroke. That left the pair over its elastic limit,
so the final geometry check correctly refused the entire proposal.

The new trial pays for at least the excess during renewed closing,
bounded by actual stroke. The same independent geometry check still
rejects the pair without its own residual entry. The recorded step now
resolves in 29 passes with 36.351 kJ, zero new failures and three
certified partial contacts. This work was absent from the failed live run.

### Flat bearing surface in a mixed survey

Flight 123 failed on the 961-cell wreck at step 31772. The replay reads
the exact 19,168 floor cells from floor123.rows.gz (x, y, z, run length
in x, crush, slip, block state). The ice platform far from a contact on
grass prevented recognition of a continuous bearing surface. At a seam
the trial charged 2,810 J over 1.51 nm of sliding travel with the nominal
point already lifting. The solve exhausted 32 iterations. On a protected
floor, verify a complete local patch around the swept hull cell before
using continuous support. Individual tiles still apply at edges, material
changes and steps. Rest compares this survey with a flat control. Both
spend 68.19 kJ in seven passes and agree in translation and spin.

### Using scheduled loads before collision submission

The isolated keel126 hook collects world and body torques, central forces
and world forces at rotating arms after the normal Java force queues and
before physics dispatch. It then solves, submits only the new commands and
checks the resulting wrapper trace. This requires an implementation-specific
hook. Production has no hook enabled. A body-relative force is unsupported
by the experimental collector and invalidates the run.

HostLoads supplies the moving arms and torque to each orientation trial.
WrenchTest removes the two known contact commands per ship from the real
keel125 strike, reapplies them once, and predicts the next speed and spin
for both ships. It also checks a free interval on the descent. With the
prior single-lever forecast, spin missed by 1.40e-5 rad/s.

In keel126 the 60.16 m/s ram cost 1,433 blocks and 4.370 GJ. The 45.15 m/s
landing cost 296 more and 1.088 GJ. The save held 3,143 survivors. Fourteen
secondary observations crossed generation changes. The original coast audit
rejected step 26738 because a single rotating lever did not explain the
correction. The measured check uses only loads before VCLOADMAP to predict
the coast sweep and checks the contact commands after that boundary. All
99 pair intervals after the unrecorded claim had matching commands.
Use host_balance.py --ships with the two VS IDs in survey order on a full
capture starting before claim. Missing bindings fail this check.

At step 36440 the 797-cell rolling wreck exhausted the solve budget. Tiny
changes in the sign of the linear residual triggered repeated bisection
and a restart at zero load. Only bisect when the earlier correction could
actually move the projected centre by more than the sweep resolution.
The replay includes the exact applied loads and full pad. It converges in
nine passes with 797.725 J. Final tolerances and the pass budget are unchanged.

### Keel 127 on the exposed pad edge

All 172 measured intervals of ship contact had scheduled load evidence
before the solve and matching commands on the two bound native bodies.
The largest measured next-speed error was 3.62e-10 m/s and spin error
7.91e-10 rad/s. The independent survivor energy estimate still differs
by +471 kJ. A successful dispatch check does not close that ledger.

The 920-cell wreck then rolled onto the edge of the launch pad. A
projected overlap was still being charged as the pressure point lifted.
On one rejected trial, 929 J divided by nearly zero sliding speed
produced an impossible impulse. Limit compression on exposed protected
tiles to normal approach at the pressure point over the loaded part of
the sweep. Keep the full final geometry check. Replay the exact forces
and mixed ground with Rest. Step 35930 now spends 44.629 kJ in 15 passes.

### Receding plate corner in keel124

The measured 25280 interval failed after the reaction had converged.
One of 24 residual contacts was still uncertified. Both plates had
already yielded. Their centres opened by 198.5 μm, recovering the full
163.4 μm excess. Rotation of the same supporting corner left 0.85 μm
above the projected travel even as total overlap fell from 4.158 to
3.995 mm. A tensile impulse cannot repair a previous step.

For a withdrawing corner only, treat the extra projection as unresolved
if its equivalent displacement on the quadratic rising curve is below
the same geometric resolution as shared entry. Require both prior cuts,
the same corner throughout, full recovery by centre motion and an actual
decreasing overlap below the sum of the two elastic strokes. Retain
all raw overlaps. The test moves the face back by 10 μm, reverses the
opening, and separately removes each plate's history. All must refuse.
Both replays spend 49.712 kJ and certify all 24 contacts without new
failures. The 1,635 full-cube intersections still forbid native release.
This criterion is a model assumption awaiting further flight validation.

### Survivor velocity and rolling support in keel128 and keel130

The carrier can still contain removed mass. Flight 128, step 26210,
caught a discrepancy of 0.470 mm/s in the upper hull. After integrating
queued forces over all 20 host substeps, the remaining error was the
difference between the final spin and the work sample crossed with the
change of lever. PairBridge applies the captured external forces on
a pair of stock hulls. The Python replay independently reconstructs
the change in velocity from the measured forces, contact impulse and
surviving mass. Keep the work sample for material and export accounting.
Use the rate integrated with the orientation for the endpoint correction.

Flight 130 at 56.34 m/s lost 1,119 upper and 76 lower blocks. Across
232 measured ship intervals the peak survivor discrepancy was below
4e-10 m/s and the net energy discrepancy was −0.216 J. The upper ship
subsequently lost 286 more blocks on protected ground. The run failed
at step 35432. Rest replays its 1,031 remaining blocks against the
16,848 surveyed terrain cells with the recorded external forces.

At the fourth trial the force residual had decreased to 1.58 N s but
a rolling moment over 1,000 N m s remained. A reversal in force alone
triggered repeated bisections and a restart. Compare the combined
force and moment residuals using the inverse mass and inertia. This
changes the search direction only. The replay converges in 12 of the
same 32 passes and consumes 1,264.161 J without a new removal.

### Pressure on rotating contact patches in keel132

In the 52.52 m/s underside flight both hulls were separating at their
centres by step 26390. The 858 earlier removals had all been applied.
One locally loaded pair still swept 0.6 mm, but its original pressure
point was opening with effectively no slip. A rejected trial tried to
pay 249 J using a speed below 1e-10 m/s. The resulting impulse was never
submitted. The frame includes all 4,872 cells and the queue file records
the twelve original external commands.

On the retry, for previously yielded faces in contact throughout the
interval within projected elastic travel, compare the closing patch at
both ends when the starting relative motion cannot account for even
the mean speed of the closing ramp. Use a common momentum reference
for both endpoints. The stroke, convergence tests, geometry checks and
work equation still apply. Replaying the frame spends 505.859 kJ over
21 passes, with zero new failures or unresolved contacts. Applying the
same correction indiscriminately also changed stable sliding contacts
and broke the 5 m/s control and cpu100. Both remain regression checks.

Flight 134 rolled through 45 degrees on protected ground at step 29162.
The replay keeps the 1,102 surviving hull cells, 18,240 surveyed tiles
and the forces recorded before dispatch. Selecting the loaded face from
the guessed end pose flipped a whole row between intact and compressed
faces on successive trials (4.19 and 25.9 MJ). Pick the dominant local
axis at first contact, using the initial pose for inherited contact.
The patch still rotates over the interval. Rest now resolves this step
in seven passes with 22.774 MJ spent and five failures.

### Remote higher terrain in flights 135 and 130

At 39368 in flight 135, 69 corners of the 951 remaining hull cells
touched grass at −60. The closest hull box over ice was still 0.464 m
clear of it. Using the highest of the 18,994 surveyed tiles as the floor
made it impossible for the wreck to rest. Rest uses the recorded pose,
inertia and preceding load. It requires linear, angular and work closure
on the grass and rejects the same pose with a block added under a loaded
corner at (−35, −60, 47). The protected ground check now bounds the
swept hull through braking before selecting a single support elevation.
A step edge with incompatible heights still requires a dynamic solve.

In 130 the 121 grass contacts were also entirely clear of ice, which
started at z=56 while the low hull ended below z=28. Require the same
balanced support in that case. Rest still runs the original dynamic
regression independently on the same frame.

### First strike on the edge of the raised pad in flight 137

The upper ship retained 1,298 cells after the 54.14 m/s underside strike.
At step 30674 it descended at 41.37 m/s. The first contact converged in
work but failed the geometry check. Plate 429 swept 87.816 mm into ice
tile 8466 along an edge axis. The mean pressure point moved 87.431 mm
during contact, leaving 0.384 mm of unsupported overlap. The host
rejected all ground work. Rest includes the whole ship, 19,690 surveyed
terrain cells and the original external commands.

For new contact that persists to the end of the interval, account for
different normal speeds across the rotating box. Limit stroke to measured
closure and the leading material's normal travel, and require sufficient
normal approach over the host interval at the pressure point. A departing
ledge or inherited contact still uses the pressure point alone. The
recorded frame resolves in four passes and spends 2.429491 MJ in partial
failure with no new removals. Its geometry, work and both momenta are
checked independently.

### Mapped centre trajectory in flight 138

The 57.77 m/s underside run failed at 26810 after 1,376 losses. The
solver had already accepted the prior interval. Despite accurate velocity
and spin, the measured host reached 125 surviving shape intersections.
The limiting pair opened from 8.151 to 7.779 mm, outside its combined
3.989 mm reload travel. Replay requires that inherited state to refuse
without spending or pulling the ships together.

TrackedPath uses all 4,872 cells. For the first 16 callbacks it verifies
the historical work, impulse and failure count. The old trial integrated
the centre of the surviving hull as though it were the native centre.
Classic integrates the older assembly, with a constant command that
compensates at the endpoint for a jump and rotation of the mass arm.
The maximum discrepancy was 13.308 mm. The extra translation of the
material relative to the isolated solve is the change in the rotated arm
less the integrated arm velocity and the ramped host correction. This is
a change in swept geometry only. Keep the physical work and torque
reference. The replay checks the orbital position term separately.

Compare each predicted centre at the recorded impulse with the following
measured position of the same model point. All 34 measurements must match
within 1e-7 m. With the corrected path in the last trial, 26804 spends
62.970 MJ over 12 passes with no remaining shape intersection. Run
`host_balance.py client.log --submitted --gravity-y -10 --ships 6 7 --position`
on new flights with those engine IDs. The final interval lacks a successor.

## Power loss during the transfer to ground contact

In integrated flight 141 the hulls separated after losing 112 and 10
blocks. At the next survey the idle pad at (-28669948, 129, 12290053)
had gone offline. Exact string comparison aborted the ground solver.
PairBridge checks both transitions and a partially cut survivor. The
comparison is limited to sealed history. The next survey must still
match every surviving location, shape and resistance. A change to the
machine, motion, facing or charge still invalidates the transfer.

With the same brake input, flight 142 hit at 22.52 m/s. All four idle
transporter indicators went offline. Ground contact resumed with 2,276
upper hull cells after 160 upper and 15 lower losses. The fall at
35.59 m/s cost a further 495 cells and 1.763 GJ of work. The census
matched 4,202 survivors from 4,872. The landing audit covered 2,017
intervals. This used protected terrain and an isolated editor.

## Forward helm trials in space

The pilot used the Survival helm with two full stock Endeavours in a
prepared corridor. The diagnostic adapter took the collision, with
shields and ordinary crash damage off. The forward command remained
active. Work includes subsequent loading while caught. Energy carried
by removed material is recorded separately. For a complete native queue
trace, run the following from verification/helm-impacts on the raw log.

```sh
python3 host_balance.py "$LOG" --submitted --gravity-y 0 --ships 6 7 --position
python3 client_delivery.py "$LOG"
python3 contact_cost.py "$LOG" --physics
```

| Trial | Speed (m/s) | Target losses | Pilot losses | Work (MJ) | Export (MJ) | Server at turn | Client at turn |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| orbit147 | 5.045 | 2 | 4 | 17.84 | 0.045 | No turn | No turn |
| orbit148 | 9.966 | 4 | 5 | 74.24 | 0.25 | 9 / 9 | No turn |
| orbit149 | 49.876 | 120 | 357 | 1,579.54 | 308.48 | 477 / 477 | 477 / 477 |
| orbit143 | 100.146 | 475 | 1,176 | 5,316.82 | 4,336.03 | 397 / 1,651 | 461 / 1,651 |
| orbit144 | 30.072 | 76 | 63 | 611.51 | 19.45 | 136 / 136 | 136 / 136 |
| orbit145 | 11.299 | 4 | 5 | 92.20 | 0.32 | 9 / 9 | 9 / 9 |

The last two columns use independent first outward samples and only the
first compression's failures. Three more cells failed later in orbit144.
The client sees block occupancy on a tick. A rendered frame can lag that
observation. In orbit145 the first frame was stationary. The second was
approaching with identical intact occupancy before any removal.

Orbit146 missed when arena placement displaced the second ship 40 m
sideways. The save retained all 4,872 occupied cells. Orbit147 and 148
used 2% and 10% forward respectively. A powered ram is unsuitable for
certifying gentle docking. Orbit148 showed all nine losses by client tick
144. None of the 291 client samples showed an outward velocity. The
client timing audit therefore fails as intended.

In orbit149 the target lost four of eight main engines and all four
reactor cores. The pilot lost three lift engines and one engineering
console. The deepest losses along the original longitudinal grids were
14 and 16 blocks behind the leading occupied planes. This includes air
gaps. A total of 96 loaded intervals exceeded the 60 Hz physics budget.
Four delivery ticks exceeded 50 ms. The last loss reached the client on
tick 285 and its first outward sample was tick 286.

All six impacts failed handback. In orbit143 the target pose stopped at
step 34061 following 505 completed solver intervals. The audit rejects
the aborted run. The table gives the observed counts before the fault.
During delivery the server took a median 96 ms between tick starts.
Eight of 18 ticks exceeded 50 ms. In the other five impacts the ships
remained interlocked at shutdown. These flights do not qualify the
ordinary server path or establish safe release.

## High speed refusal and worker handoff

The 1,770 client tick cutoff in orbit150 occurred about a kilometre
before contact. Orbit152 instead kept recording through the high speed
approach. At step 48635 radial closing speed was 299.83 m/s and axial
speed was 299.99 m/s. The next three paid totals were 4, 92 and 261
lost cells before a refusal at 48653. The game world had 195 edits at
that instant and all 261 in the save. No subsequent work is credited
to the live run. Its end-to-end ledger fails.

FastPass reads orbit152.txt.gz. The first 4,872 rows hold the measured
cells with the resistance and slip quotes from that run. Each following
interval contains the engine inputs, the pre-reaction force queues and
a dot delimiter. The first six include the original STEP records. The
last contains inputs only. The replay requires agreement with the six
committed intervals, additional paid failures within the original solve
budget on the seventh, closed work and no surviving overlap.

At 48653 the previous iteration alternated between leaving about 6 nm
on one side and 5 nm on the other. Each remnant could take load from
the next layer. The retry now treats the failures as simultaneous only
when the swept closure covers both strokes and the difference falls
within the Classic centre measurement precision. Both full costs enter
the work balance. The replay took 28 passes for 493.16 MJ, with another
179 failures. This is a replay result only.

Orbit154 dispatched the two-hull build in 25 ms. Both hulls were ready
after 299 ms, well ahead of first contact. At 100.146 m/s the target
lost 478 cells and the piloted ship lost 1,176. The physics thread
observed 910 server edits at first reversal. All 1,654 were visible by
the first outward client sample. At step 34085 the target repeated its
pose. The test rejected that step and could not release the pair.

### Server delivery during a through pass (#995)

In orbit158 the piloted Endeavour reached 295.351 m/s radial speed
(295.486 m/s axial) with its centre about 1.42 m higher. Both complete
hulls started at 2,516,200 kg. The first 80 consecutive solve intervals
through 52031 accounted for 7.692 GJ of work and 44.417 GJ carried
away with shed mass. At closest approach only 526 of the first 2,249
losses were applied. The first outward client observation also saw 526.
Tracking stopped at tick 1762 with only 848 visible. The save lost
1,456 on the target and 989 on the piloted hull including both helms.
Both reached the last depth index, including empty space.

The complete audit failed. A host pose froze for 129 callbacks across
several pauses after the through pass. Also, at 51887 the two reads
of server progress around the overlap check saw 730 then 734. Steps
52559, 52655 and 52763 had the same race. ShipContact.Result now
captures the acknowledged count once after publication. Observers
must use that number for both records. PairBridge retains the result
through delivery and checks that the live count advances independently.
This does not change the speed of world edits or validate missing poses.

The separate orbit159 control returned the throttle slider to zero
before first contact at 1.895 m/s. The two ships moved together at
about 0.947 m/s. All 4,872 cells remained in the save. Over 1,223
intervals the solver measured 2.258 MJ work with no mass exported.
They remained in contact at shutdown. The destructive-flight judge
correctly refused this as proof of destructive contact and release.
Both flights used automated Survival helm input and the isolated
experimental adapter in a prepared orbit with defenses disabled.

* In orbit176 two full Endeavours remained loaded after first contact at
  30.07 m/s. The server confirmed 173 losses. The search restarted at
  pass 27 of global sample 30437 even as the last three corrections had
  reduced the residual. FastPass replays all 910 prior intervals, checks
  the material ledger and receipt boundaries, then requires the refused
  interval to carry load without overlap in the same 32 passes.
  The fixture uses 176's stock order, material quotes, live poses, mass
  offsets, host centers and force queues before each contact response.
  The six shape bounds per voxel come from a second survey in 178 of
  the same block types at the same shipyard positions. Only two of
  the 4,872 boxes are partial. Each sample header gives the global step
  and, where available, the host work, material work, exported energy,
  pass count and first and final receipt indices.

* Orbit179 reached 30.07 m/s with the ordinary three-second residency
  lead. Both ships stayed engaged after 177 failures. Sample 26741
  oscillated between contact faces. A diagnostic search needed 37
  passes for 505.110724 J of material work. The regression preserves
  the 32-pass ceiling and checks all 481 preceding samples. Its live
  shape bounds came directly from this flight. The damping heuristic
  changes only the next proposed search point. Overlap, energy and
  authorization checks still apply to the complete final reaction.

* Orbit193 reached 100.014 m/s using the prepared adapter callback.
  Both pressure door cells on the piloted hull opened before first
  contact. The APERTURE records carry their measured side, coordinates
  and state. Replaying with the doors closed changes the work even
  before the failed interval. After 1,778 failures, a correction
  crossed from a loaded trial to zero work and the solver restarted
  with no bearing load. A diagnostic extension needed 70 passes for
  63.375763 J. The solver keeps the same 32-pass limit.
  On an unloaded restart the solver takes a shorter correction until
  it beats its prior residual. In the regression, the previous 198
  intervals still match the live work and receipt counts. Step 32333
  now takes 31 passes with no additional breaks and no unresolved
  local overlap. This verifies continuation at the measured poses.
  It does not establish a safe handoff to native geometry.

### The first touch of a rotating edge at the start of a step

The full Endeavour in flight 198 took 237 losses from the underside strike
and another 420 in the subsequent descent. The Endeavour 5 lost 15 cells.
The save contained 4,200 of the 4,872 surveyed cells. The ground solve
rejected interval 29600 at a vertical velocity of −12.64 m/s.

The floor198 replay in Rest uses 1,779 measured survivors, the 18,704
terrain cells, the previous reaction, the actual inertia, and the six
wrapper loads of the rejected step. The first contact of a light strip
with a raised ice tile was within numerical precision of the start of
the interval. The estimated pressure point moved less than the fastest
closing corner. The old speed limit on the cut left about 1.86 mm of
overlap after nine iterations, which the final geometry check rejected.

For a first touch at time zero that stays in contact, bound the measured
closure by the maximum approach speed over the rotating cell. Use the
same pressure point for moment and work. Existing penetration retains
its previous limit. The replay now converges in nine iterations, charges
81.6654 MJ and produces four receipts. It checks the work against the
remaining material and kinetic energy, verifies momentum against ground
reaction, and requires zero final overlaps. The failed live run remains
a failure independent of this replay.

The repeat at 43.70 m/s upward and 38.71 m/s downward (flight 199)
reached a different edge. A hull plate rolled away from a raised tile
after entry 44.2% into the step. At the final pose the fastest point
approached at 2.67 m/s. Earlier in the sweep the same velocity field
reached 2.86 m/s. Limiting the stroke by the final pose alone left
0.21 mm of overlap. The support bound now includes both endpoints of
the linear sweep. It limits the cut to the measured closing distance
and uses the original pressure point to compute work and torque.
The floor199 regression reconstructs all 1,673 survivors, 18,646 terrain
cells and six loads at step 29906. The corrected result spends 52.52 MJ
and issues 28 receipts in nine iterations.

### Rolling across a partially supported face

Flight 200 removed 234 upper and 17 lower cells on the ascent and 525
more when the upper ship came down. The settlement failed at step 29942.
Replay the 1,677 remaining upper cells against 18,414 terrain cells with
six measured loads. One pressure point moved almost half a metre when
the far corner unloaded. The response alternated between two moments
even with 90 diagnostic iterations.

Measure both tangent coordinates by integrating positive linear pressure
from the deepest corner. The loaded region grows continuously from a
triangle through a trapezoid to a rectangle with one corner clipped,
then the full rectangle. Check against an independent 512 by 512
midpoint sum and test each transition from both directions. In bank,
the change in torque leaves 0.151 mm of compression in place of 0.024 mm.
The seam is still withdrawing and the plate retains the same material.
Clearing the withdrawal proof still invalidates the pose.

Flight 200 now replays in nine passes with 69.7195 MJ of work and no
new failure receipts. The earlier floor198 and floor199 steps each take
nine passes and spend 81.6612 MJ and 52.5096 MJ respectively, still
producing four and 28 receipts. These are single-step replay results.

### Entry at a fraction of a picosecond

Flight 201 lost 240 and 17 cells on the ascent at 38.36 m/s. The
Endeavour then struck packed ice at 36.57 m/s. Only two additional cells
failed before step 29546 rejected the trial. The entry time was about
9.8e-13 of the step. The time-zero corner rule did not apply, and the
velocity at the pressure centre left 0.117 mm of overlap. Apply the same
support bound at any first entry that persists to the end of the step.
Keep both the duration and measured depth limits. An initially embedded
face still uses its own reload path.

The floor201 fixture has 2,194 surviving cells and 19,661 terrain cells.
It resolves in six passes, spends 22.4807 MJ and produces four receipts.
The flight itself failed. Its 4,613 saved cells cover both ships.

The first replay loader for 199–201 omitted the individual force queues,
although it applied their net force and torque. It also inferred history
from the first digit of the flight number, losing the recorded material
prices and warm start for flights 200 and 201. All numbered floor cases
now use the measured material and previous impulse. For queue captures,
assert the queue identity, input step, record count, force and moment
before solving. The results above use the corrected loader.

### Resting beside the raised ice in flight 202

The pair released and the subsequent descent ran to completion. At
43.02 m/s relative vertical speed the underside impact removed 224 upper
and 17 lower cells. At 39.63 m/s downward the upper ship lost another
589 cells. All 4,042 surviving cells matched the save. The wreck still
lost material under its own weight and failed the two-second support
requirement.

At step 35912 there were 1,627 remaining upper cells and 18,414 surveyed
terrain cells. The outward bounds of a tilted plate reached the ice at
z = 56. The actual plate cleared the ice by about 8.9 mm. Selecting the
raised surface invalidated the lower supporting grass. Test oriented
boxes against the tile expanded by the maximum travel of any corner
during braking. Preserve the original braking and endpoint load checks.
Translating this wreck 20 mm into the ledge must still invalidate arrest.
The replay loads the six external inputs before the two reaction entries.
The scalar inertia comes from LAND INPUT, which also supplies the pose.

The rotating descent survey now checks continuous bounds directly. Each
original cube uses its measured lever, linear and angular velocity and a
caller-supplied bound on extra acceleration. Include the curvature term
and fail when the swept hull could leave the acquired volume. The test
uses the full hull and a lower boundary that encloses the first pose but
excludes the later descent.

### A rolling plate leaving one tile for the next

The underside hit in flight 203 removed 192 and 15 cells at 36.50 m/s.
A 37.65 m/s descent removed 363 more. The flight failed at 31454 with
1,881 upper cells and 19,168 surveyed terrain cells. A rolling plate
crossed the seam between two packed ice blocks at z = 62. The calculated
impulse against the first tile switched from 4.75 kN s to 103 kN s
between trials. A corner leaving just before the end of a step had a
different speed bound than one leaving at the end.

For a first approach, use the same bound for departing and persistent
edges. Limit both by the actual time in contact and swept depth. The
recorded interval converges in 12 passes and spends 32.120 kJ without
additional failures or remaining intersections. This does not qualify
the failed live flight.

### Paid shape changes and body poses (#995, #1020)

`ShipContact.Result.geometry` contains the two end-of-sweep transforms and
the final shape of each changed cell. For a point in the original lattice,
subtract the reported model origin, rotate, then add the reported world point.
Do this separately on each side. A changed cell with no remaining work is
absent. Otherwise its centre is the original block centre plus its shift,
and its three dimensions replace the prior dimensions. The survey and any
restored history are the baseline. Receipt indices alone cannot describe
the first partial compression. Changes must be consumed in order, including
on steps without any removal. The adapter offers these to the prepared
survey's sink once both reactions have drained. It does not publish them
on a veto, missed drain, unclaimed interval or release.

PairBridge reconstructs the complete two-survey result from sparse changes
and compares it to the reference material after each tested step. The
adapter test independently checks the two drains. A renderer cannot use
the frame as evidence of an executed VS transform until it reconciles that
transform to the next observed host pose. These frames do not replace the
world edit acknowledgements or the native release check.

The optional offline `accepted_shapes.py` in the parent directory reads the
survey log and a capture of these frames. With Python, NumPy and SciPy,
run `python3 -m unittest test_accepted_shapes` there. The binary is a
sequence of big-endian int64 step, two lattices (ten float64 values per
lattice in record order), int32 change count and that many records of
four int32 values (side, x, y, z) and seven float64 values (remainder,
dimensions, shift). This is a diagnostic capture format only.

The first 37 intervals of vs3g use the same stock as vs3f. At step 3016,
2,040 cells had failed and testing survivors as whole cubes produced
0.962 m peak intersection. Checking the reported dimensions and shifts
gave under 1e-7 m. Over all 607 accepted intervals, peak whole-cube
depth was 0.968 m. A stalled body near Z 829 interrupted this flight.
These are endpoint comparisons, not proof of between-step clearance,
frame delivery, rendering, or safe native handoff.

### Checking the following native transform (#995)

Use `python3 accepted_shapes.py client.log logs/contact-frames.bin --host`
for the pair harness. This uses the centres and model origins from the
following host callback and the unchanged rotations from its input. Match
the dimension-local step to the logged global witness ID. The last step
has no following host sample and is excluded. Use the same capture without
`--host` for the solver's paid endpoints.

In vs3h, extending the loaded test route let the same automated helm scenario
travel to Z 1698. The maximum intersection across 1250 next-host samples was
8.76e-9 m with the paid shapes and 0.977 m with whole surviving cubes. At
101.30 m/s normal approach, the pair failed 1861 and 94 cells respectively.
Only 113 of 1955 edits were applied at reversal. All 1955 appeared in the
saved world. The client tick test still failed on 395 of 432 samples and
the recording showed the ships appearing to merge. The peak measured server
tick was 406 ms. The pair was still held at shutdown. This run fails release
criteria even though both series of pose checks pass.

## Opening pressure point during renewed contact

In vs3w a seated Endeavour 5 rammed an Endeavour 3 at about 101 m/s.
At global callback 19097 the solver refused a loaded interval after
2,114 failures. Only 1,546 edits had reached the server at refusal.
The trace in vs3w.txt.gz starts at 18263 with the 4,872 surveyed cells.
It includes the door changes, measured body poses and loads for each
interval. FastPass checks the preceding work and receipt boundaries
before attempting the refused step. The saved last header contains the
step number only. No impulse from a successful run is supplied.

The fresh intersection of two partially crushed cells swept 0.689 mm
while the selected pressure point was opening at 0.00923 m/s. As slip
vanished, allocating 54.6 J entirely to that slip produced a trial
impulse over 600 billion N s. Moving to the closing edge did not resolve
this case. While the start shapes are disjoint, their projected sweep
can still enter as the host rotates its offset surviving mass.

On the existing stalled retry, a newly touching pair of damaged faces
inside its linear reload ramp uses the mean ramp speed as the reference.
For effective dissipative speed v below that reference r, the force
coefficient is proportional to v/r² instead of 1/v. This transfers
(v/r)² of the local cut work. Share the remainder through the pair's
simultaneous reactions by multiplying the combined impulse and both
moments by total cut work divided by work delivered. At least one
fully bearing contact is required. This is an approximation over the
two bodies, without a per-member elastic stress field. Retain the
existing laws for embedded preload, terrain and first-time material
failure. Applying the change to embedded preload also failed keel132.

The recorded step now spends 812.24339 J in 17 passes, with no extra
block failure. Six perturbations of the target velocity by ±0.0001 m/s
also resolve. The replay checks the kinetic loss against the material
ledger, total momentum and angular momentum with the measured centre
transport accounted for, then checks the final surviving shapes.
The 32-pass limit and geometric tolerance are unchanged. A successful
isolated step does not establish live handoff or acceptable tick cost.
