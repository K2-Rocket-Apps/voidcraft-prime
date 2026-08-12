# Issue #5 cross-model audit

Independent audit by **Claude Sonnet 5**, a different model from the one that
wrote the change (Claude Opus 5). Read-only; no files were modified.

A Codex (`gpt-5.6-sol`) audit was attempted first and refused by the provider —
`You've hit your usage limit … try again at Aug 17th, 2026` — so this is a
different-model audit rather than the different-vendor audit ADR-0001's own
review used. That distinction is recorded in
[`disposition.md`](disposition.md) rather than glossed.

The audit ran twice: once against the tree as it stood shortly before the first
merge, and again against merged `main` at `ccfb015` after it. The first pass is
below; the second is in
[Second pass](#second-pass-against-merged-main). Some of the first pass's
findings about uncommitted files and unfilled ADR sections were already resolved
by the time it returned. Those are marked as such in the disposition; nothing has
been removed from either report.

## Report, verbatim

### Per-acceptance-criterion verdicts

| # | Criterion | Verdict | Evidence relied on |
|---|---|---|---|
| 1 | Client/dedicated-server combinations boot and shut down cleanly | **Established** | All 6 `evidence/*/run-environment.txt` have `startedAt`/`finishedAt`; `matrix.txt` shows all cells `completed`; `LifecycleEvidenceCheck.checkShutdown` requires a `server-stopped` after the last `server-started` and I ran `./gradlew checkLifecycleEvidence` live — 0 findings against the real (currently uncommitted) evidence tree. |
| 2 | Two clients join, observe shared lifecycle/transform state, disconnect, reconnect | **Established** for the `*-full` cells (2 clients); **N/A by design** for the 4 `*-backend` cells (1 client, documented in README as intentional). `evidence-clientB.jsonl` shows two `client-probe-initialised` records (pre/post reconnect); `checkClientAgreement` cross-checks server vs. client Y position at `post-restart` (≤2 block tolerance). |
| 3 | Ship survives unload/reload and save/restart with documented identity observations | **Established**. `ship-stamped` record shows a custom `ShipMarkerAttachment` stamped before restart; `checkRestart` verifies the same marker comes back after the 2nd `server-started`. Real data: shipId stays `3` across the whole `conservative-krunch-classic-full` run (85 `ship-world` samples, one distinct id). ADR-0005 O4's claim that VS never unloads the ship server-side (even with no players connected) matches `post-restart-no-players` record (`allShipCount:1`) directly. |
| 4 | Force/cadence/thread probes publish measurements without cross-thread world access | **Established**. Read `ForceProbeAttachment.java` in full: it only touches `PhysShip`/JOML primitives inside `physTick`, never a `Level`. Confirmed in real data across all 3 backend variants: every `physics-sample` has `physicsThread:"Physics thread"`, `drainedOnThread:"Server thread"` — genuinely distinct fields captured on the physics thread and written by the server thread, not fabricated. `checkPhysicsThread` fails if either collapses onto the same thread, and its two failure paths each have a passing unit test. |
| 5 | Split/merge/connectivity behavior and attachment/ID consequences captured, including unsupported cases | **Established**, and honestly qualified. `checkConnectivity` gates on mass dropping on split / returning on merge, and that ship count doesn't change (ADR-0001's "split ≠ ship split" claim, tested against a live server rather than assumed). Unsupported cases (native/backend failures) are captured under `evidence/unsupported/` and correctly *excluded* from the judged set (no `run-environment.txt` there), matching the evidence README's own claim. |
| 6 | Every approved physics backend and Loader/API candidate has pass/fail evidence and a **selected support policy** | **Partial, and the weakest criterion**. Both matrices (conservative/candidate) × all 3 backends produced 6 completed runs. But: (a) **no evidence anywhere — not `run-environment.txt`, not `evidence-server.jsonl`, not `log-signatures.txt`, not the raw `server-minecraft.log.gz` — records which backend actually loaded**, only `requestedBackend` (the config value ADR-0001 explicitly says is "not proof of the active pipeline"). The checks that gate a backend cell (`checkMotion`, `checkForce`) are backend-agnostic and would pass identically if VS silently fell back to `KRUNCH_CLASSIC`, which the harness's own `n4-invalid-backend-name` negative experiment proves VS does silently (no hard failure) for an unrecognized backend name. So "every backend has pass/fail evidence" currently means "every requested-backend config booted and produced generic ship physics," not "each backend was confirmed to run." (b) The "**selected support policy**" itself — ADR-0005's `## Decision` section — is a literal unfilled placeholder (`<!-- Filled from the observations. -->`), as are `### O7 — Backends and matrices` and `### O8 — Negative native and backend experiments`. So even setting aside (a), the policy this criterion asks for has not been written yet. |
| 7 | Failures are actionable, no corrupted worlds or hanging native processes | **Established**. `evidence/unsupported/native-failures/summary.txt` gives exact `UnsatisfiedLinkError` messages, ELF-class mismatches, JNA temp-dir failures per case; `cleanup` section: `strayProcessesAfterExperiments=none`; `cleanup-recovery-boot` shows `worldRecovered=1`. |

