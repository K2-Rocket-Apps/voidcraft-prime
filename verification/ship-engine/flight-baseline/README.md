# How every ship flies today

Recordings of every ship a player can spawn or cast, flown on a real headless dedicated server with Valkyrien Skies
2.4.11. Voidcraft's own ship engine has to fly each of them the same way. `scripts/ship-flight-compare.py` decides
that from numbers, so nobody has to judge it by feel.

One file a ship: `<ship>.json`. The samples it was worked out from are in `raw/`. The commit, the code that was flown,
the programme and the SHA-256 of every raw file are in the recording.

## Commands

Does a ship still fly as she did? Fly her on the code of this checkout, into a new folder, and compare:

```bash
NEW=build/ship-flight/new
python3 scripts/ship-flight-baseline.py fly --ships endeavour halcyon --runs 1 --out $NEW
python3 scripts/ship-flight-baseline.py write --out $NEW --scatter verification/ship-engine/flight-baseline
python3 scripts/ship-flight-compare.py verification/ship-engine/flight-baseline $NEW --ships endeavour halcyon
```

The comparison says `MATCH`, or everything that differs, and which commits it compared. It exits with 0, 1 when a ship
differs, and 2 when a recording cannot be used.

- **All ships:** the same without `--ships`. That is about three and a half hours for one run of each. `--boots 3` stops
  after three servers, and the next `fly` goes on from what the folder holds.
- **One flight or more:** one is enough, because `--scatter` lends it the scatter of this folder. With `--runs 1 2` less
  is allowed, and one unlucky flight is easier to tell from a change.
- **The folder** must be empty, or hold flights of the same code. `fly` refuses to add to flights of other code, and the
  comparison says `UNUSABLE` for a recording that was not flown on this checkout's commit. `--any-code` judges it all
  the same. Uncommitted changes to the mod are refused, because no commit names them.
- **Servers:** three ships fly on one server in both dimensions, with 4 GB. `--together 6` puts up to six small hulls on
  one, a dimension at a time, because a server holds six spawned ships. The hulls of 140,000 blocks and more and the
  Endeavours II, IV and V get a server to themselves and the memory they need. The Cosco and the Thessaly get one for
  each dimension. `--heap` sets another size for all of them.

Without `--out` all of this works on this folder:

```bash
# Fly what is missing here. Only code that flies the ships as today's engine does belongs here; other code is refused.
python3 scripts/ship-flight-baseline.py fly --ships tow-tug --runs 4
# Work the recordings out again from raw/, and print the table below.
python3 scripts/ship-flight-baseline.py write
python3 scripts/ship-flight-baseline.py table
# The tests, which `./gradlew build` runs as checkShipFlightBaseline.
python3 -m unittest scripts/test_ship_flight.py
```

The recorder starts its server with `-Dvoidcraft.environment=off`. The stars' heat and radiation
([ADR-0180](../../../docs/decisions/0180-environmental-simulation-engine.md)) came after these flights were flown, and
a star that shuts a ship's systems down is not how she flies. A recording to compare with these needs the same switch,
which `fly` always gives.

The code is named by a digest of `modules/`, `gradle.properties` and `gradle.lockfile`, so a new version of Valkyrien
Skies is other code as well. The flights kept here were flown on three trees of today's engine: `74a55050` (22 and 23
December), `7bef9214` (after the merge of ADR-0180, 23 December) and `b6538647` (26 December; `099331c4` is the same
code, named with the two other files). Nothing between them touches what a ship flies by, and `SAME_CODE` in
`scripts/ship_flight.py` says that they count as one. That matters: the flights of one evening are closer to each other
than to those of the next, and only flights of several evenings show it.

The recorder needs JDK 17, Python 3.10 or later and one earlier online Gradle run of `runServer` in the checkout,
because it starts Gradle with `--offline`. Run nothing else on the machine meanwhile. The Helm decides once a server
tick, so a server that falls behind is a different pilot: a push is only good when the server kept 18 to 22 ticks for
each second of the ship's own physics and no more than half a second went by without a sample. A push that was spoilt is
broken off and flown again once the server has caught up and she is still, for at most 15 minutes a server, and the
recording names it (`flown_again`). A push spoilt twice is flown by half as many ships at a time from then on: Voidcraft
keeps the world loaded three seconds ahead of every ship, and six fast hulls going one way need more new terrain than
one server makes. A hull of 100,000 blocks or more is always pushed by herself, for the same reason. All of that is
decided from the server's ticks and the times of the samples, never from how the ship flew. A boot ends at once when the
server is gone or the machine has less than 1.5 GB of memory left.

## The recordings

The mean of each ship's flights. (1): she does not keep level, so she was set upright before some of her pushes and
turns, as described below. `tumbles`: she could not be brought level for that push. `still ...` means All Stop let her
coast on.

