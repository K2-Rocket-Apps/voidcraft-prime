# Endeavour contact replay

Run `bash run.sh` using a JDK 17 installation and JOML 1.10.5. The script uses the Gradle cache or an explicit JOML_JAR path. The harness has no Minecraft runtime dependency.

Each gzipped snapshot holds a refused physics step, the input states of both ships and 4,872 stock cell records. The initial hulls each contained 2,436 cells. The original solver replayed prior callbacks against the recorded input velocities, angular velocities, inertia and poses to reconstruct remaining material and local deformation. Each cell stores its body index, local coordinates, block identity, remaining joules, three dimensions and three centroid offsets. These snapshots include failed cells for provenance.

* lift100 met at 100.941 m/s and stopped at step 31811. The helm applied upward thrust after contact.
* arm100 met at 101.073 m/s and stopped at step 31247. Most of the applied force during approach was forward.
* stable100 met at 100.874 m/s and stopped at step 31385. A separating edge previously dropped the entire active portion of a contact.
* slide100 met at 101.073 m/s and stopped at step 31139. Nearly parallel rotating faces had an unstable load point.
* press100 met at 101.073 m/s and stopped at step 36155, well after all 1,839 planned edits were applied. The deeply compressed layers could jump to full resistance at arbitrarily small approach speeds.

The checks first force exhaustion of a one-pass budget and verify no net committed change. A 32-pass solve must transfer positive work, balance energy and momentum, and leave zero intersections of the compressed shapes. Full Minecraft cubes must still intersect, making immediate return to native rigid contact unsafe.

This is an isolated test of five specific difficult states. The model uses a small material catalog and fallback work, and assumes a 60 Hz outer step with 20 native substeps. It does not apply edits to any world, perform shield checks or prove live release, frame times, repeatability, or multiplayer safety. The single-step duration includes JVM warmup and is diagnostic only.

## What a replay decides

The two body rows store side, position, effective linear and angular velocities including the drive forecast, quaternion (x, y, z, w), local origin, mass and the nine model inertia entries in JOML order. The first field of the header is the live physics step. The remaining header fields are legacy diagnostic placeholders. Cell work comes from the frozen trial catalog in ReplayMaterials, in joules. This is essential for replaying the original trial. Production would need live material identities, shape and defense data for each versioned cell.

The experiment uses a swept separating axis test with interpolated projections and a clipped interval of contact. Each trial begins from the last accepted dimensions, translates into the pair frame and computes a shared impulse and two moments. The normal and shear work determine the impulse magnitude through the displacement at the common load point. A nine-component iterative solve feeds the impulse back into the predicted trajectory. Only a converged trial can update the local remaining material and body velocities. The 0.525 integration weight is the mean of 1/20 through 20/20 for the tested native stepping scheme. The 0.025 excess over midpoint is booked separately from structural work.

The checks allow 0.001 J for kinetic and material ledgers, 0.001 kg m/s for net linear momentum, and 0.01 kg m²/s for angular momentum about the world origin during this frozen-mass callback. The rejection check compares each body's pose and velocities plus every cell's work, dimensions and centroid. Separate regressions cover common rotation, a grazing edge that leaves halfway through a step, and a nearly parallel face. On a uniformly loaded one-meter square with a small linear approach gradient, integrating pressure gives a centroid displacement of gradient divided by twelve times the mean approach speed. Choosing the leading corner instead destabilized torque in slide100.

## Limits

The broad phase has a bounded dense grid for the second hull. Interpolating projected gaps is an approximation for large rotations. The pressure calculation uses the smaller projected second moment of the two boxes as a face approximation. The energy checks exclude subsequent mass changes and the integration of external forces by Minecraft. Zero intersections of reduced cells does not authorize release while uncompressed cubes could still collide. No release timeout, fallback impulse or extra block erasure is part of these tests.

## Locked wrecks and replay provenance

Run `COAST=true bash run.sh` to include 720 unpowered, fixed-mass steps each from the two approach poses. These reuse the intact stock coordinates and identities in slide100. The first attempted reload fix shortened the whole load curve and stalled at step 26 of the faster approach. The regression checks each intermediate solve and ledger. Native intersections are reported even when a run succeeds. An entangled pair may stay entangled without a separating force. The test cannot authorize restoring native contact.

All five refused states use model inertia recorded at the relevant mass change in HELMNATIVE. Earlier versions reconstructed inertia from the diagonal of an already rotated tensor. That introduced rounding error large enough to hide a later failure. Replaying each original trial with model inertia reproduced identical double values for impulse and material work across 1,177 accepted callbacks before the five stops. These are reconstructions of compressed material at the refusal, independent of Minecraft's delayed block removals.

For press100, 1,564 blocks were already removed at the first outward step. The final saved losses were 730 and 1,109 including 176 buried cells. The last accepted step still had 646 native cube intersections. The separate native motion reconstruction reached 0.01294 J maximum discrepancy, above its 0.01 J check. These facts preclude declaring the live flight accepted.

## Stale pose during sustained contact

`stalled.txt` contains both body rows at physics steps 33137 and 33143 of reload100. These are the effective inputs, with external drive forecast. Both callbacks have the same forecast on ship 2. Its last measured speed was about 49 m/s, but its position, orientation and velocity repeated exactly. Ship 1 moved roughly 0.84 m. The second row pair must fail the continuity check before attempted compression. Treating the intervening travel as sudden plastic failure would charge kinetic work for a missing integration step. The guard distinguishes this case from rest and actual rotation. This test covers detection only. Recovery while the pair is still filtered remains open.

At the first outward callback, 0.90 s after load began at 101.073 m/s, all 1,914 predicted failures had been applied. Final saved losses were 749 and 1,165. At 33137 there were still 590 intersecting full cubes. Release would have been unsafe.
