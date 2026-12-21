# Progressive collision evidence for #643

Development runs on scripted full-size ships in live Minecraft. This branch is under test.
Start with the [original investigation](../../docs/design/collision-impact-investigation.md),
[before traces](../endeavour-collisions/README.md) and [proposed decision](../../docs/decisions/0180-measured-collision-loads.md).
The [camera recording](progressive-impacts.mp4) shows an earlier iteration. See the run index below
before comparing individual frames with the later server measurements.

## Latest evidence by scenario

| Scenario | Observation | Recording |
| --- | --- | --- |
| Offset 100 m/s | 1,513 and 513 openings, with no balance outstanding, repeated | [Repeat](angles.json) |
| Centered 30 m/s | 77 openings and 26 disabled components per ship | [Repeat](angles.json) |
| Centered 100 m/s | 1,019 openings on each hull, both still able to deliver thrust | [Speed sweep](retest.json) |
| Centered 300 m/s | 2,333 openings per ship, all components lost, no callback losses in the repeat | [Burst retest](defenses.json) |
| Jagged peaks, 95.6568 m/s | 1,941 openings over 145 ticks, zero forward thrust, tick overruns | [Mountain retest](mountain-retest.json) |
| Tilted or oblique | Rotating contact now loads the hull. Unmeasurable shear refused on separation | [Angle retest](angle-retest.json) |
| Multiplayer | Hull digests agree at all three checkpoints in both completed runs. Both stability checks failed | [Dedicated](dedicated-sync.json), [LAN](lan-sync.json) |

These recordings span several builds. The detailed tables preserve earlier failures. This is
not a single-build qualification. These independent client runs do not establish human playability.

## The one-block report

The offset reproduction launches a 2,516,200 kg Endeavour at 100 m/s one metre above an identical
stationary ship facing it. Both shields and polarization are down. At the point of impact rotation
reduces the effective normal mass to 1,253,725.764 kg. Both runs authorize 6,268,628,818 J.

| Stage in J | Original run | Reviewed propagation run |
| --- | ---: | ---: |
| Authorized normal work | 6,268,628,818 | 6,268,628,818 |
| Slide | 0 | 0 |
| Committed on both hulls | 3,200,000 | 6,210,298,361 |
| Pending after the initial failure stalled | 6,265,428,818 | 0 at settlement |
| Released at expiry | 6,265,428,818 | 0 |
| Above measured loss | — | 58,298,100 |
| Residual below the final structural quote | — | 32,357 |
| Final pending and reserved | 0 | 0 |
| Removed per ship | 1 / 1 | 1,513 / 513 |

The original contact columns ended at the two fittings. Separation did not erase the energy.
The driver had no executable path for the remainder. The horizon eventually released it as expired.
See both ledger snapshots in [offset-before.json](offset-before.json). In [retest.json](retest.json)
the relative and spin energy went from 6,290,499,999.997 to 80,169,281.059 J. Known external
linear work was zero. The floor of the difference was 6,210,330,718 J. The measured limit, paid
work and final resistance reconcile exactly. Loads reached 37 and 22 blocks from the bow. The
rammer lost 240 components and produced zero forward thrust. The other hull lost 94 and produced
10 MN. Off-centre response and which backing yields can change the split between trials.

## Reading the results

[Retest](retest.json) and [natural slope](mountain.json) used commit 031da8b97. These are single
observations of each launch. Nominal pair speed is the closing speed. Each ship receives half.
The stationary-target runs assign the full speed to the rammer. Wall means a 16 m stone wall
in space. Mountain means the actual surface of generated jagged peaks in the overworld, seed 659.

Energy columns are totals across the contact. Ideal is the solver's normal estimate before its
cap. Paid includes material, scrape and shock. The latter two are also broken out. Released
reasons, mass, local geometry, vectors, remaining integrity on damaged cells, timings, component
health and power network counts are in JSON. The two values separated by a slash in a ship column
follow launch order. A missing measurement is marked with a question mark.

Removed counts committed openings. Some holes have emergency fields by the final census, so
net block loss can be smaller. Depth is in blocks along the bow axis, including the first layer.
For irregular, rotating or side contacts use the coordinate extent too. Disabled counts unique
components reduced from positive health to zero. The registry count can include failed components.
Thrust is the achieved forward force in one subsequent helm probe. It says nothing on its own
about remaining crew, power duration, turning authority or whether the bridge survived.

