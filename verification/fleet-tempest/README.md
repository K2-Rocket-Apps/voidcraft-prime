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

The script decides 22 checks from the server's chat replies and the harness's own `FLEETTOUR` lines: she
was built; her buses were split; each corvette's station was announced; the briefing names her corvettes;
the player was put on her Tactical console; the client saw all nine ships; nothing fired before the start
and the start opened fire; her shields were full before it and took hits after it; the fleet went ACTIVE;
six frames and a video exist; and (Issue #340) her drydock clamps held her: once she was built, the floor of
the box this client draws for her moved no more than half a metre from her briefing to the end.
`FLEET_TEMPEST_CLAMP_OFF=1` starts the client with the clamps off, to reproduce the free release; that check is
the one expected to fail. It also prints the setup time by scenario step, every server tick's time by
phase (setup, staged, firing) and the server's Java Flight Recording, and it counts the ticks over a second.

**What it does not prove.** It does not fight the battle to its end (`FleetCoscoIntegrationTest` covers
the build and the corvettes' fire in process, over both hulls). It is one client: the integrated server
shares four CPUs with a software renderer (llvmpipe), so the tick times below are what a player on this
VM would see, not what a dedicated server costs. They are the same harness, VM and settings as the
Cosco's runs and are comparable with them and with nothing else.

## Last run

**2026-10-03 and 04, Issue #340's code, eight corvettes, render distance 12.** The code is
`claude/issue-340-tempest-rest-pose` as first pushed (`d25c16f`, on `e281cbb`) for the first row, and that branch merged
with #339's head for the rest; later commits change documents, one test assertion and the scripts. Heap: the client JVM (it
runs the integrated server) was started with `-Xmx4G`. No run sampled it; the previous run's JFR put the most heap in
use at any collection at 978 MB, and each run's recording is `fleet.jfr` in its output directory (not committed).

| Run | Clamps | Checks | Setup | Staged p50 / p95 | Firing p50 / p95 | Staged ticks over 50 ms | Firing ticks over 50 ms | Longest setup tick |
|---|---|---|---|---|---|---|---|---|
| 1 | on (held) | **22 of 22** | 114 s | 46.3 / 117.0 ms | 40.9 / 109.3 ms | 338 of 768 | 805 of 2,119 | 3.1 s |
| 2 | on (held) | **22 of 22** | 94 s | 130.1 / 244.9 ms | 123.6 / 200.4 ms | 328 of 328 | 841 of 841 | 2.2 s |
| merged head `d15077c`, 2026-10-06 | on (held) | **22 of 22** | 70 s | 35.5 / 64.9 ms | 36.1 / 61.9 ms | 211 of 1,090 | 383 of 2,407 | 1.9 s |
| final head (`d15077c` + #413), 2026-10-06 | on (held) | **22 of 22** | 73 s | 37.9 / 78.0 ms | 37.4 / 63.8 ms | 281 of 984 | 449 of 2,412 | 1.9 s |
| control 1 | off | 21 of 22 | 85 s | 44.0 / 89.9 ms | 38.0 / 69.7 ms | 337 of 830 | 581 of 2,395 | 2.0 s |
| control 2 | off | 21 of 22 | 88 s | 40.0 / 81.7 ms | 38.5 / 68.4 ms | 310 of 955 | 554 of 2,423 | 4.1 s |
| #337's run (its code, free release) | free | 21 of 21 | 69 s | 29.6 / 52.9 ms | 27.6 / 46.3 ms | 69 of 1,132 | 73 of 2,406 | 1.6 s |

- **On the merged head (`d15077c`, #390's clamp fixes included)** the harness ran twice, once with eight corvettes and render
  distance 12 as above (22 of 22, the row marked so) and once with the default three (**17 of 17**; the check count follows the
  corvette count). Her box's floor read -59.0 at all 35 samples in both. Each is one run on a VM that nothing else was using,
  against earlier rows on a busier one, so the timings make no claim for or against them.
- **The new check holds, and fails without the clamps.** With the clamps on (rows 1 and 2) her box's floor (the lowest
  corner of the box this client draws for her) did not move once she was built: -59.0 at all 35 samples. With them off
  (the controls, `FLEET_TEMPEST_CLAMP_OFF=1`, the one failing check in each) it read -65.2 and -65.4 at its lowest and -63.7
  and -64.1 at the end, the 4.9 m of #337's run (-65.5 lowest, -63.9 last), which a creeping hull explains; the
  harness does not log her pitch, so it is the box's reading and not a measured angle.
- **Timing: no claim either way.** The held runs were slower than the controls at p50 and p95 and in setup (114 and 94 s
  against 85 and 88 s), but run 2 ran on a visibly contended VM (every tick over 50 ms, p50 130 ms), and run 1 differs from
  the controls by 5 to 16% at p50 and 30 to 60% at p95. Four runs on a VM shared with other work, run one after another
  and not interleaved, cannot separate the clamps from the VM, and the Cosco's identical-code runs in `docs/uss-tempest.md`
  varied by a factor of three the same day. The dedicated server's idle and flying ticks were not re-measured on the
  held hull (`docs/uss-tempest.md`, "What she costs to run"). All of these are slower than #337's run, on a busier VM.
- The Cosco on the same harness, VM and settings (`verification/fleet-cosco/`, the same day as the previous run) staged at
  35.4 / 59.7 ms and fired at 35.2 / 60.5 ms with a 192 s setup, in the one of three runs that was not slow;
  the other two ran about three times slower on identical code. The dedicated-server table in `docs/uss-tempest.md`
  is the clean measure of what a hull costs; this run is what a player with a software renderer sees, where eight
  shielded corvettes and the renderer are most of the tick.
- Earlier runs, on the narrow drydock base she had before ADR-0110 D9, passed 21/21 as well but showed her
  slow to settle: at render distance 24 she was at rest after 14.7 s, and at 12 the rest wait ran out at 90 s
  (it is 60 s now) and the scenario went on with her pose as it was.
  `docs/uss-tempest.md` ("Her rest pose") records what was tried and what holds her now.
- At render distance 24 (the script's default) every tick is over 50 ms because the software renderer, drawing
  twice the chunks, takes the CPUs the integrated server shares. Use 12 to compare.
