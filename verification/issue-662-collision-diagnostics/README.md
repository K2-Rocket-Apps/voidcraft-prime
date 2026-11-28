# Collision diagnostics verification

Issue #662 adds a bounded, server-side view of the landed A2/A3/A4 stages. The in-process fixtures exercise the
opening solve, duplicate and refused witnesses, per-ship history, counter reset, a final commit and retirement,
permission revocation, and a full Bug Recorder ZIP. `scripts/collision-range-smoke.sh a4-ground` also compares the
real range's episode ledger to `inspect collision`; `BUG_RECORDER_COLLISION=1` makes the Bug Recorder smoke export a
ground contact and check the ZIP. Both live checks run in CI's `Collision diagnostics live` job on Linux. The ZIP
smoke co-records Helm presses on the Endeavour and a separate console-launched collision fixture; it does not prove
that those presses caused that collision. B4 #651 owns the later crash-damage chain and its causal live acceptance.

## Counter timing sample

On 2026-11-26, on Windows with an AMD Ryzen 7 8845HS (16 logical processors) and Temurin 17.0.20.1,
`gradlew.bat :voidcraft-domain:test --tests dev.voidcraft.domain.collision.CollisionStatisticsCostTest` used 64
resting contacts per tick, 200 warm-up ticks and 400 paired measurements, alternating the order of the two paths:

| Path | p50 | p95 |
|---|---:|---:|
| Episode book | 0.153 ms | 0.270 ms |
| Episode book plus report counters | 0.152 ms | 0.275 ms |

This measures the incremental report-counter call in an in-process fixture, not the whole diagnostics feature, a
live server, or the reference R710. The 0.005 ms p95 difference is 0.01% of a nominal 50 ms tick; this single run
does not establish statistical detectability or a production performance guarantee. The live command reports the
measured collision and whole-tick samples for operators to inspect.