### Findings

**Critical**

1. **`docs/decisions/0005-...md` §"## Decision" is empty**, and marked `<!-- Filled from the observations. -->`. The ADR's status line says `**Status:** Accepted` with today's decision date, but the actual backend/matrix support policy — what criterion 6 requires — doesn't exist in the document yet. `### O7` and `### O8` are likewise unwritten. Fix: either don't mark the ADR Accepted until Decision/O7/O8 are written, or finish them before calling Issue #5 done.

2. **No backend-identity assertion anywhere in the harness.** `verification/issue-5-vs-lifecycle/src/probe` never calls `isUsingDummyPhysics()` or anything backend-identifying; `LifecycleEvidenceCheck.java` never reads `requestedBackend` from `run-environment.txt` to differentiate checks; grepped all 3 backend-cell `log-signatures.txt`/`server-minecraft.log.gz` for `Jolt`/`PhysX`/backend-confirmation lines — none exist beyond the `KRUNCH_CLASSIC` default-config warnings that appear identically in all cells. Given `n4-invalid-backend-name` proves an unrecognized backend value is silently corrected to `KRUNCH_CLASSIC` with `gradleExitStatus=0`/`serverFinishedStarting=1` (no hard failure), the harness currently cannot distinguish "Jolt ran" from "Jolt silently fell back to Classic." This is precisely the risk ADR-0001 named ("the command's config value is not proof of the active pipeline") and the driver script even quotes that line in a comment without closing the gap — it says "the run is judged on behaviour," but the behavioral checks (`checkMotion`, `checkForce`) are generic across all three backends.

**Important**

3. **AGENTS.md's own gate table isn't satisfied for the new gate.** This change adds `checkLifecycleEvidence` to `AGENTS.md`'s baseline-gate table, whose adjacent row for `scripts/gate-failure-experiments.sh` says that script proves "every gate above still fails on a seeded defect." `scripts/gate-failure-experiments.sh` was not touched by this diff — the new gate has never been exercised through the repo's own established seeded-defect convention, only through the build-tools unit tests (which I ran fresh: `BUILD SUCCESSFUL`, all pass — that's real but is a different, narrower proof than the repo's own standard for this table).

4. **Evidence is currently uncommitted and mid-edit.** At the time of this review: all 6 run directories + `evidence/unsupported/` + `evidence/matrix.txt` are untracked; `docs/decisions/0005-...md`, `docs/TECHNOLOGY.md`, and `scripts/run-issue5-matrix.sh` are modified-but-uncommitted. The uncommitted script change (strips `.so`/`.class` blobs) has **not** been applied to the evidence already on disk — `n3-corrupted-native/libKrunchJni64.so` and `libKrunchJni64-corrupt.so` (14 MiB native libraries) are still sitting there uncommitted. If this gets committed as-is, two 14 MiB binaries land in git history that the harness's own author just decided shouldn't be there.

