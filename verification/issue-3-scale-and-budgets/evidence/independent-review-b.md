# Independent review B — Issue #3: scale tiers, budgets, fixtures, replication contract, profiling policy

- **Reviewer:** Independent adversarial reviewer B, Claude Fable 5 (Anthropic Claude model family). I did not write any of the work under review.
- **Date:** 2026-08-11
- **Reviewed:** ADR-0003 revision 1 (Proposed), `spec/voidcraft-budgets.txt`
  (sha256 `95161b29…64d7b2`), the `verification/issue-3-scale-and-budgets` harness,
  `docs/PERFORMANCE_TARGETS.md`, `docs/NETWORKING_PLAN.md`, against the exact
  Issue #3 body fetched from GitHub, accepted ADR-0002, `AGENTS.md`, and `VISION.md`.
- **Brief:** scalability, performance realism, networking, reproducibility. Try to break it.
- **Note on tree state:** the working tree was still being edited during this review
  (the tier block-count fix 604,000 → 600,000 and `DocumentCheck.java` landed at
  ~23:13–23:15 UTC, after the evidence archive at 23:03). Everything below was
  verified against the tree as of ~23:19 UTC.

## Verdict

**BLOCKERS (3 blocking, 6 major, 6 minor).**

None of the three blockers is architectural; all have small, local fixes. The
budget arithmetic is sound — I recomputed every table independently and found no
numeric error in the current documents or the spec. The fixture generator is
genuinely deterministic under every attack I tried. Six of my seven harness
mutations were caught. The record's honesty framing (allocation-to-be-tested vs
measurement, one absolute host, instrument mode) is real and enforced, not
decorative.

## Reproduction

On `kizek-claude` (the archived `harness-host-a`), JDK 17.0.19:

```bash
cd verification/issue-3-scale-and-budgets
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
D=$(mktemp -d); mapfile -t S < <(find tools/src -name '*.java'|sort)
"$JAVA_HOME/bin/javac" -Xlint:all -Werror -d "$D" "${S[@]}"        # clean, 21 sources
"$JAVA_HOME/bin/java" -cp "$D" ...spec.SpecCheck --spec spec/voidcraft-budgets.txt \
    --mutations spec/negative/mutations.txt                         # PASS, 71/71 codes, 0 findings
"$JAVA_HOME/bin/java" -cp "$D" ...issue3.Main --spec ... --mutations ... \
    --traces "$D/traces" --fixtures "$D/fixtures" \
    --document ../../docs/decisions/0003-...md \
    --document ../../docs/PERFORMANCE_TARGETS.md                    # PASS
```

Result: **16 scenarios, 984 checks, RESULT: PASS**, exit 0. Note the `--document`
arguments: the current `Main.java` refuses to run without them, so the reproduce
command printed in ADR-0003 §Verification no longer works as written (part of
Blocker B1).

Regenerated fixture manifests and the archived tier-S fixture body are
byte-identical to `evidence/linux-x86_64-jdk17/fixtures/` across separate JVMs.

## Arithmetic audit (independent recomputation)

Every number below recomputed by hand/script from `spec/voidcraft-budgets.txt`,
not taken from the checker.

**Phase sums (ms, p95).** S: 0.20+0.15+0.30+0.30+0.50+0.80+1.20+0.70+0.70+0.85+0.30
= **6.00** (12%). L: 0.50+0.40+0.90+0.90+1.80+2.60+3.60+2.00+2.00+2.60+0.70 =
**18.00** (36%). M: 0.80+0.60+1.30+1.20+2.60+3.60+5.20+2.60+2.80+3.40+0.90 =
**25.00** (exactly 50%). Fleet: 0.80+0.70+1.10+1.40+2.20+3.00+4.20+2.40+2.20+3.00+1.00
= **22.00** (44%). Reserves 44/32/25/28 ms, all ≥ 25. ✔ All match the declared totals.

**Tier composition.** Components 600/3,600/9,600/7,800; compartments
120/720/1,920/1,560; blocks 100,000/**600,000**/**1,600,000**/1,300,000; active
systems 96/336/736/768 — all follow from the ship mix. ✔ (The 604,000/1,604,000
values I read in both documents at the start of this review were wrong by 4,000;
they were corrected to 600,000/1,600,000 mid-review and are now mechanically
checked by the new `doc-consistency` scenario. The fixture always carried the
correct values.)