| Case | Normal m/s | Ideal MJ | Paid MJ | Slide paid MJ | Shock MJ | Pending MJ | Removed | Depth | Disabled | Thrust MN | p95 / max ms | Status |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- | --- | --- | --- | --- |
| offset-100 | 100.0 | 6,268.63 | 6,210.298 | 0.000 | 0.000 | 0.000 | 1513 / 513 | 37 / 22 | 240 / 94 | 0.0 / 10.0 | 63.1 / 230.5 | Pass |
| pair-2 | 2.0 | 2.52 | 0.000 | 0.000 | 0.000 | 0.000 | 0 / 0 | 0 / 0 | 0 / 0 | 2.55 / 2.55 | 36.3 / 96.3 | Pass |
| pair-5 | 5.0 | 15.72 | 14.267 | 0.000 | 0.000 | 0.000 | 4 / 4 | 2 / 2 | 4 / 4 | 10.0 / 10.0 | 18.5 / 208.0 | Pass |
| pair-10 | 10.0 | 62.89 | 57.067 | 0.000 | 0.000 | 0.000 | 9 / 9 | 4 / 4 | 8 / 8 | 10.0 / 10.0 | 13.1 / 81.3 | Pass |
| pair-30 | 30.0 | 566.05 | 515.067 | 0.000 | 0.000 | 0.000 | 77 / 77 | 8 / 8 | 26 / 26 | 10.0 / 10.0 | 39.5 / 61.2 | Pass |
| pair-50 | 50.0 | 1,572.37 | 1,429.450 | 0.000 | 0.000 | 0.000 | 227 / 227 | 13 / 13 | 50 / 50 | 10.0 / 10.0 | 64.8 / 120.4 | Pass |
| pair-100 | 100.0 | 6,289.47 | 6,206.782 | 0.000 | 0.000 | 0.000 | 1019 / 1019 | 30 / 30 | 157 / 157 | 10.0 / 10.0 | 40.1 / 97.1 | Pass |
| pair-200 | 200.0 | 25,157.88 | 14,533.008 | 0.000 | 0.000 | 0.000 | 2333 / 2333 | 48 / 48 | 375 / 375 | 0.0 / 0.0 | 42.8 / 390.4 | Pass |
| pair-300 | 300.0 | 56,605.23 | 14,533.008 | 0.000 | 0.000 | 0.000 | 2333 / 2333 | 48 / 48 | 375 / 375 | 0.0 / 0.0 | 48.5 / 700.7 | witness ring overflow |
| wall-2 | 2.0 | 5.03 | 0.000 | 0.000 | 0.000 | 0.000 | 0 | 0 | 0 | 10.0 | 9.0 / 21.8 | Pass |
| wall-5 | 5.0 | 31.44 | 28.533 | 0.000 | 0.000 | 0.000 | 8 | 4 | 7 | 10.0 | 10.9 / 30.2 | Pass |
| wall-10 | 10.0 | 125.77 | 114.686 | 0.000 | 2.286 | 0.000 | 36 | 6 | 17 | 10.0 | 19.5 / 122.3 | Pass |
| wall-30 | 30.0 | 1,131.93 | 1,031.896 | 0.000 | 20.571 | 0.000 | 327 | 14 | 60 | 10.0 | 19.4 / 126.4 | Pass |
| wall-50 | 50.0 | 3,144.24 | 2,865.842 | 0.000 | 37.333 | 0.000 | 893 | 23 | 116 | 10.0 | 21.6 / 39.4 | Pass |
| wall-100 | 100.0 | 12,576.94 | 7,290.437 | 0.000 | 37.333 | 0.000 | 2329 | 48 | 375 | 0.0 | 22.1 / 87.7 | Pass |
| wall-200 | 200.0 | 50,307.77 | 7,290.437 | 0.000 | 37.333 | 0.000 | 2329 | 48 | 375 | 0.0 | 30.7 / 90.8 | Pass |
| wall-300 | 300.0 | 113,192.48 | 7,290.437 | 0.000 | 37.333 | 0.000 | 2329 | 48 | 375 | 0.0 | 50.3 / 303.5 | Pass |
| strake-100 | 99.9999 | 10,222.76 | 9,304.683 | 0.000 | 0.000 | 0.000 | 1955 / 567 | 43 / 100 | 319 / 54 | 0.0 / 20.0 | 46.4 / 170.1 | Pass |
| rotate-30 | 29.7779 | 549.52 | 0.000 | 0.000 | 0.000 | 549.521 | 0 / 0 | 0 / 0 | 0 / 0 | 10.0 / 10.0 | 12.2 / 73.0 | unresolved impact energy |
| glance-30 | 26.3946 | 320.99 | 320.533 | 0.000 | 0.000 | 119.635 | 43 / 43 | 22 / 22 | 0 / 0 | 10.0 / 10.0 | 48.5 / 147.6 | unresolved impact energy |
| shield-30 | ? | 412.23 | 0.000 | 0.000 | 0.000 | 0.000 | 0 / 0 | 0 / 0 | 0 / 0 | 10.0 / 10.0 | 53.1 / 264.9 | no validated witness • expected a single episode, check secondary contacts |
| polarized-30 | 28.7466 | 413.36 | 0.000 | 0.000 | 0.000 | 0.000 | 0 / 0 | 0 / 0 | 0 / 0 | 10.0 / 10.0 | 53.2 / 171.2 | closing speed differs from command by over 2% |
| mountain-100 | 95.6568 | 10,441.76 | 6,120.537 | 0.000 | 37.333 | 37.782 | 1941 | 48 | 325 | 0.0 | 61.0 / 797.9 | witness ring overflow • contact still active or unsettled at inspection • unresolved impact energy |

