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

For a single isolated axial pair, the script checks the share of post-witness work paid
by the first non-closing sample or confirmed pass, whichever comes first (#995).
A pass requires the entire trailing face of the incoming body's recorded world bounds
to clear the opposing bounds along the original axis. Velocity can retain its sign.
The historical rebound fraction remains for comparison. Earlier payments cannot
satisfy this contact. An incomplete approach or zero payment fails explicitly.
All seven archived runs still fail even with full credit for the last tick. In particular
the 100 m/s trace paid only 0.1031% by tick 31. Tick resolution gives an upper bound
and cannot establish the ordering of edits and motion within a tick. A separate
substep trace is required for acceptance. Run the timing regressions with
`python3 -m unittest discover -s verification/helm-impacts -p test_contact_timing.py`.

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

### Stock horizontal approaches

In pair2 the second ship was unavailable to the pilot. The pair3 and pairfast
pilots left the stationary target untouched, boarded the other Endeavour and used
forward throttle. Shield availability was uncontrolled. These runs cannot certify
the requested shields-down 30 or 100 m/s cases.

* **pair3, standard gravity and 142 m spawn separation**. At callback 16022,
  the normal closing speed was 26.6973 m/s. Each ship weighed 2,516,200 kg.
  Along the approach axis, the attacker went from 26.697 to 9.437 m/s and the
  target from rest to 17.206 m/s. Relative translational energy along that axis
  fell from 448.33 to 37.97 MJ. That difference omits external work, spin and
  off-axis velocity. Server tick 647 paid 2,368,000 and 3,200,000 J against
  1 and 2 cells. By tick 677 the receipts totaled 30,733,334 and 379,783,344 J
  across 10 and 113 cells. At most 1.36% of this work occurred by the first
  outward tick. The admission check passes and the timing requirement fails.
  Collision work through tick 703 averaged 37.06 ms, p95 145.53 ms, max 1,258.91 ms.
* **pairfast, 1,570 m spawn separation**. Peak observed client forward speed was
  60.37 m/s. Lateral drift of 13 m at the target produced a 50.55 m/s off-centre
  hit at callback 25442. Tick 1523 paid 1.6 MJ against one cell. The stronger
  response six callbacks later slowed the attacker from 48.39 to 29.16 m/s
  along z. Motion generations 2/2/4 invalidated it. Four receipts paid 6.25 MJ
  against five cells on B and nothing on A. At 1528 the barrier on A stopped
  the remaining work. The workspace interrupted recording at pilot tick 1635
  of 1700. The recovered video contains only the complete frames before that
  interruption. The stream lost 57 steps after throttle engagement.
* **Barrier regression**. In the controlled integration test, two identical
  rams paid 72 MJ at first. A recovering barrier limited one to 72 MJ overall,
  while the control spent 160 MJ. A committed normal wave now continues against
  its existing allowance. A new contact and scrape still check the barrier.
  Authorization and local material and polarization costs remain in the damage
  path. That is a regression check on the gate. It does not recover lost impulses.

* **retryfast, same helm pilot after the barrier change**. Tick 1303 saw a
  49.895 m/s strike at callback 27026. The first receipt was 550,000 J on
  one cell of B. At callback 27104 the attacking ship changed forward speed
  from 42.01 to −0.35 m/s with a total velocity change of 43.12 m/s. The
  target barely changed at that step. The 2/2/4 generation mismatch prevents
  determining whether the larger response came from the ship or the ground.
  The first pair episode ultimately paid 25,333,336 and 381,591,674 J over
  2 and 129 cells across 26 receipts. The flight lost one callback during the
  input period. Different contact conditions prevent attributing the improvement
  in eventual work solely to the barrier change. The requested speed,
  shield-off control, continuous evidence and physical coupling still fail.

### Natural terrain and server stalls

* **ridge5, default asynchronous physics**. At watch sample 400 the client
  displayed +135.098 m/s along z. At sample 450 it displayed −26.718 m/s.
  The 3,537 ms actuator stall spans a gap at server tick 776, with 125 steps
  dropped and the buffered batch fenced. Ticks 777 and 778 reported 132 and 12
  further drops. The whole flight lost 2,052 steps after input. The primary
  normal speed and loss are unknown. Subsequent contact paid 638,200,004 J across
  13 hull cells and zero on terrain. A later 9 m/s witness cannot validate the
  missing strike.
* **ridge7, synchronized comparison**. Same natural world seed and input sequence,
  separate test config with synchronizePhysics=true. Different climb and approach.
  A thread sample showed the server waiting for a chunk during a VS weather
  occlusion check. No overflow recorded. Callbacks at the ridge included out of
  envelope and stale refusals. Tick 785 admitted callback 14078 at 162.837 m/s
  against a rock face with normal (0,0,−1). Forward velocity at that step changed
  from 162.941 to 153.055 m/s. Tick 786 showed one ground commit of 33,383,335 J
  over three cells, 28,583,335 J reported as shock, zero terrain work and three
  stale frames. The client later showed 24.50 m/s along z. The trace ended before
  the next full receipt window. This is an incomplete ledger. Changing synchronization
  alone does not qualify the crash. No production server setting was changed.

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
All modes require positive, matching motion revisions for the participating ships.
For the isolated +Z helm pair the check also requires both motion samples at that
callback. If their centres are already separating faster than 0.35 m/s, or the +Z
mountain pilot has already reversed faster than 0.35 m/s, it rejects
a missing next-tick work sample, regressing counters or at least half the observed
work arriving after the response tick. This is deliberately generous. Same-tick
work can still follow the impulse. The check cannot resolve rotational contact,
secondary contacts, a later rebound or a truncated capture. Earlier results marked
as passing admission predate this stricter check.
Passing it is necessary evidence only. Inspect contact coordinates, actual receipts,
separation, propulsion, server timings and the synchronized movie as well.

## Additional failure analysis after the first shields-down series

The first shields-down replay at 101.07 m/s (space100p) paid 6,384,000 J by
the end of tick 1834. Even this optimistic allowance was only 0.101% of
6,343,267,553 J paid by tick 2226. The original admission check passed. The new
immediate rebound regression fails on the same recording. The target moved
at 55.57 m/s and the pilot at 44.66 m/s immediately after callback 33395.
Both had mass 2,516,200 kg. The driver measured 6,361,717,738 J of loss and
allowed 6,343,312,121 J of normal work. Neither the 18,405,617 J outside that
allowance nor the 44,568 J left when connected backing ended is a receipt.

Three independent measurement defects had failing regressions before correction.

* A step longer than a voxel could select the back wall of a cavity or miss the
  first skin. The new tests cover nine bearing cells, holes, a thin ridge,
  a buried layer across air and a budget of one column. The witness goes first.
* A small pitch left only a tangent sliver on one side. At the first opening
  space100p reported 0.887603 and 0.00000328 square metres. A 0.00075 radian
  fixture lost one face entirely. Both sides now sample inside the common volume.
  The projected stroke is only a contact measurement. It cannot prove penetration.
* Overflow used to discard the surviving samples too. A 189-step stall regression
  lost all evidence, including a fresh 130 m/s ground response in a separate
  tracker test. Stamped slots retain up to 64 recent steps in pages of 32. Reset,
  refusal and discontinuity still fence cross-gap comparisons. The earlier 125
  overwritten steps remain lost. A complete live trace still requires zero drops.

In the synchronized 201.03 and 296.81 m/s tests the two sides agreed to within
0.000001 square metres at the first opening (0.939087 and 0.616283 respectively).
These captures exposed another test gap. The intermediate implementation sampled
halfway through the crossing whenever the projected travel exceeded a layer.
For a full cube its measured axial chord fell from 1 m at 60 m/s to 0.5 m at
60.01 m/s. The regression now covers 30 to 300 m/s on both sides. Sample at
the first full projected overlap and continue to clip the common section inside it.

At 296.81 m/s, callback 51149 separated the pair at 14.22 m/s. Tick 2844 paid
3.2 MJ. Of 54,866,174,712 J of normal allowance, 10,045,479,340 J reached the
hulls and 44,820,695,372 J remained at the last split. The episode closed at
3449 with no connected backing. One side had already lost 2,328 cells. Reusing
that missing side to justify further crushing would invent resistance. This
does not account for the motion of the ejecta. The run preceded the final
chord correction and fails the new timing criterion.

### Stock ship repeats and natural terrain

The following helm flights use the contact-area and chord corrections. Each
pair used two stock Endeavours with both shields down. These are separate
approaches with different offsets. They do not isolate speed as the only
variable. Initial layer selection and later material failure still depend
on alignment. Disabled means component health reached zero, not a thrust test.

| Flight | Normal m/s | Outward m/s | Paid by response tick / observed MJ | Opened A/B | Deepest cell A/B | Disabled A/B |
|---|---:|---:|---:|---:|---:|---:|
| space30q | 30.47 | 8.95 | 6.184 / 533.800 | 19/148 | 8/10 | 5/36 |
| space100s | 101.08 | 30.00 | 6.184 / 5870.418 | 180/1705 | 19/41 | 32/267 |
| space298s, synchronized | 296.81 | 22.24 | 3.200 / 10045.479 | 876/2328 | 36/48 | 171/374 |

All three recorded zero drops after throttle engagement and failed the new
rebound test. At 101.08 m/s the normal allowance was 5,870,552,958 J. Receipts
ran from 1932 to 2292. Connected backing ended at 2296 with 134,744 J unspent.
At 296.81 m/s the allowance was 54,870,859,425 J and 44,825,380,085 J remained.
These numbers audit the damage account only. They cannot explain where the
native solver put the energy that did not reach the structure.

In upwardq, the 77.15 m/s underside strike opened 188 cells and disabled 17
components on the upper Endeavour for 578.6 MJ. The Endeavour 5 paid nothing.
The next response at 22124 saw motion generations 2/2/4 on the upper ship.
A subsequent 34.26 m/s ground witness opened 22 cells for 81.1 MJ. The
larger fall response at 26204 saw 55/55/56. Both acceptance checks failed.
We kept the revision fence. Observing damage at a different step does not
justify charging an impulse against changed geometry.

A natural mountain produced the following independent failures.

* alpineq, callback 20564. Forward speed fell from 139.46 to −9.33 m/s.
  The main impact was missed. Later receipts paid 5.175 MJ and opened one
  cell. The recording lost 534 steps after input.
* alpiner, 21572. The tracked point entered the first rock by 0.654 m with
  140.45 m/s normal closure. At 21578 the pilot reversed from +140.35 to
  −20.03 m/s along z. The delayed response inherited a 30 m/s limit even
  though the preceding callback had admitted the geometry up to 300 m/s.
  The old test also lost 3,058 steps elsewhere in the approach. The revised
  tracker checks the same material point on an adjacent callback after
  revalidating the original cells and revision. Only a reversal inside a
  verified full-cell cover can extend this path. This is conservative at
  oblique boundaries. The tests failed on one and two solid layers. Voids
  and through passage remain refusals. The original flight cannot establish
  the missing backing and has not been reclassified as a success.
* alpines, synchronized. Ticks 557 and 558 contained stale physics frames.
  No damage. In alpineu, callback 21968, +139.22 became −4.87 m/s. The scan
  found overlap and a slide, with no normal patch on the peak step.
  A separate regression found that an earlier seam on the supporting floor
  could suppress a raised obstacle. A 40 m/s ram became a 0.001 m/s slide.
  Retaining the earliest alternative outside that floor layer now finds
  the step at fraction 0.75 in both section orders. The flat control slides.
  This cannot recover a sweep with no candidate patch.

In a second control the test client requested five 12 by 16 chunk strips
along the natural route and waited 720 client ticks before starting. This
reduces streaming disturbances and does not represent a cold approach.
The server configuration for terrain deformation remained off. Neither
test enabled the first-contact force. The controls and timing changed, so
the improved capture cannot be attributed to any one code change.

| Flight | Normal m/s | z immediately after (m/s) | Work MJ | Opened first / total | Components disabled | Receipt ticks |
|---|---:|---:|---:|---:|---:|---|
| alpinev, synchronized, before seam fix | 138.60 | −7.74 | 69182.839 | 1 / 2136 | 349 | 559–834 |
| alpinew, default timing | 143.99 | −3.06 | 64490.171 | 2 / 1966 | 316 | 419–677 |

Both warm flights passed the witness and early receipt check. Both still
reversed before most crushing. Only 1.6 MJ of the first 37.435 MJ in
alpinev went to the opening. The rest was shock. Neither excavated terrain.

### Mountain retests with excavation enabled

The next disposable worlds set `gate.terrainDeformation=true`. Every drive
used the stock helm and a fresh seeded world. Flight paths varied. Timings
include startup, chunk streaming and software rendering on the same host.

* cutv stopped from 130.98 to 1.97 m/s on callback 8414 with no matching
  normal witness. cutw went from 134.08 to 1.06 m/s at 37088. Both had
  continuous input traces. Only later scrapes paid for one opening in cutw.
  The original provisional entry had expired before the response. A new
  regression stops after multiple layers. The tracker now follows a
  revalidated point through full cells and requires a fresh sweep on each
  intervening step. Only the most recent adjacent samples can authorize
  the response. A gap breaks the path.
* repeatv and repeatw still missed their largest responses at 131.44 and
  135.39 m/s forward speed. The repeatv sweep ended more than two metres
  into a hillside with a slightly oblique normal. The bare one-cell check
  classified this as a possible exit. The updated check verifies the full
  rectangular cover between the original rock and the measured point.
  This does not relax the limit for unknown, partial or disconnected cells.
* layerv and layerh measured 133.58 and 138.87 m/s, with 1,969 and 2,034
  openings but no terrain work. In layerw, 132.20 m/s forward motion ended
  at −0.56 m/s, and a lateral witness of just 1.83 m/s missed the main
  response. The mechanism still fails for some approach geometries.
* At layerh the first two rays started 0.006697 and 0.027945 m outside the
  measured face. Both readings were air. The new tests cover a tilted keel
  on and off a grid edge, and missing material behind the plane. Approach
  consumes part of the same distance. The first probe projects the cell
  centre onto the facing plane. A void behind it still stops a cut.
* cutedge, synchronized. At 134.61 m/s normal closure the native response
  at callback 9392 reversed z velocity from +134.76 to −5.54 m/s. At tick
  524 the server replaced snow blocks at (−2209, 162, −2594) and (−2209,
  162, −2593) with air. State reads confirmed both removals. Terrain work
  totalled 240,400 J. Hull work totalled 65,227,688,670 J through tick 788,
  with 2,003 openings and 308 disabled components. The first hull receipt
  was only 37,434,669 J. This single projected terrain cut does not establish
  excavation coupled to actual advancing geometry.

### Edge contact at default timing

The next helm drive, cutasync, reversed from +135.56 to −38.61 m/s on z at
callback 38930. No witness reached the hull at tick 401. The tracked point
ended 0.023 m beyond the side of the rock, 0.022 m behind its entry plane.
One step was lost after the controls engaged. Three later episodes spent
2,151,200,002 J and opened 86 cells. Later scrapes removed snow at 570 and
834. None of this accounts for the main response. A synchronized repeat,
cutcentre, registered only 49.95 m/s and cannot qualify the requested speed.

A regression with the same point offsets failed with OUT_OF_ENVELOPE even
when the original bow cell still overlapped the entry face. For a same-step
reversal, re-test the two original full cells at the measured pose within
the existing pair and sweep budgets. Require overlap with a normal aligned
to the entry face. Controls for a lateral miss, a side contact and a rear
exit remain refused. The recorded point alone cannot show that the actual
flight retained that overlap. Keep the recorded failure.

### Solver boundary

The pinned [Krunch wrapper sources](https://maven.valkyrienskies.org/org/valkyrienskies/physics_api_krunch/1.0.0+69647b99c1/physics_api_krunch-1.0.0+69647b99c1-sources.jar)
have SHA-256 `f7593ce0f38566e596bbe3ea56cc11152e2d83a612ac1bad4e592ad5803ce5e9`.
KrunchNativePhysicsThreadPoolReference passes world handles, gravities and a
time step to native simulateMultipleWorlds and receives completion futures.
KrunchNativePhysicsWorldIsland exposes preStep, subStep and postStep. Neither
interface exposes a writable normal constraint or a notification that a particular
voxel stopped resisting before the next solve. The artifact contains Java and
Kotlin bindings. The native solver implementation was unavailable.

A whole-body pair switch also suppresses other simultaneous contacts between
those bodies. Against the ground this includes every other ground contact.
A shape upload gives no transactional link between a material debit, the
geometry and mass version actually in use, and an impulse. The server thread
cannot safely mutate an active native world. The earlier D-02 decision in
[ADR-0166](../../docs/decisions/0166-engine-contact-feasibility.md) supports
measuring resolved motion. It does not implement the requested interaction.

A replacement must own each affected constraint before the rigid solve.
Reserve authoritative material work against a versioned hull and defense snapshot.
Integrate resistance over the actual stroke, debit the resulting loss once and
refresh the manifold, inertia and mass as each paid layer yields. Stage the same
changes durably for server commits. Without a valid reservation, keep the solid
constraint. A shared step receipt must identify the loaded cells, stroke, impulse,
resulting velocities and consumed geometry version. Until this contract exists,
the force experiment remains disabled and the gameplay test remains red.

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

### Reproduction and evidence files

The separate evidence archive contains the range JSONL files and filtered client logs.
The five 12-second excerpts in the diagnostic movie are pair3, finalv1, ridge5, ridge7
and retryfast, in that order. The synchronized comparison and retries used temporary
test worlds. Chunk streaming and poor frame rate are visible. These are client captures,
not final-build demonstrations. The fall is logged from the second ship's console.
There is no claim that the camera followed the falling ship to the ground.

The archive's ledger CSV files join each batch of HELMSTEP samples to the next
HELMTRACE game tick. The counters precede planning. The change columns compare only
adjacent reported ticks. A missing delta is unknown. Multiple steps can share the
same receipt window. The sample columns give translational kinetic energy and
component changes in linear momentum from the measured velocities at the sampled
mass. These include all external forces, omit spin work and do not establish a damage
budget. HELMHIT is joined by callback. Some legacy logs lack body ids.

### Checks on the ridge change

The new regression for observed load inside a solid voxel failed before the fix.
The through-passage control remains refused. A full ridge face and measured reaction
are still required. The targeted Gradle run passed 84 adapter tests, 240 domain tests,
eight persistence tests, 82 cached model tests and 86 root tests. Formatting, source
and bytecode boundaries and remapping passed. This is a selected run. The live gate
itself has ten Python tests including four counterexamples that first passed
incorrectly (stale totals, late payment, ground substitution and missing body ids).
The gate also fails after a physics overrun during flight. Initial world generation
before controls engage is excluded. The earlier independent reviews predate these follow-up changes.

A stationary keel supported against gravity still has predicted free-fall travel.
A focused regression counted three unnecessary narrow-phase sweeps in the next
step. The tracker now revalidates the support state and motion generation, then
skips the terrain sweep when even the maximum tip speed is quiet at both ends.
Loss of support and sliding wake the checks. Ship-pair discovery is independent.
The focused suite with the barrier and resting tests passed all 89 cases.

The subsequent targeted run at cc2f4397c passed 503 Java tests (87 adapter,
240 domain, 82 model, eight persistence, 86 root), including cached results.
The 33 range, five Endeavour and ten helm analysis tests passed. The separate
live and timing gates remain red. An interrupted earlier run lost its process
reaper during SystemProcessRunnerTest. A later format check caught a long test
line. Both passed on rerun. The archive contains driverchecks with the Java
selection, test XML and intermediate failure logs.

```sh
python3 -m unittest discover -s scripts -p 'test_collision*.py'
python3 -m unittest discover -s verification/endeavour-collisions
python3 -m unittest discover -s verification/helm-impacts
tini -s -- ./gradlew --offline --no-daemon --max-workers=3 --console=plain build --continue
```

## Underside contact and subsequent fall (#1006, #1007)

These are continuous flights using automated helm input in instrumented integrated Minecraft.
The controls use the same stock ships as the damage runs. Gravity, attitude and actual
contact speeds vary. Replays compare the same recorded cell bounds, not different flights.

Moving discovery later in the tick (later1) still missed the main underside and fall
responses after the geometry version changed. We discarded that change. With writes off
and regular timing (off2), callback 21716 instead exhausted the 65,536 candidate limit
at comparison 65,537, with only 1,161 detailed sweeps. The lower ship changed velocity by
13.82 m/s. Its motion version stayed at 2. No qualifying ship-pair witness reached the gate.

The new 27 by 48 regression produced BUDGET. A first attempt skipped groups of four.
It passed the fixture but exceeded the limit on the full ships (off3, callback 22190).
An earlier provisional witness still matched. Replaying that callback's 1,152 by 1,677
swept cells gave 155,271 baseline comparisons and 76,791 with groups of four.
The second-axis index used 36,307 and preserved all 3,153 overlapping pairs in order.
The original, wider and transposed regressions include edge and corner neighbours.

In off4, damage disabled, the main pair response at 22142 used 27,671 candidate checks
and 2,075 detailed sweeps. The tracker measured 82.23 m/s there and 45.06 m/s on the
fall at 26288. Zero edits in a disabled control are expected. These speeds are inferred
normal velocities at contact, not commanded helm speeds.

With damage restored (active4), the earlier 77.24 m/s contact at 22166 eventually
accounted for 713.30 MJ across 227 upper cells and zero on the lower hull. The lower
ship's largest upward-flight velocity change was 13.42 m/s at 22184. No pair witness
was admitted there. The upper ship's version at the start and end of physics was 2
but had reached 4 by discovery. The first ground contact was measured at 34.24 m/s
at 26264. At 26306 the falling ship's velocity changed by 27.94 m/s. Its versions
were 57/57/58 and there was no qualifying ground witness at that step. The earlier
ground episode eventually paid 90.20 MJ for 26 hull cells and zero terrain work.

Both main responses still fail admission.py. TELEPORTED also covers a stale hull
after edits. Ignoring that check could charge a later structure for an earlier impact.
The row index applies to ship pairs only. It does not address that failure, make
the first opening change native motion or establish post-crash functionality.
Keep both reports open. The earlier independent reviews predate this change.

The targeted Gradle run passed all 46 adapter and 249 domain collision cases.
Three new counterexamples initially passed the vertical flight gate incorrectly.
The gate now requires both ship samples at the strike, matching motion versions
and the fall after the strike. All 19 helm analysis cases passed. The recorded
active4 flight still fails both checks under the stricter gate.

### Pressure on unequal load-bearing areas (#1006)

In flight removal8 an automated Survival pilot flew the stock Endeavour 5
up into a stock Endeavour. Neither hull was protected. The first validated
point closed at 78.69 m/s on callback 21728. Its measured loss allowed
1,545,269,492 J of normal work. The first tick spent 7,666,667 J and
opened one cell. Across 41 commits, 634,350,000 J opened 204 cells above
and none below. The remaining 910,919,492 J were classified as resisted
when the upper front ran out of connected backing. The separate, larger
velocity change on callback 21734 failed the initial-overlap check. No
steps were missing. On the fall, the first response at 25100 yielded three
openings for 7,600,000 J in total. The larger subsequent response at
25190 crossed hull revisions 56 and 57. Both acceptance checks failed.

The initial projected areas were both 0.9834 m². On the first page the
respective yield pressures were 0.5 MPa and 3.5 MPa. As the upper load
spread through the ship, the driver continued comparing yield pressures
alone and used the lower patch pressure on both sides. At tick 1285 the
wide upper front had 121.49 MPa of pressure and a 0.32 MPa yield. The
narrow lower front still carried the initial patch at the 2,000 MPa
ceiling and yielded at 3.5 MPa. The lower front required a smaller
fraction of its applied load to fail. It received zero work.

The regression replays that split in both directions. The unchanged
calculation assigned zero instead of quoting the lower layer's 96 MJ.
A separate driver test removed both identical outer plates and exposed
a broad backing opposite a single strut. The old driver kept allocating
equal work. The revised calculation uses each patch's surveyed pressure
for both eligibility and relative resistance. It retains the equal-load,
rigid armor, protected hull and material-exit cases. A quote still needs
actual planner and coordinator receipts to count as damage. This model
uses capped wave pressures and retains the weakest yield per page. It
cannot determine the force history or correct the native rebound.

On the first repeat with the revised driver (removal9) the helm approach
hit different materials. Two measured contacts at 88.23 and 89.23 m/s
on callback 21902 were 11.26 m apart. Both initial yields were 0.32 MPa.
The driver uses one selected witness and a single front per side.
Over five commits, the upper ship lost nine cells for 24 MJ and the
lower ship lost two for 3.2 MJ. The 3,465,771,187 J ledger released
1,697,264,601 J above the response limit and 1,741,306,586 J as resisted.
The next larger response failed with initial overlap on callback 21908.
This flight did not reproduce the previous armor contact.

At 25250 the upper ship reversed from 52.99 m/s downward to 5.89 m/s
upward before the first damage receipt. The first ground tick committed
40,533,336 J. The episode eventually consumed 3,055,183,010 J. Counting
all ground episodes, 114 transactions opened 946 cells. There were 23
dropped physics steps. These results fail continuous coverage and do
not show motion coupled to those failures.

The second repeat (removal10) struck the original 0.5 / 3.5 MPa material
pair at 79.04–79.40 m/s. Both patch pressures started at 2 GPa. By tick
1286, the upper pressure was 137.84 MPa while the lower remained at the
ceiling. The lower front was quoted 96 MJ. Its first receipt committed
95.5 MJ for one opening, five ticks after first contact. In all, 27 commits
spent 422.6 MJ above (134 cells) and 180 MJ below (three cells). Of the
1,567,127,632 J generated, 6,213,608 J were released at the response
limit and 958,314,024 J as resisted. This demonstrates load transfer,
with significant delay still present. The 54.22 m/s fall opened only
three cells and spent 8,066,667 J of 2,655,753,057 J. The rest was
released as resisted. The stream dropped 30 steps. Neither case passes
gameplay acceptance.

### The nose was disconnected before the fall (#1007, #678)

Two independent flights (removal8 and removal10) each recorded only three
openings on the first ground strike. Here is how to reproduce the connectivity
check on the read-only saves in the pressure evidence archive.

1. Compare the original block types by shipyard position with the no-impact
   arena (removal11). The second console failed to open in that recording.
   Both stock hulls had 2,436 cells and every cell of the upper ship was
   reachable from the nose by a six-face walk.
2. Count air and emergency seals at original positions. Flight 8 lost 197
   upper cells to air and 10 to fields. Flight 10 lost 125 to air and 12 to
   fields. The totals exactly match 204 + 3 and 134 + 3 credited by the
   respective ship and ground drivers. Check the three actual ground cells
   against the paid front changes. Restore only those three for this offline
   observation. Do not extrapolate where the counts disagree or the trace
   lacks the changed cells.
3. Repeat the walk before the ground removals. The beam mount, camera and
   power conduit at local offsets (0,131,0), (0,132,0) and (0,131,−1)
   from shipyard (−28669952,0,12290073) form a component of exactly three.
   Even counting all emergency seals as links does not reconnect them.

The server still saw one body of 2,382,212 kg at callback 25082 in flight
10. The first two openings cost 7,866,667 J. Only one adjacent power
conduit remained in the backing and it took 200,000 J. Behind it the server
read air. This explains the stop without a tick cap or refusal. It does not
identify which native impulses decelerated the whole ship. D-11 keeps
fragment bodies out of scope. Do not charge structural work across a void
or silently delete the severed material. A coupled solve has to distinguish
the loose section from independently arriving contacts on the main body.

When receipt diagnostics are present, admission also checks the opening
callback, body identities, tick, stable energy samples and initial payment.
For the destructive unprotected pair runs both hulls need payments from
that same episode by the next tick. A falling body that reverses upward
must have spent most of its episode work by the response tick. These are
necessary checks only. Historical logs without energy or receipt records
cannot establish episode attribution. Four negative receipt tests and two
more for unrelated or late second-hull damage failed before these checks.
The complete verifier suite passed 51 tests. Flights 8, 9, 10 and 12 fail
the stricter admission gate. In particular, the 946 ground openings on
flight 9 cannot hide that most work arrived after reversal, and the 180 MJ
of armor work on flight 10 began five ticks late.

## Two separate ground impacts in one flight (#1007)

The removal2 pilot struck the underside and subsequently fell onto two different
parts of the ground. The first contact at step 26330 measured 40.05 m/s. At 26360
a second witness 35.8 m away measured 51.21 m/s with motion revisions 56/56/56.
The latter response removed about 1,383 MJ after spin and external work. This
is a ceiling, not permission to spend it. The saved episode had only the initial
impact and slide at 26330. Of 408,842,411 J generated, 70,510,000 J was consumed,
207,800,676 J resisted and 130,531,735 J remained pending. No second pulse was
admitted. The book had no proof of three consecutive steps of clearance.

The tracker previously treated a damage edit as a teleport. It now distinguishes
uninterrupted removal-only edits within one incarnation. Old shapes still cannot
generate a witness. A continuous rigid transform can only measure clearance at an
existing anchor. It grants no recovery credit, participant refresh or rebinding.
Additions, replacement, warps, uncertain frames and gaps retain the safeguards.
The regression splits two contacts only with measured clearance and keeps the
single episode when a required sample is lost. This does not establish that the
native solver ever yielded to the failing material.

The ridgeRemoved terrain-enabled pilot had a 136.12 m/s witness at 39428. Its
largest velocity change was at 39452, with no matching witness. Two early cells
and 36.22 MJ eventually became 474 hull cells and 14,229.02 MJ, zero terrain
work. The stream lost 144 steps. This fails #1008 even with excavation enabled.

### Trace individual receipts, including retired episodes

Use a fresh disposable world and keep the full log, including HELMENERGY,
HELMBALANCE and HELMPAID. The observer runs only in the instrumented checkout.
It records every sampled step even if the target is initially stationary.

```sh
python3 verification/helm-impacts/impact_ledger.py ../helm-run/build/helm/test1/trace.log
```

The audit requires the same episode and source across snapshots. It checks each
balance against generated work, both sides against consumed work and the sum of
release reasons. A duplicate receipt, missing settlement or inconsistent balance
fails the run. A nonzero pending or reserved balance means work remains. On
terrain the B side represents excavation. Receipts may include shock or slip.
The kinetic change sums translation, rotation and modeled external work at the
opening callback. Shared bodies, unknown forces or changed inertia require
separate investigation. A missing sample or changed mass or motion revision
leaves the value unknown. This diagnostic never authorizes work.

In removal4 the underside contact opened at 21350 with 78.81 m/s normal
closure. In the same server tick the tracker rejected 21356, 21362 and 21368
as INITIAL_OVERLAP with no prior provisional patch. At 21368 the lower ship
changed velocity by 13.70 m/s. The revisions were stable. The two ships
ultimately reported 48 and zero cells. Of 1,516,362,509 J generated including
slip, 186,266,675 J went to A and 375,000 J to B. The ledger returned
1,326,265,385 J at the response limit, 86,998 J as resisted and held
3,368,451 J pending. The original speed filter omitted one slow sample on
the opening callback. The audit correctly leaves kinetic change unknown there.

The subsequent 43.58 m/s ground strike at 25982 lost 1,484,995,951 J including
spin and external work. The ledger generated 929,661,083 J normal and 252,226,039 J
sliding. The first tick paid 16,550,000 J. Nine receipts totaled 365,100,000 J
and 93 cells. The front reported no connected backing. The final ledger released
816,787,122 J as resisted, including the slide balance. The strongest velocity
change came at 26000 with revisions 28/28/29 after a confirmed removal.
Both admission checks failed with zero dropped steps. Breach field placements
also advanced motion revisions in this flight. A restored or newly solid
block must never be treated as a simple hull removal.

### A reversed point leaving the side of a mountain (#1008)

In ridgeProbe the tracked bow point entered two full cells at 131.89 m/s.
The adjacent step 40874 changed centre velocity along z from +132.07 to
−12.77 m/s. In the measured transforms the point moved 0.189 m back along
z, ending 0.020 m above the side of the backing cell. Its final vertical
velocity was +1.75 m/s. The old cover check required the exit cell to be solid.
The speed limit fell to 30 m/s. Only a 0.001 m/s slide remained, no damage
on that tick. The late receipts totaled 267.17 MJ over six cells. The entire
flight dropped 2,910 samples, including later stalls.

The adjacent response path now checks for an exit through exactly one side
into verified empty space. It requires solid cover through the previous pose,
retreat along the contact normal and outward side travel consistent with the
measured velocity and step duration. The cell read shares the existing budget.
The regression preserves rejection of rear exits, missing backing, wrong-way
motion and excessive lateral travel. The timing gate still applies.

The adapter now clips each terrain section using row and column maxima from
the existing heightmap scan. The saved repeatw terrain in x −2256..−2177,
z −2688..−2609, y 144..159 includes the rock struck at 38102. Thirteen
section boxes covered 33,792 cells before and 28,424 after. Every potential
solid location remained covered. This is a chosen measurement window, not
a flight timing or the exact swept query.

The subsequent ridgeReturn helm run measured 130.62 and 107.37 m/s on
40514 and 40520. The path differed and did not exercise the new side exit.
At tick 321 two columns encountered spruce leaves. Neither was eligible
for excavation. Of 20,974.11 MJ later committed across 639 hull cells, only
31.78 MJ and two cells were reported on the first tick. The largest velocity
change corresponded to the smaller closing speed. There were 102 dropped
steps. This run fails admission and provides no evidence of rock penetration.

### New contacts inside a loaded ship pair (#1006)

The first attempt retained only one contact. In removal5 four underside patches
were measured at 22094. At 22100 the retained pair no longer overlapped and two
new candidates were dropped. At 22106 the largest response had revisions 2/2/4
on the target after removal and breach field placement. Work reached 599.15 MJ
on the upper ship and zero on the lower ship. The fall later missed its main
response with revisions 57/57/58. No dropped steps. Both checks failed.

Retain the measured contacts within the existing patch cap for one step,
including provisional entries whose reactions arrived on this step. Require the
same two samples, hull revisions, states and explicit overlap of a measured
cell pair. Admit a fresh parallel sweep only one connected face away from that
pair. The original impulse is never replayed. Spawn overlap, a step gap and a
new candidate elsewhere are insufficient. The continuing episode still receives
one initial impact pulse. This tracks loading and does not supply a coupled solve.

## Surviving geometry after experimental pair filtering (#995)

Two disposable integrated clients in separate runs used the normal Survival helm
and a stationary Endeavour target. The experimental physics callback filtered the
ship pair, recomputed oriented cell contacts and applied resistance and torque.
The setup disabled ordinary hull and shield damage to isolate the experiment.
This code is absent from the player JAR. [Controlled dedicated comparison](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/995#issuecomment-7812196451)
and [recorded helm outcomes](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/1005#issuecomment-7812407580)
explain why these runs do not establish acceptance.

| Flight | First load | Removed before first outward sample, target / pilot | Missing in region files | Remaining full-cell overlaps | Deepest pair |
|---|---:|---:|---:|---:|---:|
| helmturn1, centred | 101.07 m/s | 528 / 734 | 900 / 1,174 | 222 | 0.664 m |
| helmturn2, 6 m offset | 100.16 m/s | 640 / 630 | 932 / 975 | 109 | 0.954 m |

The pair remained filtered through both recordings. The pilot suffocated in
both. The worst block edit batches took 149.55 and 133.76 ms. A turn from closing
to opening did not mean it was safe to give the original solver control.

### Reproduce the negative clearance check

From the repository root run the following two commands separately.

```sh
python3 -m unittest discover -s verification/helm-impacts
python3 verification/helm-impacts/clearance.py
```

The unit tests verify the detector. The second command must exit nonzero on
these captures. It tests the unit cubes used in the experiment. Actual native
partial blocks, shape publication and future trajectories need separate proof.
99 and 22 overlapping pairs respectively were hull plating on both sides.

The fixture contains the last paired pre-step poses at callbacks 39071 and 39287.
Each body stores its centre of mass in world coordinates, rotation as x/y/z/w,
the mass-weighted pivot relative to the minimum occupied cell centres, and inclusive
x/y/z-low/z-high runs from the surviving shipyard cells. Cell totals and masses
match the final live measurements for all four hulls. Each started with 2,436
occupied cells. The reconstruction used the VS 2.4.11 masses for stone, red stained
glass, shroomlight and barrel and the default 1,000 kg for these Voidcraft blocks.
The independent SciPy comparison used a spatial tree and 45 final paired poses
per run. It found 221–224 and 101–109 intersecting pairs respectively.
Depth is the smallest translation along a separating axis for one pair of boxes.
It does not measure the total distance a ship travelled through the other hull.

### Partial compression follow-up

The experimental solver continued to charge pressure across material that
already had partial work. A regression showed a contact under load even after
the opposing face backed into the resulting void. The next isolated model
reduced the struck face by the volume represented by paid material work,
preserved the rear face and retested contacts against changed geometry.
This did not change the native full cells.

In helmturn3 at 101.07 m/s first load, 530 / 739 actual edits preceded the first
outward sample and 877 / 1,137 were confirmed by the end. At callback 36695
the game had caught up with all 2,014 removals. The volume and per-cell work
checks agreed within 1 J. Yet 555 surviving full-cell pairs intersected, with
115 deeper than 0.25 m. Even the reduced boxes had 364 intersections, 45
deeper than 0.25 m. This snapshot precedes the force calculation at 36695.
These figures are independent of the
two original playback fixtures. The experimental handoff still failed.
Edit latency p95 was 424 ms. The slowest batch alone took 168.57 ms.
Neither a reversal nor empty edit queues suffice as handoff criteria.

## Sweeping the remaining hulls (#995, #1005)

Two measured stock Endeavour poses in clearance.json still intersect after
the ship edits complete. Repeated sweeps on those ships cost server time.
During a separate automated helm experiment (helmturn8), a 5 ms sampler
recorded 832 stacks within CollisionWitnessTracker.discover after the last
tick with edits. 140 included the nested hypotenuse calculation for a box.
These counts reflect sampling in a diagnostic client, not direct timings.

The microbenchmark selects both sets of voxel centres at most 1.8 m apart
from clearance.json. Each pose is the earlier endpoint of HELMSTEP, so the
velocities are from the previous physics callback in the same dimension.
It times only the resulting list of unit cell sweeps. Original 2476de96b and
the optimized path ran in separate JVMs. Allocation is the median current
thread byte count per pass over seven groups of 80 passes, after four warmup
groups. The regression required at least 10% less allocation on each list
and identical serialized results. The unchanged baseline failed at 100%
of original allocation. The optimized code shares the two initial bases and
the separating axes within one pair scan. It rebuilds the axes after rotation
and uses the original rounded half-diagonal for a unit cell.

| Recorded body pair | Near pairs | Original bytes | Optimized bytes |
|---|---:|---:|---:|
| helmturn1 | 2,204 | 2,940,336 | 1,036,376 |
| helmturn2 | 445 | 571,048 | 204,824 |

Both snapshots yielded only misses or initial overlaps. A second comparison
used those same cells with 24 other translation and rotation combinations
per pose. All 66,225 results including the two original lists matched, with
8,100 hits. Those extra motions are arithmetic tests. The permanent
CollisionSweepTest compares the cell path to individual region sweeps for
each result field, including time, contact point and normal.

A separate time-sliced writer in the isolated solver illustrates why the
server timing gate remains open. In helmturn7, all 2,083 edits drained in
order. The slowest edit batch took 25.36 ms. All 16 server ticks that
applied edits exceeded 50 ms. Only 47 target and 41 pilot ship blocks had
opened by the last inward sample. Failure to edit latency p95 was 2.06 s.
The two bodies remained interlocked with 371 compressed box intersections.
The prototype, experimental writer and pair filter stay outside gameplay.
These measurements establish neither normal flight nor fleet performance.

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

### Ground contact on the main hull versus an island (#1007)

For the two-ship vertical arena, run this command from the extracted pressure
evidence directory. Substitute the flight number for both 14s to replay another
recording. The seed selects the original upper hull by six-face connectivity.

```sh
python3 verification/hull_audit.py pressure/census/11.txt pressure/census/14.txt removal14-full.log -28669952,131,12290073
```

The audit assumes a clean arena, ship 1 on top, one ship strike followed by
ground contacts and no construction. It pairs ground front changes with
successful receipts, checks ordinals per episode, compares work and opening
counts against the final counters, and accepts only air or the Voidcraft seal
as a replacement. It restores those paid ground cells in memory and counts
the size of the component containing each one immediately before landing.
This tests connectivity. It cannot assign individual Krunch impulses.

| Flight | Measured strike m/s | Upper / lower openings | Landing m/s | Ground openings | Size of section struck |
| --- | ---: | ---: | ---: | ---: | ---: |
| 14 | 77.90 | 216 / 3 | 36.11 | 24 | 2,216 |
| 15 | 77.90 | 212 / 4 | 34.16 | 30 | 2,223 |

Both ran automated Survival helm input with the revised support check and
extra trace output. In flight 14 the server found the same three-cell nose
and a singleton disconnected at tick 1261, before impact at the other end.
The upper save had 231 air replacements and nine fields. In flight 15 the
server found a singleton at tick 1288 and the save had 223 air replacements
and 19 fields. Ground receipts totalled 89.1 and 106.2 MJ. Neither flight
passed the primary response test. In flight 15 the ship changed vertical
speed from −26.77 to +3.43 m/s at callback 26258. The earlier witness
at 26204 cannot account for that callback. Only 44 MJ of ground work
had committed by the reversal tick.

In flights 8 and 10 all three ground removals were from a component of
three. Flights 9 and 12 lack a complete match between front changes and
payments, so the audit refuses to assign a component. Even when the main
hull lands, the rigid response and material failure still need coupling.

### East ridge and skipped physics steps (#1008)

Use a fresh disposable clone. The version of the pilot with `--ridge`
uses the recorded world seed 659 and x = −2172 m. The earlier route used
−2208 m and first contacted spruce leaves. This second route crosses an
area with stone, snow and dirt. The helm controls the ascent and the run
toward the ridge. No collision velocity is injected. Setup commands warm
the corridor, create the stock Endeavour 5 and seat the test pilot.
Exact altitude and impact material can vary between flights.

```sh
git clone --local . ../east-ridge
python3 verification/helm-impacts/instrument.py ../east-ridge --ridge
mkdir -p ../east-ridge/run/config
printf '%s\n' 'gate.terrainDeformation=true' > ../east-ridge/run/config/voidcraft-collision.properties
(cd ../east-ridge && POWER_SHARE=0.68 bash verification/helm-impacts/run.sh mountain east1 :96)
python3 verification/helm-impacts/admission.py ../east-ridge/build/helm/east1/client.log mountain 120 --require-excavation
```

For the later lower approach, substitute `--low-ridge` for `--ridge`
when installing in a fresh clone. This changes only the altitude at which
the harness presses all-stop, from 108 to 96 m. The ship still climbs while
it slows. Flight 9 cleared the ridge near y=170. Keep such runs as negative
controls and record the actual altitude, forward speed and surface.

For the separate operator-disabled control omit the properties file and
`--require-excavation`. Check that terrain remains intact. For the enabled
case the new flag requires increasing terrain work by the following tick,
complete counters and no decrease. A later scrape cannot substitute for
excavation during impact. Verify actual cells in the save independently.
All modes reject stale frames, step gaps and overruns after helm input.

In ridgeSolid1 callback 38252 began at 139.33 m/s forward with 70.52 GJ
translational kinetic energy and ended at 137.88 m/s. Ship mass was
7,265,200 kg. At tick 458 the tracker reported two out-of-envelope
results, an initial overlap and a non-response. Tick 459 reported 69
overwritten steps. The next observed forward speed was 0.55 m/s at
38678. Tick 460 lost 32 samples to freshness and 461 reported a further
77 overwritten. A later sliding witness at 38708 generated zero work.
The final counters at tick 1692 showed zero hull receipts, zero cells
and zero terrain work. The actual primary impulse is unobserved in this
recording. The pre-impact kinetic energy is not a damage allowance.

The generator regression failed before adding the east route. The
resulting pilot source matched the recorded source byte for byte.
Six negative checks failed before the capture and terrain checks.
All 62 verification tests passed. The gameplay case stays open.

### Budget refusal during the primary reversal (#1008)

Lowering the ascent cutoff to 96 in a separate recording (ridgeSolid3)
gave a stock Endeavour 5 approach at 126.71 m/s. Two real consecutive
responses reached the server. The first ended at 112.54 m/s forward.
On callback 36740 the next reversed to −30.88 m/s, with both rotations
and the change of angular velocity captured. Translational plus angular
energy went from 53.755 GJ to 4.952 GJ on that second step. The known
linear acceleration contribution was about +67.91 MJ. A budget refusal
prevented that step from starting any damage transaction. A later
scrape opened one cell for 0.6 MJ. The ridge remained intact.

The terrain path sorted cells along one axis. Unlike the ship pair path
it omitted the second-axis row index even for dense sections. The tracker
stopped after requesting candidate 65,537, with only 1,258 actual swept
tests on that step. The earlier, separate weather hypothesis did not
explain this rejection. Minecraft recorded 42,633 chunk-generation events
in the instrumented run through the post-impact sample, all inside the
test area or shipyard. This does not rule out local chunk stalls. Later
in the flight the server dropped 131 steps.

The full-size replay used the two recorded intervals, the 2,436 occupied
cells of a matching undamaged stock ship and a read-only terrain census.
It reconstructed the centre from the assembled plate position, used the
nominal stock tensor and treated occupied hull cells as full cubes.
Thin snow and grass were empty. These are approximations. On the old
tracker the two steps reproduced the same 19,902 cell reads, 1,310 sweeps
and the same two verdicts as the live recording. With the index enabled
they used 20,134 reads and 1,458 sweeps. The second step admitted a
121.15 m/s normal hit on a full snow block backed by stone. The first
step remained out of envelope. The replay stops at witness admission.

The dense-section regression failed with BUDGET on the old tracker.
It requires the measured response, including at least the opposed face
and edge and corner sweeps. All 70 focused tests passed with the same
query, pair, test, patch and drain ceilings. This change does not give
the game control over the native collision response.

### Ridge impact and the Helm warning (#1008)

Flight 5 with the dense row index (be2317c5a), stock Endeavour 5, 96 m climb
cutoff and 0.68 power share admitted 138.226 m/s at callback 39200. Forward
COM speed fell from 138.438 to 1.214 m/s. The first transaction opened one
cell for 35,200,002 J. Across 153 commits the hull spent 62,534,579,002 J on
1,930 openings, and resistance took the remaining 192,473 J. Terrain got zero.
The tilted hull normal gave 2.089 mm clearance to the ground plane. The actual
first air span ended at 8.506 mm, at the near face of snow block (-2177,143,-2603).
TerrainFractureTest checks those coordinates and their reflection.
GroundCrashDriverIntegrationTest checks excavation, voids and payment.

In the same flight, a timing probe around server-thread getChunk calls over
5 ms measured 3,020.53 ms for a synchronous full request at (-130,-164)
from WorldTerrainProbe via the bridge readout. Flight 6 with the resident
warning lookup (bfa817544) had no such recorded call from the warning.
Other callers still blocked. This was a separate failure. At callback 39104,
the server received +135.749 to −24.200 m/s forward but produced only a
0.001 m/s SLIDING witness. No damage was paid at reversal. Later ground
contacts must not satisfy the original impact. Both flights fail acceptance.
These are instrumented automated Survival controls in a disposable integrated
world, with terrain deformation enabled. Neither is manual multiplayer signoff.

### A remote overlap hid the bow strike (#1008)

For ridgeSolid6, replaying the stock occupied hull and saved ridge with
the three poses around callback 39104 reproduced the 0.001 m/s slide.
The first overlap at (-2186,138,-2646) had a normal almost parallel to
the new contact at (-2177,135,-2607). The pair represented the entire
mountain. The parallel-overlap filter discarded the bow sweep before
checking its measured response.

The terrain path now checks all starting overlaps on either participating
cell. A parallel entry sharing a hull cell or world cell remains ineligible.
Unrelated overlaps cannot suppress a new strike. The same motion now
produces a 135.700 m/s measured hit with 162 sweeps across two intervals
in both replays. The replay treats occupied hull cells as full and uses a
proxy inertia tensor. It tests witness selection only. It cannot prove work
paid, momentum exchange, sustained performance or gameplay acceptance.

### Glancing corner before a distinct loaded column (#1008)

Flight 7 with 0fe962679 at callback 41462 changed forward speed from
124.975 to 31.112 m/s, with 54.182 m/s of lateral velocity after impact.
The first corner left the side of a dirt block. It failed the high-speed
geometry test and the tracker had already discarded later contacts. No
work was paid. This still fails the live acceptance criteria.

In a replay of the flight's recorded poses, the same early corner remains
rejected. A different column at (-2185,131,-2633) passed the measured
response and geometry checks at 124.913 m/s. This replay uses flight 6's
terrain from the same seed and route because the region file in the flight
7 save was empty. There were 705 sweeps before and 706 after the change.
The alternate search retains at most MAX_PATCHES_PER_PAIR candidates from
existing sweeps, ordered by arrival and both cell positions. Only a single
rejected leading patch can trigger it. No matched contact, initial parallel
overlap on either cell, floor seam, shared hull cell, same terrain column or
excessive speed can grant a second strike. At most one alternate is admitted
under the existing read, sweep and output budgets. A second test where both
rocks were left behind still refuses the contact.

### Unsettled work at the end of a recording (#1008)

Ridge flight 8 on the a4fb0ae8a calculation recorded a 112.109 m/s
witness at callback 38864. The episode ledger started at 44,171,837,330 J.
The independently measured change in kinetic energy including rotation
and known linear work was 26,080,714,019 J. The ledger's starting amount
is an ideal estimate. ImpactBudget applies the measured ceiling before
deformation. It would be incorrect to report all pending work as available
for destruction.

Two cells opened on tick 334 for 130,666,669 J including shock. By tick
345, 11 commits had spent 3,721,866,669 J on 104 openings. Both leading
terrain rays encountered oak leaves outside the permitted strata. Ground
work was zero. The final outstanding 40,449,970,661 J did not settle
during the recording. The game dropped 3,190 samples after helm input.
There were 35 server weather requests over 5 ms for projected terrain
or biomes after forward input, the longest 6,471.56 ms.

The standalone ledger audit still reports partial observations. When
receipts are present, admission.py now fails if the matching episode
retains pending or reserved work at the end, even if every payment adds
up. A terminal explicit release can settle the remainder. Run
`python3 -m unittest discover -s verification/helm-impacts` and repeat
the mountain check with `--require-excavation`.

### The same server tick can already be too late (#1008, #995)

In the instrumented ridgeSolid10 run the pre-response forward speed was
137.837 m/s and the post-response speed was −18.682 m/s. The witness at
callback 38606 measured 137.782 m/s. Before the first payment, callbacks
38612, 38618 and 38624 placed the closest patch 0.735, 1.147 and 1.562 m
apart. All three observations reached the episode book on tick 282.
By the time P7 prepared the opening, the episode was separated. The
terrain gate forbade excavation. P8 still spent 79,733,335 J on one
opening during that tick. By tick 526 the ledger had spent 59,871,737,335 J
in 142 payments, opened 1,845 cells, and released 433,740 J as resisted.

The flight used an experimental weather guard with a projection error, so
it cannot establish release performance. It does establish notification
order on the game thread. The disposable instrumenter now emits
HELMSEPARATED at confirmed separation. Admission checks the placement
of HELMPAID relative to that notification or the older three-consecutive-step
HELMAPART trace, scoped to the episode. Even a passing order check would
not prove that a paid layer changed the native velocity.

### Projected weather during the lower ridge approach (#1008)

Use the east-ridge commands above with `--low-ridge`. Before running the
tour, instrument only the disposable clone and after the tour audit the
client log, including its integrated server output.

```sh
python3 verification/helm-impacts/weather_probe.py ../east-ridge
(cd ../east-ridge && POWER_SHARE=0.68 bash verification/helm-impacts/run.sh mountain east11 :96)
python3 verification/helm-impacts/weather.py ../east-ridge/build/helm/east11/client.log
python3 verification/helm-impacts/admission.py ../east-ridge/build/helm/east11/client.log mountain 120 --require-excavation
```

In VS 2.4.11 a snow or freeze attempt on a shipyard chunk can wait
for a distant world column twice, for occlusion and biome. The adapter
checks the projected column and the biome manager's quart neighbours
without requesting loads. Unavailable samples use the same below-world
position as a sheltered ship. A sentinel never needs another projection.
Priority 1100 wraps the VS operations from the outside. The lower-priority
trial projected a world position again and produced shipyard coordinates.

Between forward input and DONE, ridgeSolid11 saw 10,334 resident samples,
14,483 deferred and 21,779 below-world biome calls including VS occlusion.
No server chunk request in either VS weather wrapper crossed the 5 ms
probe threshold. The timing probe cannot exclude shorter waits. The
instrumented client and asynchronous simulation still lost 722 stale frames.

The separate collision check **failed**. The measured normal speed at
39446 was 138.273 m/s. Velocity along Z went from +138.326 to −19.639 m/s.
Only 86,666,669 J of hull work was recorded by the outward tick. Through
the last observation 153 commits opened 1,995 cells for 64,484,104,003 J
including shock. Ground work was 1,580,100 J with deformation enabled.
Of 64,501,585,159 J generated, 614,862 J was resisted and 15,286,194 J
was still pending. This flight demonstrates the loading correction and
continues to reject rigid reversal followed by late work.

### Later responses in the same fall (#1006, #1007)

Run the vertical Survival tour with the instrumented checkout and feed
the full client log to `impact_ledger.py` and `admission.py LOG vertical 30`.
A HELMSUPPRESSED row identifies a continuing impact in the book, the
opening and later callbacks, the actual response window, the ideal work,
measured loss, slide allowance, normal ceiling and world point. The audit
groups by episode and response window and retains the largest normal
ceiling for comparison. It never adds this to spending. Several patches
can describe the same motion. Earlier logs lack this probe.

In removal16 the Endeavour 5 struck from below at 77.706 m/s. The upper
ship lost 229 cells and the pilot ship four. At 25742 the falling upper
ship touched ground at 34.044 m/s near (−1.68, −60, −124.69). At 25802
it hit at 46.315 m/s near (16.88, −60, −154.68). Both reached tick 1472.
Only the first started a ground ledger. Its 257,594,825 J generated
included slide work. Seven payments opened 25 cells for 89,650,000 J
and 167,944,825 J was resisted. The old log cannot establish the
hypothetical normal ceiling of the second contact.

In removal17 a 77.493 m/s underside impact opened 205 and three cells.
The first 33.711 m/s ground strike at 25742 preceded three separation
samples (0.169, 0.317 and 0.466 m). The largest response, at 25766,
changed vertical velocity from −27.897 to +1.573 m/s. Both samples used
geometry 54. The live ship already had generation 55. The tracker
allowed the stale poses for separation only. No fresh witness reached
the book for that response. The later four suppressed contacts were
on a different episode with normal ceilings of 0, 0, 963,858 and 0 J.
The ground total was 23 cells for 85,100,000 J. Both flights failed.
Reopening every episode or accepting stale geometry would be unsafe.

### Recorder cost and stale state after hull loss (#995)

Three isolated dedicated launches used stock Endeavours at 100 m/s relative, shields
down, the experimental axial solver and Java Flight Recorder execution sampling every
2 ms. Each started with 2,436 blocks per ship and saved 1,460 per ship. The range
recorder saw the correct counts even when its state digest was wrong. Substituting
the old engineering console alert level at one surviving coordinate on each ship
reproduced the baseline hashes exactly. The range now tracks projected changes
while recording, without publishing authored structure events for those changes.

| Recording | Server thread samples in the block census | Final hashes vs saved blocks |
|---|---:|---|
| range-1797543984493-1 | 175 / 1,119 | Both differed |
| range-1797544247151-1, cache alone | 112 / 1,513 | Mismatch |
| range-1797544391279-1, including projections | 155 / 1,888 | Both matched |

Samples run from the first observed solver stack until the receipt log drained.
These are fractions of observed stacks on a shared host. Timing varied substantially.
The third run still took up to 308.4 ms on a changed tick. Only 12 of 1,952 edits
preceded the last inward force sample. This does not qualify the collision response.

The recorder retains at most 8,192 encoded lines and 1 MiB of encoded bytes per
observed hull, then falls back to the original sorted SHA-256 calculation. A replay
of 976 missing coordinates in batches of up to 32 checked both digests at each batch.
Over 372 timed batches the original median was 959 µs and the cached median 192 µs.
These batches benchmark the recorder only and do not set the number of failures.

To compare a final whole-census row with a stable save, export just the occupied
blocks for that one ship as one line per cell, in the form
`x,y,z=Block{namespace:block}[property=value]` with Minecraft's exact property order.
Use a clean flush with no intervening edits. Incomplete regional observations fail.

```sh
python3 verification/helm-impacts/range_digest.py report.jsonl 1 ship-one.txt
python3 -m unittest discover -s verification/helm-impacts
./gradlew :test --tests '*RangeDigestTest'
```

### Timing is mandatory in the Endeavour range (#995, #1005)

On d43040607, the default-gate dedicated command below returned success for both
full-sized stock pairs. The approach check failed on both recordings. The range
judge now runs that same timing check for axial pair cases at 30 m/s and above.
It uses the witness selected for the rest of the report. Missing timing fails
acceptance. Passing this optimistic tick-level check alone cannot qualify coupling.

```sh
COLLISION_REPEATS=1 tini -s -- bash scripts/collision-range-smoke.sh endeavour-pair-30 endeavour-pair-100
python3 verification/endeavour-collisions/measure.py build/reports/runtime/collision-range/feasibility-1797544708809156501.json --check --acceptance
```

| Recorded closure | First outward tick | Paid ticks | Work by end of approach | Opened / net lost per hull | Depth | Disabled per hull | p95 whole tick |
|---:|---:|---:|---:|---:|---:|---:|---:|
| 30 m/s | 23 | 23–40 | 1.244% | 77 / 66 | 8 | 26 | 76.897 ms |
| 100 m/s | 33 | 34–232 | 0% | 1,019 / 887 | 30 | 157 | 63.554 ms |

Both ships still registered 10 MN of forward force after each trial. At 100 m/s
the pair lost 6,206,936,764 J in the physics response. The episode generated
6,289,469,451 J, consumed 6,206,782,048 J and released 82,687,403 J, with
82,532,687 J above the response limit and 154,716 J resisted. Nothing remained
pending. A closed ledger can still represent a failed crash.

### Contact across a terrain grid boundary (#1007, #1008)

A full hull cube at a fractional position previously kept the largest of a
few candidate intersections. A flat 1 m² face shifted by 0.375 and 0.5 m
retained 0.3125 m². Moving a 3 × 3 keel by 0.375 m on both horizontal axes
at 120 m/s left the terrain receipt at 4,608,000 J although the measured
two-metre path spanned 16 stone blocks per layer. A ledger can balance
even when the contact area is wrong.

The new measurement clips against adjacent full cubes in the witnessed
terrain layer at one compression pose. One area-weighted column per
hull cell keeps hull paths disjoint. The world side uses the separate
pieces of admitted columns, each carrying its own share of the available
energy. Duplicate terrain coordinates can be paid only once. A missing,
unloaded or protected block never grants a path to the material behind
it. Partial shapes retain the individual shape measurement. Supported
sliding still uses the existing track.

The unrestricted shifted fixture now pays 8,192,000 J for 32 stone cells.
Denying one shared surface tile and revoking another before commit leaves
28 edits and 512,000 J refused at commit. These are geometry and payment
regressions with abundant load. Neither count is a gameplay target. The
pre-response sweep is still bounded to a physics step. This does not
replace the native contact response or establish coupled excavation.

Run the geometry, protection, persistence and response checks with

```sh
./gradlew :voidcraft-domain:test --tests '*GroundContactColumnsTest' --tests '*TerrainFractureTest' \
  :voidcraft-adapter-fake:test --tests '*GroundCrashDriverIntegrationTest' --tests '*CollisionWitnessTrackerTest'
```

The first instrumented retest of the changed geometry, before the
bounding-box optimization, used the seeded east ridge, automated Survival
helm controls and opt-in terrain deformation. Flight 12 measured 136.891
and 137.082 m/s on callback 39794. The driver chose one witness for the
episode and measured just 0.0822 m² on one beam mount. Forward velocity
changed from +137.105 to −18.555 m/s. Of 64,866,288,669 J committed to
the hull, only 37,434,669 J had been paid by the outward tick. Three
terrain edits consumed 632,200 J. The ledger released 2,828,746,349 J
above the response ceiling and 252,458 J as resisted. No energy
remained pending or reserved. The run failed the reversal, separation
and physics continuity checks. It does not demonstrate a gameplay fix.

### Independent contacts on the same terrain impact (#1008)

Two failures from full Endeavour 5 helm flights have separate regressions.

* Flight 12 retained two measured contacts but used only the bow. Replaying
  both sweeps against the recorded ship and the same-seed terrain survey
  yields 0.0822 m² at the bow and a separate 0.0961 m² at the wing. The
  crash driver now tests disjoint aligned hull paths on the same response.
  Each terrain path uses its own pose and velocity. The episode still
  credits one energy source. The integration test checks both edits,
  accounting, duplicate columns and terrain protection.
* Flight 13 turned from +131.93 to +99.10 m/s forward and gained 31.75 m/s
  upward velocity. No witness, episode or edits were recorded. In the
  full-size reconstruction an already embedded leading patch hid an
  independent later contact. The tracker now checks the bounded candidate
  set when all leading patches are embedded. It excludes the backing
  behind every rejected patch. The replay used representative inertia,
  full cubes and an earlier terrain survey because the actual region
  files were empty. It recovered a candidate on spruce leaves. It cannot
  identify which material carried the native impulse.

Run the same tests above including GroundCrashDriverIntegrationTest and
CollisionWitnessTrackerTest. The two measured areas and the alternative
contact are replay results. Both original flights failed live acceptance.
The native solver still controls the motion.

### Leaving the side of a cliff (#1007, #1008)

Flight 15 turned sideways after the first impact. The initial forward
component fell from 136.38 to 54.92 m/s and the rightward component rose
to 47.61 m/s. The first terrain reads showed oak leaves. The flight
produced 40,011,168,669 J of hull receipts across 103 commits, zero
terrain work, 24,740,918,967 J released and 4,460,554,960 J still pending.
The later ground impacts were in the same episode. The trace had 392
stale frames and 26 dropped steps. It failed acceptance.

The original projected normal gap can stay small or negative indefinitely
when the ship flies beyond the edge of the cliff. The new regression moves
parallel to a finite wall, one centimetre off it. Three consecutive
observations with the entire current hull clear by the existing separation
margin can now establish release. The swept terrain query must first return
empty and the measured response must be quiet. If that query does not
cover the padded observed hull, a second bounded section query must also
return empty. Missing chunks, motion changes, or staying alongside the
wall give no such proof. This only affects terrain separation. It adds
no impact credit and does not change the rules for continuing a crush.

The instrumented client now prints HELMEXCAVATION after a successful
world edit. For an exposed-rock run, --require-excavation reconciles
prices against the two server counter changes and requires actual rock.
Snow, foliage, a late edit or a positive counter alone cannot qualify.
Earlier recordings lack this material proof and need a new flight.

### Rotating contacts and revision changes (#1005–#1008)

Record the signed relative point speed after the response using the
observed motion of each ship. Transform the original material point and
centre of mass through the new frame. Add angular velocity crossed with
the lever arm to centre velocity. Subtract B from A and project onto the
original normal from B toward A. Fixed terrain has no point velocity.
A positive speed means opening. The log also includes the sum of derived
impulses where available. These are observations and never authorize work.

An outward speed over 0.35 m/s at every measured point of the same pair
on the response callback now triggers the rebound timing check even with
continued centre approach. One lifting corner alongside a loaded face
cannot establish that. Existing axial and separation checks still apply.
Earlier recordings do not have the point-speed field. In flight 16 the
131.676 m/s ridge strike deflected the centre forward at 6.685 m/s.
Separation preceded the first payment in the same tick. The hull consumed
30,136,056,674 J and released 14,881,855,294 J as resisted. Terrain work
was zero. The full flight failed strict admission.

The shield-overload Survival helm retest at 30.280 m/s recorded 8.940 m/s
of separation, 6,184,000 J by reversal and 529,533,342 J eventually.
The first plan on each hull removed one block. Each was followed by a
breach field placement, which changes VS mass. The complete capture also
contained 34 replacement plans whose sampled writes set stable fields.
The old adapter invalidated motion on every phase change. Only plans
writing the same field block at every cell may now retain the revision.
Placement, removal, mixed plans and other block types still invalidate
motion. All structure notifications remain in place. This change cannot
correct the initial rebound or validate a hit across a real removal.

Run the tests with

```sh
python3 -m unittest discover -s verification/helm-impacts
./gradlew test --tests '*VsShipRecordTest'
```

### Confirm the shield setting in a fresh space helm run (#1005)

The first 6bce6aede retests, helmPair30v and helmPair100v, incorrectly
passed VS engine IDs 6 and 7 to the command which resolves Voidcraft
ship keys. The server refused both and logged shield overloads. They
are evidence of rebound with shield activity only. The older space30q
and space100q recordings contain both server confirmations and no
reported shield activity. They still fail the timing checks.

Generate a disposable pair-only client. Start in a fresh world where
the two ships receive Voidcraft keys 1 and 2. The VS IDs continue to
select the render transforms. The two acknowledgement lines must occur
before the pilot input. A shield coming back up, intercepting a ship or
overloading invalidates the control.

```sh
python3 verification/helm-impacts/instrument.py ../helm-client --space-pair
cd ../helm-client
LAUNCH_Z=-130 WATCH_LENGTH=1200 bash verification/helm-impacts/run.sh pair stock30 :116
LAUNCH_Z=-1300 WATCH_LENGTH=1850 bash verification/helm-impacts/run.sh pair stock100 :116
python3 verification/helm-impacts/admission.py build/helm/stock30/client.log pair 25 --require-shields-down
python3 verification/helm-impacts/admission.py build/helm/stock100/client.log pair 90 --require-shields-down
```

Use the original client log. The shorter trace can omit control replies.
Report measured speed separately from the minimum admission threshold.

### Separate a ram from a staging-pad strike (#1005)

SandboxScenario places a packed-ice pad from x −14 to +14 and z −22 to
+34 about each stock Endeavour. Clearing only to +30 leaves four rows.
In helmFree100b the first contact had a net impulse residual below
0.001 N·s, yet the pilot hit the remaining lip at z=109. Reject that
run for isolated-pair acceptance. Keep the original space-pair route as
a supported-ship control.

In a separate fresh disposable checkout use the following commands.

```sh
python3 verification/helm-impacts/instrument.py ../free-client --free-pair
cd ../free-client
LAUNCH_Z=-1300 WATCH_LENGTH=1850 bash verification/helm-impacts/run.sh pair free100 :116
python3 verification/helm-impacts/admission.py build/helm/free100/client.log pair 90 --require-shields-down --require-clear-pads
```

Repeat with LAUNCH_Z=-130, a new run name and a 25 m/s minimum. Check
the two distinct pad commands and two 1,653-block replies before flight.
The check rejects a ground witness anywhere in the recording. A missing
physics interval or substantial work delivered after rebound still fails.

### Repeated ram after separation

In helmOff30 the initial 30.463 m/s strike was followed by a measured
12.323 m/s impact at callback 19121. The second episode generated
zero joules within the 40-tick deeper-layer window. Catch-up under
continued thrust must be distinguished from a newly exposed layer.

The book keeps the existing work ceiling until both complete ship
bounds are disjoint by more than 0.10 m and the original contact
anchors have moved more than another 0.10 m apart across at least
three consecutive outward steps. These are separation checks only.
A later measured strike has to supply its own work. Missing geometry,
removal-only poses, mismatched incarnations, drift and incoming motion
cannot prove free flight. The original receipts and outstanding
obligations stay with their original episode. Ground continuation is
unchanged. Replay with MassFeedbackLedgerTest and CollisionWitnessTrackerTest.

### Strike and clearance in one game tick (#1008)

Ridge flight 16 measured 131.676 m/s at callback 39170. Tick 326 recorded
an opening balance of 45,017,911,968 J, then separation, then a first
receipt of 129,333,342 J on the ship and zero on terrain. The ground
driver rejected all separated episodes before examining the material.
GroundCrashDriverIntegrationTest reproduces the callback order with a
known stone floor. The first run spent zero of the expected 4,608,000 J.
Test the same-tick opening, a veto between reservation and commit, and
a later tick with replacement ground. Keep the normal cost, pressure,
protection and work accounting checks. The stone fixture isolates the
ordering defect. It cannot identify the material in the original flight.

The next Survival flight on 7be27376b missed the impact earlier. At callback
41156, forward speed fell from 136.895 to 50.547 m/s. Mass stayed at
7,265,200 kg. No witness reached the driver at that callback. This still
fails the mandatory live mountain check.

### Braking inside the same terrain voxel (#1008)

Ridge 17, callback 41156. The 18-sample replay used the measured positions,
orientations and velocities from the flight, an earlier same-seed terrain
survey, 2,436 occupied stock positions with full cubes, and representative
inertia. Each HELMSTEP carries the ending callback number and the starting
pose. Offset the starting poses by one dimension step. This reconstruction
cannot identify the exact live contact surface.

On 225c4e94d the replay refused all three candidates at 41156. A point on
the prior sweep advanced 0.106 m farther into solid backing. Its final
inward speed was 4.72 m/s. The old condition required a reversal. Two new
CollisionWitnessTrackerTest cases failed with OUT_OF_ENVELOPE. After
allowing measured compression within the same solid backing voxel, the
replay found one 136.93 m/s witness at 41156. The other two candidates
remained outside the envelope. Four later budget failures remain. The
wrong direction, implausibly short travel, air gap, side exit without
reversal and through-pass controls all reject. No new work source or post-
response speed is used to pay a slice. This is still a replay result.

### Mountain canopy (#1008)

The first six non-air reads at the opening in Survival helm flight 18b
were all minecraft:spruce_leaves. At 137.931 m/s, callback 39794, the
opening terrain quote was zero from 50,226,631,177 J of available work.
The episode later recorded 51,252,538,168 J on the ship, 277,074 J released
and zero spent on terrain. The run had 567 stale frames and 43 dropped
steps. These cells do not prove which material supplied the native impulse.

GroundCrashDriverIntegrationTest failed with no edits for a canopy on
top of rock. With terrain deformation enabled, use the existing material
quote and per-block checks for non-persistent vanilla leaves. An ordinary
0.2 hardness, 0.2 blast resistance leaf costs 120,200 J using the hardness
fallback. The stone behind it requires its own 256,000 J. An air gap, a
denied cut or a replacement blocks that path. FabricTerrainFractureTest
checks the actual Minecraft persistent state. A successful cut neither
identifies the cause of the rigid response nor proves coupling.

### Verify the identity of an excavation receipt (#1008)

When a mountain recording has episode telemetry, require each increase
in terrain work in the first two ticks to match side B of that strike's
receipts in the same tick. TerrainPaymentTest originally accepted another
episode's work, a late payment, an overpayment and an unpaid cut. The
separate counter and material checks remain mandatory. Cutting only
leaves or snow cannot certify the exposed-rock case.

A second reconstruction of ridge 17 extracted the actual 28 full chunks
and 2,436 hull positions from its save. It recovered the same single
136.93 m/s witness on callback 41156. The three surveyed cells along
that path contained nonpersistent spruce leaves. Full cube proxies and
representative inertia still limit the replay.

### A severed fitting is not evidence of a main-hull landing (#1015)

Run `python3 admission.py CLIENT_LOG vertical 30` on the complete log of a
fresh two-ship tour. Include the upper ship's placement. The disposable
adapter prints HELMCHANGE with the hull generation before and after each
applied edit. HELMHIT names the target cell. The check follows the largest
six-face component rule from ADR-0181 for this stock hull. Breach fields
do not restore load paths. A gap in the edit history, an unknown anchor or
a step with only detached anchors fails admission. For older probe logs
the fallback requires a unique candidate cell at the exact recorded
contact point and callback. The test only checks recorded block occupancy.
It cannot prove the native shape, force distribution or lack of a second,
unwitnessed bearing. Retain the motion and timing checks as well.

Flight bearing27 used automated Survival helm inputs after command setup
and pressure changes equivalent to 16525a449. The upper Endeavour started
with 2,436 cells in one component. The first strike removed both
forward conduits and a camera, leaving the beam mount disconnected. At
generation 33 there were 2,288 cells in the main hull and two singletons.
The measured 60.623 m/s ground strike at callback 25562 named the mount.
Only its removal committed. The driver reported no connected backing.
Of 4,335,688,122 J generated, 1,600,000 J paid, 220,274,399 J were above
the measured response limit and 4,113,813,723 J were released as resisted.
This fails the landing requirement. The air behind the fitting must not
transmit that work to unrelated material. A later main-hull contact needs
its own physical proof. See #1015 for the unresolved ownership problem.

### Entry and braking captured before a cut (#1007)

Flight bearing28 made a 33.61 m/s first ground contact, followed by another
bearing on the far corner. The largest centre velocity change occurred at
26414. The next projected entry was still 0.671 m from the plane, so the
same-step check correctly rejected it. Projecting the 2,241 remaining
occupied cells of generation 30 as full cubes showed 16 cells already below
the surveyed plane at the start of that step. Their entry was one step
earlier. Both samples preceded the generation 31 removal.

In the recorded-layout control (full cubes, flat floor), dropping the
response-free historical step yielded HULL_REMOVED at 26408 and only
UNREACHED_GEOMETRY at 26414. Retaining that step finds a 42.82 m/s entry
on hull plating at (-28669951,137,12290059). The episode book admits
1,087,545,278 J normal plus 63,691,815 J slide. This is an offline admission
control. It does not demonstrate damage, survival or correct physical motion.
The tracker requires the identical cut history, contiguous frames, current
cell geometry and the original reach and response checks. This path cannot
cross a cut, revision change, missing frame, or unavailable cell.

### A cut during entry followed by a stable response (#1007)

In flight bearing29, three plates disappeared during the step ending
at 25760, moving the hull from generation 47 to 48. Sixteen other cells
were already moving into the floor at the start of 25766. The old tracker
reported HULL_REMOVED then INITIAL_OVERLAP. The recorded flat-floor control
with 2,181 remaining full cubes now measures a 46.50 m/s strike on a light
strip. It queues 1,080,846,387 J normal and 236,488,218 J slide. The control
assumes the cut began after the entry sample. The original recording only
timestamped the completion of the edit.

Fresh instrumented clients record HELMCUT with the first write boundary
in nanoseconds, the ship, previous generation and certified cell count.
A zero count gives no removal proof. Match it to HELMCHANGE for the same
ship and generation. HELMNATIVE gives the step's closing callback, ship,
two capture timestamps and processing timestamp on the same JVM clock,
then both masses, centres and inertia tensors. Compare the first write
boundary with capture, never with the order of the log messages.

The cross-generation path accepts a response-free entry on a watched body
only when the cut began strictly after capture. The next step must start
from that exact sample, have stable geometry and show a measured response.
Removed cells must clear terrain throughout both sweeps, including rotational
travel. A concurrent ship, unknown geometry or exhausted read budget prevents
the match. No impulse from the mixed step can be spent.

### Unresolved isolated support in the live control (#1015)

In bearing30 at 24626, revision 45, the stock upper ship's 2,238 remaining
positions formed components of 2,236, one and one. The disconnected beam
mount at (-28669952,131,12290073) was the sole bearing. Its point speed
went from 54.72 m/s inward to 13.45 m/s outward. The whole ship reversed
vertical velocity from -55.12 to +1.62 m/s. Of 2,864,781,700 J admitted,
the mount took 1,600,000 J and the episode released 2,863,181,700 J as
RESISTED. A separate ground strike at 24956 took 420,975,002 J. The
first contact still fails the support check. Five steps were dropped
and 235 samples were stale after controls engaged. Keep this run red.

### Clean exit and both saved hulls (#1015)

The instrumented client now calls Minecraft's normal stop on completion.
The recorder waits for the launcher and checks the final dimensions save
message. Abrupt termination remains a separate recovery test. In bearing32
a level file existed after termination but the region files for the second
ship were empty. The first ship still contained its original 2,436 cells.

For stock two-ship worlds retain the scenario's plate centre messages.
VsTestShipFixture assembles a 7 by 7 stone plate. Fitting 2,388 blocks
replaces the centre, leaving 48 additional stone cells. The fit-only
support counts from the earlier recordings were low by 48. Including the
plate leaves the original disconnected verdicts unchanged. Replaying
bearing28 with 2,289 cells and bearing29 with 2,181 also gives the same
contact cells and work.

Run the following against the final overworld shipyard census with one
row per non-air cell in the existing x,y,z=Block{namespace:name} format.
Include both ships and any new fragments. The check compares the full
coordinate and material maps after replaying the recorded edits. Transient
breach fields do not count as permanent hull. This is a single-world audit,
independent of client visibility, native mass and crash recovery.

    python3 hull_audit.py --check-save census.txt client.log

The experimental bearing33 run enabled VS connectivity and splitting with
edge and corner adjacency off. Both hulls matched on disk. Of 4,630 stored
cells, 18 were breach fields. The 4,612 permanent cells still formed
components of 2,415, 2,194 and three. The beam mount, conduit and hull
camera remained together at their original coordinates. The experiment
does not demonstrate a safe transfer to an independent body. The run
dropped 722 steps and failed both impact checks. Default settings remain
unchanged.

### What the helm sees before the rest of a pair impact is paid (#995)

The disposable client logs HELMSPLIT for the ship driver's outcomes and
HELMPAGE for the stopping condition on each side of a plan. Split amounts
are offers. Compare committed amounts with HELMPAID on the same server
tick and the same two sides. The ledger audit does this for instrumented
runs and exposes the front history and the two cell counts. A crushed
cell counter alone cannot prove a block was removed. Compare both permanent
hull maps with a clean save.

Run helmFront100 used two stock Endeavours with pads cleared and shields
down. Normal helm input after setup produced a 101.012 m/s impact at
31331. Measured loss including external work was 6,384,550,014 J. The
episode admitted 6,332,236,844 J. At tick 1810 the first two columns
each hit a layer boundary. One block per hull and 5,408,000 J had
committed by the outward tick. The hulls separated axially at 5.385 m/s.
When separation was confirmed, 17 and 14 cells had been crushed for
101,600,003 J. The episode continued to pay slices for moving ships
that were already apart.

The last of 260 payments came at tick 2215. The driver reported no
connected backing at tick 2221. The two receipts totalled 3,188,408,671 J
and 3,143,682,683 J. The remaining 145,490 J were resisted. The final
material maps matched both saved hulls, with 995 and 1,035 blocks missing.
Four reactors and four main engines were missing on the target. The
attacker lost its helm. The run failed for delayed payment, 864 stale
frames and 60 dropped steps. It establishes that this one-block opening
continued after separation. It cannot qualify the physical response.

### Terrain scan reuse in bearing35 (#1007)

A synchronous discovery can inspect the same resident terrain section
several times for consecutive poses. Cache only completed queries with the
same dimension and clipped region, discard them after discovery, and
charge each logical read against the original step and tick budgets.
The 60.27 m/s ground run avoided 748,251 of 1,120,448 logical terrain
reads. It still had 276 stale frames and three lost steps. Of 4,301,822,807 J
admitted on first landing, 22,933,334 J had paid by the next tick. Capture
ended with 2,880,216,665 J paid and 1,421,606,142 J pending. The upper hull
lost 31 blocks before landing and another 912 by clean exit. The attacker
lost two plates. Most work followed rebound. This run also fails.

The companion helmFront30 run measured 30.469 m/s. Each hull lost one cell
on the outward tick (6,112,000 J total). At confirmed separation three and
five cells had gone for 16 MJ. The initial episode admitted 574,503,961 J,
limited 41,630,565 J against the measured response and paid 532,733,343 J.
Both sides recorded NO_PROGRESS on the last 140,053 J. A later contact
spent 666,668 J without breaking another cell. The saved target and attacker
lost 103 and 52 cells. The target lost a reactor. The attacker lost a
launcher and two magazines. Axial separation was 9.029 m/s and the run
had 131 stale frames. The first episode failed both payment timing checks.

### Directional propulsion after contact (#995)

Run the physical inventory after verifying coverage of both shipyards. Use
a recording with one initial fit per hull (revision 1 to 2), a complete
saved census with block properties, and no construction or relocation.

    python3 propulsion.py client.log census.txt

Each row gives ship, engine type, local thrust direction and surviving
count over installed count. Exhaust faces the opposite direction (ADR-0046).
Count each original location once. A survivor may be unpowered, isolated
from the helm or attached to a fragment. Verify commanded motion separately.

In the experimental back30 Survival flight, two full Endeavours met at
30.469 m/s. The pilot sent Back through the flight view on the first
failures. The piloted hull lost both north-pushing thrusters, retained
five of eight east-pushing ones and retained all eight west-pushing ones.
The target lost all four south-pushing main engines. All 155 removals
were applied by the first outward movement and verified on disk (66 and
89). The pair still had 40 native cube intersections at the end of the
recording. This run fails the handoff requirement. These figures come
from a separate prototype with the regular damage path disabled.

### Six refused full-ship contact states (#995)

Run `bash verification/helm-impacts/contact-replay/run.sh` from the repository root.
The [standalone replay](contact-replay/README.md) runs against snapshots of the
experimental pair filter on the integrated server. The harness is outside the mod
source sets. Passing a replay only qualifies the recorded physics step. It cannot
establish whether Minecraft has applied the changes or whether the native contact
filter can be released.

### Overworld air readings and terrain trial limits

In the experimental full-size rock4 run the E5 crossed a positive gap before
the adapter acquired the ground pair at callback 42734. The helm drove the
ship forward at 134.995 m/s at first work (42794). The centre moved 42.47 m
between the first and last loaded samples including the approach through
leaves. The last measured input at 42908 was 124.001 m/s. There is no
subsequent measurement verifying the predicted 119.415 m/s. The 17.161 GJ
candidate total splits into 0.720 GJ of deformation, 10.520 GJ of inelastic
loss and 5.920 GJ of ejecta energy. Peak angular prediction error reached
0.00054 rad/s. The slowest contact step took 129.3 ms.

Reject this result. The model predicted 998 removals while the server
reported only 77 completed. An oak leaf changed distance to its trunk from
two to three. A state check aborted the rig and 34 edit lines from its
unfinished logging batch were absent. Reading the save confirmed only two
ship cells missing. The experiment bypassed gameplay permission and defense
checks. Its exterior footage missed the terrain. The client logged 176
block-model errors while starting. The harness now waits for the loading
overlay to clear before creating a world. Inspect footage separately.

The rock4 rig and the older opt-in flight recorder both read a game-thread
VS drag controller during physics callbacks. VS marks this controller
GameTickOnly. In the revised instrument (005a1a601) the game thread copies
the world drag and lift vectors before publishing a view. The output marks
the age of the observation used for the prior interval. Neither its true
application time nor its aerodynamic torque is available from this API.
Do not book the residual as crush work.

A separate seeded integrated flight (rock5) used the new recorder with
`-Dvoidcraft.flightTrace=true -Dvoidcraft.flightTrace.speed=80`. In 971
incident rows there were 968 evaluated intervals and three pending. Median
read age was 58 ms, maximum 3,334 ms. Across 269 evaluated rows with absolute
forward velocity above 20 m/s, median age was 23 ms and maximum 103 ms.
The trajectory exceeded the surveyed volume, correctly refusing takeover
before disabling the ground pair. All 2,436 hull cells remained. This
qualifies the recorder fields only. The terrain, fall and underside
acceptance gates remain open.

### Terrain visibility during helm flight

The instrumented mountain run samples the main camera and a 3 by 5 grid
of sections from the hull forward every five client ticks. HELMVIEW records
the watch tick, ship id, in-range count, resident count, compiled count,
camera position, yaw, pitch, camera-section compile flag, pilot bounding
box, pilot pose and renderer statistics. ViewArea wraps grid indices, so
the moving probes outside the player view radius are excluded. A compiled
section might still be occluded or empty. Inspect the synchronized video
for a visible approach, impact, penetration and separation. Neither a
server region audit nor complete chunk residency proves visual acceptance.

### Check measured motion on the experimental protected floor

Run `python3 fall_balance.py capturedrop12 > intervals.csv` on a continuous
LAND trace ending with the first rejected input. This experiment uses
60 Hz, six recorder indices per interval and isotropic inertia. A result
without the next velocity is deliberately an error. A completed CSV
does not indicate a successful flight. The rejected endpoint supplies
the last observation only.

* `model` is the solver's work in joules. A static reaction has no crush work.
* `contact` is the negative work of the applied contact impulse at the
  measured mean velocity, including angular work. This quantity also
  includes arrest. Never add it to the modeled work.
* `external` uses the drive, gravity and air estimate available before the
  step. `unknown` uses the remaining unexplained linear and angular impulse.
  It is a residual, not another measured force or energy available to spend.
* `mass_change` is the kinetic energy difference from revaluing the
  endpoint velocity at the new mass and moment of inertia. The log does
  not establish where detached material went or prove debris conservation.
* `change` is the actual kinetic energy difference. Compare it to external
  minus contact plus unknown plus mass_change. Errors are magnitudes in
  m/s and rad/s. Check absolute residuals before summing signed work.

In drop12 the 265 dynamic steps and one brake predicted 477.929 MJ of
crush. Contact work measured on the host was 478.428 MJ, external work
44.976 MJ, unexplained work +2.725 MJ (3.858 MJ absolute) and mass change
−23.374 MJ, for −454.102 MJ of kinetic energy change. The largest linear
error was 0.05752 m/s. Some of the largest residuals occur during rapid
deceleration without a mass change. The game-thread air sample can stay
unchanged for several callbacks. Correlation with lag does not establish
that air explains all of the difference.

### Two-ship work and edit audit

Run `python3 owned_receipts.py capture` on a full server log with the VCERODE and
MPART records for one isolated, initially undamaged experimental pair. The
instrumentation reports a step every sixth native callback. A loaded pair must
have one successful claim, complete steps, acknowledged native clearance, all
sequential edit records before release, and a unique side and coordinate for each
partially crushed survivor. Whole-cell work and residual deformation work must
sum to the physical work to within 0.01 J. This check is separate from kinetic
energy removed with mass, shield work, debris and the independent save census.

The command prints a ledger but returns a failure status if the world was still
missing any edits at the final loaded sample. This is a strict timing diagnostic,
not proof of client rendering or persistence. A release between physics steps
can follow a final game-thread edit batch. The mat130 capture had 34 such edits
after the last geometry sample. It still failed the timing check, with 1,575 of
2,834 world edits pending at the end of loaded contact. 8,410,117,600 J paid for
whole cells, and 853,876,856.788 J went into 678 partially crushed survivors.

### Stale sample after through-penetration (#995)

In far300 two full Endeavours closed at 298.599 m/s along the axis. The
experimental solver recorded 8.735 GJ in 18 loaded callbacks. The centres
passed each other at over 278 m/s relative speed. Of 2,718 predicted
failures, 236 edits were acknowledged at final work. A repeated pose on
the departing hull stopped the experiment at 48869 with 866 edits acknowledged.
A further 496 landed before shutdown. The saved hulls lost 763 and 599 cells.
The other 1,356 were never confirmed. A convergence rejection already waited
for the queue, but the stale motion rejection did not.

For the separate stale-stop experiment, run `audit_drain(lines, saved_losses)`
from owned_receipts.py on a single pair log. Supply the independent before
and after census differences in target and incoming order. A successful
drain requires every issued edit exactly once, a matching server completion
marker and both saved counts. It does not verify cell identity, timely
delivery, motion, surviving material work or safe release. The full audit
continues to reject every physics fault even if all edits were delivered.

### Failure sequence and host mass lag

Use `python3 mass_timing.py captured.log >mass.csv` on a full two-ship
instrumented log. MASS quotes weight at a shipyard coordinate. STOCK adds
the side and coordinates. LOSS identifies the physics step, zero-based
receipt index, side and coordinates in the same order as EDIT. STEP supplies
the native mass at entry, cumulative losses at exit and a concurrent count
of acknowledged edits. Do not sum the per-step work twice across sides.

On paired traces LOCAL binds the global callback to the dimension's step.
Use the local counter for LOSS and the global one for ACTIVE, EXTERNAL and
RESULT. Other dimensions can fire between callbacks. ACTIVE must match the
mass left in the stock ledger at the start of the solve. EXTERNAL measures
what the host still integrates. RESULT closes the interval with the next
failure index and the receipt prefix observed before publication. These
records can arrive before the corresponding block changes reach the client.

Run 192 used the prepared pair callback at 100.146 m/s with two full
Endeavours. All 891 steps matched the survivor census. The peak excess
host mass for each ship was 369,200 and 1,050,600 kg respectively. Both
differences fell to zero. That reconciliation did not fix the late world
edits. Only 441 of the first 1,776 losses were applied at first opening.
Three more followed. The client sample was incomplete.

In the interrupted weigh130 flight, at 32879 the target still weighed
2,340,800 kg in the host against 2,131,400 kg of surviving cells on entry.
The incoming ship weighed 2,220,200 kg against 1,773,600 kg. The first 603
acknowledged edits accounted for 222 + 381 saved removals when the client
crashed (#1019). The solver had reported 1,190 failures. Neither the
host mass nor the edit count is a replacement for the structural census.
This diagnostic measures discrepancies. It does not repair a lost queue.

### Client entity section race during a collision (#1019)

In the instrumented weigh130 flight the client threw ConcurrentModificationException
in EntitySection.getEntities while a loose Fire Suppressant item was moving.
Capture section writers in a disposable dev checkout alongside the normal
flight instrumentation. Run this before launching the client.

```sh
python3 verification/helm-impacts/section_watch.py --install ../flight-copy
python3 verification/helm-impacts/section_watch.py ../flight-copy/build/helm/RUN/client.log
```

Check a complete Gradle log. The first observed client mutation confirms
the probe ran. Every off-thread section addition or removal must fail the
check. A flight with no entities, no impact or no cargo drops cannot
establish acceptance. Check the saved inventory and the contacts separately.

In the section130 control, eight removals and eight additions ran on Netty
Local Client IO #0. The call chain led from Fabric's cancellable custom
payload receiver through VSFabricNetworking and VSGamePackets line 132
to Entity.lerpTo, Entity.setPosRaw and the section move callback. No crash
was required for the regression to fail. This is the client direction of
ADR-0080. Hand only valkyrienskies:vs_packet to vanilla PacketUtils before
Fabric dispatches it. Preserve packet order, disconnection checks, and
Fabric's buffer ownership. Keep the server guard and all other channels
unchanged. The probe is excluded from release JARs.

### Live host replacement audit

For a dual-centre trace, run `python3 host_balance.py flight.log > balance.csv`.
This reads stock weights and loss coordinates from the same run as the
per-callback physics measurements. For each ACTIVE step, the current hulls
must agree with the failure history. EXPORTED gives the surviving masses
and cumulative energy, linear and angular momentum removed by both hulls.
MAPPED gives the two commands at native centres in place of the physical
contact impulse. Require one such record for a positive-work step and
none for a coast. Match physical impulse work to the material ledger.
Compare kinetic energy exported at the cut against the observed change
in inertia and mass. The last row lacks a following sample and its
endpoint errors must be left blank.

Report the measured velocity and spin errors at the native body and the
velocity and energy errors at the surviving hull independently. The latter
compare against retained linear velocity and spin after failure. These
residuals include changes in the relative centre and unmodelled external
loads. Never count the equivalent host commands a second time as physical
work.

In the isolated active130 flight, 905 callbacks recorded 7.83153 GJ of
structural work and 9.28917 GJ of exported kinetic energy. At peak the
native bodies still counted 1,071,000 kg of failed material between them.
Over 904 measurable intervals the maximum native speed error was below
1.4e-9 m/s. Surviving hull error reached 0.4433 m/s. The signed kinetic
residual summed to -0.779 MJ, with 19.35 MJ in absolute deviations.
The save confirmed 1,036 and 1,373 cells lost. Nominal shapes still had
318 intersecting pairs. Neither a clean native handoff nor conservation
of the whole live system follows from the material ledger alone.

### First reversal and unassisted fall checks

Run `python3 delivery.py flight.log` on one isolated head-on pair with
complete STEP and EDIT rows. The read of the applied counter at the first
outward step is a server-side observation. It cannot establish the client
render time. Count only the losses paid **before** this sample. Additional
shearing in a later interval is a separate event. The command deliberately
fails if any of the earlier losses were still pending, even if every
coordinate eventually disappeared from the save. This is a strict
diagnostic for these test flights, never a quota for material failure.

| Trial | Paid before outward travel | Observed applied | Pending | Largest queue | Longest observed edit batch |
| --- | ---: | ---: | ---: | ---: | ---: |
| centre100 | 1,658 | 748 | 910 | 1,231 | 20.32 ms |
| centre130 | 2,388 | 1,040 | 1,348 | 1,497 | 31.93 ms |

Run `python3 vertical_flight.py client.log census.txt` against the complete log of
the isolated two-ship underside test with a protected floor and no tow.
Check simultaneous damage on both sides, transfer of the surviving upper
hull, a separate claim while falling, distinct ground edits and two
seconds of continuous support. Compare each measured response with its
successor, retaining the external-load prediction errors separately. One
final input closes the last measured interval. Do not claim the response
to the final command without another observation. Independently compare
both saved hulls and inspect the video. Export the census from the saved
shipyard as one `x,y,z=Block{namespace:id}` per survivor, including both
ships. Properties may follow the ID. Each initial hull must have 2,436
surveyed positions. Match the surviving upper ship at the handoff and
both final sets by position and block ID. The mass and block breakdown
measure surviving parts. Test propulsion and power separately.

The earlier tow36 probe deliberately pulled the wreck upward after the
first hold. It reached support again after a second claim. It does not
pass this unassisted test. Two contiguous series gave peak unexplained
linear changes of 0.008739 and 0.002637 m/s respectively.

### Client delivery and ground integration audit

Set `HELM_REPLICA=1` when installing the disposable space or free-pair
tour to survey both stock Endeavours on each client tick within the
approach window. Run `python3 client_delivery.py client.log` on the
combined console capture from an isolated solver flight. The detector
requires a complete intact baseline, continuous samples and exact cell
matches to paid failures through the final observation. Server loss,
client block state and the mesh drawn in a frame are separate events.
A missing or unloaded ship cannot count as destroyed.

In view100 (99.62 m/s), only 940 of the first 1,669 paid cells had
changed on the server at reversal. Those same 940 were absent at the
first outward client tick, 613. The saved hulls eventually lost 515 and
1,166 blocks including subsequent contacts. This is a **failed** run.
One client hull was unavailable for ticks 551–555 and a ship left tracking
after tick 783. The partial observation used the intact tick 556 and a
continuous sequence through 613. One console EDIT record was split at
its prefix by a MODEL line. Neither the incomplete capture nor the
185 intersecting native cube pairs at shutdown qualify for acceptance.

The ground ledger keeps its original direct impulse residual. It also
reports the signed `integration_work` component from a rotating actuator
arm and normalized host spin, the remaining `unexplained_work`, and
`predicted_spin_error` in rad/s. The integration estimate uses only the
initial state and applied load. The angular forecast is credited separately.
Never add the two residual components to the original residual a second time.

### Mountain receipt audit

Use `python3 ridge_receipts.py capture` on an isolated full Endeavour 5
mountain flight. Add `--materials` when recording LAND MATERIAL rows.
Each row lists side, count, type, hardness, blast resistance, full-cube
flag, crush joules and slip coefficient. The audit checks coverage and
reports how many sampled positions are non-cubes. The reference solver
still treats non-cube placements as cells. Coverage does not establish
shape accuracy.

Require each 60 Hz callback to have an ownership record, step and load,
between one positive-gap claim and its confirmed release. Compare
per-step work with material work, inelastic losses and ejecta energy
separately. The server can apply cells out of order near the pilot. Require
current publication, unique positions, and exactly one permission receipt
for each terrain edit. Test the saved world, input path, response, visual
coverage and tick cost independently.

In peak46 the automated helm flight crossed the high flank at 139.25 m/s
and altitude 153. The save confirmed 37 ship cells and 458 terrain cells
missing. These included 222 packed ice, 123 spruce leaves and 48 stone.
The model recorded 5.053 GJ across 33 loaded intervals. Material work
was 0.393 GJ, inelastic loss 2.998 GJ and ejecta energy 1.663 GJ. The
maximum measured linear error was 0.01570 m/s and the slowest loaded
callback took 78.72 ms. This failed motion and performance checks.
It used historic material estimates and does not qualify as a direct
strike into solid rock.

Run `python3 ridge_visibility.py < client.log` on the original combined
client and integrated server log. Use the last four five-tick probes
before the first positive LAND STEP work. Each must see the same ship
and all 15 forward sections resident and compiled. On peak47 the first
of these probes saw 15 resident and zero compiled sections. The
FlightSections experiment ranks only already scheduled mesh jobs along
a bounded flight path. This does not change server simulation or prove
the resulting meshes were drawn.

For a ridge trace with a final measured LAND INPUT immediately before
each filter release, run `python3 fall_balance.py capture --ridge`.
The output contains separate host work, modeled contact work, drive
and gravity, residual impulse work and changes from revaluing the mass.
There is no integration through a gap in ownership. The chronological
receipt audit is still required separately. Older traces that stop
without a final measured velocity fail this check by design.

### Checking the load estimate without using the next state

Run `python3 fall_balance.py capture --compare-forecast` for a single
dynamic ridge claim with LAND REPORTED rows. The checker reconstructs
the force estimate from earlier samples, measured mass, gravity, drive
and actual contact impulse. It then writes two CSV series against the
same host measurements. One uses the game-thread force reading, the
other the prior-motion forecast. They must share an identical model
and identical host contact impulses. Neither series identifies the
unmeasured external force. For an incomplete claim the command prints
the measured intervals, names the missing interval and exits nonzero.
The ordinary `--ridge` check continues to require a complete handoff.

In air59 the measurements through the input of step 56540 supported
1,359 intervals. Raw p95 velocity error was 0.001051 m/s and peak
0.015099 m/s. With the forecast these were 0.000049 and 0.009213 m/s.
Net residual work changed from 80.27 to 4.46 MJ, absolute residual from
123.18 to 14.16 MJ. The game thread acknowledged 187 hull and 25,066
terrain removals. The flight ended during continued work. The requested
withdrawal never fired because the external flight view hid the helm
buttons. This is neither a completed flight nor a successful withdrawal.

### Missing mountain sections in the flight view (#1008)

Run `python3 ridge_visibility.py --details <client.log` with the
per-section observer enabled. The four samples must still cover the
same ship at five-tick intervals, with all 15 sections present and
compiled at each sample. A detailed sample must account for every
unique section and agree with the aggregate probe. The breakdown is
diagnostic. An unbuilt section still fails the acceptance check.

On corner60, all 60 observations were resident. Forty were waiting for
light and 20 were dirty. None were compiled. The FlightSections replay
includes an experimental FIFO drain after normal client light polling.
It estimates arrivals from flight speed and render radius, deducts the
work already done and stops requesting extra jobs after one millisecond.
This bounds admission, not the length of a single job. The test checks
order, time, and invalid input. The experiment is outside the mod JAR.

### Cabin clearance on the mountain (#1008)

Run `python3 ridge_clearance.py <client.log` on a single-pilot trace
with LAND BOX and LAND BLOCKED. The observer expands the player box by
4 cm. Match each pending terrain receipt to its later edit and report
the greatest separating-axis gap relative to the original player box.
Both a margin violation and an intersection fail. A negative value
indicates overlap with a voxel envelope. Partial voxel shapes still
need their own collision test. This audit cannot see between samples.

The door61 flight had two margin violations (ticks 1149 and 1150) at
3.31 cm above two stone cells. Both were removed at 1150. Air59 had
actual voxel overlap at ticks 968 and 1005. The two cases require
different reporting even though both fail the clearance criterion.

Door61 first loaded at 132.865 m/s along Z, with 64.347 GJ of contact
work through the last observed step. The save verified all 208 hull
edits and 11,117 rock edits. Work was still ongoing at shutdown. No
handoff, final balance or performance pass is claimed. None of the
60 final approach sections was lit. Both door halves opened and closed
before contact, so this run does not demonstrate a door changing under load.

### Auditing a server notification or owned reaction (#995, #1008)

The experimental client can publish several batches within a single
game tick. A LAND SIGNAL after a drain identifies a server notification,
with the number applied at entry and exit. A notification never grants
permission to edit. Its preceding DRAIN must report the real prefix
available at that point. The checker also compares this prefix with
the already logged physics step. A notification without spare budget
can leave the count unchanged. Only one ordinary end drain is allowed.

For a build with the adapter reaction hook run
`python3 ridge_receipts.py capture --materials --responses`. Each
positive-work interval requires one matching submission, after the
step and before the next interval, with the claimed ship and ground
in that order. The separate `reactions(lines)` diagnostic reports
count and work even in an interrupted run. The full audit still
requires a clean return. Submission does not establish that the host
integrated the expected velocity change. Run the motion audit too.

### Compression, replication and release

These are experimental helm flights in disposable worlds with defenses
disabled. They do not establish acceptance. In watch74 (100.08 m/s,
extended VS tracking), continuous client samples showed 539 removals at
the first outward client reading. The server had acknowledged 426 of
1,669 paid failures at the earlier physics reversal. The final census
found 430 and 1,242 missing cells. At shutdown 146 surviving native cube
pairs still intersected. The filter stayed acquired.

In stock75 (30.14 m/s, stock tracking), the adapter kernel supplied the
ordered failure range for each accepted step. The server had applied 142
of 144 at first reversal. The final census found 78 and 69 missing cells.
Client coverage was incomplete. The old release rule accepted a gap of
0.002676 m at step 25559. Vertical speed then rose from 8.54 to 494.19 m/s
over 1,544 intervals. Integrating the recorded known vertical acceleration
at 60 Hz explains the 485.65203 m/s change to within 0.000001 m/s. This
does not demonstrate an extra collision impulse. Audit sustained flight
control and remaining authority independently.

The full-hull release test now requires conservative separation through
the next opportunity to reacquire the pair. Include relative translation,
both angular sweeps and an external point displacement allowance. An edit
acknowledgement alone cannot certify native geometry. The isolated edit
recorder timestamps successful changes in receipt order and permits text
formatting after the run. Use those timestamps and the applied prefix at
each physics step, never the time at which a log line was printed.

### Measuring the cost of delivery

Run `python3 contact_cost.py client.log` with the timed pair probe. Each
VCERODE TICK row contains the tick number, monotonic start, hook duration,
server thread CPU time, server thread allocation in bytes and cumulative
applied and issued counts. The three clocks are in nanoseconds. Sample at
the end hook, after its drain. Preserve the following tick to measure the
interval between starts. Signals between ticks can commit after a sample.
The edit completion clock and tick number come from the server, even when
the trace is printed later.

Use nearest-rank percentiles from the first tick with a receipt through the
last edit, including pauses in delivery. Wall time from hook to hook excludes
tasks after the end hook. The separate interval between starts includes
waiting and is not CPU time. Server allocation excludes the physics, render
and network threads. Check `delivery.py` and `client_delivery.py` separately.

Run `python3 contact_cost.py client.log --physics` on the 60 Hz pair
probe. Join TIME and STEP by increasing firing ID. Report the count of
all timed intervals, then compute duration percentiles over positive
work only. TIME covers the solver boundary including the review,
submission and its instrumentation. STEP includes extra instrumentation
around the solve. The time between two server ticks cannot measure either.

In flight 137 the loaded sample covered 99 of 153 intervals. The median
solver wall time was 1.68 ms, p95 was 54.52 ms and the peak was 176.30 ms
at step 26420 (72.63 ms of physics thread CPU). Eighteen instrumented
callbacks exceeded 1/60 s. Across 46 delivery ticks the server hook
exceeded 50 ms once. Neither measurement qualifies performance for play.

The isolated timed78 run hit at 99.95 m/s. At their respective reversals
both the server and client had delivered all 1,658 initial losses. A later
contact brought the total to 1,659. Across 68 ticks the median hook duration
was 16.74 ms, p95 was 105.17 ms and maximum was 150.24 ms. Twelve exceeded
50 ms. The longest interval between starts was 281.48 ms. This is a failed
performance run with increased tracking distance and 560 forced chunks.

### Separate helm control probes from straight flight

In stock75, guard77, watch74, late76, timed78 and normal79 the client
pressed Space in the helm flight view on receiving a signal after the
first modeled block failure. The log records this as `ASCENTTOUR HELM UP
true`, separately from the forward key. These runs probe continued control
under load, not a straight unassisted collision. In particular the later
vertical acceleration in stock75 followed this Up command. It must not be
counted as rebound energy. The straight pair acceptance check now rejects
the extra input even if a key was refused. Leave both the signal and the
key handler out of straight trials.

Normal79 reduced forced loading from 560 chunks to eight. At 99.89 m/s
the server still had 508 of 1,677 paid failures pending at the first
outward motion. Client delivery was incomplete. The maximum server hook
duration was 176.62 ms and p95 was 110.99 ms. This single comparison
cannot establish a causal performance change.

### Forward-only ledger and delivery checks

The straight runs removed the Up trigger and its key handler. These are
automated seated flights in an instrumented integrated Minecraft server
with two full 2,436-block Endeavours in space, no shields, increased
tracking distance, eight forced target chunks and ordinary damage off.
They exercise the experimental owner outside both distributed development
JARs. Quote80, like the earlier control probes, had the additional Up input.

| Run | Closing m/s | Losses A / B | Deepest A / B | Work GJ | Export GJ | Server edits by reversal | Native return |
| --- | ---: | --- | --- | ---: | ---: | --- | --- |
| straight85 | 10.86 | 4 / 5 | 5 / 2 | 0.10204 | 0.00032 | 9 / 9 | Yes |
| straight87 | 10.86 | 4 / 5 | 5 / 2 | 0.10284 | 0.00032 | 9 / 9 | Yes |
| straight82 | 30.47 | 54 / 101 | 9 / 12 | 0.62411 | 0.03226 | 155 / 155 | No |
| straight83 | 49.74 | 177 / 277 | 15 / 17 | 1.56569 | 0.24793 | 393 / 449 | No |
| straight84 | 99.75 | 541 / 1,120 | 32 / 36 | 5.31176 | 4.07267 | 1,298 / 1,660 | No |

Deepest means an affected coordinate measured from the struck end. It
does not imply a continuous cleared channel. Work includes later loading
under helm thrust. Export is the kinetic energy carried out of the hull
by failed material. Neither quantity alone measures initial kinetic energy.
Straight83 had five later failures and incomplete client sampling.
Straight84 had one later failure. Its sampled client had 1,539 of the
initial 1,660 removals at its own reversal. The pilot died in vacuum
after impact. The final census recorded 211 conduits, four reactor cores,
eight main engines and 17 lift engines missing. Surviving functionality
still requires a separate test. Across 20 affected ticks the median
server hook took 80.27 ms and p95 was 111.81 ms on this shared machine.
This fails the budget.

For logs with REVIEWED rows, host_balance.py requires exactly one
preflight cut range per step, before the mapped reaction. Its starting
ordinal must match the previously published prefix, its end must match
the current failures and the independently summed material work must
agree with the ship-pair work. All 5,290 intervals in the table matched.
The straight81 flight with the refused final step is excluded and fails
the complete audit. Host velocity and energy errors remain separate
measurements. For example straight84 had a net survivor energy residual
of about -4.33 kJ over the measured transitions.

Use the original client log for `owned_receipts.py`. A filtered STEP log
can omit the MPART census of partial work. For deferred ECPU observations
the audit checks each completion against its original tick and drain,
requires the entire ordered batch prefix before RETURN and requires
the final physics acknowledgement as well. A late print does not
authorize a late mutation. Legacy inline traces still need all edits
before RETURN.

In straight85 the nine failed cells accounted for 14.4 MJ. The 82
surviving cells with partial work accounted for 87.637309 MJ. In
straight87 the same number of failures again accounted for 14.4 MJ,
with another 88.442272 MJ spread over 93 survivors. In each case the
two sums agree with the host work within a hundredth of a joule. This
is an in-memory material census at release, not evidence of persistence.

### Ground response and terrain delivery (#995, PR #996)

The integrated-client mountain rig isolates an Endeavour 5 and one native
terrain body. It preloads the test area on seed 659 and automates the
Survival helm controls after command setup. It bypasses the normal damage
observer for this pair. Its results do not certify production activation,
multiplayer, natural chunk streaming, shields or an unmodified JAR.

| Flight | First loaded z speed (m/s) | Ship removals in save | Terrain removals in save | Result |
| --- | ---: | ---: | ---: | --- |
| ridge97 | 133.69 | 184 | 9,689 | Refused changed terrain at receipt 9873 |
| ridge98 | 132.41 | 218 | 15,391 | No safe handoff, two crew samples obstructed |
| ridge99 | 124.97 | 156 | 9,716 | Partly crushed soil changed at step 60266, rejected at receipt 9872 |

Ridge98 spent 66.854 GJ over the full run under thrust. Material work,
inelastic loss and ejected ground kinetic energy were 4.517, 32.096 and
30.241 GJ respectively. Removed ship mass separately carried 3.035 GJ.
The first backward sample had 7,827 of 9,049 issued edits applied. A full
save census therefore cannot stand in for delivery at impact.

Run `python3 ridge_balance.py client.log` on the unfiltered trace from
the instrumented rig with SURVIVOR records. It checks per-step mass and
scalar inertia continuity, contact work, terrain momentum, kinetic export,
force and torque sent to the host and the count of submitted reactions.
Only an observed successful release may have INPUT without a solve. Verification of
the next measured host velocity, ownership, pilot clearance, world save,
client delivery and release remains separate. Ridge99 failed strict
inertia continuity at 56204. The solver now preserves scalar inertia
exactly instead of transforming the same isotropic tensor each callback.

The server publishes measured dirt and grass transitions for the physics
thread to apply between solves. Only eligible full soil cubes can change
quote in place. The residual is the new price minus the already spent
work. Keep the biased shape, never resurrect issued terrain and refuse
a transition that would itself cross the failure threshold. Server
permission, identity and readback still apply to every edit. The journal
publishes immutable receipt pages after the host reaction. Prioritizing
the pilot changes delivery order only within the acquired publication.

Ridge100 had two distinct claims. After the first load at 135.59 m/s,
control returned at 50828 with 0.997 m of clearance and 5,103 applied
edits. It was reacquired at 52016 with 0.261 m of clearance. The second
load began at −19.38 m/s. Across 1,543 intervals the command reconstruction
matched 64.642 GJ of work and 2.451 GJ of hull kinetic export. The save
confirmed 152 ship and 10,241 terrain removals, with no pending obstacle
in 762 pilot observations. The latest episode remained owned at shutdown,
the longest solve took 121 ms, and the native velocity prediction still
missed by up to 0.00728 m/s. Full acceptance failed. The command audit
permits gaps only between a recorded release and a fresh claim on the
same body pair. It preserves survivor continuity across those gaps.

### Vertical handoff with another visible ship

For the automated two-helm experiment, record one `LAND WITNESS step
engineId terrain peerCount` row for every observed body after mapping
the confirmed filters and before the next input. The native engine ID
must come from the same generation as the witness. An unrelated ship
may still be visible. Only the falling hull named by the ground claim
can hold the terrain filter during this isolated test. No peer filter
may remain. Earlier single-body count diagnostics cannot certify this.

The full vertical flight audit requires a server-side `VCGROUND IDS`
dimension map and a physics-side `VCGROUND HIT` observation before the
ground claim. The observation records step, dimension, ray hit ID,
registered ID, successful binding check, static flag, body lookup match
and ray distance. Compare the step and ID with the actual claim. Reject
an observer sharing that ID, even when its own filter is clear. Old
witness-only traces can still be examined with `check_terrain_owner`.
They lack the evidence needed for live acceptance. The isolated probe
uses the pinned server's internal map as a reference on the game thread.
No internal type crosses into the adapter. A production supplier for
this binding still requires qualification.

Run `python3 host_balance.py client.log --submitted --gravity-y -10`
for the pair phase with EXTERNAL and AIR traces. This checks that both
native masses, commands and recorded forecasts match the solver input.
The successor measurement can still show unmodelled force. Inspect
those residuals separately from contact work and from the saved census.

### Scheduled force audit on the isolated Classic host

Run `python3 -m unittest test_scheduled_loads` here. The two samples
from keel125 contain every nonzero Java wrapper force and torque in
one dispatch, followed by the next measured state. Body indices 1 and
2 are specific to this recording. They are different from VS ship IDs
6 and 7. Supply indices independently in survey order. The checks
cover a wrong order, missing rotational torque, repeated force,
missing ship, mixed dispatches, nonfinite input and a missing fence.

VCLOAD ADD is recorded on return from a Java wrapper call. Fields are
dispatch number, overworld callback, native body index, load type, vector
and optional local lever. F and T are world loads. RF and RT rotate with
the body. P is a world force applied at a moving local lever. VCLOAD END
is the batch before simulation, with dispatch, callback, world count
and dt. Use only the instrumented one-world batches, including the
intervening empty dispatches, and one complete sequence of samples at
a time. Include the last successor. The first interval after each
claim was outside the recording window. This check uses gravity
-10 m/s² and the measured scalar moment at the start of each interval.

The combined flight lost 1,158 cells in ship contact and 393 more on
landing. Of the 4,872 initial cells, 3,321 remained in the save.
Pair steps 26228 onward gave 268 body comparisons and ground steps
30332 onward gave 1,982. Peak linear and angular residuals were
3.50e-10 m/s and 2.11e-12 rad/s. These loads include the collision
itself. They can verify integration after submission, never authorize
the same collision a second time. The earlier forecast still missed
loads, five native witness checks crossed motion generation changes,
and the wreck never entered sustained static support. Acceptance failed.

### Pair shutdown during a pending hull edit

Orbit 169 closed the integrated server with 153 failures and 152 confirmed
removals. The stock survey and save both contained the power conduit at
(-28669950, 129, 12290035). Its load indicator changed, but it was still
present. The last failure belonged to dimension step 5442, global callback
32651. Comparing those two identifiers directly misattributes the edit.

For the isolated two-ship handler, record each VCPAIR LOCAL before its
result, VCERODE PRECHECK and SENT for each submitted reaction, and VCPAIR
STOP with confirmed count before the shutdown pass, issued count, final
confirmed count and the boolean returned by stopAndDrain. Keep recording
the original STOCK, LOSS and EDIT rows. After a complete world save,
extract the remaining shipyard coordinates independently and run this
from verification/helm-impacts with the two paths as arguments.

```sh
python3 - client.log.gz census <<'PY'
import gzip, sys
from owned_receipts import audit_pair_stop
with open(sys.argv[2]) as f:
    saved = {tuple(map(int, line.split('=')[0].split(','))) for line in f}
with gzip.open(sys.argv[1], 'rt') as f:
    print(audit_pair_stop(f, saved))
PY
```

The result gives contact work in joules, energy exported with failed
material in joules, edits confirmed during shutdown, and saved losses by
side. A pass covers only the terminal server delivery of this held pair.
It cannot certify a clean release, replication before reversal, persistence
of partial deformation or recovery after a process crash. A false return
from stopAndDrain requires another poll or durable recovery. Never clear an
undelivered contact on the strength of a shutdown notification.

### Motion and work in the isolated space tests

These runs use full-sized ships and a seated Survival helm in a prepared
corridor. The test adapter owns one pair. Normal play, a dedicated server,
defenses and a transition back to native collision handling still need
separate verification.

| Flight | First loaded radial speed | Saved losses by hull | Work on failures | Work on survivors | Export | Client at first opening | Ticks over 50 ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 182 | 50.009 m/s | 166 + 388 | 1,330.76 MJ | 254.06 MJ | 342.54 MJ | 281/554 | 2/15 |
| 184 | 100.146 m/s | 556 + 1,217 | 4,743.74 MJ | 477.11 MJ | 4,640.41 MJ | 1,773/1,773 | 9/18 |
| 185 | 50.009 m/s | 165 + 392 | 1,342.76 MJ | 242.64 MJ | 343.97 MJ | 557/557 | 5/32 |

The archive audit checks that the sum of paid cell costs and lost
resistance in surviving cells equals the solver work. Export is the energy
carried by shed mass. The client census measures occupied positions.
Rendering and post-impact control require separate observations.

For these three captures, use the native body slots 1 and 2 in survey
order. Check the load map for a different session. The motion check
integrates all measured wrapper forces and torques over 20 substeps per
interval and tracks a fixed material point through changes of origin.
Only samples with a successor are testable. The last callback and any
failure beyond it remain unverified.

```sh
python3 - client.log.gz census trial-pair.vcp <<'PY'
import gzip, sys
from pathlib import Path
from scheduled_loads import coupled
from owned_receipts import audit_pair_archive
with gzip.open(sys.argv[1], 'rt') as source:
    trace = source.readlines()
rows = coupled(trace, (1, 2))
for row in rows:
    if max(row.linear, row.position) > 1e-6 or max(row.angular, row.rotation) > 1e-8:
        raise ValueError(row)
with open(sys.argv[2]) as f:
    saved = {tuple(map(int, line.split('=')[0].split(','))) for line in f}
print(audit_pair_archive(Path(sys.argv[3]).read_bytes(), trace, saved))
PY
```

Run 186 failed at 304.625 m/s. The server had applied 89 of 2,254
failures at first radial opening. At callback 50159 the second ship
repeated its previous pose despite a speed of about 293 m/s. The
server had applied 223 of 2,658 failures. The client lost tracking.
The final save showed 1,483 + 1,175 losses. The first 63 measured
intervals agreed with the wrapper loads. That cannot validate the
missing sweep. Keep the failed interval in the log. The archive check
must reject the flight.

### Server timing during the fall

Run `python3 contact_cost.py client.log --terrain` on a full capture.
Start the server wall and CPU clocks before sampling the terrain or applying
any ground edits. Pair delivery counters stop changing on release. Use each
LAND EDIT completion time and server tick number to match the correct
VCERODE TICK interval, including when the output is buffered. The server
distribution is over distinct ticks with ground mutations. The physics
distribution is over positive-work LAND STEP callbacks at 60 Hz. Static
support and free motion are outside that second distribution. These
figures do not cover between-tick work or qualify total server performance.

In flights 202 and 203 the first terrain edit was already complete before
the server timer started. The verifier rejects those captures for ground
tick timing. Their block counts and separate physics timing remain useful.

### First isolated vertical acceptance through settlement

On the branch at 20c2b0ccf, flight 204 completed the automated seated
Survival sequence in an integrated Minecraft world. The regular Endeavour
ascended and stopped, then the Endeavour 5 ascended from below and braked
through the helm. Both had 2,436 blocks. Experimental pair ownership
released before the upper wreck struck the protected grass and ice floor.
Legacy collision damage and defenses were disabled.

| Phase | Vertical speed at first work | Work | Upper losses | Lower losses |
|---|---:|---:|---:|---:|
| Underside | 44.34 m/s closing | 1,103.41 MJ | 267 | 15 |
| Fall | 38.93 m/s downward | 1,803.42 MJ | 558 | 0 |

The first strike removed 12 upper lift engines and 58 power conduits.
The fall removed the helm, tactical console and eight thrusters. All
4,032 surviving positions and block IDs matched the world save. The
force queue comparison covered 10,146 observations. Across 221 pair and
2,447 landing intervals the velocity and angular velocity errors stayed
below 5 × 10⁻¹⁰ in SI units with the host's measured load schedule.
The last 2,262 completed intervals held continuously for 37.7 s.
The peak ship callback took 141.86 ms. The ground tick clock started
late, so no ground tick budget conclusion follows.

The included vertical_flight.py reproduced the result from the extracted
log and census in Voidcraft-orbit204-evidence.zip. The archive SHA-256 is
`6cbaa770bf1673f47175a680aef5f2a9aaef8f10b2f1e82e1647a4b9343bd0c8`.
This demonstrates one isolated trajectory. The test-only registry,
experimental editor, camera switch to spectator after the strike, and
protected floor all matter. The equipment census cannot establish
post-impact control, power delivery or propulsion. Keep #1006 and #1007
open for production integration, repeatability and normal gameplay.

Flight 205 repeated the isolated pass with the server timer ahead of
terrain sampling. At 44.29 m/s the collision consumed 1,149.97 MJ,
removing 276 upper and 19 lower cells. At 38.83 m/s the fall consumed
1,760.13 MJ and removed another 528 cells. The save matched all 4,049
survivors. The audit closed 231 pair and 2,420 landing intervals and
matched 10,076 queue observations. Of the 13 ticks with ground edits,
two exceeded 50 ms. Ground delivery ticks had median 20.53 ms and
maximum 60.25 ms. Peak loaded ship and terrain callbacks were 147.11
and 73.80 ms. This fails the performance goal. The same standalone
verification was repeated against Voidcraft-orbit205-evidence.zip,
SHA-256 `35656a1172b179ede8f485f9a799d4ffaa270b3fcc0839daac0d1de84cb57ef3`.

### Variant collisions and first reversal (#1005, #1020)

Use a disposable integrated world for these probes. These captures use a development
adapter with exclusive pair filters, a seated Survival helm driven by the tour,
shields down and ordinary collision damage disabled. The baseline uses ordinary
damage with the experimental claim disabled. Both use Krunch Classic and normal
helm forward and all-stop inputs. The side camera affects the client only.

Run `python3 -m unittest test_full_hull_flights test_pair_release test_hull_advance`
from this directory. The three gzip fixtures preserve the original numerical rows
for pair callbacks, loads, ownership, material failures, world acknowledgements
and coordinates extracted from the final shipyard regions. They contain no
rendered frames. For another capture, run `python3 hull_advance.py client.log`
on the complete single-pair log (wrapper body IDs 1 and 2). Separately call
`owned_receipts.audit_pair_release(lines, saved_coordinates)`. The latter requires
the final native-overlap count to be zero, confirmation through the last receipt
before release, and agreement with the saved world. It does not certify the
observed trajectory.

The travel check follows a fixed point on each model, undoing the shift of
the surviving mass centre through each measured orientation. It projects
relative travel on the line of centres at first work in this axial test.
The peak and the first outward sample can differ. Neither is a cavity depth.
Count only callbacks reporting failures while still closing. Replay Classic
loads against both bodies at each following observed pose. The numerical
replay tolerances are 1e-6 m, m/s, radians and radians/s. Treat an unrecorded
reaction, stalled pose or incomplete trace as a failed flight.

* **vs3d** recorded 100.36 m/s, 39.26 m of advance and 5.638 GJ of work
  before reversal. There were 31 closing intervals with new failures.
  Only 691 of 1,925 were acknowledged at the first outward physics sample.
  The client reported 876 missing cells at its first outward tick. The
  maximum linear error over 438 body comparisons was 6.79e-10 m/s or less.
  The host then repeated a moving pose at 26219. The save matched losses of
  1,830 on Endeavour 3 and 95 on Endeavour 5. This fails live delivery.
* **strake1** reached 63.20 m peak advance and 62.47 m at the first outward
  sample. All 3,848 initial receipts were acknowledged then. The server
  returned the pair and saved 3,858 losses on Strake and 199 on Endeavour 5.
  The host replay failed at 18617 by 52.33 m/s. The setup cleared the
  platform through Z 134, leaving 1,568 packed-ice cells through Z 166.
  Reproduce with the entire pad cleared. Do not attribute the reversal to
  structural resistance. The Endeavour client mask cannot certify Strake.

* **strake2** cleared all 5,341 packed-ice platform cells. At 106.36 m/s the
  bodies closed 61.20 m, with failures in 58 closing intervals. The server
  had confirmed all 3,695 initial failures by the first outward sample.
  The full save lost 3,525 cells from Strake and 172 from Endeavour 5.
  The archive reconciled 19.607 GJ of removals and 0.676 GJ partially
  spent across 778 surviving cells. Failed material carried another
  3.159 GJ. The 1,778 body comparisons gave a peak linear residual of
  1.37e-9 m/s. The last sample still had 302 overlapping native cell
  pairs and the peak measured callback reached 186 ms. The regression
  verifies a held pair and requires the release audit to reject it.

The earlier **vs3a** editor rejected a powered-down transporter at index 1449.
**vs4d** then rejected a supercapital conduit changing load from 1 to 0 at
index 72. **vs5d** stopped at index 291 when a strategic reactor changed
its displayed heat from 1 to 0. ReactorCoreBlock only uses this property
to display a committed band. The comparison tests cover these indicator-only transitions and
reject a different type, orientation, charge, motion, mass, material quote
or shape. For each proposed edit in the isolated editor, bind a handle and
voxel at survey time, check the current block type, then call
`VsCollisionGeometry.unchangedHullMaterial` even for an unchanged block state.
This only compares the live physical sample. A production editor still needs
authorization and a record of continuity through block replacement, unload
and restart. Never use the comparison as permission to mutate a world.

### Rejecting interpenetration in the two Endeavour surveys (#1020)

Run `python3 render_contact.py /path/to/client.log` on the instrumented pair.
The probe samples the two render transforms and the two replicated block sets
in one client tick. The check uses 15 separating axes on pairs of originally
full collision boxes that the client still reports present. Face contact is
allowed. Any positive intersection over 1e-7 m fails the flight. This samples
occupied space, not the actual triangles submitted to the GPU. It cannot
certify between-tick motion, smaller shapes, a collision that never happened
or a different hull layout. Also run the motion and edit checks.

The compressed captures contain just VCSHAPE, HELMPOSE and HELMHULL.
Both are **failed** flights. Unit tests verify that the detector rejects them.

| E5 into | speed m/s | first bad tick | peak pairs | peak with only final survivors | final pairs |
| --- | ---: | ---: | ---: | ---: | ---: |
| E3 (vs3f) | 98.81 | 158 | 1251 | 500 | 352 |
| E5 (vs5f) | 101.32 | 114 | 1292 | 416 | 283 |

The fourth numeric column intersects each sample with the final occupied
masks before testing. It gives delivery every possible advantage, even
removing material before it failed. The residual intersections disprove
a delivery-only explanation. This is a diagnostic, never an acceptance
mode. The solver can shorten and shift a surviving box while the world
still represents it as a full block. A loss count alone cannot establish
that the space which the other hull occupies has really opened.

### Recorded draw submissions (#1020)

For the disposable vanilla renderer trial, run `python3 pair_draw.py FLIGHT`
with the same dependencies as `accepted_shapes.py`. The flight directory
contains client.log and logs/contact-frames.bin. The render thread writes
VCDRAW after finishing the pair, with the RenderPass kind (MAIN or SECONDARY),
each hull's local step, then the number
of submitted cells and unsigned CRC32 for each side. Visit survivors in
lexicographic (x, y, z) order. Include those three int32 coordinates and
the six float64 dimensions and shifts in big-endian order per cell.
The check requires matching steps and the exact survivor set on each
sampled draw, at least two different survivor counts during failure and coverage
through the last failure. It checks the input to the renderer. It cannot
see the output pixels, check the camera or exclude a second mesh. Review
the video as well, and check the actual poses independently.

The first test sent stock once over Fabric and relayed every accepted
geometry to the integrated client. For vs3j at 101.32 m/s, all 84 distinct
drawn steps matched the solver's surviving cells and dimensions. Only step
3152 was submitted between the first and last failures. The next drawn
step already had 1,951 missing cells. This flight **fails** for skipped
progression. The server confirmed all 1,951 edits, but only 643 at reversal.
The pair remained held, and the peak server tick was 203 ms.

In **vs3k**, an automated Minecraft helm flight at 100.65 m/s, the trial
culled internal faces between full opaque cells. The renderer submitted
82 distinct matching steps. The compressed fixture covers the start
through step 3107 inclusive. Its 4,872 surveyed positions and boxes match
vs3f exactly. Run `python3 -m unittest test_pair_draw` to replay it.

| Draw step | Endeavour 3 | Endeavour 5 |
| --- | ---: | ---: |
| 3048 | 2436 | 2436 |
| 3057 | 2377 | 2428 |
| 3070 | 1533 | 2354 |
| 3086 | 682 | 2335 |
| 3107 | 676 | 2335 |

The bodies closed another 38.05 m from first work to reversal. Failures
occurred in 33 closing intervals. Only 178 of 1,858 were applied to the
world by reversal. The save eventually confirmed all 1,861 removals,
including four target reactor cores and its helm. The archive accounted
for 5.335 GJ in removals and 0.209 GJ on 470 survivors. At 1,217 observed
next host poses the deepest intersection between solver shapes was below
1e-7 m. Using full native cells instead produces up to 0.908 m of overlap.
The pair was still held at exit. The peak server tick was 168 ms.

This **fails gameplay acceptance**. From the overhead helm camera the
ships still appeared to merge in a few jumps. The disposable renderer
did not resolve Minecraft edit latency, native handoff or frame pacing.
The adapter's ContactFrames transfers the latest paid changes and both
poses as one interval. It bounds pending entries by survey size and
rejects broken continuity. It neither installs the renderer nor changes
the rate at which the server may safely commit world edits.

The command also compares MAIN submission order in the integrated
client.log with the first outward host sample from hull_advance. It
requires an intact draw followed by at least two reductions in total
survivors before that sample. A correct old frame arriving after the
turn cannot earn credit. This checks log order within one process,
not screen presentation time or a remote client's latency. Historical
logs through vs5o did not distinguish nested viewscreen draws from the
player's view. Their geometry checks remain valid, but the pre-turn counts
below and above are upper bounds. In vs3k only 3057 and 3070 preceded
the turn. The new timing check rejects those unlabelled traces.

**vs5l** tested the adapter buffer in the disposable transport with two
Endeavour 5s at 101.32 m/s. This rear impact closed 19.02 m during
compression, with failures on 16 closing steps. At reversal the server
had committed 233 of 568 failures. At shutdown all 570 removals matched
the save. The target lost 243 blocks including four reactor cores and four
main engines. The attacking ship lost 327 including its helm. Removed
material cost 13.924 GJ and 275 surviving cells accounted for 3.537 GJ.
The worst tick of the flight took 368 ms before contact. During delivery
the peak was 200.66 ms over 35 ticks, 15 above 50 ms (contact_cost.py).
The peak pair callback took 139 ms.

All 121 sampled draw steps matched the geometry checksums. **Only 3045
showed losses before reversal**. The next changed count at 3057 appeared
after host sample 18347. The video jumps from separated to apparently
joined hulls. The paid boxes at 1,121 next host poses intersected by at
most 2.12e-9 m. Replacing them with whole cells in that comparison
produced up to 0.927 m of overlap. The pair still had 79 overlapping
native cell pairs at exit. This fails progression, performance and handoff.

For steps 3034 through 4151, the 374 update payloads totalled 502,826
bytes before compression. Sending each step separately would have cost
1,294,062 bytes for the same interval. Count 181 bytes per batch and
68 per distinct changed cell, compared with 173 bytes per individual
step and 68 per change. This excludes the initial survey, packet framing,
and the four final solver steps after the last batch. The 61% reduction
in update bytes did not solve the timing failure.

### Warm contact after first reversal (#995, #1020)

Two more isolated rear impacts used the integrated helm camera and
automated throttle in Minecraft. Both started with 2,436 blocks per
Endeavour 5. These are development experiments with an instrumented
vanilla renderer. No stock client or multiplayer result is implied.

* **vs5m** at 100.65 m/s recorded 517 failures and 93 acknowledgements at
  reversal. Only one reduced survivor count was submitted by then.
  Flight Recorder sampled TrialDraw.render on 41 of 158 render-thread
  execution or native samples between the claim and last removal batch
  (whole log seconds). This identifies a place to reduce repeated work.
  It does not isolate the duration of a draw. The server and physics
  threads also waited on other work, including trace output.
* **vs5n** cached mesh sections in a disposable renderer and checked every
  surviving box and its neighbour face mask against the compiled values.
  The meshes appeared too dark in the video. At 101.32 m/s the ships
  closed 19.17 m. Only 51 of 584 failures were acknowledged by reversal.
  After failure 585 the solver rejected callback 18641. The harness
  terminated the flight, so the matching saved loss count cannot establish
  safe release, complete work accounting or a successful visual result.

Reproduce the refusal with `bash contact-replay/run.sh`. The compressed
vs5n input contains both surveys, recorded resistance and collision boxes,
and all 87 callbacks from 18125 through 18641. FastPass compares work and
receipt ranges for the first 86 callbacks. At 18641 the first full
correction after restarting the search increased the combined impulse
and moment error above the initial prediction. In this case the solver
now shortens that trial before updating the secant history. The replay
accepts the load on pass 28 of 32 with no additional failed cell, no
survivor intersection and 47,781.68 J of work. Six independent variations
of the last velocity by ±0.0001 m/s along each axis also converged
in 28 or 29 passes with the original receipt count. This does not reconstruct
any subsequent live movement.

OverlapScan also checks that neither swept nor final intersection scans
request an empty row. The previous replay issued 331,452 and 270,356
such requests respectively. The new traversal skips these ranges while
preserving the swept order and 38,703 recorded intersection hits.

### Main camera and bridge viewscreen (#1020)

**vs5o** repeated the rear impact with two Endeavour 5s at 101.32 m/s.
The ships closed 19.40 m across 19 steps with failures before reversal.
By the turn, the solver had failed 613 cells and the server had applied
265. The save confirmed 256 target and 357 attacker losses. Of 18.457 GJ
of material work, 15.605 GJ paid for removals and 2.852 GJ deformed 284
survivors. Do not count exported moving mass as material work. Seven of
17 delivery ticks exceeded 50 ms, with a maximum of 135.86 ms.

The maximum computed overlap of the deformed shapes at 1,196 subsequent
host poses was 1.24e-9 m. At the last such pose, the full cubes still
overlapped by up to 0.775 m. The flight ended with 178 overlapping native
pairs. The video shows the ships apparently joined through the end. This
fails handoff and gameplay acceptance. The measured separation of the
render origins alone cannot determine what players saw. Consecutive
camera offsets can come from different render targets. Use RenderPass.kind()
at submission, verify the geometry of both passes and count only the main
framebuffer for the intact and successive pre-turn stages.

### Testing the space between recorded poses (#1020)

Run `python3 accepted_shapes.py client.log logs/contact-frames.bin --host --interpolate`.
Run again without `--interpolate` to isolate measured endpoint intersections.
The optional path check follows fixed points on the two models, accounting
for changes in local mass origin. It interpolates translation and shortest
rotation from one recorded pose to the next. It checks at least the midpoint
and subdivides further to bound relative point travel per sample by 0.25 m.
A discontinuity requiring more than 4,096 subdivisions rejects the check.
Use the ending survivors for the entire interval. This gives the claimant
credit for all paid openings. The whole-cube comparison still uses endpoints.

This catches a fast cube crossing another intact cube and a rotating tip
passing through an intact layer even when both endpoints are clear. It can
miss brief contacts, does not include an interval before the first pose
and cannot establish the actual native path or time of failure. A nonzero
result over 1e-7 m fails this diagnostic and needs separate investigation.
It does not establish clipping by the measured amount in Minecraft.

On **vs5p** the main view submitted 6 then 335 cumulative losses before
reversal, followed by 534 then 536. The two ships closed 18.00 m at
101.31 m/s initial closing speed. All 536 removals had already reached the
world at reversal. The save confirmed 214 and 322 losses. Six of 15 delivery
ticks exceeded 50 ms and the maximum was 155.23 ms. The video still shows
the hulls joined. The maximum overlap at 1,186 measured subsequent host
poses was below 1e-10 m. At the last sample whole cells overlapped by up
to 0.839 m and the pair remained held. The interpolated check flags
0.027 mm at step 3074 and, on vs5o, 0.307 mm at step 3059. Neither flight
establishes safe release or continuous clearance between callbacks.

### Where visible stages disappear (#1020)

Run `python3 pair_draw.py <flight-directory>` on a labelled integrated
recording. Count distinct positive cumulative losses at three points in
the same flight. The solve can fail several cells in one step. A server
batch can combine multiple steps. A main draw can then skip batches.
Repeated draws, secondary views and pose-only updates add no new stages.
These are submissions, not a count of presented frames.

With camera tracing enabled, check both submitted world origins against
the solver and verify that moving into camera space preserves the distance
between them. Measure relative motion between main submissions using two
fixed model points at the initial mass origins. Using the moving mass
origins instead would count changes of mass distribution as motion.
This check cannot validate the final orientations or the pixels.

**vs5q** used a low side view of the unshielded Endeavour 5 pair. The
101.32 m/s contact closed 19.13 m before reversal. By then the solver had
failed 579 cells over 18 steps, the server had applied 57 removals and
the main view had submitted stages with 6 and 323 cumulative losses.
Over the entire flight the 19 distinct stages became six server updates
with new losses and four main-view stages. Between submissions 2973 and
2979 the ships moved 9.06 m relative to each other and lost 317 cells.
On **vs5p** the analogous counts were 18, 11 and four, with 9.79 m and
329 losses between 3035 and 3042. The skipped states occur on both sides
of the network boundary in this software-rendered integrated client.

The vs5q save confirmed 237 target and 343 attacker losses, including
four target reactor cores, four main engines and the attacker's helm.
Of 18.231 GJ of material work, 14.406 GJ paid for removals and 3.825 GJ
deformed 247 survivors. At the last measured host pose, whole cubes
overlapped by up to 0.810 m. The deformed geometry check peaked at
4.66e-9 m at measured host poses and 0.00842 mm with estimated samples.
The pair remained held. Neither faster edits nor presenting more frames
alone would establish safe release.

**vs3r** used a closer oblique view. The unshielded Endeavour 5 struck
the rear of the Endeavour 3 at 101.31 m/s. The two closed 40.50 m after
work began. Of 2,085 failures before reversal, 995 had reached the world
by then. The save confirmed 1,987 losses on the 2,436-cell target including
the helm, four reactor cores and eight main engines. The attacker lost 98.
There were 32 distinct stages at the solver, 14 at send and four at the
main view. The first damaged submission already showed 358 losses after
20.20 m of relative movement from the last intact submission. The next
two added 563 then 1,000 losses. Only the first two damaged submissions
preceded reversal. The video still looks like one hull swallowing the
other. At the last measured host pose the full cubes overlapped by up to
0.647 m and the solver had not handed control back. This fails acceptance.

**vs3s** repeated the oblique E5 into E3 approach after checking panel
visibility from the chase camera. A feed explicitly requested by the GUI
still requires an eligible player. There was one secondary submission
against 64 in vs3r. The main view submitted five loss stages before
reversal and six overall, from 13 batches with new losses and 31 solver
stages. Timing varies by run. This does not establish an FPS gain. The
largest jump between damaged submissions was 951 losses over 14.33 m.
The clip still obscures the smaller hull during impact.

At 101.31 m/s the pair closed 39.98 m. By reversal 873 of the 2,031
failures had been applied. The final save lost 1,933 cells from the
target and 98 from the attacker. The 5.999 GJ material ledger split
between 5.827 GJ for removals and 0.172 GJ for 479 partial cuts. At
shutdown 58 pairs of full cubes still intersected. The held pair, late
edits and large draw gap continue to fail acceptance.

**vs3t and vs5u** test indexed geometry updates in the experimental
integrated client. Each side shares the same ordered, immutable survey.
The high 25 bits of each four-byte header select one surveyed cell. A
zero value in bits 0 through 6 removes it. Otherwise bit 6 marks
a surviving cell and bits 0 through 5 select the non-default dimensions
and offsets in order. Each selected field uses the original double,
including a negative zero. This changes presentation traffic only.
The audit reconstructs the last update per cell per batch, checks the
observed size against one consistent encoding, and compares raw payloads
for the same changes. It excludes initial survey, framing and compression.

| Automated helm run | Closing m/s | Relative travel m | Target / attacker losses | Applied / failed at reversal | Loss stages solved / sent / drawn | Original / indexed peak bytes |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| vs3t, E5 into E3 | 101.31 | 40.13 | 1941 / 97 | 1019 / 2038 | 32 / 18 / 4 | 47169 / 6561 |
| vs5u, E5 into E5 | 101.32 | 19.09 | 236 / 341 | 158 / 574 | 19 / 8 / 5 | 27177 / 6393 |

Both fail the intact main-view submission check. The E3 trial started
its paired submissions 68 losses into the crash and skipped another 975
over 20.56 m. The E5 trial skipped 335 over 7.95 m. The final saves
match the removals, including three more after reversal in vs5u. In
vs3t material work was 5.850 GJ removed plus 0.224 GJ partial. In vs5u
it was 14.356 GJ removed plus 3.754 GJ partial. Full native cubes still
intersected at shutdown (90 and 95 pairs). Neither run demonstrates
handoff, acceptable visual continuity or server performance. The two
recordings use an automated seat and chase camera in a disposable build.

### Powered ram and loss of reverse thrust

Run `python3 helm_recovery.py client.log --engine census` against the
integrated log and saved block census. The audit is specific to the +Z
Endeavour geometry in these experiments. It matches the accepted helm
intents to the original session and checks the identities of the two
south-exhausting bow thrusters against committed edits and saved stock.
A key event alone cannot establish thrust. Inspect fresh model-space
force samples independently of small world-axis projections.

| E5 into E3 | Closing m/s | Relative travel m | Target / attacker losses | Applied at reversal | Material GJ | Reverse samples / fresh |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| vs3x | 27.82 | 9.56 | 116 / 24 | 140 | 0.405 | 0 / 193 |
| vs3y | 29.99 | 16.49 | 373 / 64 | 437 | 1.334 | 0 / 196 |
| vs3z | 101.32 | 40.64 | 2050 / 104 | 570 | 6.264 | 0 / 200 |
| vs3aa | 101.31 | 40.84 | 2052 / 101 | 323 | 6.316 | 0 / 181 |

These are automated seated Minecraft flights on successive experimental
builds. In vs3x hover braking started before contact. The other trials
held forward into the crash, so ongoing propulsion matters to the energy
balance. vs3y and vs3z used intermediate reload laws. vs3aa restricted
redistribution to fresh entry before adding the final no-bearing guard.
Both reverse thrusters were gone before the server acknowledged reverse
in every run. Neither survived in the saves. This demonstrates loss of
one capability, without establishing that all surviving systems work.

In vs3aa the initial normal energy was 9.592 GJ. Material work comprised
6.185 GJ for removals and 0.131 GJ for residual deformation. Exported
energy was 3.038 GJ. These figures alone do not close the powered flight
ledger. The main view showed only five of 32 loss stages through ten
network batches. It missed the intact paired frame and skipped 796 losses
over 16.01 m between submissions. The server tick peaked at 217.54 ms.
There were still 261 native cube overlaps at shutdown. The surviving
eroded shapes passed the sampled overlap check, but the apparent
pass-through, edit backlog and native handoff still fail acceptance.

### Powered compression ledger

Use `python3 powered_pair.py client.log 1 2` for the two native body indices
in survey order. The window starts at first work and ends immediately
before the first measured outward step. All quantities below are GJ of
world-frame kinetic energy, including rotation. Initial normal energy is
a separate relative-motion quantity. In vs5ac it was 18.646 GJ.

| Flight | Native initial | External | Response | Mass rebuild | Native final | Active final |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| vs3aa | 37.291 | +7.829 | +1.832 | −1.203 | 45.748 | 35.582 |
| vs5ac | 37.295 | +3.948 | −20.030 | −2.210 | 19.003 | 17.690 |

Use the measured wrapper dispatch fence to separate pre-existing forces
and torques from the mapped response. Integrate each against the midpoint
velocity of each of Classic's twenty substeps. Account separately for
spin normalization and changes of native mass and inertia at measured
end velocity. Native residual magnitudes were below 0.20 J in both runs.
The positive response in vs3aa pertains to bodies still carrying failed
material. It warrants checking the rest of the flight through rebuild
and handoff before drawing conclusions about conservation.

| Flight | Drive forecast | Material work | Exported with failures | Transport to next measurement |
| --- | ---: | ---: | ---: | ---: |
| vs3aa | +4.018 | −6.314 | −3.033 | +3.621 |
| vs5ac | +1.998 | −18.755 | −4.588 | +1.740 |

For surviving material start from the same initial energy. Reconstruct
the mean drive forecast, apply the recorded impulse and invert the native
torque mapping. Compare the kinetic loss and energy carried out at cut
velocity to the recorded work and export independently per step.
Transport is the measured change from this post-cut state to the next
active sample. It includes the rest of the external drive and integration
effects. It cannot independently establish the source of every joule.
The native and active tables are two views of the same motion.

vs5ac was the equal-grade repeat with the bearing guard, using automated
client helm input. Closing speed was 101.32 m/s. The hulls advanced
20.56 m relative to one another. The saved world matched 233 target and
410 attacker losses. The target lost four reactor cores and the attacker
lost its helm. Hover and reverse received empty acknowledgements. This
fails the recovery check. Only 335 of 643 failures were applied at
reversal. The main pass drew four of 19 loss stages, including two before
reversal. The peak server tick was 144.78 ms and 341 native cube pairs
still overlapped at shutdown. The preceding vs5ab client exited with
status 137, so its partial recording lacks a verified final census.

### Pair release and presentation

The automated +Z Endeavour 5 versus 5 flight vs5ad reached 29.996 m/s
with 1.634 GJ of relative normal energy. The powered approach continued
for 7.349 m after first work. The server applied 35 target and 20
attacker removals before reversal. The target lost four main engines,
15 power conduits and a shield emitter. The attacker retained its helm
and both reverse thrusters. The terminal contact archive accounts for
1.031 GJ in failed cells and 1.012 GJ of work on 77 surviving cells.
During compression, the active bodies started with 3.269 GJ of kinetic
energy, gained 0.397 GJ in the drive forecast and 0.359 GJ between
samples, exported 0.044 GJ in departing mass and ended with 1.939 GJ.
The peak observed server tick was 126.21 ms.

Pass `release=True` to `audit_pair_archive(data, lines, saved)` for a
released pair. This requires ownership, clearance and acknowledgement
before return. The default still requires a held pair. In either mode
the audit reconciles the archive with the saved census and charged work.

The last native measurement had zero overlapping cubes. Physics returned
control at 17441, but the disposable renderer still suppressed both hulls
and repeated contact pose 2906 for at least 18 seconds as reverse thrust
moved the attacker away. This is a failed video. For a released pair
`python3 pair_draw.py FLIGHT_DIRECTORY` now requires the client to end
suppression at the last transmitted step, stop drawing the paired pose,
and observe nonempty native chunk lists for both original ships. This
check cannot establish pixel visibility or the persistence of individual
deformed faces in the ordinary renderer.

### Failed control stations during compression

In the instrumented seated Endeavour 5 pair vs5ac the solver removed the
attacking helm at 17657. Forward drive continued during the edit backlog
through 17705. A surviving inertial velocity cannot establish this defect.
Check the source console, actuator version and actual engine force.

The helm lease identifies the control station that produced the solved
request. After both physics callbacks accept the reaction the pair records
fully failed cells by side. On the next force read a matching control
station loses its continuous demand. Preserve independent external load,
one-use impulse and original actuator version. Latch the cut across repeated
reads of that version even after filter release. A replacement frame is
checked separately. This covers a lost controlling station in a prepared
pair. It does not model individual engine losses ahead of game-thread edits.

In vs5af at 101.31 m/s the helm failed at 18605. VCCUTDRIVE intercepted
145.30 MN at 18611 on frame 538. Engine samples at 18635 and 18665 showed
zero drive. Relative travel was 18.58 m, down from 20.56 m in vs5ac.
These flights differ in scheduling as well. The held-frame release
regression was added separately after this flight.

Run `python3 powered_pair.py client.log 1 2`. Through compression the
active hulls started with 37.290 GJ, gained 1.086 GJ of forecast drive
and 0.954 GJ between samples, spent 18.385 GJ on material, exported
4.011 GJ with failed mass and ended with 16.934 GJ. The native balance
residual was −0.35 J. At shutdown the archive accounted for 15.489 GJ
of removals and 2.902 GJ of partial work on 283 surviving cells. All 594
removals (259 target, 335 attacker) were in the save. Only 58 were
confirmed at reversal.

Use `python3 contact_cost.py client.log --pair` for this six-dimension
trace. Each VCPAIR TIME sample encloses the solve before the diagnostic
native overlap scan. Loaded CPU peaked at 16.22 ms, elapsed solve time
at 39.03 ms. Twenty loaded solves exceeded 1/60 s. Peak server tick was
202.34 ms. This is a software-rendered, instrumented integrated client.

The video still fails. Of 16 loss stages, four were sent and three
appeared in the main pass. The camera missed the intact paired pose and
jumped 460 failures over 12.86 m. Native control could not resume with
155 full-box overlaps. The sampled cut shapes had less than 5e-9 m of
overlap, which does not verify the paths between samples.

### A fast crush can still disappear between two correct draws (#1020)

In the integrated 101.305 m/s Endeavour 5 pair run vs5ag (intermediate
wake implementation), 99 of 602 compression failures had been confirmed
by first outward motion. Both early main submissions passed the old
progress check, with 2 and 10 cumulative losses. The next submission
jumped 395 losses in 9.69 m. The server produced 20 loss stages over
the entire run, sent 14 and the main pass submitted six. At shutdown
the save lacked 263 target and 341 attacker cells and 34 pairs of
ordinary boxes still overlapped. Native control stayed disabled. This
run fails visual review.

Run `python3 pair_draw.py FLIGHT_DIRECTORY` on one integrated log and its
matching frame archive. After validating survivor counts and checksums,
reject a main view still missing at least half the compression losses at
the first outward sample. This minimum screen is specific to destructive
axial trials. A pass still needs a video check for jumps, occlusion,
alignment and actual contact. The test does not set a damage target.

For new instrumented runs, `python3 delivery_timing.py client.log`
separates send to receiver entry, client queue, application, wait for
frame preparation, mesh rebuild, other scene work and draw submission.
All stamps are System.nanoTime values in one JVM. Log VCSENDTIME with
batch end step and send stamp, VCRECEIVE with end step and receiver
entry, application start and finish, and VCRENDERTIME with pass, step,
prepare start, ready, draw start and submission end. A trailing send
may be in flight at shutdown. A secondary pass, buffered packet or
repeated frame never counts as a fresh main submission.

### Reconstruct the native acceleration inside each accepted interval

From this directory run
`python3 accepted_shapes.py client.log logs/contact-frames.bin --classic 1 2`.
Supply the two Classic body indices in survey order for a zero-gravity
integrated pair. This reconstruction advances the measured force and
torque queues at 1/1200 s using the same integration as scheduled_loads.
Each set of 20 poses must agree with the next measured velocity, spin,
position and orientation, including origin changes. Test the final paid
survivors at each intermediate position from first work until the first
outward sample. This deliberately credits every opening in that interval
before testing. Neither a clean result nor a failure measures exact
within-step fracture time. The inner poses are predictions.

All three runs fail the strict geometry diagnostic. Maximum predicted
overlap is 0.722 mm on vs5ae (400 substeps, interval 2869), 6.300 mm
on vs5ag (400, 3126) and 12.260 mm on vs3aa (640, 2986). Linear
interpolation of the same host endpoints in vs5ag found only 0.075 mm.
A force held throughout the callback can carry a body beyond its end
pose before reversing. Inspect pressure, rebound and local yield travel
at these intervals. These small penetrations cannot explain the separate
multi-metre main camera jumps.

When running with `--host`, ReleaseRisk counts distinct pairs of surviving
unit boxes overlapping by more than 1e-7 m at the final verified native
pose. The thickness bins describe the minimum remaining dimension on
either side of each pair. They never authorize a removal. On vs5ag,
19 of 34 pairs include a sub-millimetre remnant, while both partners in
the other 15 remain at least half a metre thick in all directions. The
same counts are 80 and 53 out of 155 for vs5af and 5 and 142 out of 261
for vs3aa. The saved partial shapes still matter at these contacts.

### Exposure of a large multi-step crush (#1020)

The integrated vs5ah flight reached 101.318 m/s, confirmed 230 of 614
failures by reversal and saved all 614. Its main submissions went from
nine losses to 368 over 8.58 m. The underlying interval counts were
51, 58, 62, 59, 83 and 46. Reject a single main submission that combines
more than half the compression losses from multiple intervals in
`python3 pair_draw.py FLIGHT_DIRECTORY`. A real one-step collapse is
allowed. This supplements the pre-turn check and manual review.
The queue trace in `python3 delivery_timing.py client.log` shows that
step 3056 waited over 260 ms in the client task queue. Step 3067 was
applied in 0.23 ms then waited another 149.73 ms before preparation.

In the trial renderer give the connection its own ContactInbox, offer
detached packet bytes on arrival, then drain at mesh preparation on the
render thread. Apply a complete ordered prefix before preparing either
hull. On overflow, disconnect or decoding failure discard the stream
and request a new survey before masking native drawing again. Counts
and bytes bound client buffering only. The server determines all loss,
work and release. The production network path is still unconnected.

### Native trajectory at first reversal — full pair replays (#1020)

Run `bash contact-replay/run.sh compression-turn` from this directory.
The ordinary replay suite now includes this test. Neither that replay nor
a green Gradle build implies live acceptance.

The fixture vs5ag-turn.txt.gz records the first 25 contact intervals of
the full 101.305 m/s Endeavour 5 pair. It uses the two 2,436-cell surveys
with the same coordinates, types, collision shapes and resistance quotes
as the vs5n pair. The log supplies the current states, poses, pre-contact
loads, host rebases, work and receipt ranges. Explicit EMPTY markers after
the helm cut distinguish a coasting pair from missing records.

In the original recording at 18755 the solver had already accepted 602 failures. It spent another
10,083,641.97 J with no new failure and passed its endpoint check. In that
one interval thrust was zero, the surviving masses were fixed and the
reaction was applied as a constant force. Reconstruct the translation
from the native velocity and endpoint, not the velocity of the rebased
survivor centre. Integrate the moment about the actual rotating arm.
The initial red test reproduced a maximum of 92 simultaneous intersecting pairs
inside the callback and zero at its end. The independent Python check on
recorded host queues found a maximum penetration of 6.30 mm. This is a
prediction at substeps, not access to the closed native solver.

Two exploratory alternatives were rejected in a disposable replay.
Routing all faces through the sample of closest centre separation failed
to converge in the normal 32 passes. In an isolated zero-drive comparison,
20 smaller internal solves using fixed survivor mass and no intermediate
host rebuild took 88 passes and spent 7.514 MJ. Their own endpoints were
clear. Projecting the net impulse and moment as one Classic reaction
left 111 intersecting pairs at the end. This comparison does not model
a native callback at each substep. Neither alternative ships.

### Inbox and ordered native return — live recordings

vs5ai used the bounded inbox and the corrected actuator payload at
101.320 m/s. The camera jumped from intact to 400 missing blocks across
18.12 m, with only that damaged submission before reversal. The first
damage packet waited about 260 ms for a suitable render opportunity.
The world had confirmed 115 of 596 failures. All 598 final losses were
saved (236 target, 362 attacker), 233 pairs of whole cells remained
intersecting and the peak tick was 150.69 ms. This run fails.

In vs5aj at 29.994 m/s the world confirmed all 53 compression failures
before reversal. The camera submitted 27 by then. The save lost 37 target
and 18 attacker cells. The final VCRECEIVE at 2888 preceded VCUNMASK 2888
and both VCNATIVE events. No whole cells intersected at the last measured
pose. The video shows separation. The peak tick was 207.10 ms and the
Classic path check still flagged 3.22 mm. Only handoff is established.

### Resolving peak compression on the host path (#1020)

The first correction worked for the coasting case. Flight vs5ak (101.32 m/s)
still failed. It had a scheduled rotating torque and a central point load at
18659. The original end-only solve spent 5.374 MJ. The new regression first
found 91 simultaneous intersecting survivor pairs. The separate Python
analysis measured 3.31 mm of overlap. The save lost 241 target and 364 attacker
blocks. The world had confirmed 391 of 605 at reversal. The main view grouped
339 failures from six intervals into one draw. The final sample had 206
overlapping whole cubes. The preceding live recording remains a failure.

Both fixtures store the incoming native velocities independently of the
rebased survivor velocities. Historical steps replay their original receipts.
At the final reversal the candidate impulse must also account for the load
schedule, turning arm and all twenty Classic positions. When a closing pair
reverses and the end-only solution crosses surviving material, discard that
trial before authorization. Use the remaining iterations from the same 32-pass
allowance to evaluate a peak stroke for each contact. Interpolate the time
of peak compression from the adjacent strokes to avoid jumping the loaded
duration on a tie. Re-evaluate the material response, account for signed
work against mean velocity and check the resulting trajectory before submit.

The revised vs5ag and vs5ak intervals spend 9.981 MJ and 6.512 MJ. Neither
breaks another block in that interval. The regression also changes the final
incoming velocity by ±0.001, ±0.01 and ±0.05 m/s independently on each axis.
It checks work against the sum of cuts, kinetic energy, linear and angular
momentum, exactly one permission check and host submission, and the saved
receipts. A 15-pass control must refuse both turns without issuing anything.
The measured times cover the final solver call only. Warm replays can still
exceed the 16.67 ms host interval.

This path requires measured Classic motion and an isolated finite pair.
Centre reversal is an admission hint that misses purely local turning
contacts. End-of-step survivors are a necessary clearance test. They do not
prove every loss occurred before an earlier substep reached the material.
The check neither certifies continuous motion between samples nor handles
terrain, multiple bodies, handoff or the presentation backlog.

### Refused trajectory in vs5al — open regression

The scheduled-load revision reached the retry in a new full-size integrated
Minecraft flight. Contact was at 101.318 m/s. At 17993 the initial proposal
took 15 passes, the correction failed and the harness stopped. There were
600 accepted failures, 178 confirmed at refusal and 4,272 blocks in the
save. The previous 38 turn checks pass but the vs5al check remains red.
The ordinary replay script runs it last. Do not enable general ownership.

The fixture is the first 25 intervals of that flight. There is no MOTION
line for the refused interval. Infer the incoming native centre velocity
from ACTIVE, CENTERS and REBASE before applying loads. Require the same
kinetic, angular, linear, pose, single submission and work checks. No
accepted final work value exists for the failed interval.

Offline diagnostics of the rejected trial, in MJ, with the same reaction
at the endpoint and on the reconstructed path

| Endpoint kinetic loss | Estimated path work | Deficit |
|---:|---:|---:|
| 12.603 | 21.731 | 9.128 |

A disposable 128-pass probe also refused. A six-variable search over
impulse and moment, with the opposing moment set by angular balance,
stalled around 1.70 MJ short from three different starting points.
These local searches lost numerical precision. They neither prove a
global minimum nor enforce contact feasibility. A separate estimate
of unloading each trim along its initial elastic slope gave 2.55 MJ
for the original endpoint proposal. That is a sensitivity check, not
energy credited to the hull. There is no validated recovery ledger yet.
