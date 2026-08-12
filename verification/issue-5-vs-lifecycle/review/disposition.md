# Issue #5 review disposition

Every finding, what was done about it, and where. Findings that were rejected
say so and why.

The reviews arrived after PR #54 had already merged. Everything below was fixed
in the follow-up rather than before the first merge, which is the wrong order;
it is recorded that way rather than presented as if the reviews gated the merge.

## Findings raised by the reviewers

| # | Finding | Source | Disposition |
|---|---|---|---|
| C1 | ADR-0005 O5 said cutting the fixture in half "changes the connectivity graph". The evidence says the opposite, and the ADR's own D4.4 says the opposite. | Pre-merge review | **Fixed.** O5 rewritten around what the evidence shows: the mass moves, the graph does not, and the census reports one component of 49 at all four phases. |
| C2 | `wait_for_log` used `tail \| grep -q` under `set -o pipefail`. `grep -q` closes the pipe at the first match, `tail` dies of SIGPIPE with 141, and the pipeline reports failure *because* it matched — once the tailed region exceeds the pipe buffer. | Pre-merge review | **Fixed.** Reproduced on this machine first (200k-line file, match on line 1: pipeline MISSED, process substitution MATCHED), then replaced with `grep -qF -- "$pattern" <(tail …)`, which is not a pipeline. |
| C3 | `FORCE_HAD_NO_EFFECT` could not fail once any post-burst velocity was non-numeric: `Math.max` absorbs NaN and `NaN < 0.5` is false. Reachable, because the probe deliberately writes a non-finite velocity as the string `"NaN"`. | Pre-merge review | **Fixed.** NaN is filtered before the maximum, and a new `UNREADABLE_VELOCITY` finding reports any non-numeric velocity instead of swallowing it. Both tested. |
| I1 / audit C2 | Nothing establishes which backend actually ran; ADR-0005 claimed "no run trusts that configuration either… what is asserted is behaviour", but the asserted behaviour is identical for all three backends. | Both reviews | **Fixed, by weakening the claim to what is true and adding the check that is available.** O7 now states the three things the runs do establish, in increasing strength, and says plainly that this is short of ADR-0001's "actual-backend/non-dummy assertions". The new `BACKEND_REJECTED` check fails any run whose log signatures show the backend being corrected away. The 60 Hz peak-velocity table is published: Jolt is unmistakably different, Classic and PhysX differ by ~0.002 — evidence, not proof. |
| I2 | `exec 9>&- 2>/dev/null` sends the driver's own stderr to `/dev/null` for the rest of the process, because `exec` with no command word applies every redirection to the shell. | Pre-merge review | **Fixed.** Closing an already-closed descriptor is not an error in bash, so the suppression is simply gone. |
| I3 | Both physics-thread checks disabled themselves when `serverThread` or a sample's thread fields were absent. | Pre-merge review | **Fixed.** A missing `serverThread` is now `NO_SERVER_THREAD_RECORDED`; a sample naming neither thread is `UNATTRIBUTED_PHYSICS_SAMPLE`. Both tested. |
| I4 | `NO_RECONNECT_OBSERVED` counted client sessions, but the restart phase relaunches every client, so clientB reaches two sessions whether or not the reconnect happened. | Pre-merge review | **Fixed.** The check now requires a `client-disconnect-requested` record followed by a later session, which is what a reconnect is. |
| I5 | The connectivity and census gate counted a label as observed even when the record was an error: `shipPresent:false`, `solidComponentCount:null`, `connectedBySolid:null`. | Pre-merge review | **Fixed.** A census label counts only with `shipPresent` true and a numeric count; a connectivity label only with a non-null status. |
| I6 | `kill_group` signalled an unvalidated process group, and a surviving JVM produced a warning while the run still exited 0. | Pre-merge review | **Fixed.** The driver refuses to signal its own process group, and a stray process after cleanup now fails the run. `setsid --fork` was **not** adopted: it would make `$!` a process that exits immediately and break the pid tracking the whole cleanup path depends on. |
| I7 | Three more checks failed open on a missing field: `evidenceWriteFailures`, `allShipCount`, and the ship-count comparison across the split. | Pre-merge review | **Fixed.** An absent `evidenceWriteFailures` is a finding; an absent `allShipCount` is a finding; a marked-but-never-sampled split phase is `SHIP_COUNT_NOT_SAMPLED`. |
| I8 / audit note | The gate accepted any non-empty set of run directories, so deleting five of six cells still reported CLEAN while ADR-0005's policy rests on all six. | Pre-merge review | **Fixed.** `MATRIX_CELL_MISSING` asserts both matrices × all three backends, derived from each run's own `run-environment.txt`. Tested by deleting a cell. |
| Parser 1 | `readString` accepted raw unescaped control characters, which RFC 8259 §7 forbids. | Parser review | **Fixed** and tested. |
| Parser 2 | `asLong` saturated silently for magnitudes past the long range: `asLong(1e300)` returned `Long.MAX_VALUE`. | Parser review | **Fixed** and tested. |
| Parser 3 | `acceptsNestingUpToTheLimit` tested 32 levels, not the boundary of 64. | Parser review | **Fixed.** The test now sits on 64, and a new test asserts 65 is rejected. |
| Audit C1 | ADR-0005's Decision, O7, and O8 sections were unfilled placeholders while the ADR was marked Accepted. | Cross-model audit | **Already resolved when the audit returned.** All three were written before PR #54 was opened; the audit ran against an earlier working tree. No action. |
| Audit I3 | `scripts/gate-failure-experiments.sh` had not been extended for the new `checkLifecycleEvidence` gate, which `AGENTS.md`'s table implies it must be. | Cross-model audit | **Already resolved.** A ninth experiment was added in `b6f6eb9`; the archived transcript shows `ok lifecycle-evidence: exited 1 citing 'NO_CLEAN_SHUTDOWN'`. The audit ran against an earlier tree. |
| Audit I4 | Evidence uncommitted, and two 14 MiB `.so` files still on disk under `evidence/`. | Cross-model audit | **Already resolved.** The blobs were deleted and the collection step now excludes `*.so`/`*.class`; the evidence was committed in `4584779`. |
| Audit minor 5 | `evidence/README.md` says the server file holds "every observation", but connectivity events are capped at 25 per phase. | Cross-model audit | **Fixed.** The README now documents the cap and points at the per-mark counters that carry the true totals. |
| Audit minor 7 / self | Zero-byte `client-b.log` files were collected for single-client profiles. | Cross-model audit | **Fixed** before the first merge: the collection skips empty files. |
| Review minor | `Evidence`'s "never leaves a half written line" is unconditional; a `BufferedWriter` tears at 8 KiB. Longest committed line is 1810 chars. | Pre-merge review | **Fixed in the wording**, not the code. The claim is now scoped to lines shorter than the buffer, which every record this probe writes is. |
| Review minor | `SmokeClientProbe`'s unguarded `Integer.parseInt` could throw out of the client tick event. | Pre-merge review | **Fixed.** A malformed argument is recorded as `client-command-malformed` and the command is dropped, which is the event the gate already watches. |
| Review minor | `Json.asLong`'s unchecked exception escapes `main`. | Pre-merge review | **Fixed.** `main` catches `MalformedJsonException` and exits 2 with the message. |
| Review minor | Comment said "One second is four client ticks and twenty server ticks"; the code sleeps 3. | Pre-merge review | **Fixed.** |
| Review minor | `MARKER_LOST_ON_RESTART`'s "no ship at all after the restart" branch was untested. | Pre-merge review | **Fixed.** Tested. |
| Review minor | `Json` accepts a sign inside a `\u` escape and lets a duplicate key overwrite silently. | Pre-merge review | **Accepted, not fixed.** Both are within the leniency the class documents, neither is reachable from the probe's encoder, and tightening them would add branches with no defect to catch. Recorded here rather than silently ignored. |

