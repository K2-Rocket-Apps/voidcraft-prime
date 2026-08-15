# Independent review — architecture, lifecycle, and documentation-honesty brief

- **Reviewer:** independent Claude Fable 5 agent context (same model family as the
  implementer, separate context, deliberately different brief from the solver
  review; see the disposition)
- **Reviewed:** branch `claude/issue-12-workflow-v8l1hl` at implementation commit
  `0deb850`, diffed against `main`, with AGENTS.md, ADR-0002/0006/0007/0011
  contracts, and the shield precedent read for comparison
- **Executed:** the model and domain propulsion suites (pass), plus an
  independent reproduction of the zero-health crash against the compiled
  classes

## Findings

**MAJOR M1 — the "P1-fixed view" claim was not what the live adapter delivers,
and this change is its first production consumer.** `PropulsionSystem.solve`
read `ShipStatePort.kinematicsOf` at solve time from `END_SERVER_TICK`, after
the engine's own server-tick handler has applied physics updates — while
`ShieldSystem.bindActiveFrames` deliberately binds `frameOf` at tick start to
pin the view. Shields and propulsion could act on two different "P1-fixed"
views in the same tick, and three places claimed a fixedness the code did not
have.

**MAJOR M2 — the verification README claimed review records that did not
exist.** `verification/issue-12-propulsion-allocation/README.md` linked
`review/review-disposition.md`; the directory was absent at the reviewed
commit. AGENTS.md forbids claiming a review that did not happen; the claim
must land only alongside the records.

**MAJOR M3 — ADR-0002 R6 was written about as if the rejection exists; no code
performs it.** `PhysicsResultRejection.ACTUATOR_GENERATION_STALE` has zero
production references; no ingestion path compares an echoed generation to the
current one. Before this issue generations never advanced, so the gate was
vacuously satisfiable; this change makes genuinely stale frames producible for
the first time and nothing rejects them. The docs must record the absent
consumer instead of implying the gate exists.

**MINOR m1** — demands accepted for non-ACTIVE incarnations (identity checked,
lifecycle not). **m2** — `solve()` bypassed the epoch-monotonic guard
`observeActiveShips` enforced. **m3** — maneuvering-ship persistence churn
(per-ship file rewrite rate) unrecorded in the ADR. **m4** — the fake is more
permissive than live on the kinematics first-frame gate, and the integration
test leaned on that ordering. **m5** — `onLifecycleTransition` (fence drop,
retirement cleanup, version monotonicity across a fence) was untested.
**m6** — excluded actuators kept their stale persisted demand, so a destroyed
thruster "demanded" thrust across a restart. **m7** — four ADR-0014 headings
wrapped onto two lines and rendered as body text.

**NOTES** — lazy generation bookkeeping verified coherent (demand-only writes
genuinely invisible via the `withDemand(0.0)` comparison; first cache build
stores INITIAL without a false bump); phase legality verified everywhere;
single publisher and per-ship version monotonicity confirmed; module
boundaries clean; persistence traps (per-type codec instances, restore-path
validation, stable codes) covered; CLIENT-refusal tests slightly weak
(`fault().isPresent()` without the code; `setPowerFraction` unexercised);
per-tick O(actuators) solve cost is deliberate and measured but the
"dirty-driven, never a scan" framing oversold it; doc honesty otherwise good —
the live-VS absence wording, the tensor inference framing, and every checked
VISION box traced to an executed test.
