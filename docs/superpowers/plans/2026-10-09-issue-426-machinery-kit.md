# Issue #426 machinery kit implementation plan

> For agentic workers: use superpowers:subagent-driven-development to execute independently
> testable tasks, then request independent GPT-6.1 Sol whole-branch review before any push.

**Goal:** Complete the original functional machinery kit and every #426 evidence criterion.

**Architecture:** Deterministic editable assets remain client resources. A bounded server projection
> supplies presentation-only condition, preserving authoritative gameplay and existing block identity.

**Tech stack:** Minecraft 1.20.1, Fabric, Java 17, Blockbench 5 Java Block, Python standard library.

**Spec:** [Machinery kit design](../specs/2026-10-09-issue-426-machinery-kit.md).

## Global constraints

- No push before independent GPT-6.1 Sol review and executed fixes.
- Target main; no dependency updates or generated lock/verification metadata rewrites.
- Preserve block IDs, collision, mass, sealing, power topology, facing and physical effect origins.
- No new gimbal simulation or firing animation; source-ready art only.
- All acceptance evidence remains required, including named-GPU timing and live powered ship photos.
- Wait for the owner to finish Fortnite before GPU evidence runs.

## Review focus

- A scalar heat/load/open state still resolves after adding machinery condition.
- Reload, damage, starvation, repair and retired incarnations cannot leave stale active models.
- State-only visual writes cannot churn component discovery or physical power/atmosphere topology.
- Hidden/boundary faces and all facing rotations must survive source export and real model baking.
- In-game renderer, actual powered fixture, measured hardware and baseline all match evidence claims.

## Task 1: Kit exporter contract

Files: scripts/asset_pipeline.py and verification/issue-424-asset-pipeline/test_asset_pipeline.py.
Interface: optional resolution and quad_budget; variants suffix -> model/textures; blockstates selector
-> suffix; source_only; item_variant. Resolution is 16/32/64/128; UVs scale into Minecraft's 16 units.

- [ ] Add meaningful failing tests for higher resolutions, scalar/condition state lattices,
  canonical six facings, budget overflow, cullface omission, hidden faces and safe owned cleanup.
- [ ] Execute the red tests, implement the narrow schema and execute the complete Python suite.
- [ ] Review exporter changes independently and execute any regression fixes.

## Task 2: Committed machinery condition

Files: model presentation values/derivation/budgets and tests; Fabric machinery classes/registrations;
bootstrap bounded projection/composition; an architecture record.
Interface: condition values active/offline/damaged, default offline, projected from committed state.

- [ ] Pin damaged precedence, absent/dirty power, operational readiness and bounded fair progress
  with failing tests using real production state.
- [ ] Add property definitions while preserving existing state, block identities and shapes.
- [ ] Compose bounded server projection, lifecycle cleanup and topology-suppressed writes.
- [ ] Execute unit/integration/state registration checks and independently review the boundary.

## Task 3: Original machinery assets

Files: art/blockbench/<registered-id>/ sources and exports in voidcraft-client resources; family
budgets/origin metadata; relevant asset tests and interim assertion migration.

- [ ] Add kit completeness/functional alignment checks that fail against the interim assets.
- [ ] Author differentiated geometry/materials and active/offline/damaged variants for every class.
- [ ] Author source-only socket/gimbal variants with no registration or moving force behavior.
- [ ] Export twice, compare bytes, run source/drift/asset gates and review actual models.

## Task 4: Live evidence and qualification

Files: verification/issue-426-machinery-kit/ capture harness/README/evidence; portable launcher for
the same block-render-audit harness if native Windows execution succeeds; docs/AGENTS pointers.

- [ ] Capture all directional/item variants and committed conditions aboard powered Endeavour.
- [ ] Prove axes, selection/collision shape and effect-origin alignment from real components.
- [ ] Alternate baseline/candidate named-GPU block-render-audit runs after Fortnite exits.
- [ ] Record family quads, texture/atlas memory, visible component counts on Endeavour and Cosco,
  and dense-view frame percentiles against declared budgets.
- [ ] Run full build, architecture/format/assets and appropriate client/server smokes.

## Task 5: Review and ship

- [ ] Obtain independent whole-branch GPT-6.1 Sol review; fix findings and reverify by execution.
- [ ] Commit coherent source/runtime/tooling changes and separate generated art where useful.
- [ ] Push reviewed branch, open/attach PR targeting main, and await every CI check passing.
- [ ] Merge only after all acceptance criteria have actual evidence; close #426 and confirm state.
- [ ] Update merged project status when warranted and report precise verification commands.