## Findings raised by self-review before the reviews returned

| # | Finding | Disposition |
|---|---|---|
| S1 | The evidence parser raised `StackOverflowError` — an `Error`, so the caller's `catch (MalformedJsonException)` missed it — on deeply nested input. | Fixed in `cecfb2c`: depth limit of 64. |
| S2 | The number scanner accepted `01`, `1.`, `+5`, because it delegated to `Double.valueOf`. | Fixed in `cecfb2c`: validated against the JSON number grammar. |
| S3 | `asLong`'s javadoc claimed it would catch an id that did not survive the double round trip. It cannot. | Documentation corrected in `cecfb2c`. |
| S4 | The force probe kept per-ship state in ordinary fields on an unstated single-thread assumption. | Fixed in `efbb47b`: synchronised, and `MULTIPLE_PHYSICS_THREADS` checks the assumption per run. |
| S5 | The matrix collected two 14 MiB Krunch libraries and empty placeholder logs. | Fixed: the collection drops `*.so`, `*.class`, and empty files. |
| S6 | `gate-failure-experiments.sh` copied 266 MiB of harness working state nine times. | Fixed in `b6f6eb9`. |

## Defects the calibration runs found in the experiment itself

Not review findings — the harness being wrong about the game, caught by its own
gate before anything was committed. Listed because the corrections are the
reason the committed evidence means anything.

