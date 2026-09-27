# ADR-0062: Port is +X — correcting the ship's handedness, and the consoles the live tour found wanting

- **Status:** **Accepted**
- **Decision date:** 2026-09-27
- **Owning request:** the repository owner's instruction to test every bridge console in a real
  game — that each still works, actually controls the ship, and looks right — and to fix whatever
  is found rather than defer it. There is no separate GitHub issue.
- **Amends:** [ADR-0013](0013-six-region-shield-classification.md) D1 (the canonical axes),
  [ADR-0048](0048-shield-emitter-block-placement-and-region-association.md) (which faces a placed
  emitter serves), [ADR-0061](0061-whole-ship-systems-display-and-the-captains-feed.md) (its
  handedness limitation, now resolved), and the Helm console's key mapping (`HelmManeuvers`).
- **Verification:** `ShieldClassificationGoldenTest`, `ShieldClassifierPlacementTest`,
  `ShieldPersistenceTest` (the version-5 migration), `HelmManeuversTest`,
  `DevHelmManeuverParityTest`, `SchematicGeometryTest.projectionIsNeverAMirror`,
  `HelmConsolePresentationTest`, `ShipAttitudeTest`, `HelmConsolePanelTest`,
  `ContactPlotPanelTest`, the cascade and scenario suites, every build;
  `verification/sandbox-tour/` (every Endeavour console opened and pressed in a real client, with
  the Helm's turn measured).

## Context

ADR-0006 fixed ship-local space as right-handed with `+Y` up, and every system treats `+Z` as the
bow: the Helm's Forward pushes `+Z`, the shields' FORWARD face is `+Z`, the Endeavour's viewscreen
and beam turret face `+Z`. ADR-0013 D1 then named `+X` starboard. In a right-handed frame with `+Y`
up, someone facing `+Z` has `+X` on their **left**: `+X` is port. The two conventions could only
both hold in a mirror image.

Nothing caught it because every consumer agreed with every other: the Helm's Port key pushed `-X`,
the classifier called `-X` PORT, the Tactical console labelled the faces from the classifier, and
the scenarios' narration used the same words. Only a player could tell — standing on the
Endeavour's bridge facing the viewscreen, pressing Port slid her to the right, and the Science
console "to port" stood on their right hand. The Master Systems Display's redesign (ADR-0061 D8)
made it visible: once its hologram stopped drawing the hull's mirror image, the face the shield
system called Starboard sat on the ship's left.

The same live tour found further defects in consoles that otherwise worked:

- **The Helm's yaw keys did not turn the Endeavour.** `/voidcraftdev inspect flight`, run while
  the key was held, showed the full stick demanding 110 MN·m. The allocator saturated at
  **7.5 MN·m** from her two side pairs, Valkyrien Skies applied it, and she stayed put:
  0.007° in three seconds. Forward worked, because her four main engines easily overcome the
  friction of her weight on the ground.
- **The external viewport's speed and condition lines were drawn on the same row.**
- **The Science console printed raw enum names** ("BETTER/DEEP", "BEARING=8/16"), and four
  knowledge fields had no words at all, so their translation keys reached the screen.
- **The Helm's emergency stop hung eight pixels past the bottom of its panel.**
- **The Helm named the direction of travel from world axes**, although its words are the ship's
  own: a hull not facing world `+Z` read "Port" while she moved straight ahead. Its heading also
  ran counter-clockwise, falling on a turn to starboard, unlike a compass or Minecraft's own yaw.

## Decisions

### D1. Port is `+X`, starboard is `-X`

`ShieldRegion.PORT`'s outward axis is `+X` and `STARBOARD`'s is `-X`. The classifier's sign test,
the impact surface's tangent basis (still `u × v = outward`), the client bubble's cube faces and
the default tie order (still positive axes first: FORWARD, PORT, DORSAL, AFT, STARBOARD, VENTRAL)
follow. Ordinals are unchanged, so every packet keeps its layout; server and client of one build
agree on the meaning.

### D2. Saved banks keep each face's state on its side of the hull

`ShieldCodec` version 5 has version 4's layout and the corrected meaning. A version-1 to -4 file
stored its `+X` face in the STARBOARD slot, so on load the two side slots — charge, emitters,
settings — and their places in the tie order are swapped (`ShieldCodec.sideSwapped`). A bank that
was full on the left and drained on the right before the update is still full on the left.
Emitters' faces are derived from their positions at run time (ADR-0048), so nothing else stored
needs migrating.

### D3. The Helm and the developer commands say what they do

The Helm's Port key pushes `+X` and Starboard `-X`. Yaw ← is a positive rotation about `+Y`, which
swings the bow to port, and Yaw → the negative one. The button ids are unchanged and swap keys.
`/voidcraftdev helm <ship> port|starboard|yawleft|yawright` follows through `DevMutations`, which
`DevHelmManeuverParityTest` keeps equal to the console. The shipyard lint names `+X` port.
`HelmIntent` documents translation as port/up/forward.

### D4. Every hull is read with its bow at `+Z`

The Endeavour and the corvettes already had their bow at `+Z`; their narration now names the sides
correctly:

- the Endeavour's midships airlock, on `-X`, is her starboard airlock;
- Science and Damage Control are to starboard;
- the corvettes to her west lie off her starboard side.

Issue #31's Resolute (`DevCascadeHull`) was laid out calling `+Z` aft, which made its "port flank"
geometrically right for a bow at `-Z`. But the Helm, shields and every console treat `+Z` as her
bow. So she is now read the same way as every other hull: her armoured, breached flank on `-X` is
her starboard flank, and the raiders fire on her starboard beam. The Bastion's one-emitter face,
on `-X`, is its starboard face. No block moved; the cascade's names swapped with their meaning.
The fixture rig's internal identifiers name `+X` and `-X` directly.

### D5. The Endeavour turns

Twelve maneuvering thrusters are added in three-high clusters, exhausting outboard:

- at the bow's shoulders, `z = 19`, `x = ±6`;
- at the stern's corners, `z = -15`, `x = ±7`.

Each sits against a conduit run added to feed it. Their lever arms are about twice the side pairs',
and the allocator now achieves **33 MN·m** of yaw. That alone still left her at 0.03°, so the
torque was not the whole story.

What held her was where she stood. A hull turning in place slides every block it rests on round
its centre of mass, and the ground resists each in proportion to how far it is from that centre.
She stood on two skids the length of her hull, from `z = -14` to `z = 16`: ends up to eighteen
metres from her centre of mass at `z ≈ 4`. The pad was not the cause. Valkyrien Skies gives
Voidcraft's blocks its default friction of 0.5, and a blue-ice pad (friction 0) gave the same
0.03°. The skids are now landing skids either side of her centre of mass, `z = 1..7`. The
assembler plate and the boarding steps are the only other feet. Her grip on the ground is
unchanged, so she still stops within seconds of All Stop, but the grip no longer outweighs her yaw.

The sandbox tour presses Yaw → for about six seconds and logs the signed turn: **−23°**, to
starboard, in a real client. Forward still moves her about 8 m, and she drifts nothing in the
three seconds after All Stop.

### D6. The consoles read right

The viewport lays its title, ring, speed, shield line and condition on separate rows, with the
speed and condition as translation keys and its alert colour from the shared `AlertPalette`.

Each Science contact now reads like this, the facts wrapped to the panel and cut with an ellipsis
past two rows:

> Contact 1 — 70% sure · 0.0s old · fix close
>    classified, analysed 22% · present · bearing 9/16
>    range 1/16 · size 1/16 · holding · pos (0, -4800, 17600) cm …

Its disclosed facts are worded by the same `ContactPlotPanel.factOf` the tactical plot uses, so
the two surfaces never word a fact differently. Every knowledge field now has words, and
`ContactPlotPanelTest.everyFactHasAString` covers all of them. `ScienceHudPresentation.ContactRow`
carries the disclosed fields beside its existing summary strings.

The Helm panel's height is derived from its button grid, so the emergency stop sits inside it
(`HelmConsolePanelTest.theButtonsFitThePanel`). The server sends the Helm her velocity on her own
axes (`BridgeStatusSourceImpl.shipLocalVelocity`), and the Helm's heading rises on a turn to
starboard (`ShipAttitudeTest`).

## Review

An independent reviewer read the whole change with a brief to find anywhere `+X` was still called
starboard, any persisted per-side state the migration missed, sign errors in the geometry, and
packets that assumed geometry on the client. It confirmed the migration and the geometry, and that
nothing else is persisted per side. It found:

- the live gates' assertions still expecting the old side names (`torpedo-cascade-assert.py`,
  `combat-scenario-assert.py`, `block-built-shield-smoke.sh`, `block-built-flight-smoke.sh`);
- narration, harness frame names and one garbled javadoc still naming the old side;
- the two older Helm readout defects in D6: velocity named from world axes, and the heading
  running counter-clockwise.

All were fixed, and the Helm readout fixes carry tests.

## Consequences

- A player's words and the geometry agree everywhere: port is on the left facing the bow, on
  every console, in every scenario line, and on the hologram.
- A world saved before this build loads with each face's state on the same physical side.
- Records written before this one (ADR-0013, -0037, -0048, -0055, -0057, -0060) name faces and
  flanks in the old convention where they describe what was built; each now carries a pointer here
  rather than being rewritten, and committed evidence logs keep the words they were recorded with.
- A client and server from either side of this change disagree about which side face is which.
  That is the same version-skew risk every packet change carries; neither crashes.
