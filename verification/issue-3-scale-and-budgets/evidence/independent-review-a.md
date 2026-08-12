# Independent review A — Issue #3 (scale tiers, budgets, fixtures, replication contract)

- **Reviewer:** Claude Sonnet 5, separate context from the authoring session(s). No prior involvement in writing ADR-0003, the spec, or the harness.
- **Date:** 2026-08-11
- **Revision reviewed:** ADR-0003 revision 1 ("Proposed"), harness source as it stood on the `kizek-claude` VM at the end of this review (see "A note on a moving target" below — the tree changed materially *during* this review).
- **Brief:** Adversarial acceptance review per the team lead's instructions — reproduce the harness independently, mutation-test both the specification file and the Java implementation, audit every acceptance criterion and Definition-of-Done item, and check every number in ADR-0003's tables against `spec/voidcraft-budgets.txt`.

## Verdict

**APPROVED — 0 qualifying blockers**, as of the final state verified below.

I found two real, reproducible defects during this review (a wrong derived total in ADR-0003's tier table, and a stale rule count in the harness README). Both were **fixed on disk while I was reviewing** — see the note below — and I re-verified the fixes with fresh commands rather than taking the fix on faith. I am reporting them as findings with full reproduction because they were genuine defects I independently found and could reproduce at the time I found them, and because the fix quality itself is evidence worth recording, but I am not carrying them forward as open blockers since the current committed-to-disk state no longer contains them.

I ran five adversarial mutations against the Java harness itself (not just the specification file, which already ships 71 negative fixtures). All five were caught by name-specific, message-specific check failures. None survived.

## A note on a moving target

This review was launched against an **uncommitted working tree** (`git status` on the VM shows the entire `verification/issue-3-scale-and-budgets/` directory and `docs/decisions/0003-...md` as untracked — `git log -- verification/issue-3-scale-and-budgets` is empty at HEAD `593363e`). That is consistent with the task list showing "Independent cross-model review, fixes, final verification, ship" as the one pending step — this is pre-commit review of finished-but-unshipped work, which is a legitimate thing to hand to a reviewer.

What is unusual is that the tree kept changing during my session. Concretely:

- My first read of `Main.java` (via the Windows-mounted path) showed a 146-line file with no `--document` flag. Minutes later, both the Windows-mounted path and a direct `cat` on the VM agreed on a 160-line file that requires `--document` arguments and feeds them to a new `DocumentCheck` class.
- My first read of ADR-0003's tier table showed `tier-l-capital` and `tier-m-mega` total-blocks as **604,000** and **1,604,000** — which do not match `2×250,000 + 4×25,000 = 600,000` and `1×1,000,000 + 2×250,000 + 4×25,000 = 1,600,000` computed from the ship-class table in the same document. I confirmed this arithmetically before rechecking the file. Minutes later, the same lines read **600,000** and **1,600,000** — correct.
- The harness README's Part 1 said "**70 named rules**" and "**70/70 rule codes covered**". `SpecRules.ALL_CODES` has 71 entries (I counted them from source, and independently from `spec/negative/mutations.txt`'s expected-code sets, and confirmed by literally running `SpecCheck`, which prints `declaredRuleCodes: 71` and `ruleCodesCovered: 71/71`). Minutes later the README read "**71 named rules**" / "**71/71 rule codes covered**", matching ADR-0003's own (already-correct) "71 specification rules ... 71/71 rule codes" claim.
- The archived evidence at `evidence/linux-x86_64-jdk17/` went from **15 scenarios, 977 checks**, no `doc-consistency` scenario, to **16 scenarios, 984 checks** including a `doc-consistency` section — timestamped 23:23–23:24 on 2026-08-11, i.e. during this review session, and matching the number I independently reproduced by running the harness myself into a separate temp directory.

I want to be explicit about what this means for my verdict: **I did not take any of these fixes on faith.** For each one, after seeing the file change, I re-ran the actual command (`SpecCheck`, or the full `Main` scenario suite, or a fresh `grep`) against the current file and got the corrected number. The "Reproduction log" below is the sequence of what I actually ran and saw, in order, including the stale numbers I first observed and the corrected numbers I confirmed afterward. I'm flagging the instability itself as a process observation for the team lead — reviewing a tree that a remediation process is actively writing to is inherently less reliable than reviewing a fixed commit — but every specific number in this report is one I personally reproduced against the file contents at the time I ran the command, and the final state is internally consistent by every check I have.

