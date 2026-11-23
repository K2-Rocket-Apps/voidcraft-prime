# Advanced Repair Drone System: Stage 1–4 Handoff, Known Bugs, Gaps, and Remaining Plan

**Date:** 2026-11-23
**Branch:** `feat/repair-drone-system` -> target `develop`
**Master Plan:** `docs/superpowers/plans/2026-11-23-repair-drone-system-master-plan.md`
**Design Spec:** `docs/superpowers/specs/2026-11-23-repair-drone-system-design.md`
**ADRs:** `docs/decisions/0172-repair-drone-system.md`, `docs/decisions/0173-geckolib-4-runtime-animation-dependency.md`
**Tracking Issues:** Epic #777, #778 (Stage 2), #779 (Stage 3), #780 (Stage 4a), #781 (Stage 4b), #782 (Stage 5), #783 (Stage 6), #784 (Stages 7–8)

---

## 1. Current Status (Stopped After Stage 4 per Owner Instruction)

| Stage | Issue | Status | Summary |
|---|---|---|---|
| Stage 1 | #777 | Done | Bay census for all 5 ships, codebase audit, ADR-0172, ADR-0173, design spec |
| Stage 2 | #778 | Done | GeckoLib 4.8.4 as normal external Fabric mod dependency (no JiJ), missing-mod check, Blockbench PoC drone animated in real Minecraft, custom guarded full-bright glowmask renderer |
| Stage 3 | #779 | Done | All 3 drone classes (Light, Standard, Capital — 15 animations each) + all 3 animated bay mechanisms (Endeavour + E2 Capital texture, Strake, Bastion — 11 animations each) modeled, rigged, textured, and exported from Blockbench MCP |
| Stage 4 | #780, #781 | Done | Grade-correct repair material catalog, drone domain core, battery/ship-power recharge, health/servicing/destruction/fabrication, real `RepairSystem` integration, same-ship cargo resupply, SAFE/NORMAL/EMERGENCY policies, 6-tier priority, bounded Bastion scheduler, versioned persistence, 12 Damage Control console commands, server-enforced Fleet Battle lock |
| Stage 5 | #782 | Not started | Physically functional bays (atmosphere sealing, clear launch paths, interlocks, bay power consumers), 5-ship fitment, exact first-spawn-only starting supplies, initial fleet commissioning |
| Stage 6 | #783 | Not started | Drone entity & renderer, bay block-entity renderers, particles/sparks/thruster flames/audio, Damage Control `DRONES` tab UI, Captain's MSD overlay, networking packets, adrift drone recovery |
| Stage 7 | #784 | Not started | Full regression suite, Bastion 6-drone tick-time benchmarks, CI verification |
| Stage 8 | #784 | Not started | Live Minecraft single-player & multiplayer verification, torpedo-damage auto-repair demo, manual-order demo, Fleet Battle lock demo |

---

## 2. Verification Completed Through Stage 4

- `./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins`: **PASS** (0 format findings, 0 architecture violations).
- `./gradlew test --continue`: **11,266 tests**, 5 skipped; all drone, repair, persistence, command, cargo, and Fleet Battle lock tests pass.
- **8 box-only failures (must confirm green in CI):**
  - `PlanetShowcasePackTest` (6 tests): `verification/issue-40-planets/showcase-pack.json` was omitted from the box import.
  - `VsSavedTransferTest.readsTheActualPinnedEngineSaveFromTheSuccessfulNativeTransfer`: `vs_ship_data.dat` evidence omitted from the box import.
  - `ShipLintConformanceTest.allTargetsMatchCanonicalAdr3Spec`: `voidcraft-budgets.txt` omitted from the box import.
- **Minecraft verification:** Stage 2 PoC was verified in real Minecraft on the box. Stages 3 and 4 have **not** been tested in Minecraft yet (no drone entity or bay block-entity renderer exists until Stages 5–6).

---

## 3. Complete List of Known Bugs, Gaps, and Follow-Ups

