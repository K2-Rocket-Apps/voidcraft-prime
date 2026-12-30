# Targeting, scanning and sensors: a plan

| | |
|---|---|
| **Status** | Approved for building (owner, 2026-12-26: "build it all"). Phase 0 is measured. Phase 1 was replaced by what Phase 0 found (section 0), and its replacement is built (ADR-0095 Amendment 1). |
| **Revision** | 8 (2026-12-26): Phase 0's measurements, 3.3 refuted, the ORBIT standoff measured to the silhouette. Revisions 1 to 7 are in Appendix A. |
| **Owner's request** | Better ship targeting, scanning and sensors, built on the systems that exist, inside the game's rules. Where the owner has asked for a rule to change, the change is named (section 12). |
| **Trigger** | An Endeavour on ENGAGE ALL circles an uncrewed USS Cosco, fires everything, "shoots around the hull and never gets to the other parts of it". |
| **Build rule** | Strict test-driven development, every phase (section 10.1). |
| **Owner decisions** | Answered and open questions are in section 9. Open ones have a default the plan follows until answered. |

## 0. What Phase 0 measured (revision 8)

Revision 8 records what Phase 0's harness, `CoscoDuelIntegrationTest` (`./gradlew capitalScenarioTest`), measured
before anything in Phase 1 was kept. The setup is an uncrewed Cosco: anchored, her shields lowered and Return Fire
off. One Endeavour runs ENGAGE ALL against her for 150 s.

**3.3 did not help.** Holding every mount's aim on the first hull hit was built and measured. In the table, each
cell gives cells damaged / blocks removed (/ components struck). The circle start and arc are in degrees.

| Run | Aim laid on the centre (today) | Aim held on the hull (3.3) |
|---|---|---|
| ORBIT flown, shields up or down | 0 | 0 |
| Carried round 180 to 90 | 165 / 115 / 3 | 132 / 99 / 0 |
| Held at 180 | 4 / 3 | 0 / 0 |
| Held at 90 | 33 / 10 | 0 / 0 |
| Held at 135 | 106 / 32 | 64 / 11 |
| Carried round 135 to 45 | 181 / 104 / 1 | 164 / 100 / 1 |

Shots from new angles at a held point graze the cells beside it, and a fixed beam bears only along her bow, so the
aim point decides little. 3.3 and the parts of Phase 1 built on it are set aside. Its code is not merged.

**The circle was the cause.** ADR-0095's ORBIT stands off the Cosco's box, and the box is mostly empty space. The
Endeavour circled 85 to 190 m from the nearest plating, beyond her beam's 128 m reach, and hit nothing. Carried 60
m off the plating at her height, the same weapons cut over 100 blocks and struck her systems.

**What replaced Phase 1.** Where the seat holds the target's silhouette (ADR-0134, `BETTER` or `DEEP`), the circle
is measured to the silhouette's plating at her height
([ADR-0095 Amendment 1](../../decisions/0095-standoffs-measured-hull-to-hull.md)). It uses knowledge the seat already
holds, and changes no rule. Measured with ENGAGE ALL flown and nothing scripted: 0 blocks with the circle round the
box, and 27 blocks with 1 component struck round the silhouette. A narrower clearance came closer and cut more (108
blocks), but gave her no look-ahead along the circle. Sections 3 to 8 stand as written for later
phases, but any part that assumed 3.3 must be measured again before it is built.

## Summary

**Why the Endeavour cannot hurt the Cosco.** Every gun aims at the Cosco's centre of mass. Circling moves where each
shot lands, while capital armour needs 14 to 48 hits on the **same** block to break. The subsystem targeting that
exists is used by no weapon, and on a ship that big a deep scan names 16 arbitrary parts out of 41,293 (section 1).

**What the plan delivers:**

1. **The fix.** The aim is held on one point of the target's own hull, so every shot from every angle lands on the
   same blocks and cuts through (3.3, Phase 1).
2. **Targeting by the crew.** Tactical aims at hull areas, systems (weapons, shields, engines, power, sensors), single
   components, whole power networks or the whole ship. The picked blocks light up on the hologram and everything else
   stays dark (3.1 to 3.8).
3. **Disable or destroy.** For every target the gunner picks how far to go: until it can't do anything, or until it
   is gone (3.8.5).
4. **Tactical sees everything; Science runs the sensors.** Tactical is told every deep-scan fact and can shoot at any
   of it. Science decides what the sensors look at, sees through decoys, and explores (3.9).
5. **Scanning big ships region by region,** most important parts first, until every part is known, with the depth shown
   (4).
6. **ENGAGE ALL fights like a crew:** it aims at weapons, engines and power, and moves its aim when shots stop landing
   (5).
7. **Capital holograms** detailed enough to pick a block on a million-block ship (7).
8. **Six new space sensors,** each in all five classes, each class adding a capability: warp scanner, close-up planet
   scanner, far planet scanner, solar system scanner, space sensor (anomalies) and long-range ship scanner (8.4 to
   8.11).
9. **Warp factors 1 to 9, and the warp chase:** read a ship's warp field, slipstream into her bubble, and fight her
   there or where she comes out (8.5, 8.15).
10. **Science's map,** zooming from the ship out to the galaxy, unlocked level by level by the sensors fitted (8.16).
11. **All five Endeavours fitted** with the new sensors (8.17).

