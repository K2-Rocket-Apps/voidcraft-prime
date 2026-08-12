# Independent review C — Issue #3: focused blocker re-review, ADR-0003 revision 2

- **Reviewer:** Independent reviewer C, Claude Sonnet 5 (Anthropic Claude model
  family — same family as review A, different context; I did not write any of
  the work under review, review A, or review B).
- **Date:** 2026-08-12.
- **Reviewed:** ADR-0003 revision 2 ("Proposed (revision 2) — pending the
  focused re-review of the blocker fixes (review C)"), against the frozen
  working tree at `verification/issue-3-scale-and-budgets` and
  `docs/decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md`
  as of the start of this review (git status below, unchanged at end).
- **Brief:** focused blocker re-review — verify B1/B2/B3 and the majors from
  review B are actually fixed, mutation-test the new guards, and judge two
  specific design questions (drop-during-restart-wait; VISION.md/ADR
  status sequencing).

## Verdict

**BLOCKERS (1 blocking, 0 major, 1 minor)** — one qualifying blocker: **B-4 is
only partially fixed.** The `RegressionGate.overBudget` code added to close
major finding B-4 (memory/network/snapshot/save absolute-budget checks) is
correct by inspection, but **no scenario ever exercises it**. Neutering those
checks entirely leaves the full 1004-check suite passing. This is the same
class of defect ADR-0002's history warns about and that B2 itself was: a
newly claimed guarantee with no assertion behind it.

B1, B2, B3, B-1, B-2, and B-3 are all genuinely fixed and I reproduced a
caught mutation against each of their specific guards. The doc-consistency
checker genuinely catches a corrupted number in the newly marked memory table.
The evidence manifest is accurate, including the two newly added documents.
The planning-smoke gate is satisfied. One non-blocking design question
(drop-during-restart-wait) is judged defensible but under-documented.

## Tree-freeze confirmation

```
$ git status --porcelain    # at start
 M VISION.md
 M docs/ARCHITECTURE_PLAN.md
 M docs/NETWORKING_PLAN.md
 M docs/PERFORMANCE_TARGETS.md
?? docs/decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md
?? verification/issue-3-scale-and-budgets/
```

Identical output re-run at the end of this review. Nothing in the repository
changed underneath me. All mutation testing was done in `/tmp` copies; no
repository file was modified.

## Reproduction

```
cd verification/issue-3-scale-and-budgets
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
D=$(mktemp -d); mapfile -t S < <(find tools/src -name '*.java'|sort)
"$JAVA_HOME/bin/javac" -Xlint:all -Werror -d "$D" "${S[@]}"
"$JAVA_HOME/bin/java" -cp "$D" dev.voidcraft.verification.issue3.spec.SpecCheck \
  --spec spec/voidcraft-budgets.txt --mutations spec/negative/mutations.txt
"$JAVA_HOME/bin/java" -cp "$D" dev.voidcraft.verification.issue3.Main \
  --spec spec/voidcraft-budgets.txt --mutations spec/negative/mutations.txt \
  --traces "$D/traces" --fixtures "$D/fixtures" \
  --document ../../docs/decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md \
  --document ../../docs/PERFORMANCE_TARGETS.md
```

Result: clean compile (`-Xlint:all -Werror`), `SpecCheck` → **declaredRuleCodes:
74, mutations: 75, ruleCodesCovered: 74/74, RESULT: PASS**; `Main` →
**scenarios: 16, checks: 1004, RESULT: PASS**, exit 0. All counts match the
figures quoted in ADR-0003, `PERFORMANCE_TARGETS.md`, and the harness README.

## Per-finding verification table

| # | Finding | Status | Evidence |
|---|---|---|---|
| B1 | Archived evidence didn't match source tree | **VERIFIED FIXED** | Reproduced run above matches ADR-0003's quoted 16 scenarios / 1004 checks exactly; `verification-inputs.sha256` matches every current file including the two documents (checked below). |
| B2 | Histogram silently clamps out-of-range samples | **VERIFIED FIXED** | Mutation restored the clamp; `percentile-correctness` failed: *"a sample below the histogram floor increments the underflow counter rather than being clamped into the first bucket (expected 1, got 0)"*. |
| B3 | No p50 tick target approved | **VERIFIED FIXED** | Removing the p50 clauses from `TIER_PERCENTILE_ORDER` in `SpecRules.java` leaves the dedicated negative fixture `p50-above-p95` unmatched (`expected=[TIER_PERCENTILE_ORDER] produced=[]`), failing `SpecCheck`. `tier-total` grammar and regression `tick-p50` gate confirmed present by inspection. |
| B-1 | Mega tier had zero resync-buffer margin | **VERIFIED FIXED** | Spec now declares mega capacity 512 (all four tiers use 512, `spec/voidcraft-budgets.txt:365-368`). Regressing the mega tier's `queue-cap` back to 256 fires `RESYNC_BUFFER_MARGIN_TOO_SMALL line=367 ... capacity=256 baselineTicks=256.000 margin=1.5 required=384.000`, as designed. `late-join-and-resync` scenario asserts zero restarts at approved capacity and a bounded, rate-limited restart under fault injection. |
| B-2 | Resync flag could be silently lost at transfer saturation | **VERIFIED FIXED** | `beginResync` (`WorkloadProbe.java:895-909`) is now unconditional except for the already-resyncing guard; the transfer-slot check moved to `advanceResync`. Reinstating the original early-return-on-saturation bug in `beginResync` fails scenario check *"every refused lossless payload flagged its observer, with no refusal left unflagged (expected 115, got 31)"*. |
| B-3 | `resync-min-interval-s` read by nothing | **VERIFIED FIXED** | `restartNotBefore[]` gates both delta-dropping (`WorkloadProbe.java:767`) and baseline-transfer resumption (`WorkloadProbe.java:912`). Removing the guard at line 912 fails: *"a restart is rate limited by the approved minimum interval rather than thrashing"*. |
| B-4 | Regression gate absolute branch checked tick p95/p99 only | **PARTIAL — see Blockers** | Code correctly extended to 14 fields across tick/memory/network/snapshot/save with unit-correct divisors (verified by inspection, table below). But no scenario constructs an absolute report that actually violates any of the new (non-tick) budgets — neutering the memory/network/snapshot/save checks entirely leaves the full suite at 1004/1004 PASS. |
| B-5 | No baseline-transfer slot reclamation | **NOT FIXED, per disposition's own words — correctly labelled "Fixed at the specification level"** | `snapshot-transfer-timeout-s` + `SNAPSHOT_TIMEOUT_TOO_SHORT` exist in spec (spot-checked). Disposition itself states enforcement against a real client is deferred to Issue #49; not re-litigated here — this is an honest scope note, not a blocker. |
| B-6 | Docs asserted acceptance while ADR was Proposed | **Judged, not "fixed" — see status-sequencing section below** | ADR-0003 still reads "Proposed (revision 2)"; VISION.md already reads "Accepted". Consistent with the disposition's stated sequencing plan, not yet resolved at time of this review. |
| doc-consistency coverage (B-m2) | Only phase/tier tables checked | **VERIFIED FIXED (memory table)** | Corrupting `docs/decisions/...md` line 297 (`384 MiB` → `385 MiB`, L-Capital retained heap) in a temp copy and re-running `Main` with `--document` fails: *"adr.md quotes the specification's numbers exactly ... Mismatch[document=adr.md, row=tier-l-capital, column=retained-mib, documentValue=385, specificationValue=384]"*. I did not separately mutate the network/snapshot/mutation tables (budget); disposition's claim of 148/80 checked cells not independently re-derived cell-by-cell, per the task's own guidance to verify the checker rather than hand-check all cells. |

## Mutation log

| # | Mutation | Target | Result |
|---|---|---|---|
| 1 | Clamp instead of underflow/overflow (B2 regression) | `SampleStore.record` | **CAUGHT** |
| 2 | Mega `queue-cap resync-buffer` back to 256 (B-1 regression) | `spec/voidcraft-budgets.txt` | **CAUGHT** — `RESYNC_BUFFER_MARGIN_TOO_SMALL` |
| 3 | `beginResync` early-return on `activeTransfers >= concurrentTransfers` (B-2 regression, the original bug) | `WorkloadProbe.beginResync` | **CAUGHT** |
| 4 | Remove p50 clauses from `TIER_PERCENTILE_ORDER` (B3 regression) | `SpecRules.java` | **CAUGHT** — negative fixture `p50-above-p95` unmatched |
| 5 | Drop the `restartNotBefore` guard in `advanceResync` (B-3 regression) | `WorkloadProbe.java:912` | **CAUGHT** |
| 6 | Corrupt one number (`384`→`385` MiB) in the newly marked memory table | ADR-0003 temp copy | **CAUGHT** — `doc-consistency` |
| 7 | Neuter the memory/network/snapshot/save absolute-budget checks (B-4 regression) | `RegressionGate.overBudget` calls | **SURVIVED** — full suite 1004/1004 PASS, **this is the blocker below** |

All seven attempted mutations from the assignment were run; none were skipped.

## New blocker

### C-1 — B-4's new absolute-budget checks have zero scenario coverage

- **Repro:** in a temp copy of `RegressionGate.java`, delete the four
  `if (memory/network/snapshot/save != null) { overBudget(...); }` blocks
  added after B-4 (lines ~126-150), leaving only the pre-existing
  tick-p50/p95/p99 checks. Recompile against the real spec/fixtures/docs and
  run the full suite: **16 scenarios, 1004 checks, RESULT: PASS** — identical
  to the unmutated baseline.
- **Why it passes:** the only scenario check that exercises the `absolute`
  assertion-mode branch is `regression-gate`'s *"an absolute run that exceeds
  the approved tier budget fails however small the delta"*
  (`Scenarios.java:1123-1136`). It constructs its over-budget report by adding
  `+1` to `tick-p95-us` and `tick-p99-us` only. Every other field the new code
  checks (`alloc-kib-tick`, `alloc-kib-s`, `retained-mib`, `gc-p99-ms`,
  `gc-max-ms`, `gc-overhead-pct`, `bytes-observer-mean-kib-s`,
  `bytes-observer-p95-kib-s`, `snapshot-bytes-kib`, `snapshot-seconds`,
  `save-enqueue-p95-ms`) is populated in the baseline report from a fixed
  "measured" constant (e.g. `retained-mib = 128.000`, `Scenarios.java:1238`)
  that is comfortably under every tier's budget and never pushed over it by
  any scenario. The 14-field extension is real, unit-correct code
  (`overBudget`'s `divisor` parameter is applied consistently — 1000 for the
  three `-us` tick fields to convert to ms, 1 everywhere else, matching each
  field's declared unit) — but it is currently dead with respect to the
  negative-path test suite, exactly the shape of defect B2 itself was
  ("a report field nobody checks is a comment" / "a mutation survivor is a
  blocker" — this record's own stated standard, restated in review B finding
  B3).
- **Criterion violated:** the disposition table's own claim — *"Fixed. The
  branch now checks every per-tier budget the specification declares..."* —
  is not evidence-backed for 11 of the 14 checked fields; ADR-0002 D8's
  record-honesty requirement (a record must not claim a guarantee the
  evidence does not support); the review brief's stated blocker threshold
  ("a surviving mutation against a newly claimed guarantee is a blocker").
- **Minimal fix:** extend the `regression-gate` scenario with 2-3 more
  `overBudget`-style cases that push one memory field and one
  network-or-snapshot-or-save field past its tier budget while everything
  else stays in range, and assert `FAIL_GATE` on each — mirroring the
  existing tick-based case. This does not require new production code, only
  new scenario assertions; B-4's implementation itself needs no further
  change once it is proven to fire.

## Priority 2 — remediation-introduced defects

- **Delta-drop during `tick < restartNotBefore[observer]` wait
  (`WorkloadProbe.java:767-774`).** I judge this **defensible backpressure,
  not silent data loss**, but only under an assumption the harness does not
  and cannot verify. A `resync-buffer` baseline transfer is a full-state
  snapshot, not a diff; the code's own comment argues that a delta produced
  during the wait window needs no buffering because the *coming* baseline
  transfer will already reflect current state once it starts. That reasoning
  holds only if a real implementation takes its baseline snapshot at the
  moment the transfer begins (post-wait), not at the moment the restart was
  decided (pre-wait) — and the harness, by its own documented scope ("thin
  budget-format models," no Voidcraft content simulated), cannot distinguish
  those two cases because it models baseline cost as a fixed KiB count, not
  actual ship content. So: I do not consider this a violation of ADR-0002 D6
  as currently argued, but the argument rests on an implementation
  requirement (snapshot-at-transfer-start, not snapshot-at-restart-decision)
  that is not written down anywhere I could find in ADR-0003 D5/D6 and is not
  testable by this instrument. **Non-blocking**, but worth one sentence in
  D5/D6 making that requirement explicit for Issue #49's real implementation,
  since the difference between "superseded" and "silently lost" hinges on it.
- **Can an observer be stuck resyncing forever?** Not under approved
  capacities: `RESYNC_BUFFER_MARGIN_TOO_SMALL` (capacity ≥ baselineTicks ×
  1.5) is designed to keep the buffer ahead of the baseline-transfer rate,
  and `late-join-and-resync` asserts zero restarts at approved capacity on
  the longest baseline. Under the declared fault injection (buffer forced to
  8), the scenario asserts restarts are "bounded ... not by luck," i.e.
  bounded within that scenario's finite tick count — I did not independently
  re-derive that bound, but the assertion exists and passed. An adversarial,
  ever-accelerating delta-production workload outside the declared throughput
  model is not represented and would not be caught; that is consistent with
  the harness's declared scope (fixed workloads, not adversarial content) and
  I do not consider it a blocker.
- **`withResyncBufferOverride` fault injection scope.** Single call site
  (`Scenarios.java:976`, clearly commented "Fault injection"), a
  `WorkloadProbe.Options` field consumed only by the constructor
  (`WorkloadProbe.java:81, 310-311`) to override the runtime buffer cap for
  that one probe instance. It does not touch `spec/voidcraft-budgets.txt`,
  does not appear in any fixture, and does not leak into any archived number
  — confirmed by grep across the harness sources. Clean.
- **`RegressionGate.overBudget` unit correctness.** Verified by inspection of
  all 14 call sites (`RegressionGate.java:122-149`): the three tick fields
  (`tick-p50-us`, `-p95-us`, `-p99-us`) use `divisor=1000` because the report
  carries microseconds under a `-us` field name while the spec's `TierTotal`
  budgets are in ms; every other field uses `divisor=1` and its reported
  field/unit pairing matches the corresponding `Spec.*Budget` accessor unit
  exactly (KiB/tick, KiB/s, MiB, ms, %). No mismatch found. (This code is
  correct — see blocker C-1 for why "correct but untested" is still a
  problem.)
- **p50 consistency with share/reserve/ordering/regression list/report
  fields.** `TIER_PERCENTILE_ORDER` (spot-checked live via mutation #4 above)
  enforces `p50 < p95 < p99` for both voidcraft and server, and
  `voidcraftP50 ≤ serverP50` alongside the existing p95/p99 constraints; a
  `tick-p50` regression record and `tick-p50-us` report field both exist by
  grep. I did not hand-recompute all 24 tier×percentile numbers (review B
  already did this arithmetic audit for p95/p99 independently and found no
  error; I relied on the checker plus one targeted mutation for p50 rather
  than re-deriving, per the task's own guidance to verify the checker's
  coverage rather than re-derive 148 cells by hand).

## Priority 3 — evidence and shipping honesty

- **`verification-inputs.sha256` vs. current tree, including the two
  documents.** Verified in full via `sha256sum -c` from the correct working
  directories (the manifest mixes paths relative to the harness directory for
  harness files and paths relative to repo root for the two documents — an
  initial naive `-c` from the wrong cwd produced spurious "No such file"
  errors, resolved by running from each file's actual root). Every entry
  matched, including `docs/decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md`
  (`3cce1239…`) and `docs/PERFORMANCE_TARGETS.md` (`6c7347de…`), both
  confirmed byte-for-byte against the live files with an independent
  `sha256sum`.
- **Counts (16 scenarios, 1004 checks, 74 rules, 75 mutations, 74/74 codes).**
  All five reproduced exactly from a clean recompile and run (see
  Reproduction above); matches what I found quoted in ADR-0003 and
  `PERFORMANCE_TARGETS.md` on inspection.
- **ADR-0003 tables vs. spec file.** Spot-checked the memory table via the
  doc-consistency mutation (caught) rather than re-deriving all 148 cells;
  review B's independent hand recomputation of every phase/tier/memory/
  network/snapshot/save/journal/idle/sampling number already found no
  arithmetic error, and nothing in revision 2's diff touches that arithmetic
  except the new p50 rows and the mega buffer capacity, both of which I
  mutation-tested directly (B3, B-1 above).
- **`planning-smoke.yml` gate.** All nine required plan files present and
  non-empty; `grep -rhoE 'issues/[0-9]+' VISION.md docs/GITHUB_PROJECT_PLAN.md
  | sort -u | wc -l` → **50**, matching the gate's hard-coded expectation
  exactly; no `src` directory at repo root. Gate would pass as currently
  written.

## VISION.md / ADR-0003 status-sequencing judgment

ADR-0003 currently reads **"Proposed (revision 2) — pending... review C"**;
`VISION.md` (uncommitted, in this same working tree) already reads **"Phase 0
complete"** and lists D-013 as **"Accepted — approved by independent
cross-model review on Issue #3."** Nothing has been committed yet (confirmed
by `git status` at both ends of this review) — this is a pre-merge working
state, not something that has shipped.

**I judge the sequencing itself honest, conditionally.** Drafting the
post-acceptance wording ahead of time and committing it atomically alongside
the flipped ADR status, *only if and after* the gating review actually
returns a clean verdict, is a defensible and common practice — it is no
different in kind from writing a changelog entry before `git commit`. It only
becomes dishonest if either (a) the flip to "Accepted" happens regardless of
what review C finds, or (b) any of this reaches a shared branch or the
merged/closed state while the two documents disagree. Nothing I observed
shows either has happened.

**However, I did find a real blocker (C-1) in this same review.** That means,
as of right now, the correct action under the author's own stated plan is:
**do not flip ADR-0003 to Accepted, and do not commit VISION.md's Accepted
wording for D-013, until C-1 is fixed and re-verified.** If instead the
commit proceeds on schedule with both documents claiming acceptance despite
this report, *that* would cross from "honest sequencing" into "claiming a
review outcome in advance" — because the outcome this review actually
returned is BLOCKERS, not APPROVED. I flag this plainly rather than assuming
good faith on the next step: the sequencing plan is sound, but it is sound
only if C-1 gates it the same way B1/B2/B3 gated review B's fixes.

## Non-blocking findings

1. Delta-drop-during-restart-wait design assumption is undocumented (Priority
   2, above) — one sentence needed in D5/D6.
2. `doc-consistency`'s coverage of the network/snapshot/mutation tables was
   not independently mutation-tested by me (budget); only the memory table
   was. Disposition's claim of 148/80 checked cells is plausible from the
   `DocumentCheck.java` structure (same mechanism as the memory table I
   tested) but not separately verified here.
3. Everything else review B raised and the disposition marked "Acknowledged,
   not changed" or "Recorded, not changed" (A-2, B-m1 rationale wording,
   B-m4, B-m5, B-m6) I did not re-litigate — they were not re-opened by this
   focused re-review's scope and are not blockers by the stated threshold.

## Fit to ship

**Not yet.** One reproducible blocker (C-1: B-4's new absolute-budget checks
are correct but untested — a mutation against them survives the full suite)
must be closed with real scenario coverage before ADR-0003 is flipped to
Accepted and before VISION.md's D-013 "Accepted" wording and Phase-0-complete
claim are committed. Everything else in this focused re-review — B1, B2, B3,
B-1, B-2, B-3, the doc-consistency memory-table guard, the evidence manifest,
and the planning-smoke gate — is genuinely fixed and reproducibly verified
against the frozen tree.
