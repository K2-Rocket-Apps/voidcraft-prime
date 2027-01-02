# The crash lab

The crash lab runs Voidcraft's own ship engine ([rules](ship-engine-rules.md),
[ADR-0183](decisions/0183-voidcraft-owns-its-ship-engine.md)) with the real ships of the game and without the game. It
puts bodies in a region, steps it, and judges every step. No Minecraft world, no server and no Valkyrien Skies take
part. It is a set of tests and one print; nothing of it is in the jar a player gets.

## How to run it

| Command | What it does |
|---|---|
| `./gradlew :voidcraft-engine:test` | The unit tests of the engine, and the tests of the judge itself |
| `./gradlew :test --tests '*crashlab*'` | **The sample.** A few small ships for every rule. It is part of `./gradlew build` and has to stay under a minute in total |
| `./gradlew crashLabTest` | **The long runs**, tag `crashlab`, 4 GB heap: all 406 pairs, 200 angles of one pair, 10,000 steps on 2, 4 and 8 threads, ten minutes at rest for all 29 ships, and the capital ships. Not part of `build` |
| `./gradlew crashLabTest -Pcrashlab.shard=2/8 --tests '*ShipPairCrashTest.everyPair'` | The second eighth of the 406 pairs, to split them over several runs |
| `./gradlew crashLabPrint` | The print of every ship: weight, whether she floats and how deep she lies, keel, landing feet, the slowest hit that could snap her, depth in soil, lift in g and whether she tips over afloat. Beside it the head-on crash of two Endeavours for each version of the block table |
| `./gradlew crashLabPrint -Pcrashlab.tables=today,B -Pcrashlab.ships=halcyon,strake` | The same for some versions and some ships |

`-Pcrashlab.record=<folder>` with any of the last four writes a recording of every run that keeps one into that
folder. Recordings of capital ships are big. Do not commit them.

## What a run is

- `Scene` holds everything a run starts from: the material table with its name and version, the limits of the region,
  the bodies, the ground, the outside forces and which bodies are to meet. The same scene gives the same run.
- `Approach` places two ships just before they touch: nose to nose, or at an angle chosen by a seed. A seed gives the
  same start on every machine. `Landing` sets ships down on rock or on soil, alone or on the back of another one.
- `CrashLab.run` steps the scene, records it and has it judged. `CrashLab.runBothWays` runs it a second time with the
  ships named in the other order, which must tell the same story.
- `CrashReport` is the verdict: when they met and how fast, how deep they drove into each other, how fast they came
  apart, how many blocks were lost and when, and every sum that did not close.

## Reading the two debris percentages

The first percentage divides the energy charged to debris by the reference used for the balance checks.
This charge includes motion carried away and energy dissipated when a ship accelerates loose blocks.
For example, a one-tonne ship moving at 10 m/s picks up a stationary tonne at its centre. Both continue
at 5 m/s. The block carries 12.5 kJ and 25 kJ was dissipated. The charge is 37.5 kJ.

That reference adds the relative energy of the planned pairs and positive outside work. In a pile it can
be smaller than the debris energy. Two ships flying together at 60 m/s have no closing speed, but blocks
broken off either ship can carry 60 m/s of forward motion.

The second line compares quantities measured in the same frame. Start with the kinetic energy of all the
bodies, add net outside work and subtract the motion of surviving bodies and of any bodies taken out by the
caller. How much of that loss was charged to debris? The line gives both quantities in MJ and a percentage
when the loss is positive. For two 125 t ships, one at rest and one at 80 m/s, the reference is 200 MJ.
If two 100 t wrecks continue at 40 m/s, they keep 160 of the original 400 MJ. A 40 MJ debris charge accounts
for 16.7% of the 240 MJ removed, or 20% of the pair reference. Neither percentage changes a pass mark.

## The judge

`CrashJudge` shares no code with the solver. It gets the start, and after each step the view and the list of changes.
It keeps its own copy of every cell and does its own sums. It refuses a run when