**System-kind sums.** Patrol 2+6+4+4+2+2+1+1+2 = 24 ✔; capital = 120 ✔; mega
40+6+48+96+96+12+4+32+66 = 400 ✔.

**Acknowledgement formula** `desired + validation + 2×(desired+action)`:
8+64+48=120, 8+128+48=184, 8+192+48=248, 8+256+48=312 ✔. **Completion**
`pending+workers`: 65/258/771/515 ✔.

**Memory.** Alloc rate = per-tick × 20: 8,000/40,960/96,000/80,000 KiB/s ✔.
Retained ≤ 25% of 12 GiB (3,072 MiB): 64/384/1,280/1,024 ✔. Mega
1,280 MiB ÷ 9,600 components = 136.5 KiB ✔ ("roughly 136" is honest).

**Network.** Burst ≤ ceiling×20: 72≤320, 192≤320, 288≤400, 384≤480 ✔.
Aggregate egress ≤ ½ × 250 Mbit/s (= 15,258.8 KiB/s): 192 / 2,048 / 4,608 /
**8,192** KiB/s ✔ (fleet figure matches the ADR exactly).

**Snapshot.** Rate = 8 KiB × 1 × 20 = 160 KiB/s → 0.80 / 4.80 / 12.80 / 9.60 s,
all inside the declared 2/6/15/10 s ✔. Constrained client: ½ × 5 Mbit/s =
305.2 KiB/s; baseline+p95 = 184/224/256/**288** KiB/s ✔ — the fleet tier passes
with only 5.6% headroom, so this check is meaningful, not trivial.

**Save.** Tier totals 384/1,920/4,480/4,224 KiB ✔; at the declared 100 MiB/s the
writes need 3.75/18.75/43.75/41.25 ms against windows of 250/1,500/5,000/4,000 ms ✔.

**Journal caps binding.** Global < per-ship × ships at every tier (e.g. fleet:
4,096 < 8,192 detail; 2,048 < 4,096 aggregate) ✔.

**Idle.** Fleet 15 µs × 16 = 0.240 ms ≤ 0.80 ms P0 ✔ (M: 0.140; L: 0.090; S: 0.060) ✔.

**Cross-budget consistency (topology throughput vs declared workloads).** Using
the model's own worker throughput (workers × ⌊50 ms / wall⌋ jobs per tick):
S 12, L 12, M 12, Fleet 18 jobs/tick. Combat dirty production (structure edits ×
~2 regions + one region per committed plan): S ≈3.2, L ≈4.8, M ≈5.6, Fleet
≈12.8/tick — all inside throughput, consistent with "absorbed". Damage-burst at M:
~14 plans/tick × E[plan]≈27.7 units ≈ 388 units vs the 320 commit budget — over
budget, consistent with its declared stress status; at S the commit budget
absorbs the burst (~37 vs 64) but the topology path saturates (~40 dirty/tick vs
12 jobs/tick), so the stress declaration still holds. The declared
absorbed/stress column is arithmetically coherent at all 24 tier×workload pairs.

**Sampling.** 24 h × 20 t/s = 1,728,000 ticks ✔; 4,096 log buckets over
1 µs–2 s give ≤ 0.36% bucket-edge error, inside the 1% tolerance ✔.

No numeric inconsistency found in the current spec or documents.

## Reproducibility attacks

- Two separate JVM invocations: all 24 fixture digests identical; identical to
  the archived manifest.
- Turkish locale (`-Duser.language=tr`), `TZ=Pacific/Kiritimati`, `-Xmx256m`,
  `-XX:+UseSerialGC`: all 24 digests identical. (The Turkish-İ trap is avoided by
  `Locale.ROOT` throughout; generation containers are `TreeMap`/insertion-ordered.)
- Grep audit: no `Math.random`, no clock reads in generation, no hash-order
  iteration feeding output. `System.nanoTime` feeds only timing samples, which
  are excluded from both checksums.

Fixture determinism holds. The seed, revision, and spec digest are in the body
as claimed.

## Mutation log

Spec-rule sweep (author's own): 70 negative fixtures re-run by me, each produced
exactly its declared code set, 71/71 codes fired, zero findings on the approved
file. ✔

My seven harness mutations (fresh copy per mutation, full suite run):

| # | Mutation | Where | Result |
|---|---|---|---|
| 1 | Refused topology rebuild silently drops its region | `WorkloadProbe.publishTopology` | **CAUGHT** — `tier-s-patrol/damage-burst lost no topology obligation (expected 21542, got 23931)` |
| 2 | Admission rotation replaced with fixed order (`rotation = 0`) | `WorkloadProbe.resolveAndCommit` | **CAUGHT** — starved ships' plans back up until `tier-fleet/combat … refused no interaction (expected 0, got 956)` |
| 3 | Lossless class drops without flagging resync | `WorkloadProbe.enqueueStreams` REJECT_NEW arm | **CAUGHT** — `a refused lossless payload flagged the observer for resync instead of leaving it wrong` |
| 4 | Correctness checksum folds in `System.nanoTime()` | `WorkloadProbe.step` | **CAUGHT** — repeat-run checksum equality fails |
| 5 | Warm-up state leaks (remove `resetModelState()`) | `WorkloadProbe.run` | **CAUGHT** — warm-up-length checksum equality fails |
| 6 | Histogram silently clamps out-of-range samples into edge buckets | `SampleStore.record` (SampleStore.java:87–95) | **SURVIVED** — full suite: 16 scenarios, 984 checks, RESULT: PASS |
| 7 | Over-budget plan never admitted (drop `first ||`) | `WorkloadProbe.resolveAndCommit` | **CAUGHT** — `tier-s-patrol/combat … refused no interaction (expected 0, got 846)` |

## Blockers

### B1 — The archived evidence does not match the source tree under review

- **Repro:** `evidence/linux-x86_64-jdk17/verification-inputs.sha256` records
  `Scenarios.java` = `dd5c15e6…`, `Main.java` = `21065faa…`, run script =
  `d2b45ca0…`; the current files hash `96d0723d…`, `ddd110b0…`, `7994c6fa…`, and
  `spec/DocumentCheck.java` (created 23:13, after the 23:03 archive) is absent
  from the manifest entirely. The archived run reports **15 scenarios, 977
  checks**; the current tree produces **16 scenarios, 984 checks** (the new
  `doc-consistency` scenario's 7 checks). ADR-0003 line 608 states "**15
  scenarios, 977 checks**" as a Measurement, and its scenario table omits
  `doc-consistency`; the ADR's printed reproduce command also no longer works
  because `Main.java` now refuses to run without `--document` arguments.
- **Criterion violated:** Definition of Done — "All acceptance criteria and
  required tests/experiments pass with exact commands and evidence reported";
  ADR-0002 D8 record honesty ("a record must not claim a review/evidence that
  has not been archived"). The Measurement paragraph currently describes a run
  of a harness revision that no longer exists.
- **Minimal fix:** re-run `./scripts/run-scale-budget-verification.sh
  linux-x86_64-jdk17` on the final tree; update ADR-0003's Verification section
  (scenario count, check count, scenario table row for `doc-consistency`, and
  the reproduce command with the `--document` arguments); re-archive. Also make
  the sentence in Consequences — "recorded in `VISION.md` as one" (the missing
  `ref-server` blocker) — true at merge: `VISION.md`'s blocking-dependencies row
  does not currently mention it.

### B2 — Mutation survivor: the histogram can silently clamp out-of-range samples

- **Repro:** replace `SampleStore.record`'s underflow/overflow branches
  (SampleStore.java:87–95) with a clamp into the edge buckets. Full suite:
  16 scenarios, 984 checks, **RESULT: PASS**.
- **Why it passes:** `percentile-correctness` asserts
  `histogramUnderflow() == 0` and `histogramOverflow() == 0`
  (Scenarios.java:423–426) — assertions that are vacuously true under the
  mutation, because no scenario ever feeds a sample outside 1 µs–2 s. The
  mechanism SampleStore's own contract states ("counts underflow and overflow so
  a run outside the configured range is visible instead of silently clamped")
  is never exercised, and D9's bounded-histogram design depends on it: a future
  2.5 s stall tick would be reported as a 2 s tick with no trace.
- **Criterion violated:** stated invariant with a surviving mutation (review
  brief threshold); Issue #3 §6 "Measurements include correctness checks…" — an
  instrument that silently mis-buckets its worst samples fails its own
  correctness bar.
- **Minimal fix:** two checks in `percentile-correctness`: record a 0.5 µs and a
  3 s sample into a scratch store and assert the underflow/overflow counters
  each increment (and, optionally, that `maximumNanos()` still reports the true
  maximum, which it does).

### B3 — No p50 tick target is approved, though the acceptance criterion names p50

- **Repro:** acceptance criterion 2 reads "**p50**/p95/p99 tick, … targets are
  approved by tier." The `tier-total` grammar
  (`spec/voidcraft-budgets.txt:19,259–262`) carries voidcraft/server p95 and p99
  only; no p50 target exists anywhere in the spec, ADR-0003, or
  `PERFORMANCE_TARGETS.md`, and no regression threshold gates p50
  (`regression` records cover tick-p95/tick-p99 only). `tick-p50-us` is a
  required *report* field, but a reported number with no approved target is, by
  this record's own standard, a comment.
