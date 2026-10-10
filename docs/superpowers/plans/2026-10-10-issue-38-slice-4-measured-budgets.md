# Issue #38 slice 4: measured budgets, live proof and the acceptance matrix

**Goal.** Finish the last open items of Issue #38 with measurements and evidence, not claims: the object-count render, tick,
memory and network budgets (acceptance criterion 7) and every required test or experiment of section 8 get a command and a
result. ADR-0109 moves from Proposed to Accepted with a "Slice 4: measured budgets" section.

**Base.** Branch `issue-38-slice-4` on `main` after slice 3 (#454), Issue #415 (#455) and Issue #414. Nothing here reopens
a decision the owner approved (ADR-0109's approved values, ADR-0003's hard limits, ADR-0060's no shader-pack claim).

**Method.** One harness under `verification/issue-38-space-content/pr4/bench/` drives the real `SpaceSkyService` (the object
the server runs) with a fake world, so the numbers are the framework's own cost; `run-bench.sh` compiles it against the
classes `./gradlew classes` built. Live numbers come from the reference server (the Proxmox VM, in its own directory and on
its own port) and from this machine's real GPU display `:0`. A number that is true on one machine says which. A measured
breach of ADR-0003 is a defect to fix, never a budget to raise.

## Tasks

1. **Benchmarks** (`bench/run-bench.sh state|activation|interest|churn`): durable records at 0, 1k, 10k, 65,536 and 262,144
   (snapshot, encode, write, load, decode, heap); 1, 8, 32 and 64 active objects at both block budgets (the pass, the
   renewals, the placer, tickets, heap); 1, 10 and 50 observers at 100 m/s through the default pack and a belt at the densest
   the format allows (cost of `observe`, bytes a second and in the worst tick against 8 KiB/s and 16 KiB); 200 cycles of
   approach and leave (residual tickets, records, heap). Raw output is committed as `bench/bench-<section>.txt`.
2. **Regression guards**: where a bound is stable and runs in seconds, a unit test with a generous bound that catches an order
   of magnitude (not a micro-timing): the snapshot copy at the cap, the largest sky against 16 KiB, the departure that leaves
   nothing held.
3. **Reference server**: a server on the Proxmox VM with the content enabled, a populated and activated area, a client on this
   machine; tick time (`/voidcraftdev space stats`), network bytes, heap and GC are recorded. If the machine is saturated the
   report says so and gives the numbers it could get with the caveat.
4. **Renderer matrix** on `:0`: Vanilla, Vanilla + Sodium, Vanilla + Sodium + Iris (shaders off), with the jars in a scratch
   directory outside the repository: stars, distant bodies, an asteroid glyph, a realized object, an anomaly glyph once
   discovered; graphics settings (fast and fancy, render distance 2 and 32), resource reload (F3+T) with the sky showing, a
   window resize, and large coordinates (an object near 2,000,000 on X and Z inside the sector envelope, and a position near
   29,999,000, which is outside it, where the sky is omitted by design). A float artefact, if any, is fixed in the pure `SkyScene`
   math with a test. Screenshots are looked at and described. No shader-pack claim.
5. **Section 8, one by one**: each required test or experiment names the test or live assertion that proves it; a gap is fixed
   (unauthorized remote activation and query, and the hidden anomaly's absence from the encoded bytes, are the two most
   likely to need a new test).
6. **`docs/space-content-acceptance.md`**: every acceptance criterion and every required test to its evidence (test class and
   method, script and assertion, screenshot, benchmark) and the exact command; no cell says "n/a" or "see later".
7. **Docs**: ADR-0109 Accepted with the measured numbers, the machine, the method and what each changes if wrong; the D12 table
   updated; the honest gaps reconciled; `docs/space-content.md` and `docs/dev-commands.md` truthful; `VISION.md`'s status line
   without a new `issues/NNN` link (CI counts exactly 69 across `VISION.md` and `docs/GITHUB_PROJECT_PLAN.md`).
8. **Cleanup sweep**: dead code, test-only production members, stale comments that quote old numbers, TODOs.
9. **Review and merge**: `./gradlew build`, two Opus 5.5 reviews with every finding fixed, a PR whose body is the only one that
   carries the issue-closing keyword, CI, merge, and a final comment on the issue.

## Not in this slice

Issue #414 (production vessel spawning) and Issue #415 (the taller dimension) are their own pull requests; where a
measurement depends on them it says so in the ADR's gaps.