| ship | where | flights | mass t | blocks | forward m/s^2 | reverse m/s^2 | port / starboard m/s^2 | up / down m/s^2 | m/s after 8 s | yaw deg/s (s to 90%) | pitch deg/s (s to 90%) | roll deg/s (s to 90%) | hover drift m | All Stop | Emergency Stop |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| endeavour | overworld | 6 | 2,516 | 2,436 | 3.94 | 0.20 | 0.74 / 0.74 | 10.03 / 9.80 | 29.5 | 14.2 (2.3) | 14.5 (0.7) | 14.4 (0.8) | 0.01 | still 19.7 m/s after 20 s | still 9.3 m/s after 20 s |
| endeavour | space | 7 | 2,516 | 2,436 | 3.98 | 0.20 | 0.74 / 0.74 | 20.40 / 3.94 | 31.6 | 14.3 (2.3) | 14.5 (0.7) | 13.3 (1.0) | 0.04 | 159.5 s, 2608 m | still 12.2 m/s after 20 s |
| endeavour2 | overworld | 3 | 2,516 | 2,436 | 18.88 | 3.15 | 11.29 / 11.23 | 38.94 / 10.31 | 113.6 | 14.2 (1.8) | 14.2 (0.7) | 14.2 (0.7) | 0.01 | still 23.8 m/s after 20 s | 16.7 s, 520 m |
| endeavour2 | space | 3 | 2,516 | 2,436 | 19.97 | - | 11.80 / 11.83 | 47.46 / 50.19 | 154.8 | 14.3 (1.8) | 14.3 (0.7) | 14.3 (0.7) | 0.06 | 51.0 s, 3932 m | still 22.0 m/s after 20 s |
| endeavour3 | overworld | 3 | 2,516 | 2,436 | 3.95 | 0.20 | 0.74 / 0.74 | 9.93 / 9.71 | 29.5 | 14.1 (2.4) | 14.3 (0.7) | 14.1 (0.8) | 0.01 | still 19.7 m/s after 20 s | still 9.4 m/s after 20 s |
| endeavour3 | space | 3 | 2,516 | 2,436 | 3.98 | 0.20 | 0.74 / 0.74 | 20.39 / 3.95 | 31.6 | 14.3 (2.4) | 14.3 (0.8) | 13.2 (1.0) | 0.02 | 159.2 s, 2596 m | still 12.3 m/s after 20 s |
| endeavour4 | overworld | 3 | 4,663 | 2,436 | 19.34 | 6.79 | 19.05 / 19.09 | 46.66 / 10.49 | 128.8 | 14.2 (1.8) | 14.1 (0.7) | 14.3 (0.7) | 0.01 | still 44.8 m/s after 20 s | 9.7 s, 353 m |
| endeavour4 (1) | space | 4 | 4,663 | 2,436 | 19.98 | 6.85 | 19.60 / 19.96 | 50.51 / 50.37 | 159.0 | 14.3 (1.8) | 14.3 (0.7) | 14.3 (0.7) | 0.01 | 25.8 s, 1936 m | 19.6 s, 643 m |
| endeavour5 | overworld | 3 | 7,265 | 2,436 | 19.58 | 17.28 | 19.27 / 19.24 | 48.24 / 10.17 | 139.5 | 14.3 (1.8) | 14.3 (0.7) | 14.2 (0.7) | 0.01 | still 69.4 m/s after 20 s | 4.9 s, 169 m |
| endeavour5 | space | 2 | 7,265 | 2,436 | 19.94 | 17.54 | 19.76 / 19.62 | 50.24 / 50.32 | 157.5 | 14.3 (1.8) | 14.3 (0.7) | 14.2 (0.7) | 0.00 | 12.5 s, 768 m | 10.2 s, 260 m |
| halcyon | overworld | 7 | 691 | 691 | 7.10 | 7.10 | 6.92 / 6.90 | 4.81 / 4.79 | 50.3 | 14.2 (1.8) | 14.5 (0.7) | 14.6 (0.7) | 0.00 | still 17.3 m/s after 20 s | 5.4 s, 57 m |
| halcyon | space | 9 | 691 | 691 | 7.25 | 7.24 | 7.24 / 7.22 | 4.86 / 4.84 | 57.5 | 14.3 (1.8) | 14.5 (0.7) | 14.5 (0.7) | 0.00 | 10.3 s, 245 m | 6.3 s, 66 m |
| strake (1) | overworld | 3 | 10,909 | 10,729 | 1.83 | 0.91 | 0.11 / 0.11 | 0.90 / 5.31 | 14.3 | 2.9 (5.0) | 12.4 (1.1) | 3.0 (4.4) | 0.01 | still 13.3 m/s after 20 s | 7.6 s, 30 m |
| strake (1) | space | 5 | 10,909 | 10,729 | 1.83 | 0.92 | - / 0.09 | 3.84 / 1.86 | 14.6 | 2.9 (5.0) | 12.8 (1.1) | 3.9 (4.4) | 0.01 | 16.0 s, 121 m | 8.0 s, 32 m |
| drone | overworld | 6 | 1,462 | 966 | no engines | - | - | - | - | - | - | - | - | - | - |
| drone | space | 7 | 1,462 | 966 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-tug | overworld | 2 | 326 | 155 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| tow-tug (1) | space | 5 | 326 | 155 | 8.66 | 1.41 | 0.00 / -0.00 | 0.00 / 0.00 | 22.9 | 14.3 (2.0) | 0.1 (2.0) | 0.0 | 0.00 | 15.8 s, 141 m | 13.4 s, 112 m |
| tow-drone | overworld | 1 | 168 | 67 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-drone | space | 1 | 168 | 67 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-corvette | overworld | 1 | 220 | 98 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| tow-corvette (1) | space | 3 | 220 | 98 | 1.19 | - | - / - | 0.00 / 0.00 | 12.0 | 10.3 (2.0) | 0.4 (2.2) | 0.1 | 0.00 | 13.4 s, 79 m | 16.6 s, 119 m |
| tow-bastion | overworld | 1 | 2,318 | 1,647 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-bastion | space | 1 | 2,318 | 1,647 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-endeavour | overworld | 3 | 2,519 | 2,439 | 3.93 | 0.20 | 0.74 / 0.74 | 9.99 / 9.80 | 29.5 | 14.2 (2.4) | 14.1 (0.7) | 14.0 (0.8) | 0.02 | still 19.7 m/s after 20 s | still 9.5 m/s after 20 s |
| tow-endeavour | space | 3 | 2,519 | 2,439 | 3.97 | 0.20 | 0.74 / 0.74 | 20.29 / 3.93 | 31.5 | 14.3 (2.4) | 14.2 (0.7) | 13.1 (1.0) | 0.04 | 159.6 s, 2605 m | still 12.4 m/s after 20 s |
| tow-runner-endeavour | overworld | 2 | 2,516 | 2,436 | 3.96 | 0.20 | 0.74 / 0.74 | 9.96 / 9.69 | 29.5 | 14.1 (2.4) | 14.3 (0.7) | 14.1 (0.8) | 0.01 | still 19.7 m/s after 20 s | still 9.5 m/s after 20 s |
| tow-runner-endeavour | space | 2 | 2,516 | 2,436 | 4.00 | 0.20 | 0.74 / 0.74 | 20.22 / 3.94 | 31.6 | 14.3 (2.3) | 14.4 (0.8) | 13.2 (1.0) | 0.04 | 159.1 s, 2592 m | still 12.5 m/s after 20 s |
| capture-corvette | overworld | 1 | 394 | 168 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| capture-corvette (1) | space | 4 | 394 | 168 | 4.95 | 1.10 | - / - | 0.00 / 0.00 | 7.9 | 11.1 (2.4) | 0.0 | -0.0 | 0.00 | 12.2 s, 47 m | 18.1 s, 133 m |
| capture-endeavour | overworld | 2 | 2,398 | 2,390 | 4.15 | 0.21 | 0.77 / 0.77 | 4.81 / 4.77 | 30.8 | 14.2 (2.4) | 14.3 (0.7) | 14.1 (0.8) | 0.02 | still 20.2 m/s after 20 s | still 11.1 m/s after 20 s |
| capture-endeavour | space | 2 | 2,398 | 2,390 | 4.19 | 0.21 | 0.77 / 0.76 | 4.80 / 4.09 | 33.1 | 14.3 (2.3) | 14.4 (0.8) | 13.2 (1.0) | 0.01 | 158.7 s, 2704 m | still 12.9 m/s after 20 s |
| capture-strake (1) | overworld | 2 | 10,912 | 10,732 | 1.83 | 0.91 | 0.11 / 0.11 | 0.90 / 5.26 | 14.3 | 2.9 (5.0) | 12.4 (1.1) | 3.0 (4.4) | 0.01 | still 13.2 m/s after 20 s | 7.6 s, 30 m |
| capture-strake (1) | space | 4 | 10,912 | 10,732 | 1.83 | 0.92 | 0.11 / 0.08 | 3.89 / 1.85 | 14.5 | 2.9 (5.0) | 12.8 (1.1) | 4.0 (4.4) | 0.01 | 16.0 s, 121 m | 8.0 s, 31 m |
| damage-control-resolute | overworld | 1 | 2,104 | 1,328 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| damage-control-resolute (1) | space | 5 | 2,104 | 1,328 | 5.21 | 0.00 | 0.00 / 0.00 | 0.00 / 0.00 | 41.3 | 4.5 (3.3) | 5.8 (2.7) | 0.0 | 0.00 | still 42.2 m/s after 20 s | still 63.6 m/s after 20 s |
| damage-control-raider | overworld | 1 | 11,088 | 7,418 | no engines | - | - | - | - | - | - | - | - | - | - |
| damage-control-raider | space | 2 | 11,088 | 7,418 | no engines | - | - | - | - | - | - | - | - | - | - |
| fleet-corvette | overworld | 1 | 514 | 417 | no engines | - | - | - | - | - | - | - | - | - | - |
| fleet-corvette | space | 1 | 514 | 417 | no engines | - | - | - | - | - | - | - | - | - | - |
| fleet-torpedo-boat | overworld | 1 | 520 | 425 | no engines | - | - | - | - | - | - | - | - | - | - |
| fleet-torpedo-boat | space | 1 | 520 | 425 | no engines | - | - | - | - | - | - | - | - | - | - |
| shield-stress-gunboat | overworld | 1 | 675 | 555 | no engines | - | - | - | - | - | - | - | - | - | - |
| shield-stress-gunboat | space | 1 | 675 | 555 | no engines | - | - | - | - | - | - | - | - | - | - |
| hangar-tender | overworld | 1 | 1,725 | 1,722 | no engines | - | - | - | - | - | - | - | - | - | - |
| hangar-tender | space | 1 | 1,725 | 1,722 | no engines | - | - | - | - | - | - | - | - | - | - |
| hangar-shuttle | overworld | 2 | 203 | 203 | 0.98 | 9.31 | 0.95 / 0.95 | 4.74 / 4.73 | 7.5 | 14.3 (1.8) | 14.2 (0.7) | 14.3 (0.7) | 0.00 | still 5.9 m/s after 20 s | 2.2 s, 4 m |
| hangar-shuttle | space | 2 | 203 | 203 | 0.98 | 5.83 | 0.95 / 0.95 | 4.77 / 0.93 | 7.8 | 14.3 (1.8) | 14.1 (0.8) | 13.4 (0.9) | 0.00 | 3.4 s, 9 m | 2.6 s, 5 m |
| hangar-escape-pod | overworld | 1 | 49 | 46 | no engines | - | - | - | - | - | - | - | - | - | - |
| hangar-escape-pod | space | 1 | 49 | 46 | no engines | - | - | - | - | - | - | - | - | - | - |
| horizon | overworld | 1 | 17,227 | 16,980 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| horizon (1) | space | 2 | 17,227 | 16,980 | 2.89 | 0.87 | 0.09 / 0.08 | 2.82 / 2.37 | 23.0 | 4.2 (4.4) | 12.0 (1.5) | 8.3 (2.8) | 0.04 | 26.7 s, 318 m | still 6.5 m/s after 20 s |
| bastion | overworld | 2 | 205,645 | 203,411 | 20.07 | 12.49 | 3.67 / 3.66 | 4.82 / 4.90 | 158.6 | 14.3 (2.1) | 13.6 (1.0) | 9.5 (2.2) | 0.00 | still 161.2 m/s after 20 s | 9.4 s, 279 m |
| bastion | space | 2 | 205,645 | 203,415 | 19.88 | 12.38 | 3.67 / 3.66 | 4.92 / 3.73 | 158.0 | 14.3 (2.1) | 13.7 (0.9) | 9.4 (2.2) | 0.00 | 15.8 s, 1068 m | 9.5 s, 287 m |
| thessaly (1) | overworld | 1 | 538,829 | 234,695 | 6.31 | 0.12 | 0.24 / 0.24 | 4.59 / 4.86 | 50.6 | 2.1 (5.0) | 11.5 (1.5) | 7.9 (2.8) | 0.00 | still 51.5 m/s after 20 s | still 51.4 m/s after 20 s |
| thessaly (1) | space | 1 | 538,829 | 234,695 | 6.35 | 0.12 | 0.22 / 0.20 | 4.80 / 0.15 | 50.6 | 2.1 (5.0) | 10.2 (1.6) | 4.9 (4.0) | 0.00 | still 49.0 m/s after 20 s | still 48.8 m/s after 20 s |
| concordance (1) | overworld | 2 | 471,867 | 147,271 laid | 19.85 | 1.09 | 1.32 / 1.32 | 4.86 / 4.79 | 159.0 | 6.6 (5.0) | 12.5 (1.3) | 12.4 (1.3) | 0.00 | still 161.8 m/s after 20 s | still 60.3 m/s after 20 s |
| concordance (1) | space | 2 | 471,867 | 147,271 laid | 19.97 | 1.08 | 1.32 / 1.32 | 4.83 / 2.46 | 158.8 | 9.1 (5.0) | 10.7 (1.4) | 10.9 (1.4) | 0.00 | 149.3 s, 12106 m | still 59.6 m/s after 20 s |
| aeternum | overworld | 2 | 523,316 | 166,065 laid | 20.04 | 1.96 | 1.19 / 1.04 | 4.82 / 4.87 | 158.8 | 14.1 (4.0) | 13.6 (0.9) | 12.6 (1.3) | 0.00 | still 159.8 m/s after 20 s | still 43.7 m/s after 20 s |
| aeternum (1) | space | 2 | 523,316 | 166,065 laid | 20.09 | 1.95 | 1.19 / 1.04 | 4.89 / 1.19 | 159.0 | 14.1 (4.0) | 11.8 (1.2) | 10.0 (1.4) | 0.00 | 83.4 s, 6702 m | still 43.1 m/s after 20 s |
| tempest (1) | overworld | 2 | 250,902 | 243,709 laid | 13.94 | 11.96 | 3.60 / 3.04 | 4.85 / 4.86 | 110.4 | 13.9 (4.4) | 13.3 (1.0) | 11.6 (1.5) | 0.01 | still 111.3 m/s after 20 s | 6.2 s, 139 m |
| tempest (1) | space | 2 | 250,902 | 243,709 laid | 13.90 | 11.99 | 3.55 / 3.02 | 4.86 / 3.79 | 110.6 | 14.1 (3.8) | 12.7 (1.1) | 10.0 (1.6) | 0.00 | 12.3 s, 544 m | still 3.3 m/s after 20 s |
| cosco (1) | overworld | 2 | 1,200,570 | 1,180,244 laid | 4.06 | 2.60 | 1.47 / 1.49 | 4.91 / 4.86 | 32.4 | 2.8 (5.0) | 10.9 (1.7) | 8.1 (3.6) | 0.00 | still 32.6 m/s after 20 s | 6.8 s, 52 m |
| cosco (1) | space | 2 | 1,200,570 | 1,180,244 laid | 4.05 | 2.60 | 1.47 / 1.49 | 3.01 / 0.80 | 32.2 | 4.4 (5.0) | 10.2 (1.7) | - | 0.00 | 14.0 s, 216 m | 9.3 s, 64 m |