- **Criterion violated:** acceptance criterion 2, with no recorded narrowing —
  `AGENTS.md` prohibits silently reduced criteria.
- **Minimal fix (either):** add per-tier voidcraft p50 budgets to `tier-total`
  with a rule (`TIER_PERCENTILE_ORDER` already half-exists) and a negative
  fixture; **or** add an explicit, argued decision to ADR-0003 that p50 is
  report-only and carries no gate (and why), so the reduction is recorded rather
  than silent. Either satisfies the criterion; the second is one paragraph.

## Major findings (non-blocking)

1. **The resync overflow-restart path is never exercised, and the mega tier has
   zero arithmetic margin.** `resyncBaselineRestarts` is 0 in every archived and
   reproduced trace; no scenario asserts the "overflow abandons and restarts the
   baseline" behaviour (ADR-0003 D5; WorkloadProbe.java:749–755) ever fires, and
   the mega late-join run (Scenarios.java:902–911) asserts only `resyncFlags > 0`,
   not completion or restart. Arithmetically: the M baseline is 2,048 KiB ÷
   8 KiB/tick = **256 ticks**, exactly the 256-entry delta buffer — one buffered
   delta per tick during a combat-rate transfer overflows at the completion
   boundary, and every restart faces identical arithmetic (a potential late-join
   livelock at M under combat, worsened by the 10 s restart interval). No spec
   rule ties `resync-buffer-capacity` to baseline-ticks × delta rate, though the
   checker ties every comparable pair elsewhere. Fix: add a margin rule (e.g.
   buffer ≥ baseline-ticks × declared-delta-rate × safety factor, which the
   current M numbers would fail at 1 delta/tick) or resize; add a scenario that
   forces at least one restart and then completes.
