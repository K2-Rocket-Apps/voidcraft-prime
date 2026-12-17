# Helm collision investigation for #995 and #651

**Release verdict — fail.** The branch does not demonstrate that failure of a hull layer
changes the subsequent motion through the opening. Keep #643 open for owner sign-off.
This report supplements the [original ledger investigation](../progressive-collisions/README.md),
[design investigation](../../docs/design/collision-impact-investigation.md) and
[engine capability study](../../docs/decisions/0166-engine-contact-feasibility.md).

## What players experience

The original offset 100 m/s run paid 3,200,000 J on two fittings. Both one-cell paths
ended, leaving 6,265,428,818 J unspent until expiry. The new structural front follows
committed openings into connected material and saves its position across ticks.
Two subsequent full-sized scripted runs spent 6,210,298,361 J and opened 1,513 and 513
cells. The [full ledger](../progressive-collisions/README.md#the-one-block-report)
separates the measured response limit and the final remainder. This improves eventual
damage. An observer can still see the ships rebound first.

The range used to timestamp damage with the old counter before the same tick's positions
and witnesses incremented it. New headers mark alignedCrushTicks. For older traces
contact_timing.py adds one to the recorded commit tick. The last timing now precedes
the end marker. This changes the previous centered 100 m/s estimate from 0.206% to
**0.103% paid by rebound**. Even this credits all commits in the first outward server tick.
Ticks cannot order events within that tick. The measured +100 m/s approach became
−10.858 m/s on the response step. The solver saw the original hull while resolving it.

| Centered speed (m/s) | Opening work paid by first outward tick, at most | Total paid (MJ) | Openings per hull | Disabled per hull | Bow depth, cells |
|---:|---:|---:|---:|---:|---:|
| 2 | No damage | 0 | 0 | 0 | 0 |
| 5 | 44.86% | 14.27 | 4 | 4 | 2 |
| 10 | 11.21% | 57.07 | 9 | 8 | 4 |
| 30 | 1.24% | 515.07 | 77 | 26 | 8 |
| 50 | 0.45% | 1,429.45 | 227 | 50 | 13 |
| 100 | 0.103% | 6,206.78 | 1,019 | 157 | 30 |
| 200 | 0% | 14,533.01 | 2,333 | 375 | 48 |
| 300 | 0%, ring overflow | 14,533.01 | 2,333 | 375 | 48 |

[Corrected timing replay](timing.json) of the archived [031da8b97 range](../progressive-collisions/retest.json).
The 200 and 300 m/s physics streams show outward motion before witness publication.
The depth column is the deepest missing bow cell, not physical overlap. Both centered
100 m/s ships could still deliver thrust. The corresponding 300 m/s run lost every
component and all thrust. These were full hulls with controlled launches. The
[recorded wall, terrain, defense and component matrix](../progressive-collisions/README.md#reading-the-results)
spans several builds. The historical range verdicts do not test the timing criterion.

## Integrated-client reproductions

Minecraft 1.20.1 with the pinned Fabric / VS runtime on a four-CPU cloud host, software
rendering, OpenAL wave capture, seed 659. The pilot is automated. It stands a Survival
player at the ordinary console, opens it through useItemOn and presses normal throttle
and maneuver controls. Commands create ships, position the player, configure the
disposable world and query statistics. They never assign ship velocities. The vertical
pilot takes the stock Endeavour up, commands All Stop, changes bridges and flies the
stock Endeavour 5 up into it. The mountain world uses natural terrain beyond the takeoff
pad. The pilots did not manually disable every powered defense. No human-operated
multiplayer playthrough is claimed.

| Run | Observation | Verdict |
|---|---|---|
| red3, 2f64b9c56 | Upward contact 49.56 m/s. Subsequent ground witnesses 46.18 and 62.76 m/s failed to form a normal footprint. | Fail |
| ground1, same backend | Upper hull kicked upward, second helm reported about 50 m/s. Only 2.38 m/s admitted later and no primary pair spend. | Fail |
| red4 | First natural slope reached at 12.54 m/s. | Wrong speed |
| livev1 | Step 46610 changed both velocities. Ship 1 gained about 35 m/s vertically. Ship 2 slowed from 78.18 to 66.10 m/s. Generation triples 8/8/9 and 7/7/8 produced six TELEPORTED refusals. Fall at 51.00 m/s cost 1,761,016,669 J across 537 cells. | Pair missed |
| livev2 | 169 observed authored changes, all console alert lights. The 75.52 m/s first contact committed 108/16 cells. The largest later impulse was missed. | Inconsistent |
| livev3 | Alert projection guarded. No authored console edits. A 77.67 m/s witness reached the planner. Measured loss 1,561,274,553 J, normal allowance 1,518,055,270 J, 97,650,000 J offered to B, both fronts stopped, zero committed. Fall at 43.81 m/s spent 1,180,922,540 J across 391 cells. | Pair failed |
| livev4 | Another pre-filter run at 78.83 m/s paid 394.05 and 1,140.05 MJ, 123 and 17 cells. The attempted updated ship-driver overlay failed compilation and was absent. | Excluded as post-fix evidence |
| livem1 | Step 24308 along z went from 80.91 to −19.90 m/s. The primary impulse was missed. Later contacts spent 99,937,500 J on seven cells. | Fail |
| livem3 | 111.49 m/s approach. Step 33164 lost 97.5 m/s of velocity magnitude change. No matching witness. No committed ground work. | Fail |
| finalv1, 664f74f9b | The 77.28 m/s underside strike paid 151.25 MJ across 47 cells and 59.55 MJ on one cell. Another impulse lost continuity. A 43.54 m/s fall paid 1,195,137,473 J across 374 ground-contact hull cells. | Fail |
| pairhelm | Two stock Endeavours spawned. Interaction did not open the second helm. | Invalid flight |
| ridge4, with the ridge change | The pilot climbed to 204 m. The ship flew above the ridge and exceeded 156 m/s. | Miss, no impact |

### The second impulse

In finalv1 the first near-vertical normal was (0.00032, 0.99820, −0.05995) at
(1.998, 45.008, 95.422). Server tick 914 reported callback 17084. The first
receipt was on side B that tick. Side A first paid on 915. At callback 17102 the
motion generations before, after and at discovery were 2, 2 and 4. The safety fence
for changed structure or teleport refused the step. Charging the new geometry for
that impulse would require the original shapes and a record of which openings the
physics engine had actually incorporated. Bypassing the fence could damage an
unrelated rebuilt hull.

At tick 930 the last split reported 959,426,610 J retained. Tick 931 found no
connected backing. The amount retained on that page is neither a receipt nor a
measurement of outgoing momentum. By the last statistics snapshot, the two hulls
and fall had consumed 1,405,937,473 J together. No work was pending or reserved
and the ledger reported zero mismatches. The branch cannot show that unspent work
became continuing motion. Of 56 cues drained, nine were sent (675 bytes). Over
1,166 ticks the collision subsystem alone averaged 19.04 ms, with p95 94.26 ms
and maximum 896.73 ms. This fails the available tick budget on this host. These
figures include diagnostic overhead, concurrent builds and rendering.

The pinned Classic engine supplies no native contact events. The other measured
backends report observations. The public PhysLevel API can disable an entire body
pair. Doing so would remove resistance at every intact contact between them, including
every terrain contact on the same ground body. A replacement needs atomic contact
selection, protection and material reservations, per-step geometry and mass updates,
bounded solver fallback and confirmed work receipts. The current API provides no
per-contact replacement or synchronous world-edit acknowledgment. The first-load
experiment does not disable the body pair.

Instrumented scratch builds varied during diagnosis. In particular the domain dependency
is loaded from the Loom classpath JAR. A loose class output is insufficient to prove a
change is running. The red3, red4 and ground1 videos have a cropped desktop. Later
captures position the window at the origin. Audio uses the real OpenAL mix with approximate
alignment from recording duration. These are diagnostics on a loaded host, unsuitable
for qualifying frame rate, audio latency or hardware capacity.

## How to repeat

From a clean working repository, use a separate disposable clone for each test.
The instrumenter changes sources there and the launcher writes test client options.
Use a fresh tag and a free X display. The launcher expects an offline Gradle cache and Xvfb.

```sh
git clone --local . ../helm-run
python3 verification/helm-impacts/instrument.py ../helm-run
(cd ../helm-run && bash verification/helm-impacts/run.sh vertical test1 :94)
python3 verification/helm-impacts/admission.py ../helm-run/build/helm/test1/client.log vertical 30
python3 -m unittest discover -s verification/helm-impacts
python3 verification/helm-impacts/contact_timing.py path/to/range-1797460956364-7.jsonl
```

Use mountain with a 120 m/s minimum for the requested approximate 130 m/s run. The
pair mode uses a second Endeavour and LAUNCH_Z to vary separation. Neither pilot
distance nor throttle determines the result. Check measured velocity and heading.
The strict admission test matches the biggest response in each movement direction
to its callback and requires the correct body ids and increases in the corresponding
receipt counts within two server ticks. The logged counters are aggregate. A concurrent
contact on the same bodies still needs manual episode attribution. Older recordings
without body ids are diagnostic only. It may flag a later impulse even if a smaller earlier one qualified.
Passing it is necessary evidence only. Inspect contact coordinates, actual receipts,
separation, propulsion, server timings and the synchronized movie as well.

## Review, regressions and open risks

Two independent read-only reviewers inspected cb14f4382 against develop.
The following regressions were red before their fixes.

* A 9 by 56 underside spent the comparison budget on disjoint rows. Sweeps now choose
  the axis with the largest spread. Ground tests cover an overturned edge, a thin ledge,
  an actual rebound, a supported horizontal scrape in both directions and through passage.
* Alert-level projections no longer enter the structure edit path. Real state edits and
  teleports still fence the samples. A missed second helm interaction invalidates the flight.
* A symmetric force pair used the first bearing point and produced artificial spin.
  Force-weighted application, reverse order, unequal forces and configured speed limits
  have regression tests. The pre-solve experiment requires developer mode and the
  voidcraft.collision.preSolve JVM property. It quotes first-step resistance only.
  The normal native solver still runs. Forecast staleness, simultaneous contacts,
  protected terrain and actual impulse integration remain unqualified. Leave it off.
* A failed opening reservation lost the terrain budget. The driver now re-quotes an
  uncommitted opening. A world edit still depends on a hull commit. Excavation uses
  projected stroke and needs a measured intrusion path before it can qualify.
* Recovery could resurrect stale progress after a shard disappeared. Journal resume
  geometry is stripped before publishing a retiring shard. Failed unlink attempts are
  retained for retry. The test simulates the interrupted retirement interval in memory.
  Cold power loss during a multi-shard commit still requires a live test.
* Invalid progress is rejected before changing the book. Both drivers bound persisted
  work to the admitted principal, including reduced faster recontacts. A disabled parent
  gate refused the impact but previously left 2.5 MJ pending from shear. Slide admission
  now also checks parent gates and pending capacity. Drivers use the credited episode
  witness. Faster recontacts and a second soft contact need dedicated live qualification.
* Coalesced mining can lose the shore of a cut. Exact replacement callbacks preserve
  candidate seeds. The adapter still reports non-air as solid. Nonbearing connections
  and unproven partitions remain a limitation.
* A single destroyed fitting became a rigid anvil that spent another 158 MJ on armor.
  The regression now stops on an exhausted bearing side. A stepped neighboring cell
  buried below the surface could cancel the entire first strike. The initial ship
  patch now filters out those cells before the material quote.

### Checks on the ridge change

The new regression for observed load inside a solid voxel failed before the fix.
The through-passage control remains refused. A full ridge face and measured reaction
are still required. The targeted Gradle run passed 84 adapter tests, 240 domain tests,
eight persistence tests, 82 cached model tests and 86 root tests. Formatting, source
and bytecode boundaries and remapping passed. This is a selected run. The live gate
itself has eight Python tests including four counterexamples that first passed
incorrectly (stale totals, late payment, ground substitution and missing body ids).
The earlier independent reviews predate these follow-up changes.

## Acceptance still required

| Area | Required evidence before release |
|---|---|
| Physical coupling | A yielded voxel must cease resisting within the active solve, before native rebound. Recompute contact, mass, inertia, rotation, pressure and impulse against remaining material. Match the actual committed work and bound motion if commit capacity runs out. |
| Flight | Repeat all six reports by helm, with shields demonstrably down and powered variants. Run both moving and stationary pairs, each underside, inverted and rotating hulls, oblique and sustained shear. Prove docking, gentle landings and rest. |
| Hulls and terrain | Complete 2/5/10/30/50/100/130/200/300 m/s where supported. Endeavour variants, Strake, Tempest, Cosco, small versus capital and multiple simultaneous contacts. Validate generated mountain intrusion and world edits with claims, mixed rock, fluid and build ownership. |
| Systems | Test local shield and polarization depletion, partial power, armor, emitter loss, isolated machinery and actual failure of thrust, power, compartments and crew protection. |
| Presentation | Verify real bridge and exterior views, material debris and directional sound, warning, grinding, alarms, near misses, atmosphere and occlusion, camera acceleration, injury, decompression and emergency lighting. |
| Multiplayer and recovery | Earlier two-client digests agreed. Strict stability failed. See [repair reconciliation](../progressive-collisions/range-verification.md). Repeat dedicated, LAN, respawn, reconnect, late join, chunk reload and process interruption during active failure. |
| Performance | Earlier whole-server ticks exceeded 50 ms. No fleet, allocation, packet, rendering or R710 certification. |
| Integration | [Draft #996](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/996). No approved merge, no release JAR and no final-build video. Preserve the epic owner's sign-off. |
