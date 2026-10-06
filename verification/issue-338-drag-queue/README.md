# Issue #338: the disabled drag controller's block-change queue

Evidence for [ADR-0082 Amendment 2](../../docs/decisions/0082-capital-hulls-fly-without-valkyrien-skies-aerodynamics.md).
The numbers and what they decided are in [`docs/uss-tempest.md`](../../docs/uss-tempest.md) ("The disabled
controller's queue"). This directory holds the harnesses that produce what a build cannot: what it costs the physics
thread to turn a capital hull's controller back on to empty its queue, whether the server thread's drain can race the
engine's own physics step, and where the engine's physics thread sits around the moment the adapter disables the
controller on a live server. The live soak itself is `scripts/capital-hull-server-compare.sh` with
`CAPITAL_SOAK_CYCLES`; its raw outputs are under `evidence/soak/`.

| File | What it is |
|---|---|
| `DrainCost.java.txt`, `drain-cost.sh` | The re-enable cost. It builds the real pinned controller, feeds it the USS Tempest's 243,707 blocks as block-change events, and calls the controller's own `physTick` the way the physics thread does, in five phases (its header comment says which). Not part of the mod; not compiled by the build. Takes minutes (phase C alone is one physics step of minutes). |
| `DrainRace.java.txt`, `drain-race.sh` | The race the review found. A real second thread runs the pinned controller's real `physTick` seven times, the first step having begun while the controller was enabled, and the server thread switches the controller off and drains it. Two arms, the same trials: UNGATED is the first design (a drain straight after the switch-off, commit `fcf64c8`) and GATED is `VsCapitalDragState` as shipped. `GATED` must read `npe=0` on every line. |
| `mutate.py` | The mutation check of the adapter's drain: 33 one-line changes to the drain, the gate, the property, the shape detector and the wiring, each run against the package's tests, restored after. Its results, and the tests that failed for each, are `evidence/mutations.txt`. |
| `physics-thread-in-phystick.py` | Reads one soak run's `server.log` and `server.jfr` and reports the physics thread's Java execution samples from 30 s before the adapter disabled the controller to the end of the idle window, how many were inside the pinned controller's `physTick`, and the longest unbroken span inside it. It is the reader behind every "physics thread inside `physTick`" figure in `docs/uss-tempest.md`. |
| `evidence/drain-cost-run-1.txt`, `-2.txt` | The recorded output of the two re-enable runs, 2026-10-03. The second names its host; the first ran the same harness before the header line was added. |
| `evidence/drain-race.txt` | The recorded output of `drain-race.sh` on the final code. |
| `evidence/mutations.txt` | Every mutation of the adapter's drain that was tried, whether the tests killed it, and which tests failed. |
| `evidence/soak/<run>/` | For each live soak run (`m30` and `m31` are the two live mutation runs of `evidence/mutations.txt`; `smoke` is the 4-cycle check of the script): `run.txt` (what was run, when, at which commit, the load average), `summary.txt` (the script's own report), `queue-samples.txt` (the raw `jcmd`/`jstat` rows each sample was made from), `state.txt` (the script's window and marker timestamps), `physics-thread.txt` (the reader's output). `log-excerpt.txt` (the log lines about the adapter's switch-off and drain, the engine's physics warnings and crashes, and the window markers). The full server log and the 13 MB flight recording are not kept. |

Every script here takes `HEAVY_LOCK=<file>` and then holds that lock file (`flock`) for the run, for a machine that
several measurements share; unset, none takes any lock.

What they prove, and what they do not. `DrainCost` runs the controller's own bytecode, so the cost of draining a
backlog (a scan of the face sets per event) and of the walk after it are the pinned release's, and they grow with the
hull. Its physics body and level are stubs, every block is a full cube, and there is one thread and no engine, so the
figures are the controller's work alone and two runs on one VM. `DrainRace` is a race, so its UNGATED counts
(different on each run: 16 to 57 of 200 in the runs made) show that the harness can see the failure, not a rate; its
GATED zero is 500 trials a run of the real controller, not a proof. Neither exercises the drain this issue ships
against a live engine: that is `VsCapitalDragRealControllerTest` (the real controller, in a build) and the soak runs
of `scripts/capital-hull-server-compare.sh` with `CAPITAL_SOAK_CYCLES` (a real server, 829,440 block changes on the
Tempest and 276,480 on the Cosco, minutes and not days).
