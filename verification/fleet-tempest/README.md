# `scenario fleet ship tempest`: live check

`capture.sh` runs a real development client with its integrated server and films it. It copies
`FleetTempestTour.java.txt` into the client source tree for the run and takes it out again. It also raises
Valkyrien Skies' ship load distance to 400 m for the run, as `verification/uss-tempest/` does, and puts the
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

## Last run

**2026-10-03, final code, eight corvettes, render distance 12, 21/21.** Heap: the client JVM (it runs the
integrated server) was started with `-Xmx4G`. JFR's `GCHeapSummary` events put the most heap in use at any
collection at 978 MB. That is the heap at a collection, not a sampled peak, so a transient between collections
is not in it.

| Setup | Rest wait | Staged p50 / p95 | Firing p50 / p95 | Staged ticks over 50 ms | Firing ticks over 50 ms | Longest setup tick |
|---|---|---|---|---|---|---|
| 69 s | at rest after 4.3 s | 29.6 / 52.9 ms | 27.6 / 46.3 ms | 69 of 1,132 | 73 of 2,406 | 1.6 s |

- The Cosco on the same harness, VM and settings (`verification/fleet-cosco/`, the same day) staged at
  35.4 / 59.7 ms and fired at 35.2 / 60.5 ms with a 192 s setup, in the one of three runs that was not slow;
  the other two ran about three times slower on identical code and are in `docs/uss-tempest.md` beside this
  one. The dedicated-server table there is the clean measure of what a hull costs; this run is what a player
  with a software renderer sees, where eight shielded corvettes and the renderer are most of the tick.
- Her box's floor (the lowest corner of the box this client draws for her) read 4.9 m lower at the end than
  at its start (-59.0 first, -65.5 lowest, -63.9 last). The box of a tilted hull is taller than the box of a
  level one, and the harness does not log her pitch, so this is the box's reading and not a measured angle.
- Earlier runs, on the narrow drydock base she had before ADR-0102 D9, passed 21/21 as well but showed her
  slow to settle: at render distance 24 she was at rest after 14.7 s, and at 12 the rest wait ran out at 90 s
  and the scenario went on with her pose as it was. The wider base settled her at once in this run, which is
  why those rows are gone from this table; `docs/uss-tempest.md` ("Her rest pose") records what was tried.
- At render distance 24 (the script's default) every tick is over 50 ms because the software renderer, drawing
  twice the chunks, takes the CPUs the integrated server shares. Use 12 to compare.
