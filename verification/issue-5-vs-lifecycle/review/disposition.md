# Issue #5 review disposition

Every finding, what was done about it, and where. Findings that were rejected
would say so and why; none were.

## Findings and their disposition

| # | Finding | Source | Disposition |
|---|---|---|---|
| 1 | The evidence parser raised `StackOverflowError` on deeply nested input. `StackOverflowError` is an `Error`, so the caller's `catch (MalformedJsonException)` missed it and one malformed line would have killed the build instead of being reported. | Probe P2 | Fixed in `cecfb2c`: nesting limit of 64, with a test that feeds twenty thousand levels. |
| 2 | The number scanner accepted `01`, `1.`, and `+5`, because it delegated to `Double.valueOf`. | Probe P2 | Fixed in `cecfb2c`: the literal is validated against the JSON number grammar, with a test per case and a test for every shape `Double.toString` emits. |
| 3 | `asLong`'s class note claimed it would catch a ship id that did not survive the double round trip. It cannot: an id above 2^53 is already rounded to an integral double before the parser sees it. | Probe P2 | Documentation corrected in `cecfb2c` to state what the check actually does. |
| 4 | The force probe kept per-ship state in ordinary fields on the assumption that Valkyrien Skies calls `physTick` from one thread. Every run observed one, but that is an observation rather than a contract. | Self-review | Fixed in `efbb47b`: the physics tick is synchronised, and the checker rejects any run whose samples arrived on more than one named thread (`MULTIPLE_PHYSICS_THREADS`). |
| 5 | `run-issue5-matrix.sh` collected the two extracted 14 MiB Krunch libraries and the empty placeholder log a one-client profile leaves behind. | Self-review | Fixed: the collection drops `*.so`, `*.class`, and empty files. Their SHA-256 values remain in the negative experiments' `summary.txt`, which is the part that is evidence. |
| 6 | `scripts/gate-failure-experiments.sh` copied the whole working tree nine times, which after this change includes 266 MiB of Loom caches, Minecraft worlds, and staged run output. | Self-review | Fixed in `b6f6eb9`: the harness's working directories are excluded from the copy. |

## Defects the calibration runs found in the experiment itself

These are not review findings — they are the harness being wrong about the game,
caught by the harness's own gate before any of it was committed. They are listed
because the corrections are the reason the committed evidence means anything.

| What looked like a Valkyrien Skies finding | What it actually was |
|---|---|
| "No unload was ever observed." | The fixture was built at world spawn, whose chunks a dedicated server keeps loaded forever. Moved two thousand blocks out. The finding survived the fix, but it had to be earned. |
| "The connectivity query answers `UNKNOWN` for every phase." | The queries used the ship AABB's exclusive maximum, so one corner was an air block outside the plate. |
| "The force burst had no effect." | The phase was marked four seconds after scheduling a two-second burst, so every sample "after the force" was of a ship that had already landed. |
| "The ship assembler did nothing." | `/fill` silently places nothing in a chunk nobody has loaded, so the player right-clicked a block that was never built. |

## Reviewer subagents

| Reviewer | Scope | Returned |
|---|---|---|
| Codex (`gpt-5.6-sol`, high effort) | full cross-model audit | **No.** The provider rejected the request immediately: `You've hit your usage limit … try again at Aug 17th, 2026`. The task was discarded rather than left half-run. |
| Claude Sonnet 5 | cross-model audit of the claims against the evidence | **No.** Dispatched and repeatedly prompted; no report by the time the pull request was opened. |
| Claude (Java) | probe and checker internals | No report returned. |
| Claude (shell) | scenario driver, matrix runner, negative experiments | No report returned. |
| Claude (repository fit) | Gradle wiring, gates, `AGENTS.md`/`CONTRIBUTING.md` accuracy | No report returned. |
| Claude (consolidated pre-merge) | the highest-risk files | No report returned. |
| GitHub Copilot | pull request review | **No.** `Copilot was unable to review this pull request because the user who requested the review has reached their quota limit.` |
| CoderabbitAI | pull request review | Reported `pass` with no findings, but its own status says `Review rate limited`, so the pass is not evidence that it read anything. |

**The cross-model review this issue's `review:cross-model` label requires is
therefore not complete.** Every independent reviewer available on the day was
either quota-limited or returned nothing: Codex until 2026-08-17, Copilot on its
own quota, CodeRabbit rate limited, and five Claude subagents silent. Everything
in [`code-review.md`](code-review.md) was found by reproducible probes rather
than by a reviewer, which is a weaker independence claim than the label asks
for, and this file says so rather than presenting the probes as the audit.

Issue #5 stays open on that criterion alone. Re-running the audit needs nothing
but an available reviewer and this branch.