2. **A needed resync can be silently lost at transfer saturation.**
   `beginResync` returns without setting any state when `activeTransfers >=
   concurrentTransfers` (WorkloadProbe.java:851–852), so a fifth observer whose
   causal-event queue refuses while four transfers are active loses the event
   with no resync flag — precisely the "left believing nothing happened" failure
   D6 prohibits — unless a later overflow happens to recur. The slow-client
   scenario degrades exactly **4** observers (Scenarios.java:810), equal to
   `snapshot-concurrent-transfers 4`, so this path is never tested. Fix: persist
   a per-observer resync-pending flag (one bit, bounded) consumed when a slot
   frees; add a 5-slow-observer variant.
3. **`resync-min-interval-s` is consumed by nothing.** No rule reads it, the
   model does not enforce it, and no scenario exercises it — by the record's own
   standard ("a report field nobody checks is a comment") it is currently prose
   with a number attached. Same applies to the soak "≤ 2 resyncs per
   observer-hour" at the model level (declared, rule-bounded in `soak`, but never
   measured by a scenario).
4. **The regression gate enforces "approved absolute budget" for tick p95/p99
   only.** RegressionGate.java:113–127 checks the tier's voidcraft p95/p99; an
   `absolute` run over its allocation, retained-heap, per-observer-bandwidth,
   snapshot, or save budget passes the gate. D9's "approved absolute budget |
   0% | fail the gate" row reads as generic. Fix: extend the absolute branch to
   the other per-tier budgets the spec declares, or scope the D9 row explicitly.
5. **No baseline-transfer slot reclamation.** Four concurrent transfers is a
   hard cap with no timeout/abandon policy in spec or ADR; four stalled or
   malicious clients could hold the slots and deny every later late-join — a
   slow-client *isolation* gap on the server side (the model cannot exhibit it
   because its transfers progress at server rate regardless of the client). Fix:
   declare a transfer progress timeout policy value with a rule.
