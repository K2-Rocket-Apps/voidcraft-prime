# ADR-0154: Transporter hologram: modes, disclosure tiers, appearance shells, rendering and compatibility

- **Status:** **Accepted**, 2026-11-05 (the owner approved the plan in the session that built this record; D-03, D-04,
  D-05 and D-06 take their recommended defaults). Amends ADR-0134 D1, D2 and D6 for the transporter's appearance
  shell only: its resolution, its cell size (one block a cell at DEEP for hulls up to 256 long, so the grid does carry
  scale), its per-face material ids, and orientation. Numbers are PROPOSED unless stated as fixed.
- **Plan:** section 6. Phase T0 ([#570](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/570)); implemented in T6–T8
  (#576–#578). Placeholder: ADR-T3.

## Decision

1. **Modes.** PHYSICAL (default): real block textures, Lambert key and fill light, emissive and glass passes and a
   light holographic finish that never hides the materials. TECHNICAL: the existing ADR-0084 family mesh, feature
   edges, the six real shield regions, the server's shield-path verdict, disclosed markers. CUTAWAY: deck slices with
   server-issued landing markers (green, amber, red, grey).
2. **Two presentations of one session state.** A world-space projection above the console or projector table, drawn
   by their `BlockEntityRenderer` (a ship block's renderer already draws in the ship's transform; translucent,
   depth-tested and not writing depth, as `SeatShipHologram` draws; plan section 6.10's mention of
   `AFTER_TRANSLUCENT` is superseded by this choice) for every entitled observer,
   and a focused view for the operator that draws the same cached model. The projection is never replaced by a flat
   GUI.
3. **Geometry by disclosure.** Own ship and ships allied by `TransportAffiliation`: the client's own blocks. A contact:
   only a server-built **appearance shell** (the ADR-0134 flood-filled exterior), at most 64 cells on the longest side
   with 8 coarse material classes at BETTER, at most 256 cells with allow-listed material ids at DEEP, sent once per
   (ship, revision, tier, observer) on `voidcraft:hull_appearance`. Orientation is disclosed only at DEEP while a
   transporter or fire-control lock is held. No contact interior is drawn beyond compartments disclosed under
   ADR-0155.
4. **Who sees the projection.** The operator and the ship's own crew; anyone else (a boarder standing in the room)
   sees only the console's own ship in Technical mode, with no markers and no contacts.
5. **Physical technique.** Greedy-meshed cube faces keyed by appearance, tiled inside their atlas sprite by a custom core
   shader (`uv = spriteMin + fract(localUV) * spriteSize`, experiment X-01); model blocks from their baked quads up to
   a cap; LOD 0/1/2. Under an active Iris shader pack or when the shader fails, it falls back to per-cell textured
   quads with the vanilla shader (shader-pack detection reuses `SpaceVisualSettings`). Fast graphics keeps the shader
   but sets the LOD floor to 1 and drops the glass pass and bloom.
6. **Budgets.** All PROPOSED until T6, T7 and T14 measure them: four kept ships, at most 96 MiB of transporter
   meshes, a focused-view p95 increment of at most 2.0 ms (Bastion, LOD 0), a world projection p95 of at most 1.0 ms
   with at most two projections per frame.

## Verification

`verification/transporter-hologram/capture.sh`: an independent reviewer must identify the Endeavour's saucer and
windowed rim, bridge dome, engineering hull, nacelles with red collectors and blue grilles, impulse engines, dorsal
spine and nose from the frames alone. An automated interior-pixel check confirms no contact interior was drawn.
