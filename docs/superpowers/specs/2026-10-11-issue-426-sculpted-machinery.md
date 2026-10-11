# Issue #426 sculpted machinery revision

The owner rejected the current box-shaped kit and explicitly requested recognizable hollow
thrusters, sculpted Star Trek-like weapons, and screens with a real thin-panel silhouette.
This supersedes the artistic direction of the October 9 spec; it does not remove any
[Issue #426](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/426) acceptance criterion.
The owner still requires hands-on laptop review and explicit approval before merging to main.

## Reference inspection

At the owner's request, Valkyrien Space War 0.6.18 was downloaded from its publisher and run
in a separate Forge 1.20.1 world with compatible VS 2.3.0-beta.11 and Kotlin for Forge 4.12.0.
Voidcraft's qualified Fabric/VS dependencies and the owner's play world were untouched.
The live registry contains 26 blocks and 38 items; its Creative tab contains 36 entries.
All registered blocks were placed with labelled front, side, and diagonal game screenshots.
Reference screenshots and downloaded assets stay in ignored `build/reference-vsw-runtime/`.
No reference model, texture, code, or audio is an input to the production exporter.

Useful observations are shape and proportion: very thin monitor panels; cylindrical/banded
thrusters; low, flared vector-thruster bodies; articulated turret pedestals with large sculpted
barrels; a detailed chair; and small servo housings. Some reference items have missing textures
or unresolved/invisible models, and offline monitor faces are blank. Those are not our quality
bar. The reference does not establish a reactor, power, or shield/sensor visual family.

## Original visual direction

- Engines: a genuinely recessed, faceted bell with an inner wall, narrow throat, visible lip,
  tapered outer casing and mounting collar. The opening points along the existing exhaust axis.
- Beam/phaser families: a low chamfered emitter housing and lens or emitter strip, with a
  narrower mechanical neck and sculpted mounting base. Spinal and projectile weapons retain
  recognizably different directional geometry. Do not turn every weapon into a long gun barrel.
- Power/reactors: distinct containment, storage, switching, cooling and conduit forms with
  visible recesses and bevels rather than palette variants of one cube.
- Shields/sensors/EWAR: distinguish emitter coils, sensing apertures and directional panels.
- Screens: thin framed glass and a separate-looking support, with the existing rendered content
  aligned to its surface. This belongs to approved Issue #427's bridge kit; a source-only screen
  prototype may test the shared mesh path during #426, but cannot claim #427 is complete.

Original pale metal, graphite recesses and restrained functional accents remain editable in
Blockbench. Prototype one engine, one phaser and one screen before replacing all machinery.
Real Minecraft screenshots and owner input decide whether those silhouettes meet the request.
Editor previews alone are not acceptance evidence.

## Static mesh boundary

Vanilla Java block elements cannot express a continuous hollow tapered bell. Add an opt-in
`voidcraft_mesh_v1` source/export contract; preserve the Issue #424 cuboid path unchanged.
Editable sources use Blockbench's generic mesh format with explicit local vertices, convex
planar triangle/quad faces, per-vertex UVs and material references. Editor transforms must be
baked into the source coordinates; reject unsupported features rather than approximate them.

Final model coordinates are finite, within 0..16, and exact multiples of 1/1024 model unit.
Reject off-grid data. Each model is one connected, closed, consistently outward-oriented,
embedded two-manifold shell. Weld geometry coordinates independently of UV seams. Require two
oppositely directed incidences per edge, a single cycle per vertex link, connected face adjacency,
positive signed volume, no duplicate faces or T-junctions, and no forbidden triangle intersection.
Use exact integer/rational predicates with bounded work. Reject disconnected or nested shells,
interpenetration, and coplanar overlap. A bell's lip, inner throat and back close the same shell;
sculpted surface relief or textures supply details instead of buried floating parts.

This proves emitted surfaces bound the exterior of one solid; it does not claim every surface
has a straight sight ray from every external camera. Do not replace hidden-surface validation
with sampled rays. Boundary faces receive a cullface only when all final vertices lie exactly
on the matching cell boundary and the normal points outward. Oblique/interior recess faces are
unculled. Preserve the current per-family limits, including 80 weapon and 112 engine quads,
counting final triangles as one baked quad each. Validation completes before any export write.

Use the already pinned Fabric model-loading API for a client-only resource-prepared resolver.
Resolve only explicitly owned model identifiers. Bake immutable standard vanilla quads into
normal chunk/item rendering at resource load, including six facing transforms, cull buckets,
UV atlas lookup and explicit item transforms. No per-block ticking renderer, new dependency,
VS type, physics change, ID change or client-decided operational state is introduced.
Reload atomically replaces immutable prepared data; malformed or missing source data fails
visibly with a named model diagnostic. Dedicated servers never load the resolver.

## Verification and release

Seed topology, geometry, UV, culling, budget and malformed-data failures. Preserve byte-identical
legacy exports. Test resource reload, all six facings, item/world states and dedicated-server
classloading. Re-run named-GPU baseline/candidate audits and fresh powered Endeavour/Cosco
captures after the final redesign. Prior box-kit captures and timings qualify only that older
candidate. Independent GPT-6.1 Sol review, executed fixes, relevant CI/live gates and owner
approval remain required before push/merge as applicable; leave #426 open until all criteria pass.
