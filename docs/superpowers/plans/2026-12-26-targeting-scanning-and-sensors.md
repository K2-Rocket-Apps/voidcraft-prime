# Targeting, scanning and sensors: a plan

- **Status:** plan only, for the owner to approve. Nothing here is built.
- **Revision 2 (2026-12-26):** the owner answered question 1: Tactical targets the enemy's systems itself, as in
  Star Trek ("target their shields", "target their engines"), and the console should feel like futuristic tactical
  targeting. Section 3.4 is now that design, section 3.6 is its UI, and ENGAGE ALL no longer needs a Science seat
  (question 6 is withdrawn). Science's mark stays as an extra for a crewed bridge.
- **Revision 3 (2026-12-26):** the owner asked to target exactly the systems he picks (for example only the
  thrusters), see them light up block by block on the hologram with everything else dark, pick them one by one or all
  at once and keep firing on them until every one is gone; to pick and destroy one whole power network; to see
  everything a deep scan can see, power networks included, and how far it reached; and to mark a whole ship for
  destruction until every block is gone. That is the new section 3.8, with changes to 3.4, 4.4, 5, 7.2, 9 and 10.
  Three of these touch existing rules; section 3.8.7 says which, and questions Q6 and Q7 ask about them.
- **Revision 4 (2026-12-26):** the owner asked for more sensors: ships and planets scanned from afar, the sun and
  long-range solar scanning, galaxy scanning, scanning a warp field and intercepting the ship, deep scans in all five
  classes, and tactical planning over all of it. That is sections 8.4 to 8.13, with questions Q8 to Q11 and phases
  7b and 7c. Section 8.12 says where each request meets an existing rule.
- **Date:** 2026-12-26
- **Owner's request:** better ship targeting, scanning and sensors, built on the systems that exist, with no rule the
  owner already set changed and nothing outside the game rules. The trigger: an Endeavour on ENGAGE ALL circles an
  uncrewed USS Cosco, fires everything, "shoots around the hull and never gets to the other parts of it".
- **Read before writing this:** ADR-0031 (knowledge and disclosure), ADR-0039 (sensors, scan progression, subsystem
  targeting), ADR-0040/0041 (locks, decoys, jamming), ADR-0054 and ADR-0070 (armour), ADR-0071 (banks), ADR-0087,
  0093, 0096, 0100, 0106 (ENGAGE ALL, PURSUE, return fire), ADR-0095 (hull boxes and standoffs), ADR-0121 (combat
  status), ADR-0132 (Captain claims), ADR-0134 (hull silhouette), ADR-0135 (Tactical v3 and its amendments), ADR-0148
  (stealth), ADR-0152 Amendment 19 and ADR-0154/0155 (transporter appearance shells, attitude, personnel sensing),
  ADR-0109 (space content), ADR-0169 (navigation charts), `docs/uss-cosco.md`, `docs/tactical-console.md`,
  `docs/component-classes.md`, and the code named below.

