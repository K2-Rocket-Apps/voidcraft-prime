# Issue #319 independent review and verification

Base: `20e1ce2bf4ac74d0b0863e1e85d1a475beee2fbc` (`origin/develop`).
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
python3 scripts/match-results-smoke.py --out build/reports/match-results-integrated
```

The full build passed in 8m 37s: 8,351 tests, zero failures and errors, plus all formatting,
architecture source/bytecode, selected-pin, asset and committed runtime-evidence gates. It includes
the fleet callback measurement in [ledger-cost.md](ledger-cost.md).

The live runner passed all 31 checks: a production dedicated server without developer commands, two
real participant clients receiving the same UUID and projection SHA-256, an archive containing both
participants, and clean actual-font/framebuffer audits. Every maximum-roster table and selected detail
was visited at 320×240 and 640×360 GUI sizes: 64 actors, four ships, eight roles and five weapon families.
The run reset naturally to IDLE, preserving frozen totals, then persisted 10 reset ticks and shut down
cleanly. See [the report](evidence/report.txt), [client audit](evidence/client-witness.txt), compressed
logs and [captures](evidence/captures/client-a-results.png).

The live match is a time-limit draw and does not claim live kill attribution. Production damage-chain
conservation with two human actors and an AI, kill/assist/repair/destruction attribution, and every
abort/failure/shutdown record path are exercised separately by the in-process tests. The #319 change does not
modify dependency pins, lockfiles, other issues' runtime evidence or the unrelated nested checkout.

## Final develop integration

The root agent found a participant-name fallback that disclosed an offline UUID. The regression
failed before correction and passed with cached profile names and the neutral "Crew member" label.
The same GPT-6.1 Sol reviewer checked that fix and the integration with Issue #315, finding no
remaining material defect. Both arena cleanup and results archive ledgers remain separate.
An arena-eligibility regression failed before correction and then passed: the final report shows
`OUT_OF_BOUNDS` while physical combat status remains operational, with no fabricated kill, disable
or damage totals. Its public cause reveals no arena coordinates. ADR-0125 supersedes the draft
number occupied by Issue #315.

The integrated full build above and fresh two-client run satisfy the final reviewer's execution
conditions. The focused integration command also passed all 17 tests and formatting:

```powershell
.\gradlew.bat :test --tests '*MatchResultsLifecycleTest' --tests '*MatchArenaIntegrationTest' --tests '*MatchCommandsTest' checkFormat
```