### Stage 1 / Governance & Decisions
1. **ADR-0173 status is still `Proposed`:** `docs/decisions/0173-geckolib-4-runtime-animation-dependency.md` needs to be flipped from `Proposed` to `Accepted` once reviewed.
2. **Potential merge conflict on `ADR-0001`:** Open PR #736 also touches `ADR-0001`; watch for a small index conflict when merging into `develop`.
3. **Open owner decisions (currently using these defaults in Stage 4):**
   - **Endeavour 2 bay size:** kept at 3x3x3 because the Capital drone folds to `2.356 x 1.535 x 2.743` blocks (tight front-to-back margin of ~0.9 units / 1/16 block). Alternative is enlarging E2's bay to 4x4 (costs 4 cells).
   - **Destroyed drone materials:** dropped into the locker if destroyed while docked; lost if destroyed in flight.
   - **Tuning tables:** using spec sections 9 and 11 values as implemented.

### Stage 2 (GeckoLib & PoC)
4. **GeckoLib 4.8.4 `AutoGlowingGeoLayer` black-model bug (worked around):** GeckoLib 4.8.4's built-in auto-glow layer renders models black when no glowmask exists and blacks out emissive parts even with one. Fixed in `RepairDronePocRenderer` via a custom guarded full-bright glowmask pass; Stage 6 production renderers for drones and bays must reuse this same guarded pattern instead of `AutoGlowingGeoLayer`.
5. **PoC block/stand cleanup:** The Stage 2 `repair_drone_poc` stand/block-entity scaffolding is still present for PoC verification; decide in Stage 6/7 whether to keep it behind dev/creative-only or remove it before final release.

