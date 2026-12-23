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
python3 scripts/ship-flight-baseline.py fly --ships bastion thessaly concordance aeternum tempest --together 1 --heap 5G
# Work the recordings out again from raw/, and print the table below.
python3 scripts/ship-flight-baseline.py write
python3 scripts/ship-flight-baseline.py table

# Record the new engine somewhere else, then compare: MATCH, or everything that differs.
python3 scripts/ship-flight-baseline.py fly --out build/ship-flight/new
python3 scripts/ship-flight-baseline.py write --out build/ship-flight/new
python3 scripts/ship-flight-compare.py verification/ship-engine/flight-baseline build/ship-flight/new
# One new flight of each ship is enough for that: its scatter is then taken from this folder.
python3 scripts/ship-flight-baseline.py fly --out build/ship-flight/new --runs 1
python3 scripts/ship-flight-baseline.py write --out build/ship-flight/new --scatter verification/ship-engine/flight-baseline

# The tests, which `./gradlew build` runs as checkShipFlightBaseline.
python3 -m unittest scripts/test_ship_flight.py
```

The recorder starts its server with `-Dvoidcraft.environment=off`. The stars' heat and radiation
([ADR-0180](../../../docs/decisions/0180-environmental-simulation-engine.md)) came after the first flights were flown, and a
star that shuts a ship's systems down is not how she flies. A recording to compare with these needs the same switch,
which `fly` always gives.

The recorder needs JDK 17, Python 3.10 or later and one earlier online Gradle run of `runServer` in the checkout,
because it starts Gradle with `--offline`. Run nothing else on the machine meanwhile. The Helm decides once a server
tick, so a server that falls behind is a different pilot: a push is only good when the server kept 18 to 22 ticks for
each second of the ship's own physics and no more than half a second went by without a sample. A push that was spoilt is
broken off and flown again from a standstill once the server has caught up, for at most 15 minutes a server, and the
recording names it (`flown_again`). A push spoilt twice is flown by half as many ships at a time from then on: Voidcraft
keeps the world loaded three seconds ahead of every ship, and six fast hulls going one way need more new terrain than
one server makes. A hull of 100,000 blocks or more is always pushed by herself, for the same reason. A boot ends at once
when the server is gone or the machine has less than 1.5 GB of memory left. All of that is decided from the server's ticks and the times of the samples, never from how the ship
flew.

## The recordings

The mean of each ship's flights. (1): she does not keep level, so she was set upright before some of her pushes and
turns, as described below. `tumbles`: she could not be brought level for that push. `still ...` means All Stop let her
coast on.

| ship | where | flights | mass t | blocks | forward m/s^2 | reverse m/s^2 | port / starboard m/s^2 | up / down m/s^2 | m/s after 8 s | yaw deg/s (s to 90%) | pitch deg/s (s to 90%) | roll deg/s (s to 90%) | hover drift m | All Stop | Emergency Stop |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| endeavour | overworld | 5 | 2,516 | 2,436 | 3.94 | 0.20 | 0.74 / 0.74 | 9.07 / 8.81 | 29.5 | 14.1 (2.3) | 14.5 (0.7) | 14.4 (0.8) | 0.01 | still 19.8 m/s after 20 s | still 9.3 m/s after 20 s |
| endeavour | space | 5 | 2,516 | 2,436 | 3.98 | 0.20 | 0.74 / 0.74 | 20.27 / 3.91 | 31.5 | 14.3 (2.3) | 14.6 (0.8) | 13.4 (1.0) | 0.16 | 159.4 s, 2604 m | still 12.2 m/s after 20 s |
| endeavour2 | overworld | 1 | 2,516 | 2,436 | 19.23 | 3.15 | 11.27 / 11.18 | 4.04 / 8.84 | 118.5 | 14.2 (1.8) | 14.4 (0.7) | 14.5 (0.7) | 0.00 | still 24.8 m/s after 20 s | 18.8 s, 578 m |
| endeavour2 | space | 1 | 2,516 | 2,436 | 19.94 | 3.16 | 11.84 / 11.75 | 37.19 / 50.33 | 155.0 | 14.3 (1.8) | 14.5 (0.8) | 14.5 (0.7) | 0.02 | 50.8 s, 3912 m | still 21.7 m/s after 20 s |
| endeavour3 | overworld | 1 | 2,516 | 2,436 | 3.95 | 0.20 | 0.74 / 0.74 | 8.95 / 8.80 | 29.4 | 14.1 (2.3) | 14.3 (0.7) | 14.2 (0.8) | 0.01 | still 19.8 m/s after 20 s | still 9.5 m/s after 20 s |
| endeavour3 | space | 1 | 2,516 | 2,436 | 3.96 | 0.20 | 0.74 / 0.73 | 20.27 / 3.93 | 31.7 | 14.3 (2.4) | 14.4 (0.8) | 13.2 (1.0) | 0.00 | 159.6 s, 2608 m | still 12.1 m/s after 20 s |
| endeavour4 | overworld | 1 | 4,663 | 2,436 | 19.97 | 6.80 | 19.04 / 18.98 | 38.01 / 9.86 | 150.4 | 14.2 (1.8) | 14.5 (0.7) | 14.5 (0.7) | 0.00 | still 103.0 m/s after 20 s | 13.7 s, 479 m |
| endeavour4 (1) | space | 1 | 4,663 | 2,436 | 19.95 | 6.85 | 19.84 / 19.84 | 49.96 / 50.35 | 159.3 | 14.3 (1.8) | 14.5 (0.8) | 14.5 (0.7) | 0.00 | 25.7 s, 1917 m | 19.3 s, 623 m |
| endeavour5 | overworld | 1 | 7,265 | 2,436 | 19.88 | 17.39 | 19.48 / 19.38 | 31.99 / 9.78 | 148.5 | 14.3 (1.8) | 14.4 (0.7) | 14.3 (0.7) | 0.00 | still 99.6 m/s after 20 s | 7.7 s, 196 m |
| endeavour5 | space | 1 | 7,265 | 2,436 | 19.96 | 17.54 | 20.00 / 19.88 | 49.71 / 49.85 | 156.3 | 14.3 (1.8) | 14.4 (0.7) | 14.4 (0.7) | 0.00 | 12.4 s, 771 m | 9.9 s, 260 m |
| halcyon | overworld | 5 | 691 | 691 | 7.10 | 7.10 | 6.91 / 6.89 | 2.15 / 2.16 | 50.3 | 14.2 (1.8) | 14.6 (0.7) | 14.7 (0.7) | 0.00 | still 17.4 m/s after 20 s | 6.0 s, 59 m |
| halcyon | space | 5 | 691 | 691 | 7.25 | 7.24 | 7.23 / 7.21 | 2.31 / 2.29 | 57.4 | 14.3 (1.8) | 14.7 (0.7) | 14.8 (0.7) | 0.00 | 10.3 s, 245 m | 6.2 s, 66 m |
| strake (1) | overworld | 1 | 10,909 | 10,729 | 1.83 | 0.91 | 0.11 / 0.11 | 0.89 / 2.20 | 14.4 | 2.9 (5.0) | 12.4 (1.1) | 3.0 (4.4) | 0.01 | still 14.1 m/s after 20 s | 8.0 s, 32 m |
| strake (1) | space | 1 | 10,909 | 10,729 | 1.84 | 0.92 | 0.08 / 0.08 | 2.02 / 1.84 | 14.5 | 2.9 (5.0) | 13.0 (1.1) | 4.0 (4.4) | 0.02 | 15.9 s, 120 m | 8.0 s, 32 m |
| drone | overworld | 5 | 1,462 | 966 | no engines | - | - | - | - | - | - | - | - | - | - |
| drone | space | 5 | 1,462 | 966 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-tug | overworld | 1 | 326 | 155 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| tow-tug (1) | space | 1 | 326 | 155 | 8.27 | 1.46 | -0.00 / 0.00 | 0.00 / 0.00 | 23.3 | 14.3 (2.0) | 0.1 (2.0) | 0.0 | 0.00 | 15.9 s, 149 m | 13.4 s, 114 m |
| tow-drone | overworld | 1 | 168 | 67 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-drone | space | 1 | 168 | 67 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-corvette | overworld | 1 | 220 | 98 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| tow-corvette (1) | space | 1 | 220 | 98 | 0.88 | 2.07 | -0.00 / 0.00 | 0.00 / 0.00 | 11.8 | 10.3 (2.0) | 0.4 (2.2) | 0.1 (0.0) | 0.00 | 12.7 s, 71 m | 16.8 s, 122 m |
| tow-bastion | overworld | 1 | 2,318 | 1,647 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-bastion | space | 1 | 2,318 | 1,647 | no engines | - | - | - | - | - | - | - | - | - | - |
| tow-endeavour | overworld | 1 | 2,519 | 2,439 | 3.94 | 0.20 | 0.74 / 0.74 | 9.37 / 9.12 | 29.7 | 14.2 (2.4) | 14.2 (0.7) | 14.1 (0.8) | 0.05 | still 20.8 m/s after 20 s | still 9.6 m/s after 20 s |
| tow-endeavour | space | 1 | 2,519 | 2,439 | 3.99 | 0.20 | 0.74 / 0.74 | 20.24 / 3.89 | 31.6 | 14.3 (2.4) | 14.3 (0.8) | 13.2 (1.0) | 0.16 | 159.2 s, 2594 m | still 12.6 m/s after 20 s |
| tow-runner-endeavour | overworld | 1 | 2,516 | 2,436 | 3.95 | 0.20 | 0.74 / 0.74 | 9.15 / 9.01 | 29.6 | 14.1 (2.4) | 14.2 (0.7) | 14.0 (0.8) | 0.02 | still 20.1 m/s after 20 s | still 9.7 m/s after 20 s |
| tow-runner-endeavour | space | 1 | 2,516 | 2,436 | 3.98 | 0.20 | 0.74 / 0.74 | 20.27 / 3.89 | 31.6 | 14.3 (2.3) | 14.3 (0.8) | 13.2 (1.0) | 0.15 | 159.2 s, 2597 m | still 12.6 m/s after 20 s |
| capture-corvette | overworld | 1 | 394 | 168 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| capture-corvette (1) | space | 1 | 394 | 168 | 4.86 | 1.23 | 0.00 / 0.00 | 0.00 / 0.00 | 7.8 | 11.1 (2.3) | 0.0 | -0.0 | 0.00 | 11.9 s, 44 m | 18.1 s, 132 m |
| capture-endeavour | overworld | 1 | 2,398 | 2,390 | 4.16 | 0.21 | 0.77 / 0.77 | 2.24 / 2.27 | 31.5 | 14.2 (2.4) | 14.2 (0.7) | 14.0 (0.8) | 0.04 | still 23.5 m/s after 20 s | still 10.8 m/s after 20 s |
| capture-endeavour | space | 1 | 2,398 | 2,390 | 4.17 | 0.21 | 0.77 / 0.76 | 2.27 / 2.88 | 33.1 | 14.3 (2.3) | 14.3 (0.8) | 13.1 (1.0) | 0.02 | 158.3 s, 2693 m | still 12.8 m/s after 20 s |
| capture-strake (1) | overworld | 1 | 10,912 | 10,732 | 1.83 | 0.92 | 0.11 / 0.11 | 0.88 / 2.14 | 14.4 | 2.9 (5.0) | 12.4 (1.1) | 3.0 (4.4) | 0.03 | still 14.1 m/s after 20 s | 8.1 s, 32 m |
| capture-strake (1) | space | 1 | 10,912 | 10,732 | 1.84 | 0.92 | 0.08 / 0.08 | 2.32 / 1.84 | 14.5 | 2.9 (5.0) | 12.9 (1.1) | 3.9 (4.4) | 0.02 | 15.9 s, 120 m | 8.0 s, 31 m |
| damage-control-resolute | overworld | 1 | 2,104 | 1,328 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| damage-control-resolute (1) | space | 1 | 2,104 | 1,328 | 5.19 | 0.00 | 0.00 / 0.00 | 0.00 / 0.00 | 41.5 | 4.5 (3.3) | 5.8 (2.7) | 0.0 | 0.00 | still 42.3 m/s after 20 s | still 63.8 m/s after 20 s |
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
| hangar-shuttle | overworld | 2 | 203 | 203 | 0.98 | 9.49 | 0.95 / 0.95 | 2.24 / 2.20 | 7.6 | 14.3 (1.8) | 14.2 (0.7) | 14.3 (0.7) | 0.00 | still 6.6 m/s after 20 s | 2.5 s, 5 m |
| hangar-shuttle | space | 2 | 203 | 203 | 0.98 | 5.83 | 0.95 / 0.95 | 2.32 / 0.92 | 7.8 | 14.3 (1.8) | 14.1 (0.8) | 13.4 (0.9) | 0.00 | 3.4 s, 9 m | 2.6 s, 5 m |
| hangar-escape-pod | overworld | 1 | 49 | 46 | no engines | - | - | - | - | - | - | - | - | - | - |
| hangar-escape-pod | space | 1 | 49 | 46 | no engines | - | - | - | - | - | - | - | - | - | - |
| horizon | overworld | 1 | 17,227 | 16,980 | does not lift off | - | - | - | - | - | - | - | - | - | - |
| horizon (1) | space | 1 | 17,227 | 16,980 | 2.89 | 0.87 | 0.09 / 0.08 | 2.78 / 2.34 | 23.0 | 4.2 (4.1) | 12.1 (1.5) | 8.4 (2.8) | 0.07 | 26.7 s, 318 m | still 6.5 m/s after 20 s |
| bastion | overworld | 1 | 205,645 | 203,411 | 20.02 | 12.49 | 3.67 / 3.65 | 2.53 / 2.30 | 158.7 | 14.3 (2.1) | 13.5 (1.0) | 9.5 (2.2) | 0.00 | still 160.7 m/s after 20 s | 9.4 s, 277 m |
| bastion | space | 1 | 205,645 | 203,415 | 19.90 | 12.41 | 3.67 / 3.67 | 2.36 / 3.04 | 157.0 | 14.3 (2.1) | 13.6 (1.0) | 9.4 (2.2) | 0.01 | 15.8 s, 1068 m | 9.5 s, 293 m |
| thessaly (1) | overworld | 1 | 538,829 | 234,695 | 6.31 | 0.12 | 0.24 / 0.24 | 2.71 / 2.27 | 50.6 | 2.1 (5.0) | 11.5 (1.5) | 7.9 (2.8) | 0.00 | still 51.5 m/s after 20 s | still 51.4 m/s after 20 s |
| thessaly (1) | space | 1 | 538,829 | 234,695 | 6.35 | 0.12 | 0.22 / 0.20 | 2.30 / 0.15 | 50.6 | 2.1 (5.0) | 10.2 (1.6) | 4.9 (4.0) | 0.00 | still 49.0 m/s after 20 s | still 48.8 m/s after 20 s |
| concordance (1) | overworld | 1 | 471,867 | 147,271 laid | 19.90 | 1.08 | 1.32 / 1.32 | 2.33 / 2.33 | 159.0 | 6.6 (5.0) | 12.5 (1.3) | 12.4 (1.3) | 0.00 | still 162.7 m/s after 20 s | still 60.1 m/s after 20 s |
| concordance (1) | space | 1 | 471,867 | 147,271 laid | 20.01 | 1.08 | 1.32 / 1.31 | 2.19 / 2.44 | 158.9 | 9.1 (5.0) | 10.7 (1.4) | 10.9 (1.4) | 0.00 | 149.6 s, 12157 m | still 60.1 m/s after 20 s |
| aeternum | overworld | 1 | 523,316 | 166,065 laid | 20.12 | 1.96 | 1.20 / 1.03 | 2.30 / 2.25 | 158.9 | 14.1 (4.0) | 13.6 (0.9) | 12.6 (1.3) | 0.00 | still 162.0 m/s after 20 s | still 43.8 m/s after 20 s |
| aeternum (1) | space | 1 | 523,316 | 166,065 laid | 20.10 | 1.95 | 1.20 / 1.04 | 2.34 / 1.18 | 158.7 | 14.1 (4.0) | 11.8 (1.2) | 10.0 (1.4) | 0.00 | 83.5 s, 6717 m | still 43.1 m/s after 20 s |
| tempest (1) | overworld | 1 | 250,902 | 243,709 laid | 13.91 | 11.95 | 3.61 / 3.05 | 2.30 / 2.41 | 110.8 | 13.9 (4.4) | 13.2 (1.0) | 11.6 (1.5) | 0.01 | still 112.6 m/s after 20 s | 7.5 s, 146 m |
| tempest (1) | space | 1 | 250,902 | 243,709 laid | 13.91 | 12.00 | 3.54 / 3.00 | 2.29 / 3.01 | 110.8 | 14.1 (3.8) | 12.7 (1.1) | 10.0 (1.6) | 0.01 | 12.3 s, 543 m | still 3.3 m/s after 20 s |
| cosco (1) | overworld | 1 | 1,200,570 | 1,180,244 laid | 4.06 | 2.60 | 1.47 / 1.48 | 2.25 / 2.27 | 32.3 | 2.8 (5.0) | 10.9 (1.8) | 7.9 (3.4) | 0.01 | still 32.9 m/s after 20 s | 7.4 s, 55 m |
| cosco (1) | space | 1 | 1,200,570 | 1,180,244 laid | 4.05 | 2.60 | 1.47 / 1.49 | 1.35 / 0.79 | 32.3 | 4.6 (5.0) | 10.2 (1.7) | 6.7 (3.9) | 0.00 | 14.0 s, 214 m | 9.7 s, 63 m |

## How often each ship was flown

| Flown | Ships |
|---|---|
| five times in both dimensions | `endeavour`, `halcyon`, `drone` |
| twice in both | `hangar-shuttle` |
| **once in both** | `endeavour2`, `endeavour3`, `endeavour4`, `endeavour5`, `strake`, `tow-tug`, `tow-corvette`, `tow-endeavour`, `tow-runner-endeavour`, `capture-corvette`, `capture-endeavour`, `capture-strake`, `damage-control-resolute`, `horizon`, `bastion`, `thessaly`, `concordance`, `aeternum`, `tempest`, `cosco` |
| once in both, and she has no engines | `tow-drone`, `tow-bastion`, `damage-control-raider`, `fleet-corvette`, `fleet-torpedo-boat`, `shield-stress-gunboat`, `hangar-tender`, `hangar-escape-pod` |

One flight says how she flew that day, not how much it would scatter. What is allowed for it comes from the other ships:
the scatter of all the ships flown more than once, taken together. That rests on the recorder and the machine being the
same for every ship, and it is wider for one flight than for five, by the square root in the formula below. Three things
follow for judging a ship flown once:

- A difference is real only as far as she scatters like the ships flown more often. A small one near the limit is a
  reason to fly her again, not proof.
- The comparison says it in words: `MATCH bastion: 42 measurements, and the baseline flew her once`.
- The ships marked (1) scatter more than the rest, because they tumble. One flown once is given the scatter of the other
  marked ships that were flown more often in that dimension, where there are any.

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

1. hold still for 6 s (`hover.drift`);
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

Being stopped can also go wrong. A Strake still rolling when she is told Emergency Stop is never brought level by it: she
rocks from side to side, and falls 300 m in half a minute. A ship that has lost half her height that way is set upright
where she is at once, and the recording names the pushes it was done after (`set_level_for`).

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
| `*.acceleration` | straight-line fit of the speed along the way she was pushed, 0.5 s to 3.0 s after the order |
| `*.speed`, `forward.acceleration_at_end` | speed when the push ends; what she still gains in the last 1.5 s of the 8 s |
| `*.all_stop_*`, `forward.emergency_stop_*` | braking fitted 0.5 s to 3.0 s after the order; time and distance until she is under 0.5 m/s along the way she was pushed (in space the Endeavour's brakes leave her creeping at up to 0.32 m/s for good); speed left when the leg ends |
| `yaw_*.rate`, `pitch_*.rate`, `roll_*.rate` | yaw: mean of the last second. Pitch and roll: the fastest she turned on the way to the angle the Helm holds |
| `*.time_to_rate`, `*.held_angle` | first time at 90% of that rate; mean angle over the last second |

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
  flown only once, she has that of the other ships like her.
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
- No recording for ships that players build themselves, for vessels an operator declares (the default pack has none), or
  for `ship copy` of another hull.