**Minor**

5. `evidence/README.md` describes `evidence-server.jsonl` as containing "every observation the dedicated-server probe made, one JSON object per line." For connectivity, that's not literally true: raw `vs-split-event`/`vs-merge-event` records total 125 across the entire `conservative-krunch-classic-full` run, while the mark-time cumulative counters reach 583/296 by the end — meaning most individual connectivity events are counted but never logged as their own record. Not a checker bug, just an undocumented sampling behavior a reader could be misled by.

6. ADR-0005 O5's "several hundred connectivity events in about two seconds" for fixture assembly: the cumulative-counter delta at that phase is 284 (100 split + 184 merge) — fair as "several hundred" — and the sampled raw events in that window do span ~1.75s. I could only check this against a decimated sample (see #5), so treat as corroborated-but-not-exhaustively-verified.

7. Cosmetic: 0-byte `client-b.log` files are written even for `--profile backend` runs that only use one client. Harmless — `checkClients` only requires `clientA` for non-`full` profiles.

### Direct answers

**Did I find any unfalsifiable check?** No. I read `LifecycleEvidenceCheck.java` in full and cross-referenced every `new Finding(...)` code against `LifecycleEvidenceCheckTest.java`'s test methods — every code I found has at least one test that mutates a passing fixture and asserts that exact code appears. I was specifically suspicious of `checkPhysicsThread`'s `drainedOnThread` field (worried it might not exist in real probe output, making that half of the check dead code) — checked `SmokeProbe.java` and grepped all 6 real evidence files: the field is genuinely emitted by the probe and present in production data, not just the synthetic fixture. I ran the build-tools tests fresh: `BUILD SUCCESSFUL`. I also ran `checkLifecycleEvidence` live against the real evidence tree: `findings: 0`, `CLEAN`.

**Did I find any claim the evidence does not support?** The strongest one is Critical Finding #2: ADR-0001's requirement for "actual-backend/non-dummy assertions" is not met — the evidence supports "a server configured for each backend booted and exhibited ordinary ship physics," not "each of the three distinct backends was confirmed active." Everything else I checked (O2 attachment survival, O3 thread separation, O4 server-vs-client unload asymmetry, O6 tick-timing table, restart identity, split/merge mass-not-count behavior) I was able to independently verify against the raw JSONL and logs and found it accurately described, generally well-hedged as "observation" vs. "policy," and not overstated.

## Second pass, against merged `main`

Re-run against `main` at `ccfb015` ΓÇö the state PR #54 merged, one commit before
the review fixes in PR #55 landed. Verbatim.