### Stage 3 (Blockbench Models & Animations)
6. **Clamp sizing mismatch (bug/visual gap):** Bay clamps are sized for the Capital drone's skids, so they do **not** visually close onto the narrower Light or Standard drone skids. Fix in Stage 5/6 by adding per-grade clamp reach keyframes or a per-class bone offset.
7. **Light and Standard animations not regenerated with Part 2 idle-servo pass:** Part 2 added a `densify()` / `twist` micro-servo motion pass to static parts in looping holds (which also satisfies `analyze_animation`'s keyframe check). Light and Standard were exported before that pass and have not been regenerated with it.
8. **Bays previewed without ship hull + trim overhang:** Beacons and coaming make the 3x3 bays ~3.64 blocks wide (4.62 for Bastion's 4x4), overhanging onto surrounding hull blocks. Retracting door leaves and hull-mounted parts (`floating_part` in `check_model`) need visual verification once seated in real ship hulls in Stage 5/6.
9. **Door side faces show cut hull-plating tile pattern:** Side edges of bay doors use the hull-plating `tile` paint instead of a dedicated edge trim texture.
10. **Endeavour 2 Capital bay texture selection not yet wired:** `drone_bay_endeavour_capital.png` (+ glowmask) is a texture-only variant of the Endeavour bay; Stage 5/6 block entity & renderer must select it for Endeavour 2.
11. **Strake starboard bay is rotated 180° rather than mirrored:** Uses the port model rotated 180° about Y instead of a true mirrored mesh.
12. **Bastion 4x4 bay origin requires a half-block renderer offset:** Its model origin is the center of the 4x4 shaft, so the Stage 5/6 block-entity renderer must apply a half-block offset.
13. **Capital drone stowed clearance is very tight:** Stowed dimensions are `2.356 x 1.535 x 2.743` blocks inside the 2.8 x 2.6 x 2.8 envelope (~1/16 block front-to-back margin). Verify no z-fighting or clipping inside Endeavour 2's physical 3x3x3 bay in Stage 5/6.
14. **Welding sparks and thruster flames are glow geometry only:** Real particle emitters and dynamic lighting are not implemented yet (Stage 6).
15. **Preview capture framing gaps (box-only artifacts):** Light/Standard tools-deployed stills slightly crop arm tips; Bastion recovery clip is framed on the shaft top so the lift drop to the bottom is mostly out of frame.
16. **Build method note:** All Stage 3 cubes, UVs, textures, and keyframes were generated via JS scripts running inside Blockbench through the MCP `execute_script` tool (scripts saved in `verification/repair-drone-stage3-models/blockbench-scripts/`).
17. **Bay `analyze_animation` / `check_rig` creature-only limitation:** Blockbench's `analyze_animation` and `check_rig` only track creature limbs and report `no_visible_motion` / `no rig detected` on mechanical bays; mechanical travel was verified instead with `motion.js`.
18. **Not yet rendered in Minecraft:** No entity or block-entity renderer loads the Stage 3 models yet (Stages 5–6).

### Stage 4 (Domain, RepairSystem, Cargo, Fleet Battle)
19. **Adrift / disabled drone recovery not implemented:** A drone left disabled and adrift in space has no recovery flow yet (deferred to Stage 6).
20. **6-tier priority sorting is ID-based:** Repair tasks are currently classified into the 6 priority tiers by task ID rather than a richer component-type/criticality metadata field.
21. **Threat signal scope:** `RecentHostility` currently counts shield and hull hits only, not sensor contacts or enemy lock-ons.
22. **Dedicated bay power consumers not yet fitted:** Bays need their own ship power consumers wired in Stage 5.
23. **Bay doors use existing `APERTURE` door type temporarily:** Dedicated physical bay door leaves, sealing, and airlock interlocks are deferred to Stage 5.
24. **Station command error feedback is generic:** `StationCommandBus` returns general failure codes; the exact failure reason currently lives only in the fleet state view and needs surfacing in the Stage 6 `DRONES` UI tab.
25. **No fleets exist in-game yet:** Initial drone commissioning and first-spawn starting supplies are deferred to Stage 5.

---

## 4. Remaining Work Plan (Stages 5–8)

- **Stage 5 (#782 — Physical Bays, Ship Fitment, Starting Supplies):**
  - Implement physically functional bay blocks, block entities, and door leaves (atmosphere sealing when closed, real clear launch path when open, Bastion airlock interlocks, bay power consumers).
  - Fit bays and commission initial drones on USS Bastion (6 Capital), USS Strake (2 Standard), Endeavour (1 Standard), Endeavour 2 (1 Capital, Capital texture), and Endeavour 3 (1 Standard).
  - Grant exact first-spawn-only starting supplies per ship (never re-granted on reload/respawn).
  - Fix Stage 3 bay follow-ups (clamp sizing per grade, Bastion half-block offset, E2 Capital texture, verify E2 Capital stowed clearance).
- **Stage 6 (#783 — Client, Visuals, UI, MSD, Networking):**
  - Production GeckoLib drone entity renderer + bay block-entity renderers (reusing the guarded full-bright glowmask pass).
  - Welding sparks, thruster plume particles, scanner beam VFX, and drone/bay audio.
  - Damage Control console `DRONES` tab (fleet summary, per-drone telemetry, AUTO, LAUNCH, RECALL, RECALL ALL, ASSIGN, PAUSE/RESUME, 6-tier PRIORITY, SAFE/NORMAL/EMERGENCY, "DISABLED — FLEET BATTLE" state, specific error reasons).
  - Captain's MSD hologram overlay (drone positions, summary, emergency recall).
  - Client/server sync packets for moving VS ships and multiplayer; adrift drone recovery.
- **Stage 7 (#784 — Full Suite, Performance, CI):**
  - Bastion 6-drone tick-time benchmarks and navigation profiling.
  - Full CI pass including the 8 evidence-dependent tests that could not run on the box.
- **Stage 8 (#784 — Live Minecraft Verification & Demos):**
  - Torpedo-damage auto-deploy -> repair -> supply consumption -> redock demo.
  - Manual-order demo, Fleet Battle disable demo, multiplayer moving-ship sync verification.
  - Fix any defects found in live testing before merging.