| Fault | Why |
|---|---|
| `WENT_THROUGH` | two blocks that are both still there were as good as in one place, also between two steps |
| `OVERLAP` | two blocks overlap by more than a quarter of a block beyond what is visibly crushed |
| `BOUNCED` | two bodies came apart faster than 5% of the speed they met at. Two ships are judged in every step after the first touch. A ship has come apart from the ground only while no block of hers touches it, and is measured by the speed she last hit it with, so rolling over an edge is no bounce |
| `BROKE_TOO_LATE` | less than half of the damage came while they were closing |
| `UNPAID_DAMAGE` | more than 5% of the damage slowed nobody |
| `ENERGY`, `MOMENTUM` | more than 1% of what was at stake is missing or came from nowhere |
| `CELLS_AND_WEIGHT` | the list of changes and the bodies do not say the same |
| `ORDER` | the other order of the ships gave another crash |
| `NOT_A_NUMBER` | a number is not finite |

A ship may snap. Every part that has at least a quarter of her weight counts as her: it may not go through the other
ship or its parts, and none of them may bounce. Two parts of one ship may fly apart as they like.

Two that hang together after a crash off the middle may turn as one body. Then their middles come nearer and go away
again, though nothing comes apart. So while two still push or pull on each other the judge works out how the two would
move as one stiff body with all their momentum and spin (`AsOne`), and what that takes them apart is no bounce. From the
step they let go in, all of it counts. As long as they hang together and turn fast enough to bounce if they let go, the
lab looks on, for up to ten seconds more. The report names both numbers.

The peak line identifies the step with the largest fraction of the incoming speed. It gives the bodies involved,
their separation speeds before and after that step, the contribution of shared rotation and the pushes from
other contacts along the same axis. A positive contribution increases separation. These measurements explain
what happened in a pileup. Every contact still faces the same 5% check.

For example, two ships closing at 60 m/s may separate at up to 3 m/s. The judge only measures their motion.
It applies no force. In a pileup, use the closing speed of the pair being measured. If a third ship knocks
a piece away, a high separation speed still fails the check. Read the peak line to tell whether those two
bodies were pushing on each other at the time.

The damage check counts intact joints across each departing piece before removing its cells. A loose piece
that has already lost all its neighbours has no joints left to tear. A cut across 25 plating joints at
1.6 MJ per joint costs 40 MJ with the standard settings. If the ledger reports 160 MJ of crushing and 40 MJ
of tearing for this cut, only 160 MJ can pay for crushed blocks. For 200 MJ of cell damage that leaves
20% unpaid. The judge reserves at most the tearing recorded for that group in that step.

`Overlap` is brute force on purpose: it tries every block of one body against the blocks around it in the other.

Depth is how far both bows together have driven into each other along the line of flight: how far the two hulls reach
past each other now, less how far they did when they first touched, with their outlines as they were at the start.

## The ships

`LabShips` calls the ship builders of the game, one for each of the 29 different ships, and turns each bow to +z.
`LabShipsTest` compares them with a list another program made: blocks, weight, size and centre of mass.

A ship is built on a plate of 7 x 7 stone blocks, and what the builder leaves of it is still under her today. The lab
knows which cells those are, and `LabHull.withoutPlate()` takes off only them. Stone legs and stone ballast are blocks
of the ship.

`LabKeel` says by hand sum whether her lowest layer carries her on rock with a fifth to spare. It has to do that while
she stays level: a keel that is strong at the bow and weak at the stern lets her tip over the stern, however much it
holds in all (`keel` and `level` in the print). A ship that cannot is set down on `LabFeet`, and the run prints `FOR THE
OWNER`. The legs of the feet are blocks too and weigh as much as the ship on a capital, so they are counted. `Seat`
finds where on the back of a ship another one stands. Two Endeavours exactly above each other would tip: the blocks that
touch are not under the upper one's centre of mass. Ten blocks further forward she stands, leaning. `Stack` says who
stands on whom: her twin if there is a place, else a tow drone, else she stands on the drone.

