# Ship engine rules

The rules everyone building or using Voidcraft's own ship engine follows. The decision is
[ADR-0183](decisions/0183-voidcraft-owns-its-ship-engine.md). **No engine code exists yet, and the game runs on Valkyrien
Skies (VS) until Phase 8.** To change a rule, change this page and the record in the same pull request, before the code.

Every number below is marked:

- **Measured**: seen in a real run, on VS unless it says otherwise.
- **Target**: what the engine aims for. Nobody has shown it yet.
- **Rule**: a limit the code must enforce, whatever the measurements say.

"E1" to "E6" and "M1" to "M3" are the names the multi-core work uses for the same needs.

## 1. Where hull blocks live (E1)

- A hull's blocks belong to the ship. They are held in 16×16×16 sections, addressed by ship-local cell. They are **not** in
  any Minecraft world, at any position.
- A hull adds no chunks, chunk tickets or border chunks, and nothing to any list Minecraft walks each tick. **Rule:** 0.
  **Measured** on VS: one Endeavour keeps 2,209 chunks tracked, 529 of them fully loaded, for a hull that fits in 16.
- Chests, consoles, redstone, hoppers and growing blocks aboard keep working through a level view of the ship. That view
  answers block reads and writes in ship-local cells, and distance and "who is near" in world position. Each block that
  needs a tick registers itself. A plain hull block costs nothing per tick.
- Nothing in the engine walks every loaded chunk, every ship's every block, or every pair of ships in a tick.

## 2. Awake, resting, stored (E2)

| State | Meaning | Server cost per tick |
|---|---|---|
| Awake | Moving, fighting, crewed or touched | Full. **Target:** 0.1 ms or less for one more ship that touches nothing |
| Resting | In memory, still, held up | None. **Target:** 0.005 ms or less for one more ship |
| Stored | On disk. Id, name, place and size stay in memory | None |

- "Still" is judged from the speed the step actually produced. It is never judged from predicted travel, because one step
  of gravity makes every parked ship look like it is moving.
- A ship wakes for a force or helm command, a contact, a moving ship close by, damage, a block change, lost support, a
  player boarding or coming near, a weapon or tractor lock, or a request that names its reason. A resting ship whose ground
  is removed falls on the next physics step.
- Voidcraft can read the state, hear it change, ask for a wake, and block rest with a named reason, such as an overheating
  reactor. On waking, the engine says how many steps passed, so power, air, shields and heat can catch up.
- Storing or waking a ship pauses the server thread for no more than 2 ms in any one tick (**target**). Waking is done in
  small pieces while she is inactive, then switched on in one tick.

## 3. Groups and workers (E3)

- Ships that touch, tow, hold or dock are one **group**. Two groups share no changeable data, so each can be solved on its
  own core. A group is never split across cores halfway through a step.
- **Rule: the result is exactly the same on 1, 2, 4 and 8 threads**, to the last bit. That means:
  - ships, contacts, blocks and results are ordered by id and cell, never by which thread finished or by a hash map's order;
  - sums are added in that fixed order;
  - no clock, no thread count and no unseeded random number may change a result;
  - Java's `StrictMath` is used wherever `Math` is allowed to differ between machines.
- The number of workers is a setting with an upper limit, so cores are left for Minecraft and for Voidcraft's own workers.
- One huge group must not hold up the others. When the engine is late, it says so and that group runs in slow motion
  (section 8). Work never piles up.
- **Target:** 4 cores at least 2.5 times as fast as one, with 40 separate ships awake.

## 4. The frozen ship view (E4)

- Each finished step publishes one immutable view of every ship: id, position, rotation, speed, spin, weight, centre of
  weight, inertia, world, state, physics step number and version.
- All ships read in one server tick come from the **same** step.
- Blocks come as immutable sections. Each has a version. A new view reuses every section that did not change, so an edit
  costs the sections it touched and not the ship.
- Any thread may read a view, with no lock, for as long as it holds it. Reading never touches a Minecraft object.
- A view is a fact about its step. Code that acts on one later has to check that the version still holds.

## 5. Commands are messages (E5)

- Voidcraft sends at most one force frame per ship per tick: net force and turning force, in ship axes, never changed after
  sending.
- **A frame expires.** It is applied in full for 15 physics steps (**rule**, from
  [ADR-0167](decisions/0167-actuator-frames-expire-on-a-stalled-server.md)). After that the engine only holds the ship's
  weight and brakes her spin, until a new frame arrives. VS kept applying the last frame and launched ships.
- **A one-time push is applied exactly once**, on the first physics step that reads its frame, however late the server is
  (from [ADR-0179](decisions/0179-kinetic-shield-barrier.md)). Never send a push as a repeated force.
- Block edits go in as one batch, are applied on the server thread in a fixed order, and return which cells changed and why
  the others did not.
- Moves and teleports raise the ship's incarnation. A command for the old one is refused and counted, never applied.

## 6. Change lists (E6)

- Every ship keeps a version, and the sections and cells changed since any recent version. A reader that is too far behind
  is told to read the ship again. It never gets a partial answer.
- Spawning, removal, splitting, joining, waking, resting, storing and changing world arrive as events, in order.
- **No Voidcraft system scans a hull to find out what changed.**

## 7. Regions, ids and positions (M1 to M3)

- **M1. One engine object per region of space.** It has no static or global state. One server can run several, and the same
  region can later run on another server.
