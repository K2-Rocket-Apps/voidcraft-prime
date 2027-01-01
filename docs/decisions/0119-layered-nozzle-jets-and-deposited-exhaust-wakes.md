# ADR-0119: Layered nozzle jets and deposited exhaust wakes

- Status: Implemented; owner-approved thruster-only integration into develop
- Date: 2026-10-12; owner-requested visual redo 2026-10-14
- Owner scope: explicit visual extension to Issue #426, coordinated with Issue #431
- Existing contracts: ADR-0042 and ADR-0114
- Since [ADR-0190](0190-engine-fire-and-the-shared-light-layer.md) its attached jet is only the fallback. Since
  2027-01-01 its wakes are drawn as ADR-0190 D4b has them; the two flat layers below are the fallback's, in the colours
  of the flame. 24 engines leave a wake instead of 8. Its history of places flown through stands.
- Thruster-only develop integration: [#497](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/497)

The owner requested visible flowing exhaust from the original nozzle models, plus a fading
streak following fast flight and turns. The existing committed-thrust publication remains the
only source of burn state. The integration includes ADR-0114's explicit publication origin and
versioned channel because develop's legacy projector discards real shipyard coordinates.
Force allocation, collision, block identity and component behavior do not change. No model,
texture, blockstate, bridge console or other machinery asset is part of this slice.

Attached jets use 36 bounded colored quads: a dense faceted body, narrow hot cores, drifting
bright fragments, frayed outer tongues, eight nozzle-plane flare sectors, and moving small
compression flashes. Visible Voidcraft nozzle types select cyan, purple, mint or orange;
unknown types keep the actuator-class fallback. Aggregate glows retain their seed's palette.
Impaired burns use separate warm fault tones, including for normally orange nozzles.
Alpha bodies draw back to front by camera view depth; small additive cores draw afterward,
preserving body color under overlap. Vertex alpha tapers to the tip.
Reduced motion freezes the flow and suppresses deposited wakes; reduced flashing freezes
the light phase. Distance still selects the existing aggregate fallback and interest cull.

Fresh authoritative live entries, separately from fading entries, seed a client-owned history
of actual nozzle positions. The current render transform and retained publication origin map
the nozzle into explicitly named world coordinates. These deposited double-precision points
stay fixed when the hull subsequently turns. Geometry subtracts the current camera before
converting to float. Displacement per elapsed client tick controls wake intensity; velocity
never creates a burn. Spans fade by age behind a
burning engine; an engine that is cut takes its spans with it (since 2026-12-29, by the owner's word).

History holds at most eight tracks of 64 points, samples every two client ticks, ages out after
120 client ticks, and breaks at a 40-metre discontinuity between observed positions. Curved
Hermite spans draw two pieces with two layers each, with safe tangent and facing fallbacks
at reversals. A thin neutral white core sits inside a wider faint haze; speed scales its
intensity. Newly deposited spans fade in over ages four to twelve ticks so the wake does
not mask the attached flame at its nozzle. Connection/world/origin changes, missing ship transforms, and resource
reload clear the appropriate presentation history. Model preparation queues reload cleanup
onto the client thread, retaining still-fresh authoritative burn data. Nested views can read
only the observed primary level and cannot deposit or erase history. Snapshots are immutable
and reading them does not mutate history.

The upper geometry bound per world render is 96 times 36 attached quads plus eight times 63
times two pieces times two layers of wake: 5,472 total. Multiple render passes have their own
bound; this is not a measured
whole-frame cost or performance improvement. Wake points beyond 192 metres are not drawn.
No whole-hull scan, persistent particle entity, imported asset, or new resource texture exists.

Focused geometry, style, effects, codec, client lifetime and history tests passed, along with
client compilation and source/bytecode architecture checks. An independent GPT-6.1 Sol review
identified an OFF-to-reburn continuity defect; its regression failed, the fix was executed,
and the test passed. The October 14 GPT-6.1 Sol review found alpha ordering, aggregate palette
loss and zero-tangent reversal defects. All three regressions failed before their fixes;
the reviewer confirmed the corrected source. Execution results are recorded with the preview.
A real Windows
RTX 4070 Laptop preview exercised forward flight, turning, live reload and cutoff, then left
the owner in fullscreen Creative control. Receipts are in
`verification/issue-426-thruster-vfx/`.

The owner explicitly requested this thruster-only slice on develop on October 14. This does
not complete Issue #426, #157 or #431, qualify capital frame cost or authorize the machinery
PR's merge. Matching-version client/server exhaust is tested through the versioned transport;
the broader art, two-client visual and performance acceptance remains tracked by those issues.
