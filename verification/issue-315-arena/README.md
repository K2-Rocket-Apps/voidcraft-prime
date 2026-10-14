# Issue #315: the fixed match arena, live

The evidence for [ADR-0124](../../docs/decisions/0124-fixed-match-arena-reset-and-crash-sweep.md), taken with
`scripts/arena-crash-recovery-smoke.sh` on 2026-10-13 in the development container (Linux, OpenJDK 17, a shared
4-core cloud VM, a dedicated server with no client). These are not the reference server's numbers: #326 and #473 own
those.

| File | What it holds |
|---|---|
| `crash-recover-judge.txt` | The judge's PASS/FAIL lines for the `crash` and `recover` boots (`ARENA_PHASES=crash,recover`): 30 of 30, and the save's size after every one of ten matches. |
| `crash-recover-key-lines.txt` | The lines the judge reads: both turns, the forced chunks before the kill, the crash sweep's summary, the entity guard removing both crew stand-ins, each reset's "verified clean", and every shipyard purge. |
| `fly-judge.txt` | The judge's lines for the `fly` boot (`ARENA_PHASES=fly`, developer flag): 12 of 12, on the code before the second review's purge fixes (floor division of a claim's x, the blending cache's monitor, the live-claim guard), none of which touches flight, bounds or the #294 run; `crash` and `recover` were re-run on the final code. |
| `fly-key-lines.txt` | Endeavour A1 leaving a 193 × 129 × 385 m volume and being counted out; the live match's whole-tick percentiles and chunk counts; the #294 re-run's poses. |

## What was found on the way, and fixed

- **The turn never happened** (first live run). `/vs teleport`'s angle triples parse only in parentheses, so the
  command never ran and every match failed at staging with side B 180° off. Sent from a console source it would also
  have moved the ship to the overworld (seen in an experiment: she fell). Fixed in `VsTestShipFixture.turn`. The
  independent review found it at the same time.
- **The save grew 16.5 MB a match** (11.5 MB to 177 MB over ten matches): every deleted ship's shipyard region files,
  which Valkyrien Skies never reuses. The owner asked for them to be deleted. The first purge still left 5.9 MB a
  match, because a chunk in Minecraft's unload queue is saved after it leaves the loaded maps and wrote the deleted
  file again; the purge now waits for the unload queue too. After that, the save grew 8 KB and then 0 to 38 bytes a
  match, and the 22 deleted ships' purges reclaimed 173 MB.
- **The Helm climbs in zero gravity** (not this issue's): hover asks for one gravity of lift in `voidcraft:space` too, so
  a ship flown level climbs. Suggested as its own task. #294 was therefore re-run in the overworld, where it happened.

## The numbers

- **Save growth:** `0:4596778, 1:7648566, 2:7656836, 3:7656872, 4..10: 7656879 to 7656888` bytes (the final code; the run before the review's D7 fixes measured the same to within 90 bytes). Match 1's 3 MB is
  the arena's world chunks, saved once.
- **Live match, 40 s, nobody flying:** whole server tick p50 10.34 ms, p95 17.64 ms, max 43.38 ms, 0 over 50 ms;
  16 forced chunks (each Endeavour's shipyard extent, 8 apiece); 5,768 chunks loaded in `voidcraft:space` by the
  ships' own residency tickets.
- **Crash sweep:** 2 ships deleted, 16 forced chunks released, 14 per-ship record files removed before any store
  loaded them, 2 crew stand-ins removed by the entity guard as their chunk loaded (the control stand survived).
- **#294 re-run (overworld, an Endeavour from `ship spawn`):** flown 400 m out of every forced chunk, held at rest by
  All Stop (0.01 m in 5 s), then 400 m under Forward in 12 s.