- **M2. Ship ids are unique everywhere** and never come from one server's counter. Which server owns a ship is a separate
  counter beside the id. A write from an old owner is refused.
- **M3. A position is a region plus a local position.** Physics runs near a local origin, so it stays exact far out. Code
  that wants a world position asks for the conversion by name.

## 8. One contact rule

**A block pushes back only as hard as its material can. That one push both crushes the block and slows the ship.**

- One solver decides motion and damage in the same step. There is no second estimate of damage afterwards, and no damage
  that slowed nobody.
- Ship against ship, ground, wrecks, shields, landing gear, docking clamps and protected blocks are solved together in one
  group. A protected block has unlimited strength: it stops things and does not break.
- Strength, weight and grip for every block come from **one table**, used for motion and for damage.
- A broken block takes its weight, and the motion it had, with it in that same step.
- A gentle touch breaks nothing because the push never reaches the material's strength. There is no list of excused contacts.
- **Work is limited by counting contacts and blocks, never by the clock.** A time limit gives a different result on a slower
  machine, which breaks section 3.
- **Slow motion:** a group whose step needs more than its share spreads it over several ticks. Inside that group time runs
  slowly and nothing is skipped. Other groups run at full speed. Players in it see their ship slow down.

## 9. Who may change the world

1. The server thread collects commands and starts a step.
2. Workers solve groups on frozen data. They never touch a world, an entity, a player or a Voidcraft system.
3. The server thread applies the results in a fixed order: by tick phase (ADR-0002), then ship id, then cell. All blocks one
   contact breaks are applied together or not at all.
4. The new frozen views are published.

Packets may be built on workers. Anything that touches a player, a world or a file's final name does not run on one without
saying so here.

## 10. Files, on Windows and Linux

- One file per ship. It is written off the server thread, only when something changed, first to a temporary file beside the
  real one and then moved over it. A crash leaves the old file or the new one, never half of one.
- **It has to work on both systems.** Windows refuses to open a folder to force it to disk, refuses to replace a file that
  something else has open, ignores upper and lower case, and reserves names such as `CON`. Follow the existing stores, which
  carry on without the folder force and try a blocked move again later (`FileReplace`, `ReactorPersister`). Never build a
  file name from a player's text. Tests have to inject the exception Windows throws, as `DurablePlanetFileWindowsTest` does.
- A file has a format version, a size limit and a hash. A newer version than the code knows is refused, and the file is left
  exactly as it was. The same ship always gives the same bytes.
- Exactly one live copy of a ship exists at any time. A crash at any point leaves one, never none and never two.

## 11. Server time

From [ADR-0003](decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md). These are budgets, so they are limits
to meet, not measurements. **Engine work on the server thread counts as Voidcraft's.**

| | Limit |
|---|---|
| Voidcraft, any tier, 95th percentile | 25 ms a tick. Another 25 ms stays free for Minecraft and everything else |
| Small battles (S), typical / slow (95%) / worst (99%) | 3 / 6 / 12 ms |
| Large (L) | 9 / 18 / 30 ms |
| Mega (M) | 12.5 / 25 / 40 ms |
| Fleet | 11 / 22 / 35 ms |
| Whole server | 40 ms typical, 50 ms slow, 75 ms worst |

What the engine aims for inside that, with 400 ships, 40 awake and 360 resting. All are **targets**:

| | Target |
|---|---|
| Engine work on the server thread | 8 ms or less, slow ticks included |
| 360 resting ships together | under 2 ms |
| Whole server tick | 40 ms typical, 50 ms slow |
| 66 parked ships (the Phase 3 gate) | 20 ticks a second |

**Measured** on VS for comparison: a dedicated server on a 4-core cloud machine, no players, ships parked, mostly one run each.

| Parked ships | Whole tick | Voidcraft | Minecraft and VS | Ticks a second |
|---|---|---|---|---|
| 12 | 48 ms | 7 ms | 41 ms | 20 |
| 24 | 73 ms | 10 ms | 62 ms | 14 |
| 48 | 137 ms | 18 ms | 118 ms | 7 |
| 66 | 196 ms | 22 ms | 175 ms | 5 |

The R710 has not been measured. 400 ships all awake and fighting in one place is not a target for one server.

## 12. When other work can build on it

The multi-core work starts when all of these are true:

- sections 1 to 6 work in a real server;
- the 24 and 66 parked ship tests have been run again on the engine, with numbers;
- a replay of 10,000 steps full of crashes gives the same result on 1, 2, 4 and 8 threads;
- VS is gone, or a switch picks one engine per world so that nothing runs twice.

The rest of that agent's list is wanted too and may not be designed out: a portable ship package (it also carries Voidcraft's
own named sections), contacts reported by the engine, quick "what is near here" lookups that also find resting and stored
ships, updates sent only to players they matter to, no built-in ship limits, built-in measuring, and groups changing region
together.

## 13. Names that stay

`ShipDirectory`, `ShipStatePort`, `ShipPhysicsPort`, `ShipBlockPort`, `ShipLifecyclePort`, `ShipLocatorPort`,
`ShipProximityPort`, `ShipTransferPort`, `ShipSavedTransferPort`, `ShipRelocationPort`, `ShipConstructionPort`,
`CollisionBodyPort` and `CollisionGeometryPort` stay the way gameplay code reaches a ship. Their methods may change, on
purpose and with their contract tests. Gameplay code does not name an engine internal.