The asymmetric 99.9999 m/s Strake trial used a 10,908,900 kg stationary hull. The Endeavour
lost 1,955 blocks and produced no thrust. The Strake lost 567 blocks and produced 20 MN.
The Strake's bow reference was 100 blocks away from the deepest opening. This was a stern
contact, with a 14-block longitudinal span of removals. It did not penetrate 100 layers.

At 300 m/s into the wall, the 113,192,484,101 J admission hit the 100 GJ episode ceiling.
The cap released 13,192,484,101 J. Paid work was 7,290,437,336 J. The remaining 92,709,562,664 J
was marked resisted when connected paths ended. The same footprint of 2,329 openings at 100,
200 and 300 m/s is consistent with exhausting the crushable section. No terrain or debris sink
was simulated for that energy. The release code does not indicate that the rest was stored
in the remaining hull.

Pass refers to the checks in [measure.py](../endeavour-collisions/measure.py) for that specific
recording. A high-speed direct crash must remove more than two cells on each hull, reach behind
the first layer, fail components and open material on multiple ticks. A 2 m/s controlled touch
must do no work. The analyzer rejects incomplete or unbalanced recordings and checks defense
state. An oblique, rotation or defense observation alone cannot qualify a field or wear model.

## What failed and what changed

* The first [natural mountain run](mountain-failed.json) delivered a real high-speed witness.
  The oblique contact projection included interior neighbours, so a changed-profile refusal
  stopped the entire opening page. The ground driver now checks each candidate for exposure.
  With that fix, the 95.6568 m/s run removed 1,941 blocks in 145 commits. It disabled 325
  components and left no forward thrust. Of 10,479,543,561 J generated, 6,120,537,336 J went
  into the ship, including 37,333,336 J of shock. Connected backing ran out with 4,321,223,746 J
  resisted. The 37,782,479 J outstanding belonged to sliding, with the original patch refused.
  Terrain was still in contact. The judge correctly recorded this failure.
* The mountain server tick stall overflowed the old 32-slot physics handoff by 15 callbacks.
  The 300 m/s pair lost 10 callbacks later in the run. Commit ba7b4e6f3 adds one more bounded
  batch of storage while keeping the 32-step drain and four-step geometric budget. Stale
  samples, actual drops and observation gaps still fence continuity. The same change checks
  that a missing sliding surface is resident and gone before releasing only outstanding shear.