6. **Status wording is ahead of process.** `PERFORMANCE_TARGETS.md` ("Issue #3
   accepted ADR-0003", "Phase 0 — Done") and `NETWORKING_PLAN.md` ("approved for
   Phase 0") assert acceptance while ADR-0003 is Proposed pending this review.
   Acceptable only if acceptance genuinely precedes merge; verify at ship time
   together with B1.

## Minor findings (non-blocking)

1. **Entities are declared and then unused.** Ship classes declare 8/40/120
   entities; no tier total, no budget, no fixture content, and no rationale
   references them — blocks got an explicit "budgeted against nothing" argument,
   entities did not, and the issue scope names entity counts.
2. `doc-consistency` checks only the two marked tables (phase-budgets,
   tier-totals). The memory, network, snapshot, mutation, journal, save, and
   soak tables in both documents are unchecked prose. I hand-verified all of
   them — currently correct — but the mechanism that caught the 604,000 defect
   does not protect them.
3. The mega late-join completion is recorded in the trace (`restarts=0
   completed=1`) but not asserted; add `resyncCompleted >= 1` (ties into major #1).
4. Constrained-client arithmetic covers baseline + steady p95 only; the fleet
   burst allowance alone (3 × 128 = 384 KiB/s) exceeds the 305 KiB/s half-link
   budget of the constrained client, so a burst is not deliverable to that
   client within policy. Worth one sentence in D5 stating bursts are not
   guaranteed on the constrained profile.
5. `histogramPercentileNanos` returns the bucket's lower edge (≤ 0.36% low
   bias); within the approved 1% tolerance, fine — noting so the 1% is understood
   as one-sided in practice.
6. The archived expected correctness checksums exist only for the scenarios'
   own runs (S/L feasibility, burst); other tier×workload pairs have archived
   fixture digests but no reference checksum. Adequate — the checksum embeds run
   options — but worth stating.

## What the harness claims vs what it proves

The README's "what it cannot do" section is close to complete and unusually
honest (no Voidcraft, no Minecraft/VS, instrument-only timings, thin
budget-format models, deferred-work counts events). Two omissions found: it does
not state that the resync overflow/restart and min-interval behaviours are
declared but unexercised (major #1/#3), and it does not state that out-of-range
histogram behaviour is untested (B2). With those added, the section would match
the evidence exactly. I found no number in ADR-0003 presented as a measurement
that is actually an assumption — the Fact/Measurement/Inference/Policy labeling
held up everywhere I checked except the stale 15/977 Measurement (B1).

## Required experiment: do the tiers represent the long-term vision?

**Substantially yes.** Composing tiers from three declared ship classes rather
than inventing per-tier ships is the right structure, and the class sizes are
coherent with VISION.md: a 1,000,000-block, 1,200-compartment, 6,000-component
mega ship is a genuine multi-deck "place"; component density (0.6%) is uniform
across classes; L as the primary multiplayer gate matches the stated target
experience (a capital engagement with a patrol screen); Fleet correctly stresses
many-ships/many-observers rather than one big ship; and the mega tier is
honestly framed as architecture validation, not a promise, with the 50% ceiling
and the unmeasured 25 ms reserve named as the largest assumption and assigned to
Issue #5. The block-independence result is the single most vision-relevant proof
in the harness: it demonstrates the tier definitions do not smuggle
block-proportional work.

Two honest gaps, neither blocking:

- **No tier contains two mega ships.** The vision's endgame — "enemy ships use
  the same simulation framework and suffer the same physical failures" plus a
  mega-scale player vessel — implies a mega-vs-mega engagement as the true
  worst case, and it is representable in no tier (M has one mega; Fleet has
  none). If nothing is super-linear, M arguably bounds it, but that argument is
  currently implicit. The record should say explicitly whether M is claimed to
  bound a two-mega engagement or whether that scenario is deliberately out of
  scope until Phase 16/17.
- **120 entities on a 1,200-compartment mega** is defensible as *active*
  entities but reads thin against "a coordinated human crew, a mixture of humans
  and NPCs" walking a physical ship; since entities are otherwise unused (minor
  #1), the tier experiment cannot currently falsify that number.

With 48 observers at M and 64 at Fleet, the observer counts are adequate for the
multi-crew vision at this stage. No tier is mis-sized badly enough to demand
resizing before Issue #5's real measurements exist.

## Summary for the author

Fix B1 (re-run and re-archive, update the ADR's verification numbers, scenario
table, reproduce command, and the VISION blocker entry), B2 (one two-line
scenario check), and B3 (p50 rows or one recorded paragraph), and this reviewer
has no remaining objection to acceptance. Majors 1–2 (resync margin and the
lost resync flag) are the items I most want addressed before Issue #49 inherits
this contract, because they sit exactly where a real mega-tier multiplayer
session will hurt.
