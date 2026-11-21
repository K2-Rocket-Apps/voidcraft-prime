# Contact episodes on the real backend (Issue #647, A4)

`COLLISION_REPEATS=1 scripts/collision-range-smoke.sh a4-ground a4-ships`, run 2026-11-21 on the development container
(Linux, JDK 17, Valkyrien Skies 2.4.11, backend as configured by the range: Krunch Classic), source at `49821cac` plus
this change. A dedicated server, the A6 range's fixtures and A2's tracker feeding `ContactEpisodeBook`; every damage
gate off, so nothing was damaged. Judged by `judge_episodes` in `scripts/collision-range-drive.py`: **16/16 PASS**
(`a4-live-judge.txt`).

| Case | What the range did | Episode | Pulses | Validated witnesses suppressed | Patches | Joules (all `GATE_OFF`) | End |
|---|---|---|---|---|---|---|---|
| `a4-ground` | hull dropped 10 m onto stone, then rested 600 ticks | `ce-1-1`, ship vs terrain | 1 | 2 | 1 | 2,840 | `CANCELLED` by the range's reset (deferred nonresident first, then retired) |
| `a4-ships` | hull rammed into a second hull at 10 m/s | `ce-1-2`, ship vs ship | 1 | 13 | 7 | 1,224,999 | `CLOSED`: separated on measured poses |

The ram is the case the issue exists for: the backend's contact was validated on 14 physics steps; without an episode
each would have been a crash. The book admitted the first, counted the other 13 as `continuing`, and closed the
episode when the hulls' anchors were seen more than 0.10 m apart on three consecutive steps. Both episodes' shards
(`ship-1.episodes`, `ship-2.episodes`) existed while they were open and were deleted when they ended; after the
reset `<world>/voidcraft/collision/` held only `generation`.

The book's largest observation took 10.98 ms, once (the first episode's first solve, cold); every other observation
printed was under 0.2 ms. The in-process cost table is in [`docs/collisions.md`](../../docs/collisions.md).

Files:

* `a4-live-judge.txt`: the PASS/FAIL lines.
* `a4-live-episodes.jsonl`: each case's episodes as `collision episodes` printed them after the impact, after the rest
  and after the reset, and the shard files present at each point.
* `a4-live-server-lines.txt`: the server log's `contact episodes` lines (the boot line and every
  `/voidcraftdev collision episodes` reply).

Not shown here: a restart. Live crash recovery with `kill -KILL` at named fault points is F2 #687's; the restart cases
are `ContactEpisodeRestartTest` in process.
