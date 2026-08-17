# Independent review disposition — Issue #22 presentation half

Independent adversarial review: general-purpose subagent, separate context, briefed to distrust
every comment, javadoc, and ADR claim in the change and to re-derive the arithmetic by hand. Scope
was exactly the seven areas this work needed scrutiny in: coordinate-space mistakes, Valkyrien
Skies transform issues, client/server authority leaks, full-ship bubble regressions, accessibility
gaps, render lifetime/coalescing bugs, and performance.

No BLOCKER findings. **Three MAJOR and eight MINOR/NIT findings; every one is fixed** — none was
argued away, and none was deferred. The reviewer verified several findings by execution (it wrote
a throwaway test to prove MAJOR-1 and deleted it afterwards) rather than by inspection alone.

## MAJOR

1. **A fully bypassed (`NONE`) impact still drove interior feedback.** `accept` refused to raise a
   *cue* for `NONE` but still **stored** the effect, and `bridgeFeedback` applied no such filter —
   so a defender's crew got `SHIELD IMPACT: no effect — Forward` pinned to the HUD and the
   viewscreen for the effect's whole lifetime, permanently under sustained matched-frequency fire.
   That is the fabricated feedback the class's own documentation forbids, and a bypass oracle
   rendered in the vanilla UI. **Fixed:** a `NONE` outcome now stores nothing at all — no effect,
   no live count, no bridge feedback — and `ShieldImpactEffectsTest.noneOutcomeIsCompletelySilent`
   asserts all four.
2. **The server broadcast an impact packet for `NONE`.** An honest client discards it, so the
   packet was consumable only by a modified one, to which the arrival of an event carrying
   `severity == NONE` says "that frequency matched" — a frequency the attacker could then
   binary-search in a handful of volleys. Exactly the sensor oracle Issue #35 owns.
   **Fixed:** `ShieldImpactBroadcastHook.broadcasts` refuses `NONE` on the wire while the domain
   event still reaches the journal and `lastImpact`, and `ShieldImpactBroadcastPolicyTest` pins it.
3. **The interest rule's javadoc claimed line of sight; the code was a distance sphere.** No
   occlusion, frustum, or tracking test existed. **Fixed by correcting the claim rather than
   overclaiming the code:** `ShieldImpactBroadcast`'s javadoc and ADR-0023 D5 now state plainly
   that interest is a distance sphere, say exactly what a hidden receiver learns beyond a visible
   one, and record the tighter per-player tracking gate as an honest gap rather than a capability.

## MINOR and NIT

1. **Absolute world coordinates were cast to `float` before the camera offset was applied**
   (`PoseStack.translate` casts internally), losing 0.125 m at a million blocks out — the ripple
   would visibly detach from a distant hull. **Fixed:** `ShieldRippleGeometry.build` takes a
   viewpoint and subtracts in `double`; a test asserts the relative coordinates survive the
   `float` round-trip where absolute ones do not.
2. **`pushPose` and the `RenderSystem` mutations sat outside the `try`**, so a throwing
   `BufferBuilder.begin` — reachable if another mod left the shared `Tesselator` open — would leak
   pose-stack depth and leave the depth mask off for the frame. **Fixed:** nested `try`/`finally`
   so neither a throwing `begin` nor a throwing `end` can skip the restore.
3. **`ShieldImpactAnchors.rebuild` bounded the wire's geometry only relatively**, so an infinite
   half-extent satisfied `cap < min(halfU, halfV)` and a hostile server could have asked for a
   2000 km "localized" disc. **Fixed:** finiteness plus absolute ceilings on the cap and the face
   half-extents, in the method whose whole job is distrusting the wire.
4. **`totalCapIsEnforced` was tautological** — its victim had already expired by lifetime, so
   deleting the total-cap code entirely would have left it green. **Fixed:** every effect is
   accepted on the same tick, where only the cap can remove one.
