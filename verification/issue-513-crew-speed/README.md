# Issue #513: crew walking a fast ship's deck

`scripts/crew-speed-smoke.sh` is the live check: a dedicated server and one real development client under Xvfb.
For each hull, the client boards beside a gravity generator, then walks the deck with the movement keys (W, S, A, D,
15 ticks each, round and round). Meanwhile `/voidcraftdev helm <ship> forward` drives her through the speed ramp, and
she coasts at each speed. At the middle speed she also yaws and rolls. Last, every generator is removed under way:
that is the release that must happen. `scripts/crew-speed-judge.py` decides each hull from both logs.
`CrewSpeedWalker.java.txt` is the client harness. The script copies it in for the run and takes it out afterwards;
it is never part of the mod.

`CREW_SPEED_POSE=off` runs the same build with `-Dvoidcraft.gravity.pose=off`, which is the server's rule before
the fix. `CREW_SPEED_CLIENT=0` flies with no client, to measure the server's own cost. `CREW_SPEED_JFR=1` records
the server.

Host for every run below: the cloud container, Linux 6.18, 4 CPUs, 15 GB, OpenJDK 17.0.21. The server and the client
share those 4 CPUs, and the client renders in software. **None of this was run on the R710**, which this environment
cannot reach.

## The cause, from the live run

Before the fix, on the Endeavour, `voidcraft/gravity` logged this while the walker paced her bridge at 38.8 m/s:

```
Issue #513: gravity released CrewWalker: NO_DECK at tick 4678 from ship 4: feet (-28669952.64, 128.79, 12290053.22)
from world, world (-7992.59, 112.61, -8033.15), her speed 38.8 m/s
```

The client then re-boarded, was released again, and so on, sixteen times in seven seconds. Each release was one fling.

The server read the walker's world position back into her frame through its current transform. But the client had
placed that position through its own, older view of her, so the server found the feet her speed times the lag aft,
and off her deck. `CrewGravityUnderWayTest` reproduces the arithmetic with the fake world's real ports at 50, 100,
200 and 250 m/s. ADR-0079 Amendment 1 has the fix.

## Before the fix (`CREW_SPEED_POSE=off`), 25 / 50 / 100 / 150 m/s, 10 s of walking at each

| Hull | First release while walking | Cause |
|---|---|---|
| Endeavour | 52.2 m/s, after her turn at 50 | `NO_DECK`, from the world position |
| Strake | 59.1 m/s, ramping to 100 | `NO_DECK`, from the world position |
| Halcyon | at rest (0.0 m/s) | `NO_DECK`. The harness chose a cell in her small cockpit; see the after run |

The very first Endeavour run, before the speed ramp was fixed, released at 38.8 m/s (above).

## After the fix (`CREW_SPEED_POSE=on`)

First run, Endeavour, ramp 25 → 250 m/s, before the review's fixes:
- No release while walking at 27.2, 52.3, 100.9 (with the turn) and 152.3 m/s.
- At about 190 m/s the server was falling seconds behind (see below). The client lost the shipyard chunk under the
  walker, simulated them falling 64 blocks through her (`FELL_OFF`), and the server refused a report 478 m from the
  client's own position, 414 m allowed. The client now holds a walker in place for up to 40 ticks while that chunk
  is absent (`CHUNK_MISSING` if it does not come back).
- At 251 m/s the server's watchdog stopped it: one tick took 60 s, inside Valkyrien Skies'
  `ServerLevel.postTick`.

Results of the runs after the review's fixes are added below as they finish.

## The server's own cost at speed (`CREW_SPEED_CLIENT=0`, Endeavour, no player)

From `/voidcraftdev space stats`' whole-tick line, after 10 s of coasting at each speed:

| Speed | Ticks | p50 ms | p95 ms | max ms | over 50 ms | World chunks her residency tickets |
|---|---|---|---|---|---|---|
| 104 m/s | 1074 | 8.1 | 34.0 | 106 | 19 | 100 |
| 151 m/s | 658 | 13.7 | 53.8 | 116 | 44 | 204 |
| 202 m/s | 1200 | 31.1 | 65.6 | 177 | 200 | 396 |
| 253 m/s | 622 | 25.1 | 76.2 | 174 | 86 | 540 |

JFR (7,831 server-thread samples) puts the time in vanilla chunk churn:
- 31% `PalettedContainer.pack`, under chunk serialization: `ChunkMap.processUnloads`, `saveChunkIfNeeded`,
  `ChunkSerializer.write`.
- 18% `ServerChunkCache.tick`, with scheduling and generation (`scheduleChunkGeneration`, `getChunkRangeFuture`).
- 9% Valkyrien Skies' `ServerLevel.postTick`.

Every fresh chunk the hull sweeps through is generated and later saved on the server thread, together with vanilla's
generation ring round each ticketed chunk. A `voidcraft:space` chunk is 64 sections tall. The cost grows with her
speed times her width. Issue #513's residency change does not move it: the Endeavour was far under the cap.

Remedies are a speed limit tied to chunk readiness, or not saving untouched space chunks. Both are owner decisions,
so they are proposed as follow-up work rather than made here.