## How often each ship was flown

| In the overworld | In space | Ships |
|---|---|---|
| 7 | 9 | `halcyon` |
| 6 | 7 | `endeavour`, `drone` |
| 3 | 5 | `strake` |
| 3 | 4 | `endeavour4` |
| 3 | 3 | `endeavour2`, `endeavour3`, `tow-endeavour` |
| 3 | 2 | `endeavour5` |
| 2 | 5 | `tow-tug` |
| 2 | 4 | `capture-strake` |
| 2 | 2 | `tow-runner-endeavour`, `capture-endeavour`, `hangar-shuttle`, `bastion`, `concordance`, `aeternum`, `tempest`, `cosco` |
| 1 | 5 | `damage-control-resolute`: she does not lift off, so in the overworld she is only weighed. So are the next three |
| 1 | 4 | `capture-corvette` |
| 1 | 3 | `tow-corvette` |
| 1 | 2 | `horizon`. `damage-control-raider`, which has no engines |
| **1** | **1** | `thessaly` |
| 1 | 1 | `tow-drone`, `tow-bastion`, `fleet-corvette`, `fleet-torpedo-boat`, `shield-stress-gunboat`, `hangar-tender`, `hangar-escape-pod`: they have no engines |

A hull without engines and a hull that does not lift off are weighed and counted, and nothing else. Those numbers come
from her blocks, not from flying, and every repeat so far gave the same ones, so one flight is enough for them.