| What looked like a Valkyrien Skies finding | What it actually was |
|---|---|
| "No unload was ever observed." | The fixture was built at world spawn, whose chunks a dedicated server keeps loaded forever. Moved two thousand blocks out. The finding survived the fix, but it had to be earned. |
| "The connectivity query answers `UNKNOWN` for every phase." | The queries used the ship AABB's exclusive maximum, so one corner was an air block outside the plate. |
| "The force burst had no effect." | The phase was marked four seconds after scheduling a two-second burst, so every sample "after the force" was of a ship that had already landed. |
| "The ship assembler did nothing." | `/fill` silently places nothing in a chunk nobody has loaded, so the player right-clicked a block that was never built. |

## Reviewers

| Reviewer | Scope | Returned |
|---|---|---|
| Codex (`gpt-5.6-sol`, high effort) | full cross-model audit | **No.** The provider refused immediately: `You've hit your usage limit … try again at Aug 17th, 2026`. The task was discarded rather than left half-run. |
| **Claude Sonnet 5** | cross-model audit of the claims against the evidence | **Yes, twice** — [`cross-model-audit.md`](cross-model-audit.md): once before the first merge, and again against merged `main`, with no blocking objections. Different model from the author (Claude Opus 5), but not a different vendor. |
| Claude (consolidated pre-merge) | the highest-risk files | **Yes** — [`pre-merge-review.md`](pre-merge-review.md). Three critical and eight important findings. |
| Claude (parser) | `Json.java` and its tests | **Yes** — summarised in [`pre-merge-review.md`](pre-merge-review.md). |
| Claude (Java), Claude (shell), Claude (repository fit) | probe internals, shell orchestration, repository fit | No report returned. |
| GitHub Copilot | pull request review | **No.** `Copilot was unable to review this pull request because the user who requested the review has reached their quota limit.` |
| CoderabbitAI | pull request review | Reported `pass` with no findings, but its own status says `Review rate limited`, so the pass is not evidence that it read anything. |

The `review:cross-model` label is satisfied by a different-model audit, not by a
different-vendor one. ADR-0001's own review used an independent Codex audit
*plus* a Claude review; this issue got the Claude half. Whether that is
sufficient is a call for the issue owner, and it is stated plainly here rather
than left to be inferred from a green check.

## One conclusion of the audit that is not adopted

The audit's second pass upgraded acceptance criterion 6 from partial to
established, on the strength of ADR-0005's `Force reached` column looking
backend-distinguishing. A second independent run of the whole matrix shows that
column is sampling artefact — Classic and PhysX land on the same number in the
re-run and the ordering does not survive. Criterion 6 therefore stays partial,
and O7 rests on the 60 Hz physics-thread peak instead, which reproduced to four
decimals across both runs.

[`cross-model-audit.md`](cross-model-audit.md) sets out the numbers. It is worth
being explicit that two independent readers — the audit and an earlier draft of
this record — both read the same noise as signal, and that a second run is what
caught it.