> VERIFICATION PERFORMED JUST NOW, against the checked-out `main` branch (= origin/main, clean working tree, HEAD ccfb015):
>
> - `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew :voidcraft-build-tools:test --console=plain --rerun` ΓåÆ BUILD SUCCESSFUL
> - `./gradlew checkLifecycleEvidence --console=plain --rerun` ΓåÆ `findings: 0`, `CLEAN: the committed Issue #5 evidence satisfies every check.`
> - Confirmed `MULTIPLE_PHYSICS_THREADS` check exists in `LifecycleEvidenceCheck.java`.
> - Confirmed `scripts/gate-failure-experiments.sh` now runs a "9/9 lifecycle evidence gate" seeding `NO_CLEAN_SHUTDOWN` against `checkLifecycleEvidence`.
> - Read the merged `ADR-0005` in full: `### O7` and `### O8` and `## Decision` (D1-D5) are now written, not placeholders.
>
> ACCEPTANCE CRITERIA VERDICTS (against origin/main):
>
> 1. Boot/shutdown clean ΓÇö ESTABLISHED
> 2. Two clients join/observe/disconnect/reconnect ΓÇö ESTABLISHED (full-profile cells)
> 3. Ship survives unload/reload/restart, identity documented ΓÇö ESTABLISHED
> 4. Force/thread probes, no cross-thread world access ΓÇö ESTABLISHED, and strengthened: a self-found race (per-ship state assumed single-threaded `physTick`) is now synchronized, with `MULTIPLE_PHYSICS_THREADS` as a gate against regression
> 5. Split/merge/connectivity + unsupported cases captured ΓÇö ESTABLISHED
> 6. Every backend + both matrices have pass/fail evidence and a selected policy ΓÇö ESTABLISHED, materially improved from what I reviewed pre-merge. `O7`'s six-cell table now shows backend-distinguishing numbers (`Force reached`: -32.30/-34.46/-38.54 for Classic/PhysX/Jolt, consistent in direction across both Loader/API matrices) ΓÇö real circumstantial evidence the three backends behaved differently, not just "something booted." `Decision` D2 explicitly states no backend is canonical and why; D3 reclassifies the upgrade candidate as runtime-qualified with the specific MixinExtras concern retired. Important honest note: D4 rule 6 explicitly names the exact gap I'd flagged pre-merge ΓÇö the harness verifies requested config, not the effective backend ΓÇö and converts it into a concrete forward requirement rather than papering over it. That's the right way to handle a real limitation, and I consider criterion 6 established with that caveat documented rather than hidden.
> 7. Failures actionable, no corruption/hanging processes ΓÇö ESTABLISHED
>
> UNFALSIFIABLE CHECKS: none found, before or after merge.
>
> UNSUPPORTED CLAIMS: none remaining that I can find. The one gap I flagged pre-merge (backend-identity assertion) is now explicitly disclosed as a limitation in D4 rather than claimed as solved ΓÇö that's accurate, not an overstatement.
>
> INDEPENDENT CROSS-CHECK WORTH NOTING: before reading `disposition.md`, I had independently computed (pre-merge, from raw JSONL) that fixture assembly emits 284 connectivity events in ~1.75s and that the ship-unloaded/teleport phase emits 483 more. `D4` rule 5 states "Assembling 49 blocks emitted 284 of them in about two seconds, and a player teleporting across the world emitted nearly 500 more" ΓÇö an exact match to numbers I derived independently by querying the raw evidence myself.
>
> Net: I have no blocking objections to origin/main as merged.

### What is not adopted from the second pass, and why

**Criterion 6 is not upgraded to established.** The audit's reasoning for the
upgrade is the `Force reached` column, read as "consistent in direction across
both Loader/API matrices". A second, independent run of the whole matrix ΓÇö the
evidence committed in PR #55 ΓÇö shows that column is sampling artefact:

| Backend | `Force reached`, first run | second run |
|---|---:|---:|
| `KRUNCH_CLASSIC` (conservative) | -32.30 | -31.40 |
| `KRUNCH_PHYSX` (conservative) | -34.46 | -31.40 |
| `KRUNCH_JOLT` (conservative) | -38.54 | -36.92 |

Classic and PhysX land on the same number in the second run, and the ordering the
audit relied on does not survive. That column comes from game-tick samples two
seconds apart; it moves by several blocks between runs and cannot separate a
backend from scheduling noise. The pre-merge review said exactly this, and it was
right.

What does survive is the 60 Hz physics-thread peak, which reproduced to four
decimals across both runs and is what O7 now rests on. Criterion 6 therefore
stays **partial**, and the limitation stays stated in O7 and D4 rather than being
retired on the strength of a number that moved.

This is recorded rather than quietly dropped because two independent readers ΓÇö
the audit and an earlier draft of this record ΓÇö both read the same noise as
signal. That is the failure mode this whole harness exists to make visible.
