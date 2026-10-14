# Issue #319 independent review and verification

Base: `b171e121fa388dbbd30b202e620c275639fdb84c` (`origin/develop`).
Reviewer: one separate GPT-6.1 Sol context, as requested by the repository owner.
This was a same-family review, not a cross-model review. The reviewer did not change files.

The review found four material defects, all corrected before push:

- Structural destruction preferred old equipment strikes and assumed a one-tick recount. Combat status
  now carries explicit committed destruction provenance through its bounded recount; core loss uses
  generator evidence. Tests cover delayed recount, A disabling/B finishing, environmental finishing
  damage and unrelated later weapon damage.
- Restart inspected an arbitrary archive prefix. Retention now streams all entries with bounded retained
  state. The 80-record/reduced-retention regression failed before the fix and passed afterward.
- Lazy AI names exposed server actor keys. Public fallback names now identify ship and canonical role;
  a lazy-registration regression checks that no numeric actor key appears in the name.
- Shutdown restarted an already running reset timer. It now preserves the original timestamp; a regression
  advances the authoritative clock during reset and checks the exact final duration. It failed before
  the fix, reporting zero elapsed ticks.

The same reviewer rechecked the changes and found no remaining actionable code finding. The complete
build and replacement live capture subsequently satisfied the execution conditions of that review.
A one-line pre-existing Windows portability defect in `CoscoBlockEntityBudgetTest` was also corrected:
the source scan now converts both path separators to Java package dots. Both fixture cases passed.

## Executed commands (2026-10-13, Windows 11 / OpenJDK 17.0.20.1)

```powershell
.\gradlew.bat build
python3 scripts/match-results-smoke.py --out build/reports/match-results-final
```

The full build passed in 8 min 20 s: 8,331 tests, zero failures and errors, plus all formatting,
architecture source/bytecode, selected-pin, asset and committed runtime-evidence gates. It includes
the fleet callback measurement in [ledger-cost.md](ledger-cost.md).

The live runner passed all 31 checks: a production dedicated server without developer commands, two
real participant clients receiving the same UUID and projection SHA-256, an archive containing both
participants, and clean actual-font/framebuffer audits. Every maximum-roster table and selected detail
was visited at 320×240 and 640×360 GUI sizes: 64 actors, four ships, eight roles and five weapon families.
The run reset naturally to IDLE, preserving frozen totals, then persisted two reset ticks and shut down
cleanly. See [the report](evidence/report.txt), [client audit](evidence/client-witness.txt), compressed
logs and [captures](evidence/captures/client-a-results.png).

The live match is a time-limit draw and does not claim live kill attribution. Production damage-chain
conservation with two human actors and an AI, kill/assist/repair/destruction attribution, and every
abort/failure/shutdown record path are exercised separately by the in-process tests. No changes to
dependency pins, lockfiles, runtime evidence for other issues or the unrelated nested checkout were committed.