`LabFloat` says by hand sum how she swims, upright and with every door shut: what water cannot reach from outside
keeps the water out. Lift in g is what her engines and thrusters that push up are rated for, divided by her weight. Both
are printed for any version of the block table, and nobody judges them.

## What lands, docks and lies still, and what does not

The lab uses the `today` table for these checks. A landing lasts ten simulated minutes.

### Docking

All 87 docking cases passed with the gear selected by the lab. Each of the 29 hulls met an identical hull at
0.5, 1 and 2 m/s. In 48 cases the bare contact worked. In the other 39 the lab fitted pads using the existing
strut model. The solver includes the pads in each ship's mass and reports their blocks separately.
**No ship in Minecraft has these docking pads yet. A later phase must fit them in game.**

The lab also reports each bare impact as `BARE BUMP`. Ten of those impacts lost hull blocks. The table gives
the total lost by both ships, with zero loss at all three speeds for the other 22 hulls.

| Hull | 0.5 m/s | 1 m/s | 2 m/s |
| --- | ---: | ---: | ---: |
| `shield_bastion` | 0 | 0 | 1 |
| `endeavour4` | 0 | 0 | 2 |
| `endeavour5` | 0 | 0 | 4 |
| `raider` | 0 | 0 | 3 |
| `aeternum` | 0 | 0 | 8 |
| `tempest` | 0 | 6 | 20 |
| `cosco` | 6 | 20 | 20 |

A bare contact can also turn the ships apart without losing a block. Check the separation line as well as loss.

### Landing

The original December 26 rock runs found four losses when stacking identical hulls. A second `endeavour4` at
2 m/s and a second `endeavour5` at all three speeds leaned onto equipment. The stack tests now report what
weight the keel and deck can each carry and which feet bear the load.

On 64 blocks of soil at 1 m/s, `cosco` still misses the 10-second rest requirement. In the run at `46a644660`,
at 10 s her centre was sinking at 1.25 m/s and moving forward at 3.42 m/s. She first rested at step 1,182
(19.70 s), tilted 24.1 degrees, about 48 m forward and 37 m deep. Her pose then held through step 36,000.
Her lowest 376 cells span local z = 49 through 94, short of the centre of mass at z = 121.01. The hand
estimate of 17.7 m depth assumes a level hull. This run shows sustained sinking and tipping, so the 10-second
check still applies.

## What does not snap

`AtRest` has everything a ship does for hours that is no crash: she stands on her keel, on legs at her two ends, lies on
her side, carries another ship, lands and docks at 2 m/s, is towed sideways at her bow, and lies there as the wreck a
T-bone at 60 m/s left. `ShipsStayWholeTest` does all nine with three small ships for twenty seconds in every build. Its
long run does them with all 29: ten minutes for the small ships, and for the capital ships ten minutes towed and one
minute of the rest. No part of a quarter of a ship may come off.

The raider does break when she is set down at 1 m/s from a block above a ridge of rock, and that is a fall. Her weight
stands on stone legs that can not carry it. They are crushed, and she comes down 7.8 blocks, at up to 10 m/s. Only then
do two pieces come off, 14% and 11% of her. No plane of a quarter breaks. Set down right on the ridge she comes down 6.6
blocks and stays in one piece. A test asks for both: no quarter off, and nothing of a twentieth before a real fall.

## The block table of the lab

The lab runs with the real table: `MaterialTables.named("today")`, `A`, `B` or `C`. They differ only in weight. Their
rows are in `materials.csv` and `densities.csv` in the resources of `modules/voidcraft-engine`, and
[how a contact works](ship-engine-contact.md) explains the columns.

A miss on `today` fails a test. A miss on `A`, `B` or `C` is printed as `MISSED` and does not fail, because Phase 7
picks the weights. A run in which nothing hit anything fails with every version.

## Recordings

`RecordingFile` writes a run as packed text (`.crash.gz`): the start, the name, version and rows of the table, and for
each step the poses, the block changes and the events. Reading it back gives the same bits.
`RecordingFile.fingerprint` is one short sum over all of it except the title.
