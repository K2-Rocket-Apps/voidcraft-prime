# Sculpted machinery implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans task by task. Steps use checkbox syntax for tracking.

**Goal:** Replace rejected cuboid machinery with original sculpted models, visibly verified in Minecraft.

**Architecture:** Extend the off-game exporter with a strict opt-in closed mesh format. A client-only
Fabric resolver bakes immutable vanilla chunk/item quads; gameplay and existing block IDs stay intact.

**Tech Stack:** Python standard library, Java 17, pinned Minecraft 1.20.1 and Fabric API.

**Spec:** `docs/superpowers/specs/2026-10-11-issue-426-sculpted-machinery.md`.

## Global constraints

- Original assets only; no reference asset/code/audio imports.
- Coordinates: exact 1/1024 model-unit grid, bounds 0..16.
- One closed connected embedded outward manifold shell per mesh model.
- Existing family quad/texture caps, six facings, full-cell physics and authoritative states.
- Keep #424 cuboid exports byte-identical and all existing source/export drift gates.
- Explicit owner approval before merge; separate GPT-6.1 Sol review before pushes.

## Review focus

- UV seams must not split geometric topology or hide disconnected internal surfaces.
- Bow-tie vertices and coplanar overlaps must fail even when every edge has two uses.
- Resource reload and item resolution must use fresh sprites/transforms, never stale model caches.
- Cull buckets and winding must follow all six rotations, including upward/downward models.
- Real ship muzzle/plume origins must agree with the sculpted opening after rotation.

### Task 1: Strict mesh proof and exporter integration

**Files:** Create `scripts/mesh_geometry.py`, `scripts/test_mesh_geometry.py`; modify
`scripts/asset_pipeline.py`, `verification/issue-424-asset-pipeline/test_mesh_export.py`.

**Interfaces:** `validate_mesh(vertices, faces, quad_budget)` accepts vertex coordinate triples and
ordered face index tuples. It returns validated quantized vertices and face cull directions;
invalid topology/geometry raises `MeshError`. Export JSON uses `voidcraft_mesh_v1` with vertex
triples and faces containing indices, per-vertex normalized UVs, texture key and optional cullface.

- [x] Write and execute failing valid bell/box and seeded-defect tests.
- [x] Implement exact shell/face/intersection proof with hard count/work caps.
- [x] Add generic Blockbench source parsing, UV/material validation and opt-in export.
- [x] Execute proof/export tests and verify all untouched legacy export hashes.
- [x] Independently review and re-execute fixes before committing/pushing.

### Task 2: Static client model loading

**Files:** Create `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/model/`
classes for prepared mesh resources, unbaked models and immutable baked quad lists; register from
`VoidcraftClientBootstrap`. Add pure format/rotation checks at the permitted client boundary.

**Interfaces:** Read only explicitly owned `voidcraft_mesh_v1` resources; preserve their texture
references, vertex UVs and cullface. Apply the supplied vanilla `ModelState` transform at bake time.
Item IDs resolve explicitly and carry the existing item display transforms.

- [x] Pin malformed resources and exact finite bounds with failing checks.
- [x] Verify prototype rotation/winding and reload ownership in Minecraft.
- [x] Implement resolver and immutable standard `BakedModel` without per-block render hooks.
- [x] Verify source/bytecode architecture and dedicated-server loading.
- [x] Exercise prototype item/world models, six facings and resource reload in a separate evidence client.

### Task 3: Original prototypes and owner review

**Files:** Add original source authoring recipes under `art/machinery-kit/`; update the selected
`art/blockbench/main_engine/` and `art/blockbench/phaser_array/` sources and exports. Keep a thin
monitor prototype source-only for #427, with no speculative display behavior.

- [x] Author closed bell and chamfered phaser meshes, independently validate topology and budgets.
- [x] Photograph the prototypes in a real client, including visible mouths, sides and item icons.
- [ ] Leave full-screen hands-on review under owner control after setup.
- [x] Incorporate the owner's hollow-nozzle, sculpted-weapon and real-screen direction across the kit.

### Task 4: Complete families and requalify #426

- [x] Replace the remaining 51-ID kit and source-only socket/gimbal geometry consistently.
- [x] Re-run all six facings and operational/offline/damaged powered Endeavour captures.
- [x] Assert collision/selection, component provenance, nozzle/muzzle/effect alignment.
- [x] Re-run the named RTX 4070 Laptop GPU baseline/candidate audit and actual Cosco counts.
- [x] Update final budgets, technology/architecture docs and honest evidence records.
- [ ] Execute full build, client/server smokes, relevant extended CI and independent Sol review.
- [ ] Push reviewed final commits, obtain explicit owner merge approval, then merge to main and close #426.

Issue #427's bridge mockup, walking/seated sightlines, screen placement, clearance and lighting
remain its own acceptance work; source-only experimentation here does not close that issue.
