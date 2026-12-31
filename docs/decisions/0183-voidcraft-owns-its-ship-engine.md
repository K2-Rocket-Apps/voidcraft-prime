# ADR-0183: Voidcraft replaces Valkyrien Skies with its own ship engine

- **Status:** **Proposed.** The repository owner approved the direction and all ten phases on 2026-12-22, and a phase
  starts when the one before it passes its gate. Two independent reviews are done ("What was checked", at the end).
  Nobody has accepted the record itself yet.
- **In force in the game:** **not before Phase 8.** Until then the released game needs Valkyrien Skies 2.4.11, and every
  earlier record listed below still governs the running code. What applies now: the module rules of Phase 1, D6 and D7.
- **Owning issue:** [#1048](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/1048). Phase 2 is
  [#1049](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/1049). Every later phase gets its own issue before it
  starts.
- **Verification so far:** `ShipEngineInventoryTest`, `ShipEngineInventoryRulesTest` and `VsPatchInventoryTest`, which
  every `./gradlew build` runs. This decision documents the design. The crash lab verifies the solver separately.
- **Read with:** [the engine rules](../ship-engine-rules.md), [the inventories](../ship-engine-inventory.md).

## Context

ADR-0001 and ADR-0002 made Valkyrien Skies (VS) the moving-structure and physics foundation, behind a Ship API that
Voidcraft owns. That boundary held. Four things about what is behind it no longer fit the game the owner wants.

1. **A VS ship is a pile of loaded Minecraft chunks.** One Endeavour, whose hull fits in 16 chunk columns, keeps 2,209
   chunks tracked and 529 fully loaded. A dedicated server running a test copy with 66 parked ships took 196 ms a step,
   175 ms of it Minecraft and VS, against a limit of 50 ms. The goal is about 400 ships.
2. **Crashes are worked out twice.** VS decides how two hulls bounce. Voidcraft then estimates, a tick later, what
   should have broken. ADR-0166 found that the default physics backend reports no contacts at all and that no backend
   reports how hard a contact pushed. So hulls bounce off each other first and break afterwards. Several open reports
   describe what that looks like: #995, #1006, #1008 and #1015.
3. **A VS ship cannot be packed up.** It has no export or import, which is what blocks ADR-0105's move between servers.
   Its one move between worlds holds the server thread for the whole ship, so ADR-0170 lets only 4,096 blocks cross to a
   planet.
4. **We repair VS from outside.** Twenty-three of Voidcraft's 103 mixins exist only because of it, and records 0080, 0082,
   0085, 0127, 0145 and 0146 are repairs to one release of it.

## Decision

**D1. Voidcraft writes its own ship engine, and VS leaves the game.** The engine owns hull blocks, motion, contact,
breaking, splitting, drawing hulls, walking on them, saving them and moving them between worlds and servers. It is
written from this repository's own rules and tests. No VS code is copied into it.

**D2. The Ship API stays the only door.** Gameplay code keeps talking to the ports in `voidcraft-domain`
(`ShipDirectory`, `ShipStatePort`, `ShipPhysicsPort`, `ShipBlockPort` and the rest). The same rule covers our own engine
**from its first module on**: only the engine modules may name an engine internal. They are `voidcraft-engine` (Phase 2,
plain Java), `voidcraft-adapter-engine` and `voidcraft-adapter-engine-client` (Phase 3). ADR-0002's rule that only the
VS modules may name a VS type stands beside it until Phase 8.

**D3. One contact rule decides motion and damage together.** A block pushes back only as hard as its material can. Past
that it breaks. The one push both crushes the block and slows the ship. There is no separate damage estimate afterwards.
One contact has one answer, and shields, shock and people aboard follow it too. Section 8 of the rules says how hard a
block pushes, how work is counted, and what happens at ground that is not loaded.

**D4. The engine follows [the engine rules](../ship-engine-rules.md).** They settle what is hard to change later: hulls
are not chunks, ships rest, coast and can be stored, results are identical on any number of threads, other threads read
frozen copies, commands are messages that expire, and changes arrive as lists.

**D5. One engine per world, never both.** While both exist, a world runs on VS or on the new engine. The new engine
stays switched off in released builds until Phase 8.

**D6. Every VS patch and every crash file gets a decision before engine code is written.** The three lists under
`docs/ship-engine-inventory/` hold them. The build fails when a Voidcraft mixin, or a production source that names or
uses the collision and contact types, is in no list. A crash file that uses none of those types is not seen and has to
be listed by hand. [The inventories](../ship-engine-inventory.md) say which ones were found that way.

**D7. New crash features on the old engine stop.** Pull request #996 is paused and becomes a source of ideas and test
cases. A crash fix that players need before Phase 8 can still go in on its own.

**D8. Sodium and Iris are the only other mods supported.** VS's patches for Create and the rest are not replaced.

## The ten phases

Each phase has one gate. The next phase does not start until it passes. Phase 3 is the go or no-go point: if it fails,
the work stops, VS stays, and the owner decides what happens next.

| Phase | What it delivers | Gate |
|---|---|---|
| 1. Clean start | This record, the lists, only the VS modules know VS exists, recordings of how ships fly today | Full test run is green and the game plays the same |
| 2. Crash lab | The contact solver, outside Minecraft | All 406 ship pairs at random angles: none passes through another without breaking what it hits, hulls drive in instead of bouncing, resting ships lie still, and 10,000 crash-filled steps give the same result on 1, 2, 4 and 8 threads |
| 3. First flight without VS | Two Endeavours fly, crash and carry two players in a build without VS | The owner flies the crash and says it feels real, two players pass every aboard test, and 66 parked ships hold 20 ticks a second |
| 4. Full engine | Every ship and every crew action, air, mobs aboard, stored ships, our own assembler and commands | The same flight and crew tests pass on both engines, and Voidcraft stays within 25 ms a tick with 100 ships loaded, 40 awake and 60 resting |
| 5. Crashes hit the whole ship | Power, air, engines, shields, wrecks, crew and repair follow a crash at once | A crashed Endeavour has the right power, air and damage before and after a reload, and those systems' tests pass |
| 6. The world and fleets | Ground, water, weather and mobs that break hulls; planets and warp on the engine; many ships at once | Every row of the world table has a passing test. 400 ships, 40 of them awake, hold 20 ticks a second for two hours on the R710. With all 400 awake the server may slow down, but no ship is lost, stuck or thrown. Fleet and capital crashes stay inside the time and network limits on the R710 |
| 7. Feel | Real weights, thrust and ground strength | The owner likes how each ship flies and hits |
| 8. Remove VS | Worlds converted, both VS modules and the dependency deleted | The game starts on a machine that never had VS, and converted copies of the owner's worlds survive a full playtest |
| 9. Earth to space, no loading screen | One unbroken view across worlds | Two players cross both ways with no freeze over a tenth of a second and the same speed and damage on both sides |
| 10. Space across servers | A ship and crew move to a region on another server | Two players jump 100 times and nothing is lost or copied, even when a server is killed in the middle |

The full Phase 2 gate also sets numbers for how deep hulls drive in, how fast they may part, how far blocks may overlap
and how much of the damage must have slowed a ship. They are the acceptance criteria of #1049.

## Earlier records this changes

"Superseded" means the clause stops applying at that phase. "Amended" means its intent stays and the VS half of it goes.
"Carried over" means the engine has to keep the behaviour. A record not listed here is unchanged. Some record numbers
are used by two files. Of those listed here they are 0122, 0146, 0169 and 0179, so these are named.

### Foundation, boundaries and threads

| Record | Clause | Change | Phase |
|---|---|---|---|
| 0001 | VS, VS Core, Krunch and Kotlin rows, the VS repositories, public-API boundary, backends and native limits | Superseded. Minecraft, Fabric, Java, locks and checksums stay | 8 |
| 0002 | D1, the two VS adapter modules and the `VS_*` rules | Superseded by engine modules under the same kind of rule. The VS modules are deleted | 8 |
| 0002 | D2, P0 reads the ships VS has loaded | Amended: P0 reads the engine's ordered events. The order P0 to P10 stays | 3 |
| 0002 | D2, G2: blocks change only in P2 and P8 | Amended: the blocks a contact broke change when the tick opens, before P0. From P0 on G2 stays as it is | 3 |
| 0002 | D2, G8: no phase waits for another thread | Amended: the server thread may wait for the engine's workers in one place, when the tick opens, before P0. No phase waits | 3 |
| 0002 | D3, the physics thread belongs to VS, one step behind, results dropped and repaired | Superseded: the engine owns its workers and publishes one whole view a tick | 3 |
| 0002, 0008 | 0002 D3's quiesce step 5 and 0008 D6: a ship that stays unloaded past a time window is retired | Superseded: time never retires a ship, only removal does. `RETIRED` stays final | 4 |
| 0002 | D4, unloading is inferred because VS reports none | Amended: the engine reports every load, rest, store and removal. Awake and resting are `ACTIVE`, stored is `SUSPENDED` | 3, 4 |
| 0002 | D7, the matrix rows that give motion, transforms, collision, mass and block access to VS | Superseded: the engine owns them | 8 |
| 0003 | D3, the half of a tick kept for "Minecraft, Valkyrien Skies, other mods, I/O, and operating-system variance" | Amended: engine work on the server thread counts in Voidcraft's half. Each tier's total stays. The split between phases has no line for the engine and has to be made again before Phase 3 is measured. How much the engine gets of each tier is not decided | 3 |
| 0003 | D5, VS's network traffic "is additional and is not budgeted here" | Amended: ship movement, hull blocks and engine events count in Voidcraft's network budget. Phase 3 reports them. An estimate for 40 flying ships is 59 KiB/s for one player, over the Fleet average of 48, so Phase 4 has to send far ships less often | 3, 4 |
| 0004, 0128 | The VS licence sections | No longer apply once nothing depends on VS | 8 |
| 0005 | The VS half: the VS version and backends in D1, D2, D4's rules 1 (no unload on the server), 5 (bursts of connectivity events), 6 (check the backend) and 8 (VS ids are stable) | Superseded. What stays: the platforms in D1, the Fabric versions in D3, and D4's rules 2 (a client that loses sight of a ship has not seen her destroyed), 3, 4 (topology comes from our own reading of the blocks) and 7 | 8 |
| 0006 | D5, block reads go through loaded shipyard chunks; every write commits whole in P8 | Amended: reads come from ship sections. Voidcraft's own writes stay one whole plan in P8. The blocks a contact broke are applied when the tick opens, and a cell that changed meanwhile is left out and counted | 3 |
| 0006 | D6, a claim is not proof of occupied blocks | Superseded: the engine answers which ship holds a cell | 3 |
| 0006 | D7, one force per ship per tick | Carried over, with 0167's expiry and the one-time push of 0179 (kinetic shield) | 3 |
| 0006 | "Valkyrien Skies inventory" | Superseded. D1 to D4, D8 and D9 stay | 8 |
| 0007 | The whole live adapter, D1 to D6 | Superseded. Its shared contract tests are carried over and must pass on the engine | 8 |
| 0008 | D5, nothing can trigger the split policy; the per-world map from ship key to VS id | Superseded: the engine gives globally unique ids, and later splits ships | 3, 5 |
| 0008 | D1, the counter that hands out ship keys | Amended: it counts inside a block of numbers that belongs to the world | 3 |
| 0011 | D3, three backends; the VS cadence findings | Superseded. D1, D2 and D4 (units, torque, refusing bad input) stay | 8 |
| 0020, 0032, 0033 | D7, D5 and the wiring that assume no split event | Amended: a split arrives as an event and those systems follow it | 5 |

### Ships in the world, creation and capital hulls

| Record | Clause | Change | Phase |
|---|---|---|---|
| 0024 | D1 to D3, ships are made with VS's assembler item, whose footprint is checked | Superseded by our own assembler. D4 (a new ship is found the normal way) and D5 (refuse rather than harm a world) stay | 4 |
| 0025 | D7's VS transition adapter, D9's gravity through `vs_dimension_parameters` | Amended. One space dimension and its sectors stay | 6 |
| 0026 | D2, finding a block's ship by shipyard position | Amended: the engine answers it. D5's named failures stay | 3 |
| 0030 | All of it, keeping shipyard chunks loaded | Superseded: a hull has no chunks | 8 |
| 0069 | D2's force-loading of the shipyard in slices; the shipyard claim in D5 | Superseded: a hull has no chunks. D1, D2's budget of changes a tick and its no-progress watchdog, D3's section reads, D4, and D5's arena limits stay | 4 |
| 0080, 0085 (D1), 0145, 0146 (ship-data delta) | Repairs to VS's packets, particles, player identity and delta | Superseded with the thing they repair | 8 |
| 0082 | D1, and the queue draining of Amendment 2 and D6: switching off VS's drag controller | Superseded with VS | 8 |
| 0082 | D3 and Amendments 1 and 3: which hulls feel air and which coast | Carried over. The engine has its own air, checked against the flight recordings | 4 |
| 0127 | The decision, the repair to VS's chunk list | Superseded with VS. The combat correction in the same record (the Strake's tube and conduit) stays | 8 |
| 0097 | D1, hold a capital hull still while she is built | Carried over as an engine hold. D3 and D4's shipyard loading is superseded | 4 |
| 0111 | D4 and D5, the assembler item, `/vs delete` and loaded chunks while building | Amended | 4 |
| 0110 | D9, clamps and friction at release | Amended: the contact rule has to hold her | 4 |
| 0113 | The reason that depends on where VS centres the shipyard | No longer applies. The height stays | 8 |
| 0120 | D3, roster limits that come from VS bugs | Amended: measured again on the engine | 6 |
| 0122 (match runtime) | D6, a reset that cannot be told about a disassembled ship | Amended: the engine reports it | 4 |
| 0124 | D1's check that the arena reaches no shipyard; D3's turn through `/vs teleport`; D4's residency of a ship outside; D7's purge of saved shipyards | Superseded: there is no shipyard | 4 |
| 0124 | D5 and D6, the crash sweep and the reset find ships by VS id and saved claim | Amended: by ship id. A crash sweep and a verified clean reset are carried over | 4 |
| 0160 | D1, owner is whoever used VS's assembler | Amended: the owner is whoever used ours | 4 |
| 0160 | D4, the ownership file holds the VS id, and a different id denies access | Superseded by the permanent ship id. Converting a world rewrites the file, or every owner is locked out | 4, 8 |
| 0162 | VS as a library input of the protected jar | Superseded | 8 |

### Crew, drawing and systems that ride a ship

| Record | Clause | Change | Phase |
|---|---|---|---|
| 0023, 0029 (D2), 0042, 0043 (D3), 0073, 0079 (its two crew packets) | VS ids and shipyard positions sent to clients | Amended: ship id and ship-local position | 4 |
| 0058, 0089 | Test staging that names VS commands or costs | Amended | 4 |
| 0059 | D3, hull motion is not slowed with the simulation | Superseded: the engine can run slowly on purpose | 3 |
| 0060, 0065, 0083 | Passes hooked around VS's drawing | Amended: hull drawing is ours, and the pass order is settled again | 4 |
| 0072, 0081 | Joints rejected because VS joints were unusable; weights used for tow limits | Amended. One frame per ship and D1 stay; the weights change with real ones | 5, 7 |
| 0076 | The reason that VS cannot carry a ship inside a ship | No longer applies. A docked craft stays a shell of blocks in her carrier | 5 |
| 0079 | The clauses about VS dragging players, and Amendment 1's checks around it | Amended. The crew standing on the deck at any angle is carried over | 3 |
| 0087, 0091 | 0087 D3: VS deletes a hull whose last block goes, and a target is then gone. 0091 D3: a kept course ends when her ship leaves the active set | Carried over as two engine rules: a ship with no blocks left is removed, and a course being flown keeps her from resting or being stored | 3, 4 |
| 0099, 0140 | 0099 D2, and 0140's order around VS's mounted camera | Amended: the camera follows our own drawn pose. How it feels stays | 4 |
| 0107 | D1, VS carries a player who stands on a hull | Amended: the engine carries them | 3 |
| 0129 | D2, the seat entity in the shipyard; D5; Amendment 2's camera order | Amended: the seat is fixed to a ship-local cell | 3 |
| 0129 (D4), 0170 (A7) | A rider who changes dimension loses the seat. A move ends every lease aboard, and they are given back afterwards | Amended: seats, leases and held keys carry on over a continuous move between worlds. A teleport still ends a lease | 4 |
| 0136 (D2), 0137 (D5), 0141 (D3) | "Aboard" is what VS says it carries | Amended: the engine says who is aboard | 4 |
| 0146 (appearance tool) | D1, D4 and D5, looks stored in shipyard chunks | Amended: a hull's looks travel with her sections. World blocks do not change | 4 |
| 0148 | D10 to D12, hiding ships through VS render events and Sodium internals | Amended: our own drawing asks whether a ship is hidden | 4 |
| 0152, 0172 | Amendment 16's destination tickets; how a drone finds cargo by shipyard extent | Amended | 4 |

### Contact and collision

| Record | Clause | Change | Phase |
|---|---|---|---|
| 0161 | D1 to D6, the owner's answers | Carried over. D7's two-ship coordinator, Amendment 1 and D4's note that VS still stops the bodies are superseded | 5 |
| 0164 | The hull surface index | Amended: built from ship sections and their versions | 3 |
| 0166 | What VS reports about contacts | Kept as history. D1 to D6, the witness and the backend policy, are superseded | 8 |
| 0167 | D1 to D5, frames expire on a stalled server | Carried over exactly, with D2's limit: after 15 steps only the lift the frame had, never more than her weight, and a brake on her spin. The VS mechanism goes | 3 |
| 0169 (contact episodes) | D1 to D10 | Superseded: one solver, one group, one result. Applying work exactly once is carried over | 5 |
| 0175 | The material profiles | Amended into one table of strength, weight and grip, with a version. A saved ship never keeps her weight as truth. The profiles stay for hull blocks. A block now pushes with the larger of its static strength and its crush work over one block, because the two columns disagree. Natural ground gets rows of its own | 2 |
| 0177 | Contact damage planned on the server | What stays: the server checks claims and protection, each block breaks once, and its cause is kept. Superseded: staging the plan in P7, one contact a ship at a time, and refusing the whole patch when one cell changed. The ship has already slowed down by then, so only the changed cell is left out, and it is counted | 5 |
| 0178 | Protection and who is to blame | Carried over, with two changes. Speed another ship gave her no longer counts as her own when the engine asks who drove (5). Ramming between match ships is off by default, as 0161 D3 says (4) | 4, 5 |
| 0179 (collision mass feedback) | All of it: leave the VS solver's velocities alone, read the new weight a step later | Superseded: weight, balance and motion change with the broken blocks, in the same step | 5 |
| 0179 (kinetic shield) | The law, the exemptions and the one-time push | Carried over. The shield becomes a contact inside the solver | 5 |
| 0179 (kinetic shield) | The limit that a push is lost when a later frame replaces it unread | Superseded: a push that no step has read is added to the next one | 3 |

This decision would supersede the proposed collision records 0181 and 0182 in pull request #996 if they merged.
The records with those numbers on `develop` cover planetary approach and far hulls. Both remain in effect.

### Planets, warp and several servers

| Record | Clause | Change | Phase |
|---|---|---|---|
| 0102, 0104 | Who owns what in a cluster, player handoff | Unchanged; Phase 10 follows them | 10 |
| 0103 | Universe address and fences (proposed) | Used by the engine rules for region plus local position | 10 |
| 0105 | Moving a ship between servers, blocked because VS cannot export one | Unblocked by the engine's ship package. Its steps stay, and so does one owner at a time. Proposed change, which the owner confirms before Phase 10 starts: seats, courses and ships that tow or dock go along instead of being dropped or refused | 10 |
| 0163, 0170 | The VS move underneath a planet crossing; the limit of 4,096 blocks in 16 columns | Superseded. The records, stages and crash recovery are carried over. A record may name several ships, and more than one crossing may be open at a time | 6, 9 |
| 0171 | D1, two VS moves through a corridor | Amended. The state machine and its orders stay | 6, 9 |
| 0176 | D6, gravity through `vs_dimension_parameters` | Amended | 6 |

## Choices the plan assumes

The owner can change these at any time. They are recorded so that nobody mistakes them for measurements.

- Broken-off sections become real wrecks in the first release. Snapping a ship in half goes in only if a rule is found
  under which ships at rest never break.
- A crash too big for its share of a tick runs in slow motion until it is done.
- Strakes and bigger ships do not cross to planets before Phase 9. Capital ships land on rock and pads, not on soil.
- A crash can kill crew once the dampers are overwhelmed. Armour weighs more than glass from Phase 7.
- A holed ship floods and sinks. Sealed rooms stay dry.
- The 400 ships are Endeavour size or smaller with up to four capitals, and about 40 are in use at once.

## Consequences

- Voidcraft takes on a large piece of work that VS does today: storage, contact, networking, drawing and walking on
  hulls. The biggest unknown is drawing a moving ship and walking on it, which is why Phase 3 comes before the large
  build.
- Two engines exist side by side from Phase 3 to Phase 8. Every flight and crew test has to run on both.
- Worlds have to be converted once, in Phase 8, from copies. The last version with VS has to stay available to go back
  to.
- Issues and records written against VS stay true for the released game until Phase 8, so they are not closed by this
  one.
- Work already in progress may meet this one: terrain LOD (#1004) touches drawing, and #1016 makes parked ships cheaper
  on VS. Each is decided on its own.

## Amendment 1: the engine module and how it is kept apart (#1049)

`voidcraft-engine` (`dev.voidcraft.engine`) is the fifteenth module, and the ninth that has no Minecraft on its classpath.

- It may use `voidcraft-model` and plain Java. It may not name Minecraft, Fabric, VS, another Voidcraft module or a
  library. The rules are lines in `verification/issue-2-architecture/rules/module-rules.txt`, so both gates of ADR-0002
  check them, in the source and in the compiled classes.
- Only `voidcraft-bootstrap` has an edge to it, because the crash lab's tests need the ship builders that live there.
  Main code there may name the engine only inside `dev.voidcraft.bootstrap.engine.own`, a package that does not exist
  yet. Anywhere else it is refused as `OWN_ENGINE_NOT_IN_USE`. Phase 3 makes that package, together with the two adapter
  modules of D2.
- It is not in `voidcraftBundle`, so it is in no jar a player gets.
- `EngineModuleBoundaryTest` seeds each forbidden reference and expects it to be refused.
- The crash lab is in `modules/voidcraft-engine/src/lab`. It is compiled into the tests of the engine module and of the
  root project and never into main code.

## Rejected options

- **Keep VS and keep repairing it.** The chunk cost is how VS stores a ship. It cannot be tuned away from outside, and a
  patch per symptom is what led to six repair records.
- **Fork VS.** It brings the shipyard, the closed physics library and patches for mods we do not support, and it leaves
  the crash worked out twice.
- **Keep VS for flight and take over only crashes**, which is what pull request #996 does. Its solver has to imitate one
  backend's step, handles one prepared pair or one ship on soil at a time, and hands the ships back afterwards. The
  chunk cost stays.
- **Use another physics library.** Libraries of rigid bodies separate shapes. They have no notion of a contact that is
  only as strong as the block behind it, and the game would again compare two answers.
- **Switch in one step.** Without a small first flight, the riskiest part would be found out last.

## What was checked, and what was not

- The VS jar's patch counts were read from the pinned 2.4.11 jar. See [the inventories](../ship-engine-inventory.md).
- The chunk and step times come from one 4-core cloud machine with no players, mostly one run for each count. Half the
  ships were Endeavours and half Strakes. The build was a test copy with a trial fix for parked ships being scanned
  again and again, and with background saves for shields and reactors, so the released game may be slower. The raw data
  is not in this repository. The R710 was not used for them. ADR-0109 has an earlier run there, on VS: 8.7 ms a tick
  with 1 standing ship of 299 blocks, 31.1 with 8 and 89.0 with 32 (middle values).
- The clauses above were read in the records themselves. A record that mentions VS only in passing is not listed.
- **Review:** two independent reviewers of the same model family, with different briefs: one read this record and the
  rules against the earlier records, the other checked the lists and their tests against the code. What they found
  changed the Phase 6 gate, the rules for late workers, applying results and lost pushes, about thirty rows above, 34
  rows of the lists (seven of them new), and what the list tests catch.
- **No review from another model family was done.** This record changes ADR-0002 D1 to D3, and D8 asks for one there.
  The owner's rule in `AGENTS.md` does not require it.