* The original before/after fixture could pass when a single slice touched both hulls. The new
  judge checks actual openings, distinct failure ticks and subsystem consequences. A probe short
  of its expected number of records leaves an explicit failure. We use the shock work on
  committed slices because the short inspector history can evict an early shock.

## Reproduction

Use a disposable development world. Run the commands serially. The harness owns Gradle outputs.
The optional camera requires Xvfb. See [range instructions](../../docs/collision-range.md).

```bash
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh endeavour-offset-100 endeavour-pair-{2,5,10,30,50,100,200,300}
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh endeavour-wall-{2,5,10,30,50,100,200,300}
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh endeavour-mountain-100
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh endeavour-strake-100 endeavour-{rotate,glance,shield,polarized}-30
COLLISION_CLIENT=1 COLLISION_VIDEO=1 COLLISION_REPEATS=1 scripts/collision-range-smoke.sh endeavour-pair-{30,100}
python3 verification/endeavour-collisions/measure.py "$manifest" --acceptance --check
SHIP_COLUMNS_HOST=dedicated SHIP_COLUMNS_CRASH=1 SHIP_COLUMNS_TAG=impact-dedicated scripts/multiplayer-ship-columns-smoke.sh
SHIP_COLUMNS_HOST=integrated SHIP_COLUMNS_CRASH=1 SHIP_COLUMNS_TAG=impact-integrated scripts/multiplayer-ship-columns-smoke.sh
```

Set `manifest` to the feasibility JSON printed by the run. Compare only exact report names.
For the original offset case, set `COLLISION_EXPIRY=1` with the old engine and updated recorder.
The multiplayer mode uses the existing temporary census witnesses. It compares active columns,
shipyard bounds, solid count and the position and block-state digest from each local level before
impact, after it and after the second player reconnects. The default column test is unchanged.

## Run index and limitations

| File | What it covers |
| --- | --- |
| [initial-server.json](initial-server.json) | Early propagation experiment before recovery changes |
| [client.json](client.json) | Seven live camera launches before the two reviews, including missed and invalid observations |
| [client.log.txt](client.log.txt) | Client instrumentation from the camera run |
| [server-grid.json](server-grid.json) | Earlier 17-case recording with the first checkpoint implementation |
| [retest.json](retest.json) | Matrix after the first two review passes |
| [mountain.json](mountain.json) | Natural terrain after filtering interior neighbours |

The silent camera clip includes only recorded impacts with validated measurements from that
particular run. At 30 and 100 m/s the filmed pairs opened 74 and 904 cells per ship respectively.
The shot position sometimes loses the rebound. The captions and brightness adjustment are for
legibility. The client ran with a null audio device. Client logs establish triggered sounds
and effects, without a human listening or judging shake, loudness or feel.

Timings are from this development container with recording enabled. Whole tick measures through
the bootstrap end callback. The last tick closes the trace before that timing can be written.
The older collision-only timings exclude P7 and P8. Retest includes them. Whole-tick spikes
exceed the 50 ms target. No R710, fleet capacity or sustained overload qualification is implied.

## Review follow-up

Two independent reviewers examined physics and transaction recovery after the initial implementation.

* Physics review found that multiplying a donor loss by the number of partners could double-count
  a shared reaction. The book now groups connected contacts by callback and counts gains on the
  other bodies against signed losses. Inconsistent samples get no shared credit. Tangential work
  is measured separately. A refused peer cannot spend its share again on the remaining hull.
* A partly planned page could strand its unpaid cells. The queue now retains those candidates
  and only a confirmed removal exposes successors. Nonresident or mutation-limited reads pause.
  Pressure uses the projected bearing area of the logical layer across pages. The load checks
  opposing boundary faces. Exact overlap of partial faces and a continuous plasticity model are
  outside this approximation.
* Recovery review found that time unloaded could run out the ordinary pending horizon, and a
  journal ahead of a shard could leave the wrong front. The unload clock now pauses that horizon.
  The journal carries the reservation and successor frontier at each acknowledged side. A missing
  shard can be recovered from a newer journal. A side left in the committing state without a
  conclusive receipt forfeits its share. Tests cover interrupted journal files, missing shards,
  reloading during the wave and a dormant interval over 1,200 ticks. An actual process-kill
  series with independently persisted Minecraft chunks remains outstanding.
