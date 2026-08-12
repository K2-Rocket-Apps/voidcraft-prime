# Review D — focused re-review of C-1

- **Reviewer:** Claude, Sonnet 5 model family (independent context; did not author
  ADR-0003, the harness, or the C-1 fix)
- **Date:** 2026-08-12
- **Revision reviewed:** ADR-0003 revision 3, frozen tree (see tree-freeze
  confirmation below)
- **Brief:** narrow re-review of one blocker — C-1, "B-4's new absolute-budget
  checks have zero scenario coverage" — not a fresh audit of the whole record.

## Verdict

**APPROVED — 0 qualifying blockers**

## Tree-freeze confirmation

`git status --porcelain` at the start and end of this review returned the
identical six-line status (four pre-existing modified docs, two untracked
paths: `docs/decisions/0003-...md` and `verification/issue-3-scale-and-budgets/`).
No repository file was modified. All mutation testing below was performed in
`/tmp` copies (`/tmp/c1-mutation-work`, `/tmp/c1-single-*`, `/tmp/c1-boundary`),
never in the mounted project tree.

## Reproduction of the baseline

```
$JAVA_HOME/bin/javac -Xlint:all -Werror -d "$D" <all tools/src/**/*.java>
$JAVA_HOME/bin/java -cp "$D" dev.voidcraft.verification.issue3.Main \
  --spec spec/voidcraft-budgets.txt --mutations spec/negative/mutations.txt \
  --traces "$D/traces" --fixtures "$D/fixtures" \
  --document ../../docs/decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md \
  --document ../../docs/PERFORMANCE_TARGETS.md
```

Result: `scenarios: 16`, `checks: 1047`, `RESULT: PASS`, exit 0. Compiles clean
under `-Xlint:all -Werror`.

## Mutation log

All mutations below were applied to fresh `/tmp` copies of `tools/` and `spec/`
and run against the real spec, fixtures, and both documents — never against a
mocked spec.

1. **Predecessor's exact mutation (C-1's original repro).** Deleted the four
   `Spec.MemoryBudget` / `Spec.NetworkBudget` / `Spec.SnapshotBudget` /
   `Spec.SaveTier` blocks from `RegressionGate.compare`'s absolute branch
   (`RegressionGate.java` lines 126-150 in the original), leaving only the
   three tick-percentile checks. **Caught immediately:**
   ```
   SCENARIO SUITE ABORTED: dev.voidcraft.verification.issue3.SpecViolation:
   FAILED: an absolute run one percent over the approved alloc-kib-tick budget
   fails the gate (expected FAIL_GATE, got PASS)
   ```
   This is the exact mutation review C reported surviving on the pre-fix tree.
   It no longer survives.

2. **Per-field deletions, one at a time, spread across families.** Each test
   started from a clean copy (not chained), deleted a single field's
   `overBudget(...)` call, rebuilt, and ran the full suite.

   | Field | Family | Result |
   |---|---|---|
   | `retained-mib` | memory | Caught: `FAILED: an absolute run one percent over the approved retained-mib budget fails the gate (expected FAIL_GATE, got PASS)` |
   | `gc-max-ms` | GC | Caught: `FAILED: ... gc-max-ms budget fails the gate (expected FAIL_GATE, got PASS)` |
   | `bytes-observer-p95-kib-s` | network | Caught: `FAILED: ... bytes-observer-p95-kib-s budget fails the gate (expected FAIL_GATE, got PASS)` |
   | `snapshot-seconds` | snapshot | Caught: `FAILED: ... snapshot-seconds budget fails the gate (expected FAIL_GATE, got PASS)` |
   | `save-enqueue-p95-ms` | save | Caught: `FAILED: ... save-enqueue-p95-ms budget fails the gate (expected FAIL_GATE, got PASS)` |

   Five of the fourteen fields tested individually (I did not test the
   remaining nine — `alloc-kib-tick`, `alloc-kib-s`, `gc-p99-ms`,
   `gc-overhead-pct`, `bytes-observer-mean-kib-s`, `snapshot-bytes-kib`, and
   the three tick percentiles — beyond what mutation 1 and the full baseline
   run already exercise). All five caught deletions name the correct field in
   the failure message, which is the assertion the scenario makes
   (`check.that(verdict.reasons().stream().anyMatch(reason ->
   reason.contains(field)), ...)`).

3. **Boundary-direction check.** Changed `overBudget`'s comparison from
   `reported / divisor <= budget` (return, no violation) to
   `reported / divisor < budget`, i.e. turned the check from `>` into `>=`.
   **Caught immediately, and by the boundary assertion specifically** — this
   is the first check in the loop, before any per-field over-budget check
   runs:
   ```
   SCENARIO SUITE ABORTED: ... FAILED: a run sitting exactly on every approved
   budget passes, so the check is a ceiling rather than a trivially failing
   assertion (expected PASS, got FAIL_GATE)
   ```
   This confirms the at-budget PASS assertion is real and load-bearing, not a
   check that would pass regardless of the comparison operator's direction.