The Thessaly is the only ship whose flying rests on one flight. What she is allowed comes from the other ships that do
not keep level, without the few that never tumble twice alike. How far she leans after a roll in the overworld is `too
scattered to tell`. The comparison says so: `MATCH thessaly: ..., and the baseline flew her once`.

How far one new flight may be from the baseline before it counts as different, in the middle of the ships of each kind,
and for the ship allowed the most:

| Measurement | keep level, flown 2 times | 3 or 4 times | 6 times or more | tumble (1), flown once | tumble (1), flown 2 to 5 times |
|---|---|---|---|---|---|
| acceleration ahead | 3% (to 4%) | 3% (to 5%) | 2% | 3% | 3% (to 181%) |
| speed after 8 s ahead | 2% (to 7%) | 2% (to 7%) | 2% | 7% (to 11%) | 2% (to 20%) |
| acceleration astern | 3% (to 10%) | 10% | 6% (to 10%) | 17% | 2% (to 50%) |
| acceleration up | 7% (to 8%) | 6% (to 12%) | 6% (to 7%) | 7% (to 8%) | 7% (to 60%) |
| yaw rate | 2% (to 3%) | 2% | 2% | 9% | 3% (to 42%) |
| pitch rate | 9% (to 10%) | 9% (to 13%) | 9% (to 11%) | 11% (to 12%) | 10%, or anything |
| roll rate | 9% (to 13%) | 9% (to 10%) | 9% (to 11%) | 10% (to 11%) | 9%, or anything |
| distance of an All Stop | 5% (to 11%) | 4% (to 6%) | 4% (to 5%) | - | 5% (to 63%) |
| time of an Emergency Stop | 23% (to 29%) | 21% (to 24%) | 19% (to 27%) | - | 18% (to 54%) |
| distance of an Emergency Stop | 22% (to 26%) | 15% (to 24%) | 16% (to 17%) | - | 18% (to 31%) |
| how soon a push acts, over all of them | 0.04 s (to 0.05) | 0.03 s (to 0.06) | 0.03 s | 0.05 s (to 0.06) | 0.04 s (to 0.09) |
| drag of the air | 0.05 | 0.16 (to 0.41) | 0.05 | 0.10 | 0.05 (to 0.15) |

