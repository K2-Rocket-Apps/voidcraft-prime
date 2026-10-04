# ADR-0023: Localized client shield-impact presentation, the VS-client renderer, and the impact event channel

- **Status:** **Proposed** — the presentation half Issue #22 specified and left unbuilt: a
  server-computed ship-local face anchor rides a committed impact, one bounded event packet
  carries it to the clients that can see the hit, an engine-agnostic client store turns severity
  into a radius, colour, and lifetime under accessibility control, and
  `voidcraft-adapter-vs-client` — populated for the first time — resolves the Valkyrien Skies
  render transform that welds the effect to a moving, rotating hull. Six independent regions get
  six independent local ripples; there is no representable whole-ship bubble. Proved by model,
  client, geometry, packet, station, replication, and render-benchmark tests on every
  `./gradlew build`.
- **Decision date:** 2026-08-17
- **Owner:** [Issue #22](https://github.com/CrazyMan28/voidcraft-prime/issues/22)
- **Prerequisites:** [ADR-0013](0013-six-region-shield-classification.md),
  [ADR-0019](0019-bridge-stations-alerts-and-external-view.md),
  [ADR-0021](0021-shield-power-overcharge-collapse.md),
  [ADR-0022](0022-shield-frequency-warfare-and-impact-feedback.md)
- **Verification harness:** `ShieldImpactSurfaceTest`, `ShieldImpactEffectsTest`,
  `ShieldImpactPaletteTest`, `ShieldRippleGeometryTest`, `ShieldImpactRenderBenchmarkTest`,
  `ShieldImpactPacketTest`, the extended `ShieldPowerSystemTest`, `ShieldStationHandlersTest`,
  and `ShieldPowerReplicationTest`, on every `./gradlew build`

## Context

ADR-0022 shipped the authority: a deterministic defender frequency, a data-driven bypass curve,
an impact resolver that drains a region's real charge and collapses it through ADR-0021's single
mechanism, and `ShieldImpactPresentation`'s engine-agnostic shake/flash/audio/text scalars. It
recorded two absences plainly — no rendered exterior effect, and no Fabric surface consuming those
scalars — and `voidcraft-adapter-vs-client` stayed an empty declared module.

That left Issue #22's acceptance criteria "exterior effects identify the correct local-space
quadrant/impact/severity and scale with actual absorbed energy" and "bridge/window/viewscreen
feedback distinguishes weak, heavy, overload/collapse" unmet, and left a developer with no way to
see a shield working in game. This ADR closes that half. It changes no simulation, no authority
rule, and no balance number: every value it renders is read from an already-committed outcome.

## Decision D1 — The committed impact carries a ship-local face anchor, and that is the only contract growth

A region names a face; it does not name where on the face. `ShieldImpactSurface.anchor` projects
the classification's own model-space impact point onto that region's face of the **same**
`ShieldFieldGeometry` the classifier selected with, clamps it into the face rectangle shrunk by the
ripple cap on each tangent (see the Issue #176 correction below), and returns a
`ShieldSurfaceAnchor`: the point, the face's outward axis, two tangents forming a right-handed
basis with it, the face half-extents, and a ripple radius cap. Reusing the classifier's geometry is
the decision, not an implementation detail — an anchor computed against a different box could sit
on a face the server never chose, which is precisely how a "correct region" guarantee stops being
true without any test noticing.

The anchor is added to `ShieldImpactEvent` and, as a `ModelPoint` plus the cap, to
`ShieldImpactProjection`. That is the whole public-contract extension, and Issue #22's own text
asks for it twice ("emit … events with local impact and severity"; "identify the correct
local-space quadrant/impact/severity"). Neither field discloses anything hidden: the point is where
a shot the observer could already watch arrive met the field, on the defender's own axes.
`applyTestImpact` gains an overload taking `Optional<ModelPoint>`; the existing signature is kept
and anchors at the face centre, which is the honest answer for a caller that never classified a
position.

Clamping rather than refusing is deliberate. A region is selected by the dominant normalised axis,
so a hit classified `FORWARD` can legitimately land outside the forward face's own rectangle — a
glancing shot near an edge, or an exterior point `ShieldOutsidePolicy.CLASSIFY` admitted. Clamping
puts the ripple at the nearest real point of the face the server chose; refusing would drop
feedback for a hit that genuinely happened.

### Issue #176 correction

The clamp bound above was originally the face's own half-extent, so an impact classified right at
an edge anchored there. Decision D2's ripple-cap invariant only bounds a ripple's extent *from its
anchor*; it says nothing about the anchor's own distance from the edge, so an edge anchor let a
full-cap ripple hang up to `cap` metres past the face, onto the neighbouring region's box.
`ShieldImpactSurface.anchor` now clamps each tangent to `±(half − cap)` rather than `±half`; the
cap invariant already guarantees `cap < min(halfU, halfV)`, so this tighter range is never empty or
inverted. `ShieldRippleGeometryTest.everyLayerStaysLocalToItsFace` asserts the strong form this
restores: every band point and every layer corner stays inside the face's half-extents measured
from the face centre, not merely within `cap` of wherever the anchor landed.

## Decision D2 — A ship-enclosing bubble is unrepresentable, not merely unimplemented

> **Superseded by [ADR-0063 D10](0063-shield-balance-impact-localization-and-combat-presentation.md)**
> at the repository owner's request: the shield is now drawn as an ellipsoid around the whole ship,
> lit only by committed per-region events, starting from the point the shot met it, and the server
> meets shots at the same ellipsoid. `ShieldRippleGeometry`, which this decision relied on, was
> removed. The text below is kept as the record of why the first presentation was local.

Issue #22's vision text and this project's shield model both describe six independent regions. A
whole-ship bubble would be a picture of a model Voidcraft does not have, so the code is arranged so
that no parameter, tuning value, or bug can produce one:

- `ShieldRippleSpec` names exactly one `ShieldRegion` and one `ShieldSurfaceAnchor`, and the only
  shape `ShieldRippleGeometry` can emit is a flat annulus built from that one face's two tangents.
  There is no code path from any input to a sphere or a shell.
- `ShieldSurfaceAnchor`'s compact constructor refuses a ripple cap that is not strictly smaller
  than the face's own smaller half-extent, and `ShieldFeedbackTuning` refuses a cap fraction of
  1000 permille or more, so the invariant holds by construction rather than by a clamp that could
  hide a bad tuning value.
- `ShieldRippleSpec` refuses a radius above its anchor's cap.

`ShieldRippleGeometryTest` asserts the resulting bound on every region under a translated and
rotated transform.

## Decision D3 — The renderer is split at the module boundary ADR-0002 already drew

`voidcraft-adapter-vs-client` may see `voidcraft-model` and `voidcraft-contract`, and may name
Minecraft and the approved Valkyrien Skies surfaces — but not `com.mojang`, and not
`voidcraft-client`. Rather than widen that row, the work is split along it:

| Module | Owns |
|---|---|
| `voidcraft-model` | `ShieldImpactSurface`, `ShieldSurfaceAnchor`, `ShieldRippleSpec`, `ShieldFeedbackTuning` — pure ship-local values both sides name |
| `voidcraft-client` | `ShieldImpactEffects` (lifetime, coalescing, caps), `ShieldImpactPalette`, `AlertPalette`, `ShieldImpactAnchors` — engine-agnostic decisions, unit-tested with no game |
| `voidcraft-adapter-vs-client` | `VsClientShipTransforms` (the one place a VS type is named) and `ShieldRippleGeometry` (ship-local → world) |
| `voidcraft-adapter-fabric-client` | the blaze3d draw calls, the HUD, the receiver, the viewscreen line |
| `voidcraft-adapter-fabric` | `ShieldImpactPacket` and `ShieldImpactBroadcast` |
| `voidcraft-bootstrap` | `ShieldImpactBroadcastHook` — reads committed state, hands plain values to transport, encodes nothing |

No `permit` line was added to `module-rules.txt`, and no Valkyrien Skies type appears in a public
signature: `VsClientShipTransforms` returns JOML values and primitives.

## Decision D4 — The render transform, not the tick transform, and directions are not positions

`ClientShip.getRenderTransform()` is the frame-interpolated placement Valkyrien Skies renders the
ship's own blocks with. `ShieldRippleGeometry` takes that matrix and applies it once:
`transformPosition` for the anchor, `transformDirection` for the outward axis and both tangents.

Both halves are load-bearing and both are asserted. Using the simulation transform would leave the
effect up to a tick behind the hull, which on a manoeuvring ship reads as the ripple sliding across
the plating. Sending the outward axis through the position transform would add the ship's world
position to a unit vector — a bug that looks almost right on a ship parked near the origin and
absurd on one in a Valkyrien Skies shipyard placement, which is why the geometry test uses a
transform translated tens of thousands of metres and rotated on all three axes.

A third rule belongs with them: **the camera is subtracted in `double`, before anything becomes a
`float`.** `ShieldRippleGeometry.build` takes a viewpoint and returns coordinates relative to it,
because the caller's next act is a `float` vertex buffer and `PoseStack.translate` casts to
`float` too — so translating the pose instead would round both operands before the subtraction. At
a million blocks out a `float` ULP is 0.125 m, which is a ripple that visibly detaches from the
hull as the camera moves. Vanilla's own renderers subtract in `double` for the same reason, and a
test asserts the relative coordinates survive the `float` round-trip where the absolute ones do
not.

## Decision D5 — One event packet per visible impact, gated by visibility, carrying nothing hidden

> **Amended by [ADR-0101](0101-shield-effects-reach-a-capital-hulls-crew.md):** the interest rule below is a 192 m
> sphere *or* within 192 m of the struck ship's field box, so a capital hull's own crew are told of every hit on her.
> What it says about occlusion and what a hidden receiver learns is unchanged.

`voidcraft:shield_impact` is a fixed 47-byte server-to-client event: the Valkyrien Skies ship id,
the region and severity ordinals, a collapse flag, the anchor's three model-space doubles, and the
cap plus two face half-extents as floats. It is sent once, to players within 192 m in the struck
ship's dimension, and never re-sent or folded into a per-tick snapshot — so replication cost is a
function of visible impacts, exactly as Issue #22's performance section requires.

**Interest is a distance sphere, and the code says so.** There is no occlusion test and no
per-player tracking test: a player 190 m away behind cover is told, and an unmodified client draws
nothing for a ship it has not loaded. Claiming line of sight while implementing a sphere would be
exactly the prose-versus-code gap this project's review bar exists to catch, so the javadoc states
the real rule and the narrower gate is recorded as an honest gap below.

The payload is what makes a distance sphere acceptable. It carries no attacker frequency, no
defender frequency, no energy, no bypass permille — and no `ShipKey`, whose own contract says it is
not a client-facing identifier, which is why `VsShipAdapter` gained `engineIdFor` as the supported
way out of the mapping ADR-0006 D1 keeps behind the adapter. The crew-only channel remains the
role-scoped `ShieldQuadrantPowerProjection` and does not travel here. A reflection test asserts the
payload record cannot name a frequency, an energy, a bypass, a charge, or a ship key.

**A `NONE` outcome is never broadcast at all**, and that is a disclosure rule rather than a
bandwidth one. A fully bypassed hit is one whose frequency matched the defender closely enough to
skip the field, and an honest client renders nothing for it — so the packet would be consumable
only by a modified client, to which the mere arrival of an event carrying `severity == NONE` says
"that frequency matched". Sweeping frequencies and watching for that event is the sensor oracle
Issue #35 owns. The domain event still fires into the journal and `lastImpact`; only the wire
refuses it, and `ShieldImpactBroadcastHook.broadcasts` is a tested predicate rather than an
inline condition.

Ordinals are decoded defensively: an unknown region or severity from a newer server draws nothing
rather than throwing out of a network callback. That rule lives in `ShieldImpactAnchors` in
`voidcraft-client` — engine-agnostic, so the refusal is unit-tested rather than reviewed.

## Decision D6 — Client work is bounded by visible impacts, by keying effects on `(ship, region)`

`ShieldImpactEffects` keys one effect per ship per region. Inside the tuned coalesce window a new
impact folds into the running effect **without restarting** it, which is what stops a strobe under
sustained fire; outside it, the effect restarts. Folding takes the maximum severity and the
disjunction of the collapse flags — neither may be walked back by a lighter follow-up — and the
*newer* anchor and accessibility settings, so two hits on opposite corners of one face do not both
draw at the first corner and a viewer who changes a setting mid-combat is not held to the old one.
Only the start tick is kept, which is the entire point of folding.

A `NONE` outcome stores nothing. Not a silent effect, not a live-effect count, nothing: every
consumer of this store is a feedback surface, and a status line reading "no effect" for a hit that
did nothing is the fabricated feedback ADR-0002's causal rule and this project's seventh design
pillar both forbid. Together with the wire refusal in D5 that is two independent guards for the
same rule. A ship therefore has at most six live
effects — one per region — before the per-ship cap is consulted at all, and a tuned total cap
bounds a client watching a fleet, evicting the oldest. Effects age on a client-owned tick counter,
not on world time, so a frozen or paused world still expires them.

The result is the property the issue states: per-frame cost is a constant of the caps and the
segment count, never of ship block count or hit rate. `ShieldImpactRenderBenchmarkTest` drives ten
impacts per ship per tick across up to 64 ships and asserts the per-frame vertex bound is respected
and actually reached — an unexercised ceiling proves nothing. In the instrument-mode style every
prior Voidcraft benchmark uses, it asserts bounded work rather than a wall-clock figure, because no
reference server is registered.

## Decision D7 — Accessibility is one answer for the whole bridge, and colour is now a real path

`ShieldImpactPresentation` already decided shake, flash, audio, and text. `ShieldImpactEffects`
routes every damping through it rather than re-deciding locally, and this ADR adds the fifth
channel Issue #22 named and nothing had implemented: colour.

`ShieldImpactPalette` maps severity to a default blue → amber → orange → red ramp, and to an
Okabe–Ito colour-safe ramp when `AccessibilityConfig.colorSafePalette()` is set. The colour-safe
ramp is not a re-skin: its consecutive steps differ in relative luminance as well as hue, which is
the property that survives a red-green deficiency, and a test asserts the luminance gaps between
the three most urgent steps. `AlertPalette` applies the same treatment to Issue #19's alert-level
ramp, so `BridgeAccessibleEffects`'s critical console border now pulses in the viewer's own colour
instead of a hard-coded red — the bridge answers the colour question once.

`motionReduced` applies to the ripple as well as the shake: a reduced-motion viewer gets the effect
at its final radius, fading, rather than an expanding animation. The ripple is the most
motion-heavy thing this change draws, and dampening it follows the same "reduce, do not drop" rule
every other channel does.

Colour is never the only channel **for the struck ship's crew**: `statusKey` returns a text status
for every severity, the HUD and the viewscreen both draw it, and `textAlternatives` defaults on.
For an observer on another ship the channels are colour, ripple radius, and audio — radius does
vary with severity, so colour is still not alone, but the text channel genuinely does not reach
them. That limit is recorded as an honest gap rather than glossed.

## Decision D8 — Shake is applied to bridge/HUD/viewscreen surfaces, not to the world camera

`ShieldImpactHud` shakes the overlay and draws an edge-band flash and a status line for the crew of
the struck ship; `BridgeViewportScreen` shows the same committed impact on the viewscreen. Shake is
deterministic (a function of the client tick), matching ADR-0021's "no randomness" rule for
anything derived from committed state, and is zero for a reduced-motion or reduced-shake viewer.

Moving the **world camera** is deliberately not done. Minecraft 1.20.1 exposes no public Fabric or
vanilla API for it; it would require a mixin into `Camera`, and this environment has no display to
verify such a mixin against — building one blind is the unproven claim `AGENTS.md` rules out. The
surfaces Issue #22 names (bridge, window, viewscreen) are HUD and screen surfaces and they shake
for real. World-camera shake is recorded below as an absence, not as a capability.

## Decision D9 — The dev command exercises the whole path, and fits the field to the hull

`/voidcraftdev shield hit <ship> <x> <y> <z> [energy] [frequency]` now classifies the region and
ship-local point **and** resolves the Issue #22 energy outcome against that region's real charge,
so one command drains a quadrant, may collapse it, and produces the committed event the renderer
draws. Both calls are `SERVER` origin; neither is reachable from a client. With no arguments it
uses an energy above one default emitter's whole capacity and the end of the design range furthest
from the ship's own commanded targets — a deliberately poor match, so most of the stimulus lands on
the shield instead of bypassing it, which is what a developer wants to *see*.

`fixture install` additionally refits the ship's shield field box to its real block extent through
the existing `ShieldCommands.setGeometry` entry point. Without it a fixture inherits
`ShieldFieldGeometry.standard()`, a box about model coordinate `(0, 0, 0)` — and Valkyrien Skies
places shipyard coordinates far from that origin, so hits classified against it miss the hull a
developer is standing on. This is configuration through an existing authoritative command, not a
new mechanism: the classifier, the tie order, and every policy are untouched.

## Rejected options

| Option | Reason rejected |
|---|---|
| A ship-enclosing bubble or shell mesh | The simulation has six independent regions; a bubble would be a picture of a model this project does not have, and would hide which quadrant actually took the hit |
| Widening `module-rules.txt` to let `voidcraft-adapter-vs-client` name `com.mojang` | Unnecessary: the draw calls belong in the Fabric client module, which already may name them, and the VS module keeps exactly the "render transforms" job its row declares |
| Sending the `ShipKey` so the client can address a ship | `ShipKey`'s own contract forbids it as a client-facing identifier; the VS ship id is one the client already holds for every ship it renders |
| Deriving the ripple position on the client from the ship's own AABB | The client would be guessing at geometry the server classified against, so a region boundary and its ripple could disagree; sending the server's anchor costs 24 bytes and cannot disagree |
| `float` for the model-space anchor | Valkyrien Skies shipyard coordinates run to millions of metres, where a float's ~7 significant digits put the error at centimetres and visibly detach the ripple from the hull |
| Restarting the ripple on every hit inside the coalesce window | Strobes under sustained fire; raising severity without restarting keeps one legible wavefront per region |
| A per-tick shield-effect state stream instead of one event per impact | An impact is a moment; a stream would cost bytes every tick for a thing that happens rarely, and would make cost a function of region count |
| Camera shake through a `Camera` mixin | No display in this environment to verify it against; an unverifiable mixin that crashes a client on load is worse than a documented absence |
| A wall-clock render benchmark gate | No reference server is registered (`VISION.md` blocking dependencies); every prior Voidcraft benchmark asserts bounded work instead, and so does this one |
| Broadcasting a `NONE` impact so the client could decide | The decision cannot be delegated to a client that may be modified; the arrival of the event is itself the signal, so the only place to refuse it is the sender |
| Storing a silent `NONE` effect so a later hit could raise it | It kept a live effect that every per-frame hook woke for and every status surface read, to buy a coalescing case that is better served by simply starting the real hit's own effect |
| Transforming absolute world coordinates and letting the pose stack subtract the camera | `PoseStack.translate` casts to float, so the subtraction would happen after the precision was already lost; at a million blocks out the float ULP is 0.125 m and the ripple visibly detaches from the hull |

## Honest gaps

- **World-camera shake does not exist** (D8). HUD, console, and viewscreen surfaces shake; the
  player's view does not. Closing it needs a client mixin and a display to verify it on.
- **No live dedicated-server two-client verification of the renderer was performed.** This
  repository environment is headless: it has no display, no GPU, and no way to launch a Minecraft
  client, so every claim here is proved by unit, geometry, packet, and benchmark tests rather than
  by a screenshot. This is the same documented absence Issues #12–#22 recorded for their own live
  runs, and it is the largest single gap in this change: the coordinate maths, the bounds, the wire
  format, and the accessibility decisions are all tested, but nobody has *looked* at a ripple.
- **The exterior effect hugs the shield field box, not the hull mesh.** The field box is the
  surface the simulation classifies against, so this is the correct surface for a shield — but on a
  ship whose field is not fitted to its hull (anything except a dev fixture, until emitter block
  content exists) the ripple sits where the field is, not where the plating is.
- **Weapon integration still does not call the resolver.** `applyTestImpact` and
  `/voidcraftdev shield hit` remain the privileged stimulus, exactly as ADR-0022 recorded; Issues
  #24/#25 are expected to replace them with a real caller, at which point this renderer needs no
  change at all.
- **The broadcast interest rule is a distance sphere with no occlusion or tracking test** (D5; widened to the
  struck ship's field box by ADR-0101).
  A hidden receiver within 192 m learns which face was struck, where on it, and that face's
  field-box size — strictly more than a player who can actually see the exchange, though nothing
  a modified client could turn into frequency knowledge now that `NONE` is refused. Tightening it
  to "the player is tracking this ship" is a small, worthwhile follow-up that was not done here
  because it could not be verified live in this environment.
- **The text status reaches only the struck ship's crew** (D7). An observer on another ship
  distinguishes severities by colour, ripple radius, and audio. Radius keeps colour from being the
  only channel, but a viewer with both a colour-vision deficiency and `volumeScale = 0` is reading
  radius alone.
- **The impact packet has no delivery guarantee or resend.** A player who arrives after an impact
  sees nothing, which is correct for a momentary event and would be wrong for a condition; if a
  future issue wants persistent damage state visible on approach, that is a different channel.
- **`ShieldImpactProjection` is now the replication contract for an anchor that no live replication
  transport carries.** The projection is what a future authoritative replication channel will send;
  the live client path is the event packet in D5. Both derive from the same committed anchor, and
  a test asserts they agree.

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.shield.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.shield.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.station.ShieldStationHandlersTest'
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.shield.*'
./gradlew test --tests 'dev.voidcraft.client.*' --tests 'dev.voidcraft.adapter.vs.client.*' \
  --tests 'dev.voidcraft.adapter.fabric.shield.*'
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
```