* The original performance clock missed the damage drivers. The recording now includes both
  resolution and commit and reports a separate whole-server distribution. It retains the original
  witness and writer overflow failures.

## Integration boundaries

The VS adapter still resolves physical velocity, including rebound. The paid wave runs against
the original hull-local load path even if the ships have separated. It changes structure through
the existing authoritative damage coordinator. The client does not advance a load or spend energy.
A shape that has already rebounded will not visibly interpenetrate to the recorded depth. The
approximation can therefore show material breaking after the ship has moved away.

* #645, #646, #647, #649, #651 and #669 cover the original work, footprint and driver behaviour.
  #668 and #687 cover two-party receipts and durable replay. #671 still needs a full multi-step
  pile-up solver and a real simultaneous fleet run. Angular external work is unavailable to the
  current witness. The measured cap is only as good as that observation.
* #665 needs a rated gear and docking qualification. The quarter-block gravity threshold is a
  development calibration. #667 needs separately reserved terrain work, claims, arena protection,
  chunk receipts and rollback. The terrain mutation gate remains off. This change damages the
  vehicle on the mountain. It does not excavate the mountain.
* Existing shield contact handling (#672), breach containment and defensive vetoes remain in
  place. A veto has no bank receipt. Two-bank contact (#673), local polarization spending (#674)
  and the field and cloak sequence (#675) need their own authoritative settlement paths. Never
  count a refused joule as kinetic absorption.
* #670 and #689 require live adversarial permission and abuse testing. #676 and #677 need broader
  sustained wear, support and armor comparisons. #678 still needs durable disconnected-section
  observations. Independent VS fragments are excluded by D-11. #679 shock and direct strikes
  run through the damage engine. #680 needs sustained power, life support, atmosphere and
  post-impact repair tests. The probe here measures force and network counts only.
* #683–685 need subjective crew and station acceptance. #686 requires broader multiplayer
  qualification. #688 remains bounded by the current 300 m/s envelope.
* #690 needs a paged census for very large hulls. The VS collision range refuses extents over
  1,000,000 cells. The documented Tempest and Cosco volumes exceed it. Bypassing the safety
  bound to run a synchronous census would invalidate the performance test. #691 and owner
  gameplay acceptance remain outstanding.

## Two independent game clients

[Interrupted dedicated run](interrupted-sync.json) used the column witnesses on two Xvfb clients.
The first assembly took longer than the fixture's sleep. The server refused the second spawn,
which was repeated once assembly completed. The harness now waits for the scenario's completion.
The range committed 77 openings per hull in the 30 m/s ram. Both clients matched both server
digests, block totals, bounds and active columns on both sampled sides of impact. The census
saw 2,436 blocks per ship before, 2,394 at the damage marker and further changes to emergency
coverage afterward. The environment restarted while launching the reconnecting guest, ending
the server and display before the last comparison. The incomplete run fails the reconnect check.

## Retesting the problem cases

[Defense and burst retest](defenses.json) extended the defense window and included the
intermediate geometry probe from 92f607042, new handoff and lost-anchor checks. The 300 m/s
pair made 2,333 openings per ship, disabled all 375 components each and produced zero forward
thrust. No callbacks were lost in this repetition. The ledger closed. Whole-tick p95 was 94.872 ms
and the maximum was 231.529 ms. 154 of 799 samples exceeded 50 ms. Collision-only p95 was
39.413 ms. A development compilation also ran on this host during part of the measurement.
Do not use that run to qualify production scheduling.

With shields on, the run counted two kinetic overloads, followed by 513,866,684 J paid by
the hulls at 29.9818 m/s. Both lost 77 blocks. That counter cannot establish the amount debited
from each bank. With polarization on, a 30 m/s contact produced zero hull mutations and released
all 566,052,250 J as refused. This is the existing raised-field gate. A local field-energy model
would require an additional authoritative transaction.

The rotating contact still selected an edge-only cell pair. The solver had several witnessed
cell pairs at the same callback. It chose one at a common tangent boundary whose hull projection
had no area on the other side. The driver refused to substitute an unwitnessed cell. A second
change now orders positive solutions with actual tangential overlap ahead of edge-only ones,
retaining an isolated edge if it is the sole witness. The glancing test also retained slip on
a removed contact. If both anchor reads are resident and a surface was removed without either
side retaining a surface track, the driver now retires the outstanding shear separately.

## Mountain after queue and shear fixes

[Final natural-slope recording](mountain-retest.json) used 6ed31736f, before the file-write
optimization described below. The witnessed normal speed was 95.6568 m/s. The forward world
velocity component fell from +95.54 to −5.46 m/s. The server continued the load through rebound.
From ticks 32 to 279, 145 commits opened 1,941 blocks, leaving 495 of the initial 2,436.
The damaged region spanned 27 × 10 × 44 blocks, reaching 48 blocks from the bow. Component
health fell to zero on 325 components. Power split from one network into five. The helm
achieved zero forward force.

The measured loss was 11,393,969,389 J. Of 10,479,543,544 J admitted, 6,120,537,336 J went
into the ship, including 37,333,336 J in shock. Of the 4,359,006,208 J resisted, 37,782,481 J
was shear on a surface already destroyed. No scrape debit was claimed. Separation closed the
episode with nothing pending, reserved or expired. This repetition had no witness loss.

70 of 539 measured ticks exceeded 50 ms. Whole-tick median, p95, p99 and maximum were
23.830, 103.735, 254.171 and 838.597 ms respectively. Of the longest tick, 87.6 ms fell inside
the collision measurement. The worst collision phase took 316.849 ms on a different tick.
There were 580 journal writes for 145 commits with no write failures, averaging 5.720 ms.
The worst spikes have not been eliminated.

### Journal write cost

A local alternating microbenchmark wrote 24 random buffers of each size per method. Each operation
included creating a temporary file, forcing its contents and metadata, atomic replacement and
forcing the parent directory. It verified byte equality on every readback. The second method
forces the file once after the final byte and before rename. No receipt boundary is removed.

| Bytes | Stream SYNC median / p95 ms | FileChannel force median / p95 ms |
| ---: | ---: | ---: |
| 4,800 | 1.450 / 4.233 | 1.810 / 4.692 |
| 18,000 | 3.211 / 7.340 | 1.489 / 4.348 |
| 96,000 | 12.379 / 17.962 | 2.522 / 6.980 |
| 600,000 | 31.433 / 71.010 | 3.779 / 6.914 |

This helps large records. There was no improvement at 4,800 bytes. The microbenchmark shared
the host with the range and does not predict whole-server timing. Synchronous storage latency
remains a risk at fleet scale.

## Off-axis and material controls

[Angle and repeat trials](angles.json) confirmed the rotating contact at 29.7779 m/s.
The new bearing-face selection produced 18 and 44 openings, reaching eight blocks from the
bow on each ship. It settled the 266,659,486 J response ceiling with 126,138 J resisted.
The repeat offset run again produced 1,513 and 513 openings. The centered 30 m/s repeat
opened 77 on each side. The glancing impact still left 257,499,491 J of measured slip
pending after separation. The two faces were readable but the range had no valid shear track.
The next change explicitly refuses such a quote only after separation. This prevents a phantom
debit and makes the missing shear work visible. A refusal is not a successful scrape.

The additional [range controls](controls.json) recorded on a disposable dedicated server include
a 2 m/s plate touch with no work and a 40 m/s ram in which plate paid 18,666,668 J and the
armored target paid zero. A 12 m/s slide wore the keel for 666,670 J. Rest afterward committed
nothing. A 30 m/s grazing fixture paid 133,334 J on each flank. These are calibration controls.

The full Endeavour's vertical 40 m/s launch reached 42.7084 m/s normal speed. The old range
judge called the result 17 cells. The primary failure was only five openings in four ticks on
two vertical layers, consuming 12.8 MJ. It ran through a gravity generator, two conduits and two
adjacent hull plates. A different contact contributed 12 later scrape openings for 19.2 MJ.
The amended judge uses primary, non-scrape coordinates and ticks. The narrow vertical load
path still limits this impact, and the test did not record a complete primary ledger. It needs
a multi-patch bearing and ground support test before qualifying high-speed landings.

## LAN host and rejoin

[LAN result](lan-sync.json) and [ordered census changes](sync-timeline.tsv) cover the real host
and guest on the same computer. The first launch could not open the old display numbers after
the workspace restart. The retry used displays 117 and 118. Both real clients matched every
server sample at the intact, damaged and rejoined checkpoints, including the positions and
block states hashed by the census. The LAN and dedicated 30 m/s recordings both committed
257,200,009 J in 15 commits on each ship and opened 77 cells each.

The stricter stability assertion **failed**. At the LAN damage checkpoint both ships held
2,400 non-air blocks. The guest left at 17:38:53. Both server counts rose to 2,402 at 17:40:07,
nine seconds before the guest returned at 17:40:16. The server was running ship systems
throughout, including drone bay operation. These snapshots cannot attribute those two blocks
to a particular system. The guest did receive exactly the damaged state held by the host at the
last checkpoint. Establishing persistent damage independent of moving parts, repairs and
containment will require tracking the damaged cell set through these changes.

Whole-server p95 / max during the 199 samples with two players was 264.5 / 1,093.6 ms dedicated
and 124.2 / 810.8 ms integrated. The game clients rendered in software on the same four-core
allocation as the server, with periodic full ship censuses and recording enabled. The multi-client
performance gate remains open. These are local-loopback results only.

## Final off-axis retest

The [last two launches](angle-retest.json) used the same production sources as the final local
build. Both ledgers closed with zero pending or reserved. The 29.7779 m/s rotating hit opened
18 and 44 cells and paid 266,533,348 J. A 30 m/s oblique run gave 21.2132 m/s along the normal.
It opened 36 and 16 cells, disabling five and two components. Normal work paid 126,416,672 J
with 185,316 J resisted. The separate 257,499,497 J shear quote was refused after separation.
No valid track survived for it. The fixture flank wear succeeded, but significant shear on
the full-size angled ram remains unmodeled. A balanced release is not evidence of tearing.

## Local build evidence

The final production code built as 97e12dc8b. Later commits contain verification data and
documentation only. The mod targets Fabric on Minecraft 1.20.1, Java 17+, Fabric Loader
0.17.2+, Fabric API, Valkyrien Skies 2.4.11+ and GeckoLib 4.8.4+. The JAR contains the load
front and no temporary column or sync witnesses. This development build has SHA-256
`f37c3b54f9a1feec6e19a301b78c33d13411f8180831b4d2b7aaced329cfa6df`.

```bash
tini -s -- ./gradlew --no-daemon --console=plain build --continue
python3 -m unittest discover -s scripts -p 'test_collision*.py'
python3 -m unittest discover -s verification/endeavour-collisions
```

The first full attempt stalled in SystemProcessRunnerTest waiting for an orphaned child
process. PID 1 in this container did not reap it. The test worker was stopped. The unchanged
suite then passed under a child subreaper. Gradle reported BUILD SUCCESSFUL in 15m 28s, with
47 tasks executed and 47 up to date. Both source and bytecode boundary checks were clean.
Formatting had zero findings. The root JUnit reports contained 4,725 cases, one skipped.
Module reports contained 7,351 cases, four skipped. No failure or error was reported.
The skips were from LocalRuntimeServiceTest and FileShieldStoreWindowsTest. The two Python
commands passed 24 and five cases respectively. These local results do not constitute
protected GitHub CI, an approved release, or owner playtest acceptance.

## Dedicated reconnect retry

The [completed dedicated replay](dedicated-sync.json) ran on fresh displays 119 and 120.
It reproduced the LAN damage and all three comparisons of both local levels with the server.
Each hull again lost 77 cells over 15 commits for 257,200,009 J at 30 m/s closing.
All three levels reported 2,436, 2,400 and 2,402 blocks per ship in that order with matching
per-ship digests and column sets. The guest left at 18:03:36. The server added two blocks to
each hull by 18:04:46. The guest returned at 18:04:57. The strict stability assertion
therefore failed again. This change preceded the reconnect in both tests. There was no
client/server divergence at any of the measured checkpoints. The dedicated retry whole-tick
p95 was 171.424 ms and the maximum was 1,179.120 ms over 199 recorded samples.
