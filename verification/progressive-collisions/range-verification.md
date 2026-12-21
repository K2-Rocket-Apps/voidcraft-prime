# Full-size collision range and reconnect evidence

## Reconstructing the guest-absent interval (#686)

The [dedicated](dedicated-repair-replay.json) and [integrated](lan-repair-replay.json) results are offline replays
of the archived 30 m/s two-client runs. Both saved worlds have the same result on each ship. Of 77 cells removed by
committed collision slices, 34 are still air and 41 contain breach fields. Every one of those 75 coordinates has an
outstanding repair task whose cause matches the original episode and slice. Two have their original block type again,
a beam mount and hull plating. Neither has a pending repair task. The server's final non-air count is exactly
2,436 − 77 + 41 + 2 = 2,402.

The reader rebuilds the original position-and-state census from saved Anvil chunks in shipyard order using NbtIo.
The first 64 SHA-256 bits match the last server sample before the guest returned, the server at rejoin and both
client checkpoints. The saved repair tasks pass RepairTaskCodec's checksum and schema checks. The two restorations
account for the net gain and support ongoing server repairs. The worlds lack a per-action actor log and an earlier
copy of the DAMAGED cells, so this replay cannot identify the precise repair actor or every transient state change.
The original strict stability verdicts remain in both reports. This replay does not certify broader multiplayer
acceptance.

Reproduce from the repository root after the client runs, with their original report folders and worlds retained.
The compiled model and persistence classes, Loom launch files and range traces are local build outputs.

```sh
python3 verification/progressive-collisions/reconnect.py build/reports/runtime/ship-columns-impact-integrated run/ship-columns-a/saves/voidcraft-ship-columns
python3 verification/progressive-collisions/reconnect.py build/reports/runtime/ship-columns-impact-rejoin run/voidcraft-ship-columns
```

## Range cases (#643)

Run qualification cases separately from other suites, with exclusive Gradle outputs. For example, run

```sh
COLLISION_REPEATS=1 scripts/collision-range-smoke.sh qualify-belly-endeavour-100 qualify-glance-strake-30
```

The label is `qualify-MODE-HULL-SPEED`. Speeds are 2, 5, 10, 30, 50, 100, 200 and 300 m/s. Endeavour, Strake
and Tempest support free-fall `belly`, upward `overhead`, `direct`, `rotate` and `glance`. Tempest also supports
`intercept` against an Endeavour. Cosco has only a `belly` case through the sandbox command. Endeavour and Strake
have additional `nose` and `tail` cases at 30, 50 and 100, allowing a second of free rotation in space toward a
controlled stone pad. The witness must confirm the intended world and model face. Production gates stay on.
The manifest records the measured closing speed, sampled whole-tick percentiles, work, failures and problems.
A launch script alone does not qualify a hull. The range controls initial conditions through developer commands
and cannot substitute for a player flying from the Helm.

Above one million extent cells the developer recorder reads the existing bounded face patch only. The record has
`fullCensus=false`, `count=-1` and an empty whole-hull digest. The patch can miss off-axis failures. Use the committed
per-cell changes for damage locations. Whole-census rest measurements still refuse this scale.

## Regression evidence

Before implementation the six Python launch, direction, shear and settlement tests failed on missing helpers.
The two additional heap and census tests also failed first. CollisionCensusTest failed to compile against the
original range because the bounded patch and dominant launch axis methods were missing. The offline replay first
failed on the missing reader. The final focused runs were

* `python3 -m unittest discover -s scripts -p 'test_collision*.py'` passed 33 cases.
* JUnit Platform launched CollisionCensusTest and CollisionCommandTest from a temporary javac output. Nine passed.
* The two saved-world commands above passed the digest, coordinate and repair-cause comparisons.
* Feeding the archived `feasibility-1797464457584807380.json` cases and server ledgers through the new range checks
  accepted the 29.7779 m/s rotating contact. The 21.2132 m/s oblique normal contact failed for missing moving scrape
  damage and refused work. These are historical traces. Fresh integrated launches and player acceptance remain separate.
