# ADR-0120: The Fleet Battle alpha match model

- **Status:** **Accepted by the repository owner**, 2026-10-12, for the choices under "Decision record": the owner
  chose each of those from written options in the Issue #311 session. The remaining details, listed under
  "Defaults the owner has not yet chosen", are **Proposed** until the owner approves this pull request or changes
  them.
- **Measured by:** [ADR-0121](0121-authoritative-ship-combat-status.md) (#312) defines D4's per-ship states.
- **Amendment 1, Proposed and not accepted:** [ADR-0133](0133-adr-0120-amendment-1-solo-skirmish-proposed.md)
  (a Solo Skirmish mode, solo craft, Captain claims in matches). Nothing here changes until it is accepted with data.
- **Decision date:** 2026-10-12
- **Owning issue:** [#311](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/311), the first issue on the
  Public Alpha critical path of roadmap [#335](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/335).
- **Number:** 0120. `develop` ends at 0119, and 0114 to 0116 are absent here, so they may be held by work on another
  branch. Re-check at merge if another record lands first.
- **Builds on:** [ADR-0058](0058-one-command-combat-scenarios.md) (scenarios),
  [ADR-0087](0087-engage-all-ship-automation.md) and [ADR-0100](0100-engage-all-and-kept-courses-hold-the-ships-role.md)
  (ENGAGE ALL), [ADR-0091](0091-helm-courses-that-outlive-their-pilot.md) (kept courses),
  [ADR-0097](0097-capital-fleet-arenas-hold-their-ground-and-their-ship.md) (Cosco fleet timings),
  [ADR-0102](0102-cluster-topology-and-repository-authority.md) (single-server alpha first),
  [ADR-0112](0112-shared-crew-work-framework.md) (crew board),
  [ADR-0119](0119-operations-console.md) (Operations role, Proposed).
- **Verification:** document review by the owner; `./gradlew build` (repository-integrity gates, including the
  `ci.yml` issue-link count, which this change leaves at 69).

## Context

The 2026-10-01 audit (#335) found no match, lobby, queue, side, respawn, results or kill-credit concept anywhere in
the code. The nearest thing is `FleetScenario`, a single-operator developer rig:

- It ends in VICTORY when every corvette is out, DEFEAT when the flagship's last warp core is gone, and UNDECIDED at
  `MAX_BATTLE_TICKS = 18_000` (15 minutes at 20 ticks a second; `FleetScenario.java:77`).
- `ScenarioManager` holds one active run per server.
- Allegiance exists only as vanilla scoreboard teams of *seated* players (`ScoreboardActorTeams`,
  `IffAssessor.sharesTeam`). There is no ship-level side.
- ENGAGE ALL and `CourseKeeper` hold the Helm and Tactical through bodiless `StationAccessMode.SERVER` seats.

Every M1 issue (#312 to #320, #336) has to build against one written contract instead of guessing. Several of
these choices are expensive to reverse once code depends on them: the side model, one match per server, and
whether crew can die.

### Measured baselines this record uses

| What | Measured | Source |
|---|---|---|
| Small scenario, start to outcome | 36.9 s (`damage-control`) to 68.9 s (`ambush`), on the Resolute and raider hulls, not the Endeavour or Strake | `verification/combat-scenarios/README.md` |
| Cosco fleet setup | 161 to 179 s, p95 tick 55.6 to 66.3 ms | `verification/fleet-cosco/README.md`, ADR-0097 |
| Fleet battle time limit | 18,000 ticks (15 min) | `FleetScenario.MAX_BATTLE_TICKS` |
| Station lease | 5 s (100 ticks) | `StationPolicy.standard()` |

No measurement exists yet for four small hulls set up at once, or for a match with 2 or more human clients
(no live run has ever had two humans in one fight). The time budgets below are therefore targets that #326
must measure. Where #326 finds them unmet, the budget is revised by amending this record, never silently.

## Decision

### D1. Mode: PvP teams with NPC backfill

The alpha ships **one mode: two sides of player ships, team against team**. Every seat no human takes is held by an
NPC crew member (#336) running #317's logic. One person who queues alone still gets a match: their side has one
human and NPCs, and the other side is crewed entirely by NPCs. That case plays like PvE, but it is not a separate
mode: it is the same match with no humans on one side.

*Rationale.* The owner chose PvP over the PvE-first recommendation. NPC backfill keeps the solo-queue property PvE
was recommended for. Because sides are a property of the ship (D5) and every ship is crewable, an all-NPC side and a
human side run the same rules.

*Consequence.* #317's bot logic must hold up against human crews from the first match, not only against other bots.
#323 balances mirror matches, not players against weaker bot hulls.

*Implemented by:* #313 (runtime), #317 (bot crew), #322 (queue), #323 (balance).

### D2. Composition: 2 sides × up to 2 ships, every role offered to players

- **Sides:** exactly two.
- **Ships per side:** 1 or 2, the same count on both sides. The match decides the count before setup from how many
  humans are queued (#322); 1 per side is the minimum.
- **Seats:** a seat is one **crew console** the hull carries, not one role. Every crew console is offered to
  players: Captain, Helm, Tactical, Operations, Science, Damage Control, and both Engineering consoles (bridge and
  aft). That is 8 seats on the Endeavour and 8 on the Strake (`EndeavourHull`, `StrakeHull`, `docs/uss-strake.md`).
  Both hulls already place an Operations console, so it is a seat whatever ADR-0119's status; if ADR-0119 is not
  accepted, that console's seat goes with it. The viewscreen console is not a crew seat.
- **Players:** minimum 1, maximum one human per seat: 32 with four hulls.
- **Empty seats:** every seat no human holds is held by a **seated NPC crew member** (#336) through the same PHYSICAL
  station pipeline as a player. A seat is unmanned only in these windows:
  - the 5 s reclaim grace after a human leaves, dies or disconnects (D10), during which a human who comes back keeps it;
  - an NPC's 30 s respawn after the enemy kills it (D10).
  When a seated human dies, their seat is released and an NPC reclaims it after the same 5 s grace. The human takes
  any free or NPC-held seat when they respawn.
- **NPC count:** at most one per seat, so at most 32 per match. That is under the ≤ 50 #336 is measured against.

*Rationale.* Two ships per side gives friends separate ships, and four small hulls stay under the six-hull load of
`scenario fleet` (the Endeavour against five corvettes) that runs today. A seat per console rather than per role
because the pipeline leases consoles, so a second Engineering console is a second place a person can stand.

*Implemented by:* #313, #316 (crew assignment and NPC fill), #336.

### D3. The alpha ship roster: small hulls only

- **In:** the **Endeavour** (43 m, every console) and the **USS Strake** (STANDARD, about 10k blocks). Both sides
  draw from the same roster; #323 decides the pairings.
- **Out:** the **USS Cosco** and the **USS Tempest**. The Cosco's fleet setup is 161 to 179 s with p95 ticks of
  55.6 to 66.3 ms, and its measured runs gave the client `-Xmx7G` (ADR-0097; `verification/uss-cosco/README.md`).
  #294 (VS load freeze), #295 (VS `collideWithShips` crash), #296 (tick lag) and #297 (setup time) are open.
  The Tempest is generated by the same code at about a fifth of the size (243,707 against 1,180,242 blocks,
  `docs/uss-tempest.md`) and carries the same open VS issues.
- **Out:** the corvettes, gunboats and torpedo boats. They carry at most a partial bridge (the gunboat has a Tactical
  and an Engineering console and no Helm, `ScenarioHulls.gunboat`), so they cannot offer the roles D2 promises a
  player. They stay available to developer scenarios.

A hull is added to the roster only by amending this record, after #323 shows it balanced and #326 shows its cost.

*Implemented by:* #323 (roster and balance), #315 (spawn layout).

### D4. Win and loss

**Per-ship states**, decided by the server (#312):

| State | Meaning |
|---|---|
| `OPERATIONAL` | Can still fight. |
| `MISSION_KILLED` | Cannot fight: #312 defines the measure (at least: no usable propulsion, or no weapon that can fire). It is decided from committed component, power and damage state, never from a hit counter. |
| `DESTROYED` | The hull is broken beyond #312's structural threshold. |

**Transitions.** `OPERATIONAL` and `MISSION_KILLED` move both ways: damage mission-kills a ship, and repair brings a
mission-killed ship back to `OPERATIONAL` the moment it can fight again, **at any time during the match**. Its crew
can repair it while a sister ship is still fighting, and bring it back into the battle. `DESTROYED` is terminal: a
destroyed ship never returns in that match.

**Match outcome:**

1. When none of a side's ships is `OPERATIONAL`, that side's **60 s repair window** starts. If any of its ships
   returns to `OPERATIONAL` within it, the window closes and the side fights on. If the window runs out, or every
   ship of the side is `DESTROYED`, the side is **out**.
2. When exactly one side is still in, that side **wins**.
3. When both sides go out on the same Voidcraft tick, it is a **draw**.
4. At the **time limit** (D6) with both sides in, it is a **draw**.
5. There is **no surrender or forfeit** in the alpha.
6. A match with **no human connected on either side for 60 s** ends as **abandoned**: it is reset and recorded with
   no winner. This is an operational rule, not a game outcome, and #313 may tune the 60 s.

*Rationale.* "Last side operational" makes escorts and repair matter, unlike today's flagship-kill rule. The repair
window makes Engineering and Damage Control matter to the end: without it, a 1-ship-per-side match would end on the
first mission kill and repair would never decide one. The window is counted in Voidcraft ticks. If both windows
are running when the time limit falls, rule 4 makes it a draw. A time limit keeps a stalemate from holding the
server.

*Implemented by:* #312 (ship states), #313 (outcome rule), #319 (results and record).

### D5. Side model: sides belong to ships

- A **side** is a property of a **ship**, assigned by the match runtime when it builds the ship, and held in server
  state for the match's lifetime.
- **Players and NPC crew inherit their ship's side** when they are assigned to it (#316). Crew membership is
  per ship, not per side: a player on side A crews one particular ship.
- **IFF, damage claims and station access derive from the ship's side.** A console is offered only to the crew of
  its own ship (#314). IFF answers "friendly" for ships of the same side.
- **Vanilla scoreboard teams are a derived mirror** written by the match (for nameplate colours and vanilla
  friendly-fire rules). Match code never reads them as the source of a side. Outside matches,
  `ScoreboardActorTeams` behaves as it does today.
- Everything here is decided on the server. A client only renders the side it is told.

*Rationale.* Sides on ships, not players, because a ship can be crewed entirely by NPCs (D1), and IFF, claims and
station access are already per-ship questions. Today IFF is rebuilt from the teams of whoever is seated
(`IffAssessor`), so an unseated ship has no side. A ship-owned side is decidable on the server without reading any
player state, which is #311's multiplayer requirement. Scoreboard teams stay a mirror so vanilla nameplates and
friendly fire agree with the match without becoming a second source of truth.

*Implemented by:* #314 (sides, crew-gated consoles, match claims).

### D6. Match length

| Stage | Target | Basis |
|---|---|---|
| Setup (arena ready to first command accepted) | **≤ 90 s** for up to 4 small hulls | 36.9 to 68.9 s measured for 2 to 3 ship scenarios to an *outcome*, which includes their setup. 90 s is headroom for four hulls and their NPCs, not a faster claim. #326 measures it. |
| Combat | **15 min** time limit, then D4's draw | `FleetScenario`'s 18,000 ticks. Counted in Voidcraft ticks (ADR-0059), so a developer timescale slows it with everything else. |
| Results shown | **30 s** | Then the match resets (#315). |
| Reset | Measured by #315 | No baseline exists. |

*Implemented by:* #313, #315, #319, #326.

### D7. Topology: one match per server process

The alpha runs **exactly one match per server process**, which matches `ScenarioManager`'s one-run rule. Concurrent
matches are deferred to #333, which ADR-0102 already places after M3.

*Implemented by:* #313.

### D8. Player state in a match

- **Game mode: Adventure.** Never Creative, and never Survival during a match. Consoles, repair tools and other
  Voidcraft interactions work through Voidcraft's own handlers. Players cannot break or place ship blocks, so a
  player cannot grief their own hull or repair by building.
- **Inventory:** on joining, the player's own inventory is stored server-side and replaced with a role kit (#316).
  It is given back when the match ends or they leave. Nothing in the kit leaves the match.
- **Death:** the player respawns after 10 s at their own ship's spawn cell, so the crew of a mission-killed ship
  respawn aboard and can repair her. If their ship is `DESTROYED`, they respawn aboard a sister ship of their side
  that is not destroyed, and join her crew. If every ship of their side is destroyed, they spectate until the match
  ends.
- **Disconnect:** an NPC reclaims their seat after the 5 s grace (D10). If they rejoin while the match runs, they
  return to the same ship and side and can take any seat that is free or NPC-held.
- #318 designs these rules; this record only fixes the policy.

*Rationale.* Adventure mode is the owner's choice: it keeps consoles and repair tools working while stopping a player
building or breaking their own hull. Storing the inventory means a match can never cost or gain a player items.
Respawning aboard keeps a dead player in the fight and lets a mission-killed ship's crew get back to repairing her
inside D4's window. Rejoining the same ship and side keeps a disconnect from changing the teams.

*Implemented by:* #316, #318.

### D9. Out of the alpha

- Persistence of ships between matches, progression, economy and owned ships (#331, #332, M4).
- Custom or player-built ships (#125, #136, #138).
- Crew casualties from atmosphere, decompression or vacuum. NPC deaths in D10 come only from enemy damage.
- The USS Cosco and the USS Tempest (D3).
- Enemy AI beyond #317's slice (#46, #47).
- NPC walking and pathfinding (#45). NPCs spawn at and sit at their seat or standby cell.
- Boarding.
- Concurrent matches (#333).
- Surrender and forfeit votes.

*Rationale.* Each item is either a later milestone on #335 (M4, M5), a system the alpha's fight does not need, or a
known risk (the capital hulls in D3). Boarding is out because #336 seats NPCs without walking or pathfinding, so a
boarder would meet crew who cannot move to defend the ship.

*Implemented by:* none in M1 to M3. The issues named above own each item.

### D10. NPC crew policy

- **Damage: killable by the enemy side only.** An NPC crew member can be killed by an enemy-side player, or by
  ship damage whose provenance names an enemy-side ship (weapon hits, explosions it caused). Damage from its own side
  and damage with no attributable enemy source are refused. This needs a crew damage path that the alpha otherwise
  would not have; #336 owns it. *Rationale:* the owner chose killable crew. Limiting it to the enemy side stops a
  teammate griefing their own ship by killing its Helm, which is the main risk of killable NPCs.
- **Respawn: 30 s**, at the NPC's seat if it is free, or at its standby cell if a human holds the seat. While it is
  dead, its station is unmanned. That window is the tactical reason to target crew. *Rationale:* the owner's choice.
  30 s is long enough to matter in a 15-minute match and short enough not to decide it alone.
- **Vacating: the NPC stands at a standby cell** beside its console when a human takes the station. It stays visible
  and reclaims the seat from there. *Rationale:* players can still see the crew, and reclaiming does not spawn a new
  entity.
- **Reclaim grace: 5 s**, the lease length. A human who clicks the console again within it keeps the seat.
  *Rationale:* the lease already expires after 5 s, so the NPC reclaims exactly when the human's lease could no
  longer be renewed, and no second timer is needed.
- **Naming and appearance:** a nameplate of the form `Helm — Lt. Vance (AI)`, a uniform colour per role, and the
  side's colour or badge. The enemy learns who crews a station only by seeing the NPC (#336's disclosure rule).
  *Rationale:* #336's requirement that players can see who controls each station. The form is #336's example.
- **Bodiless automation outside matches is kept.** On a match ship, automation never opens a `SERVER` seat: every
  automated station is held by an NPC. **Outside matches** (survival play, scenarios), ENGAGE ALL and `CourseKeeper`
  keep their bodiless `SERVER` seats, as today. A player alone on a ship on a survival server can press ENGAGE ALL or
  set the Helm's autopilot, leave the console, and she keeps fighting or flying with no NPC in the chair.
  ADR-0087, ADR-0091 and ADR-0100 are therefore **not** amended by #336.

*Rationale for keeping bodiless automation outside matches.* The owner wants the survival-server behaviour unchanged,
and the no-ghost-pilots rule exists to make matches readable and fair to an opponent. The cost is two automation
paths: #336 must make "is this a match ship?" a server-side check that decides between an NPC seat and a `SERVER`
seat, and must test that no `SERVER` session ever opens on a match ship.

*Implemented by:* #336 (entity, seating, damage, handover, the no-`SERVER`-on-match-ships assertion), #318 (reclaim on
leave, death and disconnect), #317.

## Decision record

### Results credit refinement (Issue #319, owner chosen 2026-10-13)

- Award at most one official hostile mission kill per ship per match. Further operational-to-disabled
  transitions are separate disables; a subsequent destruction is recorded without another official kill.
- Credit the latest committed hostile damage responsible for the lost capability. Other hostile
  contributors within the preceding 60 seconds (1,200 Voidcraft ticks) receive assists. Friendly fire,
  refused damage and unrelated failures earn no credit. Historical weapon damage does not prove a later
  loss of power or ammunition; an outcome with no attributable causal source remains uncredited.
- Preserve shield and hull energy separately from the damage pipeline's committed accounts.
- Combat MVP considers kills, assists, then damage. Engineering MVP recognizes completed repairs.
  Humans and AI receive separate recognition. These scores never decide victory: D4 still does.
- Both sides' final statistical totals are public at ENDED; enemy component identities, positions,
  loadouts and sensor-only information remain absent from the results packet.

Implemented by #319; its JSON records preserve authoritative provenance in the outcome cause for operators.


The owner was offered these options on 2026-10-12, with the recommendation first, and chose:

| # | Question | Options offered | Chosen |
|---|---|---|---|
| 1 | Modes | PvE first (rec.); PvP teams + bot backfill; both | **PvP teams + bot backfill** |
| 1a | PvP shape | 2 ships per side, NPC-filled (rec.); 2 player ships + bot escorts each; 1 ship per side | **2 ships per side, NPC-filled** |
| 2 | Size | Up to 2 player ships vs 2–5 bots (rec.); 1 vs 1–5; up to 4 per side | Up to 2 player ships; superseded by 1a under PvP |
| 3 | Roster | Small hulls only (rec.); + Tempest; Endeavour only | **Small hulls only** |
| 4 | Win rule | Last side operational + timer (rec.); + surrender; flagship kill | **Last side operational + timer** |
| 5 | Player state | Adventure, kit, respawn aboard (rec.); Survival, kit, respawn aboard | **Adventure, kit, respawn aboard** |
| 6 | Seats and time | All roles, 15 min (rec.); all roles, 10 min; Helm + Tactical only | **All roles, 15 min** |
| 10a | NPC damage | Invulnerable (rec.); killable, respawn at seat | **Killable, respawn at seat** |
| 10b | Who and how fast | Enemies only, 30 s (rec.); anyone, 30 s; enemies only, 10 s | **Enemies only, 30 s** |
| 10c | Vacating | Standby spot (rec.); despawn | **Standby spot** |
| 10d | Ghost rule outside matches | Everywhere, with an NPC (rec.); match ships only, bodiless outside | **Match ships only**: "on my survival server they want to press buttons and leave consoles and it still stays, like ENGAGE ALL, Helm" |
| 4a | Repair before a side is out | 60 s repair window (rec.); ends immediately; 30 s window | **60 s window**, and "other ships from each side can repair while the last ship is shooting": any mission-killed ship can return at any time |

### Defaults the owner has not yet chosen

These were written to complete the record. They are Proposed until the owner approves this pull request or changes
them:

- D2: a seat is a console (8 per hull, including the aft Engineering console).
- D4 rule 6: a match with no human connected for 60 s ends as abandoned.
- D5: the whole side model, including scoreboard teams as a derived mirror (it follows the issue's own statement).
- D6: the 90 s setup target and 30 s of results (both offered with the "15 min" option, but not asked separately).
- D7: one match per server (it follows the issue and ADR-0102).
- D8: the 10 s respawn, respawning aboard a sister ship, inventory storage, and rejoining the same ship and side
  (offered with "Adventure, kit, respawn aboard", but not asked separately).
- D9: the exclusions, including boarding.
- D10: the 5 s reclaim grace and the nameplate form.

## Consequences

- #336's acceptance criterion "NPCs cannot be killed (per #311's policy)" becomes "NPCs cannot be killed by their own
  side or by unattributed damage", and it gains a respawn test.
- #336's Definition of Done no longer amends ADR-0087 or ADR-0091.
- #323 balances mirror PvP matches over the Endeavour and the Strake.
- #312's state machine has a two-way edge between `OPERATIONAL` and `MISSION_KILLED`, and #313 runs D4's repair
  window.
- #326 must measure D6's setup budget with four hulls, up to 32 NPCs, and two or more clients.

## Alternatives rejected

- **PvE first.** Recommended for solo queues. The owner chose PvP, and D1's NPC-filled opposing side keeps the solo
  queue working.
- **Invulnerable NPCs.** Simpler and closes a griefing hole. Rejected by the owner; D10 limits the hole to the enemy
  side.
- **No bodiless automation anywhere.** One code path. Rejected by the owner to keep survival play as it is.
- **A side is out the moment it has no operational ship.** Simpler, but repair could never decide a match. Rejected by
  the owner for the 60 s window.
