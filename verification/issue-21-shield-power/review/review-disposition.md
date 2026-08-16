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

Every fix below was re-verified by execution: the full seven-module test
suites, then `./gradlew build` with every gate.

### Reviewer A — correctness (1 BLOCKER, 2 MAJOR, 6 MINOR)

1. **BLOCKER — an emitter associated with two regions double-counted its
   served watts and minted energy** (each region read the emitter's whole
   `served()` once). Fixed: association is now disjoint across the bank —
   `ShieldBankSnapshot` refuses a duplicate at construction (so a duplicate
   in a file is refused as corrupt), and `ShieldSystem.setEmitters` refuses
   with `EMITTER_INVALID`. Regression: `emitterCannotFeedTwoRegions`.
2. **MAJOR — `setEmitters` and `sanitizeEmitters` rebuilt regions with the
   7-arg convenience constructor and silently zeroed every Issue #21 stock**,
   including on the load path the ADR promises survives. Fixed: both preserve
   heat, overcharge, stress, countdowns, and the commanded target.
   Regressions: `reassociationPreservesStocks`, and
   `missingEmittersAreStripped` now uses hot stocks.
3. **MAJOR — `unsupportedDecayPerTick` was dead code**: the capacity clamp to
   a zero nominal vented the whole charge in one tick. Fixed: an emitterless
   region retains its last-known capacity and decays at the tuned rate;
   ADR-0021 D2 rewritten to match. Regressions: exact-decay assertions in
   `emitterLossDecaysCharge` and `emitterLossDecaysQuadrant`.
4. MINOR — silent int truncation in `allowedOvercharge`/heat casts could go
   negative under extreme-but-legal tunings. Fixed: `Math.toIntExact`
   everywhere plus ADR-0020 D3-style range bounds on `ShieldTuning`,
   `ShieldRegionState.MAX_CAPACITY`, and `MAX_EMITTERS`, refused at
   construction.
5. MINOR — `step()` was not idempotent within a tick. Fixed: a same-tick
   repeat returns the staged view unchanged.
6. MINOR — on a stale-revision commit skip, projections could show staged,
   never-committed state. Fixed: the published view now advances only on
   commit.
7. MINOR — `overchargeCommanders` survived the lifecycle fence and a stale
   commander could be blamed. Fixed: cleared on the fence; commanding without
   a named console clears the record. In-process cell-resolution drift is now
   a named honest gap in ADR-0021.
8. MINOR — weak tests (`charge < before`, gauge-range-only "no identifiers"
   test). Fixed: exact assertions and a record-shape reflection check.
9. Reviewer A explicitly refuted and cleared: the per-region identity math,
   re-trip/recovery ordering, demand math, the production stale-commit
   enumeration, the persistence codec, the station payload bounds, and the
   relay node-to-component mapping.

### Reviewer B — authority/disclosure/scale (0 BLOCKER, 1 MAJOR, 8 MINOR)

1. **MAJOR — no per-component dedup of damage intents: a relay conduit
   adjacent to every emitter of a collapsing region took N× the tuned
   damage.** Fixed: one component takes at most one intent per tick, and
   relay intents dedup per region before staging. Regression:
   `stressCollapseDamagesRelayAndConsole` now uses two emitters sharing one
   relay and asserts a single application.
2. MINOR — ADR-0021 D5 claimed "most-exposed first" ordering the code does
   not implement. Fixed: the record now states the actual deterministic
   region-then-association order.
3. MINOR — the `starved` bit in the journal transition key let oscillating
   delivery flood the shared bounded journal. Fixed: starvation rides on
   entries and the projection but is no longer a transition key; ADR updated.
4. MINOR — `shield.set_allocation` on an emitterless region acknowledged
   `APPLIED` with zero state change, the fake-success shape the handler
   contract forbids. Fixed: refused `QUADRANT_UNAVAILABLE`. Regression:
   `allocationOnEmitterlessRegionRefused`.
5. MINOR — fence-surviving commander map (same as A7; fixed).
6. MINOR — the emitter attached-load branch copied the capability index every
   solve even with no shield demand. Fixed: early-out when no transients
   exist this tick.
7. MINOR — `relayOf` swept every published node per emitter. Fixed: a
   per-collapse cell index makes it a handful of map reads per emitter.
8. MINOR — projection javadoc claimed permille-only gauges while demand and
   delivery ride as watts. Fixed: doc corrected.
9. Reviewer B explicitly refuted and cleared: every client-origin path, the
   ten-stage enforcement for both new kinds, cross-ship targeting through
   `OnRegion`, the exist-vs-entitled oracle, `omitted()` emptiness including
   the revision field, hook re-entrancy corruption, and the bootstrap wiring
   order.

### Found by re-execution after the fixes

- The two new command kinds broke three pre-existing station fixtures that
  register handlers for every declared kind; they now register the shield
  handlers the way Issue #19's reactor kinds were added.
- The fake-adapter integration tick helper had to advance the fake world's
  tick per simulated tick — production's tick count always advances, and the
  new same-tick step guard correctly refuses to advance twice inside one.
