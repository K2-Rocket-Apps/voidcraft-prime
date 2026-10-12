# ADR-0120: The Fleet Battle alpha match model

- **Status:** **Accepted by the repository owner**, 2026-10-12. The owner chose each decision below from written
  options in the Issue #311 session; the options they were offered and what they chose are recorded under
  "Decision record".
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
| Small scenario, start to outcome | 36.9 s (`damage-control`) to 68.9 s (`ambush`) | `verification/combat-scenarios/README.md` |
| Cosco fleet setup | 161 to 179 s, p95 tick 55.6 to 66.3 ms | `verification/fleet-cosco/README.md`, ADR-0097 |
| Fleet battle time limit | 18,000 ticks (15 min) | `FleetScenario.MAX_BATTLE_TICKS` |
| Station lease | 5 s | ADR-0018; `PhysicalStationHost` |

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
- **Seats:** every crew role the hull fits is offered to players: Captain, Helm, Tactical, Engineering, Science and
  Damage Control, plus Operations if ADR-0119 is accepted. The viewscreen console is not a crew seat.
- **Players:** minimum 1, maximum one human per crew seat across the match: 24 with six roles, 28 with
  Operations.
- **Empty seats:** every seat no human holds is held by a **seated NPC crew member** (#336) through the same PHYSICAL
  station pipeline as a player. A match ship never has an unmanned role while the match runs, except for the
  respawn window in D10.
- **NPC count:** at most one per seat, so at most 28 per match. That is under the ≤ 50 #336 is measured against.

*Rationale.* Two ships per side gives friends separate ships, and four small hulls stay close to the five-ship load
of `scenario fleet` that runs today.

*Implemented by:* #313, #316 (crew assignment and NPC fill), #336.

### D3. The alpha ship roster: small hulls only

- **In:** the **Endeavour** (43 m, every console) and the **USS Strake** (STANDARD, about 10k blocks). Both sides
  draw from the same roster; #323 decides the pairings.
- **Out:** the **USS Cosco** and the **USS Tempest**. The Cosco's fleet setup is 161 to 179 s with p95 ticks of
  55.6 to 66.3 ms and a 6 GB client heap, and #294 (VS load freeze) and #295 (VS `collideWithShips` crash) are open.
  The Tempest is generated by the same code at a quarter of the size and carries the same open issues.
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

The states only move toward `DESTROYED` during a match. A mission-killed ship that is repaired back to fighting
order becomes `OPERATIONAL` again: repair is a game mechanic and must matter.

**Match outcome:**

1. A side is **out** when none of its ships is `OPERATIONAL`.
2. When exactly one side is still in, that side **wins**.
3. When both sides go out on the same Voidcraft tick, it is a **draw**.
4. At the **time limit** (D6) with both sides in, it is a **draw**.
5. There is **no surrender or forfeit** in the alpha.
6. A match with **no human connected on either side for 60 s** ends as **abandoned**: it is reset and recorded with
   no winner. This is an operational rule, not a game outcome, and #313 may tune the 60 s.

*Rationale.* "Last side operational" makes escorts and repair matter, unlike today's flagship-kill rule. A timer
keeps a stalemate from holding the server.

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
- **Death:** the player respawns at their own ship's spawn cell after 10 s. If their ship is `MISSION_KILLED` or
  `DESTROYED` with no `OPERATIONAL` ship left on their side, they spectate until the match ends.
- **Disconnect:** an NPC reclaims their seat after the 5 s grace (D10). If they rejoin while the match runs, they
  return to the same ship and side and can take any seat that is free or NPC-held.
- #318 designs these rules; this record only fixes the policy.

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

### D10. NPC crew policy

- **Damage: killable by the enemy side only.** An NPC crew member can be killed by an enemy-side player, or by
  ship damage whose provenance names an enemy-side ship (weapon hits, explosions it caused). Damage from its own side
  and damage with no attributable enemy source are refused. This needs a crew damage path that the alpha otherwise
  would not have; #336 owns it.
- **Respawn: 30 s**, at the NPC's seat if it is free, or at its standby cell if a human holds the seat. While it is
  dead, its station is unmanned. That window is the tactical reason to target crew.
- **Vacating: the NPC stands at a standby cell** beside its console when a human takes the station. It stays visible
  and reclaims the seat from there.
- **Reclaim grace: 5 s**, the lease length. A human who clicks the console again within it keeps the seat.
- **Naming and appearance:** a nameplate of the form `Helm — Lt. Vance (AI)`, a uniform colour per role, and the
  side's colour or badge. The enemy learns who crews a station only by seeing the NPC (#336's disclosure rule).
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

## Consequences

- #336's acceptance criterion "NPCs cannot be killed (per #311's policy)" becomes "NPCs cannot be killed by their own
  side or by unattributed damage", and it gains a respawn test.
- #336's Definition of Done no longer amends ADR-0087 or ADR-0091.
- #323 balances mirror PvP matches over the Endeavour and the Strake.
- #326 must measure D6's setup budget with four hulls, up to 28 NPCs, and two or more clients.

## Alternatives rejected

- **PvE first.** Recommended for solo queues. The owner chose PvP, and D1's NPC-filled opposing side keeps the solo
  queue working.
- **Invulnerable NPCs.** Simpler and closes a griefing hole. Rejected by the owner; D10 limits the hole to the enemy
  side.
- **No bodiless automation anywhere.** One code path. Rejected by the owner to keep survival play as it is.
