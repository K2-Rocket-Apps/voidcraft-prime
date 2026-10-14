# Match ledger fleet callback cost

`MatchLedgerFleetCostTest` measured synchronous ledger callback cost in the existing in-process Endeavour-versus-eight-corvettes scenario. It warmed up for 200 ticks, then measured 400 live simulation ticks. The measured window contained 39 damage outcomes, 38 resolved shots, one launch, and six committed damage hits. The full live window including warmup recorded 10 committed hits, so the measurement exercised the production damage path.

The measured sum of ledger delegate callback wall time per simulation tick was p50 **0 ns**, p95 **34,800 ns**, p99 **81,200 ns**, and maximum **123,200 ns**. Per-tick allocation was p50 **0 B**, p95 **296 B**, p99 **1,048 B**, and maximum **1,384 B**, measured with `ThreadMXBean` around each ledger delegate callback. The zero p50 reflects ticks with no ledger callback.

The run used OpenJDK 17.0.20.1 on Windows 11 amd64, with 16 available processors and a 512 MiB maximum test heap. The test passed and emitted the structured source record in its JUnit XML report.

The final measurement ran as part of `.\gradlew.bat build` on 2026-10-13, after the review fixes.
To reproduce only this fixture:

```powershell
.\gradlew.bat :test --tests '*MatchLedgerFleetCostTest'
```

This is an observational measurement of callback overhead in the named fixture. It does not compare against a baseline and makes no whole-system performance improvement claim. Timing values are environment- and run-dependent; the test asserts exercised events and ledger cleanup, not fragile time thresholds.
