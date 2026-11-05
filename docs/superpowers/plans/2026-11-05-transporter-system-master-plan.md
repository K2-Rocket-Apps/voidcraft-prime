# Transporter System Master Plan (rev 1)

> **Status: PLANNING ONLY. Nothing in this document is implemented.** It is a proposal for the repository
> owner's approval. No gameplay code, asset, ADR, generator change or test described here exists yet, and
> nothing below may be counted as implemented functionality until the phase that delivers it has merged with
> its acceptance evidence. Implementation must not start until the owner approves this plan (section 26).
>
> **For agentic workers:** work phase by phase (section 21). Each phase is one or more GitHub issues with the
> repository's issue contract (AGENTS.md "Issue contract"). Do not merge two phases into one PR, do not skip a
> phase's acceptance evidence, and do not silently drop a requirement: the traceability matrix (section 22) is
> the checklist.

- **Date:** 2026-11-05
- **Branch it was written on:** `ccr-de5e5664-o7rl53`, cut from `develop` at `cb55fae1` (PR #567 merged).
- **Inputs:** the owner's *Complete Transporter System Master Planning Request* (20 parts, "the request") and
  the owner-supplied *Voidcraft Prime — Transporter Master Plan / Complete Report* (sections 0–30, "the
  report"). The request is the governing document; where the report disagrees with it, the request wins and
  the disagreement is recorded in section 2.3. Everything in the report that does not conflict has been folded
  in, with its numbers labelled **proposed**.
- **Owner correction received while planning:** the reference server's storage has moved from spinning disks
  to SSDs. ADR-0003's recorded R710 figures (a synchronous 4 KiB write taking 23–35 ms on a "virtual spinning
  disk") are therefore stale. This plan cites them only as the last *documented* measurement, requires the
  journal latency to be re-measured on the SSD host (experiment X-12), and does not depend on either number:
  durable writes never run on the server thread (section 19.3). Updating ADR-0003's host row is a separate,
  owner-directed documentation fix, not part of this planning PR.
- **Scope of factory fit-out:** exactly three ships: USS *Endeavour*, USS *Strake*, USS *Bastion*. No other
  ship class is fitted in this plan's scope (the Cosco's empty `TRANSPORTER_ROOM` template and the Tempest are
  explicitly out of scope; see section 2.3).
- **Every number in this document is PROPOSED until measured,** unless it is quoted from existing code, an
  existing ADR, or a measurement this plan cites by path.

## Table of contents

1. Executive summary
2. Governing rules, inputs and reconciliation
3. Repository audit and evidence table (request Part 1)
4. Architecture overview, module map and diagrams
5. Physical transporter machinery (request Part 2)
6. The holographic transporter console (request Part 3)
7. Selecting ships and destinations (request Part 4)
8. Transport modes (request Part 5)
9. Getting back to your ship: communicators, beacons, recall (request Part 6)
10. Sensor and life-sign scanning (request Part 7)
11. Hostile boarding and involuntary personnel transport (request Part 8)
12. Regional shields and hull defenses (request Part 9)
13. Power, heat, damage and engineering (request Part 10)
14. Cinematic transporter animation (request Part 11)
15. Original sound design (request Part 12)
16. Planetary transport (request Part 13)
17. Lumen and solo operation (request Part 14)
18. Factory fit-out of the Endeavour, Strake and Bastion (request Part 15)
19. Server authority, persistence and recovery (request Part 16)
20. Performance and compatibility (request Part 17)
21. Implementation roadmap (request Part 18)
22. Requirements traceability matrix (request Part 19)
23. Risk register
24. Complete test matrix
25. End-to-end gameplay walkthroughs
26. Decisions requiring the owner's approval
27. Unresolved experiments
28. First playable milestone, version scoping and full-feature completion criteria
29. How this plan was verified, and its review record

---

## 1. Executive summary

**What is built.** A transporter is a real, server-owned ship subsystem made of placed, powered, damageable
components: a **transporter core** that runs the operation and holds its energy capacitor, flush **transporter
pads**, overhead **transporter emitters**, a **pattern buffer** that carries the operation journal and enables
advanced operations, and a **Transporter Operations console** whose 3D **hologram** floats in the room for every
nearby crew member. A larger room adds a free-standing **holographic projector table**. Defensive and remote
equipment follows: the **transport inhibitor**, **transport beacon**, **personal transport communicator**,
**personal scrambler** and **brig receiver**.

**How it works.** Every transport is one *operation* in a strict server state machine
(`IDLE → TARGETING → LOCKING → ENERGIZING → DEMATERIALIZING → COMMIT → MATERIALIZING → COOLDOWN`). It runs inside
Voidcraft's existing tick phases: P3 admits station commands and declares power demand, P6 advances charge,
heat and lock, P7 makes the final checks and produces an immutable relocation plan, and P8 relocates each
passenger at most once (never duplicated). Destinations are always **server-issued typed references** (a pad, a landing marker, a
beacon, later a surface site), never client coordinates. A destination aboard a Valkyrien Skies hull is stored
in **ship-local coordinates** and resolved through that ship's live `ShipFrame` at the commit tick, which is the
pattern the turbolift already uses (ADR-0075, `TurboliftGateway`). A durable journal entry is written, off the
server thread, while the beam charges; recovery never replays a commit (section 19).

**What makes it impressive.** The console's hologram has three modes. **Physical** (default) draws the selected
ship with its real block materials (textured, lit, with glass, emissive lights and panel detail) and a light
holographic finish. **Technical** is a cyan schematic with wireframe edges, the six real shield regions, damage
and system markers. **Cutaway** slices the ship deck by deck and shows only rooms the operator is entitled to
see, with green, amber, red and grey landing markers. The transport itself plays a 60-tick (3.0 s) sequence:
pads and emitters light, ribbons form, the passenger's real model, armour and held items dissolve, the server
commits at tick 32, and the passenger materializes at the destination. All of it is synchronized to server
stage events and has original, synthesized, mono, positional sound.

**Who gets it first.** Every newly generated Endeavour (1 pad, LIGHT core), Strake (2 pads, STANDARD core) and
Bastion (4 pads, CAPITAL core, in her reserved D4 room) comes with a working installation. Exact block tables
are in section 18; every coordinate there was read from the generators' output on this commit.

**First playable milestone (M1, end of phase T5):** spawn any of the three ships, walk into the transporter room,
select another real (moving) ship's transporter pad on the console, energize, watch and hear the full cinematic
sequence, and materialize on that ship. The console's hologram at M1 is the existing family-coloured hull mesh
in Technical mode. **M2 (end of T8)** adds the high-fidelity Physical mode and Cutaway with free landing
markers. Everything else (sensors and life signs, boarding, inhibitors, involuntary transport, communicators,
Lumen, space deployment) follows in phases T9–T16. Planetary transport (T17) is **blocked** on open issues
#39, #40 and #41, because no playable planet surface exists.

**Decisions the owner must make before T0 closes** are listed in section 26 (twenty-four of them, each with a
recommendation). The largest are: how much of an enemy ship's exterior and interior a transporter scan may
disclose (D-03, D-04, D-05), whether a friendly "transport window" is a real per-region shield state (D-07),
the involuntary-transport rules (D-11 to D-13), and the journal's recovery policy (D-16).

---

## 2. Governing rules, inputs and reconciliation

### 2.1 Repository rules this plan obeys (AGENTS.md)

- **Valkyrien Skies stays behind the Ship API.** No transporter class outside `voidcraft-adapter-vs*` names a VS
  type. Ship frames, kinematics and block samples come through `ShipStatePort`, `ShipBlockPort` and `ShipFrame`
  (`modules/voidcraft-model/src/main/java/dev/voidcraft/model/space/ShipFrame.java`). Both architecture gates
  (`checkArchitectureSources`, `checkArchitectureBytecode`) must stay green in every phase.
- **Ship-local space is explicit.** Every coordinate in a transporter record names its space: `BlockCell`
  (ship-local block), `ModelPoint` (ship-local continuous), `WorldPoint` (world). Conversions only through
  `ShipFrame.toWorld`/`toModel`, with golden tests (section 24).
- **Server authority.** Clients never decide a lock, a destination, a shield state, power, a relocation or an
  outcome. Clients render.
- **Scale with changed state.** Installation discovery is event-driven (component discovery and
  `InvalidationTopic`s); no per-tick whole-ship scans; landing-marker generation is bounded and cached.
- **Same capabilities for humans, automation, Lumen and future NPC crew.** Every transporter action is a
  station command through `StationGateway`; Lumen tools submit those same commands.
- **Smallest contract with a real consumer.** Every port named here has a consumer in the same phase.
- **Owner's PR timing rule (2026-11-04):** when a phase is ready apart from its final local test run, commit,
  push and open its PR, then run the long tests while CI runs and report them on the PR.
- **Review bar:** independent same-family review with re-verified fixes.

### 2.2 Planning conventions followed

Plans live in `docs/superpowers/plans/` with a dated filename (as `2026-11-04-nullstar-warhead.md`). Durable
decisions go to ADRs in `docs/decisions/` at implementation time. The last ADR on `develop` is
`0150-uss-bastion-capital-ship.md`; the Nullstar plan names `0151-nullstar-warhead.md` for itself, so the
transporter ADRs take **the next free numbers when T0 is written**, referred to here as **ADR-T1 … ADR-T6**:

| Placeholder | Subject |
|---|---|
| ADR-T1 | Transporter architecture: components, state machine, tick phases, typed targets, timing profiles |
| ADR-T2 | Transport journal, recovery policy and the at-most-once, never-duplicated relocation proof |
| ADR-T3 | Transporter hologram: disclosure tiers, appearance shell, rendering pipeline, compatibility |
| ADR-T4 | Personnel sensing: `CREW_COUNT`/`INTERNAL_LAYOUT` contributors, life signs, pattern locks (amends ADR-0031's contributor list and ADR-0148 D9's single purpose of `ShipOccupancy`) |
| ADR-T5 | Shield transport windows, inhibitors, scramblers, boarding and involuntary transport (amends ADR-0123's match rules) |
| ADR-T6 | Factory fit-out of the Endeavour, Strake and Bastion, and the refit policy for saved ships |

### 2.3 Reconciliation of the request and the supplied report

| Topic | Request says | Report says | This plan |
|---|---|---|---|
| Ships fitted | ONLY Endeavour, Strake, Bastion | Cosco/Tempest designated rooms | Only the three. Cosco/Tempest listed as a later, separately approved follow-up |
| Forced transport of enemy players | Separate operation type, configurable per game mode, **disabled by default**, ≥3.2 s warning (never <2.4 s) | "No forced player-kidnap transport" | Built as a separate `INVOLUNTARY` operation type, off by default and off in Fleet Battle alpha; the report's stance becomes the default configuration. Decision D-11 |
| Commit timing | Normal commit at 1.6 s must not contradict the involuntary warning minimum | 60-tick sequence, commit at ticks 26–32 | Two timing profiles: `STANDARD` commits at tick 32 (1.6 s) of a 60-tick sequence; `INVOLUNTARY` commits ≥64 ticks (3.2 s) after the target's warning, with a code-enforced floor of 48 ticks (2.4 s) |
| Hologram of an enemy | Physically shaded, recognizable geometry | Exterior proxy only; never exact block mesh unless legitimately disclosed | Physical mode for a hostile contact draws only a server-sent *appearance shell* at the resolution its scan tier earned (D-03). Own and allied ships draw at full fidelity |
| Hostile destination | Known, safe landing location; shields must allow | Scanner-qualified safe interior markers, inhibitors protect | Same; marker sources enumerated in section 11.2 |
| Friendly shield window | Real shield state change, authorized by that ship | Same (recommended) | Same; new per-region command (section 12.3) |
| Planets | Blocked on #39/#41 if no surface | Same | Blocked phase T17; no planetary interface or target type is added before it |
| Tiers and ranges | Not specified | 256 / 1,024 / 4,096 blocks; 1 / 2 / 4 pads | Adopted as PROPOSED tuning for LIGHT / STANDARD / CAPITAL cores |
| Lock quality | Not specified | Product of five factors; 0.75 / 0.60 thresholds | Adopted as PROPOSED (section 10.5), with the double-counting caveat |
| Delivery units | Phases with 10 attributes each | PR A–H | Section 21's T0–T18 phases; the report's PR A–H map onto them (section 21.1) |

### 2.4 Affiliation: what "side", "friendly", "allied" and "crew" mean

Every check in this plan that says *side*, *friendly*, *allied* or *crew* asks one domain function,
`TransportAffiliation`, built only from facts that exist today:

| Situation | A player or ship is friendly to ship S when | Source |
|---|---|---|
| S is in a LIVE match | They are on S's match side | `MatchSides` / `MatchSideRegistry` (ADR-0123) |
| S is not in a match and a damage claim names S | They are S's claim owner or one of its allies (players by UUID; another ship is friendly when its own claim owner is S's owner or ally) | `voidcraft/damage-claims.txt` (`docs/damage-protection.md`) |
| S is not in a match and no claim names S | Under `-Dvoidcraft.damage.unclaimed=open` (the default) everyone is friendly to S (the co-op sandbox case); under `protected` nobody is, and only server operators may transport to or from S | ADR-0067 D6 |

*Crew* of S means friendly to S. Persistent ship ownership (issue #382) does not exist yet; when it lands it
replaces the claim rows of this table through an ADR, not by changing call sites.

---

## 3. Repository audit and evidence table (request Part 1)

Every path below was opened on this commit. "Exists" means code on `develop`, not an ADR proposal. Line
numbers are from this commit and are a reading aid only.

### 3.1 Evidence table

Legend for the *Status* column: **E** exists and is reusable as-is; **X** exists and must be extended; **N** completely new;
**C** conflicts with existing architecture or needs an ADR amendment; **V** needs experimental verification.

| # | Area | What exists (verified) | Status | What the transporter does with it |
|---|---|---|---|---|
| A1 | Tick phases | P0–P10 in `docs/ARCHITECTURE_PLAN.md` (P3 `INGEST_COMMANDS`, P5 `SOLVE_POWER`, P6 `SOLVE_SYSTEMS`, P7 `RESOLVE_INTERACTIONS` "commit nothing", P8 `COMMIT`, P9 replication, P10 persist/publish). `@CalledIn(TickPhase…)` annotations, e.g. `ShieldPowerSystem.setEnabled` is `P3_INGEST_COMMANDS` | E | Final checks in P7 produce an immutable `RelocationPlan`; P8 relocates. Confirms the request's P7/P8 suggestion |
| A2 | Player relocation precedent | Turbolift: `TurboliftGateway.ride` resolves a ship-local pad top through the live `ShipFrame` (`application/transit/TurboliftGateway.java:194-202`), and `TurboliftMenu.clickMenuButton` calls `ServerPlayer.teleportTo` then `TurboliftRegistrations.arrived` (`adapter/fabric/transit/TurboliftMenu.java:170-171`). ADR-0075 records a ride at 31.4 m/s landing 0.00 m from the pad, and a 0.25 s client-lag allowance (3.6 m aft at 28 m/s) | E/X | Reuse the ship-local→world resolution and the arrival hook. **Difference:** the turbolift relocates synchronously inside a menu click, outside the tick phases; the transporter must relocate in P8 with a journal (C: the turbolift pattern is not copied wholesale) |
| A3 | Held rider on a moving ship | `VoidcraftBootstrap.java:1939-1940` wires `TurboliftRegistrations.onArrival` to `CrewGravityHook.placed(rider, ship, shipFeet)` (ADR-0079); seats use the same hook (ADR-0129 D5) | E | Every transporter arrival on a hull is reported through an arrival callback that `VoidcraftBootstrap` installs and routes to the same `placed` hook (as it does for the turbolift at line 1939), so artificial gravity holds the passenger in the destination ship's frame. `CrewGravityHook` is in bootstrap, which application and adapter-fabric cannot see |
| A4 | `ShipFrame` | `model/space/ShipFrame.java`: `toWorld/toModel` for points and vectors, `isUnitScale()` refusal | E | Destination resolution and shield-path transforms |
| A5 | `ShipKinematics` | `model/ship/ShipKinematics.java`: frame, mass, inertia, `linearVelocityMetresPerSecond`, `angularVelocityRadiansPerSecond`, source tick | E | Point velocity `v + ω × r` for arrival and for the lock's motion-stability factor |
| A6 | Shield geometry | `ShieldBoundary.externalCrossing(geometry, frame, origin, impact)` (`model/shield/ShieldBoundary.java:47`) intersects one segment with the bubble and maps the entry to one of six `ShieldRegion`s (FORWARD, AFT, PORT, STARBOARD, DORSAL, VENTRAL). `ShieldFieldGeometry` is the field box. `ShieldRegionState` holds per-region `charge`, `enabled`, `collapsed`, frequency, heat | E | Source-exit and destination-entry checks per crossed region (section 12) |
| A7 | Lowering shields | Only whole-ship: `ShieldPowerSystem.setEnabled(origin, ship, enabled)` sets every region (`domain/shield/ShieldPowerSystem.java:730-751`), reached by `voidcraft:shield.set_enabled` (`domain/station/ShieldEnabledHandler.java`), with ADR-0148's `ShieldRaiseGate` deferring a raise during stealth | X | New per-region, time-limited, authority-checked transport window (section 12.3) |
| A8 | Hull defenses | `HullFieldSystem` (ADR-0148): polarization, breach fields, camouflage, cloak, `ShieldRaiseGate`, `StealthSignature`, `FireGate`; `HullFieldSystem.PowerPort.reserve/served` pattern; P3 `declareDemand` → P6 `step` → P7 plan → P8 commit (`domain/hullfield/HullFieldSystem.java:73-78`) | E/X | Transporter consults stealth and polarization; copies the P3/P6/P7/P8 power pattern exactly |
| A9 | Sensors and disclosure | `KnowledgeField` (`CREW_COUNT` line 91, `INTERNAL_LAYOUT` line 97, `HULL_SILHOUETTE`), `DisclosureMatrix` rows (`CREW_COUNT`, `INTERNAL_LAYOUT`: DEEP only, SENSORS role, lines 224-229), `ScanTier` NONE/BASIC/BETTER/DEEP. `PhysicalTruthAssembler` (lines 17-27) states that `CREW_COUNT` and `INTERNAL_LAYOUT` **have no contributor** and therefore disclose nothing | X/C | New contributors (section 10) through an ADR (ADR-T4); a field with no contributor still discloses nothing until then |
| A10 | Hull silhouette | ADR-0134: exterior-only voxel shell, ≤16 cells at BETTER, ≤32 at DEEP, flood-filled, built on demand under a budget, orientation **not** disclosed (D6); `HullSilhouetteService`, `HullSilhouetteReplicator`, channel `voidcraft:hull_silhouette` (`adapter/fabric/sensor/HullSilhouettePacket.java:12`) | X/C | Basis for the *appearance shell* (section 6.6). A recognizable hostile hologram needs higher resolution, block materials and orientation: an amendment the owner must approve (D-03, D-04) |
| A11 | Target locks and EWAR | `model/lock/LockState` (UNLOCKED, ACQUIRING, LOCKED, DEGRADED, BROKEN, RELEASED), `LockQuality`, `LockCause`; `model/ewar/EwarMode` (STANDBY, BARRAGE, TARGETED), `InterferenceBand` (NONE…SEVERE); ADR-0040 | E/X | Pattern lock reuses lock lifecycle vocabulary and interference bands; a separate `TransportLock` keeps fire-control locks untouched |
| A12 | Who is aboard | `ShipOccupancy` (`application/hullfield/ShipOccupancy.java`): per-player `aboard(UUID)` and `answer(UUID)` with the compartment, with hysteresis; scoped by ADR-0148 D9 to stealth visibility only | X/C | Truth source for life signs and `CREW_COUNT` once ADR-T4 widens its purpose |
| A13 | Compartments and atmosphere | ADR-0033/0034 topology, `CompartmentId`, pressure/oxygen; `PermissionedCompartmentInspector` guards layout; `ProductionSealCatalog.create()` (`domain/atmosphere/ProductionSealCatalog.java:49`): **unknown solid blocks seal** | E | Landing checks read compartment pressure/oxygen; new full-cube pads seal like plating; no catalog change needed |
| A14 | Station roles and permissions | `StationRoles` (12 built-in roles; DEFENSE at line 73 is the newest), `CommandDomain` (append-only, AUTOMATION and DEFENSE last), `StationPermissions` role→domain table (lines 115-117), `StationCommandKinds`, handlers such as `DefenseCommandHandler`, `BridgeRegistrations` console blocks (`ControlSharing.EXCLUSIVE`) | X | New role `voidcraft:transporter`, domain `TRANSPORTER` (appended), kinds `transporter.*`, console block registered like the Defense Console |
| A15 | Match sides | `MatchSideRegistry implements MatchSides` (`domain/match/MatchSideRegistry.java:18`), refusals `NOT_CREW`, `FRIENDLY_FIRE`, `NOT_IN_MATCH`, `MatchBlockGuard` (ADR-0123) | E/X | Boarders are not crew; boarding rules are a match policy (section 11) |
| A16 | Power | `PowerAllocationSystem`, `PowerNetworkSystem`, `PowerTypes` (conduit, breaker, storage, reactor), consumers joined by face adjacency (`HullFieldDiscoveryRules` doc) | E | Core, buffer, projector, inhibitor and beacon are ordinary loads |
| A17 | Heat | Per-family heat stocks with fixed cooling: `TractorPowerHeatMath`, `WeaponPowerHeatMath`, `LauncherPowerHeatMath`, `HullFieldHeatMath`; reactor coolant is reactor-only (`ReactorThermalSystem`) | E/X | `TransporterPowerHeatMath` follows the same convention. A shared component coolant loop does not exist (D-17) |
| A18 | Component discovery | `ComponentDiscoveryCatalog`, `GradedBlocks.register`, `GradedBlocks.variant` (STANDARD has no suffix, others `_light` / `_capital`), `DiscoveredComponent`, `ComponentOperatingState` OPERATIONAL/DEGRADED/INOPERATIVE/DESTROYED, wired in `VoidcraftBootstrap` (e.g. line 871) | E | `TransporterDiscoveryRules.registerInto` |
| A19 | Lumen | `ComputerTool`s in `adapter/fabric/computer/ConsoleTools.java` (`tool(name, description, domains, schema, handler → submit(kind, target, payload))`), `ComputerControlTools`, yielding claims (ADR-0137), every ship its own computer (ADR-0141), off in Fleet Battle (ADR-0142) | E/X | New `transporter_*` tools submit the same station commands |
| A20 | Combat audio | `CombatCue` enum, `CombatCueProfile` budgets, `CueRateLimiter`, `CombatAudioClient`, `scripts/render-combat-sounds.py` (synthesized, `--verify`), mono 44.1 kHz Ogg, `ClientAssetCompletenessTest` (`modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/assets/`) | E/X | New `TransporterCue` family under the same rules (section 15) |
| A21 | GPU hologram pipeline | `voidcraft-client/.../schematic/hologram/`: `HullVoxels` (a palette code per cell: **`SchematicPalette.Family`**, 8 families, not block identity), `HullScan` (bounded render-thread read, per-section diff), `HullMesher` (greedy per family, feature edges, regions), `HologramModel` (stale-job rejection, `MAX_PRIMITIVES` budget with coarsening), `HoloCamera`, `HullDecks` (deck detection for cutaway, ADR-0084 D6). Fabric side: `ShipHologram` (one kept ship, workers, bounded upload), `HologramRenderer` (GUI viewport, depth pre-pass, core shaders `hologram_hull/edge/overlay` with vanilla fallback), `SeatShipHologram` (world-space miniature through the client ship transform, vanilla position-colour, additive, depth-tested, Iris-safe) | E/X/V | Technical mode and the first world projection reuse it. Physical mode needs block identity and textures, which `HullVoxels` does not carry (section 6.4). Several kept ships, not one |
| A22 | World-space drawing on ships | `BridgeMonitorRenderer implements BlockEntityRenderer<BridgeStationBlockEntity>` (ADR-0117/0118); `SeatShipHologram` | E | Pattern for the console's in-world projection (a block-entity renderer drawn in the ship's transform) |
| A23 | Player render hooks | `EntityRenderDispatcherHideMixin` (adapter-vs-client, ADR-0148 D11: hide crew of a cloaked ship, Iris shadow pass included), `HumanoidModelPersonalMixin`, `ItemInHandLayerPersonalMixin` (ADR-0149) | E/X/V | Dematerialization wraps the same dispatcher (section 14.4) |
| A24 | Presentation pipeline | ADR-0060 is **Proposed, no production code** | C | Do not depend on it; follow its D9 compatibility and D10 accessibility rules |
| A25 | Persistence | Atomic temp-file-then-`ATOMIC_MOVE` writes on the server thread (`MatchArenaLedger`), `.unreadable` quarantine of a corrupt file (`MatchArenaLedger`; `FileCombatStatusStore` reports an unreadable file and leaves it in place); no fsync anywhere; ADR-0111's intent-before-act ledger and label adoption; ADR-0124's crash sweep | E/X/V | Journal follows the format and quarantine conventions but writes durably **off-thread** (section 19.3) |
| A26 | Networking | Typed channels such as `voidcraft:hull_silhouette`, `voidcraft:fire_result`, `voidcraft:seat_command`; wire-versioned Lumen channels | E | New `voidcraft:transporter_*` channels (section 4.6) |
| A27 | Fit-out generators | `EndeavourHull`, `StrakeHull` (+`StrakePower` hidden-conduit router, `StrakeVolume`, `Builder.verify()`), `BastionHull` (+`BastionPower` grid router; `TRANSPORTER_ROOM` at lines 267-269 and `transporterRoom()` at 1020; `fit()` refuses fittings in walkways) | X/C | Section 18. **Conflict:** `BastionHull.transporterRoom()` marks the whole room as walkway (`clear()` sets `keepClear`), so any fitting placed there is refused today. T3 must narrow the walkway to the corridor lane |
| A28 | Hull tests | `BastionHullTest` (walkability flood reaches `(0,15,-25)` "transporter room", line 296), `StrakeHullTest` (breaker in series) and `StrakeSystemsIntegrationTest` (lift-bank centroid on centre of mass, lines 187-188), Endeavour family (`EndeavourLevelFlightTest`, `EndeavourCameraFramingTest`, `EndeavourAirlockAndLiftTest`, …) | X/V | Every fit-out phase reruns them; mass and centroid shifts are risk R-08 |
| A29 | Space suits and vacuum | `SpaceSuitItem`, `SpaceSuitRegistrations`, `CrewLifeSupportHook`, `SpaceWeightless` | E | Survival after a space deployment or exterior extraction comes only from these rules |
| A30 | Planets | `model/celestial/*` (`CelestialBody`, `SurfaceCategory` "names a look, never a gameplay property"), ADR-0126 cube celestials; VISION Phase 13: #39, #40, #41 open; no surface dimension | C (blocked) | Planetary transport blocked (section 16) |
| A31 | Capture | Issue #398 (VC-M29) "Board and capture disabled ships through explicit authority transfer": open, proposed | — | Boarding never transfers ownership |
| A32 | Ship spawning | `ShipSpawnService` `ship spawn bastion` (line 90), `CastHull`, `CommandShips` | E | Live smokes spawn the three ships with `ship spawn` |
| A33 | Existing transporter code | None. Only `BastionHull.TRANSPORTER_ROOM` (reserved, empty) and `CoscoRooms.Kind.TRANSPORTER_ROOM`, a decorative template (`transporterPad()` places quartz slabs, sea-lantern "pads", blue glass and a cartography table) with no function | N | Everything in section 5 onward is new |

### 3.2 Experiments the audit already identifies

The full list is in section 27. The audit-driven ones are: whether atlas-sprite UV wrapping in a custom core
shader works for greedy textured quads (X-01); whether reusing compiled VS ship sections for the miniature is
viable under vanilla, Sodium and Iris (X-02); the client-lag allowance for an arrival on a fast ship (X-05);
what VS does with a player who was saved aboard a ship that later moved (X-07); the size of an appearance shell
on the wire (X-04); and the SSD journal latency (X-12).

---

## 4. Architecture overview, module map and diagrams

### 4.1 Architecture diagram

```mermaid
flowchart TB
  subgraph Client["Client (voidcraft-client, voidcraft-adapter-fabric-client, voidcraft-adapter-vs-client)"]
    CS[TransporterConsoleScreen<br/>focused view + controls]
    WP[TransporterProjectionRenderer<br/>BlockEntityRenderer, world-space]
    HC[TransporterHologramCache<br/>per-ship meshes: Physical / Technical / Cutaway]
    FX[TransportEffects<br/>pads, beam, dissolve, materialize]
    AU[TransporterAudioClient<br/>TransporterCue + rate limiter]
    CS -- same state --> HC
    WP -- same state --> HC
  end
  subgraph Net["Channels (voidcraft-adapter-fabric)"]
    REQ[[transporter_request C→S]]
    VIEW[[transporter_view S→C]]
    CYC[[transporter_cycle S→C]]
    SHELL[[hull_appearance S→C]]
    COMM[[transport_communicator C→S]]
  end
  subgraph Server["Server"]
    GW[StationGateway<br/>P3 admission: role, lease, rate, match side]
    TS[TransporterSystem<br/>P3 demand, P6 step]
    TR[TransportResolver<br/>P7 final checks → RelocationPlan]
    TC[TransportCommitter<br/>P8 relocate once per actor]
    MK[LandingMarkerService<br/>bounded, cached, disclosure-filtered]
    PS[PersonnelSensing<br/>life signs, pattern locks]
    JR[TransportJournal<br/>async durable writer]
    RP[TransporterReplication<br/>P9 per-observer views and cycle events]
  end
  subgraph Existing["Existing systems (read through ports)"]
    PWR[Power allocation]
    SH[ShieldPowerSystem + ShieldBoundary]
    HF[HullFieldSystem stealth/polarization]
    SEN[Sensors + DisclosureMatrix]
    ATM[Compartments/atmosphere]
    OCC[ShipOccupancy]
    MATCH[MatchSides + MatchBlockGuard]
    SAPI[Ship API: ShipStatePort, ShipBlockPort, ShipFrame]
    GRAV[TransportArrivals callback<br/>installed by bootstrap → CrewGravityHook.placed]
  end
  CS --> REQ --> GW --> TS
  TS --> PWR
  TS --> TR --> TC
  TR --> SH & HF & ATM & SAPI & MATCH
  MK --> SAPI & ATM & SEN
  PS --> OCC & SEN
  TC --> JR
  TC --> GRAV
  TS --> RP --> VIEW & CYC
  RP --> SHELL
  CYC --> FX & AU
  VIEW --> HC
  COMM --> GW
```

### 4.2 Module and package map

| Module | Package (new) | Contents |
|---|---|---|
| `voidcraft-model` | `dev.voidcraft.model.transporter` | Pure, MC-free records and math: `TransporterTuning` (per grade), `TransportTimingProfile`, `TransportStage`, `TransportOperationId`, `TransportTarget` (sealed), `TransportFault`, `TransportFaultCode`, `LockQualityMath`, `TransporterPowerHeatMath`, `LandingClearance`, `TransportPath` (shield-path segments), `PatternLockState`, `InhibitorVolume`, `TransportJournalEntry` |
| `voidcraft-domain` | `dev.voidcraft.domain.transporter` | `TransporterTypes`, `TransporterDiscoveryRules`, `TransporterSystem` (installation index, demand, charge, heat, lock, stage clock), `TransportOperation`, `InstallationIndex`, `TransportReservations`, `LandingMarkerService`, `PersonnelSensing`, `InhibitorField`, `TransportWindowLedger`, station handlers (`TransporterCommandHandler` per kind), the `TransportJournalPort` interface (declared here so persistence can implement it: persistence may see model, contract and domain, not application) |
| `voidcraft-domain` | `dev.voidcraft.domain.sensor` (extend) | `CrewTruthContributor`, `InteriorLayoutContributor` (ADR-T4), reading occupancy through a new domain port `OccupancyPort` (aboard ship and compartment per player), because `ShipOccupancy` lives in application and domain may depend on model only |
| `voidcraft-domain` | `dev.voidcraft.domain.shield` (extend) | `ShieldPowerSystem.setRegionEnabled(...)` and the window ledger hook |
| `voidcraft-application` | `dev.voidcraft.application.transporter` | `TransporterTickDriver` (P3/P6/P7/P8/P9/P10 entry points), `TransportResolver`, `TransportCommitter`, `TransportRecovery`, ports `TransportActorPort`, `TransportWorldPort`, `TransportArrivals`, `TransportEventSink`; `ShipOccupancyView`, the application-side implementation of the domain's `OccupancyPort` over `ShipOccupancy` |
| `voidcraft-persistence` | `dev.voidcraft.persistence.transporter` | `FileTransportJournal` (append-only segments, async durable writer, `.unreadable` quarantine) |
| `voidcraft-diagnostics` | `dev.voidcraft.diagnostics.transporter` | `PermissionedTransporterInspector` (targets are sensitive, like `PermissionedLockInspector`) |
| `voidcraft-adapter-fabric` (may reach domain only through application, `module-rules.txt`) | `dev.voidcraft.adapter.fabric.transporter` | Blocks, block entities, items, `TransporterRegistrations`, `TransporterIds`, `FabricTransportActor` (the one place `teleportTo` is called), channels, menus, dev commands |
| `voidcraft-adapter-fabric-client` | `dev.voidcraft.adapter.fabric.client.transporter` | `TransporterConsoleScreen`, `TransporterProjectionRenderer`, `TransporterHologramCache`, `PhysicalHologramRenderer`, `TransportEffects`, `TransporterAudioClient`, mixins for the dissolve |
| `voidcraft-client` | `dev.voidcraft.client.transporter` | Pure client math: `AppearanceVoxels`, `AppearanceMesher`, `HoloOrbitCamera`, `MarkerPicking`, `CutawayModel` |
| `voidcraft-adapter-vs-client` | (extend) | Only if X-02 chooses the compiled-section path: a VS-side accessor, recorded in `module-rules.txt` as ADR-0148 did |
| `voidcraft-bootstrap` | `dev.voidcraft.bootstrap.transporter` + scenario hulls | Wiring, tick order, fit-outs in `EndeavourHull`, `StrakeHull`, `BastionHull`, `/voidcraftdev transporter …` |

### 4.3 Tick-phase mapping

| Phase | Transporter work | Bound |
|---|---|---|
| P0 | Ship lifecycle: an installation or a destination ship that unloaded invalidates its operations (abort pre-commit, `TARGET_NOT_READY`) | per lifecycle event |
| P2 | Structure events: a placed/broken transporter block or an inhibitor dirties `InstallationIndex` and the marker cache for that ship only | per event |
| P3 | `StationGateway` admits `transporter.*` commands (role, lease, rate, match side, context); communicator requests; `TransporterSystem.declareDemand` reserves watts for idle, targeting and charging installations | O(active installations) |
| P5 | Existing power solve serves the reservations | existing |
| P6 | `TransporterSystem.step`: charge the capacitor from served watts, heat and cooling, lock quality update, stage clock advance, pre-commit aborts (power, heat, lock lost, actor interrupted), involuntary warning clock | O(active operations) |
| P7 | `TransportResolver.resolve`: for operations whose commit tick is now, run every final check against this tick's frozen state (ShipFrames from P1, shield states, inhibitors, block samples of the landing cells, actor validity, journal durable) and emit an immutable `RelocationPlan` or a fault. Commits nothing | ≤ `MAX_COMMITS_PER_TICK` (proposed 8) |
| P8 | `TransportCommitter.commit`: for each actor in each plan, journal-marker check, `TransportActorPort.relocate` once, the `TransportArrivals` callback for hull arrivals (bootstrap routes it to `CrewGravityHook.placed`), mark `COMMITTED` in memory, enqueue the journal record | same |
| P9 | `TransporterReplication`: per-observer console views, cycle stage events to entitled observers, appearance shells on change | change-only |
| P10 | Journal writer handoff (no I/O on the server thread), metrics | O(changed) |

Commands arrive in P3 and their effects appear in P6 at the earliest, matching every existing station command.

### 4.4 The operation state machine

```mermaid
stateDiagram-v2
  [*] --> OFFLINE
  OFFLINE --> IDLE: core intact, served >= idle watts
  IDLE --> TARGETING: console session selects a target
  TARGETING --> LOCKING: transporter.lock
  LOCKING --> LOCKED: quality >= stable threshold
  LOCKED --> LOCKING: quality drops (DEGRADED)
  LOCKING --> CANCELLED: lock broken / timeout / abort
  LOCKED --> ENERGIZING: transporter.energize (+ reservations + journal intent queued)
  ENERGIZING --> DEMATERIALIZING: tick 16
  ENERGIZING --> CANCELLED: power/heat/lock/actor/target fault
  DEMATERIALIZING --> COMMIT: commit tick, P7 checks pass
  DEMATERIALIZING --> CANCELLED: P7 check fails, or no journal ack by tick 28
  COMMIT --> MATERIALIZING: P8 relocated each actor once
  MATERIALIZING --> COOLDOWN
  CANCELLED --> COOLDOWN
  COOLDOWN --> IDLE
  IDLE --> OFFLINE: core destroyed / unpowered
```

`CANCELLED` before `COMMIT` never moves anyone ("pre-commit abort"). After `COMMIT` the operation can only end
`COMPLETED` or `RECOVERY_PENDING` (server restart); it is never rolled back by moving a passenger again.

### 4.5 Timing profiles

All numbers are PROPOSED and live in `TransportTimingProfile`, versioned and data-driven.

**`STANDARD` (all voluntary transports): the canonical tick table.** 60 ticks from the accepted energize, commit
at tick 32. Section 14.2's animation uses exactly these boundaries.

| Ticks | Stage | Server gates |
|---|---|---|
| (before 0) | `LOCKED`, pre-charge | The capacitor charges from served watts; ENERGIZE is offered only once it holds the operation's energy (section 13.1) |
| 0–5 | `ENERGIZING` / precharge | Journal `INTENT` handed to the writer at tick 0; the capacitor discharges along the sequence |
| 6–15 | `ENERGIZING` / energy field | — |
| 16–31 | `DEMATERIALIZING` | Passenger rules of 4.5a apply. The journal acknowledgement must arrive by tick 28, otherwise the operation aborts before commit (`JOURNAL_NOT_DURABLE`) |
| 32 | `COMMIT` | P7 checks, P8 relocation. **1.6 s** after energize |
| 33–49 | `MATERIALIZING` | Destination effects; passenger rules of 4.5a; control returns at tick 40 |
| 50–59 | `COMPLETE` | Pads fade; operation enters `COOLDOWN` |

**One power rule for the whole sequence (ticks 0–31):** the core must be served at least its idle watts (the
transport's energy comes from the already-full capacitor). Served below idle for 10 consecutive ticks →
`POWER_INTERRUPTED`, a pre-commit abort; the capacitor's energy is spent either way.

**`INVOLUNTARY` (section 11.4):** the target is warned at tick W (on their HUD, in audio and with a visible
shimmer). Commit is at **W + `warningTicks`**, where `warningTicks` defaults to **64 (3.2 s)** and the loader
**refuses** any configuration below **48 (2.4 s)**: `TransportTimingProfile.involuntary(int)` throws for less
than 48, and a unit test pins both constants. The beam animation for an involuntary transport starts at W, so
the 60-tick visual sequence is stretched to `warningTicks + 28` ticks. The standard 1.6 s commit never applies to
an involuntary operation, because the two are different `TransportOperationKind`s, and the kind is fixed at
creation.

**`EMERGENCY` (recall):** same 60 ticks, but energize may start before full lock quality is reached if the
recall policy allows it (D-14), at a power premium; never shorter than `STANDARD`.

### 4.5a Who may be a passenger, and what a passenger may do

**Eligibility (checked at ENERGIZE and again in P7).** A `VOLUNTARY` or `EMERGENCY_RECALL` operation may move only:

1. the operator who pressed ENERGIZE SELF;
2. a player standing on a selected pad who **confirmed** (a consent prompt on their screen, "BEAM TO <target>? YES /
   NO", answered within 10 s; the confirmation is bound to the operation id); or
3. a crew member of the source ship (section 2.4) who enabled *standing consent* on their communicator or in their
   settings for that ship; or
4. a paired communicator holder under the consent rules of section 9.2.

Anyone else standing on a selected pad (an enemy boarder, a bystander without consent) is **excluded** from the
operation and their pad slot is dropped; if the operator tries to include them, the request is refused as
`INVOLUNTARY_DISABLED` (or becomes an `INVOLUNTARY` operation only through its own command, section 11.4). A
voluntary 1.6 s commit therefore never moves a non-consenting player. Test: `PassengerEligibilityTest` (T3).

**What a passenger may do (all profiles; INVOLUNTARY uses its own stage lengths):**

| Ticks | Where | Movement | Attack, use items, open containers | Damage |
|---|---|---|---|---|
| 0–31 | Source | May look around; moving more than 0.5 m from the slot aborts for that passenger (`ACTOR_INTERRUPTED`) | Refused | Applies normally (no invulnerability); death aborts for that passenger |
| 32 | — | Relocated (P8) | — | — |
| 33–39 | Destination | None (the client is held in place) | Refused | Applies normally; the passenger is visible as a materializing silhouette from tick 33, so a defender can see and engage them |
| 40– | Destination | Normal | Normal | Normal |

Test: `PassengerRulesTest` (T3), and the live smokes check that an attack pressed during ticks 33–39 does nothing.

### 4.6 Data model (records, all immutable)

```java
// dev.voidcraft.model.transporter (illustrative shapes, final names fixed in ADR-T1)
record TransportOperationId(UUID id, long serverEpoch) { }
enum TransportOperationKind { VOLUNTARY, EMERGENCY_RECALL, INVOLUNTARY }
// The full hierarchy after every phase; each subtype is added by the phase that consumes it (T1 adds PadTarget).
sealed interface TransportTarget permits PadTarget, LandingMarkerTarget, BeaconTarget, CommunicatorTarget,
        SpaceDeploymentTarget, WorldSiteTarget, SurfaceTarget { }
record PadTarget(ShipKey ship, ComponentKey pad, long installationRevision) implements TransportTarget { }
record LandingMarkerTarget(ShipKey ship, long markerId, long catalogRevision) implements TransportTarget { }
record BeaconTarget(UUID beaconId, long beaconRevision) implements TransportTarget { }
record CommunicatorTarget(UUID player, UUID communicatorId, long pairingEpoch) implements TransportTarget { }
record SpaceDeploymentTarget(ShipKey fromShip, long offsetToken) implements TransportTarget { }
record WorldSiteTarget(DimensionKey dimension, long siteId, long siteRevision) implements TransportTarget { }
record SurfaceTarget(String bodyId, String surfaceInstanceId, long landingSiteId, long siteRevision)
        implements TransportTarget { }   // T17 only; resolver absent until #39/#41
record LandingSlot(Anchor anchor, double yaw) { }      // one reserved standing position
sealed interface Anchor permits ShipAnchor, WorldAnchor { }
record ShipAnchor(ShipKey ship, ModelPoint feet) implements Anchor { }   // ship-local, resolved at commit
record WorldAnchor(DimensionKey dimension, WorldPoint feet) implements Anchor { }
record TransportFault(TransportFaultCode code, Optional<ShieldRegion> region, String detail) { }
record RelocationPlan(TransportOperationId op, List<ActorMove> moves, long commitTick) { }
record ActorMove(UUID actor, Anchor from, Anchor to, WorldPoint resolvedFeet, WorldVector arrivalVelocity,
        DimensionKey destinationDimension) { }
```

`TransportFaultCode` (append-only, every value has a lang key, a Lumen explanation and a console text):
`CORE_OFFLINE`, `CORE_DAMAGED`, `POWER_INSUFFICIENT`, `POWER_INTERRUPTED`, `OVERHEATED`, `NOT_AUTHORIZED`,
`NOT_CREW`, `MATCH_RULES`, `NO_PAD_FREE`, `PAD_OBSTRUCTED`, `EMITTER_DAMAGED`, `BUFFER_REQUIRED`, `LOCK_LOST`,
`LOCK_TOO_WEAK`, `OUT_OF_RANGE`, `SHIELD_BLOCKED_SOURCE`, `SHIELD_BLOCKED_DESTINATION`, `SHIELD_RESTORED`,
`CLOAKED_SOURCE`, `TARGET_CLOAKED`, `INHIBITED_SOURCE`, `INHIBITED_DESTINATION`, `SCRAMBLED`, `JAMMED`,
`DESTINATION_UNSAFE`, `DESTINATION_OCCUPIED`, `DESTINATION_UNKNOWN`, `TARGET_NOT_READY`, `TARGET_DESTROYED`,
`ACTOR_INTERRUPTED`, `ACTOR_DEAD`, `ACTOR_DISCONNECTED`, `CONSENT_REVOKED`, `COMMUNICATOR_UNPAIRED`,
`BEACON_OFFLINE`, `SURFACE_NOT_AVAILABLE`, `JOURNAL_NOT_DURABLE`, `STALE_OPERATION`, `RATE_LIMITED`,
`INVOLUNTARY_DISABLED`, `RECOVERING`.

### 4.7 Network contracts

All channels are wire-versioned (`WIRE_VERSION` first byte), bounded, and validated on receipt (finite numbers,
known ids, list caps, stale epochs refused). Client→server payloads carry **tokens only**.

| Channel | Dir | Payload (bounded) | When |
|---|---|---|---|
| `voidcraft:transporter_request` | C→S | `sessionId`, `kind` (SELECT_TARGET, SCAN, LOCK, ENERGIZE, ENERGIZE_SELF, ABORT, SET_MODE, SET_ENABLED, REQUEST_WINDOW, SET_INHIBITOR, RECALL_CREW, PAIR_COMMUNICATOR, REVOKE_COMMUNICATOR, BRIG_RELEASE, INVOLUNTARY_ENERGIZE, CONFIRM_PASSENGER; each kind exists from the phase that delivers it), `targetToken` (long), `nonce` (int, idempotency), `passengerSelection` (≤ pad count) | Console input; becomes a station command envelope in P3 |
| `voidcraft:transporter_view` | S→C | Session view: installation status (power served/requested, capacitor, heat band, pads free/occupied/damaged), target list (contact tokens, pad tokens, marker tokens with colour + label), lock quality band and its named limiting factor, shield-path verdict per crossed region (own ship exact; target only as disclosed), fault | Change-only, ≤ 4 Hz per session, ≤ 8 KiB per message (proposed) |
| `voidcraft:transporter_cycle` | S→C | `opId`, `stage`, `startTick`, `commitTick`, source anchor (ship key + ship-local point), destination anchor (only to observers entitled to see it), passenger entity ids, `kind`, style flags (emergency, involuntary, interference) | Stage changes only; to players within presentation range of either end (section 14.5) |
| `voidcraft:hull_appearance` | S→C | Appearance shell chunks (section 6.6) | Once per (ship, revision, tier) per observer, rate-limited |
| `voidcraft:transporter_alert` | S→C | Intruder / incoming-signature alerts to a defending crew that legitimately detected them | On detection |
| `voidcraft:transport_communicator` | C→S | `communicatorSlot`, `nonce`, `kind` (RECALL, DISTRESS, CANCEL, CONSENT_ACCEPT, CONSENT_DENY, SET_STANDING_CONSENT, SET_EMERGENCY_CONSENT) | Item use |

Rate limits (PROPOSED): 10 transporter requests per second per player, 1 operation creation per installation
per 10 ticks, 4 communicator requests per 5 s per player. Over-limit → `RATE_LIMITED`, logged once per window.

---

## 5. Physical transporter machinery (request Part 2)

### 5.1 Rules common to every transporter block

- **Registered in its logic phase.** The core, pad, emitter, pattern buffer, console and projector table are
  registered in T2; the beacon and the communicator in T9; the inhibitor and the scrambler in T11; the brig receiver
  in T12. Nothing is registered before the phase that makes it work, so no block or item ever exists as decoration.
- **Real components.** Each block below is discovered by `TransporterDiscoveryRules.registerInto(catalog)` (the
  `HullFieldDiscoveryRules` pattern), becomes a `ComponentRecord` with a grade, fresh health and an operating
  state (OPERATIONAL / DEGRADED / INOPERATIVE / DESTROYED), and invalidates `POWER_TOPOLOGY` and `COMPONENT_INDEX` (plus a new
  `TRANSPORTER_INSTALLATION` topic) when placed, rotated or broken. Nothing is a fixture and nothing is decorative.
- **Installations.** `InstallationIndex` groups a core with the pads, emitters, buffers, consoles and projectors
  that are *bound* to it. Binding is computed on the ship's `TRANSPORTER_INSTALLATION` invalidation only, never per
  tick: every transporter block within the core's **binding radius** (PROPOSED 8 blocks LIGHT, 12 STANDARD, 16
  CAPITAL, ship-local Chebyshev distance) and in the same compartment or an adjacent one binds to the nearest core.
  A block with two equidistant cores binds to the one with the lower `ComponentKey`, deterministically. A ship may
  hold several independent installations (capital redundancy).
- **Appearance from authority.** Each block's look (offline / idle / charging / operating / damaged) is derived
  from the authoritative installation state replicated to the block entity (no client guess). Light emission is
  written to a block-state `power_level` property (0–3) under the existing presentation budget of at most 32 block
  updates a tick ship-wide (the reactor-heat precedent in AGENTS.md); animated parts are drawn by block-entity
  renderers from the replicated stage and need no block updates.
- **Assets.** Every model is authored in Blockbench under `art/blockbench/<block>/` and exported by
  `python3 scripts/asset_pipeline.py export`; `./gradlew checkAssetPipeline` covers source/export drift. Textures
  are 32×32 per face (matching the bridge-kit density; D-19), with separate emissive layers. No block ships with a
  generic cube or a placeholder texture: `verification/block-render-audit/` must photograph each one baking to a
  real model, and `ClientAssetCompletenessTest` must find its blockstate, model, lang key and item model.
- **Creative and crafting.** Ship blocks go into the Voidcraft ship-systems creative tab. Ship components are
  creative-only today with one exception, the phaser armory rack (`data/voidcraft/recipes/phaser_armory.json`,
  ADR-0149). The two personal items get recipes like `phaser_pistol.json`.
  Recipes for ship blocks are a survival-progression decision (D-20).
- **Material catalog.** Each block gets a `ProductionMaterialCatalog` row (integrity per grade). Seal behaviour
  needs no catalog row: unknown solid blocks seal (`ProductionSealCatalog`), so a pad set into a deck seals like
  the plating it replaced.

### 5.2 Transporter core: `voidcraft:transporter_core` (+ `_light`, `_capital`)

| Aspect | Specification |
|---|---|
| Component | `voidcraft:transporter/core`, capability `voidcraft:transporter/control`; grades LIGHT, STANDARD, CAPITAL |
| Role | Owns the installation's operations, capacitor, heat stock, cooldown, pad capacity, lock, journal handoff |
| Model | A waist-high cabinet, full-block footprint: armoured housing with a recessed glass column showing a turning focusing coil, cable bundles at the base, a status lens strip on the front face, rear heat-sink fins. Capital variant: twin coil columns and a heavier plinth |
| States | OFFLINE: dark glass, dull housing. IDLE: slow pulse in the column (2 s period), green status lens. CHARGING: column brightens with capacitor fill, coil spins faster, amber lens. OPERATING: white-cyan column peak synced to `COMMIT`. DAMAGED (DEGRADED): flickering column, red lens, spark particles on the replicated damaged flag. INOPERATIVE: dark with a red lens only |
| Animation | Block-entity renderer: coil rotation speed = f(stage, capacitor), column emissive intensity, lens colour |
| Sounds | `transporter.core_hum` loop (one per installation in range), `transporter.equipment_failure` on DEGRADED/INOPERATIVE transition |
| Power | Conduit-fed load. Idle 20 / 40 / 80 W; targeting 60 / 120 / 250 W; charging 300 / 600 / 1,500 W (LIGHT / STANDARD / CAPITAL, PROPOSED). Energy per operation in section 13 |
| Heat | Own heat stock (`TransporterPowerHeatMath`), per completed or aborted charge; warning, trip and damage thresholds; trip → `OVERHEATED`, refuses to energize until under warning |
| Integrity | DEGRADED: lock quality ×0.8, cooldown ×1.5. INOPERATIVE: installation OFFLINE |
| Placement | Any horizontal facing (front = status face); full block; must be on a ship (off-ship placement works only for a world installation, D-21) |
| Discovery | Axis = facing; binds pads, emitters, buffers, consoles and projectors (section 5.1) |
| Tests | Discovery, grade, demand per stage, heat trip, degraded multipliers, binding determinism, break → abort in-flight operation pre-commit |

### 5.3 Transporter pad: `voidcraft:transporter_pad`

| Aspect | Specification |
|---|---|
| Component | `voidcraft:transporter/pad`; one grade |
| Role | A departure and arrival position. The passenger stands on its top; its standing slot is `pad top + (0.5, 1.0, 0.5)` in ship-local space |
| Model | **Full-cube collision**, set flush into the deck (it replaces a deck cell). Top face: a 14-px circular emitter plate of six segmented light petals round a central lens, inside a chamfered steel ring; the edge of the plate is a thin raised lip (visual only). Sides: hull-plate texture with a conduit band so it reads as part of the deck |
| States | OFFLINE: matte petals. IDLE: faint petal outline. TARGETED (this pad selected as destination): petals chase clockwise, cyan. CHARGING/OPERATING: petals fully lit, white core, rising ring decal drawn by the BER. OBSTRUCTED: amber pulse. DAMAGED: cracked lens decal, one petal dark |
| Animation | BER draws the petal chase and the floor ring decal; synchronized to stage ticks |
| Sounds | None of its own; the beam cues play at the pad |
| Power | **Bound optic:** no conduit; its load is included in the core's demand (a pad that loses its core goes dark) |
| Integrity | DEGRADED: pad usable, adds a lock quality factor 0.9. INOPERATIVE: not offered as a slot |
| Clearance | Offered only when the two cells above its top are passable for a player box (0.6×1.8) and no other entity occupies them |
| Placement | No facing (petals are symmetric); a pad must have a solid-free 2-high space above to be offered |
| Tests | Slot position in ship-local space, obstruction, occupancy detection from the server's entity positions, damaged exclusion, collision is a full block (a player standing on it never falls through, verified live) |

### 5.4 Transporter emitter: `voidcraft:transporter_emitter`

| Aspect | Specification |
|---|---|
| Component | `voidcraft:transporter/emitter`; one grade |
| Role | Focuses the field over one pad. A pad whose emitter is the first block above its standing cells in the same column, no more than 6 cells above the
   pad, gets the emitter factor 1.0; without one 0.85; LIGHT cores require none, STANDARD and CAPITAL cores require one per pad they use (`EMITTER_DAMAGED` otherwise) |
| Model | Ceiling-hung: a top-mounted plate with a ring of eight focusing vanes around a dome lens; collision only the top 6 px of the cell, so it hangs in the topmost interior cell without stealing headroom |
| States | OFFLINE dark vanes; IDLE dim lens; CHARGING vanes glow and rotate (BER); OPERATING bright downward cone (beam is drawn by `TransportEffects`); DAMAGED one vane sparks |
| Power | Bound optic, like the pad |
| Placement | Facing DOWN required (refused otherwise); must be above a pad of the same installation to be counted |
| Tests | Pairing to the pad below, factor table, DOWN-only placement, headroom (a player under it on the Endeavour does not collide) |

### 5.5 Pattern buffer: `voidcraft:pattern_buffer` (+ `_capital`)

| Aspect | Specification |
|---|---|
| Component | `voidcraft:transporter/pattern_buffer`; STANDARD and CAPITAL |
| Role | (1) Required for *advanced* operations: multi-passenger groups (more than one passenger), ship-to-ship beyond 50% of the core's range, emergency recall, beacon and communicator transports, involuntary transport. (2) Adds a stability factor 1.05 to lock quality (capped at 1). (3) Hosts the installation's journal handoff (it is where the "pattern" of an operation is recorded): an installation without an intact buffer journals all the same, but cannot run advanced operations (`BUFFER_REQUIRED`). **It never stores a player entity, an inventory or any copy of player data**; the journal records ids and anchors only |
| Model | A vertical cylindrical tank in a cage frame: a translucent inner column with suspended light motes, coolant pipes top and bottom, an amber/green state bar |
| States | IDLE slow mote drift; OPERATING motes stream upward in sync with dematerialization; DAMAGED red flicker; OFFLINE dark tank |
| Power | Conduit-fed load: 30 W idle, 200 W while an operation is between ENERGIZING and COMPLETE (PROPOSED); unserved → advanced operations refused |
| Redundancy | Two buffers in one installation (Bastion) let advanced operations continue when one is destroyed |
| Tests | Advanced-operation gating, redundancy, no player data in any persisted record (a test scans the journal schema) |

### 5.6 Transporter Operations Console: `voidcraft:transporter_console`

| Aspect | Specification |
|---|---|
| Station | Role `voidcraft:transporter`; domains `TRANSPORTER` and `VIEWSCREEN` (like DEFENSE and AUTOMATION); `ControlSharing.EXCLUSIVE`; registered in `BridgeRegistrations` like `voidcraft:defense_console` |
| Role | The station a player (or the ship's computer seat, or Lumen through it) operates; its block entity also carries the **integrated projector** that draws the hologram above it when no projector table is bound |
| Model | A waist-high angled console in the bridge-kit language: a sloped glass control surface with three lit key banks, a circular projector aperture behind the surface (ring of emitters), side panels with vents; facing = the operator's side |
| States | OFFLINE: dark glass. IDLE: key banks dim, projector ring idle glow, hologram in sleep mode (slow own-ship rotation). SESSION: keys lit per the screen's state. FAULT: red edge light. DAMAGED: cracked glass decal, hologram flicker |
| Hologram volume | Integrated projector: up to 1.5 × 1.5 × 1.5 blocks above the aperture (PROPOSED) |
| Power | Unpowered like every bridge console (consoles are not loads in `StrakeHull.power()`); its hologram is lit only while its installation's core is served |
| Placement | Horizontal facing; must be within binding radius of a core to be an *operations* console; an unbound console still opens and says `CORE_OFFLINE` |
| Tests | Role/domain permissions, lease exclusivity, binding, hologram dark when core unserved |

### 5.7 Holographic projector table: `voidcraft:holo_projector` (+ `_capital`)

| Aspect | Specification |
|---|---|
| Component | `voidcraft:transporter/projector`; STANDARD (1×1 block, 3×3×2 hologram volume) and CAPITAL (1×1 block, 3×3×3 volume, finer LOD) |
| Role | Draws the bound console's hologram larger and higher in the room for every authorized observer; the console's own aperture then shows a small status ring only |
| Model | Round pedestal table: brushed steel rim, glass top with a lattice of emitter pixels, light ring under the rim, four focusing posts at the corners |
| Power | Conduit-fed load: 40 W STANDARD / 90 W CAPITAL while a session or idle display is active (PROPOSED); unserved → falls back to the console's integrated projector |
| Tests | Binding, fallback, volume per grade, observer authorization (section 6.7) |

### 5.8 Transport inhibitor: `voidcraft:transport_inhibitor` (+ `_light`, `_capital`)

| Aspect | Specification |
|---|---|
| Component | `voidcraft:transporter/inhibitor`; LIGHT, STANDARD, CAPITAL |
| Role | Protects a **compartment-scoped volume**: the compartment it stands in, plus every compartment within its reach (PROPOSED 0 / 1 / 2 adjacent compartments by grade, by topology adjacency). Inside it, arrivals and departures by any installation **not of this ship's side** are refused (`INHIBITED_DESTINATION`/`INHIBITED_SOURCE`). Own-ship transports through it are allowed unless the crew sets it to `LOCKDOWN` (refuses everyone) |
| Modes | `OFF`, `HOSTILE_ONLY` (default), `LOCKDOWN`; set from the Defense or Transporter console (`transporter.set_inhibitor`), or by Damage Control |
| Model | Wall-mounted box with a lit grille and three vertical field coils; while active, a faint hexagonal ripple decal on the room's walls (BER-drawn, only for players inside) |
| Power | Conduit-fed: 60 / 150 / 400 W active (PROPOSED). Unserved or INOPERATIVE → protection off, and the defending crew is alerted |
| Canonical geometry | Compartment ids (ADR-0033), never a sphere: the same `InhibitorField.covers(shipKey, compartmentId)` predicate is used by marker generation **and** by the P7 final check, so a marker can never be green inside a protected room |
| Tests | Coverage by topology, mode matrix, power loss, race at commit (inhibitor switched on between marker issue and commit → refused) |

### 5.9 Transport beacon: `voidcraft:transport_beacon` (block)

| Aspect | Specification |
|---|---|
| Component | `voidcraft:transporter/beacon` (on a ship) or a world beacon record (off-ship, D-21) |
| Role | A registered destination and extraction point. Placing it registers a `BeaconTarget` owned by the placer's side; it is offered to that side's consoles (and to anyone it is shared with) with a known safe slot (the cell above it) |
| Model | Knee-high tripod with a rotating antenna head and a status light |
| Power | Own cell: 4,000 W·t internal store recharged from conduit if fed; transmits for ~10 min unpowered (PROPOSED). Destroyed or depleted → `BEACON_OFFLINE` |
| Tests | Registration/unregistration, ownership, sharing, depletion, destruction |

### 5.10 Personal transport communicator: `voidcraft:transport_communicator` (item)

| Aspect | Specification |
|---|---|
| Role | Pairs with a home ship; lets the holder request recall to a free receiving pad (section 9) |
| Model and icon | A palm-sized flip-open device: brushed-metal grille, a jewel status light, a hinged lid; 3D held model authored like the phaser models; inventory icon generated from it |
| Data | Item component data: `communicatorId` (UUID), `pairedShip` (ShipKey), `pairingEpoch` (long), signed by the server (an HMAC with a server-held key, so a forged stack is rejected) |
| Power | Internal cell: 20 recall requests' worth, recharged at the ship's armory rack (`voidcraft:phaser_armory` precedent) or any powered transporter console |
| Crafting | Recipe in `data/voidcraft/recipes/transport_communicator.json` |
| Tests | Pairing, revocation, forged data, depleted cell, wrong side |

### 5.11 Personal scrambler: `voidcraft:personal_scrambler` (item, held in the off-hand, D-22)

| Aspect | Specification |
|---|---|
| Role | While active, any **pattern lock** on its holder by an installation of another side has its quality multiplied by 0.4 (PROPOSED) and cannot rise above `DEGRADED`; standard voluntary transports of the holder by their own side are unaffected |
| Activation | Toggle by use; draws its internal cell (10 minutes active, PROPOSED); audible faint crackle to nearby players |
| Counterplay | Scramblers are visible to a DEEP scan as an emission (they make the holder *easier to detect, harder to lock*) |
| Model | Belt-clip disc with a blue crystalline core |
| Tests | Lock-quality effect, own-side exemption, cell drain, detection side effect |

### 5.12 Brig receiver: `voidcraft:brig_receiver`

| Aspect | Specification |
|---|---|
| Component | `voidcraft:transporter/brig_receiver`; one grade |
| Role | The only valid destination of an involuntary transport aboard a ship (section 11.4). A cell-sized pad with a force-cage frame: the arriving player materializes inside a 1×1×2 cell whose walls are `voidcraft:brig_field` blocks owned by the receiver (the breach-field ownership pattern of ADR-0148) |
| Release | The field holds for the configured detention time (PROPOSED 60 s, D-13), drops when the receiver loses power or is destroyed, and can be released from the Transporter or Security console |
| Power | Conduit-fed: 50 W idle, 300 W while holding (PROPOSED) |
| Tests | Field ownership, release on power loss, detention timer, cannot be targeted for voluntary arrivals by another side |
| Model | A 1×1 floor pad with a raised hexagonal frame and four corner posts; between the posts, the `voidcraft:brig_field` cage: a 1×1×2 non-solid-looking but full-collision field block drawn as translucent amber hexagon panels with a slow shimmer (its own Blockbench model, emissive texture, no item form) |
| Placement and discovery | Any facing; must have two air cells above; discovered as `voidcraft:transporter/brig_receiver`; binds to the nearest core like a pad |

### 5.13 Attribute matrix (every component, every attribute the request lists)

`N/A` always gives its reason. "BER" = block-entity renderer; states are OFFLINE / IDLE / CHARGING / OPERATING /
DAMAGED unless stated.

| Component (phase) | ID and registration | Model, texture, icon (Blockbench) | States and animation | Sounds | Power | Heat | Integrity | Placement / facing | Discovery | Creative / crafting | Acceptance criterion |
|---|---|---|---|---|---|---|---|---|---|---|---|
| Core (T2) | 5.2 | 5.2; 32 px; item model from block | 5.2; BER coil and column | `core_hum`, `equipment_failure` | conduit, 5.2 | own stock, 13.2 | 13.3 | horizontal, front = lens | 5.2 | ship tab / creative-only (D-20) | Installation goes OFFLINE when it is unpowered or destroyed; draws exactly the stage demand |
| Pad (T2) | 5.3 | 5.3; full cube, emissive petals | 5.3 (+TARGETED, OBSTRUCTED); BER petal chase | N/A: beam cues play at the pad | bound optic | N/A: heat is the core's | 5.3 | none (symmetric) | 5.3 | ship tab / D-20 | Offered only when clear; a player never falls through it |
| Emitter (T2) | 5.4 | 5.4; ceiling-hung, 6 px collision | 5.4; BER vane rotation | N/A: beam cues | bound optic | N/A: the core's | 5.4 | DOWN only | 5.4 | ship tab / D-20 | Paired with the pad below within 6 cells; no head collision |
| Pattern buffer (T2) | 5.5 | 5.5 | 5.5; BER motes | `equipment_failure` | conduit, 5.5 | 10% of the core's heat per operation, own trip at 85% (PROPOSED) | 5.5 | horizontal | 5.5 | ship tab / D-20 | Advanced operations refused without it; holds no player data |
| Console (T2) | 5.6 | 5.6 | 5.6; BER key banks and aperture ring | `console_activate`, `target_select` | N/A: consoles are not loads | N/A: no load, no heat | 5.6 | horizontal, front = operator | station binding (ADR-0026) + installation binding | ship tab / D-20 | Exclusive lease; hologram dark when the core is unserved |
| Projector table (T2) | 5.7 | 5.7 | OFFLINE dark glass; IDLE emitter pixels shimmer, own ship turning; CHARGING/OPERATING the hologram's stage colours; DAMAGED flicker and dropouts; BER draws the hologram | `console_activate` when a session starts | conduit, 5.7 | N/A: 40–90 W display, below every heat model's threshold | DEGRADED: LOD floor 1; INOPERATIVE: falls back to the console | any horizontal facing; needs 3 air cells above | 5.7 | ship tab / D-20 | Draws the session hologram for entitled observers only |
| Inhibitor (T11) | 5.8 | 5.8; wall box with coils | OFFLINE; ACTIVE (`HOSTILE_ONLY`) blue coil glow; `LOCKDOWN` red coil glow; DAMAGED sparks; BER wall ripple | `inhibitor_blocked` | conduit, 5.8 | own stock: 1 unit per refusal, trip at 85% (PROPOSED) | DEGRADED: coverage reach −1; INOPERATIVE: off and alert | wall-mounted, front faces into the room | `voidcraft:transporter/inhibitor` | ship tab / D-20 | A covered compartment is never a GREEN marker for a hostile installation and is refused at P7 |
| Beacon (T9) | 5.9 | 5.9; tripod, rotating head | OFFLINE grey; TRANSMITTING head turns, green light; LOW CELL amber; DAMAGED red flicker | `console_activate`-like chirp on placement | own cell + optional conduit | N/A: milliwatt transmitter | 2 hits → INOPERATIVE (PROPOSED) | any, needs 2 air cells above | registry, 5.9 | utility tab; recipe (T9) | Offered to its affiliation only; `BEACON_OFFLINE` when depleted or destroyed |
| Communicator (T9) | 5.10 | 5.10; held 3D model, icon | Lid closed/open; light green (paired, in range), amber (out of range or blocked), red (unpaired), blinking (request in flight) | `emergency_recall`; a soft chirp on use | own cell | N/A | N/A: an item | held | registry, 9.1 | utility tab; recipe (T9) | Recall works within the rules; forged or revoked items refused |
| Scrambler (T11) | 5.11 | 5.11; belt disc, icon | Off; ON core glow; cell LOW | faint crackle while on | own cell | N/A | N/A: an item | off-hand | N/A: an item | utility tab; recipe (T11) | Holder's hostile lock capped below the threshold |
| Brig receiver (T12) | 5.12 | 5.12 above | OFFLINE; READY dim frame; HOLDING amber cage; DAMAGED flicker (field drops when INOPERATIVE) | `materialize` at arrival; a hum while holding | conduit, 5.12 | N/A: below heat thresholds | INOPERATIVE releases | 5.12 above | 5.12 above | ship tab / D-20 | Holds for the detention time, releases on power loss |
| `brig_field` (T12) | `voidcraft:brig_field`, owned by its receiver (ADR-0148 field-ownership pattern) | 5.12 above | shimmer only | N/A | N/A: the receiver's | N/A | unbreakable by players; removed by its owner only | placed only by the receiver | N/A: not a component | not in any tab | Never exists without its receiver |

---

## 6. The holographic transporter console (request Part 3)

### 6.1 One target state, two presentations

The console has one server-owned **session state** (selected contact, selected target, mode, deck, lock,
markers) and two presentations of it, drawn from the **same client-side hologram cache**:

1. **The in-world projection** (`TransporterProjectionRenderer`, a `BlockEntityRenderer` for the console and the
   projector table). It floats above the console or table in the ship's own transform, depth-tested against the
   world, visible to every nearby *authorized observer* (section 6.7). It is never replaced by a flat GUI.
2. **The focused view** (`TransporterConsoleScreen`). The operator who opens the console gets a screen that keeps
   the world visible behind it and draws the **same** model larger, with precise mouse control, a target list,
   the solution panel and the energize controls (HoloChrome style). Escape returns to gameplay at once. While the
   operator manipulates the focused view, the in-world projection mirrors the same camera (yaw, pitch, zoom, deck)
   with damping, so bystanders see what the operator is doing.

### 6.2 The three rendering modes

| Mode | What it shows | Geometry source | Shading |
|---|---|---|---|
| **PHYSICAL** (default) | The selected ship as she looks: hull plating, glass, lit windows, nacelles, bussard collectors, impulse engines, consoles visible through windows when glass is disclosed, panel detail | Own/allied ship: client blocks (block identity per cell). Hostile/unknown contact: the server's appearance shell at its disclosed resolution (section 6.6) | Real block textures from the block atlas, Lambert + soft key/fill light, per-block emissive from the block's light emission and emissive textures, glass drawn translucent in a second pass, then a light holographic finish: fresnel rim (≤ 25% intensity), a slow scanline band, 3% blue tint (PROPOSED); the finish never hides the materials |
| **TECHNICAL** | Cyan schematic: feature-edge wireframe, translucent faces, the six real shield regions (`ShieldFieldGeometry` box/bubble, each face coloured by its known state), damage markers, weapon and system markers (own ship exact; contact only as disclosed by `WEAPON_MOUNT_CELLS`, `SUBSYSTEM_CELLS`), sensor readings (range, bearing, closing rate, scan age), transporter targeting markers, the shield-path line from source to destination with the crossed region highlighted, an animated scanning sweep, scale bar and orientation axes | Existing `HullVoxels`/`HullMesher` family mesh (reused as-is) for own/allied ships; the appearance shell's occupancy for contacts | Existing `hologram_hull`/`hologram_edge`/`hologram_overlay` shaders and their vanilla fallback |
| **CUTAWAY** | A horizontal slice at the selected deck: floors, walls, rooms and corridors cut open, known compartments tinted and labelled, transporter pads and valid landing markers (green/amber/red/grey), life-sign markers where legitimately known | Own/allied: client blocks + server compartment catalog (rooms, labels, deck index). Contact: **only** server-issued disclosed compartments and markers; anything else reads `UNKNOWN INTERIOR` | Physical or Technical shading (operator's choice) above the cut plane hidden; a 0.1-block cut face glow |

### 6.3 Reuse of the existing GPU pipeline, and what is new

Reused unchanged: `HullScan` (bounded render-thread reads with per-section diffs), the region/version/staleness
scheme of `HologramModel`, worker meshing from frozen stores, bounded uploads, feature edges, `HullDecks` deck
detection, `HoloCamera` projection arithmetic for picking, the vanilla position-colour fallback path of
`SeatShipHologram`.

Extended:

- **`ShipHologram` keeps one ship** ("One ship is kept at a time"). The transporter needs several:
  `TransporterHologramCache` keeps up to **N = 4 ship models** (own ship, selected target, up to two recent
  contacts) in an LRU with a GPU-memory cap (PROPOSED 96 MiB total for transporter meshes) and releases on
  disconnect, level change or session close. The MSD's single kept ship is untouched.
- **A second voxel store for Physical mode.** `HullVoxels` stores a `SchematicPalette.Family` code per cell, which
  is exactly the "flat per-family colour" the request rejects. `AppearanceVoxels` stores, per cell, an index into a
  per-ship palette of **block appearance keys** (`BlockState` id for own/allied ships; a disclosed material id for
  contacts). Same 16³ section packing and canonical encoding as `HullVoxels` (1/2/4/8/16 bits per cell by palette
  size), same freeze-then-share ownership.

### 6.4 Physical mode rendering technique (the hard part)

**Primary technique — textured greedy meshing with sprite-bounded UV wrap (requires experiment X-01):**

1. **Classify each palette entry once** (on the render thread, from the client's `BlockRenderDispatcher`): *full
   opaque cube* (most plating), *full translucent cube* (glass, viewports), *emissive cube* (light strips,
   shroomlight collectors: light emission > 0 or an emissive texture), *model block* (consoles, slopes, canopy
   glass, engines: anything whose baked model is not a unit cube).
2. **Cubes** are greedy-meshed per (face direction, appearance key): a 40-block run of identical plate becomes one
   quad, exactly as the family mesher does now, but keyed by appearance instead of family. Each vertex carries the
   quad's local UV in *block units* plus the face sprite's atlas bounds. The new core shader
   `transporter_hologram_physical.vsh/.fsh` computes `uv = spriteMin + fract(localUV) * spriteSize`, so a merged
   quad tiles the block's real texture once per block without leaving its sprite. This needs a custom
   `VertexFormat` with two extra attributes (sprite min, sprite size); X-01 proves it under vanilla and Sodium and
   measures the fallback under Iris.
3. **Model blocks** are drawn from their baked quads (the real model geometry, consoles included), transformed
   into the cell, up to a per-ship cap (PROPOSED 20,000 model quads); beyond the cap, LOD substitutes the block's
   bounding box with its dominant face sprite.
4. **Lighting:** Lambert from a fixed key light 40° above the ship's bow-port quarter plus a cool fill from below,
   ambient 0.35; ambient occlusion baked per vertex from the 3×3 neighbourhood (the vanilla AO rule) at LOD 0.
5. **Emissive pass:** emissive cells are drawn unlit at full brightness and additively bloomed by a cheap
   two-tap glow in the focused view only (never in the world pass, to stay compatible).
6. **Glass:** a second translucent pass after opaque, sorted by region centre; through it, interior faces are
   visible **only** when the geometry source includes the interior (own/allied ship).
7. **Holographic finish:** fresnel rim, scanline band moving up the hull every 4 s, a 1-pixel projection-noise
   dither at the silhouette edge, and a soft volumetric cone from the projector aperture (world pass only).
8. **LOD:** LOD 0 one block per cell; LOD 1 two blocks per cell (dominant appearance of the 2³ cell, system
   blocks win as in `HullMesher`); LOD 2 four blocks per cell. The in-world projection picks LOD by the
   projection's on-screen size (a 1.5-block-wide miniature of the Bastion at 6 m does not need LOD 0); the focused
   view uses LOD 0 when the ship fits the primitive budget, else LOD 1.

**Alternative technique B (experiment X-02, not the default):** redraw the ship's already-compiled chunk sections
with a miniature model-view matrix. It would give perfect fidelity for free, but it depends on vanilla's and
Sodium's section storage (two code paths), cannot be disclosure-filtered (it draws whatever the client has,
interior included) and Iris's shader pipeline owns those passes. It is rejected for contacts outright and
considered for own ships only if X-01 fails.

**Recognizability acceptance (not just "a shader works").** Section 6.11 lists the captures; the Endeavour must
show, identifiable without labels by a reviewer who has not seen the capture script: the saucer and its windowed
rim, the bridge dome, the engineering hull, both nacelles with red bussard collectors and blue grilles, the
impulse engines on the saucer's trailing edge, the dorsal spine with the point-defense mount, and the nose with
its arrays.

### 6.5 Technical and Cutaway rendering details

- **Shield regions:** the six regions are drawn on the field box mapped to the bubble the same way the shield
  renderer does, each face shaded by its known state: own ship exact (charge %, enabled, collapsed, window open);
  contact by `SHIELD_PRESENCE`/`SHIELD_STRENGTH_BAND`/`SHIELD_REGION_CHARGE` as disclosed (grey "unknown" when not).
- **Shield-path line:** from the source pad through the source ship's exit face to the destination slot through
  the destination's entry face, with each crossed region pulsing red (blocks) or green (open), computed by the
  server (section 12) and sent as a verdict; the client never computes it from its own shield data.
- **Cutaway slicing:** the cut plane snaps to `HullDecks.floors()` (grid y from the scanned extent's lowest
  layer, converted to ship-local y by adding the extent's minimum y; own/allied) or to server-provided deck heights
  (contact). Faces above the plane are discarded in the fragment shader by a ship-local Y clip uniform, so the
  mesh is not rebuilt per deck. Rooms come from the server's compartment catalog (`TransportSiteCatalog`, section
  7.3) with labels such as "MIDSHIPS", "MAIN HALL", "D4 TRANSPORTER ROOM"; on the Bastion the deck labels are
  D1–D6 as in her generator.
- **Animated scanning:** a sweep plane moves along the ship's long axis at 0.5 Hz while a scan or lock is in
  progress, and freezes when the lock is stable.

### 6.6 Geometry for other ships: the appearance shell (ADR-T3, decisions D-03/D-04)

A client must never draw what its player is not entitled to know, even though Minecraft may have sent it the
chunks. So the geometry source is chosen by **disclosure tier**:

| Relationship to the target | Source | Detail | Interior |
|---|---|---|---|
| Own ship (player aboard, or the console's own ship) | Client blocks | LOD 0 | Full |
| Allied (`TransportAffiliation`, section 2.4; D-05) | Client blocks if loaded, else appearance shell at DEEP | LOD 0 | Full, from client blocks; compartment catalog from the server |
| Contact at BASIC | Class glyph only (existing) | — | None |
| Contact at BETTER | Appearance shell, ≤ 64 cells on the longest side, materials as 8 coarse classes (PROPOSED) | coarse | None |
| Contact at DEEP | Appearance shell, ≤ 256 cells on the longest side (one block per cell for every ship up to 256 long; Bastion is 190), materials as appearance ids from an allow-list of hull/glass/light/engine blocks (PROPOSED) | high | Only disclosed compartments and markers (section 10) |

The appearance shell is ADR-0134's flood-filled exterior shell, extended with (a) a higher resolution at DEEP,
(b) one material id per exposed face cell, and (c) the contact's **orientation**, disclosed at DEEP while a
transporter or fire-control lock is held (ADR-0134 D6 explicitly does not disclose orientation today: amending
that is D-04). It is built by the existing `HullSilhouetteService` pattern (budgeted section reads, on demand,
cached per ship revision) and sent once per (ship, revision, tier) on `voidcraft:hull_appearance` as run-length
chunks under ADR-0003's per-player uplink budget. X-04 measures a DEEP shell of the Bastion on the wire.

### 6.7 Who sees the in-world projection

- **Operator:** everything their session is entitled to.
- **Bystanders of the same ship's crew** (aboard per `ShipOccupancy`, or same match side): the same hologram
  minus private solution text (the panel stays on the operator's screen).
- **Anyone else** (an enemy boarder standing in the room): the projector shows only the console's *own ship* in
  Technical mode with no markers and no contact (D-06). The server enforces it by replicating the session view
  only to entitled observers; the projection renderer draws from what it was sent.

### 6.8 Controls (focused view)

| Input | Action |
|---|---|
| Left drag | Orbit (yaw and pitch about the model's centre; pitch clamped to ±85°) |
| Right drag or middle drag | Pan (in the view plane, clamped to 1.5 × the ship's radius) |
| Mouse wheel | Smooth zoom (exponential, 0.15 s ease; 0.4× to 12×) |
| Double click on the hull | Focus: centre and zoom on the clicked point (ray against the mesh's region bounding boxes, then quads) |
| Double click on empty space | Return to whole-ship framing |
| Click a marker / pad | Select it (ray against server marker hit volumes only) |
| `[` / `]`, or Page Up / Page Down | Previous / next deck (Cutaway) |
| Click a room | Highlight it and list its markers |
| `1` `2` `3` | Physical / Technical / Cutaway |
| `R` | Reset orientation |
| `Tab` / `Shift+Tab` | Keyboard focus through targets, decks, rooms and markers in reading order |
| Arrow keys / `+` `-` | Orbit / zoom from the keyboard |
| `Enter` | Activate the focused control |
| `L` / `E` / `X` | Lock / Energize / Abort (also as large buttons) |
| `Esc` | Close without changing the target |

Every binding is a `KeyMapping` in a "Voidcraft Transporter" category (rebindable). Accessibility: a
**no-hologram list view** (all targets, decks, rooms and markers as text rows), marker states conveyed by colour
**and** shape (green ●, amber ▲, red ✖, grey ○) and text, reduced-motion option (no auto-rotation, no scanline),
high-contrast option, text scale follows the GUI scale. Bindings never steal gameplay input unless the focused
view is open.

### 6.9 Mesh caching, updates, LOD and budgets (all PROPOSED until X-03 measures them)

| Budget | Value |
|---|---|
| Ships kept | 4 (LRU) |
| GPU memory for transporter meshes | ≤ 96 MiB |
| Render-thread scan | the values of `ShipHologram.SCAN_CELLS`/`SCAN_NANOS` per frame, shared with the MSD (package-private in `adapter.fabric.client.bridge` today; T6 moves them into a shared budget class) |
| Upload per frame | the value of `UPLOAD_BYTES` (same note) |
| Focused-view frame-time increment | p95 ≤ 2.0 ms on the owner's GPU for the Bastion at LOD 0 |
| Capital allied targets (Tempest, 243,709 blocks; Cosco, about 1.18 million) | LOD 1 floor in the world projection; LOD 0 in the focused view only within `HologramModel`'s primitive budget, otherwise coarsened as the MSD does; focused p95 ≤ 4.0 ms (PROPOSED) |
| World projection frame-time increment | p95 ≤ 1.0 ms per visible projection; at most 2 projections drawn per frame (nearest first) |
| Remesh on block change | only the affected regions (existing `HologramModel` behaviour) |
| Appearance-shell rebuild (server) | ≤ 2 ms per tick of section reads, shared with silhouettes |

### 6.10 Depth, render passes and compatibility

- **World projection:** drawn in `WorldRenderEvents.AFTER_TRANSLUCENT` (the precedent: `SeatHoloRenderer` registers there and calls `SeatShipHologram.draw`), depth-tested
  against the world and not writing depth, so a bulkhead between the eye and the table hides it; opaque Physical
  surfaces write depth into a small offscreen target only when the shader path is available.
- **Vanilla and Sodium:** the custom core shader path (X-01).
- **Iris with a shader pack:** core shaders are bypassed by Iris, so Physical mode falls back to vanilla
  position-colour-texture with the block atlas bound and per-vertex Lambert (no sprite wrap: greedy merging is
  disabled in this path and the cache keeps per-cell quads at LOD 1). The world projection then uses the additive
  `SeatShipHologram` path. The fallback is chosen at runtime (reusing the reflective Iris check in
  `adapter/fabric/client/space/SpaceVisualSettings.java`, the ADR-0126 rule "under an active shader pack the cube bodies and sunlight fall back by themselves").
- **Render failure recovery:** a shader that fails to load, or any GL error, permanently switches that session to
  the fallback and logs once on `voidcraft/transporter`; a resource reload drops all meshes and rebuilds lazily.
- **Graphics settings:** Fast graphics → LOD floor 1, no glass pass, no bloom; Fancy → as specified.

### 6.11 Real-client visual verification (acceptance, not optional)

A new harness `verification/transporter-hologram/capture.sh` (a `.java.txt` client harness copied in and removed,
like `verification/command-cockpit/`) spawns the Endeavour, Strake and Bastion in `voidcraft:space` and captures, at
1920×1080 and GUI scale 3:

1. The Endeavour in Physical mode from four angles (bow-port, stern-starboard, top, below) in the focused view.
2. The same four from the in-world projection, from a bystander's eye 2 m away.
3. Technical mode with all six shield regions, one collapsed, and a shield-path line.
4. Cutaway at each deck of the Bastion, D6 to D1, with markers.
5. The Strake and the Bastion in Physical mode as contacts at BETTER and at DEEP.
6. The same frames under Sodium, and under Iris with shaders on (fallback) and off.

Acceptance: the recognizability list in 6.4 is ticked by an independent reviewer from the frames alone; frame-time
percentiles per view are logged; no frame shows an interior of a contact beyond its disclosed compartments (an
automated check counts interior-face pixels against a mask rendered with interior disabled).

---

## 7. Selecting ships and destinations (request Part 4)

### 7.1 The operator's journey

1. The idle projection shows the console's own ship (Technical mode from T5, Physical from T7), slowly turning, with a sparse ring of
   disclosed sensor contacts around it (the existing per-observer contact report, drawn as small glyphs at their
   bearing and banded range).
2. The operator opens the console (station session, lease). Tabs: **SHIPS**, **PADS**, **CREW SIGNALS**,
   **BEACONS**, **STATIONS**, **PLANETS** (greyed "SURFACE UNAVAILABLE" until T17), **MAINTENANCE**.
3. In SHIPS they pick a contact by its `ContactToken`. Its name shows only if IFF and sensors disclose it
   (otherwise "CONTACT 3 — CRUISER-CLASS"). A contact disclosed only at BASIC is listed but not selectable for a
   transport.
4. (From T6) the hologram eases (0.6 s) from own ship to the selected ship: Physical mode at the disclosed fidelity, oriented
   as disclosed (own/allied: live orientation; contact: orientation only at DEEP with a lock, otherwise drawn
   level with a "BEARING UNKNOWN" tag).
5. They rotate and zoom. Known transporter pads appear as pad markers (own/allied ships; a contact's pads only
   when `SUBSYSTEM_CELLS` discloses them). They may pick a pad or switch to Cutaway.
6. In Cutaway they step decks and click a room; its markers appear with their colours (7.2). They click a marker.
7. The solution panel shows: target, deck/room label, slot count, range now and at the projected commit, lock
   quality band and its weakest factor, the shield path (each crossed region: source exit, destination entry),
   inhibitor status if known, atmosphere at the slot, power reserve, heat, passenger selection.
8. LOCK. The reticle tracks the target's frame; DEGRADED shows amber with the named reason ("ROTATION",
   "JAMMING", "RANGE", "SENSOR CONFIDENCE").
9. ENERGIZE when the lock is stable and every pre-check is green. The hologram shows the operation's stage; on
   completion it returns to the last target and never energizes again without a new press.

### 7.2 Landing markers (server-issued)

A marker is `LandingMarker(markerId, ship, compartmentId, label, slots: List<ModelPoint>, colour, reasons,
catalogRevision, expiresTick)`. The client receives the id, a ship-local position (only where it is entitled to
it, see section 10), the colour and the reason texts. It sends back only `markerId`.

| Colour | Meaning | Examples |
|---|---|---|
| **GREEN** | Every check passed at the last evaluation and the operation could commit now | Free pad; clear corridor with breathable air |
| **AMBER** | Passes, but conditionally or unstably | Lock DEGRADED; destination ship rotating faster than the stability threshold; vacuum slot that needs a suit (offered only with the operator's explicit hazard acknowledgement); compartment pressure falling; slot at the edge of range |
| **RED** | Known to be blocked | Inhibited; occupied; obstructed; the crossed shield region is up; no floor; destination hazard that is never allowed (solid, lava, fire) |
| **GREY** | Unknown or unavailable | Not yet scanned; out of range; no lock; not disclosed |

### 7.3 How markers are generated (bounded)

`TransportSiteCatalog` per ship, rebuilt **only** when that ship's compartment topology publishes a new version or a
block change dirties a compartment:

1. For each compartment (ADR-0033 topology) in the dirty set, walk its interior cells in a fixed order up to a
   per-tick probe budget (PROPOSED 4,096 cell probes per tick for all ships together, time-sliced).
2. A cell is a **candidate slot** when: the cell below is a full solid top (support); the cell and the one above
   are passable for a 0.6 × 1.8 player box (clearance); it is not a door aperture, ladder, seat, console front cell,
   turbolift pad, airlock lock air, hangar bay or breach cell; and it is at least 1 cell from any wall (preferred)
   or adjacent to a wall (accepted).
3. Keep at most **8 candidates per compartment**, spaced ≥ 2 cells apart, chosen nearest the compartment's
   floor centroid (deterministic order), plus every pad slot of every installation (always a candidate).
4. Each candidate gets a room label: the compartment's registered name when the generator named it (fit-out
   rooms get names), otherwise "DECK n — COMPARTMENT k".
5. Per session, at ≤ 4 Hz, markers on screen (cap 64) are **evaluated** against the session's source installation:
   range, lock, shield path, inhibitor, occupancy, pressure and oxygen, ship angular velocity; the result is the
   colour and the reasons. Evaluation reads only published views and cached samples; it never scans a hull.

For a **contact**, the catalog is only built from compartments that ADR-T4's `INTERNAL_LAYOUT` contributor has
disclosed to the observer's side, and markers from those compartments are the only non-GREY markers the console
can show (section 10.4). A beacon or communicator is a marker of its own (its slot is the cell it reports).

### 7.4 What is checked, and where

| Check (request list) | At marker evaluation | At P7 commit |
|---|---|---|
| Player collision and clearance | Cached sample | Fresh `ShipBlockPort.sample` of the 2-cell box + entity overlap from server positions |
| Floor support | Cached | Fresh |
| Shield crossing | Published shield states + `ShieldBoundary` | Same, with this tick's frames |
| Transporter inhibitors | `InhibitorField.covers` | Same predicate |
| Atmospheric conditions | Compartment pressure and O₂ band | Same; a slot that turned to vacuum since energize aborts unless the operator acknowledged vacuum and every passenger wears a sealed suit |
| Compartment topology | Topology version | Topology version unchanged, or the slot re-validated |
| Equipment capability | Core grade, pads free, buffer for advanced ops, emitters | Same, components still OPERATIONAL/DEGRADED |
| Range | Distance at evaluation and projected at commit | Distance at this tick |
| Sensor information | Disclosure tier and lock | Lock still ≥ the commit threshold |
| Target movement | Angular velocity band | Frame at this tick |
| Permissions and server config | Session role, match rules, server rules | Same, re-read |

### 7.5 Moving and rotating ships

- **Storage:** every hull destination is a `ShipAnchor(ship, feet: ModelPoint)` (ship-local). Nothing stores a
  world position for a hull destination.
- **Resolution at commit:** `feet_world = frame_dst.toWorld(feet)` with `frame_dst` = the frame P1 fixed for this
  tick (the same source the turbolift uses through `ShipStatePort.frameOf`). The shield path and range use the
  same frames.
- **Arrival velocity:** `v_point = v_linear + ω × (feet_world − centre_of_mass)` from `ShipKinematics`. The
  passenger is then reported through the `TransportArrivals` callback, which `VoidcraftBootstrap` routes to
  `CrewGravityHook.placed(player, ship, feet)` exactly as it routes a turbolift arrival, so
  artificial gravity holds them in the destination frame; X-06 measures whether setting the player's delta
  movement to `v_point` first is needed or harmful.
- **Client lag:** a client draws a ship slightly behind the server (ADR-0075 measured 3.6 m at 28 m/s). The
  arrival is placed at the *server* position; X-05 verifies that the client never sees the passenger outside the
  hull, and if it does, the materialize effect hides the first 8 ticks while the client converges (the passenger
  is invisible and immobile in that window by the STANDARD profile's control lock anyway).
- **Keeping a distant destination loaded:** from `LOCKED` until `COMPLETE` or cancel, the operation holds the
  destination loaded through a new `TransportWorldPort.holdLoaded(anchor, untilTick)` (the adapter places a
  bounded chunk ticket over the destination ship's or site's chunks, the ADR-0097/ADR-0109 ticket precedent; ships
  stay behind the Ship API): at most 9 chunks per operation and 64 per server (PROPOSED). Without it, a ship beyond
  view distance would unload and every long-range transport would end `TARGET_NOT_READY`.
  Test: `TransportWorldHoldTest` (bounds, release on cancel and completion, no leak after a crash).
- **Lock motion factor:** `motionStability = clamp(1 − |ω| / ω_max − |a| / a_max, 0.5, 1)` (PROPOSED ω_max =
  2 rad/s, a_max = 40 m/s²).
- **Tests at realistic and extreme speeds:** stationary; 31 m/s (the turbolift's measured case); 100 m/s;
  250 m/s; both ships closing at 500 m/s; yaw 0.5 and 2 rad/s; a roll during the charge; a ship crossing the
  range limit during DEMATERIALIZING (must abort); in-process (`TransporterMovingShipTest` with the fake adapter)
  and live (`scripts/transporter-moving-ship-smoke.sh`).

---

## 8. Transport modes (request Part 5)

| # | Mode | Operation kind / target | Delivered in | Depends on | In M1 (end of T5)? |
|---|---|---|---|---|---|
| 1 | Pad-to-pad, same ship | VOLUNTARY / `PadTarget` | T3 | T1, T2 | Yes |
| 2 | Pad-to-pad between friendly ships | VOLUNTARY / `PadTarget` | T4 | T3, shield path | Yes |
| 3 | Pad to a valid free location | VOLUNTARY / `LandingMarkerTarget` | T8 | Site catalog, Cutaway | No (M2) |
| 4 | Ship-to-ship boarding | VOLUNTARY / `LandingMarkerTarget` on a hostile ship | T11 | T8, T10, inhibitors (same phase), match policy | No |
| 5 | Ship-to-station | VOLUNTARY / `WorldSiteTarget` or `LandingMarkerTarget` (a station built as blocks in `voidcraft:space`, ADR-0109) | T15 | T8 marker generator for world structures | No |
| 6 | Ship-to-space deployment for suited players | VOLUNTARY / `SpaceDeploymentTarget` | T15 | Suit check (`SpaceSuitItem`), T8 | No |
| 7 | Emergency recall | EMERGENCY_RECALL / `CommunicatorTarget` | T9 | Communicator, buffer | No |
| 8 | Communicator-based beam-back | VOLUNTARY / `CommunicatorTarget` (holder-initiated) | T9 | Pairing | No |
| 9 | Operator-initiated remote beam-up | VOLUNTARY (consented) / `CommunicatorTarget` or `BeaconTarget` | T9 | Consent | No |
| 10 | Lumen-assisted transport | Any of the above through Lumen tools | T13 | The mode used | No |
| 11 | Multi-passenger synchronized | Any kind, `passengers > 1` | T4 (pads), T8 (markers) | Buffer, per-actor journal | Yes (pads) |
| 12 | Ship-to-planet and planet-to-ship | VOLUNTARY / `SurfaceTarget` | T17 | **#39, #40, #41** | No (blocked) |
| 13 | Cargo transport and transporter relays | (future) | T18 | Cargo system (none exists), relays design | No (future) |

A mode that is not delivered is refused with a named fault and greyed in the UI; no mode is faked. "Version one" in
this plan means everything through M2 (T0–T8, section 28.3); M1 is the first playable point inside it.

---

## 9. Getting back to your ship (request Part 6)

### 9.1 Pairing

- **Where:** at any transporter console of the home ship (MAINTENANCE tab → "Pair communicator", the holder must
  hold the communicator and be crew of that ship) or by right-clicking the core with it.
- **What is stored:** the server's `CommunicatorRegistry` (persisted per world under
  `<world>/voidcraft/transporter/communicators.dat`) holds `communicatorId → (player UUID, home ShipKey,
  pairingEpoch, consentPolicy)`. The item carries a copy plus an HMAC; **the registry is authoritative**, the item
  copy is only a hint for the client display.
- **Revocation:** the Captain or a Transporter-role crew member can revoke from the console (epoch++), the holder
  can unpair, and a player leaving a match side or being removed from the crew revokes automatically. A revoked or
  forged communicator answers `COMMUNICATOR_UNPAIRED`.
- **One home ship per communicator;** a player may carry several communicators (one per ship).

### 9.2 Consent

| Request | Who starts it | Consent |
|---|---|---|
| Recall ("beam me back") | The holder | The request is the consent |
| Remote beam-up | An operator or Lumen at the home ship | The holder gets a prompt (accept / deny, 10 s); auto-accept only if the holder enabled *standing consent* on the communicator |
| Emergency extraction | Operator or Lumen | Allowed without a prompt when the holder enabled *emergency consent* (default ON for own crew, D-09) **and** an emergency condition holds: in vacuum and suit O₂ below 25%; health below 30%; in a compartment flagged breached or on fire; or the holder pressed the communicator's distress button |
| Any request by another side | — | Never possible: pairing is per side |

### 9.3 The recall operation

1. The holder uses the communicator (or presses its key binding); the client sends `RECALL(slot, nonce)`.
2. P3: the server checks the registry, the holder's identity, the home ship's existence and installation status.
3. A free, OPERATIONAL pad of an installation on the home ship is reserved (the nearest-free choice is
   deterministic); no pad free → `NO_PAD_FREE` (the holder is told; an operator sees the request queued).
4. Lock on the **authenticated communicator signal**: sensor confidence is 1.0 while the holder is within the
   core's range, so no hostile-interior scan is needed; range, shields and jamming still apply (inhibitor and
   scrambler checks join when T11 delivers them). A holder aboard a hostile ship whose crossed region is up gets `SHIELD_BLOCKED_SOURCE`; a holder in an
   inhibited room gets `INHIBITED_SOURCE`. They must move or wait for an opening.
5. EMERGENCY_RECALL uses the `EMERGENCY` profile (premium power ×1.5, PROPOSED), a buffer is required.
6. Commit and arrival as any transport.

### 9.4 Interface

- **Communicator overlay** (on use): paired ship, status line ("IN RANGE · PAD 2 FREE · PATH CLEAR" or the named
  fault), RECALL, DISTRESS, CANCEL, consent toggles. Text + icon + colour.
- **Console CREW SIGNALS tab:** paired crew with signal state, emergency flags, range, path verdict; buttons
  BEAM UP / EMERGENCY EXTRACT.
- **Lumen:** `transporter_recall_crew` (section 17).

### 9.5 Recovery behaviour

The same journal and recovery as every operation (section 19). A holder who disconnects before commit is not
moved; after commit they reconnect wherever their saved data says. A request whose home ship is destroyed answers
`TARGET_DESTROYED` and the registry entry is marked orphaned (not deleted, for the audit trail).

---

## 10. Sensor and life-sign scanning (request Part 7)

### 10.1 Truth sources (what exists, what is missing)

| Truth | Exists? | Source |
|---|---|---|
| Who is aboard which ship, and in which compartment | **Yes** | `ShipOccupancy.answer(UUID)` (ADR-0148 D9). Its purpose is scoped to stealth visibility; ADR-T4 widens it |
| Player positions | Yes | Server entity positions (adapter) |
| Crew count field | Field exists, **no contributor** | `KnowledgeField.CREW_COUNT` (DEEP, SENSORS role) |
| Interior layout field | Field exists, **no contributor** | `KnowledgeField.INTERNAL_LAYOUT` (DEEP, SENSORS role); layout guarded by `PermissionedCompartmentInspector` |
| NPC crew | Not yet (issue #336 referenced by `MatchRuntime.crewTag()`) | Counted when it exists through the same contributor |
| A per-player "pattern" identity | No | New: identity is disclosed only by the rules in 10.6 |

### 10.2 Four levels of personnel sensing

| Level | Knowledge | Requirement (PROPOSED, D-08) | Field |
|---|---|---|---|
| L1 Presence | "Life signs present / none" | BETTER scan, SENSORS role | New `LIFE_SIGNS_PRESENT` (existence), appended to `KnowledgeField` |
| L2 Count and regions | Count (exact) and per-section coarse counts ("forward: 2–3, aft: 1") | DEEP scan; region granularity = the ship split into thirds along her length × upper/lower half | `CREW_COUNT` (exact, existing row) + new `LIFE_SIGN_REGIONS` (banded) |
| L3 Tracks | Per-person track: position quantized to the compartment and a 2-block grid, updated ≤ 2 Hz, with measurement age | DEEP scan + a **transporter scan lock** on the ship held ≥ 3 s + within the core's range, and the person's compartment disclosed (10.4) | New `PERSONNEL_TRACKS` (per-observer, rate-limited) |
| L4 Pattern lock | A transporter lock on one person, usable for involuntary transport or a rescue | L3 track held ≥ 2 s and (from T11) no scrambler at full effect and no inhibitor over the compartment | `TransportLock` (not a knowledge field) |

### 10.3 What breaks tracking

- **Shielded compartment:** a person inside a compartment whose hull boundary faces only regions that are up
  *and* the scan's path crosses a raised region: track drops to L2 (region only). Ships' shields block deep
  personnel scans through a raised region (the same path rule as the beam).
- **Jammed:** `InterferenceBand` ≥ MODERATE on the observer's sensors → L3 and L4 unavailable; LIGHT halves the
  update rate.
- **Protected:** (from T11) an inhibitor in `HOSTILE_ONLY` or `LOCKDOWN` covering the compartment, or (from T10) a
  polarized hull section (ADR-0148) over it → L3 lost for that compartment; L2 count still includes them.
- **Cloaked ship:** no contact, so nothing.
- When a track is lost, its marker freezes at the last measured cell, greys out and shows its age; it never moves
  on with the person's true position.

### 10.4 Interior disclosure (`INTERNAL_LAYOUT` contributor)

A compartment of a contact is disclosed to an observer's side when **any** of:

1. The observer's side has a **recon beacon** placed inside it, or a crew member of that side stood in it during
   this ship incarnation (`ShipOccupancy` history, kept per side, capped);
2. It is **exposed**: open to space through a breach or an open door the observer has line of sight to;
3. A DEEP scan with a transporter scan lock held for `t_layout` (PROPOSED 10 s) discloses compartments whose
   nearest wall is within `d_scan` blocks of the hull surface facing the observer (PROPOSED 6 / 10 / 16 by core
   grade), minus polarized sections.

Disclosure delivers the compartment's id, label class, floor cells (coarse, 2-block grid), and the server-chosen
candidate slots; never the blocks inside it. It persists for the ship incarnation, per side, and is cleared on
match reset.

### 10.5 Lock quality

`lockQuality = clamp(sensorConfidence × rangeFactor × motionStability × hardwareIntegrity × interferenceFactor ×
emitterFactor × bufferFactor, 0, 1)` (PROPOSED; the report's formula with the two equipment factors added).

- `sensorConfidence`: pad/beacon/communicator target 1.0; marker 0.95 (own/allied), the disclosure confidence of
  the compartment for a contact (`Confidence` from the sensor model, not re-penalized for range, which
  `rangeFactor` already counts: the double-counting caveat the report raises is resolved by taking the sensor
  model's confidence *without* its range term).
- `rangeFactor = 1 − 0.5 × (d / range)²`; `motionStability` as 7.5; `hardwareIntegrity` = core health fraction;
  `interferenceFactor` = 1.0 / 0.85 / 0.6 / 0 for NONE / LIGHT / MODERATE / SEVERE (scrambler × 0.4 for that person).
- Thresholds (PROPOSED, D-14): ≥ 0.75 **stable** (energize allowed), 0.60–0.75 **unstable** (energize allowed only
  for EMERGENCY_RECALL, amber), < 0.60 refuse. Quality is a gate, never a dice roll: no random failure, no random
  death.
- **Effective range.** With every other factor at 1, a stable lock needs `d ≤ 0.71 × range` (`0.76 ×` with a
  pattern buffer), so the usable ranges are about **180 / 725 / 2,900 m** for LIGHT / STANDARD / CAPITAL; between
  that and the nominal range ENERGIZE is withdrawn (unstable lock), and beyond the nominal range P7 refuses
  (`OUT_OF_RANGE`).

### 10.6 Identity

A tracked person's name is shown only when: they are on the observer's side or an allied side; or they carry a
paired communicator of the observer's side; or (D-10) a DEEP scan with a held L4 lock lasting 5 s has resolved them
and the server rule allows identification. Otherwise tracks are "LIFE SIGN 1, 2, …", stable per session.

### 10.7 Anti-wallhack guarantees (tested)

- The server sends a track only for compartments disclosed to that observer; positions are quantized; update rate
  is capped; the client cannot ask for a position, only for a scan.
- `PersonnelSensingDisclosureTest`: for a scripted ship with hidden players, every packet a hostile observer
  receives is checked to contain no position of a player whose compartment is not disclosed, and no name unless
  10.6 allows it.
- Life-sign markers in the hologram are drawn from these tracks only.

---

## 11. Hostile boarding and involuntary personnel transport (request Part 8)

This is fictional multiplayer starship combat. Every rule below is server-enforced and configurable per game mode
through one versioned `TransporterRules` file (`<world>/voidcraft/transporter/rules.json`, defaults in the jar).

### 11.1 Boarding is allowed when, and only when

1. The match/server rules allow boarding for this pair of sides (`boarding: OFF | OPPOSING_SIDES | ON`; `OPPOSING_SIDES` allows boarding only between
   opposing sides of a LIVE match; defaults: Fleet Battle `OFF` until playtested, sandbox `ON`, other game modes
   `OPPOSING_SIDES`; D-12).
2. The destination is a **disclosed** landing marker (section 10.4) evaluated GREEN, or AMBER with the operator's
   acknowledgement.
3. Every crossed shield region on the path is actually down (disabled, collapsed, or a window opened by that
   ship's own crew is **never** usable by a hostile, section 12.3).
4. No inhibitor covers the destination; the source is not inhibited.
5. Range, lock, power, heat and equipment pass.

### 11.2 Where a boarder may land

Any disclosed GREEN slot (corridors, rooms, the target's own transporter pads when disclosed), never: a seat, a
console cell, a protected spawn (match spawn volumes), a brig receiver of another side, a compartment the match
rules mark `no_transport` (e.g. a reactor core room, D-12), or within 2 cells of a match side's respawn point.

### 11.3 What boarding does NOT grant

Boarders are not crew: `MatchSideRegistry` still refuses them at every console (`NOT_CREW`), `MatchBlockGuard`
still decides breaking and placing, damage claims still decide what they may damage, and no ownership changes
(capture is issue #398's separate, unbuilt workflow). Boarding grants a position, nothing else.

### 11.4 Involuntary personnel transport (separate operation type, OFF by default)

| Aspect | Rule |
|---|---|
| Kind | `TransportOperationKind.INVOLUNTARY`, fixed at creation, its own handler, its own station command kind `transporter.involuntary_energize`, its own permission (Transporter role **and** a Captain authorization on the source ship within the last 60 s, D-13) |
| Enabled | `involuntary: OFF` by default in `TransporterRules`, and **forced OFF** in the Fleet Battle alpha and casual/sandbox defaults. A server operator must turn it on per game mode |
| Destinations | (a) a brig receiver of the operator's ship; (b) a "safe exterior space location": a slot 8–16 m outside the operator's ship hull in open space (server-generated), offered **only** when the target wears a sealed suit and helmet; without one, the slot counts as (c); (c) **open-space vacuum** near the target's own ship **only** when `involuntary_vacuum: ON` is also set by the operator's PvP rules |
| Requirements | L4 pattern lock on that person (10.2), every crossed shield region down at **both** the target's location and the destination, no inhibitor over the target's compartment, scrambler not at full effect, buffer present, range ≤ 50% of the core range |
| Warning | At energize, the target receives: a HUD banner "TRANSPORTER LOCK — YOU ARE BEING BEAMED" with a countdown, a distinct audio cue (`transporter.involuntary_warning`, audible to them and nearby), a visible shimmer on their body visible to everyone near them, and their own ship's crew get an intruder-style alert "HOSTILE TRANSPORTER LOCK ON <deck/room>" if their sensors detect it |
| Timing | Counted in server ticks from the tick the warning is sent (T12's live test also records when the target's client displayed it). `INVOLUNTARY` profile: commit at warning + 64 ticks (3.2 s) default; configurable, **floor 48 ticks (2.4 s)** enforced in code; a value below 48 makes the rules file fail validation and the server keep the previous valid rules |
| Counterplay during the warning | Move into an inhibited room; activate a scrambler (quality ×0.4 drops the lock below the threshold); have their own ship raise the crossed region (a raise during the warning aborts with `SHIELD_RESTORED`); jam (EWAR TARGETED at the operator ship); break the line by moving out of range; destroy or depower the operator's core or buffer; any of these aborts before commit |
| Costs | Energy ×2 the standard per-passenger cost, heat ×2, cooldown 30 s per installation, and a per-target immunity of 60 s after any involuntary attempt on them (successful or not) (PROPOSED, D-13) |
| Rate limits | 1 involuntary operation per installation at a time; ≤ 3 attempts per minute per operator ship |
| No direct damage | The transporter applies no damage. Survival after arrival is decided only by existing rules: vacuum and the space suit (`SpaceSuitItem`, `CrewLifeSupportHook`), weightlessness, gravity, combat |
| Authentication | Station session + lease + Captain authorization token (server-held, expires), match side check, rules check, all re-read in P7 |
| Recovery | As any operation (section 19); a target who disconnects during the warning is not moved and keeps the immunity window |
| Tests | Timing floor (unit), rules validation, every counterplay aborting before commit, immunity window, no damage applied by the transporter (a test asserts no damage source is created), warning delivered to the target before commit in a live two-client run |

### 11.5 Intruder alerts

When a hostile operation *commits* aboard a ship, that ship's crew receive "INTRUDER ALERT — <DECK/ROOM>" only if
her security sensing detects it (a powered inhibitor in the room, or her own sensor arrays with a DEEP self-scan
capability: own-ship interior is always known to her own crew). An impaired or unpowered ship gets "UNAUTHORIZED
TRANSPORT SIGNATURE" without a room, or nothing. Alerts go through the existing `ShipAlertBook` with cooldown and
priority.

### 11.6 Balancing summary

Boarding and involuntary transport are gated by (1) shields, (2) sensors and disclosure, (3) inhibitors and
scramblers, (4) energy, heat and cooldowns, (5) rate limits and immunity, (6) server rules. A defender who keeps a
region up over the room, an inhibitor on the bridge and engineering, and a scrambler on key crew is safe from
both.

---

## 12. Regional shields and hull defenses (request Part 9)

### 12.1 The path rule

A transport's beam path is the segment from the **source slot** (pad top or the beacon/communicator fix) to the
**destination slot**, in world space at the evaluation tick. It is evaluated against every ship whose shield
bubble the segment enters or leaves:

- **Source exit:** `ShieldBoundary.externalCrossing(geom_src, frame_src, destination, source)` (the reversed
  segment) names the source ship's region the beam leaves through.
- **Destination entry:** `ShieldBoundary.externalCrossing(geom_dst, frame_dst, source, destination)` names the
  region it enters.
- **Intervening ships:** for every other ship whose bubble the segment intersects (found by `ShipSegmentSweep` over
  `ShipLocatorPort.shipsIntersecting`, the box-bounded sweep weapons use), both crossings are evaluated. An intervening ship's raised region blocks the beam.
- A crossed region **blocks** when `enabled && !collapsed && charge > 0`, unless it is in an open transport
  window authorized for this operation (12.3). Same-ship transports never cross a field (origin and destination
  inside it) and are never blocked by their own shields.
- A non-unit-scale frame (`ShieldResult` INVALID_IMPACT) refuses the transport (`TARGET_NOT_READY`).
- The verdict is recomputed in P7 with this tick's frames, so a ship that rotated a raised face into the path
  during the charge aborts the operation (`SHIELD_RESTORED`) before anyone moves.

### 12.2 Why not "total shield percentage"

There is no ship-wide shield number (`ShieldRegionState` doc: "There is no ship-wide shield-health number"); the
rule above uses the real regions and geometry only.

### 12.3 Friendly transport windows (real shield state changes)

- New command `voidcraft:shield.open_transport_window` (domain SHIELDS, so Tactical, or the Conn on a single-seat
  ship; the Captain only by claiming Tactical's controls, ADR-0132; the Transporter role sends a `REQUEST_WINDOW`
  that Tactical approves, D-07) with payload
  `(region, durationTicks ≤ 200, operationId)`.
- `ShieldPowerSystem.setRegionEnabled(origin, ship, region, false)` (new, per-region `withEnabled`) stands that one
  region down for the window, logged in a `TransportWindowLedger(ship, region, operationId, opensTick,
  closesTick)`, and raises it again at `closesTick` through the normal raise path (so ADR-0148's `ShieldRaiseGate`
  still defers a raise during stealth).
- **Tactical consequence:** while open, the region is really down: weapons pass through it exactly as through a
  disabled region; the Tactical console and MSD show "WINDOW" on that face; the ship's own shield alerts fire.
- **No hostile exploit:** the path rule treats a window as open only for the operation id it was opened for
  (and only for transports whose source or destination installation belongs to the ship that opened it or to
  her side). A hostile operation crossing the same face during the window is blocked as if it were up, while
  enemy *weapons* still pass (the window is a real hole for fire, not for enemy transport).
- Windows close early when the operation completes or aborts; a window never outlives 200 ticks.

### 12.4 Hull defenses and stealth

| Defense | Rule |
|---|---|
| Hull polarization (ADR-0148) | A polarized hull section over the destination compartment or over the source compartment of a hostile pattern lock: lock quality × 0.5 and L3 tracks lost in that section. Own-side transports are unaffected |
| Breach fields | A breach-field cell is a solid cell for clearance; a compartment held by breach fields is AMBER (pressure risk) |
| Camouflage | The target is still a contact, at reduced confidence: `sensorConfidence × 0.5` (PROPOSED) |
| Cloak | No contact, so no target. A ship cannot transport **out of** her own active cloak (`CLOAKED_SOURCE`) unless the rules allow a controlled decloak (D-18); a transport into a cloaked ship by her own side's paired communicator recall is allowed (the signal is hers) |
| Electronic warfare | Interference bands as 10.5; TARGETED jamming on the operator ship can drop a lock |
| Transporter inhibitors | Section 5.8; checked at evaluation and at P7 |
| Shield restored during charge | P7 recomputation aborts pre-commit with `SHIELD_RESTORED`; after commit nothing is undone |

Every rule has a fault code, a console text naming the region or defense (the target's region only as far as it
is disclosed), and a unit test.

---

## 13. Power, heat, damage and engineering (request Part 10)

### 13.1 Power (real allocator, P3 reserve → P5 serve → P6 read)

All values PROPOSED (D-17), in the units the allocator uses (W, and W·t = watts × ticks, as shield charge):

| Load | LIGHT | STANDARD | CAPITAL |
|---|---:|---:|---:|
| Core idle | 20 W | 40 W | 80 W |
| Core targeting/locking | 60 W | 120 W | 250 W |
| Core charging (max draw) | 300 W | 600 W | 1,500 W |
| Pattern buffer idle / active | — | 30 / 200 W | 60 / 400 W |
| Projector table | — | 40 W | 90 W |
| Inhibitor active | 60 W | 150 W | 400 W |

Energy per operation (the capacitor **pre-charges while the operation is `LOCKED`**, at up to the core's charging draw; ENERGIZE is offered only when it holds `E`, so the 60-tick sequence and its 1.6 s commit never stretch):
`E = E_base + n × E_passenger + E_range × d/range + E_interference`, with `E_base` 3,000 / 6,000 / 12,000 W·t,
`E_passenger` 2,000 / 3,000 / 4,000 W·t, `E_range` 2,000 / 4,000 / 8,000 W·t, `E_interference` = 25% of the sum per
interference band step. Example: the Endeavour (LIGHT, one passenger, 200 m away; 400 m would be beyond her 256 m range):
3,000 + 2,000 + 1,562 = 6,562 W·t → 22 ticks of pre-charge at 300 W. Whether her plant (1,800 W at the 450 W cap, `EndeavourHull` `WARP_CORE` comment, which records that four cores
were needed just to feed her existing loads) serves that alongside her shields and weapons is measured in T3
(section 18.3a); the allocator's priorities decide, not the transporter.

Rules: charge only from served watts; during the 60-tick sequence the single power rule of section 4.5 applies
(core served below idle for 10 consecutive ticks → `POWER_INTERRUPTED`, the capacitor's energy is spent); a lock
held longer than 30 s with a full capacitor bleeds it at the idle rate; no partial transport; aborted charges still
add heat.

### 13.2 Heat

Per-installation heat stock (the `TractorPowerHeatMath` convention): `heat += k × E_consumed` per operation and
per aborted charge, `heat −= cooling` per tick (`cooling` per grade), warning at 60%, trip at 85%
(`OVERHEATED`, refuses to energize until under warning), damage above 100% (one health point every 20 ticks,
committed in P8). Cooldown after each operation: 12 / 10 / 8 s (LIGHT / STANDARD / CAPITAL, the report's values).
A shared component coolant loop does not exist today; coupling the transporter to `ReactorThermalSystem` coolant
would be a new contract (D-17 recommends no coupling in v1).

### 13.3 Damage and degraded operation

| Component state | Effect |
|---|---|
| Core DEGRADED | quality × 0.8, cooldown × 1.5 |
| Core INOPERATIVE / destroyed | Installation OFFLINE; any pre-commit operation aborts; post-commit operations still complete (the relocation already happened) |
| Pad DEGRADED / INOPERATIVE | factor 0.9 / not offered |
| Emitter missing over a pad | 0.85, or required for STANDARD/CAPITAL |
| Buffer missing | advanced operations refused (`BUFFER_REQUIRED`) |
| Projector destroyed | hologram falls back to the console |
| Console destroyed | the station is gone; another console of the installation, or Lumen through the computer seat, still works |

### 13.4 Redundancy

A ship may carry several installations. The Bastion's initial fit-out is one installation with two pattern
buffers (section 18.3); a second room for full redundancy is a later Bastion change, not in this scope (R-12).

### 13.5 Engineering and diagnostics

- **Engineering console:** the existing Engineering page lists the transporter loads with served/requested watts,
  heat band and faults (the reactor/heat page precedent, PR #542), and the crew control them like any load: the
  allocator's existing priorities (POWER domain) and a transporter STANDBY switch (`transporter.set_enabled`, on the
  Engineering and Transporter consoles) that drops every installation to OFFLINE and its demand to zero.
- **Dev and admin:** `/voidcraftdev inspect transporter <ship>` (permissioned, rate-limited and audited like
  `inspect lock`, because it names targets): installations, bound components, power, capacitor, heat, cooldown,
  current operation with stage, target, lock factors, shield-path verdict, journal state. `/voidcraftdev
  transporter <ship> lock|energize|abort|window|inhibitor …` drives the same station commands with a server-origin
  seat (the `fire` and `helm` precedent). Documented in `docs/dev-commands.md` and pointed to from AGENTS.md.
- **Fault codes:** section 4.6.
- `-Dvoidcraft.bridgeDiagnostics=true` also logs every transporter command and stage change on
  `voidcraft/transporter`.

---

## 14. Cinematic transporter animation (request Part 11)

### 14.1 Principles

- One server operation drives everything: clients receive `transporter_cycle` stage events (`opId`, `startTick`,
  `commitTick`, anchors, passenger entity ids) and animate from the synchronized level game time. No per-tick
  particle packets.
- **No fake player entities.** The passenger is always the one real player entity. The dissolve is a render
  treatment of that entity; at the commit the server moves it; the materialize is a render treatment of the same
  entity at its new position.
- Every visual follows a committed or staged authoritative state; a cancelled operation plays a reversed
  "de-energize" and never shows an arrival.

### 14.2 Timeline (STANDARD profile, 20 TPS, ticks from the accepted energize)

Stage boundaries are the canonical tick table of section 4.5; this table adds what is drawn and heard.

| Ticks | Stage | Source pad / room | Passenger (real model) | Destination | Sound |
|---|---|---|---|---|---|
| (LOCKED) | Pre-charge | Pad petals chase slowly; emitter vanes turn; core column brightens with the capacitor | Normal | Destination pad (if any) shows a faint target ring; padless slot nothing yet | `lock_acquired`, `charge` loop builds |
| 0–5 | 1 Precharge | Pad petals flash outward in sequence; ceiling emitter lens ignites; floor ring decal expands | Rim light on the silhouette | Faint anchor spark | `energize` onset |
| 6–15 | 2 Energy field | Six helical ribbons rise around the passenger (rotating 0.5 turn/s), glowing motes spiral upward, a translucent cylinder forms between pad and emitter | Edge shimmer on hands and armour; motes break off | Anchor disc appears on the floor at the slot | `field` shimmer rises |
| 16–31 | 3 Dematerialization | Column brightens to peak at tick 31 | Blue-noise dissolve from the extremities and from the feet upward, armour and held item dissolving with the body; ≥ 95% transparent by tick 30, fully invisible at 31 | Column and motes begin to gather | `dematerialize` |
| 32 | 4 Transfer (COMMIT) | Brief source flash (≤ 150 ms, reduced in reduced-flash mode); column collapses | Server relocates the entity once | Bright anchor pulse | `transfer` |
| 33–49 | 5 Materialization | Residual motes drift down and fade | Energy silhouette forms at the slot, then body, armour and held item reconstruct from the head and feet towards the middle; fully solid at 49 | Column narrows inward, motes converge | `materialize` |
| 50–59 | 6 Completion | Pad returns to idle; emitter vanes slow | Normal; control returned at tick 40 | Last motes fade; destination pad (if any) idles | `complete` chime |

The INVOLUNTARY profile stretches stages 1–3 to fill the warning window (warning + 64 ticks default) and adds a
red-violet tint so it is never mistaken for a voluntary beam. EMERGENCY adds amber pulses.

### 14.3 Effect components

| Component | Implementation | Bound |
|---|---|---|
| Pad/emitter lighting | Block-entity renderers from replicated stage | per visible installation |
| Beam column, ribbons | `TransportEffects` world pass (`AFTER_TRANSLUCENT`): a cylinder of 16 segments, 6 ribbon strips of 24 quads, two edge lines; positions in the source/destination ship's transform (the client's interpolated ship transform, so the beam moves with a moving ship and never trails in world space) | ≤ 16 effects drawn, nearest first |
| Motes and sparks | New particle types `voidcraft:transporter_mote` and `voidcraft:transporter_spark` (sprite particles, pooled) emitted in ship-local space and converted each frame | ≤ 64 per effect, ≤ 512 total |
| Character dissolve | Section 14.4 | per passenger visible |
| First-person | HUD vignette shimmer (ticks 12–31), hands dissolve, ≤ 150 ms luminance peak at 32, destination vignette fades (33–49); no black screen, no camera motion beyond the teleport itself | — |
| Floor decals | Ring decal under the slot (also on padless destinations) | per effect |

### 14.4 Character, armour and held-item dissolve

- **Hook:** extend the existing `EntityRenderDispatcher` interception (`EntityRenderDispatcherHideMixin`'s
  precedent, ADR-0148 D11) with a `TransportDissolve` check: when the entity has an active effect, its
  `MultiBufferSource` is wrapped by `DissolveBufferSource`, which maps every `RenderType` the model, the armour
  layers, the elytra/cape layers and the held-item layer request onto a dissolve variant of it using the core shader
  `transporter_dissolve` (`progress` and `seed` uniforms, a blue-noise texture, an edge glow band). Because armour
  and held items are drawn through the same buffer source, they dissolve with the body in correct pose.
- **First person:** `ItemInHandRenderer` hands and item go through the same wrapper (the
  `ItemInHandRendererPersonalMixin` precedent).
- **Glint and translucent layers:** mapped to dissolving translucent variants; unknown modded `RenderType`s fall
  back to an alpha fade.
- **Fallback** (Iris shader pack active, the shader failed, or "Minimal" effects): alpha fade of the entity using
  `entityTranslucent` variants plus the particles, with a hard hide from tick 31 to 33. This is the path verified
  under Iris (X-09).
- **Name tags** fade with the body.

### 14.5 Multiplayer observers and synchronization

- Observers near the source get the source effect; observers near the destination get the destination effect;
  observers near both get both. A cross-ship or cross-dimension transport is two local effects, never one beam
  across space.
- **Entitlement:** the destination anchor is sent only to players who could physically see it (within render
  distance of the slot) or are on the operator's side. A hidden boarding destination is not leaked to a defender
  until the materialization is physically visible (stage 5), which is when the defender's own eyes would see it.
- **Late join:** a client that starts tracking either end during an operation receives the current stage snapshot
  and starts the effect at the current tick, not at tick 0.
- **Lag:** the server's `commitTick` is authoritative; a client that receives the commit late snaps the dissolve to
  fully invisible and starts the materialize at the current tick; integrity of "no duplicate visible" beats movie
  timing.

### 14.6 Accessibility and settings

Voidcraft client settings gain a Transporter section: effect intensity (Full / Reduced / Minimal), reduced
flashes (no luminance peak, softened source flash), reduced motion (no ribbon rotation, no vignette), particle
density (100 / 50 / 20%), first-person effect on/off, colour-safe palette (shape and brightness encode state, not
hue alone). They honour the existing alert accessibility switches (colour-safe, reduced motion/flash) when set.

### 14.7 Performance (PROPOSED, measured in X-10)

Client p95 frame-time increment ≤ 1.0 ms for one transport in view, ≤ 3.0 ms for four simultaneous (the Bastion's
four pads), ≤ 6.0 ms for sixteen as a stress case only. Server: zero per-frame work, stage events only.

### 14.8 Visual tests

`verification/transporter-beam/capture.sh`: a dedicated server and **two real clients** (passenger and observer)
under Xvfb; captures at ticks 0, 10, 20, 28, 31, 32, 36, 44, 49, 59 from third person, from the observer, and from
first person; under vanilla, Sodium, and Iris with a shader pack (fallback). A judge script asserts from pixel masks
that the passenger is visible at the source until tick 30, invisible at the source from tick 32, invisible at the
destination before tick 33, and solid at the destination by tick 50; and that no second figure appears anywhere
(no duplicate). The frames are kept as evidence with `TRANSPORTER_BEAM_EVIDENCE=1`.

---

## 15. Original sound design (request Part 12)

### 15.1 Cues

All original and **synthesized** by a new `scripts/render-transporter-sounds.py` (numpy, soundfile, ffmpeg with
libvorbis, `--verify` mode), exactly as `scripts/render-combat-sounds.py`: no third-party or franchise samples.
Mono, 44.1 kHz Ogg Vorbis under `assets/voidcraft/sounds/transporter/`. Registered in a new `TransporterCue` enum
(`dev.voidcraft.model.audio`), `sounds.json`, subtitles in `en_us.json`, budgets in `TransporterCueProfile`,
played through the same `CueRateLimiter`/client audio path as `CombatCue`. `ClientAssetCompletenessTest` is
extended to cover `TransporterCue` (registered event, `sounds.json` entry, subtitle, valid mono Ogg).

| Cue (`voidcraft:transporter.…`) | Recipe (layers) | Duration ceiling | Trigger (authoritative) | Where / who |
|---|---|---|---|---|
| `console_activate` | Two-note glass blip (880 → 1320 Hz sines, 30 ms attack) over a soft relay click | 0.30 s | Session opened | Console, operator and bystanders within 8 m |
| `target_select` | Single bright tick + short upward chirp | 0.20 s | Target selected (server ack) | Operator only |
| `sensor_scan` | Sparse granular ticks over a filtered noise sweep; loopable | loop | Scan/lock in progress | Console, ≤ 1 loop per installation |
| `lock_acquired` | Upward major-sixth glass chirp + sub thump | 0.50 s | Lock reached stable | Console and pads |
| `charge` | 80–180 Hz layered oscillators + airy noise, swelling with the capacitor; loopable | loop | LOCKED pre-charge and stages 1–2 | Core/pads, ≤ 1 per installation |
| `energize` | Short sub onset + shimmer spray + upward overtone | 0.80 s | Energize accepted | Source pads |
| `dematerialize` | Rising granular sweep with reversed metallic chimes | 1.00 s | Stage 3 start | Each source pad, follows the ship anchor |
| `transfer` | Tight chirp + broadband wash | 0.40 s | Commit | Source and destination |
| `materialize` | Descending crystalline chimes + warm settle | 1.00 s | Stage 5 start | Destination slot (also padless) |
| `complete` | Soft two-tone completion | 0.50 s | Stage 6 | Destination and operator |
| `interference` | Narrow-band static pulses with slight detune | 0.60 s | Lock degraded by jamming/scrambler | Console and pads, rate-limited |
| `abort` | Falling pitch + soft stutter (a "de-energize") | 0.70 s | Any pre-commit cancel | Source pads and console |
| `equipment_failure` | Spark crackle + low thunk | 0.60 s | Component to DEGRADED/INOPERATIVE | That block |
| `emergency_recall` | Urgent three-pulse beacon ping + fast pre-charge | 0.90 s | EMERGENCY_RECALL energize | Communicator holder and console |
| `intruder_alert` | Distinct two-tone warning (different interval from every combat alarm) | 1.20 s | Intruder alert (11.5) | Defending crew, ship-scoped |
| `involuntary_warning` | Pulsing dissonant tremolo | loop | INVOLUNTARY warning window | The target and players within 8 m |
| `inhibitor_blocked` | Low gated three-note refusal | 0.60 s | Refusal by inhibitor | Operator only |
| `core_hum` | Very quiet 60/120 Hz hum with slow beating; loopable | loop | Installation IDLE | Core, attenuates at 8 m |

### 15.2 Rules

- Positional, mono, at the authoritative anchor in the ship's live transform (`playLocalSound` at the anchor each
  frame for loops, the `TractorLoopController` pattern: one loop per emitter, bounded, pitch from state).
- A success cue (`materialize`, `complete`) plays only after the server's commit event; `abort` never plays for a
  successful operation and vice versa; a deliberate operator cancel plays the soft `abort` cue, never `interference` or an alarm (the Issue #182 rule:
  an alarm must not sound for what the crew chose).
- Budgets (PROPOSED, `TransporterCueProfile`): ≤ 4 concurrent loops (nearest first), ≤ 8 one-shots per tick, ≤ 12
  concurrent one-shots across all transporter cues.
- Vacuum: follow the combat cues' existing rule (cues are heard as the ship's systems/helmet audio, no special
  propagation model).
- Loops stop on unload, disconnect, dimension change or operation end; recreated only for still-active operations.

### 15.3 Listening tests

- **Automated:** `--verify` prints duration, peak, RMS, spectral centroid, band split and loop seam for every
  file; a gate test pins the ceilings above and mono-ness.
- **Live:** `verification/transporter-audio/capture.sh` records the client's audio output (PulseAudio null sink
  under Xvfb) through a full transport, an abort, an interference episode and a recall, and checks cue onsets
  against the server's stage ticks (±2 ticks).
- **Human:** an owner listening session with a checklist (distinctness of lock/abort/complete, loudness against
  phaser fire and alarms, fatigue over ten transports). The docs say plainly that synthesized cues were not
  listened to by a person until that session is recorded (the combat-audio precedent).

---

## 16. Planetary transport (request Part 13)

### 16.1 What exists

- Celestial bodies are **visual**: `CelestialBody`, `SurfaceCategory` ("names a look, never a gameplay
  property"), ADR-0126 cube celestials. There is no playable surface dimension or instance.
- Issues **#39** (approve and prototype the planet/orbit/atmosphere/surface transition architecture), **#40**
  (planet categories and visuals) and **#41** (authoritative orbit-to-surface handoff with save, reconnect and
  recovery) are **open** in this repository (verified 2026-11-05). The request's "appropriate planet-surface
  repository" is this repository's issue tracker; no other repository is in this session's scope.

### 16.2 Plan

- **Blocked phase T17** depends on #39 (frames, identity, surface mapping), #40 (body frames) and #41 (surface
  instances that exist, are loaded and are recoverable). Planetary transport is **not** offered until they close.
- **Before T17 (from T6):** the console's PLANETS tab lists bodies from the existing per-player sky projection and
  draws the selected body as a rotating globe with its existing visual material, labelled **SURFACE UNAVAILABLE**.
  No landing site, environment reading or energize control appears, and no target type exists for it.
- **In T17:** add `SurfaceTarget` resolution through a `SurfaceTargetResolver` that #41 provides
  (body id → surface instance → landing site → world anchor), environmental readings **only** from that surface's
  simulation (atmosphere, temperature, hazards), the terrain-patch preview from real generated blocks of the
  landing site (budgeted section reads after the instance is prepared), orbit/relay range policy (the report:
  never the raw ship-to-ship range applied to astronomical positions), cross-dimension player transfer through the
  same journal (section 19), and the round trip back to a moving ship's pad.
- **Not invented now:** no `SurfaceTargetResolver` interface is added before T17 (AGENTS.md: no speculative
  contract without a near-term consumer); the operation kinds and journal are dimension-aware from T1, which is all
  T17 needs from the transporter side.

---

## 17. Lumen and solo operation (request Part 14)

### 17.1 Solo operation without Lumen

- **Delayed self-energize:** the console's ENERGIZE has a "SELF" option: the operator selects target and pad,
  presses ENERGIZE SELF, and has a countdown (5 s default, 1–10 s) to step onto the reserved pad. The server
  energizes when the operator is on it (`requireOperatorOnPad`), refuses with `PAD_OBSTRUCTED`/`ACTOR_INTERRUPTED`
  otherwise. Works in Fleet Battle, where Lumen is off (ADR-0142).
- **Communicator recall** (section 9) needs no operator at all.

### 17.2 Lumen tools (`ConsoleTools` pattern, ADR-0136/0137/0141)

| Tool | Kind | Domains | Effect (station command it submits) |
|---|---|---|---|
| `transporter_status` | READ | TRANSPORTER | Installations, pads, power, heat, cooldown, current operation and fault |
| `transporter_targets` | READ | TRANSPORTER | Pads, markers, crew signals and beacons as **tokens** with labels, from this station's own view (never coordinates) |
| `transporter_select_target` | ACTION | TRANSPORTER | `transporter.select_target(token)` |
| `transporter_lock` | ACTION | TRANSPORTER | `transporter.lock` |
| `transporter_energize` | ACTION | TRANSPORTER | `transporter.energize(passengers)`; Lumen states the destination and asks for confirmation when the speaker did not name it explicitly |
| `transporter_abort` | ACTION | TRANSPORTER | `transporter.abort` |
| `transporter_recall_crew` | ACTION | TRANSPORTER | `transporter.recall(communicator token)`, subject to the holder's consent policy |
| `shield_request_transport_window` | ACTION | SHIELDS | Section 12.3; Lumen holds SHIELDS only through a claim on Tactical, like any other order |

Lumen has no tool that takes coordinates, cannot see markers its station does not see, cannot start an involuntary
transport (the Captain authorization is a human act, D-13), and is refused with the same named faults (each fault
gets a `LumenExplanations` line). Its calls run from the speaker's console or the ship's computer seat by a
yielding claim, exactly as every Lumen order (ADR-0137).

### 17.3 Tests

`LumenTransporterToolsTest` (schemas, every tool submits the documented kind, refusals explained), an in-process
`TransporterLumenIntegrationTest` (Lumen recalls a crew member and beams a passenger to a pad), and a
`./gradlew lumenLiveEval` order ("beam me over to the Strake's pad") judged from server state.

---

## 18. Factory fit-out of the Endeavour, Strake and Bastion (request Part 15)

### 18.0 How the coordinates were verified

Every cell below was read from the generators' actual output on this commit, not from the request's suggested
candidates. A throwaway dumper (kept outside the repository, in the session scratchpad) compiled the
`EndeavourHull`, `StrakeHull` and `BastionHull` blueprints against the repository's sources and printed every
layer of the candidate regions with each cell's block type. Conventions (ADR-0062): ship-local coordinates relative
to the assembler plate's centre, `+Z` bow, `+X` port, `+Y` up. A block's *facing* is the side its front faces: the
operator of a console stands one cell along its facing (as the Endeavour's Computer Station at `(5, 2, 12)` faces
WEST and its operator stands at `(4, 2, 12)`). In `BlockFacing` (`model/space/BlockFacing.java`) `WEST` is `−X`
(starboard-ward), `EAST` is `+X` (port-ward), `NORTH` is `−Z` (aft) and `SOUTH` is `+Z` (forward).

### 18.1 USS Endeavour: compact single-pad transporter (LIGHT core)

**Where:** midships, forward port quarter, between the port life-support units and the bridge bulkhead.
**Verified state of the region:** the midships room has its deck at `y = 1` (hull plating with the conduit trunk at
`x = 0`), air at `y = 2..4`, roof at `y = 5`, saucer plating at `y = 6` above it. Cells `x = 1..6, y = 2..4,
z = 6..8` are air except a light strip at `(6, 4, 8)`; `(6, 4, 5)` is also a light strip; life support stands at
`(6, 2, 4)` and `(6, 2, 5)`; the port wall is `x = 7` (with a structural rib at `(7, 4, 8)`); the bridge bulkhead is
`z = 9` with its doorway at `|x| ≤ 1`; an existing conduit at `(6, 1, 5)` (the life-support branch) is part of the
main network. The request's candidate (`x = 2–5, z = 6–8`) is confirmed as clear, and the fit-out uses `x = 4..6`
of it so the area next to the centreline stays open.

**Plan view at `y = 2`** (columns `x = 7` port … `0` centreline; rows `z = 9` forward … `5`):

```
          x= 7  6  5  4  3  2  1  0
  z= 9       #  W  W  W  W  W  .  .     W = bridge bulkhead (wall_panel); doorway |x| <= 1
  z= 8       #  .  .  o  .  .  .  |     o = operator standing cell (4, 2, 8)
  z= 7       #  B  .  C  .  .  .  |     C = console (4, 2, 7) facing SOUTH; B = pattern buffer (6, 2, 7)
  z= 6       #  K  .  P  .  .  .  |     P = passenger above pad (4, 1, 6); K = core (6, 2, 6)
  z= 5       #  L  .  .  .  .  .  |     L = life support (6, 2, 5)
                                         | = centreline walkway (x = -1..1), untouched
```

**Block table (Endeavour):**

| # | Block | Cell (x, y, z) | Facing | Replaces | Power |
|---|---|---|---|---|---|
| E1 | `voidcraft:transporter_pad` | (4, 1, 6) | — | `hull_plating` (deck) | bound to E5 |
| E2 | `voidcraft:transporter_emitter` | (4, 4, 6) | DOWN | air | bound to E5 |
| E3 | `voidcraft:transporter_console` | (4, 2, 7) | SOUTH | air | console (unpowered); hologram lit by E5. **Holographic projector:** the console's integrated projector (5.6), volume over `(4, 3..4, 7)`; no table (no room for one) |
| E4 | `voidcraft:pattern_buffer` | (6, 2, 7) | WEST | air | conduit E7 below |
| E5 | `voidcraft:transporter_core_light` | (6, 2, 6) | WEST | air | conduit E6 below |
| E6 | `voidcraft:power_conduit` | (6, 1, 6) | — | `hull_plating` | joins the existing conduit at (6, 1, 5) |
| E7 | `voidcraft:power_conduit` | (6, 1, 7) | — | `hull_plating` | joins E6 |

- **Standing cells:** passenger `(4, 2, 6)` and `(4, 3, 6)`; the emitter's collision is the top 6 px of `(4, 4, 6)`,
  leaving 2.625 blocks of headroom over the pad; operator `(4, 2, 8)`.
- **Clearance and walkability:** the centreline walkway `x = −1..1`, the bridge doorway, the starboard airlock
  (`x = −7..−4, z = 3..6`), both life-support units and the engineering bulkhead are untouched; the pad is reached
  from `(3, 2, 6)` or `(5, 2, 6)`, the operator's cell from `(3, 2, 8)`.
- **Atmosphere:** all new blocks are solid and seal (`ProductionSealCatalog` default). The pad and both conduits
  replace deck plating, and the Endeavour's deck is her belly skin (`y = 0` below is open air outside the skids),
  exactly as her existing deck conduits are; a hit that destroys the pad breaches the room like any deck cell
  (R-09). The room volume shrinks by 4 cells (E2–E5).
- **Generator change:** a new `transporter(ship)` step in `EndeavourHull.blueprint()` after `engineering(ship)`
  (which follows `midships(ship)`) and before `power(ship)`, public constants `TRANSPORTER_PAD`, `TRANSPORTER_EMITTER`, `TRANSPORTER_CONSOLE`,
  `TRANSPORTER_CORE`, `PATTERN_BUFFER`; `CONSOLES` 10 → 11; class Javadoc's room list updated; the Endeavour's
  discovery minima (declared in `SandboxScenario`'s `ScenarioBuild.fitted(...)`, line 632 region) gain the
  transporter entries.
- **Grade rationale:** LIGHT core (one pad, 256 m PROPOSED range); a STANDARD pattern buffer so she can still run
  recall and beacon operations.

### 18.2 USS Strake: two-pad transporter (STANDARD core)

**Where:** the main hall's port side, between the structural ribs at `z = 6` and `z = 12`, as the request suggested;
verified.
**Verified state of the region:** deck at `y = 1` (belt armour, hull plating, the main bus at `x = 0`), hall air from
`y = 2`; the hall widens with height (air to `x = 6` at `y = 2`, to `x = 7` at `y = 3..5`, to `x = 6` at `y = 6`, to
`x = 5` at `y = 7`, deckhead at `y = 8`). Fixed features nearby: ribs at `x = 7, z = 6` and `x = 7, z = 12`
(`y ≥ 3`); hanging lamps (sea lanterns) at `(3, 7, 6)`, `(3, 7, 9)`, `(3, 7, 12)`; skylight glass at `(3, 8, 10)`;
life support at `(5, 2, 6)`; deck conduits at `x = 0..3, z = 10`, `x = 0..5, z = 6`, `x = 5..7, z = 7` and a hidden
run up the port wall at `x = 7..9, z = 4..7` (`StrakePower` output).

**Plan view at `y = 2`** (columns `x = 7` … `0`; rows `z = 12` … `6`):

```
          x= 7  6  5  4  3  2  1  0
  z=12       #  .  .  .  .  .  .  |     rib at x = 7 above y = 2; lamp (3, 7, 12)
  z=11       #  B  .  .  .  .  .  |     B = pattern buffer (6, 2, 11)
  z=10       #  .  P  .  .  .  .  |     P = passenger above pad (5, 1, 10); emitter (5, 7, 10)
  z= 9       #  K  .  .  C  o  .  |     K = core (6, 2, 9); C = console (3, 2, 9) facing WEST; o = operator (2, 2, 9)
  z= 8       #  .  P  .  .  .  .  |     P = passenger above pad (5, 1, 8); emitter (5, 7, 8)
  z= 7       #  .  .  .  .  .  .  |
  z= 6       #  .  L  .  .  .  .  |     L = life support (5, 2, 6); rib at x = 7 above y = 2
```

**Block table (Strake):**

| # | Block | Cell (x, y, z) | Facing | Replaces | Power |
|---|---|---|---|---|---|
| S1 | `voidcraft:transporter_pad` | (5, 1, 8) | — | `belt_armor` (deck) | bound to S6 |
| S2 | `voidcraft:transporter_pad` | (5, 1, 10) | — | `belt_armor` (deck) | bound to S6 |
| S3 | `voidcraft:transporter_emitter` | (5, 7, 8) | DOWN | air | bound to S6 |
| S4 | `voidcraft:transporter_emitter` | (5, 7, 10) | DOWN | air | bound to S6 |
| S5 | `voidcraft:transporter_console` | (3, 2, 9) | WEST | air | console. **Holographic projector:** the console's integrated projector (5.6), volume over `(3, 3..4, 9)` in the tall hall |
| S6 | `voidcraft:transporter_core` | (6, 2, 9) | WEST | air | `StrakePower` routes a hidden run; the port-wall plating `(7, 2, 9)` (hidden, cost 1, two cells from the existing run at `(7, 2, 7)`) is the likely path. The deck cell `(6, 1, 9)` is keel-corner bottom skin and costs 6 |
| S7 | `voidcraft:pattern_buffer` | (6, 2, 11) | WEST | air | `StrakePower` hidden run (the router's deterministic choice, recorded in T3) |

- **Generator change:** in `StrakeHull.Builder`, a `transporter()` step after `equipment()` and before `power()`,
  placing S1–S7 with `place(...)` (so `StrakeVolume.attach` and `verify()` protect them), and adding S6 and S7 to
  the `loads` list in `power()` so the hidden-conduit router feeds them; public constants as for the Endeavour;
  `CONSOLES` 11 → 12; `fitted()` gains the transporter minima.
- **Standing cells:** passengers `(5, 2..3, 8)` and `(5, 2..3, 10)` with headroom to the emitters at `y = 7`;
  operator `(2, 2, 9)` (beside, not in, the centreline walkway).
- **Preserved:** walkway `x = −1..1`, both bulkhead doorways, the starboard airlock (`x = −10..−7, z = 17..19`) and its
  feeds, life support `(5, 2, 6)`, both ribs, the lamps, the skylight, every existing conduit (none of the new cells
  is a conduit cell). The router's existing routes are re-derived deterministically; `StrakeHullTest` (breaker in
  series on the main bus, every load fed) must pass unchanged.
- **Pressure integrity:** nothing touches her skin; the two pads replace interior deck armour above her keel.
- **Exact conduit cells:** `StrakePower` is a deterministic router, so the cells it chooses for S6 and S7 are exact
  but can only be printed by running the changed generator; T3 records them in the fit test's golden snapshot and in
  ADR-T6. The same holds for `BastionPower` and B9–B13.

### 18.3 USS Bastion: four-pad transporter room on D4 (CAPITAL core)

**Where:** `BastionHull.TRANSPORTER_ROOM = BlockRegion.between((−5, 15, −30), (5, 18, −20))` (lines 267-269),
verified: air at `x = −5..5, y = 15..18, z = −30..−20` (11 × 4 × 11); `wall_panel` walls at `x = ±6` and `z = −31,
−19`; centreline doorways at `x = −2..1, y = 15..17` in both end walls (the through-corridor, `CORRIDOR_HALF = 1`
with its half-cell offset); floor `y = 14` (hull plating) with light strips at `(4, 14, z)`, `(0, 14, z)`,
`(−4, 14, z)` for `z = −24` and `z = −30`; deckhead `y = 19` with light strips at the same `x, z`. The turbolift shafts
(`(3, *, −40)`, `(3, *, 20)`) and the D4 airlocks (`z = −11`) are outside the room.

**The generator conflict and its fix:** `transporterRoom()` (line 1020) clears every room cell through
`Build.clear()`, which also marks it `keepClear`, and `fit()` refuses any non-console fitting on a `keepClear` cell.
T3 changes `transporterRoom()` to clear the air with `ship.clear` and mark `keepClear` only for (a) the corridor lane
`x = −2..1, y = 15..17` along the whole room and (b) both doorways; adds a `transporterFitOut()` step between
`transporterRoom()` and `fittings()` that places B1–B14 with `fit(...)`; then marks the standing cells and the
maintenance aisle (`walk(...)`) so later fittings and conduit routing keep off them.

**Plan view at `y = 15`** (columns `x = 6` port … `−6` starboard; rows `z = −19` … `−31`):

```
          x= 6  5  4  3  2  1  0 -1 -2 -3 -4 -5 -6
  z=-19      #  #  #  #  #  .  .  .  .  #  #  #  #     doorway x = -2..1 (through-corridor)
  z=-20      #  .  o  .  .  .  .  .  .  .  .  .  #     o = operator (4, 15, -20)
  z=-21      #  .  C  .  .  .  .  .  .  .  .  .  #     C = console (4, 15, -21) facing SOUTH
  z=-22      #  .  .  .  .  .  .  .  .  .  .  .  #
  z=-23      #  .  T  .  .  .  .  .  .  .  .  .  #     T = holo projector table (4, 15, -23)
  z=-24      #  .  .  .  .  .  .  .  .  .  .  B  #     B = pattern buffer B (-5, 15, -24); floor lights at x = 4, 0, -4
  z=-25      #  .  .  .  .  .  .  .  .  .  .  .  #
  z=-26      #  P  .  P  .  .  .  .  .  .  .  A  #     P = pads (5, 14, -26), (3, 14, -26); A = pattern buffer A (-5, 15, -26)
  z=-27      #  .  .  .  .  .  .  .  .  .  .  .  #
  z=-28      #  P  .  P  .  .  .  .  .  .  .  K  #     P = pads (5, 14, -28), (3, 14, -28); K = core (-5, 15, -28)
  z=-29      #  .  .  .  .  .  .  .  .  .  .  .  #
  z=-30      #  .  .  .  .  .  .  .  .  .  .  .  #     floor lights at x = 4, 0, -4
  z=-31      #  #  #  #  #  .  .  .  .  #  #  #  #     doorway
                         |<- lane x = 1..-2 ->|
```

**Block table (Bastion):**

| # | Block | Cell (x, y, z) | Facing | Replaces | Power (`fit(..., needsPower)`) |
|---|---|---|---|---|---|
| B1 | `voidcraft:transporter_pad` | (3, 14, −28) | — | `hull_plating` (D4 floor) | false (bound to B10) |
| B2 | `voidcraft:transporter_pad` | (5, 14, −28) | — | `hull_plating` | false |
| B3 | `voidcraft:transporter_pad` | (3, 14, −26) | — | `hull_plating` | false |
| B4 | `voidcraft:transporter_pad` | (5, 14, −26) | — | `hull_plating` | false |
| B5 | `voidcraft:transporter_emitter` | (3, 18, −28) | DOWN | air | false |
| B6 | `voidcraft:transporter_emitter` | (5, 18, −28) | DOWN | air | false |
| B7 | `voidcraft:transporter_emitter` | (3, 18, −26) | DOWN | air | false |
| B8 | `voidcraft:transporter_emitter` | (5, 18, −26) | DOWN | air | false |
| B9 | `voidcraft:transporter_console` | (4, 15, −21) | SOUTH | air | true (every Bastion console is routed, `fittings()` precedent) |
| B10 | `voidcraft:transporter_core_capital` | (−5, 15, −28) | EAST | air | true |
| B11 | `voidcraft:pattern_buffer_capital` | (−5, 15, −26) | EAST | air | true |
| B12 | `voidcraft:pattern_buffer_capital` | (−5, 15, −24) | EAST | air | true |
| B13 | `voidcraft:holo_projector_capital` | (4, 15, −23) | SOUTH | air | true |
| B14 | `voidcraft:light_strip` ×12 | port wall `(6, 17, z)` for `z = −29..−25`; starboard wall `(−6, 17, z)` for `z = −29..−23` | — | `wall_panel` | — |

- **Power:** `BastionPower.route` gives each `needsPower` fitting a cheapest conduit path. It may replace armour, deck,
  ribs, bulkheads, wall panels and **light strips** (`ROUTABLE`, cost 1), lay conduit through open air not marked
  `keepClear` (`AIR_COST = 3`), and take outer skin as a last resort (`SKIN_COST = 8`). So, after
  `transporterFitOut()`, the generator marks **every remaining air cell of the room** and the room's six floor and
  six deckhead light cells with `walk()`, and places the B14 accent strips with `fit(..., false)`, so no conduit can
  enter the room's air or replace its lights; the floor under every powered fitting stays routable plating. An
  unreached load is reported in `BastionPower.Report.unreached`, which `BastionHullTest` asserts is empty; nothing in
  main code throws (the `BastionHull` Javadoc's "fails loudly" claim is corrected in T3), so that test is the gate.
- **Standing cells marked `walk`:** pads `(3|5, 15..16, −28|−26)`, operator `(4, 15..16, −20)`, the maintenance aisle
  `x = −4..−3, y = 15..16, z = −29..−21`, and the lane.
- **Preserved:** the through-corridor lane and both doorways (`BastionHullTest`'s walkability flood still reaches
  `(0, 15, −25)`), the turbolifts, the airlocks, every floor and deckhead light, D3 above (nothing at `y = 19` is
  touched) and D5 below (pads replace only `y = 14` floor cells, whose undersides become D5's ceiling).
- **Atmosphere:** all solid, sealing; the room's volume shrinks by 9 cells (B5–B13); no skin cell is touched.
- **Docs:** `docs/uss-bastion.md` and the `TRANSPORTER_ROOM` Javadoc ("walled, empty, for the transporter feature")
  are updated in T3; ADR-T6 records the change (ADR-0150 is not rewritten).

### 18.3a Power headroom

| Ship | Plant (from the generator) | Transporter loads (PROPOSED) | What T3 must show |
|---|---|---|---|
| Endeavour | Four reactor cores, 1,800 W at the 450 W cap; her generator comment records that four were needed just to feed her existing loads | 20 W idle, 300 W while pre-charging, buffer 30/200 W | `inspect power` at rest: idle loads served; during a pre-charge: what each other load lost. If idle is not served at rest, a fifth core is added (ADR-T6) |
| Strake | Six STANDARD cores, 2.7 kW at the cap | 40 W idle, 600 W charging, buffer 30/200 W | Same |
| Bastion | 32 capital reactor cores (`interior.csv`) | 80 W idle, 1,500 W charging, two buffers 60/400 W, projector 90 W | Same |

### 18.4 Requirements for all three

| Requirement | Where it is met |
|---|---|
| Exact block-by-block tables | 18.1, 18.2, 18.3 |
| Console orientation | Facing column; operator cells listed |
| Pad locations, core and emitter positions, pattern buffer, projector | Tables |
| Power routing | Endeavour: two conduits into the existing life-support branch; Strake: `StrakePower` loads; Bastion: `BastionPower` with `needsPower`, the room's air and lights walled off from routing (18.3) |
| Structural clearance | Only air and deck/floor plating replaced; ribs, bulkheads, lamps, skylights untouched |
| Passenger clearance | Two clear cells over every pad; emitters hang in the top 6 px |
| Walkability | Centreline walkways and corridors untouched; flood tests (24) |
| Atmosphere integrity | All new blocks seal; volumes recalculated by tests |
| Generator modifications | Listed per ship |
| Saved-ship migration | 18.5 |
| Unit and integration tests | 18.6 |
| Real-client screenshots | 18.7 |
| Real ship-to-ship tests | 18.8 |

### 18.5 Existing saved ships: non-destructive refit policy

- A ship generated before the change keeps exactly what she has: nothing is rewritten on load (a generator is only
  run at spawn).
- `/voidcraftdev transporter refit <ship> <endeavour|strake|bastion>` (dev-gated, permission level 4) checks every
  target cell of that class's table against what the *pre-change* generator placed there (air, or the listed deck
  block). If all match, it places the fit-out through the Ship API in one `BlockMutationPlan` committed in P8;
  otherwise it refuses and lists each conflicting cell. It never overwrites a player's change.
- `ship copy` (`ShipScan`) of a fitted ship carries the fit-out like any other blocks.

### 18.6 Fit-out tests (in-process, every build)

- `EndeavourTransporterFitTest`, `StrakeTransporterFitTest`, `BastionTransporterFitTest`: every cell and facing in
  the tables; nothing else changed relative to a golden snapshot of the pre-change blueprint except the listed cells
  (the `ScenarioDefaultCastSnapshotTest` fingerprint pattern); discovery yields one installation with the expected
  pads, emitters, buffers, console and projector; the core and buffers are fed by the power network; passenger and
  operator cells are air with a full floor under them; walkway floods still reach the bridge, engineering, the
  airlocks and (Bastion) both doorways and `(0, 15, −25)`.
- Existing suites run unchanged and must stay green: `EndeavourLevelFlightTest`, `EndeavourAirlockAndLiftTest`,
  `EndeavourCameraFramingTest`, `StrakeHullTest`, `StrakeSystemsIntegrationTest` (the fit-out's port-side blocks
  shift her centre of mass), `BastionHullTest`, `ShipSpawnServiceTest`, the scenario cast
  snapshots (whose fingerprints are updated deliberately in the same commit, with the reason).
- `TransporterFitOutTransportTest` (in-process, fake adapter): pad-to-pad on the Strake and on the Bastion (the
  Endeavour has one pad), and Endeavour ↔ Strake ↔ Bastion pad-to-pad with both ships moving.
- The Strake's fit test asserts each emitter is the first block above its pad's standing cells and within the 6-cell
  limit of section 5.4 (Strake 6, Bastion 4, Endeavour 3).

### 18.7 Real-client screenshots

`verification/transporter-fitout/capture.sh`: spawns each ship in `voidcraft:space` with `ship spawn`, walks a real
client from the nearest doorway into each transporter area with the movement keys, and photographs it from the
doorway, from the operator's cell and from the pad, with the console open; frames kept as evidence.

### 18.8 Real ship-to-ship transporter tests

`scripts/transporter-ship-to-ship-smoke.sh`: a dedicated server and two real clients under Xvfb. The Endeavour,
Strake and Bastion are spawned in `voidcraft:space`: the Strake 150 m from the Endeavour (inside the LIGHT core's
effective stable-lock range of about 180 m, section 10.5) and the Bastion 500 m from the Strake (inside the STANDARD
effective range of about 725 m). The Strake is flown at up to 30 m/s on `goto` legs that keep her 100–170 m from the
Endeavour, and turned through the Helm by `/voidcraftdev helm`. Client A, on the Endeavour's pad, is beamed to the Strake's pad 1 by client B at the
Endeavour console (keys pressed by the harness), then from the Strake's pad 2 to the Bastion's pad 3 by Lumen-free
self-energize; then a two-passenger transport Bastion → Strake. Judged by `scripts/transporter-ship-to-ship-judge.py`
from the server's `inspect transporter` output and stage logs: each passenger relocated exactly once per operation (no crash in these runs),
landed within 0.5 m of the slot in the destination frame, never outside a hull, no duplicate entity on any client,
no `Received ship create packet for already loaded ship` line in either client log (the ADR-0145 check).

---

## 19. Server authority, persistence and recovery (request Part 16)

### 19.1 Authority and validation

- Every request is a **station command** (`transporter.select_target`, `.scan`, `.lock`, `.energize`,
  `.energize_self`, `.abort`, `.set_mode`, `.set_inhibitor`, `.recall`, `.involuntary_energize`; and
  `shield.open_transport_window`) admitted by `StationGateway` in P3: role and domain, lease, rate, context, match
  side. Communicator requests are their own validated envelope with the holder as principal.
- Payloads carry **tokens** (`targetToken`, `markerId`, communicator id) that the server resolves against its own
  catalog for that session; a token from another session, an expired catalog revision or a stale epoch is
  `STALE_OPERATION`.
- **Idempotency:** each mutating request carries a client `nonce`; the server keeps the last 64 `(session,
  nonce)` results per session and answers a duplicate with the original outcome without acting again. An ENERGIZE
  for an installation that already has an operation in flight answers that operation's id.
- **Operation identity:** `TransportOperationId(UUID, serverEpoch)`; the epoch is the server boot counter persisted
  in the journal directory, so no operation id from a previous boot or a previous match can be replayed.
- **Reservations:** pad slots and landing slots are reserved per operation at ENERGIZE, released on completion or
  cancel, held in memory only (a restart starts with none), and expire at `commitTick + 40`.

### 19.2 Relocating at most once per actor

In P8, for each `ActorMove` of a `RelocationPlan`:

1. If the in-memory `ActorCommitMarkers` already holds `(opId, actor)`, skip (the plan cannot be applied twice).
2. Put the marker **before** calling the adapter.
3. `TransportActorPort.relocate(move)` → `FabricTransportActor`: closes the player's open container, calls
   `ServerPlayer.teleportTo(level, x, y, z, yaw, pitch)` (cross-dimension when the level differs), resets fall
   distance, applies the arrival velocity policy (X-06), and for a hull arrival reports through the `TransportArrivals` callback (installed by
   `VoidcraftBootstrap`, which calls `CrewGravityHook.placed`; the turbolift precedent at line 1939).
4. On an exception, the marker stays, the operation records `RELOCATION_FAILED` for that actor, and nothing retries:
   the player is wherever the adapter left them, which is one place.
5. Enqueue `COMMITTED(opId, actor)` for the journal.

A group operation is **not** atomic across actors (the report's caveat): each actor is validated in P7 and moved
in P8 independently, in a fixed order; a passenger who became invalid between P7 and P8 (disconnected) is skipped
and reported, the others proceed, and the console shows the per-passenger result.

### 19.3 The journal (ADR-T2)

- **Records:** `INTENT(op, epoch, kind, installation, actors, source anchors, destination anchors, tick)`,
  `COMMITTED(op, actor, tick)`, `SETTLED(op, outcome, tick)`. No inventory, no player NBT, no health, nothing that
  could duplicate a player.
- **Files:** `<world>/voidcraft/transporter/journal/<epoch>-<segment>.log`, append-only, length-prefixed records
  with a CRC32 each; a torn tail record is ignored; an unreadable segment is renamed `.unreadable` and ignored (the
  `MatchArenaLedger` convention); segments with every operation settled are deleted.
- **Durability off the server thread:** a single daemon writer thread owns the files. The server thread hands it
  immutable records through a bounded queue and never blocks on I/O. For `INTENT`, the writer calls
  `FileChannel.force(true)` and posts an acknowledgement the server reads in P6. The operation commits only with that
  acknowledgement; if it has not arrived by tick 28, the operation aborts before commit (`JOURNAL_NOT_DURABLE`).
  `COMMITTED` and `SETTLED` are written without `force` (they are hints for reporting, not for correctness, see
  19.4).
- **Latency:** ADR-0003's last documented measurement of the reference server is 23–35 ms for a synchronous 4 KiB
  write on its former spinning disk; the owner reports the server is now on SSDs. Either way the 1.4 s between
  ENERGIZE and tick 28 leaves ample margin; X-12 measures the SSD host and the result goes into ADR-T2.

### 19.4 Recovery policy (D-16): never replay a relocation

On server start, `TransportRecovery` reads every segment and, for each `INTENT` without `SETTLED`:

| What the journal shows | What it means | Action |
|---|---|---|
| `INTENT` only | The server stopped before or during commit; the relocation may or may not have happened, and if it did, the player's saved position is whatever was last saved | **Do nothing to the player.** The authoritative location is the player's saved data. Write `SETTLED(RECOVERED_UNCERTAIN)` and an audit line |
| `INTENT` + `COMMITTED` for some actors | Relocation happened for those actors in the lost session | Same: do nothing; `SETTLED(RECOVERED_COMMITTED)` |

Why this is safe: a player is a single entity whose position, inventory and health are saved together in one
player-data file, so there is no state that can exist twice; whichever position was saved last wins, and the
transporter never moves anyone on recovery. What it costs: a crash after the relocation and before the next
player-data save puts the passenger back on the source pad on reboot (the "un-transport"), which is a normal
Minecraft crash rollback. X-07 checks the related VS case (a player saved aboard a ship whose own saved pose
differs) for transports **and** for ordinary boarding, and D-16 decides whether to add a targeted player-data save
right after commit (X-13 measures its cost) to shrink that window.

On reconnect, a player whose operation is unsettled receives a `transporter_cycle` END so their client clears any
effect; nothing else happens.

### 19.5 Lifecycle cases

| Case | Before commit | After commit |
|---|---|---|
| Passenger disconnects | Abort for that passenger (`ACTOR_DISCONNECTED`); group continues for the others | Already moved; their logout save stores the destination |
| Operator disconnects / closes console | Operation continues (it is the installation's, not the session's) unless the operator presses ABORT; lease released | — |
| Server crash | 19.4 | 19.4 |
| Player-data save ordering | Not written by the transporter | Optional targeted save (D-16, X-13) |
| Duplicate command packets | Idempotent by nonce | Same |
| Multiple passengers | Each validated in P7 | Each moved once in P8 |
| Destination obstructed | P7 refuses (`DESTINATION_OCCUPIED` / `DESTINATION_UNSAFE`); no bounded re-slotting outside the same disclosed marker (report 20.2) | — |
| Destination ship destroyed or unloaded | `TARGET_DESTROYED` / `TARGET_NOT_READY` | The passenger is on that ship as any crew member would be |
| Cross-dimension | The same bounded hold (7.5) in the destination level from LOCKED to COMPLETE; refused if it is not loaded by tick 28. Exercised in-process from T3 with the fake adapter; live it needs a mode that crosses dimensions: D-23 decides whether communicator recall between the overworld and `voidcraft:space` is allowed before T17, otherwise the live test is blocked with T17 | Vanilla cross-level teleport; the passenger's dimension is in their saved data |
| Death | `ACTOR_DEAD` abort for that passenger | Normal death; respawn never triggers a transporter action |
| Respawn identity | ADR-0145 keeps one VS identity per player across respawns; the transporter keys actors by player UUID only | — |
| Source installation destroyed | Abort | Already moved |
| Match ends or resets | Abort every operation of match ships; reservations released | — |

### 19.6 Fault-injection proof

- **In-process:** `TransportRecoveryTest` with a `TransportFaultInjector` test seam (application module, test
  scope only) at `BEFORE_INTENT_ACK`, `AFTER_INTENT_ACK`, `BEFORE_RELOCATE`, `AFTER_RELOCATE_BEFORE_COMMITTED`,
  `AFTER_COMMITTED`; each simulates a stop, rebuilds the system from the journal and asserts: no actor moved twice,
  no actor in two places, no reservation leaked, every operation settled.
- **Live:** `scripts/transporter-crash-recovery-smoke.sh` on a dedicated server with
  `-Dvoidcraft.devCommands=true -Dvoidcraft.transporter.faultPause=<point>` (dev-only: the server logs
  `TRANSPORTER_FAULT_POINT <point>` and sleeps 5 s at that point) and `kill -KILL` from the script at each point,
  then a reboot, judged by `scripts/transporter-crash-recovery-judge.py`: the passenger's position is the source or
  the destination, never both; one player entity; inventory checksum (taken before ENERGIZE by a new
  dev-only `/voidcraftdev inspect inventory <player>` added in T3) unchanged; journal settled. The judge also proves the run exercised every point.
- `TransportLifecycleTest` (in-process): every row of 19.5 without a crash: passenger disconnect before and after
  commit, operator disconnect, death before and after commit, source installation destroyed, destination ship
  destroyed or unloaded, match reset, duplicate packets.
- `scripts/gate-failure-experiments.sh` gains a seeded defect (relocate twice) that the judge must catch.

---

## 20. Performance and compatibility (request Part 17)

### 20.1 Budgets (all PROPOSED until measured; compared against ADR-0003's tier budgets)

| Resource | Proposed budget | Measured by |
|---|---|---|
| Server tick, transporter total, 8 idle installations | p95 ≤ 0.1 ms | `scripts/transporter-load-measure.sh` |
| Server tick, 16 simultaneous operations (4 Bastions × 4 pads) | p95 ≤ 2.0 ms, p99 ≤ 4.0 ms | same |
| Marker catalog rebuild | ≤ 4,096 probes/tick total, ≤ 1.0 ms/tick | same |
| Appearance shell build | ≤ 2 ms/tick shared with silhouettes | same |
| Allocation | within the L-Capital tier's per-tick allocation budget | JFR |
| Network per operation | ≤ 2 KiB cycle events to each entitled observer | packet witness |
| Console view | ≤ 8 KiB per message, ≤ 4 Hz per session | packet witness |
| Appearance shell | once per (ship, revision, tier, observer) within ADR-0003's per-player uplink | packet witness (X-04) |
| Client hologram | 6.9 | `verification/transporter-hologram/` |
| Client transport effects | 14.7 | `verification/transporter-beam/` |
| GPU memory | ≤ 96 MiB transporter meshes | client log |

### 20.2 Compatibility matrix

Run through the `scripts/space-renderer-matrix.sh` pattern (`MATRIX_MODS` scratch directory, nothing committed):
vanilla; Sodium; Sodium + Iris with shaders off; Iris with one shader pack (observation, as ADR-0060 claims no pack).
For each: the console in all three modes, a full transport from both ends, resource reload, window resize, Fast and
Fancy graphics, render distance 2 and 32, and the fallback paths. Server-side: the dedicated-server smoke and the
two-client smokes.

### 20.3 Failure recovery

Shader failure → per-session fallback (6.10, 14.4); GL error in a pass → that pass disabled for the session, logged
once; a hologram generation over budget → coarser LOD (existing `HologramModel` behaviour); lost level or disconnect
→ caches released.

### 20.4 Multiple installations and Valkyrien Skies

The two-client smokes run with three ships, each fitted, both of the moving cases, and check the ADR-0145/0146
symptoms (`Received ship create packet for already loaded ship`, unknown-ship deltas). A transport is a player
teleport; it creates no ship and changes no ship data.

---

## 21. Implementation roadmap (request Part 18)

Each phase is at least one GitHub issue with the repository's issue contract and at least one PR into `develop`.
Each lists: **(1)** functionality, **(2)** dependencies, **(3)** existing code to modify, **(4)** new classes,
**(5)** data and network contracts, **(6)** assets and UI, **(7)** tests, **(8)** real-client verification,
**(9)** acceptance criteria, **(10)** playable at this phase?

Every phase also runs the baseline gates (`./gradlew build`, `checkFormat`, `checkArchitectureSources`,
`checkArchitectureBytecode`, `verifySelectedPins`, the dedicated-server and client smokes) and records the exact
commands in its PR.

### 21.1 Phase overview

| Phase | Name | Report PR | Milestone |
|---|---|---|---|
| T0 | Decisions, ADRs, tuning catalog, threat model | A | — |
| T1 | Pure model and math | B | — |
| T2 | Equipment: blocks, items, discovery, power, heat, assets | B | — |
| T3 | Same-ship transport, journal, console v1, self-energize, factory fit-out of the three ships | B | playable (same ship) |
| T4 | Ship-to-ship, moving ships, shield paths, transport windows, multi-passenger | C | playable |
| T5 | Cinematic animation and sound v1 | F | **M1 first playable** |
| T6 | Hologram v2: in-world projection, focused view, controls, Technical mode, multi-ship cache | F | — |
| T7 | Physical mode and appearance shells | F | — |
| T8 | Cutaway, site catalog, free-location transport | D | **M2** |
| T9 | Communicators, beacons, recall, remote beam-up, emergency extraction | D | — |
| T10 | Personnel sensing: life signs, interior disclosure, pattern locks | E | — |
| T11 | Hostile boarding, inhibitors, scramblers, intruder alerts, match policy | E | — |
| T12 | Involuntary transport and the brig receiver (disabled by default) | E | — |
| T13 | Lumen tools | — | — |
| T14 | Performance and compatibility hardening | H | — |
| T15 | Ship-to-station and space deployment | D | — |
| T16 | Production gate and documentation | H | **Full feature (excluding T17/T18)** |
| T17 | Planetary transport | G | **blocked on #39, #40, #41** |
| T18 | Cargo transport and relays | — | future, needs a cargo system |

```mermaid
flowchart LR
  T0-->T1-->T2-->T3-->T4-->T5
  T4-->T6-->T7-->T8
  T8-->T9
  T8-->T10-->T11-->T12
  T9-->T13
  T5-->T14
  T8-->T15
  T11-->T16
  T12-->T16
  T13-->T16
  T14-->T16
  T15-->T16
  X39[#39 #40 #41]-.->T17
  T16-->T17
  CARGO[cargo system]-.->T18
```

### T0 — Decisions, ADRs, tuning catalog, threat model

1. **Delivers:** ADR-T1…T6 (Proposed → Accepted on owner approval), the owner's answers to section 26 (D-01 to D-24), the
   `TransporterTuning`/`TransportTimingProfile`/`TransporterRules` schema (documented, not yet code), a threat model
   (spoofed packets, replay, wallhack via hologram or markers, abduction abuse, duplication, grief), an issue per
   phase with the issue contract.
2. **Depends on:** this plan's approval.
3. **Modifies:** nothing in code. `docs/decisions/` (new ADRs), `docs/transporters.md` (player and operator guide,
   started).
4. **New:** documents only.
5. **Contracts:** written in the ADRs (sections 4.6, 4.7).
6. **Assets/UI:** UI wireframes for the console screen, the communicator overlay, the projection; a sound brief.
7. **Tests:** none (no code).
8. **Real-client:** none.
9. **Acceptance:** every decision in section 26 answered or explicitly deferred with its default; ADRs reviewed by
   an independent agent with findings fixed.
10. **Playable:** no.

### T1 — Pure model and math (`voidcraft-model`)

1. **Delivers:** the records of 4.6 that T3 and T4 consume (`TransportOperationId`, `TransportOperationKind` with
   `VOLUNTARY`, `TransportTarget` with `PadTarget` only, the anchors, `LandingSlot`, `TransportFault`,
   `RelocationPlan`, `ActorMove`); every other target subtype, kind and profile is added by the phase that consumes it
   (`LandingMarkerTarget` T8; `BeaconTarget`, `CommunicatorTarget`, `EMERGENCY` T9; `INVOLUNTARY` T12;
   `WorldSiteTarget`, `SpaceDeploymentTarget` T15; `SurfaceTarget` T17); `TransportStage` machine (pure transition
   function with guards); `TransportTimingProfile` (STANDARD); `LockQualityMath`;
   `TransporterPowerHeatMath`; `LandingClearance` (player-box test over a cell sample); `TransportPath` (source exit
   and destination entry using `ShieldBoundary`); `InhibitorVolume` (compartment-set predicate);
   `TransportJournalEntry` codec.
2. **Depends on:** T0.
3. **Modifies:** `KnowledgeField` is **not** touched yet (T10).
4. **New:** `dev.voidcraft.model.transporter.*`.
5. **Contracts:** journal record binary layout (versioned).
6. **Assets/UI:** none.
7. **Tests:** `TransportStageTest` (every legal and illegal transition), `TransportTimingProfileTest` (60 ticks,
   commit 32; T12 adds: involuntary default 64, refuses 47, accepts 48), `LockQualityMathTest`, `TransporterPowerHeatMathTest`,
   `TransportPathTest` (golden: six regions, rotated frames 0/90/180/270° and arbitrary quaternions, large
   coordinates near ±29,999,000, segment from inside to outside and outside to inside, same-ship), `LandingClearanceTest`,
   `JournalCodecTest` (round trip, torn tail, CRC failure).
8. **Real-client:** none.
9. **Acceptance:** 100% of the transition table covered; golden tests for every shield region; architecture gates
   green (no MC or VS types in the model).
10. **Playable:** no.

### T2 — Equipment: blocks, items, discovery, power, heat, assets

1. **Delivers:** the core, pad, emitter, pattern buffer, console and projector table (sections 5.2–5.7)
   registered, discovered, powered, heated and damageable; installations and binding; Engineering page readouts and
   the transporter standby switch; `/voidcraftdev inspect transporter`; creative tab entries; final Blockbench models
   and textures for these blocks.
2. **Depends on:** T1.
3. **Modifies:** `VoidcraftBootstrap` (discovery registration next to `HullFieldDiscoveryRules.registerInto`),
   `ProductionMaterialCatalog` (rows), `StationRoles`/`CommandDomain` (append `TRANSPORTER`)/`StationPermissions`,
   `BridgeRegistrations` (console block), Engineering console page, `ClientAssetCompletenessTest` expectations,
   `docs/dev-commands.md`, `AGENTS.md` pointer.
4. **New:** `TransporterTypes`, `TransporterDiscoveryRules`, `InstallationIndex`, `TransporterSystem` (demand, heat,
   idle state only), `TransporterRegistrations`, `TransporterIds`, block and block-entity classes, item classes,
   `PermissionedTransporterInspector`, BERs for pads/emitters/core/buffer (idle and damaged looks).
5. **Contracts:** component ids, capability ids, `InvalidationTopic.TRANSPORTER_INSTALLATION`.
6. **Assets/UI:** `art/blockbench/transporter_*` sources, exported models, 32×32 textures with emissive layers,
   item models and icons; `scripts/asset_pipeline.py` entries; lang keys.
7. **Tests:** discovery per block and grade; binding determinism (equidistant cores, radius edges, compartments);
   demand per state; heat trip; degraded multipliers; asset completeness; `checkAssetPipeline`.
8. **Real-client:** `verification/block-render-audit/` photographs every new block baking to a real model (no
   `missingno`), plus `verification/transporter-assets/capture.sh` (each block in each state in a superflat world).
9. **Acceptance:** each block places, discovers, draws power, heats, degrades and breaks as specified; no
   placeholder model or texture; inspector shows installations.
10. **Playable:** equipment is placeable and visibly powered; no transport yet.

### T3 — Same-ship transport, journal, console v1, factory fit-out

1. **Delivers:** the full operation pipeline (P3 commands, P6 stage clock, P7 resolver, P8 committer) for
   pad-to-pad on one ship; the journal with async durable writer and recovery; console v1 (HoloChrome screen with
   target list, lock, energize, abort, status; a small in-world status ring); the three factory fit-outs (section
   18) including the Bastion generator fix; the refit dev command; delayed self-energize (17.1) so one player can
   operate alone. Presentation in T3 is pad lighting and console text only; animation and sound are T5.
2. **Depends on:** T2.
3. **Modifies:** `EndeavourHull`, `StrakeHull`, `BastionHull` (+ `transporterRoom()` walkway fix), `SandboxScenario`
   and `BastionHull.fitted()` minima, `docs/uss-bastion.md`, `docs/uss-strake.md`, `docs/dev-commands.md`, the
   scenario cast snapshot fingerprints (deliberately, with the reason).
4. **New:** `TransportOperation`, `TransportReservations`, `TransportResolver`, `TransportCommitter`,
   `TransportRecovery`, `TransporterTickDriver`, `FileTransportJournal`, `FabricTransportActor`,
   `TransporterConsoleScreen` v1, station handlers, `voidcraft:transporter_request` / `_view` / `_cycle` channels.
5. **Contracts:** station command kinds `transporter.*`; channels v1; journal v1.
6. **Assets/UI:** console screen v1; fault texts in `en_us.json`.
7. **Tests:** `TransporterSameShipIntegrationTest` (fake adapter: pad-to-pad, obstruction, power loss, heat,
   abort, duplicate nonce), `TransportRecoveryTest` (fault injection, 19.6), fit-out tests (18.6), existing hull
   suites.
8. **Real-client:** `scripts/transporter-same-ship-smoke.sh`: dedicated server, one real client: spawn the
   Bastion, the client operates the console with key presses and self-energizes from pad 1 to pad 4; judged from
   `inspect transporter`. `verification/transporter-fitout/capture.sh` (18.7).
   `scripts/transporter-crash-recovery-smoke.sh` (19.6).
9. **Acceptance:** a passenger is relocated at most once and never duplicated (exactly once in every run without a
   crash), on the server, from a real console, pad to pad on the Strake and the Bastion; the Endeavour, which has one
   pad, proves her installation in T3 by discovery, power and a READY readout, and her transports in T4
   (ship-to-ship); every fault in the T3 subset is reachable and named; crash recovery proven at every fault point.
10. **Playable:** **yes** (same-ship, plain presentation).

### T4 — Ship-to-ship, moving ships, shield paths, windows, multi-passenger

1. **Delivers:** `PadTarget` on another ship (friendly: same side or allied); ship-local anchors resolved at commit;
   arrival velocity and gravity hand-off; range; the shield path rule (12.1) with intervening ships; per-region
   transport windows (12.3) and their Tactical/MSD display; multi-passenger operations (up to the installation's
   pads).
2. **Depends on:** T3.
3. **Modifies:** `ShieldPowerSystem` (`setRegionEnabled`), `StationCommandKinds` (`shield.open_transport_window`),
   Tactical console and MSD shield faces ("WINDOW"), the `TransportArrivals` wiring in `VoidcraftBootstrap`.
4. **New:** `TransportWindowLedger`, `ShieldPathEvaluator` (domain adapter of `TransportPath`), range and motion
   factors in `TransporterSystem`.
5. **Contracts:** window command; cycle events carry per-passenger results.
6. **Assets/UI:** console shows target ship list (own side only in T4), shield path verdict per region, passenger
   selection; Tactical "WINDOW" badge.
7. **Tests:** `TransporterMovingShipTest` (7.5's speed matrix), `TransportWindowTest` (opens one region, real
   weapon pass-through, hostile transport still blocked, closes on time, deferred raise during stealth),
   `ShieldPathIntegrationTest` (each region blocking, rotation into the path during charge → abort),
   `MultiPassengerTest` (partial group, per-actor journal).
8. **Real-client:** `scripts/transporter-ship-to-ship-smoke.sh` (18.8) and `scripts/transporter-moving-ship-smoke.sh`
   (two clients; 30 m/s and 100 m/s, a yaw during the charge).
9. **Acceptance:** Endeavour ↔ Strake ↔ Bastion transports work while moving and turning; landed within 0.5 m of the
   slot in the destination frame; no client sees a duplicate or a passenger outside a hull after convergence (X-05);
   no ADR-0145/0146 errors; blocked by any raised crossed region; windows behave as specified.
10. **Playable:** **yes**.

### T5 — Cinematic animation and sound v1 (→ M1)

1. **Delivers:** the full timeline of 14.2: pad/emitter/core BER animation, beam column and ribbons, motes and
   sparks, character/armour/item dissolve and materialize with fallback, first-person treatment, observer sync,
   late join, accessibility settings; all cues of 15.1 that have call sites by T5 (`console_activate`,
   `target_select`, `sensor_scan`, `lock_acquired`, `charge`, `energize`, `dematerialize`, `transfer`,
   `materialize`, `complete`, `interference`, `abort`, `equipment_failure`, `core_hum`); the in-world hologram ring
   upgraded to the existing family mesh in Technical mode above the console (reusing `SeatShipHologram`'s draw).
2. **Depends on:** T4.
3. **Modifies:** `EntityRenderDispatcher` interception (adapter-vs-client mixin, extended), `ItemInHandRenderer`
   mixin, client settings, `ClientAssetCompletenessTest` (TransporterCue).
4. **New:** `TransportEffects`, `DissolveBufferSource`, `transporter_dissolve` core shader, particle types,
   `TransporterCue`, `TransporterCueProfile`, `TransporterAudioClient`, `scripts/render-transporter-sounds.py`.
5. **Contracts:** `transporter_cycle` v2 (style flags).
6. **Assets/UI:** Ogg files, subtitles, particle sprites, blue-noise texture, settings screen entries.
7. **Tests:** cue registration and rate limits, sound gate (ceilings, mono), effect state machine from stage events
   (lag, late join, cancel), no duplicate render state.
8. **Real-client:** `verification/transporter-beam/capture.sh` (14.8), `verification/transporter-audio/capture.sh`
   (15.3), Sodium and Iris runs.
9. **Acceptance:** the judge's pixel assertions pass on vanilla and Sodium and the fallback assertions under Iris;
   cue onsets within ±2 ticks of stage ticks; reduced-flash mode has no luminance peak; owner listening session
   scheduled (its result recorded when it happens).
10. **Playable:** **yes — M1** (section 28).

### T6 — Hologram v2: in-world projection, focused view, controls, Technical mode, multi-ship cache

1. **Delivers:** `TransporterProjectionRenderer` for console and projector table; the focused view with every
   control of 6.8; the contact ring; Technical mode complete (shield regions, path line, damage/system markers, scan
   sweep, scale bar); `TransporterHologramCache` with four ships; observer entitlement (6.7); PLANETS tab
   display-only.
2. **Depends on:** T4 (T5 for polish).
3. **Modifies:** `ShipHologram` (factor the single kept ship into a reusable cache entry without changing the MSD's
   behaviour), `HologramRenderer` (a world-pass entry point beside the GUI one).
4. **New:** `TransporterHologramCache`, `HoloOrbitCamera`, `MarkerPicking`, projection BER, key mappings.
5. **Contracts:** `transporter_view` v2 (camera mirroring for bystanders).
6. **Assets/UI:** focused-view layout, list view, high-contrast and reduced-motion variants.
7. **Tests:** camera math, picking (ray vs region boxes and marker volumes), entitlement filtering (a hostile
   observer gets own-ship-only), cache eviction and GPU-memory cap.
8. **Real-client:** `verification/transporter-hologram/capture.sh` items 2–3 (projection, Technical).
9. **Acceptance:** bystanders see the projection mirror the operator; Escape always exits; budgets of 6.9 measured
   and recorded (PROPOSED values confirmed or revised in ADR-T3).
10. **Playable:** yes (better console).

### T7 — Physical mode and appearance shells

1. **Delivers:** `AppearanceVoxels`, `AppearanceMesher`, the Physical shader and fallback (6.4), LOD, glass and
   emissive passes, holographic finish; server-side appearance shells for contacts at BETTER/DEEP with orientation
   at DEEP + lock (6.6), on `voidcraft:hull_appearance`.
2. **Depends on:** T6, X-01, X-04, D-03, D-04.
3. **Modifies:** `HullSilhouetteService`/`HullSilhouetteReplicator` (shared budget and caching), `DisclosureMatrix` (new rows if
   D-03 adds a field, appended), ADR-0134 amended by ADR-T3.
4. **New:** `AppearanceShellService`, `AppearanceShellReplicator`, `PhysicalHologramRenderer`,
   `transporter_hologram_physical` shader.
5. **Contracts:** `hull_appearance` v1 (chunked, versioned, run-length).
6. **Assets/UI:** mode switch, LOD indicator ("DETAIL: FULL / 1:2 / 1:4").
7. **Tests:** appearance encoding canonical; shell excludes interior by construction (flood fill test from ADR-0134);
   material allow-list; budgets; disclosure tier → resolution.
8. **Real-client:** `verification/transporter-hologram/capture.sh` items 1, 5, 6 including the recognizability
   review (6.4) and the interior-leak pixel check.
9. **Acceptance:** an independent reviewer identifies every listed Endeavour feature from the frames alone; frame
   budgets met or revised with evidence; no contact interior visible.
10. **Playable:** yes.

### T8 — Cutaway, site catalog, free-location transport (→ M2)

1. **Delivers:** `TransportSiteCatalog` and marker evaluation (7.3, 7.4), Cutaway mode with deck stepping and rooms,
   `LandingMarkerTarget` transports on own and allied ships, room labels for the fit-out rooms and generator rooms.
2. **Depends on:** T7.
3. **Modifies:** compartment topology publication hook (subscribe to versions), `HullDecks` use.
4. **New:** `TransportSiteCatalog`, `LandingMarkerService`, `CutawayModel`.
5. **Contracts:** markers in `transporter_view`.
6. **Assets/UI:** marker glyphs (●▲✖○), room highlight, deck labels.
7. **Tests:** candidate rules (support, clearance, exclusions), per-compartment caps, determinism, probe budget,
   colour evaluation matrix, marker-to-commit re-validation races (an inhibitor or a block placed after GREEN).
8. **Real-client:** Bastion D1–D6 cutaway captures; a transport to a corridor marker on the Strake while she turns.
9. **Acceptance:** every marker colour reachable; no marker in a seat, door, console front or airlock; commit always
   re-validates; budgets measured.
10. **Playable:** **yes — M2**.

### T9 — Communicators, beacons, recall, remote beam-up, emergency extraction

1. **Delivers:** section 9 entirely; the beacon block and the communicator item (registration, model, recipe);
   CREW SIGNALS tab; `emergency_recall` cue; the `EMERGENCY` timing profile and the `EMERGENCY_RECALL` kind;
   `BeaconTarget` and `CommunicatorTarget`.
2. **Depends on:** T8 (markers for beacons), T4.
3. **Modifies:** armory rack charging for communicators (`voidcraft:phaser_armory` precedent).
4. **New:** `CommunicatorRegistry` (+ persistence), `transport_communicator` channel, overlay, `BeaconRegistry`.
5. **Contracts:** registry file format v1, HMAC item data.
6. **Assets/UI:** communicator overlay and consent prompt.
7. **Tests:** pairing, revocation, forged item, consent matrix, emergency conditions, out of range, shield blocking
   (inhibitor blocking is added to this suite in T11), `NO_PAD_FREE`, destroyed home ship.
8. **Real-client:** `scripts/transporter-recall-smoke.sh` (two clients: an EVA crew member in vacuum recalled to a
   moving Endeavour; a recall refused while aboard a shielded hostile ship, then succeeding when the region drops).
9. **Acceptance:** recall works from space, from another ship and from a damaged compartment within the rules;
   consent never bypassed.
10. **Playable:** yes.

### T10 — Personnel sensing: life signs, interior disclosure, pattern locks

1. **Delivers:** section 10: `LIFE_SIGNS_PRESENT`, `LIFE_SIGN_REGIONS`, `PERSONNEL_TRACKS` (appended
   `KnowledgeField`s and `DisclosureMatrix` rows), `CrewTruthContributor`, `InteriorLayoutContributor`, tracks with
   loss rules, identity rules, life-sign markers in the hologram, `TransportLock`.
2. **Depends on:** T8, ADR-T4, D-08, D-10.
3. **Modifies:** the contributor list `VoidcraftBootstrap` passes to `new PhysicalTruthAssembler(...)` (line 1364),
   `ShipOccupancy` purpose (ADR-T4) and its `OccupancyPort` implementation,
   `DisclosureMatrix`, Science console readouts.
4. **New:** `PersonnelSensing`, `TransportLock`, contributors.
5. **Contracts:** per-observer track packets (rate-limited, quantized).
6. **Assets/UI:** life-sign glyphs with age, "LIFE SIGN n" labels.
7. **Tests:** `PersonnelSensingDisclosureTest` (anti-wallhack, 10.7), loss rules (shield, jam, polarization,
   cloak; the inhibitor rule is added in T11), identity rules, rate caps.
8. **Real-client:** two clients on two ships; the observer's hologram shows only disclosed tracks, verified against
   the server's truth by the judge.
9. **Acceptance:** no undisclosed position or name ever leaves the server; tracks freeze when lost.
10. **Playable:** yes (scanning).

### T11 — Hostile boarding, inhibitors, scramblers, intruder alerts, match policy

1. **Delivers:** section 11.1–11.3, 11.5; the inhibitor block and the scrambler item (registration, models, the
   scrambler's recipe); inhibitor modes and coverage; scrambler effect; intruder alerts;
   `TransporterRules` (boarding settings) with match integration; `inhibitor_blocked`, `intruder_alert` cues.
2. **Depends on:** T10, ADR-T5, D-12.
3. **Modifies:** `MatchRuntime`/match rules (boarding policy per mode), `ShipAlertBook` alerts, Defense console
   (inhibitor control), ADR-0123 amendment.
4. **New:** `InhibitorVolume` (moved from T1, which had no consumer for it; ADR-0152 amendment 1),
   `InhibitorField`, `TransporterRules` loader/validator, scrambler item logic.
5. **Contracts:** rules file v1.
6. **Assets/UI:** inhibitor wall ripple, alerts.
7. **Tests:** boarding allowed/refused matrix, no console/block rights gained (`NOT_CREW`, `MatchBlockGuard`),
   inhibitor race at commit, scrambler, alert detection rules.
8. **Real-client:** `scripts/transporter-boarding-smoke.sh` (two clients on opposing match sides: shields up →
   refused; region collapsed by fire → boarding into a disclosed corridor; inhibitor on → refused; boarder cannot use
   a console).
9. **Acceptance:** every gate of 11.1 enforced; defender counterplay works.
10. **Playable:** yes (boarding).

### T12 — Involuntary transport and the brig receiver (disabled by default)

1. **Delivers:** 11.4 entirely; brig receiver and `voidcraft:brig_field` (registration, models); the
   `INVOLUNTARY` kind and timing profile (default 64 ticks, floor 48); `involuntary_warning` cue.
2. **Depends on:** T11, D-11, D-13.
3. **Modifies:** rules, Captain console (authorization), Security/Transporter release control.
4. **New:** involuntary handler and profile path, `BrigFieldLedger`.
5. **Contracts:** `transporter.involuntary_energize`, captain authorization token.
6. **Assets/UI:** warning HUD banner, brig cage model.
7. **Tests:** `TransportTimingProfileTest` extended (floor 48 enforced, default 64), disabled-by-default, every counterplay aborts, immunity, no damage
   applied, brig release on power loss.
8. **Real-client:** `scripts/transporter-involuntary-smoke.sh` (two clients, rules enabled: warning visible and
   audible on the target's client ≥ 2.4 s before commit, measured from client timestamps; scrambler aborts).
9. **Acceptance:** off by default; never commits before the warning floor; counterplay works.
10. **Playable:** yes, when a server enables it.

### T13 — Lumen tools

1. **Delivers:** section 17.2's tools and explanations.
2. **Depends on:** T9 (recall), T8.
3. **Modifies:** `ConsoleTools`, `LumenExplanations`.
4. **New:** tool definitions only.
5. **Contracts:** tool schemas (wire version bump if the catalog format requires it).
6. **Assets/UI:** none beyond Lumen's chat.
7. **Tests:** 17.3.
8. **Real-client:** `python verification/lumen-live/run.py` gains a transporter beat.
9. **Acceptance:** Lumen can only do what the station can; every refusal explained.
10. **Playable:** yes.

### T14 — Performance and compatibility hardening

1. **Delivers:** 20.1 measured on the reference server (now on SSD) and the owner's GPU; 20.2 matrix; fixes found.
2. **Depends on:** T5–T8.
3. **Modifies:** whatever the measurements implicate.
4. **New:** `scripts/transporter-load-measure.sh <installations> <operations>` (the `solo-skirmish-measure.sh`
   pattern), matrix script entries.
5. **Contracts:** none.
6. **Assets/UI:** LOD and quality options if needed.
7. **Tests:** allocation and timing regressions where measurable in-process.
8. **Real-client:** the renderer matrix.
9. **Acceptance:** every PROPOSED budget replaced by a measured number or a recorded miss with its cause, in
   ADR-T3/ADR-T1.
10. **Playable:** yes.

### T15 — Ship-to-station and space deployment

1. **Delivers:** `WorldSiteTarget` for ADR-0109 stations and derelicts built as blocks (markers from the same site
   generator run over a realized object's blocks), `SpaceDeploymentTarget` (a slot 4–12 m outside the source hull in
   open space, offered only when every passenger wears a sealed suit and helmet: `SpaceSuitItem` rules).
2. **Depends on:** T8.
3. **Modifies:** space content activation (a transport destination counts as a realization cause, like
   `HULL_RANGE`).
4. **New:** world site catalog for realized objects.
5. **Contracts:** targets in `transporter_view`.
6. **Assets/UI:** STATIONS tab, "SUIT REQUIRED" amber state.
7. **Tests:** station markers, suit checks, unrealized objects refused (`TARGET_NOT_READY`).
8. **Real-client:** beam to the Cradle's station and back; space deployment and recall.
9. **Acceptance:** no transport into an unrealized or unloaded object; suits enforced.
10. **Playable:** yes.

### T16 — Production gate and documentation

1. **Delivers:** all live smokes green on the dedicated server with two (and where needed four) real clients;
   `docs/transporters.md` complete (players, operators, server admins), `docs/dev-commands.md`, AGENTS.md pointers,
   README snapshot counts and system table, VISION only for a status change (AGENTS.md rules).
2. **Depends on:** T9–T15.
3. **Modifies:** docs, README, VISION (if warranted).
4. **New:** none.
5. **Contracts:** frozen v1.
6. **Assets/UI:** final polish.
7. **Tests:** full test matrix (section 24).
8. **Real-client:** every harness rerun on the final commit.
9. **Acceptance:** section 28's full-feature criteria.
10. **Playable:** yes (complete except T17/T18).

### T17 — Planetary transport (blocked)

1. **Delivers:** section 16.2's T17 items.
2. **Depends on:** **#39, #40, #41 closed**; T16.
3. **Modifies:** console PLANETS tab, journal (already dimension-aware).
4. **New:** `SurfaceTargetResolver` consumer, terrain-patch preview, environmental readout from surface simulation.
5. **Contracts:** `SurfaceTarget` resolution.
6. **Assets/UI:** globe zoom to landing sites.
7. **Tests:** round trip with a moving ship, restart between phases, visual-only planet refused.
8. **Real-client:** away-team walkthrough (25.4).
9. **Acceptance:** the report's planet criteria and #41's handoff contract.
10. **Playable:** only after the dependencies close.

### T18 — Cargo transport and relays (future)

1. **Delivers:** cargo transport and transporter relays (to be specified). 2. **Depends on:** a cargo/inventory
transaction system that does not exist, a relay design and T16. 3–8. **Code, contracts, assets, tests and
verification:** not specified until those dependencies exist; nothing is coded or reserved before then (the sealed
`TransportTarget` hierarchy is extended when the work is approved). 9. **Acceptance:** written with that issue.
10. **Playable:** no.

---

## 22. Requirements traceability matrix (request Part 19)

Requirement IDs are `REQ-nn`; risk IDs are `R-nn` (section 23). Module abbreviations: **M** model, **D** domain, **A** application, **P** persistence, **F** adapter-fabric,
**FC** adapter-fabric-client, **C** client, **VC** adapter-vs-client, **B** bootstrap. "Ext. dep." is an external
dependency or owner decision.

| ID | Requirement (request part) | Plan § | Phase | Owner / location | Tests | Acceptance | Ext. dep. |
|---|---|---|---|---|---|---|---|
| REQ-01 | Repository audit and evidence table (1) | 3 | T0 | this document | — | Table present, verified paths | — |
| REQ-02 | Transporter core (2) | 5.2 | T2 | D `transporter`, F | discovery, demand, heat | 5.2 | — |
| REQ-03 | Pads: departure/arrival, detection, clearance, lighting, rings, collision (2) | 5.3, 14 | T2, T3, T5 | D, F, FC | slot, obstruction, collision live | 5.3 | — |
| REQ-04 | Emitters incl. ceiling (2) | 5.4 | T2 | D, F, FC | pairing, headroom | 5.4 | — |
| REQ-05 | Pattern buffer, no duplicates (2) | 5.5 | T2, T3 | D, P | gating, journal schema scan | 5.5 | — |
| REQ-06 | Transporter Operations Console (2) | 5.6 | T2, T3, T6 | F `bridge`, FC | role/lease | 5.6 | — |
| REQ-07 | Holographic projector/table visible in world (2, 3) | 5.7, 6.1, 6.7 | T2, T6 | F, FC | entitlement | 6.11 captures | — |
| REQ-08 | Transport inhibitor (2, 8) | 5.8, 11 | T2, T11 | D `InhibitorField` | coverage, race | 11.1 | D-12 |
| REQ-09 | Transport beacon (2, 6) | 5.9, 9 | T9 | D, F | registration, depletion | 9 | D-21 |
| REQ-10 | Personal communicator (2, 6) | 5.10, 9 | T9 | D, F, P | pairing, forgery, consent | 9 | D-09 |
| REQ-11 | Personal scrambler (2, 8) | 5.11, 10.5 | T11 | D, F | lock effect | 11.4 counterplay | D-22 |
| REQ-12 | Brig receiver (2, 8) | 5.12, 11.4 | T12 | D, F | field ownership, release | 11.4 | D-13 |
| REQ-13 | IDs, registration, models, textures, icons, Blockbench, states, sounds, power, heat, placement, discovery, creative/crafting, tests for every component (2) | 5.1–5.12 | T2 (+T9/T11/T12 items) | F, art/blockbench | asset completeness, render audit | no placeholder | D-19, D-20 |
| REQ-14 | Physical mode, material-shaded, recognizable (3) | 6.2, 6.4 | T7 | C, FC | encoding, budgets | recognizability review | X-01, D-03 |
| REQ-15 | Technical mode (3) | 6.2, 6.5 | T6 | FC (existing pipeline) | shield faces, path | captures | — |
| REQ-16 | Cutaway mode, decks, rooms, markers (3) | 6.2, 6.5, 7.3 | T8 | C, D | catalog, picking | captures | — |
| REQ-17 | 3D controls: rotate, zoom, pan, double-click focus, deck, rooms, markers, modes, reset, keyboard, accessibility (3) | 6.8 | T6, T8 | C, FC | input tests | live drive | — |
| REQ-18 | Real-world projection for nearby crew; focused view reuses model; no flat-GUI replacement (3) | 6.1, 6.7 | T6 | FC | entitlement | captures | D-06 |
| REQ-19 | Rendering architecture: caching, multi-ship, updates, materials, world/focused, LOD, budgets, depth, Sodium/Iris, fallback (3, 17) | 6.3–6.10, 20 | T6, T7, T14 | C, FC | budgets | matrix | X-01–X-03 |
| REQ-20 | Real-client visual tests proving detail (3) | 6.11 | T7 | verification/ | judge + reviewer | 6.11 | — |
| REQ-21 | Tactical sensor display of known vessels, smooth focus (4) | 7.1 | T6 | FC | — | captures | — |
| REQ-22 | Server-issued landing markers in four colours, no client coordinates (4) | 7.2–7.4 | T8 | D `LandingMarkerService` | colour matrix | 7.4 | — |
| REQ-23 | Landing checks: clearance, floor, shields, inhibitors, atmosphere, topology, equipment, range, sensors, movement, permissions (4) | 7.4 | T3–T11 | A `TransportResolver` | per check | 7.4 | — |
| REQ-24 | Revalidate immediately before relocation (4, 16) | 4.3, 7.4 | T3 | A | race tests | P7 checks | — |
| REQ-25 | Moving/rotating ships, ship-local anchors resolved at commit, velocity, gravity, collision, realistic and extreme speeds (4) | 7.5 | T4 | A, F | speed matrix | 0.5 m | X-05, X-06 |
| REQ-26 | Pad-to-pad same ship (5) | 8 | T3 | all | integration | T3 | — |
| REQ-27 | Pad-to-pad friendly ships (5) | 8 | T4 | all | integration, live | T4 | — |
| REQ-28 | Pad to free location (5) | 8, 7.3 | T8 | D | integration | T8 | — |
| REQ-29 | Ship-to-ship boarding (5, 8) | 11 | T11 | D, A | boarding matrix | T11 | D-12 |
| REQ-30 | Ship-to-station (5) | 8, T15 | T15 | D | station markers | T15 | — |
| REQ-31 | Ship-to-space deployment for suited players (5) | 8, T15 | T15 | D | suit checks | T15 | — |
| REQ-32 | Emergency recall (5, 6) | 9.2 | T9 | D | consent/emergency | T9 | D-09 |
| REQ-33 | Communicator beam-back (5, 6) | 9.3 | T9 | D, F | recall | T9 | — |
| REQ-34 | Operator-initiated remote beam-up (5, 6) | 9.2 | T9 | D | consent prompt | T9 | — |
| REQ-35 | Lumen-assisted transport (5, 14) | 17 | T13 | F `computer` | tool tests, live eval | T13 | — |
| REQ-36 | Multi-passenger synchronized (5) | 19.2 | T4 | A | partial group | T4 | — |
| REQ-37 | Ship-to-planet and back (5, 13) | 16 | T17 | A | round trip | T17 | **#39 #40 #41** |
| REQ-38 | Future cargo and relays (5) | 8, T18 | T18 | — | — | — | cargo system |
| REQ-39 | Pairing, revocation, consent, authentication, UI, recovery for communicators (6) | 9 | T9 | D, P, FC | 9 tests | T9 | — |
| REQ-40 | Emergency extraction cases: space, hull repair, planet, damaged compartments, away teams (6) | 9.2 | T9 (planet: T17) | D | conditions | T9 | #41 |
| REQ-41 | Shield/interference/range/equipment still meaningful for extraction; hostile shields block (6) | 9.3, 12 | T9 | A | blocking | T9 | — |
| REQ-42 | Four personnel sensing levels (7) | 10.2 | T10 | D `PersonnelSensing` | per level | T10 | D-08 |
| REQ-43 | Life-sign markers from measured info; lost tracking in shielded/jammed/protected compartments (7) | 10.3 | T10 | D, FC | loss rules | T10 | — |
| REQ-44 | Identities only when legitimately known (7) | 10.6 | T10 | D | identity rules | T10 | D-10 |
| REQ-45 | `CREW_COUNT`/`INTERNAL_LAYOUT` investigated, truth sources (7) | 3.1 A9/A12, 10.1, 10.4 | T10 | D `sensor` | disclosure test | no wallhack | ADR-T4 |
| REQ-46 | No wallhack (7) | 10.7, 6.6 | T7, T10 | D, A | anti-wallhack tests | 10.7 | — |
| REQ-47 | Hostile boarding conditions; no console/block/ownership rights (8) | 11.1–11.3 | T11 | D, `match` | rights tests | T11 | #398 separate |
| REQ-48 | Involuntary transport: separate type, per-mode config, off by default and in alpha (8) | 11.4 | T12 | D, A | default-off | T12 | D-11 |
| REQ-49 | Involuntary destinations: brig, safe exterior, vacuum only when enabled (8) | 11.4 | T12 | D | destination rules | T12 | D-13 |
| REQ-50 | Counterplay list (8) | 11.4, 11.6 | T11, T12 | D | each aborts | T12 | — |
| REQ-51 | Involuntary timing ≥3.2 s default, never <2.4 s, no 1.6 s contradiction (8) | 4.5, 11.4 | T12 | M `TransportTimingProfile` | floor tests | live timing | — |
| REQ-52 | Transporter applies no damage (8) | 11.4 | T12 | A | no damage source | T12 | — |
| REQ-53 | Balancing, authentication, restrictions, tests, recovery for involuntary (8) | 11.4 | T12 | D, A | 11.4 tests | T12 | D-13 |
| REQ-54 | Crossed shield regions, authoritative geometry, source/destination/intervening (9) | 12.1 | T4 | M `TransportPath`, D | golden + integration | T4 | — |
| REQ-55 | Friendly windows as real shield state, authorized by that ship, no hostile exploit (9) | 12.3 | T4 | D `shield` | window tests | T4 | D-07 |
| REQ-56 | Polarization, cloak, camouflage, EWAR, breach fields, inhibitors, shield restoration (9) | 12.4 | T4, T10, T11 | D | per defense | T11 | D-18 |
| REQ-57 | Real power: idle, targeting, charging, operation energy, passengers/difficulty (10) | 13.1 | T2, T3 | M, D | demand tests | T3 | D-17 |
| REQ-58 | Heat, cooldowns (10) | 13.2 | T2, T3 | M, D | heat trip | T3 | D-17 |
| REQ-59 | Damage reduces/disables (10) | 13.3 | T2 | D | degraded tests | T2 | — |
| REQ-60 | Capital redundancy (10) | 13.4, 18.3 | T3 | B, D | two buffers | T3 | R-12 |
| REQ-61 | Discovery rules, fault codes, diagnostics, engineering controls (10) | 4.6, 13.5 | T2 | D, F, diagnostics | inspector | T2 | — |
| REQ-62 | Six-stage ~3 s cinematic with exact ticks (11) | 14.2 | T5 | FC | effect state tests | 14.8 | — |
| REQ-63 | Character, armour, item dissolve; first/third person; observers; sync; accessibility; GPU; fallback; real-client tests; no fake entities (11) | 14.3–14.8 | T5 | FC, VC | 14.8 judge | 14.8 | X-08, X-09 |
| REQ-64 | Original layered sounds for 15 events (12) | 15.1 | T5, T9, T11, T12 | M `audio`, FC, scripts | sound gate | 15.3 | — |
| REQ-65 | Spatial, synced, attenuated; subtitles; registrations; asset verification; listening tests (12) | 15.2, 15.3 | T5 | FC, B test | completeness test | 15.3 | owner session |
| REQ-66 | Planet globe; only real data; blocked if no surface (13) | 16 | T6 (display), T17 | FC | refused visual-only | T17 | #39 #40 #41 |
| REQ-67 | Manual, self, communicator, Lumen operation for solo players (14) | 17 | T3, T9, T13 | D, F | 17.3 | T13 | — |
| REQ-68 | Endeavour fit-out (15) | 18.1 | T3 | B `EndeavourHull` | fit test | 18.6–18.8 | — |
| REQ-69 | Strake fit-out (15) | 18.2 | T3 | B `StrakeHull` | fit test | 18.6–18.8 | — |
| REQ-70 | Bastion fit-out (15) | 18.3 | T3 | B `BastionHull` | fit test | 18.6–18.8 | — |
| REQ-71 | Placement tables, orientation, power, clearance, walkability, atmosphere, generator changes, migration, tests, screenshots, ship-to-ship (15) | 18.4–18.8 | T3, T4 | B | 18.6 | 18.7, 18.8 | — |
| REQ-72 | Only three ships (15) | 2.3, 18 | T3 | B | snapshot tests prove no other hull changed | — | — |
| REQ-73 | Server state machine, validated ids, tick phases, P7/P8 (16) | 4.3, 4.4, 19.1 | T1, T3 | A | stage tests | T3 | — |
| REQ-74 | At most once per actor (16) | 19.2 | T3 | A | fault injection | 19.6 | — |
| REQ-75 | Journal, recovery, lifecycle; proven by fault injection (16) | 19.3–19.6 | T3 | A, P | 19.6 | live kill -KILL | D-16, X-07, X-12, X-13 |
| REQ-76 | Performance and compatibility budgets, labelled proposed (17) | 20 | T14 | all | load measure | 20.1 | — |
| REQ-77 | Phased roadmap with 10 attributes (18) | 21 | — | this document | — | — | — |
| REQ-78 | Traceability, risks, diagram, test matrix, walkthroughs, decisions, experiments, milestones (19) | 22–28 | — | this document | — | — | — |
| REQ-79 | Planning-only delivery, checks, review pass, PR to develop (20) | 29 | — | this document | — | — | owner's later instruction: two review agents |

---

## 23. Risk register

| ID | Risk | Likelihood | Impact | Mitigation | Owner phase |
|---|---|---|---|---|---|
| R-01 | Physical-mode sprite-wrap shader does not work with Sodium or is too slow | Medium | High (the headline feature) | X-01 early (T6 spike); fallback per-cell textured quads at LOD 1; alternative B (X-02) for own ships only | T6/T7 |
| R-02 | A recognizable hostile hologram needs disclosure the owner rejects | Medium | Medium | D-03/D-04 decided in T0; Physical mode then degrades honestly to the tier's shell | T0 |
| R-03 | Arrival on a fast ship looks wrong on the client (lag) | Medium | Medium | X-05; materialize hides the first 8 ticks; control lock | T4 |
| R-04 | Crash between relocation and player save un-transports the player | High (by design) | Low | D-16; optional targeted save (X-13) | T3 |
| R-05 | VS restores a saved-aboard player in empty space after a crash | Unknown | High | X-07 for boarding in general; if it fails, a separate ship-relative player persistence issue | T3 |
| R-06 | Hologram or markers leak hostile interiors or positions | Medium | High (PvP fairness) | Server-side disclosure filtering, anti-wallhack tests, interior-pixel check | T7, T10 |
| R-07 | Involuntary transport is abusive | Medium | High | Off by default, Captain authorization, warning floor in code, immunity, rate limits, counterplay | T12 |
| R-08 | Fit-out shifts mass/centroid, volumes or snapshots and breaks existing tests | High | Low | Deliberate fingerprint updates with reasons; flight and centroid tests rerun; blocks are few | T3 |
| R-09 | The Endeavour's pad and conduits sit in her belly skin; a belly hit breaches the room | Medium | Low | Same as her existing deck conduits; documented; Damage Control can repair | T3 |
| R-10 | Journal I/O stalls the tick | Low | High | Async writer; never fsync on the server thread; X-12 on the SSD host | T3 |
| R-11 | Iris shader packs break the dissolve | High | Medium | Alpha-fade fallback, tested | T5 |
| R-12 | The Bastion has one installation; "redundant independent installations" are only partly met in v1 | Certain | Low | Two buffers now; a second Bastion room is a follow-up decision (D-02) | T3 |
| R-13 | Shield windows become an exploit for enemy weapons fire timing | Medium | Medium | Windows ≤ 200 ticks, visible on both sides' consoles when disclosed, crew decision | T4 |
| R-14 | Marker generation cost on capital hulls | Medium | Medium | Probe budget, per-compartment caps, change-driven rebuilds | T8 |
| R-15 | Multiplayer VS desync during cross-ship hops | Low | High | Two-client smokes check ADR-0145/0146 symptoms | T4 |
| R-16 | Audio fatigue or confusion with combat cues | Medium | Low | Distinct intervals, budgets, owner listening session | T5 |
| R-17 | Planet dependencies never land | Medium | Medium | T17 blocked honestly; everything else independent | T17 |
| R-18 | Scope size: 19 phases across many systems | High | Medium | M1 after T5 and M2 after T8 give playable value early; each phase independently shippable | all |
| R-19 | Lumen tool misuse (beaming crew without consent) | Low | Medium | Same consent rules; no involuntary tool | T13 |
| R-20 | Pattern-buffer "journal" mistaken for item or player storage by future contributors | Low | High | Schema test forbids player data; ADR-T2 states it | T3 |

---

## 24. Complete test matrix

| Area | Unit (model) | Domain / integration (in-process, fake adapter) | Dedicated-server live | Real client | Benchmarks |
|---|---|---|---|---|---|
| State machine and timing | `TransportStageTest`, `TransportTimingProfileTest` | `TransporterSameShipIntegrationTest` | same-ship smoke | — | — |
| Coordinates and frames | `TransportPathTest` golden (rotations, large coords) | `TransporterMovingShipTest` | moving-ship smoke | moving-ship smoke (2 clients) | — |
| Shields and windows | path goldens | `ShieldPathIntegrationTest`, `TransportWindowTest` | ship-to-ship smoke | Tactical "WINDOW" capture | — |
| Power and heat | `TransporterPowerHeatMathTest` | demand/serve/trip tests | inspect readouts | Engineering page capture | load measure |
| Equipment | discovery tests | binding, degraded | — | block render audit, asset captures | — |
| Fit-outs | — | 18.6 fit tests, existing hull suites | same-ship smoke on each ship | fit-out captures | — |
| Recovery | journal codec | `TransportRecoveryTest` (fault injection) | crash-recovery smoke (`kill -KILL`) | — | journal latency (X-12) |
| Multiplayer | — | `MultiPassengerTest` | ship-to-ship smoke | two-client effects | — |
| Hologram | camera, picking, encodings | cache, entitlement | — | hologram captures, recognizability review | frame-time p50/p95 |
| Markers | candidate rules | `LandingMarkerServiceTest`, races | — | cutaway captures | probe budget |
| Animation | — | effect state from stage events | — | beam capture judge (vanilla, Sodium, Iris) | frame-time |
| Audio | cue profile | — | — | audio capture timing | voice counts |
| Communicators | registry codec | pairing/consent tests | recall smoke | overlay capture | — |
| Sensing | disclosure rows | `PersonnelSensingDisclosureTest` | — | two-client hologram tracks | packet sizes |
| Boarding/inhibitors | coverage predicate | boarding matrix, rights | boarding smoke | alerts capture | — |
| Involuntary | floor tests | counterplay, immunity, no damage | involuntary smoke | warning timing (client timestamps) | — |
| Lumen | tool schemas | `TransporterLumenIntegrationTest` | — | lumen-live beat | — |
| Station/space | — | world sites, suits | station smoke | — | — |
| Compatibility | — | — | — | renderer matrix | per renderer |
| Gates | — | — | `gate-failure-experiments.sh` seeded defects (double relocation; marker in inhibited room) | — | — |

---

## 25. End-to-end gameplay walkthroughs

### 25.1 M1: Endeavour to a moving Strake (the owner's end goal, solo)

1. `/voidcraftdev space go`, then `/voidcraftdev ship spawn endeavour` and `/voidcraftdev ship spawn strake <x y z>`
   about 150 m to port (inside the Endeavour's PROPOSED 256 m LIGHT range); `/voidcraftdev helm <strake> throttle 30`
   puts her under way across the Endeavour's bow.
2. Walk aboard the Endeavour through the starboard airlock and forward through midships to the port-forward
   transporter alcove.
3. The console's projection idles above it: the Endeavour in Technical mode, turning slowly (T5).
4. Right-click the console: the T3 console screen opens. SHIPS lists the USS Strake by name (friendly by section 2.4).
   Select her: her two pads are listed with their state. (From T6 the focused view and the eased 3D focus replace this
   list view; from T7 she is drawn in Physical mode.)
5. Click PAD 1 and LOCK. The reticle tracks her as she moves; the capacitor pre-charges; the solution panel reads
   range 150 m and the shield path: for example Endeavour PORT exit and Strake STARBOARD entry, both raised. In the sandbox the
   D-07 per-ship toggle (default ON outside matches) auto-approves same-side transport windows, so a window opens on
   each of those two faces for this operation; the panel turns GREEN. (In a match, Tactical on each ship approves its
   own window instead.)
6. Press ENERGIZE SELF and step onto the pad within 5 s. Pads chase, the emitter ignites, ribbons rise, the player's
   model, armour and held item dissolve; at tick 32 the server relocates them; on the Strake, still moving at 30 m/s,
   pad 1 materializes them; at tick 40 they can walk; both windows close.
7. Had the Strake drifted beyond about 180 m before ENERGIZE, the lock would have fallen below stable and ENERGIZE
   would have been withdrawn; had she passed 256 m during the charge, the P7 check would have refused
   (`OUT_OF_RANGE`) with a de-energize and nobody would have moved.

### 25.2 Boarding raid (T11)

The Bastion and a hostile Strake fight. The Bastion's phasers collapse the Strake's STARBOARD region. Science holds a
DEEP scan; after 10 s with a transporter scan lock, two starboard compartments are disclosed, with three GREEN
markers. Four crew stand on the Bastion's pads; the operator locks a corridor marker; the path crosses only the
collapsed region: ENERGIZE. The Strake's crew hear "INTRUDER ALERT — MAIN HALL, STARBOARD" (their own ship knows
her interior). Boarders materialize; they cannot open her consoles (`NOT_CREW`). The Strake's crew restore the
region: the next wave is refused `SHIELD_BLOCKED_DESTINATION`; the boarders already aboard stay.

### 25.3 Emergency recall (T9)

An engineer repairs the Endeavour's hull in vacuum; their suit O₂ falls below 25%. The communicator's emergency
consent is on: Lumen (or the operator) presses EMERGENCY EXTRACT; the EMERGENCY profile runs with amber pulses; the
engineer materializes on the pad while the ship turns. If the ship were inside a hostile inhibited zone, the recall
would be refused with the reason, and they would have to move.

### 25.4 Planetary away team (T17, blocked)

Exactly the report's section 29 once #39–#41 deliver a real surface; until then the PLANETS tab shows the globe and
"SURFACE UNAVAILABLE".

### 25.5 Failure avoided (T4)

A cruiser rolls during the charge; at tick 32 the P7 recomputation finds the destination now behind a raised
region: `SHIELD_RESTORED`, the de-energize plays, nobody moves, the pad returns to idle, heat is still added.

---

## 26. Decisions requiring the owner's approval

Each has a recommendation; T0 records the answers in the ADRs.

| ID | Decision | Options | Recommendation |
|---|---|---|---|
| D-01 | Approve this plan's scope, phase order and milestones | — | Approve |
| D-02 | Capital redundancy for the Bastion in v1 | (a) one installation + two buffers; (b) add a second room | (a) now, (b) as a later Bastion issue |
| D-03 | Hostile contact fidelity in Physical mode | (a) ADR-0134 shell only (≤32 cells); (b) appearance shell up to 64 at BETTER / 256 at DEEP with material ids; (c) full client blocks | (b) |
| D-04 | Disclose contact orientation | (a) never (ADR-0134 D6); (b) at DEEP with a held lock | (b) |
| D-05 | Who counts as "allied" for full-fidelity holograms, interiors and friendly transports | (a) `TransportAffiliation` of section 2.4 only; (b) (a) plus any contact the sensors classify IFF FRIENDLY | (a) |
| D-06 | What an enemy standing at your console's projection sees | (a) nothing; (b) own ship, Technical, no markers | (b) |
| D-07 | Friendly shield windows | (a) per-region window approved by Tactical/Captain; (b) auto-approved for same-side transports by ship policy; (c) manual region shutdown only | (a) with (b) as a per-ship toggle, default ON in sandbox, OFF in matches |
| D-08 | Personnel sensing thresholds (10.2) | as proposed or stricter | as proposed, tuned in playtest |
| D-09 | Emergency consent default for own crew | ON / OFF | ON |
| D-10 | Identification of hostile individuals | (a) never; (b) after a held L4 lock | (a) for v1 |
| D-11 | Involuntary transport existence | (a) build it, off by default (request); (b) do not build (report) | (a), forced off in Fleet Battle alpha and casual defaults |
| D-12 | Boarding defaults | per mode: sandbox `ON`, Fleet Battle `OFF` until playtested, `OPPOSING_SIDES` otherwise | as stated; reactor rooms `no_transport` |
| D-13 | Involuntary parameters | warning 64 ticks (floor 48 fixed), Captain authorization, immunity 60 s, brig detention 60 s, vacuum destination off | as stated |
| D-14 | Lock thresholds | 0.75 / 0.60 | as stated, tuned in playtest |
| D-15 | Damage during charge | (a) no abort; (b) abort on any damage | (a): vulnerability stays, but no abort (no free escape button); a death aborts |
| D-16 | Recovery policy | (a) never replay (19.4); (b) roll forward on restart | (a), plus measure a targeted player save (X-13) |
| D-17 | Power/heat values and coolant coupling | as proposed; couple to reactor coolant or not | as proposed, no coupling in v1 |
| D-18 | Transport from inside one's own cloak | refuse / controlled decloak / allow | refuse in v1 |
| D-19 | Texture density for new blocks | 16×16 vs 32×32 | 32×32 (bridge-kit density) |
| D-20 | Survival recipes for ship transporter blocks | creative-only (as nearly every ship component today) / recipes | creative-only until survival progression defines component crafting |
| D-21 | Off-ship (world) installations and beacons | allow / ships only | beacons yes, installations ships only in v1 |
| D-22 | Scrambler slot | off-hand only / belt via a curios-like slot (none exists) | off-hand only (no new slot system) |
| D-24 | Grant the new `TRANSPORTER` domain to the single-seat Conn role (`StationPermissions` lists Conn's domains by decision) | grant / do not grant | Grant, as ADR-0147 and ADR-0148 did for AUTOMATION and DEFENSE; no single-seat ship is fitted in this scope |
| D-23 | Cross-dimension transport before planets | (a) none before T17; (b) communicator recall between the overworld and `voidcraft:space`, with range measured from the home ship to the holder's position mapped by the space dimension's existing arrival rule (`/voidcraftdev space go`) and a fixed cap | (a); revisit with #39's frames |

The request asked for "exactly ONE" review agent; during this planning session the owner then instructed that no
subagents be used until the very end and that **two** code-review agents were allowed there, followed by fixes,
before the PR into `develop`. Two were run (section 29.3).

---

## 27. Unresolved experiments

| ID | Question | How | Phase |
|---|---|---|---|
| X-01 | Does sprite-bounded UV wrapping with a custom vertex format work (vanilla, Sodium) and how fast is it? | A spike shader on the MSD hologram data path, the Endeavour, frame-time p95 | T6 (before T7) |
| X-02 | Can compiled VS ship sections be redrawn as a miniature under vanilla/Sodium? | Spike in adapter-vs-client, own ship only | T6 |
| X-03 | Real hologram budgets (frame time, GPU memory, upload) per ship class | Capture harness | T6/T7 |
| X-04 | Appearance shell bytes for the Bastion at DEEP | Server encoder + packet witness | T7 |
| X-05 | Client view of an arrival on a ship at 30/100/250 m/s | Two-client capture with ship transforms logged | T4 |
| X-06 | Whether to set player delta movement to the point velocity before `CrewGravityHook.placed` | A/B in the moving-ship smoke | T4 |
| X-07 | What a player saved aboard a moving VS ship sees after a crash where the ship's saved pose differs | `kill -KILL` after a player save but before a ship save, ordinary boarding and transport | T3 |
| X-08 | Dissolve via `RenderType` remapping covers all vanilla player layers (armour trims, elytra, cape, glint) | Real-client capture of a fully dressed player | T5 |
| X-09 | Iris fallback visuals and no ghost after commit | Matrix run | T5 |
| X-10 | Effect frame cost at 1/4/16 transports | Capture | T5/T14 |
| X-11 | Marker probe budget on the Bastion (all decks) | In-process measure | T8 |
| X-12 | Durable journal write latency on the **SSD** reference server (ADR-0003's 23–35 ms was measured on the former spinning disk) | `dd oflag=dsync` and the writer's own timing | T3 |
| X-13 | Cost of a targeted player-data save right after commit | Measure on the reference server | T3 |
| X-14 | Interaction of artificial gravity hand-off with a ship rolling past 90° during arrival | Moving-ship smoke with a roll | T4 |

---

## 28. First playable milestone, version scoping and completion criteria

### 28.1 M1 — first playable (end of T5)

A player can spawn an Endeavour, Strake or Bastion, walk into its real transporter room, open the console, select
another real (moving) ship of their side, lock one of its pads, energize (alone, with self-energize), watch and hear
the full 3-second sequence with their own character dissolving and materializing, and arrive on that moving ship's
pad exactly once; shields, range, power, heat and damage all matter; crash recovery is proven. The hologram is the
existing family-mesh model in Technical mode above the console.

### 28.2 M2 (end of T8)

Adds the high-fidelity Physical mode, the full in-world projection and focused view with every control, Cutaway,
and transports to free landing markers inside own and allied ships.

### 28.3 What ships in the first version vs later

| First version (T0–T8, M2) | Later (T9–T16) | Blocked / future |
|---|---|---|
| Core, pads, emitters, pattern buffers, console, projector table | Communicators, beacons, recall, remote beam-up, emergency extraction (T9) | Planetary transport (T17: #39, #40, #41) |
| Same-ship, ship-to-ship, multi-passenger, self-energize, free-location (own/allied) | Personnel sensing (T10), boarding/inhibitors/scramblers (T11), involuntary/brig (T12), Lumen (T13), stations and space deployment (T15) | Cargo and relays (T18) |
| Three-mode hologram, cinematic AV v1 | Performance hardening (T14), production gate (T16) | — |

Every block and item is registered only in the phase that gives it its function (section 5.1).

### 28.4 Full-feature completion criteria (T16)

1. Every row of section 22 except REQ-37, REQ-38 and the planetary parts of REQ-40 and REQ-66 is delivered with its tests and acceptance evidence.
2. All live smokes in section 24 pass on the final commit on a dedicated server with two real clients (four where
   specified), and the renderer matrix passes or records each fallback.
3. Every PROPOSED number is replaced by a measured value or a recorded miss.
4. Crash recovery proven at every fault point; no duplication observed in any run.
5. No contact interior or undisclosed personnel position ever reaches a client (anti-wallhack tests and capture
   checks).
6. Docs complete (players, operators, admins, dev commands), README and AGENTS pointers updated.
7. Owner listening session and visual review recorded.

---

## 29. How this plan was verified, and its review record

### 29.1 What was checked

- Every class, path and line number in section 3 and the fit-out sections was opened on commit `cb55fae1`.
- The three fit-outs' coordinates come from dumping the real blueprints (18.0); the facing convention was checked
  in `BlockFacing.java` (`WEST(−1, 0, 0)`, `EAST(1, 0, 0)`, `NORTH(0, 0, −1)`, `SOUTH(0, 0, 1)`).
- Issues #39, #41 and #398 were read on GitHub (open); #40 is cited from `VISION.md` (Phase 13, unchecked).
- The supplied report was read in full; its second upload was byte-identical to the first.
- `./gradlew checkFormat` was run on this document (the repository's Markdown rules: UTF-8, no trailing whitespace,
  final newline).

### 29.2 Review record

See section 29.3.

### 29.3 Review record (2026-11-05)

Two independent review agents of the same model family ran at the end of the planning task, with deliberately
different briefs (AGENTS.md's review bar), both read-only:

- **Completeness and consistency** against the request and the report: 23 findings (3 blockers, 12 major,
  8 minor). All were confirmed and fixed. Among them: voluntary transports now require each passenger's consent
  (4.5a); the Endeavour, which has one pad, proves her transports ship-to-ship in T4; the smoke distances sit inside
  the effective ranges; there is one canonical tick table, journal deadline and power rule; "side" is defined by
  `TransportAffiliation` (2.4); every block and item is registered in its logic phase; contracts are added by their
  consuming phase; a per-component attribute matrix (5.13); distant-ship load holds; D-23; a power headroom table
  (18.3a); lifecycle tests; and ID and reference fixes.
- **Factual accuracy** against the code, including a re-dump of all three hulls: 14 findings (1 blocker, 2 major,
  11 minor). All were confirmed against the code and fixed. The blocker was three placements that the module rules
  in `verification/issue-2-architecture/rules/module-rules.txt` forbid; it is resolved by the `TransportArrivals`
  callback installed by bootstrap, a domain `OccupancyPort`, and declaring `TransportJournalPort` in domain. The
  major findings were the Bastion router's real behaviour, now with the room's air and lights walled off from
  routing, and the Captain's and Conn's real shield domains (D-24). The reviewer verified correct: every evidence
  path, the hologram pipeline claims, every fit-out cell on all three ships, the facing convention, and the plants'
  power figures.

After the fixes, the document was rechecked: every class it presents as existing was found in the code, every path
it cites resolves or is marked as a proposed new file, and `./gradlew checkFormat` reports no findings.
