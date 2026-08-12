# Independent review B — coordinate, physics, and abstraction model

| Field | Value |
|---|---|
| Reviewer | Claude Fable 5, separate context, no access to the implementing session's history |
| Revision reviewed | commit `0c4d60c` on `issue-6-ship-api` (pinned in a throwaway clone, because the working tree was moving under review A's fixes) |
| Brief | Quaternion derivation, anchored-transform precision measured rather than argued, point/vector under scale, MODEL versus BODY against ADR-0001's inventory, one-wrench sufficiency, integer and overflow behaviour, mutation testing |
| Verdict | **APPROVED WITH FINDINGS** — 1 blocking, 4 major, 7 minor |
| Disposition | [`review-disposition.md`](review-disposition.md) |

**This is not the cross-model review.** ADR-0002 Decision D8 requires one for a
`priority:critical` `type:architecture` issue, and it must come from a different
model family. The Codex worker it was dispatched to was over its account usage
limit; this review was commissioned in its place to get the physics and
coordinate coverage the issue asks for, and it is labelled for what it is.

It ran eight mutations and reported which survived. Three survived: two that
review A had already found (`toModel` and `toBody` untested at scale), and one
that review A missed and that is the blocking finding — deleting D3's scale
refusal outright left all 119 tests green.

It also measured the anchored-transform claim against a `BigDecimal`-exact
reference and found the record's stated magnitude wrong by about five orders,
with the golden test that cited it unable to distinguish the two formulations at
all. Those numbers are now in ADR-0006 D3 and in `ShipFrame`'s javadoc.

The report is reproduced verbatim below.

---

```markdown
# Review B — coordinate, physics, and abstraction model (issue-6-ship-api @ 0c4d60c)

**Verdict: APPROVED WITH FINDINGS** — the quaternion maths, the anchored
transform, the point/vector split, and the one-wrench bridge are sound. One
finding is blocking for the record's acceptance; it is small to fix. Note: the
working tree drifted under me during review (Wrench.java and ADR-0006 D7 gained
post-commit paragraphs on the COM-delivery assumption and cadence, presumably
your in-flight fixes); I review the commit and credit the in-flight text where it
already answers me.

## Blocking findings

**B1. The scale containment does not hold across the API: `kinematicsOf` leaks a
non-unit-scale frame.** D3 says "a ship whose scale is not exactly 1.0 is refused
with UNSUPPORTED_SHIP_SCALE", but only `ShipStatePort.frameOf`'s contract
(ShipStatePort.java:26-36) states it. `kinematicsOf` (ShipStatePort.java:38-45)
says nothing about scale, and `ShipKinematics` embeds a `ShipFrame` — an adapter
implementing to the letter refuses in `frameOf` and hands the same scaled frame
out through `kinematicsOf(ship).frame()`. The reference implementation has exactly
this hole: ScenarioShipApi.java:281 checks `isUnitScale()` in `frameOf`, :288-295
does not in `kinematicsOf`, and :305 (`shipManagingChunkAt`) runs
`frame.toModel(point)` through the scaled path unconditionally. This is precisely
the invisible wrong-hit-mapping D3 exists to prevent. And **no test anywhere
exercises the refusal**: deleting the `isUnitScale` check entirely (mutation M8)
leaves all 119 tests green — D3's flagship rule is dead code in the whole suite.
Fix: state the refusal on `kinematicsOf` (or better, structurally: refuse a
non-unit-scale frame in `ShipKinematics`'s constructor, making the physics view
unable to carry one), and add a scenario with a scale-2 frame asserting every
state-reading port refuses.

## Major findings

**M-A. Evidence-honesty: the anchored-transform superiority is asserted, not
tested, and the magnitude claim is wrong by ~5 orders.** ShipFrame.java:14-17 and
ADR-0006 D3 say a stored translation "is the difference between micrometre and
millimetre error at the world limit, and the golden tests assert it." Neither half
is true. (1) The golden world-limit tests (CoordinateGoldenTest.java:174-205) use
`ModelPoint.ORIGIN` as the model anchor, and with a zero anchor the two
formulations produce bit-identical numbers — they cannot distinguish them. (2) I
measured both formulations against a BigDecimal-exact reference (the rotation
formula is polynomial, so an exact reference exists). At the world limit with a
VS-shipyard-scale model anchor (2e7 m), forward error is 1.8e-9 m anchored vs
4.8e-9 m translation — nanometres, not micrometre-vs-millimetre. The claim's
*direction* is right, and the anchored form's real 5-order win appears near the
world origin with a large model anchor (5.7e-14 vs 7.5e-9). The ADR text and the
ShipFrame javadoc must be corrected, and if the record wants the claim tested, the
golden test needs a non-zero model anchor plus an explicit translation-form
comparison. Related: ModelPoint.java:10-12's "model coordinates ... are small" is
false for VS, whose shipyard coordinates are huge; what is true (and what the
anchoring exploits) is that model points are small *differences from the anchor*.

**M-B. "The scaling arithmetic is ... golden-tested" (D3) is false for the inverse
and body paths.** Mutations M6 (`toModel` multiplies by scale instead of dividing)
and M7 (`toBody` drops the scale factor entirely) both **survive** all 119 tests.
Only the forward point path is tested at scale 2
(CoordinateGoldenTest.java:120-126). Either test the scaled inverse/body paths or
stop claiming they're covered.

**M-C. The COM-versus-body-anchor distinction the record is proudest of is
untestable in its own fixture.** ScenarioShipApi.java:78 sets the centre of mass
to (8,8,8) and :94 sets the model anchor to (8,8,8) — they coincide, so the
executed torque scenarios (ConsumerScenarioTest.java:112-116, :78) pass
identically for an implementation that takes arms from `frame.modelAnchor()`, the
exact bug D2 warns about. Move the fixture's COM off the anchor.

**M-D. Two wrench semantics D7 has not named** (the commit's D7; the in-flight
edit adds cadence and the torque-about-COM engine assumption — good — but not
these): (1) *World-fixed forces under zero-order hold.* The wrench is model-space
and the same frame is integrated ~3 physics substeps per server tick; a body-fixed
thruster force is correct under that hold, but a world-fixed intent (helm assists —
a listed consumer, #13) rotated into ship axes at tick time rotates *with* the ship
across the substeps. The error is O(ω·50ms) and cannot be expressed away since only
model-space submission exists. Name it and bound it (Issue #11/#13). (2) *Whose
centre of mass.* After a P8 commit changes mass distribution, the game thread's
reported COM lags the engine's actual COM by at least one bridge round trip; the
delivered wrench then errs by (COM_reported − COM_actual) × F_net. One tick of that
on a big ship after losing a reactor is a real transient. Name it.

## Minor findings

1. **`Rotation.ofAxisAngle` silently returns IDENTITY for an axis whose length
   overflows** (axis 1e200, angle π/2 → identity, no exception; Rotation.java:76-82
   — axisLength becomes infinity, s becomes 0). Every other bad input in this API
   throws; this one quietly repairs to the wrong answer, violating the record's own
   refuse-don't-repair discipline. Underflow (axis 1e-200) refuses with the
   misleading message "axis must not be zero length"; `normalized(1e308,1e308,0,0)`
   refuses with "norm was 0.0". All measured, all absurd inputs, but the identity
   return is a silent wrong answer.
2. `ModelPoint.containingCell` and `BlockCell.offset` overflow with a bare
   `ArithmeticException: integer overflow` (undocumented, off-style vs the API's
   IAE-with-message convention). Flooring itself is correct including −0.0 and
   2^31−0.5; `BlockRegion` span overflow is caught cleanly with a good message;
   `WorldAabb.around` overflow is refused via WorldPoint's finiteness check. All
   verified by execution.
3. `ShipFrame` accepts `scale = Double.MIN_VALUE` and then explodes inside
   `toModel` with a confusing "coordinate components must be finite (Infinity, NaN,
   NaN)" from ModelVector — contained only if B1 is fixed.
4. `BodyOffset` appears in **zero** port signatures (verified by grep at the
   commit) — by the record's own minimality rule ("every capability is here because
   a named issue needs it") it currently has no consumer; and its javadoc "names a
   place on the ship" overstates temporal stability: if VS re-anchors
   `positionInModel` (e.g. at a moving COM — historically VS2 anchored transforms at
   the COM), a stored BodyOffset silently names a different place next tick. Say
   offsets are only meaningful relative to the frame that produced them.
5. `vectorRoundTrip` (CoordinateGoldenTest.java:161-167) checks one component of a
   pure-Y vector under a Y-axis rotation — it failed to catch mutation M1 (broken
   `unrotate`); other tests did. Use a general vector and all three components.
6. A `PhysicsResultFrame` for an incarnation that has never had an actuator frame
   published cannot be represented (frameVersion must be ≥1 and must echo a
   published version). Free-fall before the first P10 needs a stated convention.
7. D2's "MODEL and BODY share axes; **only** their origins differ" is inconsistent
   with the code at non-unit scale: `toBody` is scale·(model−anchor)
   (ShipFrame.java:113-116), so they differ by scale too. Contained by the scale
   refusal — which is another reason B1 must be airtight.

## The questions you asked directly

- **Quaternion maths (Q1): correct.** I derived `rotate` by hand from
  v' = v + 2w(q_v×v) + 2(q_v×(q_v×v)): the code's c is q_v×v, cc is q_v×(q_v×v),
  and the sign-flipped `unrotate` is exactly the conjugate. Quarter turn about +Y
  on +X: q_v=(0,s,0), q_v×X=(0,0,−s), q_v×(q_v×X)=(−s²,0,0), v'=(1−2s², 0, −2ws)
  =(0,0,−1) for s=w=√2/2 — **+X→−Z confirmed by hand, by the golden test, and by
  execution**; right-handed, matching Minecraft (+X east, +Y up, +Z south is
  right-handed) and JOML `rotateY`.
- **Point/vector and scale (Q3): the refusal is not just caution — it is what keeps
  the vector algebra closed.** Under scale s, a model-space *velocity* of a material
  point maps to world as s·R·v (displacement per time inherits the point scaling),
  while a *force* maps as R·F unscaled. So "vectors transform by rotation alone" is
  only universally true at s=1; allowing scale would force splitting vectors into
  scale-variant and scale-invariant families. The record should say this — it is a
  stronger justification than "unmeasured". The containment, however, leaks (B1).
- **MODEL vs BODY (Q4): not a blocker, with one obligation.** VS's own force surface
  distinguishes `forceInBody` from `forceInModel` (ADR-0001, eight methods), and
  ADR-0001 is explicit the probe "proves signatures, not ... torque semantics" — so
  VS's body axes are *unmeasured*, and if VS had both methods because the spaces
  differ, a mapping would be wrong. But this API never maps onto the BODY force
  methods (intentionally absent), the wrench path is applyModelForce+applyModelTorque
  only, and `BodyOffset` reaches no port — the assumption cannot corrupt anything
  today. Obligation: Issue #7's adapter contract tests must verify VS body axes ==
  model axes before any BODY-space mapping is ever added; D2 should downgrade "share
  axes" from fact to declared-and-unmeasured-against-VS.
- **One wrench per tick (Q6): sufficient in principle** — Newton–Euler motion depends
  only on F_net and τ_net about the COM, so any force set frozen in the body frame
  over the hold window is exactly reproduced. The unnamed residuals are M-D(1) and
  M-D(2).

## Numbers measured (all on the VM; scratch under /tmp/vc-review, nothing in the repo)

Anchored vs stored-translation, max error over a ±128 m model grid, rotation 0.7
rad about +Y (arbitrary-axis run agreed within noise);
`javac FrameNumerics.java && java FrameNumerics`:

| modelAnchor | worldAnchor | round-trip anch | round-trip transl | fwd-vs-exact anch | fwd-vs-exact transl |
|---|---|---|---|---|---|
| (0,0,0) | (29999000,320,−29999000) | 2.374e-09 | 2.374e-09 (identical) | 1.829e-09 | 1.829e-09 |
| (2e5,64,2e5) | world limit | 2.387e-09 | 2.561e-09 | 1.829e-09 | 2.610e-09 |
| (2e7,64,2e7) | world limit | 3.725e-09 | 7.451e-09 | 1.829e-09 | 4.841e-09 |
| (2e7,64,2e7) | (0,320,0) | 2.842e-14 | 7.451e-09 | 2.842e-14 | 4.841e-09 |

Published tolerances: 1e-9 ship-scale vs measured 5.7e-14 (~17,000× headroom),
1e-6 world-limit vs measured 3.7e-9 (~270× headroom) — right direction, loose but
defensible as bounds; publish the measured figures alongside.

Builds: main tree `./gradlew build` exit 0 (concurrent with your gate-failure run,
no clean). Mutation runs in a throwaway clone of commit 0c4d60c under /tmp
(deliberately isolated from your live working tree); clone baseline
`:voidcraft-model:test :voidcraft-domain:test` green, 2m55s.

## Mutation table

| # | Mutation | Result |
|---|---|---|
| M1 | `unrotate` reuses forward formula | **CAUGHT** — 6 tests (unrotate-undoes, inverse round trip, both world-limit tests, 2 consumer scenarios) |
| M2 | `toWorld(ModelVector)` applies scale | **CAUGHT** — 1 test (scale golden) |
| M3 | `containingCell` truncates | **CAUGHT** — 2 tests (negative flooring, centre round trip) |
| M4 | `between` doesn't normalise corners | **CAUGHT** — 1 test (either-order) |
| M5 | `MassProperties` accepts zero mass | **CAUGHT** — 1 test (ShipIdentityTest) |
| M6 | `toModel` multiplies by scale instead of dividing | **SURVIVED** (all 119 green) |
| M7 | `toBody` drops scale | **SURVIVED** |
| M8 | delete `frameOf`'s `isUnitScale` refusal | **SURVIVED** |

All mutations reverted; clone `git status` clean, then deleted. Main repo
untouched by me — its current modifications (Wrench.java, ADR-0006, evidence
files) are your in-flight edits, present before and after my review.

## Verified by execution vs judged by reading

**Executed:** full build; model+domain suites (baseline and 8 mutation runs);
FrameNumerics precision comparison with BigDecimal-exact reference; EdgeCases
probes (containingCell/offset/between/around/ofAxisAngle/normalized/denormal-scale
ShipFrame). **Verified by hand-derivation:** rotate/unrotate algebra, handedness,
cross-product torque orientation. **Judged by reading only:** the port javadocs,
ADR-0006 text against ADR-0001/0002/0005, ScenarioShipApi, ConsumerScenarioTest,
PhysicsResultFrame. **Not reviewed** (outside my brief, presumably review A's):
PhysicsBridgeValueTest internals, LifecycleSequenceTest, ShipApiSurfaceTest, the
fault/lifecycle tables, thread/phase annotations.
```
