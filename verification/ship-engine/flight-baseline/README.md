# How every ship flies today

Recordings of every ship a player can spawn or cast, flown on a real headless dedicated server with Valkyrien Skies
2.4.11. Voidcraft's own ship engine has to fly each of them the same way. `scripts/ship-flight-compare.py` decides
that from numbers, so nobody has to judge it by feel.

One file a ship: `<ship>.json`. The samples it was worked out from are in `raw/`. The commit, the `modules/` tree that
was flown and the SHA-256 of every raw file are in the recording.

## Commands

```bash
# Record what is not recorded yet: three ships in both dimensions on each server, two runs of each. Slow: about
# twelve minutes a server, so give --boots or --ships to do it in parts. It goes on from what raw/ already holds.
python3 scripts/ship-flight-baseline.py fly
# One ship, or fewer servers at a time.
python3 scripts/ship-flight-baseline.py fly --ships endeavour halcyon --boots 1
# Hulls of a few hundred blocks: up to six on a server, a dimension at a time, because it holds six ships.
python3 scripts/ship-flight-baseline.py fly --ships tow-tug tow-drone tow-corvette --together 6 --heap 4G
# Hulls of 140,000 blocks and more: alone, with a larger heap. The Cosco wants 6G and a server for each dimension.
python3 scripts/ship-flight-baseline.py fly --ships bastion concordance aeternum tempest --together 1 --heap 5G
# The Endeavours II, IV and V reach 150 m/s. Three of them in both dimensions filled a 4 GB heap: fly them alone too.
python3 scripts/ship-flight-baseline.py fly --ships endeavour2 endeavour4 endeavour5 --together 1 --heap 4G
# Work the recordings out again from raw/, and print the table below.
python3 scripts/ship-flight-baseline.py write
python3 scripts/ship-flight-baseline.py table

# Record the new engine somewhere else, then compare: MATCH, or everything that differs.
python3 scripts/ship-flight-baseline.py fly --out build/ship-flight/new
python3 scripts/ship-flight-baseline.py write --out build/ship-flight/new
python3 scripts/ship-flight-compare.py verification/ship-engine/flight-baseline build/ship-flight/new
# One new flight of each ship is enough for that: its scatter is then taken from this folder.
python3 scripts/ship-flight-baseline.py fly --out build/ship-flight/new --runs 1
python3 scripts/ship-flight-baseline.py write --out build/ship-flight/new \
  --scatter verification/ship-engine/flight-baseline

# The tests, which `./gradlew build` runs as checkShipFlightBaseline.
python3 -m unittest scripts/test_ship_flight.py
```

The recorder starts its server with `-Dvoidcraft.environment=off`. The stars' heat and radiation
([ADR-0180](../../../docs/decisions/0180-environmental-simulation-engine.md)) came after these flights were flown, and
a star that shuts a ship's systems down is not how she flies. A recording to compare with these needs the same switch,
which `fly` always gives.

All flights kept here were flown on one `modules/` tree, `74a55050`, from before that change was merged. The Endeavour,
the Halcyon, the drone and the Strake were flown once more after the merge (tree `7bef9214`, one server for each
dimension), with the same switch, and compared with their recordings:

```
MATCH endeavour: 118 measurements; begun differently, so not compared: space roll_right
MATCH halcyon: 124 measurements
MATCH drone: 6 measurements
MATCH strake: 124 measurements, 5 too scattered to tell: ...
```

