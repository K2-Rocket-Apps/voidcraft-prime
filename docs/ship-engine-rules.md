# Ship engine rules

The rules everyone building or using Voidcraft's own ship engine follows. The decision is
[ADR-0183](decisions/0183-voidcraft-owns-its-ship-engine.md). **The game on `develop` runs on Valkyrien Skies (VS) until Phase 8.**
The engine itself is being built in [`voidcraft-engine`](../modules/voidcraft-engine/README.md) (Phase 2, #1049),
where only tests use it. That page describes the current progress. [How a contact works](ship-engine-contact.md) says how two bodies
push each other and break. To change a rule, change this page and the record in the same
pull request, before the code.

Every number below is marked:

- **Measured**: seen in a real run, on VS unless it says otherwise.
- **Target**: what the engine aims for. Nobody has shown it yet.
- **Rule**: a limit the code must enforce, whatever the measurements say.

"E1" to "E13" and "M1" to "M7" are the names the multi-core work uses for its needs. Section 12 lists them all.

## 1. Where hull blocks live (E1)

- A hull's blocks belong to the ship. They are held in 16×16×16 sections, addressed by ship-local cell. They are **not**
  in any Minecraft world, at any position.
- **Ship-local cells count from one fixed origin, the same for every ship, above the build height of every world.** So a
  ship-local cell can never be mistaken for a place in a world.
- A hull adds no chunks, chunk tickets or border chunks, and nothing to any list Minecraft walks each tick. **Rule:** 0.
  **Measured** on VS: one Endeavour keeps 2,209 chunks tracked, 529 of them fully loaded, for a hull that fits in 16.
  The real ground ahead of a moving ship is the world's, not hers, and is asked for in time (section 8).
- Chests, consoles, redstone, hoppers and growing blocks aboard keep working through a level view of the ship. That view
  answers block reads and writes in ship-local cells, and distance and "who is near" in world position. Each block that
  needs a tick registers itself. A plain hull block costs nothing per tick.
- That view may be a private Minecraft level object, one for each ship in memory. It is never in the server's list of
  levels, it loads no chunk, and Minecraft never ticks it.
- Nothing in the engine walks every loaded chunk, every ship's every block, or every pair of ships in a tick.

## 2. Awake, resting, stored (E2)

| State | Meaning | Server cost per tick |
|---|---|---|
| Awake | Moving, fighting, crewed or touched | Full. **Target:** 0.1 ms or less for one more ship that touches nothing |
| Resting | In memory, still, held up | None. **Target:** 0.005 ms or less for one more ship |
| Coasting | In memory, in space, moving. Nothing pushes or touches her, and nobody is near | As a resting ship. She is not stepped: her place and turn come from a formula of time |
| Stored | On disk. Id, name, place and size stay in memory | None |

- "Still" is judged from the speed the step actually produced. It is never judged from predicted travel, because one
  step of gravity makes every parked ship look like it is moving.
- A ship wakes for a force or helm command, a contact, a moving ship close by, damage, a block change, lost support, a
  player boarding or coming near, a weapon or tractor lock, or a request that names its reason. A resting ship whose
  ground is removed falls on the next physics step.
- A coasting ship's path is tested against the others once a second, two seconds ahead. She wakes before anything could
  touch her.
- Voidcraft can read the state, hear it change, ask for a wake, and block rest and storage with a named reason, such as
  an overheating reactor or a course being flown. On waking, the engine says how many steps passed, so power, air,
  shields and heat can catch up.
- In [ADR-0002](decisions/0002-boundaries-authority-tick-thread-model.md)'s words, awake, resting and coasting are all
  `ACTIVE`, and stored is `SUSPENDED`.
- **Time never retires a ship.** A stored ship keeps her id and her records until she is removed.
- **When a ship's last block goes, she is removed:** the event is raised, her file is deleted, and her id is never used
  again.
- Storing or waking a ship pauses the server thread for no more than 2 ms in any one tick (**target**). Waking is done
  in small pieces while she is inactive, then switched on in one tick.

## 3. Groups and workers (E3)

- Ships that touch, tow, hold or dock are one **group**. Ground never joins two ships into one group. Two groups share
  no changeable data, so each can be solved on its own core. A group is never split across cores halfway through a step.
- **Rule: the result is exactly the same on 1, 2, 4 and 8 threads**, to the last bit. That means:
  - ships, contacts, blocks and results are ordered by id and cell, never by which thread finished or by a hash map's
    order;
  - sums are added in that fixed order;
  - no clock, no thread count and no unseeded random number may change a result;
  - Java's `StrictMath` is used wherever `Math` is allowed to differ between machines.
- The number of workers is a setting with an upper limit, so cores are left for Minecraft and for Voidcraft's own
  workers.
- One huge group must not hold up the others. A group whose counted work is over its share runs in slow motion
  (section 8). Work never piles up.
- **Late workers change the time, never the result.** If the workers have not finished when a tick opens, the server
  thread helps them and waits. The delay is counted and reported. Being late never starts slow motion, because that
  would let the clock change a result.
- **Target:** 4 cores at least 2.5 times as fast as one, with 40 separate ships awake.

## 4. The frozen ship view (E4)

- Each server tick publishes **one** immutable view that holds every ship, all at once: id, position, rotation, speed,
  spin, weight, centre of weight, inertia, world, state and version. The view carries the engine's tick and step number.
- All ships read in one server tick come from that one view, so they always belong together.
- A tick is three physics steps. Each ship in the view says how many of them her group finished. A group in slow motion
  may have finished none: she is shown at her last finished step, never halfway through one.
- Blocks come as immutable sections. Each has a version. A new view reuses every section that did not change, so an edit
  costs the sections it touched and not the ship.
- Any thread may read a view, with no lock, for as long as it holds it. Reading never touches a Minecraft object.
- A view is a fact about its tick. Code that acts on one later has to check that the version still holds.

## 5. Commands are messages (E5)

- Voidcraft sends at most one force frame per ship per tick: net force and turning force, in ship axes, never changed
  after sending.
- **A frame expires.** It is applied in full for 15 physics steps (**rule**, from
  [ADR-0167](decisions/0167-actuator-frames-expire-on-a-stalled-server.md)). After that, until a new frame arrives, the
  engine keeps two things from it: the part of its force that points up, never more than the ship's weight, and a brake
  on her spin, never stronger than the frame's own turning force. **A ship whose last frame gave no lift gets none.** VS
  kept applying the last frame and launched ships.
- **A one-time push is applied exactly once**, on the first physics step that reads it, however late the server is (from
  [ADR-0179](decisions/0179-kinetic-shield-barrier.md)). A push that no step has read yet is added to the next one, so a
  new frame never loses it. The step that uses the sum clears it. Never send a push as a repeated force.
- **Gravity and air are the engine's own forces, not part of a frame.** Both come from the world she is in, and both are
  zero in space. Air drag also depends on the hull: every hull below capital size feels it, and capital hulls coast
  ([ADR-0082](decisions/0082-capital-hulls-fly-without-valkyrien-skies-aerodynamics.md)). **Measured** on VS, in one
  recording each: at All Stop an Endeavour slows by 0.72 m/s² in air and 0.20 in space. Phase 4 brings air over and
  checks it against the flight recordings. Phase 3 has gravity and no air, so hulls coast further there.
- Block edits asked for by Voidcraft go in as one batch, are applied on the server thread in a fixed order, and return
  which cells changed and why the others did not. Section 9 has the rule for blocks a contact broke.
- A teleport raises the ship's **incarnation**, and a command for the old one is refused and counted, never applied. A
  continuous move between worlds or servers raises her **move number** instead: seats, leases, held keys and orders in
  her own frame carry on, and only an order that names a place or a target of the old world is refused.

## 6. Change lists (E6)

- Every ship keeps a version, and the sections and cells changed since any recent version. A reader that is too far
  behind is told to read the ship again. It never gets a partial answer.
- Spawning, removal, splitting, joining, waking, resting, storing and changing world arrive as events, in order.
- **No Voidcraft system scans a hull to find out what changed.**

## 7. Regions, ids and positions (M1 to M3)

- **M1. One engine object per region of space.** It has no static or global state. Every limit on its work is its own.
  One server can run several, and the same region can later run on another server.
- **M2. Ship ids are unique everywhere** and never come from one server's counter. Short numbers that must be saved
  (ship key, part key, task, invitation) come from a block that belongs to the world, and a counter follows only its
  own block. The block and the world's own id are saved with the world. The short ship numbers in the engine's own
  packets belong to one connection. Which server owns a ship is a separate counter beside the id. A write from an old
  owner is refused.
- **M3. A position is a region plus a local position.** Physics runs near a local origin, so it stays exact far out.
  Code that wants a world position asks for the conversion by name.

## 8. One contact rule

**A block pushes back only as hard as its material can. That one push both crushes the block and slows the ship.**

- One solver decides motion and damage in the same step. There is no second estimate of damage afterwards, and no damage
  that slowed nobody. The solver counts any damage it cannot tie to a push. The Phase 2 test allows at most 5% in any
  crash, and the figure is reported, not hidden.
- **How hard a block pushes, for each square metre:** the larger of its static strength and its crush work divided by
  one block. It pushes that hard until its crush work is used up. Hull plate: 4 MN over 1 m. (**Rule.** No other sum may
  be used, also not for keels, landing feet or ground.)
- Ship against ship, ground, wrecks, shields, landing gear, docking clamps and protected blocks are solved together, in
  the group they belong to.
- **One contact has one answer.** Whether a block breaks, holds, or holds unless its ship drove into the contact, is
  settled at first touch and kept until the two part. Blocks, wear, shock, shields and people aboard all follow that
  answer. A block that holds has unlimited strength: it stops things, throws nothing back and does not break. A ship
  drove into it only with speed of her own, not with speed another ship gave her.
- Strength, weight and grip for every block come from **one table**, used for motion and for damage. The table has a
  version. A saved ship never keeps weight, centre or thrust as truth. A block in the ground may have another row than
  the same block in a hull.
- A broken block takes its weight, and the motion it had, with it in that same step. Broken ground does too.
- A gentle touch breaks nothing, and below a block's static strength it leaves no wear. There is no list of excused
  contacts.
- **Ground that is not loaded is neither solid nor empty.** A ship whose next step would touch it does not take that
  step. She is held where her last finished step left her, keeps her speed, and goes on when the ground arrives. Nothing
  pushes and nothing breaks. Ground that may not break, such as the world border, is marked before the step.
- **Overlap that no motion caused** gives no push, no speed and no damage: a block placed, a door shut, a ship woken
  inside stone, a block the server refused to break. Either side may move out of it. Only blocks that motion drives
  deeper push and break.
- **Work is limited by counting, never by the clock.** A time limit gives a different result on a slower machine, which
  breaks section 3. Two things are counted:
  - **solver work** (contacts, and blocks that come off or change): a fixed amount a tick for each group;
  - **world blocks to be written:** one amount a tick for the region, shared out equally in id order.

  Both are settings, and neither follows the machine's own core count. A step that has begun always finishes. One step
  takes at most 2,000 blocks off in one group (**rule**, a starting number); the rest wait for the next steps.
- **Slow motion:** a group with more counted work than its share spreads it over several ticks. Only those counts start
  it, so every machine does the same. Inside that group time runs slowly and nothing is skipped. Other groups run at
  full speed. Players in it see their ship slow down.
- **A ship in a slowed crash has her own time:** one tick for every three steps she has finished. Everything that
  belongs to her counts in it: shields, polarization, dampers, power, air, reactor heat, fire, the cooldowns of her
  guns, repair and drones aboard. **On server time stay** people, their health and hunger, screens, the network, and
  shots that arrive from outside.

## 9. Who may change the world

1. **A tick opens**, before ADR-0002's first phase (P0). The server thread waits for the last steps if they are not
   done. This is the only place it may wait for a worker.
2. It applies what those steps did to hulls and world, in a fixed order: by kind of change, then ship id, then cell.
   Then it publishes the new frozen view. P0 to P10 run on that view, and no result of a step is applied while they run.
3. **A tick is sealed**, after the last phase (P10). The commands, block changes and weights are frozen and the next
   steps start.
4. Workers solve groups on that frozen data. They never touch a world, an entity, a player or a Voidcraft system.

**A block that changed between sealing and applying is left out of the damage, and counted.** The motion already worked
out is kept, because it has already happened. Nothing is undone, and the other blocks of that contact still break.
Claims, protection and who is to blame go in before the step, as the contact's one answer (section 8). The server still
checks before a cell breaks. One it refuses goes back to the solver and is counted. Each cell breaks once.

Packets may be built on workers. Anything that touches a player, a world or a file's final name does not run on one
without saying so here.

## 10. Files, on Windows and Linux

- One file per ship. It is written off the server thread, only when something changed, first to a temporary file beside
  the real one and then moved over it. A crash leaves the old file or the new one, never half of one.
- **It has to work on both systems.** Windows refuses to open a folder to force it to disk, refuses to replace a file
  that something else has open, ignores upper and lower case, and reserves names such as `CON`. Follow the existing
  stores, which carry on without the folder force and try a blocked move again later (`FileReplace`,
  `ReactorPersister`). Never build a file name from a player's text. Tests have to inject the exception Windows throws,
  as `DurablePlanetFileWindowsTest` does.
- A file has a format version, a size limit and a hash, and each part of a ship's file has its own. Blocks and items
  are written by name, never by the number one world gave them, and times as time left, never as a server's tick; only
  the header holds the moment of saving. A newer version than the code knows is refused, and the file is left exactly
  as it was. A part that must be understood and is not refuses the whole file. Apart from the time and the save number
  in the header, the same ship always gives the same bytes.
- Files that belong together are written beside the old ones and swapped in after one record says all are safe.
- Exactly one live copy of a ship exists at any time. A crash at any point leaves one, never none and never two.

## 11. Server time and network

From [ADR-0003](decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md). These are budgets, so they are
limits to meet, not measurements. **Engine work on the server thread counts as Voidcraft's.** ADR-0003 also splits each
total between the tick phases, and that split has no line for the engine. The totals stay. The split has to be made
again, with an engine line for every tier, before Phase 3 is measured. **How much of each tier the engine gets is not
decided.**

| | Limit |
|---|---|
| Voidcraft, any tier, 95th percentile | 25 ms a tick. Another 25 ms stays free for Minecraft and everything else |
| Small battles (S), typical / slow (95%) / worst (99%) | 3 / 6 / 12 ms |
| Large (L) | 9 / 18 / 30 ms |
| Mega (M) | 12.5 / 25 / 40 ms |
| Fleet | 11 / 22 / 35 ms |
| Whole server | 40 ms typical, 50 ms slow, 75 ms worst |

What the engine aims for inside that, with 400 ships, 40 awake and 360 resting. All are **targets**. The 8 ms is for
this test only. It is not the engine's share of a small battle, whose whole budget is less than that.

| | Target |
|---|---|
| Engine work on the server thread | 8 ms or less, slow ticks included |
| 360 resting ships together | under 2 ms |
| Whole server tick | 40 ms typical, 50 ms slow |
| 66 parked ships (the Phase 3 gate) | 20 ticks a second |

**Network, for each player.** VS's own traffic was never in ADR-0003's budget. Ship movement, hull blocks and engine
events are ours, so they are in it, and are reported on their own line from Phase 3.

| | Average | Slow (95%) | Most in one tick |
|---|---|---|---|
| Small battles (S) | 8 KiB/s | 24 KiB/s | 16 KiB |
| Large (L) | 24 KiB/s | 64 KiB/s | 16 KiB |
| Mega (M) | 40 KiB/s | 96 KiB/s | 20 KiB |
| Fleet | 48 KiB/s | 128 KiB/s | 24 KiB |

A player who joins gets at most 8 KiB of the starting data a tick. **Targets:** 1.5 KB/s for a flying ship, nothing for
a resting one. Forty flying ships near one player would then be about 59 KiB/s, **over the Fleet average**. So Phase 3
reports the number, and Phase 4 has to send far ships less often to fit.

**Measured** on VS for comparison: a dedicated server on a 4-core cloud machine, no players, ships parked, mostly one
run each. Half the ships were Endeavours and half Strakes. The build was a test copy with a trial fix for parked ships
being scanned again and again, and with background saves for shields and reactors. The released game was not measured.

| Parked ships | Whole tick | Voidcraft | Minecraft and VS | Ticks a second |
|---|---|---|---|---|
| 12 | 48 ms | 7 ms | 41 ms | 20 |
| 24 | 73 ms | 10 ms | 62 ms | 14 |
| 48 | 137 ms | 18 ms | 118 ms | 7 |
| 66 | 196 ms | 22 ms | 175 ms | 5 |

**Measured** on the R710, also on VS, in an earlier test ([ADR-0109](decisions/0109-space-content-framework.md)): small
ships of 299 blocks standing in space, nothing else in the world, the player far away. The whole tick took 8.7 ms with 1
ship, 31.1 with 8 and 89.0 with 32 (middle values). With 32 the server ran at 11 ticks a second. The new engine has not
run there.

**400 ships all awake is not a speed target for one server, but it must still survive:** the server may slow down, and
no ship may be lost, stuck or thrown. Phase 6 tests that.

## 12. When other work can build on it

**The multi-core work may start when Phase 3 passes its gate.** That gate includes:

- sections 1 to 6 working in a real server, as far as the table below says for Phase 3;
- the parked ship test run again on the engine with 0, 24 and 66 ships, with numbers;
- a replay of 10,000 steps full of crashes that gives the same result on 1, 2, 4 and 8 threads;
- one engine per world, so that nothing runs twice.

**Missing at that point:** ships cannot be stored, coast, split, join or change world yet, and the events for those are
never raised. Code written then has to accept them, and cannot test them.

What that work asked for, and the phase that brings it. Nothing here may be designed out earlier.

| | Need | Phase |
|---|---|---|
| E1 | Hulls are not chunks | 3 |
| E2 | Awake and resting; stored; coasting | 3; 4; 5 |
| E3 | Groups on workers, the same result on any number of threads | 2 in the lab, 3 on a server |
| E4 | Frozen views | 3 |
| E5 | Commands as messages; refused after a teleport; carried on over a continuous move | 3; 4 |
| E6 | Change lists and events: spawned, removed, woke, rested; stored, joined, changed world; split | 3; 4; 5 |
| E7 | A portable ship package: her file; storing her and changing world; every size between worlds; between servers | 3; 4; 9; 10 |
| E8 | Contacts reported by the engine | 2 in the lab, 3 on a server |
| E9 | Quick "what is near here" lookups; stored ships too | 3; 4 |
| E10 | Updates only for players they matter to; far ships less often | 3; 4 |
| E11 | Saves off the server thread; proven when the server is killed | 3; 4 |
| E12 | No built-in ship limits | From the first engine code |
| E13 | Built-in measuring: plain Java; in the game | 2; 3 |
| M1 | One engine object per region, no global state | 2 |
| M2 | Ship ids unique everywhere | 3 |
| M3 | Region plus local position | 2 in the lab, 3 on a server |
| M4 | One owner at a time: the counter is in the file; enforced between servers | 3; 10 |
| M5 | Ships that touch, tow or dock change region together | 9 |
| M6 | Read-only copies of a neighbour region's ships | 10 |
| M7 | One handoff for every move: between worlds; between servers | 4 (one move for a list of ships), 9; 10 |

**No agreement is recorded yet** from the agent that does the multi-core work. Its answer goes here.

## 13. Names that stay

`ShipDirectory`, `ShipStatePort`, `ShipPhysicsPort`, `ShipBlockPort`, `ShipLifecyclePort`, `ShipLocatorPort`,
`ShipProximityPort`, `ShipTransferPort`, `ShipSavedTransferPort`, `ShipRelocationPort`, `ShipConstructionPort`,
`CollisionBodyPort` and `CollisionGeometryPort` stay the way gameplay code reaches a ship. Their methods may change, on
purpose and with their contract tests. Gameplay code does not name an engine internal.
