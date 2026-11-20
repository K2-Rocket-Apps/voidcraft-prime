# Solo craft on a dedicated server (plan Phase 11a, ADR-0133)

`scripts/solo-skirmish-measure.sh <2-6>` measures what N Halcyon-class solo craft cost a headless dedicated server
before any Solo Skirmish match code exists. For each run:

- **Setup:** the time for each spawn and the total.
- **Tick windows:** p50, p95, p99 and max for build (staging), idle, inspect, fire, fly and despawn, with the ticks
  over a second.
- **Fire:** how many fire commands the pipeline APPLIED.
- **GC:** G1 pauses, placed in the window they fell in.
- **Heap:** the peak.

It prints ADR-0133's gates as MET or NOT MET. They are **decided only on the R710 and in a real-client run**, and
per-observer bandwidth needs a client, so neither run here decides anything.

The later R710 measurements, including a real client, uncapped GPU frames and per-observer payloads, are in
[`r710/`](r710/README.md). Several gates were not met; ADR-0133 remains Proposed.

## Runs on this container, 2026-10-14 (not the reference server)

Both runs used the script's defaults at `da0e4a9`, with summaries regenerated after the fire-count fix: 4 CPUs, 15 GB,
JDK 17.0.20.1, -Xmx4G, and a load average of about 2.5 to 3.4 from other work on the machine.

| Hulls | Setup | build max | idle p95 | fire p95 | fly p95 | Ticks over 1 s | Fire commands APPLIED | Heap peak |
|---|---|---|---|---|---|---|---|---|
| 2 | 5.1 s | 635 ms | 15.8 ms | 21.9 ms | 14.5 ms | 0 | 68 of 284 | 1.5 GB |
| 4 | 9.2 s | 674 ms | 28.6 ms | 42.3 ms | 32.4 ms | 0 | 128 of 280 | 1.4 GB |

- The full summaries are `summary-2-halcyons.txt` and `summary-4-halcyons.txt`.
- Every gate printed MET.
- Fire commands that did not apply were refused for capacitor charge (`INSUFFICIENT_RESOURCE`) or an array not ready
  (`COMPONENT_UNAVAILABLE`): the ships fired as fast as their arrays allow.
- From 2 to 4 hulls, the steady-state tick roughly doubled (idle p95 15.8 to 28.6 ms, fire p95 21.9 to 42.3 ms). At
  4 hulls the fire window's p95 is within 8 ms of the 50 ms gate on this host.

## What these runs are not

- **Not the reference server.** This is a shared 4-CPU container under other load, and the gates are decided on the
  R710. Run it there with `SKIRMISH_OUT` and `SKIRMISH_GRADLE_OPTS=--offline`, as `scripts/space-content-r710-run.sh`
  does its own.
- **Not a match:**
  - The ships stand on the overworld's ground, not in `voidcraft:space`.
  - Setup is sequential developer spawns, not ADR-0120 D6's `MatchRuntime` staging.
  - The windows are minutes long; the gate asks for a 15-minute match.
  - Nobody flies them: the fire window is developer fire commands along each array's facing, and the fly window is
    one forward burn.
- **No client**, so no per-observer bandwidth.
- **At most 6 hulls:** `ShipSpawnService.MAX_SPAWNED`. The plan's 8-hull run needs that cap raised or the match
  runtime itself.