The first comparison of the Endeavour said `DIFFERS`, for that one roll. The Strake beside her had been set level first,
so hers began 0.6 s late. That is why turns begun differently are no longer compared; see
[below](#when-two-recordings-differ).

The recorder needs JDK 17, Python 3.10 or later and one earlier online Gradle run of `runServer` in the checkout,
because it starts Gradle with `--offline`. Run nothing else on the machine meanwhile. The Helm decides once a server
tick, so a server that falls behind is a different pilot: a push is only good when the server kept 18 to 22 ticks for
each second of the ship's own physics and no more than half a second went by without a sample. A push that was spoilt is
broken off and flown again from a standstill once the server has caught up, for at most 15 minutes a server, and the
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
| endeavour | overworld | 5 | 2,516 | 2,436 | 3.94 | 0.20 | 0.74 / 0.74 | 10.03 / 9.79 | 29.5 | 14.1 (2.3) | 14.5 (0.7) | 14.4 (0.8) | 0.01 | still 19.7 m/s after 20 s | still 9.3 m/s after 20 s |
| endeavour | space | 5 | 2,516 | 2,436 | 3.98 | 0.20 | 0.74 / 0.74 | 20.42 / 3.95 | 31.5 | 14.3 (2.3) | 14.6 (0.8) | 13.4 (1.0) | 0.04 | 159.4 s, 2604 m | still 12.2 m/s after 20 s |
| endeavour2 | overworld | 1 | 2,516 | 2,436 | 19.05 | 3.15 | 11.27 / 11.18 | 39.73 / 10.95 | 114.2 | 14.2 (1.8) | 14.4 (0.7) | 14.5 (0.7) | 0.00 | still 22.9 m/s after 20 s | 17.0 s, 540 m |
| endeavour2 | space | 1 | 2,516 | 2,436 | 19.94 | 3.16 | 11.84 / 11.75 | 48.42 / 50.58 | 155.0 | 14.3 (1.8) | 14.5 (0.8) | 14.5 (0.7) | 0.01 | 50.8 s, 3912 m | still 21.7 m/s after 20 s |
| endeavour3 | overworld | 2 | 2,516 | 2,436 | 3.96 | 0.20 | 0.74 / 0.74 | 9.95 / 9.75 | 29.5 | 14.1 (2.4) | 14.3 (0.7) | 14.2 (0.8) | 0.01 | still 19.7 m/s after 20 s | still 9.5 m/s after 20 s |
| endeavour3 | space | 2 | 2,516 | 2,436 | 3.99 | 0.20 | 0.74 / 0.74 | 20.40 / 3.96 | 31.6 | 14.3 (2.4) | 14.4 (0.8) | 13.2 (1.0) | 0.02 | 159.2 s, 2598 m | still 12.3 m/s after 20 s |
| endeavour4 | overworld | 1 | 4,663 | 2,436 | 19.45 | 6.78 | 19.04 / 18.98 | 47.13 / 11.12 | 128.2 | 14.2 (1.8) | 14.5 (0.7) | 14.5 (0.7) | 0.00 | still 46.8 m/s after 20 s | 9.8 s, 361 m |
| endeavour4 (1) | space | 2 | 4,663 | 2,436 | 19.98 | 6.85 | 19.17 / 19.90 | 50.51 / 50.59 | 159.1 | 14.3 (1.8) | 14.5 (0.8) | 14.5 (0.7) | 0.01 | 25.8 s, 1930 m | 19.5 s, 640 m |
| endeavour5 | overworld | 2 | 7,265 | 2,436 | 19.57 | 17.30 | 19.21 / 19.11 | 48.16 / 10.21 | 138.8 | 14.3 (1.8) | 14.3 (0.7) | 14.2 (0.7) | 0.01 | still 67.6 m/s after 20 s | 5.0 s, 170 m |
| endeavour5 | space | 2 | 7,265 | 2,436 | 19.94 | 17.54 | 19.76 / 19.62 | 50.24 / 50.32 | 157.5 | 14.3 (1.8) | 14.3 (0.7) | 14.2 (0.7) | 0.00 | 12.5 s, 768 m | 10.2 s, 260 m |
| halcyon | overworld | 5 | 691 | 691 | 7.10 | 7.10 | 6.91 / 6.89 | 4.83 / 4.81 | 50.3 | 14.2 (1.8) | 14.6 (0.7) | 14.7 (0.7) | 0.00 | still 17.3 m/s after 20 s | 5.4 s, 57 m |
| halcyon | space | 5 | 691 | 691 | 7.25 | 7.24 | 7.23 / 7.21 | 4.90 / 4.88 | 57.4 | 14.3 (1.8) | 14.7 (0.7) | 14.8 (0.7) | 0.00 | 10.3 s, 245 m | 6.2 s, 66 m |
| strake (1) | overworld | 2 | 10,909 | 10,729 | 1.83 | 0.91 | 0.11 / 0.11 | 0.90 / 5.29 | 14.3 | 2.9 (5.0) | 12.4 (1.1) | 3.0 (4.4) | 0.01 | still 13.3 m/s after 20 s | 7.6 s, 30 m |
| strake (1) | space | 2 | 10,909 | 10,729 | 1.84 | 0.92 | 0.10 / 0.10 | 3.84 / 1.87 | 14.5 | 2.9 (5.0) | 12.9 (1.1) | 3.9 (4.4) | 0.01 | 16.0 s, 121 m | 8.1 s, 32 m |
| drone | overworld | 5 | 1,462 | 966 | no engines | - | - | - | - | - | - | - | - | - | - |
| drone | space | 5 | 1,462 | 966 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-tug | overworld | 1 | 326 | 155 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| tow-tug (1) | space | 1 | 326 | 155 | 8.27 | 1.46 | -0.00 / 0.00 | 0.00 / 0.00 | 23.3 | 14.3 (2.0) | 0.1 (2.0) | 0.0 | 0.00 | 15.9 s, 149 m | 13.4 s, 114 m |
| tow-drone | overworld | 1 | 168 | 67 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-drone | space | 1 | 168 | 67 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-corvette | overworld | 1 | 220 | 98 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| tow-corvette (1) | space | 2 | 220 | 98 | 1.01 | 1.95 | -0.00 / 0.00 | 0.00 / 0.00 | 11.8 | 10.3 (2.0) | 0.4 (2.2) | 0.1 (0.0) | 0.00 | 13.3 s, 79 m | 16.5 s, 118 m |
| tow-bastion | overworld | 1 | 2,318 | 1,647 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-bastion | space | 1 | 2,318 | 1,647 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-endeavour | overworld | 1 | 2,519 | 2,439 | 3.93 | 0.20 | 0.74 / 0.74 | 10.00 / 9.86 | 29.5 | 14.2 (2.4) | 14.2 (0.7) | 14.1 (0.8) | 0.03 | still 19.7 m/s after 20 s | still 9.6 m/s after 20 s |
| tow-endeavour | space | 1 | 2,519 | 2,439 | 3.99 | 0.20 | 0.74 / 0.74 | 20.24 / 3.93 | 31.6 | 14.3 (2.4) | 14.3 (0.8) | 13.2 (1.0) | 0.04 | 159.2 s, 2594 m | still 12.6 m/s after 20 s |
| tow-runner-endeavour | overworld | 2 | 2,516 | 2,436 | 3.96 | 0.20 | 0.74 / 0.74 | 9.96 / 9.69 | 29.5 | 14.1 (2.4) | 14.3 (0.7) | 14.1 (0.8) | 0.01 | still 19.7 m/s after 20 s | still 9.5 m/s after 20 s |
| tow-runner-endeavour | space | 2 | 2,516 | 2,436 | 4.00 | 0.20 | 0.74 / 0.74 | 20.22 / 3.94 | 31.6 | 14.3 (2.3) | 14.4 (0.8) | 13.2 (1.0) | 0.04 | 159.1 s, 2592 m | still 12.5 m/s after 20 s |
| capture-corvette | overworld | 1 | 394 | 168 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| capture-corvette (1) | space | 2 | 394 | 168 | 4.92 | 1.14 | 0.00 / 0.00 | 0.00 / 0.00 | 8.0 | 11.1 (2.4) | 0.0 | -0.0 | 0.00 | 12.0 s, 46 m | 18.3 s, 137 m |
| capture-endeavour | overworld | 2 | 2,398 | 2,390 | 4.15 | 0.21 | 0.77 / 0.77 | 4.81 / 4.77 | 30.8 | 14.2 (2.4) | 14.3 (0.7) | 14.1 (0.8) | 0.02 | still 20.2 m/s after 20 s | still 11.1 m/s after 20 s |
| capture-endeavour | space | 2 | 2,398 | 2,390 | 4.19 | 0.21 | 0.77 / 0.76 | 4.80 / 4.09 | 33.1 | 14.3 (2.3) | 14.4 (0.8) | 13.2 (1.0) | 0.01 | 158.7 s, 2704 m | still 12.9 m/s after 20 s |
| capture-strake (1) | overworld | 2 | 10,912 | 10,732 | 1.83 | 0.91 | 0.11 / 0.11 | 0.90 / 5.26 | 14.3 | 2.9 (5.0) | 12.4 (1.1) | 3.0 (4.4) | 0.01 | still 13.2 m/s after 20 s | 7.6 s, 30 m |
| capture-strake (1) | space | 2 | 10,912 | 10,732 | 1.83 | 0.92 | 0.10 / 0.09 | 3.82 / 1.85 | 14.6 | 2.9 (5.0) | 12.8 (1.1) | 4.0 (4.4) | 0.01 | 15.9 s, 120 m | 8.0 s, 31 m |
| damage-control-resolute | overworld | 1 | 2,104 | 1,328 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| damage-control-resolute (1) | space | 2 | 2,104 | 1,328 | 5.20 | 0.00 | 0.00 / 0.00 | 0.00 / 0.00 | 41.4 | 4.5 (3.3) | 5.8 (2.7) | 0.0 | 0.00 | still 42.3 m/s after 20 s | still 63.8 m/s after 20 s |
| damage-control-raider | overworld | 1 | 11,088 | 7,418 | no engines | - | - | - | - | - | - | - | - | - | - |
| damage-control-raider | space | 1 | 11,088 | 7,418 | no engines | - | - | - | - | - | - | - | - | - | - |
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

| Flown | Ships |
|---|---|
| five times in both dimensions | `endeavour`, `halcyon`, `drone` |
| twice in both | `endeavour3`, `endeavour5`, `strake`, `tow-runner-endeavour`, `capture-endeavour`, `capture-strake`, `hangar-shuttle`, `bastion`, `concordance`, `aeternum`, `tempest`, `cosco` |
| twice in space, once in the overworld | `endeavour4`, `tow-corvette`, `capture-corvette`, `damage-control-resolute`, `horizon` |
| **once in both** | `endeavour2`, `tow-tug`, `tow-endeavour`, `thessaly` |
| once in both, and she has no engines | `tow-drone`, `tow-bastion`, `damage-control-raider`, `fleet-corvette`, `fleet-torpedo-boat`, `shield-stress-gunboat`, `hangar-tender`, `hangar-escape-pod` |

One flight says how she flew that day, not how much it would scatter. What is allowed for it comes from the other ships:
the scatter of all the ships flown more than once, taken together. That rests on the recorder and the machine being the
same for every ship, and it is wider for one flight than for five, by the square root in the formula below. Three things
follow for judging a ship flown once:

- A difference is real only as far as she scatters like the ships flown more often. A small one near the limit is a
  reason to fly her again, not proof.
- The comparison says it in words: `MATCH endeavour2: 122 measurements, ..., and the baseline flew her once`.
- The ships marked (1) scatter more than the rest, because they tumble. One flown once is given the scatter of the other
  marked ships that were flown more often in that dimension, where that is wider. In the overworld that hardly matters:
  the Thessaly is judged there to 4% of her acceleration ahead. In space it does. The two corvettes hardly repeat
  themselves there, so the Thessaly and the Tug are allowed 56% on the acceleration ahead and 11% on the speed after
  8 s, and 8 or 9 of the numbers of each say `too scattered to tell`.

How far another recording with as many flights may be from the baseline before it counts as different, in the middle of
the ships of each kind:

| Measurement | keep level, flown 1 time | keep level, flown 2 times | keep level, flown 5 times | tumble (1), flown 1 time | tumble (1), flown 2 times |
|---|---|---|---|---|---|
| forward acceleration | 4% | 3% | 2% | 56% | 3% |
| speed after 8 s ahead | 6% | 4% | 2% | 11% | 3% |
| reverse acceleration | 4% | 3% | 2% | 43% | 3% |
| up acceleration | 23% | 16% | 10% | 22% | 16% |
| yaw rate | 2% | 1% | 0% | 20% | 1% |
| pitch rate | 7% | 5% | 3% | 87% | 5% |
| roll rate | 7% | 5% | 3% | 18% | 4% |
| time of an Emergency Stop | 12% | 12% | 8% | 41% | 15% |
| distance of an Emergency Stop | 30% | 24% | 17% | 46% | 26% |

So a comparison finds a wrong thrust, mass or turn rate long before a wrong stopping distance.

A hull without engines and a hull that does not lift off are weighed and counted, and nothing else. Those numbers come
from her blocks, not from flying, and every repeat so far gave the same ones, so one flight is enough for them.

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
2 s, or for 200 s at most, so that every push starts from a standstill. In space the wait after step 4 goes on with All
Stop, so a ship that brakes slowly there still gets a time and a distance. In the air All Stop holds her height and lets
her coast, by design, so there the recording says how fast she still was after 20 s.

Some hulls have nothing to stop a turn with, or are turned by their own thrust, and are never level again after their
first order. Such a ship is set upright and still where she is, with `/vs teleport`, before each push or turn. That is
how she would begin it fresh from her pad. The table marks her with (1), and the recording names the pushes
(`set_level_for`). It is never done to a ship that leans less than 15 degrees and turns slower than 3 degrees a second.
In the overworld a ship that has sunk below 51 m is lifted again first, to 320 m, and never begins a push below 272 m
from then on: a Strake loses 200 m to one turn and to being stopped after it. The recordings made before 23 December
04:30 UTC were lifted to 180 m. The height makes no difference to what is measured, because a push is short.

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
| `keeps_level` | 1 when she came to every push and turn leaning less than 15 degrees and turning slower than 3 degrees a second, without being set level |
| `hover.drift`, `hover.speed`, `hover.lean`, `hover.turning` | how far she moves in the 6 s she is told to hold still; how fast she moves, how far she leans and how fast she turns at the end of them |
| `*.acceleration` | straight-line fit of the speed along the way she was pushed, 0.5 s to 3.0 s after the order |
| `*.speed`, `forward.acceleration_at_end` | speed when the push ends; what she still gains in the last 1.5 s of the 8 s |
| `*.all_stop_*`, `forward.emergency_stop_*` | braking fitted 0.5 s to 3.0 s after the order; time and distance until she is under 0.5 m/s along the way she was pushed (in space the Endeavour's brakes leave her creeping at up to 0.32 m/s for good); speed left when the leg ends |
| `yaw_*.rate`, `pitch_*.rate`, `roll_*.rate` | yaw: mean of the last second. Pitch and roll: the fastest she turned on the way to the angle the Helm holds |
| `*.time_to_rate`, `*.held_angle` | first time at 90% of that rate; mean angle over the last second |
| `*.all_stop_lean`, `*.all_stop_rate` | how far she leans and how fast she turns 5 s after All Stop ended the turn |

There is no level speed limit in today's flight controller. A held key asks for 20 m/s² ahead, astern or sideways until
it is let go, and only the air slows her. Up and Down ask for up to 50 m/s². The strong hulls reach those requests and
the others give what their engines have. So the recordings hold the speed after 8 s and the acceleration she still had,
not a top speed. Vertical flight does have a limit, and each recording keeps it as `inspect flight` printed it (`helm`:
throttle lever, power split, vertical mode, climb limit). Two recordings made with the Helm set differently are not
compared.

## When two recordings differ

For each measurement, each ship and each dimension:

```
allowed = t x scatter x sqrt(1 / flights here + 1 / flights there) + what a sample cannot show
```

- `scatter` is a standard deviation: the ship's own repeats, or the whole fleet's repeats of that measurement in that
  dimension taken together, whichever is wider. It is a share of the value, except for drift and speed left, which
  should be near nothing and scatter by an amount. The fleet's is used because two repeats can agree by luck. A ship
  that does not keep level never flies quite the same way twice, so she is left out of it and has her own. If she was
  flown only once, she has that of the other ships like her where it is wider than the fleet's.
- The square root makes that the scatter of the difference between two means. The `tolerance` in a recording is for as
  many flights on the other side as it has itself.
- `t` is Student's factor. It allows one honest number in 30,000 to be called different, which is one false alarm in ten
  comparisons of the whole fleet's 3,000 numbers. It grows when the scatter rests on few servers: 4.2 standard
  deviations if it were known exactly, 5.0 from 28 pairs of servers, 7.2 from 10, 42 from 3. Ships on one server are
  not repeats of their own, because whatever its timing did, it did to all of them. So `fleet_freedom` counts servers,
  not ships, and each recording names its servers (`boots`).
- What a sample cannot show is the last digit `inspect flight` prints, or one physics step for a time.

When the repeats of a measurement scatter so much that even twice the value would pass, the comparison says `too
scattered to tell` and names it. A baseline where that is true of most of what scatters is refused, so a recording of
one or two ships cannot be used as a baseline by itself: record them again and compare them with this folder.

No tolerance is typed in anywhere. They are worked out again from the values whenever a recording is read, and a
recording whose tolerance does not follow from its values is refused. So is one with a wrong unit, a missing number,
a single flight when no other ship's repeats say how much its numbers scatter, or samples cut short. A measurement that
only some repeats could make, such as the time to stop of a ship that stopped once, and a yes that was once a no, are
listed under `unrepeatable` and not compared. Something the baseline did every time and the other recording only
sometimes is a difference.

A turn is compared only when she began it alike on both sides, within 1.5 degrees of pitch and roll and 2 degrees a
second; each recording says how she did (`begun`). A turn follows 5 s after the one before was stopped, and some ships
still swing back then. The recorder may have to lift or set level another ship on the server first, and then she begins
half a second or half a minute later, somewhere else in her swing. The comparison names such a turn: `begun differently,
so not compared: space roll_right`. That may hide no more than two of her turns: of 414 turns of honest pairs only four
were begun differently, never more than two of one ship. With more there is no `MATCH`: the comparison says `UNUSABLE`
and names the turns. How she hangs, turns and slides while she is told nothing is compared by itself (`hover.lean`,
`hover.turning`, `hover.speed`). Repeats begun differently are `unrepeatable`.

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
- Hulls that cannot lift off stay at the height of their pads in `voidcraft:space` too. The Tug tumbles so far that one
  of her two flights there hit something and was refused.
- The Thessaly brakes at 0.12 m/s², so she waits the whole 200 s after most pushes and needs a server and 25 minutes for
  each dimension.
- How the standard Endeavours roll to starboard in space is judged only when they begin that roll as they did here. The
  Endeavour's own is recorded out of the swing back from port, at 7 degrees a second. From rest she reaches 13.
- `lint` counts 203,411 blocks on the Bastion in the overworld and 203,415 in space, both times she was flown, at the
  same mass. Nobody has looked for the four blocks yet.
- No recording for ships that players build themselves, for vessels an operator declares (the default pack has none), or
  for `ship copy` of another hull.