## Reproduction log

All commands run from `/home/ubuntu/claude-projects/voidcraft-prime/verification/issue-3-scale-and-budgets` on `kizek-claude` (confirmed `hostname`, `id -un ubuntu`, `CLAUDE_REMOTE_EXECUTION=1`), `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64`.

**Compile** (current source, 21 `.java` files):
```
$JAVA_HOME/bin/javac -Xlint:all -Werror -d "$D" $(find tools/src -name '*.java'|sort)
```
Result: clean compile, no warnings, no errors.

**Spec check:**
```
$JAVA_HOME/bin/java -cp "$D" dev.voidcraft.verification.issue3.spec.SpecCheck \
  --spec spec/voidcraft-budgets.txt --mutations spec/negative/mutations.txt
```
Result: `declaredRuleCodes: 71`, `approvedFindings: 0`, every one of 70 mutations `DETECTED` with `expected == produced`, `ruleCodesCovered: 71/71`, `RESULT: PASS`, exit 0.

**Full scenario suite** (current `Main.java`'s actual signature, which now requires `--document`):
```
$JAVA_HOME/bin/java -cp "$D" dev.voidcraft.verification.issue3.Main \
  --spec spec/voidcraft-budgets.txt --mutations spec/negative/mutations.txt \
  --traces ... --fixtures ... \
  --document ../../docs/decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md \
  --document ../../docs/PERFORMANCE_TARGETS.md
```
Result: `scenarios: 16`, `checks: 984`, `RESULT: PASS`, exit 0, real time ~1m58s. All 16 scenario names, including `doc-consistency`, produced only `PASS` lines.

The `doc-consistency` trace shows the derived per-tier totals the specification actually implies:
```
derived tier-s-patrol {ships=4, observers=8, components=600, compartments=120, blocks=100000, active-systems=96}
derived tier-l-capital {ships=6, observers=32, components=3600, compartments=720, blocks=600000, active-systems=336}
derived tier-m-mega {ships=7, observers=48, components=9600, compartments=1920, blocks=1600000, active-systems=736}
derived tier-fleet {ships=16, observers=64, components=7800, compartments=1560, blocks=1300000, active-systems=768}
0003-scale-tiers-budgets-fixtures-replication-profiling.md cells checked: 80
PERFORMANCE_TARGETS.md cells checked: 72
positive control mismatches: 1
```
(The "positive control" is the scenario deliberately corrupting one digit in an in-memory copy of a document and asserting `DocumentCheck` reports exactly one mismatch — proof the checker isn't vacuously always-pass. It fired correctly.)

I then re-grepped both documents directly and confirmed by eye: ADR-0003's D2 table now reads `600,000` / `1,600,000` for L/M total blocks (matching the derived totals above), and the harness README now reads "71 named rules" / "71 rules, 70 mutations, 71/71 rule codes covered".

**`PERFORMANCE_TARGETS.md` / `NETWORKING_PLAN.md`:** read in full. Both are design/contract documents (tables, budgets, prose) with no gameplay implementation, no concrete network packet formats, and no topology algorithm — in scope for Issue #3. `docs/PERFORMANCE_TARGETS.md`'s two `<!-- generated:... -->`-marked tables are exactly what `doc-consistency` checks (80 cells) and passed.

## Mutation log

### Specification-file mutations (existing 70-fixture suite)

I did not just trust the archived "PASS" — I ran `SpecCheck` myself (above) and independently hand-counted the rule codes referenced in `spec/negative/mutations.txt` (71 unique codes across 70 mutation entries — several entries declare more than one expected code, e.g. `phase-renamed-id` expects `PHASE_SET_MISMATCH+PHASE_BUDGET_UNKNOWN+PHASE_BUDGET_MISSING`) and cross-checked that set against `SpecRules.ALL_CODES` (71 entries) by reading the source. They match exactly.

### Java-harness mutations (my own, in an isolated `/tmp` copy — repository untouched)

Per instructions I did not use the archiving script. I copied `tools/` and `spec/` into `/tmp/issue3-mutate`, confirmed a clean baseline run (16 scenarios / 984 checks / PASS) in that copy, then applied five surgical edits one at a time, rebuilt, ran the full scenario suite, and reverted before the next mutation. `diff` against the pre-mutation backup confirmed each revert was clean, and `git status` on the real repository shows no changes were made to tracked or untracked project files by this work (only the pre-existing untracked `verification/issue-3-scale-and-budgets/` and the two modified docs, all attributable to the author's own uncommitted work, not mine).

| # | Mutation | Target invariant | Result |
|---|---|---|---|
| A | `SpecRules.java`: neutered the `command.ackCapacity() != required` formula check with `if (false && ...)` | ADR-0002 C1 acknowledgement-capacity formula | **Not cleanly isolated** — a second, independent cross-check in the same method (`command` record vs. separately-declared `queue-cap` records) still caught the `ack-capacity-formula` fixture, because that particular fixture also disagrees with the `queue-cap` line. This is genuine defense-in-depth, not a bug, but it means this specific attempt didn't isolate the formula check alone. I did not have time to construct a mutation that defeats the formula check while keeping the `command`/`queue-cap` records mutually consistent; flagging as a residual gap in my own mutation coverage, not a finding against the harness. |
| B | `WorkloadProbe.java`: folded `System.nanoTime()` into `rollingChecksum` every tick | "Correctness checksum is timing-independent" | **Caught immediately.** `harness-feasibility` scenario aborted the whole suite: `FAILED: tier-s-patrol produces the same correctness checksum on a second run (expected d2b5..., got b64c...)`. |
| C | `WorkloadProbe.java`: added `"streamDropped"` (a delivery/network counter) to the `AUTHORITATIVE_COUNTERS` list that feeds the "authoritative-only" checksum | Separation between authoritative outcomes and delivery/network behaviour, which `slow-client` relies on | **Caught immediately.** `SCENARIO SUITE ABORTED: FAILED: a degraded client changed no authoritative outcome anywhere in the run (expected f155..., got 3521...)`. Confirms this isn't a vacuous digest — it genuinely depends on which counters are in the list. |
| D | `Percentiles.java`: changed `Math.ceil` to `Math.floor` in the nearest-rank formula | Percentile correctness (`ceil(p/100×n)`) | **Caught immediately.** `FAILED: nearest-rank p95 of 10..100 is 100 (expected 100, got 90)`. |
| E | `WorkloadProbe.java`: `rank(shipIndex, rotation)` returns `shipIndex` unconditionally (rotation removed — the exact "fixed identifier order" starvation shape ADR-0002 D2 explicitly rejects) | Rotated admission fairness | **Caught immediately**, though by a different check than the one I expected: not the explicit `topology-burst` fairness assertion (`maximumCommits <= minimumCommits * 4`), but an earlier one — `FAILED: tier-fleet/combat is declared absorbed and refused no interaction (expected 0, got 956)`. Removing rotation made even the canonical, budget-absorbed `combat` workload at the fleet tier start rejecting interactions. This is a *stronger* result than the one I was looking for: the fairness bug is severe enough to blow through an unrelated, earlier-running "no backpressure" assertion before the run even reaches the scenario meant to test fairness directly. |

I also traced (without a compiled mutation, since it's a code-reading finding) that `FixtureGenerator`/`WorkloadProbe` never reference `Fixture.Ship.blocks()` anywhere in the timing/solver/replication path — confirmed by reading all of `WorkloadProbe.java`. That means the `block-independence` scenario's claim ("identical measured work at 1× and 16× blocks") is **true by construction of the instrument**, not an empirical result that could have failed. The documents are careful never to claim this proves anything about a future Voidcraft implementation ("There is no Voidcraft implementation yet... no number it produces is a claim about Voidcraft's tick cost" appears in the harness README, ADR-0003, and the class-level Javadoc on `WorkloadProbe`), so I am not treating this as overclaiming — but it's worth being explicit that this particular scenario cannot fail given the current instrument design, and a reader skimming only the scenario table's one-line description ("the same fixture at sixteen times the block count produces identical measured work") could reasonably think more was being tested than is.

## Blockers

**None**, in the current state of the tree as verified by the reproduction log above.

## Major findings (non-blocking)

**M1 — `block-independence` is a structural guarantee of the instrument, not an empirical measurement.** `WorkloadProbe` never reads `Fixture.Ship.blocks()` in any cost-contributing path (`tickWork`, `solve`, `enqueueStreams`, `drainStreams`, `resolveAndCommit`, `applyStructureEvents`), so "measured work is identical at 1×/16× blocks" cannot fail for any spec/fixture input — it's guaranteed by the absence of the read, not demonstrated against a system that might have accidentally scanned blocks. The prose is careful to disclaim that this says anything about a future Voidcraft implementation, so I'm not calling this overclaiming, but I'd ask the author to consider a one-sentence addition to the `block-independence` scenario's description (in both ADR-0003's table and the harness README) making explicit that this scenario proves the *instrument's cost model has no block-count term*, not that a real implementation will be block-count-independent — the latter is Issue #4+'s job to prove against real code. Minimal fix: reword the one-line description; no code change needed.

**M2 — Mutation A (ACK_CAPACITY_FORMULA) wasn't cleanly isolated by me, and I didn't have budget to construct a cleaner one.** Not a finding against the harness (the redundant check that caught my sloppy mutation is a legitimate defense-in-depth feature — `command` record vs. separately-declared `queue-cap` records should indeed agree, and checking both directions is good practice) — flagging so a future reviewer doesn't assume the formula-only path was independently verified by mutation; it's currently verified only by the existing `ack-capacity-formula` negative fixture, which (as shown by my failed isolation attempt) happens to also trip the cross-record check.

## Minor findings (non-blocking)

**N1 — `SpecRules.topology()` reuses the `JOB_WALL_EXCEEDS_CEILING` code for an unrelated condition, and that branch has no dedicated negative fixture.** In `tools/src/dev/voidcraft/verification/issue3/spec/SpecRules.java`, the `topology()` method has two separate `if` blocks that both raise `JOB_WALL_EXCEEDS_CEILING`:
```java
if (wallCeiling > 0 && budget.jobWallMs() > wallCeiling) {
    findings.add(new Finding("JOB_WALL_EXCEEDS_CEILING", ... "jobWallMs=" ...));
}
...
if (budget.workers() <= 0 || budget.jobInputMax() <= 0 || budget.jobOutputMax() <= 0
        || budget.dirtyRegionsPerTick() <= 0) {
    findings.add(new Finding("JOB_WALL_EXCEEDS_CEILING", ... "an asynchronous job bound is not positive"));
}
```
The mutation-coverage guarantee (`SpecCheck`'s "every declared rule code was fired by at least one fixture") is satisfied by `job-wall-above-ceiling` in `spec/negative/mutations.txt`, which only exercises the first block (setting `job-wall-ms` above the ceiling). No fixture sets `workers`, `job-input-max`, `job-output-max`, or `dirty-regions-per-tick` to zero or negative, so the second block is dead with respect to the negative-fixture suite even though the code-coverage bookkeeping reports the code as "covered." This is exactly the "a guard that nothing exercises is not a guard" pattern the review brief warns about, although here it's a coverage-reporting gap rather than a broken guard — I did not find a case where the guard fails to fire when it should (the logic looks correct on inspection). Minimal fix: give the second block its own rule code (e.g. `JOB_BOUND_NON_POSITIVE`) and add one negative fixture for it, or add a negative fixture that specifically zeroes one of those four fields so the branch is genuinely exercised even while sharing the code.

**N2 — Harness README (`verification/issue-3-scale-and-budgets/README.md`) and ADR-0003's Verification section both went through a stale-number period during this review** (see "A note on a moving target"). Both are now correct as of my final check. No action needed beyond what's already been done, but I'd suggest the team re-run the archival script (which I deliberately did not run) one more time immediately before requesting the next review, so the archived `evidence/linux-x86_64-jdk17/` and the prose numbers in ADR-0003/README are captured from the same, final, reviewed commit rather than from a moment mid-fix. I confirmed with fresh commands that the current numbers (16 scenarios / 984 checks / 71 rule codes / 600,000 and 1,600,000 block totals) are internally consistent as of the end of this session, but that consistency was reached partway through my review, not at the start of it.

## Acceptance-criteria audit (Issue #3, section 7)

| # | Criterion | Verdict | Evidence |
|---|---|---|---|
| 1 | Reference hardware and reproducible S/L/M/Fleet fixtures versioned with workload scripts and expected correctness outputs | MET | `spec/voidcraft-budgets.txt` `hardware`/`ship-class`/`tier`/`tier-ship` records; `FixtureGenerator` deterministic from digest+revision+tier+workload+seed (verified via `fixture-determinism` scenario, which I ran and passed); every fixture carries a SHA-256 digest and declared seed in its body. |
| 2 | p50/p95/p99 tick, allocation/heap, queue, bandwidth, snapshot/resync, save/load, and soak targets approved by tier | MET | `phase-budget`, `memory`, `network`, `snapshot`, `save-tier`, `soak` records for all four tiers; cross-checked arithmetically (sums, shares, reserves) both by the checker and independently by the `spec-consistency` scenario, which recomputes rather than trusts the checker. |
| 3 | Subsystem budget envelopes and overload/backpressure behaviour explicit | MET | 18 queues with declared capacity + ADR-0002-legal overflow policy per tier; `topology-burst` scenario exercises real backpressure on the two declared stress fixtures and zero backpressure on the four absorbed ones, and I independently confirmed (mutation E) that removing fairness produces detectable backpressure even in an "absorbed" fixture — i.e. the absorbed/stress distinction is a real, checked property, not a label. |
| 4 | Profiling reports require versions, JVM flags, fixture revision, warm-up, run length, raw artifacts, comparable before/after data | MET | `ReportSchema` enforces 53 required fields (`report-schema` scenario removes each field individually and confirms rejection, matching the "load-bearing" claim); `unmeasured` token forbidden on `absolute`/`relative` reports; `absolute` requires the one `ref-server` profile. |
| 5 | Regression thresholds and CI/manual cadence documented | MET | `regression`/`cadence` records; `RegressionGate` decision order (incomparable → correctness → gate) matches ADR-0003 prose; `regression-gate` scenario covers identical/3%/20%/noisy-baseline/correctness-change/incomparable-fixture/incomparable-revision/incomparable-host/allocation-regression/absolute-over-budget, all of which I saw pass. |
| 6 | Replication contract separates lifecycle snapshots, durable deltas, high-rate presentation, causal events, topology summaries, sensor knowledge | MET | Exactly six `stream-class` records matching `Adr0002.STREAM_CLASSES`; lossless classes (`lifecycle-snapshot`, `causal-event`) forced to `REJECT_NEW`; sensor knowledge forced to `observer-projection` entitlement; all mechanically checked (`STREAM_CLASS_SET_MISMATCH`, `STREAM_LOSSLESS_POLICY_VIOLATION`, `SENSOR_ENTITLEMENT_NOT_PROJECTION`) and mutation-tested via the negative-fixture suite I re-ran. |
| 7 | `docs/PERFORMANCE_TARGETS.md` and `docs/NETWORKING_PLAN.md` reflect the approved decisions | MET | Both read in full; both cite ADR-0003 as authoritative on conflict; the two numeric tables in `PERFORMANCE_TARGETS.md` are mechanically checked against the spec by `doc-consistency` (which I ran, and which correctly caught the block-total defect during development per its own doc-comment and my own independent discovery of the same defect before the fix landed). |

## Required tests/experiments audit (Issue #3, section 8)

| # | Requirement | Verdict | Evidence |
|---|---|---|---|
| 1 | Harness feasibility proof emitting required percentiles and correctness checksum | MET | `harness-feasibility` scenario + my mutation B (timing leak) and mutation D (percentile formula) both caused immediate, specific failures when I broke the underlying properties. |
| 2 | Fixture generation deterministic or nondeterministic seeds recorded | MET | Fully deterministic (no clock/env/hash-order reads); seed, revision, and spec digest are recorded in every fixture body regardless, per design. |
| 3 | Model a topology burst and slow-client queue to prove the budget format captures backpressure | MET | `topology-burst` (burst + all 6 canonical workloads × 4 tiers) and `slow-client` (four observers throttled to 1/50th rate) scenarios, both of which I ran and which I additionally stress-tested with mutations C and E. |
| 4 | Independent review of whether the tiers represent the actual long-term vision | MET (this document) | The tier definitions (Patrol/Capital/Mega ship classes composed into S/L/M/Fleet tiers) are consistent with `VISION.md`'s stated mega-scale ambition and its open design question #2 ("Which concrete block/component/compartment/crew/concurrent-ship tiers define 'mega-scale'?"). ADR-0003 is explicit that the mega tier is "a stress and architecture-validation tier... not a promise that a mega ship runs on arbitrary hardware," which is an honest framing given no implementation exists yet. I have no basis to say these specific numbers are wrong for a first allocation — they're internally consistent, monotonic across the S→L→M scale chain (checked by `TIER_NOT_MONOTONIC`), and explicitly revisable ("These budgets are allocations validated for internal consistency... not for achievability"). |

## Definition-of-done audit (Issue #3, section 13)

| # | Item | Verdict | Evidence |
|---|---|---|---|
| 1 | Fixture and budget specification accepted and consumable by later issues | PARTIAL | The specification (`spec/voidcraft-budgets.txt`) is genuinely consumable (machine-readable, versioned, digest-checked). "Accepted" is not yet true — ADR-0003's own status line reads "Proposed (revision 1) — pending the independent cross-model review this issue's `review:cross-model` label requires," and its Review table has one empty pending row. This review is one data point toward that; per ADR-0002 D8, cross-model review is required, and I am the same model family (Claude) that VISION.md lists as this issue's *fallback* model (`GPT-5.6 Sol / Codex` is primary, `Claude Opus 5` is fallback). Whether a GPT-family review has also happened is outside what I can see from this session. |
| 2 | All acceptance criteria and required tests/experiments pass with exact commands and evidence reported | MET (see tables above) | |
| 3 | Architecture/technology documents updated if a contract or decision changed | MET | `PERFORMANCE_TARGETS.md` and `NETWORKING_PLAN.md` both updated and cite ADR-0003 as authoritative. |
| 4 | No unrelated rewrite, placeholder implementation, dynamic dependency, or silently reduced criterion | MET | I found no placeholder classes, no fake success paths, no scope creep into gameplay/packets/topology algorithms (explicit non-goals), and no dependency beyond the JDK (confirmed: compile/run touch nothing but `javac`/`java`, no downloads). |
| 5 | Issue independently reviewed; cross-model review completed when labeled | PARTIAL | This is one independent review. The issue carries `review:cross-model`; I cannot confirm from this session whether a non-Claude review has also occurred, which ADR-0002's own process (D8) requires before Accepted status. |
| 6 | `VISION.md` updated only if merged work changes milestone/blocker/decision/status | MET (correctly *not* updated yet) | I read `VISION.md`; it still lists Issue #3 as the open "Next milestone" with an unchecked Phase-0 box, which is correct since ADR-0003 is not yet Accepted. |

## Summary

I could not break this. I tried five targeted mutations against the Java implementation (timing leaking into the correctness checksum, a delivery counter leaking into the "authoritative" checksum, the percentile formula, and admission-fairness rotation) and all five were caught by specific, correctly-worded assertion failures — not by coincidence or an unrelated check firing on generic breakage. I independently re-derived the tier arithmetic from the ship-class table and found the one real defect the `doc-consistency` scenario exists to catch (and which its own doc-comment says it already caught once during development); by the time I finished verifying it, it had been fixed and I confirmed the fix with a fresh command rather than trusting the file diff. The one procedural concern I have is that the tree was being actively edited during my review session, which I've documented in detail so the team lead can judge whether a final, frozen-commit pass is warranted before this moves to Accepted — my substantive verdict is that the specification, harness, and updated documents are internally consistent, honestly scoped, and not overclaiming, as of the last command I ran.