**What it costs.** Fourteen phases (section 10), each one issue and one pull request, each built test first. Every
change to an accepted rule is listed in one place (section 12), and the work that every phase shares (saving, wire
versions, Lumen, assets, operators' switches, matches) is in section 13. Risks are in section 14 and what the plan does
not do is in section 15.

## Terms used

| Term | Meaning here |
|---|---|
| **Seat** | One player (or one automation) at one console. Knowledge belongs to a seat (ADR-0039 D10). |
| **Tier** | How much a sensor has earned on a contact: BASIC (it is there), BETTER (where, what kind, friend or foe), DEEP (its parts, power and crew) (ADR-0031). |
| **Analysis** | A deep scan's result: a snapshot of a ship's parts at the moment it was taken. It ages; nothing updates it live (ADR-0039 D6). |
| **Region** | One sixth of a hull: front, middle or back, each upper and lower (3.2). |
| **Target set** | What the guns may hit on one ship: picked parts, whole systems, power networks, areas or the whole ship (3.8). |
| **Stop point** | DISABLE (until it can't do anything) or DESTROY (until it is gone) (3.8.5). |
| **Class** | A part's size: light, standard, capital, supercapital, strategic (ADR-0070, ADR-0174; 8.11). |
| **Bubble, slot** | A ship in warp sits in a sealed slot in subspace, inside her warp bubble (ADR-0171 D1). |
| **Owner decision Qn** | A question in section 9. |

## Read before writing this

ADR-0031 (knowledge and disclosure), ADR-0039 (sensors, scan progression, subsystem targeting), ADR-0040/0041 (locks,
decoys, jamming), ADR-0054 and ADR-0070 (armour), ADR-0071 (banks), ADR-0087, 0093, 0096, 0100, 0106 (ENGAGE ALL,
PURSUE, return fire), ADR-0095 (hull boxes and standoffs), ADR-0109 (space content), ADR-0121 (combat status),
ADR-0132 (Captain claims), ADR-0134 (hull silhouette), ADR-0135 (Tactical v3), ADR-0148 (stealth), ADR-0152
Amendment 19 and ADR-0154/0155 (appearance shells, personnel sensing), ADR-0169 (navigation), ADR-0171 (warp),
ADR-0174 (five classes), ADR-0180 (environment), `docs/uss-cosco.md`, `docs/tactical-console.md`,
`docs/component-classes.md`, `docs/warp.md`, `docs/navigation.md`, and the code named below.

Every phase is meant to become its own GitHub issue with the full issue contract (`AGENTS.md`).

---

## 1. Why the Endeavour cannot hurt the Cosco today

The behaviour has five causes. Each comes from the code as it stands, not from a bug in one place.

### 1.1 Every gun aims at the Cosco's centre of mass

`SeatAim.solved` (`voidcraft-domain/.../firecontrol/SeatAim.java`) builds every target from
`TargetSolution.aimPoint()`. That point is the contact's believed position, which is the ship's frame anchor: her
centre of mass. For the Cosco that is hull-relative (−0.1, 101.4, 120.8), under the saucer (`docs/uss-cosco.md`).
`WeaponBankPlanner.Aim.pointFor` lays a mount on that point whenever it bears and reaches. ADR-0095 D7's hull-box
fallback is used only when it does not. Against a 266 × 156 × 523 hull, the centre nearly always bears and reaches,
so every mount fires along the line from its muzzle to her centre of mass. `WeaponRaycast` stops at the first solid
cell on that line, which is her outer skin.

### 1.2 Circling moves the point of impact every shot

ENGAGE ALL flies ORBIT (ADR-0093 D2): a rounded oblong round the target's box (ADR-0095 D3), at a fixed height
(ADR-0095 D4: the target's believed height, her centre of mass). The line from the Endeavour to the Cosco's centre
therefore meets the skin in one horizontal band at that height. Where it meets the skin moves as she circles, so
consecutive shots land on different cells. The dorsal saucer, the secondary hull and the nacelles, above and below
the band, are never hit at all.

### 1.3 One shot cannot get through, and the next shot lands somewhere else

The Cosco's shell is `capital_hull_plate` (armour class 20, destroy cost 212) over `capital_armor` (integrity 96,
toughness 24, armour class 64, destroy cost 2,368) everywhere (ADR-0070 D6; `CoscoHull`). By `PenetrationMath`
(ADR-0020, ADR-0054):

| Endeavour weapon (her class) | Shot | Skin cell | Capital armour cell behind it |
|---|---:|---|---|
| Light phaser array (×2, one each beam) | 120 | 2 shots | (120 − 64) / 24 = 2 integrity a shot: **48 shots** a cell |
| Standard beam turret (bow) | 250 | 1 shot; the 38 left bounces off the armour | (250 − 64) / 24 = 7 a shot: **14 shots** a cell (`CoscoHull`'s own comment) |
| Standard torpedo | 2,000, radius 4 | cut | ADR-0070 D6: no standard torpedo cuts a fresh capital armour cell in one hit |

A cell that survives keeps its damage. So the armour is breached only by many hits on the same cell. The beam fires
once a second (cycle 20). When the hits move a cell or more each second, no cell ever gets its 14. The ship spends
her whole capacitor chipping one ring of armour. Her shots never reach the decks, the plants or the guns.

### 1.4 If the Cosco's shields are up, circling also spreads the load over her six faces

Damage meets the shield face that the shot crosses (ADR-0013, ADR-0021). A circling attacker crosses a new face every
quarter turn, and each face she leaves recharges. The Cosco has at least four capital emitters on every face
(`CoscoShieldsTest`). Whether her shields were raised in the owner's run is not known. Phase 0 measures both cases.

### 1.5 Subsystem targeting exists, but no weapon uses it, and it cannot see a big ship

ADR-0039 D6–D8 built "subsystem 3 of contact 7": a server-side join from a disclosed index to a component. Three
gaps keep it from mattering:

- **No weapon reads it.** `TargetSolution.subsystem()` is read by `ScienceProjector` and nothing else. Aiming at a
  subsystem changes only the solution's quality (a stale analysis costs quality). Every shot still goes to the
  centre of mass.
- **Nothing sends it.** The Tactical console and the seat send `TargetSelectionPayload(token, OptionalInt.empty())`.
  Only Lumen's `weapons_designate` tool can carry a `subsystem_index`. ENGAGE ALL designates with
  `OptionalInt.empty()` (`EngageAllAutomation`, line ~1095).
- **A deep scan of a big ship resolves an arbitrary sixteen.** `ComponentTruthContributor.resolvedWindow` reads the
  first 64 records the registry returns (`DEFAULT_SCAN_LIMIT`), sorts them by key, and keeps 16 (`SUBSYSTEM_INVENTORY`'s
  cap). The Cosco has 41,293 components, and 35,795 of them are conduit, which classifies as `POWER`. Her analysis is
  therefore sixteen low-keyed components, most likely conduit, from wherever her keys started. `WEAPON_MOUNT_CELLS` is
  the first 8 of her mounts by key (she carries 114: 95 phaser arrays, 4 beams, a spinal mount and 14 tubes).
  `STRUCTURAL_WEAKNESS` is chosen only from those same sixteen. So a Tactical officer who has done everything right
  still cannot name her reactor, her shield generators or most of her guns.

A sixth point limits the fix. The Endeavour's survey array, the only instrument that can produce an analysis, faces
her bow (`EndeavourHull`, `BlockFacing.SOUTH`, a 70° cone). When ENGAGE ALL's doctrine holds the target off her beam,
the target is outside that cone, and she never earns `DEEP` on it while she fights. Phase 0 checks which aspect the
doctrine picks against the Cosco.

### 1.6 What this means for the fix

The fix is not more damage or a new weapon. It is:

1. lay every gun on **one place on the target**, held in the target's own frame, so that hits pile up on the same
   cells;
2. let the crew choose that place, by hull area or by system, from what their sensors have actually earned;
3. make a big ship's analysis cover the parts that matter, region by region, within the existing budgets;
4. let ENGAGE ALL use the same three things, as a crew would.

ADR-0087's "What this record does not prove" already names the follow-up: "Moving to a new firing angle when shots
stop landing is a follow-up." This plan is that follow-up, made general.

---

## 2. Rules this plan keeps

These come from accepted records. The plan builds inside them.

- **Knowledge belongs to a seat.** The seat set is the session set (ADR-0039 D10). Fire control aims only from the
  pressing seat's own designation and knowledge (ADR-0071; `SeatAim`).
- **The matrix alone decides disclosure** (ADR-0031). A field with no contributor discloses nothing. A new fact gets a
  new row; nothing reaches a client around the matrix. Confidence is a function of tier (ADR-0039 D2).
- **Entitlement is the disclosure that happened** (ADR-0039 D7). A seat may name only a subsystem carried by a field
  its role earned, recorded per component at scan time; every subsystem refusal is the one `SUBSYSTEM_UNAVAILABLE`.
  Today Tactical earns mounts and weak points. The owner's answers to Q1 and Q7 give Tactical everything Science earns
  (3.9, R1 and R2 in section 12). The mechanism (recorded field, server join, one refusal) is unchanged.
- **Freshness is the age of the analysis**, never a comparison with live state (ADR-0039 D6). A shot at a component
  that has since gone simply misses.
- **Sensors are hardware.** A ship sees with components, in the `NORMAL` power band, through `SensorMode`'s table,
  as the best of her arrays, with the tier decided per array (ADR-0039 D1, D3, D11). Every sweep stage is bounded
  (D12).
- **Exterior only.** Shells are flood-filled from outside; `INTERNAL_LAYOUT` arrives only through ADR-0155's interior
  disclosure rule (ADR-0134 D2, ADR-0155 3).
- **Automation has no rule a crew does not.** ENGAGE ALL, PURSUE and return fire press ordinary station commands from
  server seats; the crew outranks them (ADR-0087 D1/D2, ADR-0100, ADR-0106).
- **The win condition is ADR-0121's.** A ship is out of the fight when it is `MISSION_KILLED` (no core weapon, no
  propulsion, or no power) or `DESTROYED`. ENGAGE ALL already stops shooting a ship its seat sees out of the fight
  (ADR-0121 D9), and still does; only the explicit DISABLE SHIP and DESTROY SHIP orders go further (3.8.5, R4).
- **The owner asked for these**, and they stay: ENGAGE ALL fires at every target in reach at once (ADR-0106 D1), and it
  circles (ADR-0093 D2). Section 9 asks one question about the second rule (Q4). The plan does not change it on its own.
- **Lumen.** Every new console action is also a Lumen tool through `ConsoleActionTool`, folded into existing tools,
  with the catalog under `LumenReply.MAX_TOOLS` (96) (`AGENTS.md`, owner's rule of 2026-11-28).
- **Budgets:** the contact codec has 128 field entries and 121 are used. A `DEEP` contact may use 1,600 bytes
  (`KnowledgeBudget`). Anything large travels on its own paced channel, as the hull silhouette does (ADR-0134 D1, D4).

---

## 3. Targeting

### 3.1 One aim, chosen by the crew: `AimSpec`

Today a designation is a contact plus an optional subsystem index (`TargetDesignation`, `TargetSelectionPayload`).
It becomes a contact plus an **aim**, a closed set:

| Aim | Who may choose it | What it lays the guns on | Earned by |
|---|---|---|---|
| `CENTRE` | anyone who may designate | the believed position (today's behaviour, kept as the default for a small hull) | a plotted contact |
| `AREA(region)` | Tactical, Science, Conn | the chosen region of the target's exterior (3.2) | `HULL_SILHOUETTE` (BETTER, no role gate): an exterior shape is what the return already shows |
| `MOUNT(index)` | Tactical, Science, Conn | one disclosed weapon mount | `WEAPON_MOUNT_CELLS` (DEEP, WEAPONS) |
| `WEAKNESS(index)` | Tactical, Science, Conn | one disclosed weak point | `STRUCTURAL_WEAKNESS` (DEEP, WEAPONS) |
| `SUBSYSTEM(index)` | Tactical, Science, Conn | any disclosed subsystem | `SUBSYSTEM_CELLS` (DEEP; SENSORS and, since 3.9, WEAPONS) |
| `SYSTEM(class)` | Tactical, Science, Conn | the nearest disclosed entry of that class that bears, re-chosen as entries are destroyed | Tactical and Science: every disclosed entry (`SUBSYSTEM_CELLS`; 3.9) |
| `SCIENCE_MARK` | Tactical | whatever a Science seat on the same ship has marked on the same contact (3.4) | the Science seat's own entitlement |
| `SET(...)` | Tactical, Science, Conn | a target set: picked parts, classes, networks, areas or the whole ship, each with a stop point (3.8) | the entitlement of every part of it |

- **The wire.** `TargetSelectionPayload` gains the aim as an appended, versioned field. An old payload decodes as
  `CENTRE`, or as `SUBSYSTEM(i)` when it carried an index. Nothing that exists changes meaning.
- **The server join is the existing one.** `TargetSolutionService.solve` resolves every index-bearing aim through
  `DiscoveredSubsystems` and `SubsystemIdentity`'s recorded field (ADR-0039 D7). Every refusal stays the single
  `SUBSYSTEM_UNAVAILABLE`. `SYSTEM(class)` resolves only over entries the seat was entitled to. A class the seat holds
  no entry of is refused the same way, so a refusal still cannot be used to count anything.
- **`SYSTEM(class)` classes** are what ADR-0121 judges and what the owner named: `WEAPONS` (mounts, launchers),
  `POWER` (generators and storage, 4.3), `PROPULSION`, `SHIELDS` (emitters), `SENSORS`. Tactical may choose every one
  of them, and any other part through `SUBSYSTEM` or a target set (3.4, 3.9).
- **A standing setting.** The aim is desired state on the designation, like the designation itself (ADR-0039 D9). It
  survives until the seat changes it, releases, or the contact is lost. Stored only once it solves (ADR-0039 D9's
  rule).
- **Tracks.** ADR-0106's track list keeps `CENTRE` aims, and a spread press lays each tracked target the same way it
  does today. Only the designation carries a chosen aim. A seat that wants every ship disabled designates them in
  turn, or lets ENGAGE ALL do it (section 5).

### 3.2 Hull areas: where on the exterior

A region is one cell of a fixed partition of the target's **hull box** (ADR-0095 D1), in the target's own axes. The
plan reuses the partition ADR-0155 already uses for `LIFE_SIGN_REGIONS`: thirds of the hull's length, each split upper
and lower, which gives six regions. A new partition would be a second vocabulary for the same thing. Each region is
then named by its face: bow upper, bow lower, midships upper, and so on.

- **How it aims.** The region's aim point is the centre of the region's exterior on the box face nearest the firing
  ship, carried from the target's believed frame into the firing ship's model space. `SeatAim` already does that
  conversion for the box (ADR-0095 D7). No target block is read to choose it.
- **What it discloses.** Nothing new: the box is what fire control and the Helm already hold (ADR-0095 D2), and the
  shape is what `HULL_SILHOUETTE` already earns.

### 3.3 Holding the aim in the target's frame: why this fixes the Cosco

This is the core of the fix, and the first thing built (Phase 1).

- **The laid point.** When a seat's aim resolves to a point on or in a hull larger than one weapon's crater, fire
  control keeps it as a point **in the target's own box frame**, not in the world. Each press carries that same
  target-local point back into the firing ship's model space through the target's believed pose and lays every mount
  on it. The point stays fixed on the target's hull while the attacker moves round her.
- **Why that concentrates fire.** The first solid cell on a line from any direction to a fixed skin point is that
  skin point, for as long as the point can be seen. So every shot from every mount hits the same few cells, wherever
  the Endeavour flies. Once a cell is cut, later shots run on into the channel and strike deeper. Against `SUBSYSTEM`,
  `MOUNT` or `WEAKNESS` aims the point is the component's cell, and the channel leads toward it.
- **The default for a big hull.** A hull whose disclosed size is above a tuned threshold (default: larger than three
  times the firing ship's own box on its longest side) gets an automatic `AREA` aim when the seat chose `CENTRE`: the
  region whose face she sees most squarely when the aim is first laid. A small hull keeps `CENTRE` exactly as today,
  which is what keeps `EngageAllIntegrationTest`'s drones being taken apart (ADR-0095 D7's own reason).
- **Visibility without reading her blocks.** A point on a box face can be hit only from that face's outer half-space.
  When the attacker passes behind it, fire control re-lays the aim on the region of the same kind on the face she now
  sees, and keeps both points. Coming back round, she resumes the first crater. This is box geometry only. Fire
  control never reads the target's blocks to decide where to aim. Doing so would make the aim a reading of truth.
- **Bounded.** One laid point per face per designation (at most six), cleared with the designation, kept in
  `TargetDesignationRegistry` beside the track list.

### 3.4 Tactical targets the enemy's systems: "target their shield generators"

The owner's answer to Q1: Tactical picks the system itself, as a tactical officer does in Star Trek. His later answer
to Q7 goes further: Tactical is told everything Science is (3.9). The mechanism is ADR-0039's, unchanged: a recorded
field, a server join and one refusal.

- **What Tactical is told.** Every entry a deep analysis resolved, through the subsystem map (4.4): its class, its
  ship-local cell and its health band, plus every other deep fact (3.9).
- **Core systems are the quick keys.** The Target page's five system keys (3.6) are the families ADR-0121 judges a ship
  by, plus the two a gunner wants down first:
  - `WEAPONS`: weapon mounts and launchers;
  - `SHIELDS`: shield emitters;
  - `PROPULSION`: engines and thrusters;
  - `POWER`: generators, reactor cores and power storage (`POWER_PLANT`, `POWER_STORAGE`, 4.3), never conduit;
  - `SENSORS`: sensor arrays.

  Any other part (point defense, EWAR, life support, doors, conduit) is picked on the hologram (3.8).
- **When.** At `DEEP`, as every subsystem fact is. On a big hull it is per region (4.2): a gunner can target the shield
  generators the ship's survey array has analysed, and is told "not yet scanned" for the rest. The knowledge ages as
  any analysis does (ADR-0039 D6). A system destroyed since the scan is still shown until a rescan, and a shot at it
  simply goes on into the hole.
- **Entitlement, written down.** `TargetSolutionService.entitled` accepts a WEAPONS seat for every component carried
  by a field its seat was told, as it accepts a SENSORS seat today. The defect ADR-0039 D7 fixed (a generator sharing a
  mount's cell) stays fixed: entitlement is by the field that carried the component, never by its cell.
- **One person at both stations** is unchanged: a Conn seat holds every domain (ADR-0129), and the Captain's chair can
  claim consoles (ADR-0132).
- **Science's mark** stays as a convenience on a crewed bridge: Science can point Tactical at something it found
  (`voidcraft:sensor.mark_subsystem`, SENSORS, desired state), and Tactical's `SCIENCE_MARK` aim fires on it.

### 3.5 Guided rounds

Torpedoes and missiles steer to the believed guidance point (`ProjectileSystem.believedGuidancePoint`), which is the
centre of mass. A round laid by a press with a chosen aim carries that aim's target-local point and steers to it,
carried through the target's believed pose each guidance step, at the lock quality it already has. A round with no
aim steers as it does today. Nothing changes in arming (ADR-0090), the lock gate, or point defense.

### 3.6 The human UI

Every key below goes through the station pipeline with a new, appended button id, as every console key does
(ADR-0135 B1). The classic console gets the same ids on its Target section, where they fit; anything that does not fit
is listed as holographic-only in the PR.

**Tactical, Target page (2): the targeting computer.** The owner wants it to feel like futuristic tactical
targeting. Everything below is drawn in the existing holographic console style (`HoloChrome`, `HoloPen`; ADR-0135
Amendment 3), from facts the seat holds.

- **System keys.** A row of large lit keys under the hologram: **WEAPONS**, **SHIELDS**, **ENGINES**, **POWER**,
  **SENSORS**, then **HULL AREA**, **WEAK PT**, **SCI MARK** and **CENTRE**. Number keys 6 to 0 press the first five.
  Each system key shows that system's health band as a segmented bar, read from the subsystem map (4.4). A key the seat
  has nothing for is dim and says why ("NOT SCANNED", "NONE FOUND IN SCANNED AREA"). It never says how many entries
  exist.
- **The lock-on sequence.** Pressing a system key plays the console's existing lock sequence (ADR-0135 B3), on the
  system: the hologram turns that system's entries amber, a sub-reticle flies from the hull to the nearest entry that
  bears, brackets close on it, and the read-out says `TARGETING SHIELD GENERATORS · 3 LOCATED · 1 BEARING`. Then
  `LOCKED: SHIELD GENERATOR, PORT MIDSHIPS` and a lock tone from the existing combat cues. When that entry reads
  destroyed on a rescan, the reticle jumps to the next one and says `NEXT SHIELD GENERATOR`.
- **System status beside the hologram.** A column per targeted system: entries located, how many read disabled, the
  analysis age as a fading bar, and the shield face the next shot crosses, with its charge (3.9).
- **Consequences, read from the seat's own facts.** When a system class reads all disabled on the last analysis, its
  key flashes `OFFLINE` (for example `ENGINES OFFLINE`). When the contact's disclosed combat status turns
  `MISSION_KILLED` (ADR-0121, already disclosed at `BETTER`), the page says `TARGET DISABLED`.
- **Area picking on the hologram.** Clicking the hologram picks the region under the cursor (a client-side pick on the
  disclosed shell; the server receives a region number and validates it). The chosen region is outlined. `[` and `]`
  step through regions, and through mounts or weak points when that aim is chosen.
- **What the guns are laid on**, drawn on the hologram: the laid point, and each face's kept crater point, dimmer
  (section 7). Under it: "AIM: MIDSHIPS UPPER, PORT FACE · 14 hits here" (hits counted from the seat's own fire
  results, which already return HIT HULL per shot).

**Tactical, Weapons page (3):** each family's card says what its mounts are laid on ("laid on AREA", "on MOUNT 3",
"CENTRE"), and a mount refused because it cannot see the face says `NOT BEARING` as today.

**Science console:** a **MARK FOR TACTICAL** key on each subsystem row of the analysed target, so Science can point
Tactical at something it found. The marked row is highlighted. **CLEAR MARK** sits beside it.

**Seat and canopy (Halcyon, any Conn seat):** the same system keys on the seat's tactical page, so a solo pilot can
say "target their engines" with one key. The canopy's target glass outlines the chosen system on the silhouette.

**Main viewscreen and canopy:** the reticle (`HoloTargetReticle`) gains a small aim tick on the laid point when it is
on screen.

**Lumen.** No new tool for targeting. `weapons_designate` gains an `aim` choice (centre, area with a region,
mount/weakness/subsystem with an index, system with a class, science mark). A new Science tool, `sensors_mark`, takes
a contact token and a subsystem index (or `clear`). Lumen's reads show only what that seat's console shows.

### 3.7 Tests (Phases 1 and 2)

- `WeaponBankPlannerTest`: a mount laid on a target-local point hits the same model point after the target turns and
  the shooter moves; a point on a face the shooter cannot see re-lays on the visible face; a small hull keeps `CENTRE`.
- `SeatAimTest`: the target-local point survives a pose change; `SUBSYSTEM` uses the component cell; an aim is cleared
  with its designation and its seat.
- `TargetSolutionServiceTest`: every new aim refuses with the one `SUBSYSTEM_UNAVAILABLE`; `SYSTEM(class)` never
  resolves to an entry the seat was not entitled to (the generator-sharing-a-mount's-cell case of ADR-0039 D7);
  `SCIENCE_MARK` resolves only to a mark on the same ship and the same target.
- `SensorPayloadSecrecyTest`: a Tactical seat is sent exactly what a Science seat on the same ship is sent, at every
  tier and alignment (3.9); a `BETTER` contact sends no subsystem entry at all; a seat on another ship is sent
  nothing.
- `SensorPayloadSecrecyTest`: a Science mark reaches only Tactical seats on the marking ship.
- `CoscoDuelIntegrationTest` (exists) gets the acceptance case: an uncrewed Cosco, shields lowered, an Endeavour on
  ENGAGE ALL for five simulated minutes. Before the fix: no capital armour cell destroyed (Phase 0 records the real
  number). After: armour breached at the laid point and components on the far side of it damaged. Then the same with
  shields raised: one face collapses before another is touched.

### 3.8 Picking exactly what to destroy

The owner's words, from a voice call: "let's say I just want thrusters off. I can just target those. The blocks light
up in the hologram. Everything else stays off. They're detailed. I can select each one, select all, and they all go.
Just those until those are destroyed everywhere. I can destroy a whole power network. I can choose one. [...] If I
detailed scan, I want what scanners can scan: power networks, how deeply, everything. [...] It can just mark the ship
for destruction. It keeps going until every block is gone."

#### 3.8.1 A target set, not one aim point

A designation's aim (3.1) becomes a **target set**: what the guns are allowed to hit on that ship, and nothing else.

- **What can go in it:**
  - **one entry**: one disclosed component, picked on the hologram (a thruster, a shield generator, a reactor);
  - **several entries**, picked one by one (click to add, click again to remove);
  - **a whole system class**: "all thrusters", "all shield generators", and so on (`SYSTEM(class)` from 3.1);
  - **a whole power network** (3.8.3);
  - **a hull area** (3.2);
  - **the whole ship** (3.8.5).
- **"All" means all that are known, and stays up to date.** A class or a network is stored as a rule, not a list. On
  every press the server re-reads it against the seat's latest analysis, so entries found by a later scan join it, and
  entries a rescan shows destroyed drop out.
- **"Destroyed everywhere" is what the scans say.** ADR-0039 D6 forbids a live feed of which component has just died:
  a crew learns it by scanning again. So the set is finished when the latest analysis of every region that held an
  entry reads every entry destroyed. A region nobody has rescanned still counts its entries as alive, and the console
  says so: `THRUSTERS: 41 DESTROYED · 12 ALIVE · 30 NOT RESCANNED SINCE FIRING`. While fighting, the survey array
  rescans whatever it sees (4.2), so the counts move as she goes.
- **Bounded.** A seat holds one target set per designation: at most 64 hand-picked entries, plus at most four rules
  (classes, networks or areas). It is cleared with the designation and the seat (ADR-0039 D10). - **Wire.** One new
  station command, `voidcraft:targeting.set_target_set` (WEAPONS, desired state), replaces the set as a whole. Each
  entry is named by its disclosed `region:index`, each rule by its class, network index or region. The server checks
  every entry against the seat's entitlement (3.4), with the one `SUBSYSTEM_UNAVAILABLE` refusal for any failure. A set
  is stored only if every part of it resolves, as a designation is (ADR-0039 D9).

#### 3.8.2 How the guns share out a set

`WeaponBankPlanner.planSpread` (ADR-0106) already shares a press's guns over several targets. A target set gives it
several **points on one target**, laid in the target's frame as 3.3 lays one point.

- **Focus, then move on.** Armour is beaten only by repeated hits on the same cells (1.3). So by default every gun that
  bears goes onto the same entry, the nearest one in view, until the analysis reads it destroyed or ten volleys in a row
  cut nothing (5.1). Then they move to the next. - **SPREAD**, a key on the Target page, shares guns over every entry in
  view instead, as ADR-0106 shares them over ships. It is the right choice against lightly built systems, and the wrong
  one against capital armour. The console says which is set.
- **Only the set.** A gun that bears on nothing in the set does not fire at that ship. It stays free for the other
  ships the press names (ADR-0106's track list), so a spread press still fights the whole fleet. - **Bounded:** a press
  picks at most eight candidate points from the set, nearest first, and every point shares ADR-0093's one fan-out of 96
  traces.

#### 3.8.3 Power networks

A ship's power networks are real. The power topology (ADR-0012) keeps them in `NetworkIndex`, and the Cosco has two
buses that never touch (`docs/uss-cosco.md`). So a network is a thing a crew can learn and destroy.

- **What a deep scan tells.** For each network the analysis reached, the plan adds an entry under the existing
  `POWER_TOPOLOGY` field. Today that field is only a count of nodes. Each entry gives an opaque network index for this
  observer, its generators, its storage, its breakers, and its conduit, as cells. All of it is read from the
  topology's last published graph, never invented (ADR-0039 D5).
- **Who is told.** Today `POWER_TOPOLOGY` is Science's. Tactical gets the same entries (3.9, R1).
- **Conduit is a lot of blocks.** The Cosco carries 35,795 conduit cells. They never ride in the contact report.
  They go on the map channel (4.4), packed per network as runs of cells, in the 16 KiB chunks the appearance shell uses.
  Phase 3 measures the size. The rough figure is around 100 KiB for the whole Cosco, sent once and then as changes.
- **Destroying a network.** A `NETWORK(n)` rule lays the guns on that network's generators first, then its storage,
  then its conduit nearest first. Cutting conduit splits a network. A rescan shows the pieces, and each piece keeps the
  index of the network it came from, so the order carries on until nothing of it is left. Choosing a different network
  is one click on the hologram.
- **What ends a network's power is the simulation's.** When its generators and storage are gone, the allocator stops
  serving its loads (ADR-0016), and the target's own consoles show the brown-out. The shooter is told what the next
  analysis shows. ADR-0121 counts the ship `MISSION_KILLED` for power when no generator is left anywhere on her.

#### 3.8.4 "Everything the scanners can scan", and how deep they went

- **Everything in the region, not sixteen.** A regional analysis (4.2) now keeps resolving that region's components
  for as long as the survey array holds it, 64 a sweep (`DEFAULT_SCAN_LIMIT`), most important first (4.3). So depth is
  bought with time, as ADR-0039 D2 buys a tier. A long look at the Cosco's bow resolves every component in the bow.
  The contact report still carries sixteen. The rest goes on the map channel.
- **How deep it went** is shown per region: `BOW LOWER: 312 OF ~312 COMPONENTS RESOLVED · 2 MIN AGO`. The "of" figure
  is the count the analysis itself has resolved so far, plus the word "complete" once the region's index has no more to
  give. It is never a live count from the target. Each region also shows its age.
- **Exterior and interior.** Components are resolved anywhere in the region, as a deep scan resolves them anywhere
  today. Rooms and decks are not. They stay under ADR-0155's interior rule: within 6, 10 or 16 blocks of the face being
  looked at, while a transporter lock holds, or in compartments the crew has been in. The structural scanner (6.3)
  extends that depth. The hologram draws a room only when that rule has disclosed it.
- **Server cost.** One observer analysing a whole Cosco holds about 41,000 entries server-side. That needs a cap: at
  most 65,536 entries per observer across all targets, the oldest target's analysis dropped first, logged when it
  happens. Each sweep still reads at most 64 components.

#### 3.8.5 How far: DISABLE or DESTROY, chosen for each target

The owner's words: "I want [it] beaten, like destroyed, based on what point I can select. So all of weapons, [...]
destroy all. I can select whole ship. Just till damaged and can't do anything. I can select one network until [it
can't] do anything. I can select whole ship also."

Every rule in a target set (3.8.1), and every hand-picked entry, carries a **stop point** chosen by the gunner with
one key, DISABLE or DESTROY. The guns fire at it until the stop point is reached, by the last scan, then move on to
the rest of the set, and stop when nothing in it is left.

| Target | DISABLE: fire until it can't do anything | DESTROY: fire until it is gone |
|---|---|---|
| One component | it is out of action: destroyed, or below its working health | its block is gone |
| A system (all weapons, all thrusters...) | every known one is out of action | every known block of it is gone |
| One power network | it serves no power: no working generator or storage left on it | every cell of it, conduit included, is gone |
| The whole ship | she can't do anything: no working weapons, no working engines and no working power | the hull no longer exists |

- **"Out of action"** is read from the scan's health band (`SUBSYSTEM_HEALTH`), against each component's working
  health (`minimumHealthPermille`), never from a live feed (ADR-0039 D6).
- **Which order it hits things in, for the whole ship:** her weapons first, then her power networks (3.8.3), then her
  engines, then every other component it has resolved, and for DESTROY then **hull areas** (3.2) round the whole box,
  one region at a time, each re-laid when ten volleys cut nothing.
- **DISABLE SHIP** and **DESTROY SHIP** are PURSUE & DESTROY orders (ADR-0106 D4) on the Target page (and
  `/voidcraftdev engage <ship> on disable-<id>|destroy-<id>`). They read `TARGET DISABLED`, `TARGET DESTROYED: HULL
  GONE` or `TARGET LOST` (not held for `PURSUIT_LOST_TICKS`), and stop when a crew member takes the console back.
- **The rule this changes.** ADR-0121 D9 stops every automation at a ship out of the fight (`MISSION_KILLED`: no
  weapons, or no engines, or no power). DISABLE SHIP goes on until all three are gone, and DESTROY SHIP until the hull
  is gone. Both are exceptions for those orders only. ENGAGE ALL and plain PURSUE still stop at `MISSION_KILLED`.
  This answers Q6.
- **Said plainly: DESTROY is slow on a capital hull.** The Cosco is 1,180,244 blocks behind capital armour, and the
  Endeavour's beam needs about 14 shots for each armour block (1.3). Disabling her is a matter of her systems.
  Destroying her takes hours of fire. The damage budgets per plan, per tick and per server (ADR-0027) stay as they are.

#### 3.8.6 What it looks like

- **The hologram goes dark except for what you picked.** On the Target page, the target's shell dims to a faint
  outline. Every disclosed entry is drawn as a **block at its own cell**, one block a cell, so a thruster is a thruster
  and a conduit run is a line of blocks.
  - **Filter keys** show one class at a time: THRUSTERS, SHIELDS, POWER, WEAPONS, SENSORS, ALL. Everything not in the
    filter stays off.
  - **Selected blocks glow** in the console's target colour. The one the guns are on now has the lock reticle on it.
    Destroyed ones (per the last scan) are drawn as dark cinders, and ones not rescanned since firing flicker.
  - **Power networks** are drawn as their conduit lines, each network its own colour, with generators as bright nodes.
    Hovering over one lights it. Clicking selects the whole network.
- **Selecting.** Click a block to add it and click again to remove it. Drag a box to add every block inside it. **ALL**
  adds the whole filtered class. **CLEAR** empties the set. Every click sends only indices and rules; the server
  decides.
- **The read-out** beside it: `TARGET SET: THRUSTERS (ALL) · 83 KNOWN · 41 DESTROYED · FOCUS: PORT AFT CLUSTER`, the
  SPREAD/FOCUS key, and DESTROY SHIP behind a confirm press (as NULLSTAR asks twice, ADR-0135 B4).
- **Detail on a big ship.** Entries are drawn as instanced cubes. The Cosco's 5,400 non-conduit entries and 35,795
  conduit cells fit one instanced draw per class. Phase 5 measures the frame time against ADR-0154's 2.0 ms target
  for the focused view.
- **Lumen.** `weapons_designate` takes a target set: classes, networks, areas, `whole_ship`, or a list of entry tokens
  read from the console's own list (as `transporter_targets` does, ADR-0152 Amendment 25). No new tool.

#### 3.8.7 Where this meets existing rules

| What the owner asked | Fits the rules? | What the plan does |
|---|---|---|
| Target only chosen systems, one by one or all | Yes. It is ADR-0039's subsystem targeting, extended to sets. | 3.8.1, 3.8.2 |
| Blocks light up on the hologram, the rest dark | Yes, for components a scan disclosed. The hull's interior (rooms, decks) stays dark unless ADR-0155's rule disclosed it. | 3.8.6 |
| Keep going until they are destroyed everywhere | Yes, but "destroyed" is what the last scan says. ADR-0039 D6 forbids a live destruction feed. | 3.8.1 |
| Pick and destroy one power network | Needs a rule change: the network layout is Science's today (`POWER_TOPOLOGY`, SENSORS). Covered by the owner's Q1 answer, written into the same ADR. | 3.8.3 |
| See everything the scanners can scan | Needs a rule change: deep facts are split by role today. The owner answered yes (Q7): Tactical sees all of it. | 3.8.4, 3.9 |
| Disable or destroy, chosen per target, up to the whole ship | Needs a rule change for DISABLE SHIP and DESTROY SHIP only: ADR-0121 D9 stops automation at a ship out of the fight. Destroying a capital hull is slow, said plainly. | 3.8.5 |

#### 3.8.8 Tests

- `TargetSetTest`: a class rule picks up entries from a later scan and drops ones a rescan shows destroyed; a 65th
  hand-picked entry is refused; a set with one unentitled entry is refused whole, with `SUBSYSTEM_UNAVAILABLE`.
- `WeaponBankPlannerTest`: FOCUS puts every bearing gun on one entry; SPREAD shares them; a gun that bears on nothing in
  the set does not fire at that ship and is free for a tracked ship.
- `PowerNetworkDisclosureTest`: a network's entries come from the last published graph; a cut network's pieces keep
  their index; a conduit cell is never sent to an observer that did not analyse its region.
- `EngageAllIntegrationTest`: DESTROY SHIP on a small fixture keeps firing after `MISSION_KILLED` and ends
  `TARGET DESTROYED: HULL GONE` when the hull is deleted; ENGAGE ALL and plain PURSUE still stop at the wreck.
- `CoscoDuelIntegrationTest`: "all thrusters" on the Cosco: only thruster cells and the cells in front of them take
  damage.

### 3.9 Tactical sees everything; Science runs the sensors

The owner's words: "I want tactical all. Tactical needs to be [...] powerful. [...] I want it the most powerful version
there is." And: "Make a plan so Science still has a job, but tactical is [...] powerful."

**The split, in one line: Tactical sees everything the ship's sensors know and can shoot at all of it. Science decides
what the sensors look at, how, and what they find beyond the fight.**

**What Tactical gets (all of it new for the WEAPONS role):**

- **Every deep-scan fact Science gets:** the shield frequency and each face's charge, the exact reactor output, the
  power layout and every network, every component and its health (not only core systems), the crew count and
  life-sign regions. Tactical and Science seats get the same contact report at every tier.
- **Any component as a target:** doors, life support, point defense, EWAR and conduit as well as the core systems.
  `SubsystemIdentity` entitlement simply admits a WEAPONS seat for every field it was told.
- **SCAN TARGET:** one key that takes one survey array, puts it in FOCUSED mode on Tactical's designated target, and
  gives it back when the lock ends. Tactical does not wait for Science to point a sensor at what it is shooting.
- **The fire-control array's mode** (6.3) is Tactical's.
- **Everything the six space sensors find** (8.4), on the PLAN layer, and INTERCEPT and pursuit through warp (8.5).
- **The stop point of every order** it gives: disable or destroy (3.8.5).

**What stays Science's job:**

1. **Running every sensor.** Science sets each array's mode (PASSIVE, ACTIVE, FOCUSED) and aims the survey arrays,
   except the one SCAN TARGET takes. That decides how far the ship sees and how loud she is: an ACTIVE sweep makes her
   easier to find (ADR-0039). On a crewed bridge, Tactical sees with the sensors Science points.
2. **Taking a big ship apart with scans.** Science picks which region of a capital hull is analysed next (4.2), so the
   next systems Tactical can shoot at are the ones Science scans.
3. **Seeing through deception.** A decoy never reaches a deep analysis (ADR-0041), and jamming and spoofing degrade a
   picture (ADR-0040). Science spends survey time on the doubtful contacts and tells real ships from fakes; Tactical
   is told the result, the same as Science.
4. **Exploring and navigating.** The two planet scanners, the solar system scanner and the space sensor (8.6 to 8.9)
   are Science's: surveying planets and systems, finding anomalies, forecasting flares, checking a route's radiation.
5. **Warp and long-range watch.** The warp scanner and the long-range ship scanner (8.5, 8.10) are run by Science; the
   intercept they make possible is Tactical's.
6. **Watching the crew's environment:** heat, dose and flares, as today (ADR-0180 ENV-F9).

**With nobody at Science**, each array keeps its last mode (ACTIVE by default, `SensorDiscoveryRules.DEFAULT_MODE`),
SCAN TARGET still works, and Tactical loses nothing. A Conn seat or the Captain's chair still holds both jobs
(ADR-0129, ADR-0132).

**Rules this changes, said plainly:**

| Rule | Today | Planned |
|---|---|---|
| ADR-0031's disclosure matrix | deep facts are split by role: Science sees how a ship works, Tactical sees mounts and weak points | the WEAPONS role is given every SENSORS field |
| ADR-0039 D7 (subsystem entitlement) | Science may name any subsystem, Tactical only mounts and weak points | Tactical may name any subsystem it was told |
| Sensor commands (`sensor.set_mode`) | SENSORS role only | plus SCAN TARGET and the fire-control array for WEAPONS |

This answers Q7 yes (R1 to R3 in section 12). Science's mark (3.4) stays as a
convenience: Science can point Tactical at something it found.

---

## 4. Scanning a ship as big as the Cosco

### 4.1 What scanning is today

A ship's arrays sweep every candidate in their cones each revisit. `ScanProgression` turns signal and time into a tier.
Analysis (`DEEP`) is the survey array's alone (ADR-0039 D1). The Science console sets each array's mode
(`sensor.set_mode`: PASSIVE, ACTIVE, FOCUSED). There is no command that says what to scan: an array scans what it
points at, and the ship points it.

### 4.2 Analysis by region, for a hull bigger than one look

For a hull above the same size threshold as 3.3, one deep scan resolves **one region** (3.2's six), not the whole
hull:

- **Which region.** The region whose face the survey array sees most squarely, inside its cone and on the near side of
  the box. This is what the instrument is physically looking at, as ADR-0155 3 discloses only compartments near the
  observed face. A Science seat can ask for one region with a new standing setting, `voidcraft:sensor.set_scan_focus`
  (SENSORS, desired state): the analysis then resolves that region whenever it is in the cone, and says "region not in
  the array's view" when it is not. The ship still has to point the array.
- **Time.** Each region is its own analysis, paid in time as ADR-0039 D2 pays a tier. The hull's tier is the deepest
  any region earned. Each region's analysis has its own age and decays on its own, so the far side of a ship is known
  only as well as when it was last seen.
- **Accumulation.** `DiscoveredSubsystems` keeps, per observer and target, one discovery per region (at most six),
  each with its own `discoveredAt`. Indices are per region (`region:index`), so an index never changes meaning while
  another region is rescanned. It is cleared with the observer, as now (ADR-0039 D10).
- **Small hulls** keep today's single whole-hull analysis. Nothing changes for them.

### 4.3 What a regional analysis resolves

`ComponentTruthContributor` keeps its contract (read from the live registry, nothing invented, bounded twice). What
changes is which components fill the window:

- **By importance, not by key.** The window is filled in class order: weapons and launchers, shield emitters,
  generators and power storage, propulsion, sensors, EWAR, point defense, life support, doors, then conduit last. Ties
  go by component key, so the order is still total and still the same to the truth, the projection and
  `SubsystemIdentity`.
- **Generators are named.** Today every power node classifies as `POWER`, so a reactor and a conduit look the same.
  `SubsystemClass` gains `POWER_PLANT` (generators, reactor cores) and `POWER_STORAGE`, appended so every ordinal on the
  wire keeps its meaning. They are classified by component type through `SubsystemCatalog`, the one class allowed to
  know other subsystems' vocabularies. Conduit stays `POWER`.
- **Bounded and incremental.** A new per-ship `SubsystemSurveyIndex` holds, for each region, the ship's classified
  non-conduit components in that order. It is maintained from component commit events (ADR-0010's causal topology), not
  rebuilt per sweep. For the Cosco that is about 5,400 entries in six buckets, built once and edited when a component
  is added or removed. A scan reads at most `scanLimit` entries of one bucket.
- **Mounts and weak points follow the region.** `WEAPON_MOUNT_CELLS` (8) and `STRUCTURAL_WEAKNESS` (4) are filled
  from the region being analysed, nearest the observed face first. They no longer come from the first 8 mounts by key,
  wherever those are.

### 4.4 Where a big ship's map goes: a separate, paced channel

Six regions of sixteen entries cannot ride in the contact report: the codec has 7 free field entries, and a `DEEP`
contact is capped at 1,600 bytes. The plan follows ADR-0134's pattern:

- **One existence row** in the matrix, appended last: `SUBSYSTEM_MAP` (DEEP, SENSORS and WEAPONS: Tactical gets
  everything, 3.9). With `WARP_FIELD` (8.5) they
  take 2 of the 7 free entries, leaving 5.
- **A channel**, `voidcraft:subsystem_map`, sends an observer the regional map of its designated contact only: per
  region, its age band and its entries. Each entry is a class, a ship-local cell and a health band, **only for entries
  carried under a field the receiver's role earned**. Science and Tactical get every entry
  (3.9).
  The channel uses the same filter as the matrix, written once and called from both places.
- **Pacing:** sent on change only, never in a tick that observer was sent a Science report (ADR-0134 D4's rule). A
  small change is one message of at most 2 KiB, at most one a second. A big map (3.8.4: a whole Cosco, with her power
  networks) goes in 16 KiB chunks, one a tick per player, as `hull_appearance`
  does (ADR-0152 Amendment 19).
- **The contact report itself is unchanged.** Its `SUBSYSTEM_*` fields carry the focused region (or the whole hull for a
  small one), so every existing console and test keeps working.

### 4.5 Scanning UI

- **Science console, SCAN page** (new, beside the existing contact table):
  - The analysed contact's hologram with its six regions shaded by analysis age: fresh, ageing, stale, never.
  - Each region's state: "in the survey array's view", "out of view: bring her round to port", "analysing 40%".
  - The **FOCUS** key per region (`sensor.set_scan_focus`). The array mode keys stay where they are.
  - The region's subsystem rows with class, health band and **MARK FOR TACTICAL** (3.6).
- **Tactical's Target page** shows regions as analysed or not, and every entry, as Science does (3.9).
- **Lumen:** `sensors_set_mode` (exists) gains a `focus` choice with a region, rather than a new tool.

### 4.6 Tests (Phase 3)

- `ComponentTruthContributorTest`: on a generated Cosco, an analysis of the bow lower region resolves its weapons,
  emitters and plants before any conduit, never resolves an entry from another region, and costs at most `scanLimit`
  reads.
- `SubsystemSurveyIndexTest`: adding and removing a component edits one bucket; a rebuild from scratch equals the
  incremental index.
- `DiscoveredSubsystemsTest`: one region's rescan does not move another region's indices; a region past its freshness
  window costs quality.
- `SensorPayloadSecrecyTest` and `KnowledgeBudgetCostTest`: the map channel carries nothing a role did not earn; the
  report stays within its budgets; the codec's entry total stays at or below 128.
- `SensorScaleTest`: a sweep of the Cosco costs no more than a sweep of a 514-component hull.

---

## 5. ENGAGE ALL, PURSUE and return fire

These automations press the same keys and read the same seats. Once 3 and 4 exist, they use them as a crew would.

### 5.1 It lays its guns on one place

- **Phase 1 alone fixes the owner's case.** ENGAGE ALL designates with `CENTRE`, and a big target gets an automatic
  `AREA` (3.3). Its circling Endeavour then keeps hitting one skin patch per face.
- **It counts what lands.** From its own seat's fire results (`FireResultLedger`), it counts hits on the laid point.
  When ten volleys in a row return MISS or bounce with nothing cut, it moves the aim to the next region on the same
  face, and says so in `inspect combat` and its decision log. This is ADR-0087's named follow-up.

### 5.2 It aims at what ends the fight

ADR-0121 says what ends a fight: losing every core weapon, every drive, or all power. A target that is not yet out of
the fight is aimed at by the first of these the automation's seats are entitled to, in this order:

1. `SYSTEM(WEAPONS)`, when the target is HOSTILE or holds a guiding lock on her (it can hurt her);
2. `SYSTEM(PROPULSION)`, when it is running (moving away);
3. `SYSTEM(POWER)`;
4. otherwise `AREA`, which is 5.1.

- **DISABLE SHIP and DESTROY SHIP** (3.8.5) are PURSUE orders whose target set is the whole ship. Unlike ENGAGE ALL
  they go on past `MISSION_KILLED` to the stop point chosen (R4).
- **Its own Tactical seat is enough.** Since Tactical is told every system (3.4, 3.9), ENGAGE ALL's existing Tactical
  server seat (ADR-0087 D1) can aim at weapons, engines and power by itself. It needs no third seat.
- **Pointing the survey array.** While the target is not analysed, its Helm seat flies the doctrine aspect that puts
  the target in the survey array's cone, when the ship has one, and returns to the weapon aspect once the region it
  needs is analysed. This is an ordinary `nav.set_autopilot` order with an aspect (ADR-0087 D6).
- **What it shows.** The console line gains the aim: `ENGAGE ALL: engaging at 230 m · aim WEAPONS (port) · 2 done`.
  `inspect combat` prints the aim, the laid points and their hit counts, and why the aim last moved.
- **PURSUE & DESTROY** uses the aim the pressing seat set on its designation, if any, and otherwise the same order.
  **Return fire** stays at `CENTRE`/`AREA` on its attacker. It is the automation that answers a shooter quickly, and it
  does not seat Science.

### 5.3 Circling or holding a bearing

Circling (ADR-0093 D2) is what the owner asked for, and it stays the default. Phase 1 makes circling work against the
Cosco by holding the aim in her frame. A circling attacker still re-lays its aim when it passes behind a face, and it
still drags one shield face's load onto the next. Holding a bearing on the attack face would breach her faster.
Whether ENGAGE ALL should hold a bearing against a target that is not firing on her is question Q4 in section 9. The
plan builds Phase 1 with circling unchanged, measures both in Phase 0's harness, and gives the owner the numbers.

### 5.4 Tests (Phase 4)

- `EngageAllIntegrationTest`: against a fixture with a plant, a weapon and a thruster in different regions, ENGAGE ALL
  mission-kills it (`ShipCombatStatus.MISSION_KILLED`) from its Tactical seat alone, without ever cutting a cell
  outside the aimed system's region; a crew member sitting at Tactical takes the seat back.
- `CoscoDuelIntegrationTest`: the five-minute duel of 3.7, recording which capability the Cosco lost first.
- Every existing ENGAGE ALL, PURSUE, return-fire and fleet case passes unchanged against small hulls.

---

## 6. Sensors

### 6.1 What exists, and what each sees

| Instrument | Where | Sees | Best tier | Notes |
|---|---|---|---|---|
| Search array (`sensor/search_array`) | component, all five classes | 1,200 m (standard) over a 240° cone; fast revisit | BETTER | never an analysis; light ×0.6 range and one tier shallower; capital ×1.5; supercapital 3,600 m; strategic 7,200 m |
| Survey array (`sensor/survey_array`) | component, same classes | 3,200 m over 70°; slow, hot | DEEP | the only analysis instrument; supercapital 9,600 m, strategic 19,200 m |
| Modes (both) | `SensorMode` | PASSIVE / ACTIVE / FOCUSED trade range, arc, quality, revisit, analysis time and heat | per mode ceiling | set per array by Science |
| Transporter scan | transporter installation (ADR-0155) | life signs, crew count, tracks in disclosed compartments, interior near the observed face | DEEP + transporter lock | role TRANSPORTER; plus recon and crew-visit disclosure |
| Naked eye | each player's sky (ADR-0109) | space objects by direction and apparent size, to 20 km; vessels within the naked-eye range | none (not a contact) | "beyond the naked-eye range detection belongs to the sensor system" |
| Charts | per ship (ADR-0169) | systems and bodies, surveyed by being in a system or within 60 km of a body | (its own) | not sensor contacts |

What the tiers disclose is ADR-0031's matrix: at `BASIC`, presence, a bearing sector, a range band, a size band and the
motion state; at `BETTER`, the estimated position and velocity (banded), IFF, shield presence and strength band,
weapon and engine presence, weapon class, engine output band, the hull silhouette, combat status and life-sign
presence; at `DEEP`, exact estimates, plus role-gated facts: for Science the shield frequency and face charges, the
subsystem inventory, health and cells, reactor output, power topology, crew count and life-sign regions; for Tactical
the weapon mount cells and structural weak points (today; 3.9 gives Tactical all of them). `HULL_INTEGRITY_BAND`, `CARGO_MANIFEST` and `INTERNAL_LAYOUT` have
no contributor and disclose nothing.

### 6.2 Rules every new sensor must follow

- It is a registered component type found through `SensorTypes.SENSOR_ARRAY`'s one capability, so the sweep costs per
  installed array (ADR-0039 D1). It is built in the classes `SensorArrayTuning.inClass` already defines.
- Its whole behaviour is a `SensorArrayTuning` row and the existing `SensorMode` table: range, arc, best tier,
  revisit, targets, heat, cooling and draw. Every mode of it must pass `SensorSweepTest`'s sustainability invariant.
- It is a `NORMAL`-band continuous load and goes blind when unserved, damaged, destroyed or saturated (ADR-0039 D1,
  D11).
- It earns a tier through `ScanProgression`, as each array does, per array, never by summing signal (D3). Confidence
  stays a function of tier.
- It passes through `SpoofOverlay` and jamming (ADR-0040/0041), and it does not see a cloaked ship (ADR-0148).
- Anything it reveals is an existing field, or a new matrix row with a contributor. Nothing reaches a client any
  other way.

### 6.3 Sensors that could be added

Each is optional and its own issue. They are ordered by how much they help the problems above.

1. **Fire-control array** (`sensor/fire_control_array`). Narrow (20°), short (standard 800 m), fast revisit, best tier
   `BETTER`, cool. It sees nothing the search array does not. It earns a smaller position uncertainty and a higher lock
   quality on the contact in its cone, through `ScanProgression`'s quality term. That is a tuning row, not a new rule.
   Its point: ADR-0087 found small targets missed because the search array's estimate was ±2 m. A ship that fits one
   hits a small target more often. Tactical sets its mode, because it serves the guns (3.9). `sensor.set_mode` is a
   SENSORS command today, so that is a rule change (R3).
2. **Structural scanner** (`sensor/structural_scanner`). Narrow (30°), very short (standard 400 m), slow and very hot.
   Best tier `DEEP`. In a regional analysis (4.2) its region resolves twice the entries of a survey array, and its
   interior reach extends ADR-0155 3's interior-disclosure depths (6/10/16 blocks by grade) to the scanner's own grade
   depths. That is the same rule with a second instrument, and it still never sees past a polarized section
   (ADR-0148). It is what a crew fits to take a capital ship apart system by system.
3. **The six space sensors** of section 8.4 (warp scanner, close-up and far planet scanners, solar system scanner,
   space sensor, long-range ship scanner) are the long-range and space-survey instruments.

Not proposed: a sensor that sees through cloaks (ADR-0148 says a cloaked ship is not a contact), and a sensor that
discloses `INTERNAL_LAYOUT` other than through ADR-0155's rule.

### 6.4 Tests for each new sensor

Its tuning row in `SensorSweepTest` (every mode sustainable); `ScanProgressionTest` for its ceiling;
`SensorPayloadSecrecyTest` for every role; its block, model, lang key and texture in `ClientAssetCompletenessTest`; its
power band in `PowerAllocationSystem`'s tests; and an in-process sweep showing it earns exactly what its row allows.

---

## 7. The target hologram on a big ship

### 7.1 What it is today

The Target page draws the contact's disclosed shell, `HULL_SILHOUETTE`: at most 16 cells along the longest side at
`BETTER`, 32 at `DEEP` (ADR-0134). On the Cosco a `DEEP` cell is about 16 blocks: the saucer, neck, secondary hull and
nacelles are recognisable, and nothing smaller is. The shell carries no scale, no position and no orientation, so it
turns slowly on the glass (ADR-0134 D6). Weak points, mounts and subsystems are counted but not placed, because their
cells are in the target's block frame and the shell's placement over them is not disclosed (ADR-0135 Amendment 1).

The transporter already draws hostile contacts more finely (ADR-0152 Amendment 19, ADR-0154). Its appearance shell is
up to 64 cells at `BETTER` and one block a cell (up to 256 a side, at most four million cells) at `DEEP`, with an
origin. It is chunked at 16 KiB, paced at one chunk a tick, and shown with the ship's attitude at `DEEP` while a lock
holds. It is sent to a seated Transporter operator only.

### 7.2 The plan: one shell service, two consumers

- **Use the appearance shell for capital hulls on Tactical and Science.** For a contact whose size band is above the
  3.3 threshold, the Target page, the Science SCAN page and the Battlespace's designated contact use the appearance
  shell geometry instead of the 32-cell silhouette. It is built by the same `AppearanceShellService` within its own
  budget (16 sections a tick, 8 hulls). It is sent on `voidcraft:hull_appearance` to the seat that designated the
  contact, at the tier that seat earned, with materials reduced to the coarse class (hull, armour, glass, light,
  engine) for a Tactical or Science seat. Its exterior-only flood fill is unchanged. Small hulls keep the silhouette.
  This widens who receives an existing channel. It is question Q2 in section 9.
- **Where things are on it.** The appearance shell's origin is in the target's block frame (ADR-0154 already lets it
  carry scale at `DEEP`). With it, the page can place, from facts the seat already holds: its mounts, weak points and
  subsystem map entries (Tactical and Science, 4.4, 3.9), the six regions with their analysis age (4.5), the laid aim
  points with their hit counts (3.6), and the impact flashes of its own shots. Those flashes are drawn from the
  authoritative beam endpoints every client already draws in the world, so they disclose nothing new.
- **Orientation.** At `DEEP` while this seat's fire-control lock on the contact is `LOCKED`, the hologram turns as the
  target does, by the same pure rule the transporter uses (`ContactAppearance`). This is issue #507's first item. #507
  also requires a decoy's orientation to be modelled so that it is not a tell. That work is part of this phase, not
  skipped.
- **Interior.** Nothing inside is drawn except compartments disclosed under ADR-0155 3 (the structural scanner of 6.3
  extends that rule). A cutaway view shows only those.

### 7.3 Drawing a million-block ship

- **Level of detail.** The client meshes the shell greedily (ADR-0154 5's technique), with LOD 0/1/2 by on-screen size.
  At the Target page's size the Cosco is drawn at LOD 1 or 2. Zooming into a region switches that region to LOD 0.
- **Zoom and pick.** Wheel to zoom, drag to orbit, as the holotank does (ADR-0135 B2). A double click on a region
  frames it and selects it as the `AREA` aim (3.6).
- **Budgets.** Measured, not assumed: the server's section-read cost and time-to-shell on the Cosco and the Tempest
  (#507's third item), the shell's bytes on the wire, the client mesh memory against ADR-0154 6's 96 MiB cache, and
  the Target page's frame time p95 against its 2.0 ms focused-view target. Recorded in ADR-0134 and
  `voidcraft-budgets.txt`.

### 7.4 Tests (Phase 5)

`AppearanceShellServiceTest` for a Tactical seat's reduced materials; `HullSilhouettePipelineTest`'s rules (sent only
from a scan that started after the contact became a subject and finished before it was last seen) for the new
consumer; `ContactAppearanceTest` with a Tactical lock; the statistical decoy test #507 asks for; a real-client capture
(`verification/tactical-holo/`) of the Cosco's Target page at BETTER, DEEP and DEEP with a lock, regions shaded and an
aim point laid, with an automated interior-pixel check as ADR-0154 requires.

---

## 8. Scanning in space

### 8.1 What exists

- **Ships** in space are sensor contacts like ships anywhere: the sweep reads `ShipDirectory`.
- **Space content** (asteroids, fields, stations, derelicts, wrecks, vessels) is told to each player by the naked-eye
  sky: a direction, an apparent size, a kind and a look, never a coordinate (ADR-0109). Beyond the naked-eye range,
  ADR-0109 leaves detection to the sensor system, which does not do it yet: `SensorWorldView.candidatesNear` returns
  ships only.
- **Hidden anomalies** (the ion current) are discovered by each player for themselves, by entering the field.
- **Charts** are surveyed by being in a system or within 60 km of a body (ADR-0169).
- **The environment** sample (stellar heat and dose) is shown on Science while an array works (ENV-F9).

### 8.2 The plan

- **A ship's survey log, beside her charts.** Space objects are not ships and have no crew of their own to be hostile.
  So they are not seat contacts. They are the ship's own knowledge, like her charts (ADR-0169): one `SpaceSurveyLog`
  per ship, saved with the world beside `navigation.dat`, read by every officer aboard.
- **What fills it.** Once a second (the charts' cadence), with a bounded budget, each of her working arrays is checked
  against the space content index for objects inside its range and cone: search arrays detect, survey arrays (and the
  space sensor, 8.9) survey. Signal follows `ScanProgression`'s range and arc falloff, with the object's apparent size
  in place of a hull's emission gain. Nothing is pre-computed for objects no ship is near: the content index is already
  spatial (ADR-0109's region cells).
- **What it says.**
  - **Detected:** kind (rock, field, station, derelict, vessel) and a position banded like a `BETTER` estimate.
  - **Surveyed:** exact position, size, and for a station or derelict, whether it is realized and whether it shows
    power or life signs. Life signs come from the same `OccupancyPort` ADR-0155 uses, so a derelict with a boarder in it
    reads as occupied.
  - Loot, block contents and interiors are never told. A player finds those by going there.
- **On the star map and the Helm.** Surveyed objects appear on the Helm's NAV map and as navigation targets
  (`nav.set_target`), and as transporter destinations where ADR-0152 Amendment 22 already allows stations and
  derelicts. A vessel bound to a ship is a ship and stays a sensor contact.
- **Planets, systems and anomalies** are now the six space sensors' (8.4 to 8.10), including a sensor that finds
  anomalies, which changes ADR-0109 (Q5).
- **Science UI:** a SURVEY tab listing the log by range and kind, each row with its state (detected, surveyed, age) and
  a SET AS NAV TARGET key for the Helm. Lumen: one read tool, `sensors_survey_log`, showing what the tab shows.

### 8.3 Tests (Phase 7)

`SpaceSurveyLogTest` (detected and surveyed by the rules above, bounded per second, saved and restored, a newer file
left byte for byte as every other store does); `SpaceSurveyPayloadSecrecyTest` (no loot, no block contents, no
undiscovered anomaly); a live run on `scripts/space-content-smoke.sh`'s fixture, flying an Endeavour past the Cradle
Field with Science open.

### 8.4 Six space sensors, one per job

The owner's words, from a voice call: "One warp that levels up, one warp scanning, one faraway planet scanning, one
close-up planet, different classes. Planet scanning, solar system scanning, one general space [sensor] for anomalies
and space stuff, long range ship across solar systems." Earlier: "scan a warp field and then plan out how I'm gonna
[...] intercept them", "deep ship scans, all five classes", "galaxy scanning", "tactical planning", and "long range
sensors across into warp".

So the plan has **six separate sensors**, one block per job, each built in all five classes. A bigger class does more
(8.11). "One warp that levels up, one warp scanning" is read as **one warp scanner whose classes level it up**. If he
meant the warp *drive* levelling up (warp coils exist in light, standard and capital only), that is a separate
change to the warp drive, not a sensor: question Q12.

| # | Sensor | Block | Its job |
|---|---|---|---|
| 1 | Warp scanner | `sensor/warp_scanner` | read another ship's warp drive; plan the intercept (8.5) |
| 2 | Close-up planet scanner | `sensor/planet_scanner` | a planet you are near: sites, hazards, belts, ships in orbit (8.6) |
| 3 | Far planet scanner | `sensor/deep_planet_scanner` | planets far away, in your system and in other systems (8.7) |
| 4 | Solar system scanner | `sensor/stellar_scanner` | stars and whole systems: flares, exposure, lanes, other systems (8.8) |
| 5 | Space sensor | `sensor/space_sensor` | anomalies, asteroids, stations, derelicts, wrecks (8.9) |
| 6 | Long-range ship scanner | `sensor/long_range_array` | ships far away, out to other solar systems (8.10) |

The search and survey arrays stay as they are; they are the close-range combat sensors and the only deep scan of a
ship. The fire-control array and structural scanner of 6.3 stay optional extras.

**Where what they learn goes.** Nothing adds a new kind of knowledge. Each feeds one of the three the game already
keeps:

| Where it goes | Fed by |
|---|---|
| **Seat contacts** (other ships, graded BASIC, BETTER, DEEP; ADR-0031, ADR-0039) | warp scanner, long-range ship scanner |
| **The ship's own knowledge**: her charts (ADR-0169) and survey log (8.2) | both planet scanners, solar system scanner, space sensor |
| **The environment sample** (ADR-0180) | solar system scanner's forecasts |

**Rules all six share** (6.2): each is a component found through the sensor capability, needs power, goes blind when
damaged, unpowered, destroyed or too hot, is built in five classes, and pays more power and heat from supercapital up.
Sensors 1 and 6 see ships, so they go through `ScanProgression`, jamming, decoys and cloaks like every array, and use
a `SensorArrayTuning` row. Sensors 2 to 5 do not see ships; they survey places, so they share one small tuning record
of their own (`SurveyInstrumentTuning`: range, what each class reveals, power, heat, cooling, health), checked by the
same sustainability test. **Who runs them:** Science sets them (3.9). **Who reads them:** every officer, on the star
map's PLAN layer (8.12), and Tactical sees everything they find (3.9).

**Inside warp.** A ship in warp sits alone in a sealed slot (ADR-0171 D1), so there is nothing real around her to
sense, and every sensor ignores the corridor sector so ships in warp never see each other. Sensors 3 and 4 read charts
and the catalog, not the space around her, so they keep working in warp: in the last third of a transit they survey
the destination system. That is how "solar system scanning, all in a warp" is read here. It is new: sensors are not
mentioned as working in warp today (Q13).

#### 8.5 Warp scanner (`sensor/warp_scanner`)

**How warp works today, plainly.** A ship charges her warp field from her coils, which takes seconds (6 s plus 3 s a
light-year). The Helm and Engineering confirm, the Helm engages, and after a 3 s spin-up she is moved into her own
sealed slot in "subspace", alone, weapons off, until the trip ends. She comes out at a point the rules fix in advance:
120 km short of a star, ahead of a planet on its predicted track, or where she dropped out.

**What it reads.** A new knowledge field, `WARP_FIELD` (one of the matrix's free entries), and a charging field becomes
a new, loud term in a ship's emission profile.

| Class | Range | What it adds |
|---|---|---|
| Light | 5 km | "WARP FIELD CHARGING" on a contact |
| Standard | 10 km | how full the field is, and the spin-up when it starts |
| Capital | 15 km | her coil class and count (so how fast she will go), and the lane she is lined up on, which your **own** charts turn into a destination: "ALIGNED: BARNARD'S STAR" |
| Supercapital | 30 km | warp wakes kept 15 minutes; a ship dropping out in range is read "ARRIVED FROM [lane]" |
| Strategic | 60 km | wakes kept 30 minutes; her exact transit time (field size and mass), so the intercept is to the second |

Her route and her crew's orders are never told, only what her hull and coils are doing.

**Warp wake.** A contact seen entering warp leaves a marker on the star map: "WENT TO WARP · ALIGNED: BARNARD'S STAR ·
ETA ~1 MIN 40". It is the last reading, aged, as every analysis is (ADR-0039 D6).

**Intercept planner.** Select a wake or a charging contact and press INTERCEPT. From her lane, coil speed and the lane
length it works out where she comes out (fixed by the rules), when, and when you would: "YOU ARRIVE 35 S BEFORE HER".
A capital coil (1.4×) beats a standard one (1.0×); a light one (0.7×) loses to both. GO THERE · INTERCEPT confirms the
route and arms your drive. You drop out first and wait. A crewed ship drops out at rest, so she arrives in front of
your guns. **Pursuit through warp**: a PURSUE (or ENGAGE ALL) order on that contact presses the same keys from its
Helm server seat, so an automated ship follows her across. The Engineering confirmation is still asked of a crew
member at Engineering, as for any warp (ADR-0171).

**Getting into her bubble** and fighting there is planned in 8.15, which changes ADR-0171's rule that
every ship in warp is alone and unarmed. Tracking her along the lane itself stays impossible: 8.15.5 says why.

#### 8.6 Close-up planet scanner (`sensor/planet_scanner`)

For the planet you are at. Today a ship surveys a body just by coming within 60 km of its approach; this scanner sees
more, from further, while she is in its system.

| Class | Range from the body | What it adds |
|---|---|---|
| Light | 100 km | its radiation belt and temperature (ADR-0180 ENV-F2, F4) |
| Standard | 200 km | + every chart site, its known hazards, and the shadow it casts (ENV-F6) |
| Capital | 400 km | + `partial` (suspected) features resolved into known ones |
| Supercapital | 800 km | + ships in orbit, with their tracks to the capture line; re-entry heating along a descent (ENV-F3) |
| Strategic | 1,600 km | + ships on the surface world, as a count and size bands (only if Q9 is yes) |

`hidden` features are never shown, by any class (ADR-0169). Resolving a `partial` one is new (today a survey only
suspects it): Q14. Ships on the surface are in a different world (dimension), and no sensor sees across worlds today:
Q9.

#### 8.7 Far planet scanner (`sensor/deep_planet_scanner`)

For planets far away, including in another solar system. It surveys a body as if the ship had flown to it: its sites,
known hazards and suspected ones, belt and temperature. No class shows ships on it; that is the long-range ship
scanner's job.

| Class | Reach |
|---|---|
| Light | bodies of her own system within 1,000 km |
| Standard | within 3,000 km (Earth to Mars is 3,590 km) |
| Capital | every body of her own system |
| Supercapital | + the bodies of systems one lane out |
| Strategic | + two lanes out |

ADR-0169 says a body is surveyed by going near it, so surveying from afar is a new way in: Q10. The owner asked for it,
so the plan takes it as wanted.

#### 8.8 Solar system scanner (`sensor/stellar_scanner`)

For stars and whole systems. Stars already matter: their heat and radiation hurt ships and crew, and Sol flares every
two hours on a fixed schedule, warned 2 minutes ahead (ADR-0180).

| Class | Flare warning | What it adds |
|---|---|---|
| Light | 5 min | her star's profile: brightness, radiation, the heat and dose at each distance |
| Standard | 10 min | + heat and dose at each point of a planned route, with flares and belts marked |
| Capital | 15 min | + her whole system: security, faction, its lanes and the systems at their far ends |
| Supercapital | 30 min | + systems one lane out: their stars, flares, security and faction; suspected hazards on the lane between |
| Strategic | 60 min | + two lanes out; the galaxy map fills from here |

The flare forecast just reads the existing schedule earlier; nothing random is added. Systems one or two lanes out are
surveyed without going there, the same rule change as 8.7 (Q10). It never reveals a `hidden` feature or a lane nobody
has charted. This is the "galaxy scanning": the galaxy is the navigation catalog (Sol, Alpha Centauri, Barnard's Star,
Vael and their lanes), and this scanner surveys it outward from wherever she is.

#### 8.9 Space sensor (`sensor/space_sensor`)

For everything in space that is not a ship: asteroids and fields, stations, derelicts, wrecks, vessels not bound to a
ship, and anomalies. It fills the ship's survey log (8.2).

| Class | Objects | Anomalies | What it adds |
|---|---|---|---|
| Light | 5 km | 500 m | kind and rough position |
| Standard | 10 km | 1 km | + exact position and size |
| Capital | 20 km | 2 km | + for a station or derelict, whether it shows power or life signs |
| Supercapital | 50 km | 5 km | + an anomaly's kind and strength (the ion current's push) |
| Strategic | 100 km | 10 km | + its exact edge, drawn on the map |

Loot, block contents and interiors are never told; a player finds those by going there.

**Anomalies, plainly.** The game has one hidden thing in space today: the ion current, a patch near the Cradle
asteroid field that slowly pushes a floating player. Nobody can see it until they fly into it, and then only that
player can (ADR-0109). **The owner asked for a sensor that finds them, so the plan changes that rule.** A space sensor
in range finds it before anyone enters it. Still open: does the find go to the whole crew of the ship, or to each
player as today? That is Q5, now worded that way. The plan suggests the whole crew aboard at the time, which is what a
ship's sensor would do.

#### 8.10 Long-range ship scanner (`sensor/long_range_array`)

For ships far away, out to other solar systems. It only listens (always PASSIVE, 360°). It hears a ship's emission
profile, which already counts shields, reactor output, speed and active sensor sweeps, plus the new warp-field term. A
ship running hot, fighting, sweeping or charging a warp field is heard far away; a cold, dark ship is not heard; a
cloaked ship never (ADR-0148). Its best tier is `BASIC`: a bearing, a range band, a size band, moving or not.

| Class | Reach | What it gives |
|---|---|---|
| Light | 50 km | contacts in reach |
| Standard | 200 km | contacts in reach |
| Capital | 1,000 km | contacts in reach |
| Supercapital | 3,000 km, and the systems one lane out | contacts in reach; for each system one lane out, how many ships, their size bands, and warp activity |
| Strategic | 6,000 km, and two lanes out | the same, two lanes out |

Other systems are real places in the one space world, thousands of kilometres from Sol (ADR-0025 sectors), so this is
a long listen, not magic. Seeing ships in another system at all is new: Q15. A deep scan still needs the survey
array's range (up to 19.2 km at strategic): this scanner tells you something is there, and you go and look. Cost: a
query over every ship, once a second, at most `targetsPerArray` results; Phase 7b measures it on the R710.

#### 8.11 The five classes, plainly

Every ship part comes in up to five sizes, called classes (ADR-0070, ADR-0174): **light, standard, capital,
supercapital, strategic**. Light suits a shuttle, standard an escort, capital the Cosco or Tempest, supercapital and
strategic the largest hulls. A class is fixed by which block is placed. A bigger class reaches further, shows more,
lasts longer (health 60, 100, 250, 600, 1,500) and weighs more. From supercapital up it also costs more: ×4 power and
×2 heat at supercapital, ×10 power and ×3 heat at strategic, as every sensor array already does (`SensorArrayTuning`).
Light sensors are one tier shallower, as today: a light survey array cannot deep-scan.

For the six new sensors, each class also **adds a capability**, as the tables above show, and does not only add range.
That is new for sensors (today a class changes range, targets and, for light, the best tier). It is still one rule:
each class's row is fixed data.

The existing arrays, for comparison:

| Array | Light | Standard | Capital | Supercapital | Strategic |
|---|---|---|---|---|---|
| Search | 720 m | 1,200 m | 1,800 m | 3,600 m | 7,200 m |
| Survey (deep scans) | 1,920 m, no deep scan | 3,200 m | 4,800 m | 9,600 m | 19,200 m |

#### 8.12 Tactical planning: one picture

The Helm's star map already shows the ships her crew's sensors hold (ADR-0171, merged by `CrewSensorPicture`). A
**PLAN** layer, for every officer, adds: long-range contacts with how loud each is; warp wakes and charging contacts
with INTERCEPT; scanned planets, stars and systems with their hazards, belts and shadows; the flare forecast and
exposure along the route; the survey log and found anomalies; and, for each, which sensor saw it and how old it is.
Every number comes from the ship's own sensors and charts, never the server's truth. Lumen gets one read tool,
`sensors_long_range`, with a choice of which sensor, and INTERCEPT through its existing navigation tool.

#### 8.13 Tests (Phases 7b and 7c)

- Each sensor's rows in all five classes: every mode sustainable (`SensorSweepTest`, and the same check for
  `SurveyInstrumentTuning`); each class reveals exactly its row and nothing of the next.
- `LongRangeArrayTest`: a cold ship is not heard, a charging field is heard further, a cloaked ship never, the
  corridor sector never; the cross-system summary counts only what is in range.
- `WarpFieldDisclosureTest`: each class shows its row; the destination reads only through the observer's own charts.
- `InterceptPlannerTest`: arrival point and time equal `WarpRuntime`'s own, for star, planet and in-system jumps, at
  each coil class.
- `PlanetScannerTest`, `StellarScannerTest`: survey reach by class; `hidden` never shown; `partial` resolved only from
  capital up (if Q14); the flare forecast equals the environment's schedule.
- `SpaceSensorTest`: anomalies found in range and told as Q5 decides; no loot or block contents ever sent.
- Live: two Endeavours on a dedicated server. One warps to Barnard's Star while the other reads its field, presses
  INTERCEPT, and is waiting at the arrival point first.

#### 8.14 Where the sensors meet existing rules

| What the owner asked | Fits the rules? | Question |
|---|---|---|
| Six separate sensors, five classes each | Yes; each class adding a capability is new for sensors but is fixed data | — |
| Warp scanning and intercept | Yes: one new knowledge field and a new emission term; arrival points are already fixed | — |
| Pursuit across warp by an automated ship | Yes: the same warp keys from the Helm server seat; Engineering is still asked | — |
| Pull her out of warp | Set aside for the warp chase | Q8 |
| Get into her warp bubble and fight there | Changes ADR-0171 D1 and the warp rules; planned in 8.15 | Q11, Q16 to Q18 |
| Planets and systems scanned from afar, the galaxy | Changes ADR-0169 (surveyed by going there) | Q10 |
| Suspected planet features resolved | Changes ADR-0169's concealment rule for `partial` | Q14 |
| Ships on a planet's surface | Sensors do not see across worlds today | Q9 |
| Solar flares, exposure | Yes: reads the existing schedule and law | — |
| Scanning in warp | New: charts and catalog only, never ships | Q13 |
| Anomalies found by sensors | Changes ADR-0109 (found by entering them) | Q5 |
| Ships in other solar systems | New: cross-system listening | Q15 |

#### 8.15 Warp factors and the warp chase: slipstream into her bubble

The owner's words: "I want a thing that you can get in a warp bubble, calculate it, go fast enough, get a slipstream.
[...] their warp bubble going and a slipstream into their bubble. We appear behind or above or below, wherever our
targets go, and we intercept if we have like a faster warp field versus that ship. [...] I want different warps, like
warp 1 to 9 on different ships [...] light could be like only warp 1 through 3, and I want different speeds for that."
And: "You're still in the ship when you do it. [...] if I would be a spectator above the ships, that's what I would
see. [...] They stay inside the ship."

This reopens the warp rule Q11 asked about: the owner wants ships to meet in warp. It is planned as close to the
existing drive as it can be. Every rule it changes is listed in 8.15.6.

##### 8.15.1 Warp factors 1 to 9

Warp coils already come in all five classes, each with a speed (`WarpCoilRatings`): 0.7× light, 1.0× standard, 1.4×
capital, 1.7× supercapital, 2.0× strategic, against a standard coil's light-year in 30 s. (`docs/warp.md`'s table still
lists only three classes and must be brought up to date.) The plan puts nine warp factors on top of that, so **each
class's top factor is exactly today's speed**, and nothing gets faster than it is now:

| Warp factor | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 |
|---|---|---|---|---|---|---|---|---|---|
| Speed | 0.3× | 0.5× | 0.7× | 0.85× | 1.0× | 1.2× | 1.4× | 1.7× | 2.0× |
| Light coils | ✓ | ✓ | ✓ top | | | | | | |
| Standard | ✓ | ✓ | ✓ | ✓ | ✓ top | | | | |
| Capital | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ top | | |
| Supercapital | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ top | |
| Strategic | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ | ✓ top |

The owner gave light (1 to 3). The other four rows are the suggested answer (Q16).

- **Cost.** A lower factor is slower but cheaper and cooler: sustain watts and coil heat scale with the square of the
  factor's speed against the class's top speed, so the top factor costs exactly what warp costs today. Running at the
  top factor is how a ship overheats her coils, and the existing overheat drop-out applies.
- **Mixed coils.** A hull with coils of several classes is capped at the top factor of her lowest working class, so one
  strategic coil cannot lift a light hull to warp 9 (Q18). A coil destroyed in transit can lower her cap, and the drive
  drops to it.
- **Orders.** The Helm sets the factor on the warp panel (WARP 1 to 9, only her available ones lit) before ENGAGE, and
  may change it **during** a transit: a new station command, `warp.set_factor`, under the Helm lease. The ETA and the
  lane run follow the new speed from that tick, and the journal records it so a crash replays it.

##### 8.15.2 The chase: how a slipstream works

1. **Read her.** Your warp scanner (8.5) reads her at capital class or better: her lane and her coil class. Once she
   has gone, the reading lives on as her **warp wake** (15 or 30 minutes at supercapital and strategic, the time her
   wake can be followed).
2. **Calculate.** Select the wake and press SLIPSTREAM. The planner knows when she left, her factor (read at capital,
   or assumed her class's top if unread), the lane's length, and your available factors. It works out whether, and
   when, you catch her: you catch her if your factor is higher than hers and the catch comes before her trip ends.
   "HER WARP 5 · YOURS 7 · CATCH IN 18 S, 62% DOWN THE LANE." If you cannot catch her, it says so and offers
   INTERCEPT (8.5): arrive where she comes out.
3. **Choose where you appear:** BEHIND, ABOVE or BELOW her, 400 m off her hull, clear of it.
4. **Go.** Your drive arms, charges and engages as any warp does (Engineering still confirms if crewed). Your transit is
   on her lane, at your factor. The planner re-checks every second. If she raises her factor until she is as fast as
   you or faster, the catch fails and you go on to her arrival point.
5. **Join.** At the catch, your hull is moved into **her** subspace slot by the same fenced native move that put you in
   your own (`beginFencedMove`), at the chosen place. Her bubble now holds both ships. From then on you ride her
   transit: her lane, her factor, her hazards.

##### 8.15.3 Inside her bubble

- **Both ships are free to fly and fight inside it.** Today a ship in warp is held still (`setStatic`) with weapons,
  flight, tractors and transporters off. In a bubble holding two ships, **flight, sensors and weapons switch on**,
  between those ships only (the suggested answer to Q17; the owner asked to intercept and kill this way). Tractors and
  transporters stay off.
- **The bubble has an edge,** 1,500 m from her. A ship that flies past it is dropped out of warp at the lane point
  where the bubble was, as a player who steps out of a bubble is today.
- **How it ends:**
  - **She arrives:** every ship in the bubble comes out at her arrival point together, in the same places relative to
    her, so the fight goes on in real space.
  - **She aborts:** the bubble drops out, and both ships with it, at that lane point.
  - **Her coils are destroyed or overheat:** her bubble collapses (the existing drop-out), and both drop out together.
    That is how a pursuer forces a fight into real space.
  - **You abort:** you drop out alone at that lane point.
- **Hazards** are hers: you meet the ones left on her lane from the join on.
- **Your coils** keep your own bubble's place in the journal, so if you leave hers you are not stranded.

##### 8.15.4 What the crew see, from inside their own ship

Nobody is moved to an outside view. Every player stays aboard, at their station, and sees through the windows, the
viewscreen and their consoles:

- **Before the catch:** the warp tunnel (ADR-0171 Amendment 6) on every window. Ahead in it, her bubble as a bright
  knot that grows as you close. The HUD strip and warp panel read "PURSUIT · HER WARP 5 · YOURS 7 · CONTACT 14 S".
- **The join:** the tunnel bends into a slipstream, a ribbon of light, that pulls into her bubble. Then her hull
  appears for real beside you, where you chose.
- **In her bubble:** her ship, as solid as in space; the bubble wall shimmering 1,500 m out; the tunnel beyond it.
  Consoles work as in a fight in space.
- **Her crew** hear "WARP BUBBLE BREACHED · VESSEL IN SLIPSTREAM" and see your hull appear. If they have a warp
  scanner, they see you coming first: "VESSEL CLOSING IN SLIPSTREAM · CONTACT 14 S".

##### 8.15.5 What really happens in the world (the spectator's view)

What the owner described as "a spectator above the ships" is what the game world must actually hold:

- **At the departure point:** her bubble forms and flashes off along her lane's heading. Later, yours forms and flashes
  off along the same line, trailing a slipstream ribbon.
- **In subspace:** her slot holds both hulls, the bubble's wall and your slipstream ribbon trailing into it. These are
  real things in the world, drawn for anyone there, including a third player aboard either ship.
- **At her arrival:** both bubbles break open together and both ships appear at her arrival point.

**What cannot be done, and why.** A spectator floating on the lane between two stars sees nothing go past. In the game
a ship in warp does not physically fly the lane: at warp speed she would cross thousands of kilometres a second, and
neither Minecraft nor Valkyrien Skies can load or simulate the world that fast. The trip happens in subspace, and the
lane is a line on the map. The chase is therefore real in subspace and at both ends, not along the lane itself.

##### 8.15.6 Rules and decisions this changes

| Rule | Today | Planned |
|---|---|---|
| ADR-0171 D1: one ship to a slot, held still | each ship alone in her own slot, `setStatic` | two or more ships may share a bubble, free to fly |
| "Weapons, flight, tractors and transporters are off in warp" (ADR-0171, `docs/warp.md`) | all off | flight, sensors and weapons on between ships sharing a bubble; the rest still off |
| Sensors ignore the corridor (8.4) | all of it | all but the ships in your own bubble |
| The coil speed table | one speed per coil class | nine factors, each class's top factor equal to today's speed |
| Warp orders | ARM, CONFIRM, ENGAGE, ABORT, RESUME, RETURN | + SET FACTOR (also in transit), SLIPSTREAM |
| ADR-0171 D5 hazards fixed per transit | each ship meets her own | a ship that joins a bubble meets its owner's remaining ones |
| Warp journal and recovery (`WarpRecovery`) | one ship, one slot | a shared bubble recovered as one: every ship in it placed again or dropped out together, never duplicated, after a crash at any stage |
| Bubble edge (`docs/warp.md`, "Who goes with her") | players only | hulls too |
| Q8 interdictor, Q11 meeting in warp | Q8 proposed, Q11 not planned | Q11 answered yes; the interdictor is set aside (Q8) |

Server cost: a shared bubble is two active hulls in one slot, as a fight in space is. The corridor sector's chunks are
already loaded for a slot, so nothing else is loaded.

#### 8.16 Science's screen: one map that grows with her sensors

The owner's words: "an intuitive way for Science to find. Like a battle space or something. [...] Really intuitive,
really nice. You can select solar system [in a] zoomed-out view. Select planets if it has the far range sensors. It
levels up with each level of your sensor, and what sensors you have. If you have more sensors, it unlocks more
screens and makes it way more powerful."

**How it looks is the owner's design.** A playable design demo of the Tactical and Science screens is being made
separately. Once the owner is happy with it, Voidcraft copies that design exactly. This plan fixes **what each screen
shows and what unlocks it**, not its layout, colours or motion, so the design can be dropped in without changing the
plan. Phase 7e waits for the approved design.

**One map, zoomed in and out.** Science opens on a battlespace around the ship and zooms out by levels. Each level is a
screen, and each unlocks when the ship has the sensor it needs:

| Zoom level | What it shows | Unlocked by |
|---|---|---|
| **Ship** | the hull, her sensors, what each is doing, their cones, heat and power | always |
| **Battlespace** (a few km) | contacts from the search and survey arrays, scan progress, decoys and doubtful contacts, the regional scan of a big hull (4.2) | search and survey arrays |
| **Local space** (to 100 km) | rocks, stations, derelicts, anomalies | space sensor; reach by its class (8.9) |
| **Long range** (to 6,000 km) | far ship contacts and how loud each is | long-range ship scanner (8.10) |
| **Planet** (select a planet) | its sites, hazards, belt, temperature, ships in orbit | close-up planet scanner (8.6) |
| **System** (select a system) | the star, its planets, flares, route exposure, lanes | solar system scanner (8.8); planets in it are selectable only with the far planet scanner (8.7) |
| **Galaxy** | the systems around her, out one or two lanes | supercapital or strategic solar system scanner |
| **Warp** overlay (on any level) | charging fields, wakes, INTERCEPT and SLIPSTREAM solutions | warp scanner (8.5, 8.15) |

- **It levels up with each class.** A screen the ship lacks the sensor for is shown locked, with the sensor it needs
  ("FIT A SPACE SENSOR"). A screen she has shows everything her best sensor's class allows, and greys out what the next
  class would add ("CAPITAL: POWER AND LIFE SIGNS ON DERELICTS"). So a crew sees at once what an upgrade buys.
- **More sensors, more power.** Two sensors of a kind cover more sky or follow more things at once, as two arrays do
  today. The map always says which sensor saw each thing and how old it is.
- **Selecting.** Click a system, planet, object or contact to select it. Then Science can point a sensor at it, mark it
  for Tactical, set it as the Helm's navigation target, or open INTERCEPT. Each is an existing or planned station
  command, so the server still decides.
- **Tactical sees the same map** (3.9), and Lumen reads it through `sensors_long_range`.

#### 8.17 Fitting the Endeavours with every new sensor

The owner asked for the Endeavours to get all the new sensors. Each of the five Endeavours gets one of each of the six
(8.4), in her own class, beside the search and survey arrays she already has:

| Ship | Class of the new sensors | Her plant (four cores) | Warp factors | Extra sensor draw |
|---|---|---|---|---|
| Endeavour (1) | standard, like her current arrays | 4,096 W | 1 to 3 (light coils) | ~730 W (about 18% of her plant) |
| Endeavour 2 | capital | 16,384 W | 1 to 7 | ~730 W (about 4.5%) |
| Endeavour 3 | standard | 4,096 W | 1 to 5 | ~730 W (about 18%) |
| Endeavour 4 | supercapital | 65,536 W (about 59,000 coolable) | 1 to 8 | ~2,920 W (about 5%) |
| Endeavour 5 | strategic | 262,144 W (about 210,000 coolable) | 1 to 9 | ~7,300 W (about 3.5%) |

- **Power.** The suggested standard draws are 120 W for the warp scanner, 80 W for the close-up planet scanner, 150 W
  for the far planet scanner, 100 W for the solar system scanner, 80 W for the space sensor and 200 W for the
  long-range ship scanner, 730 W in all. That is the same at light and capital (today's rule, R19 of the five-class
  plan), ×4 at supercapital and ×10 at strategic. On the standard Endeavours that is a real share of the plant, so each
  sensor can be switched off from Science, and the Ship zoom level shows what each one draws. Phase 7f checks her power
  budget in combat (shields, weapons and sensors at once) with the allocator's own test.
- **Heat.** Each sensor has its own heat and cooling, as every array does. Nothing adds to the hull's heat.
- **Space.** Each sensor is one block. Six blocks fit on her 2,388-block hull. She stays under the planet-crossing
  limit of 4,096 blocks in 16 shipyard columns (ADR-0170 Amendment 1). The directional ones (warp scanner and the two
  planet scanners) face the bow beside her survey array; the long-range ship scanner and space sensor see all round, so
  they go anywhere on the conduit. Each is wired to her trunk through a breaker, as her arrays are.
- **How.** `EndeavourHull` places the standard blocks, and `EndeavourRefit` already swaps every graded family to the
  hull's class for Endeavours 2 to 5, so each new sensor family is added to its table. `ScenarioDefaultCastSnapshotTest`
  and the five Endeavours' fingerprints change, deliberately, in the same commit as their new tests.
- **Endeavour 1 is the slowest at warp.** Her coils are light, so she reaches only warp 3. Refitting her with standard
  coils would give her warp 5; that is a change to her design and is left to the owner (Q19).

---

## 9. Owner decisions

The owner's answers so far, then the questions still open. Each open question has a default, which is what the plan
does until it is answered, and names the record it would amend.

### 9.1 Answered

| # | Question | Answer |
|---|---|---|
| Q1 | Should a Tactical seat by itself see and aim at power, shields and engines? | Yes. Tactical picks the system itself (3.4). |
| Q6 | Should an order keep firing at a ship already out of the fight? | The gunner chooses DISABLE or DESTROY for each target, up to the whole ship (3.8.5, R4). |
| Q7 | Should Tactical see Science's other deep facts (frequency, face charges, reactor output, crew)? | Yes, everything (3.9, R1 to R3). |
| Q8 | Should players build a warp interdictor? | Set aside: the owner chose the warp chase instead (8.15). |
| Q10 | Should planets and systems be surveyed from afar? | Yes, by the far planet and solar system scanners (8.7, 8.8, R7). |
| Q11 | Should ships be able to meet, or fight, inside warp? | Yes, by slipstream (8.15, R12 to R15). |
| Q12 | "One warp that levels up": the warp scanner's classes, or warp drives? | Both: the scanner levels up by class, and drives get warp factors 1 to 9 (8.5, 8.15.1). |

### 9.2 Open

| # | Question | Default without an answer | Record it would amend |
|---|---|---|---|
| Q2 | May Tactical and Science seats receive the transporter's appearance shell for capital contacts, with materials reduced to five coarse classes? | **Yes** (changed in revision 7): the owner asked for picked parts lit at their own cells (3.8.6), and only the shell carries the origin that places them. Without it, parts are listed, not placed. | ADR-0152 Amendment 19 (who receives `hull_appearance`), ADR-0134 D2 (no scale) |
| Q3 | Should the Target page turn the hologram with the target at DEEP while a lock holds, as the transporter does? | Yes, but only once #507's decoy-orientation work is done. | ADR-0134 D6 |
| Q4 | Against a target that is not firing on her, should ENGAGE ALL hold a bearing on the attack face instead of circling? | No. She circles, as ADR-0093 decided. Phase 0 measures both and reports. | ADR-0093 D2 |
| Q5 | **Anomalies** (the ion current, an invisible patch of space near the Cradle that pushes a floating player): the owner asked for a sensor that finds them, which changes ADR-0109. Still open: when a ship's space sensor finds one, does the whole crew aboard learn it, or only each player as today? | The whole crew aboard at the time. | ADR-0109 slice 3 |
| Q9 | Should sensors in space see ships on a planet's surface (a different world)? | No. Surface and space stay separate worlds to sensors. | ADR-0163, ADR-0170 |
| Q13 | May the far planet and solar system scanners survey the destination system during a warp transit (charts only, never ships)? | Yes. | ADR-0171 D1 |
| Q14 | May a capital-or-bigger close-up planet scanner turn a suspected (`partial`) feature into a known one? | Yes; `hidden` stays hidden. | ADR-0169 |
| Q15 | May the long-range ship scanner count ships in systems one or two lanes away? | Yes, at BASIC and as counts and size bands only. | none written; new |
| Q16 | Which warp factors do standard, capital, supercapital and strategic coils reach? (Light: 1 to 3, the owner's.) | Standard 1 to 5, capital 1 to 7, supercapital 1 to 8, strategic 1 to 9, each top factor equal to today's speed. | ADR-0171 |
| Q17 | Inside a shared warp bubble, may the ships fly and fight? | Yes: flight, sensors and weapons on between them; tractors and transporters off. | ADR-0171 D1 |
| Q18 | A hull with mixed coil classes: which factors? | The top factor of her lowest working class. | ADR-0171 |
| Q19 | Should Endeavour 1 be refitted with standard coils (warp 5) instead of light ones (warp 3)? | No; she stays as designed. | `EndeavourHull` |

---

## 10. Phases

Each phase is one issue and one pull request, in order. Each is shippable alone.

### 10.1 Build rule: strict test-driven development

The owner's rule for this plan (2026-12-26). Every piece of every phase, the warp work included, is built test first:

1. **Red.** Write the test for the next small behaviour, run it, and see it fail for the right reason. Commit it on
   its own ("test: ... (red)"), as the environment work did (#1033 to #1041: a red commit before each green one).
2. **Green.** Write the least code that makes it pass, and run the whole module's tests. Commit.
3. **Refactor** with every test green, then run `./gradlew build`.

No production code is written before a failing test asks for it. A pull request lists its red and green commits in
pairs. A live check (a smoke script or a real-client capture) comes after the in-process tests it builds on are green,
and its judge script is written, and seen to fail on a seeded defect, before the feature it judges. A phase's test
list in its section is the order its red tests are written in.

### 10.2 The phases

| Phase | What | Depends on | Changes a rule? |
|---|---|---|---|
| **0** | **Measure the problem.** Extend `CoscoDuelIntegrationTest` and `verification/duel/` to record, for an Endeavour on ENGAGE ALL against an uncrewed Cosco (shields up and down, five minutes): distinct cells struck, hits per cell, cells destroyed by material, components damaged, which shield faces drained, and the doctrine aspect. Do the same with the aim held fixed by hand. This is the before half of every later claim. | — | no |
| **1** | **Hold the aim in the target's frame** (3.3) and the automatic `AREA` for big hulls, with ENGAGE ALL's re-lay on misses (5.1). The Cosco case is fixed here. | 0 | no |
| **2** | **`AimSpec`, Tactical sees everything (3.9), Tactical system targeting and the targeting computer UI** (3.1, 3.2, 3.4, 3.5, 3.6): areas, mounts, weak points, core systems, subsystems, Science's mark, guided rounds, Lumen; the ADR amending ADR-0039 D7. On a small hull it works at once; on a big hull it covers what Phase 3's regional scans resolve. | 1 | yes, as the owner answered Q1 |
| **3** | **Regional analysis of big hulls** (4.2–4.5) and everything a scan can see (3.8.4): the survey index, `POWER_PLANT`/`POWER_STORAGE`, the map channel in chunks, power networks (3.8.3), the SCAN page. | 2 | yes, for Tactical seeing networks (Q1) |
| **3b** | **Target sets** (3.8.1, 3.8.2, 3.8.6): pick blocks, classes and networks on the hologram; FOCUS and SPREAD; DISABLE and DESTROY, up to the whole ship (3.8.5). | 3 | yes (R4) |
| **4** | **ENGAGE ALL aims at what ends the fight** (5.2), from its own Tactical seat. | 3 | no |
| **5** | **Capital holograms** (7): markers and regions on the silhouette (default), the appearance shell if Q2 is accepted, orientation if Q3 is, the #507 measurements. | 3 | Q2, Q3 |
| **6** | **New sensors** (6.3), one issue each: fire-control array, structural scanner. (The long-range array moved to 7b.) | 3 for the structural scanner, none for the others | no |
| **7** | **Scanning in space** (8.1 to 8.3): the survey log. | — | Q5 only if accepted |
| **7b** | **Survey sensors** (8.6 to 8.10): close-up and far planet scanners, solar system scanner, space sensor, long-range ship scanner, all five classes; the corridor kept blind. | 7 | Q5, Q9, Q13 to Q15 |
| **7c** | **Warp scanner and interception** (8.5, 8.12): `WARP_FIELD`, the charging-field emission term, warp wakes, the intercept planner, pursuit through warp, the star map's PLAN layer. The interdictor's own ADR if Q8 is yes. | 7b | Q8 |
| **7d** | **Warp factors and the warp chase** (8.15): factors 1 to 9 and SET FACTOR, SLIPSTREAM, the shared bubble, its edge and endings, the crew's view, the world's effects, crash recovery of a shared bubble. Its own ADR, amending ADR-0171. | 7c | yes (8.15.6; Q16 to Q18) |
| **7e** | **Science's map** (8.16), to the owner's approved design. | 7b, 7c, the design | no |
| **7f** | **The Endeavours fitted** (8.17) with all six sensors. | 7b, 7c | Q19 only if Endeavour 1's coils change |

### 10.3 Definition of done, for every phase

A phase is done only when all of these hold, and its pull request says which were run and how:

1. Its issue has the full contract (`AGENTS.md`): context, scope, non-goals, prerequisites, invariants, acceptance
   criteria, tests, performance, multiplayer and authority, and definition of done.
2. Every behaviour was built red, then green (10.1), and its tests are in the list of its section.
3. Any rule it changes has its ADR accepted (section 12), and the switch that turns it off works (13.4).
4. The shared work of section 13 that applies to it is done: saving, wire versions, Lumen, assets, inspectors,
   Windows and Linux.
5. The verification below passes, with the exact commands named.
6. Measured costs are recorded with fixture, hardware and percentiles; nothing is claimed faster unmeasured.
7. An independent review by a separate agent context, with its own brief, found issues that were fixed and re-run.
8. The documentation below is updated, and `README.md` and `VISION.md` where the phase changes what they claim.

### 10.4 Verification for every phase

The baseline set in `AGENTS.md`: `./gradlew build` (with `checkFormat`, both architecture gates and
`ClientAssetCompletenessTest` for new blocks), `./gradlew capitalScenarioTest` for anything that touches the Cosco or
the Tempest, `scripts/dedicated-server-smoke.sh`, and the phase's own tests above. A live check for phases 1, 2 and 4
uses `verification/duel/` and `verification/tactical-holo/capture.sh`. Phase 5 adds the real-client hologram capture,
phase 7 adds the space-content smoke, and phases 7b to 7f add their own live checks: two
Endeavours on a dedicated server with two real clients for the intercept and the warp chase (one reads, chases and
joins; one flees), with a fault matrix that kills the server at every stage of a chase, and a real-client capture of
Science's map at each unlock. Every phase also gets an independent review by a separate agent context with
its own brief, per `AGENTS.md`.

The new stores touch the file system, so the Windows and Linux rule applies (13.8).

### 10.5 Documentation each phase updates

`docs/tactical-console.md` (aim keys, Target page), the Science console's section of the same doc and
`docs/command-experience.md`, `docs/lumen.md` (tools), `docs/dev-commands.md` (`inspect combat`'s aim lines; a new
`/voidcraftdev inspect scan <ship> <contact>` read of the regional analysis, permissioned like `inspect lock` because it
names a target), an ADR for each phase that makes a decision (every row of section 12), `docs/warp.md` (factors, the
chase, and its stale three-class speed table), `docs/navigation.md` and `docs/space-content.md` (surveys from afar,
anomalies), `AGENTS.md`'s developer-tooling pointers, and `README.md` and `VISION.md` where a phase changes what they
claim.

---

## 11. Performance and authority

- **Server work** is bounded per phase. Phase 1 adds one target-local point per face per designation and no block
  reads. Phase 3 adds one incremental index per ship, maintained from component commit events, and one bucket read per
  deep scan. The sweep's existing budgets (`SensorSweepBudget`) are unchanged. Phase 5 uses the shell service's
  existing budget. Phase 7 checks each ship's arrays against the content index once a second, under a per-tick cap.
- **Network:** the map channel at most 2 KiB a second per observer; shells within ADR-0154's pacing; nothing new in the
  per-tick Science report beyond one existence entry.
- **Authority:** every aim is resolved on the server from the seat's own knowledge. The client sends a region number,
  an index or a class, and the server validates it. No client ever holds another ship's component identity, true pose
  or block contents.
- **Multiplayer:** two Tactical seats on one ship each keep their own aim and target set. Science's mark is visible to
  every Tactical seat on her ship. Nothing reaches another ship's crew.
- **Target sets** cost at most eight candidate points a press within ADR-0093's 96 traces, and at most 64 entries
  and four rules a seat (3.8.1).
- **The six space sensors** each run within the sweep's budgets; the survey instruments check the content index and
  charts once a second under a per-tick cap; the long-range query is once a second with bounded results (8.10).
- **The warp chase** is decided on the server: the catch is computed from the journal and the factors, never from a
  client; the fleeing ship's route and orders are never sent to anyone. A shared bubble is at most four ships, and
  the existing cap of 32 players and 64 entities applies to the bubble as a whole. It costs what a fight in space
  between those ships costs; its slot's chunks are already loaded.
- **Science's map** is drawn on the client from what the seat was sent; zooming sends nothing new until a sensor finds
  something. Its frame time is measured against the console's 2.0 ms target in Phase 7e.

---

## 12. Rule-change register

Every accepted rule or decision this plan changes, in one place. Each is written as an ADR (or an amendment) in the
phase named, and nothing that depends on it is built before that ADR is accepted.

| # | Rule today | Change | Why (owner's request) | ADR to write or amend | Phase |
|---|---|---|---|---|---|
| R1 | Deep facts are split by role: Science sees how a ship works, Tactical sees mounts and weak points (ADR-0031 matrix) | WEAPONS seats are given every SENSORS field | Q1, Q7: "I want tactical all" | ADR-0031, ADR-0039 D7 | 2 |
| R2 | Tactical may name only mounts and weak points (ADR-0039 D7) | Tactical may name any subsystem it was told | Q1, Q7 | ADR-0039 D7 | 2 |
| R3 | Sensor commands are Science's (`sensor.set_mode`) | Tactical gets SCAN TARGET (one survey array on its target) and the fire-control array's mode | 3.9 | ADR-0039 | 2, 6 |
| R4 | Every automation stops at a ship out of the fight (ADR-0121 D9) | DISABLE SHIP goes on until weapons, engines and power are all gone; DESTROY SHIP until the hull is gone. ENGAGE ALL and PURSUE are unchanged | Q6: disable or destroy, chosen | ADR-0121 D9 amendment | 3b |
| R5 | A deep scan resolves one fixed window of 16 parts | A big hull is analysed region by region until every part is known | "everything the scanners can scan" | ADR-0039 amendment | 3 |
| R6 | Hidden anomalies are found by entering them, per player (ADR-0109 slice 3) | The space sensor finds them in range; who learns it is Q5 | "a space sensor for anomalies" | ADR-0109 amendment | 7b |
| R7 | A place is surveyed by going there (ADR-0169) | Planets and systems are surveyed from afar by the far planet and solar system scanners | "scan a planet from another solar system", galaxy scanning | ADR-0169 amendment | 7b |
| R8 | A `partial` chart feature is only ever suspected (ADR-0169) | A capital-or-bigger close-up planet scanner resolves it (if Q14) | planet scanning | ADR-0169 amendment | 7b |
| R9 | No sensor sees across solar systems | The long-range ship scanner counts ships one or two lanes out (if Q15) | "long range ship across solar systems" | new ADR (sensors) | 7b |
| R10 | Sensors are not said to work in warp | The far planet and solar system scanners survey the destination during a transit, charts only (if Q13) | "solar system scanning, all in a warp" | ADR-0171 amendment | 7b |
| R11 | Each warp coil class has one speed | Warp factors 1 to 9; each class's top factor equals today's speed; the Helm may change factor in transit | "warp 1 to 9 [...] light only 1 to 3" | ADR-0171 amendment | 7d |
| R12 | One ship to a warp slot, held still (ADR-0171 D1) | Ships may share a bubble by slipstream and fly in it | the warp chase | ADR-0171 D1 amendment | 7d |
| R13 | Weapons, flight, tractors and transporters are off in warp | Flight, sensors and weapons on between ships sharing a bubble (if Q17) | "intercept them and kill them" | ADR-0171 amendment | 7d |
| R14 | A transit's hazards are fixed for that ship (ADR-0171 D5) | A ship that joins a bubble meets its owner's remaining hazards | the warp chase | ADR-0171 amendment | 7d |
| R15 | The warp journal recovers one ship in one slot | It recovers a shared bubble as one, every ship placed once | the warp chase | ADR-0171 amendment | 7d |
| R16 | A sensor class changes range, targets and (for light) best tier | Each class of the six new sensors also adds a capability, as fixed data | "it levels up with each level" | ADR-0174 amendment | 7b |

Not changed, though asked about: **ships on a planet's surface stay invisible from space** unless Q9 is answered yes,
and **a ship flying along a lane between stars cannot be watched**, because the trip happens in subspace (8.15.5).

---

## 13. Work every phase shares

What each phase must carry besides its own feature, so nothing is left half done.

### 13.1 Saving and migration

- **What is saved.** Designations, aims and target sets are desired state on a seat and are not saved: they end with
  the seat, as today (ADR-0039 D10). The new saved state is: `SpaceSurveyLog` (8.2), per-ship anomaly finds (8.9, as
  Q5 decides), the warp journal's new fields (factor, shared bubble, chase state; 8.15), and nothing else.
- **How.** Each store uses the existing durable-file pattern: write to a temporary file, force it, move it into
  place, and tolerate the missing directory force on Windows (`DurablePlanetFileWindowsTest` is the model). Each
  carries a schema version. A file the server cannot read, or from a newer version, is set aside or left byte for
  byte, and the feature it feeds is held off for that run, as `warp.dat` already is.
- **Migration.** `warp.dat` gains a schema version: an old file reads as factor = the class's top factor and no shared
  bubble, so a world saved mid-transit before the change arrives as it would have. A test loads a pre-change file.

### 13.2 Wire and codec versions

- `TargetSelectionPayload` gains the aim and target set as appended, versioned fields; an old payload decodes as today
  (3.1).
- The contact codec's field entries: `SUBSYSTEM_MAP` and `WARP_FIELD` take 2 of the 7 free, leaving 5
  (`KnowledgeBudgetCostTest` checks the total stays at or below 128).
- New channels (`voidcraft:subsystem_map`; the Science map's data) carry a version byte and refuse an unknown one.
- The warp panel's status payload gains factor, pursuit and bubble fields, version bumped.
- Every client read of a class from a block id handles all five classes (the five-class plan's R4 and R8 defects are
  checked for each new sensor's block).

### 13.3 Lumen

The owner's rule (2026-11-28): every new console action is a Lumen tool through `ConsoleActionTool`, folded into
existing tools, with the catalog under `LumenReply.MAX_TOOLS` (96).

| Feature | Lumen | How |
|---|---|---|
| Aims, target sets, stop points, DISABLE/DESTROY SHIP | yes | `weapons_designate` gains `aim`, `target_set` and `stop` choices |
| SCAN TARGET, scan focus | yes | `sensors_set_mode` gains `scan_target` and `focus` |
| Science's mark | yes | `sensors_mark` |
| Six space sensors, Science's map | yes, read | `sensors_long_range` with a choice of sensor or zoom level |
| INTERCEPT, SLIPSTREAM, warp factor | yes | the existing navigation and warp tools gain `intercept`, `slipstream` and `factor` |

Net change: two new tools (`sensors_mark`, `sensors_long_range`); everything else is a choice on a tool that exists.
Each action is the station command a console key sends, so every lease, role and consent still decides it.

### 13.4 Operators' switches

Each feature that changes a rule can be turned off by a server operator without a rebuild, in the config file of its
system, with a `-D` kill switch for a whole family:

| Key (file) | Default | Turns off |
|---|---|---|
| `targeting.destroy_ship` (`voidcraft-combat.properties`, new) | true | DISABLE SHIP and DESTROY SHIP past mission kill (R4) |
| `sensors.cross_system` (`voidcraft-sensors.properties`, new) | true | R9 |
| `sensors.anomaly_detection` | true | R6 |
| `sensors.survey_from_afar` | true | R7, R8 |
| `warp.factors` (`voidcraft-warp.properties`) | true | R11 (every ship flies at its class's top factor, as today) |
| `warp.chase` | true | R12 to R15 |
| `-Dvoidcraft.warp.chase=off`, `-Dvoidcraft.sensors.space=off` | on | the family, whatever the files say |

A bad file leaves the feature off and says why at boot, as `voidcraft-collision.properties` does.

### 13.5 Matches, sides and ownership

- **Damage claims still decide** whether a shot may damage a ship (ADR-0067, ADR-0123, ADR-0160): a target set or
  DESTROY SHIP never fires on an ally, a ship outside the match, or a protected ship. A refused shot reads as today
  (`FRIENDLY_FIRE`, `NOT_IN_MATCH`).
- **In a Fleet Battle** warp is already refused by match policy (ADR-0171), so the warp chase never runs in a match.
  DISABLE and DESTROY work there; the match's own outcome (ADR-0120 D4) still decides who won.
- **Survival ships:** a crew's ship is shot only where claims allow, as today.

### 13.6 Assets, sounds and the client

- **Blocks.** Six new sensors in five classes is 30 blocks, each with a blockstate, model, lang key and texture
  (`ClientAssetCompletenessTest`). The models are generated by a script, as the warp coils and transporter parts are
  (`scripts/render-sensor-blocks.py`, new, with `--check` run by `checkAssetPipeline`).
- **Sounds.** New combat cues (lock on a system, target disabled, slipstream join, bubble breached, factor change) each
  need a sound event, a `sounds.json` entry, a subtitle and mono Ogg files (`docs/combat-audio.md`). The owner judges
  sound by ear; no measurement is offered as proof that a sound is right.
- **Accessibility.** Every highlight, lit block and status colour on the hologram and the Science map has the existing
  colour-safe palette and text alternatives; the slipstream and bubble effects honour reduced motion and flash.
- **Obfuscation.** Every new mixin, record and screen is added to the obfuscation inventory
  (`./gradlew writeObfuscationInventory`, reviewed); `ObfuscationInventoryTest` fails otherwise.

### 13.7 Developer tooling

Each phase adds a read-only inspector and documents it in `docs/dev-commands.md`, with a pointer in `AGENTS.md`:
`/voidcraftdev inspect scan <ship> <contact>` (regions, depth, ages; permissioned and audited like `inspect lock`,
because it names a target), `inspect targetset <ship>` (each seat's set, stop points and what is left),
`inspect sensors <ship>` (every sensor, its class, mode, heat and draw), and `inspect warp <ship>` gains factor,
pursuit and bubble lines. `/voidcraftdev warp <ship> factor <n>` and `... slipstream <target>` drive the warp work
headless. New station commands join the Bug Recorder's server trace automatically (ADR-0159).

### 13.8 Windows and Linux

The new stores (13.1) touch the file system, so the owner's rule of 2026-11-29 applies: a Java test injects the
exception Windows throws (an `AccessDeniedException` from opening a directory) and the Linux behaviour, the whole
suite runs, and each pull request says which platforms were actually run and asks the owner for a Windows run when
none was. Nothing else here touches processes, sockets or native libraries.

---

## 14. Risks

| Risk | What could go wrong | How the plan meets it |
|---|---|---|
| Holding the aim may not breach | Armour, shields and the doctrine's aspect could still keep cells from piling up | Phase 0 measures first; Phase 1's acceptance is cells destroyed, not shots fired |
| Tactical overshadows Science | With every fact, Tactical could make Science pointless | 3.9: Science runs every sensor, every regional scan, decoy work and all exploration |
| A Cosco's map is large | 41,293 parts and 35,795 conduit cells on the wire and in memory | chunked channel (4.4), per-observer cap of 65,536 entries (3.8.4), measured in Phase 3 |
| DESTROY on capital hulls | Hours of fire; heavy block removal | damage budgets unchanged (ADR-0027); a cut hull stays one ship, because Valkyrien Skies does not split it reliably (`docs/design/collision-destruction-master-plan.md`), so DESTROY keeps working on it |
| Shared bubbles break recovery | A crash with two ships in one slot could lose or duplicate one | R15; a fault matrix (kill the server at every stage of a chase) before Phase 7d merges, as the warp work already has |
| Long-range queries cost the server | A 6,000 km query each second | once a second, bounded results, measured on the R710 in Phase 7b |
| Too many tools for Lumen | The catalog's cap of 96 | 13.3 adds two tools |
| Sensors leak through the corridor | A 120 km listener could hear neighbouring warp slots 20 km apart | the corridor sector is excluded from every query, tested (8.4, 8.13) |
| Design churn on the screens | The owner's design demo may change the screens late | 8.16 fixes content and unlocks, not layout; Phase 7e waits for the approved design |

---

## 15. What this plan does not do

- It does not add damage, weapons or armour numbers; the fix is where shots land (1.6).
- It does not let a sensor see through a cloak, see inside a hull beyond ADR-0155's rule, or read loot and block
  contents.
- It does not make anything faster than light other than what warp already is, and does not let anyone watch ships
  along a lane between stars (8.15.5).
- It does not add NPC crews or enemy AI (#46, #47); automations stay scripted station commands.
- It does not change ENGAGE ALL's circling unless Q4 says so.
- It does not build a warp interdictor (Q8, set aside).
- It does not choose the screens' look; that is the owner's design (8.16).

---

## Appendix A. Revision history

| Rev. | What changed |
|---|---|
| 1 | Root cause (section 1) and the first plan: aim held in the target's frame, regional scans, new sensors, holograms, space scanning. |
| 2 | Q1 answered: Tactical targets the enemy's systems itself; the targeting computer UI (3.4, 3.6). |
| 3 | Target sets: pick blocks, systems and power networks, lit on the hologram; full scans with depth; marking a ship for destruction (3.8). |
| 4 | Long-range, planetary, solar, galaxy and warp-field sensing; the intercept planner. |
| 5 | Six separate sensors in five classes (8.4 to 8.14); Tactical sees everything, Science runs the sensors (3.9); DISABLE or DESTROY (3.8.5). |
| 6 | Warp factors and the warp chase (8.15); Science's map (8.16); the Endeavours fitted (8.17); strict TDD (10.1). |
| 7 | One consolidated version: summary, terms, the rule-change register (12), shared work (13), risks (14), non-goals (15), definitions of done, and every section brought into line with revisions 5 and 6. |