5. **The per-ship cap was unreachable** under the shipped tuning (an `EnumMap` bounds it at six and
   the cap is six), so the branch had no coverage. **Fixed:** a test tunes it to two and asserts
   oldest-first eviction.
6. **Coalescing discarded the newer impact's anchor, collapse flag, and accessibility settings.**
   Two hits on opposite corners of one face both drew at the first corner; a `collapsed` flag
   arriving second was dropped (reachable — the impact path and the failure path can both report
   one collapse); and a viewer toggling reduced motion was held to the old setting for 1.5 s.
   **Fixed:** folding keeps only the start tick, taking max severity, the disjunction of the
   collapse flags, and the newer anchor and config. Three tests.
7. **Per-frame allocation.** Streams in `activeCount`, `bridgeFeedback`, and `enforceCaps` are now
   plain loops. The ring arrays remain per-band; the reviewer measured roughly 40 KB/frame at the
   cap, which is real but bounded, and reworking `build` to stream vertices straight into the
   buffer would cost the pure, testable seam the geometry tests depend on. Recorded here as a known
   cost rather than silently accepted.
8. **Accessibility: `motionReduced` did not apply to the ripple**, the single most motion-heavy
   thing the change draws. **Fixed:** a reduced-motion viewer gets the effect at its final radius,
   fading, rather than expanding. The reviewer also noted the text channel does not reach observers
   on other ships; that limit is now recorded in ADR-0023 D7 and its honest gaps.
9. **NITs, all fixed:** the status text was drawn on two surfaces at once (the vanilla overlay
   message is gone; the HUD keeps it, with colour, shake, and the ripple's lifetime); the aboard
   cache was keyed on the tick but not the entity; `ShieldImpactBroadcast` allocated a dimension
   `String` per recipient (now a `ResourceLocation` compare); a one-frame transform miss dropped a
   ship's whole effect set (now skipped for that frame only, since the cost of being wrong is a
   lost ripple during a client-side ship load); and `VsClientShipTransforms.shipCarrying`'s third
   branch is now documented as the heuristic it is.

Separately, and not from the review: `ShieldImpactClientState.reset()` is now handed to the client
thread, because `ClientPlayConnectionEvents.DISCONNECT` can fire off it and the effect store is
documented as client-thread confined.

## What the reviewer checked and found solid

Re-derived by hand rather than read from the prose: all six face bases are orthonormal and
right-handed against `ShieldRegion`'s `+Z` bow / `+X` starboard / `+Y` dorsal convention;
`extentAlong` is a selection, not a projection, and yields the correct `(halfU, halfV)` for every
region; the clamp genuinely lands on the named face and `faceCentre` degenerates correctly; the
anchor uses the classifier's own geometry in the same tick; points and directions are transformed
correctly, including the surface offset being applied in model space so the lift follows the ship's
rotation; `VsConversions.frameOf` puts the server's model space and the client's render transform
in the same space, and refuses any non-unit scale, so the unnormalised tangents are safe.

Also confirmed: no client ingress for the channel exists at all; `applyTestImpact` is reachable
only through a permission-level-4 command; `ENCODED_BYTES = 47` is exactly right and `read`
consumes exactly what `write` produces; the empty-buffer `IllegalStateException` is unreachable;
no `ConcurrentModificationException` in `prune`/`enforceCaps`/the renderer's iteration; reconnect
state is clean; `module-rules.txt` is unchanged and the no-`permit`-line claim holds;
`DevFixtureRig.fitShieldField`'s block-cell arithmetic is right; the preserved `applyTestImpact`
and `ShieldPowerSystem` overloads keep prior callers working; and `BridgeAccessibleEffects`'s
reduced-flash path returns a value byte-identical to the constant it replaced. The reviewer tried
to construct a full-ship bubble from the server side and could not.

## Re-verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
./scripts/dedicated-server-smoke.sh
./scripts/client-smoke.sh 60
```