Every phase below is meant to become its own GitHub issue with the full issue contract (`AGENTS.md`). Where a phase
would change a decision the owner has already accepted, it is listed under **Owner decisions** (section 9) and is not
to be built until the owner answers.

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
  first 64 records the registry returns (`DEFAULT_SCAN_LIMIT`), sorts them by key, and keeps 16
  (`SUBSYSTEM_INVENTORY`'s cap). The Cosco has 41,293 components, and 35,795 of them are conduit, which classifies as
  `POWER`. Her analysis is therefore sixteen low-keyed components, most likely conduit, from wherever her keys
  started. `WEAPON_MOUNT_CELLS` is the first 8 of her mounts by key (she carries 114: 95 phaser arrays, 4 beams, a spinal mount and 14 tubes). `STRUCTURAL_WEAKNESS` is
  chosen only from those same sixteen. So a Tactical officer who has done everything right still cannot name her
  reactor, her shield generators or most of her guns.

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
  Today Tactical earns mounts and weak points. The owner's answer to Q1 adds one WEAPONS-gated disclosure, the
  target's **core systems** (3.4). That is an amendment to ADR-0039 D7 and ADR-0031's matrix, written as an ADR in
  Phase 2. The mechanism (recorded field, server join, one refusal) is unchanged.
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
  (ADR-0121 D9).
- **The owner asked for these**, and they stay: ENGAGE ALL fires at every target in reach at once (ADR-0106 D1), and
  it circles (ADR-0093 D2). Section 9 asks one question about the second rule. The plan does not change it on its own.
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
| `MOUNT(index)` | Tactical, Conn | one disclosed weapon mount | `WEAPON_MOUNT_CELLS` (DEEP, WEAPONS) |
| `WEAKNESS(index)` | Tactical, Conn | one disclosed weak point | `STRUCTURAL_WEAKNESS` (DEEP, WEAPONS) |
| `SUBSYSTEM(index)` | Science, Conn | any disclosed subsystem | `SUBSYSTEM_CELLS` (DEEP, SENSORS) |
| `SYSTEM(class)` | Tactical, Science, Conn | the nearest disclosed entry of that class that bears, re-chosen as entries are destroyed | Tactical: the new `TARGET_SYSTEMS` disclosure (3.4); Science: `SUBSYSTEM_CELLS` |
| `SCIENCE_MARK` | Tactical | whatever a Science seat on the same ship has marked on the same contact (3.4) | the Science seat's own entitlement |

- **The wire.** `TargetSelectionPayload` gains the aim as an appended, versioned field. An old payload decodes as
  `CENTRE`, or as `SUBSYSTEM(i)` when it carried an index. Nothing that exists changes meaning.
- **The server join is the existing one.** `TargetSolutionService.solve` resolves every index-bearing aim through
  `DiscoveredSubsystems` and `SubsystemIdentity`'s recorded field (ADR-0039 D7). Every refusal stays the single
  `SUBSYSTEM_UNAVAILABLE`. `SYSTEM(class)` resolves only over entries the seat was entitled to. A class the seat holds
  no entry of is refused the same way, so a refusal still cannot be used to count anything.
- **`SYSTEM(class)` classes** are what ADR-0121 judges and what the owner named: `WEAPONS` (mounts, launchers),
  `POWER` (generators and storage, 4.3), `PROPULSION`, `SHIELDS` (emitters), `SENSORS`. Tactical may choose every one
  of them (3.4). Point defense, EWAR, life support and doors stay Science's, as today.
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

The owner's answer to Q1: Tactical picks the system itself, as a tactical officer does in Star Trek. So a Tactical seat
is told where the target's core systems are, and may aim at them, once its ship has analysed the part of the hull they
are in. The design keeps every mechanism ADR-0039 built; it adds one disclosure to the Tactical role.

- **What Tactical is told: core systems.** A new disclosure, `TARGET_SYSTEMS`, carries for each **core system** the
  analysis resolved: its class, its ship-local cell and its health band. Core systems are exactly the families
  ADR-0121 judges a ship by, plus the two a gunner wants down first:
  - `WEAPONS`: weapon mounts and launchers (already Tactical's under `WEAPON_MOUNT_CELLS`);
  - `SHIELDS`: shield emitters;
  - `PROPULSION`: engines and thrusters;
  - `POWER`: generators, reactor cores and power storage (`POWER_PLANT`, `POWER_STORAGE`, 4.3), never conduit;
  - `SENSORS`: sensor arrays.
- **What Tactical is still not told.** The shield frequency and per-face charges, the exact reactor output, crew
  count and life signs, and the non-targetable components (doors, life support, point defense, EWAR) stay Science's
  under the matrix as it is. Since revision 3, Tactical **is** told the target's power networks, so that it can pick
  one and destroy it (3.8.3); that is part of the same ADR-0039 D7 amendment. Whether Tactical should see everything
  else Science sees too is question Q7.
- **When.** At `DEEP`, as every subsystem fact is. On a big hull it is per region (4.2): a gunner can target the shield
  generators the ship's survey array has analysed, and is told "not yet scanned" for the rest. The knowledge ages as
  any analysis does (ADR-0039 D6). A system destroyed since the scan is still shown until a rescan, and a shot at it
  simply goes on into the hole.
- **How it travels.** Not in the contact report, which has 7 free field entries. `TARGET_SYSTEMS` is a matrix row of
  one existence entry (DEEP, WEAPONS or SENSORS) that gates the core-system entries on the subsystem map channel
  (4.4). The matrix decides who may be told; the channel carries what.
- **Entitlement, written down.** `SubsystemIdentity` gains `disclosedAsTargetSystem`, recorded at scan time like
  `disclosedAsMount` (ADR-0039 D7). `TargetSolutionService.entitled` accepts a WEAPONS seat for a component carried that
  way. The generator-sharing-a-mount's-cell defect ADR-0039 D7 fixed stays fixed: entitlement is by the field that
  carried the component, never by its cell.
- **One person at both stations** is unchanged: a Conn seat holds every domain (ADR-0129), and the Captain's chair can
  claim consoles (ADR-0132).
- **Science's mark stays, as an extra.** On a crewed bridge, Science may still mark any subsystem it was told,
  including the non-core ones Tactical is not (`voidcraft:sensor.mark_subsystem`, SENSORS, desired state). Tactical's
  `SCIENCE_MARK` aim fires on it, server-side, and Tactical is told only that a mark exists and its age, not its class.
  Example: Science finds a power junction that feeds the shields, and Tactical fires on the mark.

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
  Each system key shows that system's health band as a segmented bar, read from `TARGET_SYSTEMS`. A key the seat has
  nothing for is dim and says why ("NOT SCANNED", "NONE FOUND IN SCANNED AREA"). It never says how many entries exist.
- **The lock-on sequence.** Pressing a system key plays the console's existing lock sequence (ADR-0135 B3), on the
  system: the hologram turns that system's entries amber, a sub-reticle flies from the hull to the nearest entry that
  bears, brackets close on it, and the read-out says `TARGETING SHIELD GENERATORS · 3 LOCATED · 1 BEARING`. Then
  `LOCKED: SHIELD GENERATOR, PORT MIDSHIPS` and a lock tone from the existing combat cues. When that entry reads
  destroyed on a rescan, the reticle jumps to the next one and says `NEXT SHIELD GENERATOR`.
- **System status beside the hologram.** A column per targeted system: entries located, how many read disabled, the
  analysis age as a fading bar, and the shield face the next shot crosses (the face, not its charge: charges stay
  Science's).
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

**Science console:** a **MARK FOR TACTICAL** key on each subsystem row of the analysed target, for the systems
Tactical cannot see by itself. The marked row is highlighted. **CLEAR MARK** sits beside it.

**Seat and canopy (Halcyon, any Conn seat):** the same system keys on the seat's tactical page, so a solo pilot can
say "target their engines" with one key. The canopy's target glass outlines the chosen system on the silhouette.

**Main viewscreen and canopy:** the reticle (`HoloTargetReticle`) gains a small aim tick on the laid point when it is
on screen.

**Lumen.** No new tool for targeting. `weapons_designate` gains an `aim` choice (centre, area with a region,
mount/weakness/subsystem with an index, system with a class, science mark). A new Science tool, `sensors_mark`, takes
a contact token and a subsystem index (or `clear`). Lumen's reads show only what that seat's console shows, so the
Tactical read names the mark but not its class.

### 3.7 Tests (Phase 1 and 2)

- `WeaponBankPlannerTest`: a mount laid on a target-local point hits the same model point after the target turns and
  the shooter moves; a point on a face the shooter cannot see re-lays on the visible face; a small hull keeps `CENTRE`.
- `SeatAimTest`: the target-local point survives a pose change; `SUBSYSTEM` uses the component cell; an aim is cleared
  with its designation and its seat.
- `TargetSolutionServiceTest`: every new aim refuses with the one `SUBSYSTEM_UNAVAILABLE`; `SYSTEM(class)` never
  resolves to an entry the seat was not entitled to (the generator-sharing-a-mount's-cell case of ADR-0039 D7);
  `SCIENCE_MARK` resolves only to a mark on the same ship and the same target.
- `SensorPayloadSecrecyTest`: a Tactical seat is sent the core systems' class, cell and health band at `DEEP`, and
  never a non-core component, the shield frequency, face charges, reactor output or topology, at every alignment; a
  `BETTER` contact sends no core system at all.
- `SensorPayloadSecrecyTest`: a Tactical seat that fires on a Science mark is sent no class, no index and no component
  key, at every alignment.
- `CoscoDuelIntegrationTest` (exists) gets the acceptance case: an uncrewed Cosco, shields lowered, an Endeavour on
  ENGAGE ALL for five simulated minutes. Before the fix: no capital armour cell destroyed (Phase 0 records the real
  number). After: armour breached at the laid point and components on the far side of it damaged. Then the same with
  shields raised: one face collapses before another is touched.

### 3.8 Picking exactly what to destroy (revision 3)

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
  (classes, networks or areas). It is cleared with the designation and the seat (ADR-0039 D10).
- **Wire.** One new station command, `voidcraft:targeting.set_target_set` (WEAPONS, desired state), replaces the set as a
  whole. Each entry is named by its disclosed `region:index`, each rule by its class, network index or region. The
  server checks every entry against the seat's entitlement (3.4), with the one `SUBSYSTEM_UNAVAILABLE` refusal for any
  failure. A set is stored only if every part of it resolves, as a designation is (ADR-0039 D9).

#### 3.8.2 How the guns share out a set

`WeaponBankPlanner.planSpread` (ADR-0106) already shares a press's guns over several targets. A target set gives it
several **points on one target**, laid in the target's frame as 3.3 lays one point.

- **Focus, then move on.** Armour is beaten only by repeated hits on the same cells (1.3). So by default every gun that
  bears goes onto the same entry, the nearest one in view, until the analysis reads it destroyed or ten volleys in a row
  cut nothing (5.1). Then they move to the next.
- **SPREAD**, a key on the Target page, shares guns over every entry in view instead, as ADR-0106 shares them over ships.
  It is the right choice against lightly built systems, and the wrong one against capital armour. The console says
  which is set.
- **Only the set.** A gun that bears on nothing in the set does not fire at that ship. It stays free for the other
  ships the press names (ADR-0106's track list), so a spread press still fights the whole fleet.
- **Bounded:** a press picks at most eight candidate points from the set, nearest first, and every point shares ADR-0093's
  one fan-out of 96 traces.

#### 3.8.3 Power networks

A ship's power networks are real. The power topology (ADR-0012) keeps them in `NetworkIndex`, and the Cosco has two
buses that never touch (`docs/uss-cosco.md`). So a network is a thing a crew can learn and destroy.

- **What a deep scan tells.** For each network the analysis reached, the plan adds an entry under the existing
  `POWER_TOPOLOGY` field. Today that field is only a count of nodes. Each entry gives an opaque network index for this
  observer, its generators, its storage, its breakers, and its conduit, as cells. All of it is read from the
  topology's last published graph, never invented (ADR-0039 D5).
- **Who is told.** Today `POWER_TOPOLOGY` is Science's. Revision 3 gives Tactical the same entries, as part of the ADR
  that gives it the core systems (3.4).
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

#### 3.8.5 Marking a whole ship for destruction

- **The order.** **DESTROY SHIP** on the Target page (and `/voidcraftdev engage <ship> on destroy-<id>`) is a PURSUE &
  DESTROY (ADR-0106 D4) whose target set is the whole ship. It flies, aims and fires at that ship only.
- **How it chooses what to hit.** First the target's weapons, then its power networks (3.8.3), then its engines, then
  every other component it has resolved, then **hull areas** (3.2) round the whole box, one region at a time, each
  re-laid when ten volleys cut nothing. It keeps going after the ship is `MISSION_KILLED`.
- **When it stops.** It stops only when the ship no longer exists (Valkyrien Skies deletes a hull with no blocks), or
  when its sensors have not held the ship for `PURSUIT_LOST_TICKS`, or when a crew member takes the console back. It
  reads `TARGET DESTROYED: HULL GONE` or `TARGET LOST`.
- **This changes a rule for this one order.** ADR-0121 D9 made every automation stop at a wreck: "stops shooting at a
  wreck". DESTROY SHIP is the explicit exception, pressed on purpose. ENGAGE ALL and the default PURSUE keep stopping
  at a wreck. This is question Q6.
- **Said plainly: it is slow on a capital hull.** The Cosco is 1,180,244 blocks behind capital armour, and the
  Endeavour's beam needs about 14 shots for each armour block (1.3). DESTROY SHIP will strip her systems, then work
  through her hull one region at a time, and against the Cosco that takes hours of fire, not minutes. The damage
  budgets per plan, per tick and per server (ADR-0027) stay as they are, so a big ship cannot be deleted faster by
  pressing harder.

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
| See everything the scanners can scan | Partly. Every component and network, yes (3.8.4). The frequency, face charges, reactor output and crew are Science's facts, not targets. Giving them to Tactical is a further rule change: Q7. | 3.8.4, Q7 |
| Mark the ship for destruction until every block is gone | Needs a rule change for that one order: ADR-0121 D9 stops automation at a wreck. Q6. Slow on a capital hull, said plainly. | 3.8.5, Q6 |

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

- **Two existence rows** in the matrix, appended last: `SUBSYSTEM_MAP` (DEEP, SENSORS) and `TARGET_SYSTEMS` (DEEP,
  WEAPONS; 3.4). They take 2 of the 7 free entries, leaving 5.
- **A channel**, `voidcraft:subsystem_map`, sends an observer the regional map of its designated contact only: per
  region, its age band and its entries. Each entry is a class, a ship-local cell and a health band, **only for entries
  carried under a field the receiver's role earned**. Science gets every entry. Tactical gets mounts, weak points and
  the core systems (`TARGET_SYSTEMS`, 3.4).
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
- **Tactical's Target page** shows regions as analysed or not, and the mounts and weak points that Tactical's role
  earned.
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

- **DESTROY SHIP** (3.8.5) is a PURSUE whose target set is the whole ship. Unlike ENGAGE ALL it does not stop at a
  wreck (Q6).
- **Its own Tactical seat is enough.** Since Tactical is told the core systems (3.4), ENGAGE ALL's existing Tactical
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
  with a Science console mission-kills it (`ShipCombatStatus.MISSION_KILLED`) without ever cutting a cell outside the
  aimed system's region; without a Science console it aims at weapons only; a crew member sitting at Science takes the
  seat back.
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
the weapon mount cells and structural weak points. `HULL_INTEGRITY_BAND`, `CARGO_MANIFEST` and `INTERNAL_LAYOUT` have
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
   hits a small target more often. Science sets its mode, as for every array. Whether Tactical should set it instead, because it serves the guns,
   is decided in its own issue: `sensor.set_mode` is a SENSORS command today, and changing that is a rule change.
2. **Structural scanner** (`sensor/structural_scanner`). Narrow (30°), very short (standard 400 m), slow and very hot.
   Best tier `DEEP`. In a regional analysis (4.2) its region resolves twice the entries of a survey array, and its
   interior reach extends ADR-0155 3's interior-disclosure depths (6/10/16 blocks by grade) to the scanner's own grade
   depths. That is the same rule with a second instrument, and it still never sees past a polarized section
   (ADR-0148). It is what a crew fits to take a capital ship apart system by system.
3. **Long-range array** (`sensor/long_range_array`; called the passive emission array before revision 4). Always
   PASSIVE, 360°, best tier `BASIC`, 20 km standard and 12 to 120 km by class. It hears only what
   `ShipEmissionSource` says a ship is giving off, so a cold, dark ship is not heard. See 8.5.
4. **Astrometric array** (`sensor/astrometric_array`). See section 8: it extends what a ship surveys and detects in
   space. Against ships it is a search array with a tenth of the targets.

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
  carry scale at `DEEP`). With it, the page can place, from facts the seat already holds: its mounts and weak points
  (Tactical), its subsystem map entries (Science, 4.4), the six regions with their analysis age (4.5), the laid aim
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
  astrometric array) survey. Signal follows `ScanProgression`'s range and arc falloff, with the object's apparent size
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
- **Planets and systems.** The astrometric array (6.3, 4) raises the ship's chart survey range (ADR-0169's 60 km) by
  its class, so a ship can survey a body without flying to it. Charts are still planned only on the server, from the
  ship's own charts.
- **Anomalies.** Under ADR-0109 a hidden anomaly is discovered by each player by entering it. A sensor that found one
  first would change that rule, so this plan does not. It is question Q5.
- **Science UI:** a SURVEY tab listing the log by range and kind, each row with its state (detected, surveyed, age) and
  a SET AS NAV TARGET key for the Helm. Lumen: one read tool, `sensors_survey_log`, showing what the tab shows.

### 8.3 Tests (Phase 7)

`SpaceSurveyLogTest` (detected and surveyed by the rules above, bounded per second, saved and restored, a newer file
left byte for byte as every other store does); `SpaceSurveyPayloadSecrecyTest` (no loot, no block contents, no
undiscovered anomaly); a live run on `scripts/space-content-smoke.sh`'s fixture, flying an Endeavour past the Cradle
Field with Science open.

### 8.4 Long-range, planetary, solar, galaxy and warp sensing (revision 4)

The owner's words, from a voice call: "I want planet scanning sensors. I want solar scanning. Long range solar. Warp
[interception] scanning. I can scan a warp field and then plan out how I'm gonna get into that other person's warp
field and intercept them [...]. I also want deep ship scans. All classes, all five classes for those. [...] galaxy
scanning, ships, planet scanning from afar, ship scanning from afar, tactical planning." And: "Long range sensors
across into warp."

Everything below goes into one of the three places the game already keeps what a ship knows. Nothing adds a fourth.

| Where it goes | What it is today | What this section adds to it |
|---|---|---|
| **Seat contacts** (ADR-0031, ADR-0039) | other ships, each one graded BASIC, BETTER or DEEP per observer | ships heard from far away (8.5); a ship's warp field (8.9) |
| **The ship's own knowledge**: her charts (ADR-0169) and survey log (8.2) | places, lanes and their hazards, surveyed by going there | planets, stars and nearby systems surveyed from afar (8.6 to 8.8) |
| **The environment sample** (ADR-0180) | the heat and radiation she is in now, shown on Science | a forecast ahead: flares, belts and shadow along her route (8.7) |

#### 8.5 Ships from afar

- **Today** the furthest a ship can see another is her survey array's range: 3,200 m standard, up to 19,200 m
  strategic. A deep scan (DEEP) needs the target inside that range.
- **Deep scans from afar** are therefore already a matter of class: a strategic survey array deep-scans at 19.2 km.
  Nothing is changed there.
- **New: the long-range array** (`sensor/long_range_array`). This is the passive emission array of 6.3, renamed and
  given range by class. It only listens and is always PASSIVE. It sees 360°. Its best tier is `BASIC`: a bearing, a
  range band, a size band and whether she is moving. Its signal is the target's emission profile
  (`ShipEmissionSource`), which already counts shields, reactor output, speed and active sensor sweeps. So a ship
  running hot, fighting or sweeping is heard far away, and a cold, dark ship is not heard at all. It never hears a
  cloaked ship (ADR-0148).
- **Range by class:** 12 km light, 20 km standard, 30 km capital, 60 km supercapital, 120 km strategic. These are the
  range factors every array already uses (`SensorArrayTuning.rangePermille`: 600, 1,000, 1,500, 3,000, 6,000).
- **What a crew does with it:** it tells them something is out there, how far and how big. Then they close to the
  survey array's range for a real look. This is the Star Trek "long-range sensors show a contact", not a free deep
  scan.
- **Cost:** a candidate query out to 120 km per sweep. The ship directory is small, so one sweep is bounded by
  `targetsPerArray`. Phase 7b measures it on the R710.

#### 8.6 Planets from afar

- **Today** a ship surveys a body only by coming within 60 km of its approach (ADR-0169). Surveying tells her what the
  chart holds: its sites, its hazards and its anomalies.
- **New: the astrometric array** (`sensor/astrometric_array`, already listed in 6.3) raises that 60 km by class:
  180 km light, 300 km standard, 450 km capital, 900 km supercapital, 1,800 km strategic. For scale, Earth to Mars is
  3,590 km, so a strategic array surveys Mars from about halfway there.
- **What a planet scan shows** is exactly what a survey shows today, plus what the environment already models:
  - the chart's sites and features. A feature with concealment `none` is known. One with `partial` is only suspected
    ("?" on the map). A `hidden` one is never shown. That is ADR-0169's rule, unchanged;
  - its radiation belt (Earth's sits 210 to 260 km out), its temperature, and the shadow it casts (ADR-0180's ENV-F2, F4 and
    F6), drawn on the star map;
  - the ships in orbit around it, because they are in space and are ordinary contacts (8.5).
- **Not shown: ships on the planet's surface.** A planet's surface is a different world (dimension) in the game. No
  sensor sees from one world into another today. Allowing it is a new rule: question Q9.

#### 8.7 The sun, and long-range solar scanning

- **Today** stars already matter. Their heat and radiation hurt ships and crew (ADR-0180). Sol flares every two hours,
  warned 2 minutes ahead. Science shows the current heat and dose while an array works.
- **New, all from the astrometric array pointed at a star:**
  - **Its profile:** brightness, radiation index and the heat and dose a ship would take at each distance. These are
    read from the star's built-in profile, which the environment already uses.
  - **A flare forecast.** The flare schedule is already fixed by the sky's clock, with nothing random in it, so a
    forecast is just reading it earlier. 5 minutes ahead light, 10 standard, 15 capital, 30 supercapital, 60
    strategic, in place of the 2-minute warning.
  - **Exposure along a route.** Before a jump, the star map shows the heat and dose at each point of the planned route,
    computed with the same law the environment uses (`StellarField`). A route through a flare or a belt is marked.
- **Long-range solar (other stars).** A star in another system is light-years away. The array reads its profile from
  the charts (every charted system has its star), not by "seeing" it. What a strategic array adds is 8.8's survey of
  nearby systems.

#### 8.8 Galaxy scanning

- **Today** the galaxy is the navigation catalog: Sol, Alpha Centauri, Barnard's Star, Vael and the lanes between them.
  A ship surveys a system by being in it. When she does, she charts the lanes out of it and the systems at their far
  ends.
- **New:** a supercapital or strategic astrometric array, run for a while in a system, surveys the systems one lane out
  (supercapital) or two lanes out (strategic) as if she had been there. She learns their security, faction, bodies and
  known or suspected hazards. It never reveals a `hidden` feature or a lane nobody has charted.
- **This changes a rule.** ADR-0169 says a system is surveyed by going there. Surveying it from afar is a new way in:
  question Q10.
- **Ships in other systems are never seen.** They are light-years away. The game has no faster-than-light sensing, and
  this plan adds none.

#### 8.9 Warp fields, and intercepting a ship that warps

**How warp works today, plainly.** A ship charges her warp field from her coils, which takes seconds (6 s plus 3 s a
light-year). The Helm and Engineering confirm, and the Helm engages. After a 3 s spin-up the ship is moved into her own
private slot in "subspace": a sealed area far from everything, each slot 20 km from the next. She sits there, weapons
off, until the trip ends, then she appears at the end of the lane (ADR-0171 D1). **No two ships share a slot. Nothing
can reach a ship in warp, and she cannot shoot.** She comes out at a point the rules fix in advance:

- 120 km short of a star;
- or ahead of a planet on its predicted track;
- or where she dropped out.

**What sensors can learn (new: one knowledge field, `WARP_FIELD`):**

| Tier | What it says | How |
|---|---|---|
| BASIC (long-range array) | "WARP FIELD CHARGING" on a far contact | a charging field becomes a new term in her emission profile. It is loud, so she is heard further while she charges |
| BETTER (search array) | how full the field is, and the spin-up when it starts | read from the drive's own state (`WarpMachine`) |
| DEEP (survey array) | her coil class and how many coils, so how fast she will go; and the lane she is lined up on | in the spin-up she turns onto her lane. The observer's **own** charts turn that heading into a destination: "ALIGNED: BARNARD'S STAR". A lane the observer has not charted reads "UNCHARTED LANE" |

It uses one of the matrix's free entries; 4 stay free after this. Her route and her crew's orders are never disclosed:
only what her hull and coils are doing.

**When she goes.** A contact seen entering warp becomes a **warp wake** on the star map: "WENT TO WARP · ALIGNED:
BARNARD'S STAR · ETA ~1 MIN 40". The wake is the last reading, aged, as every analysis is (ADR-0039 D6). It is kept for
5 minutes, then dropped.

**The intercept planner (Tactical planning).** On the star map, select a wake or a charging contact and press
INTERCEPT. The planner works out, from her lane, her coil speed and the lane length:

- where she will come out, which the rules fix in advance;
- when she will come out, and when you would if you left now;
- whether you can be there first: "YOU ARRIVE 35 S BEFORE HER". A capital coil (1.4×) beats a standard one (1.0×), and
  a light one (0.7×) loses to both.

GO THERE · INTERCEPT confirms that route and arms your drive. You drop out first and wait at her arrival point. A
crewed ship drops out at rest, so she arrives right in front of your guns. All of this uses the existing route planner,
warp drive and arrival rules. The only new pieces are the knowledge field and the planner's sums.

**What is not possible under the current rules, said plainly:**

- **Getting into her warp field, or fighting in warp.** Every ship in warp is alone in her own sealed slot, with weapons
  off. That is a core rule of ADR-0171. This plan does not change it; Q11 asks whether you want that rule reopened.
- **Tracking her while she is in warp** ("long-range sensors across into warp"). She is not in real space during the
  trip, so there is nothing to sense. The wake and the planner are what you get. Also, the corridor itself must stay
  blind: slots are 20 km apart and a strategic long-range array hears 120 km, so Phase 7b makes every sensor ignore
  the corridor sector. Otherwise ships in warp would hear each other, which the rules forbid.
- **Pulling her out of warp: an interdictor.** The game already has forced drop-outs, but only as **lane hazards**
  written in a data file (INTERDICTION). It also has "interdiction field" obstacles on charts. A player-built
  `warp_interdictor` would be new: a powered, heavy component that, while it runs on a ship parked on a lane, adds an
  INTERDICTION hazard at that point to any transit engaged on that lane after it went up. Transits fix their hazards
  when they start, so crash recovery still works as it does today. The victim drops out where the interdictor waits.
  This is a new mechanic and needs its own ADR: Q8.

#### 8.10 Tactical planning: one picture

The Helm's star map already shows the ships her crew's sensors hold (ADR-0171, merged by `CrewSensorPicture`). This
plan adds a **PLAN** layer to it, which any officer can open:

- long-range contacts, with range bands and how loud each one is;
- warp wakes and charging contacts, with INTERCEPT;
- surveyed planets, stars and systems, with their hazards, belts and shadows;
- the flare forecast and exposure along the planned route;
- the survey log (8.2): stations, derelicts and rocks;
- for each contact, which array heard it and how old the reading is.

Every number on it comes from the ship's own sensors and charts, never from the server's truth. Lumen gets one read
tool, `sensors_long_range`, which shows the PLAN layer as text, and the planner's INTERCEPT order through the existing
navigation tool.

#### 8.11 The five classes, plainly

Every ship part in Voidcraft is built in up to five sizes, called classes (ADR-0070, ADR-0174): **light, standard,
capital, supercapital and strategic**. A bigger class does more, lasts longer, weighs more, and costs more power and
heat. Light suits a shuttle, standard an escort, capital the Cosco or Tempest, and supercapital and strategic are for
the largest hulls. A class is fixed by which block is placed.

For sensors the class sets how far the array reaches and how many targets it follows, and from supercapital up it
uses more power and runs hotter. Light arrays are also one tier shallower: a light survey array cannot reach DEEP.
Search and survey arrays already come in all five. Every new array in this plan gets all five:

| Array | Light | Standard | Capital | Supercapital | Strategic |
|---|---|---|---|---|---|
| Search (exists) | 720 m | 1,200 m | 1,800 m | 3,600 m | 7,200 m |
| Survey (exists; deep scans) | 1,920 m, BETTER only | 3,200 m | 4,800 m | 9,600 m | 19,200 m |
| Long-range (new, BASIC) | 12 km | 20 km | 30 km | 60 km | 120 km |
| Astrometric: planet survey (new) | 180 km | 300 km | 450 km | 900 km | 1,800 km |
| Astrometric: flare forecast | 5 min | 10 min | 15 min | 30 min | 60 min |
| Astrometric: systems surveyed | none | none | none | 1 lane out | 2 lanes out |
| Fire-control, structural (6.3) | ×0.6 | as in 6.3 | ×1.5 | ×3 | ×6 |

Power and heat follow the existing rule: the same as standard up to capital, then ×4 power and ×2 heat at
supercapital, and ×10 power and ×3 heat at strategic (`SensorArrayTuning`). Whether capital should pay more too is the
five-class plan's open question R19; this plan does not decide it.

#### 8.12 Where revision 4 meets existing rules

| What the owner asked | Fits the rules? | What the plan does |
|---|---|---|
| Ships from afar | Yes: new array, BASIC only, from emissions that already exist | 8.5 |
| Deep ship scans from afar, all classes | Yes: survey arrays already have five classes; strategic deep-scans at 19.2 km | 8.5, 8.11 |
| Planets from afar | Yes for what a survey shows; ships on a planet's surface need a new rule (Q9) | 8.6 |
| Solar, long-range solar | Yes: profiles and the flare schedule exist; the forecast reads them earlier | 8.7 |
| Galaxy scanning | Needs a rule change: systems are surveyed only by going there today (Q10) | 8.8 |
| Scan a warp field, see where she is going | Yes: one new knowledge field, and a charging field becomes a new emission term | 8.9 |
| Intercept her where she comes out | Yes: arrival points are fixed in advance by the rules | 8.9 |
| Pull her out of warp | New mechanic: a player-built interdictor (Q8) | 8.9 |
| Get into her warp field, fight in warp, track her in warp | Against a core rule: every ship in warp is alone and unarmed (Q11) | not planned |

#### 8.13 Tests (Phases 7b and 7c)

- `SensorSweepTest` rows for the long-range and astrometric arrays in all five classes, every mode sustainable.
- `LongRangeArrayTest`: a cold, dark ship is not heard; a charging warp field is heard further; a cloaked ship never;
  nothing in the corridor sector is ever a candidate.
- `WarpFieldDisclosureTest`: each tier shows exactly its row; the destination reads only through the observer's own
  charts; no route or order is ever sent.
- `InterceptPlannerTest`: arrival point and time match `WarpRuntime`'s own arrival for star, planet and in-system
  jumps, at each coil class.
- `AstrometricSurveyTest`: survey range by class; `partial` is only suspected and `hidden` is never shown; system
  survey depth by class (only if Q10 is yes).
- `FlareForecastTest`: the forecast equals the environment's own schedule at every horizon.
- Live: two Endeavours on a dedicated server. One charges and warps to Barnard's Star while the other reads the field,
  presses INTERCEPT and is waiting at the arrival point first.

---

## 9. Owner decisions

Each of these would change a rule the owner or an accepted record set. The plan builds none of them until the owner
answers. The default in each is what the plan does without an answer.

| # | Question | Default without an answer | Record it would amend |
|---|---|---|---|
| Q1 | Should a Tactical seat by itself see and aim at power, shields and engines (a new WEAPONS-gated field)? | **Answered: yes** (2026-12-26). Built in Phase 2 as 3.4 describes. | ADR-0039 D7, ADR-0031's matrix |
| Q2 | May Tactical and Science seats receive the transporter's appearance shell for capital contacts, with materials reduced to five coarse classes? | No. Capital contacts keep the 32-cell silhouette, and the markers of 7.2 are drawn on it. | ADR-0152 Amendment 19 (who receives `hull_appearance`), ADR-0134 D2 (no scale) |
| Q3 | Should the Target page turn the hologram with the target at DEEP while a lock holds, as the transporter does? | Yes, but only once #507's decoy-orientation work is done. | ADR-0134 D6 |
| Q4 | Against a target that is not firing on her, should ENGAGE ALL hold a bearing on the attack face instead of circling? | No. She circles, as ADR-0093 decided. Phase 0 measures both and reports. | ADR-0093 D2 |
| Q5 | **Hidden anomalies:** space holds one kind of invisible thing today, the "ion current" (a patch of space near the Cradle asteroid field that slowly pushes a floating player). Nobody can see it until they fly into it, and then only that player can. Should a ship's sensors be able to find one first, and if so, should the whole crew then see it, or still only each player who flies in? | No. They stay found by flying into them. | ADR-0109 slice 3 |
| Q6 | Should DESTROY SHIP keep firing at a ship that is already out of the fight, until her last block is gone? | **Yes** for that one order, as the owner asked (3.8.5). ENGAGE ALL and plain PURSUE keep stopping at a wreck. Confirm. | ADR-0121 D9 |
| Q7 | Should a Tactical seat also see Science's non-target facts after a deep scan: the shield frequency, each face's charge, the exact reactor output, crew count and life signs? | No. Tactical sees every component and power network; those facts stay on Science (a Conn seat or the Captain's claims see both). | ADR-0031's matrix, ADR-0039 D7 |
| Q8 | Should players be able to build a warp interdictor that pulls a ship out of warp on its lane? | Yes, as its own ADR and issue after 7c. It reuses the existing INTERDICTION hazard. | ADR-0171 D5 (hazards are data only) |
| Q9 | Should sensors in space see ships on a planet's surface (a different world)? | No. Surface and space stay separate worlds to sensors. | ADR-0163, ADR-0170 |
| Q10 | Should a supercapital or strategic astrometric array survey nearby systems without going there? | Yes, one and two lanes out, never `hidden` features. | ADR-0169 (surveyed by going there) |
| Q11 | Should ships be able to meet, or fight, inside warp? | No. It would undo ADR-0171's sealed corridor and is far bigger than this plan. | ADR-0171 D1 |

---

## 10. Phases

Each phase is one issue and one pull request, in order. Each is shippable alone.

| Phase | What | Depends on | Changes a rule? |
|---|---|---|---|
| **0** | **Measure the problem.** Extend `CoscoDuelIntegrationTest` and `verification/duel/` to record, for an Endeavour on ENGAGE ALL against an uncrewed Cosco (shields up and down, five minutes): distinct cells struck, hits per cell, cells destroyed by material, components damaged, which shield faces drained, and the doctrine aspect. Do the same with the aim held fixed by hand. This is the before half of every later claim. | — | no |
| **1** | **Hold the aim in the target's frame** (3.3) and the automatic `AREA` for big hulls, with ENGAGE ALL's re-lay on misses (5.1). The Cosco case is fixed here. | 0 | no |
| **2** | **`AimSpec`, Tactical system targeting and the targeting computer UI** (3.1, 3.2, 3.4, 3.5, 3.6): areas, mounts, weak points, core systems, subsystems, Science's mark, guided rounds, Lumen; the ADR amending ADR-0039 D7. On a small hull it works at once; on a big hull it covers what Phase 3's regional scans resolve. | 1 | yes, as the owner answered Q1 |
| **3** | **Regional analysis of big hulls** (4.2–4.5) and everything a scan can see (3.8.4): the survey index, `POWER_PLANT`/`POWER_STORAGE`, the map channel in chunks, power networks (3.8.3), the SCAN page. | 2 | yes, for Tactical seeing networks (Q1) |
| **3b** | **Target sets** (3.8.1, 3.8.2, 3.8.6): pick blocks, classes and networks on the hologram; FOCUS and SPREAD; DESTROY SHIP (3.8.5). | 3 | Q6 |
| **4** | **ENGAGE ALL aims at what ends the fight** (5.2), from its own Tactical seat. | 3 | no |
| **5** | **Capital holograms** (7): markers and regions on the silhouette (default), the appearance shell if Q2 is accepted, orientation if Q3 is, the #507 measurements. | 3 | Q2, Q3 |
| **6** | **New sensors** (6.3), one issue each: fire-control array, structural scanner. (The long-range array moved to 7b.) | 3 for the structural scanner, none for the others | no |
| **7** | **Scanning in space** (8.1 to 8.3) and the astrometric array. | — | Q5 only if accepted |
| **7b** | **Long range and planets** (8.5 to 8.7): the long-range array, the astrometric array's planet survey, star profiles, flare forecast and route exposure, the corridor kept blind, all five classes. | 7 | no |
| **7c** | **Warp fields and interception** (8.9, 8.10): `WARP_FIELD`, the charging-field emission term, warp wakes, the intercept planner, the star map's PLAN layer. Then galaxy survey (8.8) if Q10 is yes, and the interdictor's own ADR if Q8 is yes. | 7b | Q8, Q10 |

### Verification for every phase

The baseline set in `AGENTS.md`: `./gradlew build` (with `checkFormat`, both architecture gates and
`ClientAssetCompletenessTest` for new blocks), `./gradlew capitalScenarioTest` for anything that touches the Cosco or
the Tempest, `scripts/dedicated-server-smoke.sh`, and the phase's own tests above. A live check for phases 1, 2 and 4
uses `verification/duel/` and `verification/tactical-holo/capture.sh`. Phase 5 adds the real-client hologram capture,
and phase 7 adds the space-content smoke. Every phase also gets an independent review by a separate agent context with
its own brief, per `AGENTS.md`.

Nothing here touches the operating system's files, processes or sockets, so the Windows rule does not add steps. The
new stores (`SpaceSurveyLog`) use the existing durable-file pattern that every other store uses, with its Windows test.

### Documentation each phase updates

`docs/tactical-console.md` (aim keys, Target page), the Science console's section of the same doc and
`docs/command-experience.md`, `docs/lumen.md` (tools), `docs/dev-commands.md` (`inspect combat`'s aim lines; a new
`/voidcraftdev inspect scan <ship> <contact>` read of the regional analysis, permissioned like `inspect lock` because it
names a target), an ADR for each phase that makes a decision (Phases 1, 2, 3, 5 and 7 at least), `AGENTS.md`'s
developer-tooling pointers, and `README.md` and `VISION.md` where a phase changes what they claim.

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
- **Multiplayer:** two Tactical seats on one ship each keep their own aim. Science's mark is visible to every Tactical
  seat on her ship. Nothing reaches another ship's crew.
