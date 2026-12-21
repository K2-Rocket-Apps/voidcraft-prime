# Collision feedback regressions (#643, #683, #684)

These are Linux, JDK 17 tests of fracture selection, event transport and client presentation decisions.
Live timing, camera footage, frame cost and audible playback require a separate Minecraft run.

## Before implementation

Against `2f64b9c56`, the first three new regressions failed in Gradle. The first two columns of a two-cell
fracture were at x = 0.5 and 1.5. The old effect chose the boundary between them. The scrape test reversed
a four-metre track and required directed sparks in each direction. The oblique test required a positive
outward component for every particle in 50 seeded bursts.

```text
ContactCrushPlannerTest > aCrushBurstComesFromAFailedCellEvenWhenTheCentroidLiesBetweenCells() FAILED
a shard requires a real fracture, got ModelPoint[x=1.0, y=0.5, z=0.5]
CollisionEffectPlanTest > scrapingSparksFollowTheSlideAndStillLeaveTheFace() FAILED
the sign of the slide must control the wake ModelVector[x=-0.10823390422399674, y=-0.08391781619398735, z=0.03163291111305482]
CollisionEffectPlanTest > everySparkLeavesAnObliqueFace() FAILED
expected: <true> but was: <false>
BUILD FAILED in 1m 8s
```

For new APIs the first failures were compile errors. The tests required `CollisionCue.Fracture`, the
`SHARD` and `PLUME` particle kinds, rock and machine break samples, `transmission`, and `DebrisPass`.
The initial JUnit Platform run of the field test against the new polarization plan also caught a false
crush. After separating absorbed work, all 21 planner tests passed. The voice test initially failed
to compile against the three-argument key. With separate field and hull keys all five voice tests passed.

```text
ContactCrushPlannerTest:aFullyPolarizedCommitHasOnlyAFieldCueAtTheChargedCell()
expected: <FIELD_ABSORB> but was: <CRUSH>
21 tests started, 20 successful, 1 failed
CollisionVoiceGateTest.java:18: error: constructor Key in record Key cannot be applied to given types
required: long,long,long
found:    int,int,int,boolean
```

## Reproduction

The first failing Gradle run used the command below through the collision test filter. The passing run
added the asset and shared audio filters. The sample checks used NumPy, soundfile and FFmpeg with libvorbis.

```sh
./gradlew --offline --max-workers=2 --continue \
  :voidcraft-domain:test --tests '*ContactCrushPlannerTest' --tests '*CollisionCueBookTest' \
  :voidcraft-contract:test --tests '*CollisionEventWireTest' \
  :test --tests '*client.collision.*' --tests '*ClientAssetCompletenessTest' --tests '*client.audio.*'
python scripts/render-collision-sounds.py --only collision_rock_break,collision_machine_break,collision_flyby
python scripts/render-collision-sounds.py --verify
```

All 15 files decoded as mono at 44.1 kHz within their duration budgets. The new samples measured as follows.

| Cue | Duration | Peak |
| --- | ---: | ---: |
| collision_rock_break | 0.750 s | -3.7 dBFS |
| collision_machine_break | 0.750 s | -4.2 dBFS |
| collision_flyby | 0.480 s | -4.9 dBFS |

## Results

The targeted Gradle run passed in 2m55s before the last field and voice tests. A rerun with those two tests
passed the domain and contract suites. During concurrent support-persistence edits, the persistence compile
could not resolve `SupportCut` and `DamageStateSnapshot.support()`, blocking the root test task in that run.

I compiled the Java changes from `551e20b07` with `javac -proc:none` using the prior Gradle worker classpath
and the domain and contract build outputs. The JUnit Platform launcher ran those same filters by selecting
the planner, cue book, wire and asset test classes, the collision and audio client suites and the three
Fabric audio adapter suites. This checks the presentation changes in isolation. The integrated build remains
a separate gate.

```text
23 containers successful, 0 failed
154 tests found, 154 started, 154 successful, 0 skipped, 0 failed
combat-audio rate-limit measurement: demanded=2256000 admitted=7096 peakConcurrentOneShots=272 budget=272
```

The concurrency count is a synthetic stress test across all cues. It does not measure the sound device.
