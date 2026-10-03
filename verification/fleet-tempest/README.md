# `scenario fleet ship tempest`: live check

`capture.sh` runs a real development client with its integrated server and films it. It copies
`FleetTempestTour.java.txt` into the client source tree for the run and takes it out again. It also raises
Valkyrien Skies' ship load distance to 640 m for the run, as `verification/uss-tempest/` does, and puts the
config back. It is [`../fleet-cosco/`](../fleet-cosco/README.md) with the Tempest's name; the harness types
only what a player types:

1. `scenario fleet ship tempest 8`. The Tempest is built as `scenario sandbox` builds her, eight corvettes
   are laid on her, and the player is put at her main bridge's Tactical console. The fleet stages.
2. Three staged frames: `01-bridge-staged`, `02-corvette-on-her-bow`, `03-fleet-staged`.
3. `scenario fleet start`, then the same three views while the corvettes fire: `04-bridge-under-fire`,
   `05-corvette-firing`, `06-fleet-under-fire`.

```
FLEET_TEMPEST_COUNT=8 FLEET_TEMPEST_RENDER=12 verification/fleet-tempest/capture.sh [out-dir]   # JDK 17, Xvfb, ffmpeg
```

`FLEET_TEMPEST_COUNT` is the corvettes (1 to 8, default 3), `FLEET_TEMPEST_RENDER` the client's render and
simulation distance in chunks (default 24 and 8), `FLEET_TEMPEST_HEAP` the client JVM's `-Xmx` (default 4G;
the Cosco's fleet needs 7G). Do not run Gradle in the same tree while it runs, and check `git status`
afterwards: the harness and its bootstrap line must be gone.

The script decides 21 checks from the server's chat replies and the harness's own `FLEETTOUR` lines: she
was built; her buses were split; each corvette's station was announced; the briefing names her corvettes;
the player was put on her Tactical console; the client saw all nine ships; nothing fired before the start
and the start opened fire; her shields were full before it and took hits after it; the fleet went ACTIVE;
six frames and a video exist. It also prints the setup time by scenario step, every server tick's time by
phase (setup, staged, firing) and the server's Java Flight Recording, and it counts the ticks over a second.

**What it does not prove.** It does not fight the battle to its end (`FleetCoscoIntegrationTest` covers
the build and the corvettes' fire in process, over both hulls). It is one client: the integrated server
shares four CPUs with a software renderer (llvmpipe), so the tick times below are what a player on this
VM would see, not what a dedicated server costs. They are the same harness, VM and settings as the
Cosco's runs and are comparable with them and with nothing else.

## Runs

**2026-10-03, eight corvettes, 21/21 in both.** Heap: the client JVM (it runs the integrated server) was
started with `-Xmx4G`. JFR's `GCHeapSummary` events put the most heap in use at any collection at 1.02 GB in the
24-chunk run and 1.01 GB in the 12-chunk run. That is the heap at a collection, not a sampled peak, so a
transient between collections is not in it.

| Run | Setup | Rest wait | Staged p50 / p95 | Firing p50 / p95 | Longest setup tick |
|---|---|---|---|---|---|
| Render distance 24, simulation 8 (the default) | 168 s | at rest after 14.7 s | 95.8 / 171.4 ms | 89.8 / 152.9 ms | 1.9 s |
| Render distance 12 (the Cosco's recorded setting) | 211 s | **still moving after 90 s** | 33.2 / 55.6 ms | 30.6 / 50.4 ms | 1.3 s |

- The 24-chunk run's ticks are slow because the client's software renderer, drawing twice the chunks, takes
  the CPUs the integrated server shares: every tick is over 50 ms. It says nothing about the Tempest's cost.
  The render-12 row is the one to compare.
- **The rest wait ran out in the render-12 run.** The Tempest slides on her packed-ice drydock pylons after
  Valkyrien Skies lets her go, and in that run she was still creeping after 90 s, so the scenario went
  on with her pose as it was. The run still passed all 21 checks, because the corvettes' stations and the
  Tactical console are placed from her pose when they are placed. The two runs' rest times (14.7 s here, 27.3 s
  in the client tour, a 90 s timeout in the run above) are the spread; `docs/uss-tempest.md` ("Her rest pose")
  records what was tried.
- Her box's floor (the lowest corner of the box this client draws for her) read 23.7 m lower at the end of
  the first run than at its start, and 14.4 m lower in the second. The box of a tilted hull is taller than
  the box of a level one, and frame `05-corvette-firing` shows her pitched on her pylons; the harness
  does not log her pitch, so this is the box's reading and not a measured angle.
- The Cosco's fleet runs on the same VM and harness, the same day, are in
  [`docs/uss-tempest.md`](../../docs/uss-tempest.md) beside these.
