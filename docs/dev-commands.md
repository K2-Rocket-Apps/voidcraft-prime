# Developer command suite (`/voidcraftdev`)

A developer-only, in-game command tree for exercising the gameplay systems this repository has
already implemented — ships, components, power, reactors, shields, propulsion, and stations —
inside a normal Minecraft world, without a custom test client or a modified build.

**This is not a gameplay feature.** It exists to let a developer or reviewer create a deterministic
test rig on an assembled ship, inspect authoritative state, trigger the fault-injection surfaces
those systems already document, and run a quick end-to-end smoke check. It is off by default and
requires an explicit opt-in JVM flag to exist at all.

## What it does and does not do

Every command calls a real authoritative API — the same `*Commands` classes, `ComponentRegistry`,
`StationRegistry`, and `voidcraft-diagnostics` inspectors the live tick loop and station protocol
use — with the `SERVER` origin those classes already define for automation, protection, and
fixture use (see `HelmCommandOrigin`'s Javadoc: "An authoritative server-side grant, revoke,
disconnect, or test fixture", and `ReactorCommands#injectCoolingDamage`, which is documented as the
SERVER-only fault-injection surface it is used for here). Nothing is written directly to a
registry's private state, and nothing bypasses a fault code or an authority check.

It does **not** add gameplay. One command, `ship spawnfixture`, reaches Valkyrien Skies rather than a
Voidcraft system, so that a brand-new world has a hull for everything else to operate on; it does so
through the only workflow this Valkyrien Skies release supports, and
["How the test ship is actually created"](#how-the-test-ship-is-actually-created) below records
exactly what that means and what was checked. It does not wire the Issue #23 damage pipeline into the
live server either: `DamagePipeline`/`DamageCommands` are not composed in
`VoidcraftBootstrap.startRuntime` today (production weapons are Issue #24's job), and adding that
wiring here would be inventing part of a future issue rather than exposing an already-implemented
system. Fault injection here is scoped to what is already live: reactor cooling damage, breaker and
priority changes, actuator power-fraction overrides, and synthetic shield impacts.

## Enabling it

Two independent gates, both required:

1. **The server JVM must set `-Dvoidcraft.devCommands=true`.** Without it, the command tree is
   never registered — `/voidcraftdev` does not exist, tab-completes nothing, and does not appear in
   `/help`. This mirrors `VsShipAdapter`'s existing `-Dvoidcraft.force.diagnostic` measurement gate:
   off by default, and a server that never sets it is unaffected in any way.
2. **The root node additionally requires permission level 4** (`source.hasPermission(4)`), the
   highest vanilla operator tier, as defence in depth once the tree exists. Brigadier requires every
   ancestor's `requires` predicate to pass before a leaf is reachable, so this one check on the
   root gates every command beneath it.

Never set `-Dvoidcraft.devCommands=true` on a server reachable by anyone other than a developer.
The server logs a `WARN` line naming the flag on startup when it is enabled, so an operator
reviewing logs can see it was turned on.

```bash
./gradlew runServer -Dvoidcraft.devCommands=true      # development dedicated server
# or, for a packaged server jar:
java -Dvoidcraft.devCommands=true -jar voidcraft-prime-server.jar nogui
```

Loom's `runServer` is a **forked** JVM, so a `-D` on the Gradle command line lands on the Gradle JVM
and would never reach the game. `gradle/runtime-checks.gradle` forwards this one property by name so
the command above is true; it deliberately does not copy the whole system-property set, because the
point of the gate is that a server has developer commands only when somebody asked for them by name.
Confirm it took effect from the log line in step 2 below rather than from the absence of an error —
a flag that did not arrive looks exactly like a flag that was never set.

## Bridge console binding diagnostics (`-Dvoidcraft.bridgeDiagnostics=true`)

A separate, independently forwarded flag, for one specific problem: **a physical Helm or
Engineering console that opens nothing when right-clicked.** A console that fails to bind is
otherwise invisible — the block renders, it ticks, and the interaction is a no-op — which is
exactly how the shipped consoles behaved on real Valkyrien Skies ships until
[ADR-0026](decisions/0026-placed-block-ship-ownership.md).

`BridgeStationDiagnostics` names every cause and reports each console's cause when it *changes*,
so a console re-deriving its binding twenty times a second does not fill the log:

| Reported cause | What it means |
|---|---|
| `BOUND` / `ALREADY_BOUND` | working; the line names the ship and the ship-local cell |
| `NO_OWNING_SHIP` | no `ACTIVE` ship owns the block stored at that position — the console is in the ordinary world, or its ship is not assembled or not yet promoted |
| `SHIP_FRAME_UNAVAILABLE` | the ship owns the block but its placement could not be read this tick (unloaded, quiescing, or a refused scale) |
| `STATION_CELL_CONFLICT` | the cell already carries a station of a different role |
| `SESSION_REFUSED` / `LEASE_REFUSED` | a right-click reached the station protocol and it refused; the line carries the protocol's own `StationFaultCode` |

Everything is logged at `DEBUG`. The flag raises the same messages to `INFO` so a developer
chasing a dead console does not have to reconfigure log levels on a running server:

```bash
./gradlew runServer -Dvoidcraft.devCommands=true -Dvoidcraft.bridgeDiagnostics=true
```

Nothing here logs at `WARN` or above, on purpose: a console block placed in the ordinary world
legitimately owns no ship, and a decorative console is not a fault.

[`scripts/station-binding-smoke.sh`](../scripts/station-binding-smoke.sh) drives the whole flow
against a real dedicated server — spawn a fixture ship, place a `voidcraft:helm_console` and a
`voidcraft:engineering_console` at shipyard coordinates, and assert that
`/voidcraftdev inspect station` reports both bound at their own ship-local cells.

## Command reference

Every `<ship>` argument accepts either the literal `here` (the ship managing the chunk under the
invoking player) or a decimal ship id (as printed by `ship list` or any inspect/mutation reply).
Component and reactor/actuator ids are the decimal values `inspect component <ship>` prints next to
each `component#N`.

| Command | What it does |
|---|---|
| `/voidcraftdev ship list` | Lists every currently active ship id. |
| `/voidcraftdev ship here` | Reports the ship under the invoking player, or refuses if not standing on one. |
| `/voidcraftdev ship spawnfixture` | Builds a deterministic 7×7 stone plate six blocks in front of the invoking player and assembles it into a real Valkyrien Skies ship. Player-only. See below. |
| `/voidcraftdev ship spawnfixture <x> <y> <z>` | The same, with the plate's centre block given explicitly, so it works from the server console. |
| `/voidcraftdev fixture install <ship>` | Registers a deterministic 12-component, 2-station rig on the ship (see below). Refuses if one is already installed. |
| `/voidcraftdev fixture remove <ship>` | Removes exactly the components and stations `fixture install` created. Refuses if none is installed. |
| `/voidcraftdev fixture reset <ship>` | `remove` then `install`, minting fresh identities. |
| `/voidcraftdev inspect ship <ship>` | Lifecycle state, transform, and kinematics. |
| `/voidcraftdev inspect component <ship>` | Every live component: type, health, operating state, revision. |
| `/voidcraftdev inspect power <ship>` | Power network topology, isolation, and backlog. |
| `/voidcraftdev inspect reactor <ship>` | Reactor mode, heat, coolant, and network load. |
| `/voidcraftdev inspect shield <ship>` | All six shield regions: charge, capacity, frequency, emitters, last hit. |
| `/voidcraftdev inspect propulsion <ship>` | Requested/achieved wrench and per-actuator state. |
| `/voidcraftdev inspect helm <ship>` | Control token, assists, and allocation outcome. |
| `/voidcraftdev inspect station <ship>` | Bound stations, seats, sessions, and leases. |
| `/voidcraftdev power breaker <ship> <component> <true\|false>` | Opens/closes a breaker (`PowerCommands#setBreaker`, `SERVER` origin). |
| `/voidcraftdev power priority <ship> <component> <CRITICAL\|HIGH\|NORMAL\|LOW\|SHED>` | Changes a consumer's load-shedding priority. |
| `/voidcraftdev reactor scram <ship> <reactor>` | Emergency shutdown. |
| `/voidcraftdev reactor shutdown <ship> <reactor>` | Orderly shutdown. |
| `/voidcraftdev reactor restart <ship> <reactor>` | Restart sequence. |
| `/voidcraftdev reactor flushcoolant <ship> <reactor>` | Coolant flush. |
| `/voidcraftdev reactor settarget <ship> <reactor> <watts>` | Commands an output target. |
| `/voidcraftdev reactor injectcoolingdamage <ship> <reactor> <permille 0-1000>` | The documented SERVER-only cooling-damage fault-injection surface. |
| `/voidcraftdev shield hit <ship> <x> <y> <z> [energy] [frequency]` | Classifies a synthetic world-space impact (`ShieldHitCause.FIXTURE`), then resolves the Issue #22 energy outcome against that region's real charge — draining it, possibly collapsing it, and emitting the committed impact the client renderer draws. |
| `/voidcraftdev propulsion setpowerfraction <ship> <actuator> <fraction 0-1>` | Overrides committed actuator power availability — "the server-side override a test or admin uses to starve or restore an actuator". **The override lasts until the next P5 solve**, which is one tick: `PowerAllocationSystem` owns this field and rewrites it from the watts the actuator's network served. To starve a thruster for longer than a tick, cut its supply — `power breaker ... false` — rather than writing the field. |
| `/voidcraftdev smoke run <ship>` | Installs a fixture if one is not already present, then runs ~13 checks across every subsystem and reports `[PASS]`/`[FAIL]` per check plus a summary. Three of them read state the live tick loop produces — the served power fraction, the intact trunk, and the feasible actuator set — so run it a tick or two after the fixture exists, exactly as the `networks=1` check has always needed. The run scrams the reactor and then restarts it, so it leaves the rig recovering rather than dead; the restart countdown means the ship is unpowered for a couple of seconds afterwards. |

### How the test ship is actually created

`ship spawnfixture` exists because every other command in this suite needs an assembled ship, and a
fresh world has none — `ship list` correctly reports `no active ships` and nothing else can begin.

The decision behind it, including what it costs and what it deliberately does not claim, is
[ADR-0024](decisions/0024-developer-test-ship-creation.md). The short version follows.

**Valkyrien Skies 2.4.11 still publishes no ship-creation API.** ADR-0005 observation O1 said so, and
that claim was re-checked against the resolved
`org.valkyrienskies:valkyrienskies-120-fabric:2.4.11` and `org.valkyrienskies.core:api:1.1.0+cf208d8b56`
artifacts rather than taken on trust:

- `org.valkyrienskies.mod.api.VsApi` — the whole mod-side public surface — has ship *lookup*
  (`getShipManagingBlock`, `getShipManagingChunk`, `getShipsIntersecting`, `getServerShipWorld`,
  `isChunkInShipyard`) and three render/registration events. No create, assemble, or delete method.
- `org.valkyrienskies.core.api.VsCoreApi` has events, attachment registration, and
  transform/kinematics factories. No ship constructor.
- `org.valkyrienskies.core.api.world.ServerShipWorld` has queries, aerodynamics, and the connectivity
  augmentation surface. Nothing on it creates a ship.
- The code that does create one is `org.valkyrienskies.mod.common.assembly.ShipAssembler`. That
  package is forbidden to **every** module, including the VS adapter, by ADR-0002's
  `forbid * org.valkyrienskies.mod.common VS_IMPLEMENTATION_PACKAGE` rule, and both boundary gates
  enforce it. Naming it would fail the build; naming it by reflected string would defeat the gate
  rather than satisfy it, so neither was done.

So the command performs **the supported player workflow, server-side**. ADR-0005 called that workflow
"the only supported way": a player right-clicks a block with `valkyrienskies:ship_assembler`.
`VsTestShipFixture` (in `voidcraft-adapter-vs`) does the same three things a right-click does:

1. builds a 7×7×1 stone plate — the exact footprint the assembler item consumes, and the same shape
   as ADR-0005's own Issue #5 fixture — centred six blocks along the player's facing (snapped to a
   cardinal with Minecraft's own `Direction.fromYRot` rule) at the player's feet layer, so the
   finished ship rests on the same ground the player is standing on;
2. looks the assembler up in `BuiltInRegistries.ITEM` by its registry id;
3. calls Minecraft's own `Item#useOn` with a `UseOnContext` aimed at the plate's centre block.

The engine's own item implementation then performs the assembly, on the server thread, with the same
footprint and unit scale a player's right-click produces. **No Valkyrien Skies implementation type is
named anywhere.** The single Valkyrien Skies detail the command depends on is the item's registry id,
which is content rather than code — it survives internal refactors, and a server without it gets a
clear refusal instead of a class-loading failure.

Safety and honesty properties worth knowing, because they are what the command refuses on:

- **It will not build through a structure.** Every cell of the footprint, plus two layers of
  headroom, must already be air or *replaceable*; anything else is refused by name and position with
  nothing placed. Note what "replaceable" means in Minecraft, because it is broader than it sounds:
  water, lava, fire, snow layers, grass, ferns and other plants all count, and all are destroyed
  without drops — exactly as they would be if you placed a block on them by hand. Chests, block
  entities, and ordinary building blocks are not replaceable and do stop the command.
- **It will not bury anything that is standing there.** The site is checked for entities before any
  block is placed. The standoff only guarantees the plate misses *you*; a second developer, a mob, an
  armour stand, or a dropped item in the footprint would otherwise be entombed at its own feet layer
  and then left in a hole when the assembler moved those blocks into shipyard space.
- **It will not write into shipyard space.** Every chunk the footprint touches is checked against
  `isChunkInShipyard` before any block is placed. Shipyard space is a fixed far region of the
  coordinate range, not "wherever a ship is" — a ship you are standing on is at ordinary world
  coordinates — so this cannot trigger for the player-relative form at all. It exists for the
  explicit-coordinate form, where a site out in that region can actually be named.
- **It rolls back what it can.** If the engine declines to assemble, the captured block states are
  put back and the refusal says so, rather than leaving a stone slab in the world. Every scanned
  layer is captured, not just the plate's, and they are restored bottom-up so a two-block plant gets
  its lower half back first. It is best effort, not a transaction: a `BlockState` carries neither a
  fluid's flow state nor a block entity's contents. If assembly had already created a ship before it
  failed, the plate is deliberately **not** rolled back — the engine has already consumed those
  cells — and the refusal names the ship ids so you can remove them with Valkyrien Skies' own
  `/vs delete`.
- **It reports what happened, not what it planned.** The block count in the reply is counted from the
  world afterwards, and the ring of cells just outside the footprint is compared before and after. If
  the engine ever consumes a different footprint than this command assumed — the assembler's `-3..3`
  loop bounds are hard-coded upstream and no registry id or API signature protects them — the reply
  carries a `WARNING` naming the discrepancy instead of restating the plan as if it were the outcome.
- **It does not fake a ship.** Nothing mints a `ShipHandle`, writes into `VsShipAdapter`'s maps, or
  forces a lifecycle state. The plate becomes an engine ship and is then discovered by
  `VsShipAdapter.reconcileLifecycle()` on a **later tick**, through `getLoadedShips()`, with the same
  `DISCOVERED → ACTIVE` promotion gate as a hand-assembled ship. That is why the reply names a
  Valkyrien Skies ship id and tells you to run `ship list` in a moment: at the instant the command
  returns, Voidcraft genuinely does not have an identity for it yet. Valkyrien Skies also has to load
  the new shipyard chunks first, which ADR-0005 measured at roughly two seconds of connectivity
  events for a 49-block plate, so allow a moment rather than expecting it in the same tick.

If you would rather create the ship by hand — to test a shape this command does not build, or on a
server where the item is unavailable — the manual route is unchanged: get a
`valkyrienskies:ship_assembler`, place a platform, and right-click it.

#### Verifying it for yourself

The riskiest claim above is a statement about a third-party mod's runtime behaviour, not about
Voidcraft code, so it is checked by running it:

```bash
scripts/dev-ship-spawn-smoke.sh
```

That boots a headless dedicated server on a fresh superflat world with the suite enabled, asserts the
world starts with `no active ships`, runs `voidcraftdev ship spawnfixture 8 -60 8` from the console,
and then asserts that `voidcraftdev ship list` reports an **ACTIVE** ship. That last assertion is the
one worth having: nothing in the spawn path registers anything with Voidcraft, so a ship can only
reach that list by having been found by `VsShipAdapter.reconcileLifecycle()` through
`getLoadedShips()` and promoted past the `DISCOVERED → ACTIVE` gate. It writes its log and a
pass/fail summary to `build/reports/runtime/`.

One upstream warning is expected in that run and is **not** a failure:

```
[Server thread/WARN] ((Valkyrien Skies) Sandwich Factory) Timed out waiting for chunks to start
ticking after assembly! Forcibly resuming...
```

Valkyrien Skies waits for the new shipyard chunks to start ticking before it finishes assembly, and
on a headless server with nobody connected there is no player to make them tick, so it gives up
waiting and proceeds. The ship is still created and still discovered — the assertions after that
line are what prove it. With a player standing nearby, as in the manual walkthrough, the warning does
not appear.

### The fixture rig

`fixture install` registers, at cells laid out around the ship's own centre of mass — the point
`ControlAllocator` takes every thruster's arm about — so the layout is reproducible on any ship it
is installed on and its thrust is answered as thrust rather than as spin. A ship with no physics
view yet falls back to the centre of its block extent and the install summary says so; `fixture
reset` once the ship has settled puts the rig back on the mass:

- a power trunk in one face-adjacent line through the hull centre — `power/generator` (the
  "reactor"), `power/conduit`, `power/storage`, `power/conduit`, `power/consumer`, `power/breaker`,
  `power/conduit` — so `PowerNetworkSystem`'s adjacency-based topology forms one real network;
- four `thruster/maneuvering` actuators as two mirrored pairs, one row either side of the trunk:
  one pair pushes the hull forward, the other aft. Each pair's members occupy the two columns whose
  cell centres straddle the centre of mass in x, and the two rows that straddle it in y, so both
  torque terms an axial thrust can produce — the yaw from the arm across the hull and the pitch from
  the arm above or below it — are equal and opposite across a pair and cancel. Exactly, for any hull
  whose centre of mass falls on the half-cell grid, which is every uniform hull whatever its
  thickness; to within a quarter of a cell per axis otherwise. A Helm forward intent produces
  forward thrust rather than a spin;
- six `shield/emitter` components, one associated with each of the six `ShieldRegion`s, each
  directly above a trunk node so it too is fed by the network;
- a shield field box refitted to the ship's real block extent (through `ShieldCommands.setGeometry`
  with `SERVER` origin, plus a 1.5 m standoff), because the default
  `ShieldFieldGeometry.standard()` box sits about model coordinate `(0, 0, 0)` and Valkyrien Skies
  places shipyard coordinates far from that origin — without the refit, hits classify against a box
  the hull is nowhere near;
- one `engineering` and one `helm` station, bound via `StationRegistry.bind`, on the hull rather
  than at the ship-local origin, so a developer standing on the plate is actually in proximity of
  the seats.

**The rig is sized against the live balance constants, not guessed.** Its declared watts are derived
at install time from the `ReactorTuning` the running `ReactorThermalSystem` holds and the
`ShieldTuning` the running `ShieldPowerSystem` holds, and `install` refuses — with a message naming
the numbers — rather than register a rig that breaks any of three inequalities:

Declared generation is the smaller of a fixed fraction of the trunk's ADR-0017 rating and what the
reactor class can cool, and two inequalities over it are checked:

| Inequality | What it buys |
|---|---|
| declared generation ≤ trunk rating | the trunk carries everything the reactor can put through it, including the first tick's battery charge, without integrating ADR-0017 overload stress — the breaker stays armed and closed |
| propulsion + hotel load ≤ declared generation | that load is never shed, so a thruster's served power fraction is 1.0 and stays there. Shield recharge is deliberately outside this: emitters are `NORMAL` and actuators are `HIGH`, so recharge is the band that waits, and it charges off whatever the thrusters leave |

Capping generation by the cooling rate is what makes "runs indefinitely" true rather than
"runs for a few hundred ticks": utilized watts never exceed declared generation, so if generation is
inside the profile's removal rate then no burst — battery charge, shield recharge, or both at once —
can push the heat stock up at all, and the reactor never reaches an alarm, let alone an auto-scram.

That arithmetic is the fix for a rig that could not fly. The previous one declared a 5000 W reactor,
a 2000 watt-tick battery and a 500 W consumer on a trunk of one breaker and no conduits — an
ADR-0017 carrying rating of 64 W. The first P5 solve pushed 2508 W through it, the breaker's
overload stress saturated in a single tick, and P8 tripped it open. The open breaker split the line
into separate networks (`inspect power` showed exactly that), both thrusters lost their supply, and
because `PowerAllocationSystem` faithfully writes served watts back onto every thruster extension
each tick, `propulsion setpowerfraction ... 1` was erased before the next feasibility reduction —
so Helm reported `POWER_STARVED` with `0 feasible, 2 excluded` no matter what an operator typed. One
of the two thrusters had never been face-adjacent to a power node at all, and the whole rig sat at
ship-local `(0, 0, z)` while Valkyrien Skies places a hull's model coordinates millions of blocks
from that origin, so even a powered thruster would have been almost pure parasitic torque.

Every component is registered through `ComponentCommands.register` with `SERVER` origin and
`ComponentCause.FIXTURE` — the identical entry point incremental block discovery uses, and the
cause value the component schema reserves for exactly this ("a non-gameplay fixture installed or
mutated a probe/marker component"). None of it corresponds to a placed block: reactor, power, and
shield emitter block content do not exist in the game yet (a documented absence in `VISION.md`),
so a dev fixture is a logical rig on top of a real hull, not a substitute for one.

## Manual test walkthrough

1. Start (or restart) a dedicated or integrated server with `-Dvoidcraft.devCommands=true`, as an
   operator with permission level 4.
2. Confirm the flag took effect: the server log should show
   `Voidcraft developer commands are ENABLED (-Dvoidcraft.devCommands=true)...`.
3. Stand somewhere open — a superflat world or any clear ground — and run
   `/voidcraftdev ship spawnfixture`. Expect a one-line reply naming a Valkyrien Skies ship id and
   the plate's world coordinates, and a 7×7 stone plate to appear six blocks in front of you.
   `/voidcraftdev ship list` immediately afterwards may still report `no active ships`: discovery
   runs on a following tick and Valkyrien Skies has to load the new shipyard chunks first. Give it a
   couple of seconds and run it again.
4. Walk onto the plate and run `/voidcraftdev ship here`. It should report the ship's id
   (for example `you are on ship#1@epoch 3`). This is the Voidcraft id minted by ordinary discovery,
   not by the spawn command.
5. Run `/voidcraftdev fixture install here`. Expect a one-line summary naming the reactor, storage,
   consumer, breaker, thruster, emitter, and station identities it created.
6. Run `/voidcraftdev inspect component here`. Expect `live=17 shown=17 truncated=false` followed
   by one line per component: seven trunk nodes, four thrusters, and six emitters.
7. Wait a couple of server ticks (power topology convergence is not instantaneous — ADR-0002's
   derived-state latency table applies), then run `/voidcraftdev inspect power here`. Expect
   `networks=1` once the line has formed, and `isolated=0`.
8. Run `/voidcraftdev inspect component here` again and look at the four `thruster/maneuvering`
   lines. Each should now read `power=1.00`: that number is written by the authoritative P5
   allocator from the watts its network actually served, and it is the whole point of the rig's
   sizing. `power=0.00` on a thruster means the trunk is not reaching it — check `inspect power`
   for more than one network, which is what a tripped breaker looks like.
9. Run `/voidcraftdev inspect propulsion here`. Expect `feasible=4 excluded=0`. An
   `excluded=POWER_STARVED` line here is the same fault as `power=0.00` above, seen from the
   propulsion side.
10. Sit at the Helm console on the hull and push the stick forward, then run
   `/voidcraftdev inspect propulsion here` and `/voidcraftdev inspect ship here`. The propulsion
   line should show a nonzero `achieved:F=` and the ship's `kinematics:` line a growing linear
   velocity — that is real generation reaching a real actuator and moving a real Valkyrien Skies
   hull. To watch the same two inspections go the other way, `/voidcraftdev reactor scram here
   <reactor-id>`: generation drops to zero, and one tick later every thruster reads `power=0.00`
   and `excluded=POWER_STARVED`. `reactor restart` brings it back over the restart countdown.
   (`power breaker ... false` splits the trunk — `inspect power` will show `networks=3` — but it
   does **not** starve propulsion on this rig: the reactor and the battery are on the thrusters'
   own side of the breaker. Cutting a thruster off by opening a breaker needs the generation on
   the far side of it, which is the layout `PoweredFlightIntegrationTest` builds.)
11. Run `/voidcraftdev reactor scram here <reactor-id>` (the id `fixture install` printed). Then
   `/voidcraftdev inspect reactor here` should show the reactor in `SCRAMMED` mode.
12. Run `/voidcraftdev reactor restart here <reactor-id>`, then `/voidcraftdev reactor settarget here
   <reactor-id> 24`. Re-inspect over the next few ticks to see the commanded target take effect —
   and then `inspect propulsion` to see the consequence: 24 W no longer covers the rig's 40 W
   propulsion and hotel load, so the allocator serves the actuators in key order until the watts
   run out and starves the last one, `feasible=3 excluded=1` with one
   `excluded=POWER_STARVED`. That is priority shedding doing its job, not a fault. (The rig's
   reactor is sized in tens of watts, not thousands: a target far above its declared output is
   simply pinned to that output and changes nothing visible.)
13. Run `/voidcraftdev reactor settarget here <reactor-id> -1` to put the reactor back on automatic
   before continuing — the checks in the smoke run below expect a rig that can feed itself.
14. Run `/voidcraftdev shield hit here <x> <y> <z>`, using coordinates on or just outside the hull
    (for example, stand beside the ship and use your own position). Expect a one-line reply naming
    the region, the bypass permille, the absorbed and overflow energy, and the severity, and then:
    - a localized ripple on that region's face of the ship, in the colour that severity reads as —
      it hugs the field surface, expands, and fades over about a second and a half;
    - an impact sound at the hit;
    - if you are standing on the struck ship, a screen-edge flash, a bounded HUD shake, and a text
      status line naming the severity and the region (an External View Instrument shows the same
      line);
    - `/voidcraftdev inspect shield here` showing a reduced charge on the region that was struck.

    With no `energy`/`frequency` arguments the command uses an energy above one default emitter's
    whole capacity and the end of the design range furthest from the ship's own commanded targets,
    so the match is deliberately poor and most of the stimulus lands on the shield rather than
    bypassing it. Pass them explicitly to watch a good match bypass instead — for example
    `/voidcraftdev shield hit here <x> <y> <z> 40 500` against a region whose commanded target is
    500. Repeat hits on one region inside four ticks coalesce into one ripple at the higher
    severity rather than stacking, so sustained fire does not strobe.

    Accessibility settings apply to all of it, from `config/voidcraft-accessibility.json`:
    `motionReduced`/`shakeReduced` zero the shake, `flashReduced` replaces the pulse with a steady
    value, `volumeScale` scales the impact sound, `colorSafePalette` switches the severity ramp to
    an Okabe–Ito set that separates by luminance as well as hue, and the text status is always
    shown.
15. Run `/voidcraftdev smoke run here`. Expect every line `[PASS]` and an `n/n passed` summary once
    topology has had a moment to converge; a run immediately after `fixture install` in the very
    same tick may show the power-topology check, and the three powered-flight checks that depend on
    it, as `[FAIL]` honestly (topology takes at least one further tick to publish and P5 writes the
    served fraction at the end of that tick — a real system property, not a bug in the checks).
    Simply run `smoke run` again.

    The run itself scrams the reactor and restarts it, and the restart takes the profile's countdown
    (about two seconds) to produce watts again. So a second `smoke run` inside that window reports
    two `[FAIL]`s — "every thruster is served" and "propulsion has a feasible actuator set" — and
    re-arms the countdown as it goes. Leave a few seconds between runs, or re-run once more after
    waiting; it is the reactor recovering, not the rig being broken.
16. Run `/voidcraftdev fixture remove here`, then `/voidcraftdev inspect component here` again.
    Expect `live=0`.
17. As a non-op player (or after removing permission level 4), attempt `/voidcraftdev ship list`.
    Expect the command to be unavailable (does not tab-complete, refused if typed directly).
18. Restart the server **without** `-Dvoidcraft.devCommands=true` and confirm `/voidcraftdev` does
    not exist at all.

## Where this lives, and why

Brigadier command registration needs `net.minecraft.commands`/`net.minecraft.network.chat.Component`,
which ADR-0002 Decision D1 forbids in the composition root (`voidcraft-bootstrap`) — the same rule
that keeps "can reach the domain" separate from "talks to a client" meaningful. So the suite is
split across three modules along the existing `StationGateway`/`BridgeStationBridge` pattern:

- **`voidcraft-bootstrap`** (`dev.voidcraft.bootstrap.devcommand`): the logic that touches domain
  and diagnostics types — `DevFixtureRig`, `DevInspections`, `DevMutations`, `DevShips`,
  `DevSmokeTest` — plus `DevCommandGatewayImpl`, which adapts them to the interface below. Unit
  tested against a hand-composed set of the real domain systems (mirroring `PowerCommandsTest`'s
  and `ShieldPowerSystemTest`'s construction pattern), not a mock.
- **`voidcraft-application`** (`dev.voidcraft.application.devcommand`): the `DevCommandGateway`
  interface — every parameter and return type is a plain model value or primitive, never a domain
  type, a diagnostics record, or a Minecraft type — and `DevCommandGatewayException`.
- **`voidcraft-adapter-fabric`** (`dev.voidcraft.adapter.fabric.devcommand`): the actual Brigadier
  tree and every `Component`-based chat reply, reaching the live gateway through
  `DevCommandBridge` — a static seam installed by `VoidcraftBootstrap.startRuntime` and cleared by
  `stopRuntime`, exactly like `BridgeStationBridge` already does for the station protocol.
- **`voidcraft-adapter-vs`** (`VsTestShipFixture`, `VsTestShipPlan`, `VsTestShipSpawn`,
  `VsTestShipSpawnException`): `ship spawnfixture`'s world and engine half. It lives here rather than
  in the transport module because knowing how a Valkyrien Skies ship comes into existence is
  Valkyrien Skies knowledge, and AGENTS.md keeps that behind the adapter boundary even when — as
  here — it is expressed entirely in Minecraft types. `VsTestShipPlan` is the placement arithmetic
  split out as a pure value with no Minecraft or Valkyrien Skies reference, so the part most likely
  to contain a coordinate mistake is unit tested in a plain JVM (`VsTestShipPlanTest`) rather than
  only inside a running game. The composition root reaches it through `DevShipSpawner`, a one-method
  bootstrap-side interface whose only reason to exist is that the live implementation needs a running
  server and the rest of this package is tested without one.
