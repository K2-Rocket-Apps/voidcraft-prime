# Issue #21 review disposition

Two independent same-family reviewer contexts (Claude Fable 5) with
deliberately different briefs, per the AGENTS.md review bar and the Issue #6
precedent that different briefs find disjoint blockers:

- Reviewer A — adversarial correctness and contract conformance: identity
  math, demand/delivery coherence, staged-commit staleness, lifecycle/epoch
  discipline, ADR conformance, persistence migration, vacuous-test hunting.
- Reviewer B — authority, information disclosure, and scale/boundedness:
  client-origin paths, station pipeline enforcement, sensor oracles,
  projection leaks, per-tick work bounds, journal discipline, damage-intent
  budgets, bootstrap wiring.

The issue carries `review:cross-model`. Cross-model review did not happen in
this change: AGENTS.md records that cross-model review is not required unless
the repository owner asks for it, and that ADR-0002 Decision D8's contrary
text would need a superseding record. The work was reviewed by two
independent same-family contexts, and this file says so rather than
relabelling them.

## Findings and dispositions

(Recorded below after both reviews completed; every fix was re-verified by
execution.)
