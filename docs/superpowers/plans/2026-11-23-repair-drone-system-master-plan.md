# Voidcraft Prime — Advanced Repair Drone System (Master Plan)

**Last updated:** 2026-11-23
**Target branch:** `develop` (PRs targeting `develop`; do NOT skip required CI; do NOT merge until CI + live Minecraft verification pass and defects are fixed).
**Owner rules in force:**
- Status report after every stage: what the stage asked for, what was done, and an updated ETA for the rest.
- **Visual previews early and frequently (HIGH PRIORITY):** Send actual screenshots (front, side, 3/4 views) and short video/GIF clips as soon as each milestone is visible—do NOT wait for a stage to finish. Always label whether a preview is from **Blockbench** or **real Minecraft**.
- **Never** start Minecraft on Kizek's PC. Never delete/modify files on his PC unless explicitly named. Don't touch laptop branch `fix/endeavour2-core-cap` or `.worktrees/`. No Cursor CloudAgent.
- **GeckoLib 4 PoC Gate:** Before full-scale implementation, prove one real Blockbench-authored animated drone playing smoothly in real Minecraft via GeckoLib 4, and send screenshots + video of the PoC. If the PoC fails, stop and report the blocker.

---

## 1. Core Architecture & Gameplay Requirements

### A. Animation & Modeling Stack
- **Authoring:** Blockbench MCP (`user-blockbench`, Blockbench 5.2.2) for all drone models, textures (with emissives), mechanical bones, rigging, animations, and animated bay mechanisms. No new Blender/Python modeling for drones unless a hard technical limitation requires it; preserve existing Blender/`.vmesh` pipelines elsewhere.
- **Runtime:** **GeckoLib 4** for Fabric 1.20.1 as a **normal external Fabric mod dependency** (just like Valkyrien Skies — NO Jar-in-Jar bundling, never include GeckoLib inside Voidcraft's JAR). Declare the dependency in `fabric.mod.json`, pin a compatible 1.20.1 version (`verifySelectedPins`), ensure missing dependency produces a clear installation error, and document in ADR. Use GeckoLib controllers/blending/keyframes rather than building a custom skeletal renderer; write custom integration only where needed for Voidcraft's moving VS ships and specialized systems.

### B. Three Distinct Drone Classes (`ComponentGrade`)
Three **visually distinct 3D models, rigs, textures, and animation sets** (never one model scaled):

| Grade | Material Capacity | Active Battery | Recharge Time | Capabilities |
|---|---:|---:|---:|---|
| **Light** | 12 units | 3 min | 45 s | Small, agile; 1–2 compact arms, lightweight thrusters/tools. Repairs Light equipment & basic hull. Usable equipment for future Light ships (not pre-installed on the 5 presets). |
| **Standard** | 24 units | 4 min | 60 s | Medium industrial drone; 2 articulated arms, independent thrusters, retractable welder/cutter/diagnostic/grip tools. Repairs Light + Standard. |
| **Capital** | 48 units | 5 min | 90 s | Large heavy-duty robot; reinforced chassis, multiple heavy arms, heavy welding/cutting, advanced sensors, high durability/power/cost. Repairs Light + Standard + Capital. |

### C. Five Required Ships, Bays & Preloaded Starting Supplies
First-spawn only on eligible preset ships (persisted so no refill/duplication on reload, chunk load, dock, recall, repair, or copy). Ordinary Survival ships use normal crafting/economy. Exact item IDs verified against registered items in Stage 1; extend authoritative Capital repair recipes so Capital armor restores real Capital armor using real Capital materials (never silently substituting generic hull plating).

| Ship | Grade | Drones | Bay Design | Starting Supplies |
|---|---:|---:|---|---|
| **USS Bastion** | Capital | 6 | Capital-class multi-cradle maintenance facility, segmented armored doors, platforms, handling gear, shared scheduling & collision avoidance | 512 `voidcraft:hull_plating`, 384 `voidcraft:capital_hull_plate`, 128 `voidcraft:capital_armor`, 192 `voidcraft:power_conduit`, 256 `voidcraft:component_parts`, 96 `voidcraft:console_parts`, 128 `voidcraft:coolant_conduit`, 128 `voidcraft:fire_suppressant`, 64 `voidcraft:emergency_cable` |
| **USS Strake** | Standard | 2 | Compact 2-drone bay integrated into blade-shaped hull; hull-matched retractable doors, articulated cradles | 192 `voidcraft:hull_plating`, 64 `voidcraft:power_conduit`, 64 `voidcraft:component_parts`, 32 `voidcraft:console_parts`, 48 `voidcraft:coolant_conduit`, 48 `voidcraft:fire_suppressant`, 24 `voidcraft:emergency_cable` |
| **Endeavour** | Standard | 1 | Custom fitted bay in `EndeavourHull` | 96 `voidcraft:hull_plating`, 32 `voidcraft:power_conduit`, 32 `voidcraft:component_parts`, 16 `voidcraft:console_parts`, 24 `voidcraft:coolant_conduit`, 24 `voidcraft:fire_suppressant`, 12 `voidcraft:emergency_cable` |
| **Endeavour 2** | Capital | 1 | `EndeavourHull` bay via Capital refit swap table | 32 `voidcraft:hull_plating`, 128 `voidcraft:capital_hull_plate`, 32 `voidcraft:capital_armor`, 64 `voidcraft:power_conduit`, 64 `voidcraft:component_parts`, 24 `voidcraft:console_parts`, 40 `voidcraft:coolant_conduit`, 32 `voidcraft:fire_suppressant`, 16 `voidcraft:emergency_cable` |
| **Endeavour 3** | Standard | 1 | `EndeavourHull` bay via Standard refit swap table | 96 `voidcraft:hull_plating`, 32 `voidcraft:power_conduit`, 32 `voidcraft:component_parts`, 16 `voidcraft:console_parts`, 24 `voidcraft:coolant_conduit`, 24 `voidcraft:fire_suppressant`, 12 `voidcraft:emergency_cable` |

### D. Physically Functional Deployment Bays
- Closed doors physically seal the ship and preserve atmosphere.
- Opening doors create a genuinely clear launch path with real collision behavior.
- Obstructed, destroyed, unpowered, or malfunctioning doors prevent launch when appropriate.
- Doors, cradles, clamps, guide lights, and drone motion stay synchronized on moving/rotating VS ships and in multiplayer.
- Server owns authoritative physical state; GeckoLib renders smooth mechanical animations.

### E. RepairSystem, Cargo Resupply, Maintenance & Economy
- Real `ActorKey` with `RepairAccessPort` and `RepairInventoryPort` decorators around `RepairSystem`. Preserve all permission, protection, hazard, escrow, revision, and validation rules. No fake repairs, no repairing through solid walls, no above-grade repairs.
- Exterior repair drones service reachable exterior systems (~2–4 s per exterior hull block, server-authoritative completion).
- **Automatic ship cargo resupply:** Cached/event-driven discovery of authorized same-ship cargo containers → physical bay locker → docked drones → `RepairSystem`. Never pulls from player inventories, unrelated containers, or other ships. Concurrency-safe escrow, no duplication on reload/interruption/destruction.
- **Ship power:** Bays and drone recharging consume real ship power; no free charging in flight.
- **Maintenance & replacement lifecycle:** Drones have real health and sustain partial damage. Damaged drones can return to bay for servicing (consumes real materials, power, and time). Destroyed drones remain lost until legitimately replaced via a real fabrication/replacement process (costs scale by Light/Standard/Capital, consumes real resources, produces 1 drone). Docking never magically restores destroyed drones.
- **Bastion performance:** Shared task scheduling + bounded navigation across all 6 Capital drones; no repeated full-hull scans or 6 independent expensive pathfinding searches per tick; measure server tick impact with all 6 deployed on a moving ship in multiplayer.

### F. Controls, Policies & Fleet Battle Hard-Disable
- **Automatic (default ON on the 5 presets) + Manual** deployment. Don't launch every drone for one minor task.
- **Damage Control Console — `DRONES` tab** (no new bridge console):
  - Fleet summary (capacity, active, docked, damaged/destroyed, open tasks, auto status, policy, supplies, maintenance/fabrication status).
  - Per-drone telemetry (designation, class, position/assignment, battery, health/condition, carried materials, repair progress, dock assignment, refusal/fault reason).
  - Controls: `AUTO ON/OFF`, `LAUNCH`, `RECALL`, `RECALL ALL`, `ASSIGN TASK`, `PAUSE/RESUME`, `PRIORITY SETTINGS` (6 tiers: hull breaches/atmosphere, critical power, life-support/cooling, propulsion, other structural, weapons/sensors/nonessential), `BEHAVIOR SETTINGS` (`SAFE` / `NORMAL` / `EMERGENCY` driven by real server-side threat evidence), maintenance/fabrication status.
- **Captain's Master Systems Display (MSD):** Compact fleet summary, 3D hologram drone positions & status (especially Damage mode), and emergency recall control.
- **Fleet Battle — server-enforced OFF:** Blocks auto & manual launch, safely interrupts active repairs and refunds reserved materials, blocks all drone repair actions, UI displays `DISABLED — FLEET BATTLE`, restores only after leaving match.

### G. Required Animation Sequences (20+)
Docked idle, power activation, arm unfolding, thruster deployment, bay door opening, launch cradle release, physical emergence from hull, free-flight maneuvering (banking, corrections, stabilization), dynamic thruster orientation, sensor scanning + work lights, tool deployment, welding & hull repair (sparks, audio), component repair & material handling, tool retraction, return approach, precision docking, mechanical clamp engagement, bay door closure, emergency recall, damage/low-battery/failed-docking/destruction/shutdown.

---

## 2. Visual Preview Milestones (Deliver Early & Frequently!)
Send actual images (front, side, 3/4 views) or short video/GIF clips as soon as each is ready, explicitly labeled **Blockbench** or **Real Minecraft**:
1. First recognizable drone model (WIP OK) — Blockbench
2. GeckoLib PoC: first animated drone running in-game — Real Minecraft (screenshots + video)
3. Finished Light, Standard, and Capital drone models — Blockbench
4. First articulated arm animation — Blockbench / Minecraft clip
5. First thruster rotation / flight animation — Blockbench / Minecraft clip
6. First bay-door and docking-cradle animations — Blockbench / Minecraft clip
7. First complete drone launch sequence — Real Minecraft clip
8. First working repair/welding sequence — Real Minecraft clip
9. First complete launch → torpedo damage → auto-repair → supply drain → redock demo — Real Minecraft clip
10. Finished Damage Control `DRONES` tab — Real Minecraft screenshot
11. Finished Captain's 3D hologram drone tracking — Real Minecraft screenshot

---

## 3. 8-Stage Implementation Plan

| Stage | Scope | ETA |
|---|---|---|
| **Stage 1 — Sync, Census, Issues, ADRs & Spec** | Sync `develop` via laptop `gh`; block census of all 5 hulls (Bastion 6-bay facility, Strake 2-bay, Endeavour/E2/E3); audit all 9 starting-supply items & Capital repair recipes; inspect Fleet Battle hooks & Captain's MSD; file Epic + implementation issues; write ADRs (lift `VISION.md` deferral + GeckoLib 4 pin) & full design spec. | 4–5 h |
| **Stage 2 — GeckoLib 4 Integration & Live PoC Gate** | Pin GeckoLib 4 (Fabric 1.20.1, `verifySelectedPins`, obfuscation/packaging check); install Blockbench GeckoLib plugin via MCP; author first recognizable drone + basic skeletal animation in Blockbench MCP (**send WIP model screenshots + Blockbench clip**); render & animate it inside real Minecraft (**send PoC screenshots + video**). Stop and report if PoC fails. | 4–6 h |
| **Stage 3 — All 3 Drone Models, Bay Mechanisms & Full Animations** | Author distinct Light, Standard, and Capital models, textures + emissives, rigs, and all 20+ animations + animated bay doors/cradles/clamps in Blockbench MCP. Send visual previews continuously as each model and animation lands. | 10–14 h |
| **Stage 4 — Server Domain, RepairSystem, Cargo Resupply, Maintenance & Fleet Battle** | `RepairDroneSystem` in ship-local space (`ShipFrame`), `ComponentGrade` tuning/capabilities, Capital repair recipe audit & extension, `RepairAccessPort`/`RepairInventoryPort` decorators, cached ship-cargo → bay-locker → drone resupply + escrow/persistence, ship-power charging, shared Bastion task scheduler & bounded voxel navigation, drone health/servicing/destruction/fabrication lifecycle, auto+manual dispatch, SAFE/NORMAL/EMERGENCY policies, Fleet Battle hard-disable, unit & integration tests. | 8–10 h |
| **Stage 5 — Physically Functional Bays, 5-Ship Fitment & Preloaded Supplies** | Authoritative bay block entities (atmosphere-sealing closed doors, real open-path collision, obstruction/power/damage interlocks, GeckoLib doors/cradles/clamps/guide lights), hull-matched installations for Bastion (6), Strake (2), Endeavour/E2/E3 (1 each via refit tables), persisted first-spawn preset drones & exact starting supplies, per-ship spawn/lint tests. | 8–10 h |
| **Stage 6 — Client Visuals, Audio, Damage Control DRONES Tab & Captain's MSD** | GeckoLib animation controllers synced to server state, moving/rotating VS ship interpolation, thruster plumes, scan beam, welding sparks, work lights, sound cues, LOD/quality settings, Damage Control `DRONES` tab (including maintenance/fabrication status), Captain's MSD 3D hologram + emergency recall, bounded multiplayer packets. Send UI & in-game clips as they land. | 8–10 h |
| **Stage 7 — Full Suite, Performance, CI & PR(s) to `develop`** | `checkFormat`, full test suite, save/reload anti-duplication tests, moving/rotating/gravity tests, Fleet Battle lockout tests, 6-drone Bastion server-tick benchmarks, open PR(s) targeting `develop` with CI running (do NOT merge yet). | 4–6 h |
| **Stage 8 — Live Minecraft Verification & Polish** | Run all live checks on my computer across all 5 ships (torpedo damage → auto-deploy → repair → supply drain → redock; manual order; grade limits; battery & recharge; drained cargo; destruction & fabrication; Fleet Battle refusal; 2-player sync; moving/rotating carrier; 6-drone Bastion tick performance). Send screenshots & videos, fix any defects found, re-verify CI + live tests before merge. | 10–14 h |

**Total estimated time:** ~56–75 hours across sessions.