4. **Not attempted:** mutating each of the remaining nine fields individually
   (time-boxed; the five tested span all five families named in the brief —
   memory, GC, network, snapshot, save — plus the tick family is covered by
   mutation 1 aborting on the first tick-adjacent field in map order was not
   observed since `alloc-kib-tick` came first in iteration order, but the
   earlier full-suite run independently confirmed all three tick fields' own
   `check.equal(... "FAIL_GATE" ...)` and `check.that(... reason.contains(field)
   ...)` assertions pass against the real (unmutated) implementation).

## C-1 verdict: **VERIFIED FIXED**

The fourteen-field extension is no longer dead code with respect to the
negative-path suite. Every family review C called out (memory, GC, network,
snapshot, save) now has at least one individually-verified witness in
addition to the two tick fields C-1 originally found exercised, and the
boundary (`>` vs `>=`) is independently load-bearing, not incidentally caught
by something else.

## Other checks performed (in scope per the review brief)

- **Divisor/unit correctness for all 14 `overBudget` calls.** Three tick
  fields (`tick-p50-us`, `tick-p95-us`, `tick-p99-us`) use divisor 1000 to
  convert the report's microsecond field to the budget's millisecond unit;
  the other eleven use divisor 1 because the report field's unit already
  matches the budget's declared unit (`KiB/tick`, `KiB/s`, `MiB`, `ms`, `%`,
  `s`). I did not re-derive this from first principles field-by-field beyond
  inspection — instead I relied on the empirical result that, in the
  unmutated baseline, every one of the 14 fields passes both its
  exactly-at-budget case (`ReportSchema.validate` + `PASS`) and its
  one-percent-over case (`FAIL_GATE`, naming that field) against the real
  spec values, which a wrong divisor (off by 1000x or misapplied) would be
  very likely to break in at least one of the 14 (either the at-budget report
  would fail schema validation, or 1% over would not cross the threshold, or
  it would trivially always cross it). This is checker-reliance consistent
  with the brief's own guidance, not a hand re-derivation.
- **No shared/mutated state across the new per-field loop.** `RunResult` is
  an immutable record; `.with(field, value)` copies the backing map into a
  new `LinkedHashMap` and returns a new `RunResult`
  (`RunResult.java:72-77`). Each loop iteration in
  `Scenarios.regressionGateScenario` builds `over` fresh from the untouched
  `atBudget` instance, not by chaining onto the previous iteration's `over`,
  so there is no leakage between fields and no run-order dependence.
- **Evidence honesty.**
  - `verification-inputs.sha256`: all 31 entries verified against the live
    tree with `sha256sum -c`, run separately from the harness directory (for
    the 29 harness-relative paths) and from the repo root (for the two
    `docs/` paths) to match how each path is expressed in the manifest — all
    OK, zero mismatches.
  - Counts: the baseline run above printed `scenarios: 16`, `checks: 1047`,
    `RESULT: PASS`; the negative-fixture summary printed 75
    `PASS mutation ... produces exactly [...]` lines plus `every declared
    rule code is fired by at least one negative fixture`. ADR-0003
    (`docs/decisions/0003-....md:693-694`) claims **"16 scenarios, 1,047
    checks, RESULT: PASS"** and **"74 specification rules with 75 negative
    fixtures covering 74/74 rule codes"** — both match exactly.
  - Revision-3 note (ADR-0003 lines 44-54): describes review C confirming six
    of seven fixes and finding the seventh (the absolute-budget extension)
    correct-but-unexercised, and states the fix gives each of the fourteen
    budgets its own witness plus an at-budget ceiling case. This matches what
    the code and scenario actually do; it does not overclaim.

## New blockers found

None.

## Non-blocking findings

1. **Coverage gap in this re-review, not in the fix.** I individually
   mutation-tested 5 of the 14 fields (one per non-tick family) plus the
   4-block predecessor mutation and the boundary-direction mutation, rather
   than all 14 fields individually. The 9 untested fields
   (`alloc-kib-tick`, `alloc-kib-s`, `gc-p99-ms`, `gc-overhead-pct`,
   `bytes-observer-mean-kib-s`, `snapshot-bytes-kib`, and the three tick
   percentiles) are covered by the full-suite baseline run's own per-field
   assertions passing against the live implementation, and by symmetry with
   the 5 that were individually mutation-tested and all failed correctly —
   but a future reviewer with more time budget could mutate the remaining 9
   directly for full 14/14 coverage rather than relying on that symmetry
   argument.
2. The disposition table's C-1 row description is accurate and does not
   overclaim relative to what I found.

## Fit to ship

Yes. C-1 is verified fixed, no new blocker surfaced, evidence honesty checks
(hashes, counts, revision note) all match the live tree. On this narrow scope,
Issue #3 is fit to close.
