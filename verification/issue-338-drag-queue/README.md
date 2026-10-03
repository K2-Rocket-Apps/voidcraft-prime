# Issue #338: the disabled drag controller's block-change queue

Evidence for [ADR-0082 Amendment 2](../../docs/decisions/0082-capital-hulls-fly-without-valkyrien-skies-aerodynamics.md).
The numbers and what they decided are in [`docs/uss-tempest.md`](../../docs/uss-tempest.md) ("The disabled
controller's queue"); this directory holds the harness that produced the one figure no server run can: what it
costs the physics thread to turn a capital hull's controller back on to empty its queue.

| File | What it is |
|---|---|
| `DrainCost.java.txt` | The harness. It builds the real pinned controller, feeds it the USS Tempest's 243,707 blocks as block-change events, and calls the controller's own `physTick` the way the physics thread does, in five phases (its header comment says which). Not part of the mod; not compiled by the build. |
| `drain-cost.sh` | Compiles it against the pinned core jars in the Gradle cache and the project's own classes, and runs it. Takes minutes (phase C alone is one physics step of minutes). `HEAVY_LOCK=<file>` holds a lock file for the run, for a machine shared with other measurements. |
| `evidence/drain-cost-run-1.txt`, `evidence/drain-cost-run-2.txt` | The recorded output of the two runs in the Tempest table, 2026-10-03. The second names its host; the first ran the same harness before the header line was added. |

What it proves, and what it does not. It runs the controller's own bytecode, so the cost of draining a backlog
(a scan of the face sets per event) and of the walk after it are the pinned release's, and they grow with the
hull. The physics body and level are stubs, every block is a full cube, and there is one thread and no engine,
so the figures are the controller's work alone and two runs on one VM; the live server runs in `docs/uss-tempest.md`
are what the engine does around it. It does not exercise the drain this issue ships, which never enables the
controller: that is `VsCapitalDragRealControllerTest` (the real controller, in a build) and the soak runs of
`scripts/capital-hull-server-compare.sh` with `CAPITAL_SOAK_CYCLES` (a real server).