The worst of the last column are the Tug and the two corvettes, which tumble so far that they hardly repeat themselves,
and turn by almost nothing.

## Which ships

- **Built by `/voidcraftdev ship spawn <name>`**: `endeavour`, `endeavour2` to `endeavour5`, `halcyon`, `strake`,
  `drone`, `horizon`, `bastion`, `thessaly`, `concordance`, `aeternum`, `tempest`.
- **Built only by a scenario**: `tow-*`, `capture-*`, `damage-control-*`, `fleet-*`, `shield-stress-*` and `hangar-*`,
  named after the scenario that builds them. The scenario is staged, her blocks are copied with `/voidcraftdev ship
  copy`, the scenario is stopped at once, and the copy is flown. So nobody else is at her helm. A copy has her blocks
  and nothing her crew had set, so she is given the same cap on her warp cores and the same vertical mode as the
  original: without the cap, the cores of a hull that has only standard ones overheat and shut down (#241). One that had
  already shut down by then is restarted, and she flies only once all of them run. `tow-runner-endeavour` is the
  Endeavour a tow casts as its runner, which has plating where her shields were.
- **`cosco`** is built only by `scenario sandbox ship cosco`. She is flown where that scenario built her.

These are the same hulls, so they have no recording of their own:

| Hull | Same as |
|---|---|
| the Resolute of `dogfight`, the Warden of `ambush` | `damage-control-resolute` |
| the raiders of `dogfight` and `ambush` | `damage-control-raider` |
| the six chairs of `halcyon-flight` and `halcyon-flight-2`, the pilot's ship of `solo` | `halcyon` |
| the stress target of `capture` and `shield-stress` | `tow-bastion` |
| the Tender of `capture` | `hangar-tender` |
| the Endeavours and Strakes of a match | `endeavour`, `strake` |

The Resolute and her raider are not taken from `dogfight`, because it builds the raider only once the Resolute has flown
and come to rest. In `voidcraft:space` she never does: after the opening burn she coasts on, and the scenario fails.

A raider's, corvette's and gunboat's mounts are laid at the height of the ship she fights, so another arena can move a
few of their blocks. `scenario scaleprobe` builds a dead mass to measure the server with, and
`/voidcraftdev ship spawnfixture` a test plate; neither is a ship to fly, so neither is recorded.

## What is flown

Each ship is spawned fresh in a flat overworld and in `voidcraft:space`, lifted 60 m clear of her pad and brought to
rest. Then she is told, through `/voidcraftdev helm`, to:

1. hold still for 6 s;
2. yaw each way for 6 s, and pitch and roll each way for 5 s, with 5 s of All Stop after each;
3. go to port, to starboard and astern for 4 s each, up for 3 s with 16 s of All Stop, and down for 3 s with 10 s;
4. go ahead for 8 s, then All Stop for 20 s;
5. go ahead for 4 s, then Emergency Stop for 20 s.

Before each push every ship on the server is told Emergency Stop until her velocity changes by less than 0.02 m/s in
2 s, or for 200 s at most. Nearly every push starts from a standstill then. 29 of the 882 kept here did not, because
the brakes of a few hulls leave them moving for longer than that, or for good. In space the Thessaly went to port at 51
m/s and to starboard at 19, the Resolute began her second push ahead at 42, the Cosco her sideways pushes at 9 to 11,
and the Endeavours II and V went astern at 4 to 9. They do so in every flight, so the numbers still compare; the speed
at the end of such a push holds what she began it with.

In space the wait after step 4 goes on with All Stop, so a ship that brakes slowly there still gets a time and a
distance. In the air All Stop holds her height and lets her coast, by design, so there the recording says how fast she
still was after 20 s.

Some hulls have nothing to stop a turn with, or are turned by their own thrust, and are never level again after their
first order. Such a ship is set upright and still where she is, with `/vs teleport`, before each push or turn. That is
how she would begin it fresh from her pad. The table marks her with (1), and the recording names the pushes
(`set_level_for`). It is never done to a ship that leans less than 15 degrees and turns slower than 3 degrees a second,
unless she had to be set level earlier in the same flight. Such a ship may hang over or rock under her brakes, another
way each time, so she is set level before a push from 3 degrees or 1 degree a second on: a Strake rocked by 10 degrees
in one flight of four and began her climb that way. (Until 26 December 08:40 UTC that second limit was not there.)

In the overworld a ship that has sunk below 51 m is lifted again first, to 320 m, and never begins a push below 272 m
from then on: a Strake loses 200 m to one turn and to being stopped after it. The recordings made before 23 December
04:30 UTC were lifted to 180 m.

The height does make a difference. The air gets thinner higher up: at 300 m it has 38% of its density at sea level, and
the fast Endeavours climb there in one push. So the air's drag on her is measured from how she coasts
(`forward.all_stop_drag`), and what she does ahead and astern, her stops included, is given for the air at sea level.
How high she was when she went ahead is in the recording (`heights`). Sideways, up and down her drag is not known, so
nothing is corrected there: `up.speed` and `up.all_stop_*` of a ship that climbs 200 m in one push scatter more than the
rest, and are allowed more.

Being stopped can also go wrong. A Strake still rolling when she is told Emergency Stop is never brought level by it:
she rocks from side to side, and falls 300 m in half a minute. A ship that has lost half her height that way is set
upright where she is at once, and the recording names the pushes it was done after (`set_level_for`).

A flight in which the server says the ship hit something, the ground included, is refused. So is one in the overworld in
which she was ever 60 m lower than she began, because the server does not report every touch, and one of a hull that had
lost a block before it was flown.

`/voidcraftdev inspect flight` is read about ten times a second for the whole flight. Time is the ship's own physics
steps of 1/60 s, not the clock on the wall.

| Measurement | How it is worked out |
|---|---|
| `mass`, `blocks` | Valkyrien Skies' mass from `inspect flight`; `/voidcraftdev lint`'s block count, her assembler plate included. The Ship API does not count a hull of more than 512 sections, so for those it is what her builder says it laid (`blocks_counted` is false, "laid" in the table) |
| `answers_helm` | 1 when the allocator found an engine it could use at any time in the flight. A hull that has none is weighed and counted, and nothing else |
| `lifts_off` | 1 when Up took her clear of her pad. In the overworld a ship that stays on it is weighed and counted, and nothing else: her engines would only drag her over the ground |
| `keeps_level` | 1 when she came to every push and turn leaning less than 15 degrees and turning slower than 3 degrees a second, without being set level. A ship that is just at that limit differs in it from flight to flight, so it is not compared in a dimension where she began something differently, which is named |
| `engines` | the least number of engines the Helm could use at any time. It was the same in every flight of a ship. A flight in which fewer than 80% of the engines she held still with were left to her is refused |
| `hover.drift`, `hover.speed`, `hover.lean`, `hover.turning` | how far she moves in the last 3 s of the 6 s she is told to hold still; how fast she moves, how far she leans and how fast she turns at the end of them |
| `*.acceleration` | straight-line fit of the speed along the way she was pushed, 0.5 s to 3.0 s after the order. Up and down: the most she gains in any 1.5 s, because she reaches the speed she is held to before the 3 s are over |
| `*.speed`, `forward.acceleration_at_end` | speed when the push ends; what she still gains in the last 1.5 s of the 8 s |
| `*.delay`, `helm.delay` | seconds from the order until it acts: where the steepest 1.5 s of the push, drawn back as a straight line, meet the speed she began with. `helm.delay` is the mean of all seven pushes, which shows a single server tick |
| `*.aside`, `*.rise` | the way she is thrown off to the side and up or down, as an angle to the way she was told to go. A push that gains less than 5 m/s counts as 5, so that the weak ones say nothing wild |
| `*.all_stop_*`, `forward.emergency_stop_*` | braking fitted 0.5 s to 3.0 s after the order; time and distance until she is under 0.5 m/s along the way she was pushed (in space the Endeavour's brakes leave her creeping at up to 0.32 m/s for good); speed left when the leg ends |
| `forward.all_stop_drag` | the air's drag on her bow as she coasts, for the air at sea level, in thousandths of a metre: at 100 m/s, 1 takes 10 m/s off her each second. In the overworld only |
| `forward.*_climb`, `forward.*_aside` | how far she climbs and goes to the side while she stops |
| `yaw_*.rate`, `pitch_*.rate`, `roll_*.rate` | yaw: mean of the last second. Pitch and roll: the fastest she turned on the way to the angle the Helm holds |
| `yaw_*.moved` | how far the turn took her from where she would have coasted to: a ship that turns about another point swings round it |
| `*.time_to_rate`, `*.held_angle` | first time at 90% of that rate; mean angle over the last second |
| `*.all_stop_lean`, `*.all_stop_rate` | how far she leans and how fast she turns 5 s after All Stop ended the turn |

There is no level speed limit in today's flight controller. A held key asks for 20 m/s² ahead, astern or sideways until
it is let go, and only the air slows her. Up and Down ask for up to 50 m/s². The strong hulls reach those requests and
the others give what their engines have. So the recordings hold the speed after 8 s and the acceleration she still had,
not a top speed. Vertical flight does have a limit, and each recording keeps it as `inspect flight` printed it (`helm`:
throttle lever, power split, vertical mode, climb limit). Two recordings made with the Helm set differently are not
compared.

## When two recordings differ

For each measurement, each ship and each dimension, the most of these three is allowed:

1. what matters: 2% of the value. A smaller difference in how a ship flies is not worth a finding;
2. the least amount that matters for that kind of number, for the ones that are small or should be nothing: 0.02 m/s²
   and 0.2 m/s; 0.05 s for one delay and 0.02 s for the mean of them; 2 degrees off her course, 0.02 m/s of drift in
   the hover, 1 degree of lean (`KINDS` in `scripts/ship_flight.py` has them all);
3. what the flights cannot tell apart: `t x scatter x sqrt(1 / flights here + 1 / flights there) + what a sample cannot
   show`.

Mass, blocks, engines and the yes or no answers have only the third, which is next to nothing.

- **Every single flight** of the new recording is judged like this as well as their mean, with what is allowed for one
  flight. So one that is 10% too strong does not hide one that is 10% too weak: `(... allowed 0.080 in flight 1 of 2)`.
- **`scatter`** is a standard deviation: the ship's own repeats, or the repeats of all the ships that keep level taken
  together, whichever is wider. It is a share of the value, except for what should be near nothing. The others' is used
  because two repeats can agree by luck.
- A ship that scatters more than three times as much in one number as all the others does so by herself, so she is left
  out of what is lent to ships that repeat well. A ship that does not keep level never flies quite the same way twice,
  so she is left out as well and has her own. If she was flown only once, she has that of the ships like her where it is
  wider, and there too the ones that scatter more than three times as much as all the others are left out.
- The square root makes that the scatter of the difference between two means. The `tolerance` in a recording is for as
  many flights on the other side as it has itself.
- **`t`** is Student's factor for one number in 30,000. It grows when the scatter rests on few servers: 4.2 standard
  deviations if it were known exactly, 5.0 from 28 pairs of servers, 7.2 from 10, 42 from 3. Ships on one server are
  not repeats of their own, because whatever its timing did, it did to all of them. So `fleet_freedom` counts servers,
  not ships, and each recording names its servers (`boots`).
- What a sample cannot show is the last digit `inspect flight` prints, or one physics step for a time.

### How often an unchanged ship DIFFERS

More often than that factor says, because a ship differs more between evenings than between two servers of one evening,
and some of them do one of two things. Measured by taking the flights of one server out of this folder and judging them
by the rest, for every ship and server:

- with two flights or more left to judge by, **12 of 69** comparisons said `DIFFERS`, ten of them for one to three of a
  ship's 80 to 180 numbers. The other two are the first flights of the Endeavours II and IV, flown lower than the rest;
- with one flight left, 9 of 29. Four of those are the Cosco, which rolls another way each time; the others are the
  Horizon, the Endeavour V and the runner of `tow`.

So a ship with one or two numbers just outside is flown again before anybody looks for a cause: `--runs 1 2`. A changed
ship differs again in the same numbers.

### What it finds

Measured by changing the samples of the 76 flights of the 23 hulls that fly here, and judging each by this folder as one
new flight. Unchanged, all 76 match.

| Change | Found in | Not seen in |
|---|---|---|
| no turn at all; turns at half or 90% of the rate; she leans 2 degrees or turns 1 degree a second when told nothing; every push goes 3 degrees off its course; she drifts at 0.05 m/s in the hover; she turns about a point 20 m away; the engines act two ticks later | all 76 | - |
| 3% less push ahead | 64 | the Tug and the two corvettes |
| one tick later | 56 | the Tug, the corvettes, the Resolute, the Endeavour IV, the Tempest, the Thessaly |
| one tick sooner | 27 | about two flights in three |
| she turns about a point 5 m away | 57 | hulls that turn slowly: the Strakes, the Cosco, the Resolute, the Horizon, the Thessaly |
| 10% less lift | 59 | the four that have no lift at all |
| 5% less lift | 49 | those, the Strakes, the Endeavours II and V |
| 3% less lift | 40 | those, and some flights of three more |
| no drag, or half of it | 46 | the hulls the air does not slow today, or that do not lift off |
| she drifts at 0.02 m/s in the hover | none | that is what is allowed |

When the repeats of a measurement scatter so much that even twice the value would pass, or ten times what matters for
one that should be near nothing, the comparison says `too scattered to tell` and names it. A baseline where that is true
of most of what scatters is refused, so a recording of one or two ships cannot be used as a baseline by itself: record
them again and compare them with this folder.

The amounts that matter are typed in. Everything else is worked out again from the values whenever a recording is read,
and a recording whose tolerance does not follow from its values is refused. So is one with a wrong unit, a missing
number, a single flight when no other ship's repeats say how much its numbers scatter, samples cut short, or another
programme: the samples and the recording both say which orders were flown. A measurement that only some repeats could
make, such as the time to stop of a ship that stopped once, and a yes that was once a no, are listed under
`unrepeatable` and not compared; the comparison names them (`the baseline's own flights do not agree on: ...`).
Something the baseline did every time and the other recording only sometimes is a difference.

A turn or a push is compared only when she began it alike on both sides: a turn within 1.5 degrees of pitch and roll and
2 degrees a second, a push within 2.5 degrees and 2 degrees a second. Each recording says how she did (`begun`). A turn
follows 5 s after the one before was stopped, and some ships still swing back then. The recorder may have to lift or set
level another ship on the server first, and then she begins half a second or half a minute later, somewhere else in her
swing. The comparison names it: `begun differently, so not compared: space roll_right, space up`. That may hide no more
than two of her 26 turns and pushes: of the 2,470 of all honest pairs of flights 35 were begun differently. With more
there is no `MATCH`: the comparison says `UNUSABLE`, names them, and she has to be flown again.
How she hangs, turns and slides while she is told nothing is compared by itself (`hover.lean`, `hover.turning`,
`hover.speed`), so a ship that leans does not pass by it. Repeats begun differently are `unrepeatable`.

A ship this folder has in only one dimension is never judged: the comparison says `UNUSABLE` and why.

## Limits

- Flown on Linux (4 shared cores, 16 GB, JDK 17), headless, with nobody aboard. Not flown on Windows, on the reference
  server or with a player at the helm.
- The orders are the Helm's own maneuvers at 100% lever and an even power split. The Halcyon's fighter flight and its
  mouse modes, the autopilot, tow, warp and planet crossings have their own harnesses and are not covered here.
- Each ship flies one at a time in the sense that nothing pushes her: no collision, no water, no towing, no damage.
- Several ships share one server, 1,500 m apart, so these numbers say nothing about server load. A server holds six
  spawned ships at most, so a group in both dimensions may need two servers.
- A ship that cannot lift herself clear of her pad has no flight numbers in the overworld. The table says which.
- Hulls that cannot lift off stay at the height of their pads in `voidcraft:space` too. The Tug and the corvette of
  `tow` tumble so far that some of their flights there hit something and were refused.
- The Thessaly brakes at 0.12 m/s², so she waits the whole 200 s after most pushes and needs a server and 25 minutes for
  each dimension.
- What the two corvettes do to port and to starboard in space, the one of `tow` astern, and the Strake to port, is not
  judged. The flights before 26 December 09:00 UTC began those pushes leaning, each another way; the later ones begin
  them level.
- How the standard Endeavours roll to starboard in space is judged only when they begin that roll as they did here. The
  Endeavour's own is recorded out of the swing back from port, at 7 degrees a second. From rest she reaches 13.
- The height of a ship going up or sideways is not corrected for, so the lift of the Endeavours II, IV and V in the
  overworld is judged loosely: IV reached 119 m/s going up from one height and 67 from another. In space it is not.
- A single server tick more or less between an order and the engines shows in most ships, not in all. Two show in all.
- `lint` counts 203,411 blocks on the Bastion in the overworld and 203,415 in space, both times she was flown, at the
  same mass. Nobody has looked for the four blocks yet.
- No recording for ships that players build themselves, for vessels an operator declares (the default pack has none), or
  for `ship copy` of another hull.
